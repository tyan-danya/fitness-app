from __future__ import annotations

import hashlib
import json
import os
import re
import secrets
import tempfile
import time
import zipfile
from pathlib import Path

from fastapi import Depends, FastAPI, HTTPException, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from starlette.background import BackgroundTask
from starlette.concurrency import run_in_threadpool

from .archive import ASSET, MAX_ZIP, InvalidArchive, uuid_text, validate_archive
from .store import Store, digest, password_hash, password_matches, stamp


def fail(status: int, code: str, message: str, **fields):
    raise HTTPException(status, {"code": code, "message": message, **fields})


def identifier(value):
    try:
        return uuid_text(value)
    except ValueError:
        fail(422, "invalid_id", "Expected a canonical UUID")


class BodyLimit:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        maximum = MAX_ZIP if scope.get("method") == "PUT" and scope.get("path", "").endswith("/snapshot") else 512 * 1024
        headers = dict(scope.get("headers", []))
        length = headers.get(b"content-length", b"0")
        if len(length) > 20 or not length.isdigit() or int(length) > maximum:
            return await JSONResponse({"detail": {"code": "body_too_large", "message": "Request body exceeds its limit"}}, 413)(scope, receive, send)
        total = 0

        async def bounded():
            nonlocal total
            message = await receive()
            total += len(message.get("body", b""))
            if total > maximum:
                fail(413, "body_too_large", "Request body exceeds its limit")
            return message

        await self.app(scope, bounded, send)


class Login(BaseModel):
    model_config = ConfigDict(extra="forbid")
    username: str = Field(min_length=3, max_length=64)
    password: str = Field(min_length=1, max_length=256, repr=False)


class ReportInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(min_length=36, max_length=36)
    sourceSnapshotSha256: str = Field(pattern=r"^[a-f0-9]{64}$")
    title: str = Field(min_length=1, max_length=200)
    body: str = Field(min_length=1, max_length=100000)


