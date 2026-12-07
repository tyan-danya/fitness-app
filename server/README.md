# Private FitDiary sync, API v1

Standalone FastAPI/Python 3.10+ service. FitDiary accounts are independent of DemoDock roles and keys. One account may contain several local athlete profiles; authorization is always by account UUID, never by `athleteId`. Device UUIDs identify independent mirrors within the account.

The Android app uploads its complete portable backup and downloads reports. **This is a mirror, not bidirectional database sync:** the service never merges records or restores a snapshot into the phone. An authorized analyst explicitly reads a selected snapshot and posts an immutable text report. There are no model SDKs, model calls, scheduled analyses, nutrition updates, public media URLs or delete endpoints.

## Running and mounting

Install `requirements.txt` into a dedicated virtual environment; install `requirements-test.txt` for tests. Put `server/` on `PYTHONPATH`. Mount the returned ASGI application at `/api/fitdiary/v1`:

```python
from pathlib import Path
from fitdiary_sync.app import create_app

fitdiary = create_app(Path("/absolute/private/fitdiary-data"))
# Parent ASGI app: parent.mount("/api/fitdiary/v1", fitdiary)
```

For standalone operation set `FITDIARY_DATA_DIR` to that absolute private directory and run `uvicorn fitdiary_sync.app:app_factory --factory --host 127.0.0.1`. A trusted HTTPS reverse proxy is required for remote use. Do not expose this directory through the web server or place it in `public_html`. A Passenger/WSGI integration can dispatch this app separately through an ASGI-to-WSGI adapter; preserve `Authorization`, `If-Match`, `Idempotency-Key` and the mount prefix. Allow binary PUT up to 100 MiB only on the snapshot route; ordinary bodies are limited to 512 KiB. Upstream servers must have compatible request limits and timeouts.

Runtime data is `fitdiary.sqlite3` (SQLite WAL), `blobs/{accountId}/{hashPrefix}/{sha256}` and transient `tmp/`. Restrict the entire directory to the service OS user. On Windows, create its parent with an owner-only ACL; POSIX directories/files use 0700/0600. Do not log Authorization, request/response bodies, passwords or report contents. Disable proxy body recording. There is no CORS allowance, interactive docs or OpenAPI exposure.

## Private operator CLI

All commands require `--data-dir /absolute/private/fitdiary-data` before the subcommand. No password or bearer-token argument is accepted.

```text
python -m fitdiary_sync.cli --data-dir PRIVATE_DIR create-account --username USERNAME
python -m fitdiary_sync.cli --data-dir PRIVATE_DIR reset-password --username USERNAME
python -m fitdiary_sync.cli --data-dir PRIVATE_DIR create-analyst-key --username USERNAME --name analyst --days 90 --output NEW_PRIVATE_FILE
python -m fitdiary_sync.cli --data-dir PRIVATE_DIR revoke-key --id TOKEN_UUID
python -m fitdiary_sync.cli --data-dir PRIVATE_DIR backup --output NEW_PRIVATE_BACKUP_DIRECTORY
```

Account creation/reset asks twice through `getpass`; no-echo input must be available. Passwords have 12–256 characters and use salted scrypt (N=32768, r=8, p=3). Usernames are 3–64 ASCII letters/digits/dot/dash/underscore. Reset revokes **all** device sessions and analyst keys for the account. Login sessions expire after 30 days. Analyst keys expire after 90 days by default (maximum 365); the CLI writes the token plus newline to a newly created owner-only file, never stdout. An existing file cannot be overwritten. Delete or secure that file after importing it into an appropriate credential store; never commit or attach it to a report. CLI stdout contains only non-secret IDs/expiry/path.

Bearer values contain 256 random bits; only SHA-256 token hashes are stored. Login failures are limited persistently per username and source IP. The hosting adapter must provide a trusted client address; if it cannot, the shared IP bucket deliberately limits failures across the proxy. A successful login does not consume the failure budget. Auth errors do not echo submitted fields.

## API contract

