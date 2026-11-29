"""상품 페이지를 한 번 읽어 대표 사진을 고를 때 필요한 정보만 돌려준다."""

from __future__ import annotations

import json
import re
from html.parser import HTMLParser
from urllib.parse import urlsplit

from .context import logger
from .next_step import alternative

TOOL = "product_page_read"
# 실패 결과의 `error_type` 앞붙임이다. 이 꼴의 실패 글은 fos-ctx 가 쓴 것이라 `<external-data>` 로 감싸지 않는다(hooks.py).
FAILURE_PREFIX = "product_page_"
# 읽기 서비스 한 번에 쓰는 시간(초)이다. httpx 의 기본 읽기 시간(5초)이 먼저 끊지 않게 클라이언트에도 같은 값을 준다.
SCRAPE_TIMEOUT = 15
# 이 도구만 담는 자기 toolset 이다. Hermes 기본 이름(`web`)으로 등록하면 그 이름이 plugin toolset 이 되어,
# `known_plugin_toolsets` 에 없는 profile 에서 웹 검색까지 기본으로 켜진다. Control Plane 은 `web` 을 켠 profile 에만 이것을 켠다.
TOOLSET = "fos-product-page"
MAX_URL_CHARS = 2048
MAX_IMAGES = 24
MAX_HTML_CHARS = 2_000_000
MAX_IMAGE_AREA = 10_000_000_000
MAX_RESPONSE_BYTES = 4 * 1024 * 1024
_SRCSET_URL = re.compile(r"[\s,]*([^\s,]\S*)")
_DENSITY = re.compile(r"[0-9]{0,5}(?:\.[0-9]{1,5})?x")
_LAYOUT_TAGS = frozenset({"header", "nav", "footer", "aside"})
# 한 변이 이보다 작다고 알려진 본문 그림은 배지나 아이콘이라 상품 사진 후보에 넣지 않는다.
MIN_PHOTO_SIDE = 200
# 크기를 모르는 그림의 파일 이름이나 alt 가 배지, 아이콘, 로고, 스프라이트면 상품 사진이 아니다.
_DECORATION = re.compile(r"(?i)(?:^|[^a-z])(?:badges?|icons?|favicon|logos?|sprites?)(?:[^a-z]|$)")
SCHEMA = {
    "name": TOOL,
    "description": "웹 검색에서 찾은 상품 페이지를 한 번 읽고 상품 사진 후보를 확인한다. "
                   "그림에 참고할 때는 읽은 상품 페이지 주소를 그대로 link: 뒤에 쓴다.",
    "parameters": {
        "type": "object",
        "properties": {"url": {"type": "string", "maxLength": MAX_URL_CHARS}},
        "required": ["url"],
    },
}


def _size(text):
    return int(text) if text and text.isascii() and text.isdecimal() and len(text) <= 5 else 0


def _srcset(value):
    """주소 안의 쉼표는 보존하고, 표기 뒤의 쉼표에서 다음 후보로 넘어간다."""
    offset = 0
    while match := _SRCSET_URL.match(value, offset):
        url, offset = match.group(1), match.end()
        if url.endswith(","):
            yield url.rstrip(","), ""
            continue
        end = value.find(",", offset)
        end = len(value) if end < 0 else end
        yield url, value[offset:end].strip()
        offset = end


def _srcset_sides(descriptor, width, height):
    """srcset 후보 하나의 가로와 세로다. 모르는 변은 0이고, 읽을 수 없는 표기면 None 이다."""
    if not descriptor:
        return width, height
    if descriptor.endswith("w") and (candidate_width := _size(descriptor[:-1])):
        return candidate_width, candidate_width * height // width if width and height else 0
    if descriptor != "x" and _DENSITY.fullmatch(descriptor):
        density = float(descriptor[:-1])
        return int(width * density), int(height * density)
    return None


def _area(width, height):
    return width * height or max(width, height)**2


def _small(width, height):
    return any(0 < side < MIN_PHOTO_SIDE for side in (width, height))


def _decoration(url, alt, width, height):
    """크기를 모르는 그림만 이름과 alt 로 본다. 크기가 알려진 큰 그림은 상품명에 logo 가 들어가도 남긴다."""
    if width or height or not isinstance(url, str):
        return False
    # 깨진 주소에서도 예외 없이 파일 이름만 꺼낸다. 후보 하나 때문에 페이지 전체를 놓치지 않는다.
    name = url.split("#", 1)[0].split("?", 1)[0].rsplit("/", 1)[-1]
    return bool(_DECORATION.search(name) or _DECORATION.search(alt))


def _nodes(value):
    """JSON-LD의 배열, 그래프와 중첩된 상품을 순서대로 읽는다."""
    pending = [value]
    while pending:
        node = pending.pop()
        if isinstance(node, dict):
            yield node
            pending.extend(reversed(tuple(node.values())))
        elif isinstance(node, list):
            pending.extend(reversed(node))


