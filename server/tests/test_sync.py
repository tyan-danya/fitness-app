"""Synthetic private-sync contract tests. No user diary or production service."""
import contextlib
import hashlib
import io
import json
import stat
import tempfile
import unittest
import uuid
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

from fitdiary_sync.app import create_app
from fitdiary_sync.archive import TABLES
from fitdiary_sync.backup import backup_store
from fitdiary_sync.cli import main
from fitdiary_sync.store import digest


PASSWORD = "synthetic-test-password-only"
DIARY = "11111111-2222-4333-8444-555555555555"


def document(reps=10, created=1700000000000):
    tables = {table: [] for table in TABLES}
    tables["athletes"] = [{"id": 1, "name": "Synthetic", "isArchived": False}]
    tables["exercises"] = [{"id": 1, "name": "Synthetic exercise", "photoPath": "exercise_photos/example.jpg"}]
    tables["workouts"] = [{"id": 1, "athleteId": 1, "kind": "STRENGTH"}]
    tables["workout_sets"] = [{"id": 1, "workoutId": 1, "exerciseId": 1, "weightKg": 10.0, "reps": reps}]
    tables["meals"] = [{"id": 1, "athleteId": 1, "photoPath": "meal_photos/example.jpg", "audioPath": "meal_audio/example.wav", "description": "Synthetic meal"}]
    return {"format": "fitdiary-backup/1", "schemaVersion": 11, "createdAt": created, "settings": {"diaryId": DIARY}, "tables": tables}


def zipped(doc=None, extra=None, raw_diary=None):
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("diary.json", raw_diary if raw_diary is not None else json.dumps(doc if doc is not None else document()))
        archive.writestr("exercise_photos/example.jpg", b"synthetic-exercise-photo")
        archive.writestr("meal_photos/example.jpg", b"synthetic-meal-photo")
        archive.writestr("meal_audio/example.wav", b"synthetic-meal-audio")
        for name, content in extra or []:
            archive.writestr(name, content)
    return result.getvalue()


class SyncTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="fitdiary-test-")
        self.addCleanup(self.directory.cleanup)
        self.app = create_app(Path(self.directory.name) / "private")
        self.store = self.app.state.store
        self.account = self.store.create_account("alice", PASSWORD)
        self.other = self.store.create_account("bob", PASSWORD)
        self.client = TestClient(self.app)
        self.addCleanup(self.client.close)
        self.owner = self.login("alice")
        self.bob = self.login("bob")
        _, self.key, _ = self.store.analyst_key("alice", "Synthetic analyst")
        self.analyst = {"Authorization": "Bearer " + self.key}
        self.device = str(uuid.uuid4())
        self.route = f"/devices/{self.device}/snapshot"

    def login(self, username):
        response = self.client.post("/auth/login", json={"username": username, "password": PASSWORD})
        self.assertEqual(response.status_code, 200, response.text)
        return {"Authorization": "Bearer " + response.json()["accessToken"]}

    def upload(self, content=None, revision=0, request=None, headers=None, route=None):
        return self.client.put(route or self.route, content=content if content is not None else zipped(), headers={**(headers or self.owner), "Content-Type": "application/zip", "If-Match": f'"{revision}"', "Idempotency-Key": request or str(uuid.uuid4())})

    def publish(self, sha, report_id=None, headers=None):
        return self.client.post(f"/devices/{self.device}/reports", headers=headers or self.analyst, json={"id": report_id or str(uuid.uuid4()), "sourceSnapshotSha256": sha, "title": "Synthetic analysis", "body": "A manually authored report. No model invocation."})

    def assert_code(self, response, status, code):
        self.assertEqual(response.status_code, status, response.text)
        self.assertEqual(response.json()["detail"]["code"], code)

    def test_complete_manual_flow_and_download_integrity(self):
        content = zipped()
        uploaded = self.upload(content)
        self.assertEqual(uploaded.status_code, 200, uploaded.text)
        info = uploaded.json()
        self.assertEqual(info["revision"], 1)
        self.assertEqual(info["archiveSha256"], hashlib.sha256(content).hexdigest())
        self.assertEqual(info["diaryId"], DIARY)
        self.assertEqual(uploaded.headers["ETag"], '"1"')
        self.assertEqual(self.client.get("/health").status_code, 200)
        self.assertEqual(self.client.get("/auth/me", headers=self.owner).json()["accountId"], self.account)
        self.assertEqual(self.client.get("/devices", headers=self.analyst).json()["devices"][0]["sha256"], info["sha256"])
        diary = self.client.get(self.route + "/diary", headers=self.analyst)
        self.assertEqual(diary.json(), document())
        for path, expected in [("exercise_photos/example.jpg", b"synthetic-exercise-photo"), ("meal_photos/example.jpg", b"synthetic-meal-photo"), ("meal_audio/example.wav", b"synthetic-meal-audio")]:
            response = self.client.get(self.route + "/assets/" + path, headers=self.analyst)
            self.assertEqual(response.content, expected)
            self.assertEqual(response.headers["Cache-Control"], "no-store")
        download = self.client.get(self.route + "/archive", headers=self.owner)
        self.assertEqual(hashlib.sha256(download.content).hexdigest(), download.headers["X-Archive-Sha256"])
        with zipfile.ZipFile(io.BytesIO(download.content)) as archive:
            self.assertEqual(json.loads(archive.read("diary.json")), document())
        self.assertEqual(list((self.store.root / "tmp").iterdir()), [])
        report = self.publish(info["sha256"])
        self.assertEqual(report.status_code, 200, report.text)
        self.assertFalse(report.json()["isStale"])
        self.assertEqual(report.json()["status"], "ready")
        self.assertTrue(report.json()["createdAt"].endswith("Z"))
        reports = self.client.get("/reports", headers=self.owner).json()["reports"]
        self.assertEqual(reports, [report.json()])
        self.assertEqual(self.client.get(self.route + "/diary", headers=self.owner).json(), document())

    def test_account_isolation_including_same_device_uuid(self):
        info = self.upload().json()
        report = self.publish(info["sha256"]).json()
        for path in [self.route, self.route + "/diary", self.route + "/archive", self.route + "/assets/exercise_photos/example.jpg", "/reports/" + report["id"]]:
            self.assertEqual(self.client.get(path, headers=self.bob).status_code, 404, path)
            self.assertEqual(self.client.get(path).status_code, 401, path)
        self.assertEqual(self.client.get("/reports", headers=self.bob).json()["reports"], [])
        self.assertEqual(self.client.get("/devices", headers=self.bob).json()["devices"], [])
        _, bob_key, _ = self.store.analyst_key("bob", "Bob analyst")
        self.assertEqual(self.publish(info["sha256"], headers={"Authorization": "Bearer " + bob_key}).status_code, 404)
        # UUID is a device identity inside an account, never an authorization credential.
        other = self.upload(zipped(document(11)), headers=self.bob)
        self.assertEqual(other.status_code, 200, other.text)
        self.assertEqual(other.json()["revision"], 1)
        self.assertEqual(self.client.get(self.route, headers=self.owner).json()["sha256"], info["sha256"])
        photo_sha = hashlib.sha256(b"synthetic-exercise-photo").hexdigest()
        self.assertTrue(self.store.object_path(self.account, photo_sha).exists())
        self.assertTrue(self.store.object_path(self.other, photo_sha).exists())

    def test_scopes_expiry_logout_and_password_reset(self):
        info = self.upload().json()
        self.assert_code(self.upload(headers=self.analyst), 403, "forbidden_scope")
        self.assert_code(self.publish(info["sha256"], headers=self.owner), 403, "forbidden_scope")
        self.assertEqual(self.client.post("/auth/logout", headers=self.analyst).status_code, 403)
        self.assertEqual(self.client.delete(self.route, headers=self.owner).status_code, 405)
        with self.store.db(immediate=True) as db:
            db.execute("UPDATE tokens SET expires_at='2000-01-01T00:00:00.000Z' WHERE token_hash=?", (digest(self.key),))
        self.assertEqual(self.client.get("/auth/me", headers=self.analyst).status_code, 401)
        self.assertEqual(self.client.post("/auth/logout", headers=self.owner).status_code, 204)
        self.assertEqual(self.client.get("/auth/me", headers=self.owner).status_code, 401)
        self.owner = self.login("alice")
        _, key, _ = self.store.analyst_key("alice", "Fresh key")
        self.store.reset_password("alice", "new-synthetic-password")
        self.assertEqual(self.client.get("/auth/me", headers=self.owner).status_code, 401)
        self.assertEqual(self.client.get("/auth/me", headers={"Authorization": "Bearer " + key}).status_code, 401)
        self.assertEqual(self.client.get("/auth/me", headers=self.bob).status_code, 200)

    def test_revision_idempotency_stale_reports_and_historical_reads(self):
        request = str(uuid.uuid4())
        content = zipped()
        first = self.upload(content, request=request).json()
        self.assertEqual(self.upload(content, request=request).json(), first)
        self.assert_code(self.upload(zipped(document(12)), request=request), 409, "idempotency_conflict")
        report_id = str(uuid.uuid4())
        report = self.publish(first["sha256"], report_id).json()
        second = self.upload(zipped(document(12)), revision=1).json()
        self.assertEqual(second["revision"], 2)
        self.assert_code(self.upload(zipped(document(13)), revision=1), 409, "revision_conflict")
        self.assertEqual(self.upload(content, request=request).json(), first)
        self.assert_code(self.publish(first["sha256"]), 409, "stale_snapshot")
        same_report = self.publish(first["sha256"], report_id)
        self.assertEqual(same_report.status_code, 200)
        self.assertTrue(same_report.json()["isStale"])
        self.assertEqual(same_report.json()["createdAt"], report["createdAt"])
        self.assert_code(self.publish(second["sha256"], report_id), 409, "report_conflict")
        self.assertEqual(self.client.get(self.route + "/diary", params={"sha256": first["sha256"]}, headers=self.analyst).json(), document())
        self.assertEqual(self.client.get(self.route + "/diary", headers=self.analyst).json(), document(12))

    def test_semantic_timestamp_dedup_and_unique_asset_storage(self):
        first = self.upload(zipped(document())).json()
        self.publish(first["sha256"])
        with self.store.db() as db:
            used = self.store.used_bytes(db, self.account)
        changed_timestamp = zipped(document(created=1700000000001))
        same = self.upload(changed_timestamp, revision=1).json()
        self.assertEqual(same["revision"], 1)
        self.assertEqual(same["sha256"], first["sha256"])
        self.assertEqual(same["archiveSha256"], hashlib.sha256(changed_timestamp).hexdigest())
        self.assertFalse(self.client.get("/reports", headers=self.owner).json()["reports"][0]["isStale"])
        with self.store.db() as db:
            self.assertEqual(self.store.used_bytes(db, self.account), used)
        self.assertEqual(self.upload(zipped(document(12)), revision=1).status_code, 200)
        with self.store.db() as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM objects WHERE account_id=?", (self.account,)).fetchone()[0], 5)  # three media + two diaries
            self.assertEqual(db.execute("SELECT COUNT(*) FROM snapshots WHERE account_id=?", (self.account,)).fetchone()[0], 2)
        self.assertEqual(len(list((self.store.root / "blobs" / self.account).glob("*/*"))), 5)

    def test_quota_failure_preserves_prior_snapshot(self):
        original = self.upload().json()
        with self.store.db() as db:
            self.store.quota_bytes = self.store.used_bytes(db, self.account) + 1
        self.assert_code(self.upload(zipped(document(12)), revision=1), 409, "quota_exceeded")
        self.assertEqual(self.client.get(self.route, headers=self.owner).json(), original)
        self.assertEqual(len(list((self.store.root / "blobs" / self.account).glob("*/*"))), 4)
        self.assertEqual(list((self.store.root / "tmp").iterdir()), [])

    def test_concurrent_same_revision_has_one_winner(self):
        self.upload()
        with ThreadPoolExecutor(max_workers=2) as pool:
            responses = list(pool.map(lambda reps: self.upload(zipped(document(reps)), revision=1), (11, 12)))
        self.assertEqual(sorted(response.status_code for response in responses), [200, 409])
        self.assertEqual(self.client.get(self.route, headers=self.owner).json()["revision"], 2)

    def test_reports_are_bounded_and_paginated_without_losing_records(self):
        sha = self.upload().json()["sha256"]
        ids = set()
        # Worst-case UTF-8 (four bytes/character), at the actual supported text cap.
        for _ in range(11):
            report_id = str(uuid.uuid4())
            response = self.client.post(f"/devices/{self.device}/reports", headers=self.analyst, json={"id": report_id, "sourceSnapshotSha256": sha, "title": "Synthetic", "body": "\U0001f600" * 100000})
            self.assertEqual(response.status_code, 200, response.text[:100])
            ids.add(report_id)
        first = self.client.get("/reports", headers=self.owner)
        self.assertLess(len(first.content), 4 * 1024 * 1024)
        self.assertEqual(len(first.json()["reports"]), 10)
        second = self.client.get("/reports", params={"before": first.json()["nextCursor"]}, headers=self.owner).json()
        self.assertEqual(len(second["reports"]), 1)
        self.assertIsNone(second["nextCursor"])
        self.assertEqual({row["id"] for row in first.json()["reports"] + second["reports"]}, ids)
        self.assert_code(self.client.get("/reports?limit=11", headers=self.owner), 422, "invalid_limit")
        escaped = self.client.post(f"/devices/{self.device}/reports", headers=self.analyst, json={"id": str(uuid.uuid4()), "sourceSnapshotSha256": sha, "title": "Synthetic", "body": "\u0001" * 70000})
        self.assert_code(escaped, 422, "report_too_large")

    def test_zip_traversal_duplicate_symlink_and_expansion_bomb(self):
        for name in ["../escape.jpg", "/absolute.jpg", "exercise_photos/../escape.jpg", "unexpected.json", "exercise_photos/EXAMPLE.jpg"]:
            with self.subTest(name=name):
                self.assert_code(self.upload(zipped(extra=[(name, b"x")])), 422, "invalid_archive")
        # ZipInfo normalizes separators when writing on Windows; mutate raw headers.
        backslash = zipped(extra=[("exercise_photos/escape.jpg", b"x")]).replace(b"exercise_photos/escape.jpg", b"exercise_photos\\escape.jpg")
        self.assert_code(self.upload(backslash), 422, "invalid_archive")
        symlink = zipfile.ZipInfo("meal_photos/link.jpg")
        symlink.create_system = 3
        symlink.external_attr = (stat.S_IFLNK | 0o777) << 16
        self.assert_code(self.upload(zipped(extra=[(symlink, b"/etc/passwd")])), 422, "invalid_archive")
        self.assert_code(self.upload(zipped(extra=[("meal_photos/bomb.jpg", bytes(11 * 1024 * 1024))])), 422, "invalid_archive")
        with patch("fitdiary_sync.archive.MAX_EXPANDED", 1024):
            self.assert_code(self.upload(zipped(extra=[("meal_photos/expanded.jpg", bytes(1024))])), 422, "invalid_archive")
        with patch("fitdiary_sync.archive.MAX_ENTRIES", 3):
            self.assert_code(self.upload(), 422, "invalid_archive")
        self.assertEqual(list((self.store.root / "blobs").iterdir()), [])

    def test_invalid_diary_secrets_missing_media_and_request_bounds(self):
        for mutate in [lambda doc: doc.update(schemaVersion=10), lambda doc: doc["settings"].update(diaryId="invalid"), lambda doc: doc["settings"].update(aiApiKey="never-echo-this"), lambda doc: doc["settings"].update(goal=float("inf")), lambda doc: doc["tables"]["meals"][0].update(photoPath="meal_photos/missing.jpg"), lambda doc: doc["tables"]["activity_timers"].append({"activityId": 1})]:
            doc = document()
            mutate(doc)
            response = self.upload(zipped(doc))
            self.assert_code(response, 422, "invalid_archive")
            self.assertNotIn("never-echo-this", response.text)
        self.assert_code(self.upload(zipped(raw_diary='{"format":1,"format":2}')), 422, "invalid_archive")
        surrogate = document()
        surrogate["tables"]["athletes"][0]["name"] = "\ud800"
        self.assert_code(self.upload(zipped(surrogate)), 422, "invalid_archive")
        self.assert_code(self.upload(b"not a zip"), 422, "invalid_archive")
        response = self.client.put(self.route, content=b"x", headers={**self.owner, "Idempotency-Key": str(uuid.uuid4()), "Content-Type": "application/zip"})
        self.assert_code(response, 428, "revision_required")
        response = self.client.post("/auth/login", content=b"{}", headers={"Content-Length": str(1024 * 1024), "Content-Type": "application/json"})
        self.assert_code(response, 413, "body_too_large")
        response = self.client.post("/auth/login", json={"username": "alice", "password": "secret-synthetic", "extra": "secret-synthetic"})
        self.assert_code(response, 422, "invalid_request")
        self.assertNotIn("secret-synthetic", response.text)

    def test_rate_limit_and_credentials_not_stored_in_clear(self):
        for _ in range(8):
            self.assertEqual(self.client.post("/auth/login", json={"username": "alice", "password": "wrong"}).status_code, 401)
        self.assert_code(self.client.post("/auth/login", json={"username": "alice", "password": PASSWORD}), 429, "rate_limited")
        with self.store.db() as db:
            self.assertNotIn(PASSWORD, db.execute("SELECT password_hash FROM accounts WHERE id=?", (self.account,)).fetchone()[0])
            self.assertNotIn(self.key, str([tuple(row) for row in db.execute("SELECT * FROM tokens")]))

    def test_cli_analyst_key_is_owner_only_and_never_printed(self):
        destination = Path(self.directory.name) / "analyst.secret"
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            main(["--data-dir", str(self.store.root), "create-analyst-key", "--username", "alice", "--name", "Synthetic CLI", "--output", str(destination)])
        token = destination.read_text().strip()
        self.assertTrue(token.startswith("fd_analyst_"))
        self.assertNotIn(token, output.getvalue())
        self.assertEqual(self.client.get("/auth/me", headers={"Authorization": "Bearer " + token}).json()["tokenKind"], "analyst")
        # Re-running cannot truncate or replace an existing protected credential.
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            main(["--data-dir", str(self.store.root), "create-analyst-key", "--username", "alice", "--name", "Synthetic CLI", "--output", str(destination)])
        self.assertEqual(destination.read_text().strip(), token)

    def test_server_backup_remains_consistent_after_new_live_snapshot(self):
        first = self.upload().json()
        report = self.publish(first["sha256"]).json()
        destination = Path(self.directory.name) / "server-backup"
        summary = backup_store(self.store, destination)
        self.assertEqual(summary["objectCount"], 4)
        self.assertTrue((destination / "BACKUP_COMPLETE.json").exists())
        self.assertEqual(self.upload(zipped(document(12)), revision=1).status_code, 200)
        restored = create_app(destination)
        with TestClient(restored) as client:
            self.assertEqual(client.get(self.route, headers=self.owner).json(), first)
            self.assertEqual(client.get(self.route + "/diary", headers=self.analyst).json(), document())
            self.assertEqual(client.get("/reports/" + report["id"], headers=self.owner).json(), report)
        with self.assertRaises(FileExistsError):
            backup_store(self.store, destination)


if __name__ == "__main__":
    unittest.main()
