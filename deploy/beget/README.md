# FitDiary alongside DemoDock on Beget

FitDiary uses the existing HTTPS main origin at `/api/fitdiary/v1`. It has its own accounts, SQLite database, immutable objects and analyst keys. DemoDock project permissions are not athlete permissions. Nothing is placed under `public_html` or the public demo origin.

## Verified layout (2026-12-04)

```text
/home/g/gunter334/demo/demodock-app/
  passenger_wsgi.py
  fitdiary_wsgi.py
  fitdiary-releases/1.15-20261204/server/
  fitdiary-data/                 private, mode 700
    fitdiary.sqlite3             mode 600
    blobs/<account>/<prefix>/<sha256>
    tmp/
  ops/nightly_backup.py
  backups/nightly/<stamp>/fitdiary/
```

The wrapper reuses DemoDock's `HostDispatcher` for host/TLS validation. It routes only the exact FitDiary API prefix to a new ASGI mount, with a 100 MiB transport ceiling. The service applies smaller per-route bounds itself. Other DemoDock paths retain their existing handlers and limits. The demo origin never reaches the private service.

After the normal DemoDock application is built in `passenger_wsgi.py`, append:

```python
from fitdiary_wsgi import attach
application = attach(
    application,
    SITE_ROOT / "fitdiary-releases/1.15-20261204/server",
    SITE_ROOT / "fitdiary-data",
)
```

Before replacing any live entry point, compare its hash with the inspected copy and keep a private rollback copy. Stage a new version directory; run the service and hosting tests using the actual Python/vendor runtime. Import the candidate Passenger entry point successfully, then touch `tmp/restart.txt`. Do not overwrite DemoDock's backend, configuration or database to deploy FitDiary.

The existing nightly backup task is extended to call `backup_store(Store(fitdiary_root), work / "fitdiary")` before publishing its completion manifest. The destination must not already exist. This preserves the existing schedule and retention. It contains private data and credential hashes; no backup is a public demo archive. See [server recovery](../../server/README.md).

## Operational checks

- Main origin: `/api/fitdiary/v1/health` returns 200; `/devices` without a bearer token returns 401.
- Preview origin: the same health path does not return FitDiary health.
- Existing app update manifest and DemoDock API remain available.
- A synthetic account can upload a backup, read it with an analyst key, post a report and receive that report using a device session.
- Server backup can be opened independently and passes SQLite integrity/object-hash checks.

Use the host-only CLI to create accounts, reset passwords, issue/revoke scoped analyst keys and create backups. SSH credentials, user passwords and API keys belong in protected credential storage, never this repository or an APK. The manual analyst client lives in [scripts](../../scripts/README-sync-client.md).

For rollback, restore the inspected Passenger entry point and restart Passenger. Keep `fitdiary-data` intact. Re-enable the backed-up code version against a compatible database; never delete diaries to undo a deployment.
