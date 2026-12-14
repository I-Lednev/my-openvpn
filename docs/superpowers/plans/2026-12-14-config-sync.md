# Config Sync (Server + Android) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add optional login-protected config sync to My OpenVPN: a small HTTPS service on our VPS, upload/download/delete from the Android app, while all local VPN features keep working without login.

**Architecture:** Flask + gunicorn service behind the existing nginx at `https://chat.l-chat.ru/vpn-sync`, SQLite storage, scrypt password hashing, hashed Bearer tokens, AES-256-GCM config encryption with a server master key. Android adds a separate `SyncActivity` and a `SyncClient`; `ProfileStore` gains an optional `remoteId`. The local mode remains the default and never requires a token.

**Tech Stack:** Python 3.13, Flask 3, gunicorn, `cryptography`, SQLite; Android Java 17 (no AndroidX), `HttpsURLConnection`, `org.json`; PowerShell build script; nginx + systemd on Debian 13.

**Spec:** `docs/superpowers/specs/2026-12-14-config-sync-design.md`

## Global Constraints

- Apps must work fully without login; login is only for the «Синхронизация» screen.
- Server URL: `https://chat.l-chat.ru/vpn-sync`; HTTPS only in the client.
- Login `Ivan`; password is provided by the user, never stored in the repo, never logged, never echoed by scripts.
- Configs are encrypted at rest with AES-256-GCM; DB stores only ciphertext.
- Max plaintext config: 2 MiB; max HTTP body: 6 MiB.
- Config names are unique per user, case-insensitive; duplicate → HTTP 409.
- `PUT /configs/<id>` is update-only; missing id → 404.
- Android: minSdk 33, targetSdk 34, Java 17, programmatic UI, no AndroidX.
- Sync never changes the active profile automatically.
- License: GPL-3.0-only.
- Do not break CleanLink at `chat.l-chat.ru/`; all nginx changes are additive and tested with `nginx -t`.

## Review Focus

These are the failure modes most likely to hurt a real user; each gets a test in the task that owns the code.

1. Starting the app without a token still lets the user import a profile, connect OpenVPN/AWG, and use split tunneling.
2. A config's plaintext never appears in `sync.db`, logs, or an unauthenticated response.
3. Uploading a profile whose `remoteId` was deleted elsewhere re-links via POST instead of dead-ending on 404.
4. Duplicate names (server-side and local) do not overwrite or silently duplicate profiles.
5. An `http://` URL, an oversized config, and an unreachable server produce a readable error, not a crash or a cleartext password.

---

### Task 1: Server crypto primitives

**Files:**
- Create: `server/sync/crypto.py`
- Create: `server/sync/tests/test_crypto.py`
- Create: `server/sync/requirements.txt`
- Create: `server/sync/requirements-dev.txt`

**Interfaces:**
- Produces:
  - `hash_password(password: str) -> str` — format `scrypt$32768$8$1$<salt_b64>$<hash_b64>`
  - `verify_password(password: str, stored: str) -> bool`
  - `load_or_create_key(path: str) -> bytes` — 32 raw bytes, file mode `0600`
  - `encrypt(key: bytes, config_id: str, plaintext: str) -> bytes` — `nonce(12) + ciphertext`, AAD=`config_id`
  - `decrypt(key: bytes, config_id: str, blob: bytes) -> str`

- [ ] **Step 1: Write the failing tests**

