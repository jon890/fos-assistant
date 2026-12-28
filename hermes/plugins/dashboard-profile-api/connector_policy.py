"""플러그인 입력 칸, 도구 정책, 오류 계약을 검증한다."""

from __future__ import annotations

import hashlib
import re

from .common import (
    BASE_ENV_KEYS,
)

from .connector_schema import (
    DEFAULT_TOOL_POLICIES,
    ENV_NAME_RE,
    ERROR_CODE_RE,
    ERROR_DETAILS_MAX,
    ERROR_RECOVERIES,
    ERROR_WORDS,
    FIELD_KEY_RE,
    HERMES_TOOL_NAME_MAX_CHARS,
    OUTCOME_UNKNOWN,
    RETRY_KEY_RE,
    SECRET_ARGUMENT_NAMES,
    SECRET_ARGUMENT_SUFFIXES,
    TOOL_APPROVALS,
    TOOL_IDENTIFIER_RE,
    TOOL_NAME_RE,
    TOOL_RISKS,
    TOOL_RISK_DEFAULTS,
    TOOL_TITLE_MAX_CHARS,
)


def _connector_fields(declared) -> list:
    """`assistant.json` 의 `fields` 를 검증한다. 틀리면 예외다.

    빈 목록도 받는다. 값을 받지 않는 일반 MCP 서버가 입력 칸 없이 카탈로그에 오르는 길이다(ADR-20261204 / connector-binding).
    """
    if not isinstance(declared, list):
        raise ValueError("fields 는 목록이다")
    for field in declared:
        if (not isinstance(field, dict)
                or not isinstance(field.get("key"), str) or not FIELD_KEY_RE.match(field["key"])
                or not isinstance(field.get("env"), str) or not ENV_NAME_RE.fullmatch(field["env"])
                or field["env"] in BASE_ENV_KEYS
                or not isinstance(field.get("label"), str)
                or not isinstance(field.get("description", ""), str)
                or not isinstance(field.get("secret", False), bool)
                or not isinstance(field.get("required", True), bool)):
            raise ValueError("fields 의 칸 모양이 올바르지 않다")
        if "pattern" in field:
            if not isinstance(field["pattern"], str):
                raise ValueError("pattern 은 문자열이다")
            try:
                re.compile(field["pattern"])
            except re.error:
                raise ValueError("pattern 을 정규식으로 읽지 못한다") from None
        if "options" in field:
            options = field["options"]
            if (not isinstance(options, dict)
                    or not isinstance(options.get("tool"), str) or not TOOL_NAME_RE.match(options["tool"])
                    or any(not isinstance(options.get(name), str) for name in ("items", "value", "label"))
                    or not isinstance(options.get("auto_select_single", False), bool)):
                raise ValueError("options 모양이 올바르지 않다")
    for name in ("key", "env"):
        if len({field[name] for field in declared}) != len(declared):
            raise ValueError("fields 의 %s 가 겹친다" % name)
    return declared


def _canonical_server_name(server: str) -> str:
    """MCP 서버 이름을 견줄 수 있게 맞춘다. Hermes 등록 규칙대로 글자를 `_` 로 바꾸고 소문자로 맞춘다.

    등록 규칙만 쓰면 대소문자만 다른 이름이 다른 서버로 읽힌다. 이름을 대소문자 없이 다루는 자리가
    하나라도 있으면 두 서버의 도구가 섞이므로 가장 넓게 같은 이름으로 본다.
    """
    return re.sub(r"[^A-Za-z0-9_]", "_", server).lower()


def _hermes_tool_name(server: str, tool: str) -> str:
    """Hermes 가 MCP 도구에 붙이는 등록 이름이다. `tools/mcp_tool_schema.py` 의 `mcp_prefixed_tool_name` 과 같은 규칙이다.

    규칙은 `hermes/docs/contract/tool-hooks.md` 의 「MCP 도구의 등록 이름」 이 갖는다.
    글자를 바꾸고 줄이므로 서로 다른 도구가 같은 등록 이름이 될 수 있다.
    """
    full = "mcp__%s__%s" % (re.sub(r"[^A-Za-z0-9_]", "_", server), re.sub(r"[^A-Za-z0-9_]", "_", tool))
    if len(full) <= HERMES_TOOL_NAME_MAX_CHARS:
        return full
    return full[:HERMES_TOOL_NAME_MAX_CHARS - 9] + "_" + hashlib.sha256(full.encode("utf-8")).hexdigest()[:8]


def _secret_argument_name(name: str) -> bool:
    """Control Plane 이 비밀 키로 보고 값을 가리는 인자 이름인가."""
    normalized = name.replace("_", "").lower()
    return normalized in SECRET_ARGUMENT_NAMES or normalized.endswith(SECRET_ARGUMENT_SUFFIXES)


