"""이름만 있는 기본 제공자의 profile 틀과 고정 Hermes 의 기대는 자리를 본다(hermes/docs/contract/runs-api.md 「기본 제공자가 먼저 준비된다」).

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""
import ast
import os
import pathlib
import re
import unittest

import yaml

import shared_path  # noqa: F401
import hermes_contract as contract

SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
HERMES = pathlib.Path(__file__).resolve().parents[2]
UNSELECTED_JAVA = HERMES.parent / ("backend/core/src/main/java/com/bifos/assistant/hermes/application/dto/UnselectedProvider.java")


def _template(kind):
    return yaml.safe_load((HERMES / kind / "config.yaml.template").read_text(encoding="utf-8"))


class UnselectedProviderTemplateTest(unittest.TestCase):
    def test_templates_name_the_provider_control_plane_ignores(self):
        """두 profile 틀의 이름만 있는 제공자가 Control Plane 이 걸러 내는 이름과 같다."""
        name = re.search(r'NAME = "([^"]+)"', UNSELECTED_JAVA.read_text(encoding="utf-8")).group(1)
        for kind in ("profile-template", "judge-profile"):
            with self.subTest(kind=kind):
                self.assertEqual(list(_template(kind)["providers"]), [name])
                self.assertEqual(list(_template(kind)["providers"][name]["models"]), [name])

    def test_summary_before_the_answer_never_reaches_the_named_provider(self):
        """답하기 전 요약이 기본 제공자로 가지 않게 문맥 길이와 메시지 수 한도를 닿을 수 없게 크게 둔다."""
        config = _template("profile-template")
        (entry,) = config["providers"].values()
        (model,) = entry["models"].values()
        self.assertGreaterEqual(model["context_length"], 100_000_000)
        self.assertGreaterEqual(config["compression"]["hygiene_hard_message_limit"], 100_000_000)

    def test_failed_summary_keeps_the_conversation(self):
        """요약이 실패하면 앞 내용을 버리지 않고 실행을 실패로 남기는 설정을 켠다."""
        self.assertIs(_template("profile-template")["compression"]["abort_on_summary_failure"], True)


@unittest.skipUnless(os.environ.get(SOURCE_ENV) or os.environ.get(REQUIRED_ENV), "HERMES_SOURCE 가 없어 실제 소스 계약 검사를 건너뛴다")
class UnselectedProviderContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            raise AssertionError("HERMES_CONTRACT_REQUIRED 인데 HERMES_SOURCE 가 없다")
        cls.root = pathlib.Path(os.environ[SOURCE_ENV])

    def test_hermes_still_has_the_places_we_rely_on(self):
        """고정 Hermes 에 답하기 전 요약 함수, 요약 설정 이름, 한도 실패 글이 그대로 있다."""
        for relative, (functions, texts) in contract.UNSELECTED_PROVIDER.items():
            source = (self.root / relative).read_text(encoding="utf-8")
            defined = {node.name for node in ast.walk(ast.parse(source))
                       if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))}
            for name in functions:
                self.assertIn(name, defined, f"{relative} 에 {name} 이 없다")
            for text in texts:
                self.assertIn(text, source, f"{relative} 에 {text} 가 없다")


if __name__ == "__main__":
    unittest.main()
