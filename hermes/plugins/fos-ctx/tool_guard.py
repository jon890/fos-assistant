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
# 실행의 모델 값을 셸에 넣는 변수다. terminal 명령이 이 이름을 읽으면 허용 답의 모델을 앞에 넣는다.
RUN_MODEL = "FOS_RUN_MODEL"
# 따옴표와 주석을 지운 뒤에 보는 대입이다. 이름이나 $ 가 바로 앞에 없으면 대입으로 본다.
_RUN_MODEL_ASSIGN = re.compile(r"(?<![\w$])" + RUN_MODEL + r"\s*\+?=")
# 이 이름에 문자열을 실행시키는 명령이다. printf 처럼 글만 출력하는 명령은 여기 없다.
_RUN_MODEL_SHELLS = {"ash", "bash", "dash", "ksh", "sh", "zsh"}
_RUN_MODEL_PREFIXES = {"command", "env", "nice", "nohup", "sudo", "time"}
_OTHER_ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*\+?=")
_ASSIGN_DEPTH = 5
RUN_MODEL_ASSIGN_MESSAGE = alternative("FOS_RUN_MODEL 에 값을 넣는 명령은 실행하지 않는다.",
                                       "그 변수를 읽기만 하고 값을 넣지 않는다")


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

    terminal 명령이 FOS_RUN_MODEL 을 읽으면 허용 답의 모델을 앞에 넣은 modify 를 돌려준다.

    셸 계열 이름이면 인자 글을 함께 보내고 v2 로 서명한다. Control Plane 이 v2 를 받은 뒤에 배포한다.
    코드 실행(`execute_code`, 상주 kernel) 안의 호출도 session 을 넘기고 `tool_call_id` 는 비운다.
    그 호출은 `code-exec:` 번호를 만들어 묻는다(스펙 hermes-upgrade REQ6). 예외는 부르는 쪽(`hooks.event_guard`)이 잡는다.
    """
    if session_id.startswith(NO_TOOLS_SESSION_PREFIXES):
        return _block(NO_TOOLS_MESSAGE)
    # 대입은 서버에 묻기 전에 막는다. 허용 답이 작업 줄을 남긴 뒤에 막으면 실행하지 않은 명령이 기록에 남는다.
    if _terminal_assigns_run_model(tool_name, args):
        return _block(RUN_MODEL_ASSIGN_MESSAGE)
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
    """terminal 명령이 실행 모델 변수를 읽으면 그 값을 앞에 넣는다. 값을 넣는 명령은 막는다.

    단계가 없으면 빈 값을 넣는다. 작업 기록은 Control Plane 이 이 줄을 붙이기 전에 남긴다.
    """
    if tool_name != "terminal" or not isinstance(args, dict):
        return None
    command = args.get("command")
    if not isinstance(command, str) or RUN_MODEL not in command:
        return None
    if assigns_run_model(command):
        return _block(RUN_MODEL_ASSIGN_MESSAGE)
    tier = answer.get("modelTier")
    label = answer.get("modelLabel")
    if not isinstance(tier, str) or not tier.strip():
        value = ""
    else:
        name = label if isinstance(label, str) else ""
        value = tier.strip() + ":" + name
    exported = "export " + RUN_MODEL + "=" + _shell_quote(value) + "\n" + command
    return {"action": "modify", "args": {"command": exported}}


def _shell_quote(value: str) -> str:
    """셸 작은따옴표로 감싼다. 값 안의 작은따옴표는 닫았다가 다시 연다."""
    return "'" + value.replace("'", "'\"'\"'") + "'"


def _terminal_assigns_run_model(tool_name: str, args) -> bool:
    """terminal 명령이 실행 모델 변수에 값을 넣는가. 다른 도구나 명령이 아니면 아니다."""
    if tool_name != "terminal" or not isinstance(args, dict):
        return False
    command = args.get("command")
    return isinstance(command, str) and assigns_run_model(command)


def assigns_run_model(command: str, depth: int = 0) -> bool:
    """따옴표와 주석 밖에 대입이 있거나, 셸이 실행할 문자열 안에 대입이 있는가.

    printf 가 출력하는 예시 문자열은 대입이 아니다. 너무 깊게 겹치면 막는다.
    """
    if depth > _ASSIGN_DEPTH:
        return True
    if _RUN_MODEL_ASSIGN.search(_visible_shell(command)):
        return True
    return any(assigns_run_model(script, depth + 1) for script in _executed_scripts(command))


def _visible_shell(command: str) -> str:
    """따옴표 안과 주석을 공백으로 바꾼 명령이다. 그 바깥의 대입만 남는다."""
    chars = list(command)
    i = 0
    n = len(chars)
    while i < n:
        c = chars[i]
        if c == "\\":
            i += 2
            continue
        if c == "'":
            chars[i] = " "
            i += 1
            while i < n and chars[i] != "'":
                chars[i] = " "
                i += 1
            if i < n:
                chars[i] = " "
                i += 1
            continue
        if c == '"':
            chars[i] = " "
            i += 1
            while i < n and chars[i] != '"':
                if chars[i] == "\\" and i + 1 < n:
                    chars[i] = " "
                    chars[i + 1] = " "
                    i += 2
                    continue
                chars[i] = " "
                i += 1
            if i < n:
                chars[i] = " "
                i += 1
            continue
        if c == "#" and _comment_start(chars, i):
            while i < n and chars[i] != "\n":
                chars[i] = " "
                i += 1
            continue
        i += 1
    return "".join(chars)


def _comment_start(chars: list, index: int) -> bool:
    """# 가 단어의 시작이면 주석이다."""
    return index == 0 or chars[index - 1] in " \t\r\n;&|()"


