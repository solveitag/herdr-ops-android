#!/usr/bin/env python3
"""Opt-in local task report. Never called by the bridge or desktop mod."""
import argparse
import hashlib
import json
import os
import re
import secrets
import stat
import subprocess
import sys
import time

ADDRESS = re.compile(r"(?:[A-Za-z0-9][A-Za-z0-9_.-]{0,127}/)?t[0-9a-z]{1,20}")
TICKET = re.compile(r"[A-Z][A-Z0-9]{1,11}-[0-9]{1,20}|none")
LABEL = "engineering-ops.assignment"
CONTEXT = "engineering-ops.assignment-context"
LEASE_SECONDS = 8 * 60 * 60
CONTEXT_RE = re.compile(r"v2:(codex|claude-code):([0-9a-f]{16}):([0-9a-f]{32}):([1-9][0-9]{9})")
OPT_IN = "ENG_OPS_ASSIGNMENT_REPORTING"
APPS = {"codex", "claude-code"}
LOCAL_ADDRESS = re.compile(r"t[0-9a-z]{1,20}")


def self_target(agent, environ=None, *, stat_socket=os.lstat):
    """Resolve only the opted-in terminal on its own local Unix Core socket."""
    environ = os.environ if environ is None else environ
    if agent not in APPS or environ.get(OPT_IN) != agent:
        raise ValueError("Assignment reporting is not enabled for this agent")
    terminal = environ.get("HC_TERMINAL_ID", "")
    socket_path = environ.get("HC_TERMINAL_SOCKET", "")
    scope = environ.get("HC_SCOPE", "")
    # Never discover another terminal, fall back to a default Core, or
    # interpret a socket value as a command. Refuse Windows pipes in this
    # new POSIX-only self-report path; the explicit legacy mode is unchanged.
    if (not LOCAL_ADDRESS.fullmatch(terminal) or (scope and not re.fullmatch(r"[A-Za-z0-9_.-]{1,128}", scope))
            or not socket_path.startswith("/") or "\x00" in socket_path
            or environ.get("HC_SOCKET", socket_path) != socket_path):
        raise ValueError("Missing or ambiguous own-terminal identity")
    info = stat_socket(socket_path)
    if not stat.S_ISSOCK(info.st_mode) or not hasattr(os, "getuid") or info.st_uid != os.getuid():
        raise ValueError("Expected an owned local Core socket")
    return terminal, socket_path


def context_valid(context, agent, now=None):
    match = CONTEXT_RE.fullmatch(context) if isinstance(context, str) else None
    now = int(time.time()) if now is None else now
    return bool(match and match[1] == agent and now < int(match[4]) <= now + LEASE_SECONDS + 120)


def own_core(agent, environ, run, target):
    terminal, socket_path = target(agent, environ)
    scoped_env = dict(environ)
    scoped_env["HC_SOCKET"] = socket_path
    executable = environ.get("ENG_OPS_HC_BIN", "hc")
    if executable != "hc" and (not os.path.isabs(executable) or os.path.basename(executable) != "hc"):
        raise ValueError("Use the explicitly configured native hc executable")
    def call(args):
        return run([executable, *args], env=scoped_env, capture_output=True, check=True, timeout=1.5)
    def read():
        result = call(["get", "--json", terminal])
        if len(result.stdout) > 1024 * 1024:
            raise ValueError("Unexpected Core record")
        record = json.loads(result.stdout.decode("utf-8-sig"))
        status = record.get("status") if isinstance(record, dict) else None
        if (not isinstance(status, dict) or status.get("app") != agent
                or status.get("state") not in {"working", "idle", "done", "blocked"}
                or record.get("address") != terminal or record.get("state") != "live"
                or not isinstance(record.get("labels"), dict)):
            raise ValueError("No unique live native agent for this terminal")
        return record["labels"]
    def label(key, value):
        call(["label", terminal, f"{key}={value}"])
    return read, label


def begin_context(session_id, agent, *, declared_ticket=None, environ=None, run=subprocess.run, target=self_target, now=None):
    """Rotate the logical prompt marker and optionally report an explicit owner declaration."""
    if declared_ticket is not None and (not isinstance(declared_ticket, str) or not TICKET.fullmatch(declared_ticket)):
        raise ValueError("Invalid explicit assignment declaration")
    if not isinstance(session_id, str) or not 1 <= len(session_id) <= 512:
        raise ValueError("Invalid session identity")
    environ = os.environ if environ is None else environ
    read, label = own_core(agent, environ, run, target)
    now = int(time.time()) if now is None else now
    session = hashlib.sha256(session_id.encode("utf-8")).hexdigest()[:16]
    context = f"v2:{agent}:{session}:{secrets.token_hex(16)}:{now + LEASE_SECONDS}"
    read()
    label(CONTEXT, context)
    if read().get(CONTEXT) != context:
        raise ValueError("Prompt context not confirmed")
    if declared_ticket is not None:
        # This reviewed prompt hook accepts only an exact ticket identifier or
        # explicit none, not model tool commands, shell snippets or arguments.
        value = context + ":" + declared_ticket
        label(LABEL, value)
        after = read()
        if (after.get(CONTEXT) != context or after.get(LABEL) != value
                or not context_valid(context, agent, now)):
            raise ValueError("Explicit assignment not confirmed")
    return context


