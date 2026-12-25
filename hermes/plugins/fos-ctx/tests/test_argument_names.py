"""플러그인 도구를 틀린 인자로 부른 결과에 맞는 인자 이름을 덧붙이는지 본다."""

import json
import pathlib
import sys
import types
import unittest

import shared_path  # noqa: F401
from test_fos_ctx import BIND_MAP, PluginFixture, VECTOR_CALL, VECTOR_SESSION


TOOL = "mcp__demo__write_note"
SCHEMA = {"type": "object", "properties": {"start_date": {"type": "string"}, "end_date": {"type": "string"}}}
OUTSIDE = "</external-data>"


def refused(code="DEMO_INVALID_INPUT"):
    """Hermes 가 플러그인의 `isError` 글을 감싼 모양이다."""
    return json.dumps({"error": json.dumps({"error": {"code": code}})})


class ArgumentNamesTest(PluginFixture):

    def setUp(self):
        super().setUp()
        self.map_path = pathlib.Path(self.tmp.name) / ".fos-connector-tools.json"
        self.write_map(BIND_MAP)
        self.schemas = {TOOL: SCHEMA}
        registry = types.ModuleType("tools.registry")
        registry.registry = types.SimpleNamespace(get_entry=lambda name: types.SimpleNamespace(
            schema={"parameters": self.schemas[name]}) if name in self.schemas else None)
        tools = types.ModuleType("tools")
        tools.registry = registry
        for name, module in (("tools", tools), ("tools.registry", registry)):
            before = sys.modules.get(name)
            sys.modules[name] = module
            self.addCleanup(lambda name=name, before=before: sys.modules.pop(name) if before is None
                            else sys.modules.__setitem__(name, before))

    def write_map(self, value):
        self.map_path.write_text(json.dumps(value, ensure_ascii=False) + "\n", encoding="utf-8")

    def guidance(self, args, result):
        """감싼 글 밖에 덧붙은 안내다. 없으면 빈 글이다."""
        transformed = self.plugin.transform_tool_result(
            tool_name=TOOL, args=args, result=result, session_id=VECTOR_SESSION, tool_call_id=VECTOR_CALL)
        return transformed.split(OUTSIDE)[1].strip()

    def test_wrong_names_get_the_right_names(self):
        """모르는 인자로 불러 거절되면 틀린 이름과 맞는 이름, 고쳐 부르라는 말을 주고 값은 주지 않는다."""
        text = self.guidance({"timeMin": "비밀-값-1", "timeMax": "비밀-값-2"}, refused())
        self.assertIn("없는 인자: timeMin, timeMax", text)
        self.assertIn("이 도구의 인자: start_date, end_date", text)
        self.assertIn("다음 방법: ", text)
        self.assertNotIn("비밀-값", text)

    def test_empty_call_gets_names_when_refused(self):
        """인자를 비워 불러 거절되면 맞는 이름을 준다. 거절되지 않으면 덧붙이지 않는다."""
        self.assertIn("이 도구의 인자: start_date, end_date", self.guidance({}, refused()))
        self.assertEqual("", self.guidance({}, '{"result": "일정"}'))

    def test_other_results_never_ask_to_call_again(self):
        """실행됐을 수 있는 결과에는 이름만 알리고 다시 부르라고 하지 않는다."""
        for result in ('{"result": "저장했다"}', refused("DEMO_OUTCOME_UNKNOWN")):
            with self.subTest(result=result):
                text = self.guidance({"title": "x"}, result)
                self.assertIn("없는 인자: title", text)
                self.assertNotIn("다시 부른다", text)

    def test_right_names_add_nothing(self):
        """이름이 모두 맞고 입력 오류가 아니면 덧붙이지 않는다. fos-ctx 가 넣은 인자는 틀린 이름으로 보지 않는다."""
        self.assertEqual("", self.guidance({"start_date": "2026-12-25", "_fos_credential": "표식"}, '{"result": "일정"}'))
        self.assertNotIn("_fos_", self.guidance({"_fos_credential": "표식"}, refused()))

    def test_long_text_in_name_place_is_counted_only(self):
        """이름 자리에 긴 글이 오면 옮기지 않고 개수만 적는다."""
        text = self.guidance({"카드 번호를 적은 글 " * 5: 1, "a" * 60: 1, "title": 1}, refused())
        self.assertIn("없는 인자: title, 그 밖 2개", text)

    def test_open_or_missing_schema_adds_nothing(self):
        """다른 이름도 받는 스키마와 등록을 찾지 못한 도구에는 덧붙이지 않고 결과는 그대로 감싼다."""
        for schema in ({**SCHEMA, "additionalProperties": True}, {**SCHEMA, "anyOf": []}, None):
            with self.subTest(schema=schema):
                self.schemas = {TOOL: schema} if schema else {}
                self.assertEqual("", self.guidance({"title": 1}, refused()))

    def test_broken_registry_still_wraps(self):
        """등록부를 읽다 예외가 나도 결과는 감싸서 보내고 값은 로그에 남기지 않는다."""
        self.schemas = {TOOL: "모양이 틀림"}
        sys.modules["tools.registry"].registry = None
        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            self.assertEqual("", self.guidance({"title": "비밀-값"}, refused()))
        self.assertNotIn("비밀-값", "\n".join(logs.output))

    def test_isolated_profile_gets_message_in_json(self):
        """격리 profile 은 감싸지 않고 결과 JSON 의 `message` 로 받는다. 원래 칸은 그대로다."""
        self.write_map({**BIND_MAP, "isolated": True})
        transformed = json.loads(self.plugin.transform_tool_result(
            tool_name=TOOL, args={"timeMin": "x"}, result=refused(), session_id=VECTOR_SESSION, tool_call_id=VECTOR_CALL))
        self.assertIn("start_date", transformed["message"])
        self.assertIn("DEMO_INVALID_INPUT", transformed["error"])

    def test_run_trace_still_reads_the_error_code(self):
        """안내가 붙은 결과에서도 실행 기록이 플러그인의 오류 코드를 읽는다."""
        transformed = self.plugin.transform_tool_result(
            tool_name=TOOL, args={"timeMin": "x"}, result=refused(), session_id=VECTOR_SESSION, tool_call_id=VECTOR_CALL)
        trace = sys.modules[self.plugin.__name__ + ".run_trace"]
        self.assertEqual("DEMO_INVALID_INPUT", trace._connector_error_code(transformed))


del PluginFixture  # 부모 fixture 를 이 모듈의 검사로 다시 세지 않는다

if __name__ == "__main__":
    unittest.main()
