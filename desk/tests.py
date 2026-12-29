#!/usr/bin/env python3
"""Tests for desk.py. Run: python3 tests.py

These run anywhere, including Linux and CI, because they use the mock platform.
They do not touch a real screen and never call the network.
"""

import json
import os
import sys
import tempfile
import unittest

os.environ.setdefault("DESK_HOME", tempfile.mkdtemp(prefix="desk-tests-"))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import desk  # noqa: E402


class PngTests(unittest.TestCase):
    def test_round_trip(self):
        rows = [bytes([255, 0, 0, 0, 255, 0]), bytes([0, 0, 255, 10, 20, 30])]
        blob = desk.png_bytes(2, 2, rows)
        self.assertTrue(blob.startswith(b"\x89PNG"))
        w, h, back = desk.png_to_rgb(blob)
        self.assertEqual((w, h), (2, 2))
        self.assertEqual(back, rows)

    def test_downscale_halves(self):
        rows = [bytes([10, 10, 10] * 4) for _ in range(4)]
        w, h, out = desk.downscale(rows, 4, 4, 2)
        self.assertEqual((w, h), (2, 2))
        self.assertEqual(out[0], bytes([10, 10, 10] * 2))

    def test_digest_changes_with_pixels(self):
        a = [bytes([1, 2, 3] * 4)] * 4
        b = [bytes([1, 2, 4] * 4)] * 4
        self.assertNotEqual(desk.frame_digest(a), desk.frame_digest(b))


class GrammarTests(unittest.TestCase):
    def test_scroll_direction(self):
        self.assertEqual(desk.parse_local("scroll down")["dy"], -600)
        self.assertEqual(desk.parse_local("scroll up 300")["dy"], 300)
        self.assertEqual(desk.parse_local("down")["dy"], -600)

    def test_type_keeps_text_verbatim(self):
        self.assertEqual(desk.parse_local('type hello "world"')["text"], 'hello "world"')

    def test_click_is_an_element_not_a_coordinate(self):
        action = desk.parse_local("click Save")
        self.assertEqual(action["target"], {"kind": "element", "name": "Save"})

    def test_unknown_needs_a_model(self):
        self.assertIsNone(desk.parse_local("write a summary of this page and email it"))

    def test_wait_and_stop(self):
        self.assertEqual(desk.parse_local("wait 2.5")["seconds"], 2.5)
        self.assertEqual(desk.parse_local("stop")["type"], "stop")


class TargetTests(unittest.TestCase):
    def test_point_refused_by_default(self):
        platform = desk.MockPlatform()
        with self.assertRaises(desk.TargetError):
            desk.resolve_target({"kind": "point", "x": 10, "y": 10}, platform, {})

    def test_point_allowed_when_configured(self):
        platform = desk.MockPlatform()
        x, y, label = desk.resolve_target({"kind": "point", "x": 10, "y": 20},
                                          platform, {"allow_points": True})
        self.assertEqual((x, y, label), (10, 20, "point"))

    def test_missing_element_is_a_refusal(self):
        platform = desk.MockPlatform()
        with self.assertRaises(desk.TargetError):
            desk.resolve_target({"kind": "element", "name": "Nope"}, platform, {})

    def test_element_resolves_from_mock_table(self):
        platform = desk.MockPlatform()
        x, y, label = desk.resolve_target({"kind": "element", "name": "Save"},
                                          platform, {"_mock_elements": {"Save": (30, 40)}})
        self.assertEqual((x, y), (30, 40))
        self.assertTrue(label.startswith("element:"))


class SafetyTests(unittest.TestCase):
    def frame(self, title="Notepad", process="notepad.exe"):
        return desk.Frame(2, 2, [bytes(6), bytes(6)], title=title, process=process)

    def test_credential_process_blocked(self):
        decision = desk.check_safety({"type": "click", "target": {"kind": "element", "name": "Save"}},
                                     self.frame(process="1Password.exe"), {})
        self.assertFalse(decision.allowed)

    def test_credential_title_blocked(self):
        decision = desk.check_safety({"type": "click", "target": {"kind": "element", "name": "Save"}},
                                     self.frame(title="Chase - net banking"), {})
        self.assertFalse(decision.allowed)

    def test_delete_in_finnish_needs_confirmation(self):
        # This is the exact class of bug both big clones shipped: an English-only list.
        for word in ["Poista", "Slet", "Ta bort", "Usuń", "Löschen", "Supprimer"]:
            decision = desk.check_safety({"type": "click",
                                          "target": {"kind": "element", "name": word}},
                                         self.frame(), {})
            self.assertTrue(decision.needs_confirm, word)

    def test_payment_needs_confirmation(self):
        decision = desk.check_safety({"type": "click",
                                      "target": {"kind": "element", "name": "Pay now"}},
                                     self.frame(), {})
        self.assertTrue(decision.needs_confirm)

    def test_action_without_target_refused(self):
        decision = desk.check_safety({"type": "click"}, self.frame(), {})
        self.assertFalse(decision.allowed)

    def test_frame_from_credential_window_is_not_sendable(self):
        ok, why = desk.frame_sendable(self.frame(process="KeePassXC.exe"), {})
        self.assertFalse(ok)
        self.assertIn("never leaves", why)


class QuotaTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="desk-quota-")
        self.path = os.path.join(self.tmp, "quota.json")

    def test_cap_stops_calls(self):
        q = desk.QuotaGuard({"daily_cap": 2, "requests_per_minute": 99}, path=self.path)
        q.record(now=1000.0)
        q.record(now=1000.0)
        with self.assertRaises(desk.QuotaError) as ctx:
            q.check(now=1000.0)
        self.assertIn("Daily cap", str(ctx.exception))

    def test_rate_limit(self):
        q = desk.QuotaGuard({"daily_cap": 99, "requests_per_minute": 2}, path=self.path)
        q.record(now=5000.0)
        q.record(now=5001.0)
        with self.assertRaises(desk.QuotaError) as ctx:
            q.check(now=5002.0)
        self.assertIn("Rate limit", str(ctx.exception))
        q.check(now=5062.0)  # a minute later is fine again

    def test_state_survives_reload(self):
        q = desk.QuotaGuard({"daily_cap": 5}, path=self.path)
        q.record(now=1234.0)
        again = desk.QuotaGuard({"daily_cap": 5}, path=self.path)
        self.assertEqual(again.state["count"], 1)


class ModelJsonTests(unittest.TestCase):
    def test_plain(self):
        obj = desk.parse_model_json('{"say":"x","action":{"type":"done","summary":"y"}}')
        self.assertEqual(obj["action"]["type"], "done")

    def test_fenced(self):
        obj = desk.parse_model_json('```json\n{"say":"x","action":{"type":"wait","seconds":1}}\n```')
        self.assertEqual(obj["action"]["type"], "wait")

    def test_garbage(self):
        with self.assertRaises(desk.GeminiError):
            desk.parse_model_json("I cannot do that.")


class LoopTests(unittest.TestCase):
    def setUp(self):
        self.platform = desk.MockPlatform()
        self.cfg = {"_mock_elements": {"Save": (100, 100)}, "daily_cap": 5}

    def test_verified_click_then_done(self):
        planner = desk.ScriptedPlanner([
            {"say": "clicking Save", "expect": "the file saves",
             "action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"say": "finished", "action": {"type": "done", "summary": "saved"}},
        ])
        steps = desk.run_task(self.platform, planner, "save the file", self.cfg, out=lambda *_: None)
        self.assertEqual([s.status for s in steps], ["verified", "done"])
        self.assertEqual(self.platform.actions[0][0], "click")

    def test_unchanged_screen_is_not_reported_as_done(self):
        class Frozen(desk.MockPlatform):
            def click(self, x, y, button="left", count=1):
                self.actions.append(("click", x, y))
                return desk.ActionResult(True, "clicked")   # no digest change
        planner = desk.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"action": {"type": "done", "summary": "saved"}},
        ])
        steps = desk.run_task(Frozen(), planner, "save", self.cfg, out=lambda *_: None)
        self.assertEqual(steps[0].status, "unchanged")
        self.assertIn("not reported as done", steps[0].note)

    def test_confirmation_declined_stops_the_run(self):
        planner = desk.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Delete"}}},
            {"action": {"type": "done", "summary": "deleted"}},
        ])
        steps = desk.run_task(self.platform, planner, "delete it", self.cfg,
                              confirm=lambda prompt: (False, "declined"),
                              out=lambda *_: None)
        self.assertEqual(steps[0].status, "refused")
        self.assertEqual(self.platform.actions, [])

    def test_credential_window_stops_before_any_step(self):
        platform = desk.MockPlatform()
        platform.window_title = "Bitwarden"
        planner = desk.ScriptedPlanner([{"action": {"type": "done", "summary": "x"}}])
        steps = desk.run_task(platform, planner, "do something", self.cfg, out=lambda *_: None)
        self.assertEqual(steps[0].status, "refused")
        self.assertEqual(platform.actions, [])

    def test_dry_run_executes_nothing(self):
        planner = desk.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"action": {"type": "done", "summary": "x"}},
        ])
        steps = desk.run_task(self.platform, planner, "save", self.cfg, out=lambda *_: None,
                              dry_run=True)
        self.assertEqual(steps[0].status, "planned")
        self.assertEqual(self.platform.actions, [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
