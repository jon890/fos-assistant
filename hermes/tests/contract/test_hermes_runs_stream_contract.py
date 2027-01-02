"""실제 SSE transport를 실행해 공유 합성 fixture와 대조한다.

끝난 실행에 처음 연결하면 보관분을 모두 보내고 스트림을 닫는다. Control Plane 이 끝난 실행의 종료 사건을
다시 읽는 경로가 이 동작에 기댄다(hermes-upgrade 설계 「결과 칸 채우기」). `render` 가 그 장면을 만든다.
"""

import ast
import contextlib
import asyncio
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing, nullcontext, suppress
import contextvars
import json
import logging
import os
import sys
from pathlib import Path
import sqlite3
import tempfile
import threading
from types import ModuleType, SimpleNamespace
from typing import Any, Dict, Iterator, Optional
import unittest
from unittest.mock import patch

import shared_path  # noqa: F401
import hermes_contract as contract


@unittest.skipUnless(os.environ.get("HERMES_SOURCE"), "HERMES_SOURCE가 없어 SSE source 검사를 건너뛴다")
class RunsStreamContractTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        source = Path(os.environ["HERMES_SOURCE"])
        namespace = dict(asyncio=asyncio, deque=deque, suppress=suppress, json=json,
            Any=Any, Dict=Dict, Optional=Optional, logger=logging.getLogger("runs-contract"),
            time=SimpleNamespace(time=lambda: 3.0))
        selections = {
            "gateway/platforms/api_server_runs.py": {
                "_RunStream", "_run_event", "_handle_run_events",
                "_RUN_STREAM_SUBSCRIBER_OVERFLOW", "_RUN_STREAM_WRITE_TIMEOUT"},
            "gateway/platforms/api_server.py": {"_sse_frame"},
        }
        for relative, names in selections.items():
            tree = ast.parse((source / relative).read_bytes())
            nodes = [node for node in tree.body if getattr(node, "name", None) in names
                or isinstance(node, ast.Assign) and any(
                    isinstance(target, ast.Name) and target.id in names for target in node.targets)]
            exec(compile(ast.Module(body=nodes, type_ignores=[]), relative, "exec"), namespace)
        self.namespace = namespace

    async def render(self, samples, *, backlog_limit=None):
        stream = self.namespace["_RunStream"]()
        if backlog_limit is not None:
            stream.backlog = deque(maxlen=backlog_limit)
        for sample in samples:
            stream.put_nowait({key: value for key, value in sample.items() if key != "seq"})
        stream.put_nowait(None)
        frames = []

        class Response:
            def __init__(self, **kwargs):
                pass

            async def prepare(self, request):
                pass

            async def write(self, frame):
                frames.append(frame.decode())

        self.namespace["web"] = SimpleNamespace(StreamResponse=Response)
        owner = SimpleNamespace(_check_run_auth=lambda request, **kwargs: None,
            _request_owns_run=lambda request, run_id: True,
            _run_streams={"fixture-run": stream}, _sse_headers=lambda request: {},
            _release_run_owner_if_forgotten=lambda run_id: None)
        request = SimpleNamespace(match_info={"run_id": "fixture-run"}, headers={}, query={})
        api = SimpleNamespace(_sse_frame=self.namespace["_sse_frame"])
        await self.namespace["_handle_run_events"](owner, request, _api_server=api)
        self.assertFalse(stream.subscribers)
        return frames

    async def test_actual_transport_assigns_ids_and_sequence_to_fixture_events(self):
        fixture = Path(__file__).resolve().parents[3] / (
            "backend/core/src/testFixtures/resources/hermes/%s/events.sse" % contract.HERMES_VERSION)
        samples = []
        for frame in fixture.read_text().split("\n\n"):
            data = [line for line in frame.splitlines() if line.startswith("data:")]
            self.assertLessEqual(len(data), 1, "각 합성 사건은 빈 줄로 구분해야 한다")
            if data:
                samples.append(json.loads(data[0][5:]))
        frames = await self.render(samples)
        self.assertEqual(": open\n\n", frames[0])
        self.assertEqual(": stream closed\n\n", frames[-1])
        for sequence, (frame, sample) in enumerate(zip(frames[1:-1], samples, strict=True)):
            lines = frame.splitlines()
            self.assertEqual("id: " + str(sequence), lines[0])
            self.assertEqual(sample, json.loads(lines[1][5:]))

    async def test_first_subscription_can_receive_unsequenced_truncation_notice(self):
        samples = [{"event": "message.delta", "run_id": "fixture-run", "timestamp": 1, "delta": "앞"},
                   {"event": "run.completed", "run_id": "fixture-run", "timestamp": 2, "output": "답"}]
        frames = await self.render(samples, backlog_limit=2)
        notice = json.loads(frames[1].splitlines()[0][5:])
        self.assertEqual({"event": "replay.truncated", "run_id": "fixture-run", "timestamp": 3.0,
                          "oldest_retained_seq": 1}, notice)
        self.assertTrue(frames[2].startswith("id: 1\n"))


