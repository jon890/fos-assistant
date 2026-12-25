"""도구 호출 하나마다 걸린 시간과 실패한 도구의 오류를 Control Plane 에 보낸다(fos-assistant docs/features/agent/run-trace/design.md).

`post_tool_call` hook 은 기록을 메모리 대기열에 넣고 바로 돌아간다. 데몬 스레드 하나가 0.5초 모아 보내고, 실패하면 버린다.
기록은 관측용이라 실행을 늦추거나 실패시키지 않는다(스펙 run-trace REQ7).

Hermes 는 profile 여럿을 한 프로세스에서 돌린다. 보내는 스레드는 profile 맥락을 물려받지 못해 토큰과 state.db 를 바로 읽지 못한다.
그래서 hook 안에서 토큰과 state.db 경로를 기록에 담고, 보내는 스레드는 토큰마다 묶어 보낸다.

결과와 미들웨어 이력은 보내지 않는다. 실패한 도구는 오류 글과 인자(JSON 글)를 보내고 Control Plane 이 가린다(스펙 run-trace REQ6).
성공한 도구의 인자는 보내지 않는다. 예외는 `tool_describe` 의 `names` 인자 하나다. 설명을 읽은 도구 이름을 `described_tool_names` 로 보낸다. 도구 이름 모양인
글만 보내므로 자유 글은 들어가지 않는다.
결과는 오류 종류를 고를 때만 본다. Hermes 는 결과에서 판정한 실패의 종류를 모두 `tool_error` 로 넘기므로,
등록 도구 결과의 맨 위 `error_type` 칸이나 Control Plane MCP 오류 글(JSON)의 `code`(없으면 `status`)가 정해 둔 모양이면
그 값을 오류 종류로 보낸다. 플러그인 도구는 이름 대응 파일의 그 서버가 선언한 오류 코드(`errors`)일 때만 읽는다.
성공한 MCP 도구는 결과가 사람에게 넘기고 멈춘 모양인지만 보고 참과 거짓을 `handed_off` 로 보낸다(`stopped_for_human`).
다른 칸은 읽지 않는다. Hermes 가 JSON-RPC 오류로 만든 정해진 글(`MCP call failed: MCPError: Invalid params`)은 도구와 상관없이
정해 둔 코드(`invalid_params`)로 바꾼다.
"""
from __future__ import annotations

import hashlib
import hmac
import json
import os
import queue
import re
import sqlite3
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

from .connector_policy import MCP_PREFIX, POLICY_URL_ENV, _connector_server, read_tool_map
from .context import _read_token, _state_db_path, count_undelivered_read, logger, root_session, signing_key
from .handoff import LOGIN_CARD_RESULT, RELOGGED_RESULT
from .hooks import EXTERNAL_DATA_NOTICE, TOOL_PREFIX as CONTROL_PLANE_TOOL_PREFIX
from .image_source import TOOL as IMAGE_TOOL, mask_copy_paths
from .tool_guard import VISION_TOOL

