from __future__ import annotations

import json
import os
import re
import sqlite3
import time
from http.client import HTTPException, IncompleteRead
import urllib.request
from .next_step import alternative, ask_user
from .context import (
    CTX_VERSION,
    _read_token,
    logger,
    root_session,
    sign_policy,
    signing_key,
)



# 플러그인 도구 호출의 판정을 물을 Control Plane 주소다. 경로는 fos-assistant 가 정한다.
POLICY_URL_ENV = "FOS_CTX_POLICY_URL"
# 판정을 기다리는 동안 run 의 스레드가 묶인다. 일반 판정은 시도마다 이 시간 안에 답이 없으면 끊는다.
POLICY_TIMEOUT = 3.0
# 판정 안에서 Control Plane 이 외부 서비스를 읽는 도구는 이만큼 기다린다. 이름 대응의 `offer_tools`(상품 고르기 카드)와
# `prepare_tools`(승인 카드를 만드는 금융 준비)에 있는 호출이다.
# Hermes 의 hook callback 상한(기본 30초)보다 짧아야 한다. 카드의 준비 HTTP(22초)와 금융 준비 전체의 기한(22초)이 이 안에 든다.
SLOW_POLICY_TIMEOUT = 25.0
# 판정에 보내는 인자 글의 UTF-8 바이트 상한이다. Control Plane 은 이보다 작은 글도 크다고 거절하므로,
# 이 상한은 판정할 수 없는 큰 본문을 보내 Control Plane 이 요청째로 버리는 일을 막는 값이다.
POLICY_ARGS_MAX_BYTES = 60 * 1024
# 플러그인을 설치한 profile 디렉터리에 설치가 쓰는 이름 대응 파일이다. 이 파일이 있어야 플러그인 정책이 걸린다.
CONNECTOR_TOOL_MAP = ".fos-connector-tools.json"
MCP_PREFIX = "mcp__"
# 코드 안에서 도구를 부르는 내장 도구다. 그 안의 호출은 이 hook 이 실행 맥락을 알 수 없다.
CODE_EXECUTION_TOOL = "execute_code"
POLICY_BLOCK_MESSAGE = alternative("fos-ctx: 이 도구 호출의 사용 정책을 확인하지 못해 막았다. remaining_attempts=0",
                                   "다른 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다")
# 금융 준비의 답을 받지 못했다. 서버가 카드를 만들었는지 알 수 없으므로 없다고 단정하지 않게 한다.
PREPARE_UNKNOWN_MESSAGE = ask_user(
    "fos-ctx: 승인 요청을 준비한 결과를 제때 받지 못했다. 승인 카드가 만들어졌는지 모른다. 카드가 없다거나 준비에 실패했다고 단정하지 않는다. "
    "사용자에게 결과를 확인하지 못했고 승인 카드가 이 대화에 늦게 뜰 수 있다고 알린다. 사용자가 카드에서 승인하기 전에는 실행되지 않는다. "
    "이 turn 에서는 같은 요청을 다시 부르지 않는다.")
CONTEXT_BLOCK_MESSAGE = ask_user("fos-ctx: 이 도구 호출의 실행 맥락이 없어 막았다.")
UNKNOWN_SERVER_MESSAGE = ask_user("fos-ctx: 이 연결에 등록되지 않은 도구라 막았다. 다시 부르지 않는다.")
ARGS_TOO_LARGE_MESSAGE = alternative("fos-ctx: 인자가 너무 커서 실행하지 않았다.", "인자를 나눠서 다시 부른다")
# 코드 실행으로 플러그인을 부르는 것은 정책으로 막힌 것이라 바로 알린다(fos-assistant 스펙 tool-fallback REQ2).
CODE_EXECUTION_MESSAGE = ask_user("fos-ctx: 이 연결에서는 코드 실행으로 도구를 부를 수 없다.")
# Control Plane 이 판정 응답에 싣는 결제 넘기기 맥락을 넣는 인자 이름이다. 모델이 정하지 못하게 늘 덮어쓴다.
PAYMENT_ARG = "_fos_payment"
PAYMENT_CONTEXT_KEYS = {"v", "handed_off_at_ms", "final_amount_krw", "expected_total_krw", "url"}
PAYMENT_URL_MAX = 400
# Control Plane 이 허용 답의 `credential` 로 주는 일회용 값 표식을 넣는 인자다. 이름 대응에 `credential: true` 인 서버(실행기 중계 정의)의
# 호출에만 넣고, 그 밖에는 모델이 보낸 같은 인자를 `null` 로 덮는다. 실행기가 이 인자를 떼어 값을 받는다
# (fos-assistant docs/features/platform/user-secret-store/design.md 의 「값 표식」).
CREDENTIAL_ARG = "_fos_credential"
CREDENTIAL_RE = re.compile(r"^[A-Za-z0-9_-]{20,128}\Z")


