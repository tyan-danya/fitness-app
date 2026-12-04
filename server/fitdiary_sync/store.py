from __future__ import annotations

import hashlib
import hmac
import os
import secrets
import sqlite3
import threading
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .archive import MIB

# Scrypt is deliberately expensive. Bound its RAM/CPU independently of ASGI workers.
_PASSWORD_WORK = threading.BoundedSemaphore(1)


def stamp() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def expires(days: int) -> str:
    return (datetime.now(timezone.utc) + timedelta(days=days)).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def digest(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def password_hash(value: str) -> str:
    if not isinstance(value, str) or not 12 <= len(value) <= 256:
        raise ValueError("Password must contain 12–256 characters")
    salt = secrets.token_bytes(16)
    with _PASSWORD_WORK:
        encoded = hashlib.scrypt(value.encode(), salt=salt, n=32768, r=8, p=3, maxmem=64 * MIB).hex()
    return f"scrypt$32768$8$3${salt.hex()}${encoded}"


def password_matches(value: str, encoded: str) -> bool:
    try:
        algorithm, n, r, p, salt, expected = encoded.split("$")
        if (algorithm, n, r, p) != ("scrypt", "32768", "8", "3"):
            return False
        with _PASSWORD_WORK:
            actual = hashlib.scrypt(value.encode(), salt=bytes.fromhex(salt), n=int(n), r=int(r), p=int(p), maxmem=64 * MIB).hex()
        return hmac.compare_digest(actual, expected)
    except (ValueError, TypeError):
        return False


class Store:
    def __init__(self, root: Path, quota_bytes: int = 512 * MIB):
        self.root = Path(root).resolve()
        self.quota_bytes = quota_bytes
        self.root.mkdir(mode=0o700, parents=True, exist_ok=True)
        for folder in ("blobs", "tmp"):
            (self.root / folder).mkdir(mode=0o700, exist_ok=True)
        self.path = self.root / "fitdiary.sqlite3"
        with self.db() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS accounts(
                    id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    password_hash TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 1,
                    created_at TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS tokens(
                    id TEXT PRIMARY KEY, account_id TEXT NOT NULL REFERENCES accounts(id),
                    token_hash TEXT NOT NULL UNIQUE, kind TEXT NOT NULL CHECK(kind IN ('device','analyst')),
                    name TEXT NOT NULL, expires_at TEXT NOT NULL, revoked INTEGER NOT NULL DEFAULT 0);
                CREATE TABLE IF NOT EXISTS devices(
                    account_id TEXT NOT NULL REFERENCES accounts(id), id TEXT NOT NULL,
                    revision INTEGER NOT NULL DEFAULT 0, created_at TEXT NOT NULL,
                    PRIMARY KEY(account_id,id));
                CREATE TABLE IF NOT EXISTS objects(
                    account_id TEXT NOT NULL REFERENCES accounts(id), sha256 TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL, PRIMARY KEY(account_id,sha256));
                CREATE TABLE IF NOT EXISTS snapshots(
                    account_id TEXT NOT NULL, device_id TEXT NOT NULL, revision INTEGER NOT NULL,
                    sha256 TEXT NOT NULL, diary_id TEXT NOT NULL, schema_version INTEGER NOT NULL,
                    uploaded_at TEXT NOT NULL, size_bytes INTEGER NOT NULL,
                    manifest TEXT NOT NULL, manifest_bytes INTEGER NOT NULL, archive_sha256 TEXT NOT NULL,
                    PRIMARY KEY(account_id,device_id,revision),
                    FOREIGN KEY(account_id,device_id) REFERENCES devices(account_id,id));
                CREATE TABLE IF NOT EXISTS uploads(
                    account_id TEXT NOT NULL, device_id TEXT NOT NULL, request_id TEXT NOT NULL,
                    archive_sha256 TEXT NOT NULL, revision INTEGER NOT NULL,
                    PRIMARY KEY(account_id,device_id,request_id));
                CREATE TABLE IF NOT EXISTS reports(
                    account_id TEXT NOT NULL REFERENCES accounts(id), id TEXT NOT NULL,
                    device_id TEXT NOT NULL, source_sha256 TEXT NOT NULL, source_revision INTEGER NOT NULL,
                    title TEXT NOT NULL, body TEXT NOT NULL, created_at TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'ready', size_bytes INTEGER NOT NULL,
                    PRIMARY KEY(account_id,id),
                    FOREIGN KEY(account_id,device_id,source_revision) REFERENCES snapshots(account_id,device_id,revision));
                CREATE TABLE IF NOT EXISTS login_attempts(
                    bucket TEXT PRIMARY KEY, count INTEGER NOT NULL, reset_at INTEGER NOT NULL);
                CREATE INDEX IF NOT EXISTS token_owner ON tokens(account_id);
                CREATE INDEX IF NOT EXISTS report_owner_created ON reports(account_id,created_at);
            """)
        if os.name != "nt":
            self.path.chmod(0o600)

    @contextmanager
    def db(self, immediate: bool = False):
        db = sqlite3.connect(self.path, timeout=30)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA foreign_keys=ON")
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("PRAGMA synchronous=FULL")
        try:
            if immediate:
                db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def create_account(self, username: str, password: str) -> str:
        import re
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{2,63}", username):
            raise ValueError("Username must be 3–64 ASCII letters, digits, dot, dash or underscore")
        account_id = str(uuid.uuid4())
        encoded = password_hash(password)
        with self.db(immediate=True) as db:
            db.execute("INSERT INTO accounts VALUES(?,?,?,1,?)", (account_id, username, encoded, stamp()))
        return account_id

    def reset_password(self, username: str, password: str):
        encoded = password_hash(password)
        with self.db(immediate=True) as db:
            account = db.execute("SELECT id FROM accounts WHERE username=?", (username,)).fetchone()
            if account is None:
                raise ValueError("Account not found")
            db.execute("UPDATE accounts SET password_hash=? WHERE id=?", (encoded, account["id"]))
            # An explicit reset invalidates both device and analyst access.
            db.execute("UPDATE tokens SET revoked=1 WHERE account_id=?", (account["id"],))

    def issue_token(self, db, account_id: str, kind: str, name: str, days: int):
        token = ("fd_device_" if kind == "device" else "fd_analyst_") + secrets.token_urlsafe(32)
        token_id, expiry = str(uuid.uuid4()), expires(days)
        db.execute("INSERT INTO tokens VALUES(?,?,?,?,?,?,0)", (token_id, account_id, digest(token), kind, name, expiry))
        return token_id, token, expiry

    def analyst_key(self, username: str, name: str, days: int = 90):
        if not 1 <= days <= 365 or not 1 <= len(name.strip()) <= 100:
            raise ValueError("Invalid name or expiry")
        with self.db(immediate=True) as db:
            account = db.execute("SELECT id FROM accounts WHERE username=? AND active=1", (username,)).fetchone()
            if account is None:
                raise ValueError("Account not found")
            return self.issue_token(db, account["id"], "analyst", name.strip(), days)

    def object_path(self, account_id: str, sha: str) -> Path:
        # All components are server-generated/validated identifiers, never a client filename.
        return self.root / "blobs" / account_id / sha[:2] / sha

    @staticmethod
    def used_bytes(db, account_id):
        return sum(db.execute(query, (account_id,)).fetchone()[0] for query in (
            "SELECT COALESCE(SUM(size_bytes),0) FROM objects WHERE account_id=?",
            "SELECT COALESCE(SUM(manifest_bytes),0) FROM snapshots WHERE account_id=?",
            "SELECT COALESCE(SUM(size_bytes),0) FROM reports WHERE account_id=?"))

    @staticmethod
    def snapshot(row):
        return {"deviceId": row["device_id"], "revision": row["revision"], "sha256": row["sha256"], "archiveSha256": row["archive_sha256"], "diaryId": row["diary_id"], "schemaVersion": row["schema_version"], "uploadedAt": row["uploaded_at"], "sizeBytes": row["size_bytes"]}
