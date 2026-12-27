from __future__ import annotations

import hashlib
import json
import os
import re
import secrets
import sqlite3
import threading
import urllib.parse

from .connector_policy import POLICY_TIMEOUT, POLICY_URL_ENV, _block, query_policy
from .next_step import alternative, ask_user
from .context import (
    CTX_VERSION,
    _read_token,
    logger,
    root_session,
    sign_tool_guard,
    sign_tool_guard_v2,
    signing_key,
)


# 사건 실행에서도 묻지 않는 도구다. 읽기 경계의 toolset(`web`, `vision`, `todo`, `skills`)의 읽기 도구와
# 부작용 없는 도구 찾기다. 이 밖의 내장 도구, 붙지 않은 MCP 서버의 도구, 다른 plugin 의 도구는 모두 묻는다.
# Hermes 를 올릴 때 `hermes/tests/contract/test_tool_guard_contract.py` 가 이 이름들의 toolset 을 다시 본다.
SAFE_TOOLS = frozenset({
    "web_search", "web_extract", "vision_analyze", "skills_list", "skill_view", "todo_list",
    "tool_search", "tool_describe",
})
# 안전 목록 가운데 바깥에 닿는 도구다. session 마다 처음 한 번 Control Plane 에 묻고 허용 답을 그 session 동안 기억한다.
# 프로필 처음 나누기 실행에서만 막는다. 하루 기억 정리와 사건 실행과 아침 브리핑의 웹 검색은 Control Plane 이 지금처럼 허용한다.
OUTWARD_TOOLS = frozenset({"web_search", "web_extract", "vision_analyze"})
# 안전 목록의 바깥 도구 질의는 도구 호출 번호에 이 접두사를 붙여 서명한다. Control Plane 은 이 접두사가 있을 때만 바깥 도구로 답하고,
# 같은 이름이라도 안전 목록 밖의 호출(로컬 이미지를 읽는 vision_analyze)은 접두사 없이 보통 판정을 받는다.
OUTWARD_CALL_PREFIX = "outward:"
# 허용 답을 기억하는 session 수의 상한이다. 넘치면 비우고 다시 묻는다.
OUTWARD_SESSIONS_MAX = 4096
_outward_allowed: set[str] = set()
_outward_lock = threading.Lock()
# 인자에 따라 안전하지 않은 안전 목록 도구다. `vision_analyze` 는 로컬 경로도 받아 Hermes 쪽 사진 파일을 읽는다.
# 원격 주소와 직접 실은 이미지만 묻지 않는다.
VISION_TOOL = "vision_analyze"
# 셸 계열 Hermes 도구 이름이다. 원본은 `hermes/tests/hermes_contract.py` 의 `terminal`, `file`, `code_execution` toolset 이다.
# 이 이름이면 인자를 함께 보내 Control Plane 이 실행 전에 작업 기록의 원문으로 남긴다(fos-assistant 설계 open-agent-tools).
SHELL_TOOLS = frozenset({
    "terminal", "process_manage", "read_file", "write_file", "patch", "search_files", "execute_code",
})
# 인자 글을 통째로 보내는 상한이다. 넘으면 앞부분과 전체 바이트 수, 전체 SHA-256 만 보내 질의 크기와 `POLICY_TIMEOUT` 을 지킨다.
SHELL_ARGS_MAX_BYTES = 64 * 1024
GUARD_V2 = 2
# 판정 경로의 마지막 조각이다. `FOS_CTX_POLICY_URL` 의 마지막 조각을 이것으로 바꿔 같은 Control Plane 에 묻는다.
GUARD_PATH = "tool-guard"
# 코드 실행 안의 호출에 만드는 판정 요청용 번호의 접두사다. Control Plane 은 이 번호를 서명 확인에만 쓴다.
CODE_EXEC_CALL_PREFIX = "code-exec:"
GUARD_BLOCK_MESSAGE = alternative("fos-ctx: 이 도구를 지금 쓸 수 있는지 확인하지 못해 막았다. remaining_attempts=0",
                                  "다른 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다")
