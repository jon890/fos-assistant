"""상품 사진 후보를 뽑는 데 필요한 원본 HTML을 무료 공급자에서 읽는다."""

from __future__ import annotations

import asyncio
import json
import os
import re
from urllib.parse import urlsplit

FAILURE_PREFIX = "product_page_"
MAX_URL_CHARS = 2048
MAX_RESPONSE_BYTES = 4 * 1024 * 1024
SCRAPE_TIMEOUT = 15
PROVIDER_SETTING = "FOS_PRODUCT_PAGE_PROVIDERS"
_JINA_ORIGIN_ERROR = re.compile(r"^Target URL returned error ([45][0-9]{2})(?::|$)", re.MULTILINE)


def valid_https_url(url):
    if (not isinstance(url, str) or not 0 < len(url) <= MAX_URL_CHARS
            or any(ch.isspace() or ord(ch) < 32 or ch in "\\\x7f" for ch in url)):
        return False
    try:
        parsed = urlsplit(url)
        return (parsed.scheme == "https" and bool(parsed.hostname) and parsed.port in (None, 443)
                and parsed.username is None and parsed.password is None)
    except ValueError:
        return False


class ReadFailure(Exception):
    """실행 기록에 넣을 고정 코드와 짧은 까닭이다. 공급자 응답 글과 주소는 담지 않는다."""

    def __init__(self, reason, detail, *, stop=False):
        super().__init__(reason)
        self.reason = reason
        self.code = FAILURE_PREFIX + reason
        self.detail = detail
        self.stop = stop

    def at_provider(self, provider):
        return ReadFailure(f"{provider}_{self.reason}", self.detail, stop=self.stop)


def _origin_status(status):
    if type(status) is not int or status != 200:
        reason = f"origin_{status}" if type(status) is int and 100 <= status <= 599 else "origin_status_missing"
        detail = f"상태 {status}" if reason != "origin_status_missing" else "상태 없음"
        raise ReadFailure(reason, f"상품 페이지가 정상으로 답하지 않았다({detail})",
                          stop=type(status) is int and 400 <= status < 500)


async def _firecrawl(page):
    from plugins.web.firecrawl.provider import _FIRECRAWL_CLOUD_API_URL, _extract_scrape_payload
    from plugins.web.keyless_mcp import provider_tier

    if provider_tier("firecrawl") == "paid":
        raise ReadFailure("paid_tier", "읽기 서비스가 유료 단계로 정해져 있다")
    response = await _request_json(f"{_FIRECRAWL_CLOUD_API_URL}/v2/scrape", page,
                                   json_options={"formats": ["rawHtml"], "timeout": 12_000})
    payload = _extract_scrape_payload(response)
    metadata = payload.get("metadata")
    if not isinstance(metadata, dict):
        metadata = {}
    status = metadata.get("statusCode")
    if response.get("success") is not True and type(status) is not int:
        raise ReadFailure("scrape_failed", "읽기 서비스가 실패로 답했다")
    html = payload.get("rawHtml") if response.get("success") is True else None
    return metadata.get("url"), status, html


async def _jina(page):
    response = await _request_json("https://r.jina.ai/", page, headers={"X-Respond-With": "html", "X-Base": "final"})
    data = response.get("data")
    if not isinstance(data, dict):
        raise ReadFailure("malformed", "읽기 응답에 페이지 데이터가 없다")
    # Reader 의 HTML JSON 결과는 최종 주소를 data.url, HTML을 data.html 에 준다.
    # 대상 페이지의 HTTP 오류는 API 응답 상태와 별개로 data.warning 에 적는다.
    warning = data.get("warning")
    status = _JINA_ORIGIN_ERROR.search(warning) if isinstance(warning, str) else None
    return data.get("url"), int(status[1]) if status else 200, data.get("html")


_PROVIDERS = {"firecrawl": _firecrawl, "jina": _jina}


