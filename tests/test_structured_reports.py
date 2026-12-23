import time
import unittest
from unittest.mock import Mock
from test_assignment_hooks import FakeCore, ENV, CONTEXT, LABEL
from report_structured import report
from structured_reports import project, encode, PREFIX
from report_assignment import begin_context

class StructuredReportsTests(unittest.TestCase):
    def test_current_report_projection_withdrawal_and_scope(self):
        for app in ("codex","claude-code"):
            env={**ENV,"ENG_OPS_ASSIGNMENT_REPORTING":app,"ENG_OPS_STRUCTURED_REPORTING":"1"}
            core=FakeCore(app)
            target=Mock(return_value=("t1c","/fabricated/core.sock"))
            now=int(time.time())
            context=begin_context("fake",app,declared_ticket="ENG-1",environ=env,run=core,target=target,now=now)
            data={"question":"How to export?","options":["Queue","Inline"],"recommendation":1,"reason":"Avoid timeout."}
            report("decision",data,app,context,environ=env,run=core,target=target,now=now)
            self.assertEqual(project(core.labels,app,{"ENG-1"},now),{"decision":data})
            self.assertEqual(project(core.labels,app,{"ENG-2"},now),{})
            self.assertEqual(project(core.labels,app,{"ENG-1"},now+28801),{})
            self.assertEqual(project(core.labels,"other",{"ENG-1"},now),{})
            self.assertEqual(project({**core.labels,CONTEXT:context.replace(":","!",1)},app,{"ENG-1"},now),{})
            with self.assertRaises(ValueError):
                report("decision",data,app,context,environ={**env,"ENG_OPS_STRUCTURED_REPORTING":"0"},run=core,target=target,now=now)
            with self.assertRaises(ValueError):
                report("decision",{**data,"recommendation":True},app,context,environ=env,run=core,target=target,now=now)
            with self.assertRaises(ValueError):
                report("decision",{**data,"reason":"Bad\nline"},app,context,environ=env,run=core,target=target,now=now)
            report("decision",None,app,context,environ=env,run=core,target=target,now=now)
            self.assertEqual(project(core.labels,app,{"ENG-1"},now),{})
            self.assertEqual(core.labels["unrelated"],"keep")

    def test_no_context_reuse_or_unconfirmed_write(self):
        now=int(time.time())
        env={**ENV,"ENG_OPS_STRUCTURED_REPORTING":"1"}
        target=Mock(return_value=("t1c","/fabricated/core.sock"))
        core=FakeCore()
        context=begin_context("fake","codex",declared_ticket="ENG-1",environ=env,run=core,target=target,now=now)
        p={"state":"working","summary":"Example","tests":"not-run","next":"Review"}
        h={"recipient":"Reviewer","summary":"Example","verification":"Tests not run","next":"Review"}
        report("progress",p,"codex",context,environ=env,run=core,target=target,now=now)
        report("handoff",h,"codex",context,environ=env,run=core,target=target,now=now)
        self.assertEqual(project(core.labels,"codex",{"ENG-1"},now),{"progress":p,"handoff":h})
        begin_context("fake","codex",declared_ticket="ENG-2",environ=env,run=core,target=target,now=now)
        self.assertEqual(project(core.labels,"codex",{"ENG-1","ENG-2"},now),{})
        with self.assertRaises(ValueError):
            report("progress",p,"codex",context,environ=env,run=core,target=target,now=now)
        with self.assertRaises(ValueError):
            encode("progress",core.labels[LABEL],{**p,"state":"merged"})
        with self.assertRaises(ValueError):
            encode("handoff",core.labels[LABEL],{**h,"summary":"<script>"})
