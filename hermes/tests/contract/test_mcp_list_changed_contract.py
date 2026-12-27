# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""Control Plane 이 MCP 연결마다 목록 변경 알림을 보내며 기대는 Hermes 의 동작이 그대로인지 본다.

근거와 흐름은 `hermes/docs/contract/mcp-connectors.md` 의 "도구 정의의 갱신" 이 갖는다.
Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import os
import pathlib
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


class McpListChangedContractTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 도구 목록 변경 알림의 처리와 keepalive 간격을 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 도구 목록 변경 알림의 처리를 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def tree(self, path):
        return ast.parse((self.root / path).read_text(encoding="utf-8"))

    def function(self, path, name):
        for node in ast.walk(self.tree(path)):
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name == name:
                return ast.unparse(node)
        self.fail("%s 에 %s 가 없다" % (path, name))

    def test_notification_reloads_registered_tools(self):
        """목록 변경 알림을 받으면 목록을 다시 읽어 등록한다. 바뀌면 배포한 도구 설명이 Hermes 에 반영되지 않는다."""
        path, functions = contract.MCP_LIST_CHANGED
        for name, phrases in functions.items():
            source = self.function(path, name)
            for phrase in phrases:
                self.assertIn(phrase, source)

    def test_reconnect_keeps_registered_tools(self):
        """다시 연결해도 이미 등록한 도구 정의를 지킨다. 바뀌면 알림 없이 재연결만으로 갱신되므로 이 우회를 다시 본다."""
        path, name, phrase = contract.MCP_RECONNECT_KEEPS_TOOLS
        self.assertIn(phrase, self.function(path, name))

    def test_default_keepalive_is_longer_than_refresh_wait(self):
        """기본 keepalive 간격이 그대로다. 60초보다 짧아지면 keepalive 를 알림의 답으로 잘못 본다."""
        path, name, expected = contract.MCP_KEEPALIVE_SECONDS
        for node in ast.walk(self.tree(path)):
            if not isinstance(node, ast.Assign):
                continue
            target, value = node.targets[0], node.value
            pairs = zip(target.elts, value.elts) if isinstance(target, ast.Tuple) and isinstance(value, ast.Tuple) else [(target, value)]
            for left, right in pairs:
                if isinstance(left, ast.Name) and left.id == name:
                    self.assertEqual(expected, ast.literal_eval(right))
                    return
        self.fail("%s 에 %s 가 없다" % (path, name))


if __name__ == "__main__":
    unittest.main()
