"""평가로 시작한 Hermes 턴의 성공한 공급자 응답과 종료 수를 보낸다."""

from __future__ import annotations

import hashlib
import hmac
import sqlite3
import threading
import time
import urllib.parse
from dataclasses import dataclass, field

from .context import _read_token, logger, root_session, signing_key
from .run_trace import trace_url
from .subagent import _deliver


PREFIX = "fos-quality-"
VERSION = "v1-quality-model-calls"
PATH = "/internal/hermes/quality-model-calls"
TURN_TTL = 24 * 60 * 60


@dataclass
class Turn:
    root: str
    session: str
    observed_at: int
    calls: dict[str, int] = field(default_factory=dict)


_turns: dict[str, Turn] = {}
_lock = threading.Lock()


def _scope(session_id: str):
    from agent.delegation_context import is_delegated_child_context
    from gateway.session_context import get_session_env

    submitted_session = get_session_env("HERMES_SESSION_CHAT_ID")
    if get_session_env("HERMES_SESSION_PLATFORM") != "api_server" or not submitted_session:
        return None
    # 새 Control Plane session은 접두만 보면 된다. 압축으로 바뀐 session만 사슬을 읽는다.
    root = submitted_session if submitted_session.startswith("fos-") else root_session(submitted_session)
    if not root.startswith(PREFIX):
        return None
    if is_delegated_child_context():
        return root, get_session_env("HERMES_SESSION_ID") or session_id
    return root, root


def _send(turn_id, turn, sequence, expected):
    base = trace_url()
    token = _read_token() if base else None
    if not token:
        return
    turn_key = hashlib.sha256(turn_id.encode()).hexdigest()
    fields = [turn.root, turn.session, turn_key, str(turn.observed_at), str(sequence),
              "" if expected is None else str(expected)]
    message = "\n".join([VERSION, *fields])
    signature = hmac.new(signing_key(token).encode(), message.encode(), hashlib.sha256).hexdigest()
    body = {
        "root_session_id": turn.root,
        "session_id": turn.session,
        "turn_id": turn_key,
        "observed_at": turn.observed_at,
        "sequence": sequence,
        "expected": expected,
        "sig": signature,
    }
    attempt, reason = _deliver(urllib.parse.urljoin(base, PATH), body, token)
    if attempt is None:
        logger.warning("fos-ctx: 모델 호출 집계 기록을 보내지 못했다: %s", reason)


def _turn(turn_id, session_id):
    if not turn_id or not session_id:
        return None
    with _lock:
        existing = _turns.get(turn_id)
        if existing is not None:
            return existing
    try:
        scope = _scope(session_id)
    except sqlite3.Error:
        return None
    if scope is None:
        return None
    now = int(time.time() * 1000)
    with _lock:
        for stale in [key for key, value in _turns.items() if now - value.observed_at > TURN_TTL * 1000]:
            del _turns[stale]
        return _turns.setdefault(turn_id, Turn(*scope, now))


def post_api_request(session_id="", turn_id="", api_request_id="", **_):
    """같은 요청을 다시 처리하거나 전송해도 최초 순번을 쓴다."""
    if not api_request_id:
        return
    try:
        turn = _turn(turn_id, session_id)
        if turn is not None:
            with _lock:
                sequence = turn.calls.setdefault(api_request_id, len(turn.calls) + 1)
            _send(turn_id, turn, sequence, None)
    except Exception as exc:  # hook 실패 때문에 Hermes 턴을 끊지 않는다.
        logger.warning("fos-ctx: 모델 호출 완료를 처리하지 못했다: %s", type(exc).__name__)


def on_session_end(session_id="", turn_id="", **_):
    """품질 실행의 턴이 끝나면 받은 응답 수를 보낸다. 순번 0은 종료다."""
    try:
        turn = _turn(turn_id, session_id)
        if turn is not None:
            with _lock:
                _turns.pop(turn_id, None)
                expected = len(turn.calls)
            _send(turn_id, turn, 0, expected)
    except Exception as exc:  # 오류 값과 모델 문장은 남기지 않는다.
        logger.warning("fos-ctx: 모델 호출 종료를 처리하지 못했다: %s", type(exc).__name__)
