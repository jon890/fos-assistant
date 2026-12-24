"""fos-ctx가 평가에 순번과 종료 수를, 모든 Control Plane 턴에 모델 왕복을 보내는지 검사한다.

왕복 기록의 계약은 `hermes/plugins/fos-ctx/README.md` 의 「모델 왕복을 보낸다」 다. 서명 확인 값은 backend 의
`ModelTraceEndpointTest.VECTOR_SIG` 와 같다. 한쪽을 바꾸면 두 쪽을 함께 고친다.
"""

import hashlib
import hmac
import json
import os
import sys
import time
from types import SimpleNamespace
from unittest.mock import patch

import test_fos_ctx as base
from test_run_trace import FakeControlPlane


ROOT = "fos-quality-00000000-0000-4000-8000-000000000001-00000000-0000-4000-8000-000000000002"
ORDINARY = "fos-00000000-0000-4000-8000-000000000003"
QUALITY_PATH = "/internal/hermes/quality-model-calls"
TRACE_PATH = "/internal/hermes/model-trace"
# backend `ModelTraceEndpointTest.VECTOR_SIG` 와 같은 값이다. key 는 도구 판정 확인 값과 같다.
TRACE_VECTOR_SIG = "7e58dafa1750ee8d8083f262b6334d0422ec68d26cfb12d92ccd5749905cb3ce"
TRACE_FIELDS = {"kind", "root_session_id", "session_id", "turn_id", "request_id", "sequence", "started_at",
                "ended_at", "duration_ms", "input_tokens", "output_tokens", "cache_read_tokens",
                "reasoning_tokens", "cache_write_tokens", "describe_calls", "expected", "sig"}


def vector_record():
    return {"kind": "model_call", "root_session_id": base.POLICY_VECTOR_ROOT, "session_id": base.POLICY_VECTOR_SESSION,
            "turn_id": "a" * 64, "request_id": "b" * 64, "sequence": 2, "started_at": 1765000000000,
            "ended_at": 1765000001500, "duration_ms": 1500, "input_tokens": 1200, "output_tokens": 80,
            "cache_read_tokens": 0, "reasoning_tokens": 30, "cache_write_tokens": 0, "describe_calls": 1,
            "expected": None}


