"""원본 조회 hook과 native 이미지 반환의 회귀 검사다."""
import importlib
import json
import os
import sqlite3
import tempfile
import pathlib
import unittest
from unittest.mock import patch

from test_fos_ctx import load_ctx


class AttachmentInspectTest(unittest.TestCase):
    def setUp(self):
        self.plugin = load_ctx(self.addCleanup)
        self.inspect = importlib.import_module(self.plugin.__name__ + ".attachment_inspect")
        self.mapping = patch(self.plugin.__name__ + ".hooks.read_tool_map", return_value=(None, False))
        self.read_tool_map = self.mapping.start()
        self.addCleanup(self.mapping.stop)

    def test_hook_overwrites_model_context_with_actual_call(self):
        with patch.object(self.inspect, "build_context", return_value={
            "v": 1, "root_session_id": "root", "session_id": "session",
            "tool_call_id": "actual", "sig": "signed",
        }), patch.object(self.inspect, "_read_token", return_value="fake-token"), \
             patch.object(self.inspect, "top_level_session", return_value=True):
            result = self.plugin.pre_tool_call("attachment_inspect", {
                "attachment_id": 7, "_fos_ctx": {"tool_call_id": "model"},
                "_fos_inspect": {"sig": "forged"},
            }, "session", "actual")
        self.assertEqual(result["action"], "modify")
        self.assertEqual(result["args"]["_fos_ctx"]["tool_call_id"], "actual")
        self.assertNotEqual(result["args"]["_fos_inspect"]["sig"], "forged")

    def test_hook_checks_isolation_only_when_tool_map_exists(self):
        context = {
            "v": 1, "root_session_id": "root", "session_id": "session",
            "tool_call_id": "call", "sig": "signed",
        }
        with patch.object(self.inspect, "build_context", return_value=context), \
             patch.object(self.inspect, "_read_token", return_value="fake-token"), \
             patch.object(self.inspect, "top_level_session", return_value=True):
            for servers, isolated, expected_action in (
                (None, True, "modify"),
                ({}, True, "block"),
                ({}, False, "modify"),
            ):
                with self.subTest(servers=servers, isolated=isolated):
                    self.read_tool_map.return_value = (servers, isolated)
                    result = self.plugin.pre_tool_call("attachment_inspect", {"attachment_id": 7}, "session", "call")

                    self.assertEqual(result["action"], expected_action)
                    if expected_action == "block":
                        self.assertEqual(result, {"action": "block", "message": self.inspect.FAILURE})
                    else:
                        self.assertEqual(result["args"]["_fos_ctx"], context)
                        self.assertTrue(result["args"]["_fos_inspect"]["sig"])

    def test_missing_context_and_bad_inputs_block(self):
        for args in ({"attachment_id": "file:///x"}, {"attachment_id": True},
                     {"attachment_id": 7, "region": [0, 0, 1.5, 2]},
                     {"attachment_id": 7, "url": "https://example.test"}):
            result = self.plugin.pre_tool_call("attachment_inspect", args)
            self.assertEqual(result["action"], "block")
            # 인자만 틀린 호출은 판독 실패가 아니라 인자를 고쳐 다시 부르라는 다음 방법을 받는다(tool-fallback REQ3)
            self.assertEqual(result["message"], self.inspect.INVALID_ARGS)
            self.assertTrue(result["message"].rsplit("\n", 1)[-1].startswith("다음 방법: "))
        self.assertIsInstance(self.inspect.handle({"attachment_id": 7}), str)

    def test_native_envelope_and_failure(self):
        args = {"attachment_id": 7, "_fos_ctx": {"v": 1}, "_fos_inspect": {"sig": "proof"}}
        with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": "http://example.test/internal/hermes/attachment-inspect"}), \
             patch.object(self.inspect, "_read_token", return_value="fake"), \
             patch.object(self.inspect, "supervise", return_value=({"mime": "image/png"}, b"\x89PNG\r\n\x1a\nmore")):
            result = self.inspect.handle(args)
        self.assertIs(result["_multimodal"], True)
        self.assertEqual(result["content"][1]["image_url"]["detail"], "original")
        self.assertIn("data:image/png;base64,", result["content"][1]["image_url"]["url"])
        with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": "http://example.test/internal/hermes/attachment-inspect"}), \
             patch.object(self.inspect, "_read_token", return_value="fake"), \
             patch.object(self.inspect, "supervise", side_effect=TimeoutError):
            self.assertIn("판독", self.inspect.handle(args))

    def test_retry_original(self):
        """원본 조회만 남은 기한 안에서 다시 하고 권한 거절과 연속 실패에서 멈춘다."""
        args = {"attachment_id": 7, "_fos_ctx": {}, "_fos_inspect": {}}
        for status, count in ((503, 2), (403, 1)):
            failure = ({"code": "original_unavailable", "stage": f"inspect_helper_http_{status}"}, b"")
            with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": "http://example.test/internal/hermes/attachment-inspect"}), patch.object(
                    self.inspect, "_read_token", return_value="fake"), patch.object(
                    self.inspect, "supervise", return_value=failure) as fetch:
                result = json.loads(self.inspect.handle(args))
                self.assertEqual(fetch.call_count, count)
                self.assertEqual(result["remaining_attempts"], 0)
                if count == 2:
                    self.assertEqual(result["reason"], "retry_exhausted")
                    self.assertEqual(*fetch.call_args_list)
                    fetch.side_effect = [failure, ({"mime": "image/png"}, b"png")]
                    self.assertTrue(self.inspect.handle(args)["_multimodal"])

    def test_first_failure_at_deadline(self):
        """첫 원본 요청에서 기한이 지나면 다시 시도했다고 알리지 않는다."""
        failure = ({"code": "original_unavailable", "stage": "inspect_helper_http_503"}, b"")
        with patch.object(self.inspect, "time") as clock:
            clock.monotonic.side_effect = [0, self.inspect.TIMEOUT]
            result, _ = self.handle_with(return_value=failure)
        self.assertEqual(result["reason"], "original_unavailable")

    def test_register_independent_tool(self):
        registered = {}
        class Context:
            def register_hook(self, *args):
                pass
            def register_tool(self, **kwargs):
                registered[kwargs["name"]] = kwargs
        self.plugin.register(Context())
        tool = registered["attachment_inspect"]
        self.assertFalse(tool.get("override", False))
        schema = tool["schema"]["parameters"]
        self.assertNotIn("additionalProperties", schema)
        for field in ("_fos_ctx", "_fos_inspect"):
            self.assertNotIn(field, schema["properties"])
            self.assertNotIn(field, schema["required"])

    def test_handler_accepts_hook_context_but_rejects_unknown_arguments(self):
        args = {"attachment_id": 7, "_fos_ctx": {}, "_fos_inspect": {}}
        self.assertTrue(self.inspect.valid_args(args))
        invalid = {**args, "unknown": True}
        self.assertFalse(self.inspect.valid_args(invalid))
        with patch.object(self.inspect, "supervise") as supervise:
            self.assertEqual(self.inspect.handle(invalid),
                             self.inspect.failure(self.inspect.INVALID_ARGS, "invalid_args", "inspect_invalid_args"))
            supervise.assert_not_called()

    def test_top_level_compression_and_subagent_chains_are_distinct(self):
        context = importlib.import_module(self.plugin.__name__ + ".context")
        with tempfile.TemporaryDirectory() as directory:
            database = pathlib.Path(directory) / "state.db"
            with sqlite3.connect(database) as connection:
                connection.execute("CREATE TABLE sessions(id TEXT, parent_session_id TEXT, source TEXT)")
                connection.executemany("INSERT INTO sessions VALUES (?, ?, ?)", [
                    ("root", None, "api_server"), ("compressed", "root", "api_server"),
                    ("child", "root", "subagent"), ("child-compressed", "child", "api_server")])
            connection.close()
            with patch.object(context, "_state_db_path", return_value=database):
                self.assertTrue(context.top_level_session("compressed"))
                self.assertFalse(context.top_level_session("child"))
                self.assertFalse(context.top_level_session("child-compressed"))
                self.assertIsNone(context.top_level_session("missing"))
                with patch.object(context, "_read_token", return_value="fake"), \
                     patch.object(self.inspect, "_read_token", return_value="fake"):
                    for session, top in [("root", True), ("compressed", True),
                                         ("child", False), ("child-compressed", False)]:
                        result = self.plugin.pre_tool_call("attachment_inspect", {"attachment_id": 7}, session, "actual")
                        self.assertEqual(result["action"], "modify")
                        self.assertIs(result["args"]["_fos_inspect"]["top_level"], top)
                    result = self.plugin.pre_tool_call("attachment_inspect", {"attachment_id": 7}, "missing", "actual")
                    self.assertEqual(result["action"], "block")
                    with patch.object(context.sqlite3, "connect", side_effect=sqlite3.OperationalError):
                        result = self.plugin.pre_tool_call("attachment_inspect", {"attachment_id": 7}, "root", "actual")
                        self.assertEqual(result["action"], "block")

    def test_limit_error_requests_crop_but_corruption_does_not(self):
        args = {"attachment_id": 7, "_fos_ctx": {}, "_fos_inspect": {}}
        for code, expected in [("ATTACHMENT_INSPECTION_LIMIT", "region_required"),
                               ("ATTACHMENT_INSPECTION_FAILED", "original_unavailable")]:
            with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": "http://example.test/internal/hermes/attachment-inspect"}), \
                 patch.object(self.inspect, "_read_token", return_value="fake"), \
                 patch.object(self.inspect, "supervise", return_value=({"code": expected}, b"")):
                result = json.loads(self.inspect.handle(args))
            self.assertEqual(result["code"], expected)
            self.assertIn("error", result)

    def test_overview_is_explicit_exclusive_signed_and_explained_in_native_and_fallback(self):
        original = {"attachment_id": 7}
        overview = {"attachment_id": 7, "overview": True}
        self.assertNotEqual(self.inspect.digest(original), self.inspect.digest(overview))
        self.assertEqual(self.inspect.digest(original), self.inspect.digest({**original, "overview": False}))
        self.assertFalse(self.inspect.valid_args({**overview, "region": [0, 0, 1, 1]}))
        self.assertFalse(self.inspect.valid_args({**overview, "overview": 1}))
        args = {**overview, "_fos_ctx": {}, "_fos_inspect": {}}
        metadata = {"mime": "image/png", "overview": True, "first_frame": True, "display_width": 5000,
                    "display_height": 4000, "result_width": 1600, "result_height": 1280}
        with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": "http://example.test/internal/hermes/attachment-inspect"}), \
             patch.object(self.inspect, "_read_token", return_value="fake"), \
             patch.object(self.inspect, "supervise", return_value=(metadata, b"\x89PNG\r\n\x1a\nmore")):
            result = self.inspect.handle(args)
        self.assertIs(result["_multimodal"], True)
        for text in (result["content"][0]["text"], result["text_summary"]):
            self.assertIn("축소한 전체 개요", text)
            self.assertIn("5000x4000", text)
            self.assertIn("1600x1280", text)
            self.assertIn("region", text)
            self.assertIn("첫 프레임", text)

    def handle_with(self, args=None, url="http://example.test/internal/hermes/attachment-inspect", token="fake", **supervise):
        """`supervise` 를 바꿔 끼워 handle 을 부르고 `(결과, 경고 줄)` 을 돌려준다."""
        args = args or {"attachment_id": 7, "_fos_ctx": {}, "_fos_inspect": {}}
        with patch.dict(os.environ, {"FOS_ATTACHMENT_INSPECT_URL": url}), \
             patch.object(self.inspect, "_read_token", return_value=token), \
             patch.object(self.inspect, "supervise", **supervise), \
             self.assertLogs(self.inspect.logger, "WARNING") as logs:
            result = json.loads(self.inspect.handle(args))
        return result, logs.output

    def test_each_failure_names_the_stage_in_result_and_one_warning(self):
        """원본을 받지 못한 실패는 멈춘 단계를 `error_type` 과 경고 한 줄로 남긴다. 모델이 읽는 `code` 는 그대로다."""
        runtime = importlib.import_module(self.plugin.__name__ + ".image_runtime")
        cases = [
            ({"args": {"attachment_id": 7}}, "inspect_no_context"),
            ({"token": None}, "inspect_token_missing"),
            ({"url": "file:///internal/hermes/attachment-inspect"}, "inspect_url_invalid"),
            ({"return_value": ({"code": "original_unavailable", "stage": "inspect_helper_http_503"}, b"")},
             "inspect_helper_http_503"),
            # 옛 helper 처럼 단계가 없으면 결과 종류로 쓴다.
            ({"return_value": ({"code": "original_unavailable"}, b"")}, "inspect_helper_original_unavailable"),
            ({"return_value": ({"mime": "image/gif"}, b"GIF89a")}, "inspect_bad_mime"),
            ({"return_value": ({"mime": "image/png"}, b"")}, "inspect_bad_size"),
            ({"side_effect": runtime.staged(TimeoutError("합성원인표식"), "inspect_queue_timeout")},
             "inspect_queue_timeout"),
            ({"side_effect": OSError("합성원인표식")}, "inspect_exception_OSError"),
        ]
        for options, stage in cases:
            with self.subTest(stage=stage):
                kwargs = dict(options)
                kwargs.setdefault("return_value", ({"mime": "image/png"}, b"\x89PNG"))
                result, logs = self.handle_with(**kwargs)
                self.assertEqual(result["code"], "original_unavailable")
                self.assertEqual(result["error_type"], stage)
                self.assertEqual(result["error"], self.inspect.FAILURE)
                self.assertEqual(len(logs), 1)
                self.assertIn(stage, logs[0])
                self.assertNotIn("합성원인표식", logs[0])
                self.assertNotIn("fake", logs[0])

    def test_hook_block_names_the_stage_in_a_warning_only(self):
        """서명 전에 막은 호출은 경고에 단계를 남기고, 모델에게는 정해 둔 글만 준다."""
        context = {"v": 1, "root_session_id": "root", "session_id": "session", "tool_call_id": "call", "sig": "s"}
        cases = [({"build_context": None}, "inspect_no_context"),
                 ({"_read_token": None}, "inspect_token_missing"),
                 ({"top_level_session": None}, "inspect_session_unknown")]
        for missing, stage in cases:
            values = {"build_context": context, "_read_token": "fake-token", "top_level_session": True, **missing}
            with self.subTest(stage=stage), \
                 patch.object(self.inspect, "build_context", return_value=values["build_context"]), \
                 patch.object(self.inspect, "_read_token", return_value=values["_read_token"]), \
                 patch.object(self.inspect, "top_level_session", return_value=values["top_level_session"]), \
                 self.assertLogs(self.inspect.logger, "WARNING") as logs:
                result = self.inspect.authorize({"attachment_id": 7}, "session", "call")
            self.assertEqual(result, {"action": "block", "message": self.inspect.FAILURE})
            self.assertEqual(len(logs.output), 1)
            self.assertIn(stage, logs.output[0])