def _executed_scripts(command: str):
    """bash -c 나 eval 이 실행하는 문자열이다. 그 안은 다시 명령으로 본다."""
    words = list(_shell_words(command))
    i = 0
    while i < len(words):
        kind, text, bare = words[i]
        if kind == "op":
            i += 1
            continue
        if bare and (text in _RUN_MODEL_PREFIXES or (_OTHER_ASSIGN.match(text) and not text.startswith(RUN_MODEL))):
            i += 1
            continue
        if bare and _command_name(text) in _RUN_MODEL_SHELLS:
            yield from _c_script(words, i + 1)
        elif bare and _command_name(text) == "eval" and i + 1 < len(words) and words[i + 1][0] == "word":
            yield words[i + 1][1]
        i += 1
        while i < len(words) and words[i][0] != "op":
            i += 1


def _c_script(words: list, start: int):
    """-c 다음에 오는 스크립트 하나다. 옵션이 더 있으면 그 뒤를 본다."""
    j = start
    while j < len(words) and words[j][0] != "op":
        flag = words[j][1]
        if words[j][2] and _short_c(flag) and j + 1 < len(words) and words[j + 1][0] == "word":
            yield words[j + 1][1]
            return
        j += 1


def _short_c(flag: str) -> bool:
    """bash 의 -c 나 -lc 처럼 명령을 받는 짧은 옵션인가."""
    return len(flag) > 1 and flag.startswith("-") and not flag.startswith("--") and "c" in flag[1:]


def _command_name(word: str) -> str:
    """경로를 뺀 명령 이름이다."""
    return word.rsplit("/", 1)[-1]


def _shell_words(command: str):
    """셸 단어와 구분자다. 단어는 (종류, 내용, 따옴표가 없었는가) 이다."""
    i = 0
    n = len(command)
    buf = []
    bare_len = 0
    in_single = False
    in_double = False

    def flush():
        nonlocal buf, bare_len
        if not buf:
            return None
        text = "".join(buf)
        item = ("word", text, bare_len == len(text) and bare_len > 0)
        buf = []
        bare_len = 0
        return item

    while i < n:
        c = command[i]
        if in_single:
            if c == "'":
                in_single = False
            else:
                buf.append(c)
            i += 1
            continue
        if in_double:
            if c == "\\" and i + 1 < n:
                buf.append(command[i + 1])
                i += 2
                continue
            if c == '"':
                in_double = False
            else:
                buf.append(c)
            i += 1
            continue
        if c == "\\":
            if i + 1 < n:
                buf.append(command[i + 1])
                bare_len += 1
            else:
                buf.append(c)
                bare_len += 1
            i += 2 if i + 1 < n else 1
            continue
        if c == "'":
            in_single = True
            i += 1
            continue
        if c == '"':
            in_double = True
            i += 1
            continue
        if c in " \t\r":
            item = flush()
            if item:
                yield item
            i += 1
            continue
        if c == "\n":
            item = flush()
            if item:
                yield item
            yield ("op", "\n", True)
            i += 1
            continue
        if c == "&" and i + 1 < n and command[i + 1] == "&":
            item = flush()
            if item:
                yield item
            yield ("op", "&&", True)
            i += 2
            continue
        if c == "|" and i + 1 < n and command[i + 1] == "|":
            item = flush()
            if item:
                yield item
            yield ("op", "||", True)
            i += 2
            continue
        if c in ";&|()":
            item = flush()
            if item:
                yield item
            yield ("op", c, True)
            i += 1
            continue
        if c == "#" and not buf:
            while i < n and command[i] != "\n":
                i += 1
            continue
        buf.append(c)
        bare_len += 1
        i += 1
    item = flush()
    if item:
        yield item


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
