import http.client
import json
import os
from pathlib import Path
import socket
import tempfile
import threading
import unittest
from unittest.mock import patch
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
from pairing import Pairing, TrustStore, Rejected, digest, mac, token_for
from server import Bridge, demo_snapshot
from approvals import Approvals, HookServer

CLIENT = "1" * 64

class PairingTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = TrustStore(Path(self.tmp.name) / "trust")
        self.pairing = Pairing(self.store)

    def enroll(self):
        code = self.store.new_code()
        verifier = digest(code)
        challenge = self.pairing.enrollment_challenge(CLIENT)
        server = challenge["server"]
        self.assertEqual(challenge["proof"], mac(verifier, "enroll-host", CLIENT, server))
        self.pairing.enroll(CLIENT, server, mac(verifier, "enroll-device", CLIENT, server))
        return mac(verifier, "enrolled-key", CLIENT, server)

    def session(self, key):
        challenge = self.pairing.challenge(CLIENT)
        server = challenge["server"]
        self.assertEqual(challenge["proof"], mac(key, "host", CLIENT, server))
        proof = mac(key, "device", CLIENT, server)
        result = self.pairing.authenticate(CLIENT, server, proof)
        self.assertEqual(result["proof"], mac(key, "accepted", CLIENT, server))
        with self.assertRaises(Rejected):
            self.pairing.authenticate(CLIENT, server, proof)
        return token_for(key, CLIENT, server)

    def test_restart_and_revoke(self):
        key = self.enroll()
        token = self.session(key)
        self.assertTrue(self.pairing.authorized(token))
        self.assertEqual(self.store.path.stat().st_mode & 0o777, 0o600)
        self.pairing = Pairing(TrustStore(self.store.directory))
        self.assertFalse(self.pairing.authorized(token))
        current = self.session(key)
        self.assertTrue(self.pairing.authorized(current))
        self.store.revoke()
        self.assertFalse(self.pairing.authorized(current))
        with self.assertRaises(Rejected):
            self.pairing.challenge(CLIENT)

    def test_enrollment_expiry_reuse_and_wrong_proof(self):
        with self.assertRaises(Rejected):
            self.pairing.enrollment_challenge(CLIENT)
        code = self.store.new_code()
        c = self.pairing.enrollment_challenge(CLIENT)
        with self.assertRaises(Rejected):
            self.pairing.enroll(CLIENT, c["server"], "0" * 64)
        c = self.pairing.enrollment_challenge(CLIENT)
        proof = mac(digest(code), "enroll-device", CLIENT, c["server"])
        with patch("pairing.time.time", return_value=10**12):
            with self.assertRaises(Rejected):
                self.pairing.enroll(CLIENT, c["server"], proof)
        self.enroll()
        with self.assertRaises(Rejected):
            self.pairing.enrollment_challenge(CLIENT)

    def test_replacement_and_ttl(self):
        key = self.enroll()
        token = self.session(key)
        with patch("pairing.time.monotonic", return_value=10**12):
            self.assertFalse(self.pairing.authorized(token))
        token = self.session(key)
        key2 = self.enroll()
        self.assertFalse(self.pairing.authorized(token))
        self.assertTrue(self.pairing.authorized(self.session(key2)))

    def test_challenge_bound_and_bounded(self):
        key = self.enroll()
        c = self.pairing.challenge(CLIENT)
        with self.assertRaises(Rejected):
            self.pairing.authenticate("2" * 64, c["server"], mac(key, "device", CLIENT, c["server"]))
        for _ in range(100):
            self.pairing.challenge(CLIENT)
        self.assertLessEqual(len(self.pairing.challenges), 32)

    def test_http_loopback_auth_and_legacy_disabled(self):
        key = self.enroll()
        token = self.session(key)
        bridge = Bridge(0, "legacy-token", demo_snapshot, pairing=self.pairing)
        thread = threading.Thread(target=bridge.serve_forever, daemon=True)
        thread.start()
        def call(path, key=None, body=None, headers=None):
            conn = http.client.HTTPConnection("127.0.0.1", bridge.server_port, timeout=3)
            h = headers or {}
            if key: h["Authorization"] = "Bearer " + key
            if body is not None: h["Content-Type"] = "application/json"
            conn.request("GET" if body is None else "POST", path, body=None if body is None else json.dumps(body), headers=h)
            response = conn.getresponse()
            data = json.loads(response.read())
            conn.close()
            return response.status, data
        try:
            self.assertEqual(call("/v1/snapshot", "legacy-token")[0], 401)
            self.assertEqual(call("/v1/snapshot", token)[0], 200)
            self.assertEqual(call("/v1/pair/challenge", body={"client": CLIENT}, headers={"Origin":"https://example.com"})[0], 403)
            self.assertEqual(call("/v1/approvals/respond", token, {"id":"a"*32, "decision":"allow"})[0], 405)
            self.assertEqual(call("/v1/pair/challenge", body={"client": CLIENT})[0], 200)
            self.store.revoke()
            self.assertEqual(call("/v1/snapshot", token)[0], 401)
        finally:
            bridge.shutdown(); bridge.server_close(); thread.join()

    def test_full_http_enrollment_on_separate_connections(self):
        bridge = Bridge(0, "unused", demo_snapshot, pairing=self.pairing)
        thread = threading.Thread(target=bridge.serve_forever, daemon=True)
        thread.start()
        def post(route, body, status=200):
            conn = http.client.HTTPConnection("127.0.0.1", bridge.server_port, timeout=3)
            try:
                conn.request("POST", "/v1/pair/" + route, json.dumps(body),
                             {"Content-Type": "application/json", "Connection": "close"})
                response = conn.getresponse()
                self.assertEqual(response.status, status)
                self.assertEqual(response.version, 10)
                return json.loads(response.read())
            finally:
                conn.close()
        try:
            verifier = digest(self.store.new_code())
            c = post("enroll-challenge", {"client": CLIENT})
            server = c["server"]
            self.assertEqual(c["proof"], mac(verifier, "enroll-host", CLIENT, server))
            r = post("enroll", {"client": CLIENT, "server": server,
                                "proof": mac(verifier, "enroll-device", CLIENT, server)})
            self.assertEqual(r["proof"], mac(verifier, "enrolled", CLIENT, server))
            key = mac(verifier, "enrolled-key", CLIENT, server)
            self.assertEqual(self.store.current(), key)
            post("enroll-challenge", {"client": "2" * 64}, status=401)
            c = post("challenge", {"client": "3" * 64})
            server = c["server"]
            self.assertEqual(c["proof"], mac(key, "host", "3" * 64, server))
            r = post("session", {"client": "3" * 64, "server": server,
                                 "proof": mac(key, "device", "3" * 64, server)})
            self.assertEqual(r["proof"], mac(key, "accepted", "3" * 64, server))
            self.assertTrue(self.pairing.authorized(token_for(key, "3" * 64, server)))
        finally:
            bridge.shutdown(); bridge.server_close(); thread.join()

    def test_stale_socket_recovery_never_takes_live_socket(self):
        directory = Path(self.tmp.name) / "hook"
        directory.mkdir(mode=0o700)
        path = directory / "hook.sock"
        try:
            probe = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        except PermissionError:
            self.skipTest("Local runner does not permit Unix sockets; exercise in CI")
        with probe as sock:
            sock.bind(str(path))
            os.chmod(path, 0o600)
            sock.listen()
            with self.assertRaises(OSError):
                HookServer(path, Approvals(), recover_stale=True)
        with HookServer(path, Approvals(), recover_stale=True):
            self.assertTrue(path.exists())
            with self.assertRaises(OSError):
                HookServer(path, Approvals(), recover_stale=True)
        self.assertFalse(path.exists())

if __name__ == "__main__":
    unittest.main()
