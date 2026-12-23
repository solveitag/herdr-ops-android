import copy
import datetime as dt
import http.client
import json
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch

import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import server

CLOCK = dt.datetime(2026, 1, 1, tzinfo=dt.timezone.utc)
NOW = CLOCK.isoformat()
CFG = {"version": 1, "linear": {"team": "ENG", "projects": ["Atlas", "Horizon"]},
       "github": {"repository": "example-org/example", "project": "Atlas"}}
ISSUE = {"identifier": "ENG-101", "title": "Example", "project": "Atlas", "status": "In Progress",
         "statusType": "started", "priority": 1, "updatedAt": NOW, "completedAt": None,
         "url": "https://linear.app/example/issue/ENG-101/example"}
PR = {"number": 12, "title": "Example", "ticketKey": "ENG-101", "headSha": "a" * 40,
      "state": "OPEN", "draft": False, "review": "REVIEW_REQUIRED", "checks": "PENDING",
      "mergeable": "MERGEABLE", "updatedAt": NOW, "closedAt": None}
CORE = {"terminals": [{"address": "local/t1", "state": "live",
                      "name": "Example", "turn": 10, "status": {"app": "codex", "state": "blocked", "kind": "permission",
                                                       "msg": "private prompt"},
                      "labels": {"where": "Product Engineering", "engineering-ops.assignment": "v1:10:ENG-101", "engineering-ops.ticket": "ENG-101",
                                 "engineering-ops.decision": "ENG-101", "secret": "private value"},
                      "argv": ["private command"], "cwd": "/private/path", "title": "private output"}]}


