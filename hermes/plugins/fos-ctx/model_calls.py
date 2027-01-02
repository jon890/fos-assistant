"""Hermes 턴의 성공한 공급자 응답과 종료 수를 Control Plane 에 보낸다.

같은 `post_api_request`, `on_session_end` hook 에서 두 가지를 나눠 보낸다.

- 평가 집계: 평가로 시작한 턴만 호출 순번과 종료 수를 동기로 보낸다(README 「평가의 모델 호출을 보낸다」).
- 모델 왕복: Control Plane 이 시작한 모든 턴의 왕복마다 끝난 시각, 걸린 시간, 토큰(추론, 캐시 읽기와 쓰기 포함), 도구 설명 읽기 수와 턴 종료 표식을
  `run_trace` 의 대기열로 보낸다(README 「모델 왕복을 보낸다」). hook 안에서 전송을 기다리지 않는다.

두 보고의 호출 순번은 같은 표에서 매긴다. 같은 요청 번호가 다시 와도 처음 순번을 쓴다.
Hermes 가 답을 끝낸 뒤 혼자 도는 되돌아보기의 턴은 어느 쪽으로도 보내지 않는다.
"""

from __future__ import annotations

import hashlib
import hmac
import numbers
import sqlite3
import threading
import time
import urllib.parse
from dataclasses import dataclass, field

from . import model_diagnostics, run_trace
from .context import _read_token, logger, root_session, signing_key
from .subagent import _deliver


PREFIX = "fos-quality-"
VERSION = "v1-quality-model-calls"
PATH = "/internal/hermes/quality-model-calls"
TURN_TTL = 24 * 60 * 60

# Control Plane 이 만든 session 의 접두다. 이 접두가 아닌 루트(대시보드에서 연 대화 등)는 왕복을 보내지 않는다.
CONTROL_PLANE_PREFIX = "fos-"
TRACE_VERSION = "v1-model-trace"
TRACE_PATH = "/internal/hermes/model-trace"
CALL_KIND = "model_call"
END_KIND = "model_turn_end"
# Hermes 가 되돌아보기 턴에 붙이는 포크 이름이다. 사용자의 session 을 그대로 써서 session 으로는 구분할 수 없다.
REVIEW_ORIGIN = "background_review"

# 캐시 읽기 0 을 "캐시를 읽지 않았다" 로 믿는 공급자와 API 모드의 조합이다(응답 시간 추이 설계 「PR2에서 모델 왕복을 보낸다」).
# Hermes 는 미보고도 0 으로 정규화하므로, 공급자가 캐시 읽기 칸에 0 도 적는다고 확인한 조합만 둔다.
# 중계 공급자는 같은 API 모드여도 상속하지 않는다. 조합을 늘리려면 그 공급자의 미적중, 적중 응답을 본뜬 테스트를 함께 더한다.
ZERO_CACHE_READ_ROUTES = frozenset({
    # Anthropic Messages 는 `cache_read_input_tokens` 에 0 도 적는다.
    ("anthropic", "anthropic_messages"),
    # OpenAI Responses 는 `input_tokens_details.cached_tokens` 에 미적중을 0 으로 적는다.
    ("openai-codex", "codex_responses"),
})

# 캐시 쓰기 0 을 믿는 조합이다. Anthropic Messages 는 `cache_creation_input_tokens` 에 0 도 적는다.
ZERO_CACHE_WRITE_ROUTES = frozenset({("anthropic", "anthropic_messages")})

# 추론 0 을 믿는 조합이다. OpenAI Responses 는 `output_tokens_details.reasoning_tokens` 에 0 도 적는다.
ZERO_REASONING_ROUTES = frozenset({("openai-codex", "codex_responses")})

# 미룬 도구의 설명을 읽는 Hermes 내장 도구다. backend `ExecutionEvent.DESCRIBE_TOOL` 과 같다.
DESCRIBE_TOOL = "tool_describe"


@dataclass
class Turn:
    root: str
    session: str
    observed_at: int
    calls: dict[str, int] = field(default_factory=dict)

    @property
    def quality(self) -> bool:
        return self.root.startswith(PREFIX)


_turns: dict[str, Turn] = {}
_lock = threading.Lock()


