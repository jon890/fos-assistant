"""실제 공급자에 접속하지 않고 상품 페이지 읽기의 요청, 넘김, 기록을 확인한다."""

import asyncio
import base64
from contextlib import asynccontextmanager, contextmanager
import json
import os
import sys
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock, patch

from test_fos_ctx import PluginFixture


PAGE = "https://shop.example.com/product"
FINAL = "https://sale.example.com/product"
PHOTO = "https://sale.example.com/photo.jpg"
HTML = "<meta property='og:image' content='/photo.jpg'>"
FIRECRAWL = "https://firecrawl.example.com/v2/scrape"
JINA = "https://r.jina.ai/"
BROWSER = "https://control.example.com/internal/hermes/product-page-browser"
CTX = {"v": 1, "session_id": "session", "root_session_id": "session", "tool_call_id": "call", "sig": "test-signature"}


class ProductPageReadersTest(PluginFixture):
    def setUp(self):
        super().setUp()
        self.tool = sys.modules[self.plugin.__name__ + ".product_page"]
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
            "utils.url_safety": SimpleNamespace(async_is_safe_url=self.safe),
            "tools.web_tools_extract": SimpleNamespace(_validate_extract_urls=self.validate),
            "tools.website_policy": SimpleNamespace(check_website_access=self.website_policy),
            "httpx": SimpleNamespace(AsyncClient=self.client, RequestError=OSError, TimeoutException=TimeoutError),
        }))
        self.enterContext(patch.dict(os.environ, {self.tool.PROVIDER_SETTING: "firecrawl,jina"}))
        self.enterContext(patch.object(self.tool, "guard_url", return_value=BROWSER.replace("product-page-browser", "tool-guard")))
        self.enterContext(patch.object(self.tool, "_read_token", return_value="test-token"))

    @asynccontextmanager
    async def client(self, **options):
        self.assertFalse(options["follow_redirects"])
        self.assertIn(options["timeout"], (self.tool.SCRAPE_TIMEOUT, self.tool.BROWSER_TIMEOUT))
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

    def test_description_uses_photo_address_only_for_a_requested_photo(self):
        """도구 설명은 보통 때 페이지 주소를, 사용자가 특정 사진을 달라고 한 때만 그 사진 주소를 쓰게 한다."""
        description = self.tool.SCHEMA["description"]
        self.assertIn("읽은 상품 페이지 주소를 그대로 link: 뒤에 쓴다.", description)
        self.assertIn("특정 사진(뒷면, 다른 색)을 달라고 했으면 페이지 주소 대신 그 사진의 url 을 link: 뒤에 쓴다.", description)
        self.assertIn("사진 후보가 있을 때만 그렇게 한다", description)
        self.assertIn("images 가 비면 원본 사진은 확보하지 못한 것이다", description)
        self.assertIn("후보의 주소를 찾은 것과 image_generate 에서 그 사진을 받은 것은 다르다", description)

    def test_address_check_calls_the_old_name_when_the_new_one_is_absent(self):
        """새 이름이 없는 버전에서는 주소 안전 검사가 옛 이름의 모듈을 부른다."""
        old = AsyncMock(return_value=True)
        with patch.dict(sys.modules, {"utils.url_safety": None,
                                      "tools.url_safety": SimpleNamespace(async_is_safe_url=old)}):
            self.assertEqual(PAGE, asyncio.run(self.tool._check_url(PAGE)))
        old.assert_awaited_once_with(PAGE)
        self.safe.assert_not_awaited()

    def firecrawl(self, *, url=FINAL, status=200):
        return 200, {"success": True, "data": {"metadata": {"url": url, "statusCode": status}, "rawHtml": HTML}}

    def jina(self, *, url=FINAL, **fields):
        return 200, {"code": 200, "status": 20000, "data": {"url": url, "html": HTML, **fields}}

    def read(self, context=None, page=PAGE):
        with self.assertLogs(self.plugin.logger, level="INFO") as logs:
            result = json.loads(asyncio.run(self.tool.handle({"url": page, "_fos_ctx": context})))
        rows = [record.getMessage() for record in logs.records if record.getMessage().startswith("product_page_read ")]
        self.assertEqual(len(rows), 1)
        self.assertNotIn(PAGE, rows[0])
        self.assertNotIn(FINAL, rows[0])
        self.assertNotIn("photo.jpg", rows[0])
        metric = json.loads(rows[0].split(" ", 1)[1])
        self.assertGreater(metric.pop("ended_at"), 0)
        self.assertEqual(metric.get("error_type"), result.get("error_type"))
        return result, metric

    def browser(self, *, url=FINAL, status=200, location=None):
        response = {"outcome": "response", "url": url, "status": status}
        if status == 200:
            response.update(html=base64.b64encode(HTML.encode()).decode(), contentType="text/html; charset=utf-8")
        if location is not None:
            response["location"] = location
        return 200, response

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

    def test_http_page_address_is_read_over_https(self):
        """검색 결과가 준 http 상품 주소는 거절하지 않고 https 로 바꿔 읽는다."""
        self.responses.append(self.firecrawl())
        result, _ = self.read(page=PAGE.replace("https://", "http://"))
        self.assertEqual([image["url"] for image in result["images"]], [PHOTO])
        self.validate.assert_any_call([PAGE])

    def test_firecrawl_reads_origin_html_without_needing_jina(self):
        self.responses.append(self.firecrawl())
        result, metric = self.read()
        self.assertEqual(result, {"base": FINAL, "images": [{"kind": "og", "url": PHOTO, "size": 0}], "_read": metric})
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
            with self.subTest(setting=setting), patch.dict(os.environ, {self.tool.PROVIDER_SETTING: setting}):
                self.responses.append(self.jina())
                self.assertEqual(self.read()[1]["provider"], "jina")
        self.assertEqual([call[1] for call in self.calls], [JINA, JINA])

    def test_browser_does_not_run_when_only_one_free_provider_is_configured(self):
        with patch.dict(os.environ, {self.tool.PROVIDER_SETTING: "jina"}):
            self.responses.append(TimeoutError(PAGE))
            result, metric = self.read(CTX)
        self.assertEqual(result["error_type"], "product_page_jina_timeout")
        self.assertEqual(metric["attempts"], [{"provider": "jina", "outcome": "timeout"}])
        self.assertEqual([call[1] for call in self.calls], [JINA])

    def test_origin_4xx_ends_the_read_even_if_another_provider_is_configured(self):
        for order, response, code in [("firecrawl,jina", self.firecrawl(status=429), "firecrawl_origin_429"),
                                      ("jina,firecrawl", self.jina(warning=f"Target URL returned error 404: {PAGE}"),
                                       "jina_origin_404")]:
            with self.subTest(order=order), patch.dict(os.environ, {self.tool.PROVIDER_SETTING: order}):
                self.responses.append(response)
                result, metric = self.read()
                self.assertEqual(result["error_type"], "product_page_" + code)
                self.assertNotIn(PAGE, result["error"])
                self.assertEqual(metric["fallbacks"], 0)
        self.assertEqual([call[1] for call in self.calls], [FIRECRAWL, JINA])

    def test_origin_405_stops_with_alternate_and_reporting_guidance(self):
        """판매처 405 는 브라우저로 우회하지 않고, 확인한 다른 판매처 사진만 쓰도록 안내한다."""
        self.responses.append(self.firecrawl(status=405))
        result, metric = self.read(CTX)
        self.assertEqual(result["error_type"], "product_page_firecrawl_origin_405")
        self.assertIn("상품 페이지가 정상으로 답하지 않았다(상태 405)", result["error"])
        self.assertIn("같은 상품 페이지를 다른 도구나 브라우저로 다시 열어 이 제한을 피하지 않는다", result["error"])
        self.assertIn("모델·색상 등 부탁한 조건이 같은 상품으로 확인된 사진만 쓴다", result["error"])
        self.assertIn("그 출처를 알리고 원본을 썼다고 하지 않는다", result["error"])
        self.assertIn("확인된 사진이 없으면 그리지 않고", result["error"])
        self.assertEqual(metric["attempts"], [{"provider": "firecrawl", "outcome": "origin_405"}])
        self.assertEqual([call[1] for call in self.calls], [FIRECRAWL])

    def test_product_information_without_image_does_not_produce_photo_candidates(self):
        """상품 정보가 읽혀도 사진 주소가 없으면 후보는 비고 같은 상품 사진을 받았다고 할 수 없다."""
        self.responses.append((200, {"success": True, "data": {
            "metadata": {"url": FINAL, "statusCode": 200}, "rawHtml": "<h1>Example A100 blue</h1>"
        }}))
        result, metric = self.read(CTX)
        self.assertEqual(result["images"], [])
        self.assertEqual(metric["provider"], "firecrawl")
        self.assertEqual([call[1] for call in self.calls], [FIRECRAWL])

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
                      patch.dict(os.environ, {self.tool.PROVIDER_SETTING: order}),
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

    def test_browser_runs_last_and_the_redirect_is_checked_before_opening(self):
        self.responses[:] = [(429, {}), TimeoutError(PAGE), self.browser(url=PAGE, status=302, location=FINAL), self.browser()]
        result, metric = self.read(CTX)
        self.assertEqual(result["base"], FINAL)
        self.assertEqual(result["images"], [{"kind": "og", "url": PHOTO, "size": 0}])
        self.assertEqual(metric, {"provider": "browser", "fallbacks": 2, "attempts": [
            {"provider": "firecrawl", "outcome": "http_429"}, {"provider": "jina", "outcome": "timeout"},
            {"provider": "browser", "outcome": "ok"},
        ]})
        for (_, endpoint, options), address in zip(self.calls[2:], [PAGE, FINAL], strict=True):
            self.assertEqual(endpoint, BROWSER)
            self.assertEqual(options["json"], {"url": address, "_fos_ctx": CTX})
            self.assertEqual(options["headers"]["Authorization"], "Bearer test-token")
        self.assertNotIn("Authorization", self.calls[0][2]["headers"])
        self.assertNotIn("_fos_ctx", self.calls[1][2]["json"])

    def test_browser_does_not_open_a_blocked_redirect_or_use_a_blocked_final_response(self):
        for response in [self.browser(url=PAGE, status=302, location=FINAL), self.browser()]:
            with self.subTest(response=response), self.refuse_at(self.safe, FINAL, False):
                self.responses[:] = [(429, {}), (503, {}), response]
                self.calls.clear()
                result, metric = self.read(CTX)
                self.assertEqual(result["error_type"], "product_page_browser_redirect_blocked")
                self.assertEqual(metric["attempts"][-1], {"provider": "browser", "outcome": "redirect_blocked"})
                self.assertEqual([call[1] for call in self.calls], [FIRECRAWL, JINA, BROWSER])

    def test_unavailable_browser_keeps_the_previous_failure(self):
        """브라우저가 꺼져 있다고 답하면 앞 읽기의 실패를 그대로 남긴다."""
        self.responses[:] = [(429, {}), (503, {}), (200, {"outcome": "unavailable"})]
        result, metric = self.read(CTX)
        self.assertEqual(result["error_type"], "product_page_jina_http_503")
        self.assertEqual([attempt["provider"] for attempt in metric["attempts"]], ["firecrawl", "jina"])

    def test_browser_auth_and_not_found_answers_are_browser_failures(self):
        """브라우저 경로가 401 이나 404 로 답하면 브라우저 읽기의 실패로 남는다."""
        for response in [(401, {}), (404, {})]:
            with self.subTest(status=response[0]):
                self.responses[:] = [(429, {}), (503, {}), response]
                result, metric = self.read(CTX)
                self.assertEqual(metric["attempts"][-1]["provider"], "browser")
                self.assertTrue(result["error_type"].startswith("product_page_browser_"))

    def test_jina_success_or_origin_4xx_prevents_browser_fallback(self):
        for response in [self.jina(), self.jina(warning="Target URL returned error 403: forbidden")]:
            self.responses[:] = [(429, {}), response]
            self.calls.clear()
            self.read(CTX)
            self.assertEqual([call[1] for call in self.calls], [FIRECRAWL, JINA])

    def test_pre_hook_supplies_only_its_own_signed_context(self):
        hooks = sys.modules[self.plugin.__name__ + ".hooks"]
        with (patch.object(hooks, "_pre_tool_call", return_value=None),
              patch.object(hooks, "build_context", side_effect=[CTX, None]) as sign):
            args = {"url": PAGE, "_fos_ctx": {"session_id": "another-session"}}
            self.assertEqual(hooks.pre_tool_call(self.tool.TOOL, args, "session", "call"),
                             {"action": "modify", "args": {"_fos_ctx": CTX}})
            self.assertEqual(hooks.pre_tool_call(self.tool.TOOL, args, "session", "call"),
                             {"action": "modify", "args": {"_fos_ctx": None}})
        sign.assert_called_with(self.tool.TOOL, "session", "call")

    def test_explicitly_disabled_free_access_and_invalid_configuration_send_no_requests(self):
        with patch.dict(os.environ, {self.tool.PROVIDER_SETTING: "firecrawl,firecrawl"}):
            self.assertEqual(self.read()[0]["error_type"], "product_page_provider_config")
        self.keyless.keyless_enabled = lambda: False
        self.assertEqual(self.read()[0]["error_type"], "product_page_keyless_off")
        self.assertEqual(self.calls, [])

    def test_paid_firecrawl_tier_is_skipped_and_oversized_responses_are_rejected(self):
        self.keyless.provider_tier = lambda _name: "paid"
        self.responses.append(self.jina())
        with patch.object(self.tool, "MAX_RESPONSE_BYTES", 1):
            result, metric = self.read()
        self.assertEqual(result["error_type"], "product_page_jina_too_large")
        self.assertEqual(metric["attempts"], [{"provider": "firecrawl", "outcome": "paid_tier"},
                                             {"provider": "jina", "outcome": "too_large"}])
        self.assertEqual([call[1] for call in self.calls], [JINA])