class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.directory = Path(self.tmp.name)
        self.cfg = copy.deepcopy(CFG)
        self.board = {"version": 1, "source": "linear", "scope": self.cfg, "team": "ENG",
                      "projects": ["Atlas", "Horizon"], "fetchedAt": NOW, "issues": [copy.deepcopy(ISSUE)]}
        self.github = {"version": 1, "source": "github", "scope": self.cfg,
                       "team": "ENG", "repository": "example-org/example", "project": "Atlas",
                       "fetchedAt": NOW, "prs": [copy.deepcopy(PR)]}
        self.save("integration-config.json", self.cfg)
        self.save("portable-board.json", self.board)
        self.save("portable-github.json", self.github)
        for provider in ("linear", "github"):
            self.save("portable-" + provider + "-status.json", {"version": 1, "scope": self.cfg,
                      "phase": "idle", "updatedAt": NOW, "lastSuccessAt": NOW})

    def save(self, file, data):
        (self.directory / file).write_text(json.dumps(data), encoding="utf-8")

    def collect(self, core=None, clock=CLOCK):
        return server.collect(self.directory, core or (lambda: copy.deepcopy(CORE)), clock=clock)

    def test_activity_scope_is_session_bound_and_changes_with_mapping(self):
        def collect(key):
            return server.collect(self.directory, lambda: copy.deepcopy(CORE), clock=CLOCK, activity_key=key)
        first = collect("test-key")
        self.assertRegex(first["activityScope"], r"^[a-f0-9]{64}$")
        self.assertEqual(first["activityScope"], collect("test-key")["activityScope"])
        self.assertNotEqual(first["activityScope"], collect("other-key")["activityScope"])
        self.assertNotIn("activityScope", self.collect())
        self.cfg["github"]["repository"] = "example-org/other"
        self.save("integration-config.json", self.cfg)
        self.assertNotEqual(first["activityScope"], collect("test-key")["activityScope"])
        (self.directory / "integration-config.json").unlink()
        self.assertNotIn("activityScope", collect("test-key"))

    def test_live(self):
        data = self.collect()
        self.assertEqual([data[k] for k in ("linear", "github", "core")], ["Current"] * 3)
        self.assertEqual(data["issues"][0]["url"], ISSUE["url"])
        self.assertEqual(data["prs"][0]["url"], "https://github.com/example-org/example/pull/12")
        self.assertEqual(data["agents"][0]["attention"], "Approval requested")
        self.assertTrue(data["agents"][0]["decision"])
        self.assertEqual(data["agents"][0]["ticket"], "ENG-101")
        self.assertNotIn("private", json.dumps(data))

    def test_scope_mismatch_fails_closed(self):
        self.board["issues"][0]["project"] = "Other"
        self.save("portable-board.json", self.board)
        self.github["repository"] = "other/repo"
        self.save("portable-github.json", self.github)
        data = self.collect()
        self.assertEqual(data["issues"], [])
        self.assertEqual(data["prs"], [])
        self.assertTrue(data["agents"][0]["unmatched"])
        self.assertIsNone(data["agents"][0]["ticket"])

    def test_scope_change_during_core_read(self):
        def change():
            self.cfg["linear"]["projects"] = ["New"]
            self.cfg["github"] = None
            self.save("integration-config.json", self.cfg)
            return CORE
        with self.assertRaises(ValueError):
            self.collect(change)

    def test_wrong_worker_ack_and_expiry(self):
        self.save("portable-linear-status.json", {"version": 1, "scope": CFG,
                  "phase": "idle", "updatedAt": NOW, "lastSuccessAt": "wrong"})
        self.assertEqual(self.collect()["linear"], "Cached")
        data = self.collect(clock=CLOCK + dt.timedelta(minutes=12))
        self.assertEqual(data["github"], "Cached")
        self.assertEqual(data["linear"], "Cached")

    def test_bad_url_is_removed(self):
        self.board["issues"][0]["url"] = "https://linear.app.evil.example/issue/ENG-101"
        self.save("portable-board.json", self.board)
        self.assertIsNone(self.collect()["issues"][0]["url"])
        self.board["issues"][0]["url"] = "https://linear.app/example/issue/ENG-999/example"
        self.save("portable-board.json", self.board)
        self.assertIsNone(self.collect()["issues"][0]["url"])

    def test_reporting_metadata_is_scoped_and_dates_only_for_completed_or_closed_rows(self):
        self.board["issues"][0].update(status="Done", statusType="completed", completedAt=NOW)
        self.github["prs"][0].update(state="MERGED", closedAt=NOW)
        self.save("portable-board.json", self.board)
        self.save("portable-github.json", self.github)
        data = self.collect()
        self.assertEqual(data["reportingVersion"], 1)
        self.assertEqual(data["githubProject"], "Atlas")
        self.assertEqual(server.stamp(data["issues"][0]["completedAt"]), CLOCK)
        self.assertEqual(server.stamp(data["prs"][0]["closedAt"]), CLOCK)
        self.github["prs"][0]["closedAt"] = "invalid"
        self.save("portable-github.json", self.github)
        data = self.collect()
        self.assertEqual(data["github"], "Unavailable")
        self.assertEqual(data["prs"], [])

    def test_done_age(self):
        self.board["issues"][0].update(status="Done", statusType="completed",
            completedAt=(CLOCK-dt.timedelta(days=8)).isoformat())
        self.save("portable-board.json", self.board)
        self.assertEqual(self.collect()["issues"], [])

    def test_ticket_switch_and_stale_metadata(self):
        t = copy.deepcopy(CORE["terminals"][0])
        t["status"]["state"] = "working"
        self.board["issues"].append(dict(ISSUE, identifier="ENG-102", title="New task", url=None))
        self.save("portable-board.json", self.board)
        def agent():
            return self.collect(lambda: [t])["agents"][0]
        self.assertEqual(agent()["ticket"], "ENG-101")
        t["turn"] = 11
        self.assertIsNone(agent()["ticket"])
        self.assertEqual(agent()["lastReportedTicket"], "ENG-101")
        self.assertEqual(agent()["ticketReport"], "stale")
        t["labels"]["engineering-ops.assignment"] = "v1:11:ENG-102"
        self.assertEqual(agent()["ticket"], "ENG-102")
        self.assertEqual(agent()["ticketReport"], "current")
        self.assertNotIn("lastReportedTicket", agent())
        t["labels"]["engineering-ops.assignment"] = "v1:11:none"
        self.assertIsNone(agent()["ticket"])
        self.assertEqual(agent()["ticketReport"], "current-none")
        del t["labels"]["engineering-ops.assignment"]
        self.assertEqual(agent()["ticketReport"], "legacy")
        self.assertIsNone(agent()["ticket"])

    def test_logical_report_in_compact_roster_keeps_only_scoped_ticket(self):
        import time
        expiry=int(time.time())+3600
        c=f"v2:codex:{'a'*16}:{'b'*32}:{expiry}"
        roster={"terminals":[{"address":"local/t2z","state":"live","agent":"codex","status":"working","turn":8}]}
        detail={"address":"local/t2z","state":"live","turn":8,"status":{"app":"codex","state":"working"},
                "labels":{"engineering-ops.assignment-context":c,"engineering-ops.assignment":c+":ENG-101"}}
        result=server.agents(server.enrich_core(roster,lambda address:detail),{"ENG-101"})
        self.assertEqual(result[0]["ticket"],"ENG-101")
        self.assertEqual(result[0]["ticketReport"],"current")
        self.assertNotIn(c,json.dumps(result))
        self.assertIsNone(server.agents(server.enrich_core(roster,lambda address:detail),set())[0]["ticket"])
        detail["labels"]["engineering-ops.assignment-context"]=c.replace("b"*32,"c"*32)
        result=server.agents(server.enrich_core(roster,lambda address:detail),{"ENG-101"})
        self.assertEqual(result[0]["ticketReport"],"stale")
        self.assertIsNone(result[0]["ticket"])

    def test_no_core_fabrication(self):
        def failed():
            raise OSError("private error")
        data = self.collect(failed)
        self.assertEqual(data["core"], "Unavailable")
        self.assertEqual(data["agents"], [])
        self.assertNotIn("private", json.dumps(data))

    def test_legacy_report_and_no_title_inference(self):
        t = copy.deepcopy(CORE["terminals"][0])
        t.update(status="blocked", report={"state": "blocked", "kind": "question", "app": "codex"})
        t["labels"] = {"where": "Example"}
        result = self.collect(lambda: [t])["agents"][0]
        self.assertEqual(result["attention"], "Question")
        self.assertEqual(result["ticket"], None)
        self.assertFalse(result["decision"])

    def test_compact_core_list_roster(self):
        # Fictional fixture matching the compact hc ls schema from the desktop.
        compact = {"hidden_finished": 1, "machines": [], "terminals": [
            {"address": "local/t1", "agent": "codex", "where": "Coordinator / 1",
             "state": "live", "status": "done", "cwd": "/private/path", "turn": 10},
            {"address": "local/t2", "agent": "claude-code", "where": "Review / 1",
             "state": "live", "status": "blocked", "cwd": "/private/path", "turn": 20},
            {"address": "local/t3", "agent": "bash", "state": "live", "turn": 0},
            {"address": "local/t4", "agent": "codex", "state": "finished", "status": "done"},
        ]}
        data = self.collect(lambda: compact)
        self.assertEqual(data["core"], "Current")
        self.assertEqual([r["name"] for r in data["agents"]], ["Coordinator / 1", "Review / 1"])
        self.assertEqual([r["app"] for r in data["agents"]], ["codex", "claude-code"])
        self.assertEqual(data["agents"][1]["attention"], "Needs you")
        self.assertIsNone(data["agents"][1]["ticket"])
        self.assertNotIn("private", json.dumps(data))

    def test_enrich_compact_roster_with_scoped_ticket_and_permission(self):
        roster = {"terminals": [{"address": "local/t1", "state": "live", "agent": "codex",
                                  "status": "blocked", "turn": 10, "where": "Example / 1"}]}
        detail = {"address": "local/t1", "state": "live", "turn": 10, "labels": {
            "engineering-ops.assignment": "v1:10:ENG-101", "engineering-ops.ticket": "ENG-101", "engineering-ops.decision": "ENG-101", "secret": "private value"},
            "status": {"app": "codex", "state": "blocked", "kind": "permission", "msg": "private prompt"},
            "argv": ["private command"], "cwd": "/private/path"}
        data = self.collect(lambda: server.enrich_core(roster, lambda address: detail))
        a = data["agents"][0]
        self.assertEqual((a["ticket"], a["ticketReport"], a["attention"], a["decision"]),
                         ("ENG-101", "current", "Approval requested", True))
        self.assertNotIn("private", json.dumps(data))
        self.assertNotIn("labels", roster["terminals"][0])

    def test_details_reject_changed_identity_lifecycle_and_turn(self):
        roster = [{"address": "local/t1", "state": "live", "agent": "codex",
                   "status": "blocked", "turn": 10, "where": "Example"}]
        details = {"address": "local/t1", "state": "live", "turn": 10,
                   "labels": {"engineering-ops.ticket": "ENG-101"},
                   "status": {"app": "codex", "state": "blocked", "kind": "permission"}}
        for change in ({"address": "local/t2"}, {"turn": 11}, {"state": "finished"},
                       {"status": {"app": "claude-code", "state": "blocked", "kind": "permission"}},
                       {"status": {"app": "codex", "state": "working"}}):
            with self.subTest(change=change):
                enriched = server.enrich_core(roster, lambda address: dict(details, **change))
                agent = self.collect(lambda: enriched)["agents"][0]
                self.assertEqual((agent["ticket"], agent["ticketReport"], agent["attention"]),
                                 (None, "unavailable", "Needs you"))

    def test_detail_failure_preserves_roster_and_explicit_none(self):
        roster = [{"address": "local/t1", "state": "live", "agent": "codex", "status": "working", "turn": 10},
                  {"address": "local/t2", "state": "live", "agent": "codex", "status": "idle", "turn": 11}]
        def read(address):
            if address == "local/t1":
                raise OSError("private failure")
            return {"address": address, "state": "live", "turn": 11,
                    "status": {"app": "codex", "state": "idle"}, "labels": {"engineering-ops.assignment": "v1:11:none"}}
        data = self.collect(lambda: server.enrich_core(roster, read))
        self.assertEqual(data["core"], "Current")
        self.assertEqual([a["ticketReport"] for a in data["agents"]], ["unavailable", "current-none"])
        self.assertNotIn("private", json.dumps(data))

    def test_detail_command_is_strict_and_read_only(self):
        self.assertEqual(server.core_command(False, "local/t1"), ["hc", "get", "--json", "local/t1"])
        self.assertEqual(server.core_command(False, "local/t1c"), ["hc", "get", "--json", "local/t1c"])
        self.assertIn("hc.exe get --json local/t1c;", server.core_command(True, "local/t1c")[-1])
        self.assertIn("hc.exe get --json 127.0.0.1/t5;", server.core_command(True, "127.0.0.1/t5")[-1])
        for bad in ("--help", "local/t1;whoami", "local/t1\nwhoami", "local/t1/extra", "local/t1'"):
            with self.assertRaises(ValueError):
                server.core_command(True, bad)

    def test_detail_budget_and_invalid_address(self):
        roster = [{"address": f"local/t{i}", "state": "live", "agent": "codex", "status": "working", "turn": 1}
                  for i in range(12)]
        roster.insert(0, dict(roster[0], address="local/t1;bad"))
        seen = []
        def read(address):
            seen.append(address)
            return {}
        data = server.enrich_core(roster, read)
        self.assertEqual(len(seen), server.MAX_DETAIL_READS)
        self.assertNotIn("local/t1;bad", seen)
        self.assertTrue(all(t["_detailsUnavailable"] for t in data))

    def test_no_demo_live_crossover(self):
        self.board["source"] = "demo"
        self.save("portable-board.json", self.board)
        self.assertEqual(self.collect()["linear"], "Unavailable")
        self.assertTrue(server.demo_snapshot()["demo"])

    def test_missing_config_agents_independent(self):
        (self.directory/"integration-config.json").unlink()
        data = self.collect()
        self.assertEqual(data["issues"], [])
        self.assertEqual(len(data["agents"]), 1)
        self.assertIsNone(data["agents"][0]["ticket"])

    def test_read_only_does_not_change_files(self):
        before = {p.name: p.read_bytes() for p in self.directory.iterdir()}
        self.collect()
        self.assertEqual({p.name: p.read_bytes() for p in self.directory.iterdir()}, before)


