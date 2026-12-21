import http.client
import json
import os
import socketserver
from pathlib import Path
import socket
import sys
import tempfile
import threading
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
from approvals import Approvals, HookHandler, HookServer, encode, exchange, hook_output, request_decision, review_request
from server import Bridge
from alert_feed import fingerprint


def event(command="printf fictional"):
    return {"hook_event_name": "PermissionRequest", "permission_mode": "default", "tool_name": "Bash",
            "cwd": "/fictional/project", "session_id": "example-session", "tool_input": {"command": command, "description": "Test only"},
            "transcript_path": "/fictional/private-transcript", "permission_suggestions": [{"type": "addRules"}]}


class ApprovalTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "private" / "approval.sock"
        self.approvals = Approvals()
        self.unix = True
        try:
            self.hooks = HookServer(self.path, self.approvals)
        except PermissionError:
            # Restricted development sandboxes may prohibit AF_UNIX. CI must test it.
            if os.getenv("CI"):
                raise
            self.unix = False
            self.hooks = socketserver.ThreadingTCPServer(("127.0.0.1", 0), HookHandler)
            self.hooks.daemon_threads = True
            self.hooks.approvals = self.approvals
            worker = threading.Thread(target=self.hooks.serve_forever, daemon=True)
            worker.start()
            self.addCleanup(self.hooks.server_close)
            self.addCleanup(self.hooks.shutdown)
            self.addCleanup(self.approvals.close)
        else:
            self.hooks.__enter__()
            self.addCleanup(self.hooks.__exit__, None, None, None)
        self.token = "a" * 32
        self.http = Bridge(0, self.token, lambda: {"demo": False, "core": "Unavailable", "github": "Not configured", "agents": [], "prs": []}, self.approvals)
        self.httpthread = threading.Thread(target=self.http.serve_forever, daemon=True)
        self.httpthread.start()
        self.addCleanup(self.http.server_close)
        self.addCleanup(self.http.shutdown)

    def wait_for(self, count):
        for _ in range(100):
            rows = self.approvals.list()
            if len(rows) == count:
                return rows
            time.sleep(.01)
        self.fail("Unexpected pending requests")

    def start(self, app="Codex", payload=None):
        result = []
        def run():
            if self.unix:
                result.append(request_decision(self.path, app, app, payload or event()))
            else:
                with socket.socket() as conn:
                    try:
                        result.append(exchange(conn, self.hooks.server_address,
                            encode({"app": app, "name": app, "event": payload or event()}) + b"\n"))
                    except (OSError, ValueError):
                        result.append(None)
        thread = threading.Thread(target=run, daemon=True)
        thread.start()
        return thread, result

    def post(self, payload, token=True, headers=None):
        h = {"Content-Type": "application/json"}
        if token:
            h["Authorization"] = "Bearer " + self.token
        h.update(headers or {})
        conn = http.client.HTTPConnection("127.0.0.1", self.http.server_port, timeout=2)
        try:
            conn.request("POST", "/v1/approvals/respond", json.dumps(payload), h)
            res = conn.getresponse()
            status = res.status
            res.read()
            return status
        finally:
            conn.close()

    def test_exact_request_and_one_time_response(self):
        t1, r1 = self.start()
        a = self.wait_for(1)[0]
        t2, r2 = self.start("Claude Code", event("printf second"))
        b = next(p for p in self.wait_for(2) if p["id"] != a["id"])
        self.assertIn("printf fictional", a["details"])
        self.assertNotIn("private-transcript", json.dumps(a))
        self.assertNotIn("permission_suggestions", json.dumps(a))
        self.assertEqual(self.post({"id": b["id"], "decision": "deny"}), 200)
        t2.join(2)
        self.assertEqual(r2, ["deny"])
        self.assertEqual(r1, [])
        self.assertEqual(self.post({"id": a["id"], "decision": "allow"}), 200)
        t1.join(2)
        self.assertEqual(r1, ["allow"])
        self.assertEqual(self.post({"id": a["id"], "decision": "allow"}), 409)

    def test_auth_and_no_arbitrary_decisions(self):
        t, result = self.start()
        p = self.wait_for(1)[0]
        body = {"id": p["id"], "decision": "allow"}
        self.assertEqual(self.post(body, token=False), 401)
        self.assertEqual(self.post(body, headers={"Origin": "https://example.com"}), 403)
        self.assertEqual(self.post(dict(body, decision="always")), 400)
        self.assertEqual(self.post(dict(body, command="echo other")), 400)
        self.assertEqual(self.post({"id": "q" * 32, "decision": "allow"}), 409)
        self.assertEqual(result, [])
        self.assertEqual(self.post(dict(body, decision="deny")), 200)
        t.join(2)
        self.assertEqual(result, ["deny"])

    def test_waits_past_previous_cutoff_and_survives_phone_reconnect(self):
        t, result = self.start()
        p = self.wait_for(1)[0]
        # CI exercises the real previous 60-second cutoff; local iteration
        # checks the same request/response path without delaying every run.
        time.sleep(65 if os.getenv("CI") else 0.25)
        self.assertTrue(t.is_alive())
        self.assertEqual(result, [])
        # Independent HTTP connections emulate reconnecting the phone.
        for _ in range(2):
            conn = http.client.HTTPConnection("127.0.0.1", self.http.server_port, timeout=2)
            try:
                conn.request("GET", "/v1/snapshot", headers={"Authorization": "Bearer " + self.token})
                res = conn.getresponse()
                self.assertEqual(res.status, 200)
                rows = json.loads(res.read())["approvals"]
                self.assertEqual(rows, [dict(p, attentionRefs=[fingerprint(self.token, "approvals", "command_approval", p["id"])])])
            finally:
                conn.close()
        self.assertTrue(p["pending"])
        self.assertEqual(self.post({"id": p["id"], "decision": "allow"}), 200)
        t.join(2)
        self.assertEqual(result, ["allow"])
        self.assertEqual(self.post({"id": p["id"], "decision": "allow"}), 409)

    def test_background_alerts_never_reveal_request_payload_or_action_id(self):
        t, result = self.start()
        pending = self.wait_for(1)[0]
        def feed():
            conn = http.client.HTTPConnection("127.0.0.1", self.http.server_port, timeout=2)
            try:
                conn.request("GET", "/v1/alerts", headers={"Authorization": "Bearer " + self.token})
                response = conn.getresponse()
                self.assertEqual(response.status, 200)
                return json.loads(response.read())
            finally:
                conn.close()
        first = feed()
        self.assertEqual(first, feed())
        self.assertEqual(len(first["events"]), 1)
        alert = first["events"][0]
        self.assertEqual(alert["kind"], "command_approval")
        for private in (pending["id"], "printf fictional", "example-session", "/fictional"):
            self.assertNotIn(private, json.dumps(first))
        self.assertEqual(self.post({"id": alert["id"], "decision": "allow"}), 400)
        self.assertEqual(result, [])
        self.assertEqual(self.post({"id": pending["id"], "decision": "deny"}), 200)
        t.join(2)
        self.assertEqual(result, ["deny"])
        self.assertEqual(feed()["events"], [])

    def test_bridge_close_releases_waiting_hook_without_decision(self):
        t, result = self.start()
        p = self.wait_for(1)[0]
        self.approvals.close()
        t.join(2)
        self.assertEqual(result, [None])
        self.assertEqual(self.approvals.list(), [])
        self.assertEqual(self.post({"id": p["id"], "decision": "allow"}), 409)

    def test_disconnected_request_cannot_be_approved(self):
        conn = socket.socket(socket.AF_UNIX if self.unix else socket.AF_INET, socket.SOCK_STREAM)
        conn.connect(str(self.path) if self.unix else self.hooks.server_address)
        conn.sendall(encode({"app": "Codex", "name": "Test", "event": event()}) + b"\n")
        p = self.wait_for(1)[0]
        conn.close()
        self.assertEqual(self.post({"id": p["id"], "decision": "allow"}), 409)


class ContractTests(unittest.TestCase):
    def test_only_actual_default_mode_bash_permissions(self):
        for change in ({"permission_mode": "dontAsk"}, {"permission_mode": "auto"}, {"tool_name": "Write"},
                       {"hook_event_name": "PreToolUse"}, {"tool_input": {"command": " "}},
                       {"tool_input": {"command": "x" * 17000}}):
            with self.assertRaises(ValueError):
                review_request("Codex", "Test", dict(event(), **change))

    def test_only_once_and_no_mutation(self):
        for decision in ("allow", "deny"):
            output = hook_output(decision)["hookSpecificOutput"]
            self.assertEqual(output["hookEventName"], "PermissionRequest")
            self.assertEqual(output["decision"]["behavior"], decision)
            self.assertNotIn("updatedPermissions", output["decision"])
            self.assertNotIn("updatedInput", output["decision"])
        self.assertEqual(hook_output(None), {})

    def test_missing_relay_returns_no_decision(self):
        with tempfile.TemporaryDirectory() as temp:
            self.assertIsNone(request_decision(Path(temp) / "missing.sock", "Codex", "Test", event()))


if __name__ == "__main__":
    unittest.main()
