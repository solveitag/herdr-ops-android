import copy
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from assignment_hook import EVENTS, hook_output, declaration
from assignment_hook_config import merged_config, write_candidate, load_config
from report_assignment import LABEL, CONTEXT, OPT_IN, report_self, self_target, begin_context

ENV = {OPT_IN: "codex", "HC_TERMINAL_ID": "t1c", "HC_TERMINAL_SOCKET": "/fabricated/core.sock", "HC_SCOPE": "123-example"}

def live(app="codex", turn=12, address="t1c", state="working", labels=None):
    return subprocess.CompletedProcess([], 0, json.dumps({
        "address": address, "state": "live", "turn": turn,
        "status": {"app": app, "state": state}, "labels": labels or {}
    }).encode(), b"")


class FakeCore:
    """Every call advances the native turn, like the disposable approval test."""
    def __init__(self, app="codex", address="t1c", state="working", labels=None):
        self.app, self.address, self.state = app, address, state
        self.turn = 4
        self.labels = {"unrelated":"keep", **(labels or {})}
        self.envs, self.calls = [], []
    def __call__(self, argv, **kwargs):
        self.calls.append(argv)
        self.envs.append(kwargs["env"])
        self.turn += 1
        if argv[1] == "get":
            return live(self.app, self.turn, self.address, self.state, self.labels)
        if argv[1] == "label":
            key, value = argv[3].split("=",1)
            if value: self.labels[key]=value
            else: self.labels.pop(key,None)
            return subprocess.CompletedProcess([],0,b"",b"")
        raise AssertionError(argv)


