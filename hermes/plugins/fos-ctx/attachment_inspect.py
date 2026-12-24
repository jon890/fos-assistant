"""현재 실행의 첨부 원본을 CP에서 받아 같은 모델의 native 이미지로 돌려준다."""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import re
import time
import urllib.parse

from .image_runtime import supervise, check_status

from .context import build_context, _read_token, signing_key, logger, top_level_session
from .next_step import alternative, ask_user

TOOL = "attachment_inspect"
MAX_BYTES = 10 * 1024 * 1024
TIMEOUT = 30
FAILURE = ask_user("원본 사진을 받지 못해 판독하지 못했다. 재업로드를 요구하지 말고 실패를 알린다.")
INVALID_ARGS = alternative("인자 형식이 올바르지 않다", "attachment_id 와 region 을 도구 설명의 형식에 맞게 고쳐 다시 부른다")
REGION_REQUIRED = alternative("전체 원본의 안전 한도를 넘었다.",
                              "표시 치수 안의 작은 영역을 지정한다. 위치를 모르면 overview=true로 전체 개요를 먼저 보고 원본 영역을 고른다. "
                              "사진별 3회 안에서 다시 조회하고 실패하면 판독하지 못했다고 알린다")


def failure(message=FAILURE, code="original_unavailable", stage=None, *, retried=False):
    """실패 결과다. `code` 는 모델이 읽는 결과 종류이고, `error_type` 은 멈춘 단계 코드다.

    `error_type` 은 Hermes 가 버리고 fos-ctx 의 실행 기록이 오류 종류로 읽는다(README 「도구 기록을 보낸다」).
    """
    result = {"error": message, "code": code}
    if code == "original_unavailable":
        result.update(reason="retry_exhausted" if retried and _transient(stage) else code,
                      remaining_attempts=0, retry_after_seconds=0)
    if stage:
        result["error_type"] = stage[:64]
    return json.dumps(result, ensure_ascii=False)


def stage_of(exc):
    """예외의 멈춘 단계 코드다. 단계가 붙지 않은 예외는 종류만 쓴다. 예외 글에는 원격 응답이 섞일 수 있다."""
    stage = getattr(exc, "stage", None)
    return stage if isinstance(stage, str) and stage else "inspect_exception_" + type(exc).__name__


def unavailable(stage, *, retried=False):
    """원본을 받지 못한 실패를 경고 한 줄로 남기고 결과로 돌려준다."""
    logger.warning("fos-ctx: 원본 조회 실패: %s", stage)
    return failure(stage=stage, retried=retried)


def blocked(stage):
    """서명 전에 막은 호출을 경고 한 줄로 남긴다. 막는 글은 모델이 읽으므로 단계를 넣지 않는다."""
    logger.warning("fos-ctx: 원본 조회를 막았다: %s", stage)
    return {"action": "block", "message": FAILURE}
SCHEMA = {
    "name": TOOL,
    "description": "같은 대화의 사진 원본을 다시 본다. 작은 글자·가격·품번은 자동 조회한다. "
                   "위치를 모르는 큰 사진은 overview=true로 축소 개요를 먼저 보고 원본 region을 고른다. "
                   "개요만 보고 작은 글자를 읽었다고 하지 않는다. overview와 region은 함께 쓰지 않는다. "
                   "큰 사진은 표시 원본 좌표 [x1,y1,x2,y2] 영역으로 조회한다. 호출 하나에 한 장을 본다.",
    "parameters": {
        "type": "object",
        "properties": {
            "overview": {"type": "boolean", "description": "원본 대신 축소 전체 개요를 명시적으로 요청한다."},
            "attachment_id": {"type": "integer", "minimum": 1},
            "region": {"type": "array", "items": {"type": "integer", "minimum": 0},
                       "minItems": 4, "maxItems": 4,
                       "description": "EXIF 표시 원본 픽셀 좌표. 오른쪽·아래 끝 제외. 생략하면 전체 원본."},
        },
        "required": ["attachment_id"],
    },
}


def valid_args(args):
    if not isinstance(args, dict) or set(args) - {"attachment_id", "region", "overview", "_fos_ctx", "_fos_inspect"}:
        return False
    attachment = args.get("attachment_id")
    if type(attachment) is not int or not 0 < attachment <= 2**63 - 1:
        return False
    if "overview" in args and type(args["overview"]) is not bool:
        return False
    if args.get("overview") and "region" in args:
        return False
    region = args.get("region")
    return region is None or (isinstance(region, list) and len(region) == 4
        and all(type(n) is int and 0 <= n <= 2**31 - 1 for n in region)
        and region[2] > region[0] and region[3] > region[1])


def digest(args):
    region = args.get("region") or []
    text = str(args["attachment_id"]) + "\n" + ",".join(str(n) for n in region)
    if args.get("overview"):
        text += "\noverview=1"
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def sign_request(key, ctx, issued, request_digest, top_level):
    text = "\n".join(["v1-attachment-inspect", ctx["root_session_id"], ctx["session_id"],
                      ctx["tool_call_id"], str(issued), request_digest, "1" if top_level else "0"])
    return hmac.new(key.encode("utf-8"), text.encode("utf-8"), hashlib.sha256).hexdigest()


