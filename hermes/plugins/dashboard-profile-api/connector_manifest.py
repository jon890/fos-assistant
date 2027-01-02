"""운영 목록의 플러그인을 읽고 검증해 카탈로그로 낸다."""

from __future__ import annotations

import os
import threading
from .connector.guard.core import _guard_manifest
from .connector.declaration.description import _tool_descriptions, _tool_summaries
from .connector_appearance import _tool_arg_labels
from .connector.declaration.snapshot import _snapshot_manifest
from .connector.transport.remote import _catalog_remote, _is_remote, _remote_server, _remote_server_matches
from .connector.binding.launch import _is_launcher, _launcher_current, _launcher_inner
from .connector.declaration.standard import _standard_declaration
from .connector_oauth_providers import REMOTE_TOKEN_URL_KEY, _catalog_oauth, _normalize_oauth

# 옛 기능 모듈의 import 계약을 유지하려고 이동한 이름도 다시 내보낸다.

from .common import (
    BASE_ENV_KEYS,
    CONTROL_PLANE_MCP,
    logger,
)

from .connector_appearance import (
    _connector_icon,
    _connector_link, _connector_tier,
)

from .connector_policy import (
    _canonical_server_name,
    _connector_errors,
    _connector_event_watch,
    _connector_file_send,
    _connector_fields,
    _connector_tools,
    _default_tool_policy,
    _hermes_tool_name,
    _tool_identifiers,
)

from .connector_manifest_io import (_MissingPluginRoot, _connector_roots, _connector_command,
                                    _read_assistant_json, _read_connector_json, _read_mcp_definition,
                                    _read_plugin_manifest, _read_plugin_manifests)
from .connector_release import RELEASE_FIELDS, _release_fields
from .connector_schema import (
    BIND_MODE,
    CONNECTOR_COMMAND_ENV,
    CONNECTOR_ID_RE,
    CONNECTOR_ROOTS_ENV,
    CONNECTOR_SKILL_MAX_CHARS,
    CONNECTOR_SKILL_MAX_FILES,
    CONNECTOR_SKILL_PARTS,
    CONNECTOR_STATE,
    ENV_NAME_RE,
    ERROR_CODE_RE,
    ERROR_DETAILS_MAX,
    ERROR_RECOVERIES,
    ERROR_WORDS,
    FIELD_KEY_RE,
    HERMES_TOOL_NAME_MAX_CHARS,
    HERMES_TOOL_PREFIX_MAX_CHARS,
    LINK_KINDS,
    OUTCOME_UNKNOWN,
    OWNER_ATTACHMENTS_ENV_RE,
    OWNER_ATTACHMENTS_VALUE_RE,
    OWNER_BROWSER_LOGIN_URL_MAX_CHARS,
    OWNER_BROWSER_VALUE_RE,
    OWNER_OUTPUT_VALUE_RE,
    PLUGIN_ROOT_REF,
    SECRET_ARGUMENT_NAMES,
    SECRET_ARGUMENT_SUFFIXES,
    SERVER_NAME_RE,
    TOOL_APPROVALS,
    TOOL_IDENTIFIER_RE,
    TOOL_NAME_RE,
    TOOL_RISKS,
    TOOL_RISK_DEFAULTS,
    TOOL_TITLE_MAX_CHARS,
    _connector_binding_flags,
)

from .connector.declaration.owner_env import _connector_owner_env
from .connector.binding.server_match import _server_matches
from .connector.declaration.owned_sites import _owned_sites, _with_catalog_owned_sites
from .connector.declaration.agent_skills import _catalog_agent_skills, _plugin_and_agent_skills
from .connector_skills import _connector_skills, _skill_name
from .connector.declaration.companions import _companions
from .connector.declaration.scheduled_tasks import _scheduled_tasks
from .connector.declaration.use_cases import _declared_use_cases
from .connector.declaration.briefing import _briefing


