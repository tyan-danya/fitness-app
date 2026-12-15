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
# Kotlin NutritionRepository.fingerprint, including an emoji (two UTF-16 code units).
MEAL = {"id": 41, "athleteId": 2, "epochDay": 20000, "timestamp": 1728000248123, "name": "Чай 🍵",
        "calories": 0, "proteinG": 0, "fatG": 0.0, "carbsG": 0, "mealType": "SNACK", "servingG": None,
        "needsEstimate": 1, "photoPath": "meal_photos/abc.jpg", "audioPath": "meal_audio/def.wav",
        "audioDurationMs": 1234}
FINGERPRINT = "f082571f307d9bdc5c2244288ba8e0e3647f50c3caf170a5c29ba106f46eec75"
ESTIMATE = {"mealId": 41, "fingerprint": FINGERPRINT, "servingG": 220, "calories": 20,
            "proteinG": 0, "fatG": 0, "carbsG": 5}
VOICE_NOTE = {**MEAL, "name": "Голосовая запись еды"}
PHOTO_NOTE = {**MEAL, "name": "Фото еды", "audioPath": None, "audioDurationMs": None}
MEAL_NAME = {"mealId": 41, "fingerprint": "54f450340905d9cc9cbfbe36b79159f841fed5503b640579781d9eafb997d2e5",
             "name": "Омлет с сыром"}


