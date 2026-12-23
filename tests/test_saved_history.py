import copy
import datetime as dt
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
from saved_history import projection, MAX_BYTES


CLOCK = dt.datetime(2026, 12, 19, 12, tzinfo=dt.timezone.utc)
FIXTURE = json.loads((Path(__file__).parent / "fixtures/activity-history-v1.json").read_text(encoding="utf-8"))


class SavedHistoryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.path = self.directory / "activity-history.json"
        self.document = copy.deepcopy(FIXTURE)
        self.config = copy.deepcopy(FIXTURE["scope"])

    def write(self, value=None):
        self.path.write_text(json.dumps(self.document if value is None else value), encoding="utf-8")

    def read(self):
        return projection(self.directory, self.config, CLOCK)

    def test_shared_fixture_and_read_only_projection(self):
        self.write()
        before = self.path.read_bytes()
        result = self.read()
        self.assertEqual(result["status"], "Saved")
        self.assertEqual(result["days"], 7)
        self.assertEqual(result["events"], self.document["events"])
        self.assertIsNone(result["events"][0]["key"])
        self.assertNotIn("scope", result)
        self.assertEqual(self.path.read_bytes(), before)

    def test_disabled_missing_and_mismatched_scope(self):
        self.assertEqual(self.read()["status"], "Off")
        self.write({"version": 1, "enabled": False})
        self.assertEqual(self.read()["status"], "Off")
        self.write()
        self.config["github"]["repository"] = "example/other"
        self.assertEqual(self.read()["status"], "Unavailable")
        self.assertEqual(self.read()["events"], [])

    def test_malformed_unsafe_and_out_of_scope_rows_fail_closed(self):
        cases = [
            {"key": "host/t31"}, {"field": "Private"}, {"after": "unknown text"},
            {"project": "Other"}, {"ticket": "OTHER-1"}, {"label": "Invalid\nlabel"},
            {"observedAt": "yesterday"}, {"extra": "private"},
        ]
        for changes in cases:
            with self.subTest(changes=changes):
                doc = copy.deepcopy(self.document)
                doc["events"][0].update(changes)
                self.write(doc)
                self.assertEqual(self.read()["status"], "Unavailable")
                self.assertEqual(self.read()["events"], [])

    def test_expired_future_and_duplicate_observations(self):
        self.document["events"].append(copy.deepcopy(self.document["events"][0]))
        self.document["events"][1]["observedAt"] = "2026-12-01T11:58:00.000Z"
        self.document["events"][2]["observedAt"] = "2026-12-20T11:57:00.000Z"
        self.write()
        self.assertEqual(self.read()["events"], [self.document["events"][0]])

    def test_oversize_duplicate_keys_and_excess_records(self):
        self.path.write_bytes(b" " * (MAX_BYTES + 1))
        self.assertEqual(self.read()["status"], "Unavailable")
        self.path.write_text('{"version":1,"version":1,"enabled":false}', encoding="utf-8")
        self.assertEqual(self.read()["status"], "Unavailable")
        self.document["events"] *= 167
        self.write()
        self.assertEqual(self.read()["status"], "Unavailable")

    @unittest.skipUnless(sys.platform.startswith("linux"), "Bridge uses Linux file locks")
    def test_bridge_only_projects_history_with_activity_scope(self):
        import server
        (self.directory / "integration-config.json").write_text(json.dumps(self.config), encoding="utf-8")
        self.write()
        ordinary = server.collect(self.directory, lambda: [], clock=CLOCK)
        self.assertNotIn("savedHistory", ordinary)
        trusted = server.collect(self.directory, lambda: [], clock=CLOCK, activity_key="fictional")
        self.assertEqual(trusted["savedHistory"], self.read())
        self.assertRegex(trusted["activityScope"], r"^[a-f0-9]{64}$")