def _product_images(text):
    try:
        data = json.loads(text)
    except (ValueError, RecursionError):
        return
    for node in _nodes(data):
        kinds = node.get("@type", [])
        kinds = kinds if isinstance(kinds, list) else [kinds]
        if not any(kind in ("Product", "https://schema.org/Product", "http://schema.org/Product") for kind in kinds):
            continue
        values = node.get("image")
        for image in values if isinstance(values, list) else [values]:
            if isinstance(image, str):
                yield image
            elif isinstance(image, dict):
                yield image.get("contentUrl") or image.get("url") or image.get("@id")


class _Photos(HTMLParser):
    def __init__(self):
        super().__init__()
        self.images = {"product": {}, "og": {}, "body": {}}
        self.script = None
        self.layout = []

    def add(self, kind, url, size=0):
        if not isinstance(url, str):
            return
        url = url.strip()
        if not url or len(url) > MAX_URL_CHARS or url.lower().startswith(("#", "data:", "javascript:")):
            return
        entries = self.images[kind]
        entries[url] = min(MAX_IMAGE_AREA, max(size, entries.get(url, 0)))

    def handle_starttag(self, tag, attrs):
        fields = dict(attrs)
        if tag in _LAYOUT_TAGS:
            self.layout.append(tag)
        if tag == "script" and (fields.get("type") or "").lower() == "application/ld+json":
            self.script = []
        if tag == "meta" and (fields.get("property") or fields.get("name") or "").lower() in {
            "og:image", "og:image:url", "og:image:secure_url",
        }:
            self.add("og", fields.get("content"))
        if not self.layout and tag in ("img", "source"):
            self._body_image(tag, fields)

    def handle_data(self, data):
        if self.script is not None:
            self.script.append(data)

    def handle_endtag(self, tag):
        if self.layout and tag == self.layout[-1]:
            self.layout.pop()
        if tag == "script" and self.script is not None:
            for url in _product_images("".join(self.script)):
                self.add("product", url)
            self.script = None

    def _body_image(self, tag, fields):
        """배지와 아이콘처럼 상품 사진이 아닌 그림은 후보에 넣지 않는다. 크기를 모르는 그림은 0으로 남긴다."""
        width, height = _size(fields.get("width")), _size(fields.get("height"))
        if _small(width, height):
            # 화면에 작게 보이는 그림은 srcset 에 고해상도 후보가 있어도 배지나 색 견본이다.
            return
        alt = fields.get("alt") or ""
        for key in ("data-srcset", "srcset"):
            for url, descriptor in _srcset(fields.get(key) or ""):
                sides = _srcset_sides(descriptor, width, height)
                if sides is not None and not _small(*sides) and not _decoration(url, alt, *sides):
                    self.add("body", url, _area(*sides))
        if tag == "img":
            for key in ("data-src", "src"):
                if not _decoration(fields.get(key), alt, width, height):
                    self.add("body", fields.get(key), _area(width, height))