# terminal 명령에서 이 글자만 서버가 준 모델 값으로 바꾼다. 앞에 --run-model 과 빈칸 하나가 없는 자리는 그대로 둔다.
RUN_MODEL_TOKEN = '--run-model "$FOS_RUN_MODEL"'
# 값에 남기는 글자다. 따옴표, $, 역슬래시, 괄호는 빼서 셸이 실행하지 못하게 한다. 빗금은 큰따옴표 안에서 안전하다.
_RUN_MODEL_VALUE = re.compile(r"[^A-Za-z0-9가-힣 ._:/\-]")


# 도구 없이 답해야 하는 Control Plane 의 판단 실행 session 앞머리다. 원본은 backend `RunSession` 의 `DIRECTED_WRITE_JUDGE_PREFIX` 와 `MONEY_JUDGE_PREFIX` 다.
# 안전 목록 도구는 묻지 않아 Control Plane 이 거절하지 못하고, 부른 기록은 나중에 따로 가서 답보다 늦을 수 있다. 그래서 여기서 막는다.
NO_TOOLS_SESSION_PREFIXES = ("scheduled-write-judge-", "money-judge-")
NO_TOOLS_MESSAGE = alternative("fos-ctx: 이번 판단 실행은 도구를 쓸 수 없다. 다시 부르지 않는다.",
                               "입력만 보고 최종 판단 결과를 JSON 으로 답한다")


def guard_url() -> str:
    """판정을 물을 주소다. 플러그인 정책 주소가 없거나 http(s) 가 아니면 빈 글이다."""
    policy = os.environ.get(POLICY_URL_ENV, "").strip().rstrip("/")
    if not policy:
        return ""
    parsed = urllib.parse.urlsplit(policy)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        return ""
    return urllib.parse.urljoin(policy, GUARD_PATH)


def is_safe(tool_name: str, args, remote_only) -> bool:
    """묻지 않아도 되는 호출인가. `remote_only` 는 이미지 출처가 원격 주소나 data URL 뿐인지 보는 함수다."""
    if tool_name not in SAFE_TOOLS:
        return False
    if tool_name == VISION_TOOL:
        return isinstance(args, dict) and remote_only([args.get("image_url")])
    return True


def shell_args(args):
    """인자를 한 번 직렬화한 글과, 넘쳐 앞부분만 보낼 때의 전체 바이트 수와 SHA-256 이다. 넘치지 않으면 뒤 둘은 None 이다."""
    text = json.dumps(args, sort_keys=True, separators=(",", ":"), ensure_ascii=False, default=str)
    raw = text.encode("utf-8")
    if len(raw) <= SHELL_ARGS_MAX_BYTES:
        return text, None, None
    # UTF-8 글자 중간에서 자르지 않는다
    head = raw[:SHELL_ARGS_MAX_BYTES].decode("utf-8", errors="ignore")
    return head, len(raw), hashlib.sha256(raw).hexdigest()


