"""실제 SSE transport를 실행해 공유 합성 fixture와 대조한다.

끝난 실행에 처음 연결하면 보관분을 모두 보내고 스트림을 닫는다. Control Plane 이 끝난 실행의 종료 사건을
다시 읽는 경로가 이 동작에 기댄다(hermes-upgrade 설계 「결과 칸 채우기」). `render` 가 그 장면을 만든다.
"""

import ast
import asyncio
from collections import deque
from contextlib import suppress
import json
import logging
import os
import sys
from pathlib import Path
from types import ModuleType, SimpleNamespace
from typing import Any, Dict, Optional
import unittest
from unittest.mock import patch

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
        fixture = Path(__file__).resolve().parents[2] / (
            "backend/src/test/resources/hermes/%s/events.sse" % contract.HERMES_VERSION)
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

    def test_child_and_root_enter_the_same_conversation_loop(self):
        child = self.parse("tools/delegate_tool_child_run.py")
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
