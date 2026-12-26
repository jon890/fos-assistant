"""고정 Hermes 소스에 개인 구독 실행의 넘김 규칙이 그대로 있는지 본다(Claude 구독 설계 「보조 호출과 하위 에이전트」).

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""
import ast
import json
import os
import pathlib
import re
import unittest

import yaml

import shared_path  # noqa: F401
import hermes_contract as contract

DECLARATION = pathlib.Path(__file__).resolve().parents[2] / "model-providers" / "claude-subscription" / "provider.json"


def _tree(relative):
    return ast.parse((pathlib.Path(os.environ["HERMES_SOURCE"]) / relative).read_text(encoding="utf-8"))


@unittest.skipUnless(os.environ.get("HERMES_SOURCE"), "HERMES_SOURCE가 없어 실제 소스 계약 검사를 건너뛴다")
class ClaudeSubscriptionRoutingContractTest(unittest.TestCase):
    def test_fallback_rules_still_exist(self):
        for relative, names in contract.AUXILIARY_ROUTING.items():
            defined = {node.name for node in ast.walk(_tree(relative))
                       if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))}
            for name in names:
                self.assertIn(name, defined, f"{relative} 에 {name} 이 없다")

    def test_personal_token_env_is_not_an_explicit_anthropic_setting(self):
        relative, name = contract.IMPLICIT_ENV_VARS
        assigned = next(node.value for node in ast.walk(_tree(relative))
                        if isinstance(node, ast.Assign) and any(
                            isinstance(target, ast.Name) and target.id == name for target in node.targets))
        values = {element.value for element in ast.walk(assigned) if isinstance(element, ast.Constant)}
        env = json.loads(DECLARATION.read_text(encoding="utf-8"))["credential"]["env"]
        self.assertIn(env, values)

    def test_connect_failed_pattern_matches_the_shared_resolution_failure_copy(self):
        # 원인을 가리지 못한 연결 실패(`CONNECT_FAILED`)는 provider 를 만들지 못한 실패를 공통 안내로 바꾸는 곳에 기댄다.
        # Hermes 를 올려 그 키나 영어 글이 바뀌면 선언 패턴이 맞지 않아 일반 실패로 떨어진다.
        relative, function, key = contract.RESOLUTION_FAILURE_COPY
        body = next(node for node in ast.walk(_tree(relative))
                    if isinstance(node, ast.FunctionDef) and node.name == function)
        keys = {node.value for node in ast.walk(body) if isinstance(node, ast.Constant)}
        self.assertIn(key, keys, f"{relative} 의 {function} 이 {key} 를 쓰지 않는다")
        copy = yaml.safe_load((pathlib.Path(os.environ["HERMES_SOURCE"]) / "locales" / "en.yaml").read_text(encoding="utf-8"))
        for part in key.split("."):
            copy = copy[part]
        patterns = [failure["pattern"] for failure in json.loads(DECLARATION.read_text(encoding="utf-8"))["failures"]
                    if failure["kind"] == "CONNECT_FAILED"]
        self.assertTrue(patterns)
        self.assertTrue(any(re.search(pattern, copy) for pattern in patterns), copy)


if __name__ == "__main__":
    unittest.main()