def read_tool_map(home=None):
    """이름 대응 파일의 `(servers, isolated)` 를 돌려준다. 파일이 없으면 `(None, True)` 다.

    `isolated` 는 옛 설치 profile 이면 참, 바인딩 profile 이면 거짓이다. 칸이 없으면 옛 설치로 읽는다.
    읽지 못하면 OSError, JSON 이 아니거나 모양이 틀리면 ValueError 다. 모양이 틀린 파일을 빈 대응으로
    읽으면 판정 없이 통과하는 도구가 생기므로 서버 하나의 모양까지 본다.
    """
    if home is None:
        from hermes_constants import get_hermes_home

        home = get_hermes_home()
    try:
        raw = (home / CONNECTOR_TOOL_MAP).read_bytes()
    except FileNotFoundError:
        return None, True
    # JSONDecodeError 와 UnicodeDecodeError 는 ValueError 다.
    parsed = json.loads(raw.decode("utf-8"))
    if not isinstance(parsed, dict) or type(parsed.get("v")) is not int or parsed["v"] != 1:
        raise ValueError("tool map version")
    isolated = parsed.get("isolated", True)
    # 거짓으로 읽히는 다른 값(0, 빈 글)을 바인딩으로 읽으면 대응에 없는 도구가 판정 없이 나간다.
    if type(isolated) is not bool:
        raise ValueError("tool map isolated")
    servers = parsed.get("servers")
    if not isinstance(servers, dict):
        raise ValueError("tool map servers")
    for server in servers.values():
        if not isinstance(server, dict):
            raise ValueError("tool map server")
        prefix, tools = server.get("prefix"), server.get("tools")
        # 서버 이름이 빈 접두사는 `mcp__` 도구 전체와 맞아 버린다.
        if not isinstance(prefix, str) or not prefix.startswith(MCP_PREFIX) or len(prefix) <= len(MCP_PREFIX):
            raise ValueError("tool map prefix")
        if not isinstance(tools, dict) or not all(
                isinstance(name, str) and isinstance(tool, str) for name, tool in tools.items()):
            raise ValueError("tool map tools")
        for key in ("offer_tools", "prepare_tools", "payment_tools"):
            names = server.get(key, [])
            if not isinstance(names, list) or not all(isinstance(name, str) and name in tools for name in names):
                raise ValueError("tool map " + key)
    return servers, isolated


def _block(message: str) -> dict:
    return {"action": "block", "message": message}


def _post_json(url: str, body: dict, token: str, timeout: float):
    """한 번 POST 하고 `(상태 코드, 읽은 JSON)` 을 돌려준다. 본문이 JSON 이 아니면 둘째가 None 이다."""
    request = urllib.request.Request(
        url, data=json.dumps(body).encode("utf-8"), method="POST",
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + token},
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            status, raw = response.status, response.read()
    except urllib.error.HTTPError as exc:
        exc.close()
        return exc.code, None
    try:
        return status, json.loads(raw.decode("utf-8"))
    except ValueError:
        return status, None


def query_policy(url, body, token, timeout):
    """판정 통신만 한 번 더 한다. 긴 상품 판정도 hook 제한 안에서 끝나도록 기한을 공유한다."""
    deadline = time.monotonic() + SLOW_POLICY_TIMEOUT
    for attempt in range(2):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError
        try:
            status, answer = _post_json(url, body, token, min(timeout, remaining))
        except (OSError, IncompleteRead):
            if attempt:
                raise
            continue
        if attempt or not 500 <= status < 600:
            return status, answer


def _connector_server(tool_name: str, servers: dict):
    """그 도구를 낸 대응 파일의 서버를 고른다. 맞는 서버가 없으면 None 이다."""
    # 등록 이름을 가진 서버가 먼저다. 서버 이름이 다른 서버 이름의 앞부분이면 접두사만으로는 엉뚱한 서버가 잡힌다.
    server = next((value for value in servers.values() if tool_name in value["tools"]), None)
    if server is None:
        matched = [value for value in servers.values() if tool_name.startswith(value["prefix"])]
        server = max(matched, key=lambda value: len(value["prefix"]), default=None)
    return server


