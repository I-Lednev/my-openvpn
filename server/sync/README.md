# Config sync server

Deployed at `https://chat.l-chat.ru/vpn-sync` on `132.243.21.229`.

## Layout

```
/opt/myvpn-sync/
  venv/            Python env (flask, gunicorn, cryptography)
  app.py crypto.py db.py manage.py
  requirements.txt
  myvpn-sync.service
  nginx-vpn-sync.conf
  backup.sh
  data/sync.db     SQLite (0600, owner myvpn-sync)
  data/master.key  AES-256-GCM key (0600, owner myvpn-sync)
  backups/         daily archives (0700, root)
```

## First deploy

```bash
useradd --system --home /opt/myvpn-sync --shell /usr/sbin/nologin myvpn-sync || true
install -d -o root -g root -m 755 /opt/myvpn-sync
# copy app.py crypto.py db.py manage.py requirements.txt
#      myvpn-sync.service nginx-vpn-sync.conf backup.sh
python3 -m venv /opt/myvpn-sync/venv
/opt/myvpn-sync/venv/bin/pip install -r /opt/myvpn-sync/requirements.txt
install -d -o myvpn-sync -g myvpn-sync -m 700 /opt/myvpn-sync/data /opt/myvpn-sync/backups
chmod 755 /opt/myvpn-sync/backup.sh

# init and seed as the service user, so key/DB are owned correctly
runuser -u myvpn-sync -- /opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py init
runuser -u myvpn-sync -- env SYNC_PASSWORD='<password>' \
  /opt/myvpn-sync/venv/bin/python /opt/myvpn-sync/manage.py create-user Ivan
chown -R myvpn-sync:myvpn-sync /opt/myvpn-sync/data
chmod 600 /opt/myvpn-sync/data/sync.db /opt/myvpn-sync/data/master.key

install -m 644 /opt/myvpn-sync/myvpn-sync.service /etc/systemd/system/myvpn-sync.service
systemctl daemon-reload
systemctl enable --now myvpn-sync
curl -fsS http://127.0.0.1:8092/api/health
```

Never commit the real password. Use `manage.py set-password` to rotate it;
that also revokes all issued tokens.

## nginx

Back up `/etc/nginx/sites-available/cleanlink` first. In the
`chat.l-chat.ru` TLS server block, add before `location /`:

```nginx
location /vpn-sync/ {
    limit_req zone=vpn_sync burst=20 nodelay;
    limit_req_status 429;
    client_max_body_size 6m;
    proxy_pass http://127.0.0.1:8092/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto https;
}
location /vpn-sync/api/login {
    limit_req zone=vpn_sync_login burst=5 nodelay;
    limit_req_status 429;
    client_max_body_size 16k;
    proxy_pass http://127.0.0.1:8092/api/login;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
}
```

Install `nginx-vpn-sync.conf` as `/etc/nginx/conf.d/vpn-sync-ratelimit.conf`
(zone definitions only), then `nginx -t && systemctl reload nginx`.

## Backup

Install the daily timer:

```bash
install -m 644 /opt/myvpn-sync/backup.sh /opt/myvpn-sync/backup.sh
printf '15 4 * * * root /opt/myvpn-sync/backup.sh >/var/log/myvpn-sync-backup.log 2>&1\n' \
  > /etc/cron.d/myvpn-sync-backup
chmod 644 /etc/cron.d/myvpn-sync-backup
/opt/myvpn-sync/backup.sh
ls -l /opt/myvpn-sync/backups
```

Each archive contains `data/sync.db` and `data/master.key` (0600, 14-day
retention). Test a restore on a throwaway copy at least once.

## Restore

```bash
systemctl stop myvpn-sync
tar -C /opt/myvpn-sync -xzf /opt/myvpn-sync/backups/sync-YYYY-MM-DD.tgz
chown -R myvpn-sync:myvpn-sync /opt/myvpn-sync/data
chmod 600 /opt/myvpn-sync/data/sync.db /opt/myvpn-sync/data/master.key
systemctl start myvpn-sync
curl -fsS https://chat.l-chat.ru/vpn-sync/api/health
```

The service must fail to start if `master.key` is missing; do not generate a
new key for an existing database.

## Rollback

- nginx: restore the backed-up `sites-available/cleanlink`, `nginx -t`,
  `systemctl reload nginx`.
- service: `systemctl disable --now myvpn-sync`; CleanLink is unaffected.
- data: keep `/opt/myvpn-sync/data`; do not delete it during rollback.

## Password

```bash
runuser -u myvpn-sync -- /opt/myvpn-sync/venv/bin/python \
  /opt/myvpn-sync/manage.py set-password Ivan
```

The password is never written to the repo or logs.
