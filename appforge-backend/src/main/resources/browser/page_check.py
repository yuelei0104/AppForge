"""Driverless page-check worker. Intended ONLY for the restricted, network-none container."""
import http.server
import json
import mimetypes
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import threading
from urllib.parse import quote, unquote, urlsplit

MAX_INPUT = 16 * 1024 * 1024
MAX_DOM = 2 * 1024 * 1024
CHROME = "/usr/bin/chromium"


class RuntimeServer(http.server.ThreadingHTTPServer):
    daemon_threads = True


def handler_for(runtime, csp):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_args):
            pass

        def do_GET(self):
            path = unquote(urlsplit(self.path).path)
            body = runtime.get("dist" + path) if path.startswith("/") else None
            if body is None:
                self.send_error(404)
                return
            data = body.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", mimetypes.guess_type(path)[0] or "application/octet-stream")
            self.send_header("Content-Security-Policy", csp)
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

    return Handler


def chrome_command(profile, url):
    return [CHROME, "--headless=new", "--no-sandbox", "--disable-gpu",
            "--disable-dev-shm-usage", "--disable-extensions", "--no-first-run",
            "--no-default-browser-check", "--disable-background-networking",
            "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1",
            "--js-flags=--max-old-space-size=256", "--renderer-process-limit=2",
            "--hide-scrollbars", "--window-size=1280,900",
            "--user-data-dir=" + str(profile), "--virtual-time-budget=4000", "--dump-dom", url]


def main(input_path):
    if Path(input_path).stat().st_size > MAX_INPUT:
        return 22
    request = json.loads(Path(input_path).read_text(encoding="utf-8"))
    runtime = request["runtime"]
    route = request["route"]
    csp = request["csp"]
    if not isinstance(runtime, dict) or not all(isinstance(k, str) and isinstance(v, str)
                                               for k, v in runtime.items()):
        return 22
    if not isinstance(route, str) or not route.startswith("/") or len(route) > 2048:
        return 22
    if not isinstance(csp, str) or "\r" in csp or "\n" in csp:
        return 22
    server = RuntimeServer(("127.0.0.1", 0), handler_for(runtime, csp))
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    process = None
    try:
        with tempfile.TemporaryDirectory(prefix="appforge-check-") as directory:
            root = Path(directory)
            url = "http://127.0.0.1:%d/index.html#%s" % (server.server_port, quote(route, safe="/"))
            output = root / "dom.html"
            with output.open("wb") as stream:
                process = subprocess.Popen(chrome_command(root / "profile", url),
                                           stdout=stream, stderr=subprocess.DEVNULL,
                                           start_new_session=True)
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    return 124
            if process.returncode != 0:
                return 23 if process.returncode < 0 else 21
            if output.stat().st_size > MAX_DOM:
                return 24
            sys.stdout.buffer.write(output.read_bytes())
            sys.stdout.buffer.flush()
            return 0
    finally:
        if process is not None:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1]))
    except Exception:
        # Provider data, generated code and browser stderr are deliberately not emitted.
        sys.stderr.write("Isolated browser worker unavailable\n")
        sys.exit(21)
