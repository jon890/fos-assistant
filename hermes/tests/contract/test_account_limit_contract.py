# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""로컬 실제 검증 스택이 공용 모델 계정의 한도를 알아내며 기대는 로그인 파일의 형식이 그대로인지 본다.

`infra/local/model-account/provider-route.ts` 의 `providerStates` 는 모델을 부르지 않고 auth.json 만 읽어 어느 계정을 쓸지 정한다.
아래가 바뀌면 한도에 걸린 계정을 쓸 수 있다고 보고 계속 실패하거나, 풀린 계정으로 돌아오지 않는다.

- 계정은 최상위 `credential_pool` 아래 provider 이름마다 목록으로 저장한다
- 한도에 걸린 계정의 `last_status` 는 "exhausted", 다시 로그인해야 하는 계정은 "dead" 다
- 한도를 적을 때 그 상태와 적은 시각, 풀리는 시각을 함께 두고, 시각은 초 단위 숫자다

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import datetime
import os
import pathlib
import typing
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


class AccountLimitContractTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 로그인 파일의 한도 기록 형식을 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 한도 기록 형식을 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def tree(self, path):
        return ast.parse((self.root / path).read_text(encoding="utf-8"))

    def function(self, path, name):
        return next(node for node in ast.walk(self.tree(path))
                    if isinstance(node, ast.FunctionDef) and node.name == name)

    def test_status_values(self):
        """한도와 재로그인 상태의 값이 그대로다. 바뀌면 한도에 걸린 계정을 쓸 수 있는 계정으로 본다."""
        path, expected = contract.ACCOUNT_STATUS_VALUES
        found = {node.targets[0].id: node.value.value for node in self.tree(path).body
                 if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                 and isinstance(node.value, ast.Constant)}
        self.assertEqual(expected, {name: found.get(name) for name in expected})

    def test_limit_is_recorded_with_status_and_times(self):
        """한도를 적는 함수가 상태, 적은 시각, 풀리는 시각을 함께 둔다. 빠지면 언제 풀리는지 알 수 없다."""
        path, name, expected = contract.ACCOUNT_LIMIT_RECORD
        calls = [{keyword.arg: ast.unparse(keyword.value) for keyword in node.keywords}
                 for node in ast.walk(self.function(path, name)) if isinstance(node, ast.Call)]
        record = next((call for call in calls if "last_status" in call), {})
        self.assertIn("STATUS_EXHAUSTED", record.get("last_status", ""))
        self.assertEqual(expected, {key: record.get(key) for key in expected})
        source, function, expression = contract.ACCOUNT_LIMIT_RESET_SOURCE
        self.assertIn(expression, ast.unparse(self.function(source, function)))

    def test_record_fields_are_stored_under_their_names(self):
        """계정의 칸은 이름 그대로 저장한다. 바뀌면 상태가 비어 보여 한도에 걸린 계정을 계속 쓴다."""
        path, owner, fields = contract.ACCOUNT_LIMIT_FIELDS
        entry = next(node for node in ast.walk(self.tree(path))
                     if isinstance(node, ast.ClassDef) and node.name == owner)
        declared = {node.target.id for node in entry.body if isinstance(node, ast.AnnAssign)}
        self.assertLessEqual(set(fields), declared)
        self.assertIn("result[field_def.name] = value", ast.unparse(self.function(path, "to_dict")))

    def test_pool_section_name(self):
        """계정 목록은 auth.json 의 credential_pool 아래 provider 이름마다 둔다. 바뀌면 로그인이 없는 것으로 본다."""
        path, name, expressions = contract.ACCOUNT_POOL_WRITE
        body = ast.unparse(self.function(path, name))
        for expression in expressions:
            self.assertIn(expression, body)

    def test_reset_time_is_epoch_seconds(self):
        """풀리는 시각은 밀리초나 ISO 글로 와도 초 단위 숫자로 바꿔 저장한다. 바뀌면 풀리는 시각을 엉뚱하게 읽는다."""
        path, name, (context_path, context_name, expression) = contract.ACCOUNT_RESET_TIME
        self.assertIn(expression, ast.unparse(self.function(context_path, context_name)))
        scope = {"Any": typing.Any, "Optional": typing.Optional, "datetime": datetime.datetime}
        exec(compile(ast.Module([self.function(path, name)], []), path, "exec"), scope)
        for value in (1797892205, 1797892205000, "2026-12-21T22:30:05+00:00"):
            self.assertEqual(1797892205.0, scope[name](value))


if __name__ == "__main__":
    unittest.main()
