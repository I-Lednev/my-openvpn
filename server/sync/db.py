"""SQLite persistence for the sync service."""

import hashlib
import secrets
import sqlite3
from datetime import datetime, timedelta, timezone

from crypto import hash_password

SCHEMA = """
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS tokens (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    last_used_at TEXT
);
CREATE TABLE IF NOT EXISTS configs (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    name_key TEXT NOT NULL,
    type TEXT NOT NULL,
    content_enc BLOB NOT NULL,
    size INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_tokens_user ON tokens(user_id);
"""


def _now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def _token_hash(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def connect(db_path: str) -> sqlite3.Connection:
    conn = sqlite3.connect(db_path, timeout=5.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    conn.execute("PRAGMA busy_timeout = 5000")
    return conn


def init_db(conn: sqlite3.Connection) -> None:
    conn.executescript(SCHEMA)
    conn.execute("DROP INDEX IF EXISTS idx_configs_user_name")
    cols = {row["name"] for row in conn.execute("PRAGMA table_info(configs)")}
    if "name_key" not in cols:
        conn.execute("ALTER TABLE configs ADD COLUMN name_key TEXT")
        for row in conn.execute("SELECT id, name FROM configs").fetchall():
            conn.execute(
                "UPDATE configs SET name_key=? WHERE id=?",
                (row["name"].casefold(), row["id"]),
            )
    conn.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_configs_user_name_key "
        "ON configs(user_id, name_key)"
    )
    conn.commit()


def create_user(conn: sqlite3.Connection, username: str, password: str) -> int:
    cur = conn.execute(
        "INSERT INTO users(username, password_hash, created_at) VALUES (?,?,?)",
        (username, hash_password(password), _now()),
    )
    conn.commit()
    return int(cur.lastrowid)


def set_password(conn: sqlite3.Connection, username: str, password: str) -> None:
    row = conn.execute(
        "SELECT id FROM users WHERE username=?", (username,)
    ).fetchone()
    if row is None:
        raise KeyError(username)
    conn.execute("DELETE FROM tokens WHERE user_id=?", (row["id"],))
    conn.execute(
        "UPDATE users SET password_hash=? WHERE id=?",
        (hash_password(password), row["id"]),
    )
    conn.commit()


def issue_token(conn: sqlite3.Connection, user_id: int, ttl_days: int = 30):
    token = secrets.token_urlsafe(32)
    now = datetime.now(timezone.utc)
    expires = (now + timedelta(days=ttl_days)).isoformat(
        timespec="seconds"
    ).replace("+00:00", "Z")
    conn.execute(
        "INSERT INTO tokens(token_hash, user_id, created_at, expires_at) VALUES (?,?,?,?)",
        (_token_hash(token), user_id, _now(), expires),
    )
    conn.commit()
    return token, expires


def user_for_token(conn: sqlite3.Connection, token: str):
    if not token:
        return None
    token_hash = _token_hash(token)
    now = _now()
    conn.execute("DELETE FROM tokens WHERE expires_at <= ?", (now,))
    row = conn.execute(
        "SELECT u.* FROM tokens t JOIN users u ON u.id = t.user_id "
        "WHERE t.token_hash = ? AND t.expires_at > ?",
        (token_hash, now),
    ).fetchone()
    if row is not None:
        conn.execute(
            "UPDATE tokens SET last_used_at=? WHERE token_hash=?",
            (now, token_hash),
        )
        conn.commit()
    return row


def revoke_token(conn: sqlite3.Connection, token: str) -> None:
    conn.execute("DELETE FROM tokens WHERE token_hash=?", (_token_hash(token),))
    conn.commit()


def create_config(conn, user_id: int, config_id: str, name: str, type_: str,
                  content_enc: bytes, size: int, sha256: str) -> None:
    now = _now()
    conn.execute(
        "INSERT INTO configs(id, user_id, name, name_key, type, content_enc, size, "
        "sha256, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
        (config_id, user_id, name, name.casefold(), type_, content_enc, size,
         sha256, now, now),
    )
    conn.commit()


def list_configs(conn: sqlite3.Connection, user_id: int):
    return conn.execute(
        "SELECT id, name, type, size, created_at, updated_at FROM configs "
        "WHERE user_id=? ORDER BY updated_at DESC, name COLLATE NOCASE",
        (user_id,),
    ).fetchall()


def get_config(conn: sqlite3.Connection, user_id: int, config_id: str):
    return conn.execute(
        "SELECT * FROM configs WHERE user_id=? AND id=?",
        (user_id, config_id),
    ).fetchone()


def update_config(conn, user_id: int, config_id: str, name: str, type_: str,
                  content_enc: bytes, size: int, sha256: str) -> bool:
    cur = conn.execute(
        "UPDATE configs SET name=?, name_key=?, type=?, content_enc=?, size=?, "
        "sha256=?, updated_at=? WHERE user_id=? AND id=?",
        (name, name.casefold(), type_, content_enc, size, sha256, _now(),
         user_id, config_id),
    )
    conn.commit()
    return cur.rowcount > 0


def config_stats(conn: sqlite3.Connection, user_id: int):
    return conn.execute(
        "SELECT COUNT(*) AS count, COALESCE(SUM(size), 0) AS bytes "
        "FROM configs WHERE user_id=?",
        (user_id,),
    ).fetchone()


def delete_config(conn: sqlite3.Connection, user_id: int, config_id: str) -> bool:
    cur = conn.execute(
        "DELETE FROM configs WHERE user_id=? AND id=?",
        (user_id, config_id),
    )
    conn.commit()
    return cur.rowcount > 0