def authorize(args, session_id, tool_call_id, isolated=False):
    if isolated:
        return {"action": "block", "message": FAILURE}
    if not valid_args(args):
        # 인자만 고치면 되는 호출이다. 모델에게 고쳐 다시 부르라고 알린다(fos-assistant 스펙 tool-fallback REQ3).
        return {"action": "block", "message": INVALID_ARGS}
    try:
        ctx = build_context(TOOL, session_id, tool_call_id)
        if not ctx:
            return blocked("inspect_no_context")
        token = _read_token()
        if not token:
            return blocked("inspect_token_missing")
        issued = time.time_ns() // 1_000_000
        top_level = top_level_session(session_id)
        if top_level is None:
            return blocked("inspect_session_unknown")
        proof = {"issued_at_ms": issued, "top_level": top_level,
                 "sig": sign_request(signing_key(token), ctx, issued, digest(args), top_level)}
        return {"action": "modify", "args": {"_fos_ctx": ctx, "_fos_inspect": proof}}
    except Exception as exc:
        return blocked("inspect_sign_" + type(exc).__name__)


def _transient(stage):
    return isinstance(stage, str) and re.fullmatch(
        r"inspect_helper_(?:http_5[0-9]{2}|(?:url_)?(?:TimeoutError|ConnectionResetError|"
        r"ConnectionRefusedError|RemoteDisconnected|IncompleteRead))", stage) is not None


def handle(args, **_):
    deadline = time.monotonic() + TIMEOUT
    if not valid_args(args):
        # 인자만 고치면 되는 호출이다. 판독하지 못했다고 끝내지 않는다(fos-assistant 스펙 tool-fallback REQ3).
        return failure(INVALID_ARGS, "invalid_args", "inspect_invalid_args")
    if not isinstance(args.get("_fos_ctx"), dict) or not isinstance(args.get("_fos_inspect"), dict):
        # hook 이 서명을 붙이지 않은 호출이다(hook 이 막았거나 plugin 이 늦게 올라왔다).
        return unavailable("inspect_no_context")
    if args.get("overview") is False:
        args = {key: value for key, value in args.items() if key != "overview"}
    try:
        url = os.environ.get("FOS_ATTACHMENT_INSPECT_URL", "")
        parsed = urllib.parse.urlsplit(url)
        token = _read_token()
        if not token:
            return unavailable("inspect_token_missing")
        if parsed.scheme not in {"http", "https"} or not parsed.netloc \
                or parsed.path != "/internal/hermes/attachment-inspect" or parsed.query or parsed.fragment:
            return unavailable("inspect_url_invalid")
        validations = 0

        def validate():
            nonlocal validations
            if validations >= 61:
                raise TimeoutError("validation limit")
            validations += 1
            check_status(url, token, args, deadline)

        metadata, body = supervise(url, token, args, deadline, validate)
        # 원본 받기만 다시 한다. 권한 확인 실패와 변환 오류는 되풀이하지 않는다.
        retried = (metadata.get("code") == "original_unavailable" and _transient(metadata.get("stage"))
                   and time.monotonic() < deadline)
        if retried:
            metadata, body = supervise(url, token, args, deadline, validate)
        if metadata.get("code"):
            if metadata["code"] == "region_required":
                return json.dumps({**metadata, "error": REGION_REQUIRED}, ensure_ascii=False)
            stage = metadata.get("stage")
            return unavailable(stage if isinstance(stage, str) and stage else "inspect_helper_" + str(metadata["code"]),
                               retried=retried)
        mime = metadata["mime"]
        if mime not in {"image/png", "image/jpeg"}:
            return unavailable("inspect_bad_mime")
        if not 0 < len(body) <= MAX_BYTES:
            return unavailable("inspect_bad_size")
        first_frame = " GIF/WebP의 첫 프레임만 확인했다. 정적 이미지는 전체이며 움직임과 뒤 프레임은 확인하지 않았다." \
            if metadata.get("first_frame") else ""
        overview_notice = ""
        if metadata.get("overview"):
            overview_notice = (" 축소한 전체 개요다. 원본 표시 크기=" + str(metadata["display_width"]) + "x"
                + str(metadata["display_height"]) + ", 개요 크기=" + str(metadata["result_width"]) + "x"
                + str(metadata["result_height"]) + ". 작은 글자·가격·품번은 이 개요만으로 판독하지 말고 "
                "원본 표시 좌표의 region으로 다시 조회한다.")
        notice = "첨부 참조 " + str(args["attachment_id"]) + "의 원본" + (
            " 영역 " + str(args["region"]) if args.get("region") else " 전체")
        return {"_multimodal": True, "content": [
            {"type": "text", "text": notice + ". 아래 native 사진을 직접 보고 판독한다." + first_frame + overview_notice},
            {"type": "image_url", "image_url": {
                "url": "data:" + mime + ";base64," + base64.b64encode(body).decode("ascii"),
                "detail": "original"}},
        ], "text_summary": "첨부 원본 조회 결과. 이 글만 있고 native 사진이 없으면 원본을 보았다고 하거나 "
                           "글자를 추측하지 말고 판독 실패를 알린다." + first_frame + overview_notice}
    except Exception as exc:
        return unavailable(stage_of(exc))
