#!/usr/bin/env python3
"""Manual analyst relay. Python 3.11+, stdlib only; never invokes an AI service."""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
from datetime import date
from decimal import Decimal
import getpass
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import uuid

# This module is deliberately stdlib-only; importing it does not import FastAPI or a server app.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "server"))
from fitdiary_sync.archive import MAX_DIARY, MAX_ZIP, InvalidArchive, validate_archive

DEFAULT_URL = "https://xn--b1aadfqb1a2ahe.xn--p1ai/api/fitdiary/v1"
DEFAULT_CONFIG = Path.home() / ".codex" / "fitdiary-sync.json"
MAX_JSON = 4 * 1024 * 1024
NUTRITION_FORMAT = "fitdiary-nutrition-delivery/1"
MEAL_NAMES_FORMAT = "fitdiary-meal-names/1"
MEAL_PLACEHOLDERS = {"Голосовая запись еды": "audioPath", "Фото еды": "photoPath"}
SHA = re.compile(r"[a-f0-9]{64}\Z")
KEY = re.compile(r"fd_analyst_[A-Za-z0-9_-]{32,128}\Z")
DAILY_KEY = re.compile(r"daily-queue-([0-9]{8})(?:-[0-9]{3})?\Z")


class ClientError(Exception):
    """Only deliberate, non-sensitive messages may reach the terminal."""


def identifier(value: str) -> str:
    try:
        parsed = uuid.UUID(value)
        if len(value) != 36 or parsed.int == 0:
            raise ValueError
        return str(parsed)
    except (ValueError, TypeError, AttributeError):
        raise ClientError("Нужен корректный UUID.") from None


def checksum(value: str) -> str:
    if not isinstance(value, str) or not SHA.fullmatch(value):
        raise ClientError("Нужен SHA-256 из 64 строчных шестнадцатеричных символов.")
    return value


def base_url(value: str) -> str:
    try:
        url = urllib.parse.urlsplit(value)
        if url.scheme != "https" or not url.hostname or url.username or url.password or url.query or url.fragment:
            raise ValueError
        host = url.hostname.encode("idna").decode("ascii").lower()
        if not re.fullmatch(r"[a-z0-9.-]+", host) or not re.fullmatch(r"(?:/[A-Za-z0-9_-]+)+/?", url.path):
            raise ValueError
        port = url.port
        authority = host if port in (None, 443) else f"{host}:{port}"
        return f"https://{authority}{url.path.rstrip('/')}"
    except (ValueError, UnicodeError):
        raise ClientError("Укажите HTTPS URL API без логина, пароля, query и fragment.") from None


def credential_target(url: str) -> str:
    return "FitDiarySync:" + hashlib.sha256(url.encode("utf-8")).hexdigest()


class Credential(ctypes.Structure):
    _fields_ = [
        ("Flags", wintypes.DWORD), ("Type", wintypes.DWORD), ("TargetName", wintypes.LPWSTR),
        ("Comment", wintypes.LPWSTR), ("LastWritten", wintypes.FILETIME),
        ("CredentialBlobSize", wintypes.DWORD), ("CredentialBlob", ctypes.POINTER(ctypes.c_ubyte)),
        ("Persist", wintypes.DWORD), ("AttributeCount", wintypes.DWORD), ("Attributes", ctypes.c_void_p),
        ("TargetAlias", wintypes.LPWSTR), ("UserName", wintypes.LPWSTR),
    ]


class WindowsVault:
    def __init__(self):
        if os.name != "nt":
            raise ClientError("Для ключа требуется Windows Credential Manager; текстовый fallback отключён.")
        self.api = ctypes.WinDLL("Advapi32.dll", use_last_error=True)
        self.api.CredWriteW.argtypes = [ctypes.POINTER(Credential), wintypes.DWORD]
        self.api.CredWriteW.restype = wintypes.BOOL
        self.api.CredReadW.argtypes = [wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD, ctypes.POINTER(ctypes.POINTER(Credential))]
        self.api.CredReadW.restype = wintypes.BOOL
        self.api.CredFree.argtypes = [ctypes.c_void_p]
        self.api.CredFree.restype = None

    def write(self, target: str, key: str):
        blob = key.encode("utf-8")
        if len(blob) > 2560:
            raise ClientError("Ключ превышает допустимый размер.")
        buffer = (ctypes.c_ubyte * len(blob)).from_buffer_copy(blob)
        item = Credential(Type=1, TargetName=target, Comment="FitDiary private analyst API",
                          CredentialBlobSize=len(blob), CredentialBlob=buffer, Persist=2, UserName="FitDiary analyst")
        if not self.api.CredWriteW(ctypes.byref(item), 0):
            raise ClientError("Windows не сохранил ключ. Запустите клиент в обычной сессии своего пользователя.")

    def read(self, target: str) -> str:
        pointer = ctypes.POINTER(Credential)()
        if not self.api.CredReadW(target, 1, 0, ctypes.byref(pointer)):
            raise ClientError("Ключ не найден в Windows Credential Manager; выполните configure.")
        try:
            value = pointer.contents
            if not 0 < value.CredentialBlobSize <= 2560:
                raise ClientError("Сохранённый ключ некорректен; выполните configure заново.")
            return ctypes.string_at(value.CredentialBlob, value.CredentialBlobSize).decode("utf-8")
        finally:
            self.api.CredFree(pointer)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ClientError("Перенаправление запрещено. Проверьте точный URL API.")


