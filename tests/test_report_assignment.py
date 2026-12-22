import json
import subprocess
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from report_assignment import report


def record(turn, labels=None, address="local/t1"):
    return subprocess.CompletedProcess([], 0, json.dumps({
        "state": "live", "address": address, "turn": turn,
        "status": {"app": "codex", "state": "working"}, "labels": labels or {}
    }).encode(), b"")


class ReportAssignmentTests(unittest.TestCase):
    def test_only_explicit_label_with_current_turn(self):
        run = Mock(side_effect=[record(12), subprocess.CompletedProcess([], 0, b"", b""),
                               record(12, {"engineering-ops.assignment": "v1:12:ENG-2"})])
        self.assertEqual(report("local/t1", "ENG-2", run=run), 12)
        self.assertEqual([call.args[0] for call in run.call_args_list], [
            ["hc", "get", "--json", "local/t1"],
            ["hc", "label", "local/t1", "engineering-ops.assignment=v1:12:ENG-2"],
            ["hc", "get", "--json", "local/t1"]])
    def test_bad_input_wrong_address_and_changed_turn(self):
        run = Mock()
        for terminal, ticket in [("local/t1; other", "ENG-2"), ("local/t1", "ENG-2 ENG-3")]:
            with self.assertRaises(ValueError):
                report(terminal, ticket, run=run)
        run.assert_not_called()
        wrong = Mock(return_value=record(12, address="other/t1"))
        with self.assertRaises(ValueError):
            report("local/t1", "ENG-2", run=wrong)
        self.assertEqual(wrong.call_count, 1)
        changed = Mock(side_effect=[record(12), subprocess.CompletedProcess([], 0, b"", b""),
                                    record(13, {"engineering-ops.assignment": "v1:12:ENG-2"})])
        with self.assertRaises(ValueError):
            report("local/t1", "ENG-2", run=changed)
        self.assertEqual(changed.call_count, 3)