def _appearance_or_none(connector_id: str, name: str, read):
    """카드 칸 하나를 읽는다. 틀리면 그 칸만 None 으로 두고 경고를 남긴다(ADR-20261008 connector-card).

    카탈로그는 도구 정책 판정과 바인딩 설치도 먹이므로, 장식 칸 하나 때문에 플러그인을 빼지 않는다.
    로그에는 경로와 값을 싣지 않고 직접 낸 사유만 적는다.
    """
    try:
        return read()
    except Exception as error:
        reason = str(error) if type(error) is ValueError else type(error).__name__
        logger.warning("dashboard-profile-api: 플러그인 %r 의 %s 칸을 버렸다: %s", connector_id, name, reason)
        return None


def _verify_tool(declared: dict, optional: bool) -> str | None:
    """`verify.tool` 이다. `optional` 이면 `verify` 를 아예 적지 않을 수 있고 그때 None 이다. 적었는데 틀리면 언제나 예외다.

    Control Plane 이 중계하는 원격 플러그인만 뺄 수 있다. Control Plane 이 원격 서버의 도구 목록을 받아 연결을 확인하기 때문이다.
    칸도 단추도 없는 서버는 `login: none` 을 적었을 때만 중계한다. 로컬 플러그인에는 그 길이 없다.
    """
    if optional and "verify" not in declared:
        return None
    verify = declared.get("verify")
    if (not isinstance(verify, dict) or not isinstance(verify.get("tool"), str)
            or not TOOL_NAME_RE.match(verify["tool"])):
        raise ValueError("verify.tool 은 도구 이름이다")
    return verify["tool"]


def _open_login(declared: dict, remote: bool, fields: list) -> bool:
    """`login` 이다. 로그인 없이 쓰는 원격 서버만 `none` 을 적는다. 적었는데 틀리면 예외다.

    선언을 요구하는 까닭은 단추 선언을 빠뜨렸거나 틀린 플러그인이 로그인 없는 서버로 읽혀 토큰 없이 연결되지 않게 하려는 것이다.
    """
    if "login" not in declared:
        return False
    if declared["login"] != "none" or not remote or declared["schema"] != 2 or fields or "oauth" in declared:
        raise ValueError("login 은 칸과 단추 없이 도구를 선언한 원격 플러그인의 none 만 받는다")
    return True


