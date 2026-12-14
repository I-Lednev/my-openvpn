# Config sync server

Deployed at `https://chat.l-chat.ru/vpn-sync` on `132.243.21.229`.

## Layout

```
/opt/myvpn-sync/
  venv/            Python env (flask, gunicorn, cryptography)
  app.py crypto.py db.py manage.py
  requirements.txt
  data/sync.db     SQLite (0600, owner myvpn-sync)
  data/master.key  AES-256-GCM key (0600, owner myvpn-sync)
  backups/         daily DB+key archives (0700, owner myvpn-sync)
```

## First deploy

```bash
useradd --system --home /opt/myvpn-sync --shell /usr/sbin/nologin myvpn-sync || true
install -d -o root -g root -m 755 /opt/myvpn-sync
# copy app.py crypto.py db.py manage.py requirements.txt
python3 -m venv /opt/myvpn-sync/venv
/opt/myvpn-sync/venv/bin/pip install -r /opt/myvpn-sync/requirements.txt
install -d -o myvpn-sync -g myvpn-sync -m 700 /opt/myvpn-sync/data /opt/myvpn-sync/backups
/opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py init
# non-interactive seed (password is the user's, never commit it)
SYNC_PASSWORD='<password>' /opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py create-user Ivan
install -m 644 /opt/myvpn-sync/myvpn-sync.service /etc/systemd/system/myvpn-sync.service
systemctl daemon-reload
systemctl enable --now myvpn-sync
curl -fsS http://127.0.0.1:8092/api/health
```

## nginx

Back up `/etc/nginx/sites-available/cleanlink` first. In the
`chat.l-chat.ru` TLS server block, add before `location /`:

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

Install `nginx-vpn-sync.conf` as `/etc/nginx/conf.d/vpn-sync-ratelimit.conf`,
then `nginx -t && systemctl reload nginx`.

## Verify

```bash
curl -fsS https://chat.l-chat.ru/vpn-sync/api/health
# login, upload, list, download, delete with curl; see the plan's Task 4.
```

## Backup and restore

`backup.sh` writes `data/sync.db` + `data/master.key` into
`/opt/myvpn-sync/backups/sync-YYYY-MM-DD.tgz` (0600) and keeps 14 days.
Restore: stop the service, extract the archive over `/opt/myvpn-sync`,
fix ownership (`myvpn-sync:myvpn-sync`, 0600 for the DB/key), start.

## Rollback

- nginx: restore the backed-up `sites-available/cleanlink`, `nginx -t`,
  `systemctl reload nginx`.
- service: `systemctl disable --now myvpn-sync`; the CleanLink app is unaffected.
- data: keep `/opt/myvpn-sync/data`; do not delete it during rollback.

## Password

Change with:

```bash
/opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py set-password Ivan
```

The password is never written to the repo or logs.