def _tool_identifiers(declared_tool: dict, approval: str, risk: str | None = None) -> list:
    """`tools.<이름>.identifiers` 를 검증해 선언한 순서대로 낸다. 틀리면 예외다.

    required 승인 도구와 FINANCIAL/always 도구의 승인 카드에서만 받는다.
    비밀 키로 읽히는 이름은 Control Plane 이 어차피 가리므로, 선언한 사람이 잘못 안 것으로 보고 거절한다.
    """
    if "identifiers" not in declared_tool:
        return []
    identifiers = declared_tool["identifiers"]
    if approval != "required" and not (risk == "FINANCIAL" and approval == "always"):
        raise ValueError("identifiers 는 required 또는 FINANCIAL/always 도구에만 선언한다")
    if not isinstance(identifiers, list) or not all(
            isinstance(item, str) and TOOL_IDENTIFIER_RE.fullmatch(item) for item in identifiers):
        raise ValueError("identifiers 는 인자 이름의 배열이다")
    if len(set(identifiers)) != len(identifiers):
        raise ValueError("identifiers 에 같은 이름이 두 번 있다")
    for item in identifiers:
        if _secret_argument_name(item):
            raise ValueError("identifiers 에 비밀 키로 읽히는 이름을 둘 수 없다")
    return list(identifiers)


def _tool_secret_arguments(declared_tool: dict, identifiers: list) -> list:
    """`tools.<이름>.secret_arguments` 를 검증해 선언한 순서대로 낸다. 틀리면 예외다.

    기록에 남기면 안 되는 값을 받는 인자의 이름이다(ADR-20261225 / plugin-secret-arguments). 경로가 아니라 칸 이름이다.
    Control Plane 은 선언한 도구의 기록에 값을 모두 가리고 인자의 모양만 남긴다. 값을 보이라는 `identifiers` 와 겹치면 뜻이 부딪치므로 거절한다.
    빈 배열은 선언하려다 빠뜨린 것으로 보고 거절한다.
    """
    names = declared_tool["secret_arguments"]
    if not isinstance(names, list) or not names or not all(
            isinstance(item, str) and TOOL_IDENTIFIER_RE.fullmatch(item) for item in names):
        raise ValueError("secret_arguments 는 비어 있지 않은 인자 이름의 배열이다")
    if len(set(names)) != len(names):
        raise ValueError("secret_arguments 에 같은 이름이 두 번 있다")
    if set(names) & set(identifiers):
        raise ValueError("secret_arguments 와 identifiers 에 같은 이름을 둘 수 없다")
    return list(names)


def _tool_formula_free(declared_tool: dict, risk: str) -> str:
    """`tools.<이름>.formula_free` 를 검증해 인자 이름을 낸다. 틀리면 예외다.

    그 인자(배열)에 `=` 로 시작하는 글이 있으면 Control Plane 이 호출을 거절하라는 선언이다. 쓰는 도구에만 둔다.
    """
    name = declared_tool["formula_free"]
    if not isinstance(name, str) or not TOOL_IDENTIFIER_RE.fullmatch(name):
        raise ValueError("formula_free 는 인자 이름 하나다")
    if risk == "READ":
        raise ValueError("formula_free 는 READ 가 아닌 도구에만 선언한다")
    return name


def _tool_unmarked_read(declared_tool: dict, risk: str) -> bool:
    """`tools.<이름>.unmarked_read` 를 검증한다. 틀리면 예외다.

    서버가 도구에 읽기나 쓰기 표시를 하나도 주지 않을 때 이 선언만으로 읽기로 열라는 뜻이다. 표시가 있으면 Control Plane 이 서버의
    표시를 따르므로, 쓰기로 표시된 도구는 이 선언으로 열리지 않는다.
    """
    value = declared_tool["unmarked_read"]
    if type(value) is not bool:
        raise ValueError("unmarked_read 는 true 나 false 다")
    if value and risk != "READ":
        raise ValueError("unmarked_read 는 READ 도구에만 선언한다")
    return value


def _tool_scheduled_write(declared_tool: dict, risk: str) -> dict:
    """`tools.<이름>.scheduled_write` 를 검증해 선언한 칸만 낸다. 틀리면 예외다.

    사용자가 시키면 예약 작업이 묻지 않고 해도 되는, 되돌릴 수 있는 쓰기라는 선언이다. 이 선언만으로 쓰기가 열리지는 않는다.
    `items` 는 사람이 읽을 대상 이름이 든 인자다.
    `ids` 와 `undone_by` 는 대상 번호가 든 인자와 되돌리는 도구이고 함께 적는다. `undone_by` 가 있는 도구인지는 부르는 쪽이 본다.
    돈이 움직이는 도구, 되돌리기 어려운 도구, 밖으로 보내는 도구는 `risk` 와 `outbound` 로 거절한다.
    """
    declared = declared_tool["scheduled_write"]
    if (not isinstance(declared, dict) or "items" not in declared
            or set(declared) - {"items", "ids", "undone_by"}):
        raise ValueError("scheduled_write 는 items 와 선택 칸 ids, undone_by 만 갖는 객체다")
    if risk != "WRITE" or declared_tool.get("outbound") is not False:
        raise ValueError("scheduled_write 는 risk 가 WRITE 이고 outbound 를 false 로 적은 도구에만 선언한다")
    if declared_tool.get("attended_only"):
        raise ValueError("scheduled_write 와 attended_only 를 함께 선언할 수 없다")
    if ("ids" in declared) != ("undone_by" in declared):
        raise ValueError("scheduled_write 의 ids 와 undone_by 는 함께 적는다")
    arguments = [declared[key] for key in ("items", "ids") if key in declared]
    if not all(isinstance(name, str) and TOOL_IDENTIFIER_RE.fullmatch(name) for name in arguments):
        raise ValueError("scheduled_write 의 items 와 ids 는 인자 이름이다")
    if len(set(arguments)) != len(arguments):
        raise ValueError("scheduled_write 의 items 와 ids 는 다른 인자다")
    # 가리는 값은 한 일 목록에 보일 수 없다. `secret_arguments` 를 선언한 도구는 기록의 모든 값을 가린다.
    if "secret_arguments" in declared_tool or any(_secret_argument_name(name) for name in arguments):
        raise ValueError("scheduled_write 는 값을 가리는 인자가 있는 도구에 선언할 수 없다")
    if "undone_by" in declared and not isinstance(declared["undone_by"], str):
        raise ValueError("scheduled_write 의 undone_by 는 도구 이름이다")
    return dict(declared)


