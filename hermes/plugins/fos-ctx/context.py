from __future__ import annotations

import hashlib
import hmac
import logging
import sqlite3
import threading
from collections import OrderedDict


logger = logging.getLogger(__package__)
# `hermes mcp add` 가 서버 이름에서 만드는 .env 키다. 운영 저장소의 등록 스크립트가 여기에 토큰을 쓴다.
KEY_NAME = "MCP_FOS_ASSISTANT_API_KEY"
CTX_VERSION = 1
# parent_session_id 사슬을 따라가는 한도다. 하위 에이전트와 압축 교체가 겹쳐도 이만큼 깊지 않다.
MAX_DEPTH = 16
REGISTER_VERSION = "v1-subagent"
# 하위 에이전트 끝 소식의 서명 첫 줄이다. 등록 서명을 끝 소식에 쓰지 못하게 첫 줄만 다르다.
STOP_VERSION = "v1-subagent-stop"
POLICY_VERSION = "v1-connector-policy"
GUARD_VERSION = "v1-tool-guard"
# 셸 계열 호출이 인자를 함께 보내는 도구 판정 서명의 첫 줄이다(fos-assistant 설계 open-agent-tools 「셸 명령 원문의 전달」).
GUARD_V2_VERSION = "v2-tool-guard"


def is_background_review() -> bool:
    """사용자가 시킨 대화가 아니라 같은 session 에서 혼자 도는 되돌아보기인지 확인한다."""
    from agent.turn_facade import detached_fork_origin

    return detached_fork_origin() == "background_review"


