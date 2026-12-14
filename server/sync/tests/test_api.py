import pytest

from app import create_app
from crypto import load_or_create_key
from db import connect, init_db, create_user


@pytest.fixture
def client(tmp_path):
    db = str(tmp_path / "sync.db")
    key_path = tmp_path / "master.key"
    if key_path.exists():
        key_path.unlink()
    key = str(key_path)
    load_or_create_key(key)
    c = connect(db)
    init_db(c)
    create_user(c, "Ivan", "test-password")
    c.close()
    app = create_app(db, key, 30)
    app.config.update(TESTING=True)
    return app.test_client()


def login(client, password="test-password"):
    return client.post("/api/login", json={"username": "Ivan", "password": password})


def auth(client):
    r = login(client)
    return {"Authorization": "Bearer " + r.get_json()["token"]}


def test_health(client):
    assert client.get("/api/health").get_json()["ok"] is True


def test_login_and_auth_required(client):
    assert login(client, "bad").status_code == 401
    assert client.get("/api/configs").status_code == 401
    assert client.get("/api/configs", headers=auth(client)).status_code == 200


def test_upload_list_download_delete(client):
    h = auth(client)
    r = client.post("/api/configs", headers=h, json={
        "name": "Home", "type": "ovpn", "content": "client\nremote 1.2.3.4 1194\n"})
    assert r.status_code == 201
    cid = r.get_json()["id"]
    assert any(x["id"] == cid for x in client.get("/api/configs", headers=h).get_json())
    d = client.get(f"/api/configs/{cid}", headers=h).get_json()
    assert d["content"].startswith("client")
    assert client.delete(f"/api/configs/{cid}", headers=h).status_code == 200
    assert client.get(f"/api/configs/{cid}", headers=h).status_code == 404


def test_validation_and_unique_name(client):
    h = auth(client)
    assert client.post("/api/configs", headers=h, json={
        "name": "x", "type": "bad", "content": "x"}).status_code == 400
    assert client.post("/api/configs", headers=h, json={
        "name": "x", "type": "ovpn", "content": "x"}).status_code == 201
    assert client.post("/api/configs", headers=h, json={
        "name": "X", "type": "ovpn", "content": "y"}).status_code == 409


def test_put_missing_is_404(client):
    h = auth(client)
    assert client.put("/api/configs/00000000-0000-4000-8000-000000000000",
                      headers=h, json={"name": "x", "type": "ovpn",
                                       "content": "x"}).status_code == 404


def test_oversized_content_is_rejected(client):
    h = auth(client)
    r = client.post("/api/configs", headers=h, json={
        "name": "big", "type": "ovpn", "content": "x" * (2 * 1024 * 1024 + 1)})
    assert r.status_code in (400, 413)


def test_content_is_encrypted_at_rest(client, tmp_path):
    h = auth(client)
    body = "PRIVATE-KEY-MARKER-123"
    client.post("/api/configs", headers=h, json={
        "name": "secret", "type": "ovpn", "content": body})
    raw = b""
    for suffix in ("", "-wal", "-shm"):
        p = tmp_path / ("sync.db" + suffix)
        if p.exists():
            raw += p.read_bytes()
    assert body.encode() not in raw


def test_cyrillic_names_are_case_insensitive(client):
    h = auth(client)
    assert client.post("/api/configs", headers=h, json={
        "name": "Дом", "type": "ovpn", "content": "x"}).status_code == 201
    assert client.post("/api/configs", headers=h, json={
        "name": "дом", "type": "ovpn", "content": "y"}).status_code == 409


def test_logout_revokes_token(client):
    h = auth(client)
    assert client.get("/api/configs", headers=h).status_code == 200
    assert client.post("/api/logout", headers=h).status_code == 200
    assert client.get("/api/configs", headers=h).status_code == 401


def test_config_limit(client):
    h = auth(client)
    for i in range(100):
        r = client.post("/api/configs", headers=h, json={
            "name": "cfg-%d" % i, "type": "ovpn", "content": "x"})
        assert r.status_code == 201, (i, r.status_code, r.get_json())
    r = client.post("/api/configs", headers=h, json={
        "name": "cfg-100", "type": "ovpn", "content": "x"})
    assert r.status_code == 409


def test_app_refuses_missing_key(tmp_path):
    db = str(tmp_path / "sync.db")
    c = connect(db); init_db(c); c.close()
    with pytest.raises(FileNotFoundError):
        create_app(db, str(tmp_path / "missing.key"), 30)
