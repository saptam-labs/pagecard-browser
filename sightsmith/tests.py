#!/usr/bin/env python3
"""Tests for sightsmith.py. Run: python3 tests.py

Everything here runs anywhere, including Linux and CI: the platform is mocked, the
providers are driven through a fake transport, and nothing touches a real screen or
the network.
"""

import io
import json
import os
import sys
import tempfile
import unittest
import urllib.error

os.environ.setdefault("SIGHTSMITH_HOME", tempfile.mkdtemp(prefix="sightsmith-tests-"))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import sightsmith as ss  # noqa: E402


# ---------------------------------------------------------------- fakes
class FakeResponse(object):
    def __init__(self, payload):
        self.payload = payload

    def read(self):
        return json.dumps(self.payload).encode("utf-8")

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeTransport(object):
    """Stands in for urllib.request.urlopen and records what was sent."""

    def __init__(self, replies):
        self.replies = list(replies)
        self.requests = []

    def __call__(self, req, timeout=None):
        self.requests.append({"url": req.full_url, "headers": dict(req.headers),
                              "body": json.loads(req.data.decode("utf-8"))})
        reply = self.replies.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return FakeResponse(reply)

    def last_body(self):
        return self.requests[-1]["body"]


def http_error(code, body):
    return urllib.error.HTTPError("https://example.invalid", code, "err", {},
                                  io.BytesIO(body.encode("utf-8")))


def budget():
    path = os.path.join(tempfile.mkdtemp(prefix="sightsmith-budget-"), "b.json")
    return ss.Budget({"daily_budget": 50, "requests_per_minute": 50}, path=path)


# ---------------------------------------------------------------- pixels
class PngTests(unittest.TestCase):
    def test_round_trip(self):
        rows = [bytes([255, 0, 0, 0, 255, 0]), bytes([0, 0, 255, 10, 20, 30])]
        blob = ss.png_bytes(2, 2, rows)
        self.assertTrue(blob.startswith(b"\x89PNG"))
        w, h, back = ss.png_to_rgb(blob)
        self.assertEqual((w, h), (2, 2))
        self.assertEqual(back, rows)

    def test_downscale_halves(self):
        rows = [bytes([10, 10, 10] * 4) for _ in range(4)]
        w, h, out = ss.downscale(rows, 4, 4, 2)
        self.assertEqual((w, h), (2, 2))
        self.assertEqual(out[0], bytes([10, 10, 10] * 2))


class ChangeDetectionTests(unittest.TestCase):
    """The clone bug: faint changes were reported as '0 changes detected'."""

    def frame(self, rows, w=40, h=40):
        return ss.Frame(w, h, rows, title="t", process="p")

    def white(self, w=40, h=40):
        return [bytes([255, 255, 255] * w) for _ in range(h)]

    def test_identical_frames_do_not_count(self):
        rows = self.white()
        changed, ratio = ss.screen_changed(self.frame(rows), self.frame(rows))
        self.assertFalse(changed)
        self.assertEqual(ratio, 0.0)

    def test_faint_grey_stroke_counts(self):
        before = self.white()
        after = [bytes([234, 234, 234] * 40) for _ in range(40)]
        changed, ratio = ss.screen_changed(self.frame(before), self.frame(after))
        self.assertTrue(changed, "a light grey change must register")
        self.assertGreater(ratio, 0.5)

    def test_single_pixel_is_below_the_threshold(self):
        before = self.white()
        after = list(before)
        after[0] = bytes([0, 0, 0]) + before[0][3:]
        changed, _ = ss.screen_changed(self.frame(before), self.frame(after))
        self.assertFalse(changed)

    def test_size_change_counts_as_changed(self):
        changed, _ = ss.screen_changed(self.frame(self.white()), self.frame(self.white(20, 20), 20, 20))
        self.assertTrue(changed)

    def test_region_check_follows_the_click(self):
        before = self.white()
        after = [bytes([255, 255, 255] * 40) for _ in range(40)]
        after[20] = bytes([0, 0, 0] * 40)
        changed, _ = ss.region_changed(self.frame(before), self.frame(after), 20, 20)
        self.assertTrue(changed)
        changed_far, _ = ss.region_changed(self.frame(before), self.frame(after), 20, 39, radius=3)
        self.assertFalse(changed_far)