def signing_key(token: str) -> str:
    """MCP 토큰에서 서명 key 를 만든다. 서버가 저장한 토큰 해시와 같은 문자열이다."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def sign(key: str, tool: str, root_session_id: str, session_id: str, tool_call_id: str) -> str:
    """계약의 서명을 소문자 16진수로 돌려준다. key 는 16진수를 풀지 않고 문자열 그대로 쓴다."""
    message = "\n".join(["v1", tool, root_session_id, session_id, tool_call_id])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def sign_subagent(key: str, parent_root_session_id: str, parent_session_id: str,
                  child_session_id: str) -> str:
    """자식 session 등록의 서명을 소문자 16진수로 돌려준다. key 는 `sign` 과 같다."""
    message = "\n".join([REGISTER_VERSION, parent_root_session_id, parent_session_id, child_session_id])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def sign_subagent_stop(key: str, parent_root_session_id: str, parent_session_id: str,
                       child_session_id: str) -> str:
    """하위 에이전트 끝 소식의 서명을 소문자 16진수로 돌려준다. 첫 줄 말고는 등록 서명과 같다."""
    message = "\n".join([STOP_VERSION, parent_root_session_id, parent_session_id, child_session_id])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def sign_policy(key: str, hermes_tool: str, root_session_id: str, session_id: str, tool_call_id: str,
                args_json: str) -> str:
    """플러그인 정책 질의의 서명을 소문자 16진수로 돌려준다. key 는 `sign` 과 같다.

    인자는 글 그대로가 아니라 그 글의 SHA-256 을 넣는다. 받는 쪽도 받은 글을 그대로 해시한다.
    """
    digest = hashlib.sha256(args_json.encode("utf-8")).hexdigest()
    message = "\n".join([POLICY_VERSION, hermes_tool, root_session_id, session_id, tool_call_id, digest])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def sign_tool_guard(key: str, hermes_tool: str, root_session_id: str, session_id: str, tool_call_id: str) -> str:
    """도구 판정 질의의 서명을 소문자 16진수로 돌려준다. key 는 `sign` 과 같다."""
    message = "\n".join([GUARD_VERSION, hermes_tool, root_session_id, session_id, tool_call_id])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def sign_tool_guard_v2(key: str, hermes_tool: str, root_session_id: str, session_id: str, tool_call_id: str,
                       args_text: str, total_bytes, total_sha256) -> str:
    """인자를 함께 보내는 도구 판정 질의의 서명이다. 인자는 보낸 글 그대로의 SHA-256 을 넣는다.

    앞부분만 보냈으면 전체 바이트 수와 전체 SHA-256 을 더하고, 아니면 두 줄은 빈 글이다.
    """
    digest = hashlib.sha256(args_text.encode("utf-8")).hexdigest()
    message = "\n".join([GUARD_V2_VERSION, hermes_tool, root_session_id, session_id, tool_call_id, digest,
                         "" if total_bytes is None else str(total_bytes), total_sha256 or ""])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def _state_db_path():
    from hermes_constants import get_hermes_home

    return get_hermes_home() / "state.db"


def root_session(session_id: str, db_path=None) -> str:
    """state.db 의 parent_session_id 를 따라 처음 session 을 찾는다.

    delegate_task 하위 에이전트(source=subagent)와 압축으로 바뀐 session 을 모두 지난다.
    읽기 전용으로 열고, 사슬이 돌거나 한도를 넘으면 거기서 멈춘다.
    """
    path = db_path if db_path is not None else _state_db_path()
    con = sqlite3.connect(f"file:{path}?mode=ro", uri=True, timeout=1.0)
    try:
        current = session_id
        seen = {current}
        for _ in range(MAX_DEPTH):
            row = con.execute(
                "SELECT parent_session_id FROM sessions WHERE id = ?", (current,)
            ).fetchone()
            if not row or not row[0] or row[0] in seen:
                break
            current = row[0]
            seen.add(current)
        return current
    finally:
        con.close()


def _read_token():
    from agent.secret_scope import get_secret

    return get_secret(KEY_NAME)


def top_level_session(session_id: str) -> bool | None:
    """압축 사슬과 subagent 사슬을 나눈다. 읽지 못한 사슬은 최상위로 증명하지 않는다."""
    con = sqlite3.connect(f"file:{_state_db_path()}?mode=ro", uri=True, timeout=1.0)
    try:
        seen = set()
        current = session_id
        for _ in range(MAX_DEPTH):
            if current in seen:
                return None
            seen.add(current)
            row = con.execute("SELECT parent_session_id, source FROM sessions WHERE id = ?", (current,)).fetchone()
            if not row or not row[1]:
                return None
            if row[1] == "subagent":
                return False
            if not row[0]:
                return True
            current = row[0]
        return None
    finally:
        con.close()


# session 마다, 모델이 앞에서 받은 글을 잃었을 수 있는 일을 센 횟수다. gateway 를 다시 시작하면 0 부터 세지만, 그때는 돌던 실행도 끝나 서버가 옛 횟수와 비교하지 않는다.
MAX_LOSS_SESSIONS = 10_000
# 결과에 온전한 안내문을 담는 도구다. 서버는 이 결과를 돌려줄 때 모델이 안내를 받았다고 적는다.
PAGE_READ_TOOL = "mcp__fos_assistant__browser_page_read"
_context_losses: OrderedDict[str, int] = OrderedDict()
_context_losses_lock = threading.Lock()


def _count_loss(session_id):
    if not session_id:
        return
    with _context_losses_lock:
        _context_losses[session_id] = _context_losses.pop(session_id, 0) + 1
        while len(_context_losses) > MAX_LOSS_SESSIONS:
            _context_losses.popitem(last=False)


def post_compaction(session_id="", **_):
    """모델이 볼 대화가 바뀌었다. 요약뿐 아니라 옛 도구 결과를 비운 것도 온다. 대화 내용은 받지 않는다."""
    _count_loss(session_id)


def count_undelivered_read(tool_name, args, session_id, status):
    """화면 읽기가 실패, 시간 초과, 취소로 끝났다. 서버는 결과를 돌려줬어도 모델은 안내문을 받지 못했을 수 있다.

    연결이 쉬던 MCP 도구는 이름이 중계 도구 `tool_call` 로 오고 실제 이름은 인자에 있다. 인자의 꼴이 여럿이라 풀지 않고
    글에 이름이 있는지만 본다. 잘못 세어도 안내문을 한 번 더 보낼 뿐이다.
    """
    read = tool_name == PAGE_READ_TOOL or (tool_name == "tool_call" and PAGE_READ_TOOL in str(args))
    if read and status != "ok":
        _count_loss(session_id)


def context_losses(session_id: str) -> int:
    with _context_losses_lock:
        return _context_losses.get(session_id, 0)


def build_context(tool: str, session_id: str, tool_call_id: str):
    """서명한 `_fos_ctx` 를 만든다. 재료가 하나라도 없으면 None 이다."""
    if not session_id or not tool_call_id:
        return None
    token = _read_token()
    if not token:
        return None
    try:
        root = root_session(session_id)
    except sqlite3.Error as exc:
        # 루트를 못 찾으면 이 session 을 루트로 쓴다. 최상위 run 이면 맞는 값이고,
        # 하위 에이전트라면 서버가 소유 판정에서 거절한다.
        logger.warning("fos-ctx: state.db 에서 루트 session 을 찾지 못했다: %s", type(exc).__name__)
        root = session_id
    return {
        "v": CTX_VERSION,
        "session_id": session_id,
        "root_session_id": root,
        "tool_call_id": tool_call_id,
        # 서명에 들지 않는다. 서버는 안내문을 줄일지에만 쓴다.
        "context_losses": context_losses(session_id),
        "sig": sign(signing_key(token), tool, root, session_id, tool_call_id),
    }
