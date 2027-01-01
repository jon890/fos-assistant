"""그림을 고치거나 확인할 사진을 Control Plane 에서 받아 도구 인자를 사본 경로로 바꾼다.

사용자가 대화에 보낸 링크는 `link:<주소>` 로 가리키고, Control Plane 이 대화에 있는 주소인지 확인한 뒤 받는다
(fos-assistant `docs/adr/ADR-20261120-link-image-source.md`). 받은 주소는 그림 올리기의 `source_links` 로 남긴다.
비서가 웹 검색과 페이지 읽기로 찾은 주소도 같은 `link:` 로 가리킨다. Control Plane 이 `found_links.py` 가 알린 주소인지 확인한다
(fos-assistant `docs/adr/ADR-20261121-found-link-image-source.md`).

계약의 정본은 fos-assistant `docs/adr/ADR-20261120-image-source.md` 와 `hermes/plugins/fos-ctx/README.md` 의
「그림을 고칠 사진을 받는다」 다. 모델은 `image_url` 과 `reference_image_urls` 에 `attachment:<첨부 번호>` 나
`generated:<제목>` 만 적는다. 실행 공간의 경로를 그대로 두면 그 사용자의 다른 대화의 사진까지 읽을 수 있어서다.
"""

from __future__ import annotations

import hashlib
import json
import os
import pathlib
import re
import secrets
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

from .context import _read_token, build_context, logger
from .tool_guard import guard_url
from .next_step import alternative, ask_user

TOOL = "image_generate"
SOURCE_PATH = "image-source"
# Control Plane 의 `ImageSourceRef` 가 같은 머리를 읽는다. `ArtifactService.IMAGE_RULES` 가 모델에게 같은 글자로 안내한다.
ATTACHMENT_PREFIX = "attachment:"
GENERATED_PREFIX = "generated:"
LINK_PREFIX = "link:"
# 받기 경로가 링크 가리킴의 받은 주소를 돌려주는 응답 머리다. Control Plane 의 `ImageSourceController.LINK_HEADER` 와 같다.
LINK_HEADER = "X-Image-Source-Link"
# 그 링크를 비서가 그 대화에서 찾은 주소로 받았을 때 Control Plane 이 붙이는 머리다. `ImageSourceController.FOUND_HEADER` 와 같다.
# 이 머리가 있는 링크만 그림 올리기의 `found_links` 로 보낸다.
FOUND_HEADER = "X-Image-Source-Found"
# 링크가 웹 페이지일 때 그 페이지의 어느 사진 후보를 받았는지 알리는 머리다. `ImageSourceController.PREVIEW_HEADER` 와 같다.
PREVIEW_HEADER = "X-Image-Source-Preview"
# 대표 사진(`og`)이 아닌 후보의 이름과 모델에게 보일 말이다. 여기 없는 값은 글로 옮기지 않고 버린다.
OTHER_PREVIEWS = {"twitter": "트위터 카드의 사진", "json-ld": "상품 정보의 사진"}
# Hermes 의 openai-codex 이미지 plugin 이 받는 입력 장수(`_MAX_REFERENCE_IMAGES`)다. 넘는 것을 Hermes 는 말없이 버린다.
# 이 저장소가 정한 값이 아니다. `hermes/tests/contract/test_generated_image_contract.py` 가 Hermes 를 올릴 때 다시 본다.
MAX_SOURCES = 16
# 한 호출의 모든 가리킴을 받는 데 쓰는 시간이다. Hermes 의 callback 제한(기본 30초) 안에서 도구 판정과 함께 끝내야 한다.
FETCH_BUDGET = 15.0
# Control Plane 이 주는 원본의 상한(사진 20MiB, 만든 그림 올리기 상한 20MiB)이다. 넘으면 받지 않는다.
MAX_BYTES = 20 * 1024 * 1024
# 사본을 두는 자리다. Hermes 홈의 `cache/` 아래라 실행 공간이 있는 profile 도 호스트에서 읽는다.
COPY_PARTS = ("cache", "fos-image-sources")
# 결과 hook 이 돌지 못해 남은 사본을 지우는 나이다.
STALE_SECONDS = 3600
# 결과 hook 이 사본을 지울 때까지 기억하는 호출 수의 상한이다. 넘으면 오래된 것부터 잊고 사본은 나이로 지운다.
MAX_CALLS = 256
# 막는 글에 옮겨 적는 값의 길이다. 모델이 적은 긴 경로를 그대로 되돌려 주지 않는다.
MAX_ECHO_CHARS = 80
EXTENSIONS = {"image/png": ".png", "image/jpeg": ".jpg", "image/gif": ".gif", "image/webp": ".webp"}