```python
# server/sync/tests/test_crypto.py
import os
import pytest
from crypto import (hash_password, verify_password, load_or_create_key,
                    encrypt, decrypt)

def test_password_hash_roundtrip():
    h = hash_password("test-password")
    assert h.startswith("scrypt$32768$8$1$")
    assert verify_password("test-password", h)
    assert not verify_password("wrong", h)

def test_encrypt_decrypt_roundtrip(tmp_path):
    key = load_or_create_key(str(tmp_path / "master.key"))
    assert len(key) == 32
    blob = encrypt(key, "cfg-1", "client\nremote 1.2.3.4 1194\n")
    assert b"remote 1.2.3.4" not in blob
    assert decrypt(key, "cfg-1", blob).startswith("client")

def test_wrong_key_or_tamper_fails(tmp_path):
    key = load_or_create_key(str(tmp_path / "master.key"))
    other = os.urandom(32)
    blob = encrypt(key, "cfg-1", "secret")
    with pytest.raises(Exception):
        decrypt(other, "cfg-1", blob)
    with pytest.raises(Exception):
        decrypt(key, "cfg-1", blob[:-1] + bytes([blob[-1] ^ 1]))

def test_wrong_aad_fails(tmp_path):
    key = load_or_create_key(str(tmp_path / "master.key"))
    blob = encrypt(key, "cfg-1", "secret")
    with pytest.raises(Exception):
        decrypt(key, "cfg-2", blob)
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `python -m pytest server/sync/tests/test_crypto.py -q`
Expected: FAIL with `ModuleNotFoundError: No module named 'crypto'` or missing functions.

- [ ] **Step 3: Implement `server/sync/crypto.py`**

Use `hashlib.scrypt` with `n=2**15, r=8, p=1, dklen=32`, 16-byte salt, base64. Use `cryptography.hazmat.primitives.ciphers.aead.AESGCM` with a 12-byte random nonce and AAD set to `config_id.encode()`. `load_or_create_key` creates the parent directory, writes 32 random bytes with mode `0600` if absent, and returns the bytes.

- [ ] **Step 4: Add dependency files**

```
# requirements.txt
flask==3.1.*
gunicorn==23.*
cryptography==46.*

# requirements-dev.txt
-r requirements.txt
pytest==8.*
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `python -m pytest server/sync/tests/test_crypto.py -q`
Expected: `4 passed`.

- [ ] **Step 6: Commit**

```bash
git add server/sync/crypto.py server/sync/tests/test_crypto.py server/sync/requirements.txt server/sync/requirements-dev.txt
git commit -m "feat(sync): add password hashing and config encryption"
```

---

### Task 2: Server SQLite layer

**Files:**
- Create: `server/sync/db.py`
- Create: `server/sync/tests/test_db.py`

**Interfaces:**
- Consumes: `crypto.hash_password`, `crypto.verify_password`.
- Produces:
  - `connect(db_path: str) -> sqlite3.Connection` — WAL, foreign keys, `busy_timeout=5000`
  - `init_db(conn) -> None`
  - `create_user(conn, username: str, password: str) -> int`
  - `set_password(conn, username: str, password: str) -> None`
  - `issue_token(conn, user_id: int, ttl_days: int = 30) -> tuple[str, str]` — raw token + ISO expiry
  - `user_for_token(conn, token: str) -> sqlite3.Row | None`
  - `revoke_token(conn, token: str) -> None`
  - `create_config(conn, user_id, config_id, name, type_, content_enc, size, sha256) -> None`
  - `list_configs(conn, user_id) -> list[sqlite3.Row]`
  - `get_config(conn, user_id, config_id) -> sqlite3.Row | None`
  - `update_config(conn, user_id, config_id, name, type_, content_enc, size, sha256) -> bool`
  - `delete_config(conn, user_id, config_id) -> bool`

- [ ] **Step 1: Write the failing tests**

```python
# server/sync/tests/test_db.py
import sqlite3
import pytest
from db import (connect, init_db, create_user, set_password, issue_token,
                user_for_token, revoke_token, create_config, list_configs,
                get_config, update_config, delete_config)

@pytest.fixture
def conn(tmp_path):
    c = connect(str(tmp_path / "test.db"))
    init_db(c)
    return c

def test_user_and_token(conn):
    uid = create_user(conn, "Ivan", "test-password")
    token, expires = issue_token(conn, uid)
    row = user_for_token(conn, token)
    assert row["username"] == "Ivan"
    revoke_token(conn, token)
    assert user_for_token(conn, token) is None

def test_config_crud_and_unique_name(conn):
    uid = create_user(conn, "Ivan", "test-password")
    create_config(conn, uid, "id-1", "home", "ovpn", b"x", 1, "h")
    assert len(list_configs(conn, uid)) == 1
    assert get_config(conn, uid, "id-1")["name"] == "home"
    assert update_config(conn, uid, "id-1", "new", "awg", b"y", 1, "h2")
    assert get_config(conn, uid, "id-1")["type"] == "awg"
    assert delete_config(conn, uid, "id-1")
    assert get_config(conn, uid, "id-1") is None

def test_config_name_unique_per_user(conn):
    a = create_user(conn, "Ivan", "pw")
    b = create_user(conn, "Other", "pw")
    create_config(conn, a, "id-1", "Home", "ovpn", b"x", 1, "h")
    with pytest.raises(sqlite3.IntegrityError):
        create_config(conn, a, "id-2", "home", "ovpn", b"x", 1, "h")
    create_config(conn, b, "id-3", "home", "ovpn", b"x", 1, "h")  # other user ok
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `python -m pytest server/sync/tests/test_db.py -q`
Expected: FAIL, `db` module missing.

- [ ] **Step 3: Implement `server/sync/db.py`**

Create the schema from the spec; `configs` has `UNIQUE(user_id, name COLLATE NOCASE)`. Store token SHA-256 hex only. `user_for_token` deletes expired rows before lookup. All queries parameterized.

- [ ] **Step 4: Run tests to verify they pass**

Run: `python -m pytest server/sync/tests/test_db.py -q`
Expected: `3 passed`.

- [ ] **Step 5: Commit**

```bash
git add server/sync/db.py server/sync/tests/test_db.py
git commit -m "feat(sync): add SQLite users, tokens and configs"
```

---

### Task 3: Server HTTP API

**Files:**
- Create: `server/sync/app.py`
- Create: `server/sync/manage.py`
- Create: `server/sync/tests/test_api.py`

**Interfaces:**
- Consumes: `crypto`, `db`.
- Produces:
  - `create_app(db_path: str, key_path: str, token_ttl_days: int = 30) -> flask.Flask`
  - `app` module-level instance for gunicorn, configured from `SYNC_DB` / `SYNC_KEY`.
  - Routes exactly as in spec §4.
  - `manage.py init`, `create-user`, `set-password`, `list-users`.

- [ ] **Step 1: Write the failing API tests**

```python
# server/sync/tests/test_api.py
import json
import pytest
from app import create_app
from db import connect, init_db, create_user