# 기록 경로의 마지막 조각이다. `FOS_CTX_POLICY_URL` 의 마지막 조각을 이것으로 바꿔 같은 Control Plane 에 보낸다.
TRACE_PATH = "run-trace"
TRACE_VERSION = "v1-run-trace"
TOOL_KIND = "tool"
# 대기열의 크기다. 가득 차면 새 기록을 버린다.
QUEUE_LIMIT = 1000
# 한 요청에 넣는 기록의 수다. Control Plane 도 이만큼만 읽는다.
BATCH_LIMIT = 100
# 한 요청에 넣는 오류 글과 실패한 인자의 UTF-8 바이트 합이다. 프록시의 본문 상한에 걸려 묶음을 통째로 잃지 않게 한다.
# 기록 하나가 이보다 크면 그 기록만 한 요청으로 보낸다. 그 요청이 프록시 상한에 걸리면 그 기록 하나만 잃는다.
BATCH_ERROR_BYTES = 256 * 1024
# 보내기 전에 기록을 모으는 시간(초)이다.
FLUSH_DELAY = 0.5
SEND_TIMEOUT = 3.0
# 오류 글로 보내는 길이다. Control Plane 가림 규칙의 입력 상한보다 한 글자 길다. 넘은 글은 Control Plane 이 통째로 가린다.
ERROR_MESSAGE_LIMIT = 65_537
ERROR_TYPE_LIMIT = 200
# 실패한 도구의 인자로 보내는 길이다. 오류 글과 같은 까닭으로 가림 규칙의 입력 상한보다 한 글자 길다.
ARGUMENTS_LIMIT = 65_537
# Hermes 가 결과에서 판정한 실패에 붙이는 오류 종류다(`model_tools._tool_result_observer_fields`).
GENERIC_ERROR_TYPE = "tool_error"
# 결과의 `error_type` 칸에서 받아 주는 코드 모양이다. 글이나 주소가 실리지 않도록 영문 코드만 받는다.
_RESULT_ERROR_TYPE = re.compile(r"[A-Za-z][A-Za-z0-9_.:-]{0,63}")
# 결과 앞부분만 보고 오류 종류를 찾는다. 큰 성공 결과를 매번 JSON 으로 풀지 않는다.
RESULT_SCAN_LIMIT = 65_536
# Hermes 가 MCP 서버의 JSON-RPC 오류를 도구 결과 `{"error": "<글>"}` 로 바꾼 정해진 글과 그 오류 종류다(`tools/mcp_tool_errors.py` 의
# `_mcp_call_failed_message`). 옛 Control Plane 은 인자 오류를 이 길로 돌려준다. 예외 이름은 MCP SDK 버전에 따라 `McpError` 이기도 하다.
_PROTOCOL_ERROR_TYPES = (
    (re.compile(r"MCP call failed: (?:MCPError|McpError): Invalid params"), "invalid_params"),
)
# 결과가 외부 서비스의 글인 도구 이름의 앞붙임이다. MCP 서버의 도구와 Hermes 연결 도구다. Control Plane MCP 만 예외다.
EXTERNAL_TOOL_PREFIXES = (MCP_PREFIX, "connectors__")
# 도구 설명을 읽는 Tool Search 다리 도구와 그 인자 이름이다(Hermes `tools/tool_search.py`).
TOOL_DESCRIBE_NAME = "tool_describe"
DESCRIBE_NAMES_ARG = "names"
# 한 기록에 보내는 읽은 도구 이름의 수다. Hermes 가 한 번에 받는 수(`_MAX_DESCRIBE_NAMES_PER_CALL`)와 같다.
DESCRIBED_NAMES_LIMIT = 10
# 읽은 도구 이름으로 보내는 모양이다. 모델이 넣은 인자라 등록 이름에 쓰이는 글자만 받아 자유 글이 들어가지 않게 한다.
# 길이는 Control Plane 의 도구 이름 칸(128자)과 같다.
_DESCRIBED_NAME = re.compile(r"[A-Za-z0-9_.:-]{1,128}")
# 플러그인이 사람이 할 일(연결 칸, 로그인, 보안문자)에서 멈췄을 때 결과의 `status` 다(ADR-20261111 / connector-handoff).
HUMAN_ACTION_REQUIRED = "HUMAN_ACTION_REQUIRED"
# 같은 실패를 로그에 남기는 간격(초)이다. Control Plane 이 멈춰도 로그가 기록 수만큼 쌓이지 않게 한다.
LOG_INTERVAL = 60.0

_queue: queue.Queue = queue.Queue(maxsize=QUEUE_LIMIT)
_worker_lock = threading.Lock()
_worker: threading.Thread | None = None
_worker_pid: int | None = None
_log_lock = threading.Lock()
_last_logged: dict[str, float] = {}
_suppressed: dict[str, int] = {}


def _reset_after_fork():
    """갈라진(fork) 자식 프로세스에서 대기열과 잠금을 새로 만든다.

    부모의 보내는 스레드가 대기열 잠금을 쥔 순간 갈라지면 자식의 `put_nowait` 가 도구 루프를 막을 수 있고,
    부모에 쌓인 기록을 자식이 한 번 더 보낼 수 있다. 자식은 빈 대기열로 시작하고 첫 기록에서 스레드를 띄운다.
    """
    global _queue, _worker_lock, _worker, _worker_pid, _log_lock
    _queue = queue.Queue(maxsize=QUEUE_LIMIT)
    _worker_lock = threading.Lock()
    _worker = None
    _worker_pid = None
    _log_lock = threading.Lock()


if hasattr(os, "register_at_fork"):
    os.register_at_fork(after_in_child=_reset_after_fork)


def trace_url() -> str:
    """기록을 보낼 주소다. 플러그인 정책 주소가 없거나 http(s) 가 아니면 빈 글이다."""
    policy = os.environ.get(POLICY_URL_ENV, "").strip().rstrip("/")
    if not policy:
        return ""
    parsed = urllib.parse.urlsplit(policy)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        return ""
    return urllib.parse.urljoin(policy, TRACE_PATH)