# ---------------------------------------------------------------- actions
class ValidationTests(unittest.TestCase):
    frame = ss.Frame(100, 100, [bytes(300) for _ in range(100)])

    def ok(self, action):
        return ss.validate_action(action, self.frame)

    def test_click_with_element(self):
        self.assertTrue(self.ok({"type": "click", "target": {"kind": "element", "name": "Save"}})[0])

    def test_unknown_action(self):
        self.assertFalse(self.ok({"type": "screenshot_everything"})[0])

    def test_element_without_name(self):
        self.assertFalse(self.ok({"type": "click", "target": {"kind": "element", "name": " "}})[0])

    def test_point_outside_capture(self):
        ok, why = self.ok({"type": "click", "target": {"kind": "point", "x": 900, "y": 10}})
        self.assertFalse(ok)
        self.assertIn("outside", why)

    def test_long_text_is_refused_not_truncated(self):
        ok, why = self.ok({"type": "type", "text": "x" * 4001})
        self.assertFalse(ok)
        self.assertIn("4000", why)

    def test_control_characters_refused(self):
        self.assertFalse(self.ok({"type": "type", "text": "hi\x00there"})[0])

    def test_bad_combo(self):
        self.assertFalse(self.ok({"type": "key", "combo": "ctrl+; drop table"})[0])

    def test_wait_bounds(self):
        self.assertFalse(self.ok({"type": "wait", "seconds": 90})[0])
        self.assertTrue(self.ok({"type": "wait", "seconds": 1.5})[0])

    def test_done_needs_summary(self):
        self.assertFalse(self.ok({"type": "done", "summary": ""})[0])


class GrammarTests(unittest.TestCase):
    def test_scroll_direction(self):
        self.assertEqual(ss.parse_local("scroll down")["dy"], -600)
        self.assertEqual(ss.parse_local("scroll up 300")["dy"], 300)

    def test_type_keeps_text_verbatim(self):
        self.assertEqual(ss.parse_local('type hello "world"')["text"], 'hello "world"')

    def test_click_is_an_element(self):
        self.assertEqual(ss.parse_local("click Save")["target"],
                         {"kind": "element", "name": "Save"})

    def test_unknown_needs_a_model(self):
        self.assertIsNone(ss.parse_local("write a summary of this page and email it"))


class TargetTests(unittest.TestCase):
    def setUp(self):
        self.platform = ss.MockPlatform()

    def test_point_refused_by_default(self):
        with self.assertRaises(ss.TargetError):
            ss.resolve_target({"kind": "point", "x": 10, "y": 10}, self.platform, {})

    def test_point_allowed_when_configured(self):
        x, y, label = ss.resolve_target({"kind": "point", "x": 10, "y": 20},
                                        self.platform, {"allow_points": True})
        self.assertEqual((x, y, label), (10, 20, "point"))

    def test_missing_element_is_a_refusal(self):
        with self.assertRaises(ss.TargetError):
            ss.resolve_target({"kind": "element", "name": "Nope"}, self.platform, {})

    def test_element_resolves_from_mock_table(self):
        x, y, label = ss.resolve_target({"kind": "element", "name": "Save"}, self.platform,
                                        {"_mock_elements": {"Save": (30, 40)}})
        self.assertEqual((x, y), (30, 40))


class SafetyTests(unittest.TestCase):
    def frame(self, title="Notepad", process="notepad.exe"):
        return ss.Frame(2, 2, [bytes(6), bytes(6)], title=title, process=process)

    def test_credential_process_blocked(self):
        decision = ss.check_safety({"type": "click", "target": {"kind": "element", "name": "Save"}},
                                   self.frame(process="1Password.exe"), {})
        self.assertFalse(decision.allowed)

    def test_banking_title_blocked(self):
        decision = ss.check_safety({"type": "click", "target": {"kind": "element", "name": "Save"}},
                                   self.frame(title="Chase - net banking"), {})
        self.assertFalse(decision.allowed)

    def test_delete_in_many_languages_needs_confirmation(self):
        for word in ["Delete", "Poista", "Slet", "Ta bort", "Usuń", "Löschen", "Supprimer",
                     "Eliminar", "Cancella", "Verwijderen", "Удалить", "削除", "हटाएं"]:
            decision = ss.check_safety({"type": "click",
                                        "target": {"kind": "element", "name": word}},
                                       self.frame(), {})
            self.assertTrue(decision.needs_confirm, word)

    def test_payment_needs_confirmation(self):
        decision = ss.check_safety({"type": "click",
                                    "target": {"kind": "element", "name": "Pay now"}},
                                   self.frame(), {})
        self.assertTrue(decision.needs_confirm)

    def test_credential_window_is_never_sendable(self):
        ok, why = ss.frame_sendable(self.frame(process="KeePassXC.exe"), {})
        self.assertFalse(ok)
        self.assertIn("never leaves", why)