class HttpTests(unittest.TestCase):
    def setUp(self):
        self.token = "a" * 32
        self.server = server.Bridge(0, self.token, server.demo_snapshot)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.thread.join, 2)
        self.addCleanup(self.server.shutdown)

    def request(self, method="GET", path="/v1/snapshot", token=None, headers=None):
        h = dict(headers or {})
        if token is not None:
            h["Authorization"] = "Bearer " + token
        with_connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)
        try:
            with_connection.request(method, path, headers=h)
            res = with_connection.getresponse()
            return res.status, res.getheader("Cache-Control"), res.read()
        finally:
            with_connection.close()

    def test_client_closes_during_headers_does_not_kill_bridge(self):
        with patch.object(self.server, "handle_error", wraps=self.server.handle_error) as error_handler:
            with patch.object(server.Handler, "end_headers", side_effect=BrokenPipeError()):
                with self.assertRaises(http.client.RemoteDisconnected):
                    self.request(token=self.token)
            self.assertEqual(self.request(token=self.token)[0], 200)
            error_handler.assert_not_called()

    def test_response_body_disconnect_and_unexpected_error(self):
        for exception in (BrokenPipeError(), ConnectionResetError(), ConnectionAbortedError()):
            with self.subTest(exception=type(exception).__name__):
                handler = server.Handler.__new__(server.Handler)
                handler.send_response = Mock()
                handler.send_header = Mock()
                handler.end_headers = Mock()
                handler.wfile = Mock()
                handler.wfile.write.side_effect = exception
                handler.close_connection = False
                handler.reply(200, {"demo": True})
                self.assertTrue(handler.close_connection)
                handler.wfile.write.assert_called_once()
        handler.wfile.write.side_effect = OSError("unrelated error")
        with self.assertRaises(OSError):
            handler.reply(200, {"demo": True})

    def test_authentication(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")
        self.assertEqual(self.request()[0], 401)
        self.assertEqual(self.request(token="wrong")[0], 401)
        status, cache, raw = self.request(token=self.token)
        self.assertEqual((status, cache), (200, "no-store"))
        self.assertTrue(json.loads(raw)["demo"])
        self.assertNotIn(self.token.encode(), raw)

    def test_alert_feed_authentication_and_demo(self):
        self.assertEqual(self.request(path="/v1/alerts")[0], 401)
        self.assertEqual(self.request(path="/v1/alerts", token=self.token, headers={"Origin":"https://example.com"})[0], 403)
        status, cache, raw = self.request(path="/v1/alerts", token=self.token)
        self.assertEqual((status, cache), (200, "no-store"))
        feed = json.loads(raw)
        self.assertTrue(feed["demo"])
        self.assertEqual(feed["events"], [])
        self.assertEqual(set(feed), {"version", "demo", "sources", "events"})
        self.assertEqual(self.request(method="POST", path="/v1/alerts", token=self.token)[0], 405)
        self.assertEqual(self.request(path="/v1/alerts?x=1", token=self.token)[0], 404)

    def test_no_file_paths_or_query(self):
        for path in ("/", "/v1/snapshot?token=secret", "/../integration-config.json", "/v1/command"):
            self.assertEqual(self.request(path=path, token=self.token)[0], 404)

    def test_no_writes_or_cors(self):
        for method in ("POST", "PUT", "PATCH", "DELETE", "OPTIONS"):
            self.assertEqual(self.request(method=method, token=self.token)[0], 405)
        self.assertEqual(self.request(token=self.token, headers={"Origin":"https://example.com"})[0], 403)
        self.assertEqual(self.request(token=self.token, headers={"Host":"example.com"})[0], 403)


if __name__ == "__main__":
    unittest.main()

class StructuredBridgeTests(unittest.TestCase):
    def test_structured_report_is_projected_without_context_or_raw_labels(self):
        import time
        from structured_reports import encode
        core=copy.deepcopy(CORE)
        labels=core["terminals"][0]["labels"]
        marker="v2:codex:"+"a"*16+":"+"b"*32+":"+str(int(time.time())+3600)
        assignment=marker+":ENG-101"
        labels["engineering-ops.assignment-context"]=marker
        labels["engineering-ops.assignment"]=assignment
        p={"question":"Choose export method?","options":["Queue","Inline"],"recommendation":1,"reason":"Timeout"}
        labels["engineering-ops.report.decision"]=encode("decision",assignment,p)
        labels.pop("engineering-ops.decision")
        row=server.agents(core,{"ENG-101"},structured_allowed=True)[0]
        self.assertEqual(row["structuredReports"],{"decision":p})
        self.assertTrue(row["decision"])
        self.assertTrue(row["structuredDecision"])
        self.assertNotIn(marker,json.dumps(row))
        self.assertNotIn("private command",json.dumps(row))
        self.assertNotIn("structuredReports",server.agents(core,{"ENG-999"},structured_allowed=True)[0])
        self.assertNotIn("structuredReports",server.agents(core,{"ENG-101"})[0])
        labels["engineering-ops.assignment"]=marker+":ENG-999"
        self.assertNotIn("structuredReports",server.agents(core,{"ENG-101","ENG-999"},structured_allowed=True)[0])
