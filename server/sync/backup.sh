#!/usr/bin/env bash
# Daily backup: consistent SQLite copy plus the master key.
# Run as root (cron). Archives are 0600 in /opt/myvpn-sync/backups.
set -euo pipefail
umask 077

BASE=/opt/myvpn-sync
STAMP=$(date +%F)
DB_COPY="$BASE/backups/sync-$STAMP.db"
ARCHIVE="$BASE/backups/sync-$STAMP.tgz"

mkdir -p "$BASE/backups"
python3 - "$BASE/data/sync.db" "$DB_COPY" <<'PY'
import sqlite3, sys
src, dst = sys.argv[1], sys.argv[2]
con = sqlite3.connect(src)
bak = sqlite3.connect(dst)
with bak:
    con.backup(bak)
bak.close()
con.close()
PY
tar -C "$BASE" -czf "$ARCHIVE" data/master.key "backups/$(basename "$DB_COPY")"
chmod 600 "$ARCHIVE" "$DB_COPY"
find "$BASE/backups" -type f -mtime +14 -delete
