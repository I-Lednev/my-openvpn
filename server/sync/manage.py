"""Small admin CLI for the sync service."""

import argparse
import getpass
import os
import sqlite3
import sys

import crypto
import db

DEFAULT_DB = "/opt/myvpn-sync/data/sync.db"
DEFAULT_KEY = "/opt/myvpn-sync/data/master.key"


def _paths(args):
    return (
        args.db or os.environ.get("SYNC_DB", DEFAULT_DB),
        args.key or os.environ.get("SYNC_KEY", DEFAULT_KEY),
    )


def _read_password() -> str:
    if not sys.stdin.isatty():
        value = os.environ.get("SYNC_PASSWORD")
        if value:
            return value
        raise SystemExit("set SYNC_PASSWORD when stdin is not a TTY")
    first = getpass.getpass("Password: ")
    second = getpass.getpass("Repeat password: ")
    if first != second:
        raise SystemExit("passwords do not match")
    if not first:
        raise SystemExit("password must not be empty")
    return first


def cmd_init(args):
    db_path, key_path = _paths(args)
    os.makedirs(os.path.dirname(os.path.abspath(db_path)), exist_ok=True)
    crypto.load_or_create_key(key_path)
    conn = db.connect(db_path)
    db.init_db(conn)
    conn.close()
    print("initialized", db_path)


def cmd_create_user(args):
    db_path, _ = _paths(args)
    conn = db.connect(db_path)
    try:
        uid = db.create_user(conn, args.username, _read_password())
    except sqlite3.IntegrityError:
        raise SystemExit("user already exists")
    finally:
        conn.close()
    print("created user", args.username, "id", uid)


def cmd_set_password(args):
    db_path, _ = _paths(args)
    conn = db.connect(db_path)
    try:
        db.set_password(conn, args.username, _read_password())
    except KeyError:
        raise SystemExit("no such user")
    finally:
        conn.close()
    print("password updated for", args.username)


def cmd_list_users(args):
    db_path, _ = _paths(args)
    conn = db.connect(db_path)
    try:
        for row in conn.execute("SELECT id, username, created_at FROM users ORDER BY id"):
            print(row["id"], row["username"], row["created_at"])
    finally:
        conn.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--db", default="")
    parser.add_argument("--key", default="")
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("init")

    p = sub.add_parser("create-user")
    p.add_argument("username")

    p = sub.add_parser("set-password")
    p.add_argument("username")

    sub.add_parser("list-users")

    args = parser.parse_args()
    {
        "init": cmd_init,
        "create-user": cmd_create_user,
        "set-password": cmd_set_password,
        "list-users": cmd_list_users,
    }[args.command](args)


if __name__ == "__main__":
    main()
