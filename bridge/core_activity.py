"""Optional owner-started Core event collector. Reduced metadata only; no disk history."""
from collections import deque
import datetime as dt
import json
import re
from assignment import assignment_evidence, ASSIGNMENT, CONTEXT, LEGACY
import subprocess
import threading
import time
import unicodedata

MAX_LINE = 4 * 1024 * 1024
STATES = {"idle", "working", "done", "blocked", "error"}
ADDRESS = re.compile(r"(?:[A-Za-z0-9][A-Za-z0-9_.-]{0,127}/)?t[0-9a-z]{1,20}")
TICKET = re.compile(r"[A-Z][A-Z0-9]{1,11}-[0-9]+")
ATTENTION = {"permission": "Approval requested", "question": "Question", "auth": "Auth needed"}


def text(value, limit):
    if not isinstance(value, str):
        return ""
    return "".join(c for c in value if not unicodedata.category(c).startswith("C"))[:limit].strip()


def state_of(status):
    if not isinstance(status, dict) or status.get("state") not in STATES:
        return None, None, None
    state = status["state"]
    return text(status.get("app"), 100) or None, state, (ATTENTION.get(status.get("kind"), "Needs you")
        if state == "blocked" else "Agent error" if state == "error" else "Not reported")


def identity(raw):
    if not isinstance(raw, dict) or raw.get("state") != "live" or not isinstance(raw.get("address"), str) or not ADDRESS.fullmatch(raw["address"]):
        return None
    app, state, attention = state_of(raw.get("status"))
    labels = raw.get("labels")
    if not isinstance(labels, dict):
        return None
    evidence, ticket = assignment_evidence(labels, raw.get("turn"), app)
    if evidence != "current":
        ticket = None
    return {"address": raw["address"], "app": app, "state": state, "attention": attention,
            "name": text(labels.get("where") or raw.get("where") or raw.get("name") or app, 160) or app,
            "ticket": ticket if isinstance(ticket, str) and TICKET.fullmatch(ticket) else None,
            "turn": raw.get("turn") if type(raw.get("turn")) is int and 0 <= raw["turn"] <= 2**53-1 else None,
            "_assignment": {k: labels[k] for k in (ASSIGNMENT, CONTEXT, LEGACY) if k in labels}}


class StreamGap(ValueError):
    """A discontinuity requires a fresh stream baseline."""