# ---------------------------------------------------------------- providers
class GeminiProviderTests(unittest.TestCase):
    def reply(self):
        return {"candidates": [{"content": {"parts": [{"text": '{"say":"x","action":{"type":"done","summary":"y"}}'}]}}]}

    def test_request_shape_and_parse(self):
        transport = FakeTransport([self.reply()])
        provider = ss.GeminiProvider({"api_key": "k", "model": "m"}, budget=budget(),
                                     opener=transport)
        text = provider.complete("sys", "do it", b"\x89PNG")
        self.assertIn("done", text)
        body = transport.last_body()
        self.assertEqual(body["contents"][0]["parts"][1]["inline_data"]["mime_type"], "image/png")
        self.assertIn("x-goog-api-key", {k.lower(): v for k, v in transport.requests[0]["headers"].items()})

    def test_rate_limit_is_shown_with_the_provider_message(self):
        body = '{"error":{"message":"Quota exceeded for free tier","status":"RESOURCE_EXHAUSTED"}}'
        transport = FakeTransport([http_error(429, body) for _ in range(3)])
        provider = ss.GeminiProvider({"api_key": "k", "model": "m"}, budget=budget(),
                                     opener=transport, sleep=lambda s: None)
        with self.assertRaises(ss.ProviderError) as ctx:
            provider.complete("sys", "do it")
        self.assertIn("Quota exceeded", str(ctx.exception))
        self.assertIn("429", str(ctx.exception))
        self.assertEqual(len(transport.requests), 3, "a 429 should be retried, then reported")

    def test_missing_key(self):
        provider = ss.GeminiProvider({"model": "m"}, budget=budget(),
                                     opener=FakeTransport([]))
        with self.assertRaises(ss.ProviderError) as ctx:
            provider.check()
        self.assertIn("GEMINI_API_KEY", str(ctx.exception))


class OpenAIProviderTests(unittest.TestCase):
    def test_request_shape_and_parse(self):
        transport = FakeTransport([{"choices": [{"message": {"content": '{"say":"a","action":{"type":"wait","seconds":1}}'}}]}])
        provider = ss.OpenAICompatProvider(
            {"api_key": "k", "model": "gpt", "base_url": "https://api.example.com/v1"},
            budget=budget(), opener=transport)
        text = provider.complete("sys", "do it", b"\x89PNG")
        self.assertIn("wait", text)
        body = transport.last_body()
        self.assertEqual(body["model"], "gpt")
        self.assertTrue(body["messages"][1]["content"][1]["image_url"]["url"].startswith("data:image/png;base64,"))

    def test_local_server_needs_no_key(self):
        provider = ss.OpenAICompatProvider(
            {"model": "llama", "base_url": "http://127.0.0.1:8080/v1"},
            budget=budget(), opener=FakeTransport([]))
        self.assertTrue(provider.check())


class AnthropicProviderTests(unittest.TestCase):
    def test_request_shape_and_parse(self):
        transport = FakeTransport([{"content": [{"type": "text", "text": '{"say":"a","action":{"type":"done","summary":"z"}}'}]}])
        provider = ss.AnthropicProvider({"api_key": "k", "model": "claude"}, budget=budget(),
                                        opener=transport)
        text = provider.complete("sys", "do it", b"\x89PNG")
        self.assertIn("done", text)
        body = transport.last_body()
        self.assertEqual(body["messages"][0]["content"][0]["type"], "image")
        headers = {k.lower(): v for k, v in transport.requests[0]["headers"].items()}
        self.assertEqual(headers.get("anthropic-version"), "2023-06-01")


class ProviderRegistryTests(unittest.TestCase):
    def test_three_adapters_are_shipped(self):
        self.assertEqual(sorted(ss.PROVIDERS), ["anthropic", "gemini", "openai"])

    def test_every_provider_states_its_privacy_line(self):
        for name, cls in ss.PROVIDERS.items():
            self.assertTrue(cls.privacy.strip(), name)
            self.assertLess(len(cls.privacy), 320, "%s line is too long to read" % name)

    def test_unknown_provider(self):
        with self.assertRaises(ss.ProviderError):
            ss.make_provider({"provider": "nope"})

    def test_payload_printing_hides_image_bytes(self):
        payload = {"contents": [{"parts": [{"inline_data": {"data": "A" * 500}}]}]}
        shown = json.dumps(ss._redact_payload(payload))
        self.assertIn("<500 bytes>", shown)
        self.assertNotIn("A" * 100, shown)


