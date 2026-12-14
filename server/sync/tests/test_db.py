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
    create_config(conn, b, "id-3", "home", "ovpn", b"x", 1, "h")


def test_set_password_revokes_tokens(conn):
    uid = create_user(conn, "Ivan", "old")
    token, _ = issue_token(conn, uid)
    set_password(conn, "Ivan", "new")
    from crypto import verify_password
    row = conn.execute("select password_hash from users where id=?", (uid,)).fetchone()
    assert verify_password("new", row["password_hash"])
    assert user_for_token(conn, token) is None
