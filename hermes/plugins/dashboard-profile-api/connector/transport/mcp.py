"""MCP SDK 판을 확인하고 플러그인 도구를 부른 뒤 결과를 해석한다."""

from __future__ import annotations

import contextlib
import importlib.metadata
import inspect
import json
import math
import re
import unicodedata

from typing import (
    Optional,
)

from ...connector_child_log import (
    child_errlog,
)

from ...connector_policy import (
    _hermes_tool_name,
)

from .remote import (
    _remote_streams,
)

from ...connector_schema import (
    RETRY_VALUE_RE,
)


ERROR_DETAIL_INT_MAX = 1_000_000_000


# 플러그인 도구 호출이 기대는 mcp SDK 의 주 판이다. 다른 판은 결과 속성 이름이 달라 호출하지 않는다.
MCP_SDK_MAJOR = 2


# `_mcp_sdk_version` 이 한 번 읽은 판 문자열이다. 설치된 패키지는 프로세스가 도는 동안 바뀌지 않는다.
_mcp_sdk_version_cache: Optional[str] = None


@contextlib.asynccontextmanager
async def _open_connector_session(manifest: dict, values: dict, timeout: float, seen: Optional[dict] = None,
                                  diagnostics=None):
    """플러그인 MCP 서버에 붙어 `initialize` 를 마친 `ClientSession` 을 내준다.

    로컬 서버(`stdio`)는 자식 프로세스로 띄우고 `values` 를 그 env 로 준다.
    원격 서버(`http`)는 Streamable HTTP 로 붙고 `values` 는 선언한 헤더의 `${이름}` 자리에만 들어간다.
    단추로 연결하는 원격 플러그인은 `values` 의 통로 주소에서 access token 을 받아 헤더에 넣는다(`_remote_streams`).
    `timeout` 은 원격 요청 하나의 시간 제한이다. 호출 전체의 제한은 부르는 쪽이 건다.
    `seen` 은 원격 서버가 칸 값을 거절했는지 적을 자리다(`_remote_streams`). 로컬 서버에는 쓰지 않는다.
    `diagnostics` 는 로컬 자식의 진단 줄을 더할 profile 디렉터리다(`child_errlog`). None 이면 표준 오류를 버린다.
    `mcp` 는 여기서 import 한다. SDK 가 없는 환경에서도 plugin 이 올라오고 이 경로만 실패한다.
    """
    from mcp import ClientSession

    if manifest["transport"] == "http":
        token_key = manifest["oauth_env"] if manifest.get("oauth") is not None else None
        async with _remote_streams(manifest["server"], values, timeout, seen, token_key) as (read, write):
            async with ClientSession(read, write) as session:
                await session.initialize()
                yield session
        return
    from mcp import StdioServerParameters
    from mcp.client.stdio import stdio_client

    server = manifest["server"]
    params = StdioServerParameters(command=server["command"], args=list(server["args"]), env=values)
    # 자식의 stderr 에 무엇이 찍힐지 모른다. 칸 값과 인자가 로그로 가지 않게 버리고, 진단 줄 모양만 그 profile 의 로그에 더한다.
    with child_errlog(diagnostics) as sink:
        async with stdio_client(params, errlog=sink) as (read, write):
            async with ClientSession(read, write) as session:
                await session.initialize()
                yield session


async def _run_connector_tool(manifest: dict, tool: str, values: dict, timeout: float, seen: Optional[dict] = None):
    """플러그인 MCP 서버에 한 번 붙어 도구 하나를 부르고 닫는다. `timeout` 은 원격 요청 하나의 시간 제한이다.

    도구가 `tools/list` 에서 읽기 전용이 아니면 부르지 않고 None 을 돌려준다.
    """
    async with _open_connector_session(manifest, values, timeout, seen) as session:
        listed = await session.list_tools()
        annotations = next((item.annotations for item in listed.tools if item.name == tool), None)
        if annotations is None or annotations.read_only_hint is not True:
            return None
        return await session.call_tool(tool, {})


def _read_only(item) -> bool:
    """`tools/list` 의 도구 하나가 `readOnlyHint` 를 참으로 표시했는가. 표시가 없으면 거짓이다(MCP 명세의 기본값)."""
    return item.annotations is not None and item.annotations.read_only_hint is True


async def _run_connector_tool_list(manifest: dict, values: dict, timeout: float, seen: dict) -> list:
    """플러그인 MCP 서버에 한 번 붙어 `tools/list` 만 받고 닫는다. 도구를 부르지 않는다.

    도구마다 `{"name", "read_only"}` 다. 이름이 글이 아닌 항목은 뺀다. 설명과 입력 schema 는 싣지 않는다.
    """
    async with _open_connector_session(manifest, values, timeout, seen) as session:
        listed = await session.list_tools()
    return [{"name": item.name, "read_only": _read_only(item)} for item in listed.tools if isinstance(item.name, str)]