def _default_tool_policy(declared: dict) -> str:
    """`default_tool_policy` 를 검증해 `deny`(기본값)나 `ask` 로 낸다. 틀리면 예외다.

    `tools` 에 없는 그 서버의 도구를 거절(`deny`)할지, `schema: 3` 의 도구처럼 호출마다 묻고 읽기 표시가 있는 도구만 상시 허락을
    열지(`ask`) 정한다. 사람이 보지 않는 기본값(선언하지 않은 도구를 읽기로 보는 것 등)은 받지 않는다.
    """
    value = declared.get("default_tool_policy", "deny")
    if not isinstance(value, str) or value not in DEFAULT_TOOL_POLICIES:
        raise ValueError("default_tool_policy 는 deny 나 ask 만 받는다")
    return value


def _tool_call_constraints(tool: dict) -> dict:
    """중계가 토큰을 꺼내기 전에 검사할 MCP 인자 제한이다."""
    value = tool.get("call_constraints")
    if not isinstance(value, dict) or set(value) - {"allowed_values", "optional_values", "required_values_by_method", "argument_names", "profile_file"}:
        raise ValueError("call_constraints 의 선언 칸이 올바르지 않다")
    result = {}
    allowed = value.get("allowed_values", {})
    if not isinstance(allowed, dict):
        raise ValueError("allowed_values 는 인자 이름별 문자열 목록이다")
    normalized = {}
    for key, items in allowed.items():
        if not isinstance(key, str) or not key or not isinstance(items, list) or not items \
                or any(not isinstance(item, str) or not item or item != item.strip() for item in items) \
                or len(set(items)) != len(items):
            raise ValueError("allowed_values 는 중복 없는 비어 있지 않은 문자열 목록이다")
        normalized[key] = items
    if normalized:
        result["allowed_values"] = normalized
    optional = value.get("optional_values", {})
    if not isinstance(optional, dict):
        raise ValueError("optional_values 는 인자 이름별 문자열 목록이다")
    normalized_optional = {}
    for key, items in optional.items():
        if not isinstance(key, str) or not key or not isinstance(items, list) or not items \
                or any(not isinstance(item, str) or not item or item != item.strip() for item in items) \
                or len(set(items)) != len(items):
            raise ValueError("optional_values 는 중복 없는 비어 있지 않은 문자열 목록이다")
        normalized_optional[key] = items
    if normalized_optional:
        result["optional_values"] = normalized_optional
    conditional = value.get("required_values_by_method", {})
    if not isinstance(conditional, dict):
        raise ValueError("required_values_by_method 는 메서드별 인자 값 객체다")
    normalized_conditional = {}
    for method, fields in conditional.items():
        if not isinstance(method, str) or not method or method != method.strip() or not isinstance(fields, dict) or not fields:
            raise ValueError("required_values_by_method 의 메서드와 값이 올바르지 않다")
        field_values = {}
        for key, items in fields.items():
            if not isinstance(key, str) or not key or not isinstance(items, list) or not items \
                    or any(not isinstance(item, str) or not item or item != item.strip() for item in items) \
                    or len(set(items)) != len(items):
                raise ValueError("required_values_by_method 는 중복 없는 문자열 값 목록을 받는다")
            field_values[key] = items
        normalized_conditional[method] = field_values
    if normalized_conditional:
        result["required_values_by_method"] = normalized_conditional
    names = value.get("argument_names", [])
    if not isinstance(names, list) or any(not isinstance(name, str) or not name or name != name.strip() for name in names) \
            or len(set(names)) != len(names):
        raise ValueError("argument_names 는 중복 없는 공백 없는 문자열 목록이다")
    if names:
        result["argument_names"] = names
    profile = value.get("profile_file")
    if profile is not None:
        keys = {"identity_tool", "identity_result_path", "owner_arg", "repo_arg", "path_arg", "paths"}
        if not isinstance(profile, dict) or set(profile) != keys:
            raise ValueError("profile_file 선언의 칸이 올바르지 않다")
        if any(not isinstance(profile.get(key), str) or not profile[key] or profile[key] != profile[key].strip()
               for key in keys - {"paths"}):
            raise ValueError("profile_file 식별자와 인자 이름은 공백 없는 문자열이다")
        paths = profile.get("paths")
        if not isinstance(paths, list) or not paths or any(not isinstance(path, str) or path not in {"README.md", "agent-usage.svg"}
                                                            for path in paths) or len(set(paths)) != len(paths):
            raise ValueError("profile_file 경로는 README.md 와 agent-usage.svg 만 받는다")
        result["profile_file"] = profile
    if not result:
        raise ValueError("call_constraints 는 적어도 하나의 제한이 있어야 한다")
    return result