def sign_trace(key: str, kind: str, root_session_id: str, session_id: str, tool_call_id: str) -> str:
    """실행 기록의 서명을 소문자 16진수로 돌려준다. key 는 `_fos_ctx` 와 같다."""
    message = "\n".join([TRACE_VERSION, kind, root_session_id, session_id, tool_call_id])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def build_tool_record(tool_name, session_id, tool_call_id, duration_ms, status, error_type, error_message,
                      ended_at: float, args=None, result=None) -> dict:
    """hook 인자에서 보낼 칸만 뽑는다. 루트 session 과 서명은 보내는 스레드가 채운다.

    `tool_describe` 기록에만 `described_tool_names` 를 더한다. 실패한 기록에는 인자를 JSON 글로 `arguments` 에 더한다.
    성공한 기록의 인자는 읽지 않는다. 성공한 MCP 도구의 기록에는 넘기고 멈췄는지를 `handed_off` 로 더하고,
    알 수 없으면 칸을 뺀다. 결과 본문은 넣지 않는다.
    """
    status = status if isinstance(status, str) and status else "ok"
    failed = status != "ok"
    duration = duration_ms if isinstance(duration_ms, (int, float)) and not isinstance(duration_ms, bool) else None
    message = error_message if failed and isinstance(error_message, str) and error_message.strip() else None
    kind = error_type if failed and isinstance(error_type, str) and error_type.strip() else None
    image_tool = tool_name in (IMAGE_TOOL, VISION_TOOL)
    if image_tool and message:
        message = mask_copy_paths(message)
    record = {
        "kind": TOOL_KIND,
        "session_id": session_id,
        "tool_call_id": tool_call_id if isinstance(tool_call_id, str) else "",
        "tool_name": tool_name if isinstance(tool_name, str) else None,
        # Hermes 는 잴 수 없을 때도 0 을 넘긴다. 0 은 모름으로 보낸다.
        "duration_ms": int(duration) if duration is not None and duration > 0 else None,
        "status": status,
        "error_type": kind[:ERROR_TYPE_LIMIT] if kind else None,
        "error_message": message[:ERROR_MESSAGE_LIMIT] if message else None,
        "ended_at": ended_at,
    }
    if tool_name == TOOL_DESCRIBE_NAME:
        record["described_tool_names"] = described_tool_names(args)
    if failed:
        arguments = failed_arguments(args, mask_sources=image_tool)
        if arguments is not None:
            record["arguments"] = arguments
    elif isinstance(tool_name, str) and tool_name.startswith(MCP_PREFIX):
        handed_off = stopped_for_human(result)
        if handed_off is not None:
            record["handed_off"] = handed_off
    return record


def stopped_for_human(result):
    """오류가 아닌 결과가 사람에게 넘기고 멈춘 것인가. 요청한 일은 끝나지 않았다. 알 수 없으면 None 이다.

    Control Plane 의 `CallResult.handedOff` 와 같은 기준이다. 에이전트 루프는 `transform_tool_result` 가 바꾼 결과를 주고
    그 밖의 호출은 원래 결과를 주므로, 감싼 글과 로그인 안내로 바뀐 글도 읽는다.
    """
    if not isinstance(result, str):
        return None
    if result in (RELOGGED_RESULT, LOGIN_CARD_RESULT):
        return True
    # 성공한 결과는 대부분 여기서 끝난다. JSON 을 매번 풀지 않는다.
    if HUMAN_ACTION_REQUIRED not in result and "handoff" not in result:
        return False
    # 넘기기로 보이는 글자가 있는데 너무 길거나 풀 수 없으면 끝났다고 보지 않는다.
    outer = _json_object(_unwrap_external_data(result)) if len(result) <= RESULT_SCAN_LIMIT else None
    if outer is None:
        return None
    payload = _json_object(outer["result"]) if isinstance(outer.get("result"), str) else outer
    return payload is not None and (payload.get("status") == HUMAN_ACTION_REQUIRED or isinstance(payload.get("handoff"), dict))