def _session_scope(session_id: str):
    """Control Plane 이 API 로 시작한 턴이면 (루트 session, 실제 session) 이다. 최상위 턴의 실제 session 은 루트다.

    되돌아보기 턴은 사용자가 시킨 답이 아니므로 None 이다. 보내면 방금 끝난 실행의 금액에 더해진다.
    """
    from agent.delegation_context import is_delegated_child_context
    from agent.turn_facade import detached_fork_origin
    from gateway.session_context import get_session_env

    if detached_fork_origin() == REVIEW_ORIGIN:
        return None
    submitted_session = get_session_env("HERMES_SESSION_CHAT_ID")
    if get_session_env("HERMES_SESSION_PLATFORM") != "api_server" or not submitted_session:
        return None
    # 새 Control Plane session은 접두만 보면 된다. 압축으로 바뀐 session만 사슬을 읽는다.
    root = submitted_session if submitted_session.startswith(CONTROL_PLANE_PREFIX) else root_session(submitted_session)
    if not root.startswith(CONTROL_PLANE_PREFIX):
        return None
    if is_delegated_child_context():
        return root, get_session_env("HERMES_SESSION_ID") or session_id
    return root, root


def _scope(session_id: str):
    """평가로 시작한 턴의 범위다. 평가가 아니면 None 이다."""
    scope = _session_scope(session_id)
    if scope is None or not scope[0].startswith(PREFIX):
        return None
    return scope


def _send(turn_id, turn, sequence, expected):
    base = run_trace.trace_url()
    token = _read_token() if base else None
    if not token:
        return
    turn_key = _key(turn_id)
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
        scope = _session_scope(session_id)
    except sqlite3.Error:
        return None
    if scope is None:
        return None
    now = int(time.time() * 1000)
    with _lock:
        for stale in [key for key, value in _turns.items() if now - value.observed_at > TURN_TTL * 1000]:
            del _turns[stale]
        return _turns.setdefault(turn_id, Turn(*scope, now))


def post_api_request(session_id="", turn_id="", api_request_id="", started_at=None, api_duration=None,
                     usage=None, provider=None, api_mode=None, assistant_message=None, **_):
    """같은 요청을 다시 처리하거나 전송해도 최초 순번을 쓴다. 왕복은 처음 본 요청만 보낸다."""
    if not api_request_id:
        return
    try:
        turn = _turn(turn_id, session_id)
        if turn is None:
            return
        with _lock:
            first = api_request_id not in turn.calls
            sequence = turn.calls.setdefault(api_request_id, len(turn.calls) + 1)
        if turn.quality:
            _send(turn_id, turn, sequence, None)
        if first:
            _enqueue(call_record(turn, turn_id, api_request_id, sequence, started_at, api_duration,
                                 usage, provider, api_mode, assistant_message))
    except Exception as exc:  # hook 실패 때문에 Hermes 턴을 끊지 않는다.
        logger.warning("fos-ctx: 모델 호출 완료를 처리하지 못했다: %s", type(exc).__name__)


def on_session_end(session_id="", turn_id="", **data):
    """턴이 끝나면 받은 응답 수를 보낸다. 평가 집계의 순번 0 은 종료다."""
    try:
        model_diagnostics.turn_end(turn_id=turn_id, **data)
    except Exception as exc:
        logger.warning("fos-ctx: 모델 종료 진단을 남기지 못했다: %s", type(exc).__name__)
    try:
        turn = _turn(turn_id, session_id)
        if turn is not None:
            with _lock:
                _turns.pop(turn_id, None)
                expected = len(turn.calls)
            if turn.quality:
                _send(turn_id, turn, 0, expected)
            _enqueue(end_record(turn, turn_id, expected))
    except Exception as exc:  # 오류 값과 모델 문장은 남기지 않는다.
        logger.warning("fos-ctx: 모델 호출 종료를 처리하지 못했다: %s", type(exc).__name__)


