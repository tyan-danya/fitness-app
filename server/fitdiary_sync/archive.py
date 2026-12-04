"""Bounded validation of portable backups; archives are never extracted."""
from __future__ import annotations

import json
import hashlib
import math
import re
import stat
import uuid
import zipfile
import zlib
from dataclasses import dataclass
from pathlib import Path

MIB = 1024 * 1024
MAX_ZIP = 100 * MIB
MAX_EXPANDED = 256 * MIB
MAX_ENTRIES = 2001
MAX_DIARY = 16 * MIB
TABLES = frozenset({
    "athletes", "exercises", "workout_templates", "template_exercises", "workouts",
    "workout_sets", "workout_exercises", "meals", "weight_entries", "body_measurements",
    "activity_definitions", "activity_plans", "activity_entries", "activity_timers",
    "favorite_exercises", "disliked_exercises",
})
ASSET = re.compile(r"(?:exercise_photos/[A-Za-z0-9_-]{1,128}\.jpg|meal_photos/[A-Za-z0-9_-]{1,128}\.(?:jpg|jpeg|png|webp)|meal_audio/[A-Za-z0-9_-]{1,128}\.wav)\Z")


class InvalidArchive(ValueError):
    pass


def uuid_text(value: str) -> str:
    if not isinstance(value, str) or len(value) != 36:
        raise ValueError("Expected a UUID")
    parsed = uuid.UUID(value)
    if parsed.int == 0:
        raise ValueError("Nil UUID is not supported")
    return str(parsed)


def _object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise InvalidArchive("Duplicate JSON property")
        result[key] = value
    return result


def _constant(_):
    raise InvalidArchive("Non-finite JSON number")


def validate_diary(raw: bytes, names: set[str]) -> dict:
    try:
        doc = json.loads(raw.decode("utf-8"), object_pairs_hook=_object, parse_constant=_constant)
        if not isinstance(doc, dict) or set(doc) != {"format", "schemaVersion", "createdAt", "settings", "tables"}:
            raise InvalidArchive("Invalid diary envelope")
        if doc["format"] != "fitdiary-backup/1" or type(doc["schemaVersion"]) is not int or doc["schemaVersion"] != 11:
            raise InvalidArchive("Only portable backup schema 11 is supported")
        if type(doc["createdAt"]) is not int or doc["createdAt"] < 0:
            raise InvalidArchive("Invalid creation timestamp")
        settings = doc["settings"]
        if not isinstance(settings, dict) or len(settings) > 10000:
            raise InvalidArchive("Invalid settings")
        diary_id = uuid_text(settings.get("diaryId"))
        # Secrets and AI endpoints do not belong in a portable diary.
        if any(any(word in key.lower() for word in ("apikey", "token", "password", "endpoint", "secret")) for key in settings):
            raise InvalidArchive("Private credentials must not be included in settings")
        if any(not (value is None or type(value) in (str, int, float, bool)) for value in settings.values()):
            raise InvalidArchive("Settings must contain primitive values")
        if any(isinstance(value, float) and not math.isfinite(value) for value in settings.values()):
            raise InvalidArchive("Non-finite settings number")
        tables = doc["tables"]
        if not isinstance(tables, dict) or set(tables) != TABLES:
            raise InvalidArchive("Incomplete or unknown diary tables")
        if tables["activity_timers"] != []:
            raise InvalidArchive("Unsaved device timers must not be uploaded")
        count = 0
        for rows in tables.values():
            if not isinstance(rows, list):
                raise InvalidArchive("A table must be an array")
            count += len(rows)
            if count > 200000:
                raise InvalidArchive("Too many diary rows")
            for row in rows:
                if not isinstance(row, dict) or len(row) > 128:
                    raise InvalidArchive("Invalid diary row")
                for value in row.values():
                    if value is not None and type(value) not in (str, int, float, bool):
                        raise InvalidArchive("Nested diary row values are not supported")
                    if isinstance(value, float) and not math.isfinite(value):
                        raise InvalidArchive("Non-finite number")
                    if isinstance(value, str) and value.startswith(("exercise_photos/", "meal_photos/", "meal_audio/")):
                        if not ASSET.fullmatch(value) or value not in names:
                            raise InvalidArchive("Missing or invalid referenced media")
        return {"diaryId": diary_id, "schemaVersion": 11, "rowCount": count}
    except (KeyError, TypeError, UnicodeError, json.JSONDecodeError, RecursionError, ValueError) as exc:
        if isinstance(exc, InvalidArchive):
            raise
        raise InvalidArchive("Invalid diary document") from exc