# 문제 줄마다 끝 줄(`next_step.py`)이 붙는다. 글 전체는 마지막 문제의 끝 줄로 끝난다.
# 참고 사진을 쓰지 못하면 설명만으로 비슷하게 그려 넣지 않고 먼저 알린다(fos-assistant 스펙 tool-fallback REQ7).
NO_DRAW = "설명만으로 비슷하게 그려 넣지 말고, "
ASK_PHOTO = "사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다"
NOT_REFERENCE = alternative("바탕과 참고 사진에는 attachment:<첨부 번호>, generated:<그림 제목>, "
                            "link:<사용자가 보낸 주소나 검색·읽기 결과에 나온 주소> 만 쓴다. "
                            "파일 경로와 맨 주소는 쓰지 않는다",
                            "사용자가 이 대화에 보낸 주소나 검색·읽기 결과에 나온 주소면 link: 로 고쳐 다시 부른다. 넘길 수 없으면 " + NO_DRAW
                            + "그 사진을 넘길 수 없다는 것과 " + ASK_PHOTO)
# 어느 사진을 뺄지는 사용자가 정한다(fos-assistant 스펙 generated-image DECISION25, DECISION32).
TOO_MANY = ask_user("한 번에 쓸 수 있는 사진은 %d장까지다. 어느 사진을 뺄지 사용자에게 묻는다" % MAX_SOURCES)
UNKNOWN = alternative("이 대화에 보낸 사진, 링크나 이 대화에서 만든 그림이 아니다. 링크라면 검색이나 페이지 읽기 결과에 나온 주소도 아니다",
                      "이 대화의 첨부, 사용자가 보낸 링크, 검색·읽기 결과에 글자 그대로 나온 주소, 만든 그림 가운데 맞는 가리킴을 찾아 다시 부른다. "
                      "스스로 적은 상품 페이지 주소나 execute_code 안에서 얻은 주소였으면 web_search 나 web_extract 를 직접 불러 "
                      "그 상품 페이지를 읽고, 결과 본문에 나온 사진 주소로 다시 부른다. "
                      "없으면 " + NO_DRAW
                      + "그 사진을 쓸 수 없다는 것과 " + ASK_PHOTO)
GONE = ask_user("지웠거나 보관 기간이 지나 쓸 수 없다")
# 만든 그림이 지워졌을 때다. 같은 인물의 다음 장면이면 이 그림을 빼고 인물 줄만으로 다시 그리게 한다(fos-assistant 스펙 generated-image REQ25).
GONE_GENERATED = alternative("지웠거나 보관 기간이 지나 쓸 수 없다",
                             "같은 인물의 다음 장면을 그리던 중이면 이 그림을 빼고 인물 줄만으로 image_generate 를 다시 부르고, "
                             "앞 그림을 참고하지 못했다고 답에 적는다. 그런 장면이 아니면 사용자에게 바로 알린다")
