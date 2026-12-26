# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""실행기 중계가 값 표식을 받는 길이 기대는 Hermes 의 동작이 그대로인지 본다(fos-assistant docs/features/platform/user-secret-store/design.md).

- `pre_tool_call` 의 `modify` 가 MCP 도구 인자에 병합되고, `tool_call` 중계도 실제 도구로 hook 을 다시 부른다
- hook 이 도구 실행보다 먼저 돌고, 도구 실행은 바뀐 인자로 인자 검사를 받는다
- 비내장 도구는 루트 `additionalProperties: false` 일 때만 선언하지 않은 인자를 거절하고, 모르는 인자 경고를 붙이지 않는다
- MCP 도구 인자를 그대로 서버에 보낸다

Hermes 없이 도는 검사는 fos-ctx 와 실행기가 같은 인자 이름을 쓰는지만 본다.
Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import os
import pathlib
import sys
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract
from plugin_loading import load_plugin


ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


class PluginValuesTest(unittest.TestCase):
    def test_fos_ctx_and_relay_use_the_same_argument(self):
        """fos-ctx 가 넣는 인자와 실행기 중계가 떼는 인자가 같은 이름이다."""
        plugin = load_plugin("fos_ctx_credential_contract", ROOT / "plugins/fos-ctx/__init__.py", self.addCleanup)
        # 중계 모듈은 실행기가 빈 패키지로 읽는다. 여기서는 상수만 소스에서 읽는다.
        tree = ast.parse((ROOT / "plugins/dashboard-profile-api/connector_launcher_relay.py").read_text(encoding="utf-8"))
        relay_arg = next(node.value.value for node in tree.body if isinstance(node, ast.Assign)
                         and any(isinstance(target, ast.Name) and target.id == "CREDENTIAL_ARG" for target in node.targets))
        self.assertEqual(sys.modules[plugin.__name__ + ".connector_policy"].CREDENTIAL_ARG, relay_arg)


@unittest.skipUnless(os.environ.get(SOURCE_ENV) or os.environ.get(REQUIRED_ENV), "HERMES_SOURCE 가 없다")
class HermesSourceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        source = os.environ.get(SOURCE_ENV)
        if not source:
            raise AssertionError("HERMES_CONTRACT_REQUIRED 인데 HERMES_SOURCE 가 없다")
        cls.root = pathlib.Path(source)

    def source(self, relative):
        return (self.root / relative).read_text(encoding="utf-8")

    def test_points_are_present(self):
        """선언한 자리의 글이 그 파일에 그대로 있다."""
        for key, (relative, text) in contract.CONNECTOR_CREDENTIAL_POINTS.items():
            with self.subTest(point=key):
                self.assertIn(text, self.source(relative))

    def test_hook_runs_before_tool_execution(self):
        """`handle_function_call` 안에서 hook 을 부르는 호출이 도구를 실행하는 호출보다 앞이다."""
        relative, function, hook, execute = contract.CONNECTOR_CREDENTIAL_ORDER
        tree = ast.parse(self.source(relative))
        found = [node for node in tree.body if isinstance(node, ast.FunctionDef) and node.name == function]
        self.assertTrue(found, "%s 에 %s 가 없다" % (relative, function))

        def lines(name):
            return sorted(call.lineno for call in ast.walk(found[0]) if isinstance(call, ast.Call)
                          and isinstance(call.func, ast.Name) and call.func.id == name)

        hooks, executes = lines(hook), lines(execute)
        self.assertTrue(hooks and executes, "%s 안에 %s 나 %s 호출이 없다" % (function, hook, execute))
        self.assertLess(hooks[0], executes[0])


if __name__ == "__main__":
    unittest.main()