class HttpClient:
    def __init__(self, url: str, key: str, opener=None):
        self.url = base_url(url)
        if not KEY.fullmatch(key):
            raise ClientError("Требуется отдельный ключ аналитика FitDiary.")
        self.key = key
        self.opener = opener or urllib.request.build_opener(NoRedirect())

    def open(self, path: str, data: dict | None = None, report_id: str | None = None):
        if not path.startswith("/") or path.startswith("//") or ".." in path or "\\" in path:
            raise ClientError("Некорректный путь API.")
        body = None if data is None else json.dumps(data, ensure_ascii=False, allow_nan=False).encode("utf-8")
        headers = {"Authorization": "Bearer " + self.key, "Accept": "application/json", "User-Agent": "FitDiary-manual-relay/1"}
        if body is not None:
            headers["Content-Type"] = "application/json; charset=utf-8"
        if report_id:
            headers["Idempotency-Key"] = identifier(report_id)
        request = urllib.request.Request(self.url + path, data=body, headers=headers, method="GET" if body is None else "POST")
        try:
            response = self.opener.open(request, timeout=120)
            # Custom opener implementations and proxies must not bypass the no-redirect policy.
            if response.geturl() != request.full_url or not 200 <= response.status < 300:
                response.close()
                raise ClientError("Ответ пришёл не с запрошенного адреса API.")
            return response
        except urllib.error.HTTPError as error:
            status = error.code
            error.close()
            messages = {401: "Ключ истёк или отозван.", 403: "У ключа нет нужного доступа.",
                        404: "Запись или снимок не найден.", 409: "Конфликт: снимок изменился, ID разбора занят или достигнута квота. Повторите чтение метаданных; не меняйте ID успешного разбора.",
                        413: "Данные превышают лимит сервера.", 422: "Сервер отклонил формат запроса.",
                        429: "Слишком много запросов. Повторите позже."}
            if 300 <= status < 400:
                raise ClientError("Перенаправление запрещено. Проверьте точный URL API.") from None
            raise ClientError(messages.get(status, "Сервис временно недоступен.")) from None
        except (urllib.error.URLError, TimeoutError, OSError):
            raise ClientError("Не удалось установить защищённое соединение. Данные не выведены в ошибку.") from None

    def json(self, path: str, data: dict | None = None, report_id: str | None = None, *, limit: int = MAX_JSON) -> dict:
        with self.open(path, data, report_id) as response:
            raw = response.read(limit + 1)
        if len(raw) > limit:
            raise ClientError("Ответ сервера слишком большой.")
        try:
            result = json.loads(raw)
            if not isinstance(result, dict):
                raise ValueError
            return result
        except (ValueError, UnicodeError):
            raise ClientError("Некорректный ответ сервера.") from None


def config_load(path: Path) -> dict:
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 4096:
        raise ClientError("Настройка отсутствует или некорректна; выполните configure.")
    try:
        config = json.loads(path.read_text(encoding="utf-8"))
        if set(config) != {"base_url", "credential_target"}:
            raise ValueError
        url = base_url(config["base_url"])
        if url != config["base_url"] or config["credential_target"] != credential_target(url):
            raise ValueError
        return config
    except (ValueError, TypeError, KeyError):
        raise ClientError("URL не совпадает с привязкой ключа. Выполните configure для нужного сервиса.") from None