@unittest.skipUnless(os.environ.get("HERMES_SOURCE"), "고정 Hermes 소스가 필요하다")
class HermesModelCallsContractTest(unittest.TestCase):
    def parse(self, relative):
        return ast.parse((Path(os.environ["HERMES_SOURCE"]) / relative).read_bytes())

    def test_scope_follows_api_binding_compression_and_native_child_context(self):
        source = Path(os.environ["HERMES_SOURCE"])
        plugin = Path(__file__).resolve().parents[2] / "plugins" / "fos-ctx"
        context = ModuleType("gateway.session_context")
        delegation = ModuleType("agent.delegation_context")
        for module in (context, delegation):
            filename = source / (module.__name__.replace(".", "/") + ".py")
            exec(compile(filename.read_bytes(), str(filename), "exec"), vars(module))

        # 되돌아보기 턴의 포크 표시다. 모듈 전체는 의존이 많아 표시를 붙이고 읽는 정의만 올린다
        facade = ModuleType("agent.turn_facade")
        facade_tree = self.parse("agent/turn_facade.py")
        marks = [n for n in facade_tree.body
                 if isinstance(n, ast.FunctionDef) and n.name in {"detached_fork_origin", "bind_detached_fork_origin"}
                 or isinstance(n, ast.AnnAssign) and getattr(n.target, "id", None) == "_FORK_ORIGIN"]
        self.assertEqual(len(marks), 3, "포크 표시의 정의가 바뀌었다")
        vars(facade).update(ContextVar=contextvars.ContextVar, contextmanager=contextlib.contextmanager, Iterator=Iterator)
        exec(compile(ast.Module(body=marks, type_ignores=[]), "turn_facade.py", "exec"), vars(facade))

        api = self.parse("gateway/platforms/api_server.py")
        bind = next(n for n in ast.walk(api) if isinstance(n, ast.FunctionDef) and n.name == "_bind_api_server_session")
        execution = self.parse("gateway/platforms/api_server_runs.py")
        run = next(n for n in execution.body if isinstance(n, ast.FunctionDef) and n.name == "_run_agent_sync")
        bind_call = next(n for n in ast.walk(run) if isinstance(n, ast.Call)
            and isinstance(n.func, ast.Attribute) and n.func.attr == "_bind_api_server_session")
        bind_turn = compile(ast.Expression(body=bind_call), "api_server_runs.py", "eval")

        child_tree = self.parse("agent/subagents/child_run.py")
        child_runner = next(n for n in ast.walk(child_tree) if isinstance(n, ast.FunctionDef)
            and n.name == "_run_with_thread_capture")
        submit_child = next(n.value for n in ast.walk(child_tree) if isinstance(n, ast.Assign)
            and any(isinstance(target, ast.Name) and target.id == "future" for target in n.targets)
            and any(isinstance(arg, ast.Name) and arg.id == child_runner.name for arg in getattr(n.value, "args", ())))
        submit = compile(ast.Expression(body=submit_child), "child_run.py", "eval")
        # 자식 실행 함수가 부르는 같은 모듈의 함수다. execute_code 커널의 주인 session 을 처음 값으로 고정한다
        owner = next(n for n in ast.walk(child_tree) if isinstance(n, ast.FunctionDef) and n.name == "_kernel_owner_session_id")

        with tempfile.TemporaryDirectory() as directory, ThreadPoolExecutor(max_workers=1) as executor:
            modules = {
                context.__name__: context,
                delegation.__name__: delegation,
                facade.__name__: facade,
                "hermes_constants": SimpleNamespace(get_hermes_home=lambda: Path(directory)),
                "agent.subagents.routes": SimpleNamespace(child_profile_scope=lambda agent: nullcontext()),
            }
            with patch.dict(sys.modules, modules), patch.dict(os.environ):
                root = "fos-quality-00000000-0000-4000-8000-000000000001-00000000-0000-4000-8000-000000000002"
                rotated = "compressed-after-first-turn"
                with closing(sqlite3.connect(Path(directory) / "state.db")) as db, db:
                    db.execute("CREATE TABLE sessions (id TEXT PRIMARY KEY, parent_session_id TEXT)")
                    db.executemany("INSERT INTO sessions VALUES (?, ?)", [(root, None), (rotated, root)])

                namespace = {}
                exec(compile((plugin / "context.py").read_bytes(), "fos-ctx/context.py", "exec"), namespace)
                functions = ast.parse((plugin / "model_calls.py").read_bytes()).body
                scope = next(n for n in functions if isinstance(n, ast.FunctionDef) and n.name == "_scope")
                session_scope = next(n for n in functions if isinstance(n, ast.FunctionDef) and n.name == "_session_scope")
                prefixes = [n for n in functions if isinstance(n, ast.Assign) and any(
                    isinstance(target, ast.Name) and target.id in {"PREFIX", "CONTROL_PLANE_PREFIX"} for target in n.targets)]
                diagnostics = ast.parse((plugin / "model_diagnostics.py").read_bytes()).body
                turn_key = next(n for n in diagnostics if isinstance(n, ast.FunctionDef) and n.name == "_turn_key")
                namespace.update(Any=object, contextlib=contextlib)
                exec(compile(ast.Module(body=[bind, *prefixes, session_scope, scope, turn_key, owner, child_runner], type_ignores=[]),
                             "model-calls-contract", "exec"), namespace)
                scope_of = namespace[scope.name]
                trace_scope_of = namespace[session_scope.name]
                rpc = SimpleNamespace(_bind_api_server_session=namespace[bind.name],
                    child_task_id="delegate-task", relay_text=None)
                namespace.update(self=rpc, executor=executor, contextvars=contextvars, threading=threading,
                    worker_thread_holder={}, user_message="테스트", resume={})

                ordinary = "fos-00000000-0000-4000-8000-000000000003"
                for session, expected in [(ordinary, None), (root, (root, root)), (rotated, (root, root))]:
                    with self.subTest(session=session):
                        namespace.update(session_id=session, run=SimpleNamespace(
                            approval_session_key="run-fixture", request_profile="eval", session_history_delivery=True))
                        tokens = eval(bind_turn, namespace)
                        try:
                            self.assertEqual(context.get_session_env("HERMES_SESSION_PLATFORM"), "api_server")
                            self.assertEqual(context.get_session_env("HERMES_SESSION_CHAT_ID"), session)
                            self.assertFalse(delegation.is_delegated_child_context())
                            self.assertEqual(scope_of(session), expected)
                            traced = (root, root) if session != ordinary else (ordinary, ordinary)
                            self.assertEqual(trace_scope_of(session), traced)
                            with facade.bind_detached_fork_origin("background_review"):
                                self.assertIsNone(trace_scope_of(session), "되돌아보기 턴은 보내지 않는다")
                                self.assertIsNone(namespace["_turn_key"]("turn", "api_server"), "되돌아보기 오류를 진단하지 않는다")
                            self.assertIsNotNone(namespace["_turn_key"]("turn", "api_server"))
                            child = SimpleNamespace(session_id="registered-child")
                            child.run_conversation = lambda **_: (
                                delegation.is_delegated_child_context(), scope_of(child.session_id))
                            namespace["child"] = child
                            expected_child = None if expected is None else (root, child.session_id)
                            self.assertEqual(eval(submit, namespace).result(timeout=2), (True, expected_child))
                            self.assertEqual(context.get_session_env("HERMES_SESSION_ID"), session)
                        finally:
                            context.clear_session_vars(tokens)
                self.assertIsNone(scope_of(root))

    def test_background_review_turn_runs_under_its_fork_origin(self):
        """되돌아보기 agent 가 이름을 background_review 로 받고, 턴 전체가 그 포크 표시 안에서 도는지 본다."""
        review = self.parse("agent/background_review.py")
        builder = next(n for n in ast.walk(review) if isinstance(n, ast.FunctionDef) and any(
            isinstance(c, ast.Assign) and ast.unparse(c) == "review_agent._turn_origin = write_origin" for c in ast.walk(n)))
        named = builder.args.args + builder.args.kwonlyargs
        padding = [None] * (len(builder.args.args) - len(builder.args.defaults))
        defaults = dict(zip([arg.arg for arg in named], [*padding, *builder.args.defaults, *builder.args.kw_defaults]))
        self.assertEqual(ast.unparse(defaults["write_origin"]), "'background_review'")
        fork_kwargs = next(n for n in review.body if isinstance(n, ast.FunctionDef) and n.name == "_fork_init_kwargs")
        self.assertTrue(any(isinstance(node, ast.Dict) and any(isinstance(k, ast.Constant) and k.value == "platform"
                            and ast.unparse(v) == "agent.platform" for k, v in zip(node.keys, node.values))
                            for node in ast.walk(fork_kwargs)), "되돌아보기는 부모 플랫폼을 이어받는다")

        facade = self.parse("agent/turn_facade.py")
        scopes = [n for n in ast.walk(facade) if isinstance(n, ast.With) and any(
            ast.unparse(item.context_expr) == "bind_detached_fork_origin(getattr(self, '_turn_origin', None) or '')"
            for item in n.items)]
        self.assertEqual(len(scopes), 1)
        self.assertTrue(any(isinstance(c, ast.Call) and getattr(c.func, "id", None) == "run_conversation"
                            for c in ast.walk(scopes[0])), "두 hook 을 부르는 턴이 포크 표시 밖에서 돈다")

    def test_cache_read_zero_is_trusted_only_for_routes_whose_responses_report_it(self):
        """실제 Hermes 사용량 요약에 공급자 응답을 넣어, 확인한 조합의 미적중은 0 이고 나머지 0 은 모름인지 본다."""
        source = Path(os.environ["HERMES_SOURCE"])
        stubs = {
            "agent.model_metadata": SimpleNamespace(fetch_endpoint_model_metadata=None, fetch_model_metadata=None,
                                                    strip_codex_context_variant_suffix=None),
            "agent.reasoning_effort": SimpleNamespace(GPT62_MODEL_IDS=()),
            "utils": SimpleNamespace(base_url_host_matches=None, base_url_hostname=None, base_url_origin=None),
        }
        pricing = ModuleType("agent.usage_pricing")
        # dataclass 가 자기 모듈을 sys.modules 에서 찾으므로 함께 올린다.
        with patch.dict(sys.modules, {**stubs, pricing.__name__: pricing}):
            filename = source / "agent/usage_pricing.py"
            exec(compile(filename.read_bytes(), str(filename), "exec"), vars(pricing))
        hooks = self.parse("agent/api_request_hooks.py")
        mixin = next(n for n in hooks.body if isinstance(n, ast.ClassDef) and n.name == "ApiRequestHooksMixin")
        summary_def = next(n for n in mixin.body if isinstance(n, ast.FunctionDef)
                           and n.name == "_usage_summary_for_api_request_hook")
        namespace = {"Any": Any, "Optional": Optional, "normalize_usage": pricing.normalize_usage}
        exec(compile(ast.Module(body=[summary_def], type_ignores=[]), "api_request_hooks.py", "exec"), namespace)
        summarize = namespace[summary_def.name]

        plugin = ast.parse((Path(__file__).resolve().parents[2] / "plugins" / "fos-ctx" / "model_calls.py").read_bytes())
        wanted = {"ZERO_CACHE_READ_ROUTES", "ZERO_CACHE_WRITE_ROUTES", "ZERO_REASONING_ROUTES", "_tokens", "_count", "_name"}
        body = [n for n in plugin.body if (isinstance(n, ast.FunctionDef) and n.name in wanted)
                or (isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id in wanted for t in n.targets))]
        plugin_ns = {}
        exec(compile(ast.Module(body=body, type_ignores=[]), "model_calls.py", "exec"), plugin_ns)

        def report(provider, mode, raw):
            agent = SimpleNamespace(provider=provider, api_mode=mode)
            usage = summarize(agent, SimpleNamespace(usage=raw))
            return usage["prompt_tokens"], plugin_ns["_tokens"](
                usage, "cache_read_tokens", provider, mode, plugin_ns["ZERO_CACHE_READ_ROUTES"])

        def extras(provider, mode, raw):
            usage = summarize(SimpleNamespace(provider=provider, api_mode=mode), SimpleNamespace(usage=raw))
            return tuple(plugin_ns["_tokens"](usage, name, provider, mode, plugin_ns[routes]) for name, routes in
                         [("reasoning_tokens", "ZERO_REASONING_ROUTES"), ("cache_write_tokens", "ZERO_CACHE_WRITE_ROUTES")])

        anthropic = ("anthropic", "anthropic_messages")
        codex = ("openai-codex", "codex_responses")
        cases = [
            (anthropic, {"input_tokens": 1200, "output_tokens": 40, "cache_read_input_tokens": 0,
                         "cache_creation_input_tokens": 0}, (1200, 0)),
            (anthropic, {"input_tokens": 200, "output_tokens": 40, "cache_read_input_tokens": 1000,
                         "cache_creation_input_tokens": 0}, (1200, 1000)),
            (codex, {"input_tokens": 1500, "output_tokens": 40, "input_tokens_details": {"cached_tokens": 0}}, (1500, 0)),
            (codex, {"input_tokens": 1500, "output_tokens": 40, "input_tokens_details": {"cached_tokens": 1024}},
             (1500, 1024)),
            # 중계 공급자는 캐시 칸이 없어도 0 으로 정규화되므로 모름이다.
            (("openrouter", "chat_completions"), {"prompt_tokens": 900, "completion_tokens": 10}, (900, None)),
        ]
        for (provider, mode), raw, expected in cases:
            with self.subTest(provider=provider, raw=raw):
                self.assertEqual(report(provider, mode, raw), expected)
        for (provider, mode), raw, expected in [
            (anthropic, {"input_tokens": 200, "output_tokens": 40, "cache_read_input_tokens": 0,
                         "cache_creation_input_tokens": 900}, (None, 900)),
            (anthropic, {"input_tokens": 200, "output_tokens": 40, "cache_read_input_tokens": 0,
                         "cache_creation_input_tokens": 0}, (None, 0)),
            (codex, {"input_tokens": 1500, "output_tokens": 90, "output_tokens_details": {"reasoning_tokens": 64}}, (64, None)),
            (codex, {"input_tokens": 1500, "output_tokens": 90, "output_tokens_details": {"reasoning_tokens": 0}}, (0, None)),
            (("openrouter", "chat_completions"), {"prompt_tokens": 900, "completion_tokens": 10}, (None, None)),
        ]:
            with self.subTest(provider=provider, raw=raw, fields="reasoning, cache write"):
                self.assertEqual(extras(provider, mode, raw), expected)
        self.assertIsNone(summarize(SimpleNamespace(provider="anthropic", api_mode="anthropic_messages"),
                                    SimpleNamespace(usage=None)))

    def test_request_hook_passes_timing_usage_and_route(self):
        """응답 hook 이 왕복 보고에 쓰는 시각, 길이, 사용량, 공급자와 API 모드 칸을 넘긴다."""
        tree = self.parse("agent/turn_response_intake.py")
        function = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == "_fire_post_api_request_hook")
        call = next(n for n in ast.walk(function) if isinstance(n, ast.Call) and n.args and n.keywords
                    and isinstance(n.args[0], ast.Constant) and n.args[0].value == "post_api_request")
        self.assertLessEqual({"session_id", "turn_id", "api_request_id", "started_at", "ended_at", "api_duration",
                              "usage", "provider", "api_mode", "assistant_message"}, {kw.arg for kw in call.keywords})

    def test_diagnostic_hooks_carry_attempt_and_terminal_fields(self):
        """오류 훅과 종료 훅은 각 진단에 필요한 다른 값을 준다."""
        def hook(relative, name):
            return next(n for n in ast.walk(self.parse(relative)) if isinstance(n, ast.Call) and n.args
                        and isinstance(n.args[0], ast.Constant) and n.args[0].value == name)

        attempt = hook("agent/api_request_hooks.py", "api_request_error")
        self.assertLessEqual({"platform", "turn_id", "status_code", "reason", "retry_count", "max_retries", "retryable"},
                             {kw.arg for kw in attempt.keywords})
        for relative in ("agent/turn_finalizer.py", "agent/turn_observer_lifecycle.py"):
            end = hook(relative, "on_session_end")
            self.assertLessEqual({"completed", "failed", "interrupted"}, {kw.arg for kw in end.keywords})
            if relative == "agent/turn_finalizer.py":
                self.assertLessEqual({"platform", "turn_id"}, {kw.arg for kw in end.keywords})
            else:
                # 이른 종료는 mark_turn_started 가 보관한 식별자 묶음을 펼쳐 넘긴다.
                self.assertTrue(any(kw.arg is None and ast.unparse(kw.value) == "observation.pending" for kw in end.keywords))
                context = self.parse("agent/turn_context.py")
                start = next(n for n in ast.walk(context) if isinstance(n, ast.Call)
                             and ast.unparse(n.func) == "mark_turn_started")
                self.assertLessEqual({"platform", "turn_id"}, {kw.arg for kw in start.keywords})
                observer = self.parse(relative)
                mark = next(n for n in observer.body if isinstance(n, ast.FunctionDef) and n.name == "mark_turn_started")
                self.assertTrue(any(isinstance(n, ast.Assign) and ast.unparse(n) == "observation.pending = identity"
                                    for n in ast.walk(mark)))
            self.assertTrue(any(kw.arg is None and isinstance(kw.value, ast.Call)
                                and ast.unparse(kw.value.func) == "turn_failure_fields" for kw in end.keywords))
        tree = self.parse("agent/turn_observer_lifecycle.py")
        fields = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == "turn_failure_fields")
        self.assertLessEqual({"failure_class", "failure_attempts"}, {n.value for n in ast.walk(fields)
                                                                   if isinstance(n, ast.Constant) and isinstance(n.value, str)})

    def test_tool_call_carries_its_name(self):
        """응답의 `tool_calls` 항목이 도구 이름을 `name` 에 담는다. 이름 `tool_describe` 는 `TOOL_GUARD_BRIDGE` 검사가 본다."""
        tree = self.parse("agent/transports/types.py")
        fields = {node.name: {n.target.id for n in node.body if isinstance(n, ast.AnnAssign)}
                  for node in tree.body if isinstance(node, ast.ClassDef)}
        self.assertIn("name", fields["ToolCall"])
        self.assertIn("tool_calls", fields["NormalizedResponse"])

    def test_committed_compaction_fires_hook_with_session(self):
        """대화를 요약하거나 옛 도구 결과를 비우면 `post_compaction` 이 session 번호와 함께 온다. 빠지면 요약된 뒤에도 화면 읽기가 짧은 안내만 보낸다."""
        plugins = self.parse("hermes_cli/plugins.py")
        self.assertTrue(any(isinstance(n, ast.Constant) and n.value == "post_compaction" for n in ast.walk(plugins)))
        events = self.parse("agent/compaction/compaction_events.py")
        call = next(n for n in ast.walk(events) if isinstance(n, ast.Call) and n.args and n.keywords
                    and isinstance(n.args[0], ast.Constant) and n.args[0].value == "post_compaction")
        self.assertIn("session_id", {kw.arg for kw in call.keywords})
        functions = {node.name: node for node in events.body if isinstance(node, ast.FunctionDef)}
        for entry, target in (("publish_attempt", "_publish"), ("publish_prune", "_publish"),
                              ("publish_provider_native", "_publish"), ("_publish", "_fire_for"),
                              ("_fire_for", "fire_post_compaction")):
            with self.subTest(entry=entry):
                self.assertTrue(any(isinstance(node, ast.Call) and isinstance(node.func, ast.Name)
                                    and node.func.id == target for node in ast.walk(functions[entry])))

    def test_undelivered_tool_result_fires_hook_with_status(self):
        """도구가 시간 초과나 취소로 끝나도 `post_tool_call` 이 그 `status` 로 온다. 빠지면 끊긴 화면 읽기 뒤에도 짧은 안내만 보낸다."""
        executor = self.parse("agent/tool_executor.py")
        statuses = {kw.value.value for n in ast.walk(executor) if isinstance(n, ast.Call) for kw in n.keywords
                    if kw.arg == "status" and isinstance(kw.value, ast.Constant)}
        self.assertLessEqual({"timeout", "cancelled", "error"}, statuses)
        self.assertTrue(any(isinstance(n, ast.Call) and isinstance(n.func, ast.Attribute) and n.func.attr == "emit_post"
                            and any(kw.arg is None for kw in n.keywords) for n in ast.walk(executor)))

    def test_child_and_root_enter_the_same_conversation_loop(self):
        child = self.parse("agent/subagents/child_run.py")
        root = self.parse("gateway/platforms/api_server_runs.py")
        loop = self.parse("agent/conversation_loop.py")
        intake = self.parse("agent/turn_response_intake.py")
        finalizer = self.parse("agent/turn_finalizer.py")
        for tree, segment in [(child, "child.run_conversation"), (root, "agent.run_conversation")]:
            self.assertTrue(any(ast.unparse(n.func) == segment for n in ast.walk(tree) if isinstance(n, ast.Call)))
        self.assertTrue(any(
            isinstance(node, ast.While)
            and "normalize_model_response" in ast.unparse(node)
            for node in ast.walk(loop)
        ))
        self.assertTrue(any(
            isinstance(node, ast.Call) and ast.unparse(node.func) == "_fire_post_api_request_hook"
            for node in ast.walk(intake)
        ))
        self.assertTrue(any(
            isinstance(node, ast.Call) and node.args
            and isinstance(node.args[0], ast.Constant) and node.args[0].value == "on_session_end"
            and {"session_id", "task_id", "turn_id"} <= {kw.arg for kw in node.keywords}
            for node in ast.walk(finalizer)
        ))

    def test_request_hook_reports_each_response_with_its_session_and_turn(self):
        relative = "agent/turn_response_intake.py"
        tree = self.parse(relative)
        function = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == "_fire_post_api_request_hook")
        namespace = {"Any": Any, "logger": logging.getLogger(__name__)}
        exec(compile(ast.Module(body=[function], type_ignores=[]), relative, "exec"), namespace)
        events = []
        lifecycle = ModuleType("hermes_cli.lifecycle")
        lifecycle.has_hook = lambda name: name == "post_api_request"
        lifecycle.invoke_hook = lambda name, **data: events.append((name, data))
        conversation_loop = ModuleType("agent.conversation_loop")
        conversation_loop._moa_reference_metrics_for_hook = lambda agent: {}
        with patch.dict(sys.modules, {"hermes_cli.lifecycle": lifecycle, "agent.conversation_loop": conversation_loop}):
            for session, turn, sequence in [("root", "turn1", 1), ("root", "turn1", 2), ("child", "turn2", 1)]:
                agent = SimpleNamespace(session_id=session, platform="api_server", model="fake", provider="fake",
                    base_url="", api_mode="", _api_response_payload_for_hook=lambda *a, **kw: {},
                    _usage_summary_for_api_request_hook=lambda response: {})
                namespace[function.name](agent, SimpleNamespace(), SimpleNamespace(content=""), "stop",
                    api_messages=[], api_call_count=sequence, api_duration=0, api_start_time=1.0,
                    api_request_id=f"{turn}:api:{sequence}", effective_task_id=session, turn_id=turn)
        self.assertEqual(
            [(data["session_id"], data["turn_id"], data["api_request_id"]) for _, data in events],
            [("root", "turn1", "turn1:api:1"), ("root", "turn1", "turn1:api:2"), ("child", "turn2", "turn2:api:1")],
        )
