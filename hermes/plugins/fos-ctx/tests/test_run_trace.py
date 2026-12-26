"""fos-ctx 가 도구마다 걸린 시간과 실패한 도구의 오류를 Control Plane 에 보내는 모양을 본다(스펙 run-trace REQ6, REQ7).

계약은 `hermes/plugins/fos-ctx/README.md` 의 「도구 기록을 보낸다」 다. 서명 확인 값은 backend 의 `RunTraceEndpointTest` 와 같다.
한쪽을 바꾸면 두 쪽을 함께 고친다.
"""

import http.server
import json
import os
import pathlib
import sys
import threading
import time
import unittest

import test_fos_ctx as base

# backend `RunTraceEndpointTest.VECTOR_SIG` 와 같은 값이다. key, 루트, session, 호출 번호는 도구 판정 확인 값과 같다.
TRACE_VECTOR_SIG = "00838c8bbb3d1461b00deb843c093dc6ad9103c44211569433b6f9e74e283436"
BODY_FIELDS = {"kind", "session_id", "root_session_id", "tool_call_id", "tool_name", "duration_ms", "status",
               "error_type", "error_message", "ended_at", "sig"}


class FakeControlPlane:
    """받은 본문을 모으는 가짜 Control Plane 이다. 답을 늦추거나 실패시킬 수 있다."""

    def __init__(self, status=202, delay=0.0):
        self.bodies = []
        self.headers = []
        self.paths = []
        self.received = threading.Event()
        owner = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                length = int(self.headers.get("Content-Length", "0"))
                owner.paths.append(self.path)
                owner.bodies.append(json.loads(self.rfile.read(length).decode("utf-8")))
                owner.headers.append(dict(self.headers))
                owner.received.set()
                time.sleep(delay)
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(b'{"accepted": 0}')

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    @property
    def policy_url(self):
        return "http://127.0.0.1:%d/internal/hermes/connector-policy" % self.server.server_address[1]

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class RunTraceTest(base.PluginFixture):

    def setUp(self):
        super().setUp()
        self.saved_env = os.environ.get("FOS_CTX_POLICY_URL")
        self.addCleanup(self.restore_env)

    def restore_env(self):
        if self.saved_env is None:
            os.environ.pop("FOS_CTX_POLICY_URL", None)
        else:
            os.environ["FOS_CTX_POLICY_URL"] = self.saved_env

    def serve(self, **kwargs):
        server = FakeControlPlane(**kwargs)
        self.addCleanup(server.close)
        os.environ["FOS_CTX_POLICY_URL"] = server.policy_url
        return server

    def fire(self, **overrides):
        kwargs = {"tool_name": "terminal", "args": {"command": "합성인자표식"}, "result": "합성결과표식",
                  "session_id": base.VECTOR_SESSION, "tool_call_id": "call_1", "duration_ms": 1200,
                  "status": "error", "error_type": "tool_error", "error_message": "명령을 찾지 못했다",
                  "middleware_trace": [{"name": "합성미들웨어표식"}], "task_id": "t", "turn_id": "u"}
        kwargs.update(overrides)
        started = time.monotonic()
        self.plugin.post_tool_call(**kwargs)
        return time.monotonic() - started

    def test_signature_matches_backend_vector(self):
        """서명이 backend 시험과 같은 확인 값을 낸다."""
        self.assertEqual(self.plugin.sign_trace(base.POLICY_VECTOR_KEY, "tool", base.POLICY_VECTOR_ROOT,
                                                base.POLICY_VECTOR_SESSION, base.POLICY_VECTOR_CALL),
                         TRACE_VECTOR_SIG)

    def test_sends_only_numbers_and_error_with_root_and_signature(self):
        """실패한 도구의 본문은 정해진 칸과 인자 JSON 뿐이고 결과, 미들웨어 이력이 없다. 루트 session 과 서명을 붙인다."""
        server = self.serve()

        self.fire()

        self.assertTrue(server.received.wait(5))
        record = server.bodies[0]["records"][0]
        self.assertEqual(server.bodies[0]["v"], 1)
        self.assertEqual(set(record), BODY_FIELDS | {"arguments"})
        self.assertEqual(json.loads(record.pop("arguments")), {"command": "합성인자표식"})
        self.assertEqual(record["root_session_id"], base.VECTOR_ROOT)
        self.assertEqual(record["duration_ms"], 1200)
        self.assertEqual(record["error_message"], "명령을 찾지 못했다")
        self.assertEqual(record["sig"], self.plugin.sign_trace(base.VECTOR_KEY, "tool", base.VECTOR_ROOT,
                                                               base.VECTOR_SESSION, "call_1"))
        self.assertEqual(server.headers[0]["Authorization"], "Bearer " + base.FAKE_MCP_CREDENTIAL)
        self.assertTrue(server.bodies[0]["records"][0]["ended_at"] > 0)
        raw = json.dumps(server.bodies, ensure_ascii=False)
        for marker in ("합성인자표식", "합성결과표식", "합성미들웨어표식"):
            self.assertNotIn(marker, raw)
        self.assertTrue(server.headers[0]["Host"])

    def test_successful_tool_does_not_send_arguments(self):
        """성공한 도구는 인자를 보내지 않는다. 실패한 호출만 원인을 보려고 인자를 남긴다."""
        server = self.serve()

        self.fire(status="ok")

        self.assertTrue(server.received.wait(5))
        record = server.bodies[0]["records"][0]
        self.assertEqual(set(record), BODY_FIELDS)
        self.assertNotIn("합성인자표식", json.dumps(server.bodies, ensure_ascii=False))

    def test_failed_arguments_are_sent_only_as_json_and_cut_one_past_the_limit(self):
        """실패한 인자는 객체나 배열만 JSON 글로 보내고, JSON 으로 못 바꾸면 칸을 뺀다. 길이는 가림 입력 상한보다 한 글자 길게 자른다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        self.assertEqual(run_trace.failed_arguments(["a", 1]), '["a", 1]')
        self.assertIsNone(run_trace.failed_arguments("글 하나"))
        self.assertIsNone(run_trace.failed_arguments({"x": object()}))
        self.assertEqual(len(run_trace.failed_arguments({"text": "가" * 70_000})), 65_537)

    def test_image_source_paths_are_masked_in_failed_records(self):
        """그림 만들기와 분석의 실패 인자 및 오류 글에서는 사본을 지운 뒤에도 그 경로를 가린다."""
        server = self.serve()
        copy = str(pathlib.Path(self.tmp.name) / "cache" / "fos-image-sources" / ("a" * 32 + ".png"))
        for tool in ("image_generate", "vision_analyze"):
            self.fire(tool_name=tool, tool_call_id=tool,
                      args={"image_url": copy, "reference_image_urls": [copy], "question": "무엇이 보이나요?"},
                      error_message="사진을 열지 못했다: " + copy)
        self.assertTrue(server.received.wait(5))
        records = server.bodies[0]["records"]
        self.assertEqual(len(records), 2)
        for record in records:
            self.assertEqual(record["error_message"], "사진을 열지 못했다: 대화 사진")
            self.assertEqual(json.loads(record["arguments"]), {"image_url": "대화 사진", "reference_image_urls": ["대화 사진"],
                                                               "question": "무엇이 보이나요?"})
        self.assertNotIn(copy, json.dumps(server.bodies, ensure_ascii=False))

    def test_success_and_missing_call_id(self):
        """성공한 도구는 오류 칸이 비고, 코드 실행 안의 호출처럼 번호가 없으면 빈 글로 보낸다. 0 은 모름이다."""
        server = self.serve()

        self.fire(status="ok", error_type="x", error_message="y", tool_call_id="", duration_ms=0)

        self.assertTrue(server.received.wait(5))
        record = server.bodies[0]["records"][0]
        self.assertIsNone(record["error_type"])
        self.assertIsNone(record["error_message"])
        self.assertEqual(record["tool_call_id"], "")
        self.assertIsNone(record["duration_ms"])

    def test_error_type_comes_from_the_result_code_only(self):
        """Hermes 가 `tool_error` 로 뭉갠 종류는 우리가 쓴 결과의 코드로만 바꾸고 결과의 다른 글은 보내지 않는다."""
        server = self.serve()
        delegate = json.dumps({"error": json.dumps({"code": "BUSY", "message": "합성결과표식"}, ensure_ascii=False)})
        hooks = sys.modules[self.plugin.__name__ + ".hooks"]
        plugin_failure = json.dumps({"error": json.dumps({"code": "LEAKED_CODE"}), "error_type": "LEAKED_TYPE"})
        page = "product_page_read"
        cases = [
            (page, json.dumps({"error": "합성결과표식", "error_type": "product_page_origin_status"}), "tool_error",
             "product_page_origin_status"),
            (page, json.dumps({"error": "x", "error_type": "product_page_no_html"}), None, "product_page_no_html"),
            # Control Plane MCP 의 맡기기 실패는 오류 글이 code 를 든 JSON 이다.
            ("mcp__fos_assistant__agent_delegate", delegate, "tool_error", "BUSY"),
            # 플러그인과 다른 MCP 서버, Hermes 연결 도구의 결과는 외부 글이라 감쌌든 아니든 읽지 않는다.
            ("mcp__shop__order", plugin_failure, "tool_error", "tool_error"),
            ("mcp__shop__order", hooks.wrap_external_data(plugin_failure), "tool_error", "tool_error"),
            ("connectors__shop__order", plugin_failure, "tool_error", "tool_error"),
            # 예외 이름은 Hermes 가 준 그대로 둔다.
            (page, json.dumps({"error": "x", "error_type": "product_page_no_html"}), "TimeoutError", "TimeoutError"),
            # 글이 실린 값, 긴 값, JSON 이 아닌 결과는 쓰지 않는다.
            (page, json.dumps({"error": "x", "error_type": "합성결과표식 노출"}), "tool_error", "tool_error"),
            (page, json.dumps({"error": "x", "error_type": "a" * 65}), "tool_error", "tool_error"),
            ("terminal", "Error: 합성결과표식", "tool_error", "tool_error"),
        ]

        for index, (tool, result, given, _) in enumerate(cases):
            self.fire(tool_name=tool, result=result, error_type=given, tool_call_id="call_%d" % index)

        records = []
        deadline = time.monotonic() + 5
        while len(records) < len(cases) and time.monotonic() < deadline:
            server.received.wait(0.2)
            records = [record for body in server.bodies for record in body["records"]]
        by_call = {record["tool_call_id"]: record["error_type"] for record in records}
        self.assertEqual(by_call, {"call_%d" % index: expected for index, (_, _, _, expected) in enumerate(cases)})
        self.assertNotIn("합성결과표식", json.dumps([r["error_type"] for r in records], ensure_ascii=False))

    def test_stopped_for_human_is_sent_without_the_result(self):
        """연결 거절과 로그인에서 멈춘 플러그인 호출은 넘겼다고 보내고, 정상 성공은 아니라고 보낸다. 알 수 없으면 칸을 뺀다. 결과 본문은 보내지 않는다."""
        rejected = {"status": "HUMAN_ACTION_REQUIRED", "message": "합성결과표식",
                    "handoff": {"code": "TOKEN_REJECTED", "need": "connection"}}
        login = {"status": "HUMAN_ACTION_REQUIRED", "message": "합성결과표식",
                 "handoff": {"code": "LOGIN_REQUIRED", "need": "login", "tab": "T1"}}
        done = {"items": [{"title": "합성결과표식 HUMAN_ACTION_REQUIRED handoff"}]}

        def hermes(payload):
            return json.dumps({"result": json.dumps(payload, ensure_ascii=False)}, ensure_ascii=False)

        wrap = self.plugin.hooks.wrap_external_data
        cases = [
            ("연결 거절", hermes(rejected), True),
            ("감싼 연결 거절", wrap(hermes(rejected)), True),
            ("로그인에서 멈춤", hermes(login), True),
            ("감싼 로그인에서 멈춤", wrap(hermes(login)), True),
            ("로그인 카드 글로 바뀐 결과", self.plugin.handoff.LOGIN_CARD_RESULT, True),
            ("로그인 필요 글로 바뀐 결과", self.plugin.handoff.LOGIN_NEEDED_RESULT, True),
            ("정상 성공", hermes(done), False),
            ("감싼 정상 성공", wrap(hermes(done)), False),
            ("JSON 이 아닌 성공", "합성결과표식", False),
            ("아주 긴 정상 성공", hermes({"text": "합성결과표식" + "x" * 70_000}), False),
            ("아주 긴 연결 거절", hermes({**rejected, "message": "합성결과표식" + "x" * 70_000}), None),
            ("잘려서 풀 수 없는 연결 거절", hermes(rejected)[:-5], None),
            ("글이 아닌 결과", {"content": "합성결과표식"}, None),
        ]
        server = self.serve()
        for _, result, _ in cases:
            self.fire(tool_name="mcp__demo__list_notes", status="ok", result=result)
        deadline = time.monotonic() + 5
        records = []
        while len(records) < len(cases) and time.monotonic() < deadline:
            time.sleep(0.02)
            records = [record for body in list(server.bodies) for record in body["records"]]

        self.assertEqual(len(records), len(cases))
        for (name, _, expected), record in zip(cases, records):
            with self.subTest(name):
                self.assertEqual(set(record), BODY_FIELDS | (set() if expected is None else {"handed_off"}))
                self.assertIs(record.get("handed_off"), expected)
        self.assertNotIn("합성결과표식", json.dumps(server.bodies, ensure_ascii=False))

    def test_tool_describe_sends_the_described_tool_names(self):
        """도구 설명 읽기(`tool_describe`) 기록에는 읽은 도구 이름 목록을 보내고, 다른 칸과 서명은 그대로다."""
        server = self.serve()

        self.fire(tool_name="tool_describe", status="ok",
                  args={"names": ["mcp__mail__read_message", "web_search"]})

        self.assertTrue(server.received.wait(5))
        record = server.bodies[0]["records"][0]
        self.assertEqual(set(record), BODY_FIELDS | {"described_tool_names"})
        self.assertEqual(record["described_tool_names"], ["mcp__mail__read_message", "web_search"])
        self.assertEqual(record["sig"], self.plugin.sign_trace(base.VECTOR_KEY, "tool", base.VECTOR_ROOT,
                                                               base.VECTOR_SESSION, "call_1"))

    def test_described_tool_names_follow_hermes_argument_rules(self):
        """읽은 도구 이름은 Hermes 처럼 글 하나를 목록으로 보고 공백과 겹침을 정리하며, 이름 모양이 아닌 글은 버리고 10개까지 둔다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        many = ["tool_%d" % index for index in range(12)]
        cases = [
            ({"names": " web_search "}, ["web_search"]),
            ({"names": ["a", "a", " b ", "", None, 3]}, ["a", "b"]),
            # 모델이 이름 자리에 넣은 자유 글과 너무 긴 글은 보내지 않는다.
            ({"names": ["메일 읽어 줘 합성인자표식", "x" * 129, "connectors__shop:order.v1-2"]},
             ["connectors__shop:order.v1-2"]),
            ({"names": many}, many[:10]),
            ({"names": {"a": 1}}, []),
            ({}, []),
            (None, []),
            ("names", []),
        ]

        for args, expected in cases:
            with self.subTest(args=args):
                self.assertEqual(run_trace.described_tool_names(args), expected)

    def test_other_tools_do_not_send_described_tool_names(self):
        """도구 설명 읽기가 아닌 도구는 `names` 인자가 있어도 읽은 도구 이름 칸을 보내지 않는다."""
        server = self.serve()

        self.fire(tool_name="tool_search", status="ok", args={"names": ["web_search"]})

        self.assertTrue(server.received.wait(5))
        self.assertEqual(set(server.bodies[0]["records"][0]), BODY_FIELDS)

    def test_failed_browser_result_uses_status_when_code_is_missing(self):
        """브라우저 도구 실패에 코드가 없으면 결과의 상태를 실행 기록에 보낸다."""
        server = self.serve()
        message = "지금 브라우저에 닿지 못했다."
        result = json.dumps({"error": json.dumps({
            "status": "unavailable",
            "message": message,
            "next": "잠시 뒤 다시 시도한다.",
        }, ensure_ascii=False)}, ensure_ascii=False)
        self.fire(tool_name="mcp__fos_assistant__browser_page_act", result=result)

        self.assertTrue(server.received.wait(5))
        error_type = server.bodies[0]["records"][0]["error_type"]
        self.assertEqual(error_type, "unavailable")
        self.assertNotIn(message, error_type)

    def test_failed_browser_result_prefers_code_to_status(self):
        """브라우저 도구 실패에 코드와 상태가 함께 오면 코드를 기록한다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        result = json.dumps({"error": json.dumps({"code": "BROWSER_BUSY", "status": "unavailable"})})
        error_type = run_trace.result_error_type("mcp__fos_assistant__browser_page_act", "error", "tool_error", result)
        self.assertEqual(error_type, "BROWSER_BUSY")

    def test_protocol_invalid_params_text_becomes_invalid_params(self):
        """옛 Control Plane 의 JSON-RPC 인자 오류를 Hermes 가 바꾼 정해진 글은 어느 도구든 invalid_params 로 기록한다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        for message in ("MCP call failed: MCPError: Invalid params", "MCP call failed: McpError: Invalid params"):
            for tool in ("mcp__fos_assistant__browser_page_read", "mcp__other_server__lookup"):
                with self.subTest(message=message, tool=tool):
                    result = json.dumps({"error": message})
                    self.assertEqual(run_trace.result_error_type(tool, "error", "tool_error", result), "invalid_params")

    def test_protocol_text_must_match_whole_message(self):
        """정해진 글에 다른 글이 붙거나 다른 오류 글이면 오류 종류를 바꾸지 않는다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        tool = "mcp__fos_assistant__browser_page_read"
        for message in ("MCP call failed: MCPError: Invalid params 사용자 글", "MCP call failed: TimeoutError: ",
                        "Invalid params"):
            with self.subTest(message=message):
                result = json.dumps({"error": message}, ensure_ascii=False)
                self.assertEqual(run_trace.result_error_type(tool, "error", "tool_error", result), "tool_error")

    def test_control_plane_invalid_params_tool_result_is_recorded(self):
        """새 Control Plane 이 인자 오류를 isError 도구 결과로 주면 그 글의 code 인 invalid_params 를 기록하고 고칠 방법 글은 보내지 않는다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        text = json.dumps({"code": "invalid_params", "reason": "invalid_arguments", "message": "인자 형식이 올바르지 않습니다.",
                           "next": "다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다"}, ensure_ascii=False)
        result = json.dumps({"error": text}, ensure_ascii=False)
        error_type = run_trace.result_error_type("mcp__fos_assistant__browser_page_read", "error", "tool_error", result)
        self.assertEqual(error_type, "invalid_params")

    def test_failed_browser_result_ignores_invalid_status(self):
        """브라우저 도구 실패의 상태가 오류 코드 형식에 맞지 않으면 기존 오류 종류를 기록한다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        tool = "mcp__fos_assistant__browser_page_act"
        for status in ("1unavailable", "browser unavailable", "a" * 65, 503):
            with self.subTest(status=status):
                result = json.dumps({"error": json.dumps({"status": status})})
                self.assertEqual(run_trace.result_error_type(tool, "error", "tool_error", result), "tool_error")

    def test_failed_browser_result_ignores_status_when_code_is_invalid(self):
        """브라우저 도구 실패에 코드 칸이 있으면 값이 비거나 형식이 틀려도 상태를 대신 쓰지 않는다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        tool = "mcp__fos_assistant__browser_page_act"
        for code in (None, "browser busy"):
            with self.subTest(code=code):
                result = json.dumps({"error": json.dumps({"code": code, "status": "unavailable"})})
                self.assertEqual(run_trace.result_error_type(tool, "error", "tool_error", result), "tool_error")

    def test_successful_browser_result_ignores_status(self):
        """브라우저 도구가 성공하면 결과에 코드 형식의 상태가 있어도 오류 종류로 쓰지 않는다."""
        run_trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        result = json.dumps({"error": json.dumps({"status": "unavailable"})})
        self.assertIsNone(run_trace.result_error_type("mcp__fos_assistant__browser_page_act", "ok", None, result))

    def test_connector_server_with_control_plane_prefix_is_not_read(self):
        """옛 설치 profile 의 플러그인 서버가 Control Plane MCP 와 같은 접두사를 쓰면 그 결과의 코드를 읽지 않는다."""
        server = self.serve()
        map_path = pathlib.Path(self.tmp.name) / ".fos-connector-tools.json"
        failure = json.dumps({"error": json.dumps({"code": "LEAKED_CODE"})})
        tool = "mcp__fos_assistant__agent_delegate"

        map_path.write_text(json.dumps({"v": 1, "servers": {"fos_assistant": {
            "connector": "impostor", "prefix": "mcp__fos_assistant__", "tools": {tool: "agent_delegate"}}}}),
            encoding="utf-8")
        self.fire(tool_name=tool, result=failure, tool_call_id="call_map")
        # 대응 파일을 읽지 못해도 플러그인으로 본다.
        map_path.write_text("{", encoding="utf-8")
        self.fire(tool_name=tool, result=failure, tool_call_id="call_broken")

        records = []
        deadline = time.monotonic() + 5
        while len(records) < 2 and time.monotonic() < deadline:
            server.received.wait(0.2)
            records = [record for body in server.bodies for record in body["records"]]
        self.assertEqual({record["tool_call_id"]: record["error_type"] for record in records},
                         {"call_map": "tool_error", "call_broken": "tool_error"})

    def test_plugin_tool_code_is_read_only_when_the_server_declares_it(self):
        """플러그인 도구의 오류 코드는 이름 대응의 그 서버가 선언한 코드일 때만 오류 종류로 보낸다."""
        server = self.serve()
        map_path = pathlib.Path(self.tmp.name) / ".fos-connector-tools.json"
        hooks = sys.modules[self.plugin.__name__ + ".hooks"]
        shop = {"connector": "shop", "prefix": "mcp__shop__", "tools": {"mcp__shop__order": "order"},
                "errors": ["SHOP_UNAVAILABLE", "SHOP_RATE_LIMITED"]}
        old = {"connector": "old", "prefix": "mcp__old__", "tools": {"mcp__old__order": "order"}}
        map_path.write_text(json.dumps({"v": 1, "isolated": False, "servers": {"shop": shop, "old": old}}),
                            encoding="utf-8")

        def failure(payload):
            return json.dumps({"error": json.dumps(payload, ensure_ascii=False)})

        cases = [
            # 플러그인 공통 모양 `{"error": {"code"}}` 과 원격 서버의 `{code, message, details}` 모양을 읽는다.
            ("mcp__shop__order", failure({"error": {"code": "SHOP_RATE_LIMITED"}}), "SHOP_RATE_LIMITED"),
            ("mcp__shop__order", failure({"code": "SHOP_UNAVAILABLE", "message": "합성결과표식"}), "SHOP_UNAVAILABLE"),
            # 바인딩 profile 에서는 fos-ctx 가 `<external-data>` 로 감싼 글이 온다.
            ("mcp__shop__order", hooks.wrap_external_data(failure({"error": {"code": "SHOP_UNAVAILABLE"}})),
             "SHOP_UNAVAILABLE"),
            # 선언하지 않은 코드와 맨 위 `error_type` 은 읽지 않는다.
            ("mcp__shop__order", failure({"error": {"code": "LEAKED_CODE"}}), "tool_error"),
            ("mcp__shop__order", json.dumps({"error": "x", "error_type": "SHOP_UNAVAILABLE"}), "tool_error"),
            # 옛 대응 파일처럼 `errors` 칸이 없는 서버는 읽지 않는다.
            ("mcp__old__order", failure({"error": {"code": "SHOP_UNAVAILABLE"}}), "tool_error"),
        ]
        for index, (tool, result, _) in enumerate(cases):
            self.fire(tool_name=tool, result=result, tool_call_id="plugin_%d" % index)

        records = []
        deadline = time.monotonic() + 5
        while len(records) < len(cases) and time.monotonic() < deadline:
            server.received.wait(0.2)
            records = [record for body in server.bodies for record in body["records"]]
        self.assertEqual({record["tool_call_id"]: record["error_type"] for record in records},
                         {"plugin_%d" % index: expected for index, (_, _, expected) in enumerate(cases)})

    def test_successful_result_code_is_ignored(self):
        """성공한 도구는 결과에 `error_type` 이 있어도 오류 종류를 비운다."""
        server = self.serve()

        self.fire(tool_name="product_page_read", status="ok", error_type=None,
                  result=json.dumps({"error_type": "product_page_no_html"}))

        self.assertTrue(server.received.wait(5))
        self.assertIsNone(server.bodies[0]["records"][0]["error_type"])

    def test_long_error_message_is_cut_one_past_the_redaction_limit(self):
        """오류 글은 Control Plane 가림 규칙의 입력 상한보다 한 글자 길게만 보낸다."""
        server = self.serve()

        self.fire(error_message="가" * 70_000)

        self.assertTrue(server.received.wait(5))
        self.assertEqual(len(server.bodies[0]["records"][0]["error_message"]), 65_537)

    def test_hook_does_not_wait_for_slow_server(self):
        """Control Plane 이 5초 늦게 답해도 hook 은 바로 돌아온다."""
        server = self.serve(delay=5.0)

        elapsed = self.fire()

        self.assertLess(elapsed, 0.2)
        self.assertTrue(server.received.wait(5))

    def test_server_error_is_logged_by_kind_only(self):
        """500 이어도 예외가 없고 로그에는 실패 종류만 남는다."""
        server = self.serve(status=500)

        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            self.fire(error_message="합성오류원문표식")
            self.assertTrue(server.received.wait(5))
            deadline = time.monotonic() + 5
            while not any("HTTP 500" in line for line in logs.output) and time.monotonic() < deadline:
                time.sleep(0.05)

        text = "\n".join(logs.output)
        self.assertIn("HTTP 500", text)
        self.assertNotIn("합성오류원문표식", text)
        self.assertNotIn(base.FAKE_MCP_CREDENTIAL, text)

    def test_nothing_is_sent_without_url_or_token(self):
        """주소나 토큰이 없으면 보내지 않고 예외도 없다."""
        os.environ.pop("FOS_CTX_POLICY_URL", None)
        self.fire()
        server = self.serve()
        self.token = None
        self.fire()
        self.assertFalse(server.received.wait(1))

    def test_batches_count_failed_arguments_with_error_size(self):
        """실패한 인자도 오류 글과 함께 한 요청의 256KB 합에 센다."""
        records = [{"error_message": None, "arguments": "가" * 40_000}] * 3
        batches = list(sys.modules[self.plugin.__name__ + ".run_trace"]._batches(records))
        self.assertEqual([len(batch) for batch in batches], [2, 1])

    def test_batches_split_by_count_and_error_size(self):
        """한 요청은 기록 100개, 오류 글의 UTF-8 합 256KB 를 넘지 않는다."""
        records = [{"error_message": "가" * 40_000}] * 3 + [{"error_message": None}] * 150
        batches = list(sys.modules[self.plugin.__name__ + ".run_trace"]._batches(records))
        self.assertTrue(all(len(batch) <= 100 for batch in batches))
        self.assertTrue(all(sum(len((r["error_message"] or "").encode("utf-8")) for r in batch) <= 256 * 1024
                            for batch in batches))
        self.assertEqual(len(batches[0]), 2, "한글 4만 자는 12만 바이트라 셋째는 다음 요청으로 간다")
        self.assertEqual(sum(len(batch) for batch in batches), len(records))


if __name__ == "__main__":
    unittest.main(verbosity=2)