def configure(args, vault, opener=None):
    url = base_url(args.base_url)
    path = args.config
    if path.is_symlink() or (path.exists() and not args.replace):
        raise ClientError("Настройка уже существует. Для явной замены используйте --replace.")
    if args.key_file:
        source = args.key_file
        if source.is_symlink() or not source.is_file() or not 0 < source.stat().st_size <= 4096:
            raise ClientError("Нужен отдельный локальный файл ключа размером до 4 КБ.")
        if os.name != "nt" and source.stat().st_mode & 0o077:
            raise ClientError("Файл ключа доступен другим пользователям; установите права 600.")
        key = source.read_text(encoding="utf-8").strip()
    else:
        if not sys.stdin.isatty():
            raise ClientError("Для скрытого ввода откройте интерактивный терминал или используйте --key-file с приватным локальным файлом.")
        key = getpass.getpass("Ключ аналитика FitDiary (скрытый ввод): ").strip()
    client = HttpClient(url, key, opener)
    if client.json("/auth/me").get("tokenKind") != "analyst":
        raise ClientError("Нужен ключ аналитика, а не сессия телефона.")
    config = {"base_url": url, "credential_target": credential_target(url)}
    path.parent.mkdir(parents=True, exist_ok=True)
    descriptor, name = tempfile.mkstemp(prefix=".fitdiary-config-", dir=path.parent)
    temporary = Path(name)
    try:
        with os.fdopen(descriptor, "w", encoding="utf-8") as output:
            json.dump(config, output, ensure_ascii=False, indent=2)
            output.write("\n"); output.flush(); os.fsync(output.fileno())
        vault.write(config["credential_target"], key)
        if args.replace:
            os.replace(temporary, path)
        else:
            # Exclusive destination creation prevents replacing a config created concurrently.
            with path.open("x", encoding="utf-8") as output:
                output.write(temporary.read_text(encoding="utf-8"))
    finally:
        temporary.unlink(missing_ok=True)
    return {"configured": True, "base_url": url, "keyStorage": "Windows Credential Manager"}


def metadata(value: dict, expected_device: str | None = None) -> dict:
    try:
        result = {key: value[key] for key in ("deviceId", "revision", "sha256", "archiveSha256", "diaryId", "schemaVersion", "uploadedAt", "sizeBytes")}
        result["deviceId"] = identifier(result["deviceId"])
        identifier(result["diaryId"]); checksum(result["sha256"]); checksum(result["archiveSha256"])
        if expected_device and result["deviceId"] != expected_device:
            raise ValueError
        if any(type(result[key]) is not int or result[key] < 0 for key in ("revision", "schemaVersion", "sizeBytes")):
            raise ValueError
        if not isinstance(result["uploadedAt"], str) or len(result["uploadedAt"]) > 64:
            raise ValueError
        return result
    except (ValueError, TypeError, KeyError):
        raise ClientError("Некорректные метаданные снимка.") from None