# 링크 사진을 받지 못했을 때 다른 사진으로 다시 시도하게 한다(fos-assistant 스펙 agent-found-image REQ6, DECISION13, DECISION23).
# 몇 장째인지는 세지 않는다. 호출마다 따로 도는 hook 이 그림 한 장의 시도를 묶을 길이 없어, 그림 규칙의 상한을 모델이 지킨다.
# 실존 인물의 얼굴, 로고, 캐릭터 자체는 찾지 않는다(스펙 agent-found-image REQ7). 사용자가 보낸 링크가 열리지 않아도 같다.
LINK_RETRY = ("상품, 사물, 장소처럼 찾을 수 있는 대상이면 검색·읽기 결과에 나온 다른 사진(다른 판매처의 같은 상품)으로 "
              "link: 를 바꿔 image_generate 를 다시 부른다. 상품은 모델·색상 등 부탁한 조건이 같은 상품으로 확인된 경우만 쓴다. "
              "그림 한 장에 다른 사진 3장까지다. 사용자가 보낸 링크였으면 그 대상을 "
              "검색해 찾은 사진으로 시도하고, 원본 사진을 받지 못한 까닭과 보낸 링크 대신 찾은 사진을 썼다고 답에 적는다. "
              "실제로 받은 사진의 출처를 밝힌다. 실존 인물의 얼굴, 로고, 캐릭터 자체를 "
              "참고하려던 것이면 찾지 않는다. 그런 대상이거나 쓸 사진이 더 없으면 " + NO_DRAW + "사진을 찾지 못한 것과 " + ASK_PHOTO)
LINK_REASONS = {
    "IMAGE_SOURCE_LINK_BLOCKED": alternative("열 수 없는 주소다. 같은 주소를 다른 도구나 브라우저로 열어 제한을 피하지 않는다",
                                             LINK_RETRY),
    "IMAGE_SOURCE_LINK_NO_IMAGE": alternative("이 링크에서 쓸 수 있는 사진을 찾지 못했다", LINK_RETRY),
    "IMAGE_SOURCE_LINK_TOO_LARGE": alternative("사진이 너무 크다", LINK_RETRY),
    "IMAGE_SOURCE_LINK_FAILED": alternative("링크에서 사진을 받지 못했다. 판매처의 제한 여부는 확인되지 않았다. "
                                            "같은 주소를 다른 도구나 브라우저로 다시 열지 않는다", LINK_RETRY),
}
FAILED = alternative("사진을 받지 못했다", NO_DRAW + "잠시 뒤 다시 해 달라고 알린다")
# 링크를 쓰지 못했을 때 그 줄의 끝 줄 앞에 넣는다. 같은 인물의 다음 장면은 앞 그림만으로 다시 그린다(fos-assistant 스펙 generated-image DECISION52).
LINK_NEXT_SCENE = ("같은 인물의 다음 장면을 그리던 중이고 앞 그림(generated:)은 쓸 수 있으면 이 링크를 빼고 앞 그림만 참고로 "
                   "image_generate 를 다시 부르고, 링크 사진을 쓰지 못했다고 답에 적는다. 그런 장면이 아니면 아래 줄을 따른다")
NO_CONTEXT = alternative("이 호출에서는 사진을 받을 수 없다", "대화에서 직접 image_generate 를 부른다")
HEAD = "fos-ctx: 바탕이나 참고로 가리킨 사진을 쓸 수 없어 그림을 만들지 않았다. 줄마다의 다음 방법이나 바로 알림을 따른다."

_copies: dict = {}
# 같은 검수 사진을 병렬로 읽는 호출 수다. 마지막 호출이 끝나야 사본을 지운다.
_copy_users: dict[str, int] = {}
# 호출마다 받은 링크 주소다. 사본과 같은 키로 기억하고 함께 잊는다.
_links: dict = {}
# 호출마다 받은 링크 가운데 비서가 찾은 주소다. `_links` 와 같은 키로 기억하고 함께 잊는다.
_found: dict = {}
# 호출마다 대표 사진 대신 받은 후보의 이름이다. `_links` 와 같은 키로 기억하고 함께 잊는다.
_previews: dict = {}
# 그림 결과는 같은 호출 키라도 실제로 넘긴 사본 경로가 다르다. 이미 시작한 그림의 사본과 영수증은
# 정확한 결과가 오거나 기존 수명 정리까지 남긴다. 현재 키의 표시와 별개며 같은 상한을 갖는다.
_image_receipts: dict = {}
_copies_lock = threading.Lock()


def wants_sources(args) -> bool:
    """바탕이나 참고 사진을 적은 호출인가. 두 칸 가운데 하나라도 비지 않았으면 참이다."""
    if not isinstance(args, dict):
        return False
    return any(args.get(key) not in (None, "", []) for key in ("image_url", "reference_image_urls"))


