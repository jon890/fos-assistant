"""금융 준비와 실행의 범용 소비 경계다. 지원 확인 실패는 자식 실행 전에 막는다."""

from __future__ import annotations

import asyncio
import re

from .connector_guard import EXECUTION_ENV, _guard_checkout, _guard_endpoint, _guard_support, _strict_json, _guard_hide_financial
from .connector_guard_validation import GuardRejected, _bounded, _execution_env, _prepare_result, _require, _stage
from .connector_child_log import child_errlog
from .connector_policy import _hermes_tool_name


async def _guard_operation(profile, manifest, entry, body, env, prepare=False):
    """금융 보호 맥락을 확인한다. 거절은 `GuardRejected` 의 고정 단계 코드로 어느 검사인지 남긴다."""
    names = [name for name in manifest["tools"] if _hermes_tool_name(manifest["mcp_server"], name) == body["hermes_tool"]]
    if not names and not prepare and "execution" not in body:
        return None
    _require(len(names) == 1, "tool")
    tool = names[0]
    policy = manifest["tools"][tool]
    direct_read = prepare and (_guard_offer(manifest, tool) or _guard_purchase_read(manifest, tool))
    if prepare or policy["risk"] in {"FINANCIAL", "PURCHASE"}:
        from .routes import PROFILE_WRITE_LOCK
        from hermes_cli.profiles import get_profile_dir
        with _stage("hide"):
            async with PROFILE_WRITE_LOCK:
                await asyncio.to_thread(_guard_hide_financial, get_profile_dir(profile), {manifest["id"]: entry})
    if not prepare and "execution" not in body:
        _require(not policy.get("control_plane_only")
                 and policy["risk"] not in {"FINANCIAL", "DESTRUCTIVE", "PURCHASE"}, "risk")
        return None
    guard = manifest.get("execution_guard")
    # 상품 고르기 카드 도구는 실행 도구가 아니라 카드 원문을 내는 READ/none 도구다(purchase-flow 설계 「PR3 상품 고르기 카드」).
    declared = ((policy["risk"], policy["approval"]) == ("READ", "none") if direct_read else
                guard is not None and tool in guard["operations"]
                and policy["risk"] == ("PURCHASE" if _guard_checkout(guard) else "FINANCIAL")
                and policy["approval"] == "always")
    _require(guard is not None and declared and entry.get("mode") == "bind", "declaration")
    with _stage("args_size"):
        _bounded(body["args"], 16384)
        if prepare and _guard_purchase_read(manifest, tool):
            _purchase_read_args(body["args"])
    with _stage("support"):
        support = await asyncio.to_thread(_guard_support, profile, manifest, entry)
        _require(support["state"] == "verified")
    # HTTP 대기 중 재설치·철회된 항목과 이전 manifest를 다시 쓰지 않는다.
    from .connector_manifest import _connector_manifest
    from .connector_schema import CONNECTOR_STATE
    from hermes_cli.profiles import get_profile_dir
    with _stage("state_changed"):
        current = _strict_json((get_profile_dir(profile) / CONNECTOR_STATE).read_text(encoding="utf-8"))
        latest = _connector_manifest(manifest["id"])
        _require(current.get(manifest["id"]) == entry and latest is not None
                 and latest["execution_guard_manifest_sha256"] == manifest["execution_guard_manifest_sha256"])
    fields = {field["key"]: field for field in manifest["fields"]}
    from .connector_launch import _binding_env
    with _stage("scope"):
        # 값이 본문으로 왔으면 값의 자리가 하나라 다시 읽지 않는다(docs/features/platform/user-secret-store/design.md).
        # 아니면 옛 정의는 `.env` 를 다시 읽어 그 사이에 값이 바뀌지 않았는지 본다. 실행기 정의는 값이 Hermes 쪽에 없어 실패한다.
        fresh_env = env if "values" in body else _binding_env(get_profile_dir(profile), manifest, entry)
        for scope in guard["scope_fields"]:
            name = fields[scope["field"]]["env"]
            _require(bool(env.get(name)) and fresh_env.get(name) == env[name])
            if not prepare:
                _require(body["args"].get(scope["arg"]) == env[name], "scope_arg")
    if not prepare:
        with _stage("execution"):
            env.update(_execution_env(body["execution"], body["args"], {
                "profile": profile, "connectorId": manifest["id"], "tool": tool,
                "bindingId": int(entry["guard"]["bindingId"]), "connectionId": int(entry["guard"]["connectionId"])}))
            claim = _guard_endpoint("claim")
            _require(claim is not None)
        env["FOS_APPROVAL_CLAIM_URL"] = claim
    return tool


def _guard_offer(manifest, tool):
    """준비 경로가 받은 도구가 상품 고르기 카드 도구(`execution_guard.offer_tool`)인가."""
    guard = manifest.get("execution_guard") or {}
    return tool is not None and guard.get("offer_tool") == tool


def _guard_purchase_read(manifest, tool):
    guard = manifest.get("execution_guard") or {}
    return tool is not None and guard.get("purchase_prepare_tool") == tool