Paths below are relative to `/api/fitdiary/v1`. All except health/login require `Authorization: Bearer …`. Timestamps are UTC ISO-8601 with milliseconds, e.g. `2026-12-04T12:00:00.000Z`. JSON uses camelCase. Files and JSON responses have `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.

| Method/path | Allowed token | Result |
|---|---|---|
| GET `/health` | public | `{ok,service,apiVersion,schemaVersions:[11]}` |
| POST `/auth/login` | public | Body `{username,password}` → `{accountId,username,accessToken,expiresAt}` |
| GET `/auth/me` | either | `{accountId,username,tokenKind,expiresAt}` |
| POST `/auth/logout` | device | Revoke current session; 204 |
| GET `/devices` | either | `{devices:[latestSnapshotMetadata]}` |
| GET `/devices/{deviceId}/snapshot` | either | Latest metadata, `ETag: "revision"`; 404 before first upload |
| PUT `/devices/{deviceId}/snapshot` | device | Binary ZIP; required `If-Match: "0"` initially / quoted latest revision and UUID `Idempotency-Key`; returns metadata |
| GET `/devices/{deviceId}/snapshot/diary` | either | Portable `diary.json` |
| GET `/devices/{deviceId}/snapshot/assets/{relativePath}` | either | Referenced photo/audio attachment |
| GET `/devices/{deviceId}/snapshot/archive` | either | Rebuilt portable ZIP attachment |
| POST `/devices/{deviceId}/reports` | analyst | Body `{id:UUID,sourceSnapshotSha256,title,body}`; immutable report |
| GET `/reports` | either | Latest 10: `{reports:[report],nextCursor}`; optional `deviceId`, `limit` 1–10/default10, `before=reportUUID` |
| GET `/reports/{reportId}` | either | Account-owned report |

FitDiary 1.16 also accepts plan deliveries via this report channel. A UTF-8 JSON object with `format: "fitdiary-plan-delivery/1"` binds one `fitdiary-plan/1` document to a `diaryId` and positive integer `athleteId` within the report's device. The server uses the existing account isolation, immutable report ID and snapshot precondition. Android validates the address and the plan before applying it on request. See [publishing a plan](../scripts/README-sync-client.md).

Diary, asset and archive GET support `?sha256=SEMANTIC_HASH` to pin a historical snapshot. A snapshot metadata object is `{deviceId,revision,sha256,archiveSha256,diaryId,schemaVersion,uploadedAt,sizeBytes}`. `sizeBytes` is the accepted transport ZIP size, **not quota usage**. A report is `{id,deviceId,sourceSnapshotSha256,sourceSnapshotRevision,title,body,createdAt,status:"ready",isStale}`. Reports are plain text/data; clients must not execute HTML or treat diary notes as instructions.

`sha256` is a semantic digest of canonical diary JSON (excluding only top-level backup `createdAt`) plus sorted media path/content-hash pairs. `archiveSha256` in the PUT response hashes the exact received ZIP, allowing Android to verify transport acceptance. Equivalent data with a different ZIP timestamp or backup creation time does not create another revision or stale a report. A rebuilt download is not byte-identical to the uploaded ZIP: its actual checksum is `X-Archive-Sha256`; its source digest is `X-Snapshot-Sha256`. Metadata GET describes the originally accepted archive for that revision; an equivalent PUT response describes that PUT's raw bytes.

A matching idempotency key and identical ZIP bytes return the original accepted result even after newer revisions. Reusing the key for different bytes fails. A new request must use the current revision; conflict never overwrites existing history. Posting analysis against an obsolete semantic hash fails with `stale_snapshot`. Retrying the exact same report ID/content is safe, including after a later update; changing an existing report fails. `isStale` is computed when reading and does not rewrite report contents.

Errors have `{"detail":{"code":"…","message":"…"}}`, sometimes `currentRevision` or `currentSnapshotSha256`. Relevant status/code pairs: 401 `unauthorized`/`invalid_credentials`, 403 `forbidden_scope`, 404 `not_found`, 409 `revision_conflict`/`idempotency_conflict`/`stale_snapshot`/`report_conflict`/`quota_exceeded`, 413 `body_too_large`, 422 `invalid_request`/`invalid_archive`, 428 `revision_required`, 429 `rate_limited`. Clients should display a concise translated error; never silently replace a server revision after a conflict.

Each report allows up to 200 title characters and 100000 body characters, and at most 400 KiB for their JSON-encoded UTF-8 representation (including escapes). Together with the maximum 10 reports/page this keeps responses below the Android 4 MiB response limit. Older reports remain available through the cursor or individual GET.

## Validation, storage and retention

Uploads accept portable `fitdiary-backup/1`, Room schema **11** with its complete 16-table set and a non-nil UUID `settings.diaryId`. Unsaved `activity_timers` must be empty and settings must exclude credentials/AI endpoints. This is a bounded mirror envelope validator, not a replacement for Android's full domain/FK restoration validation. It preserves data as JSON and never runs row contents as SQL or code.

Limits: ZIP 100 MiB; expanded 256 MiB; 2001 regular entries; `diary.json` 16 MiB/200000 rows; each photo 10 MiB; each WAV 4 MiB. Paths allow only `diary.json`, `exercise_photos/*.jpg`, `meal_photos/*.{jpg,jpeg,png,webp}`, `meal_audio/*.wav`, with simple ASCII basename IDs. Duplicate/case-colliding paths, directory/symlink entries, encryption, traversal, unknown files, invalid JSON/duplicate properties/non-finite numbers and missing referenced media are rejected. Every member is streamed through CRC/size verification without `extractall`. Media is bounded opaque content served as authenticated attachments, not decoded or publicly executable.

Each account gets a separate content-addressed namespace. Unchanged media is stored once across all its devices/revisions; no cross-account deduplication or existence oracle. The staging ZIP is discarded after validation. A SQLite immediate transaction checks account token/revision/quota, publishes immutable objects, then commits the manifest and revision. Readers see either the old or complete new snapshot. A rare filesystem/DB crash can leave unreferenced objects; they are never automatically deleted and need operator reconciliation, not blind recursive cleanup.

Default account quota is 512 MiB of unique objects + manifests + report UTF-8 bytes. Reaching quota returns 409 without discarding existing snapshots. SQLite/index/receipt overhead and temporary upload/download disk are additional host capacity requirements. Also bounded: 20 devices/account, 10000 snapshots/device, 10000 reports/account, 100000 upload receipts/account. There is **no automatic historical deletion**. A single growing full transport ZIP can eventually exceed 100 MiB despite storage deduplication; a future incremental transfer protocol would be needed beyond this first version.

## Backup and recovery

`backup` creates a **new** directory outside the live data directory, under a private parent. It uses SQLite's online backup API, reads the object list from that consistent copied database, copies and hashes those immutable objects, checks database integrity, then writes `BACKUP_COMPLETE.json`. The source can continue receiving uploads because confirmed objects are never modified/deleted. A failure leaves an incomplete directory without that marker; existing paths are not removed or overwritten. The backup contains sensitive diaries, media, password hashes and token hashes and must receive the same access protection as live data.

For recovery, stop the service, verify the completion marker and database integrity, put that backup's `fitdiary.sqlite3` plus `blobs/` into a **new** private data directory, and point the factory there. Test with a synthetic account before production. Restored tokens reflect the backup date; revoke/reset accounts if their post-backup security state may have changed. Never restore server data automatically into a phone. Keep host backups outside the public web root and add them explicitly to the host backup schedule; DemoDock's own database backup does not cover this separate directory.

## Tests

```text
PYTHONPATH=server python -m unittest discover -s server/tests -v
```

The suite creates synthetic data in temporary directories and exercises manual upload/read/report/download, ownership and scopes, stale revisions, concurrent uploads, quota preservation, token revocation, no-secret CLI output, ZIP attacks, semantic/media deduplication and consistent server backup. It makes no network calls and never loads a personal export.

`test_hosting.py` additionally checks the Passenger wrapper against DemoDock's existing `HostDispatcher`, using synthetic hosts/apps/config only. It reads the sibling `demodock/deploy/beget/wsgi_adapter.py` (or `FITDIARY_TEST_DEMODOCK_ROOT`); if that optional checkout is absent those four tests are skipped. It never imports DemoDock's backend or reads its credentials/data. It verifies preview/unknown host isolation, unchanged ordinary routing/limits, a 52 MiB PUT reaching FitDiary authentication, inner small-body limits and incomplete-body rejection.