def _mcp_sdk_version() -> str:
    """설치된 `mcp` SDK 의 판이다. 읽지 못하면 `unknown` 이다. 프로세스에서 한 번만 읽는다."""
    global _mcp_sdk_version_cache
    if _mcp_sdk_version_cache is None:
        try:
            _mcp_sdk_version_cache = importlib.metadata.version("mcp")
        except importlib.metadata.PackageNotFoundError:
            _mcp_sdk_version_cache = "unknown"
    return _mcp_sdk_version_cache


def _mcp_sdk_problem() -> Optional[str]:
    """플러그인 도구 호출이 기대는 SDK 가 아니면 까닭 한 줄을 돌려주고, 지원 범위이면 None 이다."""
    if _mcp_sdk_version().split(".")[0] != str(MCP_SDK_MAJOR):
        return "지원 범위 mcp>=%d.0,<%d 밖이다" % (MCP_SDK_MAJOR, MCP_SDK_MAJOR + 1)
    try:
        from mcp import ClientSession, StdioServerParameters
        from mcp.client.stdio import stdio_client
        from mcp.client.streamable_http import streamable_http_client
        import httpx2
        import mcp.types as mcp_types
    except ImportError:
        return "mcp SDK 를 읽어 오지 못했다"
    # 원격 플러그인은 redirect 를 따라가지 않는 클라이언트를 직접 만들어 넘긴다. 받지 못하는 SDK 로는 부르지 않는다.
    if "http_client" not in inspect.signature(streamable_http_client).parameters:
        return "Streamable HTTP 클라이언트가 http_client 인자를 받지 않는다"
    if "read_only_hint" not in mcp_types.ToolAnnotations.model_fields:
        return "필요한 속성 read_only_hint 가 없다"
    for name in ("structured_content", "is_error", "content"):
        if name not in mcp_types.CallToolResult.model_fields:
            return "필요한 속성 %s 가 없다" % name
    return None


def _leaf_error_types(error) -> list:
    """예외 묶음을 끝까지 풀어 가장 안쪽 예외의 종류 이름을 모은다."""
    inner = getattr(error, "exceptions", None)
    if not inner:
        return [type(error).__name__]
    return [name for item in inner for name in _leaf_error_types(item)]


_UNREADABLE = object()


def _tool_payload(result):
    """도구 결과의 구조화 값이나 첫 텍스트 칸의 JSON 이다. 둘 다 읽지 못하면 `_UNREADABLE` 이다."""
    if result.structured_content is not None:
        return result.structured_content
    try:
        text = next(item.text for item in result.content if item.type == "text")
        return json.loads(text)
    except (StopIteration, ValueError, TypeError):
        return _UNREADABLE


def _tool_error(payload) -> tuple:
    """오류 결과의 `error` 객체와 그 코드다. 모양이 맞지 않으면 빈 객체와 None 이다.

    `error` 칸이 없고 맨 위 `code` 가 글이면 `{code, message, details}` 모양으로 보고, `details` 객체의 칸과
    코드만으로 오류 객체를 만든다. `message` 와 그 밖의 맨 위 칸은 넣지 않는다(ADR-20261026 remote-mcp-plugin).
    """
    if not isinstance(payload, dict):
        return {}, None
    if "error" not in payload and isinstance(payload.get("code"), str):
        details = payload.get("details")
        return {**(details if isinstance(details, dict) else {}), "code": payload["code"]}, payload["code"]
    error = payload.get("error")
    if not isinstance(error, dict):
        return {}, None
    code = error.get("code")
    return error, code if isinstance(code, str) else None


def _connector_call_answer(manifest: dict, result) -> dict:
    """도구 결과를 `{ok, result}` 나 `{ok, error}` 로 바꾼다. 읽지 못한 결과는 `unavailable` 이다."""
    payload = _tool_payload(result)
    if payload is _UNREADABLE:
        return {"ok": False, "error": "unavailable"}
    if result.is_error:
        _, code = _tool_error(payload)
        return {"ok": False, "error": manifest["errors"].get(code, "unavailable") if code else "unavailable"}
    return {"ok": True, "result": payload}


def _safe_error_detail(value) -> bool:
    """오류 세부 칸으로 넘길 수 있는 값인가. 상한 안의 정수와 boolean 만이다. 글과 실수, 배열, 객체는 넘기지 않는다."""
    if isinstance(value, bool):
        return True
    return type(value) is int and abs(value) <= ERROR_DETAIL_INT_MAX


def _upstream_error(value):
    """외부 응답의 제한된 코드, 설명, 세부 칸을 실행 답으로 옮긴다."""
    if not isinstance(value, dict):
        return None
    found = {}
    code, message, data = (value.get(key) for key in ("code", "message", "data"))
    if isinstance(code, str) and re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", code):
        found["code"] = code
    if isinstance(message, str):
        clean = "".join(ch for ch in message if unicodedata.category(ch) not in {"Cc", "Cf"})
        if len(clean) <= 500:
            found["message"] = clean
    if isinstance(data, dict) and 0 < len(data) <= 8:
        fields = {key: item for key, item in data.items()
                  if len(key) <= 100 and (type(item) in (int, bool)
                                          or type(item) is float and math.isfinite(item)
                                          or isinstance(item, str) and len(item) <= 100)}
        if fields:
            found["data"] = fields
    return found or None


