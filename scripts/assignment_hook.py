#!/usr/bin/env python3
"""Opt-in Codex/Claude context hook. Handles only an explicit first-line assignment declaration and its local prompt marker."""
import argparse
import json
import os
import re
from pathlib import Path
import shlex
import sys
import subprocess

from report_assignment import APPS, OPT_IN, self_target, begin_context

EVENTS = ("SessionStart", "UserPromptSubmit")
MAX_INPUT = 2 * 1024 * 1024


def declaration(payload):
    """Return (kind, ticket). Inspect only the first nonblank line of a user prompt."""
    if payload.get("hook_event_name") != "UserPromptSubmit":
        return "absent", None
    prompt = payload.get("prompt")
    if not isinstance(prompt, str):
        return "absent", None
    # No scanning prose, code blocks, quoted/transcript content or subagent text.
    # Blank leading lines are allowed, but indentation and extra tokens are not.
    line = next((line for line in prompt.splitlines() if line.strip(" \t") != ""), "")
    if not line.startswith("Assignment:"):
        return "absent", None
    match = re.fullmatch(r"Assignment: ([A-Z][A-Z0-9]{1,11}-[0-9]{1,20}|none|unknown)", line)
    if not match:
        return "invalid", None
    if match[1] == "unknown":
        return "unknown", None
    return "explicit", match[1]


def context_for(event, agent, context, *, declared_ticket=None, executable=None, helper=None):
    executable = executable or sys.executable
    helper = helper or str(Path(__file__).resolve().with_name("report_assignment.py"))
    command = shlex.join([executable, helper, "--self", "--agent", agent, "--context", context])
    if declared_ticket is not None:
        # Only a validated identifier or none is interpolated; no prompt content.
        return ("Engineering Ops automatically confirmed the controlling user's first-line "
                "assignment declaration: " + declared_ticket + ". No reporting helper call "
                "or tool approval is needed for this assignment. Continue the user's task. "
                "Tool calls and approvals do not invalidate this report. If the controlling "
                "assignment actually changes within this prompt, use " + command +
                " --ticket ACTUAL-ISSUE-ID or --ticket none, or --clear if ambiguous, "
                "respecting normal tool permissions. Never directly label Core, bypass permissions "
                "or guess from incidental mentions. Only this terminal's task metadata is reported.")
    return (
        "Engineering Ops current-ticket reporting is enabled for this main Herdr agent. "
        "Before substantive task work, report the single "
        "Linear issue explicitly assigned to you by your controlling task: run "
        + command + " --ticket ACTUAL-ISSUE-ID (replace ACTUAL-ISSUE-ID with the real assigned ID). "
        "Repeat for every new user prompt, including follow-ups that continue the same assignment, "
        "and if the assigned issue changes within a prompt. Tool calls and approvals do not invalidate the report. If actually unassigned or finished "
        "with the assignment and not switching to a new one, use --ticket none instead. "
        "Do not pick an issue from incidental mentions, terminal/branch names, past reports, "
        "review context or messages from a subagent. If the current assignment is ambiguous, "
        "do not report a guessed ticket; use " + command + " --clear to leave the "
        "assignment unknown. Do not report for another agent or a nested/subagent task. "
        "The helper is best effort; respect normal tool permissions and continue the user's "
        "work if reporting fails or is denied. Do not use raw hc label, pilot-hc label, or legacy --terminal as a fallback. Do not bypass permissions, stop anything, "
        "read terminal content, or retry blindly. Only local assignment metadata is changed."
    )


def hook_output(payload, agent, *, environ=None, target=self_target, run=subprocess.run):
    environ = os.environ if environ is None else environ
    if agent not in APPS or environ.get(OPT_IN) != agent:
        return {}
    if not isinstance(payload, dict) or payload.get("hook_event_name") not in EVENTS:
        return {}
    # Ignore documented subagent-bearing events and automatic compaction;
    # neither is a new controlling user/session assignment.
    if payload.get("agent_id") or payload.get("agent_transcript_path") or (
            payload.get("hook_event_name") == "SessionStart" and payload.get("source") == "compact"):
        return {}
    if not isinstance(payload.get("session_id"), str) or not payload["session_id"]:
        return {}
    event = payload["hook_event_name"]
    kind, ticket = declaration(payload)
    try:
        context = begin_context(payload["session_id"], agent, declared_ticket=ticket, environ=environ, target=target, run=run)
    except (OSError, ValueError, TypeError, subprocess.SubprocessError, UnicodeError, RecursionError):
        # Never instruct the model to reuse a prior context or bypass permissions.
        message = ("Engineering Ops could not confirm the new prompt context or its explicit assignment. "
                   "Do not report a ticket, reuse an old context, or directly label Core. "
                   "Continue the user's task. The previous observation may remain until its lease expires.")
    else:
        if kind in {"invalid", "unknown"}:
            message = ("Engineering Ops invalidated the previous assignment. The first-line declaration "
                       "is ambiguous or explicitly unknown. Do not guess or directly label Core; "
                       "ask the controlling user to clarify if necessary. Continue any unambiguous task.")
        else:
            message = context_for(event, agent, context, declared_ticket=ticket)
            if environ.get("ENG_OPS_STRUCTURED_REPORTING") == "1":
                helper = str(Path(__file__).resolve().with_name("report_structured.py"))
                command = shlex.join([sys.executable, helper, "--agent", agent, "--context", context])
                message += (" Optional structured reporting is enabled. When a current explicit ticket is confirmed, "
                            "use " + command + " --kind decision, progress, or handoff with a JSON object on stdin. "
                            "Decision fields: question, options (2-3 strings), recommendation (1-based index), reason. "
                            "Progress fields: state (working, blocked, ready-for-review, reported-complete), summary, "
                            "tests (passed, failed, not-run, unknown), next. Handoff fields: recipient, summary, verification, next. "
                            "Use concise printable ASCII summaries, no secrets or raw output; do not guess or claim verified results. "
                            "Report significant milestones or a genuine owner decision only; use --clear to withdraw. "
                            "Respect permissions, continue if denied, never bypass or retry blindly. Do not report for nested agents.")
    return {"hookSpecificOutput": {"hookEventName": event, "additionalContext": message}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--agent", required=True, choices=sorted(APPS))
    args = parser.parse_args()
    output = {}
    try:
        if os.environ.get(OPT_IN) == args.agent:
            raw = sys.stdin.buffer.read(MAX_INPUT + 1)
            if len(raw) <= MAX_INPUT:
                output = hook_output(json.loads(raw), args.agent)
    except (OSError, ValueError, TypeError, RecursionError, UnicodeError):
        pass
    # Fail open; no permission decisions, prompt changes or blocking.
    print(json.dumps(output, separators=(",", ":")))
    return 0


if __name__ == "__main__":
    sys.exit(main())
