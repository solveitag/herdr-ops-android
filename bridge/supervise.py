"""Owner-started bridge supervisor. Stop it to stop relaunching the child."""
import argparse
import contextlib
import fcntl
import os
import socket
import stat
import signal
import subprocess
import sys
import time
from pathlib import Path

class StartupConflict(Exception):
    pass


@contextlib.contextmanager
def owner_lock(demo):
    """One supervisor per non-root Linux user and trust scope.

    Different live ports still share one device-trust store. Do not adopt,
    replace, or signal another supervisor. Runtime files contain no secrets.
    """
    if os.getuid() == 0 or os.getuid() != os.geteuid():
        raise StartupConflict("Use the existing non-root Linux owner.")
    parent = Path("/tmp")
    st = parent.lstat()
    if not stat.S_ISDIR(st.st_mode) or st.st_uid != 0 or not st.st_mode & stat.S_ISVTX:
        raise StartupConflict("Supervisor runtime directory is not trusted.")
    directory = parent / ("herdr-ops-mobile-supervisor-v1-" + str(os.getuid()))
    directory.mkdir(mode=0o700, exist_ok=True)
    st = directory.lstat()
    if not stat.S_ISDIR(st.st_mode) or st.st_uid != os.getuid() or stat.S_IMODE(st.st_mode) != 0o700:
        raise StartupConflict("Supervisor runtime directory ownership or permissions are unsafe.")
    with scope_lock(directory, demo):
        yield


@contextlib.contextmanager
def scope_lock(directory, demo):
    path = directory / ("demo.lock" if demo else "live.lock")
    fd = os.open(path, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600)
    try:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode) or st.st_uid != os.getuid() or stat.S_IMODE(st.st_mode) != 0o600:
            raise StartupConflict("Supervisor lock ownership or permissions are unsafe.")
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise StartupConflict("Another trusted bridge supervisor already owns this scope. Leave it running.") from None
        yield
    finally:
        os.close(fd)


def other_bridge_present(demo):
    """Conservative check for older reviewed supervisors/direct servers.

    Same-user executable arguments only; no reporting of PIDs or arguments.
    The scope lock protects current supervisors; binding also protects a port.
    """
    for entry in Path("/proc").iterdir():
        if not entry.name.isdecimal() or int(entry.name) == os.getpid():
            continue
        try:
            if entry.stat().st_uid != os.getuid():
                continue
            args = (entry / "cmdline").read_bytes().split(b"\0")
            if (b"--demo" in args) != demo:
                continue
            if any(arg.endswith((b"/bridge/supervise.py", b"/bridge/server.py"))
                   or arg in (b"bridge/supervise.py", b"bridge/server.py") for arg in args):
                return True
            if any(arg in (b"supervise.py", b"server.py") for arg in args) and (entry / "cwd").resolve().name == "bridge":
                return True
        except (FileNotFoundError, ProcessLookupError, PermissionError):
            continue
    return False


def listener_present(port):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as conn:
        conn.settimeout(1)
        return conn.connect_ex(("127.0.0.1", port)) == 0


def startup_options(flags):
    # Validate the exact existing server flags before any child is launched.
    parser = argparse.ArgumentParser(add_help=False, allow_abbrev=False)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--demo", action="store_true")
    group.add_argument("--home", type=Path)
    parser.add_argument("--port", type=int, default=18765)
    for opt in ("trusted-device", "windows-core", "enable-approvals", "enable-terminal-view",
                "enable-activity-events", "recover-stale-approval-socket"):
        parser.add_argument("--" + opt, action="store_true")
    args = parser.parse_args(flags)
    if not args.trusted_device or not 1024 <= args.port <= 65535:
        parser.error("Use trusted-device mode and a valid loopback port.")
    if not args.demo and (not args.home.is_absolute() or not args.home.is_dir()):
        parser.error("Choose the existing absolute Herdr app home.")
    if args.demo and (args.enable_approvals or args.enable_terminal_view or args.enable_activity_events):
        parser.error("Demo startup does not enable live actions.")
    if args.recover_stale_approval_socket and not args.enable_approvals:
        parser.error("Stale socket recovery requires approval mode.")
    return args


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
    options = startup_options(flags)
    try:
        with owner_lock(options.demo):
            return supervise(flags, options.port, options.demo)
    except StartupConflict as exc:
        print(str(exc), flush=True)
        return 1
    except OSError:
        print("Cannot safely acquire supervisor runtime lock or inspect the existing loopback listener.", flush=True)
        return 1


def supervise(flags, port, demo=False):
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
        if other_bridge_present(demo) or listener_present(port):
            print("Existing same-user bridge or loopback listener observed. Leave it running; no bridge was started.", flush=True)
            return 1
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