def _connector_error_answer(manifest: dict, result, answer: dict) -> dict:
    """실패 답에 플러그인이 선언한 오류 코드와 복구 계약을 더한다(ADR-092).

    `errors` 표에 있는 코드만 더한다. 세부 칸은 그 코드의 `details` 가 적은 이름이고 값이 정수나 boolean 인 것만 옮긴다.
    외부 오류는 선언한 코드에서만 별도 upstream 칸으로 옮긴다. 복구 어휘는 manifest 에서 꺼낸다.
    `outcome_unknown` 인 코드가 `retry_key` 를 선언했으면 그 칸 하나만 `retry` 로 옮긴다.
    """
    payload = _tool_payload(result)
    error, code = _tool_error(payload) if payload is not _UNREADABLE else ({}, None)
    if code is None or code not in manifest["errors"]:
        return answer
    answer = {**answer, "code": code}
    contract = manifest["error_contracts"].get(code)
    if contract is None:
        return answer
    upstream = _upstream_error(error.get("upstream")) if contract.get("upstream") else None
    if upstream is not None:
        answer["upstream"] = upstream
    if contract["retry_key"] is not None:
        # 맨 위 `{code, message, details}` 모양이면 맨 위에 원문 메시지가 있다. 그때는 `details` 에서 만든 오류 객체만 본다.
        outer = payload if isinstance(payload, dict) and "error" in payload else None
        value = _retry_value(outer, error, contract["retry_key"])
        if value is not None:
            answer["retry"] = {contract["retry_key"]: value}
    if contract["recovery"] is not None:
        answer["recovery"] = contract["recovery"]
    details = {key: error[key] for key in contract["details"] if key in error and _safe_error_detail(error[key])}
    if details:
        answer["details"] = details
    return answer


def _retry_value(payload, error: dict, key: str):
    """다시 보낼 때 쓰는 식별자 값이다. 오류 객체의 칸을 먼저 보고, 맞는 값이 없으면 결과 맨 위의 칸을 본다.

    식별자 형식(`RETRY_VALUE_RE`)에 맞는 글만 돌려준다. 없거나 맞지 않으면 None 이다.
    """
    for source in (error, payload):
        value = source.get(key) if isinstance(source, dict) else None
        if isinstance(value, str) and RETRY_VALUE_RE.fullmatch(value):
            return value
    return None


async def _run_connector_execute(manifest: dict, hermes_tool: str, args: dict, values: dict, progress: dict,
                                 timeout: float, diagnostics=None):
    """플러그인 MCP 서버에 한 번 붙어 등록 이름이 `hermes_tool` 인 도구를 `args` 로 부르고 닫는다.

    등록 이름이 같은 도구가 정확히 하나가 아니거나, `schema: 2` 인데 그 도구가 선언에 없으면 부르지 않고 None 이다.
    선언에 없어도 `default_tool_policy: ask` 이면 부른다. Control Plane 이 승인 필요로 판정한 호출만 여기 온다.
    도구를 부르기 직전에 `progress["read_only"]` 에 그 도구의 읽기 표시를 두고 `progress["sent"]` 를 참으로 둔다.
    `sent` 뒤의 실패는 도구가 실행됐는지 알 수 없다.
    `timeout` 은 원격 요청 하나의 시간 제한이다. `diagnostics` 는 진단 줄을 더할 profile 디렉터리다.
    """
    async with _open_connector_session(manifest, values, timeout, diagnostics=diagnostics) as session:
        listed = await session.list_tools()
        names = [item.name for item in listed.tools
                 if _hermes_tool_name(manifest["mcp_server"], item.name) == hermes_tool]
        if len(names) != 1 or (
                manifest["schema"] == 2 and manifest["default_tool_policy"] != "ask" and names[0] not in manifest["tools"]):
            return None
        # 부르기 직전에 받은 읽기 표시다. Control Plane 이 표시를 거둔 도구의 상시 허락을 거둔다(ADR-20261101 plugin-without-assistant-json).
        progress["read_only"] = next(_read_only(item) for item in listed.tools if item.name == names[0])
        progress["sent"] = True
        return await session.call_tool(names[0], args)


def _connector_execute_answer(manifest: dict, result) -> dict:
    """실행 결과를 `{ok, result}` 나 `{ok, error}` 로 바꾼다.

    오류 없이 끝났는데 구조화 결과도 JSON 텍스트도 없으면 첫 텍스트 칸의 글을 `{"text": ...}` 로 싣는다.
    `call` 처럼 `unavailable` 로 답하면 이미 실행된 쓰기가 실패로 기록된다.
    """
    answer = _connector_call_answer(manifest, result)
    if result.is_error:
        return _connector_error_answer(manifest, result, answer)
    if answer["ok"]:
        return answer
    text = next((item.text for item in result.content if item.type == "text"), "")
    return {"ok": True, "result": {"text": text if isinstance(text, str) else ""}}