def _load_connector(connector_id: str, entry: dict) -> dict:
    """plugin 디렉터리의 플러그인 manifest 와 `assistant.json`(옛 이름 `connector.json`), MCP 정의를 읽어 검증한다. 틀리면 예외다.

    형식 규칙은 `connectors/README.md` 의 「assistant.json」 이 소유한다(ADR-20261026 / plugin-standard-format).
    """
    root = entry["root"]
    if not CONNECTOR_ID_RE.match(connector_id):
        raise ValueError("플러그인 이름이 올바르지 않다")
    if root.resolve() != root:
        raise ValueError("connector 경로에 심볼릭 링크가 있다")
    manifests = _read_plugin_manifests(root)
    plugin = manifests[0]
    if plugin.get("name") != connector_id:
        raise ValueError("플러그인 manifest 의 이름이 운영 목록과 다르다")

    declared = _read_assistant_json(root)
    # `assistant.json` 이 없으면 표준 플러그인이다. 선언을 manifest 와 MCP 정의에서 만들고 같은 검증을 거친다.
    standard = declared is None
    mcp = _read_mcp_definition(root, plugin)
    if standard:
        # 운영자 env 는 `assistant.json` 의 `operator_env` 로만 선언한다. 표준 플러그인의 env 는 모두 사용자 칸이다.
        if entry["env"]:
            raise ValueError("assistant.json 이 없는 플러그인의 운영 목록 항목에 env 가 있다")
        declared = _standard_declaration(connector_id, plugin, mcp)
    elif not isinstance(declared, dict) or type(declared.get("schema")) is not int or declared["schema"] not in (1, 2):
        raise ValueError("schema 는 1 이나 2 만 받는다")
    if declared.get("id") != connector_id:
        raise ValueError("id 가 운영 목록의 이름과 다르다")
    if (not isinstance(declared.get("title"), str) or not declared["title"]
            or not isinstance(declared.get("description", ""), str)):
        raise ValueError("title 과 description 은 문자열이다")
    icon = _appearance_or_none(connector_id, "icon", lambda: _connector_icon(root, declared.get("icon")))
    link = _appearance_or_none(connector_id, "link", lambda: _connector_link(declared.get("link")))
    readme_url = _appearance_or_none(connector_id, "readme_url", lambda: _connector_link(declared.get("readme_url")))
    link_kind = declared["link_kind"] if declared.get("link_kind") in LINK_KINDS else "service"
    release = _release_fields(lambda name, read: _appearance_or_none(connector_id, name, read), manifests, root, declared)
    fields = _connector_fields(declared.get("fields"))
    field_env = {field["env"] for field in fields}
    operator_env = declared.get("operator_env", [])
    if (not isinstance(operator_env, list)
            or any(not isinstance(name, str) or not ENV_NAME_RE.fullmatch(name) or name in BASE_ENV_KEYS
                   for name in operator_env)
            or len(set(operator_env)) != len(operator_env) or set(operator_env) & field_env):
        raise ValueError("operator_env 는 칸과 겹치지 않는 env 이름 목록이다")
    if set(operator_env) - set(entry["env"]):
        raise ValueError("operator_env 의 값이 운영 목록에 없다")
    (owner_attachments_env, owner_output_env, owner_browser_env, owner_browser_login_url,
     owner_env) = _connector_owner_env(declared, field_env, operator_env)
    operator_secrets = declared.get("operator_secrets", [])
    if not isinstance(operator_secrets, list) or any(not isinstance(name, str) for name in operator_secrets):
        raise ValueError("operator_secrets 는 env 이름 목록이다")
    if operator_secrets:
        # 조용히 무시하면 비밀이 필요한 플러그인의 확인이 까닭 없이 실패한다. 받지 못하는 칸임을 밝힌다(ADR-046).
        raise ValueError("operator_secrets 는 아직 지원하지 않는다")
    errors, error_contracts = _connector_errors(declared.get("errors", {}))
    if not isinstance(mcp, dict):
        raise ValueError("MCP manifest 는 객체여야 한다")
    if "mcpServers" in mcp:
        if set(mcp) != {"mcpServers"}:
            raise ValueError("MCP manifest 에 다른 필드가 있다")
        mcp = mcp["mcpServers"]
    if not isinstance(mcp, dict) or len(mcp) != 1:
        raise ValueError("MCP 서버 하나만 허용한다")
    mcp_server, server = next(iter(mcp.items()))
    # 맞춘 이름으로 견준다. `fos_assistant` 나 `FOS-Assistant` 처럼 글자만 다른 이름도 Control Plane MCP 의 이름으로 읽힐 수 있어
    # 그 플러그인의 도구가 Control Plane 도구와 같은 이름 공간에 놓인다.
    if (not SERVER_NAME_RE.match(mcp_server)
            or _canonical_server_name(mcp_server) == _canonical_server_name(CONTROL_PLANE_MCP)):
        raise ValueError("MCP 서버 이름이 올바르지 않다")
    if len(_hermes_tool_name(mcp_server, "")) > HERMES_TOOL_PREFIX_MAX_CHARS:
        raise ValueError("MCP 서버 이름이 길어 등록 이름의 앞부분이 %d자를 넘는다" % HERMES_TOOL_PREFIX_MAX_CHARS)
    # `type` 이 없거나 `stdio` 면 자식 프로세스로 띄우는 로컬 서버이고, `http` 면 원격 MCP 다(ADR-20261026 remote-mcp-plugin).
    transport = server.get("type", "stdio") if isinstance(server, dict) else None
    if transport not in ("stdio", "http"):
        raise ValueError("MCP 서버 정의 모양이 올바르지 않다")
    remote = transport == "http"
    open_login = not standard and _open_login(declared, remote, fields)
    verify_tool = None if standard else _verify_tool(
        declared, remote and bool(fields or declared.get("oauth") or open_login))
    if remote:
        definition = _remote_server(entry, server, declared, fields)
    elif entry.get("url") is not None or "headers" in declared:
        raise ValueError("로컬 MCP 서버는 운영 목록의 url 과 headers 선언을 받지 않는다")
    elif (set(server) - {"type", "command", "args", "env"}
            or not isinstance(server.get("args"), list) or not isinstance(server.get("env"), dict)):
        raise ValueError("MCP 서버 정의 모양이 올바르지 않다")
    optional_env = frozenset(field["env"] for field in fields if field.get("required", True) is False)
    # `oauth.token_env` 는 다른 칸이 틀려도 이름만 맞으면 env 합에 넣는다. 그래야 `oauth` 만 버리고 붙여 넣기 연결이 남는다.
    declared_oauth = declared.get("oauth")
    oauth_env = declared_oauth.get("token_env") if isinstance(declared_oauth, dict) and not remote else None
    # 칸, 운영자, 주인, 실행기 env 와 겹치는 이름은 통로 주소 자리로 보지 않는다. 비우면 그 값이 사라진다.
    oauth_env = ({oauth_env} if isinstance(oauth_env, str) and ENV_NAME_RE.match(oauth_env)
                 and oauth_env not in field_env | set(operator_env) | owner_env | BASE_ENV_KEYS
                 and not oauth_env.startswith("FOS_ASSISTANT_CONNECTOR_VAULT_") else set())
    if not remote and set(server["env"]) != field_env | set(operator_env) | owner_env | oauth_env:
        raise ValueError("MCP 서버 env 가 fields 와 operator_env, owner_attachments_env, owner_output_env, "
                         "owner_browser_env, oauth.token_env 의 합과 다르다")
    retired_browser_env = declared.get("retired_owner_browser_env")
    if retired_browser_env is not None and (
            remote or owner_browser_env is not None or not isinstance(retired_browser_env, str)
            or not ENV_NAME_RE.fullmatch(retired_browser_env)
            or retired_browser_env in field_env | set(operator_env) | owner_env | oauth_env | BASE_ENV_KEYS
            or retired_browser_env.startswith("FOS_ASSISTANT_CONNECTOR_")):
        raise ValueError("retired_owner_browser_env 는 현재 쓰지 않는 로컬 MCP 서버 env 이름 하나다")
    oauth = None
    if declared_oauth is not None:
        try:
            oauth = _normalize_oauth(declared_oauth, fields, field_env | set(operator_env) | owner_env, remote,
                                     definition["headers"] if remote else ())
        except ValueError as error:
            # 틀린 선언은 단추만 뺀다. 플러그인 전체를 빼면 붙여 넣기 연결까지 끊긴다(스펙 DECISION11).
            logger.warning("dashboard-profile-api: %s 의 oauth 선언을 쓰지 않는다: %s", connector_id, error)
    if remote and not standard and verify_tool is None and not fields and oauth is None and not open_login:
        # 단추 선언이 틀려 빠졌는데 확인 도구도 없으면 아무것도 확인하지 않고 연결된다.
        raise ValueError("연결할 칸도 쓸 수 있는 단추도 없고 login 이 none 도 아니다")
    for name, value in ({} if remote else server["env"]).items():
        # 비밀값 원문이나 다른 변수의 참조를 받지 않는다. 선택 칸만 빈 기본값 참조를 쓸 수 있다.
        if value != "${%s}" % name and not (name in optional_env and value == "${%s:-}" % name):
            raise ValueError("MCP 서버 env 는 자기 이름의 참조만 허용한다")
    args = []
    for arg in ([] if remote else server["args"]):
        if not isinstance(arg, str):
            raise ValueError("MCP 서버 인자는 문자열이다")
        if arg.startswith(PLUGIN_ROOT_REF + "/"):
            target = root / arg[len(PLUGIN_ROOT_REF) + 1:]
            if target.resolve() != target or not target.is_relative_to(root) or not target.is_file():
                raise ValueError("MCP 서버 인자의 파일이 plugin 안의 링크 없는 파일이 아니다")
            arg = str(target)
        elif "$" in arg:
            raise ValueError("MCP 서버 인자에 plugin root 밖의 치환이 있다")
        args.append(arg)
    # 실행 파일은 manifest 가 정하지 못한다. 운영 목록의 값이나 기본 실행 파일만 쓴다. 원격 서버에는 실행 파일이 없다.
    command = None if remote else entry["command"] or _connector_command()
    if not remote and (command is None or not os.access(command, os.X_OK)):
        raise ValueError("플러그인 실행 파일이 없거나 실행할 수 없다")

    # 옛 설치는 스킬 본문을 `SOUL.md` 에 써 지침으로 넣고 skills toolset 은 열지 않는다.
    # 바인딩 설치는 스킬 디렉터리를 그 profile 의 스킬로 복사한다. 둘 다 같은 디렉터리를 읽는다.
    skills = plugin.get("skills", "./skills")
    if isinstance(skills, str):
        skills = [skills]
    if not isinstance(skills, list) or any(not isinstance(item, str) for item in skills):
        raise ValueError("스킬 경로 목록이 올바르지 않다")
    skill_dirs = []
    for item in skills:
        path = root / item
        if not path.resolve().is_relative_to(root) or not path.is_dir() or path.resolve() != path.absolute():
            raise ValueError("스킬은 plugin 안의 링크 없는 디렉터리여야 한다")
        skill_dirs.append(path.resolve())
    installed_skills, agent_skills = _plugin_and_agent_skills(root, declared, skill_dirs)
    use_cases, start_use_case = _declared_use_cases(connector_id, None if standard else declared)

    companions = _companions(connector_id, None if standard else declared.get("companions"))

    option_tools = {field["options"]["tool"] for field in fields if "options" in field}
    # 표준 플러그인은 도구 정책을 선언하지 않는다. Control Plane 이 그 서버의 도구를 모두 호출마다 승인으로 판정한다.
    tools = {} if standard else _connector_tools(declared, verify_tool, option_tools, mcp_server)
    # `ask` 는 tools 에 없는 도구를 표준 플러그인처럼 호출마다 묻는다. 칸이 없거나 `deny` 면 지금처럼 거절한다.
    default_tool_policy = "deny" if standard or declared["schema"] != 2 else _default_tool_policy(declared)
    # 원격 서버는 자식 프로세스의 env 로 건네는 선언을 받지 않았다. snapshot 은 자식 프로세스의 인자로 켜므로 없다.
    snapshot = None
    if not remote:
        env = {name: "${%s}" % name for name in server["env"]}
        # 운영자 env 는 profile `.env` 를 거치지 않는다. 운영 목록의 값을 서버 정의에 직접 넣는다.
        env.update({name: entry["env"][name] for name in operator_env})
        # 주인의 첨부 디렉터리와 플러그인 출력 디렉터리도 profile `.env` 를 거치지 않는다. 바인딩 설치가 이 빈 값을 그 디렉터리로 바꾼다.
        # 주인을 모르는 설치는 빈 값 그대로 두어 플러그인이 사용자 첨부를 읽지 않고 파일을 쓰지 않는다.
        # 브라우저 중계 주소도 같다. 바인딩 설치가 이 빈 값을 그 바인딩의 중계 주소로 바꾼다.
        env.update({name: "" for name in owner_env})
        snapshot = _snapshot_manifest(declared, server, tools, set(server["env"]) | set(entry["env"]))
        definition = {"command": command, "args": args, "env": env, "enabled": True}
    briefing = None
    if "briefing" in declared:
        briefing = _appearance_or_none(connector_id, "briefing", lambda: _briefing(declared, tools))
    call_tools = option_tools if verify_tool is None else {verify_tool} | option_tools
    if briefing and "tool" in briefing:
        call_tools.add(briefing["tool"])
    excluded = sorted(name for name, policy in tools.items()
                      if policy["risk"] in {"FINANCIAL", "PURCHASE"} or policy.get("control_plane_only"))
    if excluded:
        definition["tools"] = {"exclude": excluded}
    return {
        "id": connector_id,
        "schema": declared["schema"],
        "title": declared["title"],
        "description": declared.get("description", ""),
        "icon": icon,
        "link": link,
        "readme_url": readme_url,
        "link_kind": link_kind, "tier": _connector_tier(connector_id, declared),
        **release,
        "fields": fields,
        "verify": None if verify_tool is None else {"tool": verify_tool},
        "mcp_server": mcp_server,
        # 대시보드 plugin 이 그 서버에 붙는 방식이다. 카탈로그 응답에는 싣지 않는다.
        "transport": transport,
        # 로그인 없는 원격 서버인가. Control Plane 중계로만 설치한다.
        "open_login": open_login,
        "operator_env": frozenset(operator_env),
        "owner_attachments_env": owner_attachments_env,
        "owner_output_env": owner_output_env,
        "owner_browser_env": owner_browser_env,
        "retired_owner_browser_env": retired_browser_env,
        "owner_browser_login_url": owner_browser_login_url,
        "optional_env": optional_env,
        # 정규화한 `oauth` 선언이다. 선언이 없거나 틀리면 None 이다. `token_env` 는 위 `oauth_env` 로 서버 env 에 남을 수 있다.
        "oauth": oauth,
        # 원격 플러그인은 자식 env 대신 `_open_connector_session` 이 이 key 로 통로 주소를 읽는다.
        "oauth_env": REMOTE_TOKEN_URL_KEY if remote and oauth is not None else next(iter(oauth_env), None),
        "errors": errors,
        "error_contracts": error_contracts,
        **_connector_binding_flags(declared),
        "skills": installed_skills, "agent_skills": agent_skills,
        # 대시보드가 `call` 로 부를 수 있는 도구다. 도구 정책인 `tools` 와 뜻이 다르다.
        "call_tools": frozenset(call_tools),
        "briefing": briefing,
        "tools": tools,
        "default_tool_policy": default_tool_policy,
        "snapshot": snapshot,
        "event_watch": None if standard else _connector_event_watch(declared, tools, fields),
        "file_send": None if standard else _connector_file_send(declared, tools, transport),
        "tool_descriptions": _tool_descriptions(declared),
        "tool_summaries": _tool_summaries(declared),
        "tool_arg_labels": {name: _tool_arg_labels(tool) for name, tool in declared.get("tools", {}).items()},
        "use_cases": use_cases, "start_use_case": start_use_case, "owned_sites": _owned_sites(connector_id, declared, owner_browser_env),
        "companions": companions,
        # 정기 작업의 스킬은 이 플러그인이 설치하는 스킬이어야 한다. 표준 플러그인은 선언 파일이 없다.
        "scheduled_tasks": [] if standard else _scheduled_tasks(connector_id, declared.get("scheduled_tasks"), set(installed_skills)),
        "server": definition,
    }


