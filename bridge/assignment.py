"""Read-only logical prompt context and legacy turn-bound task reporting. Legacy labels are historical only."""
import re
import time

TICKET = re.compile(r"[A-Z][A-Z0-9]{1,11}-[0-9]+")
REPORT = re.compile(r"v1:(0|[1-9][0-9]{0,15}):([A-Z][A-Z0-9]{1,11}-[0-9]+|none)")
ASSIGNMENT = "engineering-ops.assignment"
CONTEXT = "engineering-ops.assignment-context"
LEASE_SECONDS = 8 * 60 * 60
CONTEXT_PATTERN = r"v2:(codex|claude-code):[0-9a-f]{16}:[0-9a-f]{32}:([1-9][0-9]{9})"
CONTEXT_RE = re.compile(CONTEXT_PATTERN)
V2_REPORT = re.compile("(" + CONTEXT_PATTERN + r"):([A-Z][A-Z0-9]{1,11}-[0-9]{1,20}|none)")
LEGACY = "engineering-ops.ticket"
MAX_TURN = 2**53 - 1


def assignment_evidence(labels, turn, app=None, *, now=None):
    """Return (state, explicitly reported ticket or 'none'); never guess."""
    if not isinstance(labels, dict):
        return "unavailable", None
    marker = labels.get(CONTEXT)
    raw = labels.get(ASSIGNMENT)
    if CONTEXT in labels or (isinstance(raw, str) and raw.startswith("v2:")):
        context = CONTEXT_RE.fullmatch(marker) if isinstance(marker, str) else None
        report = V2_REPORT.fullmatch(raw) if isinstance(raw, str) else None
        legacy = REPORT.fullmatch(raw) if isinstance(raw, str) else None
        historical = report[4] if report else legacy[2] if legacy else None
        if not context or context[1] != app:
            return "invalid", None
        now = int(time.time()) if now is None else now
        if (not report or report[1] != marker
                or not now < int(context[2]) <= now + LEASE_SECONDS + 120):
            return "stale", historical
        return "current", report[4]
    if ASSIGNMENT in labels:
        raw = labels[ASSIGNMENT]
        match = REPORT.fullmatch(raw) if isinstance(raw, str) else None
        if not match or int(match[1]) > MAX_TURN:
            return "invalid", None
        bound_turn = int(match[1])
        current = type(turn) is int and 0 <= turn <= MAX_TURN and turn == bound_turn
        return ("current" if current else "stale"), match[2]
    raw = labels.get(LEGACY)
    if isinstance(raw, str) and (raw == "none" or TICKET.fullmatch(raw)):
        return "legacy", raw
    return "not-reported", None