def with_next_scene(problem: str) -> str:
    """링크 문제 글의 끝 줄 앞에 다음 장면 안내를 넣는다. 글은 여전히 끝 줄로 끝난다."""
    body, end = problem.rsplit("\n", 1)
    return body + ". " + LINK_NEXT_SCENE + "\n" + end


def message(problems, *, vision=False) -> str:
    """막을 때 모델이 받는 글이다. 문제마다 한 줄이다."""
    if vision:
        # 그림을 다시 그리라는 다음 방법은 검수 실패에 적용하지 않는다.
        reasons = "\n".join("- " + line.split("\n", 1)[0] for line in problems)
        return ask_user("fos-ctx: 가리킨 사진을 쓸 수 없어 분석하지 않았다.\n" + reasons)
    # 끝 줄이 붙어 여러 줄인 문제 글은 둘째 줄부터 들여 쓴다
    return "\n".join([HEAD, *("- " + line.replace("\n", "\n  ") for line in problems)])


def _echo(value) -> str:
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False)
    return text if len(text) <= MAX_ECHO_CHARS else text[:MAX_ECHO_CHARS] + "…"


def _is_reference(value) -> bool:
    if not isinstance(value, str):
        return False
    text = value.strip()
    if text.startswith(ATTACHMENT_PREFIX):
        return text[len(ATTACHMENT_PREFIX):].strip().isdigit()
    if text.startswith(LINK_PREFIX):
        return bool(text[len(LINK_PREFIX):].strip())
    return text.startswith(GENERATED_PREFIX) and bool(text[len(GENERATED_PREFIX):].strip())


def _sources(args):
    """`(바탕, 참고 목록, 문제 목록)` 이다. 참고는 글 하나도 받는다. Hermes 의 `normalize_reference_images` 와 같다."""
    base = args.get("image_url")
    refs = args.get("reference_image_urls")
    if isinstance(refs, str):
        refs = [refs]
    problems = []
    if base in (None, ""):
        base = None
    elif not _is_reference(base):
        problems.append(_echo(base) + ": " + NOT_REFERENCE)
    if refs in (None, ""):
        refs = []
    if not isinstance(refs, list):
        problems.append(_echo(refs) + ": " + NOT_REFERENCE)
        refs = []
    for value in refs:
        if not _is_reference(value):
            problems.append(_echo(value) + ": " + NOT_REFERENCE)
    if (1 if base else 0) + len(refs) > MAX_SOURCES:
        problems.append(TOO_MANY)
    return base, refs, problems


def _copy_dir() -> pathlib.Path:
    from hermes_constants import get_hermes_home

    return pathlib.Path(get_hermes_home()).joinpath(*COPY_PARTS)


def _sweep(folder: pathlib.Path) -> None:
    """결과 hook 이 돌지 못해 남은 오래된 사본을 지운다. 지우지 못해도 받기는 이어 간다."""
    limit = time.time() - STALE_SECONDS
    try:
        entries = list(folder.iterdir())
    except OSError:
        return
    with _copies_lock:
        for entry in entries:
            try:
                if entry.is_file() and entry.stat().st_mtime < limit:
                    entry.unlink()
                    old = str(entry)
                    _copy_users.pop(old, None)
                    for identity in list(_image_receipts):
                        if old in identity[2]:
                            _image_receipts.pop(identity)
                            old_key = identity[:2]
                            if tuple(_copies.get(old_key, ())) == identity[2]:
                                _forget_current(old_key)
                    for paths in _copies.values():
                        if old in paths:
                            paths.remove(old)
            except OSError:
                continue


