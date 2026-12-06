"""실제 공급자에 접속하지 않고 상품 페이지 읽기의 요청, 넘김, 기록을 확인한다."""

import asyncio
from contextlib import asynccontextmanager, contextmanager
import json
import os
import sys
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock, patch

from test_fos_ctx import PluginFixture


PAGE = "https://shop.example.com/product"
FINAL = "https://sale.example.com/product"
HTML = "<meta property='og:image' content='/photo.jpg'>"
FIRECRAWL = "https://firecrawl.example.com/v2/scrape"
JINA = "https://r.jina.ai/"


class ProductPageReadersTest(PluginFixture):
    def setUp(self):
        super().setUp()
        self.tool = sys.modules[self.plugin.__name__ + ".product_page"]
        self.readers = sys.modules[self.plugin.__name__ + ".product_page_readers"]
        self.calls = []
        self.responses = []
        self.safe = AsyncMock(return_value=True)
        self.validate = Mock(side_effect=lambda urls: (urls, [0], {}, None))
        self.website_policy = Mock(return_value=None)
        self.keyless = SimpleNamespace(keyless_enabled=lambda: True, provider_tier=lambda _name: "free")
        self.enterContext(patch.dict(sys.modules, {
            "plugins.web.firecrawl.provider": SimpleNamespace(
                _FIRECRAWL_CLOUD_API_URL=FIRECRAWL.removesuffix("/v2/scrape"),
                _extract_scrape_payload=lambda result: result.get("data", result),
            ),
            "plugins.web.keyless_mcp": self.keyless,
            "tools.url_safety": SimpleNamespace(async_is_safe_url=self.safe),
            "tools.web_tools_extract": SimpleNamespace(_validate_extract_urls=self.validate),
            "tools.website_policy": SimpleNamespace(check_website_access=self.website_policy),
            "httpx": SimpleNamespace(AsyncClient=self.client, RequestError=OSError, TimeoutException=TimeoutError),
        }))
        self.enterContext(patch.dict(os.environ, {self.readers.PROVIDER_SETTING: "firecrawl,jina"}))

    @asynccontextmanager
    async def client(self, **options):
        self.assertFalse(options["follow_redirects"])
        self.assertEqual(options["timeout"], self.readers.SCRAPE_TIMEOUT)
        yield SimpleNamespace(stream=self.stream)

    @asynccontextmanager
    async def stream(self, method, url, **options):
        self.calls.append((method, url, options))
        response = self.responses.pop(0)
        if isinstance(response, Exception):
            raise response
        status, body = response

        async def raw():
            yield json.dumps(body).encode()

        yield SimpleNamespace(status_code=status, headers={}, aiter_raw=raw)

    def firecrawl(self, *, url=FINAL, status=200):
        return 200, {"success": True, "data": {"metadata": {"url": url, "statusCode": status}, "rawHtml": HTML}}

    def jina(self, *, url=FINAL, **fields):
        return 200, {"code": 200, "status": 20000, "data": {"url": url, "html": HTML, **fields}}

    def read(self):
        with self.assertLogs(self.plugin.logger, level="INFO") as logs:
            result = json.loads(asyncio.run(self.tool.handle({"url": PAGE})))
        rows = [record.getMessage() for record in logs.records if record.getMessage().startswith("product_page_read ")]
        self.assertEqual(len(rows), 1)
        self.assertNotIn(PAGE, rows[0])
        self.assertNotIn(FINAL, rows[0])
        self.assertNotIn("photo.jpg", rows[0])
        metric = json.loads(rows[0].split(" ", 1)[1])
        self.assertGreater(metric.pop("ended_at"), 0)
        self.assertEqual(metric.get("error_type"), result.get("error_type"))
        return result, metric

    @contextmanager
    def refuse_at(self, guard, address, refusal):
        original = guard.side_effect
        target = [address] if guard is self.validate else address

        def check(value):
            if value == target:
                return refusal
            return original(value) if original else guard.return_value

        guard.side_effect = check
        try:
            yield
        finally:
            guard.side_effect = original

    def test_firecrawl_reads_origin_html_without_needing_jina(self):
        self.responses.append(self.firecrawl())
        result, metric = self.read()
        self.assertEqual(result, {"base": FINAL, "images": [{"kind": "og", "url": "/photo.jpg", "size": 0}], "_read": metric})
        self.assertEqual(metric, {"provider": "firecrawl", "fallbacks": 0,
                                  "attempts": [{"provider": "firecrawl", "outcome": "ok"}]})
        self.assertEqual(self.calls, [("POST", FIRECRAWL, {
            "headers": {"Accept": "application/json", "Accept-Encoding": "identity"},
            "json": {"url": PAGE, "formats": ["rawHtml"], "timeout": 12_000},
        })])
        self.assertEqual([call.args[0] for call in self.safe.await_args_list], [PAGE, FINAL])

    def test_falls_through_http_429_5xx_and_timeouts_and_records_both_attempts(self):
        for first, outcome in [((429, {}), "http_429"), ((503, {}), "http_503"),
                               (self.firecrawl(status=503), "origin_503"), (TimeoutError(PAGE), "timeout")]:
            with self.subTest(outcome=outcome):
                self.responses[:] = [first, self.jina()]
                self.calls.clear()
                result, metric = self.read()
                self.assertEqual(result["base"], FINAL)
                self.assertEqual(metric, {"provider": "jina", "fallbacks": 1, "attempts": [
                    {"provider": "firecrawl", "outcome": outcome}, {"provider": "jina", "outcome": "ok"},
                ]})
                self.assertEqual(self.calls[1], ("POST", JINA, {
                    "headers": {"Accept": "application/json", "Accept-Encoding": "identity",
                                "X-Respond-With": "html", "X-Base": "final"},
                    "json": {"url": PAGE},
                }))

    def test_provider_list_can_reorder_or_remove_a_provider(self):
        for setting in ("jina,firecrawl", "jina"):
            with self.subTest(setting=setting), patch.dict(os.environ, {self.readers.PROVIDER_SETTING: setting}):
                self.responses.append(self.jina())
                self.assertEqual(self.read()[1]["provider"], "jina")
        self.assertEqual([call[1] for call in self.calls], [JINA, JINA])

    def test_origin_4xx_ends_the_read_even_if_another_provider_is_configured(self):
        for order, response, code in [("firecrawl,jina", self.firecrawl(status=429), "firecrawl_origin_429"),
                                      ("jina,firecrawl", self.jina(warning=f"Target URL returned error 404: {PAGE}"),
                                       "jina_origin_404")]:
            with self.subTest(order=order), patch.dict(os.environ, {self.readers.PROVIDER_SETTING: order}):
                self.responses.append(response)
                result, metric = self.read()
                self.assertEqual(result["error_type"], "product_page_" + code)
                self.assertNotIn(PAGE, result["error"])
                self.assertEqual(metric["fallbacks"], 0)
        self.assertEqual([call[1] for call in self.calls], [FIRECRAWL, JINA])

    def test_blocked_request_never_reaches_a_provider(self):
        cases = (
            (self.validate, ([], [], {}, None)),
            (self.validate, ([PAGE], [0], {}, '{"error":"주소에 토큰이 있어 막았다"}')),
            (self.safe, False),
            (self.website_policy, {"host": "shop.example.com", "rule": "deny"}),
        )
        for guard, refusal in cases:
            with self.subTest(refusal=refusal), self.refuse_at(guard, PAGE, refusal):
                result, metric = self.read()
                self.assertEqual(result["error_type"], "product_page_url_blocked")
                self.assertEqual(metric["attempts"], [])
                self.assertEqual(self.calls, [])

    def test_blocked_final_url_never_reaches_the_next_provider(self):
        cases = (
            (self.validate, ([], [], {}, None)),
            (self.validate, ([FINAL], [0], {}, '{"error":"주소에 토큰이 있어 막았다"}')),
            (self.safe, False),
            (self.website_policy, {"host": "sale.example.com", "rule": "deny"}),
        )
        for name, first_url, first, later in [("firecrawl", FIRECRAWL, self.firecrawl(), self.jina()),
                                              ("jina", JINA, self.jina(), self.firecrawl())]:
            order = "firecrawl,jina" if name == "firecrawl" else "jina,firecrawl"
            for guard, refusal in cases:
                with (self.subTest(provider=name, refusal=refusal),
                      patch.dict(os.environ, {self.readers.PROVIDER_SETTING: order}),
                      self.refuse_at(guard, FINAL, refusal)):
                    self.responses[:] = [first, later]
                    self.calls.clear()
                    result, metric = self.read()
                    self.assertEqual(result["error_type"], f"product_page_{name}_redirect_blocked")
                    self.assertEqual(metric["attempts"], [{"provider": name, "outcome": "redirect_blocked"}])
                    self.assertEqual([call[1] for call in self.calls], [first_url])

    def test_all_failures_preserve_last_provider_code_and_record_each_reason(self):
        self.responses[:] = [(429, {"error": PAGE}), self.jina(url=None)]
        result, metric = self.read()
        self.assertEqual(result["error_type"], "product_page_jina_missing_final_url")
        self.assertEqual(metric, {"provider": None, "fallbacks": 1, "error_type": result["error_type"], "attempts": [
            {"provider": "firecrawl", "outcome": "http_429"}, {"provider": "jina", "outcome": "missing_final_url"},
        ]})

    def test_explicitly_disabled_free_access_and_invalid_configuration_send_no_requests(self):
        with patch.dict(os.environ, {self.readers.PROVIDER_SETTING: "firecrawl,firecrawl"}):
            self.assertEqual(self.read()[0]["error_type"], "product_page_provider_config")
        self.keyless.keyless_enabled = lambda: False
        self.assertEqual(self.read()[0]["error_type"], "product_page_keyless_off")
        self.assertEqual(self.calls, [])

    def test_paid_firecrawl_tier_is_skipped_and_oversized_responses_are_rejected(self):
        self.keyless.provider_tier = lambda _name: "paid"
        self.responses.append(self.jina())
        with patch.object(self.readers, "MAX_RESPONSE_BYTES", 1):
            result, metric = self.read()
        self.assertEqual(result["error_type"], "product_page_jina_too_large")
        self.assertEqual(metric["attempts"], [{"provider": "firecrawl", "outcome": "paid_tier"},
                                             {"provider": "jina", "outcome": "too_large"}])
        self.assertEqual([call[1] for call in self.calls], [JINA])
