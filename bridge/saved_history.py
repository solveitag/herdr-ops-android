"""Read-only projection of the opted-in desktop activity history v1.

Never write this file, widen the active integration scope, or return raw JSON.
"""
import datetime as dt
import json
import re

from integration_config import parse_integration_config

LIMIT = 500
MAX_BYTES = 750000
DAYS = (1, 7, 30)
ROW_KEYS = {"source", "key", "label", "project", "ticket", "field", "before", "after", "observedAt"}
CORE_VALUES = {
    "Status": {"idle", "working", "done", "blocked", "error", "Unknown"},
    "Attention": {"Not reported", "Approval requested", "Question", "Auth needed", "Agent error", "Blocked", "Needs you"},
    "Decision needed": {"Reported", "Not reported"},
}
GH_VALUES = {
    "State": {"OPEN", "MERGED", "CLOSED"}, "Draft": {"Yes", "No"},
    "CI": {"SUCCESS", "FAILURE", "ERROR", "PENDING", "EXPECTED", "NONE", "UNKNOWN"},
    "Review": {"APPROVED", "CHANGES_REQUESTED", "REVIEW_REQUIRED", "UNKNOWN"},
    "Mergeability": {"MERGEABLE", "CONFLICTING", "UNKNOWN"},
}


def unique(pairs):
    value = {}
    for key, item in pairs:
        if key in value:
            raise ValueError("Duplicate JSON field")
        value[key] = item
    return value


def safe_text(value, limit=160):
    return (isinstance(value, str) and 0 < len(value) <= limit
            and not re.search(r"[\x00-\x1f\x7f-\x9f\ud800-\udfff]", value))


def observed(value):
    if not isinstance(value, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z", value):
        raise ValueError("Invalid observation time")
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00"))


def validated_row(row, config):
    if not isinstance(row, dict) or set(row) != ROW_KEYS:
        raise ValueError("Invalid history record")
    source, key, label, project, ticket, field, before, after, at = (row[k] for k in (
        "source", "key", "label", "project", "ticket", "field", "before", "after", "observedAt"))
    if not all(safe_text(x) for x in (source, label, field, before, after)) or before == after:
        raise ValueError("Invalid history values")
    if project is not None and project not in config["linear"]["projects"]:
        raise ValueError("Invalid history project")
    if ticket is not None and (not isinstance(ticket, str) or len(ticket) > 32 or not project
            or not re.fullmatch(re.escape(config["linear"]["team"]) + r"-[0-9]+", ticket)):
        raise ValueError("Invalid history ticket")
    if source == "Core":
        if key is not None:
            raise ValueError("Unexpected Core identity")
        if field == "Turn counter":
            if not all(re.fullmatch(r"[0-9]{1,16}", x) for x in (before, after)) or int(after) <= int(before):
                raise ValueError("Invalid turn sequence")
        elif not {before, after} <= CORE_VALUES.get(field, set()):
            raise ValueError("Invalid Core transition")
    elif source == "Linear":
        if field != "Status" or ticket is None or key != ticket or label != ticket:
            raise ValueError("Invalid Linear transition")
    elif source == "GitHub":
        gh = config["github"]
        if (gh is None or project != gh["project"] or not isinstance(key, str)
                or not re.fullmatch(r"[0-9]{1,12}", key) or int(key) < 1 or label != "PR #" + key
                or not {before, after} <= GH_VALUES.get(field, set())):
            raise ValueError("Invalid GitHub transition")
    else:
        raise ValueError("Invalid history source")
    return {k: row[k] for k in sorted(ROW_KEYS)}, observed(at)


def projection(directory, config, clock):
    """A bounded response, with no raw file path, scope, or diagnostic contents."""
    unavailable = {"version": 1, "status": "Unavailable", "days": 0, "events": []}
    off = {"version": 1, "status": "Off", "days": 0, "events": []}
    try:
        path = directory / "activity-history.json"
        if path.is_symlink():
            return unavailable
        with path.open("rb") as handle:
            raw = handle.read(MAX_BYTES + 1)
        if len(raw) > MAX_BYTES:
            return unavailable
        doc = json.loads(raw.decode("utf-8"), object_pairs_hook=unique)
        if isinstance(doc, dict) and set(doc) == {"version", "enabled"} and type(doc["version"]) is int and doc["version"] == 1 and doc["enabled"] is False:
            return off
        if (not isinstance(doc, dict) or set(doc) != {"version", "enabled", "scope", "days", "events"}
                or type(doc["version"]) is not int or doc["version"] != 1 or doc["enabled"] is not True
                or type(doc["days"]) is not int or doc["days"] not in DAYS
                or not isinstance(doc["events"], list) or len(doc["events"]) > LIMIT):
            return unavailable
        stored_scope = parse_integration_config(json.dumps(doc["scope"], ensure_ascii=False))
        if stored_scope != config:
            return unavailable
        days = doc["days"]
        rows = [validated_row(row, config) for row in doc["events"]]
        cutoff = clock - dt.timedelta(days=days)
        rows = sorted((row for row, at in rows if cutoff <= at <= clock + dt.timedelta(seconds=60)),
                      key=lambda x: x["observedAt"], reverse=True)
        # Duplicate persisted observations are never sent twice.
        deduplicated = list({json.dumps(row, sort_keys=True): row for row in rows}.values())
        return {"version": 1, "status": "Saved", "days": days, "events": deduplicated}
    except FileNotFoundError:
        return off
    except (OSError, ValueError, TypeError, KeyError, AttributeError, OverflowError, RecursionError):
        return unavailable
