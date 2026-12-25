"""상품 페이지의 HTML에서 구조화 사진과 본문의 사진 후보를 뽑는다."""

import json
import re
from html.parser import HTMLParser
from urllib.parse import urljoin, urlsplit


MAX_URL_CHARS = 2048
MAX_IMAGES = 24
MAX_HTML_CHARS = 2_000_000
MAX_IMAGE_AREA = 10_000_000_000
_SRCSET_URL = re.compile(r"[\s,]*([^\s,]\S*)")
_DENSITY = re.compile(r"[0-9]{0,5}(?:\.[0-9]{1,5})?x")
_LAYOUT_TAGS = frozenset({"header", "nav", "footer", "aside"})
# 한 변이 이보다 작다고 알려진 본문 그림은 배지나 아이콘이라 상품 사진 후보에 넣지 않는다.
MIN_PHOTO_SIDE = 200
# 크기를 모르는 그림의 파일 이름이나 alt 가 배지, 아이콘, 로고, 스프라이트면 상품 사진이 아니다.
_DECORATION = re.compile(r"(?i)(?:^|[^a-z])(?:badges?|icons?|favicon|logos?|sprites?)(?:[^a-z]|$)")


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


def as_https(url):
    """http 주소를 https 로 바꾼다. 다른 값은 그대로 돌려준다."""
    return "https://" + url[7:] if isinstance(url, str) and url[:7].lower() == "http://" else url


def _photo_address(url, base):
    """페이지에 적힌 주소를 모델이 그대로 쓸 https 전체 주소로 푼다. 그렇게 쓸 수 없으면 None 이다.

    http 는 https 로 바꾼다. Control Plane 도 같은 주소로 보고 https 로만 받는다.
    """
    try:
        address = as_https(urljoin(base, url))
    except ValueError:
        return None
    return address if valid_https_url(address) else None


def _base_address(href, page):
    """`<base href>` 를 최종 페이지 주소로 푼다. 웹 주소가 아니면 브라우저처럼 페이지 주소를 쓴다."""
    try:
        address = urljoin(page, (href or "").strip())
        return address if urlsplit(address).scheme in ("http", "https") else page
    except ValueError:
        return page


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
        self.base_href = None
        self.found = []
        self.script = None
        self.layout = []

    def add(self, kind, url, size=0):
        if not isinstance(url, str):
            return
        url = url.strip()
        if not url or len(url) > MAX_URL_CHARS or url.startswith("#"):
            return
        self.found.append((kind, url, size))

    def images(self, page):
        """찾은 주소를 전체 주소로 푼다. `<base>` 가 그림 뒤에 올 수 있어 파싱이 끝난 뒤에 부른다."""
        base = _base_address(self.base_href, page)
        images = {"product": {}, "og": {}, "body": {}}
        for kind, url, size in self.found:
            address = _photo_address(url, base)
            if address is not None:
                entries = images[kind]
                entries[address] = min(MAX_IMAGE_AREA, max(size, entries.get(address, 0)))
        return images

    def handle_starttag(self, tag, attrs):
        fields = dict(attrs)
        if tag in _LAYOUT_TAGS:
            self.layout.append(tag)
        if tag == "base" and self.base_href is None:
            self.base_href = fields.get("href")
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


def photos(html, base):
    """사진 후보를 `[{"kind", "url", "size"}]` 로 준다. `url` 은 https 전체 주소다.

    상대 주소는 페이지의 첫 `<base href>` 로 풀고, 없으면 최종 페이지 주소 `base` 로 푼다.
    """
    parser = _Photos()
    parser.feed(html[:MAX_HTML_CHARS])
    parser.close()
    images = parser.images(base)
    return [
        {"kind": kind, "url": url, "size": size}
        for kind, entries in images.items()
        for url, size in sorted(entries.items(), key=lambda entry: -entry[1])[:MAX_IMAGES // len(images)]
    ]
