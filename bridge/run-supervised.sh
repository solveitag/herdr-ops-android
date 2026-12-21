#!/usr/bin/env bash
# Run as the existing Linux owner, never as root.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
if [[ "${EUID}" == 0 ]]; then
  echo "Run as the existing non-root WSL owner." >&2
  exit 1
fi
# Core event support needs the existing Windows hc.exe on PATH when WSL
# starts without the interactive shell's custom environment.
if ! command -v hc.exe >/dev/null 2>&1 && [[ -x /mnt/c/Windows/System32/WindowsPowerShell/v1.0/powershell.exe ]]; then
  hc_win=$(/mnt/c/Windows/System32/WindowsPowerShell/v1.0/powershell.exe -NoProfile -Command '(Get-Command hc.exe -CommandType Application -ErrorAction SilentlyContinue).Source' | tr -d '\r') || hc_win=''
  if [[ -n "$hc_win" ]] && hc_path=$(wslpath -u "$hc_win") && [[ -f "$hc_path" ]]; then
    export PATH="$(dirname -- "$hc_path"):$PATH"
  fi
fi
exec python3 bridge/supervise.py -- --trusted-device "$@"