def _connector_tools(declared: dict, verify_tool: str | None, option_tools: set, mcp_server: str) -> dict:
    """`assistant.json` 의 도구 정책을 검증해 `{도구 이름: {"risk", "approval", "title", "grant", "outbound", "conversation_grant", "identifiers"}}` 로 낸다.

    틀리면 예외다.

    하한보다 느슨한 선언은 고쳐서 받지 않고 거절한다. 조용히 엄격하게 읽으면 선언이 틀린 것을 만든 사람이 모른다.
    `schema: 1` 은 도구 정책을 선언하지 않는다. 대시보드가 부르는 읽기 전용 도구만 정책으로 낸다.
    `grant` 는 그 도구에 상시 허락을 줄 수 있는지다(ADR-065). 기본값을 채운 값이고,
    `approval` 이 `required` 이고 선언이 닫지 않았을 때만 참이다.
    `outbound` 는 그 도구가 데이터를 계정 밖의 사람에게 보낸다는 선언이다. 참인 도구는 상시 허락이 닫혀 있어야 한다.
    `READ` 가 아니고 `approval` 이 `required` 인 도구는 반드시 선언한다. 그 밖의 도구는 빠뜨리면 거짓으로 채운다.
    `conversation_grant` 는 그 도구를 한 대화에서 계속 허용할 수 있는지다(ADR-20261012 / conversation-grant). 참이라고
    선언한 도구만 열고 기본값은 거짓이다. `approval` 이 `required` 이고 밖으로 나가지 않는 도구에만 선언한다.
    `identifiers` 는 승인 카드가 길이로 가리지 않을 식별자 인자의 이름이다(ADR-089). 기본값은 빈 배열이다.
    `attended_only` 는 사람이 연 대화에서만 부를 수 있는 도구라는 선언이다. 참이라고 선언한 도구의 정책에만 싣는다.
    먼저 살펴보기와 예약 작업처럼 사람이 없는 실행의 호출은 Control Plane 이 거절한다.
    `payment_context` 는 Control Plane 이 그 대화의 마지막 결제 넘기기 맥락을 판정 응답에 실어 hook 이 인자로 넣으라는
    선언이다. `READ` 도구에만 둔다. 참이라고 선언한 도구의 정책에만 싣는다.
    `pending` 은 그 도구의 새 승인 줄이 같은 사용자의 같은 도구의 앞선 승인 대기 줄을 닫는다는 선언이다. 값은 `"replace"`
    하나이고 `approval` 이 `required` 인 도구에만 둔다. 선언한 도구의 정책에만 싣는다.
    `secret_arguments` 는 기록에 남기면 안 되는 값을 받는 인자의 이름이다. 위험도와 상관없이 선언하고, 선언한 도구의 정책에만 싣는다.
    `scheduled_write` 는 사람이 허용하면 예약 작업에 열어도 되는, 되돌릴 수 있는 쓰기라는 선언이다. 없으면 닫힌다. 선언한 도구의
    정책에만 싣는다.
    `formula_free` 는 수식으로 읽힐 글을 받지 않을 배열 인자의 이름이다. 무엇을 막는지는 Control Plane 이 정한다. 선언한 도구의 정책에만 싣는다.
    `unmarked_read` 는 서버가 읽기 표시를 주지 않는 도구를 이 선언만으로 읽기로 열라는 뜻이다. `READ` 도구에만 두고, 참일 때만 싣는다.
    """
    call_tools = set(option_tools) if verify_tool is None else {verify_tool} | set(option_tools)
    if declared["schema"] == 1:
        if "tools" in declared or "default_tool_policy" in declared:
            raise ValueError("tools 와 default_tool_policy 는 schema 2 에서만 선언한다")
        return {name: {"risk": "READ", "approval": "none", "title": None, "grant": False, "outbound": False,
                       "conversation_grant": False, "identifiers": []}
                for name in sorted(call_tools)}
    if declared["schema"] != 2:
        raise ValueError("schema 는 1 이나 2 만 받는다")

    tools = declared.get("tools")
    if not isinstance(tools, dict) or not tools:
        raise ValueError("schema 2 의 tools 는 비어 있지 않은 객체다")
    _default_tool_policy(declared)
    policies = {}
    for name, declared_tool in tools.items():
        if not isinstance(name, str) or not TOOL_NAME_RE.match(name):
            raise ValueError("tools 의 키는 도구 이름이다")
        if not isinstance(declared_tool, dict) or set(declared_tool) - {
                "risk", "approval", "title", "grant", "outbound", "conversation_grant", "identifiers", "description",
                "summary", "arg_labels", "attended_only", "payment_context", "pending", "control_plane_only",
                "secret_arguments", "scheduled_write", "formula_free", "call_constraints", "unmarked_read"}:
            raise ValueError("tools 의 값은 risk, approval, title, grant, outbound, conversation_grant, identifiers, description,"
                             " summary, arg_labels, attended_only, payment_context, pending, control_plane_only,"
                             " secret_arguments, scheduled_write, formula_free, call_constraints, unmarked_read 만 갖는 객체다")
        risk = declared_tool.get("risk")
        if not isinstance(risk, str) or risk not in TOOL_RISKS:
            raise ValueError("risk 는 정해 둔 위험도 가운데 하나다")
        default, floor = TOOL_RISK_DEFAULTS[risk]
        approval = declared_tool.get("approval", default)
        if not isinstance(approval, str) or approval not in TOOL_APPROVALS:
            raise ValueError("approval 은 none, required, always 가운데 하나다")
        if TOOL_APPROVALS.index(approval) < TOOL_APPROVALS.index(floor):
            raise ValueError("approval 이 그 위험도의 하한보다 느슨하다")
        title = declared_tool.get("title")
        if "title" in declared_tool and (not isinstance(title, str) or not 1 <= len(title) <= TOOL_TITLE_MAX_CHARS):
            raise ValueError("title 은 1자에서 %d자까지의 문자열이다" % TOOL_TITLE_MAX_CHARS)
        if "grant" in declared_tool:
            # `1` 이나 `0` 을 boolean 으로 받지 않는다.
            if type(declared_tool["grant"]) is not bool:
                raise ValueError("grant 는 true 나 false 다")
            if approval != "required":
                raise ValueError("grant 는 approval 이 required 인 도구에만 선언한다")
        grant = approval == "required" and declared_tool.get("grant") is not False
        # 밖으로 나가는지를 빠뜨린 쓰기를 거짓으로 채우면 만든 사람이 판단하지 않은 도구가 나가지 않는 도구로 읽힌다.
        # 늘 승인을 받는 도구는 허락으로 풀리지 않아 그 칸이 판정을 바꾸지 않으므로 묻지 않는다.
        if risk != "READ" and approval != "always" and "outbound" not in declared_tool:
            raise ValueError("READ 가 아니고 approval 이 always 가 아닌 도구는 outbound 를 true 나 false 로 선언한다")
        outbound = declared_tool.get("outbound", False)
        if type(outbound) is not bool:
            raise ValueError("outbound 는 true 나 false 다")
        # 밖으로 나가는 도구는 호출마다 사람이 본다. 상시 허락이 열려 있으면 고쳐 읽지 않고 거절한다.
        if outbound and (approval != "required" or grant):
            raise ValueError("outbound 가 참인 도구는 approval 이 required 이고 grant 가 false 여야 한다")
        conversation_grant = declared_tool.get("conversation_grant", False)
        if "conversation_grant" in declared_tool:
            if type(conversation_grant) is not bool:
                raise ValueError("conversation_grant 는 true 나 false 다")
            # 밖으로 나가는 도구는 한 대화 안에서도 사람이 매번 본다. 늘 승인을 받는 도구는 허락으로 풀 수 없다.
            if approval != "required" or outbound:
                raise ValueError("conversation_grant 는 approval 이 required 이고 outbound 가 거짓인 도구에만 선언한다")
        identifiers = _tool_identifiers(declared_tool, approval, risk)
        policies[name] = {"risk": risk, "approval": approval, "title": title, "grant": grant, "outbound": outbound,
                          "conversation_grant": conversation_grant, "identifiers": identifiers}
        if "attended_only" in declared_tool:
            if type(declared_tool["attended_only"]) is not bool:
                raise ValueError("attended_only 는 true 나 false 다")
            # 옛 Control Plane 과 옛 정책 비교가 칸 하나로 달라지지 않게 참일 때만 싣는다.
            if declared_tool["attended_only"]:
                policies[name]["attended_only"] = True
        if "secret_arguments" in declared_tool:
            policies[name]["secret_arguments"] = _tool_secret_arguments(declared_tool, identifiers)
        if "scheduled_write" in declared_tool:
            policies[name]["scheduled_write"] = _tool_scheduled_write(declared_tool, risk)
        if "formula_free" in declared_tool:
            policies[name]["formula_free"] = _tool_formula_free(declared_tool, risk)
        if "unmarked_read" in declared_tool and _tool_unmarked_read(declared_tool, risk):
            policies[name]["unmarked_read"] = True
        if "call_constraints" in declared_tool:
            policies[name]["call_constraints"] = _tool_call_constraints(declared_tool)
        if "control_plane_only" in declared_tool:
            if type(declared_tool["control_plane_only"]) is not bool:
                raise ValueError("control_plane_only 는 true 나 false 다")
            if declared_tool["control_plane_only"]:
                policies[name]["control_plane_only"] = True
        if "payment_context" in declared_tool:
            if type(declared_tool["payment_context"]) is not bool:
                raise ValueError("payment_context 는 true 나 false 다")
            # 결제 넘기기 맥락은 결제 내역을 읽는 조회에만 준다. 쓰기 도구의 인자에 넣지 않는다.
            if declared_tool["payment_context"] and risk != "READ":
                raise ValueError("payment_context 는 READ 도구에만 선언한다")
            if declared_tool["payment_context"]:
                policies[name]["payment_context"] = True
        if "pending" in declared_tool:
            if declared_tool["pending"] != "replace":
                raise ValueError("pending 은 replace 만 받는다")
            # 앞 카드를 닫는 것은 사람이 카드마다 고르는 도구에서만 뜻이 있다. 늘 승인 도구와 승인 없는 도구에는 두지 않는다.
            if approval != "required":
                raise ValueError("pending 은 approval 이 required 인 도구에만 선언한다")
            # 옛 Control Plane 과 옛 정책 비교가 칸 하나로 달라지지 않게 선언한 도구에만 싣는다.
            policies[name]["pending"] = "replace"
    for name, policy in policies.items():
        profile = policy.get("call_constraints", {}).get("profile_file")
        if profile is not None:
            identity = policies.get(profile["identity_tool"])
            if identity is None or identity.get("risk") != "READ":
                raise ValueError("profile_file 의 identity_tool 은 선언한 READ 도구다")
        undone_by = policy.get("scheduled_write", {}).get("undone_by")
        # 되돌린 기록은 이 이름의 호출에서 찾는다. 없는 도구를 가리키면 되돌린 대상을 다시 쓰는 것을 막지 못한다.
        if undone_by is not None and (undone_by == name or policies.get(undone_by, {}).get("risk") != "WRITE"):
            raise ValueError("scheduled_write 의 undone_by 는 tools 에 WRITE 로 선언한 다른 도구다")
    for name in call_tools:
        # 대시보드가 승인 없이 부르는 도구다. 읽기 전용이고 승인이 없는 선언만 맞는다.
        if policies.get(name, {}).get("risk") != "READ" or policies[name]["approval"] != "none":
            raise ValueError("확인 도구와 선택지 도구는 tools 에 READ 와 none 으로 선언한다")
    # 판정은 등록 이름으로 도구를 찾는다. 두 도구의 등록 이름이 같으면 어느 정책인지 알 수 없다.
    if len({_hermes_tool_name(mcp_server, name) for name in policies}) != len(policies):
        raise ValueError("tools 의 두 도구가 같은 Hermes 등록 이름이 된다")
    return policies


