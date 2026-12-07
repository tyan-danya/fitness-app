#!/usr/bin/env python3
"""Manual analyst relay. Python 3.11+, stdlib only; never invokes an AI service."""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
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
from fitdiary_sync.archive import MAX_ZIP, InvalidArchive, validate_archive

DEFAULT_URL = "https://xn--b1aadfqb1a2ahe.xn--p1ai/api/fitdiary/v1"
DEFAULT_CONFIG = Path.home() / ".codex" / "fitdiary-sync.json"
MAX_JSON = 4 * 1024 * 1024
SHA = re.compile(r"[a-f0-9]{64}\Z")
KEY = re.compile(r"fd_analyst_[A-Za-z0-9_-]{32,128}\Z")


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
        report = commands.add_parser("publish-report")
        report.add_argument("--device", required=True); report.add_argument("--snapshot-sha", required=True)
        report.add_argument("--title", required=True); report.add_argument("--body-file", type=Path, required=True)
        report.add_argument("--id", required=True)
        plan = commands.add_parser("publish-plan")
        plan.add_argument("--device", required=True); plan.add_argument("--snapshot-sha", required=True)
        plan.add_argument("--athlete-id", type=int, required=True)
        plan.add_argument("--plan-file", type=Path, required=True); plan.add_argument("--id", required=True)
        args = parser.parse_args(argv)
        vault = vault or WindowsVault()
        if args.command == "configure":
            result = configure(args, vault, opener)
        else:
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
            elif args.command == "publish-plan":
                result = publish_plan(client, args)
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
