"""Flask API for My OpenVPN config sync."""

import hashlib
import os
import sqlite3
import uuid

from flask import Flask, g, jsonify, request

import crypto
import db

MAX_CONTENT = 2 * 1024 * 1024
MAX_BODY = 6 * 1024 * 1024
CONFIG_TYPES = {"ovpn", "awg"}


def _error(status: int, message: str):
    return jsonify(error=message), status


def _meta(row):
    return {
        "id": row["id"],
        "name": row["name"],
        "type": row["type"],
        "size": row["size"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


def _valid_id(value: str) -> bool:
    try:
        uuid.UUID(value)
        return True
    except (ValueError, TypeError):
        return False


def _validate_payload(payload):
    if not isinstance(payload, dict):
        return None, "JSON object required"
    name = payload.get("name")
    type_ = payload.get("type")
    content = payload.get("content")
    if not isinstance(name, str) or not name.strip():
        return None, "name is required"
    name = name.strip()
    if len(name) > 200:
        return None, "name is too long"
    if type_ not in CONFIG_TYPES:
        return None, "type must be ovpn or awg"
    if not isinstance(content, str) or not content:
        return None, "content is required"
    if len(content.encode("utf-8")) > MAX_CONTENT:
        return None, "content is too large"
    return (name, type_, content), None


def create_app(db_path: str, key_path: str, token_ttl_days: int = 30) -> Flask:
    app = Flask(__name__)
    app.config["MAX_CONTENT_LENGTH"] = MAX_BODY
    app.config["SYNC_DB"] = db_path
    app.config["SYNC_KEY"] = key_path
    app.config["TOKEN_TTL_DAYS"] = token_ttl_days
    # Fail fast: only `manage.py init` may create the key. Starting without
    # it would orphan every stored config.
    app.config["MASTER_KEY"] = crypto.load_key(key_path)

    @app.before_request
    def open_db_and_auth():
        g.db = db.connect(app.config["SYNC_DB"])
        g.token = None
        path = request.path
        protected = path.startswith("/api/configs") or path == "/api/logout"
        if not protected:
            return None
        header = request.headers.get("Authorization", "")
        if header[:7].lower() != "bearer ":
            return _error(401, "authorization required")
        token = header[7:].strip()
        if not token:
            return _error(401, "authorization required")
        user = db.user_for_token(g.db, token)
        if user is None:
            return _error(401, "invalid or expired token")
        g.user = user
        g.token = token
        return None

    @app.teardown_request
    def close_db(_exc):
        conn = g.pop("db", None)
        if conn is not None:
            conn.close()

    @app.errorhandler(400)
    def bad_request(_e):
        return _error(400, "bad request")

    @app.errorhandler(401)
    def unauthorized(_e):
        return _error(401, "unauthorized")

    @app.errorhandler(404)
    def not_found(_e):
        return _error(404, "not found")

    @app.errorhandler(405)
    def method_not_allowed(_e):
        return _error(405, "method not allowed")

    @app.errorhandler(409)
    def conflict(_e):
        return _error(409, "name already exists")

    @app.errorhandler(413)
    def too_large(_e):
        return _error(413, "request body too large")

    @app.errorhandler(500)
    def internal(_e):
        return _error(500, "internal error")

    @app.get("/api/health")
    def health():
        return jsonify(ok=True)

    @app.post("/api/login")
    def login():
        payload = request.get_json(silent=True) or {}
        username = payload.get("username")
        password = payload.get("password")
        if not isinstance(username, str) or not isinstance(password, str):
            return _error(400, "username and password required")
        row = g.db.execute(
            "SELECT * FROM users WHERE username=?", (username,)
        ).fetchone()
        if row is None or not crypto.verify_password(password, row["password_hash"]):
            return _error(401, "invalid username or password")
        token, expires = db.issue_token(
            g.db, row["id"], app.config["TOKEN_TTL_DAYS"]
        )
        return jsonify(token=token, expires_at=expires)

    @app.post("/api/logout")
    def logout():
        db.revoke_token(g.db, g.token)
        return jsonify(ok=True)

    @app.get("/api/configs")
    def list_configs():
        rows = db.list_configs(g.db, g.user["id"])
        return jsonify([_meta(row) for row in rows])

    @app.post("/api/configs")
    def create_config():
        validated, error = _validate_payload(request.get_json(silent=True))
        if error:
            return _error(400, error)
        stats = db.config_stats(g.db, g.user["id"])
        if stats["count"] >= 100:
            return _error(409, "config limit reached")
        name, type_, content = validated
        config_id = str(uuid.uuid4())
        plaintext = content.encode("utf-8")
        blob = crypto.encrypt(app.config["MASTER_KEY"], config_id, content)
        try:
            db.create_config(
                g.db, g.user["id"], config_id, name, type_, blob,
                len(plaintext), hashlib.sha256(plaintext).hexdigest(),
            )
        except sqlite3.IntegrityError:
            return _error(409, "name already exists")
        row = db.get_config(g.db, g.user["id"], config_id)
        return jsonify(_meta(row)), 201

    @app.get("/api/configs/<config_id>")
    def get_config(config_id):
        if not _valid_id(config_id):
            return _error(404, "not found")
        row = db.get_config(g.db, g.user["id"], config_id)
        if row is None:
            return _error(404, "not found")
        content = crypto.decrypt(
            app.config["MASTER_KEY"], config_id, row["content_enc"]
        )
        data = _meta(row)
        data["content"] = content
        return jsonify(data)

    @app.put("/api/configs/<config_id>")
    def put_config(config_id):
        if not _valid_id(config_id):
            return _error(404, "not found")
        validated, error = _validate_payload(request.get_json(silent=True))
        if error:
            return _error(400, error)
        name, type_, content = validated
        plaintext = content.encode("utf-8")
        blob = crypto.encrypt(app.config["MASTER_KEY"], config_id, content)
        try:
            updated = db.update_config(
                g.db, g.user["id"], config_id, name, type_, blob,
                len(plaintext), hashlib.sha256(plaintext).hexdigest(),
            )
        except sqlite3.IntegrityError:
            return _error(409, "name already exists")
        if not updated:
            return _error(404, "not found")
        row = db.get_config(g.db, g.user["id"], config_id)
        return jsonify(_meta(row))

    @app.delete("/api/configs/<config_id>")
    def delete_config(config_id):
        if not _valid_id(config_id):
            return _error(404, "not found")
        if not db.delete_config(g.db, g.user["id"], config_id):
            return _error(404, "not found")
        return jsonify(ok=True)

    return app


if os.environ.get("SYNC_DB") and os.environ.get("SYNC_KEY"):
    app = create_app(
        os.environ["SYNC_DB"],
        os.environ["SYNC_KEY"],
        int(os.environ.get("SYNC_TOKEN_TTL_DAYS", "30")),
    )