def _fetch(url: str, token: str, ctx: dict, source: str, deadline: float):
    """가리킴 하나를 받는다. `(바이트, 형식, 문제, 받은 링크, 찾은 주소인가, 다른 후보)` 이고 받았으면 문제가 None 이다.

    받은 링크는 링크 가리킴일 때 Control Plane 이 응답 머리로 돌려준 주소다. 그 밖에는 None 이다.
    찾은 주소인가는 그 링크에 `FOUND_HEADER` 가 `1` 로 붙었을 때만 참이다.
    다른 후보는 대표 사진 대신 받은 후보의 이름이다. 대표 사진이거나 모르는 값이면 None 이다.
    """
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        return None, None, FAILED, None, False, None
    body = json.dumps({"_fos_ctx": ctx, "source": source}, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(
        url, data=body, method="POST",
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + token},
    )
    try:
        with urllib.request.urlopen(request, timeout=remaining) as response:
            content_type = (response.headers.get("Content-Type") or "").split(";")[0].strip().lower()
            link = response.headers.get(LINK_HEADER)
            found = response.headers.get(FOUND_HEADER) == "1"
            preview = response.headers.get(PREVIEW_HEADER)
            raw = response.read(MAX_BYTES + 1)
    except urllib.error.HTTPError as exc:
        try:
            status, answer = exc.code, exc.read(4096)
        finally:
            exc.close()
        try:
            code = json.loads(answer.decode("utf-8")).get("code")
        except (ValueError, AttributeError):
            code = None
        if code == "IMAGE_SOURCE_UNKNOWN":
            return None, None, UNKNOWN, None, False, None
        if code == "IMAGE_SOURCE_GONE":
            return None, None, GONE_GENERATED if source.startswith(GENERATED_PREFIX) else GONE, None, False, None
        if code in LINK_REASONS:
            return None, None, LINK_REASONS[code], None, False, None
        logger.warning("fos-ctx: 그림 바탕 사진을 받지 못했다: HTTP %d", status)
        return None, None, FAILED, None, False, None
    if content_type not in EXTENSIONS or not raw or len(raw) > MAX_BYTES:
        logger.warning("fos-ctx: 그림 바탕 사진의 답이 쓸 수 없는 모양이다")
        return None, None, FAILED, None, False, None
    if source.startswith(LINK_PREFIX) and not (isinstance(link, str) and link.startswith("https://")):
        logger.warning("fos-ctx: 링크 사진의 답에 받은 주소가 없다")
        return None, None, FAILED, None, False, None
    is_link = source.startswith(LINK_PREFIX)
    return raw, content_type, None, (link if is_link else None), (found and is_link), (
        preview if is_link and preview in OTHER_PREVIEWS else None)


def _remember(session_id: str, tool_call_id: str, paths, links=(), found=(), previews=(), *, image=False) -> None:
    with _copies_lock:
        key = (session_id, tool_call_id)
        if image:
            while len(_image_receipts) >= MAX_CALLS:
                oldest = next(iter(_image_receipts))
                _image_receipts.pop(oldest)
                # 더 이상 기억하지 않는 사본은 기존 수명 정리가 맡는다. 새 호출이 실행 중인 사본을 지우지 않는다.
                old_key = oldest[:2]
                if tuple(_copies.get(old_key, ())) == oldest[2]:
                    _forget_current(old_key)
            _image_receipts[(*key, tuple(paths))] = (tuple(links), tuple(found), tuple(previews))
        while len(_copies) >= MAX_CALLS:
            oldest = next(iter(_copies))
            _forget_current(oldest)
        _copies[key] = list(paths)
        for remembered, values in ((_links, links), (_found, found), (_previews, previews)):
            # 같은 호출 키가 다시 오면 앞 호출의 값이 남지 않게 빈 값은 지운다.
            if values:
                remembered[key] = list(values)
            else:
                remembered.pop(key, None)


def _write_copy(folder, raw, content_type, stable_key=None) -> str:
    # 검수는 같은 session 과 가리킴, 내용으로 같은 이름을 쓴다. Hermes 가 반복 분석을 셀 수 있다.
    name = (secrets.token_hex(16) if stable_key is None else
            hashlib.sha256(stable_key.encode("utf-8") + raw).hexdigest()[:32])
    path = folder / (name + EXTENSIONS[content_type])
    filename = str(path)
    with _copies_lock:
        users = _copy_users.get(filename, 0)
        if users and path.is_file():
            path.touch()
        else:
            try:
                path.write_bytes(raw)
            except BaseException:
                try:
                    path.unlink()
                except OSError:
                    pass
                raise
        _copy_users[filename] = users + 1
    return filename