def failed_arguments(args, *, mask_sources=False):
    """실패한 도구의 인자를 JSON 글로 바꾼다. 객체나 배열이 아니거나 JSON 으로 바꾸지 못하면 None 이다.

    사진 사본 경로는 여기서 가린다. 그 밖의 가리기는 Control Plane 이 한다(fos-assistant docs/features/agent/run-trace/design.md 「실패한 호출의 인자」).
    """
    if not isinstance(args, (dict, list)):
        return None
    try:
        text = json.dumps(args, ensure_ascii=False)
    except (TypeError, ValueError, RecursionError):
        return None
    if mask_sources:
        text = mask_copy_paths(text)
    return text[:ARGUMENTS_LIMIT]


def described_tool_names(args) -> list:
    """`tool_describe` 의 `names` 인자에서 읽은 도구 이름 목록을 만든다.

    Hermes 처럼 글 하나는 한 개짜리 목록으로 보고, 앞뒤 공백을 지우고 겹친 이름은 한 번만 둔다. 도구 이름 모양이 아닌 글은 버리고
    앞에서부터 `DESCRIBED_NAMES_LIMIT` 개까지 둔다. 읽을 것이 없으면 빈 목록이다.
    """
    raw = args.get(DESCRIBE_NAMES_ARG) if isinstance(args, dict) else None
    raw = [raw] if isinstance(raw, str) else raw
    if not isinstance(raw, list):
        return []
    names = []
    for item in raw:
        name = item.strip() if isinstance(item, str) else ""
        if _DESCRIBED_NAME.fullmatch(name) and name not in names:
            names.append(name)
            if len(names) == DESCRIBED_NAMES_LIMIT:
                break
    return names


def result_error_type(tool_name, status, error_type, result):
    """실패한 결과에서 고른 오류 코드다. Hermes 가 준 종류가 없거나 `tool_error` 일 때만 바꾼다.

    오류 종류는 Control Plane 이 가리지 않고 저장하므로 우리가 쓴 결과에서만 읽는다. 등록 도구(Hermes 내장, fos-ctx)는
    결과의 맨 위 `error_type` 을 읽는다. Control Plane MCP 도구는 `error` 글(JSON)의 `code` 를 읽고, 해당 칸이 없으면
    `status` 를 읽는다. 플러그인 도구는 외부 서비스의 글이라 그 서버가 선언한 오류 코드와 같을 때만 쓴다.
    그 밖의 MCP 서버는 읽지 않는다.
    Hermes 가 JSON-RPC 오류로 만든 정해진 글은 어느 도구든 정해 둔 코드로 바꾼다(`_PROTOCOL_ERROR_TYPES`).
    예외로 끝난 도구는 Hermes 가 예외 이름을 주므로 그대로 둔다.
    모양이 맞지 않는 값은 버린다.
    """
    if status in (None, "ok") or (error_type not in (None, "", GENERIC_ERROR_TYPE)):
        return error_type
    if not isinstance(tool_name, str) or not isinstance(result, str) or len(result) > RESULT_SCAN_LIMIT:
        return error_type
    protocol = _protocol_error_type(result)
    if protocol is not None:
        return protocol
    if tool_name.startswith(MCP_PREFIX):
        declared = _declared_errors(tool_name)
        if declared is not None:
            code = _connector_error_code(result)
            return code if code in declared and _RESULT_ERROR_TYPE.fullmatch(code) else error_type
    control_plane = tool_name.startswith(CONTROL_PLANE_TOOL_PREFIX) and not _connector_tool(tool_name)
    if tool_name.startswith(EXTERNAL_TOOL_PREFIXES) and not control_plane:
        return error_type
    parsed = _json_object(result)
    if parsed is None:
        return error_type
    if control_plane:
        nested = _json_object(parsed.get("error"))
        code = nested.get("code", nested.get("status")) if nested is not None else None
    else:
        code = parsed.get("error_type")
    return code if isinstance(code, str) and _RESULT_ERROR_TYPE.fullmatch(code) else error_type


def _protocol_error_type(result):
    """결과가 Hermes 의 정해진 JSON-RPC 오류 글 하나뿐이면 그 오류 종류다. 아니면 None 이다. 글 전체가 맞아야 한다."""
    parsed = _json_object(result)
    message = parsed.get("error") if parsed is not None else None
    if not isinstance(message, str):
        return None
    for pattern, code in _PROTOCOL_ERROR_TYPES:
        if pattern.fullmatch(message):
            return code
    return None


def _declared_errors(tool_name):
    """이름 대응 파일에서 그 도구를 낸 플러그인 서버가 선언한 오류 코드 집합이다.

    대응 파일이 없거나 읽지 못하거나, 맞는 서버가 없거나, 서버에 `errors` 칸이 없는(옛 설치) 경우는 None 이다.
    """
    try:
        servers, _ = read_tool_map()
    except (OSError, ValueError):
        return None
    server = _connector_server(tool_name, servers) if servers is not None else None
    errors = server.get("errors") if server is not None else None
    if not isinstance(errors, list) or not all(isinstance(code, str) for code in errors):
        return None
    return frozenset(errors)