def _purchase_read_args(args):
    stage = args.get("stage")
    keys = {"v", "stage", "choice"} if stage == "START" else {"v", "stage", "choice", "productTab"}
    if stage == "CONFIRM":
        keys = {"v", "stage", "tab", "document", "checkoutRef"}
    _require(stage in {"START", "READ", "CONFIRM"} and set(args) == keys and type(args["v"]) is int and args["v"] == 1)
    if stage != "CONFIRM":
        choice = args["choice"]
        _require(isinstance(choice, dict) and set(choice) == {"url", "options", "quantity"}
                 and isinstance(choice["url"], str) and 1 <= len(choice["url"]) <= 400
                 and isinstance(choice["options"], list) and len(choice["options"]) <= 3
                 and all(isinstance(option, str) and 1 <= len(option) <= 160 for option in choice["options"])
                 and type(choice["quantity"]) is int and 1 <= choice["quantity"] <= 99)
    for key in {"productTab", "tab", "document", "checkoutRef"} & keys:
        _require(isinstance(args[key], str) and re.fullmatch(r"[a-zA-Z0-9_-]{1,128}", args[key]))


async def _run_connector_prepare(manifest, tool, args, env, diagnostics=None):
    """준비 도구를 부른다. 상품 고르기 카드 도구면 그 도구를 받은 인자 그대로 부른다. `diagnostics` 는 자식의 진단 줄을 더할 profile 디렉터리다(`child_errlog`)."""
    from mcp import ClientSession, StdioServerParameters
    from mcp.client.stdio import stdio_client
    server = manifest["server"]
    with child_errlog(diagnostics) as sink:
        async with stdio_client(StdioServerParameters(command=server["command"], args=list(server["args"]), env=env), errlog=sink) as (read, write):
            async with ClientSession(read, write) as session:
                await session.initialize()
                listed = await session.list_tools()
                targets = [item for item in listed.tools if _hermes_tool_name(manifest["mcp_server"], item.name)
                           == _hermes_tool_name(manifest["mcp_server"], tool)]
                direct_read = _guard_offer(manifest, tool) or _guard_purchase_read(manifest, tool)
                name = tool if direct_read else manifest["execution_guard"]["prepare_tool"]
                prepares = [item for item in listed.tools if item.name == name]
                if (len(targets) != 1 or targets[0].name != tool or len(prepares) != 1
                        or prepares[0].annotations is None or prepares[0].annotations.read_only_hint is not True):
                    return None
                return await session.call_tool(prepares[0].name, args if direct_read else {"v": 1, "tool": tool, "args": args})


def _prepare_answer(result, args, manifest, tool, env):
    """준비 도구의 결과를 검증한다. 도구가 거절했으면 선언된 오류 코드만 단계와 함께 남긴다."""
    # 도구 목록에 준비 도구나 읽기 전용 표시가 없으면 부르지 않고 None 이다.
    _require(result is not None, "prepare_listing")
    if result.is_error is True:
        from .connector_mcp import _connector_error_answer
        failure = _connector_error_answer(manifest, result, {})
        raise GuardRejected("prepare_tool", failure.get("code") or _sdk_error_code(result), failure.get("details"))
    with _stage("prepare_payload"):
        # 텍스트 JSON은 중복 키 검증 전까지 structured_content에 합치지 않는다.
        texts = [item.text for item in result.content if item.type == "text"]
        parsed = [_strict_json(text) for text in texts]
        payload = result.structured_content
        if payload is None:
            _require(len(parsed) == 1)
            payload = parsed[0]
        elif parsed:
            from .connector_guard_validation import _same_json
            _require(all(_same_json(payload, value) for value in parsed))
    with _stage("prepare_result"):
        if _guard_offer(manifest, tool):
            from .connector_offer_validation import _offer_result
            return {"ok": True, "result": _offer_result(payload)}
        if _guard_purchase_read(manifest, tool):
            _require(isinstance(payload, dict) and payload.get("status") in {
                "NAVIGATE", "NOT_SHEET", "READY", "HANDOFF", "CONFIRMED", "UNKNOWN"})
            _bounded(payload, 8192)
            return {"ok": True, "result": payload}
        return {"ok": True, "result": _prepare_result(payload, args, manifest, tool, env)}


# MCP SDK 가 도구 핸들러 전에 입력 스키마 검증에서 거절하면 JSON-RPC InvalidParams 코드로 시작하는 평문을 낸다.
SDK_INVALID_PARAMS_PREFIX = "MCP error -32602:"


def _sdk_error_code(result):
    """플러그인이 선언하지 않은 오류 가운데 SDK 의 입력 검증 거절만 고정 코드로 가린다. 글 본문은 남기지 않는다."""
    text = next((item.text for item in result.content if item.type == "text"), "")
    return "sdk_invalid_params" if isinstance(text, str) and text.startswith(SDK_INVALID_PARAMS_PREFIX) else None


def _guard_result_safe(answer, env):
    # JSON escape가 풀린 문자열 값과 키를 검사해 권한 원문이 결과·모델에 가지 않게 한다.
    secrets = tuple(env[name] for name in EXECUTION_ENV if env.get(name))

    def visit(value):
        if isinstance(value, str):
            _require(all(secret not in value for secret in secrets))
        elif isinstance(value, dict):
            for key, item in value.items():
                visit(key)
                visit(item)
        elif isinstance(value, list):
            for item in value:
                visit(item)
        else:
            _require(value is None or type(value) in (bool, int, float))

    visit(answer)