def download(client: HttpClient, device: str, output: Path) -> dict:
    device = identifier(device)
    # Fetch metadata exactly once, then pin every byte to that immutable semantic SHA.
    info = metadata(client.json(f"/devices/{device}/snapshot"), device)
    output = output.absolute()
    if output.exists() or output.is_symlink() or not output.parent.is_dir():
        raise ClientError("--output-dir должен указывать на НОВУЮ папку внутри существующего каталога.")
    with tempfile.TemporaryDirectory(prefix=".fitdiary-download-", dir=output.parent) as temporary:
        stage = Path(temporary)
        archive = stage / "snapshot.zip"
        route = f"/devices/{device}/snapshot/archive?sha256={info['sha256']}"
        with client.open(route) as response, archive.open("xb") as target:
            if response.headers.get("X-Snapshot-Sha256") != info["sha256"]:
                raise ClientError("Сервер вернул другой снимок.")
            expected_archive = checksum(response.headers.get("X-Archive-Sha256", ""))
            count, digest = 0, hashlib.sha256()
            while chunk := response.read(64 * 1024):
                count += len(chunk)
                if count > MAX_ZIP:
                    raise ClientError("Архив превышает 100 МБ.")
                digest.update(chunk); target.write(chunk)
        if digest.hexdigest() != expected_archive:
            raise ClientError("Не совпала контрольная сумма архива.")
        objects = stage / "objects"
        objects.mkdir()
        try:
            checked = validate_archive(archive, objects)
        except InvalidArchive:
            raise ClientError("Архив отклонён: небезопасный путь, структура, размер или повреждение.") from None
        if checked.sha256 != info["sha256"] or checked.diary_id != info["diaryId"]:
            raise ClientError("Содержимое архива не соответствует выбранному снимку.")
        payload = stage / "payload"
        payload.mkdir()
        for relative, sha in checked.manifest.items():
            destination = payload / relative
            if not destination.resolve().is_relative_to(payload.resolve()):
                raise ClientError("Недопустимый путь извлечения.")
            destination.parent.mkdir(parents=True, exist_ok=True)
            with destination.open("xb") as target, (objects / sha).open("rb") as source:
                shutil.copyfileobj(source, target)
        shutil.copyfile(archive, payload / "snapshot.zip")
        receipt = {**info, "downloadArchiveSha256": digest.hexdigest(), "base_url": client.url}
        (payload / "snapshot-metadata.json").write_text(json.dumps(receipt, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        # mkdir is an exclusive claim; no existing directory or user file is ever replaced.
        expected_output = output.resolve()
        output.mkdir(mode=0o700)
        try:
            for member in payload.iterdir():
                member.rename(output / member.name)
        except BaseException:
            # Only remove the exact new directory that this call exclusively created.
            if output.is_symlink() or output.resolve() != expected_output:
                raise ClientError("Новая папка изменилась во время сохранения; очистка остановлена.") from None
            shutil.rmtree(output)
            raise
    return {"downloaded": True, "outputDirectory": str(output), "deviceId": device, "snapshotSha256": info["sha256"]}


def publish(client: HttpClient, args) -> dict:
    path = args.body_file
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 400_000:
        raise ClientError("Нужен локальный UTF-8 файл текста разбора размером до 400 КБ.")
    body = path.read_text(encoding="utf-8")
    return send_report(client, args, args.title, body)


def validate_daily_queue(plan: dict) -> None:
    """Match the portable Android plan format plus the finite daily prescription rules."""
    def require(condition, error):
        if not condition:
            raise ClientError(error)

    def text_field(value, limit, label, allow_empty=False):
        require(isinstance(value, str), f"Поле {label} должно содержать текст.")
        value = value.strip()
        require((allow_empty or value) and len(value.encode("utf-16-le")) // 2 <= limit,
                f"Недопустимая длина поля {label}.")
        return value

    def integer(value, low, high, label):
        require(type(value) is int and low <= value <= high, f"Некорректное число в поле {label}.")
        return value

    require(isinstance(plan, dict) and plan.keys() <= {
        "format", "key", "name", "overview", "week", "templates", "activities", "sources", "strengthMode"
    }, "Некорректные поля ежедневного плана.")
    match = DAILY_KEY.fullmatch(plan.get("key", "")) if isinstance(plan.get("key"), str) else None
    require(match is not None, "Нужен ключ daily-queue-YYYYMMDD или daily-queue-YYYYMMDD-NNN.")
    try:
        date.fromisoformat(match[1])
    except ValueError:
        raise ClientError("Дата в ключе ежедневного плана некорректна.") from None
    require(plan.get("format") == "fitdiary-plan/1" and plan.get("strengthMode") == "sequence"
            and plan.get("activities") == [], "Для ежедневного плана нужны strengthMode=sequence и пустые activities.")
    text_field(plan.get("name"), 120, "name")
    text_field(plan.get("overview"), 8000, "overview")
    week = plan.get("week")
    require(isinstance(week, list) and len(week) == 7, "Для совместимости нужны семь строк week.")
    days = set()
    for row in week:
        require(isinstance(row, dict) and set(row) == {"dayOfWeek", "morning", "strength", "home"},
                "Неверный формат строки week.")
        days.add(integer(row["dayOfWeek"], 1, 7, "dayOfWeek"))
        for label in ("morning", "strength", "home"):
            text_field(row[label], 1500, label)
    require(len(days) == 7, "Дни недели должны быть уникальными.")
    visits = plan.get("templates")
    require(isinstance(visits, list) and 1 <= len(visits) <= 3, "В ежедневном плане должно быть 1–3 назначения.")
    seen_ids = set()
    for visit in visits:
        require(isinstance(visit, dict) and set(visit) == {"name", "exercises"}, "Некорректные поля назначения.")
        name = text_field(visit["name"], 80, "templates.name")
        prescription_id, separator, title = name.partition(" | ")
        require(name == visit["name"] and separator and title.strip() and identifier(prescription_id) == prescription_id,
                "Название назначения должно начинаться с канонического UUID и разделителя « | ».")
        require(prescription_id not in seen_ids, "UUID назначений внутри очереди должны быть уникальными.")
        seen_ids.add(prescription_id)
        exercises = visit["exercises"]
        require(isinstance(exercises, list) and 1 <= len(exercises) <= 100, "В назначении нужно 1–100 упражнений.")
        seen_exercises = set()
        for row in exercises:
            require(isinstance(row, dict) and row.keys() <=
                    {"name", "muscleGroup", "equipment", "targetSets", "targetReps", "note"},
                    "Некорректные поля упражнения.")
            identity_parts = []
            for label, limit in (("name", 120), ("muscleGroup", 80), ("equipment", 80)):
                value = row.get(label, "Другое" if label == "equipment" else None)
                normalized = " ".join(value.split()) if isinstance(value, str) else value
                identity_parts.append(text_field(normalized, limit, label).lower())
            identity = tuple(identity_parts)
            require(identity not in seen_exercises, "В назначении повторяется упражнение.")
            seen_exercises.add(identity)
            integer(row.get("targetSets", 3), 1, 100, "targetSets")
            if row.get("targetReps") is not None:
                integer(row["targetReps"], 1, 999, "targetReps")
            if row.get("note") is not None:
                text_field(row["note"], 500, "note", allow_empty=True)
    sources = plan.get("sources", [])
    require(isinstance(sources, list) and len(sources) <= 10, "Некорректный список источников.")
    for source in sources:
        require(isinstance(source, dict) and set(source) == {"title", "url"}, "Некорректные поля источника.")
        text_field(source["title"], 200, "sources.title")
        address = text_field(source["url"], 2048, "sources.url")
        require(not re.search(r"[\s<>\\{}|\"^\x00-\x1f]|%(?![A-Fa-f0-9]{2})", address), "Некорректный URL источника.")
        try:
            url = urllib.parse.urlsplit(address)
        except ValueError:
            raise ClientError("Некорректный URL источника.") from None
        require(url.scheme == "https" and url.hostname and url.username is None, "Для источника нужна HTTPS-ссылка.")


def report_envelopes(client: HttpClient, device: str, diary_id: str, athlete_id: int):
    """Yield only structured reports addressed to this device, diary and athlete, newest first."""
    device, diary_id = identifier(device), identifier(diary_id)
    if type(athlete_id) is not int or not 1 <= athlete_id < 2**63:
        raise ClientError("Нужен положительный числовой ID профиля.")
    base = f"/reports?deviceId={device}&limit=10"
    path, seen_cursors = base, set()
    while True:
        page = client.json(path)
        if not isinstance(page.get("reports"), list) or "nextCursor" not in page:
            raise ClientError("Сервер вернул некорректную страницу отчётов.")
        for report in page["reports"]:
            if not isinstance(report, dict) or report.get("status") != "ready" or report.get("deviceId") != device:
                continue
            try:
                envelope = json.loads(report.get("body", ""))
                if (not isinstance(envelope, dict) or envelope.get("diaryId") != diary_id
                        or type(envelope.get("athleteId")) is not int or envelope["athleteId"] != athlete_id):
                    continue
                report_id = identifier(report.get("id"))
                if envelope.get("format") in (NUTRITION_FORMAT, MEAL_NAMES_FORMAT):
                    checksum(report.get("sourceSnapshotSha256"))
                    if report_id != report["id"]:
                        continue
            except (ClientError, TypeError, ValueError, RecursionError):
                continue
            yield report_id, envelope
        if page["nextCursor"] is None:
            return
        cursor = identifier(page["nextCursor"])
        if cursor in seen_cursors:
            raise ClientError("Сервер повторил указатель страницы отчётов.")
        seen_cursors.add(cursor)
        path = f"{base}&before={cursor}"


def queue_status(client: HttpClient, device: str, diary_id: str, athlete_id: int) -> dict:
    best = {"id": None, "plan": None}
    for report_id, envelope in report_envelopes(client, device, diary_id, athlete_id):
        if set(envelope) != {"format", "diaryId", "athleteId", "plan"} or envelope["format"] != "fitdiary-plan-delivery/1":
            continue
        plan = envelope["plan"]
        try:
            validate_daily_queue(plan)
        except (ClientError, TypeError, ValueError, RecursionError):
            continue
        # Pages are newest first. On equal revision keep the first publication encountered.
        if best["plan"] is None or plan["key"] > best["plan"]["key"]:
            best = {"id": report_id, "plan": plan}
    return best


def fingerprint_fields(fields: tuple) -> str:
    strings = ("null" if v is None else str(v) for v in fields)
    text = "".join(f"{len(s.encode('utf-16-le')) // 2}:{s}" for s in strings)
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def meal_fingerprint(meal: dict) -> str:
    """NutritionRepository.fingerprint: Room Double fields, JVM null/boolean and UTF-16 lengths."""
    def number(value):
        if value is None:
            return None
        if type(value) not in (float, int) or not -1e100 < value < 1e100:
            raise ClientError("Некорректное число в приёме пищи.")
        value = float(value)
        if value == 0 or 1e-3 <= abs(value) < 1e7:
            return str(value)
        mantissa, exponent = format(Decimal(str(value)).normalize(), "E").split("E")
        return (mantissa if "." in mantissa else mantissa + ".0") + "E" + str(int(exponent))

    fields = (meal["id"], meal["athleteId"], meal["epochDay"], meal["timestamp"], meal["name"],
              meal["calories"], number(meal["proteinG"]), number(meal["fatG"]), number(meal["carbsG"]),
              meal["mealType"], number(meal.get("servingG")), number(meal.get("caloriesPer100")),
              number(meal.get("proteinPer100")), number(meal.get("fatPer100")), number(meal.get("carbsPer100")),
              "true" if meal["needsEstimate"] else "false",
              meal.get("photoPath"), meal.get("audioPath"), meal.get("audioDurationMs"))
    return fingerprint_fields(fields)


def meal_name_fingerprint(meal: dict) -> str:
    """A portion estimate can arrive before the name without invalidating it."""
    return fingerprint_fields((meal["id"], meal["athleteId"], meal["epochDay"], meal["timestamp"], meal["name"],
                               meal.get("photoPath"), meal.get("audioPath"), meal.get("audioDurationMs")))


def pending_meals(diary: dict, athlete_id: int, delivery_format: str = NUTRITION_FORMAT) -> dict:
    diary_id = identifier(diary["settings"]["diaryId"])
    if (type(athlete_id) is not int or not 1 <= athlete_id < 2**63 or not any(
            type(row.get("id")) is int and row["id"] == athlete_id and row.get("isArchived") == 0
            for row in diary["tables"]["athletes"])):
        raise ClientError("В указанном снимке нет такого активного профиля.")
    items = []
    seen = set()
    for meal in diary["tables"]["meals"]:
        if type(meal.get("athleteId")) is not int or meal["athleteId"] != athlete_id:
            continue
        mid = meal["id"]
        if type(mid) is not int or not 1 <= mid < 2**63 or mid in seen:
            raise ClientError("Некорректный или повторный ID приёма пищи.")
        seen.add(mid)
        if delivery_format == MEAL_NAMES_FORMAT:
            media_field = MEAL_PLACEHOLDERS.get(meal.get("name"))
            media_path = meal.get(media_field) if media_field else None
            if isinstance(media_path, str) and media_path.strip():
                items.append({"mealId": mid, "fingerprint": meal_name_fingerprint(meal), "epochDay": meal["epochDay"]})
        elif meal.get("needsEstimate") == 1:
            items.append({"mealId": mid, "fingerprint": meal_fingerprint(meal),
                          "epochDay": meal["epochDay"], "servingG": meal.get("servingG")})
    return {"diaryId": diary_id, "athleteId": athlete_id, "items": items}


def validate_meal_items(items, valid_fields: tuple) -> None:
    """A malformed row invalidates the entire delivery on Android."""
    if not isinstance(items, list) or not 1 <= len(items) <= 100:
        raise ClientError("Нужен список из 1–100 приёмов пищи.")
    seen = set()
    for item in items:
        if not isinstance(item, dict) or set(item) not in valid_fields:
            raise ClientError("Неверный набор полей в ответе по питанию.")
        mid = item["mealId"]
        if type(mid) is not int or not 1 <= mid < 2**63 or mid in seen:
            raise ClientError("Некорректный или повторный ID приёма пищи.")
        seen.add(mid)
        checksum(item["fingerprint"])


def validate_meal_name_items(items) -> None:
    validate_meal_items(items, ({"mealId", "fingerprint", "name"},))
    for item in items:
        name = item["name"]
        if (not isinstance(name, str) or not name or name != name.strip() or name in MEAL_PLACEHOLDERS or
                re.search(r"[\x00-\x1f\x7f-\x9f\u2028\u2029\ud800-\udfff]", name) or
                len(name.encode("utf-16-le")) > 200):
            raise ClientError("Укажите название блюда от 1 до 100 символов без заглушек и переносов строк.")


def validate_nutrition_items(items) -> None:
    def within(value, upper):
        return type(value) in (float, int) and 0 <= value <= upper

    required = {"mealId", "fingerprint", "calories", "proteinG", "fatG", "carbsG"}
    validate_meal_items(items, (required, required | {"servingG"}))
    for item in items:
        if "servingG" in item and (not within(item["servingG"], 100000) or item["servingG"] == 0):
            raise ClientError("Некорректный вес порции.")
        kcal = item["calories"]
        if (type(kcal) is not int or not 0 <= kcal <= 20000 or
                any(not within(item[key], 5000) for key in ("proteinG", "fatG", "carbsG"))):
            raise ClientError("КБЖУ вне допустимого диапазона. Нужны итоговые значения за порцию.")


def check_meal_match(item: dict, pending: dict, delivery_format: str) -> None:
    """Match each source independently, preserving manual names and weights."""
    original = pending.get(item["mealId"])
    if not original or item["fingerprint"] != original["fingerprint"]:
        raise ClientError("Приём изменён, уже обработан или не принадлежит профилю.")
    if delivery_format == MEAL_NAMES_FORMAT:
        return
    grams = item.get("servingG", original["servingG"])
    if grams is None or not 0 < grams <= 100000 or original["servingG"] not in (None, grams):
        raise ClientError("Укажите вес порции в граммах, сохранив введённый пользователем вес.")
    if item["calories"] / grams * 100 > 1000 or any(item[key] > grams for key in ("proteinG", "fatG", "carbsG")):
        raise ClientError("КБЖУ не соответствуют весу порции.")


def pending_nutrition(args, client: HttpClient | None = None) -> dict:
    return pending_meal_delivery(args, client, NUTRITION_FORMAT)


def pending_meal_names(args, client: HttpClient | None = None) -> dict:
    return pending_meal_delivery(args, client, MEAL_NAMES_FORMAT)


def pending_meal_delivery(args, client: HttpClient | None, delivery_format: str) -> dict:
    path = args.diary_file
    if path.is_symlink() or not path.is_file() or path.stat().st_size > MAX_DIARY:
        raise ClientError("Нужен файл diary.json из проверенного снимка.")
    result = pending_meals(json.loads(path.read_text(encoding="utf-8-sig")), args.athlete_id, delivery_format)
    validate = validate_meal_name_items if delivery_format == MEAL_NAMES_FORMAT else validate_nutrition_items
    if client is not None and result["items"]:
        pending = {i["mealId"]: i for i in result["items"]}
        for _, delivery in report_envelopes(client, args.device, result["diaryId"], args.athlete_id):
            if set(delivery) != {"format", "diaryId", "athleteId", "items"} or delivery["format"] != delivery_format:
                continue
            # A newer diary snapshot does not invalidate estimates for unchanged individual meals.
            items = delivery["items"]
            try:
                validate(items)
            except ClientError:
                continue
            for item in items:
                try:
                    check_meal_match(item, pending, delivery_format)
                except ClientError:
                    continue
                del pending[item["mealId"]]
            if not pending:
                break
        result["items"] = list(pending.values())
    return result


def publish_nutrition(client: HttpClient, args) -> dict:
    return publish_meal_delivery(client, args, args.estimates_file, NUTRITION_FORMAT)


def publish_meal_names(client: HttpClient, args) -> dict:
    return publish_meal_delivery(client, args, args.names_file, MEAL_NAMES_FORMAT)


def publish_meal_delivery(client: HttpClient, args, path: Path, delivery_format: str) -> dict:
    device, sha = identifier(args.device), checksum(args.snapshot_sha)
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 100_000:
        raise ClientError("Нужен файл ответа по питанию в формате UTF-8 до 100000 байт.")
    payload = json.loads(path.read_text(encoding="utf-8-sig"))
    if (not isinstance(payload, dict) or set(payload) != {"diaryId", "athleteId", "items"} or
            type(payload["athleteId"]) is not int or payload["athleteId"] != args.athlete_id):
        raise ClientError("Файл ответа по питанию не соответствует формату или профилю.")
    validate = validate_meal_name_items if delivery_format == MEAL_NAMES_FORMAT else validate_nutrition_items
    validate(payload["items"])
    diary = client.json(f"/devices/{device}/snapshot/diary?sha256={sha}", limit=MAX_DIARY)
    pending = pending_meals(diary, args.athlete_id, delivery_format)
    if payload["diaryId"] != pending["diaryId"]:
        raise ClientError("Ответ предназначен для другого дневника.")
    by_id = {i["mealId"]: i for i in pending["items"]}
    for item in payload["items"]:
        check_meal_match(item, by_id, delivery_format)
    body = json.dumps({"format": delivery_format, **payload}, ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    return send_report(client, args, args.title, body)


def publish_plan(client: HttpClient, args) -> dict:
    device, sha = identifier(args.device), checksum(args.snapshot_sha)
    path = args.plan_file
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 512 * 1024:
        raise ClientError("Нужен файл плана FitDiary в формате UTF-8 до 512 КиБ.")
    plan = json.loads(path.read_text(encoding="utf-8-sig"))
    if (not isinstance(plan, dict) or plan.get("format") != "fitdiary-plan/1"
            or not isinstance(plan.get("name"), str) or not plan["name"].strip()
            or not isinstance(plan.get("key"), str) or not re.fullmatch(r"[a-z0-9][a-z0-9_-]{0,79}", plan["key"])
            or not isinstance(plan.get("week"), list) or len(plan["week"]) != 7
            or not (plan.get("templates") or plan.get("activities"))):
        raise ClientError("Выберите пакет программы fitdiary-plan/1 с расписанием и упражнениями.")
    if plan["key"] == "daily-queue" or plan["key"].startswith("daily-queue-"):
        validate_daily_queue(plan)
    # Resolve the recipient in the immutable source, including when retrying a successful delivery.
    diary = client.json(f"/devices/{device}/snapshot/diary?sha256={sha}", limit=16 * 1024 * 1024)
    diary_id = identifier(diary["settings"]["diaryId"])
    if not any(row.get("id") == args.athlete_id and row.get("isArchived") == 0
               for row in diary["tables"]["athletes"]):
        raise ClientError("В указанном снимке нет такого активного профиля.")
    body = json.dumps({"format": "fitdiary-plan-delivery/1", "diaryId": diary_id,
                       "athleteId": args.athlete_id, "plan": plan},
                      ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    return send_report(client, args, plan["name"], body)


def send_report(client: HttpClient, args, title: str, body: str) -> dict:
    device, report_id, sha = identifier(args.device), identifier(args.id), checksum(args.snapshot_sha)
    if not title.strip() or len(title) > 200:
        raise ClientError("Название должно содержать 1–200 символов.")
    if not body.strip() or len(body) > 100_000:
        raise ClientError("Текст должен содержать 1–100000 символов.")
    result = client.json(f"/devices/{device}/reports", {"id": report_id, "sourceSnapshotSha256": sha,
        "title": title, "body": body}, report_id)
    if result.get("id") != report_id or result.get("deviceId") != device or result.get("sourceSnapshotSha256") != sha:
        raise ClientError("Ответ публикации не соответствует запросу; повторите с тем же ID и содержимым.")
    return {"published": True, "id": report_id, "deviceId": device, "snapshotSha256": sha,
            "isStale": result.get("isStale") is True}


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise ClientError("Некорректные аргументы. Используйте --help. Ключ не передаётся аргументом команды.")


def main(argv=None, *, vault=None, opener=None) -> int:
    try:
        parser = Parser(description=__doc__)
        parser.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
        commands = parser.add_subparsers(dest="command", required=True, parser_class=Parser)
        config = commands.add_parser("configure")
        config.add_argument("--base-url", default=DEFAULT_URL)
        config.add_argument("--key-file", type=Path)
        config.add_argument("--replace", action="store_true")
        commands.add_parser("me"); commands.add_parser("devices")
        snapshot = commands.add_parser("snapshot", aliases=["snapshot-metadata"])
        snapshot.add_argument("--device", required=True)
        fetch = commands.add_parser("download")
        fetch.add_argument("--device", required=True); fetch.add_argument("--output-dir", type=Path, required=True)
        status = commands.add_parser("queue-status")
        status.add_argument("--device", required=True)
        status.add_argument("--diary-id", required=True)
        status.add_argument("--athlete-id", type=int, required=True)
        report = commands.add_parser("publish-report")
        report.add_argument("--device", required=True); report.add_argument("--snapshot-sha", required=True)
        report.add_argument("--title", required=True); report.add_argument("--body-file", type=Path, required=True)
        report.add_argument("--id", required=True)
        plan = commands.add_parser("publish-plan")
        plan.add_argument("--device", required=True); plan.add_argument("--snapshot-sha", required=True)
        plan.add_argument("--athlete-id", type=int, required=True)
        plan.add_argument("--plan-file", type=Path, required=True); plan.add_argument("--id", required=True)
        pending_commands = {"pending-nutrition": pending_nutrition, "pending-meal-names": pending_meal_names}
        for suffix, label, file_arg in (("nutrition", "оценки КБЖУ", "--estimates-file"),
                                        ("meal-names", "названия блюд", "--names-file")):
            pending = commands.add_parser("pending-" + suffix, help=f"Найти записи, ожидающие {label}")
            pending.add_argument("--diary-file", type=Path, required=True)
            pending.add_argument("--athlete-id", type=int, required=True)
            pending.add_argument("--device", help="Сверить с сервером и исключить уже отправленные ответы")
            delivery = commands.add_parser("publish-" + suffix, help=f"Отправить {label} по снимку")
            delivery.add_argument("--device", required=True)
            delivery.add_argument("--snapshot-sha", required=True)
            delivery.add_argument("--athlete-id", type=int, required=True)
            delivery.add_argument(file_arg, type=Path, required=True)
            delivery.add_argument("--id", required=True)
            delivery.add_argument("--title", required=True)
        args = parser.parse_args(argv)
        if args.command in pending_commands and args.device is None:
            result = pending_commands[args.command](args)
        elif args.command == "configure":
            result = configure(args, vault or WindowsVault(), opener)
        else:
            vault = vault or WindowsVault()
            config = config_load(args.config)
            client = HttpClient(config["base_url"], vault.read(config["credential_target"]), opener)
            if args.command == "me":
                result = client.json("/auth/me")
                result = {key: result[key] for key in ("accountId", "username", "tokenKind", "expiresAt")}
            elif args.command == "devices":
                result = {"devices": [metadata(value) for value in client.json("/devices")["devices"]]}
            elif args.command in ("snapshot", "snapshot-metadata"):
                device = identifier(args.device)
                result = metadata(client.json(f"/devices/{device}/snapshot"), device)
            elif args.command == "download":
                result = download(client, args.device, args.output_dir)
            elif args.command == "queue-status":
                result = queue_status(client, args.device, args.diary_id, args.athlete_id)
            elif args.command == "publish-plan":
                result = publish_plan(client, args)
            elif args.command in pending_commands:
                result = pending_commands[args.command](args, client)
            elif args.command == "publish-nutrition":
                result = publish_nutrition(client, args)
            elif args.command == "publish-meal-names":
                result = publish_meal_names(client, args)
            else:
                result = publish(client, args)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except ClientError as error:
        print(str(error), file=sys.stderr)
        return 1
    except (OSError, ValueError, TypeError, KeyError, EOFError, RecursionError):
        print("Не удалось выполнить операцию. Проверьте доступ к локальным файлам и формат ответа; секреты и содержимое дневника не выводятся.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    raise SystemExit(main())
