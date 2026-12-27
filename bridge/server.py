"""Engineering Ops mobile bridge; runs visibly on loopback."""
import argparse
from contextlib import nullcontext
from concurrent.futures import ThreadPoolExecutor
import datetime as dt
import hmac
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import re
import secrets
import signal
import subprocess
import shutil
import sys
import unicodedata

from integration_config import parse_integration_config
from approvals import Approvals, HookServer, SOCKET
from alert_feed import alert_feed, with_attention_refs
from core_activity import CoreActivity
from assignment import assignment_evidence, ASSIGNMENT, CONTEXT
from structured_reports import LABELS as STRUCTURED_LABELS, project as project_structured
from saved_history import projection as saved_history_projection
from pairing import Pairing, TrustStore, Rejected, STATE

MAX_BYTES = 4 * 1024 * 1024
DEFAULT_PORT = 18765
DEMO = Path(__file__).resolve().parents[1] / "app/src/main/assets/demo.json"
KEY = re.compile(r"[A-Z][A-Z0-9]{1,11}-[0-9]+")
LINEAR_URL = re.compile(r"https://linear\.app/[A-Za-z0-9_-]+/issue/([A-Za-z0-9_-]+)(?:/[A-Za-z0-9_-]+)?")
STATES = {"idle", "working", "done", "blocked", "error"}
CORE_ADDRESS = re.compile(r"(?:[A-Za-z0-9][A-Za-z0-9_.-]{0,127}/)?t[0-9a-z]{1,20}")
MAX_DETAIL_READS = 8
MAX_SCREEN_CHARS = 16000
TERMINAL_ROUTE = re.compile(r"/v1/terminal/([0-9a-f]{64})")
CHECKS = {"SUCCESS", "FAILURE", "ERROR", "PENDING", "EXPECTED", "NONE", "UNKNOWN"}
REVIEWS = {"APPROVED", "CHANGES_REQUESTED", "REVIEW_REQUIRED", "UNKNOWN"}
MERGE = {"MERGEABLE", "CONFLICTING", "UNKNOWN"}


def now():
    return dt.datetime.now(dt.timezone.utc)


def stamp(value):
    if not isinstance(value, str):
        raise ValueError("Invalid date")
    result = dt.datetime.fromisoformat(value.replace("Z", "+00:00"))
    if result.tzinfo is None:
        raise ValueError("Missing timezone")
    return result


def read_json(path, limit=MAX_BYTES):
    with path.open("rb") as f:
        raw = f.read(limit + 1)
    if len(raw) > limit:
        raise ValueError("Input too large")
    return json.loads(raw.decode("utf-8"))


def scope(directory):
    raw = read_json(directory / "integration-config.json", 65536)
    return parse_integration_config(json.dumps(raw, ensure_ascii=False))


def label(value, max_len=240):
    if not isinstance(value, str):
        raise ValueError("Invalid text")
    if len(value) > max_len or any(ord(c) < 32 or 127 <= ord(c) <= 159 or 0xD800 <= ord(c) <= 0xDFFF for c in value):
        raise ValueError("Invalid text")
    return value