def _provider_order():
    setting = os.environ.get(PROVIDER_SETTING, ",".join(_PROVIDERS))
    names = [name.strip() for name in setting.split(",")]
    if len(names) != len(set(names)) or any(name not in _PROVIDERS for name in names):
        raise ReadFailure("provider_config", "읽기 서비스 목록 설정이 올바르지 않다")
    return names


async def _check_url(url, *, redirect=False):
    from tools.url_safety import async_is_safe_url
    from tools.web_tools_extract import _validate_extract_urls
    from tools.website_policy import check_website_access

    code = "redirect_blocked" if redirect else "url_blocked"
    detail = "이동한 주소를 읽을 수 없다" if redirect else "읽을 수 없는 주소다"
    if not valid_https_url(url):
        raise ReadFailure(code, detail, stop=True)
    urls, _, _, blocked = _validate_extract_urls([url])
    if blocked or not urls:
        raise ReadFailure(code, detail, stop=True)
    checked = url if redirect else urls[0]
    if not valid_https_url(checked) or not await async_is_safe_url(checked) or check_website_access(checked):
        raise ReadFailure(code, detail, stop=True)
    return checked


async def read_html(url, attempts):
    from plugins.web.keyless_mcp import keyless_enabled

    if not keyless_enabled():
        raise ReadFailure("keyless_off", "무료 읽기가 꺼져 있다")
    order = _provider_order()
    for name in order:
        requested = await _check_url(url)
        try:
            final, status, html = await _PROVIDERS[name](requested)
            # 차단된 이동을 다른 공급자로 재시도하지 않는다. 최종 주소가 빠진 응답은 쓰지 않는다.
            if final is not None:
                await _check_url(final, redirect=True)
            _origin_status(status)
            if final is None:
                raise ReadFailure("missing_final_url", "읽기 응답에 최종 주소가 없다")
            if not isinstance(html, str) or not html.strip():
                raise ReadFailure("no_html", "읽기 응답에 페이지 원본이 없다")
        except ReadFailure as failure:
            attempts.append({"provider": name, "outcome": failure.reason})
            if failure.stop or name == order[-1]:
                raise failure.at_provider(name) from None
        else:
            attempts.append({"provider": name, "outcome": "ok"})
            return final, html


async def _request_json(endpoint, page, *, headers=None, json_options=None):
    """고정된 공급자 주소에만 요청하고, 압축을 풀기 전 응답의 크기와 읽기 시간을 제한한다."""
    import httpx

    body = bytearray()
    request_headers = {"Accept": "application/json", "Accept-Encoding": "identity", **(headers or {})}
    payload = {"url": page, **(json_options or {})}
    try:
        async with (asyncio.timeout(SCRAPE_TIMEOUT),
                    httpx.AsyncClient(follow_redirects=False, timeout=SCRAPE_TIMEOUT) as client):
            async with client.stream("POST", endpoint, headers=request_headers, json=payload) as response:
                if response.status_code != 200:
                    raise ReadFailure(f"http_{response.status_code}", f"읽기 서비스가 상태 {response.status_code} 로 답했다")
                if response.headers.get("Content-Encoding", "identity").lower() != "identity":
                    raise ReadFailure("encoding", "읽기 서비스가 압축된 응답을 보냈다")
                async for chunk in response.aiter_raw():
                    if len(body) + len(chunk) > MAX_RESPONSE_BYTES:
                        raise ReadFailure("too_large", "읽기 응답이 너무 크다")
                    body.extend(chunk)
    except (TimeoutError, httpx.TimeoutException):
        raise ReadFailure("timeout", "읽기 서비스 응답 시간이 지났다") from None
    except httpx.RequestError:
        raise ReadFailure("transport", "읽기 서비스에 연결하지 못했다") from None
    try:
        parsed = json.loads(body)
    except (ValueError, RecursionError):
        raise ReadFailure("malformed", "읽기 응답이 JSON 이 아니다") from None
    if not isinstance(parsed, dict):
        raise ReadFailure("malformed", "읽기 응답이 JSON 객체가 아니다")
    return parsed
