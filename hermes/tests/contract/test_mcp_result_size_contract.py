# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""내 파일과 브라우저 화면 읽기 도구의 결과 크기 계산이 기대는 Hermes 의 동작이 그대로인지 본다(docs/features/agent/file-space-read/design.md 의 「한 번에 읽는 양」).

Control Plane 의 `ToolResultSize` 가 상한 48,000자와 셈을 갖는다. `file_space_read` 는 Hermes 가 재는 방식대로 세어 그만큼만 돌려주고, `browser_page_read` 는 넘으면 주소를 뺀다.

- MCP 결과의 글을 `json.dumps({"result": 글}, ensure_ascii=False)` 로 감싼다
- 이름이 `mcp_` 로 시작하는 도구의 기준이 50,000자다
- 그 감싼 글의 길이(`len`)가 기준 이하이면 그대로 두고, 넘으면 미리보기와 저장 경로로 바꾼다

Hermes 없이 도는 검사는 Control Plane 의 상한이 계약의 기준보다 작은지만 본다.
Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import os
import pathlib
import re
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


REPO = pathlib.Path(__file__).resolve().parents[3]
RESULT_SIZE = REPO / "backend/core/src/main/java/com/bifos/assistant/mcp/domain/ToolResultSize.java"
SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


def _function(tree, name):
    return next(node for node in ast.walk(tree) if isinstance(node, ast.FunctionDef) and node.name == name)


class ControlPlaneLimitTest(unittest.TestCase):
    def test_result_limit_stays_under_hermes_limit(self):
        """도구 결과의 상한이 Hermes 의 MCP 결과 기준보다 작다. 같거나 크면 긴 결과가 미리보기로 잘린다."""
        source = RESULT_SIZE.read_text(encoding="utf-8")
        found = re.search(r"static final int MAX = ([\d_]+);", source)
        self.assertIsNotNone(found, "ToolResultSize.MAX 를 찾지 못했다")
        self.assertLess(int(found.group(1).replace("_", "")), contract.MCP_RESULT_LIMIT[2])


class HermesResultSizeTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 MCP 결과 감싸기와 크기 기준, 길이 비교를 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 Hermes 의 MCP 결과 크기 판정을 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def source(self, path):
        return (self.root / path).read_text(encoding="utf-8")

    def test_text_result_is_wrapped_as_result_json(self):
        """글만 있는 MCP 결과는 `{"result": 글}` 을 `ensure_ascii=False` 로 직렬화한 JSON 이 된다."""
        path, function, call = contract.MCP_RESULT_ENVELOPE
        source = self.source(path)
        body = ast.get_source_segment(source, _function(ast.parse(source), function))
        self.assertIn(call, body)

    def test_mcp_tools_use_fifty_thousand_limit(self):
        """`mcp_` 로 시작하는 도구의 기준이 50,000자이고 일반 기준보다 크지 않다."""
        path, name, limit, prefix, rule = contract.MCP_RESULT_LIMIT
        source = self.source(path)
        self.assertIn("%s: int = %s" % (name, format(limit, "_")), source)
        self.assertIn(prefix, source)
        self.assertIn(rule, source)

    def test_size_is_the_length_of_the_wrapped_text(self):
        """결과를 바꿀지는 감싼 글의 `len` 이 기준 이하인지로 정한다."""
        path, function, check = contract.MCP_RESULT_SIZE_CHECK
        source = self.source(path)
        body = ast.get_source_segment(source, _function(ast.parse(source), function))
        self.assertIn(check, body)


if __name__ == "__main__":
    unittest.main()