def _connector_errors(declared) -> tuple:
    """`errors` 표를 `{코드: 공통 어휘}` 와 `{코드: 복구 계약}` 으로 나눠 검증한다(ADR-092).

    항목은 공통 어휘 글이거나 `{category, recovery, details}` 객체다. 객체의 `recovery` 는 복구 어휘 하나이고
    `details` 는 도구 오류에서 넘길 칸 이름의 목록이다. 칸 값의 모양은 실행 경로가 본다.
    `outcome_unknown` 인 객체에는 `retry_key` 와 `upstream` 을 선택해서 선언한다. `retry_key` 는 다시 보낼 때 쓰는 식별자 칸 이름이다
    (ADR-20261013 unknown-retry-key).
    """
    if not isinstance(declared, dict):
        raise ValueError("errors 는 객체다")
    words, contracts = {}, {}
    for code, entry in declared.items():
        if not isinstance(code, str) or not ERROR_CODE_RE.fullmatch(code):
            raise ValueError("errors 의 코드는 대문자, 숫자, 밑줄로 64자까지다")
        upstream = isinstance(entry, dict) and entry.get("upstream") is True
        if isinstance(entry, dict) and "upstream" in entry and not isinstance(entry["upstream"], bool):
            raise ValueError("errors 의 upstream 은 boolean 이다")
        if isinstance(entry, dict) and entry.get("category") == OUTCOME_UNKNOWN:
            # 실행 경로가 504 로 답하는 코드다. 실패로 기록되지 않으므로 복구 어휘와 세부는 없고 재시도 식별자만 싣는다.
            if set(entry) - {"category", "retry_key", "upstream"}:
                raise ValueError("outcome_unknown 인 코드의 객체 항목은 category 와 선택 칸 retry_key, upstream 을 갖는다")
            if "retry_key" in entry and (not isinstance(entry["retry_key"], str) or not RETRY_KEY_RE.fullmatch(entry["retry_key"])):
                raise ValueError("errors 의 retry_key 는 영문자로 시작하는 영문자, 숫자, 밑줄 32자까지다")
            contracts[code] = {"recovery": None, "details": (), "retry_key": entry.get("retry_key"), "upstream": upstream}
            words[code] = OUTCOME_UNKNOWN
            continue
        if isinstance(entry, dict):
            if "category" not in entry or set(entry) - {"category", "recovery", "details", "upstream"}:
                raise ValueError("errors 의 객체 항목은 category 와 선택 칸 recovery, details, upstream 을 갖는다")
            recovery = entry.get("recovery")
            details = entry.get("details", [])
            if recovery is not None and recovery not in ERROR_RECOVERIES:
                raise ValueError("errors 의 recovery 는 복구 어휘 가운데 하나다")
            if (not isinstance(details, list) or len(details) > ERROR_DETAILS_MAX
                    or any(not isinstance(key, str) or not FIELD_KEY_RE.fullmatch(key) for key in details)
                    or len(set(details)) != len(details)):
                raise ValueError("errors 의 details 는 겹치지 않는 칸 이름 %d개까지다" % ERROR_DETAILS_MAX)
            entry = entry["category"]
            contracts[code] = {"recovery": recovery, "details": tuple(details), "retry_key": None, "upstream": upstream}
        if not isinstance(entry, str) or entry not in ERROR_WORDS:
            raise ValueError("errors 의 값은 공통 어휘 다섯 가운데 하나다")
        words[code] = entry
    return words, contracts