def _remove(paths) -> None:
    with _copies_lock:
        for path in paths:
            users = _copy_users.get(path, 0)
            if users > 1:
                _copy_users[path] = users - 1
                continue
            _copy_users.pop(path, None)
            try:
                os.unlink(path)
            except OSError:
                continue


def mask_copy_paths(text: str) -> str:
    """사본을 이미 지운 뒤에도 실패한 인자와 오류 글에서 그 경로를 가린다."""
    folder = re.escape(str(_copy_dir()))
    suffixes = "|".join(re.escape(suffix) for suffix in EXTENSIONS.values())
    return re.sub(folder + r"/[0-9a-f]{32}(?:" + suffixes + r")", "대화 사진", text)


def _forget_current(key) -> list:
    """잠금을 쥔 쪽이 현재 호출 표시만 지운다."""
    paths = _copies.pop(key, [])
    _links.pop(key, None)
    _found.pop(key, None)
    _previews.pop(key, None)
    return paths


def release(session_id, tool_call_id) -> list:
    """현재 기록을 지운다. 이미 시작한 그림은 자신의 정확한 결과가 사본을 지운다."""
    key = (session_id or "", tool_call_id or "")
    with _copies_lock:
        paths = _forget_current(key)
        if (*key, tuple(paths)) in _image_receipts:
            return []
    _remove(paths)
    return paths


def _result_paths(args):
    """Hermes 가 결과 hook 에 넘기는 바뀐 인자의 사본 경로다. 순서와 중복 제거는 받기와 같다."""
    if not isinstance(args, dict):
        return None
    base, refs = args.get("image_url"), args.get("reference_image_urls")
    if refs in (None, ""):
        refs = []
    elif isinstance(refs, str):
        refs = [refs]
    if not isinstance(refs, list) or (base not in (None, "") and not isinstance(base, str)):
        return None
    values = ([base] if base else []) + refs
    if not all(isinstance(value, str) for value in values):
        return None
    return tuple(dict.fromkeys(values))


def consume_image_sources(session_id, tool_call_id, args):
    """결과의 정확한 사본을 확인하고 링크와 후보를 한 번에 꺼낸다.

    같은 호출 키로 다시 받은 뒤 앞 결과가 돌아와도 뒤 호출의 영수증이나 사본을 가져가지 않는다.
    경로를 확인할 수 없으면 출처를 단정하지 않고 새 기록을 남겨 둔다.
    """
    key = (session_id or "", tool_call_id or "")
    expected = _result_paths(args)
    with _copies_lock:
        if not expected:
            return (), (), ""
        receipt = _image_receipts.pop((*key, expected), None)
        current = _copies.get(key)
        if receipt is not None:
            links, found, previews = receipt
            if current and expected == tuple(current):
                _forget_current(key)
        else:
            return (), (), ""
    _remove(expected)
    return links, found, _preview_note(previews)


def links_for(session_id, tool_call_id) -> list:
    """그 호출이 받은 링크 주소를 쓴 순서대로 돌려준다. 결과 hook 이 사본을 지우기 전에 읽는다. 없으면 빈 목록이다."""
    with _copies_lock:
        return list(_links.get((session_id or "", tool_call_id or ""), []))


def found_links_for(session_id, tool_call_id) -> list:
    """그 호출이 받은 링크 가운데 비서가 찾은 주소를 `links_for` 의 순서대로 돌려준다. 없으면 빈 목록이다."""
    with _copies_lock:
        return list(_found.get((session_id or "", tool_call_id or ""), []))


def preview_note_for(session_id, tool_call_id) -> str:
    """대표 사진 대신 다른 후보를 쓴 호출이면 모델에게 알릴 한 줄이다. 결과 hook 이 사본을 지우기 전에 읽는다. 없으면 빈 글이다."""
    with _copies_lock:
        previews = list(_previews.get((session_id or "", tool_call_id or ""), []))
    return _preview_note(previews)


def _preview_note(previews) -> str:
    if not previews:
        return ""
    return "페이지의 대표 사진을 쓰지 못해 다른 사진(%s)을 썼다. 답에 한 줄 알린다." % ", ".join(OTHER_PREVIEWS[name] for name in previews)