@pytest.fixture
def client(tmp_path):
    db = str(tmp_path / "sync.db")
    key = str(tmp_path / "master.key")
    c = connect(db); init_db(c); create_user(c, "Ivan", "test-password"); c.close()
    app = create_app(db, key, 30)
    app.config.update(TESTING=True)
    return app.test_client()

def login(client, password="test-password"):
    r = client.post("/api/login", json={"username": "Ivan", "password": password})
    return r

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
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `python -m pytest server/sync/tests/test_api.py -q`
Expected: FAIL, `app` module missing.

- [ ] **Step 3: Implement `app.py`**

Flask app with `MAX_CONTENT_LENGTH = 6 * 1024 * 1024`, JSON error handlers for 400/401/404/409/413/500. `before_request` validates Bearer tokens for `/api/configs*` and `/api/logout`; `/api/login` and `/api/health` are public. Validate `type` and lengths; reject non-UUID ids; encrypt before insert/update. Login uses `verify_password`; issue token via `db.issue_token`. Return raw token only in the login response. No config content or token in logs.

- [ ] **Step 4: Implement `manage.py`**

Subcommands:
- `init` — create dirs, key, DB.
- `create-user <name>` — reads password from stdin via `getpass`; if stdin is not a TTY, reads `SYNC_PASSWORD` from the environment. Calls `db.create_user`.
- `set-password <name>` — same password input rules; calls `db.set_password`.
- `list-users`.
Never print the password or include it in argv.

- [ ] **Step 5: Run tests to verify they pass**

Run: `python -m pytest server/sync/tests -q`
Expected: all tests pass (`crypto`, `db`, `api`).

- [ ] **Step 6: Commit**

```bash
git add server/sync/app.py server/sync/manage.py server/sync/tests/test_api.py
git commit -m "feat(sync): add authenticated config sync API"
```

---

### Task 4: Deploy to the VPS and verify over HTTPS

**Files:**
- Create: `server/sync/myvpn-sync.service`
- Create: `server/sync/nginx-vpn-sync.conf`
- Create: `server/sync/backup.sh`
- Create: `server/sync/README.md`
- Modify: `/etc/nginx/sites-available/cleanlink` on the VPS (add one `location`)
- Create: `/etc/nginx/conf.d/vpn-sync-ratelimit.conf` on the VPS

**Interfaces:**
- Consumes: the code from Tasks 1–3.
- Produces: `https://chat.l-chat.ru/vpn-sync/api/*` live; `myvpn-sync.service`; daily backup timer.

- [ ] **Step 1: Add deployment files**

