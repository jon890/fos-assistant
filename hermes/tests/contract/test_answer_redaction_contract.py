# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""모델이 JSON 으로 답하는 칸의 이름이 Hermes 의 비밀값 가리기에 걸리지 않는지 실제 가리기 함수로 본다.

Hermes 는 마지막 답의 `"password": 4` 를 `"password": "***"` 로 바꾼다. 로그인 판단의 답이 이렇게 바뀌어 카드에 아이디와
비밀번호 칸이 나오지 않은 적이 있다. 칸 이름은 백엔드의 지시문과 코드에서 뽑는다.

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
BACKEND = pathlib.Path(__file__).resolve().parents[3] / "backend"
# `"이름":` 과 Java 글 안의 `\"이름\":` 이다. 삼항 연산의 `"a" : "b"` 는 콜론 앞에 빈칸이 있어 걸리지 않는다.
FIELD_RE = re.compile(r'\\?"([A-Za-z0-9_.-]{1,64})\\?":')
VALUES = ("4", '"값"', '"a8F3kd93jfLq02mZx81"')
PROBE = """
import importlib, json, sys
sys.path.insert(0, sys.argv[1])
redact = getattr(importlib.import_module(sys.argv[2]), sys.argv[3])
print(json.dumps([redact(text) for text in json.load(sys.stdin)]))
"""


def answer_fields():
    """백엔드의 지시문과 코드에 적힌 JSON 칸 이름이다."""
    files = [path for root in sorted(BACKEND.glob("*/src/main")) for path in root.rglob("*") if path.suffix in {".java", ".txt"}]
    return sorted({name for path in files for name in FIELD_RE.findall(path.read_text(encoding="utf-8"))})


class AnswerRedactionContractTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 가리기 함수에 우리 칸 이름을 넣어 본다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 마지막 답 가리기를 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def redact(self, texts):
        """다른 테스트의 모듈과 사용자의 Hermes 설정이 섞이지 않게 새 프로세스와 빈 집에서 부른다."""
        with tempfile.TemporaryDirectory() as home:
            done = subprocess.run([sys.executable, "-c", PROBE, str(self.root), *contract.ANSWER_REDACTOR], input=json.dumps(texts),
                                  capture_output=True, text=True, check=False, cwd=home,
                                  env={"HOME": home, "HERMES_HOME": home, "PATH": os.environ.get("PATH", "")})
        self.assertEqual(0, done.returncode, done.stderr[-2000:])
        return json.loads(done.stdout)

    def test_final_answer_passes_the_redactor(self):
        """마지막 답을 저장하는 함수가 비밀값 가리기를 부른다. 자리가 바뀌면 아래 두 검사가 보는 함수도 다시 고른다."""
        file, function, called = contract.ANSWER_REDACTION
        tree = ast.parse((self.root / file).read_text(encoding="utf-8"))
        storage = next(node for node in ast.walk(tree) if isinstance(node, ast.FunctionDef) and node.name == function)
        self.assertIn(called, {node.func.id for node in ast.walk(storage) if isinstance(node, ast.Call) and isinstance(node.func, ast.Name)})

    def test_password_number_is_masked(self):
        """`password` 칸의 번호는 가려진다. 가려지지 않게 바뀌면 이 계약과 문서를 고친다."""
        self.assertEqual(['{"password": "***"}'], self.redact(['{"password": 4}']))

    def test_our_answer_fields_are_kept(self):
        """우리가 모델에게 시키는 JSON 칸은 하나도 가려지지 않는다. 걸린 칸은 지시문과 읽는 코드에서 다른 이름으로 바꾼다."""
        names = answer_fields()
        self.assertIn("passwordField", names)
        texts = ['{"%s": %s}' % (name, value) for name in names for value in VALUES]
        self.assertEqual([], [text for text, shown in zip(texts, self.redact(texts), strict=True) if text != shown])


if __name__ == "__main__":
    unittest.main()
