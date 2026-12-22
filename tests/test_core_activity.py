import copy
import json
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
from core_activity import CoreActivity
from server import core_event_command

ROW = {"address":"t1", "state":"live", "turn":1, "status":{"app":"codex","state":"idle","msg":"private message"},
       "name":"QA agent", "labels":{"engineering-ops.assignment":"v1:1:ENG-1","private":"secret"},
       "title":"private title","cwd":"/private/path","argv":["secret-command"]}

class CoreActivityTests(unittest.TestCase):
    def setUp(self):
        self.scope = "a"
        self.tick = 0
        self.feed = CoreActivity(lambda:self.scope, lambda:"2026-01-01T00:00:00+00:00", lambda:self.tick)
        self.feed.ingest({"seq":0,"terminals":[copy.deepcopy(ROW)]})
    def event(self, seq, kind, data, address="t1"):
        return {"jsonrpc":"2.0","method":"event","params":{"seq":seq,"type":kind,"terminal":address,"data":data}}
    def status(self, seq, state, kind=None):
        return self.event(seq,"status",{"status":{"state":state,"app":"codex","kind":kind,"msg":"secret result"},"records":{"raw":"secret"}})
    def test_short_tasks_and_turn_without_polling(self):
        self.feed.ingest(self.status(1,"working"))
        self.feed.ingest(self.status(2,"done"))
        self.feed.ingest(self.event(3,"turn",{"turn":2,"state":"done","msg":"private"}))
        self.feed.ingest(self.status(2,"done")) # duplicate
        feed = self.feed.snapshot("a",[{"id":"ENG-1","project":"Atlas"}])
        self.assertEqual(feed["status"],"Current")
        self.assertEqual([e["after"] for e in feed["events"]],["working","done","Turn 2: done"])
        self.assertEqual([e["ticket"] for e in feed["events"]], ["ENG-1", "ENG-1", None])
        self.assertNotIn("secret",json.dumps(feed))
        self.assertNotIn("private",json.dumps(feed))
        self.assertIsNone(self.feed.snapshot("a",[])["events"][0]["ticket"])
    def test_logical_report_preserved_through_native_turn_and_invalidated_on_prompt(self):
        expiry=int(time.time())+3600
        c=f"v2:codex:{'a'*16}:{'b'*32}:{expiry}"
        n=c.replace("b"*32,"c"*32)
        labels={"engineering-ops.assignment-context":c,"engineering-ops.assignment":c+":ENG-1"}
        self.feed.ingest({"seq":0,"terminals":[dict(ROW,labels=labels)]})
        self.feed.ingest(self.event(1,"turn",{"turn":8,"state":"working"}))
        self.feed.ingest(self.status(2,"working"))
        self.feed.ingest(self.event(3,"labels",{"labels":{**labels,"engineering-ops.assignment-context":n}}))
        self.feed.ingest(self.status(4,"done"))
        events=self.feed.snapshot("a",[{"id":"ENG-1","project":"Atlas"}])["events"]
        self.assertEqual([e["ticket"] for e in events],["ENG-1","ENG-1",None])
        self.assertNotIn(c,json.dumps(events))

    def test_native_letter_id_is_not_dropped(self):
        row = copy.deepcopy(ROW)
        row["address"] = "t1c"
        feed = CoreActivity(lambda: self.scope, lambda: "2026-01-01T00:00:00+00:00", lambda: self.tick)
        feed.ingest({"seq": 0, "terminals": [row]})
        feed.ingest(self.event(1, "status", {"status": {"state": "working", "app": "codex"}}, address="t1c"))
        events = feed.snapshot("a", [{"id": "ENG-1", "project": "Atlas"}])["events"]
        self.assertEqual(len(events), 1)
        self.assertEqual(events[0]["ticket"], "ENG-1")

    def test_missed_scope_heartbeat_and_bounds(self):
        self.feed.ingest(self.status(1,"working"))
        self.feed.ingest({"jsonrpc":"2.0","method":"missed","params":{"seq":5,"terminals":[ROW]}})
        self.feed.ingest(self.status(6,"done"))
        self.assertEqual(len(self.feed.snapshot("a",[])["events"]),2)
        for n in range(7,110):
            self.feed.ingest(self.status(n,"working" if n%2 else "done"))
        self.assertEqual(len(self.feed.snapshot("a",[])["events"]),80)
        self.tick=36
        self.assertEqual(self.feed.snapshot("a",[])["status"],"Unavailable")
        with self.assertRaises(ValueError):
            self.feed.ingest(self.status(110,"done"))
        self.scope="b"
        self.assertEqual(self.feed.snapshot("a",[])["events"],[])
        self.assertEqual(self.feed.snapshot("b",[])["status"],"Unavailable")
    def test_removed_and_reused_not_inferred(self):
        self.feed.ingest(self.event(1,"removed",{}))
        self.feed.ingest(self.event(2,"created",ROW))
        self.feed.ingest(self.status(3,"idle"))
        self.assertEqual(self.feed.snapshot("a",[])["events"],[])
    def test_unknown_initial_status_and_rebaseline_gap(self):
        self.feed.ingest({"seq":0,"terminals":[dict(ROW,status=None)]})
        self.feed.ingest(self.status(1,"working"))
        self.feed.ingest(self.status(2,"done"))
        self.assertEqual([e["after"] for e in self.feed.snapshot("a",[])["events"]],["done"])
        with self.assertRaises(ValueError):
            self.feed.ingest(self.status(4,"working"))
    def test_fixed_command(self):
        self.assertEqual(core_event_command(False),["hc","events","--json"])
        with patch("server.shutil.which",return_value="/mnt/c/fake/hc.exe"):
            self.assertEqual(core_event_command(True),["/mnt/c/fake/hc.exe","events","--json"])
        with patch("server.shutil.which",return_value=None):
            with self.assertRaises(OSError):core_event_command(True)

    def test_reconnect_rebaselines_and_preserves_observed_history(self):
        # Disposable local subprocesses simulate Core EOF; no real Core or provider calls.
        with tempfile.TemporaryDirectory() as tmp:
            marker = str(Path(tmp) / "started")
            script = """
import json, pathlib, sys, time
p = pathlib.Path(sys.argv[1])
again = p.exists()
p.touch()
row = {"address":"t1","state":"live","turn":1,"name":"QA","labels":{},
       "status":{"app":"codex","state":"done" if again else "idle"}}
print(json.dumps({"seq":0,"terminals":[row]}), flush=True)
print(json.dumps({"method":"event","params":{"seq":1,"type":"status","terminal":"t1",
      "data":{"status":{"app":"codex","state":"working","msg":"private payload"}}}}), flush=True)
if again:
    time.sleep(30)
"""
            live = CoreActivity(lambda: "a", retry_delays=(0.01,), idle_timeout=3)
            try:
                self.assertTrue(live.start([sys.executable, "-u", "-c", script, marker]))
                deadline = time.monotonic() + 5
                while time.monotonic() < deadline:
                    data = live.snapshot("a", [])
                    if data["status"] == "Current" and len(data["events"]) == 2:
                        break
                    time.sleep(0.02)
                self.assertEqual(data["status"], "Current")
                self.assertEqual([(e["before"],e["after"]) for e in data["events"]], [("idle","working"),("done","working")])
                self.assertEqual([e["serial"] for e in data["events"]], [1, 2])
                self.assertNotIn("private", json.dumps(data))
            finally:
                live.close()
            self.assertFalse(live.thread.is_alive())
            self.assertIsNone(live.proc)

    def test_watchdog_restarts_silent_stream_without_fabricating_events(self):
        with tempfile.TemporaryDirectory() as tmp:
            marker = str(Path(tmp) / "starts")
            script = """
import json, pathlib, sys, time
p = pathlib.Path(sys.argv[1])
n = int(p.read_text()) + 1 if p.exists() else 1
p.write_text(str(n))
print(json.dumps({"seq":0,"terminals":[]}), flush=True)
if n > 1:
    for _ in range(100):
        print(json.dumps({"method":"heartbeat","params":{"seq":0}}), flush=True)
        time.sleep(.04)
else:
    time.sleep(30)
"""
            live = CoreActivity(lambda: "a", retry_delays=(0.01,), idle_timeout=0.4)
            try:
                live.start([sys.executable, "-u", "-c", script, marker])
                deadline = time.monotonic() + 5
                while time.monotonic() < deadline:
                    data = live.snapshot("a", [])
                    if Path(marker).exists() and Path(marker).read_text() == "2" and data["status"] == "Current":
                        break
                    time.sleep(0.02)
                self.assertEqual(Path(marker).read_text(), "2")
                self.assertEqual(data["status"], "Current")
                self.assertEqual(data["events"], [])
            finally:
                live.close()
            self.assertFalse(live.thread.is_alive())
            self.assertIsNone(live.proc)
