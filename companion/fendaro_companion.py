#!/usr/bin/env python3
"""
Fendaro Companion — optional code runner for Fendaro AI (laptop or VPS).

The phone sends code ONLY when you tap "Run" in the app. By default every run happens
inside a throw-away Docker container with no network, a memory/CPU limit, a read-only
root filesystem and a timeout. Without Docker the server refuses to run code unless
you explicitly start it with --allow-unsandboxed (not recommended).

    python3 fendaro_companion.py --token YOUR_SECRET            # listens on 0.0.0.0:8787
    python3 fendaro_companion.py --token YOUR_SECRET --port 9000

Then in the app: Settings → Laptop, VPS & APIs → (your connection) → Companion URL
http://<laptop-ip-or-tailscale-ip>:8787 and the same token.

Standard library only (Python 3.8+).
"""
import argparse
import hmac
import json
import os
import shutil
import subprocess
import tempfile
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LANGS = {
    # language: (docker image, file name, command inside the container)
    "python": ("python:3.12-slim", "main.py", ["python", "/work/main.py"]),
    "javascript": ("node:22-slim", "main.js", ["node", "/work/main.js"]),
    "bash": ("bash:5.2", "main.sh", ["bash", "/work/main.sh"]),
}
ALIASES = {"py": "python", "js": "javascript", "node": "javascript", "sh": "bash", "shell": "bash"}
LOCAL_CMD = {"python": ["python3"], "javascript": ["node"], "bash": ["bash"]}
MAX_OUTPUT = 64 * 1024
_DOCKER_OK = None


def docker_ok():
    """True when the docker CLI exists AND the daemon answers (checked once)."""
    global _DOCKER_OK
    if _DOCKER_OK is None:
        try:
            _DOCKER_OK = bool(shutil.which("docker")) and subprocess.run(["docker", "info"], capture_output=True, timeout=8).returncode == 0
        except Exception:  # noqa: BLE001
            _DOCKER_OK = False
    return _DOCKER_OK


def run_code(language, code, stdin, timeout, allow_unsandboxed):
    lang = ALIASES.get(language.lower(), language.lower())
    if lang not in LANGS:
        return {"stdout": "", "stderr": f"Unsupported language '{language}'. Supported: {', '.join(LANGS)}", "exit_code": 2, "sandbox": "none"}
    image, fname, cmd = LANGS[lang]
    work = tempfile.mkdtemp(prefix="fendaro-")
    try:
        with open(os.path.join(work, fname), "w", encoding="utf-8") as f:
            f.write(code)
        if docker_ok():
            full = [
                "docker", "run", "--rm", "-i", "--network", "none", "--memory", "256m", "--cpus", "1",
                "--pids-limit", "128", "--read-only", "--tmpfs", "/tmp:rw,size=64m", "--security-opt", "no-new-privileges",
                "-v", f"{work}:/work:ro", "-w", "/work", image, *cmd,
            ]
            sandbox = f"docker ({image}, no network)"
        elif allow_unsandboxed:
            full = LOCAL_CMD[lang] + [os.path.join(work, fname)]
            sandbox = "UNSANDBOXED local process"
        else:
            return {"stdout": "", "stderr": "Docker is not installed or not running on this machine, so code execution is disabled. Install Docker or start the companion with --allow-unsandboxed (not recommended).", "exit_code": 126, "sandbox": "none"}
        start = time.time()
        try:
            p = subprocess.run(full, input=stdin.encode(), capture_output=True, timeout=timeout, cwd=work)
            out, err, rc = p.stdout, p.stderr, p.returncode
        except subprocess.TimeoutExpired as e:
            out, err, rc = e.stdout or b"", (e.stderr or b"") + f"\nStopped after {timeout}s".encode(), 124
        return {
            "stdout": out[:MAX_OUTPUT].decode("utf-8", "replace"),
            "stderr": err[:MAX_OUTPUT].decode("utf-8", "replace"),
            "exit_code": rc,
            "duration_ms": int((time.time() - start) * 1000),
            "sandbox": sandbox,
        }
    finally:
        shutil.rmtree(work, ignore_errors=True)


def make_handler(token, allow_unsandboxed):
    class Handler(BaseHTTPRequestHandler):
        server_version = "FendaroCompanion/1.0"

        def _send(self, code, obj):
            body = json.dumps(obj).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _authorized(self):
            if not token:
                return True
            got = self.headers.get("Authorization", "").removeprefix("Bearer ").strip()
            return hmac.compare_digest(got, token)

        def do_GET(self):
            if self.path == "/health":
                self._send(200, {"ok": True, "docker": docker_ok(), "languages": list(LANGS)})
            else:
                self._send(404, {"error": "not found"})

        def do_POST(self):
            if self.path != "/run":
                return self._send(404, {"error": "not found"})
            if not self._authorized():
                return self._send(401, {"error": "bad token"})
            try:
                n = int(self.headers.get("Content-Length", "0"))
                if n > 512 * 1024:
                    return self._send(413, {"error": "code too large"})
                req = json.loads(self.rfile.read(n) or b"{}")
                res = run_code(str(req.get("language", "")), str(req.get("code", "")), str(req.get("stdin", "")),
                               min(int(req.get("timeout", 20)), 60), allow_unsandboxed)
                self._send(200, res)
            except Exception as e:  # noqa: BLE001
                self._send(500, {"error": str(e)})

        def log_message(self, fmt, *args):
            print("[companion]", self.address_string(), fmt % args)

    return Handler


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--token", default=os.environ.get("FENDARO_TOKEN", ""), help="shared secret (strongly recommended)")
    ap.add_argument("--allow-unsandboxed", action="store_true", help="run code without Docker (NOT isolated)")
    a = ap.parse_args()
    if not a.token:
        print("WARNING: no --token set; anyone who can reach this port can run code in the sandbox.")
    print(f"Fendaro Companion on http://{a.host}:{a.port}  docker={'yes' if docker_ok() else 'NO (code runs refused unless --allow-unsandboxed)'}")
    ThreadingHTTPServer((a.host, a.port), make_handler(a.token, a.allow_unsandboxed)).serve_forever()


if __name__ == "__main__":
    main()