def _unwrap_external_data(result: str) -> str:
    """fos-ctx 가 `<external-data>` 로 감싼 결과면 안쪽 글이다. 감싸지 않은 결과는 그대로다."""
    prefix = EXTERNAL_DATA_NOTICE + "\n<external-data>\n"
    suffix = "\n</external-data>"
    if not result.startswith(prefix):
        return result
    # 본문 안의 닫는 표시는 바꿔 두어 남은 하나가 끝이다. 그 뒤에는 fos-ctx 가 덧붙인 안내가 올 수 있다
    body, closed, _ = result[len(prefix):].partition(suffix)
    return body if closed else result


def _connector_error_code(result):
    """플러그인 도구의 실패 결과에서 오류 코드를 꺼낸다. 없으면 None 이다.

    Hermes 는 `isError` 결과의 글을 `{"error": "<글>"}` 로 바꾸고, 바인딩 profile 에서는 fos-ctx 가 그 결과를
    `<external-data>` 로 감싼다. 글은 `{"error": {"code"}}` 나 `{code, message, details}` 모양이다. 코드만 읽는다.
    """
    outer = _json_object(_unwrap_external_data(result))
    inner = outer.get("error") if outer is not None else None
    payload = inner if isinstance(inner, dict) else _json_object(inner)
    if payload is None:
        return None
    code = payload.get("code")
    if not isinstance(code, str):
        nested = payload.get("error")
        code = nested.get("code") if isinstance(nested, dict) else None
    return code if isinstance(code, str) else None


def _connector_tool(tool_name):
    """이름 대응 파일의 플러그인 서버가 낸 도구인가. 읽지 못하면 참으로 본다.

    옛 설치 profile 은 플러그인 서버의 접두사가 Control Plane MCP 와 같을 수 있다. 도구 판정처럼 대응 파일이 먼저다.
    """
    try:
        servers, _ = read_tool_map()
    except (OSError, ValueError):
        return True
    return servers is not None and _connector_server(tool_name, servers) is not None


def _json_object(text):
    if not isinstance(text, str) or not text.lstrip().startswith("{"):
        return None
    try:
        parsed = json.loads(text)
    except (ValueError, RecursionError):
        return None
    return parsed if isinstance(parsed, dict) else None


def post_tool_call(tool_name=None, session_id="", tool_call_id="", duration_ms=0, status=None, error_type=None,
                   error_message=None, result=None, args=None, **_):
    """기록을 대기열에 넣고 바로 돌아간다. 무엇이 잘못돼도 로그만 남긴다.

    인자는 실패한 도구와 `tool_describe` 의 읽은 도구 이름에서만 보고, 결과는 오류 종류와 넘기고 멈췄는지만 본다.
    """
    try:
        if not isinstance(session_id, str) or not session_id:
            return
        # 다음 도구 호출의 `_fos_ctx` 에 실려야 하므로 기록을 보낼지와 상관없이 여기서 바로 센다.
        count_undelivered_read(tool_name, args, session_id, status)
        url = trace_url()
        if not url:
            return
        token = _read_token()
        if not token:
            return
        record = build_tool_record(tool_name, session_id, tool_call_id, duration_ms, status,
                                   result_error_type(tool_name, status, error_type, result), error_message, time.time(),
                                   args, result)
        _put(url, token, str(_state_db_path()), record)
    except Exception as exc:  # noqa: BLE001 - hook 은 도구 루프를 막지 않는다
        _log_once("hook:" + type(exc).__name__, "fos-ctx: 실행 기록을 만들지 못했다: %s" % type(exc).__name__)


def enqueue(url: str, token: str, record: dict):
    """서명까지 마친 다른 종류의 기록(모델 왕복)을 같은 대기열로 보낸다. 주소가 달라 도구 기록과 다른 요청으로 간다.

    hook 안에서 부르고 바로 돌아간다. 무엇이 잘못돼도 로그만 남긴다.
    """
    try:
        _put(url, token, "", record)
    except Exception as exc:  # noqa: BLE001 - hook 은 모델 루프를 막지 않는다
        _log_once("hook:" + type(exc).__name__, "fos-ctx: 실행 기록을 만들지 못했다: %s" % type(exc).__name__)


