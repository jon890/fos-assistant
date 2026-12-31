"""상품 페이지를 한 번 읽어 대표 사진을 고를 때 필요한 정보만 돌려준다."""

from __future__ import annotations

import asyncio
import base64
import json
import os
import re
import time
from email.message import Message
from urllib.parse import urljoin, urlsplit

from .context import _read_token, logger
from .moved_modules import moved_module
from .next_step import alternative
from .product_page_photos import MAX_URL_CHARS, as_https, photos, valid_https_url
from .tool_guard import guard_url

TOOL = "product_page_read"
# 그림의 참고 사진과 결과 카드의 사진이 이 도구를 함께 쓴다. 결과 카드는 공용 지시문이 다른 판매처를 찾지 말라고 해서 나눠 적는다.
READ_FAILED_NEXT = ("그림에 참고할 사진이면 원본 사진을 받지 못한 까닭을 답에 알린다. 다른 판매처에서 "
                    "상품명과 모델·색상 등 부탁한 조건이 같은 상품으로 확인된 사진만 쓴다. "
                    "대체 사진을 썼다면 그 출처를 알리고 원본을 썼다고 하지 않는다. 확인된 사진이 없으면 그리지 않고 "
                    "사진을 올리거나 링크를 보내는 방법을 알린다. 결과 카드의 사진이면 더 찾지 않고 image 없이 답한다")
READ_STOPPED_NEXT = ("같은 상품 페이지를 다른 도구나 브라우저로 다시 열어 이 제한을 피하지 않는다. "
                     + READ_FAILED_NEXT)
# 이 도구만 담는 자기 toolset 이다. Hermes 기본 이름(`web`)으로 등록하면 그 이름이 plugin toolset 이 되어,
# `known_plugin_toolsets` 에 없는 profile 에서 웹 검색까지 기본으로 켜진다. Control Plane 은 `web` 을 켠 profile 에만 이것을 켠다.
TOOLSET = "fos-product-page"
FAILURE_PREFIX = "product_page_"
MAX_RESPONSE_BYTES = 4 * 1024 * 1024
SCRAPE_TIMEOUT = 15
BROWSER_TIMEOUT = 30
MAX_BROWSER_REDIRECTS = 3
PROVIDER_SETTING = "FOS_PRODUCT_PAGE_PROVIDERS"
_JINA_ORIGIN_ERROR = re.compile(r"^Target URL returned error ([45][0-9]{2})(?::|$)", re.MULTILINE)
SCHEMA = {
    "name": TOOL,
    "description": "웹 검색에서 찾은 상품 페이지를 한 번 읽고 상품 사진 후보를 확인한다. "
                   "images 의 url 은 결과 카드의 image 에 그대로 쓸 수 있는 https 전체 주소다. "
                   "그림에 참고할 때는 읽은 상품 페이지 주소를 그대로 link: 뒤에 쓴다. 사진 후보가 있을 때만 그렇게 한다. "
                   "상품명이나 화면을 확인했어도 images 가 비면 원본 사진은 확보하지 못한 것이다. "
                   "사진 후보의 주소를 찾은 것과 image_generate 에서 그 사진을 받은 것은 다르다. "
                   "그림에 참고할 때 사용자가 특정 사진(뒷면, 다른 색)을 달라고 했으면 페이지 주소 대신 그 사진의 url 을 link: 뒤에 쓴다.",
    "parameters": {
        "type": "object",
        "properties": {"url": {"type": "string", "maxLength": MAX_URL_CHARS}},
        "required": ["url"],
    },
}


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
    from tools.web_tools_extract import _validate_extract_urls
    from tools.website_policy import check_website_access

    url_safety = moved_module("utils.url_safety", "tools.url_safety")
    code = "redirect_blocked" if redirect else "url_blocked"
    detail = "이동한 주소를 읽을 수 없다" if redirect else "읽을 수 없는 주소다"
    if not valid_https_url(url):
        raise ReadFailure(code, detail, stop=True)
    urls, _, _, blocked = _validate_extract_urls([url])
    if blocked or not urls:
        raise ReadFailure(code, detail, stop=True)
    checked = url if redirect else urls[0]
    if not valid_https_url(checked) or not await url_safety.async_is_safe_url(checked) or check_website_access(checked):
        raise ReadFailure(code, detail, stop=True)
    return checked


async def read_html(url, attempts, context=None):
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
            if failure.stop:
                raise failure.at_provider(name) from None
            if name == order[-1]:
                if context and set(order) == _PROVIDERS.keys():
                    return await _after_suppliers(requested, context, attempts, failure.at_provider(name))
                raise failure.at_provider(name) from None
        else:
            attempts.append({"provider": name, "outcome": "ok"})
            return final, html


async def _after_suppliers(page, context, attempts, previous):
    try:
        async with asyncio.timeout(BROWSER_TIMEOUT):
            result = await _browser(page, context)
    except TimeoutError:
        attempts.append({"provider": "browser", "outcome": "timeout"})
        raise ReadFailure("browser_timeout", "브라우저 응답 시간이 지났다") from None
    except ReadFailure as failure:
        attempts.append({"provider": "browser", "outcome": failure.reason})
        raise failure.at_provider("browser") from None
    if result is None:
        raise previous from None
    attempts.append({"provider": "browser", "outcome": "ok"})
    return result


