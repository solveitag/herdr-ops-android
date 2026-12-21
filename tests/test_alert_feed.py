import sys
import pathlib
import unittest
import json
from copy import deepcopy

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "bridge"))
from alert_feed import alert_feed, with_attention_refs


class AlertFeedTests(unittest.TestCase):
    def setUp(self):
        self.snapshot = {
            "demo": False, "core": "Current", "github": "Current",
            "agents": [{"id": "local/t1", "name": "Private agent name", "attention": "Question", "decision": False},
                       {"id": "local/t2", "attention": "Needs you", "decision": True}],
            "prs": [{"number": 7, "url": "https://github.com/private/repo/pull/7", "title": "Private title",
                     "state": "OPEN", "draft": False, "checks": "FAILURE", "review": "REVIEW_REQUIRED",
                     "mergeable": "MERGEABLE"}],
        }
        self.request_id = "private-command-request"
        self.key = "a" * 32

    def feed(self, snapshot=None, key=None):
        return alert_feed(snapshot or self.snapshot, [self.request_id], key or self.key)

    def test_reduced_current_alerts_only(self):
        feed = self.feed()
        self.assertEqual(set(feed), {"version", "demo", "sources", "events"})
        self.assertEqual({e["kind"] for e in feed["events"]},
                         {"command_approval", "agent_question", "agent_blocked", "agent_decision", "ci_failed", "pr_review"})
        self.assertTrue(all(set(e) == {"id", "kind", "source"} for e in feed["events"]))
        for snippet in ("private", "local/t1", "github.com", self.key):
            self.assertNotIn(snippet, json.dumps(feed).lower())
        self.assertEqual(feed, self.feed())
        self.assertTrue({e["id"] for e in feed["events"]}.isdisjoint(
            {e["id"] for e in self.feed(key="b"*32)["events"]}))

    def test_stale_sources_never_emit(self):
        stale = dict(self.snapshot, core="Unavailable", github="Cached")
        feed = self.feed(stale)
        self.assertEqual(feed["sources"], {"core": False, "github": False, "approvals": True})
        self.assertEqual([e["kind"] for e in feed["events"]], ["command_approval"])

    def test_demo_draft_and_closed(self):
        demo = self.feed(dict(self.snapshot, demo=True))
        self.assertEqual(demo["events"], [])
        self.assertFalse(any(demo["sources"].values()))
        snapshot = deepcopy(self.snapshot)
        snapshot["prs"][0]["draft"] = True
        self.assertNotIn("pr_review", {e["kind"] for e in self.feed(snapshot)["events"]})
        snapshot["prs"][0]["state"] = "MERGED"
        self.assertFalse(any(e["source"] == "github" for e in self.feed(snapshot)["events"]))
        self.assertEqual(self.feed(dict(snapshot, github="Not configured"))["sources"]["github"], True)

    def test_identity_changes_when_repo_changes(self):
        snapshot = deepcopy(self.snapshot)
        snapshot["prs"][0]["url"] = "https://github.com/other/repo/pull/7"
        self.assertTrue({e["id"] for e in self.feed(snapshot)["events"] if e["source"] == "github"}.isdisjoint(
            {e["id"] for e in self.feed()["events"] if e["source"] == "github"}))

    def test_foreground_references_match_minimal_background_events(self):
        snapshot = deepcopy(self.snapshot)
        snapshot["approvals"] = [{"id": self.request_id, "pending": True, "details": "fictional request"}]
        attached = with_attention_refs(snapshot, self.key)
        ids = {event["id"] for event in self.feed()["events"]}
        refs = [ref for kind in ("agents", "prs", "approvals")
                for row in attached[kind] for ref in row["attentionRefs"]]
        self.assertEqual(set(refs), ids)
        self.assertEqual(len(refs), len(ids))
        self.assertNotIn("attentionRefs", snapshot["agents"][0])
        self.assertTrue(all(set(event) == {"id", "kind", "source"} for event in self.feed()["events"]))
        stale = with_attention_refs(dict(snapshot, core="Unavailable", github="Cached"), self.key)
        self.assertFalse(any(row["attentionRefs"] for row in stale["agents"] + stale["prs"]))
        resolved = with_attention_refs(dict(snapshot, approvals=[{"id": self.request_id, "pending": False}]), self.key)
        self.assertEqual(resolved["approvals"][0]["attentionRefs"], [])
        demo = with_attention_refs(dict(snapshot, demo=True), self.key)
        self.assertNotIn("attentionRefs", demo["agents"][0])
        self.assertNotEqual(attached["agents"][0]["attentionRefs"],
                            with_attention_refs(snapshot, "b" * 32)["agents"][0]["attentionRefs"])
