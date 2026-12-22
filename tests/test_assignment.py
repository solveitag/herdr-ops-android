import sys
import unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
from assignment import assignment_evidence, ASSIGNMENT, LEGACY, CONTEXT


class AssignmentTests(unittest.TestCase):
    def test_explicit_current_and_switch(self):
        labels = {LEGACY: "ENG-1", ASSIGNMENT: "v1:22:ENG-2"}
        self.assertEqual(assignment_evidence(labels, 22), ("current", "ENG-2"))
        self.assertEqual(assignment_evidence(labels, 23), ("stale", "ENG-2"))
        self.assertEqual(assignment_evidence({ASSIGNMENT: "v1:23:none"}, 23), ("current", "none"))
        self.assertEqual(assignment_evidence({LEGACY: "ENG-1"}, 23), ("legacy", "ENG-1"))
    def test_invalid_and_unknown_never_fall_back_to_legacy(self):
        for malformed in ["v1:01:ENG-1", "v1:1:ENG-1 ENG-2", "v1:9007199254740992:ENG-1", {}, None]:
            self.assertEqual(assignment_evidence({LEGACY: "ENG-1", ASSIGNMENT: malformed}, 1), ("invalid", None))
        self.assertEqual(assignment_evidence({ASSIGNMENT: "v1:1:ENG-1"}, True), ("stale", "ENG-1"))
        self.assertEqual(assignment_evidence({}, 1), ("not-reported", None))

    def test_logical_report_survives_turns_and_requires_matching_context_and_app(self):
        now=1800000000
        c="v2:codex:"+"a"*16+":"+"b"*32+":"+str(now+3600)
        n="v2:codex:"+"a"*16+":"+"c"*32+":"+str(now+3600)
        labels={CONTEXT:c, ASSIGNMENT:c+":ENG-2"}
        for turn in (4,8,99,None):
            self.assertEqual(assignment_evidence(labels,turn,"codex",now=now),("current","ENG-2"))
        self.assertEqual(assignment_evidence({**labels,CONTEXT:n},8,"codex",now=now),("stale","ENG-2"))
        self.assertEqual(assignment_evidence({**labels,ASSIGNMENT:n+":ENG-1",CONTEXT:n},99,"codex",now=now),("current","ENG-1"))
        self.assertEqual(assignment_evidence({**labels,ASSIGNMENT:c+":none"},99,"codex",now=now),("current","none"))
        self.assertEqual(assignment_evidence(labels,99,"codex",now=now+3600),("stale","ENG-2"))
        self.assertEqual(assignment_evidence(labels,4,"claude-code",now=now),("invalid",None))
        self.assertEqual(assignment_evidence({ASSIGNMENT:c+":ENG-2"},4,"codex",now=now),("invalid",None))
        self.assertEqual(assignment_evidence({CONTEXT:c,ASSIGNMENT:"v1:4:ENG-2"},4,"codex",now=now),("stale","ENG-2"))
        self.assertEqual(assignment_evidence({CONTEXT:c},4,"codex",now=now),("stale",None))