def call_record(turn, turn_id, api_request_id, sequence, started_at, api_duration, usage, provider, api_mode,
                assistant_message):
    """왕복 하나의 보낼 칸이다. 서명은 `sign_record` 가 붙인다. 시각과 길이는 밀리초다."""
    started = _millis(started_at)
    duration = _millis(api_duration)
    usage = usage if isinstance(usage, dict) else None
    return {
        "kind": CALL_KIND,
        "root_session_id": turn.root,
        "session_id": turn.session,
        "turn_id": _key(turn_id),
        "request_id": _key(api_request_id),
        "sequence": sequence,
        "started_at": started,
        "ended_at": started + duration if started is not None and duration is not None else None,
        "duration_ms": duration,
        # Hermes 의 `prompt_tokens` 는 캐시 버킷까지 더한 전체 입력이다. `input_tokens` 는 캐시를 뺀 값이라 쓰지 않는다.
        "input_tokens": _count(usage.get("prompt_tokens")) if usage else None,
        "output_tokens": _count(usage.get("output_tokens")) if usage else None,
        "cache_read_tokens": _tokens(usage, "cache_read_tokens", provider, api_mode, ZERO_CACHE_READ_ROUTES),
        "reasoning_tokens": _tokens(usage, "reasoning_tokens", provider, api_mode, ZERO_REASONING_ROUTES),
        "cache_write_tokens": _tokens(usage, "cache_write_tokens", provider, api_mode, ZERO_CACHE_WRITE_ROUTES),
        "describe_calls": describe_calls(assistant_message),
        "expected": None,
    }


def end_record(turn, turn_id, expected):
    """턴 종료 표식이다. 시작 시각은 이 턴을 처음 본 때라 실행을 찾는 데 쓴다."""
    return {
        "kind": END_KIND,
        "root_session_id": turn.root,
        "session_id": turn.session,
        "turn_id": _key(turn_id),
        "request_id": None,
        "sequence": None,
        "started_at": turn.observed_at,
        "ended_at": None,
        "duration_ms": None,
        "input_tokens": None,
        "output_tokens": None,
        "cache_read_tokens": None,
        "reasoning_tokens": None,
        "cache_write_tokens": None,
        "describe_calls": None,
        "expected": expected,
    }


def _tokens(usage, name, provider, api_mode, zero_routes):
    """사용량 요약의 토큰 칸 하나다. 양수는 그대로, 0 은 0 도 보고한다고 확인한 조합일 때만 0, 그 밖은 모름(None)이다."""
    if not isinstance(usage, dict):
        return None
    value = _count(usage.get(name))
    if value is None:
        return None
    if value > 0:
        return value
    route = (_name(provider), _name(api_mode))
    return 0 if route in zero_routes else None


def describe_calls(assistant_message):
    """이 응답이 부른 도구 설명 읽기 수다. 응답을 받지 못했으면 모름(None)이다. 도구 이름만 보고 인자와 글은 읽지 않는다."""
    if assistant_message is None:
        return None
    calls = getattr(assistant_message, "tool_calls", None) or ()
    return sum(1 for call in calls if getattr(call, "name", None) == DESCRIBE_TOOL)


def sign_record(key: str, record: dict) -> str:
    """왕복 기록의 서명을 소문자 16진수로 돌려준다. 빈 칸은 빈 글로 넣는다. backend `ModelTraceBatch` 와 같은 순서다."""
    names = ("kind", "root_session_id", "session_id", "turn_id", "request_id", "sequence", "started_at",
             "ended_at", "duration_ms", "input_tokens", "output_tokens", "cache_read_tokens", "reasoning_tokens",
             "cache_write_tokens", "describe_calls", "expected")
    values = ["" if record.get(name) is None else str(record[name]) for name in names]
    message = "\n".join([TRACE_VERSION, *values])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def _enqueue(record):
    base = run_trace.trace_url()
    token = _read_token() if base else None
    if not token:
        return
    signed = {**record, "sig": sign_record(signing_key(token), record)}
    run_trace.enqueue(urllib.parse.urljoin(base, TRACE_PATH), token, signed)


def _key(value) -> str:
    return hashlib.sha256(str(value).encode()).hexdigest()


def _millis(seconds):
    if not isinstance(seconds, numbers.Real) or isinstance(seconds, bool) or seconds < 0:
        return None
    return int(round(seconds * 1000))


def _count(value):
    if not isinstance(value, int) or isinstance(value, bool) or value < 0:
        return None
    return value


def _name(value):
    return value.strip().lower() if isinstance(value, str) else ""