def nutrition_diary(*meals):
    return {"settings": {"diaryId": DIARY}, "tables": {
        "athletes": [{"id": 2, "isArchived": 0}], "meals": list(meals)}}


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

    def test_pending_meal_names_local_only_exact_placeholders_with_matching_media(self):
        path = self.root / "diary.json"
        photo = {**PHOTO_NOTE, "id": 42, "needsEstimate": 0, "calories": 200, "servingG": 150}
        ignored = [{**VOICE_NOTE, "id": 43, "audioPath": None}, {**VOICE_NOTE, "id": 44, "audioPath": " "},
                   {**VOICE_NOTE, "id": 45, "name": "Фото еды", "photoPath": None},
                   {**VOICE_NOTE, "id": 46, "athleteId": 1}, {**VOICE_NOTE, "id": 47, "name": "Фото еды "},
                   {**VOICE_NOTE, "id": 48, "name": "голосовая запись еды"}, {**MEAL, "id": 49}]
        path.write_text(json.dumps(nutrition_diary(VOICE_NOTE, photo, *ignored)), encoding="utf-8")
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            result = client.main(["pending-meal-names", "--diary-file", str(path), "--athlete-id", "2"],
                                 vault=self.vault, opener=FakeOpener(lambda _: self.fail("Unexpected network access")))
        self.assertEqual(result, 0)
        self.assertEqual(self.vault.reads, [])
        self.assertEqual(json.loads(stdout.getvalue()), {"diaryId": DIARY, "athleteId": 2, "items": [
            {"mealId": 41, "fingerprint": MEAL_NAME["fingerprint"], "epochDay": 20000},
            {"mealId": 42, "fingerprint": client.meal_name_fingerprint(photo), "epochDay": 20000}]})

    def test_meal_name_jvm_hash_is_independent_of_nutrition_but_bound_to_media_and_identity(self):
        estimated = {**VOICE_NOTE, "needsEstimate": 0, "calories": 300, "proteinG": 12,
                     "servingG": 200.0, "caloriesPer100": 150, "mealType": "BREAKFAST"}
        self.assertEqual(client.meal_name_fingerprint(estimated), MEAL_NAME["fingerprint"])
        self.assertEqual(client.meal_name_fingerprint(PHOTO_NOTE),
                         "b5df8030e921d9a70432a07ab8f2d6d22d9b6e170c60d7cf8004751549fabbed")
        for field in ("id", "athleteId", "epochDay", "timestamp", "name", "photoPath", "audioPath", "audioDurationMs"):
            self.assertNotEqual(client.meal_name_fingerprint({**VOICE_NOTE, field: None}), MEAL_NAME["fingerprint"])

    def test_pending_meal_names_excludes_only_matching_valid_deliveries_across_pages(self):
        args = argparse.Namespace(device=DEVICE, athlete_id=2, diary_file=self.root / "diary.json")
        photo = {**PHOTO_NOTE, "id": 42}
        other = {**MEAL_NAME, "mealId": 42, "fingerprint": client.meal_name_fingerprint(photo)}
        args.diary_file.write_text(json.dumps(nutrition_diary({**VOICE_NOTE, "needsEstimate": 0}, photo)), encoding="utf-8")
        def report(*items, diary=DIARY, athlete=2, fmt="fitdiary-meal-names/1"):
            body = {"format": fmt, "diaryId": diary, "athleteId": athlete, "items": items}
            return {"id": str(uuid.uuid4()), "deviceId": DEVICE, "status": "ready", "body": json.dumps(body),
                    "sourceSnapshotSha256": "b" * 64, "isStale": True}
        first = [report(other, diary=DEVICE), report(other, athlete=1), {**report(other), "deviceId": DIARY},
                 {**report(other), "status": "pending"}, {**report(other), "sourceSnapshotSha256": "bad"},
                 report({**other, "fingerprint": "b" * 64}), report(other, fmt=client.NUTRITION_FORMAT),
                 report(other, other), report(other, {**MEAL_NAME, "name": "Фото еды"}), report({**other, "name": ""})]
        first_url = f"{client.DEFAULT_URL}/reports?deviceId={DEVICE}&limit=10"
        cursor = first[-1]["id"]
        def handle(request):
            self.assertEqual(request.get_method(), "GET")
            if request.full_url == first_url:
                page = {"reports": first, "nextCursor": cursor}
            else:
                self.assertEqual(request.full_url, first_url + "&before=" + cursor)
                page = {"reports": [report(MEAL_NAME)], "nextCursor": None}
            return Response(json.dumps(page).encode(), request.full_url)
        opener = FakeOpener(handle)
        result = client.pending_meal_names(args, client.HttpClient(client.DEFAULT_URL, TOKEN, opener))
        self.assertEqual([r["mealId"] for r in result["items"]], [42])
        self.assertEqual(len(opener.requests), 2)

    def test_publish_meal_names_cli_pins_snapshot_and_can_retry_after_macros(self):
        config = self.root / "config.json"
        target = client.credential_target(client.DEFAULT_URL)
        config.write_text(json.dumps({"base_url": client.DEFAULT_URL, "credential_target": target}), encoding="utf-8")
        self.vault.values[target] = TOKEN
        path = self.root / "names.json"
        payload = {"diaryId": DIARY, "athleteId": 2, "items": [MEAL_NAME]}
        path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        report_id, sha = str(uuid.uuid4()), "c" * 64
        def handle(request):
            if request.get_method() == "GET":
                self.assertEqual(request.full_url, f"{client.DEFAULT_URL}/devices/{DEVICE}/snapshot/diary?sha256={sha}")
                diary = nutrition_diary({**VOICE_NOTE, "needsEstimate": 0, "servingG": 150, "calories": 250})
                return Response(json.dumps(diary).encode(), request.full_url)
            self.assertEqual(request.full_url, f"{client.DEFAULT_URL}/devices/{DEVICE}/reports")
            self.assertEqual(request.get_header("Idempotency-key"), report_id)
            sent = json.loads(request.data)
            self.assertEqual(sent["sourceSnapshotSha256"], sha)
            self.assertEqual(json.loads(sent["body"]), {"format": "fitdiary-meal-names/1", **payload})
            return Response(json.dumps({**sent, "deviceId": DEVICE}).encode(), request.full_url)
        opener = FakeOpener(handle)
        for _ in range(2):
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                result = client.main(["--config", str(config), "publish-meal-names", "--device", DEVICE, "--athlete-id", "2",
                                      "--snapshot-sha", sha, "--id", report_id, "--title", "Блюда", "--names-file", str(path)],
                                     vault=self.vault, opener=opener)
            self.assertEqual(result, 0)
            self.assertTrue(json.loads(stdout.getvalue())["published"])
            self.assertNotIn(MEAL_NAME["name"], stdout.getvalue())
        self.assertEqual(opener.requests[1].data, opener.requests[3].data)

    def test_publish_meal_names_rejects_invalid_names_and_stale_or_misdirected_sources(self):
        args = argparse.Namespace(device=DEVICE, athlete_id=2, names_file=self.root / "names.json",
                                  snapshot_sha="b" * 64, id=str(uuid.uuid4()), title="Блюда")
        valid = {"diaryId": DIARY, "athleteId": 2, "items": [MEAL_NAME]}
        def reject(payload, diary):
            args.names_file.write_text(json.dumps(payload), encoding="utf-8")
            def handle(request):
                self.assertEqual(request.get_method(), "GET")
                return Response(json.dumps(diary).encode(), request.full_url)
            with self.assertRaises(client.ClientError):
                client.publish_meal_names(client.HttpClient(client.DEFAULT_URL, TOKEN, FakeOpener(handle)), args)
        diary = nutrition_diary(VOICE_NOTE)
        for changes in ({"athleteId": 1}, {"diaryId": DEVICE}, {"items": []}, {"items": [MEAL_NAME] * 2},
                        {"items": [{**MEAL_NAME, "mealId": i + 1} for i in range(101)]}, {"format": client.MEAL_NAMES_FORMAT}):
            reject({**valid, **changes}, diary)
        for changes in ({"mealId": True}, {"fingerprint": "e" * 64}, {"proteinG": 1}, {"fingerprint": "bad"}):
            reject({**valid, "items": [{**MEAL_NAME, **changes}]}, diary)
        client.validate_meal_name_items([{**MEAL_NAME, "name": "🍵" * 50}])
        for name in ("", " ", None, True, "Фото еды", "Голосовая запись еды", " Чай", "Чай ", "а" * 101, "🍵" * 50 + "а",
                     "Чай\tс молоком", "Чай\nс молоком", "Чай\x00!", "Чай\x85!", "Чай\u2028!", "Чай\u2029!", "\udfff"):
            reject({**valid, "items": [{**MEAL_NAME, "name": name}]}, diary)
        for changes in ({"athleteId": 1}, {"audioPath": None}, {"name": "Моё блюдо"}, {"audioDurationMs": 555}):
            reject(valid, nutrition_diary({**VOICE_NOTE, **changes}))
        reject(valid, nutrition_diary())
        diary["tables"]["athletes"][0]["isArchived"] = 1
        reject(valid, diary)

    def test_pending_nutrition_local_no_vault_and_jvm_hash(self):
        path = self.root / "diary.json"
        other = {**MEAL, "id": 42, "athleteId": 1}
        calculated = {**MEAL, "id": 43, "needsEstimate": 0}
        path.write_text(json.dumps(nutrition_diary(other, MEAL, calculated)), encoding="utf-8")
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            result = client.main(["pending-nutrition", "--diary-file", str(path), "--athlete-id", "2"],
                                 vault=self.vault, opener=FakeOpener(lambda _: self.fail("Unexpected network access")))
        self.assertEqual(result, 0)
        self.assertEqual(self.vault.reads, [])
        self.assertEqual(json.loads(stdout.getvalue()), {"diaryId": DIARY, "athleteId": 2, "items": [
            {"mealId": 41, "fingerprint": FINGERPRINT, "servingG": None, "epochDay": 20000}]})
        fractional = {**MEAL, "servingG": 123.5, "caloriesPer100": 0.00001, "proteinPer100": 0.001,
                      "fatPer100": 8.125, "carbsPer100": 0.25}
        self.assertEqual(client.meal_fingerprint(fractional),
                         "07e14c32d18ea2fc75915f5ba14b3b8e157248170fae545ad60719877d549d0c")
        self.assertNotEqual(client.meal_fingerprint({**MEAL, "audioDurationMs": 1235}), FINGERPRINT)

    def test_pending_nutrition_filters_only_valid_deliveries_for_unchanged_meals(self):
        second = {**MEAL, "id": 42, "name": "Кофе", "servingG": 100}
        updated = {**ESTIMATE, "mealId": 42, "fingerprint": client.meal_fingerprint(second), "servingG": 100}
        args = argparse.Namespace(device=DEVICE, athlete_id=2, diary_file=self.root / "diary.json")
        args.diary_file.write_text(json.dumps(nutrition_diary(MEAL, second)), encoding="utf-8")
        def report(*items, diary=DIARY, athlete=2):
            body = {"format": client.NUTRITION_FORMAT, "diaryId": diary, "athleteId": athlete, "items": items}
            return {"id": str(uuid.uuid4()), "deviceId": DEVICE, "status": "ready", "body": json.dumps(body),
                    "sourceSnapshotSha256": "b" * 64, "isStale": True}
        first = [report(updated, diary=DEVICE), report(updated, athlete=3), {**report(updated), "deviceId": DIARY},
                 {**report(updated), "status": "pending"}, {**report(updated), "sourceSnapshotSha256": "broken"},
                 report({**updated, "fingerprint": "d" * 64}), report({**updated, "servingG": 120}),
                 report(updated, updated), report(updated, {"bad": True}), {**report(updated), "body": "Обычный отчёт"}]
        start = f"{client.DEFAULT_URL}/reports?deviceId={DEVICE}&limit=10"
        cursor = first[-1]["id"]
        def handle(request):
            self.assertEqual(request.get_method(), "GET")
            if request.full_url == start:
                page = {"reports": first, "nextCursor": cursor}
            else:
                self.assertEqual(request.full_url, start + "&before=" + cursor)
                page = {"reports": [report(ESTIMATE, {**updated, "fingerprint": "a" * 64})], "nextCursor": None}
            return Response(json.dumps(page).encode(), request.full_url)
        opener = FakeOpener(handle)
        result = client.pending_nutrition(args, client.HttpClient(client.DEFAULT_URL, TOKEN, opener))
        self.assertEqual([r["mealId"] for r in result["items"]], [42])
        self.assertEqual(len(opener.requests), 2)

    def test_publish_nutrition_pins_diary_and_posts_portion_totals_with_idempotent_id(self):
        second = {**MEAL, "id": 42, "servingG": 210}
        without_grams = {**ESTIMATE, "mealId": 42, "fingerprint": client.meal_fingerprint(second)}
        del without_grams["servingG"]
        payload = {"diaryId": DIARY, "athleteId": 2, "items": [ESTIMATE, without_grams]}
        args = argparse.Namespace(device=DEVICE, athlete_id=2, estimates_file=self.root / "estimates.json",
                                  snapshot_sha="a" * 64, id=str(uuid.uuid4()), title="КБЖУ за день")
        args.estimates_file.write_text(json.dumps(payload), encoding="utf-8")
        def handle(request):
            if request.get_method() == "GET":
                self.assertEqual(request.full_url, f"{client.DEFAULT_URL}/devices/{DEVICE}/snapshot/diary?sha256={args.snapshot_sha}")
                return Response(json.dumps(nutrition_diary(MEAL, second)).encode(), request.full_url)
            self.assertEqual(request.full_url, f"{client.DEFAULT_URL}/devices/{DEVICE}/reports")
            self.assertEqual(request.get_header("Idempotency-key"), args.id)
            sent = json.loads(request.data)
            self.assertEqual(sent["sourceSnapshotSha256"], args.snapshot_sha)
            self.assertEqual(sent["title"], args.title)
            self.assertEqual(json.loads(sent["body"]), {"format": "fitdiary-nutrition-delivery/1", **payload})
            return Response(json.dumps({**sent, "deviceId": DEVICE}).encode(), request.full_url)
        opener = FakeOpener(handle)
        http = client.HttpClient(client.DEFAULT_URL, TOKEN, opener)
        first = client.publish_nutrition(http, args)
        self.assertTrue(first["published"])
        self.assertEqual(first, client.publish_nutrition(http, args))
        self.assertEqual(opener.requests[1].data, opener.requests[3].data)

    def test_publish_nutrition_rejects_invalid_payloads_and_changed_sources_before_post(self):
        args = argparse.Namespace(device=DEVICE, athlete_id=2, estimates_file=self.root / "estimates.json",
                                  snapshot_sha="d" * 64, id=str(uuid.uuid4()), title="Расчёт")
        valid = {"diaryId": DIARY, "athleteId": 2, "items": [ESTIMATE]}
        def reject(payload, diary):
            args.estimates_file.write_text(json.dumps(payload), encoding="utf-8")
            def handle(request):
                self.assertEqual(request.get_method(), "GET")
                return Response(json.dumps(diary).encode(), request.full_url)
            with self.assertRaises(client.ClientError):
                client.publish_nutrition(client.HttpClient(client.DEFAULT_URL, TOKEN, FakeOpener(handle)), args)
        diary = nutrition_diary(MEAL)
        for changes in ({"athleteId": 1}, {"diaryId": DEVICE}, {"items": []}, {"items": [ESTIMATE] * 2},
                        {"items": [ESTIMATE] * 101}, {"items": [{k: v for k, v in ESTIMATE.items() if k != "servingG"}]}):
            reject({**valid, **changes}, diary)
        for changes in ({"mealId": True}, {"fingerprint": "b" * 64}, {"proteinG": float("nan")}, {"fatG": False},
                        {"carbsG": 221}, {"servingG": 0}, {"servingG": None}, {"calories": 1.5}, {"calories": 2201},
                        {"servingG": 100001}, {"calories": -1}, {"name": "extra"}, {"proteinG": float("inf")}):
            reject({**valid, "items": [{**ESTIMATE, **changes}]}, diary)
        for changes in ({"athleteId": 1}, {"needsEstimate": 0}, {"photoPath": None}, {"name": "edited"}):
            reject(valid, nutrition_diary({**MEAL, **changes}))
        weighed = {**MEAL, "servingG": 150}
        reject({**valid, "items": [{**ESTIMATE, "fingerprint": client.meal_fingerprint(weighed)}]}, nutrition_diary(weighed))
        reject(valid, nutrition_diary())
        diary["tables"]["athletes"][0]["isArchived"] = 1
        reject(valid, diary)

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
