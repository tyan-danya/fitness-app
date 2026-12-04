"""Local WSGI mount tests using only synthetic host config and apps."""
import importlib.util
import io
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from wsgiref.util import setup_testing_defaults

from starlette.applications import Starlette
from starlette.responses import JSONResponse
from starlette.routing import Route


REPOSITORY = Path(__file__).resolve().parents[2]
DEMODCK = Path(os.environ.get("FITDIARY_TEST_DEMODOCK_ROOT", str(REPOSITORY.parent / "demodock")))
ADAPTER = DEMODCK / "deploy" / "beget" / "wsgi_adapter.py"


@unittest.skipUnless(ADAPTER.is_file(), "Optional DemoDock hosting adapter checkout unavailable")
class HostingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # The adapter module does not import backend or read private config until build_application.
        sys.path.insert(0, str(DEMODCK))
        from deploy.beget.wsgi_adapter import HostDispatcher, HostingConfig
        spec = importlib.util.spec_from_file_location("fitdiary_hosting_wrapper_test", REPOSITORY / "deploy" / "beget" / "fitdiary_wsgi.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        cls.directory = tempfile.TemporaryDirectory(prefix="fitdiary-hosting-test-")
        directory = Path(cls.directory.name)
        (directory / "demodock" / "tmp").mkdir(parents=True)
        config = HostingConfig("https://admin.example.test", "https://preview.example.test", directory / "demodock", (), ("admin.example.test", 443), ("preview.example.test", 443), None)
        async def normal(request):
            return JSONResponse({"service": "synthetic-demodock", "path": request.url.path})
        async def preview(request):
            return JSONResponse({"service": "synthetic-preview"})
        admin_app = Starlette(routes=[Route("/{path:path}", normal, methods=["GET", "POST", "PUT"])])
        demo_app = Starlette(routes=[Route("/{path:path}", preview, methods=["GET", "POST", "PUT"])])
        cls.base = HostDispatcher(admin_app, demo_app, config)
        cls.app = staticmethod(module.attach(cls.base, REPOSITORY / "server", directory / "fitdiary"))

    @classmethod
    def tearDownClass(cls):
        cls.directory.cleanup()
        if str(DEMODCK) in sys.path:
            sys.path.remove(str(DEMODCK))

    def request(self, path, method="GET", body=b"", host="admin.example.test", headers=None, length=None):
        environment = {}
        setup_testing_defaults(environment)
        environment.update({"REQUEST_METHOD": method, "PATH_INFO": path, "HTTP_HOST": host, "wsgi.url_scheme": "https", "wsgi.input": io.BytesIO(body), "CONTENT_LENGTH": str(len(body) if length is None else length), "CONTENT_TYPE": "application/zip", "REMOTE_ADDR": "127.0.0.1"})
        environment.update(headers or {})
        result = {}
        def start_response(status, response_headers, exc_info=None):
            result.update(status=int(status.split()[0]), headers=dict(response_headers))
        iterable = self.app(environment, start_response)
        try:
            result["body"] = b"".join(iterable)
        finally:
            if hasattr(iterable, "close"):
                iterable.close()
        return result

    def test_known_main_host_routes_private_health_only_at_prefix(self):
        result = self.request("/api/fitdiary/v1/health")
        self.assertEqual(result["status"], 200)
        self.assertEqual(json.loads(result["body"])["service"], "fitdiary-sync")
        for path in ("/api/projects", "/ordinary", "/api/fitdiary/v10/health"):
            result = self.request(path)
            self.assertEqual(result["status"], 200)
            self.assertEqual(json.loads(result["body"]), {"service": "synthetic-demodock", "path": path})

    def test_preview_and_invalid_host_do_not_reach_private_service(self):
        result = self.request("/api/fitdiary/v1/health", host="preview.example.test")
        self.assertEqual(json.loads(result["body"]), {"service": "synthetic-preview"})
        for host in ("evil.example.test", "admin.example.test.evil", "admin.example.test@evil"):
            self.assertEqual(self.request("/api/fitdiary/v1/health", host=host)["status"], 400)
        self.assertEqual(self.request("/api/fitdiary/v1/health", headers={"wsgi.url_scheme": "http"})["status"], 400)
        # An untrusted forwarded host cannot redirect a preview request into private routing.
        result = self.request("/api/fitdiary/v1/health", host="preview.example.test", headers={"HTTP_X_FORWARDED_HOST": "admin.example.test"})
        self.assertEqual(json.loads(result["body"])["service"], "synthetic-preview")

    def test_large_snapshot_reaches_inner_auth_and_normal_limit_is_unchanged(self):
        length = 52 * 1024 * 1024
        result = self.request("/api/fitdiary/v1/devices/11111111-2222-4333-8444-555555555555/snapshot", "PUT", b"x" * length)
        self.assertEqual(result["status"], 401, result["body"])
        self.assertEqual(json.loads(result["body"])["detail"]["code"], "unauthorized")
        self.assertEqual(self.request("/api/projects", "POST", length=length)["status"], 413)
        self.assertEqual(self.request("/api/fitdiary/v1/devices/x/snapshot", "PUT", length=101 * 1024 * 1024)["status"], 413)

    def test_inner_small_body_limits_and_wsgi_framing_still_apply(self):
        result = self.request("/api/fitdiary/v1/auth/login", "POST", b"x" * (513 * 1024), headers={"CONTENT_TYPE": "application/json"})
        self.assertEqual(result["status"], 413)
        self.assertEqual(json.loads(result["body"])["detail"]["code"], "body_too_large")
        self.assertEqual(self.request("/api/fitdiary/v1/auth/login", "POST", b"short", length=100)["status"], 400)


if __name__ == "__main__":
    unittest.main()
