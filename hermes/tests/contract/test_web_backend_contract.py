"""비서의 웹 검색과 본문 읽기가 본문을 읽을 수 있는 서비스로 가는지 본다.

설정에 서비스 이름이 없으면 Hermes 는 key 없는 무료 서비스보다 이미지에 든 DDGS 패키지를 먼저 고른다. DDGS 는 본문을
읽지 못해 `web_extract` 가 늘 실패하고, 오류가 답에는 드러나지 않는다(2026-12-24 부터 나흘 동안 겪었다). 그래서 profile 틀이
이름을 정하고, Hermes 를 올릴 때 이 검사가 그 이름이 아직 통하는지 본다.

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import os
import pathlib
import re
import unittest

import yaml


ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


def template_web():
    text = (ROOT / "profile-template/config.yaml.template").read_text(encoding="utf-8")
    return yaml.safe_load(text)["web"]


class TemplateWebBackendTest(unittest.TestCase):
    def test_template_names_both_backends(self):
        """profile 틀이 검색과 본문 읽기의 서비스를 비워 두지 않는다. 비우면 본문을 읽지 못하는 서비스가 뽑힌다."""
        web = template_web()
        self.assertTrue(web.get("search_backend"))
        self.assertTrue(web.get("extract_backend"))


class HermesWebBackendTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 틀이 정한 이름이 통하는지 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 Hermes 의 웹 서비스 고르기를 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def source(self, path):
        return (self.root / path).read_text(encoding="utf-8")

    def test_named_backends_work_without_a_key_and_read_pages(self):
        """틀이 정한 두 서비스는 key 없이 돌고, 검색과 본문 읽기를 모두 하는 무료 서비스 목록에 있다."""
        keyless = self.source("plugins/web/keyless_mcp.py")
        ring = re.search(r"^_KEYLESS_RING = \(([^)]*)\)", keyless, re.MULTILINE)
        self.assertIsNotNone(ring, "key 없는 서비스 목록의 자리가 바뀌었다")
        names = re.findall(r'"([^"]+)"', ring.group(1))
        web = template_web()
        for field, reader in (("search_backend", "search"), ("extract_backend", "extract")):
            self.assertIn(web[field], names, field)
            self.assertIn("def %s_%s_keyless(" % (web[field], reader), keyless)

    def test_named_backend_wins_over_autodetect(self):
        """설정에 적은 이름이 Hermes 의 자동 선택보다 먼저다."""
        tools = self.source("tools/web_tools.py")
        self.assertIn('pin = _configured_backend("search_backend")', tools)
        self.assertIn('pin = _configured_backend("extract_backend")', tools)
        self.assertIn("pin or _get_backend()", tools)


if __name__ == "__main__":
    unittest.main()