class ModelCallsTest(base.PluginFixture):

    def setUp(self):
        super().setUp()
        self.model_calls = sys.modules[self.plugin.__name__ + ".model_calls"]

    def hermes(self, server, context, child, fork=None):
        fork = fork or SimpleNamespace(origin="")
        modules = {
            "agent.delegation_context": SimpleNamespace(is_delegated_child_context=lambda: child.active),
            "agent.turn_facade": SimpleNamespace(detached_fork_origin=lambda: fork.origin),
            "gateway.session_context": SimpleNamespace(get_session_env=lambda name: context.get(name, "")),
        }
        return patch.dict(os.environ, {"FOS_CTX_POLICY_URL": server.policy_url}), patch.dict(sys.modules, modules)

    def trace_records(self, server, count):
        """비동기로 오는 왕복 기록을 `count` 개까지 기다려 모은다."""
        deadline = time.monotonic() + 5
        records = []
        while time.monotonic() < deadline:
            records = [record for path, body in zip(server.paths, server.bodies) if path == TRACE_PATH
                       for record in body["records"]]
            if len(records) >= count:
                break
            server.received.clear()
            server.received.wait(0.2)
        return records

    def api(self, session, turn, request, **overrides):
        kwargs = {"session_id": session, "turn_id": turn, "api_request_id": request, "started_at": 1000.0,
                  "ended_at": 1001.25, "api_duration": 1.25, "provider": "anthropic", "api_mode": "anthropic_messages",
                  "usage": {"input_tokens": 200, "prompt_tokens": 1200, "output_tokens": 30, "cache_read_tokens": 1000,
                            "cache_write_tokens": 0},
                  "response": "저장하면 안 되는 글"}
        kwargs.update(overrides)
        self.plugin.post_api_request(**kwargs)

    def test_marked_root_native_child_and_follow_up_report_distinct_turns(self):
        """평가 턴의 집계는 예전대로 순번과 종료 수를 동기로 보내고, 평가가 아닌 턴은 집계로 보내지 않는다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ROOT}
        child = SimpleNamespace(active=False)
        env, modules = self.hermes(server, context, child)
        with env, modules:
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="one", response="저장하면 안 되는 글")
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="two")
            self.plugin.post_api_request(session_id=ROOT, turn_id="turn", api_request_id="one")
            self.plugin.on_session_end(session_id=ROOT, turn_id="turn")

            child.active = True
            context["HERMES_SESSION_ID"] = "registered-child"
            self.plugin.post_api_request(session_id="registered-child", turn_id="child-turn", api_request_id="one")
            self.plugin.on_session_end(session_id="registered-child", turn_id="child-turn")
            child.active = False
            self.plugin.post_api_request(session_id=ROOT, turn_id="later", api_request_id="one")
            self.plugin.on_session_end(session_id=ROOT, turn_id="later")

            context["HERMES_SESSION_CHAT_ID"] = ORDINARY
            self.plugin.post_api_request(session_id=ORDINARY, turn_id="ordinary", api_request_id="one")
            self.plugin.on_session_end(session_id=ORDINARY, turn_id="ordinary")

        bodies = [body for path, body in zip(server.paths, server.bodies) if path == QUALITY_PATH]
        self.assertEqual([body["sequence"] for body in bodies], [1, 2, 1, 0, 1, 0, 1, 0])
        self.assertEqual(bodies[0], bodies[2])
        self.assertEqual([body["expected"] for body in bodies if body["sequence"] == 0], [2, 1, 1])
        self.assertEqual(bodies[4]["root_session_id"], ROOT)
        self.assertEqual(bodies[4]["session_id"], "registered-child")
        self.assertEqual(bodies[6]["turn_id"], hashlib.sha256(b"later").hexdigest())
        self.assertNotIn("저장하면 안 되는 글", str(bodies))

    def test_three_tools_then_answer_sends_four_round_trips_and_end(self):
        """도구 세 번 뒤 답한 턴은 왕복 넷과 예상 수 4 인 종료 표식을 보낸다. 같은 요청이 다시 와도 한 번만 보낸다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ORDINARY}
        env, modules = self.hermes(server, context, SimpleNamespace(active=False))
        with env, modules:
            started = time.monotonic()
            for index, request in enumerate(["r1", "r2", "r3", "r2", "r4"]):
                self.api(ORDINARY, "turn", request, started_at=1000.0 + index)
            self.plugin.on_session_end(session_id=ORDINARY, turn_id="turn")
            elapsed = time.monotonic() - started
            records = self.trace_records(server, 5)

        self.assertLess(elapsed, 0.5, "hook 이 전송을 기다리면 안 된다")
        self.assertNotIn(QUALITY_PATH, server.paths, "평가가 아닌 턴은 집계로 보내지 않는다")
        calls = [r for r in records if r["kind"] == "model_call"]
        ends = [r for r in records if r["kind"] == "model_turn_end"]
        self.assertEqual([r["sequence"] for r in calls], [1, 2, 3, 4])
        self.assertEqual(len({r["request_id"] for r in calls}), 4)
        self.assertEqual(len(ends), 1)
        self.assertEqual(ends[0]["expected"], 4)
        self.assertIsNone(ends[0]["request_id"])
        for record in records:
            self.assertEqual(set(record), TRACE_FIELDS)
            self.assertEqual(record["root_session_id"], ORDINARY)
            self.assertEqual(record["session_id"], ORDINARY)
            self.assertEqual(record["turn_id"], hashlib.sha256(b"turn").hexdigest())
            unsigned = {key: value for key, value in record.items() if key != "sig"}
            self.assertEqual(record["sig"], self.model_calls.sign_record(base.VECTOR_KEY, unsigned))
        first = calls[0]
        self.assertEqual((first["started_at"], first["duration_ms"], first["ended_at"]), (1_000_000, 1250, 1_001_250))
        self.assertEqual((first["input_tokens"], first["output_tokens"], first["cache_read_tokens"]), (1200, 30, 1000))
        self.assertNotIn("저장하면 안 되는 글", json.dumps(server.bodies, ensure_ascii=False))
        self.assertEqual(server.headers[0]["Authorization"], "Bearer " + base.FAKE_MCP_CREDENTIAL)

    def test_round_trip_carries_reasoning_cache_write_and_describe_calls(self):
        """왕복 기록에 추론 토큰, 캐시 쓰기 토큰, 그 응답이 부른 도구 설명 읽기 수를 담고 도구 인자는 담지 않는다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ORDINARY}
        env, modules = self.hermes(server, context, SimpleNamespace(active=False))
        tool = lambda name: SimpleNamespace(name=name, arguments='{"q": "저장하면 안 되는 인자"}')
        described = SimpleNamespace(tool_calls=[tool("tool_describe"), tool("terminal"), tool("tool_describe")])
        with env, modules:
            self.api(ORDINARY, "turn", "r1", assistant_message=described,
                     usage={"prompt_tokens": 1200, "output_tokens": 90, "cache_read_tokens": 0, "cache_write_tokens": 700,
                            "reasoning_tokens": 60})
            self.api(ORDINARY, "turn", "r2", assistant_message=SimpleNamespace(tool_calls=None))
            self.api(ORDINARY, "turn", "r3", usage=None)
            records = self.trace_records(server, 3)

        fields = ("reasoning_tokens", "cache_write_tokens", "describe_calls")
        self.assertEqual([tuple(r[name] for name in fields) for r in records],
                         [(60, 700, 2), (None, 0, 0), (None, None, None)])
        self.assertNotIn("저장하면 안 되는 인자", json.dumps(server.bodies, ensure_ascii=False))

    def test_native_child_reports_its_own_session_under_the_root(self):
        """Hermes 하위 에이전트의 왕복은 루트와 함께 자식 session 으로 보낸다. 압축으로 바뀐 session 은 원래 루트로 보낸다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": "compressed-1",
                   "HERMES_SESSION_ID": "child-session"}
        child = SimpleNamespace(active=True)
        env, modules = self.hermes(server, context, child)
        with env, modules, patch.dict(os.environ, {"HERMES_HOME": self.tmp.name}):
            self.api("child-session", "child-turn", "c1")
            self.plugin.on_session_end(session_id="child-session", turn_id="child-turn")
            records = self.trace_records(server, 2)

        self.assertEqual({(r["root_session_id"], r["session_id"]) for r in records}, {(base.VECTOR_ROOT, "child-session")})

    def test_sessions_outside_control_plane_send_nothing(self):
        """API 로 들어오지 않았거나 Control Plane 이 만들지 않은 session 은 왕복을 보내지 않는다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        for context in ({"HERMES_SESSION_PLATFORM": "cli", "HERMES_SESSION_CHAT_ID": ORDINARY},
                        {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": "dashboard-chat"}):
            env, modules = self.hermes(server, context, SimpleNamespace(active=False))
            with env, modules, patch.dict(os.environ, {"HERMES_HOME": self.tmp.name}):
                self.api("dashboard-chat", "outside", "x1")
                self.plugin.on_session_end(session_id="dashboard-chat", turn_id="outside")
        time.sleep(0.8)
        self.assertEqual(server.bodies, [])

    def test_background_review_after_the_answer_sends_nothing(self):
        """답이 끝난 뒤 같은 session 으로 도는 되돌아보기의 호출과 종료는 보내지 않고, 다음 답은 다시 보낸다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ROOT}
        fork = SimpleNamespace(origin="")
        env, modules = self.hermes(server, context, SimpleNamespace(active=False), fork)
        with env, modules:
            for turn, origin in [("answer", ""), ("review", "background_review"), ("next", "")]:
                fork.origin = origin
                self.api(ROOT, turn, turn + "-1")
                self.plugin.on_session_end(session_id=ROOT, turn_id=turn)
            records = self.trace_records(server, 4)

        turns = [hashlib.sha256(name).hexdigest() for name in (b"answer", b"answer", b"next", b"next")]
        self.assertEqual([r["turn_id"] for r in records], turns)
        tallies = [body["turn_id"] for path, body in zip(server.paths, server.bodies) if path == QUALITY_PATH]
        self.assertEqual(tallies, turns, "평가 집계에도 되돌아보기를 넣지 않는다")

    def test_other_fork_keeps_reporting(self):
        """되돌아보기가 아닌 다른 포크의 호출은 지금처럼 보낸다."""
        server = FakeControlPlane()
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ORDINARY}
        env, modules = self.hermes(server, context, SimpleNamespace(active=False),
                                   SimpleNamespace(origin="side_question"))
        with env, modules:
            self.api(ORDINARY, "side", "s1")
            self.assertEqual(len(self.trace_records(server, 1)), 1)

    def test_failed_delivery_does_not_reach_the_hook(self):
        """Control Plane 이 거절해도 hook 은 예외 없이 바로 돌아간다."""
        server = FakeControlPlane(status=500)
        self.addCleanup(server.close)
        context = {"HERMES_SESSION_PLATFORM": "api_server", "HERMES_SESSION_CHAT_ID": ORDINARY}
        env, modules = self.hermes(server, context, SimpleNamespace(active=False))
        with env, modules:
            self.api(ORDINARY, "rejected", "r1")
            self.plugin.on_session_end(session_id=ORDINARY, turn_id="rejected")
            self.assertEqual(len(self.trace_records(server, 2)), 2)

    def test_signature_matches_backend_vector(self):
        """왕복 기록의 서명이 backend 테스트와 같은 확인 값을 낸다."""
        self.assertEqual(self.model_calls.sign_record(base.POLICY_VECTOR_KEY, vector_record()), TRACE_VECTOR_SIG)
        message = "\n".join(["v1-model-trace", "model_call", base.POLICY_VECTOR_ROOT, base.POLICY_VECTOR_SESSION,
                             "a" * 64, "b" * 64, "2", "1765000000000", "1765000001500", "1500", "1200", "80", "0",
                             "30", "0", "1", ""])
        expected = hmac.new(base.POLICY_VECTOR_KEY.encode(), message.encode(), hashlib.sha256).hexdigest()
        self.assertEqual(TRACE_VECTOR_SIG, expected)


