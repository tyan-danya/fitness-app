"""Consistent host backup. Immutable objects allow copying after SQLite's snapshot."""
from __future__ import annotations

import hashlib
import json
import os
import sqlite3
from pathlib import Path

from .store import Store, stamp


def backup_store(store: Store, destination: Path) -> dict:
    destination = destination.resolve()
    if destination == store.root or store.root in destination.parents:
        raise ValueError("Backup destination must be outside the live data directory")
    destination.mkdir(mode=0o700, parents=False, exist_ok=False)
    # A failed backup is left visibly incomplete; never recursively remove user paths.
    target = sqlite3.connect(destination / "fitdiary.sqlite3")
    try:
        with store.db() as source:
            source.backup(target)
        target.row_factory = sqlite3.Row
        total, count = 0, 0
        for row in target.execute("SELECT account_id,sha256,size_bytes FROM objects"):
            origin = store.object_path(row["account_id"], row["sha256"])
            output = destination / "blobs" / row["account_id"] / row["sha256"][:2] / row["sha256"]
            output.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
            checksum, actual = hashlib.sha256(), 0
            with origin.open("rb") as reader, output.open("xb") as writer:
                while chunk := reader.read(1024 * 1024):
                    checksum.update(chunk)
                    actual += len(chunk)
                    writer.write(chunk)
                writer.flush()
                os.fsync(writer.fileno())
            if actual != row["size_bytes"] or checksum.hexdigest() != row["sha256"]:
                raise ValueError("Stored object failed backup integrity check")
            if os.name != "nt":
                output.chmod(0o600)
            total += actual
            count += 1
        if target.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise ValueError("Backup database integrity check failed")
    finally:
        target.close()
    if os.name != "nt":
        (destination / "fitdiary.sqlite3").chmod(0o600)
    summary = {"format": "fitdiary-server-backup/1", "createdAt": stamp(), "objectCount": count, "objectBytes": total}
    with (destination / "BACKUP_COMPLETE.json").open("x", encoding="utf-8") as marker:
        json.dump(summary, marker)
        marker.flush()
        os.fsync(marker.fileno())
    return summary