def prepare(args, session_id: str, tool_call_id: str, *, vision=False, clear_previous=True):
    """가리킴을 받아 `modify` 에 넣을 인자를 돌려준다. 쓸 수 없으면 막는 글(str)이다. 받을 것이 없으면 None 이다.

    하나라도 받지 못하면 받은 사본을 지우고 막는다(스펙 generated-image DECISION32). 예외는 부르는 쪽이 잡아 막는다.
    """
    # 같은 키의 새 준비는 지난 호출의 링크와 사본을 이어 받지 않는다.
    # 결과 hook 이 누락된 경우에도 빈 입력이나 막힌 입력이 옛 영수증을 쓰지 않게 한다.
    if clear_previous and session_id and tool_call_id:
        release(session_id, tool_call_id)
    if vision:
        source = args.get("image_url") if isinstance(args, dict) else None
        if not isinstance(source, str) or not source.strip().startswith((ATTACHMENT_PREFIX, GENERATED_PREFIX)):
            # vision_analyze 의 기존 URL, data URL, 파일 경로는 도구 판정대로 둔다.
            return None
        args = {"image_url": source}
    if not wants_sources(args):
        return None
    base, refs, problems = _sources(args)
    if problems:
        return message(problems, vision=vision)
    if not session_id or not tool_call_id:
        return message([NO_CONTEXT], vision=vision)
    # 받기 API 의 서명 이름은 호출하는 도구와 관계없이 image_generate 다.
    ctx = build_context(TOOL, session_id, tool_call_id)
    url = urllib.parse.urljoin(guard_url(), SOURCE_PATH) if guard_url() else ""
    token = _read_token()
    if not ctx or not url or not token:
        logger.warning("fos-ctx: 그림 바탕 사진을 받을 맥락이나 주소, 토큰이 없다")
        return message([FAILED], vision=vision)
    folder = _copy_dir()
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    _sweep(folder)
    deadline = time.monotonic() + FETCH_BUDGET
    copies, written, links, found, previews = {}, [], [], [], []
    try:
        problems = _fetch_all(url, token, ctx, ([base] if base else []) + refs, folder, deadline, copies, written, links, found,
                              previews, vision_session=session_id if vision else None)
        if not problems:
            if vision:
                changed = {"image_url": copies[base.strip()]}
            else:
                changed = {"reference_image_urls": [copies[value.strip()] for value in refs]}
                if base:
                    changed["image_url"] = copies[base.strip()]
                elif "image_url" in args:
                    changed["image_url"] = None
    except BaseException:
        # 이번에 쓴 사본만 지운다. 같은 키에서 나중에 성공한 호출의 사본은 건드리지 않는다.
        _remove(written)
        raise
    if problems:
        _remove(written)
        return message(problems, vision=vision)
    _remember(session_id, tool_call_id, written, links, found, previews, image=not vision)
    return changed


def _fetch_all(url, token, ctx, sources, folder, deadline, copies, written, links, found, previews, *,
               vision_session=None):
    """가리킴을 차례로 받아 사본을 쓴다. 문제 목록을 돌려준다.

    링크 가리킴의 받은 주소는 `links` 에 쓴 순서대로 더하고, 그 가운데 찾은 주소는 `found` 에도 더한다.
    대표 사진 대신 받은 후보의 이름은 `previews` 에 한 번씩 더한다.
    """
    problems = []
    for source in sources:
        key = source.strip()
        if key in copies:
            continue
        raw, content_type, problem, link, is_found, preview = _fetch(url, token, ctx, key, deadline)
        if problem:
            problems.append(key + ": " + (with_next_scene(problem) if key.startswith(LINK_PREFIX) else problem))
            copies[key] = None
            continue
        stable_key = None if vision_session is None else json.dumps([vision_session, key], ensure_ascii=False)
        path = _write_copy(folder, raw, content_type, stable_key)
        written.append(path)
        copies[key] = path
        if link:
            links.append(link)
            if is_found and link not in found:
                found.append(link)
        if preview and preview not in previews:
            previews.append(preview)
    return problems
