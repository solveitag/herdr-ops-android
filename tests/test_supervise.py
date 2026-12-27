import pathlib
import socket
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "bridge"))
import supervise


class StartupTests(unittest.TestCase):
    def test_validate_existing_home_and_explicit_flags(self):
        with tempfile.TemporaryDirectory() as home:
            options = supervise.startup_options(["--trusted-device", "--home", home, "--port", "18765"])
            self.assertEqual(options.home, pathlib.Path(home))
            self.assertFalse(options.enable_approvals)
            self.assertFalse(options.enable_terminal_view)
        for flags in (["--home", "relative", "--trusted-device"],
                      ["--demo", "--trusted-device", "--enable-approvals"],
                      ["--demo", "--trusted-device", "--enable-terminal-control"],
                      ["--demo", "--trusted-device", "--port", "80"],
                      ["--demo", "--trusted-device", "--unexpected"]):
            with self.subTest(flags=flags), self.assertRaises(SystemExit):
                supervise.startup_options(flags)

    def test_existing_listener_is_not_adopted_or_signaled(self):
        with patch.object(supervise, "other_bridge_present", return_value=False), \
                patch.object(supervise, "listener_present", return_value=True), \
                patch.object(supervise.subprocess, "Popen") as spawn, \
                patch.object(supervise.signal, "signal"):
            self.assertEqual(supervise.supervise(["--trusted-device", "--demo"], 18765), 1)
            spawn.assert_not_called()

    def test_loopback_listener_probe_observes_without_claiming_identity(self):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
            server.bind(("127.0.0.1", 0))
            server.listen()
            self.assertTrue(supervise.listener_present(server.getsockname()[1]))

    def test_conflicting_lock_cannot_launch(self):
        with patch.object(sys, "argv", ["supervise.py", "--", "--trusted-device", "--demo"]), \
                patch.object(supervise, "owner_lock", side_effect=supervise.StartupConflict("Already owned.")), \
                patch.object(supervise, "supervise") as run:
            self.assertEqual(supervise.main(), 1)
            run.assert_not_called()

    def test_scope_lock_rejects_second_owner_but_allows_demo(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory)
            with supervise.scope_lock(path, False):
                with self.assertRaises(supervise.StartupConflict):
                    with supervise.scope_lock(path, False):
                        self.fail("Duplicate live owner acquired lock")
                with supervise.scope_lock(path, True):
                    pass
            with supervise.scope_lock(path, False):
                pass

    def test_detected_legacy_bridge_prevents_child_launch(self):
        with patch.object(supervise, "other_bridge_present", return_value=True), \
                patch.object(supervise, "listener_present") as listener, \
                patch.object(supervise.subprocess, "Popen") as spawn, \
                patch.object(supervise.signal, "signal"):
            self.assertEqual(supervise.supervise(["--trusted-device", "--demo"], 18765, True), 1)
            listener.assert_not_called()
            spawn.assert_not_called()

    def test_root_cannot_launch_supervisor(self):
        with patch.object(supervise.os, "getuid", return_value=0), \
                self.assertRaises(supervise.StartupConflict):
            with supervise.owner_lock(False):
                self.fail("Root must not acquire a lock")


if __name__ == "__main__":
    unittest.main()
