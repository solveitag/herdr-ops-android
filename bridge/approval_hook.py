"""Configure as an interactive Bash PermissionRequest hook, never PreToolUse."""
import argparse
import json
import sys
from approvals import MAX_INPUT, SOCKET, hook_output, request_decision


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--app", choices=["Codex", "Claude Code"], required=True)
    parser.add_argument("--name", help="Optional owner-chosen agent name")
    args = parser.parse_args()
    try:
        raw = sys.stdin.buffer.read(MAX_INPUT + 1)
        event = json.loads(raw) if len(raw) <= MAX_INPUT else None
        decision = request_decision(SOCKET, args.app, args.name or args.app, event)
    except (ValueError, OSError, RecursionError):
        decision = None
    # No decision preserves the ordinary desktop prompt. Never grant persistent permissions.
    print(json.dumps(hook_output(decision)))


if __name__ == "__main__":
    main()
