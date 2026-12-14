import pytest

from app import create_app
from db import connect, init_db, create_user


@pytest.fixture
def client(tmp_path):
    db = str(tmp_path / "sync.db")
    key = str(tmp_path / "master.key")
    c = connect(db)
    init_db(c)
    create_user(c, "Ivan", "00001111")
    c.close()
    app = create_app(db, key, 30)
    app.config.update(TESTING=True)
    return app.test_client()


def login(client, password="00001111"):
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