# 일반 점검 경고와 별도로, 정상 설치를 아직 확인하지 못한 등록 항목만 기억한다.
_missing_roots = {}
_missing_roots_lock = threading.Lock()


def _connector_manifest(connector_id: str) -> dict | None:
    """운영 목록에 있고 검증을 통과한 플러그인의 manifest 다. 설치 폴더 부재는 복구 전까지 한 번만 경고한다."""
    entry = _connector_roots().get(connector_id)
    if entry is None:
        logger.warning("dashboard-profile-api: 플러그인 %r 가 운영 목록에 없다", connector_id)
        return None
    registration = (connector_id, entry["root"])
    with _missing_roots_lock:
        previous_missing = _missing_roots.get(registration)
    try:
        manifest = _guard_manifest(_load_connector(connector_id, entry), _read_assistant_json(entry["root"]) or {})
    except _MissingPluginRoot:
        with _missing_roots_lock:
            # 중복 경고를 생략해도, 먼저 시작한 정상 조회가 이번 부재를 지우지 못하게 표식을 바꾼다.
            already_missing = registration in _missing_roots
            _missing_roots[registration] = object()
            if already_missing:
                return None
        logger.warning("dashboard-profile-api: 플러그인 %r 의 설치 디렉터리 부재", connector_id)
        return None
    except Exception as error:
        # 파일 내용과 운영 경로를 로그에 싣지 않는다. 직접 낸 사유만 그대로 적는다.
        reason = str(error) if type(error) is ValueError else type(error).__name__
        logger.warning("dashboard-profile-api: 플러그인 %r 를 쓸 수 없다: %s", connector_id, reason)
        return None
    if previous_missing is not None:
        with _missing_roots_lock:
            if _missing_roots.get(registration) is previous_missing:
                del _missing_roots[registration]
    return manifest