# 사건 감지 선언의 칸 이름, 라벨, 링크 모양이다(ADR-20261105 / event-watch).
EVENT_FIELD_RE = re.compile(r"^[a-z][a-z0-9_]{0,63}$")
EVENT_LABEL_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
EVENT_SKIP_LABELS_MAX = 20
EVENT_NOUN_MAX_CHARS = 20
EVENT_LINK_MAX_CHARS = 300
EVENT_QUOTA_PATTERN_MAX_CHARS = 100
EVENT_ZONE_RE = re.compile(r"^[A-Za-z_]{1,30}(/[A-Za-z0-9_+-]{1,30}){1,2}$")

# `args` 의 값이 이 글과 정확히 같으면 조회 시작 시각(밀리초 epoch 정수)이 들어갈 자리다.
EVENT_SINCE = "{since}"


def _event_args(args) -> bool:
    """조회 도구에 넣을 인자의 모양이 맞는가. 글 안에 섞인 자리는 받지 않는다."""
    return (isinstance(args, dict) and all(isinstance(key, str) and EVENT_FIELD_RE.match(key) for key in args)
            and all(type(value) in (str, int, bool) for value in args.values())
            and all(not isinstance(value, str) or value == EVENT_SINCE or "{" not in value for value in args.values()))


def _event_quota(quota, fields: list):
    """`event_watch.quota` 를 검증한다. 틀리면 예외다.

    하루 한도와 그 가운데 대화 몫으로 남길 건수, 초기화하는 시간대, 한도를 함께 쓰는 단위(`project`)를 연결 칸의 값에서 꺼내는 규칙,
    답을 받지 못한 호출을 셀 건수다. `project.pattern` 의 묶음 하나가 단위의 이름이라 비밀값 칸은 고르지 못한다.
    """
    if not isinstance(quota, dict) or set(quota) != {"daily_limit", "reserved", "reset_zone", "project", "unanswered"}:
        raise ValueError("event_watch.quota 는 daily_limit, reserved, reset_zone, project, unanswered 를 모두 갖는다")
    daily, reserved = quota["daily_limit"], quota["reserved"]
    if type(daily) is not int or type(reserved) is not int or not 0 <= reserved < daily:
        raise ValueError("event_watch.quota 의 reserved 는 0 이상이고 daily_limit 보다 작은 정수다")
    zone = quota["reset_zone"]
    if not isinstance(zone, str) or not EVENT_ZONE_RE.fullmatch(zone):
        raise ValueError("event_watch.quota.reset_zone 은 `지역/도시` 꼴의 시간대 이름이다")
    project = quota["project"]
    if not isinstance(project, dict) or set(project) != {"field", "pattern"}:
        raise ValueError("event_watch.quota.project 는 field 와 pattern 을 갖는다")
    if not any(field["key"] == project["field"] and not field.get("secret", False) for field in fields):
        raise ValueError("event_watch.quota.project.field 는 비밀값이 아닌 연결 칸이다")
    pattern = project["pattern"]
    try:
        groups = re.compile(pattern).groups if isinstance(pattern, str) and len(pattern) <= EVENT_QUOTA_PATTERN_MAX_CHARS else 0
    except re.error:
        groups = 0
    if groups != 1:
        raise ValueError("event_watch.quota.project.pattern 은 묶음이 하나인 %d자까지의 정규식이다" % EVENT_QUOTA_PATTERN_MAX_CHARS)
    unanswered = quota["unanswered"]
    if (not isinstance(unanswered, dict) or set(unanswered) != {"list", "read"}
            or any(type(value) is not int or value < 1 for value in unanswered.values())):
        raise ValueError("event_watch.quota.unanswered 는 1 이상의 정수 list 와 read 를 갖는다")
    return {"daily_limit": daily, "reserved": reserved, "reset_zone": zone, "project": dict(project), "unanswered": dict(unanswered)}