`myvpn-sync.service`:
```ini
[Unit]
Description=My OpenVPN config sync
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=myvpn-sync
Group=myvpn-sync
WorkingDirectory=/opt/myvpn-sync
Environment=SYNC_DB=/opt/myvpn-sync/data/sync.db
Environment=SYNC_KEY=/opt/myvpn-sync/data/master.key
ExecStart=/opt/myvpn-sync/venv/bin/gunicorn -w 2 -b 127.0.0.1:8092 app:app
Restart=always
RestartSec=3
NoNewPrivileges=true
PrivateTmp=true
PrivateDevices=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/opt/myvpn-sync/data /opt/myvpn-sync/backups
RestrictAddressFamilies=AF_INET AF_INET6 AF_UNIX

[Install]
WantedBy=multi-user.target
```

`nginx-vpn-sync.conf`:
```nginx
limit_req_zone $binary_remote_addr zone=vpn_sync:10m rate=5r/s;
limit_req_zone $binary_remote_addr zone=vpn_sync_login:10m rate=1r/s;
```

Add inside the `chat.l-chat.ru` 443 server block, before `location /`:
```nginx
location /vpn-sync/ {
    limit_req zone=vpn_sync burst=20 nodelay;
    client_max_body_size 6m;
    proxy_pass http://127.0.0.1:8092/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto https;
}
location /vpn-sync/api/login {
    limit_req zone=vpn_sync_login burst=5 nodelay;
    client_max_body_size 16k;
    proxy_pass http://127.0.0.1:8092/api/login;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
}
```

`backup.sh`: `sqlite3 data/sync.db ".backup 'backups/sync-$(date +%F).db'"`, then `tar czf backups/sync-$(date +%F).tgz` DB + `master.key`, `chmod 600`, keep 14 days. Add a daily cron entry.

`README.md`: exact deploy/restore/rollback commands, including the nginx backup and `nginx -t`.

- [ ] **Step 2: Deploy code and service**

On the VPS as root:
```bash
useradd --system --home /opt/myvpn-sync --shell /usr/sbin/nologin myvpn-sync || true
install -d -o root -g root -m 755 /opt/myvpn-sync
# copy app.py crypto.py db.py manage.py requirements*.txt README.md
python3 -m venv /opt/myvpn-sync/venv
/opt/myvpn-sync/venv/bin/pip install -r /opt/myvpn-sync/requirements.txt
install -d -o myvpn-sync -g myvpn-sync -m 700 /opt/myvpn-sync/data /opt/myvpn-sync/backups
/opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py init
# create Ivan; type the user-provided password at the prompt, never echo it
/opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py create-user Ivan
install -m 644 /opt/myvpn-sync/myvpn-sync.service /etc/systemd/system/myvpn-sync.service
systemctl daemon-reload
systemctl enable --now myvpn-sync
curl -fsS http://127.0.0.1:8092/api/health
```

- [ ] **Step 3: Add nginx location and reload**

Back up `/etc/nginx/sites-available/cleanlink`, insert the location blocks, install the rate-limit conf, then:
```bash
nginx -t
systemctl reload nginx
curl -fsS https://chat.l-chat.ru/vpn-sync/api/health
```

- [ ] **Step 4: End-to-end test from Windows**

Use `curl.exe`; do not print the token/password in logs beyond the test command:
```powershell
$body = '{"username":"Ivan","password":"<password>"}'
$login = curl.exe -sS -X POST https://chat.l-chat.ru/vpn-sync/api/login -H "Content-Type: application/json" -d $body | ConvertFrom-Json
$h = @{ Authorization = "Bearer $($login.token)" }
# upload a test config, list, download, delete; assert content matches
```
Expected: login 200 with token; upload 201; list contains it; download content matches; delete 200; after delete GET returns 404. Remove the test config.

- [ ] **Step 5: Verify rate limit, redirect and restart**

- Send 10 wrong logins quickly; expect at least one `429`, then a correct login still works after the burst window.
- `curl -I http://chat.l-chat.ru/vpn-sync/api/health` → `301`/`308` to HTTPS (not a cleartext 200).
- `systemctl restart myvpn-sync`; health returns 200; a config uploaded before the restart is still listed and downloadable.

- [ ] **Step 6: Add backup cron and verify**

Install `backup.sh` as executable, add `/etc/cron.d/myvpn-sync-backup` (daily 04:15). Run it once, verify the archive exists and is `0600`, and that `sqlite3 .backup` is valid.

- [ ] **Step 7: Commit deployment files**

```bash
git add server/sync/myvpn-sync.service server/sync/nginx-vpn-sync.conf server/sync/backup.sh server/sync/README.md
git commit -m "feat(sync): add VPS deployment, nginx and backup"
```