def create_app(data_dir: Path, *, quota_bytes: int = 512 * 1024 * 1024) -> FastAPI:
    store = Store(data_dir, quota_bytes)
    app = FastAPI(title="FitDiary private sync", docs_url=None, redoc_url=None, openapi_url=None)
    app.state.store = store
    app.add_middleware(BodyLimit)
    dummy = password_hash(secrets.token_urlsafe(32))

    @app.exception_handler(RequestValidationError)
    async def invalid_request(request, exc):
        # Never echo a submitted password, token, diary, or report in error output.
        return JSONResponse({"detail": {"code": "invalid_request", "message": "Invalid request fields"}}, 422)

    @app.middleware("http")
    async def private_headers(request, call_next):
        response = await call_next(request)
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["X-Robots-Tag"] = "noindex, nofollow, noarchive"
        return response

    def current_token(db, actor):
        row = db.execute("SELECT tokens.*,accounts.username FROM tokens JOIN accounts ON accounts.id=tokens.account_id WHERE tokens.id=? AND tokens.account_id=? AND tokens.revoked=0 AND tokens.expires_at>? AND accounts.active=1", (actor["id"], actor["account_id"], stamp())).fetchone()
        if row is None:
            fail(401, "unauthorized", "Session is invalid or expired")
        return row

    def auth(kind=None):
        def dependency(request: Request):
            authorization = request.headers.get("authorization", "")
            if not authorization.startswith("Bearer ") or len(authorization) > 160:
                fail(401, "unauthorized", "A FitDiary bearer token is required")
            with store.db() as db:
                row = db.execute("SELECT tokens.*,accounts.username FROM tokens JOIN accounts ON accounts.id=tokens.account_id WHERE tokens.token_hash=? AND tokens.revoked=0 AND tokens.expires_at>? AND accounts.active=1", (digest(authorization[7:]), stamp())).fetchone()
            if row is None:
                fail(401, "unauthorized", "Session is invalid or expired")
            if kind and row["kind"] != kind:
                fail(403, "forbidden_scope", "This token cannot perform this operation")
            return dict(row)
        return dependency

    def snapshot_row(db, account_id, device_id, sha256=None):
        device_id = identifier(device_id)
        if sha256 is not None and not re.fullmatch(r"[a-f0-9]{64}", sha256):
            fail(422, "invalid_sha256", "Invalid snapshot SHA-256")
        sql = "SELECT * FROM snapshots WHERE account_id=? AND device_id=?"
        params = [account_id, device_id]
        if sha256:
            sql += " AND sha256=?"
            params.append(sha256)
        row = db.execute(sql + " ORDER BY revision DESC LIMIT 1", params).fetchone()
        if row is None:
            fail(404, "not_found", "Snapshot not found")
        return row

    @app.get("/health")
    def health():
        with store.db() as db:
            db.execute("SELECT 1")
        return {"ok": True, "service": "fitdiary-sync", "apiVersion": 1, "schemaVersions": [11]}

    @app.post("/auth/login")
    def login(body: Login, request: Request):
        # Persistent counters apply across Passenger processes and restarts.
        ip = request.client.host if request.client else "unknown"
        buckets = [(digest("user:" + body.username.casefold()), 8), (digest("ip:" + ip), 30)]
        epoch = int(time.time())
        with store.db(immediate=True) as db:
            db.execute("DELETE FROM login_attempts WHERE reset_at<=?", (epoch,))
            for bucket, limit in buckets:
                row = db.execute("SELECT count FROM login_attempts WHERE bucket=?", (bucket,)).fetchone()
                if row and row["count"] >= limit:
                    fail(429, "rate_limited", "Too many login attempts; retry after 15 minutes")
            for bucket, _ in buckets:
                db.execute("INSERT INTO login_attempts VALUES(?,1,?) ON CONFLICT(bucket) DO UPDATE SET count=count+1", (bucket, epoch + 900))
        with store.db() as db:
            row = db.execute("SELECT * FROM accounts WHERE username=?", (body.username,)).fetchone()
        valid = password_matches(body.password, row["password_hash"] if row else dummy)
        if row is None or not row["active"] or not valid:
            fail(401, "invalid_credentials", "Incorrect username or password")
        with store.db(immediate=True) as db:
            fresh = db.execute("SELECT * FROM accounts WHERE id=? AND active=1 AND password_hash=?", (row["id"], row["password_hash"])).fetchone()
            if fresh is None:
                fail(401, "invalid_credentials", "Account changed; sign in again")
            db.execute("DELETE FROM login_attempts WHERE bucket=?", (buckets[0][0],))
            db.execute("UPDATE login_attempts SET count=MAX(0,count-1) WHERE bucket=?", (buckets[1][0],))
            token_id, token, expiry = store.issue_token(db, row["id"], "device", "Android session", 30)
        return {"accountId": row["id"], "username": row["username"], "accessToken": token, "expiresAt": expiry}

    @app.get("/auth/me")
    def me(actor=Depends(auth())):
        return {"accountId": actor["account_id"], "username": actor["username"], "tokenKind": actor["kind"], "expiresAt": actor["expires_at"]}

    @app.post("/auth/logout", status_code=204)
    def logout(actor=Depends(auth("device"))):
        with store.db(immediate=True) as db:
            db.execute("UPDATE tokens SET revoked=1 WHERE id=?", (actor["id"],))
        return Response(status_code=204)

    @app.get("/devices")
    def devices(actor=Depends(auth())):
        with store.db() as db:
            rows = db.execute("SELECT s.* FROM snapshots s JOIN devices d ON d.account_id=s.account_id AND d.id=s.device_id AND d.revision=s.revision WHERE s.account_id=? ORDER BY s.uploaded_at DESC", (actor["account_id"],)).fetchall()
        return {"devices": [store.snapshot(row) for row in rows]}

    @app.get("/devices/{device_id}/snapshot")
    def snapshot(device_id: str, response: Response, actor=Depends(auth())):
        with store.db() as db:
            row = snapshot_row(db, actor["account_id"], device_id)
        response.headers["ETag"] = f'"{row["revision"]}"'
        return store.snapshot(row)

    def commit_upload(actor, device_id, request_id, expected, archive_sha, size, info, stage):
        account_id = actor["account_id"]
        with store.db(immediate=True) as db:
            current_token(db, actor)
            receipt = db.execute("SELECT * FROM uploads WHERE account_id=? AND device_id=? AND request_id=?", (account_id, device_id, request_id)).fetchone()
            if receipt:
                if receipt["archive_sha256"] != archive_sha:
                    fail(409, "idempotency_conflict", "This request ID was used with different bytes")
                row = db.execute("SELECT * FROM snapshots WHERE account_id=? AND device_id=? AND revision=?", (account_id, device_id, receipt["revision"])).fetchone()
                return {**store.snapshot(row), "archiveSha256": archive_sha, "sizeBytes": size}
            device = db.execute("SELECT * FROM devices WHERE account_id=? AND id=?", (account_id, device_id)).fetchone()
            current = device["revision"] if device else 0
            if expected != current:
                fail(409, "revision_conflict", "The device snapshot changed", currentRevision=current)
            if db.execute("SELECT COUNT(*) FROM uploads WHERE account_id=?", (account_id,)).fetchone()[0] >= 100000:
                fail(409, "request_limit", "Account upload receipt limit reached")
            previous = db.execute("SELECT * FROM snapshots WHERE account_id=? AND device_id=? AND revision=?", (account_id, device_id, current)).fetchone()
            if previous and previous["sha256"] == info.sha256:
                db.execute("INSERT INTO uploads VALUES(?,?,?,?,?)", (account_id, device_id, request_id, archive_sha, current))
                return {**store.snapshot(previous), "archiveSha256": archive_sha, "sizeBytes": size}
            if not device and db.execute("SELECT COUNT(*) FROM devices WHERE account_id=?", (account_id,)).fetchone()[0] >= 20:
                fail(409, "device_limit", "Account device limit reached")
            if current >= 10000:
                fail(409, "snapshot_limit", "Device snapshot history limit reached")
            manifest = json.dumps(info.manifest, sort_keys=True, separators=(",", ":"))
            manifest_bytes = len(manifest.encode())
            missing = {sha: amount for sha, amount in info.objects.items() if db.execute("SELECT 1 FROM objects WHERE account_id=? AND sha256=?", (account_id, sha)).fetchone() is None}
            if store.used_bytes(db, account_id) + sum(missing.values()) + manifest_bytes > store.quota_bytes:
                fail(409, "quota_exceeded", "Account storage quota exceeded; previous snapshots are unchanged")
            if not device:
                db.execute("INSERT INTO devices VALUES(?,?,0,?)", (account_id, device_id, stamp()))
            for sha, amount in missing.items():
                destination = store.object_path(account_id, sha)
                destination.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                with (stage / sha).open("r+b") as source:
                    os.fsync(source.fileno())
                os.replace(stage / sha, destination)
                if os.name != "nt":
                    destination.chmod(0o600)
                    # Persist newly created prefix/account directory links as well.
                    for folder in (destination.parent, destination.parent.parent, store.root / "blobs"):
                        fd = os.open(folder, os.O_RDONLY | os.O_DIRECTORY)
                        try:
                            os.fsync(fd)
                        finally:
                            os.close(fd)
                db.execute("INSERT INTO objects VALUES(?,?,?)", (account_id, sha, amount))
            revision = current + 1
            db.execute("INSERT INTO snapshots VALUES(?,?,?,?,?,?,?,?,?,?,?)", (account_id, device_id, revision, info.sha256, info.diary_id, info.schema_version, stamp(), size, manifest, manifest_bytes, archive_sha))
            db.execute("UPDATE devices SET revision=? WHERE account_id=? AND id=?", (revision, account_id, device_id))
            db.execute("INSERT INTO uploads VALUES(?,?,?,?,?)", (account_id, device_id, request_id, archive_sha, revision))
            row = db.execute("SELECT * FROM snapshots WHERE account_id=? AND device_id=? AND revision=?", (account_id, device_id, revision)).fetchone()
            return store.snapshot(row)

    @app.put("/devices/{device_id}/snapshot")
    async def upload(device_id: str, request: Request, response: Response, actor=Depends(auth("device"))):
        device_id = identifier(device_id)
        request_id = identifier(request.headers.get("idempotency-key", ""))
        match = re.fullmatch(r'"(0|[1-9][0-9]{0,9})"', request.headers.get("if-match", ""))
        if not match:
            fail(428, "revision_required", 'If-Match must contain the quoted revision, initially "0"')
        if request.headers.get("content-type", "").split(";")[0].strip().lower() not in {"application/zip", "application/octet-stream"}:
            fail(415, "unsupported_media_type", "Upload a binary ZIP archive")
        with tempfile.TemporaryDirectory(prefix="upload-", dir=store.root / "tmp") as directory:
            stage = Path(directory)
            incoming = stage / "incoming.zip"
            sha, size = hashlib.sha256(), 0
            with incoming.open("wb") as output:
                async for chunk in request.stream():
                    size += len(chunk)
                    if size > MAX_ZIP:
                        fail(413, "body_too_large", "Archive exceeds 100 MiB")
                    sha.update(chunk)
                    output.write(chunk)
            try:
                info = await run_in_threadpool(validate_archive, incoming, stage)
            except InvalidArchive as exc:
                fail(422, "invalid_archive", str(exc))
            result = await run_in_threadpool(commit_upload, actor, device_id, request_id, int(match[1]), sha.hexdigest(), size, info, stage)
        response.headers["ETag"] = f'"{result["revision"]}"'
        return result

    def asset_file(device_id, name, sha256, actor):
        with store.db() as db:
            row = snapshot_row(db, actor["account_id"], device_id, sha256)
        sha = json.loads(row["manifest"]).get(name)
        if sha is None:
            fail(404, "not_found", "Media not found in this snapshot")
        return store.object_path(actor["account_id"], sha)

    @app.get("/devices/{device_id}/snapshot/diary")
    def diary(device_id: str, sha256: str | None = None, actor=Depends(auth())):
        return FileResponse(asset_file(device_id, "diary.json", sha256, actor), media_type="application/json", filename="diary.json")

    @app.get("/devices/{device_id}/snapshot/assets/{path:path}")
    def asset(device_id: str, path: str, sha256: str | None = None, actor=Depends(auth())):
        if not ASSET.fullmatch(path):
            fail(404, "not_found", "Media not found")
        mime = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp", ".wav": "audio/wav"}[Path(path).suffix]
        return FileResponse(asset_file(device_id, path, sha256, actor), media_type=mime, filename=Path(path).name)

    @app.get("/devices/{device_id}/snapshot/archive")
    def archive(device_id: str, sha256: str | None = None, actor=Depends(auth())):
        with store.db() as db:
            row = snapshot_row(db, actor["account_id"], device_id, sha256)
        handle, name = tempfile.mkstemp(prefix="download-", suffix=".zip", dir=store.root / "tmp")
        os.close(handle)
        output = Path(name)
        try:
            with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as zipped:
                for member, sha in sorted(json.loads(row["manifest"]).items()):
                    zipped.write(store.object_path(actor["account_id"], sha), member)
            with output.open("rb") as content:
                encoded = hashlib.sha256()
                while chunk := content.read(1024 * 1024):
                    encoded.update(chunk)
                checksum = encoded.hexdigest()
            return FileResponse(output, media_type="application/zip", filename="fitdiary-snapshot.zip", headers={"X-Archive-Sha256": checksum, "X-Snapshot-Sha256": row["sha256"]}, background=BackgroundTask(output.unlink, missing_ok=True))
        except BaseException:
            output.unlink(missing_ok=True)
            raise

    def report_result(db, row):
        latest = db.execute("SELECT sha256 FROM snapshots WHERE account_id=? AND device_id=? ORDER BY revision DESC LIMIT 1", (row["account_id"], row["device_id"])).fetchone()
        return {"id": row["id"], "deviceId": row["device_id"], "sourceSnapshotSha256": row["source_sha256"], "sourceSnapshotRevision": row["source_revision"], "title": row["title"], "body": row["body"], "createdAt": row["created_at"], "status": row["status"], "isStale": latest is None or latest["sha256"] != row["source_sha256"]}

    @app.post("/devices/{device_id}/reports")
    def create_report(device_id: str, body: ReportInput, actor=Depends(auth("analyst"))):
        device_id, report_id = identifier(device_id), identifier(body.id)
        if not body.title.strip() or not body.body.strip():
            fail(422, "invalid_report", "Title and body must not be blank")
        try:
            serialized_bytes = len(json.dumps({"title": body.title, "body": body.body}, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
        except UnicodeError:
            fail(422, "invalid_report", "Report must contain valid Unicode text")
        # Ten reports plus bounded metadata must fit the Android 4 MiB response cap.
        # Count JSON escaping too: control characters can use six bytes each.
        if serialized_bytes > 400 * 1024:
            fail(422, "report_too_large", "Encoded report exceeds 400 KiB")
        with store.db(immediate=True) as db:
            current_token(db, actor)
            existing = db.execute("SELECT * FROM reports WHERE account_id=? AND id=?", (actor["account_id"], report_id)).fetchone()
            if existing:
                if (existing["device_id"], existing["source_sha256"], existing["title"], existing["body"]) != (device_id, body.sourceSnapshotSha256, body.title, body.body):
                    fail(409, "report_conflict", "Report ID already exists with different content")
                return report_result(db, existing)
            latest = snapshot_row(db, actor["account_id"], device_id)
            if latest["sha256"] != body.sourceSnapshotSha256:
                fail(409, "stale_snapshot", "The source snapshot is no longer current", currentSnapshotSha256=latest["sha256"])
            if db.execute("SELECT COUNT(*) FROM reports WHERE account_id=?", (actor["account_id"],)).fetchone()[0] >= 10000:
                fail(409, "report_limit", "Account report limit reached")
            size = len((body.title + body.body).encode("utf-8"))
            if store.used_bytes(db, actor["account_id"]) + size > store.quota_bytes:
                fail(409, "quota_exceeded", "Account storage quota exceeded")
            db.execute("INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)", (actor["account_id"], report_id, device_id, body.sourceSnapshotSha256, latest["revision"], body.title, body.body, stamp(), "ready", size))
            row = db.execute("SELECT * FROM reports WHERE account_id=? AND id=?", (actor["account_id"], report_id)).fetchone()
            return report_result(db, row)

    @app.get("/reports")
    def reports(deviceId: str | None = None, limit: int = 10, before: str | None = None, actor=Depends(auth())):
        if not 1 <= limit <= 10:
            fail(422, "invalid_limit", "Limit must be 1–10")
        with store.db() as db:
            sql, args = "SELECT * FROM reports WHERE account_id=?", [actor["account_id"]]
            if deviceId is not None:
                sql += " AND device_id=?"
                args.append(identifier(deviceId))
            if before is not None:
                anchor = db.execute("SELECT created_at,id FROM reports WHERE account_id=? AND id=?", (actor["account_id"], identifier(before))).fetchone()
                if anchor is None:
                    fail(404, "not_found", "Report cursor not found")
                sql += " AND (created_at < ? OR (created_at=? AND id<?))"
                args.extend((anchor["created_at"], anchor["created_at"], anchor["id"]))
            rows = db.execute(sql + " ORDER BY created_at DESC,id DESC LIMIT ?", (*args, limit + 1)).fetchall()
            return {"reports": [report_result(db, row) for row in rows[:limit]], "nextCursor": rows[limit - 1]["id"] if len(rows) > limit else None}

    @app.get("/reports/{report_id}")
    def report(report_id: str, actor=Depends(auth())):
        with store.db() as db:
            row = db.execute("SELECT * FROM reports WHERE account_id=? AND id=?", (actor["account_id"], identifier(report_id))).fetchone()
            if row is None:
                fail(404, "not_found", "Report not found")
            return report_result(db, row)

    return app


def app_factory():
    directory = os.environ.get("FITDIARY_DATA_DIR")
    if not directory or not Path(directory).is_absolute():
        raise RuntimeError("FITDIARY_DATA_DIR must be an absolute private directory outside the document root")
    return create_app(Path(directory))
