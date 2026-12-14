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
