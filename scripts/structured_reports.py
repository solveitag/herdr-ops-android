"""Bounded, plain-text agent reports tied to the current logical assignment."""
import json
import re
import time

PREFIX = "engineering-ops.report."
KINDS = ("decision", "progress", "handoff")
LABELS = tuple(PREFIX + k for k in KINDS)
MAX_LABEL = 1200
CONTEXT = "engineering-ops.assignment-context"
ASSIGNMENT = "engineering-ops.assignment"
MARKER = re.compile(r"v2:(codex|claude-code):[0-9a-f]{16}:[0-9a-f]{32}:([1-9][0-9]{9})")
TICKET = re.compile(r"[A-Z][A-Z0-9]{1,11}-[0-9]{1,20}")

def current_assignment(labels, app, now=None):
    if not isinstance(labels, dict):
        return None
    marker = labels.get(CONTEXT)
    assignment = labels.get(ASSIGNMENT)
    match = MARKER.fullmatch(marker) if isinstance(marker, str) else None
    now = int(time.time()) if now is None else now
    if not match or match[1] != app or not now < int(match[2]) <= now + 28920:
        return None
    if not isinstance(assignment, str) or not assignment.startswith(marker + ":"):
        return None
    ticket = assignment[len(marker)+1:]
    return assignment if TICKET.fullmatch(ticket) else None

def plain(value, limit=160):
    # A conservative ASCII envelope keeps native label sizes predictable;
    # never accept controls, formatting, multiline prompts or embedded markup.
    return isinstance(value, str) and 1 <= len(value) <= limit and value == value.strip() and all(32 <= ord(c) <= 126 for c in value) and not any(c in value for c in "<>")

def valid_payload(kind, payload):
    if not isinstance(payload, dict):
        return False
    if kind == "decision":
        return (set(payload) == {"question", "options", "recommendation", "reason"}
                and plain(payload["question"]) and isinstance(payload["options"], list)
                and 2 <= len(payload["options"]) <= 3 and all(plain(x, 100) for x in payload["options"])
                and len(set(payload["options"])) == len(payload["options"])
                and type(payload["recommendation"]) is int
                and 1 <= payload["recommendation"] <= len(payload["options"])
                and plain(payload["reason"]))
    if kind == "progress":
        return (set(payload) == {"state", "summary", "tests", "next"}
                and payload["state"] in ("working", "blocked", "ready-for-review", "reported-complete")
                and payload["tests"] in ("passed", "failed", "not-run", "unknown")
                and plain(payload["summary"]) and plain(payload["next"]))
    if kind == "handoff":
        return (set(payload) == {"recipient", "summary", "verification", "next"}
                and plain(payload["recipient"], 80) and plain(payload["summary"])
                and plain(payload["verification"]) and plain(payload["next"]))
    return False

def decode(raw, kind, assignment):
    if not isinstance(raw, str) or len(raw) > MAX_LABEL or not assignment:
        return None
    try:
        value = json.loads(raw)
        if (not isinstance(value, dict) or set(value) != {"v", "assignment", "data"}
                or type(value["v"]) is not int or value["v"] != 1
                or value["assignment"] != assignment or not valid_payload(kind, value["data"])):
            return None
        return value["data"]
    except (ValueError, TypeError, KeyError, RecursionError):
        return None

def project(labels, app, allowed_tickets, now=None):
    assignment = current_assignment(labels, app, now)
    if not assignment or assignment.rsplit(":", 1)[-1] not in allowed_tickets:
        return {}
    result = {}
    for kind in KINDS:
        item = decode(labels.get(PREFIX + kind), kind, assignment)
        if item is not None:
            result[kind] = item
    return result

def encode(kind, assignment, data):
    if not valid_payload(kind, data):
        raise ValueError("Invalid structured report")
    raw = json.dumps({"v": 1, "assignment": assignment, "data": data}, ensure_ascii=True, separators=(",", ":"))
    if len(raw) > MAX_LABEL:
        raise ValueError("Report too large")
    return raw