class CoreActivity:
    """In-memory reducer accepting the documented hc events --json line format."""
    def __init__(self, scope_reader, wall_clock=None, monotonic=time.monotonic, *, idle_timeout=35, retry_delays=(1, 2, 4, 8, 15, 30)):
        self.scope_reader = scope_reader
        self.wall_clock = wall_clock or (lambda: dt.datetime.now(dt.timezone.utc).isoformat())
        self.monotonic = monotonic
        self.lock = threading.Lock()
        self.scope = None
        self.seq = None
        self.last = None
        self.rows = {}
        self.events = deque(maxlen=80)
        self.serial = 0
        self.proc = None
        self.thread = None
        self.stop = threading.Event()
        self.reason = "Connecting"
        self.idle_timeout = idle_timeout
        self.retry_delays = retry_delays

    def _scope(self, current):
        if current != self.scope:
            self.scope = current
            self.rows.clear()
            self.events.clear()
            self.seq = self.last = None
            return False
        return current is not None

    def _baseline(self, params):
        seq, rows = params.get("seq"), params.get("terminals")
        if type(seq) is not int or seq < 0 or not isinstance(rows, list) or len(rows) > 1000:
            raise ValueError("Invalid event baseline")
        addresses = [r.get("address") for r in rows if isinstance(r, dict) and isinstance(r.get("address"), str)]
        if len(addresses) != len(set(addresses)):
            raise ValueError("Ambiguous event baseline")
        self.seq = seq
        self.rows = {r["address"]: r for raw in rows if (r := identity(raw)) is not None}
        self.last = self.monotonic()

    def _append(self, row, field, before, after):
        # Revalidate at observation time, including expiry. Only the scoped ticket goes on the wire.
        evidence, ticket = assignment_evidence(row["_assignment"], row["turn"], row["app"])
        row["ticket"] = ticket if evidence == "current" and isinstance(ticket, str) and TICKET.fullmatch(ticket) else None
        self.serial += 1
        self.events.append({"serial": self.serial, "address": row["address"], "app": row["app"],
                            "name": row["name"], "ticket": row["ticket"], "field": field,
                            "before": before, "after": after, "observedAt": self.wall_clock()})

    def ingest(self, message):
        with self.lock:
            current = self.scope_reader()
            same = self._scope(current)
            if not isinstance(message, dict):
                raise ValueError("Invalid event message")
            method = message.get("method")
            if method is None:
                self._baseline(message)
                return
            p = message.get("params")
            if not isinstance(p, dict):
                raise ValueError("Invalid event params")
            if method == "missed":
                self._baseline(p)
                return
            seq = p.get("seq")
            if self.seq is None or self.last is None or self.monotonic() - self.last > self.idle_timeout or type(seq) is not int:
                raise StreamGap("No event baseline")
            if method == "heartbeat":
                if seq != self.seq:
                    raise StreamGap("Event sequence gap")
                self.last = self.monotonic()
                return
            if method != "event":
                raise ValueError("Unknown event")
            if seq <= self.seq:  # duplicate or old notification
                return
            if seq != self.seq + 1:
                raise StreamGap("Event sequence gap")
            self.seq, self.last = seq, self.monotonic()
            address, kind, payload = p.get("terminal"), p.get("type"), p.get("data")
            if not isinstance(address, str) or not ADDRESS.fullmatch(address) or not isinstance(payload, dict):
                return  # document or unsupported event
            if kind in {"created", "restarted"} or (kind == "labels" and isinstance(payload.get("record"), dict)):
                row = identity(payload.get("record") if kind == "labels" else payload)
                self.rows.pop(address, None)
                if row and row["address"] == address and len(self.rows) < 1000:
                    self.rows[address] = row
                return
            if kind in {"removed", "lost", "finished"}:
                self.rows.pop(address, None)
                return
            row = self.rows.get(address)
            if not row or not same:
                return
            if kind == "labels":
                labels = payload.get("labels")
                if not isinstance(labels, dict):
                    self.rows.pop(address, None)
                    return
                row["_assignment"] = {k: labels[k] for k in (ASSIGNMENT, CONTEXT, LEGACY) if k in labels}
                evidence, ticket = assignment_evidence(labels, row["turn"], row["app"])
                row["ticket"] = ticket if evidence == "current" and isinstance(ticket, str) and TICKET.fullmatch(ticket) else None
                if isinstance(labels.get("where"), str):
                    row["name"] = text(labels["where"], 160) or row["app"]
            elif kind == "status":
                app, state, attention = state_of(payload.get("status"))
                if state is None or app is None:
                    row["state"], row["attention"] = None, None
                    row["_assignment"] = {}
                    row["ticket"] = None
                    return
                if app != row["app"]:
                    row["app"], row["state"], row["attention"] = app, state, attention
                    row["ticket"] = None
                    row["_assignment"] = {}
                    row["name"] = row["name"] or app
                    return
                if row["state"] is not None and row["state"] != state:
                    self._append(row, "Status", row["state"], state)
                if row["attention"] is not None and row["attention"] != attention:
                    self._append(row, "Attention", row["attention"], attention)
                row["state"], row["attention"] = state, attention
            elif kind == "turn":
                turn, state = payload.get("turn"), payload.get("state")
                if type(turn) is int and 0 <= turn <= 2**53-1 and row["app"] is not None and row["turn"] is not None and turn > row["turn"] and state in STATES:
                    row["turn"] = turn
                    self._append(row, "Turn", None, f"Turn {turn}: {state}")

    def disconnect(self, reason="Stream ended"):
        with self.lock:
            self.rows.clear()
            self.seq = self.last = None
            self.reason = reason

    def snapshot(self, requested_scope, issues):
        """Only emit the current configured scope; ticket association is verified again."""
        with self.lock:
            current = self.scope_reader()
            changed = self.scope is not None and current != self.scope
            self._scope(current)
            if changed:
                self.reason = "Scope changed"
            if current is None or requested_scope != current:
                return {"status": "Unavailable", "events": [], "reason": "Scope changed"}
            available = self.last is not None and self.monotonic() - self.last <= self.idle_timeout
            valid = {i["id"]: i["project"] for i in issues}
            events = []
            for event in self.events:
                e = dict(event)
                ticket = e["ticket"]
                e["ticket"] = ticket if ticket in valid else None
                e["project"] = valid.get(ticket)
                events.append(e)
            result = {"status": "Current" if available else "Unavailable", "events": events}
            if not available:
                result["reason"] = "Stream timed out" if self.last is not None else self.reason
            return result

    def start(self, command):
        if self.thread is not None:
            return False
        self.thread = threading.Thread(target=self._supervise, args=(tuple(command),), daemon=True)
        self.thread.start()
        return True

    def _read(self, proc, cancelled, outcome):
        try:
            while not cancelled.is_set() and (line := proc.stdout.readline(MAX_LINE + 1)):
                if cancelled.is_set():
                    break
                if len(line) > MAX_LINE or not line.endswith(b"\n"):
                    outcome[0] = "Invalid stream"
                    break
                self.ingest(json.loads(line.decode("utf-8-sig")))
        except StreamGap:
            outcome[0] = "Sequence gap"
        except (OSError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
            outcome[0] = "Invalid stream"

    @staticmethod
    def _cleanup(proc, reader, cancelled):
        # Do not open a replacement while a prior reader/process can still produce data.
        cancelled.set()
        try:
            if proc.poll() is None:
                try:
                    proc.terminate()
                except ProcessLookupError:
                    pass
            try:
                proc.wait(timeout=2)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait(timeout=2)
        except (OSError, subprocess.TimeoutExpired):
            return False
        reader.join(timeout=2)
        if reader.is_alive():
            return False
        proc.stdout.close()
        return True

    def _supervise(self, command):
        retry = 0
        while not self.stop.is_set():
            try:
                proc = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            except OSError:
                self.disconnect("Executable unavailable")
            else:
                self.proc = proc
                self.disconnect("Connecting" if retry == 0 else "Reconnecting")
                cancelled = threading.Event()
                outcome = ["Stream ended"]
                reader = threading.Thread(target=self._read, args=(proc, cancelled, outcome), daemon=True)
                started = self.monotonic()
                reader.start()
                watchdog_reason = None
                while reader.is_alive() and not self.stop.wait(0.25):
                    with self.lock:
                        last = self.last
                    if self.monotonic() - (last if last is not None else started) > self.idle_timeout:
                        watchdog_reason = "Stream timed out"
                        break
                    if self.monotonic() - started >= 60:
                        retry = 0  # a stable subscription resets bounded retry delay
                ok = self._cleanup(proc, reader, cancelled)
                self.proc = None if ok else proc
                self.disconnect((watchdog_reason or outcome[0]) if ok else "Stream cleanup failed")
                if not ok:
                    # Never overlap processes; snapshot mode remains usable.
                    return
            if self.stop.wait(self.retry_delays[min(retry, len(self.retry_delays) - 1)]):
                break
            retry += 1

    def close(self):
        self.stop.set()
        if self.thread is not None:
            self.thread.join(timeout=7)
        self.disconnect()