def _connector_event_watch(declared: dict, tools: dict, fields: list):
    """`assistant.json` 의 `event_watch` 를 검증한다. 없으면 None 이고 틀리면 예외다(ADR-20261105 / event-watch).

    조회 도구는 `tools` 에 READ 와 none 으로 선언한 도구다. Control Plane 이 승인 없이 실행 밖에서 부르기 때문이다.
    `args` 의 값이 `{since}` 이면 대시보드가 조회 시작 시각(밀리초 epoch 정수)으로 바꾼다. `quota` 는 그 서비스의 하루 한도다.
    돌려줄 칸은 `id`, `received_at`, `labels` 셋으로 고정이다. 제목과 본문 칸을 이 선언으로 내보낼 수 없다.
    """
    watch = declared.get("event_watch")
    if watch is None:
        return None
    required = {"tool", "args", "items", "id", "received_at", "labels", "noun", "link"}
    if not isinstance(watch, dict) or not required <= set(watch) or set(watch) - required - {"page_token", "skip_labels", "quota"}:
        raise ValueError("event_watch 는 tool, args, items, id, received_at, labels, noun, link 와 선택 칸 page_token, "
                         "skip_labels, quota 만 갖는다")
    policy = tools.get(watch["tool"]) if isinstance(watch["tool"], str) else None
    if policy is None or policy["risk"] != "READ" or policy["approval"] != "none":
        raise ValueError("event_watch.tool 은 tools 에 READ 와 none 으로 선언한 도구다")
    args = watch["args"]
    if not _event_args(args):
        raise ValueError("event_watch.args 는 칸 이름과 글, 정수, boolean 값이고 시각 자리는 값 전체가 {since} 인 것뿐이다")
    if any(not isinstance(watch[key], str) or not EVENT_FIELD_RE.match(watch[key])
           for key in ("items", "id", "received_at", "labels")):
        raise ValueError("event_watch 의 items, id, received_at, labels 는 칸 이름이다")
    page = watch.get("page_token")
    if page is not None and (not isinstance(page, dict) or set(page) != {"result", "arg"}
                             or any(not isinstance(value, str) or not EVENT_FIELD_RE.match(value) for value in page.values())
                             or page["arg"] in args):
        raise ValueError("event_watch.page_token 은 결과 칸 result 와 args 에 없는 인자 arg 다")
    skip = watch.get("skip_labels", [])
    if (not isinstance(skip, list) or len(skip) > EVENT_SKIP_LABELS_MAX
            or any(not isinstance(label, str) or not EVENT_LABEL_RE.match(label) for label in skip)):
        raise ValueError("event_watch.skip_labels 는 라벨 이름 %d개까지다" % EVENT_SKIP_LABELS_MAX)
    noun, link = watch["noun"], watch["link"]
    if not isinstance(noun, str) or not 1 <= len(noun.strip()) <= EVENT_NOUN_MAX_CHARS:
        raise ValueError("event_watch.noun 은 %d자까지의 글이다" % EVENT_NOUN_MAX_CHARS)
    if (not isinstance(link, str) or not link.startswith("https://") or len(link) > EVENT_LINK_MAX_CHARS
            or link.count("{id}") != 1 or link.replace("{id}", "").count("{") or any(ch.isspace() for ch in link)):
        raise ValueError("event_watch.link 는 {id} 자리 하나를 가진 https 주소다")
    return {"tool": watch["tool"], "args": dict(args),
            "quota": None if watch.get("quota") is None else _event_quota(watch["quota"], fields), "items": watch["items"], "id": watch["id"],
            "received_at": watch["received_at"], "labels": watch["labels"], "page_token": page,
            "skip_labels": frozenset(skip), "noun": noun.strip(), "link": link}


