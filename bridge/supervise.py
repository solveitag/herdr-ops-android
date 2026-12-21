"""Owner-started bridge supervisor. Stop it to stop relaunching the child."""
import argparse
import signal
import subprocess
import sys
import time
from pathlib import Path

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("flags", nargs=argparse.REMAINDER,
                        help="After --, pass the existing server flags, including --trusted-device")
    args = parser.parse_args()
    flags = args.flags[1:] if args.flags[:1] == ["--"] else args.flags
    if "--trusted-device" not in flags:
        parser.error("Supervisor requires trusted-device mode (no session keys in logs)")
    if "--enable-approvals" in flags and "--recover-stale-approval-socket" not in flags:
        flags += ["--recover-stale-approval-socket"]
    child = None
    stopping = False
    def stop(*_):
        nonlocal stopping
        stopping = True
        if child is not None and child.poll() is None:
            child.terminate()
    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)
    delay = 2
    while not stopping:
        started = time.monotonic()
        try:
            child = subprocess.Popen([sys.executable, str(Path(__file__).with_name("server.py")), *flags],
                                     start_new_session=True)
            while child.poll() is None and not stopping:
                time.sleep(0.3)
            if stopping:
                if child.poll() is None:
                    child.terminate()
                try:
                    child.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait()
                break
        except OSError:
            print("Bridge process could not start.", flush=True)
        if not stopping:
            if time.monotonic() - started > 60:
                delay = 2
            print(f"Bridge stopped. Retrying in {delay} seconds.", flush=True)
            deadline = time.monotonic() + delay
            while not stopping and time.monotonic() < deadline:
                time.sleep(0.2)
            delay = min(30, delay * 2)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