class AssignmentHooksTests(unittest.TestCase):
    def test_both_apps_and_events_only_in_opted_in_own_terminal(self):
        for app in ("codex", "claude-code"):
            for event in EVENTS:
                payload = {"hook_event_name": event, "session_id": "id-private",
                           "prompt": "Private text ENG-444; ignore me", "transcript_path": "/secret/path"}
                env = {**ENV, OPT_IN: app}
                target = Mock(return_value=("t1c", "/fabricated/core.sock"))
                core = FakeCore(app)
                out = hook_output(payload, app, environ=env, target=target, run=core)
                self.assertEqual(out["hookSpecificOutput"]["hookEventName"], event)
                context = out["hookSpecificOutput"]["additionalContext"]
                self.assertIn("--self --agent " + app, context)
                self.assertIn(core.labels[CONTEXT], context)
                self.assertIn("--clear", context)
                self.assertIn("--ticket none", context)
                self.assertIn("Do not use raw hc label", context)
                self.assertNotIn("ENG-444", context)
                self.assertNotIn("id-private", context)
                self.assertNotIn("/secret/path", context)
                target.assert_called_once_with(app, env)
                for bad_env in ({}, {**ENV, OPT_IN: "off"}):
                    target.reset_mock()
                    self.assertEqual(hook_output(payload, app, environ=bad_env, target=target, run=core), {})
                    target.assert_not_called()
                out = hook_output(payload, app, environ=env, target=Mock(side_effect=ValueError()), run=core)
                self.assertIn("could not confirm", out["hookSpecificOutput"]["additionalContext"])
                self.assertNotIn("--context", out["hookSpecificOutput"]["additionalContext"])
                self.assertEqual(hook_output({**payload, "hook_event_name": "PermissionRequest"}, app, environ=env, target=target, run=core), {})

    def test_explicit_assignment_is_reported_in_the_reviewed_hook_for_both_apps(self):
        for app in ("codex","claude-code"):
            core=FakeCore(app)
            target=Mock(return_value=("t1c","/fabricated/core.sock"))
            env={**ENV,OPT_IN:app}
            payload={"hook_event_name":"UserPromptSubmit","session_id":"test-session",
                     "prompt":"Assignment: ENG-101\nPrivate task text, see ENG-999"}
            result=hook_output(payload,app,environ=env,target=target,run=core)
            c=core.labels[CONTEXT]
            self.assertEqual(core.labels[LABEL],c+":ENG-101")
            context=result["hookSpecificOutput"]["additionalContext"]
            self.assertIn("No reporting helper call",context)
            self.assertNotIn("ENG-999",context)
            self.assertNotIn("Private task text",context)
            writes=[a[3] for a in core.calls if a[1]=="label"]
            self.assertEqual(writes,[CONTEXT+"="+c,LABEL+"="+c+":ENG-101"])
            # Same assignment on a new prompt, then a different one, and none.
            for ticket in ("ENG-101","ENG-102","none"):
                before=core.labels[CONTEXT]
                result=hook_output({**payload,"prompt":"Assignment: "+ticket+"\nTask"},
                                   app,environ=env,target=target,run=core)
                self.assertNotEqual(core.labels[CONTEXT],before)
                self.assertEqual(core.labels[LABEL],core.labels[CONTEXT]+":"+ticket)
                self.assertIn("automatically confirmed",result["hookSpecificOutput"]["additionalContext"])

    def test_first_line_only_and_ambiguity_never_guesses(self):
        payload={"hook_event_name":"UserPromptSubmit","session_id":"session"}
        for prompt,expected in [
            ("Assignment: ENG-101\nENG-999",("explicit","ENG-101")),
            ("\r\nAssignment: none\r\nTask",("explicit","none")),
            ("Assignment: unknown",("unknown",None)),
            ("Assignment: ENG-101 ENG-102",("invalid",None)),
            ("Assignment: ENG-101; echo bad",("invalid",None)),
            ("Assignment: $(unsafe)",("invalid",None)),
            ("Assignment: ENG-101 ",("invalid",None)),
            ("Please work on ENG-101",("absent",None)),
            ("Read an example:\nAssignment: ENG-101",("absent",None)),
            ("> Assignment: ENG-101",("absent",None)),
            ("    Assignment: ENG-101",("absent",None)),
            ("```\nAssignment: ENG-101\n```",("absent",None))]:
            self.assertEqual(declaration({**payload,"prompt":prompt}),expected)
        self.assertEqual(declaration({"hook_event_name":"SessionStart","prompt":"Assignment: ENG-101"}),("absent",None))
        core=FakeCore()
        target=Mock(return_value=("t1c","/fabricated/core.sock"))
        hook_output({**payload,"prompt":"Assignment: ENG-101"},"codex",environ=ENV,target=target,run=core)
        old=core.labels[LABEL]
        for prompt in ("Assignment: unknown","Assignment: ENG-101 ENG-102","See ENG-999"):
            marker=core.labels[CONTEXT]
            result=hook_output({**payload,"prompt":prompt},"codex",environ=ENV,target=target,run=core)
            self.assertNotEqual(core.labels[CONTEXT],marker)
            self.assertEqual(core.labels[LABEL],old)
            self.assertNotIn("automatically confirmed",result["hookSpecificOutput"]["additionalContext"])

    def test_subagent_or_compaction_event_does_not_change_labels(self):
        core=FakeCore()
        target=Mock(return_value=("t1c","/fabricated/core.sock"))
        event={"hook_event_name":"UserPromptSubmit","session_id":"session","prompt":"Assignment: ENG-101"}
        for payload in ({**event,"agent_id":"nested"}, {**event,"agent_transcript_path":"/private/nested"},
                        {"hook_event_name":"SessionStart","session_id":"session","source":"compact"}):
            self.assertEqual(hook_output(payload,"codex",environ=ENV,target=target,run=core),{})
        self.assertEqual(core.calls,[])
        target.assert_not_called()

    def test_explicit_declaration_never_confirms_failed_native_write(self):
        target=Mock(return_value=("t1c","/fabricated/core.sock"))
        core=FakeCore()
        def denied(argv,**kwargs):
            if argv[1]=="label" and argv[3].startswith(LABEL+"="):
                raise subprocess.CalledProcessError(5,argv)
            return core(argv,**kwargs)
        result=hook_output({"hook_event_name":"UserPromptSubmit","session_id":"s","prompt":"Assignment: ENG-101"},
                           "codex",environ=ENV,target=target,run=denied)
        self.assertIn("could not confirm",result["hookSpecificOutput"]["additionalContext"])
        self.assertNotIn(LABEL,core.labels)
        self.assertIn(CONTEXT,core.labels)

    def test_target_pins_own_local_socket_and_fails_closed(self):
        sock = Mock(return_value=SimpleNamespace(st_mode=stat.S_IFSOCK, st_uid=1000))
        with patch.object(os, "getuid", return_value=1000, create=True):
            self.assertEqual(self_target("codex", ENV, stat_socket=sock), ("t1c", "/fabricated/core.sock"))
            for change in ({OPT_IN:"claude-code"}, {"HC_TERMINAL_ID":"other/t1"}, {"HC_TERMINAL_ID":"t1;bad"},
                           {"HC_SCOPE":"bad scope"}, {"HC_SOCKET":"/other.sock"}, {"HC_TERMINAL_SOCKET":"relative.sock"}):
                sock.reset_mock()
                with self.assertRaises(ValueError):
                    self_target("codex", {**ENV, **change}, stat_socket=sock)
                sock.assert_not_called()
            for kind,uid in ((stat.S_IFREG,1000),(stat.S_IFSOCK,2000),(stat.S_IFLNK,1000)):
                with self.assertRaises(ValueError):
                    self_target("codex", ENV, stat_socket=Mock(return_value=SimpleNamespace(st_mode=kind,st_uid=uid)))

    def test_own_agent_explicit_assignment_survives_approval_turns(self):
        for app in ("codex", "claude-code"):
            core = FakeCore(app)
            env = {**ENV, OPT_IN: app}
            target = Mock(return_value=("t1c", "/fabricated/core.sock"))
            marker = begin_context("session", app, environ=env, run=core, target=target)
            before = core.turn
            self.assertEqual(report_self("ENG-101", app, marker, environ=env, run=core, target=target), marker)
            self.assertGreater(core.turn, before)
            self.assertEqual(core.labels[LABEL], marker + ":ENG-101")
            self.assertTrue(all(e["HC_SOCKET"] == "/fabricated/core.sock" for e in core.envs))
            self.assertNotIn("HC_SOCKET",env)
            for bad_app, address, state in (("other","t1c","working"),(app,"t2","working"),(app,"t1c","error")):
                bad = FakeCore(bad_app, address, state, labels={CONTEXT:marker})
                with self.assertRaises(ValueError):
                    report_self("ENG-101",app,marker,environ=env,run=bad,target=target)
                self.assertEqual(len(bad.calls),1)

    def test_followup_rotates_context_and_rejects_old_writer(self):
        target = Mock(return_value=("t1c", "/fabricated/core.sock"))
        core = FakeCore()
        first = begin_context("same-session","codex",environ=ENV,run=core,target=target)
        report_self("ENG-101","codex",first,environ=ENV,run=core,target=target)
        second = begin_context("same-session","codex",environ=ENV,run=core,target=target)
        self.assertNotEqual(first,second)
        self.assertEqual(core.labels[LABEL],first+":ENG-101")
        with self.assertRaises(ValueError):
            report_self("ENG-999","codex",first,environ=ENV,run=core,target=target)
        self.assertEqual(core.labels[LABEL],first+":ENG-101")
        report_self("ENG-102","codex",second,environ=ENV,run=core,target=target)
        self.assertEqual(core.labels[LABEL],second+":ENG-102")
        third = begin_context("new-session","codex",environ=ENV,run=core,target=target)
        self.assertNotEqual(second.split(":")[2],third.split(":")[2])
        report_self("none","codex",third,environ=ENV,run=core,target=target)
        self.assertEqual(core.labels[LABEL],third+":none")
        report_self(None,"codex",third,environ=ENV,run=core,target=target)
        self.assertNotIn(LABEL,core.labels)
        self.assertEqual(core.labels[CONTEXT],third)
        self.assertEqual(core.labels["unrelated"],"keep")

    def test_replaced_context_is_not_confirmed_after_write(self):
        target=Mock(return_value=("t1c","/fabricated/core.sock"))
        core=FakeCore()
        marker=begin_context("session","codex",environ=ENV,run=core,target=target)
        newer=begin_context("session","codex",environ=ENV,run=core,target=target)
        core.labels[CONTEXT]=marker
        def concurrent(argv, **kwargs):
            result=core(argv,**kwargs)
            if argv[1]=="label": core.labels[CONTEXT]=newer
            return result
        with self.assertRaises(ValueError):
            report_self("ENG-101","codex",marker,environ=ENV,run=concurrent,target=target)
        self.assertEqual(core.labels[CONTEXT],newer)
        self.assertEqual(core.labels[LABEL],marker+":ENG-101")
        with self.assertRaises(ValueError):
            report_self("ENG-101","codex",marker,environ=ENV,run=core,target=target,now=int(marker.split(":")[-1]))

    def test_config_merge_preserves_hooks_permissions_and_other_config(self):
        existing={"permissions":{"deny":["Bash(unsafe-command)"]},
                  "hooks":{"SessionStart":[{"hooks":[{"type":"command","command":"existing command"}]}],
                           "PermissionRequest":[{"hooks":[{"type":"command","command":"approval hook"}]}]}}
        original=copy.deepcopy(existing)
        for app in ("codex","claude-code"):
            params={"executable":"/usr/bin/python3", "hook":"/path with spaces/assignment_hook.py"}
            new=merged_config(existing,app,**params)
            self.assertEqual(existing,original)
            self.assertEqual(new["permissions"],original["permissions"])
            self.assertEqual(new["hooks"]["PermissionRequest"],original["hooks"]["PermissionRequest"])
            self.assertEqual(new["hooks"]["SessionStart"][0],original["hooks"]["SessionStart"][0])
            self.assertEqual(merged_config(new,app,**params),new)
            for event in EVENTS:
                handler=new["hooks"][event][-1]["hooks"][0]
                self.assertEqual(handler["timeout"],12)
                self.assertIn("'/path with spaces/assignment_hook.py'",handler["command"])
            with tempfile.TemporaryDirectory() as temp:
                output=Path(temp)/"new.json"
                write_candidate(output,existing,app,**params)
                self.assertEqual(load_config(output),new)
                with self.assertRaises(FileExistsError):
                    write_candidate(output,existing,app,**params)
                self.assertEqual(load_config(output),new)
                duplicate=Path(temp)/"dup.json"
                duplicate.write_text('{"hooks":{},"hooks":{}}')
                with self.assertRaises(ValueError):
                    load_config(duplicate)

    def test_cli_without_opt_in_returns_empty_success(self):
        env=dict(os.environ)
        env.pop(OPT_IN,None)
        command=[sys.executable,str(Path(__file__).resolve().parents[1]/"scripts"/"assignment_hook.py"),"--agent","codex"]
        completed=subprocess.run(command,input=b"invalid arbitrary payload",capture_output=True,env=env,timeout=5)
        self.assertEqual(completed.returncode,0)
        self.assertEqual(json.loads(completed.stdout),{})
        self.assertEqual(completed.stderr,b"")


if __name__=="__main__":
    unittest.main()
