"""Opt-in single-device trust. Local CLI controls enrollment and revocation."""
import argparse
import base64
from contextlib import contextmanager
import fcntl
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import stat
import tempfile
import time

STATE = Path.home() / ".local/state/herdr-ops-mobile"
HEX = re.compile(r"[a-f0-9]{64}")
CODE = re.compile(r"[A-Za-z0-9_-]{32}")
CHALLENGE_SECONDS = 30
SESSION_SECONDS = 1800
MAX_CHALLENGES = 32
MAX_SESSIONS = 8


def valid(pattern, value):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def digest(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


def mac(key, purpose, client, server):
    message = f"herdr-mobile-v1:{purpose}:{client}:{server}".encode("ascii")
    return hmac.new(bytes.fromhex(key), message, "sha256").hexdigest()


def token_for(key, client, server):
    raw = bytes.fromhex(mac(key, "session", client, server))[:24]
    return base64.urlsafe_b64encode(raw).decode("ascii")


class Rejected(ValueError):
    pass


class TrustStore:
    def __init__(self, directory=STATE / "live"):
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True, mode=0o700)
        info = self.directory.lstat()
        if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise OSError("Trust directory must be private and owned by current user")
        self.path = self.directory / "trust.json"

    @contextmanager
    def locked(self):
        fd = os.open(self.directory / "lock", os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, "rb+") as lock:
            info = os.fstat(lock.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
                raise OSError("Invalid trust lock")
            fcntl.flock(lock, fcntl.LOCK_EX)
            yield

    def read(self):
        try:
            fd = os.open(self.path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except FileNotFoundError:
            return {}
        with os.fdopen(fd, "rb") as file:
            info = os.fstat(file.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077 or info.st_size > 4096:
                raise OSError("Invalid trust file")
            data = json.load(file)
        if not isinstance(data, dict) or (data.get("key") is not None and not valid(HEX, data["key"])):
            raise ValueError("Invalid trust record")
        return data

    def write(self, data):
        fd, name = tempfile.mkstemp(dir=self.directory)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as file:
                json.dump(data, file)
                file.flush()
                os.fsync(file.fileno())
            os.replace(name, self.path)
        finally:
            if os.path.exists(name):
                os.unlink(name)

    def new_code(self):
        code = secrets.token_urlsafe(24)
        with self.locked():
            data = self.read()
            data.update(code=digest(code), expires=time.time() + 600)
            self.write(data)
        return code

    def pending_code(self):
        with self.locked():
            data = self.read()
            code = data.get("code")
            return code if valid(HEX, code) and time.time() < data.get("expires", 0) else None

    def enroll(self, verifier, key):
        if not valid(HEX, verifier) or not valid(HEX, key):
            raise Rejected("Enrollment rejected")
        with self.locked():
            data = self.read()
            if not isinstance(data.get("code"), str) or not hmac.compare_digest(data["code"], verifier) or time.time() >= data.get("expires", 0):
                raise Rejected("Enrollment rejected")
            # The local owner requested enrollment; replace any previous phone.
            self.write({"key": key})

    def revoke(self):
        with self.locked():
            self.write({})

    def current(self):
        with self.locked():
            return self.read().get("key")


class Pairing:
    def __init__(self, store):
        self.store = store
        self.challenges = {}
        self.enrollments = {}
        self.sessions = {}

    def prune(self, key):
        now = time.monotonic()
        self.challenges = {k: v for k, v in self.challenges.items() if v[0] > now and v[1] == key}
        self.sessions = {k: v for k, v in self.sessions.items() if v[0] > now and v[1] == key}

    def enrollment_challenge(self, client):
        verifier = self.store.pending_code()
        if not valid(HEX, client) or verifier is None:
            raise Rejected("Enrollment unavailable")
        now = time.monotonic()
        self.enrollments = {k: v for k, v in self.enrollments.items() if v[0] > now and v[1] == verifier}
        if len(self.enrollments) >= MAX_CHALLENGES:
            self.enrollments.pop(next(iter(self.enrollments)))
        server = secrets.token_hex(32)
        self.enrollments[server] = (now + CHALLENGE_SECONDS, verifier, client)
        return {"server": server, "proof": mac(verifier, "enroll-host", client, server)}

    def enroll(self, client, server, proof):
        if not all(valid(HEX, x) for x in (client, server, proof)):
            raise Rejected("Enrollment rejected")
        challenge = self.enrollments.pop(server, None)
        if challenge is None or challenge[0] <= time.monotonic() or challenge[2] != client:
            raise Rejected("Enrollment rejected")
        verifier = challenge[1]
        if not hmac.compare_digest(mac(verifier, "enroll-device", client, server), proof):
            raise Rejected("Enrollment rejected")
        key = mac(verifier, "enrolled-key", client, server)
        self.store.enroll(verifier, key)
        self.enrollments.clear()
        self.prune(key)
        return {"proof": mac(verifier, "enrolled", client, server)}

    def challenge(self, client):
        key = self.store.current()
        if not valid(HEX, client) or key is None:
            raise Rejected("Trusted device required")
        self.prune(key)
        if len(self.challenges) >= MAX_CHALLENGES:
            self.challenges.pop(next(iter(self.challenges)))
        server = secrets.token_hex(32)
        self.challenges[server] = (time.monotonic() + CHALLENGE_SECONDS, key, client)
        return {"server": server, "proof": mac(key, "host", client, server)}

    def authenticate(self, client, server, proof):
        if not all(valid(HEX, x) for x in (client, server, proof)):
            raise Rejected("Authentication rejected")
        key = self.store.current()
        self.prune(key)
        challenge = self.challenges.pop(server, None)
        if key is None or challenge is None or challenge[2] != client or not hmac.compare_digest(mac(key, "device", client, server), proof):
            raise Rejected("Authentication rejected")
        token = token_for(key, client, server)
        if len(self.sessions) >= MAX_SESSIONS:
            self.sessions.pop(next(iter(self.sessions)))
        self.sessions[token] = (time.monotonic() + SESSION_SECONDS, key)
        return {"proof": mac(key, "accepted", client, server)}

    def authorized(self, token):
        key = self.store.current()
        self.prune(key)
        # Tokens are random, never logged. Revocation also invalidates live sessions.
        return key is not None and any(hmac.compare_digest(token, candidate) for candidate in self.sessions)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("enroll", "revoke", "status"))
    parser.add_argument("--demo", action="store_true", help="Use separate fictional demo trust record")
    args = parser.parse_args()
    store = TrustStore(STATE / ("demo" if args.demo else "live"))
    if args.action == "enroll":
        # A new local code expires after ten minutes and can only be used once.
        print("One-time enrollment code (enter only in Engineering Ops): " + store.new_code())
    elif args.action == "revoke":
        store.revoke()
        print("Device trust and outstanding enrollment revoked.")
    else:
        print("Trusted phone enrolled." if store.current() else "No trusted phone enrolled.")


if __name__ == "__main__":
    main()
