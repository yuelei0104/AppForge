"""Worker HTTP/argument contract tests. These are not Docker/OS sandbox acceptance tests."""
import importlib.util
from pathlib import Path
import threading
import unittest
import urllib.error
import urllib.request

path = Path(__file__).resolve().parents[2] / "appforge-backend/src/main/resources/browser/page_check.py"
spec = importlib.util.spec_from_file_location("page_check", path)
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)


class WorkerContractTest(unittest.TestCase):
    def setUp(self):
        self.server = worker.RuntimeServer(("127.0.0.1", 0), worker.handler_for(
            {"dist/index.html": "<h1>hello</h1>", "dist/assets/main.js": "window.ready=true"},
            "default-src 'self'; connect-src 'self'"))
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.url = "http://127.0.0.1:%d" % self.server.server_port
        self.client = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=2)

    def test_serves_only_artifacts_with_csp_and_no_cache(self):
        with self.client.open(self.url + "/index.html") as response:
            self.assertEqual(b"<h1>hello</h1>", response.read())
            self.assertEqual("no-store", response.headers["Cache-Control"])
            self.assertIn("connect-src 'self'", response.headers["Content-Security-Policy"])
            self.assertEqual("nosniff", response.headers["X-Content-Type-Options"])

    def test_missing_and_traversal_paths_do_not_read_host_files(self):
        for path in ["/etc/passwd", "/%2e%2e/etc/passwd", "/missing"]:
            with self.assertRaises(urllib.error.HTTPError) as caught:
                self.client.open(self.url + path)
            self.assertEqual(404, caught.exception.code)

    def test_script_content_type_and_encoded_artifact_paths(self):
        with self.client.open(self.url + "/assets/main.js") as response:
            self.assertIn("javascript", response.headers["Content-Type"])
            self.assertEqual(b"window.ready=true", response.read())

    def test_browser_has_fixed_deadline_and_uses_only_generated_profile(self):
        command = worker.chrome_command(Path("/tmp/profile"), self.url + "/index.html#/")
        self.assertEqual("/usr/bin/chromium", command[0])
        self.assertIn("--virtual-time-budget=4000", command)
        self.assertIn("--disable-background-networking", command)
        self.assertIn("--user-data-dir=/tmp/profile", command)
        self.assertNotIn("--remote-debugging-address=0.0.0.0", command)


if __name__ == "__main__":
    unittest.main(verbosity=2)