class CacheReadTest(base.PluginFixture):
    """캐시 읽기 0 은 확인한 공급자와 API 모드에서만 0 으로 보내고, 나머지는 모름으로 보낸다(설계 DECISION3)."""

    def setUp(self):
        super().setUp()
        module = sys.modules[self.plugin.__name__ + ".model_calls"]
        self.cache = lambda usage, provider, mode: module._tokens(
            usage, "cache_read_tokens", provider, mode, module.ZERO_CACHE_READ_ROUTES)

    def test_anthropic_messages_miss_and_hit(self):
        """Anthropic Messages 의 미적중 응답(캐시 읽기 0)은 0, 적중 응답은 읽은 토큰 수다."""
        miss = {"input_tokens": 1200, "prompt_tokens": 1200, "output_tokens": 40, "cache_read_tokens": 0}
        hit = {"input_tokens": 200, "prompt_tokens": 1200, "output_tokens": 40, "cache_read_tokens": 1000}
        self.assertEqual(self.cache(miss, "anthropic", "anthropic_messages"), 0)
        self.assertEqual(self.cache(hit, "anthropic", "anthropic_messages"), 1000)

    def test_openai_codex_responses_miss_and_hit(self):
        """OpenAI Codex Responses 의 미적중 응답(`cached_tokens` 0)은 0, 적중 응답은 읽은 토큰 수다."""
        miss = {"input_tokens": 1500, "prompt_tokens": 1500, "output_tokens": 40, "cache_read_tokens": 0}
        hit = {"input_tokens": 476, "prompt_tokens": 1500, "output_tokens": 40, "cache_read_tokens": 1024}
        self.assertEqual(self.cache(miss, "openai-codex", "codex_responses"), 0)
        self.assertEqual(self.cache(hit, " OpenAI-Codex ", "codex_responses"), 1024)

    def test_other_routes_report_zero_as_unknown(self):
        """중계 공급자와 확인하지 않은 조합의 0, 사용량이 없는 응답은 모름이다. 양수는 어느 조합이든 보낸다."""
        zero = {"prompt_tokens": 900, "output_tokens": 10, "cache_read_tokens": 0}
        for provider, mode in [("openrouter", "anthropic_messages"), ("openrouter", "chat_completions"),
                               ("anthropic", "chat_completions"), ("openai-codex", "chat_completions"), (None, None)]:
            with self.subTest(provider=provider, mode=mode):
                self.assertIsNone(self.cache(zero, provider, mode))
        self.assertEqual(self.cache({"cache_read_tokens": 7}, "openrouter", "chat_completions"), 7)
        self.assertIsNone(self.cache(None, "anthropic", "anthropic_messages"))
        self.assertIsNone(self.cache({"cache_read_tokens": "0"}, "anthropic", "anthropic_messages"))

    def test_reasoning_and_cache_write_trust_zero_on_their_own_routes(self):
        """추론 0 은 OpenAI Responses 에서만, 캐시 쓰기 0 은 Anthropic Messages 에서만 0 이고 나머지는 모름이다."""
        module = sys.modules[self.plugin.__name__ + ".model_calls"]
        zero = {"reasoning_tokens": 0, "cache_write_tokens": 0}
        for name, routes, trusted in [("reasoning_tokens", module.ZERO_REASONING_ROUTES, "openai-codex"),
                                      ("cache_write_tokens", module.ZERO_CACHE_WRITE_ROUTES, "anthropic")]:
            for provider, mode in [("anthropic", "anthropic_messages"), ("openai-codex", "codex_responses"),
                                   ("openrouter", "anthropic_messages")]:
                with self.subTest(name=name, provider=provider):
                    self.assertEqual(module._tokens(zero, name, provider, mode, routes), 0 if provider == trusted else None)
