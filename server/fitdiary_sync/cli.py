"""Host-only account administration. Passwords and bearer tokens never go to stdout."""
from __future__ import annotations

import argparse
import csv
import getpass
import io
import json
import os
import sqlite3
import subprocess
import warnings
from pathlib import Path

from .archive import uuid_text
from .backup import backup_store
from .store import Store


def new_protected_file(path: Path):
    """Create exclusively; restrict ACL before any secret is written on Windows."""
    path = path.absolute()
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        if os.name == "nt":
            options = {"capture_output": True, "text": True, "check": True, "creationflags": subprocess.CREATE_NO_WINDOW}
            identity = subprocess.run(["whoami", "/user", "/fo", "csv", "/nh"], **options)
            sid = next(csv.reader(io.StringIO(identity.stdout)))[1]
            if not sid.startswith("S-1-"):
                raise ValueError("Cannot determine owner SID")
            # A newly created file has no explicit ACEs; remove inherited access.
            subprocess.run(["icacls", str(path), "/inheritance:r", "/grant:r", f"*{sid}:(F)"], **options)
        return os.fdopen(descriptor, "w", encoding="utf-8", newline="\n")
    except BaseException:
        os.close(descriptor)
        path.unlink(missing_ok=True)
        raise


def prompt_password():
    with warnings.catch_warnings():
        # Fail closed instead of falling back to an echoed password in a non-TTY.
        warnings.simplefilter("error", getpass.GetPassWarning)
        password = getpass.getpass("New password (12–256 characters): ")
        repeated = getpass.getpass("Repeat password: ")
    if password != repeated:
        raise ValueError("Passwords do not match")
    return password


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data-dir", type=Path, required=True)
    commands = parser.add_subparsers(dest="command", required=True)
    for command in ("create-account", "reset-password"):
        commands.add_parser(command).add_argument("--username", required=True)
    key = commands.add_parser("create-analyst-key")
    key.add_argument("--username", required=True)
    key.add_argument("--name", required=True)
    key.add_argument("--days", type=int, default=90)
    key.add_argument("--output", type=Path, required=True, help="New owner-only file; never stdout")
    commands.add_parser("revoke-key").add_argument("--id", required=True)
    commands.add_parser("backup").add_argument("--output", type=Path, required=True, help="New directory outside the live data directory, under a private parent")
    args = parser.parse_args(argv)
    if not args.data_dir.is_absolute():
        parser.error("--data-dir must be an absolute private directory")
    store = Store(args.data_dir)
    try:
        if args.command == "create-account":
            account = store.create_account(args.username, prompt_password())
            print(json.dumps({"accountId": account, "username": args.username}))
        elif args.command == "reset-password":
            store.reset_password(args.username, prompt_password())
            print("Password reset; all device sessions and analyst keys revoked.")
        elif args.command == "create-analyst-key":
            # Secure an exclusive destination before generating a credential.
            token_id = None
            with new_protected_file(args.output) as output:
                try:
                    token_id, token, expiry = store.analyst_key(args.username, args.name, args.days)
                    output.write(token + "\n")
                    output.flush()
                    os.fsync(output.fileno())
                except BaseException:
                    if token_id:
                        with store.db(immediate=True) as db:
                            db.execute("UPDATE tokens SET revoked=1 WHERE id=?", (token_id,))
                    raise
            print(json.dumps({"keyId": token_id, "expiresAt": expiry, "outputPath": str(args.output.absolute())}))
        elif args.command == "revoke-key":
            with store.db(immediate=True) as db:
                result = db.execute("UPDATE tokens SET revoked=1 WHERE id=?", (uuid_text(args.id),))
                if not result.rowcount:
                    raise ValueError("Key not found")
            print("Key revoked.")
        elif args.command == "backup":
            print(json.dumps(backup_store(store, args.output)))
    except (ValueError, OSError, sqlite3.Error, subprocess.SubprocessError, getpass.GetPassWarning, EOFError):
        # No traceback might accidentally expose command context or credentials.
        parser.exit(1, "Operation failed. Check account, arguments, file permissions and storage. No secret was printed.\n")


if __name__ == "__main__":
    main()