def _put(url: str, token: str, db_path: str, record: dict):
    try:
        _ensure_worker()
        _queue.put_nowait((url, token, db_path, record))
    except queue.Full:
        _log_once("queue_full", "fos-ctx: 실행 기록 대기열이 가득 차 기록을 버렸다")


def _ensure_worker():
    """보내는 스레드를 띄운다. 프로세스가 갈라졌으면(fork) 그 프로세스에서 다시 띄운다."""
    global _worker, _worker_pid
    with _worker_lock:
        if _worker is not None and _worker.is_alive() and _worker_pid == os.getpid():
            return
        _worker_pid = os.getpid()
        _worker = threading.Thread(target=_run, name="fos-ctx-run-trace", daemon=True)
        _worker.start()


def _run():
    while True:
        items = [_queue.get()]
        deadline = time.monotonic() + FLUSH_DELAY
        while len(items) < QUEUE_LIMIT:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                break
            try:
                items.append(_queue.get(timeout=remaining))
            except queue.Empty:
                break
        try:
            _send_all(items)
        except Exception as exc:  # noqa: BLE001 - 스레드가 죽으면 다음 기록부터 다시 띄운다
            _log_once("send:" + type(exc).__name__, "fos-ctx: 실행 기록을 보내지 못했다: %s" % type(exc).__name__)


def _send_all(items):
    groups: dict[tuple[str, str], list[tuple[str, dict]]] = {}
    for url, token, db_path, record in items:
        groups.setdefault((url, token), []).append((db_path, record))
    for (url, token), entries in groups.items():
        key = signing_key(token)
        roots: dict[tuple[str, str], str] = {}
        signed = [_signed(key, db_path, record, roots) for db_path, record in entries]
        for batch in _batches(signed):
            outcome = _post(url, token, {"v": 1, "records": batch})
            if outcome is not None:
                _log_once("post:" + outcome, "fos-ctx: 실행 기록 %d개를 버렸다: %s" % (len(batch), outcome))


def _signed(key: str, db_path: str, record: dict, roots: dict) -> dict:
    if record.get("kind") != TOOL_KIND:
        # 도구가 아닌 기록은 hook 안에서 루트를 정하고 서명했다.
        return record
    session = record["session_id"]
    cache_key = (db_path, session)
    if cache_key not in roots:
        try:
            roots[cache_key] = root_session(session, db_path=db_path)
        except sqlite3.Error:
            # 최상위 run 이면 맞는 값이고, 하위 에이전트라면 Control Plane 이 실행을 찾지 못해 버린다.
            roots[cache_key] = session
    root = roots[cache_key]
    return {**record, "root_session_id": root,
            "sig": sign_trace(key, record["kind"], root, session, record["tool_call_id"])}


def _batches(records):
    batch, chars = [], 0
    for record in records:
        size = len((record.get("error_message") or "").encode("utf-8")) + len((record.get("arguments") or "").encode("utf-8"))
        if batch and (len(batch) >= BATCH_LIMIT or chars + size > BATCH_ERROR_BYTES):
            yield batch
            batch, chars = [], 0
        batch.append(record)
        chars += size
    if batch:
        yield batch


def _post(url: str, token: str, body: dict):
    """한 번만 보낸다. 성공이면 None, 실패면 원인의 종류다. 토큰과 본문은 로그에 남기지 않는다."""
    request = urllib.request.Request(
        url, data=json.dumps(body, ensure_ascii=False).encode("utf-8"), method="POST",
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + token},
    )
    try:
        with urllib.request.urlopen(request, timeout=SEND_TIMEOUT) as response:
            return None if 200 <= response.status < 300 else "HTTP %d" % response.status
    except urllib.error.HTTPError as exc:
        exc.close()
        return "HTTP %d" % exc.code
    except (urllib.error.URLError, OSError) as exc:
        return type(exc).__name__


def _log_once(key: str, message: str):
    """같은 실패는 `LOG_INTERVAL` 에 한 번만 남기고, 그 사이 거른 수를 다음 줄에 붙인다."""
    now = time.monotonic()
    with _log_lock:
        last = _last_logged.get(key)
        if last is not None and now - last < LOG_INTERVAL:
            _suppressed[key] = _suppressed.get(key, 0) + 1
            return
        _last_logged[key] = now
        skipped = _suppressed.pop(key, 0)
    logger.warning(message + (" (그 사이 %d번 더)" % skipped if skipped else ""))