---

### Task 5: Android `ProfileStore` remote id

**Files:**
- Modify: `android/java/com/myopenvpn/app/ProfileStore.java`

**Interfaces:**
- Produces:
  - `Profile.remoteId` (String, `""` when local)
  - `ProfileStore.findByRemoteId(Context, String) -> Profile | null`
  - `ProfileStore.upsertFromRemote(Context, String remoteId, String name, String type, String config) -> Profile`
  - `ProfileStore.clearRemoteId(Context, String remoteId) -> void`
- JSON key `remote_id`; old records read as `""`.

- [ ] **Step 1: Add the field and methods**

Add `remoteId` to the constructor, `readList`, `writeList`, and `add`. `upsertFromRemote`: find by `remoteId`; if found, update `name`, `type`, `config`; else `add` with `uniqueName` and set `remoteId`. `clearRemoteId`: set to `""` for matching profiles. Preserve the active profile. This class needs Android `Context`/`SharedPreferences`, so there is no JVM unit test; compilation and the Task 7 checklist are the verification.

- [ ] **Step 2: Compile**

Run: `powershell -File .\build.ps1`.
Expected: APK builds with no Java errors.

- [ ] **Step 3: Commit**

```bash
git add android/java/com/myopenvpn/app/ProfileStore.java
git commit -m "feat(android): link profiles to remote sync ids"
```

---

### Task 6: Android sync client

**Files:**
- Create: `android/java/com/myopenvpn/app/SyncClient.java`
- Create: `android/java/com/myopenvpn/app/SyncStore.java`
- Create: `tools/SyncUrlTest.java`
- Modify: `android/AndroidManifest.xml` only if a network-security exception is needed (not expected)

**Interfaces:**
- Produces:
  - `SyncStore.server(Context)`, `setServer`, `username`, `token`, `setSession`, `clear`, `loggedIn`
  - `SyncClient.RemoteConfig {id,name,type,content,updatedAt,size}`
  - `SyncClient.Session {token,expiresAt}`
  - `SyncClient.login(server,user,pass) -> Session`
  - `SyncClient.list(server,token) -> List<RemoteConfig>`
  - `SyncClient.download(server,token,id) -> RemoteConfig`
  - `SyncClient.upload(server,token,name,type,content,remoteId) -> String` (new/updated id)
  - `SyncClient.delete(server,token,id) -> void`
  - `SyncClient.logout(server,token) -> void`
  - `SyncClient.SyncException` with `code` (401, 404, 409, 413, 429, network)

- [ ] **Step 1: Write the failing URL test**

```java
// tools/SyncUrlTest.java
public class SyncUrlTest {
  public static void main(String[] a) {
    check(SyncClient.normalizeServer("https://chat.l-chat.ru/vpn-sync").equals("https://chat.l-chat.ru/vpn-sync"));
    check(SyncClient.normalizeServer("https://chat.l-chat.ru/vpn-sync/").equals("https://chat.l-chat.ru/vpn-sync"));
    try { SyncClient.normalizeServer("http://chat.l-chat.ru/vpn-sync"); throw new AssertionError("http allowed"); }
    catch (IllegalArgumentException expected) {}
    System.out.println("Sync URL: OK");
  }
  static void check(boolean b) { if (!b) throw new AssertionError(); }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `javac -d out ... SyncClient.java SyncUrlTest.java` (without Android runtime; only `normalizeServer` is pure).
Expected: FAIL, `SyncClient` missing.

- [ ] **Step 3: Implement `SyncStore` and `SyncClient`**

`normalizeServer` trims, requires `https://`, strips trailing `/`. HTTP methods use `HttpsURLConnection`, 15 s timeouts, `Content-Type: application/json`, `Authorization: Bearer`. Parse with `org.json`. On 401 clear token via `SyncStore`; on 409/413/429 throw `SyncException` with the server message. `upload` uses PUT if `remoteId` non-empty, and on 404 performs POST and returns the new id. `SyncStore.loggedIn` returns false and clears the session when `token` is empty or `token_expires` is in the past.

- [ ] **Step 4: Run URL test and build**

Run: `java SyncUrlTest`; then `powershell -File .\build.ps1`.
Expected: URL test OK; APK builds.

- [ ] **Step 5: Commit**

```bash
git add android/java/com/myopenvpn/app/SyncClient.java android/java/com/myopenvpn/app/SyncStore.java tools/SyncUrlTest.java
git commit -m "feat(android): add config sync HTTP client"
```