class BudgetTests(unittest.TestCase):
    def test_cap_stops_calls(self):
        path = os.path.join(tempfile.mkdtemp(prefix="ss-b-"), "b.json")
        b = ss.Budget({"daily_budget": 2, "requests_per_minute": 99}, path=path)
        b.record(now=1000.0)
        b.record(now=1000.0)
        with self.assertRaises(ss.BudgetError):
            b.check(now=1000.0)

    def test_rate_limit(self):
        path = os.path.join(tempfile.mkdtemp(prefix="ss-b-"), "b.json")
        b = ss.Budget({"daily_budget": 99, "requests_per_minute": 2}, path=path)
        b.record(now=5000.0)
        b.record(now=5001.0)
        with self.assertRaises(ss.BudgetError):
            b.check(now=5002.0)
        b.check(now=5062.0)


# ---------------------------------------------------------------- loop
class LoopTests(unittest.TestCase):
    def setUp(self):
        self.platform = ss.MockPlatform()
        self.cfg = {"_mock_elements": {"Save": (100, 100)}}

    def test_verified_click_then_done(self):
        planner = ss.ScriptedPlanner([
            {"say": "clicking Save", "expect": "saved",
             "action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"say": "finished", "action": {"type": "done", "summary": "saved"}},
        ])
        steps = ss.run_task(self.platform, planner, "save", self.cfg, out=lambda *_: None)
        self.assertEqual([s.status for s in steps], ["verified", "done"])

    def test_unchanged_screen_is_not_reported_as_done(self):
        class Frozen(ss.MockPlatform):
            def click(self, x, y, button="left", count=1):
                self.actions.append(("click", x, y))
                return ss.ActionResult(True, "clicked")
        planner = ss.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"action": {"type": "done", "summary": "saved"}},
        ])
        steps = ss.run_task(Frozen(), planner, "save", self.cfg, out=lambda *_: None)
        self.assertEqual(steps[0].status, "unchanged")
        self.assertIn("not reported as done", steps[0].note)

    def test_declined_confirmation_stops_the_run(self):
        planner = ss.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Delete"}}},
            {"action": {"type": "done", "summary": "deleted"}},
        ])
        steps = ss.run_task(self.platform, planner, "delete it", self.cfg,
                            confirm=lambda prompt: (False, "declined"), out=lambda *_: None)
        self.assertEqual(steps[0].status, "refused")
        self.assertEqual(self.platform.actions, [])

    def test_credential_window_stops_before_any_step(self):
        platform = ss.MockPlatform()
        platform.window_title = "Bitwarden"
        planner = ss.ScriptedPlanner([{"action": {"type": "done", "summary": "x"}}])
        steps = ss.run_task(platform, planner, "do something", self.cfg, out=lambda *_: None)
        self.assertEqual(steps[0].status, "refused")
        self.assertEqual(platform.actions, [])

    def test_dry_run_executes_nothing(self):
        planner = ss.ScriptedPlanner([
            {"action": {"type": "click", "target": {"kind": "element", "name": "Save"}}},
            {"action": {"type": "done", "summary": "x"}},
        ])
        steps = ss.run_task(self.platform, planner, "save", self.cfg, out=lambda *_: None,
                            dry_run=True)
        self.assertEqual(steps[0].status, "planned")
        self.assertEqual(self.platform.actions, [])

    def test_repeating_the_same_step_stops_the_run(self):
        same = {"action": {"type": "click", "target": {"kind": "element", "name": "Save"}}}
        planner = ss.ScriptedPlanner([dict(same) for _ in range(6)])
        steps = ss.run_task(self.platform, planner, "save", self.cfg, out=lambda *_: None,
                            max_steps=8)
        self.assertEqual(steps[-1].status, "refused")
        self.assertIn("three times", steps[-1].note)

    def test_a_provider_error_ends_the_run_with_the_message(self):
        class Failing(object):
            def step(self, task, frame, history):
                raise ss.ProviderError("HTTP 429 from gemini: quota")
        steps = ss.run_task(self.platform, Failing(), "x", self.cfg, out=lambda *_: None)
        self.assertEqual(steps[-1].status, "failed")
        self.assertIn("429", steps[-1].note)

    def test_bad_action_is_refused_and_the_run_continues(self):
        planner = ss.ScriptedPlanner([
            {"action": {"type": "teleport"}},
            {"action": {"type": "done", "summary": "gave up"}},
        ])
        steps = ss.run_task(self.platform, planner, "x", self.cfg, out=lambda *_: None)
        self.assertEqual([s.status for s in steps], ["refused", "done"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