@dataclass(frozen=True)
class ArchiveInfo:
    diary_id: str
    schema_version: int
    expanded_bytes: int
    entries: int
    sha256: str
    manifest: dict
    objects: dict


def validate_archive(path: Path, stage: Path) -> ArchiveInfo:
    if not 0 < path.stat().st_size <= MAX_ZIP:
        raise InvalidArchive("Archive exceeds 100 MiB")
    try:
        with zipfile.ZipFile(path) as archive:
            entries = archive.infolist()
            if not 1 <= len(entries) <= MAX_ENTRIES:
                raise InvalidArchive("Too many archive entries")
            names: set[str] = set()
            expanded = 0
            for item in entries:
                name = item.filename
                mode = item.external_attr >> 16
                if item.orig_filename != name:
                    raise InvalidArchive("ZIP filename normalization is not allowed")
                if name != "diary.json" and not ASSET.fullmatch(name):
                    raise InvalidArchive("Unexpected archive path")
                if name.casefold() in names or item.is_dir() or (stat.S_IFMT(mode) not in (0, stat.S_IFREG)):
                    raise InvalidArchive("Duplicate or non-regular archive entry")
                if item.flag_bits & 1 or item.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
                    raise InvalidArchive("Unsupported ZIP encoding")
                names.add(name.casefold())
                cap = MAX_DIARY if name == "diary.json" else 4 * MIB if name.endswith(".wav") else 10 * MIB
                if item.file_size < 0 or item.file_size > cap:
                    raise InvalidArchive("Archive entry exceeds its size limit")
                expanded += item.file_size
                if expanded > MAX_EXPANDED:
                    raise InvalidArchive("Expanded archive exceeds 256 MiB")
            if "diary.json" not in names:
                raise InvalidArchive("Missing diary.json")
            diary = None
            manifest, objects = {}, {}
            # Read every member to verify size, decompression, and CRC. No extractall.
            for item in entries:
                actual = 0
                chunks = [] if item.filename == "diary.json" else None
                encoded = hashlib.sha256()
                pending = stage / "member.tmp"
                with archive.open(item) as member, pending.open("wb") as output:
                    while True:
                        chunk = member.read(64 * 1024)
                        if not chunk:
                            break
                        actual += len(chunk)
                        if actual > item.file_size:
                            raise InvalidArchive("Invalid expanded size")
                        if chunks is not None:
                            chunks.append(chunk)
                        else:
                            encoded.update(chunk)
                            output.write(chunk)
                if actual != item.file_size:
                    raise InvalidArchive("Truncated archive member")
                if chunks is not None:
                    diary = b"".join(chunks)
                    pending.unlink()
                else:
                    sha = encoded.hexdigest()
                    pending.replace(stage / sha)
                    objects[sha] = actual
                    manifest[item.filename] = sha
            metadata = validate_diary(diary, {item.filename for item in entries})
            doc = json.loads(diary)
            canonical = json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("utf-8")
            diary_sha = hashlib.sha256(canonical).hexdigest()
            (stage / diary_sha).write_bytes(canonical)
            objects[diary_sha] = len(canonical)
            manifest["diary.json"] = diary_sha
            # Backup timestamp/ZIP metadata are not changes to the user's diary.
            del doc["createdAt"]
            semantic = json.dumps({"diary": doc, "assets": {k: v for k, v in manifest.items() if k != "diary.json"}}, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("utf-8")
            return ArchiveInfo(metadata["diaryId"], 11, expanded, len(entries), hashlib.sha256(semantic).hexdigest(), manifest, objects)
    except (zipfile.BadZipFile, zipfile.LargeZipFile, RuntimeError, EOFError, OSError, NotImplementedError, zlib.error, UnicodeError, OverflowError, RecursionError) as exc:
        raise InvalidArchive("Invalid or damaged ZIP archive") from exc