def photos(html):
    parser = _Photos()
    parser.feed(html[:MAX_HTML_CHARS])
    parser.close()
    return [
        {"kind": kind, "url": url, "size": size}
        for kind, entries in parser.images.items()
        for url, size in sorted(entries.items(), key=lambda entry: -entry[1])[:MAX_IMAGES // len(parser.images)]
    ]


def _valid_https_url(url):
    if not isinstance(url, str) or not 0 < len(url) <= MAX_URL_CHARS or any(ch.isspace() for ch in url):
        return False
    try:
        parsed = urlsplit(url)
        return (parsed.scheme == "https" and bool(parsed.hostname) and parsed.port in (None, 443)
                and parsed.username is None and parsed.password is None)
    except ValueError:
        return False


class ReadFailure(Exception):
    """읽기가 멈춘 단계다. `code` 는 실행 기록의 오류 종류가 되고, `detail` 은 모델과 실행 기록에 보이는 짧은 까닭이다.

    `detail` 에는 정해 둔 글과 상태 숫자만 넣는다. 페이지 본문이나 주소는 넣지 않는다.
    """

    def __init__(self, code, detail):
        super().__init__(code)
        self.code = code
        self.detail = detail


async def _read_html(url):
    """Hermes와 같은 무료 읽기 주소와 웹 주소 검사를 쓴다. 읽지 못하면 멈춘 단계를 `ReadFailure` 로 알린다."""
    from plugins.web.firecrawl.provider import _FIRECRAWL_CLOUD_API_URL, _extract_scrape_payload, _final_url
    from plugins.web.keyless_mcp import keyless_enabled, provider_tier
    from tools.url_safety import async_is_safe_url
    from tools.web_tools_extract import _validate_extract_urls
    from tools.website_policy import check_website_access

    urls, _, _, blocked = _validate_extract_urls([url])
    if blocked or not urls:
        raise ReadFailure("product_page_url_rejected", "읽기 전 주소 검사에서 막혔다")
    if not keyless_enabled():
        raise ReadFailure("product_page_keyless_off", "무료 읽기가 꺼져 있다")
    if provider_tier("firecrawl") == "paid":
        raise ReadFailure("product_page_paid_tier", "읽기 서비스가 유료 단계로 정해져 있다")
    requested = urls[0]
    if not _valid_https_url(requested) or not await async_is_safe_url(requested) or check_website_access(requested):
        raise ReadFailure("product_page_url_blocked", "읽을 수 없는 주소다")
    response = await _scrape(_FIRECRAWL_CLOUD_API_URL, requested)
    if response.get("success") is not True:
        raise ReadFailure("product_page_scrape_failed", "읽기 서비스가 실패로 답했다")
    payload = _extract_scrape_payload(response)
    metadata = payload.get("metadata") or {}
    final = _final_url(metadata, requested)
    status = metadata.get("statusCode")
    if type(status) is not int or status != 200:
        detail = "상태 %d" % status if type(status) is int else "상태 없음"
        raise ReadFailure("product_page_origin_status", "상품 페이지가 정상으로 답하지 않았다(%s)" % detail)
    if not _valid_https_url(final) or not await async_is_safe_url(final) or check_website_access(final):
        raise ReadFailure("product_page_redirect_blocked", "이동한 주소를 읽을 수 없다")
    html = payload.get("rawHtml")
    if not isinstance(html, str):
        raise ReadFailure("product_page_no_html", "읽기 응답에 페이지 원본이 없다")
    return final, html


async def _scrape(api_url, page):
    """원본 HTML이 큰 페이지로 읽기 응답의 메모리 사용이 늘지 않게 크기와 시간을 제한한다."""
    import asyncio
    import httpx

    body = bytearray()
    async with asyncio.timeout(SCRAPE_TIMEOUT), httpx.AsyncClient(follow_redirects=False, timeout=SCRAPE_TIMEOUT) as client:
        async with client.stream("POST", f"{api_url}/v2/scrape", headers={"Accept-Encoding": "identity"},
                                 json={"url": page, "formats": ["rawHtml"], "timeout": 12_000}) as response:
            if response.status_code != 200:
                raise ReadFailure("product_page_scrape_http", "읽기 서비스가 상태 %d 로 답했다" % response.status_code)
            if response.headers.get("Content-Encoding", "identity").lower() != "identity":
                raise ReadFailure("product_page_scrape_encoding", "읽기 서비스가 압축된 응답을 보냈다")
            async for chunk in response.aiter_raw():
                if len(body) + len(chunk) > MAX_RESPONSE_BYTES:
                    raise ReadFailure("product_page_scrape_too_large", "읽기 응답이 너무 크다")
                body.extend(chunk)
    try:
        parsed = json.loads(body)
    except ValueError:
        raise ReadFailure("product_page_scrape_malformed", "읽기 응답이 JSON 이 아니다") from None
    if not isinstance(parsed, dict):
        raise ReadFailure("product_page_scrape_malformed", "읽기 응답이 JSON 객체가 아니다")
    return parsed


async def handle(args, **_):
    url = args.get("url") if isinstance(args, dict) else None
    if not _valid_https_url(url):
        return _failure("상품 페이지 주소가 올바르지 않다", "검색 결과에 나온 상품 페이지의 전체 주소를 넣는다",
                        "product_page_invalid_url")
    try:
        base, html = await _read_html(url)
        return json.dumps({"base": base, "images": photos(html)}, ensure_ascii=False)
    except ReadFailure as failure:
        code, detail = failure.code, failure.detail
    except Exception as exc:
        # 예외 글에는 원격 응답이 섞일 수 있어 종류만 남긴다.
        # 오류 종류 칸(64자)에 맞게 자른다. 넘으면 fos-ctx 가 코드를 버리고 `tool_error` 로 보낸다.
        code = ("product_page_exception:" + type(exc).__name__)[:64]
        detail = "읽는 중 %s 예외가 났다" % type(exc).__name__
    logger.warning("fos-ctx: 상품 페이지를 읽지 못했다: %s (%s)", code, detail)
    return _failure("상품 페이지에서 사진을 읽지 못했다(%s)" % detail, "검색 결과의 다른 판매처나 사진 주소를 쓴다", code)


def _failure(reason, next_step, code):
    """`error_type` 은 Hermes 가 버리고 fos-ctx 의 실행 기록이 오류 종류로 읽는다(README 「도구 기록을 보낸다」)."""
    return json.dumps({"error": alternative(reason, next_step), "error_type": code}, ensure_ascii=False)
