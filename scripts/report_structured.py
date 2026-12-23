#!/usr/bin/env python3
"""Opt-in reporter for one current ticket in the agent's own Core terminal."""
import argparse
import json
import os
import subprocess
import sys

from report_assignment import APPS, own_core, self_target
from structured_reports import KINDS, PREFIX, MAX_LABEL, current_assignment, encode

OPT_IN = "ENG_OPS_STRUCTURED_REPORTING"

def report(kind, data, agent, context, *, environ=None, run=subprocess.run, target=self_target, now=None):
    env = os.environ if environ is None else environ
    if env.get(OPT_IN) != "1" or kind not in KINDS:
        raise ValueError("Structured reporting is not enabled")
    read, label = own_core(agent, env, run, target)
    labels = read()
    assignment = current_assignment(labels, agent, now)
    if not assignment or labels.get("engineering-ops.assignment-context") != context:
        raise ValueError("Current assignment not confirmed")
    value = "" if data is None else encode(kind, assignment, data)
    key = PREFIX + kind
    if labels.get(key, "") != value:
        label(key, value)
    after = read()
    if current_assignment(after, agent, now) != assignment or after.get(key, "") != value:
        raise ValueError("Report not confirmed")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--agent", choices=sorted(APPS), required=True)
    parser.add_argument("--context", required=True)
    parser.add_argument("--kind", choices=KINDS, required=True)
    parser.add_argument("--clear", action="store_true", help="Withdraw this report for the current assignment")
    args = parser.parse_args()
    try:
        raw = b"" if args.clear else sys.stdin.buffer.read(MAX_LABEL + 1)
        if len(raw) > MAX_LABEL:
            raise ValueError("Report too large")
        data = None if args.clear else json.loads(raw)
        if not args.clear and not isinstance(data, dict):
            raise ValueError("Expected a JSON object")
        report(args.kind, data, args.agent, args.context)
    except (OSError, ValueError, TypeError, KeyError, subprocess.SubprocessError, UnicodeError, RecursionError):
        print("Structured report not confirmed. No automatic retry.", file=sys.stderr)
        return 1
    print("Structured report withdrawn." if args.clear else "Structured report confirmed.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
