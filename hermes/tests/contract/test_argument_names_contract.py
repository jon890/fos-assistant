# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""fos-ctx 가 플러그인 도구의 인자 이름을 읽는 Hermes 의 자리가 그대로인지 본다(fos-ctx README 의 인자 이름 안내).

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import os
import pathlib
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


@unittest.skipUnless(os.environ.get(SOURCE_ENV) or os.environ.get(REQUIRED_ENV), "HERMES_SOURCE 가 없다")
class HermesSourceTest(unittest.TestCase):
    def test_points_are_present(self):
        """도구 등록부에서 인자 이름을 읽는 자리와 결과 hook 이 인자를 받는 자리가 Hermes 소스에 그대로 있다."""
        source = os.environ.get(SOURCE_ENV)
        if not source:
            raise AssertionError("HERMES_CONTRACT_REQUIRED 인데 HERMES_SOURCE 가 없다")
        for key, (relative, text) in contract.ARGUMENT_NAME_POINTS.items():
            with self.subTest(point=key):
                self.assertIn(text, (pathlib.Path(source) / relative).read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
