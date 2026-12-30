"""A voice terminal for a small touchscreen. The default listener is loopback only."""
from __future__ import annotations

import argparse
import hmac
from http.cookies import SimpleCookie, CookieError
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import ssl
import subprocess
import threading
import time
import uuid
import webbrowser

from engine import (ROOT, MAX_ANSWER, MAX_PCM, Muse, Problem, can_listen, local_answer,
                    prepare_apple, speak, text_field, transcribe)

WEB = ROOT / "web"
PAGES = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/desk.css": ("desk.css", "text/css; charset=utf-8"),
    "/desk.js": ("desk.js", "text/javascript; charset=utf-8"),
    "/horizon.svg": ("horizon.svg", "image/svg+xml"),
    "/mark.svg": ("mark.svg", "image/svg+xml"),
    "/icon-192.png": ("icon-192.png", "image/png"),
    "/icon-512.png": ("icon-512.png", "image/png"),
    "/desk.webmanifest": ("desk.webmanifest", "application/manifest+json"),
    "/worker.js": ("worker.js", "text/javascript; charset=utf-8"),
}
APP = Path("/Applications/Muse.app")
COOKIE = "__Host-desk"
CHAT_TTL = 8 * 3600
HANDOFF_TTL = 10 * 60
PIN_TTL = 5 * 60


class Desk:
    def __init__(self, muse, apple, sharing=False):
        self.muse = muse
        self.apple = apple
        self.sharing = sharing
        self.pin = f"{secrets.randbelow(100_000_000):08d}" if sharing else ""
        self.deadline = time.monotonic() + PIN_TTL
        self.attempts = 0
        self.cookie = ""
        self.until = 0
        self.lock = threading.RLock()
        self.busy = threading.BoundedSemaphore(1)
        self.chats = {}
        self.draft = None

    def pair(self, value):
        with self.lock:
            if not self.pin or time.monotonic() >= self.deadline or self.attempts >= 5:
                raise Problem("Start a new sharing session on the Mac for a fresh code.", 403)
            self.attempts += 1
            if not isinstance(value, str) or not value.isascii() or not hmac.compare_digest(self.pin, value):
                raise Problem("That code didn’t match. Check the Mac.", 403)
            self.cookie = secrets.token_urlsafe(32)
            self.until = time.monotonic() + CHAT_TTL
            self.pin = ""
            return self.cookie

    def paired(self, cookie):
        with self.lock:
            return (bool(self.cookie) and time.monotonic() < self.until and
                    cookie.isascii() and hmac.compare_digest(self.cookie, cookie))

    def fresh_chat(self, remote):
        with self.lock:
            now = time.monotonic()
            self.chats = {k: v for k, v in self.chats.items() if v[1] > now}
            if len(self.chats) >= 48:
                del self.chats[next(iter(self.chats))]
            key = secrets.token_urlsafe(20)
            self.chats[key] = (remote, now + CHAT_TTL, str(uuid.uuid4()))
            return key

    def chat_id(self, key, remote):
        with self.lock:
            info = self.chats.get(key) if isinstance(key, str) else None
            if not info or info[0] != remote or time.monotonic() >= info[1]:
                raise Problem("This chat has expired. Start a new one.", 409)
            return info[2]

    def config(self, remote):
        return {"muse": "direct" if self.muse.direct else "handoff",
                "macApp": APP.is_dir() and not remote,
                "remote": remote, "sharing": self.sharing,
                "apple": bool(self.apple), "voice": can_listen(),
                "playback": Path("/usr/bin/say").is_file(),
                "chat": self.fresh_chat(remote)}

    def handoff(self, action, body, remote):
        """One user-reviewed draft at a time. Never watches other apps or the clipboard."""
        if not self.sharing or self.muse.direct:
            raise Problem("Mac handoff isn’t active.", 404)
        local_actions = {"pending", "deliver", "decline"}
        if remote == (action in local_actions):
            raise Problem("Use the other screen for this action.", 403)
        with self.lock:
            if self.draft and time.monotonic() >= self.draft["until"]:
                self.draft = None
            if action == "submit":
                if self.draft:
                    raise Problem("Finish the current Mac handoff first.", 409)
                self.draft = {"id": secrets.token_urlsafe(16), "prompt": text_field(body.get("prompt")),
                              "until": time.monotonic() + HANDOFF_TTL, "state": "waiting"}
                return {"id": self.draft["id"]}
            if action == "pending":
                if self.draft and self.draft["state"] == "waiting":
                    return {"id": self.draft["id"], "prompt": self.draft["prompt"]}
                return {}
            if not self.draft or body.get("id") != self.draft["id"]:
                raise Problem("This handoff is closed or expired.", 410)
            if action == "cancel":
                self.draft = None
                return {}
            if action == "collect":
                result = {"state": self.draft["state"]}
                if result["state"] == "answered":
                    result["answer"] = self.draft["answer"]
                if result["state"] != "waiting":
                    self.draft = None
                return result
            if self.draft["state"] != "waiting":
                raise Problem("Already handled.", 409)
            if action == "deliver":
                self.draft["answer"] = text_field(body.get("answer"), MAX_ANSWER)
                self.draft["state"] = "answered"
            elif action == "decline":
                self.draft["state"] = "declined"
            else:
                raise Problem("Unknown action.", 404)
            self.draft.pop("prompt", None)
            return {}


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, desk, hostname=None, tls=None):
        self.desk = desk
        self.remote = tls is not None
        self.tls = tls
        super().__init__(address, Handler)
        host = hostname or address[0]
        suffix = "" if self.remote and self.server_port == 443 else f":{self.server_port}"
        self.host = host + suffix
        self.origin = ("https://" if self.remote else "http://") + self.host

    def get_request(self):
        sock, peer = super().get_request()
        sock.settimeout(12)
        if self.tls:
            try:
                sock = self.tls.wrap_socket(sock, server_side=True, do_handshake_on_connect=False)
            except Exception:
                sock.close()
                raise
        return sock, peer


