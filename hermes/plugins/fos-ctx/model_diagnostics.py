"""모델 요청 실패를 그 턴의 실제 종료와 구분해 한 줄로 남긴다. 실행 상태와 재시도는 바꾸지 않는다."""

from __future__ import annotations

from collections import OrderedDict
from dataclasses import dataclass
import hashlib
import threading

from .context import is_background_review, logger
from .stdout_log import ensure_stdout_log_policy


MAX_TURNS = 1024


@dataclass
class Attempts:
    count: int = 0
    status: int | None = None
    reason: str | None = None
    retry_count: int | None = None
    max_retries: int | None = None
    retryable: bool | None = None


_attempts: OrderedDict[str, Attempts] = OrderedDict()
_lock = threading.Lock()


def _turn_key(turn_id, platform):
    if platform == "api_server" and type(turn_id) is str and 0 < len(turn_id) <= 256:
        try:
            if is_background_review():
                return None
            return hashlib.sha256(turn_id.encode("utf-8")).hexdigest()
        except (ImportError, UnicodeError):
            return None
    return None


def _number(value, minimum=0, maximum=100000):
    return value if type(value) is int and minimum <= value <= maximum else None


def _flag(value):
    return value if type(value) is bool else None


def _reason(value):
    """Hermes 의 닫힌 분류만 쓴다. 정해진 값이 아니면 원문은 쓰지 않는다."""
    if type(value) is not str:
        return None
    try:
        from agent.error_classifier import FailoverReason

        return FailoverReason(value).value
    except (ImportError, ValueError):
        return None


def api_request_error(turn_id="", platform="", status_code=None, reason=None, retry_count=None,
                      max_retries=None, retryable=None, **_):
    """정규화하기 전 분류된 오류를 센다. 오류 본문과 HTTP 요청의 내용은 읽지 않는다."""
    key = _turn_key(turn_id, platform)
    if key is None:
        return
    safe_reason = _reason(reason)
    with _lock:
        attempts = _attempts.setdefault(key, Attempts())
        attempts.count += 1
        attempts.status = _number(status_code, 100, 599)
        attempts.reason = safe_reason
        attempts.retry_count = _number(retry_count)
        attempts.max_retries = _number(max_retries)
        attempts.retryable = _flag(retryable)
        _attempts.move_to_end(key)
        if len(_attempts) > MAX_TURNS:
            _attempts.popitem(last=False)


def turn_end(turn_id="", platform="", completed=None, failed=None, interrupted=None,
             failure_class=None, failure_attempts=None, **_):
    """종료 훅의 실제 상태로만 구분하고, 오류를 겪지 않은 정상 턴은 로그를 더하지 않는다."""
    key = _turn_key(turn_id, platform)
    if key is None:
        return
    with _lock:
        attempts = _attempts.pop(key, None)
    reason = _reason(failure_class)
    if attempts is None and reason is None:
        return
    attempts = attempts or Attempts()
    outcome = ("interrupted" if interrupted is True else
               "failed" if failed is True and completed is False else
               "completed" if completed is True and failed is False else "unknown")
    # 종료 분류와 횟수는 Hermes 가 실패로 닫은 경우에만 의미가 있다.
    terminal_reason = reason if outcome == "failed" else None
    terminal_attempts = _number(failure_attempts) if terminal_reason is not None else None
    # 도구를 한 번도 부르지 않은 실패 턴에서도 늦게 생긴 표준 출력 handler 에 기존 정책을 붙인다.
    ensure_stdout_log_policy()
    logger.info("fos-ctx: model_turn_diagnostic outcome=%s turn_key=%s observed_api_errors=%s "
                "last_status=%s last_reason=%s last_retry_count=%s max_retries=%s last_retryable=%s "
                "terminal_failure_class=%s terminal_failure_attempts=%s",
                outcome, key, attempts.count, attempts.status, attempts.reason, attempts.retry_count,
                attempts.max_retries, attempts.retryable, terminal_reason, terminal_attempts)
