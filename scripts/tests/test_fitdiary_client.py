"""Synthetic stdlib-only tests; no network, user files, or real Credential Manager access."""
import argparse
import contextlib
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import stat
import tempfile
import unittest
import urllib.error
import uuid
import warnings
import zipfile

SCRIPT = Path(__file__).resolve().parents[1] / "fitdiary-client.py"
spec = importlib.util.spec_from_file_location("fitdiary_client", SCRIPT)
client = importlib.util.module_from_spec(spec)
spec.loader.exec_module(client)
from fitdiary_sync.archive import TABLES, validate_archive

TOKEN = "fd_analyst_" + "SYNTHETIC_ONLY_NO_REAL_KEY_123456789"
DEVICE = "11111111-2222-4333-8444-555555555555"
DIARY = "22222222-2222-4333-8444-555555555555"


def daily_plan(key="daily-queue-20261210"):
    prescription = "aaaaaaaa-2222-4333-8444-555555555555"
    return {"format": "fitdiary-plan/1", "key": key, "strengthMode": "sequence",
            "name": "Силовые занятия", "overview": "Порядок посещений.", "activities": [],
            "week": [{"dayOfWeek": day, "morning": "Свободно", "strength": "По очереди", "home": "Свободно"}
                     for day in range(1, 8)],
            "templates": [{"name": prescription + " | Ноги", "exercises": [
                {"name": "Жим ногами", "muscleGroup": "Ноги", "equipment": "Тренажёр", "targetSets": 2, "targetReps": 10}]}]}


class FakeVault:
    def __init__(self):
        self.values = {}
        self.reads = []

    def write(self, target, value):
        self.values[target] = value

    def read(self, target):
        self.reads.append(target)
        return self.values[target]


class Response(io.BytesIO):
    def __init__(self, data, url, headers=None, status=200):
        super().__init__(data)
        self.url, self.headers, self.status = url, headers or {}, status

    def geturl(self):
        return self.url


class FakeOpener:
    def __init__(self, handler):
        self.handler = handler
        self.requests = []

    def open(self, request, timeout):
        self.requests.append(request)
        return self.handler(request)


class ClientTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="fitdiary-client-test-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.vault = FakeVault()

    def fixture(self):
        tables = {table: [] for table in TABLES}
        tables["athletes"] = [{"id": 1, "name": "Synthetic", "isArchived": 0}]
        document = {"format": "fitdiary-backup/1", "schemaVersion": 11, "createdAt": 0,
                    "settings": {"diaryId": DIARY}, "tables": tables}
        archive = self.root / (str(uuid.uuid4()) + ".zip")
        with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as output:
            output.writestr("diary.json", json.dumps(document))
        objects = self.root / str(uuid.uuid4())
        objects.mkdir()
        info = validate_archive(archive, objects)
        data = archive.read_bytes()
        metadata = {"deviceId": DEVICE, "revision": 2, "sha256": info.sha256,
                    "archiveSha256": "a" * 64,  # Original-upload hash differs from regenerated ZIP.
                    "diaryId": DIARY, "schemaVersion": 11, "uploadedAt": "2026-12-04T09:00:00Z", "sizeBytes": len(data)}
        return data, metadata

    def http(self, data, metadata, *, headers=None):
        def handle(request):
            self.assertEqual(request.get_header("Authorization"), "Bearer " + TOKEN)
            if request.full_url.endswith("/snapshot"):
                return Response(json.dumps(metadata).encode(), request.full_url)
            self.assertEqual(request.full_url, f"{client.DEFAULT_URL}/devices/{DEVICE}/snapshot/archive?sha256={metadata['sha256']}")
            return Response(data, request.full_url, headers or {
                "X-Archive-Sha256": hashlib.sha256(data).hexdigest(), "X-Snapshot-Sha256": metadata["sha256"]})
        opener = FakeOpener(handle)
        return client.HttpClient(client.DEFAULT_URL, TOKEN, opener), opener

    def test_config_binds_exact_https_origin_and_api_path_without_plaintext_token(self):
        key_file = self.root / "private-key.txt"
        key_file.write_text(TOKEN, encoding="utf-8")
        key_file.chmod(0o600)
        config = self.root / "config.json"
        args = argparse.Namespace(base_url=client.DEFAULT_URL, config=config, key_file=key_file, replace=False)
        opener = FakeOpener(lambda r: Response(b'{"tokenKind":"analyst"}', r.full_url))
        client.configure(args, self.vault, opener)
        saved = json.loads(config.read_text())
        self.assertEqual(set(saved), {"base_url", "credential_target"})
        self.assertNotIn(TOKEN, config.read_text())
        self.assertEqual(self.vault.values[saved["credential_target"]], TOKEN)
        self.assertEqual(client.config_load(config), saved)
        for changed_url in ("https://elsewhere.example/api/fitdiary/v1", client.DEFAULT_URL + "/other"):
            config.write_text(json.dumps({**saved, "base_url": changed_url}), encoding="utf-8")
            with self.assertRaises(client.ClientError):
                client.config_load(config)
        self.assertEqual(self.vault.reads, [])

    def test_unsafe_urls_and_device_tokens_rejected_before_network(self):
        for url in ("http://example.test/api", "https://user:secret@example.test/api", "https://example.test/api?token=x",
                    "https://example.test/api#fragment", "https://example.test/%2e%2e/api", "https://example.test/api/../admin"):
            with self.assertRaises(client.ClientError):
                client.HttpClient(url, TOKEN)
        with self.assertRaises(client.ClientError):
            client.HttpClient(client.DEFAULT_URL, "fd_device_" + "x" * 40)

    def test_pinned_download_verifies_both_hashes_extracts_new_directory_and_never_saves_credentials(self):
        data, metadata = self.fixture()
        http, opener = self.http(data, metadata)
        destination = self.root / "download"
        result = client.download(http, DEVICE, destination)
        self.assertTrue(result["downloaded"])
        self.assertEqual(len(opener.requests), 2)
        self.assertTrue((destination / "diary.json").is_file())
        self.assertEqual((destination / "snapshot.zip").read_bytes(), data)
        receipt = json.loads((destination / "snapshot-metadata.json").read_text())
        self.assertEqual(receipt["downloadArchiveSha256"], hashlib.sha256(data).hexdigest())
        self.assertNotEqual(receipt["archiveSha256"], receipt["downloadArchiveSha256"])
        for path in destination.rglob("*"):
            if path.is_file():
                self.assertNotIn(TOKEN.encode(), path.read_bytes())
        with self.assertRaises(client.ClientError):
            client.download(http, DEVICE, destination)
        self.assertEqual((destination / "snapshot.zip").read_bytes(), data)

    def test_hash_mismatch_and_wrong_pinned_content_leave_no_output(self):
        data, metadata = self.fixture()
        cases = [({"X-Archive-Sha256": "f" * 64, "X-Snapshot-Sha256": metadata["sha256"]}, metadata),
                 ({"X-Archive-Sha256": hashlib.sha256(data).hexdigest(), "X-Snapshot-Sha256": "f" * 64}, metadata),
                 ({"X-Archive-Sha256": hashlib.sha256(data).hexdigest(), "X-Snapshot-Sha256": "f" * 64}, {**metadata, "sha256": "f" * 64})]
        for headers, info in cases:
            http, _ = self.http(data, info, headers=headers)
            destination = self.root / str(uuid.uuid4())
            with self.assertRaises(client.ClientError):
                client.download(http, DEVICE, destination)
            self.assertFalse(destination.exists())

    def test_traversal_symlink_duplicate_and_expanded_limit_reject_before_extraction(self):
        data, metadata = self.fixture()
        outside = self.root / "outside.txt"
        outside.write_text("preserved")
        members = [zipfile.ZipInfo("../outside.txt"), zipfile.ZipInfo("meal_photos/link.jpg"),
                   zipfile.ZipInfo("diary.json"), zipfile.ZipInfo("meal_audio/large.wav")]
        members[1].create_system = 3
        members[1].external_attr = (stat.S_IFLNK | 0o777) << 16
        for index, member in enumerate(members):
            output = io.BytesIO(data)
            with zipfile.ZipFile(output, "a", zipfile.ZIP_DEFLATED) as archive:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    archive.writestr(member, b"x" * (4 * 1024 * 1024 + 1) if index == 3 else b"../outside.txt")
            bad = output.getvalue()
            http, _ = self.http(bad, metadata)
            destination = self.root / str(uuid.uuid4())
            with self.assertRaises(client.ClientError):
                client.download(http, DEVICE, destination)
            self.assertFalse(destination.exists())
            self.assertEqual(outside.read_text(), "preserved")

    def test_publish_retry_uses_same_immutable_id_and_preserves_body_without_echoing_it(self):
        body = self.root / "report.txt"
        body.write_text("Синтетический разбор.\nВторая строка.\n", encoding="utf-8")
        args = argparse.Namespace(device=DEVICE, id=str(uuid.uuid4()), snapshot_sha="b" * 64,
                                  title="Тест", body_file=body)
        recorded = []
        def handler(request):
            payload = json.loads(request.data)
            recorded.append(payload)
            self.assertEqual(request.get_header("Idempotency-key"), args.id)
            return Response(json.dumps({**payload, "deviceId": DEVICE, "isStale": False}).encode(), request.full_url)
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, FakeOpener(handler))
        first = client.publish(http, args)
        second = client.publish(http, args)
        self.assertEqual(recorded[0], recorded[1])
        self.assertEqual(recorded[0]["body"], body.read_text(encoding="utf-8"))
        self.assertEqual(first, second)
        self.assertNotIn("body", first)

    def test_plan_delivery_uses_recipient_from_pinned_diary_and_rejects_wrong_profile(self):
        document = {"format": "fitdiary-plan/1", "key": "example", "name": "Моя неделя",
                    "week": [{"dayOfWeek": n} for n in range(1, 8)], "templates": [{"name": "A"}]}
        path = self.root / "week.json"
        path.write_text(json.dumps(document), encoding="utf-8")
        args = argparse.Namespace(device=DEVICE, snapshot_sha="a" * 64, id=str(uuid.uuid4()),
                                  plan_file=path, athlete_id=2)
        received = []
        def handler(request):
            if request.get_method() == "GET":
                self.assertTrue(request.full_url.endswith(f"/devices/{DEVICE}/snapshot/diary?sha256={args.snapshot_sha}"))
                diary = {"settings": {"diaryId": DIARY}, "tables": {"athletes": [
                    {"id": 1, "isArchived": 1}, {"id": 2, "isArchived": 0}]}}
                return Response(json.dumps(diary).encode(), request.full_url)
            received.append(json.loads(request.data))
            return Response(json.dumps({**received[-1], "deviceId": DEVICE}).encode(), request.full_url)
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, FakeOpener(handler))
        client.publish_plan(http, args)
        self.assertEqual(json.loads(received[0]["body"]), {"format": "fitdiary-plan-delivery/1",
                         "diaryId": DIARY, "athleteId": 2, "plan": document})
        for invalid in [1, 3]:
            args.athlete_id = invalid
            with self.assertRaises(client.ClientError):
                client.publish_plan(http, args)
        self.assertEqual(len(received), 1)

    def test_redirects_and_http_errors_never_print_tokens_response_bodies_or_private_data(self):
        with self.assertRaises(client.ClientError):
            client.NoRedirect().redirect_request(None, None, 302, "", {}, "https://other.example/")
        def failure(request):
            raise urllib.error.HTTPError(request.full_url, 409, TOKEN, {}, io.BytesIO(b"PRIVATE-DIARY"))
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, FakeOpener(failure))
        with self.assertRaises(client.ClientError) as raised:
            http.json("/devices")
        self.assertNotIn(TOKEN, str(raised.exception))
        self.assertNotIn("PRIVATE-DIARY", str(raised.exception))
        relocated = FakeOpener(lambda r: Response(b"{}", "https://other.example/api"))
        with self.assertRaises(client.ClientError):
            client.HttpClient(client.DEFAULT_URL, TOKEN, relocated).json("/devices")
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            self.assertEqual(client.main(["--key", TOKEN], vault=self.vault), 1)
        self.assertNotIn(TOKEN, errors.getvalue())

    def test_queue_status_paginates_and_returns_only_the_highest_valid_addressed_revision(self):
        def report(key, diary=DIARY, athlete=2, device=DEVICE):
            body = {"format": "fitdiary-plan-delivery/1", "diaryId": diary, "athleteId": athlete, "plan": daily_plan(key)}
            return {"id": str(uuid.uuid4()), "deviceId": device, "status": "ready", "body": json.dumps(body), "isStale": True}
        selected = report("daily-queue-20261210-010")
        first = [report("daily-queue-20261211", diary=DEVICE), report("daily-queue-20261211", athlete=3),
                 report("daily-queue-20261211", device=DIARY), report("daily-queue-20261320"),
                 {**selected, "body": "Обычный приватный отчёт."}, report("daily-queue-20261210-009")]
        second = [selected, report("daily-queue-20261210-010"), report("daily-queue-20261210")]
        start = f"{client.DEFAULT_URL}/reports?deviceId={DEVICE}&limit=10"
        cursor = first[-1]["id"]
        def handle(request):
            self.assertEqual(request.get_method(), "GET")
            self.assertIn(request.full_url, (start, start + "&before=" + cursor))
            page = {"reports": first, "nextCursor": cursor} if request.full_url == start else {"reports": second, "nextCursor": None}
            return Response(json.dumps(page).encode(), request.full_url)
        opener = FakeOpener(handle)
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, opener)
        self.assertEqual(client.queue_status(http, DEVICE, DIARY, 2),
                         {"id": selected["id"], "plan": json.loads(selected["body"])["plan"]})
        self.assertEqual(client.queue_status(http, DEVICE, DIARY, 5), {"id": None, "plan": None})
        self.assertEqual(len(opener.requests), 4)

    def test_daily_publish_rejects_invalid_revision_ids_and_rows_before_any_request(self):
        valid = daily_plan()
        client.validate_daily_queue(valid)
        visit = valid["templates"][0]
        name = visit["name"]
        row = visit["exercises"][0]
        def visits(*values):
            return {"templates": list(values)}
        invalid = [
            {"key": "daily-queue-20260230"}, {"key": "daily-queue-20261210-1"}, {"strengthMode": "weekly"},
            {"activities": [{"name": "Другое"}]}, visits(), visits(*[visit] * 4), visits(visit, {**visit, "name": name + " Б"}),
            visits({**visit, "name": name.upper()}), visits({**visit, "name": name + "🐟" * 24}),
            visits({**visit, "name": "00000000-0000-0000-0000-000000000000 | Тест"}),
            visits({**visit, "name": name.replace(" | ", "|")}), visits({**visit, "exercises": []}),
            visits({**visit, "exercises": [row, {**row, "name": " ЖИМ  НОГАМИ "}]}),
            visits({**visit, "exercises": [{**row, "targetSets": True}]}),
            visits({**visit, "exercises": [{**row, "targetReps": 1000}]}),
            visits({**visit, "exercises": [{**row, "note": "а" * 501}]}),
            visits({**visit, "exercises": [{**row, "weight": 5}]}),
            {"week": [valid["week"][0]] * 7},
        ]
        args = argparse.Namespace(device=DEVICE, snapshot_sha="a" * 64, id=str(uuid.uuid4()),
                                  plan_file=self.root / "daily.json", athlete_id=2)
        opener = FakeOpener(lambda _: self.fail("Invalid daily plan reached the network"))
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, opener)
        for bad in invalid:
            with self.subTest(bad=bad):
                args.plan_file.write_text(json.dumps({**valid, **bad}), encoding="utf-8")
                with self.assertRaises(client.ClientError):
                    client.publish_plan(http, args)
        self.assertFalse(opener.requests)

    def test_cli_me_only_outputs_selected_metadata_never_unexpected_server_secret(self):
        config = self.root / "config.json"
        target = client.credential_target(client.DEFAULT_URL)
        config.write_text(json.dumps({"base_url": client.DEFAULT_URL, "credential_target": target}), encoding="utf-8")
        self.vault.values[target] = TOKEN
        payload = {"accountId": DIARY, "username": "synthetic", "tokenKind": "analyst", "expiresAt": "2027-01-01", "accessToken": TOKEN}
        opener = FakeOpener(lambda r: Response(json.dumps(payload).encode(), r.full_url))
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            result = client.main(["--config", str(config), "me"], vault=self.vault, opener=opener)
        self.assertEqual(result, 0)
        self.assertNotIn(TOKEN, stdout.getvalue())
        self.assertEqual(json.loads(stdout.getvalue())["username"], "synthetic")


if __name__ == "__main__":
    unittest.main()