def connector_policy(tool_name: str, args, session_id: str, tool_call_id: str, servers: dict):
    """플러그인 도구 호출을 Control Plane 에 묻는다. 통과면 None, 아니면 글이 든 `block` 이다."""
    server = _connector_server(tool_name, servers)
    if server is None:
        return _block(UNKNOWN_SERVER_MESSAGE)
    if args is None:
        args = {}
    if not session_id or not tool_call_id or not isinstance(args, dict):
        return _block(CONTEXT_BLOCK_MESSAGE)
    tool = server["tools"].get(tool_name)
    url = os.environ.get(POLICY_URL_ENV, "").strip()
    token = _read_token()
    if not url or not token:
        return _block(POLICY_BLOCK_MESSAGE)
    try:
        root = root_session(session_id)
    except sqlite3.Error as exc:
        # `build_context` 와 같다. 최상위 run 이면 맞는 값이고, 아니면 서버가 소유 판정에서 막는다.
        logger.warning("fos-ctx: state.db 에서 루트 session 을 찾지 못했다: %s", type(exc).__name__)
        root = session_id
    args_json = json.dumps(args, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    if len(args_json.encode("utf-8")) > POLICY_ARGS_MAX_BYTES:
        return _block(ARGS_TOO_LARGE_MESSAGE)
    body = {
        "v": CTX_VERSION,
        "root_session_id": root,
        "session_id": session_id,
        "tool_call_id": tool_call_id,
        "hermes_tool": tool_name,
        "tool": tool,
        "args_json": args_json,
        "sig": sign_policy(signing_key(token), tool_name, root, session_id, tool_call_id, args_json),
    }
    prepares = tool_name in server.get("prepare_tools", [])
    timeout = SLOW_POLICY_TIMEOUT if prepares or tool_name in server.get("offer_tools", []) else POLICY_TIMEOUT
    # 다시 받은 허용 답에는 결제 맥락이 없다. 옛 대응 파일에서도 결제 도구를 구분할 수 없으므로 한 번만 묻는다.
    payment_tools = server.get("payment_tools")
    # 금융 준비도 한 번만 묻는다. 다시 물으면 앞 요청이 도는 동안 준비가 한 번 더 나가고, 늦게 시작한 준비의 기한이 이 hook 의 대기를 넘는다.
    once = prepares or payment_tools is None or tool_name in payment_tools or tool is None
    unanswered = PREPARE_UNKNOWN_MESSAGE if prepares else POLICY_BLOCK_MESSAGE
    try:
        status, answer = (_post_json if once else query_policy)(url, body, token, timeout)
    except (OSError, HTTPException) as exc:
        logger.warning("fos-ctx: 플러그인 정책 질의의 답을 받지 못했다: %s", type(exc).__name__)
        return _block(unanswered)
    if status != 200 or not isinstance(answer, dict):
        logger.warning("fos-ctx: 플러그인 정책 질의가 쓸 수 있는 답을 주지 않았다: HTTP %d", status)
        return _block(unanswered)
    decision = answer.get("decision")
    if decision == "allow":
        return _allowed_args(server, args, answer)
    message = answer.get("message")
    if decision == "block" and isinstance(message, str) and message.strip():
        return _block(message)
    return _block(unanswered)


def _payment_context(value):
    """판정 응답의 결제 넘기기 맥락을 정확한 키와 타입으로 읽는다. 모양이 틀리면 None 이다."""
    if not isinstance(value, dict) or set(value) != PAYMENT_CONTEXT_KEYS:
        return None
    numbers = ("handed_off_at_ms", "final_amount_krw", "expected_total_krw")
    # `True` 는 int 의 하위 형이라 boolean 을 따로 뺀다.
    if value["v"] != 1 or type(value["v"]) is not int:
        return None
    if any(type(value[key]) is not int or value[key] < 0 for key in numbers):
        return None
    url = value["url"]
    if not isinstance(url, str) or not url or len(url) > PAYMENT_URL_MAX:
        return None
    return {key: value[key] for key in sorted(PAYMENT_CONTEXT_KEYS)}


def _payment_args(args: dict, value):
    """허용한 호출에 결제 넘기기 맥락을 넣는다. 맥락이 없는데 모델이 그 인자를 보냈으면 None 으로 덮는다. 둘 다 아니면 통과(None)다.

    Hermes 의 `action=modify` 는 `args` 를 모델 인자에 덮어 합친다(`_fos_ctx` 와 같다). 모델이 지어 보낸 맥락이 플러그인에 가지 않게 한다.
    """
    context = _payment_context(value)
    if context is not None:
        return {"action": "modify", "args": {PAYMENT_ARG: context}}
    if PAYMENT_ARG in args:
        return {"action": "modify", "args": {PAYMENT_ARG: None}}
    return None


def _credential_args(server: dict, args: dict, value) -> dict:
    """허용한 호출에 넣을 값 표식 인자다. 넣을 것이 없으면 빈 dict 다.

    표식은 그 서버가 이름 대응에 `credential: true` 이고 모양이 맞을 때만 넣는다. 아니면 모델이 보낸 같은 인자를 `None` 으로 덮어
    모델이 지은 표식이 실행기에 가지 않게 한다. 표식은 로그에 쓰지 않는다.
    """
    if server.get("credential") is True and isinstance(value, str) and CREDENTIAL_RE.match(value):
        return {CREDENTIAL_ARG: value}
    if CREDENTIAL_ARG in args:
        return {CREDENTIAL_ARG: None}
    return {}


def _allowed_args(server: dict, args: dict, answer: dict):
    """허용한 호출의 `modify` 다. 결제 맥락과 값 표식을 한 `args` 에 넣는다. 둘 다 없으면 통과(None)다."""
    merged = {}
    payment = _payment_args(args, answer.get("payment_context"))
    if payment is not None:
        merged.update(payment["args"])
    merged.update(_credential_args(server, args, answer.get("credential")))
    return {"action": "modify", "args": merged} if merged else None