def _connector_catalog() -> dict[str, dict]:
    """운영 목록의 플러그인 가운데 검증을 통과한 manifest 다."""
    manifests = {name: _connector_manifest(name) for name in _connector_roots()}
    return {name: manifest for name, manifest in manifests.items() if manifest is not None}


def _entry_mode(entry) -> str | None:
    """소유 기록 항목의 설치 방식이다."""
    return entry.get("mode") if isinstance(entry, dict) else None


def _connector_catalog_response():
    """검증을 통과한 플러그인의 카탈로그다. 운영자 env 의 이름과 값, 오류 대응 표, 스킬 본문은 담지 않는다.

    `assistant.json` 이 없는 표준 플러그인(`schema: 3`)도 싣는다. 확인 도구가 없는 플러그인은 `verify` 가 null 이다.

    `skills` 는 붙인 에이전트에 설치할 수 있는 스킬의 이름이다(에이전트용 스킬 포함, `_catalog_agent_skills`). 이름 순이다.
    `owner_browser` 는 사용자 브라우저를 쓰는 플러그인인지이고, `owner_browser_login_url` 은 로그인 안내 주소나 null 이다. `owned_sites` 는 있을 때만 싣는다.
    """
    from starlette.responses import JSONResponse

    return JSONResponse(
        [{"id": manifest["id"], "schema": manifest["schema"], "title": manifest["title"],
          "description": manifest["description"], "icon": manifest["icon"], "link": manifest["link"],
          "readme_url": manifest["readme_url"], "link_kind": manifest["link_kind"], "tier": manifest["tier"],
          "fields": manifest["fields"], "verify": manifest["verify"], "mcp_server": manifest["mcp_server"],
          "owner_browser": manifest["owner_browser_env"] is not None, "transport": manifest["transport"],
          "owner_browser_login_url": manifest["owner_browser_login_url"], **_catalog_remote(manifest),
          "single_binding": manifest["single_binding"], "skills": sorted(manifest["skills"]),
          **({"owned_sites": manifest["catalog_owned_sites"]} if manifest["catalog_owned_sites"] else {}), **_catalog_agent_skills(manifest),
          **({"upstream_errors": upstream} if (upstream := [code for code, contract in manifest["error_contracts"].items()
                                                           if contract.get("upstream")]) else {}),
          "unknown_errors": {code: (manifest["error_contracts"].get(code) or {}).get("retry_key")
                             for code, word in sorted(manifest["errors"].items()) if word == OUTCOME_UNKNOWN},
          # `oauth` 는 단추로 연결할 수 있는 플러그인만, `default_tool_policy` 는 `ask` 일 때만 싣는다.
          **({"oauth": _catalog_oauth(manifest["oauth"], manifest["fields"])} if manifest.get("oauth") is not None else {}),
          **({"default_tool_policy": "ask"} if manifest["default_tool_policy"] == "ask" else {}),
          # 브리핑, 사례, 시작 사례, 함께 쓸 플러그인, 정기 작업은 있을 때만 넣는다.
          **({"briefing": manifest["briefing"]} if manifest.get("briefing") else {}),
          **{key: manifest[key] for key in ("use_cases", "start_use_case", "companions") if manifest.get(key)},
          **({"scheduled_tasks": manifest["scheduled_tasks"]} if manifest.get("scheduled_tasks") else {}),
          **{key: manifest[key] for key in RELEASE_FIELDS if manifest.get(key) is not None},
          **({"snapshot": manifest["snapshot"]} if manifest.get("snapshot") is not None else {}),
          **({"event_watch": {key: manifest["event_watch"][key] for key in ("tool", "noun", "link")}} if manifest.get("event_watch") else {}),
          **({"file_send": {key: manifest["file_send"][key] for key in ("label", "max_bytes", "address")}} if manifest.get("file_send") else {}),
          **{key: manifest[key] for key in ("execution_guard", "execution_guard_manifest_sha256") if manifest[key] is not None},
          # 사람 말 제목과 요약이 없는 도구는 `title` 과 `summary` 를 내지 않는다. 화면은 도구 이름 대신 대체 문구를 보인다.
          "tools": {name: {key: value for key, value in {**policy, "description": manifest["tool_descriptions"].get(name),
                                                       "summary": manifest["tool_summaries"].get(name),
                                                       "arg_labels": manifest["tool_arg_labels"].get(name, {})}.items()
                           if value is not None}
                    for name, policy in manifest["tools"].items()}}
         for manifest in _with_catalog_owned_sites(_connector_catalog().values())],
        status_code=200,
    )