class Handler(BaseHTTPRequestHandler):
    server_version = "VoiceDesk"
    sys_version = ""

    def log_message(self, *args):
        pass  # No HTTP access logs, prompts or transcripts.

    def reply(self, value, status=200, content_type=None, cookie=None):
        if content_type is None:
            content_type = "application/json; charset=utf-8"
            value = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(value)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Cross-Origin-Resource-Policy", "same-origin")
        self.send_header("Content-Security-Policy",
                         "default-src 'self'; connect-src 'self'; media-src blob:; "
                         "object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
        self.send_header("Permissions-Policy", "camera=(), geolocation=(), microphone=(self)")
        if cookie:
            self.send_header("Set-Cookie", f"{COOKIE}={cookie}; Secure; HttpOnly; SameSite=Strict; Path=/")
        self.end_headers()
        self.wfile.write(value)

    def do_GET(self):
        if self.headers.get_all("Host") != [self.server.host]:
            return self.reply({"error": "Unexpected host."}, 403)
        if self.path not in PAGES:
            return self.reply({"error": "Not found."}, 404)
        name, media = PAGES[self.path]
        self.reply((WEB / name).read_bytes(), content_type=media)

    def read_input(self):
        is_audio = self.path == "/api/listen"
        media = "application/octet-stream" if is_audio else "application/json"
        if self.headers.get_content_type() != media:
            raise Problem("Unexpected input type.", 415)
        lengths = self.headers.get_all("Content-Length") or []
        if len(lengths) != 1 or "Transfer-Encoding" in self.headers or not re.fullmatch(r"\d{1,8}", lengths[0]):
            raise Problem("A fixed input size is required.", 411)
        size = int(lengths[0])
        if size > (MAX_PCM if is_audio else 48_000):
            raise Problem("Message too large.", 413)
        raw = self.rfile.read(size)
        if len(raw) != size:
            raise Problem("Incomplete message.")
        if is_audio:
            return raw
        try:
            data = json.loads(raw)
        except (ValueError, RecursionError):
            raise Problem("Invalid JSON.") from None
        if not isinstance(data, dict):
            raise Problem("Send an object.")
        return data

    def do_POST(self):
        try:
            self.handle_api()
        except Problem as exc:
            self.reply({"error": str(exc)}, exc.status)
        except (BrokenPipeError, ConnectionResetError, TimeoutError):
            return
        except Exception:
            self.reply({"error": "A local operation failed. Check the Mac."}, 500)

    def handle_api(self):
        s, remote = self.server.desk, self.server.remote
        if (self.headers.get_all("Host") != [self.server.host] or
                self.headers.get_all("Origin") != [self.server.origin] or
                self.headers.get_all("X-Voice-Desk") != ["1"]):
            raise Problem("Open the original Voice Desk address.", 403)
        if remote:
            if self.path == "/api/pair":
                cookie = s.pair(self.read_input().get("code"))
                return self.reply({"paired": True}, cookie=cookie)
            jar = SimpleCookie()
            try:
                jar.load(self.headers.get("Cookie", ""))
            except CookieError:
                raise Problem("Pair this screen.", 401) from None
            if COOKIE not in jar or not s.paired(jar[COOKIE].value):
                raise Problem("Pair this screen.", 401)
        body = self.read_input()
        if self.path == "/api/config":
            return self.reply(s.config(remote))
        if self.path == "/api/new":
            return self.reply({"chat": s.fresh_chat(remote)})
        if self.path == "/api/open-muse" and not remote and APP.is_dir():
            if subprocess.run(["/usr/bin/open", str(APP)], timeout=8,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
                raise Problem("Open Muse from Applications.", 503)
            return self.reply({})
        if self.path.startswith("/api/handoff/"):
            return self.reply(s.handoff(self.path.rsplit("/", 1)[-1], body, remote))
        if self.path not in {"/api/ask", "/api/listen", "/api/speak"}:
            raise Problem("Not found.", 404)
        if not s.busy.acquire(blocking=False):
            raise Problem("The host is busy. Try again in a moment.", 409)
        try:
            if self.path == "/api/listen":
                return self.reply({"text": transcribe(body)})
            if self.path == "/api/speak":
                return self.reply(speak(body.get("text")), content_type="audio/wav")
            if body.get("provider") == "muse":
                if body.get("confirmed") is not True:
                    raise Problem("Review your question before sending it to Muse.", 409)
                answer = s.muse.ask(s.chat_id(body.get("chat"), remote), body.get("prompt"))
            elif body.get("provider") == "apple":
                answer = local_answer(s.apple, body.get("prompt"), body.get("history", []))
            else:
                raise Problem("Choose an available assistant.")
            self.reply(answer)
        finally:
            s.busy.release()


def share_config(args):
    options = (args.share, args.name, args.cert, args.key)
    if not any(options):
        return None
    if not all(options):
        raise ValueError("Sharing requires --share, --name, --cert and --key together.")
    address = ipaddress.IPv4Address(args.share)
    ranges = ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
    if not any(address in ipaddress.ip_network(net) for net in ranges):
        raise ValueError("Choose one private LAN IPv4 address.")
    if len(args.name) > 253 or not all(
        re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
        for label in args.name.split(".")
    ):
        raise ValueError("Provide a lowercase host name that matches the trusted certificate.")
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(args.cert, args.key)
    return context


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8765, help="Mac port, 0 picks an available port")
    parser.add_argument("--open", action="store_true", help="Open the Mac's browser")
    parser.add_argument("--check", action="store_true", help="Report readiness and exit without binding")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--muse-ssh", metavar="HOST_ALIAS", help="Already paired Linux Muse host via SSH")
    group.add_argument("--muse-local", action="store_true", help="Use a paired musegadget on this host")
    parser.add_argument("--share", metavar="PRIVATE_IPV4", help="Opt into a second, TLS-only screen")
    parser.add_argument("--name", help="DNS host name on the certificate")
    parser.add_argument("--cert", help="Certificate chain in PEM format")
    parser.add_argument("--key", help="Matching private key file")
    args = parser.parse_args()
    os.umask(0o077)
    try:
        if not 0 <= args.port <= 65535:
            raise ValueError("Port must be between 0 and 65535.")
        tls = share_config(args)
        desk = Desk(Muse(args.muse_ssh, args.muse_local), prepare_apple(), bool(tls))
        print("Muse:", "gadget configured (connection untested)" if desk.muse.direct
              else ("manual Mac handoff" if APP.is_dir() else "manual copy and paste"))
        print("Local model:", "ready" if desk.apple else "unavailable")
        print("Local transcription:", "ready" if can_listen() else "unavailable")
        print("Host speech:", "ready" if Path("/usr/bin/say").is_file() else "unavailable")
        if args.check:
            return
        with Server(("127.0.0.1", args.port), desk) as local:
            second = None
            if tls:
                second = Server((args.share, local.server_port), desk, args.name, tls)
                threading.Thread(target=second.serve_forever, daemon=True).start()
            try:
                print("Mac:", local.origin, flush=True)
                if second:
                    print("Second screen:", second.origin)
                    print("One-use pairing code (five minutes):", desk.pin, flush=True)
                else:
                    print("This Mac only. No LAN listener.", flush=True)
                print("Press Control-C to stop.", flush=True)
                if args.open:
                    webbrowser.open(local.origin)
                local.serve_forever()
            finally:
                if second:
                    second.shutdown()
                    second.server_close()
    except KeyboardInterrupt:
        print("\nStopped.")
    except (OSError, ValueError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
