#!/usr/bin/env python3
"""Generate a new reviewed hook config, never edit an existing config."""
import argparse
import copy
import json
import os
from pathlib import Path
import shlex
import sys

from assignment_hook import EVENTS
from report_assignment import APPS

MAX_CONFIG = 1024 * 1024


def merged_config(existing, agent, *, executable, hook):
    if agent not in APPS or not isinstance(existing, dict):
        raise ValueError("Expected an agent and a JSON config object")
    result = copy.deepcopy(existing)
    hooks = result.setdefault("hooks", {})
    if not isinstance(hooks, dict):
        raise ValueError("Expected JSON hook event mapping; do not convert other formats")
    command = shlex.join([executable, hook, "--agent", agent])
    handler = {"type": "command", "command": command, "timeout": 12}
    group = {"hooks": [handler]}
    for event in EVENTS:
        groups = hooks.setdefault(event, [])
        if not isinstance(groups, list):
            raise ValueError("Unexpected existing hook event shape")
        matches = []
        for entry in groups:
            if not isinstance(entry, dict) or not isinstance(entry.get("hooks"), list):
                raise ValueError("Unexpected existing hook group shape")
            for old in entry["hooks"]:
                if not isinstance(old, dict):
                    raise ValueError("Unexpected existing hook handler shape")
                if old.get("command") == command:
                    matches.append(entry)
        if matches:
            if matches != [group]:
                raise ValueError("Existing reporting hook differs; review manually")
        else:
            groups.append(copy.deepcopy(group))
    return result


def write_candidate(output, existing, agent, *, executable, hook):
    result = merged_config(existing, agent, executable=executable, hook=hook)
    # Never overwrite even an identical file, a symlink, or a live settings file.
    data = json.dumps(result, indent=2, ensure_ascii=False, allow_nan=False) + "\n"
    with Path(output).open("x", encoding="utf-8", newline="\n") as handle:
        handle.write(data)


def load_config(path):
    def unique(pairs):
        out = {}
        for key, value in pairs:
            if key in out:
                raise ValueError("Duplicate key in existing config")
            out[key] = value
        return out
    with Path(path).open("rb") as handle:
        raw = handle.read(MAX_CONFIG + 1)
    if len(raw) > MAX_CONFIG:
        raise ValueError("Existing config too large; review manually")
    return json.loads(raw.decode("utf-8-sig"), object_pairs_hook=unique)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--agent", required=True, choices=sorted(APPS))
    parser.add_argument("--input", help="Optional existing JSON config to preserve, read only")
    parser.add_argument("--output", required=True, help="New candidate JSON path; must not exist")
    args = parser.parse_args()
    try:
        if os.name != "posix":
            raise ValueError("Generate in the actual WSL/Linux environment")
        existing = load_config(args.input) if args.input else {}
        hook = str(Path(__file__).resolve().with_name("assignment_hook.py"))
        write_candidate(args.output, existing, args.agent, executable=sys.executable, hook=hook)
    except (OSError, ValueError, TypeError, RecursionError):
        print("No config installed. Review input and use a new output file.", file=sys.stderr)
        return 1
    print("New reporting hook config created. Review it before use in a fresh session.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