def current(directory, provider, cfg, fetched, clock):
    try:
        record = read_json(directory / f"portable-{provider}-status.json", 65536)
        age = (clock - stamp(record["updatedAt"])).total_seconds()
        snapshot_age = (clock - stamp(fetched)).total_seconds()
        if record["version"] != 1 or record["scope"] != cfg:
            return "Cached"
        if record["phase"] == "idle" and record["lastSuccessAt"] == fetched and -10 <= age <= 35 and -60 <= snapshot_age < (300 if provider == "linear" else 600):
            return "Current"
    except (OSError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
        pass
    return "Cached"


def board_labels(issue):
    raw = issue.get("labels")
    if not isinstance(raw, list):
        return [], False
    rows, seen = [], set()
    complete = issue.get("labelsComplete") is True and len(raw) <= 32
    for entry in raw[:32]:
        try:
            key = entry["id"]
            name = label(entry["name"], 120)
            if not isinstance(key, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", key) or not name.strip() or key in seen:
                raise ValueError("Invalid label")
            seen.add(key)
            rows.append({"id": key, "name": name})
        except (ValueError, TypeError, KeyError):
            complete = False
    return rows, complete


def board(directory, cfg, clock):
    data = read_json(directory / "portable-board.json")
    team, projects = cfg["linear"]["team"], cfg["linear"]["projects"]
    if data["version"] != 1 or data["source"] != "linear" or data["scope"] != cfg or data["team"] != team or data["projects"] != projects:
        raise ValueError("Board scope mismatch")
    fetched = data["fetchedAt"]
    if (clock - stamp(fetched)).total_seconds() < -60:
        raise ValueError("Invalid snapshot time")
    rows, seen = [], set()
    if not isinstance(data["issues"], list) or len(data["issues"]) > 10000:
        raise ValueError("Invalid board")
    for issue in data["issues"]:
        key = label(issue["identifier"], 64)
        if not KEY.fullmatch(key) or not key.startswith(team + "-") or key in seen or issue["project"] not in projects:
            raise ValueError("Invalid issue scope")
        seen.add(key)
        priority = issue["priority"]
        if type(priority) is not int or not 0 <= priority <= 4:
            raise ValueError("Invalid priority")
        status, kind = label(issue["status"], 120), label(issue["statusType"], 40)
        lane = ("Done" if kind == "completed" else "In Review" if kind == "started" and status.lower() == "in review" else
                "In Progress" if kind == "started" else "Queue" if kind == "unstarted" else
                "Backlog" if kind in {"backlog", "triage"} else None)
        if not lane:
            continue
        completed = None
        if lane == "Done":
            completed = stamp(issue["completedAt"])
            age = (clock - completed).total_seconds()
            if not 0 <= age <= 7 * 86400:
                continue
        url = issue.get("url")
        match = LINEAR_URL.fullmatch(url) if isinstance(url, str) and len(url) <= 2048 else None
        labels, labels_complete = board_labels(issue)
        rows.append({"id": key, "title": label(issue["title"]), "project": issue["project"],
                     "labels": labels, "labelsComplete": labels_complete,
                     "status": status, "lane": lane, "priority": priority,
                     "completedAt": completed.astimezone(dt.timezone.utc).isoformat().replace("+00:00", "Z") if completed else None,
                     "url": url if match and match.group(1) == key else None})
    rows.sort(key=lambda r: (r["priority"] or 5, r["id"]))
    return rows, current(directory, "linear", cfg, fetched, clock), fetched


def pull_requests(directory, cfg, clock):
    mapping = cfg["github"]
    if mapping is None:
        return [], "Not configured", None
    data = read_json(directory / "portable-github.json")
    team = cfg["linear"]["team"]
    if data["version"] != 1 or data["source"] != "github" or data["scope"] != cfg or data["team"] != team or data["repository"] != mapping["repository"] or data["project"] != mapping["project"]:
        raise ValueError("GitHub scope mismatch")
    fetched = data["fetchedAt"]
    if (clock - stamp(fetched)).total_seconds() < -60:
        raise ValueError("Invalid snapshot time")
    rows, seen = [], set()
    if not isinstance(data["prs"], list) or len(data["prs"]) > 1000:
        raise ValueError("Invalid PR list")
    for p in data["prs"]:
        n = p["number"]
        if type(n) is not int or not 1 <= n <= 2**31-1 or n in seen or not re.fullmatch(r"[0-9a-f]{40}", p["headSha"]):
            raise ValueError("Invalid PR")
        seen.add(n)
        state = p["state"]
        key = p["ticketKey"]
        if state not in {"OPEN", "MERGED", "CLOSED"} or p["checks"] not in CHECKS or p["review"] not in REVIEWS or p["mergeable"] not in MERGE or type(p["draft"]) is not bool:
            raise ValueError("Invalid PR status")
        if key is not None and (not isinstance(key, str) or not KEY.fullmatch(key) or not key.startswith(team + "-")):
            raise ValueError("Invalid PR scope")
        stamp(p["updatedAt"])
        closed = stamp(p["closedAt"]) if state != "OPEN" else None
        if closed is not None and not 0 <= (clock - closed).total_seconds() <= 7*86400:
            continue
        rows.append({"number": n, "title": label(p["title"]), "project": mapping["project"], "ticket": key,
                     "state": state, "draft": p["draft"], "checks": p["checks"], "review": p["review"],
                     "mergeable": p["mergeable"], "closedAt": closed.astimezone(dt.timezone.utc).isoformat().replace("+00:00", "Z") if closed else None, "url": f"https://github.com/{mapping['repository']}/pull/{n}"})
    rows.sort(key=lambda r: (r["state"] != "OPEN", -r["number"]))
    return rows, current(directory, "github", cfg, fetched, clock), fetched


def core_command(windows_core, address=None, *, screen=False):
    if address is not None and (not isinstance(address, str) or not CORE_ADDRESS.fullmatch(address)):
        raise ValueError("Invalid terminal address")
    if screen and address is None:
        raise ValueError("Terminal address required")
    # Zero history avoids scrolling a full-screen agent or sending input.
    verb = (["read", "--json", address, "--lines", "0"] if screen else
            ["ls", "--json"] if address is None else ["get", "--json", address])
    if windows_core:
        # Only these fixed read operations; the optional address has a strict grammar.
        exe = "/mnt/c/Windows/System32/WindowsPowerShell/v1.0/powershell.exe"
        return [exe, "-NoProfile", "-NonInteractive", "-Command",
                "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; hc.exe "
                + " ".join(verb) + "; exit $LASTEXITCODE"]
    return ["hc", *verb]


def read_core_json(windows_core, address=None, *, screen=False):
    process = subprocess.run(core_command(windows_core, address, screen=screen), capture_output=True,
                             timeout=5 if address is None else 4, check=True)
    if len(process.stdout) > MAX_BYTES:
        raise ValueError("Core response too large")
    return json.loads(process.stdout.decode("utf-8-sig"))


def enrich_core(raw, detail_reader):
    """Match detail responses to live roster identity/turn. Failed reads stay unknown."""
    terminals = raw.get("terminals") if isinstance(raw, dict) else raw
    if not isinstance(terminals, list) or len(terminals) > 1000:
        raise ValueError("Unexpected Core response")
    result = [dict(t) if isinstance(t, dict) else t for t in terminals]
    candidates = []
    for t in result:
        if not isinstance(t, dict) or t.get("state") != "live":
            continue
        status = t.get("status")
        if not isinstance(status, str) or status not in STATES or not isinstance(t.get("agent"), str):
            continue
        if isinstance(t.get("labels"), dict) and (status != "blocked" or isinstance(t.get("report"), dict)):
            continue
        t["_detailsUnavailable"] = True
        t.pop("labels", None)
        t.pop("report", None)
        address, turn = t.get("address"), t.get("turn")
        if isinstance(address, str) and CORE_ADDRESS.fullmatch(address) and type(turn) is int and turn >= 0:
            candidates.append(t)

    def read(t):
        try:
            detail = detail_reader(t["address"])
            if (not isinstance(detail, dict) or detail.get("address") != t["address"]
                    or detail.get("state") != "live" or type(detail.get("turn")) is not int
                    or detail["turn"] != t["turn"] or not isinstance(detail.get("labels"), dict)):
                return
            report = detail.get("status")
            if not isinstance(report, dict) or report.get("app") != t["agent"]:
                return
            state = report.get("state")
            # The compact list may display a seen completion as idle; never
            # use a changed lifecycle or turn to claim a native permission.
            if state != t["status"] and not (state in {"idle", "done"} and t["status"] in {"idle", "done"}):
                return
            t["labels"] = {k: detail["labels"][k] for k in ("engineering-ops.ticket", "engineering-ops.decision", ASSIGNMENT, CONTEXT, *STRUCTURED_LABELS, "herdr.space", "herdr.tab", "where")
                           if k in detail["labels"]}
            t["report"] = {k: report[k] for k in ("app", "state", "kind") if k in report}
            t["_detailsUnavailable"] = False
        except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
            pass

    # Bound desktop load and request latency, with no stale detail cache.
    if candidates:
        with ThreadPoolExecutor(max_workers=MAX_DETAIL_READS) as pool:
            list(pool.map(read, candidates[:MAX_DETAIL_READS]))
    return result


def read_core(windows_core):
    return enrich_core(read_core_json(windows_core), lambda address: read_core_json(windows_core, address))


def terminal_subject(t):
    """Identity from a current Core roster row, never from a client command."""
    if not isinstance(t, dict) or t.get("state") != "live":
        return None
    address, turn = t.get("address"), t.get("turn")
    status = t.get("status")
    app = status.get("app") if isinstance(status, dict) else t.get("agent")
    state = status.get("state") if isinstance(status, dict) else status
    if (not isinstance(address, str) or not CORE_ADDRESS.fullmatch(address)
            or type(turn) is not int or turn < 0 or not isinstance(app, str)
            or not app or len(app) > 100 or state not in STATES):
        return None
    return address, app, turn


def terminal_ref(key, subject):
    raw = json.dumps(subject, ensure_ascii=True, separators=(",", ":")).encode()
    return hmac.digest(key.encode(), b"terminal-view:" + raw, "sha256").hex()


def find_terminal(raw, key, ref):
    terminals = raw.get("terminals") if isinstance(raw, dict) else raw
    if not isinstance(terminals, list) or len(terminals) > 1000:
        raise ValueError("Unexpected Core response")
    matches = [subject for row in terminals if (subject := terminal_subject(row)) is not None
               and hmac.compare_digest(terminal_ref(key, subject), ref)]
    if len(matches) != 1 or sum(isinstance(t, dict) and t.get("address") == matches[0][0] for t in terminals) != 1:
        raise ValueError("Terminal no longer available")
    return matches[0]


def terminal_screen(key, ref, roster_reader, screen_reader):
    """Only the selected live agent/turn, current screen, no history or input."""
    subject = find_terminal(roster_reader(), key, ref)
    data = screen_reader(subject[0])
    if find_terminal(roster_reader(), key, ref) != subject:
        raise ValueError("Terminal changed")
    if (not isinstance(data, dict) or data.get("how") != "screen"
            or type(data.get("complete")) is not bool or not isinstance(data.get("text"), str)):
        raise ValueError("Unexpected screen response")
    raw = data["text"].replace("\r\n", "\n").replace("\r", "\n")
    # Text only; prevent control/bidi formatting, never interpret ANSI or links.
    text = "".join(c for c in raw if c in "\n\t" or not unicodedata.category(c).startswith("C"))
    truncated = len(text) > MAX_SCREEN_CHARS
    return {"version": 1, "ref": ref, "text": text[-MAX_SCREEN_CHARS:],
            "complete": data["complete"] and not truncated, "truncated": truncated}


def workspace_fields(t, labels, key):
    # Scope grouping to an exact machine and native workspace ID. Display
    # only the already-exposed where label; never serialize native IDs/paths.
    if key is None or t.get("_detailsUnavailable"):
        return {}
    address = t.get("address")
    space, tab = labels.get("herdr.space"), labels.get("herdr.tab")
    if (not isinstance(address, str) or not CORE_ADDRESS.fullmatch(address)
            or not isinstance(space, str) or not re.fullmatch(r"sp[0-9a-f]{1,64}", space)
            or not isinstance(tab, str) or not re.fullmatch(r"tb[0-9a-f]{1,64}", tab)):
        return {}
    where = labels.get("where") or t.get("where")
    if not isinstance(where, str) or " / " not in where:
        return {}
    name = where.rsplit(" / ", 1)[0].strip()
    if not name or len(name) > 120 or any(unicodedata.category(c).startswith("C") for c in name):
        return {}
    machine = address.rpartition("/")[0]
    raw = json.dumps([machine, space], ensure_ascii=True, separators=(",", ":")).encode()
    return {"workspaceId": hmac.digest(key.encode(), b"agent-workspace:" + raw, "sha256").hex(),
            "workspaceName": name}


def agents(raw, allowed_tickets, terminal_key=None, *, structured_allowed=False, workspace_key=None):
    terminals = raw.get("terminals") if isinstance(raw, dict) else raw
    if not isinstance(terminals, list) or len(terminals) > 1000:
        raise ValueError("Unexpected Core response")
    output, seen = [], set()
    for t in terminals:
        if not isinstance(t, dict) or t.get("state") != "live":
            continue
        status = t.get("status")
        report = status if isinstance(status, dict) else t.get("report")
        report = report if isinstance(report, dict) else {}
        state = report.get("state") if isinstance(status, dict) else status
        # Compact hc ls JSON uses agent/where and a string lifecycle status.
        app = report.get("app") or t.get("app") or t.get("agent")
        if not isinstance(app, str) or not app or state not in STATES:
            continue
        address = label(t["address"], 160)
        if address in seen:
            raise ValueError("Duplicate terminal")
        seen.add(address)
        labels = t.get("labels") or {}
        if not isinstance(labels, dict):
            raise ValueError("Invalid labels")
        evidence, reported = assignment_evidence(labels, t.get("turn"), app)
        if t.get("_detailsUnavailable"):
            evidence, reported = "unavailable", None
        ticket = reported if evidence == "current" and reported in allowed_tickets else None
        last_ticket = reported if evidence in {"stale", "legacy"} and reported in allowed_tickets else None
        decision = labels.get("engineering-ops.decision")
        kind = report.get("kind") if state == "blocked" and report.get("state") == "blocked" else None
        attention = ({"permission": "Approval requested", "question": "Question", "auth": "Auth needed"}.get(kind, "Needs you")
                     if state == "blocked" and isinstance(kind, str) else "Needs you" if state == "blocked"
                     else "Agent error" if state == "error" else None)
        ticket_report = "current-none" if evidence == "current" and reported == "none" else evidence
        pending = (reported == "none" and decision == "unlinked") or (isinstance(reported, str) and KEY.fullmatch(reported) is not None and decision == reported)
        # No raw terminal argv, cwd, titles, output, other labels or provider credentials.
        name = labels.get("where") or t.get("where") or t.get("name") or app
        output.append({"id": address, "name": label(name, 160), "app": label(app, 100), "state": state,
                       "ticket": ticket, "unmatched": evidence == "current" and isinstance(reported, str) and bool(KEY.fullmatch(reported)) and not ticket,
                       "attention": attention, "decision": bool(pending), "ticketReport": ticket_report})
        output[-1].update(workspace_fields(t, labels, workspace_key))
        if structured_allowed and ticket and not t.get("_detailsUnavailable"):
            reports = project_structured(labels, app, allowed_tickets)
            if reports:
                output[-1]["structuredReports"] = reports
                if "decision" in reports:
                    output[-1]["decision"] = True
                    output[-1]["structuredDecision"] = not bool(pending)
        if last_ticket is not None:
            output[-1]["lastReportedTicket"] = last_ticket
        subject = terminal_subject(t)
        if terminal_key is not None and subject is not None:
            output[-1]["terminalRef"] = terminal_ref(terminal_key, subject)
    return output


def activity_scope(cfg, token):
    return hmac.new(token.encode(), json.dumps(cfg, sort_keys=True, separators=(",", ":")).encode(), "sha256").hexdigest()


def core_activity_scope(directory, token):
    try:
        cfg = scope(directory)
        return activity_scope(cfg, token) if cfg else None
    except (OSError, ValueError, TypeError, KeyError, RecursionError):
        return None


def core_event_command(windows_core):
    if not windows_core:
        return ["hc", "events", "--json"]
    # Direct executable only. Do not start a detached PowerShell child or use a shell pipeline.
    exe = shutil.which("hc.exe")
    if exe is None:
        raise OSError("Windows hc.exe is not on WSL PATH")
    return [exe, "events", "--json"]


def collect(directory, core_reader, clock=None, terminal_key=None, activity_key=None):
    clock = clock or now()
    result = {"version": 1, "demo": False, "collectedAt": clock.isoformat(), "projects": [],
              "linear": "Unavailable", "github": "Unavailable", "core": "Unavailable",
              "linearAt": None, "githubAt": None, "issues": [], "prs": [], "agents": []}
    try:
        cfg = scope(directory)
    except (OSError, ValueError, TypeError, KeyError, RecursionError):
        cfg = None
    if cfg:
        if activity_key is not None:
            result["activityScope"] = activity_scope(cfg, activity_key)
            result["savedHistory"] = saved_history_projection(directory, cfg, clock)
        result["projects"] = cfg["linear"]["projects"]
        result["reportingVersion"] = 1
        result["githubProject"] = cfg["github"]["project"] if cfg["github"] else None
        for name, field, read in (("linear", "issues", board), ("github", "prs", pull_requests)):
            try:
                result[field], result[name], result[name+"At"] = read(directory, cfg, clock)
            except (OSError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
                pass
    try:
        result["agents"] = agents(core_reader(), {i["id"] for i in result["issues"]}, terminal_key, structured_allowed=result["linear"] == "Current", workspace_key=activity_key)
        result["core"] = "Current"
    except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError, AttributeError, RecursionError):
        pass
    # Never return a response collected across a configuration change.
    try:
        after = scope(directory)
    except (OSError, ValueError, TypeError, KeyError, RecursionError):
        after = None
    if after != cfg:
        raise ValueError("Scope changed")
    return result


def demo_snapshot():
    data = read_json(DEMO)
    data["collectedAt"] = now().isoformat()
    for row in data["issues"]:
        if row.get("completedAt") is not None:
            row["completedAt"] = data["collectedAt"]
    for row in data["prs"]:
        if row.get("closedAt") is not None:
            row["closedAt"] = data["collectedAt"]
    return data


class Bridge(HTTPServer):
    allow_reuse_address = True

    def __init__(self, port, token, provider, approvals=None, terminal_reader=None, activity=None, pairing=None):
        self.token = token
        self.provider = provider
        self.approvals = approvals
        self.terminal_reader = terminal_reader
        self.activity = activity
        self.pairing = pairing
        super().__init__(("127.0.0.1", port), Handler)


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(8)

    def log_message(self, *_):
        pass

    def reply(self, code, data):
        raw = json.dumps(data, ensure_ascii=True, allow_nan=False).encode()
        if len(raw) > MAX_BYTES:
            code, raw = 503, b'{"error":"Snapshot too large"}'
        try:
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            # A client may close during an app update, timeout, or tunnel drop.
            # End this response only. Never retry or replay an approval decision.
            self.close_connection = True

    def loopback_client(self):
        # No browser origins, query parameters, CORS or arbitrary files.
        if self.headers.get("Host") not in {f"127.0.0.1:{self.server.server_port}", "127.0.0.1"} or self.headers.get("Origin") is not None:
            self.reply(403, {"error": "Loopback client required"})
            return False
        return True

    def authenticated(self):
        if not self.loopback_client():
            return False
        auth = self.headers.get_all("Authorization", [])
        try:
            accepted = len(auth) == 1 and auth[0].startswith("Bearer ") and (
                self.server.pairing.authorized(auth[0][7:]) if self.server.pairing
                else hmac.compare_digest(auth[0].encode("utf-8"), ("Bearer " + self.server.token).encode()))
        except (OSError, ValueError, TypeError):
            accepted = False
        if not accepted:
            self.reply(401, {"error": "Pairing required"})
            return False
        return True

    def do_GET(self):
        terminal = TERMINAL_ROUTE.fullmatch(self.path)
        if terminal:
            if not self.authenticated():
                return
            if self.server.terminal_reader is None:
                self.reply(404, {"error": "Terminal preview disabled"})
                return
            try:
                data = self.server.terminal_reader(terminal.group(1))
            except (OSError, ValueError, TypeError, KeyError, RecursionError, subprocess.SubprocessError):
                self.reply(503, {"error": "Terminal screen unavailable"})
                return
            self.reply(200, data)
            return
        if self.path not in {"/v1/snapshot", "/v1/alerts"}:
            self.reply(404, {"error": "Not found"})
            return
        if not self.authenticated():
            return
        try:
            data = self.server.provider()
            if self.path == "/v1/alerts":
                ids = self.server.approvals.pending_ids() if self.server.approvals else []
                data = alert_feed(data, ids, self.server.token)
            else:
                data = dict(data, terminalViewEnabled=self.server.terminal_reader is not None,

                            approvalsEnabled=self.server.approvals is not None,
                            approvals=self.server.approvals.list() if self.server.approvals else [])
                data = with_attention_refs(data, self.server.token)
                if self.server.activity is not None and not data.get("demo"):
                    data["coreActivity"] = self.server.activity.snapshot(data.get("activityScope"), data["issues"] if data["linear"] == "Current" else [])
        except (OSError, ValueError, TypeError, KeyError, RecursionError):
            self.reply(503, {"error": "Snapshot unavailable"})
            return
        self.reply(200, data)

    def pairing_post(self):
        if not self.loopback_client():
            return
        if self.server.pairing is None:
            self.reply(404, {"error": "Trusted pairing disabled"})
            return
        try:
            lengths = self.headers.get_all("Content-Length", [])
            if (len(lengths) != 1 or not lengths[0].isdigit() or not 0 < int(lengths[0]) <= 512
                    or self.headers.get("Transfer-Encoding") is not None
                    or self.headers.get("Content-Type") != "application/json"):
                raise ValueError("Invalid request")
            body = json.loads(self.rfile.read(int(lengths[0])))
            if not isinstance(body, dict):
                raise ValueError("Invalid request")
            pairing = self.server.pairing
            if self.path == "/v1/pair/enroll-challenge" and set(body) == {"client"}:
                result = pairing.enrollment_challenge(body["client"])
            elif self.path == "/v1/pair/enroll" and set(body) == {"client", "server", "proof"}:
                result = pairing.enroll(body["client"], body["server"], body["proof"])
            elif self.path == "/v1/pair/challenge" and set(body) == {"client"}:
                result = pairing.challenge(body["client"])
            elif self.path == "/v1/pair/session" and set(body) == {"client", "server", "proof"}:
                result = pairing.authenticate(body["client"], body["server"], body["proof"])
            else:
                raise ValueError("Invalid request")
        except Rejected:
            self.reply(401, {"error": "Trusted pairing rejected"})
            return
        except (OSError, ValueError, TypeError, RecursionError):
            self.reply(400, {"error": "Pairing unavailable"})
            return
        self.reply(200, result)

    def do_POST(self):
        if self.path in {"/v1/pair/enroll-challenge", "/v1/pair/enroll", "/v1/pair/challenge", "/v1/pair/session"}:
            self.pairing_post()
            return
        if self.path != "/v1/approvals/respond" or self.server.approvals is None:
            self.reply(405, {"error": "Read only"})
            return
        if not self.authenticated():
            return
        try:
            lengths = self.headers.get_all("Content-Length", [])
            if (len(lengths) != 1 or not lengths[0].isdigit() or not 0 < int(lengths[0]) <= 512
                    or self.headers.get("Transfer-Encoding") is not None
                    or self.headers.get("Content-Type") != "application/json"):
                raise ValueError("Invalid request")
            body = json.loads(self.rfile.read(int(lengths[0])))
            if not isinstance(body, dict) or set(body) != {"id", "decision"}:
                raise ValueError("Invalid request")
            if not isinstance(body["id"], str) or not re.fullmatch(r"[A-Za-z0-9_-]{32}", body["id"]) or body["decision"] not in ("allow", "deny"):
                raise ValueError("Invalid decision")
        except (OSError, ValueError, TypeError, RecursionError):
            self.reply(400, {"error": "Invalid request"})
            return
        if not self.server.approvals.respond(body["id"], body["decision"]):
            self.reply(409, {"error": "Request no longer pending"})
            return
        self.reply(200, {"status": "submitted"})

    def read_only(self):
        self.reply(405, {"error": "Read only"})

    do_PUT = do_DELETE = do_PATCH = do_OPTIONS = do_HEAD = read_only


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--demo", action="store_true")
    group.add_argument("--home", type=Path, help="Existing Herdr app home (read only)")
    parser.add_argument("--windows-core", action="store_true", help="Call existing Windows hc from WSL")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--enable-approvals", action="store_true", help="Enable local interactive Bash permission hooks")
    parser.add_argument("--enable-terminal-view", action="store_true", help="Opt in to private current-screen previews for live agents")
    parser.add_argument("--enable-activity-events", action="store_true", help="Opt in to bounded read-only Core event history in bridge memory")
    parser.add_argument("--trusted-device", action="store_true", help="Opt in to revocable device trust; disables legacy bearer pairing")
    parser.add_argument("--recover-stale-approval-socket", action="store_true", help="Opt in to recovering a verified stale local hook socket")
    args = parser.parse_args()
    if args.recover_stale_approval_socket and not (args.trusted_device and args.enable_approvals):
        parser.error("Stale socket recovery requires trusted-device approval mode")
    if args.demo and (args.enable_approvals or args.enable_terminal_view or args.enable_activity_events):
        parser.error("Live approvals, terminal viewing and activity events are unavailable in demo mode")
    if not 1024 <= args.port <= 65535:
        parser.error("Choose a port from 1024 through 65535")
    try:
        pairing = Pairing(TrustStore(STATE / ("demo" if args.demo else "live"))) if args.trusted_device else None
    except (OSError, ValueError):
        print("Cannot open private device trust store.", file=sys.stderr)
        return 1
    token = secrets.token_urlsafe(24)
    terminal_key = secrets.token_urlsafe(32) if args.enable_terminal_view else None
    provider = demo_snapshot if args.demo else lambda: collect(args.home / "data/engineering-ops",
        lambda: read_core(args.windows_core), terminal_key=terminal_key, activity_key=token)
    terminal_reader = (lambda ref: terminal_screen(terminal_key, ref,
        lambda: read_core_json(args.windows_core),
        lambda address: read_core_json(args.windows_core, address, screen=True))) if terminal_key else None
    activity = None
    if args.enable_activity_events:
        activity = CoreActivity(lambda: core_activity_scope(args.home / "data/engineering-ops", token))
        try:
            started = activity.start(core_event_command(args.windows_core))
        except OSError:
            activity.disconnect("Executable unavailable")
            started = False
        print("Core activity event collector enabled; check source in app." if started else
              "Core activity events unavailable; using snapshot observations.", flush=True)
    try:
        approvals = Approvals() if args.enable_approvals else None
        with Bridge(args.port, token, provider, approvals, terminal_reader, activity, pairing) as server, (HookServer(SOCKET, approvals, recover_stale=args.recover_stale_approval_socket) if approvals else nullcontext()):
            print(f"Engineering Ops Mobile {'DEMO' if args.demo else 'APPROVALS ENABLED' if approvals else 'READ ONLY'} on 127.0.0.1:{args.port}", flush=True)
            if terminal_reader:
                print("Terminal preview ENABLED: current agent screen may contain private data.", flush=True)
            if pairing:
                print("Trusted-device mode. For initial enrollment run bridge/pairing.py enroll locally.", flush=True)
                print("Ctrl+C stops the bridge; existing device trust survives restart.", flush=True)
            else:
                print("Pairing key (enter only in the Android app): " + token, flush=True)
                print("Keep this terminal open. Ctrl+C stops the bridge and invalidates the key.", flush=True)
            server.serve_forever()
    except KeyboardInterrupt:
        print("\nBridge stopped.")
    except OSError:
        print("Cannot start bridge. Check loopback port and private approval socket.", file=sys.stderr)
        return 1
    finally:
        if activity is not None:
            activity.close()
    return 0


if __name__ == "__main__":
    def stop(*_):
        raise KeyboardInterrupt
    signal.signal(signal.SIGTERM, stop)
    raise SystemExit(main())