---

### Task 7: Android «Синхронизация» screen

**Files:**
- Create: `android/java/com/myopenvpn/app/SyncActivity.java`
- Modify: `android/java/com/myopenvpn/app/MainActivity.java`
- Modify: `android/AndroidManifest.xml`
- Modify: `android/java/com/myopenvpn/app/Ui.java` only if a helper is missing

**Interfaces:**
- Consumes: `SyncClient`, `SyncStore`, `ProfileStore`, `Ui`.
- Produces: an activity that never blocks local use; a settings card «Синхронизация» in `MainActivity`.

- [ ] **Step 1: Add the activity and manifest entry**

`SyncActivity` is `exported=false`, label «Синхронизация». In `MainActivity`, add a settings card titled «Синхронизация» after «Автопереподключение»; its summary is «Не настроена» or `Ivan · подключено`; tapping opens the activity.

- [ ] **Step 2: Build the screen**

Top: server URL, username (`Ivan` pre-filled as a hint/value), password, «Войти»; if logged in: «Вы вошли как Ivan», «Выйти». Then two sections:
- «Локальные профили»: each with name, «OpenVPN»/«AmneziaWG», button «На сервер».
- «На сервере»: each with name, type, date, «Скачать», «Удалить», plus «Обновить».
All network calls run in a background thread; UI updates via `runOnUiThread`; errors are shown in a status `TextView`/`Toast`.

- [ ] **Step 3: Wire upload/download/delete**

Upload: use profile.remoteId if present, else POST; on 404 POST again; save the returned id via `ProfileStore`. Download: `ProfileStore.upsertFromRemote`; never change active profile. Delete: confirm; `SyncClient.delete`; `ProfileStore.clearRemoteId`; refresh. «Выйти»: best-effort `SyncClient.logout`, then `SyncStore.clear`. Login failure 401/429 shows readable text; no crash.

- [ ] **Step 4: Build and static verify**

Run: `powershell -File .\build.ps1`; `powershell -File .\tools\verify.ps1`.
Expected: APK builds; verify passes. Add checks to `verify.ps1` for `com/myopenvpn/app/SyncActivity` in the manifest/dex.

- [ ] **Step 5: Manual checklist on a device (or emulator)**

- Start app with no token: import `phone.ovpn`, connect, split tunneling works.
- Open «Синхронизация», login `Ivan`.
- Upload a profile; see it on the server list.
- Delete the local profile, download it back from the server; it reappears with the same engine label.
- Delete on the server; the local `remoteId` clears.
- Delete a config on the server, then use «На сервер» on the local profile that still has that `remoteId`: it re-links via POST and appears on the server again (no dead end).
- Turn off Wi-Fi / stop the service: the app shows an error but local VPN still works.

- [ ] **Step 6: Commit**

```bash
git add android/java/com/myopenvpn/app/SyncActivity.java android/java/com/myopenvpn/app/MainActivity.java android/AndroidManifest.xml android/java/com/myopenvpn/app/Ui.java
git commit -m "feat(android): add optional config sync screen"
```

---

### Task 8: Version 1.4, release, and end-to-end

**Files:**
- Modify: `version.txt` → `5` / `1.4`
- Modify: `android/AndroidManifest.xml` → versionCode 5, versionName 1.4
- Modify: `README.md`, `NOTICE` if needed
- Modify: `tools/verify.ps1` to check sync classes

- [ ] **Step 1: Bump version and build**

```powershell
# version.txt: 5 then 1.4
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\verify.ps1
```
Expected: build exit 0; `ALL CHECKS PASSED`.

- [ ] **Step 2: End-to-end with the live server**

Use `curl.exe` from Windows to login/upload/list/download/delete; verify a config uploaded via one client can be downloaded with a second login/token. Confirm `sync.db` does not contain the plaintext marker. Confirm `http://` is rejected by `SyncClient.normalizeServer`.

- [ ] **Step 3: Publish**

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\publish.ps1
```
Expected: release `v1.4`, asset `My-OpenVPN-1.4.apk`.

- [ ] **Step 4: Commit/tag verification**

Confirm `git status` clean, release asset exists, and the server health endpoint returns `{"ok":true}`.

---

## Follow-up (separate plan)

PC client: two engines, per-app `IP_UNICAST_IF` hook, same sync API and screen. The sync API and Android client must be live and verified first.