def tool_guard(tool_name: str, args, session_id: str, tool_call_id: str, remote_only):
    """안전 목록 밖의 도구 호출을 Control Plane 에 묻는다. 통과면 None, 아니면 글이 든 `block` 이다.

    terminal 명령에 --run-model "$FOS_RUN_MODEL" 이 있으면 그 자리만 허용 답의 모델 값으로 바꾼 modify 를 돌려준다.

    셸 계열 이름이면 인자 글을 함께 보내고 v2 로 서명한다. Control Plane 이 v2 를 받은 뒤에 배포한다.
    코드 실행(`execute_code`, 상주 kernel) 안의 호출도 session 을 넘기고 `tool_call_id` 는 비운다.
    그 호출은 `code-exec:` 번호를 만들어 묻는다(스펙 hermes-upgrade REQ6). 예외는 부르는 쪽(`hooks.event_guard`)이 잡는다.
    """
    if session_id.startswith(NO_TOOLS_SESSION_PREFIXES):
        return _block(NO_TOOLS_MESSAGE)
    outward = tool_name in OUTWARD_TOOLS and is_safe(tool_name, args, remote_only)
    if is_safe(tool_name, args, remote_only) and not outward:
        return None
    if outward and _outward_known(session_id):
        return None
    if not session_id:
        return _block(GUARD_BLOCK_MESSAGE)
    url = guard_url()
    token = _read_token()
    if not url or not token:
        return _block(GUARD_BLOCK_MESSAGE)
    if outward:
        tool_call_id = OUTWARD_CALL_PREFIX + (tool_call_id or secrets.token_hex(16))
    elif not tool_call_id:
        tool_call_id = CODE_EXEC_CALL_PREFIX + secrets.token_hex(16)
    try:
        root = root_session(session_id)
    except sqlite3.Error as exc:
        # 최상위 run 이면 맞는 값이다. 아니면 Control Plane 이 풀지 못한 session 으로 보고, 그 profile 에 사건
        # 살펴보기가 돌고 있으면 막는다.
        logger.warning("fos-ctx: state.db 에서 루트 session 을 찾지 못했다: %s", type(exc).__name__)
        root = session_id
    body = {
        "v": CTX_VERSION,
        "root_session_id": root,
        "session_id": session_id,
        "tool_call_id": tool_call_id,
        "hermes_tool": tool_name,
    }
    if tool_name in SHELL_TOOLS:
        text, total_bytes, total_sha256 = shell_args(args)
        body["v"] = GUARD_V2
        body["args"] = text
        if total_bytes is not None:
            body["args_bytes"] = total_bytes
            body["args_sha256"] = total_sha256
        body["sig"] = sign_tool_guard_v2(signing_key(token), tool_name, root, session_id, tool_call_id,
                                         text, total_bytes, total_sha256)
    else:
        body["sig"] = sign_tool_guard(signing_key(token), tool_name, root, session_id, tool_call_id)
    status, answer = query_policy(url, body, token, POLICY_TIMEOUT)
    if status != 200 or not isinstance(answer, dict):
        logger.warning("fos-ctx: 도구 판정 질의가 쓸 수 있는 답을 주지 않았다: HTTP %d", status)
        return _block(GUARD_BLOCK_MESSAGE)
    decision = answer.get("decision")
    if decision == "allow":
        if outward:
            _remember_outward(session_id)
        return run_model_command(tool_name, args, answer)
    message = answer.get("message")
    if decision == "block" and isinstance(message, str) and message.strip():
        return _block(message)
    return _block(GUARD_BLOCK_MESSAGE)


def run_model_command(tool_name: str, args, answer: dict):
    """terminal 명령의 --run-model "$FOS_RUN_MODEL" 만 서버가 준 값으로 바꾼다.

    줄을 더하지 않고 환경 변수로 남기지 않는다. 다른 꼴은 그대로 둔다.
    heredoc 이나 문자열 안에 이 인자 전체를 그대로 적으면 그것도 바뀐다.
    작업 기록은 Control Plane 이 이 자리를 바꾸기 전에 남긴다.
    """
    if tool_name != "terminal" or not isinstance(args, dict):
        return None
    command = args.get("command")
    if not isinstance(command, str) or RUN_MODEL_TOKEN not in command:
        return None
    replaced = "--run-model " + _run_model_value(answer)
    return {"action": "modify", "args": {"command": command.replace(RUN_MODEL_TOKEN, replaced)}}


def _run_model_value(answer: dict) -> str:
    """단계:이름 을 큰따옴표로 감싼다. 단계가 없으면 빈 큰따옴표다.

    영문, 숫자, 한글, 빈칸, 점, 콜론, 밑줄, 빼기, 빗금만 남긴다.
    """
    tier = answer.get("modelTier") if isinstance(answer, dict) else None
    if not isinstance(tier, str) or not tier.strip():
        return '""'
    label = answer.get("modelLabel")
    name = label if isinstance(label, str) else ""
    cleaned = _RUN_MODEL_VALUE.sub("", tier.strip() + ":" + name)
    return '"' + cleaned + '"'


def _outward_known(session_id: str) -> bool:
    """이 session 에서 바깥 도구를 허용받은 적이 있는가."""
    with _outward_lock:
        return bool(session_id) and session_id in _outward_allowed


def _remember_outward(session_id: str) -> None:
    """바깥 도구의 허용 답을 그 session 동안 기억한다. 막은 답과 묻지 못한 경우는 기억하지 않는다."""
    with _outward_lock:
        if len(_outward_allowed) >= OUTWARD_SESSIONS_MAX:
            _outward_allowed.clear()
        _outward_allowed.add(session_id)
