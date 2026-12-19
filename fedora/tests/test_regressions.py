"""Regression tests from Kiki's self-audit (kiki-self-upgrade.md §3).

Run:  KIKI_HOME=/tmp/kt-reg python3 fedora/tests/test_regressions.py
Every failure listed in the audit becomes a named case here (audit P1-4).
"""
import os
import sys
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("KIKI_HOME", tempfile.mkdtemp(prefix="kt-reg-"))
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from kikid import commands, config, prompt, store, tools  # noqa: E402


class TestMemoryReadBack(unittest.TestCase):
    """T5/T6/T9 — memory writes need read-back + provenance (P0-5)."""

    def test_remember_returns_readback_with_provenance(self):
        out = store.memory_remember("people", "crush", "Ishika", source="chat 2026-12-19")
        self.assertIn("SAVED & VERIFIED", out)
        self.assertIn("Ishika", out)
        self.assertIn("2026", out)

    def test_recall_one_line(self):
        store.memory_remember("people", "crush", "Ishika")
        out = tools.dispatch("kiki_memory", {"action": "list", "category": "people",
                                             "key": "crush"})
        self.assertIn("Ishika", out)
        self.assertNotIn("profile", out.lower().replace("people", ""))

    def test_conflict_never_silently_overwrites(self):
        store.memory_remember("people", "crush", "Ishika")
        out = store.memory_remember("people", "crush", "someone else")
        self.assertIn("CONFLICT", out)
        self.assertEqual(store.memory_all()["people"]["crush"], "Ishika")

    def test_replace_overwrites_explicitly(self):
        store.memory_remember("people", "crush", "Ishika")
        out = store.memory_remember("people", "crush", "new", replace=True)
        self.assertIn("SAVED & VERIFIED", out)

    def test_forget_verified_by_readback(self):
        store.memory_remember("people", "crush", "Ishika")
        out = store.memory_forget("people", "crush")
        self.assertIn("FORGOTTEN & VERIFIED", out)
        out = tools.dispatch("kiki_memory", {"action": "list", "category": "people",
                                             "key": "crush"})
        self.assertIn("not saved", out)


class TestWorkflowAtomicity(unittest.TestCase):
    """T12/T1 — structured steps, fail-stop, last_tested_at (P0-3/P0-7)."""

    def test_prose_steps_rejected(self):
        out = store.workflow_add("essay", ["x" * 300])
        self.assertTrue(out.startswith("FAILED"))
        self.assertIn("ATOMIC", out)

    def test_failed_step_stops_run(self):
        with mock.patch.object(tools.UI, "push", lambda *a: None):
            tools.dispatch("save_keyword", {"keyword": "boom", "steps": [
                "say first", "run false", "say never"]})
            with mock.patch("kikid.brain.chat",
                            side_effect=AssertionError("AI called on plain step")):
                out = commands.try_command("boom")
        self.assertIn("Step 1", out)
        self.assertIn("🛑 stopped at step 2", out)
        self.assertNotIn("never", out)

    def test_offline_steps_never_touch_ai(self):
        with mock.patch.object(tools.UI, "push", lambda *a: None):
            tools.dispatch("save_keyword", {"keyword": "calm", "steps": [
                {"say": "one"}, {"say": "two"}]})
            with mock.patch("kikid.brain.chat",
                            side_effect=AssertionError("AI called!")):
                out = commands.try_command("calm")
        self.assertIn("2/2", out)

    def test_last_tested_at_stamped_on_run(self):
        with mock.patch.object(tools.UI, "push", lambda *a: None):
            tools.dispatch("save_keyword", {"keyword": "tt", "steps": ["say x"]})
            commands.try_command("tt")
        wf = store.workflow_match("tt")
        self.assertIsNotNone(wf.get("last_tested_at"))


class TestVerificationLanguage(unittest.TestCase):
    """T9 — success words only with same-turn evidence (P0-1)."""

    def test_focus_reports_verification_or_failure(self):
        with mock.patch("kikid.shell.focus_window", return_value=True), \
             mock.patch("kikid.shell.foreground",
                        return_value={"id": "42", "title": "Agent Mode", "app": "brave"}):
            out = tools.dispatch("focus_window", {"window_id": "42"})
        self.assertIn("VERIFIED", out)

    def test_focus_never_blindly_claims(self):
        with mock.patch("kikid.shell.focus_window", return_value=True), \
             mock.patch("kikid.shell.foreground",
                        return_value={"id": "99", "title": "other"}):
            out = tools.dispatch("focus_window", {"window_id": "42"})
        self.assertNotIn("Focused window 42.", out)

    def test_open_app_verified_or_attempted(self):
        with mock.patch("kikid.shell.open_app", return_value=True), \
             mock.patch("kikid.shell.list_apps", return_value=["Firefox"]), \
             mock.patch("kikid.shell.windows",
                        return_value=[{"app": "firefox", "title": "Mozilla"}]), \
             mock.patch.object(tools.UI, "push", lambda *a: None):
            out = tools.dispatch("open_app", {"app": "firefox"})
        self.assertIn("VERIFIED", out)

    def test_gates_present_in_prompt(self):
        p = prompt.system_prompt()
        for needle in ("VERIFICATION & TRUTH GATES", "UNVERIFIED SUCCESS WORDS",
                       "should be on your screen", "ATOMIC", "ONE line"):
            self.assertIn(needle, p)


class TestWorkspacePlace(unittest.TestCase):
    """The place I tell — bg routing target (feature)."""

    def test_workspace_set_and_off(self):
        with mock.patch.object(tools.UI, "push", lambda *a: None):
            r = commands.try_command("kaam workspace 3 pe karo")
        self.assertIn("workspace 3", r)
        self.assertEqual(config.load().get("bg_workspace"), 2)
        r = commands.try_command("workspace")
        self.assertIn("workspace 3", r)


class TestActivityLog(unittest.TestCase):
    """T-P1-3 — 'why did you do that?' answers from the log."""

    def test_actions_are_logged(self):
        with mock.patch.object(tools.UI, "push", lambda *a: None):
            tools.dispatch("save_keyword", {"keyword": "lg", "steps": ["say hi"]})
        out = tools.dispatch("why")
        self.assertIn("save_keyword", out)


if __name__ == "__main__":
    unittest.main(verbosity=2)
