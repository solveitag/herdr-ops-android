import copy
import unittest
import test_bridge
import server

KEY = "fictional-terminal-session"
ROW = {"address": "local/t7", "state": "live", "agent": "codex",
       "status": "working", "turn": 2, "where": "Example"}
SCREEN = {"text": "Fictional output\nTests passed", "complete": True, "how": "screen",
          "private": "must not copy extra fields"}


class TerminalViewTests(unittest.TestCase):
    def test_command_is_screen_only(self):
        self.assertEqual(server.core_command(False, "local/t7", screen=True),
                         ["hc", "read", "--json", "local/t7", "--lines", "0"])
        self.assertIn("hc.exe read --json local/t7 --lines 0;", server.core_command(True, "local/t7", screen=True)[-1])
        for address in (None, "--help", "local/t7;whoami", "local/t7/extra"):
            with self.assertRaises(ValueError):
                server.core_command(True, address, screen=True)

    def test_capability_is_opt_in_and_bound_to_turn_and_session(self):
        self.assertNotIn("terminalRef", server.agents([ROW], set())[0])
        ref = server.agents([ROW], set(), KEY)[0]["terminalRef"]
        self.assertEqual(len(ref), 64)
        self.assertNotEqual(ref, server.agents([ROW], set(), "other")[0]["terminalRef"])
        self.assertNotEqual(ref, server.agents([dict(ROW, turn=3)], set(), KEY)[0]["terminalRef"])
        self.assertNotIn("terminalRef", server.agents([dict(ROW, turn=None)], set(), KEY)[0])
        self.assertNotIn("terminalRef", server.agents([dict(ROW, address="other;bad")], set(), KEY)[0])

    def test_workspace_grouping_uses_machine_and_native_id_not_role(self):
        labels = {"herdr.space": "spaa", "herdr.tab": "tb11", "where": "Atlas / Lead"}
        a = dict(ROW, labels=labels)
        b = dict(ROW, address="local/t8", labels=dict(labels, **{"herdr.tab": "tb22", "where": "Atlas / QA"}))
        c = dict(b, address="other/t8")
        rows = server.agents([a, b, c], set(), workspace_key=KEY)
        self.assertEqual(rows[0]["workspaceId"], rows[1]["workspaceId"])
        self.assertNotEqual(rows[0]["workspaceId"], rows[2]["workspaceId"])
        self.assertEqual(rows[0]["workspaceName"], "Atlas")
        self.assertNotIn("spaa", str(rows))
        self.assertNotIn("workspaceId", server.agents([dict(a, _detailsUnavailable=True)], set(), workspace_key=KEY)[0])
        self.assertNotIn("workspaceId", server.agents([a], set())[0])

    def test_read_only_selected_current_screen(self):
        ref = server.terminal_ref(KEY, server.terminal_subject(ROW))
        calls = []
        def read(address):
            calls.append(address)
            return SCREEN
        result = server.terminal_screen(KEY, ref, lambda: [ROW], read)
        self.assertEqual(calls, ["local/t7"])
        self.assertEqual(result, {"version": 1, "ref": ref, "text": SCREEN["text"],
                                  "complete": True, "truncated": False})

    def test_rejects_unknown_changed_finished_and_duplicate_roster(self):
        ref = server.terminal_ref(KEY, server.terminal_subject(ROW))
        for roster in ([], [dict(ROW, turn=3)], [dict(ROW, state="finished")],
                       [ROW, dict(ROW, turn=3)], [dict(ROW, agent="shell")]):
            with self.subTest(roster=roster), self.assertRaises(ValueError):
                server.terminal_screen(KEY, ref, lambda: roster,
                    lambda _: self.fail("must not read unverified agent"))
        reads = iter([[ROW], [dict(ROW, turn=3)]])
        with self.assertRaises(ValueError):
            server.terminal_screen(KEY, ref, lambda: next(reads), lambda _: SCREEN)

    def test_bounded_plain_text_screen_only(self):
        ref = server.terminal_ref(KEY, server.terminal_subject(ROW))
        data = dict(SCREEN, text="x" * 17000 + "\x1b\x00\u202e\r\nOK")
        result = server.terminal_screen(KEY, ref, lambda: [ROW], lambda _: data)
        self.assertEqual(len(result["text"]), server.MAX_SCREEN_CHARS)
        self.assertTrue(result["truncated"])
        self.assertFalse(result["complete"])
        self.assertTrue(result["text"].endswith("\nOK"))
        self.assertNotIn("\x1b", result["text"])
        self.assertNotIn("\u202e", result["text"])
        with self.assertRaises(ValueError):
            server.terminal_screen(KEY, ref, lambda: [ROW], lambda _: dict(data, how="stitched"))


class TerminalHttpTests(unittest.TestCase):
    setUp = test_bridge.HttpTests.setUp
    request = test_bridge.HttpTests.request
    def test_terminal_endpoint(self):
        ref = server.terminal_ref(KEY, server.terminal_subject(ROW))
        path = "/v1/terminal/" + ref
        self.assertEqual(self.request(token=self.token, path=path)[0], 404)
        self.assertEqual(self.request(token=self.token, path=path + "?x=1")[0], 404)
        self.assertEqual(self.request(token=self.token, path="/v1/terminal/local/t7")[0], 404)
        self.server.terminal_reader = lambda requested: server.terminal_screen(
            KEY, requested, lambda: [ROW], lambda _: SCREEN)
        self.assertEqual(self.request(path=path)[0], 401)
        self.assertEqual(self.request(path=path, token=self.token, headers={"Origin": "https://example.com"})[0], 403)
        code, policy, raw = self.request(path=path, token=self.token)
        self.assertEqual((code, policy), (200, "no-store"))
        self.assertIn(b"Fictional output", raw)
        self.assertNotIn(b"must not copy", raw)
        self.assertEqual(self.request(path="/v1/terminal/" + "0"*64, token=self.token)[0], 503)
        for method in ("POST", "PUT", "PATCH", "DELETE"):
            self.assertEqual(self.request(method=method, path=path, token=self.token)[0], 405)
        self.assertEqual(self.request(path=path + "/control", token=self.token)[0], 404)
        self.assertEqual(self.request(method="POST", path=path + "/input", token=self.token)[0], 405)
        self.assertNotIn(b"Fictional output", self.request(path="/v1/snapshot", token=self.token)[2])
        self.assertNotIn(b"Fictional output", self.request(path="/v1/alerts", token=self.token)[2])
