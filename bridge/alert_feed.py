"""Minimal session-scoped alert feed and matching foreground references."""
import hmac
import json


def fingerprint(token, source, kind, identity):
    msg = json.dumps([source, kind, identity], ensure_ascii=True, separators=(",", ":")).encode()
    return hmac.digest(token.encode(), msg, "sha256").hex()


def agent_kinds(agent):
    kind = {"Approval requested": "agent_permission", "Question": "agent_question",
            "Auth needed": "agent_auth", "Needs you": "agent_blocked",
            "Agent error": "agent_error"}.get(agent["attention"])
    return ([kind] if kind else []) + (["agent_decision"] if agent["decision"] else [])


def pr_kinds(pr):
    if pr["state"] != "OPEN":
        return []
    kinds = []
    if pr["checks"] in {"FAILURE", "ERROR"}:
        kinds.append("ci_failed")
    if not pr["draft"] and pr["review"] == "REVIEW_REQUIRED":
        kinds.append("pr_review")
    if pr["review"] == "CHANGES_REQUESTED":
        kinds.append("pr_changes")
    if pr["mergeable"] == "CONFLICTING":
        kinds.append("pr_conflict")
    return kinds


def alert_feed(snapshot, pending_ids, token):
    sources = {"approvals": not snapshot["demo"],
               "core": not snapshot["demo"] and snapshot["core"] == "Current",
               "github": not snapshot["demo"] and snapshot["github"] in {"Current", "Not configured"}}
    events = []

    def add(source, kind, identity):
        events.append({"source": source, "kind": kind, "id": fingerprint(token, source, kind, identity)})

    if sources["approvals"]:
        for request_id in pending_ids:
            add("approvals", "command_approval", request_id)
    if sources["core"]:
        for agent in snapshot["agents"]:
            for kind in agent_kinds(agent):
                add("core", kind, agent["id"])
    if sources["github"] and snapshot["github"] == "Current":
        for pr in snapshot["prs"]:
            for kind in pr_kinds(pr):
                add("github", kind, [pr["url"], pr["number"]])
    return {"version": 1, "demo": snapshot["demo"], "sources": sources, "events": events}


def with_attention_refs(snapshot, token):
    """Only the authenticated foreground snapshot maps opaque events to its own rows.

    Preserve the existing reduced background response exactly. References are
    navigation hints, never authorization for a command or terminal read.
    """
    if snapshot["demo"]:
        return snapshot
    result = dict(snapshot)
    result["agents"] = [dict(a, attentionRefs=[
        fingerprint(token, "core", k, a["id"]) for k in agent_kinds(a)
    ] if snapshot["core"] == "Current" else []) for a in snapshot["agents"]]
    result["prs"] = [dict(p, attentionRefs=[
        fingerprint(token, "github", k, [p["url"], p["number"]]) for k in pr_kinds(p)
    ] if snapshot["github"] == "Current" else []) for p in snapshot["prs"]]
    result["approvals"] = [dict(a, attentionRefs=[
        fingerprint(token, "approvals", "command_approval", a["id"])
    ] if a.get("pending") is True else []) for a in snapshot.get("approvals", [])]
    return result
