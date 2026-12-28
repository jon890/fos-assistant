"""비서의 웹 검색과 본문 읽기가 본문을 읽을 수 있는 서비스로 가는지 본다.

설정에 서비스 이름이 없으면 Hermes 는 key 없는 무료 서비스보다 이미지에 든 DDGS 패키지를 먼저 고른다. DDGS 는 본문을
읽지 못해 `web_extract` 가 늘 실패하고, 오류가 답에는 드러나지 않는다(2026-12-24 부터 나흘 동안 겪었다). 그래서 profile 틀이
이름을 정하고, Hermes 를 올릴 때 이 검사가 그 이름이 아직 통하는지 본다. 이름을 정한 서비스가 한도에 걸리면 다음 무료
서비스로 넘어가는지도 본다.

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import ast
import logging
import os
import pathlib
import re
import sys
import threading
import types
import typing
import unittest
from unittest import mock

import yaml


ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
# 한도에 걸린 호출을 다음 무료 서비스로 넘기는 데 쓰는 이름이다. 이 정의만 떼어 실행한다.
FAILOVER_NAMES = {
    "plugins/web/_common.py": {"_ORIGIN_HTTP_ERROR_RE", "is_origin_http_error"},
    "plugins/web/keyless_mcp.py": {
        "_BACKEND_KEYS", "_KEYLESS_RING", "_RATE_LIMIT_MARKERS", "_VENDOR_REFUSAL_RE", "_is_rate_limitish",
        "_is_search_failover_eligible", "_web_config_selects", "_vendor_pinned", "_ring_order", "_walk_ring",
        "search_with_failover", "extract_with_failover",
    },
}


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

    def failover(self):
        """Hermes 의 넘김 함수를 profile 틀의 `web` 설정으로 떼어 실행할 이름 공간을 만든다."""
        namespace = {
            "re": re, "Any": typing.Any, "logger": logging.getLogger(__name__),
            "provider_tier": lambda name: "auto",
            # 이름이 고정되지 않으면 이 자리(parallel)부터 돌아 아래 검사가 실패한다.
            "_ring_lock": threading.Lock(), "_ring_cursor": 1,
        }
        for relative, names in FAILOVER_NAMES.items():
            nodes = []
            for node in ast.parse(self.source(relative)).body:
                targets = [node] if isinstance(node, ast.FunctionDef) else getattr(node, "targets", [])
                defined = {getattr(target, "name", getattr(target, "id", None)) for target in targets}
                if defined & names:
                    nodes.append(node)
            exec(compile(ast.Module(body=nodes, type_ignores=[]), relative, "exec"), namespace)
            self.assertEqual(names - set(namespace), set(), "%s 의 넘김 자리가 바뀌었다" % relative)
        web_tools = types.ModuleType("tools.web_tools")
        web_tools._load_web_config = template_web
        tools = types.ModuleType("tools")
        tools.web_tools = web_tools
        patcher = mock.patch.dict(sys.modules, {"tools": tools, "tools.web_tools": web_tools})
        patcher.start()
        self.addCleanup(patcher.stop)
        return namespace

    def test_rate_limited_search_moves_to_the_next_free_service(self):
        """이름을 정해도 검색이 한도에 걸리면 다음 무료 서비스가 받고, 다음 호출은 정한 서비스부터 다시 한다."""
        namespace = self.failover()
        named = template_web()["search_backend"]
        called = []
        error = {"text": "Keyless Exa search failed: rate limit exceeded"}

        def searcher(vendor):
            def search(query, limit):
                called.append(vendor)
                if vendor == named:
                    return {"success": False, "error": error["text"]}
                return {"success": True, "data": {}}
            return search

        namespace["_KEYLESS_SEARCHERS"] = {vendor: searcher(vendor) for vendor in namespace["_KEYLESS_RING"]}
        for _ in range(2):
            called.clear()
            result = namespace["search_with_failover"](named, "q", 5)
            self.assertEqual(called, [named, "parallel"])
            self.assertEqual(result["data"]["served_by"], "parallel")
        called.clear()
        error["text"] = "Keyless Exa search failed: HTTP 400: invalid query"
        self.assertFalse(namespace["search_with_failover"](named, "q", 5)["success"])
        self.assertEqual(called, [named])

    def test_extract_moves_only_when_every_page_is_rate_limited(self):
        """본문 읽기는 담긴 주소가 모두 한도 오류일 때만 넘어가고, 페이지가 스스로 낸 429 는 세지 않는다."""
        namespace = self.failover()
        named = template_web()["extract_backend"]
        called = []
        errors = []

        def extractor(vendor):
            def extract(urls):
                called.append(vendor)
                return [{"url": url, "error": error if vendor == named else ""} for url, error in zip(urls, errors)]
            return extract

        namespace["_KEYLESS_EXTRACTORS"] = {vendor: extractor(vendor) for vendor in namespace["_KEYLESS_RING"]}
        for first, expected in (
            (["rate limit exceeded", "429 too many requests"], [named, "parallel"]),
            (["rate limit exceeded", ""], [named]),
            (["HTTP 429 from origin", "HTTP 429 from origin"], [named]),
        ):
            with self.subTest(errors=first):
                called.clear()
                errors[:] = first
                namespace["extract_with_failover"](named, ["a", "b"])
                self.assertEqual(called, expected)

    def test_named_provider_uses_the_failover(self):
        """정한 서비스의 provider 가 key 없이 부를 때 위의 넘김 함수를 지난다."""
        web = template_web()
        common = self.source("plugins/web/_common.py")
        for field, kind in (("search_backend", "search"), ("extract_backend", "extract")):
            provider = self.source("plugins/web/%s/provider.py" % web[field])
            self.assertIn('keyless_%s("%s", "%s"' % (kind, web[field].capitalize(), web[field]), provider)
            self.assertIn("return %s_with_failover(name" % kind, common)


if __name__ == "__main__":
    unittest.main()
