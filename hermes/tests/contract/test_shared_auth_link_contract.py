# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""로컬 실제 검증 스택의 슬롯들이 Codex 로그인 파일을 링크로 함께 쓰며 기대는 Hermes 의 동작이 그대로인지 본다.

슬롯마다 Hermes 집의 auth.json, auth.lock 은 공용 폴더를 가리키는 링크다(infra/local/README.md 「모델 계정」).
그래서 아래 세 가지가 깨지면 슬롯마다 갱신 토큰이 갈라지거나 잠금이 따로 걸린다.

- 로그인 잠금 파일은 auth.json 경로의 접미사만 바꾼 이웃이다(링크인 auth.lock 을 연다)
- 저장은 링크를 따라 진짜 파일 자리로 rename 하고 링크를 남긴다
- 임시 파일은 진짜 파일 옆에 두고 그 자리로 바꿔 넣는다

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import os
import pathlib
import tempfile
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


def _function(tree, name):
    return next(
        node for node in ast.walk(tree) if isinstance(node, ast.FunctionDef) and node.name == name
    )


class SharedAuthLinkContractTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 로그인 잠금 자리와 링크를 지키는 원자적 저장을 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 로그인 파일 공유의 Hermes 동작을 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def body(self, path, function):
        source = (self.root / path).read_text(encoding="utf-8")
        return ast.get_source_segment(source, _function(ast.parse(source), function))

    def test_auth_lock_is_sibling_of_auth_file(self):
        """로그인 잠금은 링크를 따라간 auth.json 옆의 auth.lock 이다. 다르면 슬롯끼리 다른 파일을 잠가 갱신이 겹친다."""
        path, function, (caller_path, caller) = contract.AUTH_STORE_LOCK
        node = _function(ast.parse((self.root / path).read_text(encoding="utf-8")), function)
        node.returns = None
        for arg in node.args.args + node.args.kwonlyargs:
            arg.annotation = None
        namespace = {"os": os, "Path": pathlib.Path}
        exec(compile(ast.Module(body=[node], type_ignores=[]), path, "exec"), namespace)
        lock = namespace[function]
        with tempfile.TemporaryDirectory() as folder:
            shared = pathlib.Path(folder, "codex-auth")
            shared.mkdir()
            (shared / "auth.json").write_text("{}", encoding="utf-8")
            link = pathlib.Path(folder, "auth.json")
            link.symlink_to("codex-auth/auth.json")
            self.assertEqual(os.path.realpath(shared / "auth.lock"), str(lock(link)))
            self.assertEqual(shared / "auth.lock", lock(shared / "auth.json"))
        self.assertIn("%s(auth_path)" % function, self.body(caller_path, caller))

    def test_publish_path_follows_symlink(self):
        """저장할 자리는 링크면 링크가 가리키는 진짜 파일이다. 링크를 덮어쓰면 그 슬롯만의 파일이 생겨 토큰이 갈라진다."""
        path, function = contract.ATOMIC_PUBLISH_PATH
        namespace = {"os": os}
        exec(self.body(path, function), namespace)
        publish = namespace[function]
        with tempfile.TemporaryDirectory() as folder:
            shared = pathlib.Path(folder, "codex-auth")
            shared.mkdir()
            real = shared / "auth.json"
            real.write_text("{}", encoding="utf-8")
            link = pathlib.Path(folder, "auth.json")
            link.symlink_to("codex-auth/auth.json")
            self.assertEqual(publish(str(link)), os.path.realpath(real))
            self.assertEqual(publish(str(real)), str(real))

    def test_atomic_write_stages_beside_and_replaces_through_link(self):
        """원자적 저장은 임시 파일을 진짜 파일 옆에 만들고 링크를 따라 바꿔 넣는다. 둘 중 하나가 빠지면 링크가 진짜 파일로 바뀐다."""
        path, function, calls = contract.ATOMIC_WRITE
        body = self.body(path, function)
        for call in calls:
            self.assertIn(call + "(", body)
        self.assertIn("_publish_path(", self.body(path, "atomic_replace"))
        self.assertIn("_publish_path(", self.body(path, "mkstemp_beside"))


if __name__ == "__main__":
    unittest.main()
