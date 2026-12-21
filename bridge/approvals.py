"""Opt-in request-bound Bash approval relay for local interactive agent hooks."""
import json
import errno
import fcntl
import os
from pathlib import Path
import secrets
import select
import socket
import socketserver
import stat
import threading

MAX_INPUT = 16384
MAX_PENDING = 8
SOCKET = Path.home() / ".cache/herdr-ops-mobile/approval.sock"


def encode(value):
    return json.dumps(value, ensure_ascii=True, allow_nan=False, separators=(",", ":")).encode()


def review_request(app, name, event):
    if (app not in {"Codex", "Claude Code"} or not isinstance(event, dict)
            or event.get("hook_event_name") != "PermissionRequest"
            or event.get("tool_name") != "Bash"
            or event.get("permission_mode") != "default"):
        raise ValueError("Unsupported request")
    details = event.get("tool_input")
    if not isinstance(details, dict) or not isinstance(details.get("command"), str) or not details["command"].strip():
        raise ValueError("Missing command")
    if not isinstance(name, str) or not 1 <= len(name) <= 80 or not name.isascii() or not name.isprintable():
        raise ValueError("Invalid agent name")
    cwd, session = event.get("cwd"), event.get("session_id")
    if not isinstance(cwd, str) or not cwd or not isinstance(session, str) or not session:
        raise ValueError("Missing context")
    # Render the entire tool payload as escaped JSON, never truncate or interpret it.
    request = {"app": app, "name": name, "cwd": json.dumps(cwd, ensure_ascii=True),
               "session": json.dumps(session, ensure_ascii=True),
               "details": json.dumps(details, ensure_ascii=True, allow_nan=False, indent=2)}
    if len(encode(request)) > MAX_INPUT:
        raise ValueError("Request too large")
    return request


class Pending:
    def __init__(self, request, conn):
        self.id = secrets.token_urlsafe(24)
        self.request = request
        self.conn = conn
        self.decision = None
        self.ready = threading.Event()

    def connected(self):
        # A client sending additional data or closing is no longer eligible.
        try:
            return not select.select([self.conn], [], [], 0)[0]
        except (OSError, ValueError):
            return False


class Approvals:
    def __init__(self):
        self.closed = False
        self.lock = threading.Lock()
        self.pending = {}

    def register(self, request, conn):
        with self.lock:
            if self.closed or len(self.pending) >= MAX_PENDING:
                raise ValueError("Too many requests")
            p = Pending(request, conn)
            self.pending[p.id] = p
            return p

    def remove(self, p):
        with self.lock:
            self.pending.pop(p.id, None)

    def active(self, p):
        return not self.closed and p.decision is None and p.connected()

    def list(self):
        with self.lock:
            # Old v0.1.3 beta APKs require a positive secondsLeft field to render
            # a review button. This is a deprecated eligibility marker, not a
            # countdown. The live original hook connection determines validity.
            return [{"id": p.id, "pending": True, "secondsLeft": 60, **p.request}
                    for p in self.pending.values() if self.active(p)]

    def pending_ids(self):
        with self.lock:
            return [p.id for p in self.pending.values() if self.active(p)]

    def respond(self, request_id, decision):
        if not isinstance(request_id, str) or not isinstance(decision, str) or decision not in {"allow", "deny"}:
            return False
        with self.lock:
            p = self.pending.get(request_id)
            if p is None or not self.active(p):
                return False
            p.decision = decision
            p.ready.set()
            return True

    def close(self):
        with self.lock:
            self.closed = True
            for p in self.pending.values():
                p.decision = None
                p.ready.set()
            self.pending.clear()


class HookHandler(socketserver.StreamRequestHandler):
    def handle(self):
        self.request.settimeout(3)
        p = None
        try:
            raw = self.rfile.readline(MAX_INPUT + 1)
            if len(raw) > MAX_INPUT or not raw.endswith(b"\n"):
                return
            msg = json.loads(raw)
            request = review_request(msg["app"], msg["name"], msg["event"])
            p = self.server.approvals.register(request, self.request)
            while p.connected():
                if p.ready.wait(0.2):
                    if p.decision in {"allow", "deny"} and p.connected():
                        self.wfile.write(encode({"decision": p.decision}) + b"\n")
                    return
        except (OSError, ValueError, TypeError, KeyError, RecursionError):
            pass
        finally:
            if p is not None:
                self.server.approvals.remove(p)


class HookServer(socketserver.ThreadingUnixStreamServer):
    daemon_threads = True

    def __init__(self, path, approvals, recover_stale=False):
        self.path = Path(path)
        self.approvals = approvals
        self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        info = self.path.parent.lstat()
        if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise OSError("Approval socket directory must be private")
        # Prevent concurrent updated bridge instances from racing to bind or
        # recover this same private path, even if their HTTP ports differ.
        fd = os.open(self.path.parent / (self.path.name + ".lock"), os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
        self.lock = os.fdopen(fd, "rb+")
        try:
            lock_stat = os.fstat(self.lock.fileno())
            if not stat.S_ISREG(lock_stat.st_mode) or lock_stat.st_uid != os.getuid() or lock_stat.st_mode & 0o077:
                raise OSError("Invalid approval socket lock")
            fcntl.flock(self.lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            if recover_stale and self.path.exists():
                before = self.path.lstat()
                if not stat.S_ISSOCK(before.st_mode) or before.st_uid != os.getuid() or before.st_mode & 0o077:
                    raise OSError("Not a private stale socket")
                with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as probe:
                    probe.settimeout(1)
                    try:
                        probe.connect(str(self.path))
                    except OSError as e:
                        if e.errno != errno.ECONNREFUSED:
                            raise
                    else:
                        raise OSError("Existing live approval socket")
                after = self.path.lstat()
                if (after.st_dev, after.st_ino) != (before.st_dev, before.st_ino):
                    raise OSError("Approval socket changed")
                self.path.unlink()
            super().__init__(str(self.path), HookHandler)
            os.chmod(self.path, 0o600)
        except BaseException:
            self.lock.close()
            raise

    def __enter__(self):
        self.worker = threading.Thread(target=self.serve_forever, daemon=True)
        self.worker.start()
        return self

    def __exit__(self, *_):
        self.approvals.close()
        self.shutdown()
        self.server_close()
        self.path.unlink(missing_ok=True)
        self.lock.close()


def exchange(conn, address, payload):
    conn.settimeout(2)
    conn.connect(address)
    conn.sendall(payload)
    # Keep waiting for the original CLI hook, not an app-defined clock.
    # The CLI can cancel/terminate it; socket EOF returns no decision.
    conn.settimeout(None)
    with conn.makefile("rb") as f:
        reply = json.loads(f.readline(256))
    decision = reply.get("decision")
    return decision if decision in {"allow", "deny"} else None


def request_decision(path, app, name, event):
    """Return None on any unsupported, unavailable or canceled request."""
    try:
        review_request(app, name, event)
        # Only the minimal actual hook fields, never the transcript or environment.
        event = {k: event[k] for k in ("hook_event_name", "permission_mode", "tool_name", "tool_input", "cwd", "session_id")}
        payload = encode({"app": app, "name": name, "event": event}) + b"\n"
        if len(payload) > MAX_INPUT:
            return None
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as conn:
            return exchange(conn, str(path), payload)
    except (OSError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
        return None


def hook_output(decision):
    if decision not in {"allow", "deny"}:
        return {}
    result = {"behavior": decision}
    if decision == "deny":
        result["message"] = "Owner denied this request in Engineering Ops Mobile."
    return {"hookSpecificOutput": {"hookEventName": "PermissionRequest", "decision": result}}
