"""Optional private FitDiary service next to an existing DemoDock Passenger app.

Copy this module beside passenger_wsgi.py and import attach there. Reuses the
existing validated HostDispatcher without changing DemoDock routes or limits.
"""
from pathlib import Path
import sys


def attach(demodock_application, server_root: Path, data_dir: Path):
    from deploy.beget.wsgi_adapter import HostDispatcher
    from starlette.applications import Starlette
    from starlette.routing import Mount

    server_root, data_dir = Path(server_root).resolve(), Path(data_dir).resolve()
    sys.path.insert(0, str(server_root))
    from fitdiary_sync.app import create_app

    private_app = Starlette(routes=[Mount('/api/fitdiary/v1', app=create_app(data_dir))])
    # Main and demo origins still go through the existing strict host validator.
    # A demo-origin request receives the ordinary demo app, never FitDiary data.
    private_dispatcher = HostDispatcher(
        private_app, demodock_application.demo_app, demodock_application.config,
        loop=demodock_application.admin_wsgi.loop, max_request_bytes=100 * 1024 * 1024,
    )

    def application(environ, start_response):
        path = environ.get('PATH_INFO', '')
        if path == '/api/fitdiary/v1' or path.startswith('/api/fitdiary/v1/'):
            return private_dispatcher(environ, start_response)
        return demodock_application(environ, start_response)

    return application