# 파일 보내기 선언의 상한이다. 요청 본문이 이 크기에 맞춰 커지므로 플러그인이 끝없이 늘리지 못한다.
FILE_SEND_MAX_BYTES = 25 * 1024 * 1024
FILE_SEND_LABEL_MAX_CHARS = 30


def _connector_file_send(declared: dict, tools: dict, transport: str):
    """`assistant.json` 의 `file_send` 를 검증한다. 없으면 None 이고 틀리면 예외다.

    보낼 도구는 모델에게 보이지 않는 쓰기 도구여야 한다. 주인과 받는 주소는 Control Plane 이 확인하므로 모델이 플러그인 도구를 직접 부르지 못하게 한다.
    """
    sending = declared.get("file_send")
    if sending is None:
        return None
    if not isinstance(sending, dict) or set(sending) != {"tool", "label", "max_bytes", "address"}:
        raise ValueError("file_send 는 tool, label, max_bytes, address 만 갖는다")
    policy = tools.get(sending["tool"]) if isinstance(sending["tool"], str) else None
    if policy is None or policy["risk"] != "WRITE" or not policy.get("control_plane_only"):
        raise ValueError("file_send.tool 은 tools 에 WRITE 와 control_plane_only 로 선언한 도구다")
    if transport != "stdio":
        raise ValueError("file_send 는 로컬 플러그인만 선언한다")
    label = sending["label"]
    if (not isinstance(label, str) or not 1 <= len(label.strip()) <= FILE_SEND_LABEL_MAX_CHARS
            or any(ord(ch) < 0x20 for ch in label)):
        raise ValueError("file_send.label 은 %d자까지의 글이다" % FILE_SEND_LABEL_MAX_CHARS)
    if type(sending["max_bytes"]) is not int or not 1 <= sending["max_bytes"] <= FILE_SEND_MAX_BYTES:
        raise ValueError("file_send.max_bytes 는 25MiB 까지의 정수다")
    address = sending["address"]
    if not isinstance(address, str) or not re.fullmatch(r"[a-z][a-z0-9_]{0,39}", address):
        raise ValueError("file_send.address 는 확인 도구의 결과에서 본인 주소를 읽을 칸 이름이다")
    return {"tool": sending["tool"], "label": label.strip(), "max_bytes": sending["max_bytes"], "address": address}