async def _browser(page, context):
    guard = guard_url()
    token = _read_token()
    if not guard or not token:
        return None
    endpoint = urljoin(guard, "product-page-browser")
    for hop in range(MAX_BROWSER_REDIRECTS + 1):
        # 브라우저의 HTTP 요청에는 주소 조각이 들어가지 않는다.
        address = urlsplit(page)._replace(fragment="").geturl()
        response = await _request_json(endpoint, address, headers={"Authorization": "Bearer " + token},
                                       json_options={"_fos_ctx": context}, timeout=BROWSER_TIMEOUT)
        outcome = response.get("outcome")
        if outcome == "unavailable" and hop == 0:
            return None
        if outcome == "blocked":
            raise ReadFailure("redirect_blocked" if hop else "url_blocked", "브라우저에서 읽을 수 없는 주소다", stop=True)
        if outcome != "response" or not response.get("url"):
            raise ReadFailure("unavailable_response", "브라우저에서 페이지를 읽지 못했다")
        final = await _check_url(response["url"], redirect=True)
        status = response.get("status")
        if type(status) is int and status in {301, 302, 303, 307, 308}:
            location = response.get("location")
            if not isinstance(location, str) or not location or hop == MAX_BROWSER_REDIRECTS:
                raise ReadFailure("redirect_failed", "브라우저에서 이동한 주소를 확인할 수 없다")
            if any(ch.isspace() or ord(ch) < 32 or ch in "\\\x7f" for ch in location):
                raise ReadFailure("redirect_blocked", "이동한 주소를 읽을 수 없다", stop=True)
            try:
                target = urljoin(final, location)
            except ValueError:
                raise ReadFailure("redirect_blocked", "이동한 주소를 읽을 수 없다", stop=True) from None
            page = await _check_url(target, redirect=True)
            continue
        _origin_status(status)
        return final, _browser_html(response)


def _browser_html(response):
    encoded = response.get("html")
    content_type = response.get("contentType")
    if not isinstance(encoded, str) or not encoded or not isinstance(content_type, str):
        raise ReadFailure("no_html", "브라우저 응답에 페이지 원본이 없다")
    try:
        raw = base64.b64decode(encoded, validate=True)
    except ValueError:
        raise ReadFailure("malformed", "브라우저의 페이지 원본을 읽을 수 없다") from None
    header = Message()
    header["Content-Type"] = content_type
    try:
        return raw.decode(header.get_content_charset("utf-8"), errors="replace")
    except LookupError:
        return raw.decode("utf-8", errors="replace")


async def _request_json(endpoint, page, *, headers=None, json_options=None, timeout=SCRAPE_TIMEOUT):
    """고정된 공급자 주소에만 요청하고, 압축을 풀기 전 응답의 크기와 읽기 시간을 제한한다."""
    import httpx

    body = bytearray()
    request_headers = {"Accept": "application/json", "Accept-Encoding": "identity", **(headers or {})}
    payload = {"url": page, **(json_options or {})}
    try:
        async with (asyncio.timeout(timeout), httpx.AsyncClient(follow_redirects=False, timeout=timeout) as client):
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


async def handle(args, **_):
    url = args.get("url") if isinstance(args, dict) else None
    context = args.get("_fos_ctx") if isinstance(args, dict) else None
    attempts = []
    code = None
    next_step = READ_FAILED_NEXT
    try:
        # 검색 결과는 https 상품 페이지를 http 주소로 주기도 한다. 읽기는 https 로만 한다.
        url = as_https(url)
        if not valid_https_url(url):
            code = "product_page_invalid_url"
            return _failure("상품 페이지 주소가 올바르지 않다", "검색 결과에 나온 상품 페이지의 전체 주소를 넣는다",
                            code)
        base, html = await read_html(url, attempts, context)
        return json.dumps({"base": base, "images": photos(html, base), "_read": _read_metadata(attempts)}, ensure_ascii=False)
    except ReadFailure as failure:
        code, detail = failure.code, failure.detail
        if failure.stop:
            next_step = READ_STOPPED_NEXT
    except Exception as exc:
        # 예외 글에는 원격 응답이 섞일 수 있어 종류만 남긴다.
        # 오류 종류 칸(64자)에 맞게 자른다. 넘으면 fos-ctx 가 코드를 버리고 `tool_error` 로 보낸다.
        code = (FAILURE_PREFIX + "exception:" + type(exc).__name__)[:64]
        detail = "읽는 중 %s 예외가 났다" % type(exc).__name__
    finally:
        # 한 호출당 한 줄이다. URL, 페이지 글, 인자와 원격 예외를 기록하지 않는다.
        record = {"ended_at": time.time(), **_read_metadata(attempts)}
        if code is not None:
            record["error_type"] = code
        logger.info("product_page_read %s", json.dumps(record))
    logger.warning("fos-ctx: 상품 페이지를 읽지 못했다: %s (%s)", code, detail)
    return _failure("상품 페이지에서 사진을 읽지 못했다(%s)" % detail, next_step, code)


def _read_metadata(attempts):
    provider = attempts[-1]["provider"] if attempts and attempts[-1]["outcome"] == "ok" else None
    return {"provider": provider, "fallbacks": max(0, len(attempts) - 1), "attempts": attempts}


def _failure(reason, next_step, code):
    """`error_type` 은 Hermes 가 버리고 fos-ctx 의 실행 기록이 오류 종류로 읽는다(README 「도구 기록을 보낸다」)."""
    return json.dumps({"error": alternative(reason, next_step), "error_type": code}, ensure_ascii=False)