def report_self(ticket, agent, context, *, environ=None, run=subprocess.run, target=self_target, now=None):
    """Report only against the exact context supplied by the current hook."""
    if not context_valid(context, agent, now) or (ticket is not None and not TICKET.fullmatch(ticket)):
        raise ValueError("Missing, expired or invalid prompt context or ticket")
    environ = os.environ if environ is None else environ
    read, label = own_core(agent, environ, run, target)
    before = read()
    if before.get(CONTEXT) != context:
        raise ValueError("Prompt context changed; no report written")
    value = context + ":" + ticket if ticket is not None else ""
    if before.get(LABEL, "") != value:
        label(LABEL, value)
    after = read()
    if (after.get(CONTEXT) != context or after.get(LABEL, "") != value
            or not context_valid(context, agent, now)):
        raise ValueError("Assignment not confirmed; no automatic retry")
    return context


def report(terminal, ticket, *, windows_core=False, expected_app=None, active_only=False, run=subprocess.run):
    if not ADDRESS.fullmatch(terminal) or (ticket is not None and not TICKET.fullmatch(ticket)):
        raise ValueError("Use your exact terminal address and one explicit issue ID or none")
    executable = "hc.exe" if windows_core else "hc"

    def read():
        result = run([executable, "get", "--json", terminal], capture_output=True, check=True, timeout=5)
        if len(result.stdout) > 1024 * 1024:
            raise ValueError("Unexpected Core record")
        record = json.loads(result.stdout.decode("utf-8-sig"))
        status = record.get("status") if isinstance(record, dict) else None
        if (not isinstance(status, dict) or not isinstance(status.get("app"), str)
                or not status["app"] or record.get("address") != terminal or record.get("state") != "live"
                or (expected_app is not None and status["app"] != expected_app)
                or (active_only and status.get("state") != "working")
                or type(record.get("turn")) is not int or not 0 <= record["turn"] <= 2**53 - 1
                or not isinstance(record.get("labels"), dict)):
            raise ValueError("No unique current native agent report for this terminal")
        return record, status["app"], record["turn"]

    before, app, turn = read()
    if CONTEXT in before["labels"]:
        raise ValueError("Use the current prompt context, not a legacy manual report")
    value = f"v1:{turn}:{ticket}" if ticket is not None else None
    if (LABEL in before["labels"] if value is None else before["labels"].get(LABEL) != value):
        run([executable, "label", terminal, f"{LABEL}={value if value is not None else ''}"], capture_output=True, check=True, timeout=5)
    after, after_app, after_turn = read()
    confirmed = LABEL not in after["labels"] if value is None else after["labels"].get(LABEL) == value
    if (after_app, after_turn) != (app, turn) or not confirmed:
        raise ValueError("Assignment not confirmed; re-evaluate the actual task before reporting again")
    return turn


def main():
    parser = argparse.ArgumentParser(description="Report an explicit current task for your own live Herdr terminal")
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--terminal", help="Exact own Core terminal address; no discovery or guessing")
    target.add_argument("--self", action="store_true", help="Use the opted-in own Core terminal and socket")
    parser.add_argument("--agent", choices=sorted(APPS), help="Required in self mode; must match the live native program")
    parser.add_argument("--context", help="Exact context supplied by the latest reporting hook")
    assignment = parser.add_mutually_exclusive_group(required=True)
    assignment.add_argument("--ticket", help="Explicit Linear ID or none")
    assignment.add_argument("--clear", action="store_true", help="Remove this terminal's current report when ambiguous")
    parser.add_argument("--windows-core", action="store_true", help="Use hc.exe instead of hc")
    args = parser.parse_args()
    if args.self and (not args.agent or not args.context or args.windows_core):
        parser.error("--self requires --agent, --context and a local Unix Core")
    if not args.self and (args.agent or args.clear or args.context):
        parser.error("--agent, --context and --clear require --self")
    try:
        if args.self:
            report_self(args.ticket, args.agent, args.context)
        else:
            report(args.terminal, args.ticket, windows_core=args.windows_core)
    except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError, UnicodeError, RecursionError):
        print("Report not confirmed. Check your own terminal and task; no automatic retry.", file=sys.stderr)
        return 1
    print("Task assignment report cleared." if args.clear else "Task assignment report confirmed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
