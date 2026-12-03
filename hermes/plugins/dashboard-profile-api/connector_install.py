"""플러그인 조회, 설치, 떼기와 MCP 서버 probe 요청을 검사한다."""

from __future__ import annotations
from .connector_guard import _binding_guard, _guard_support, _guard_hide_financial

import asyncio
import json
import os
import pathlib
import re

# 옛 기능 모듈의 import 계약을 유지하려고 이동한 이름도 다시 내보낸다.

from .common import (
    CONNECTOR_HOST_MARKER,
    MANAGED_MARKER,
    _json_object,
    _missing_profile,
    _profile_rejection,
    _rejected,
    _warn_once,
    logger,
)

from .connector_binding import (
    _connector_bind_config,
)

from .connector_launch import _values_url_ok, _vault_revision
from .connector_remote import _remote_relay_url_ok

from .connector_manifest import (
    _connector_manifest,
    _connector_roots,
    _entry_mode,
)

from .connector_schema import (
    BIND_MODE,
    CONNECTOR_ID_RE,
    CONNECTOR_STATE,
    OWNER_BROWSER_VALUE_RE,
)

from .connector_state import (
    CONNECTOR_DETACHED,
    CONNECTOR_TOOL_MAP,
    POLICY_PLUGIN,
    PROFILE_SKILLS_DIR,
    _bind_entry_env,
    _bind_entry_shape,
    _connector_server,
    _connector_state,
    _connector_tool_map,
    _detached_bytes,
    _detached_servers,
    _entry_field_env,
    _entry_matches_manifest,
    _remove_backup_env_copies,
    _skill_tree_files,
    _tool_map_bytes,
)

from .connector_status import (
    _bind_skills_installed,
    _policy_hook_active,
    _policy_hook_failure,
    _policy_plugin_enabled,
    _status_skipped_skills,
    _tool_map_drift,
)

from .connector_vault import (
    VAULT_ID_RE,
    _read_vault,
    _vault_values,
)

from .profiles import (
    _check_skills_list,
)
from .connector_oauth_store import _has_oauth

from .connector_output import (
    _sandbox_connector_output_directory,
    _sandbox_prepare_connector_output,
)

from .sandbox import (
    SANDBOX_OWNER_RE,
    SANDBOX_TOOLSETS,
    SandboxAttachmentError,
    _sandbox_attachment_agent_directory,
    _sandbox_attachment_path_identity,
    _sandbox_policy,
    _sandbox_profile_settings,
    _sandbox_terminal,
    _sandbox_unavailable,
    _sandbox_verify_attachment_directories,
    _sandbox_workspace,
)


# 바인딩 설치 요청의 `bind` 모양이다(`guard`, `cycle` 은 선택). 옛 Control Plane 은 `vault` 만 보낸다.
# `relay_url` 은 원격 플러그인을 Control Plane 중계로 붙이는 주소다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
BIND_SHAPES = ({"vault"}, {"vault", "values_url"}, {"vault", "values"}, {"vault", "relay_url"})

# 설치한 플러그인의 MCP 서버 probe 다. 서버 이름은 그 profile 의 소유 기록과 manifest 로 확인한다.
PROBE_ROUTE_RE = re.compile(r"^/api/mcp/servers/([^/]+)/test$")


async def _connector_request(request):
    from hermes_cli.profiles import get_profile_dir
    from starlette.responses import JSONResponse
    roots = _connector_roots()
    if request.method.upper() == "GET":
        profiles = request.query_params.getlist("profile")
        if len(profiles) != 1 or set(request.query_params.keys()) != {"profile"}:
            return _rejected("query 에 profile 하나만 필요하다")
        body = {"profile": profiles[0]}
    else:
        body = await _json_object(request)
        bind = body.get("bind") if isinstance(body, dict) else None
        # 운영 목록에 없는 이름은 끄기만 받는다. 소유 기록이 있으면 설치를 끄고, 없으면 바꾸지 않고 성공이다.
        # `sandbox_owner` 는 첨부 디렉터리와 기존 docker 셸의 설치본 마운트를 정하는 실행 공간 주인이다.
        # `owner_browser` 는 그 바인딩의 브라우저 중계 주소다. 선언한 플러그인의 바인딩 설치만 쓴다(ADR-20261008 browser-gateway-token).
        if (body is None
                or not {"profile", "plugin", "enabled"} <= set(body)
                <= {"profile", "plugin", "enabled", "bind", "sandbox_owner", "owner_browser"}
                or not isinstance(body["plugin"], str) or not CONNECTOR_ID_RE.match(body["plugin"])
                or not isinstance(body["enabled"], bool)
                or (body["enabled"] and (body["plugin"] not in roots or "bind" not in body))
                or ("bind" in body and (not isinstance(bind, dict)
                                        or set(bind) - {"guard", "cycle"} not in BIND_SHAPES
                                        or not isinstance(bind["vault"], str) or not VAULT_ID_RE.match(bind["vault"])
                                        or bind.get("cycle", "off") != "off"
                                        or ("values_url" in bind and not _values_url_ok(bind["values_url"]))
                                        or ("relay_url" in bind and not _remote_relay_url_ok(bind["relay_url"]))
                                        or ("values" in bind and not isinstance(bind["values"], dict))))):
            return _rejected("profile, 알려진 plugin, enabled와 설치할 bind.vault(와 values_url, values, relay_url 가운데 하나), bind.cycle, "
                             "sandbox_owner, owner_browser만 받는다")
        if isinstance(bind, dict) and "guard" in bind:
            try:
                _binding_guard(bind["guard"])
            except (ValueError, TypeError):
                return _rejected("bind.guard 형식이 올바르지 않다")
        owner = body.get("sandbox_owner")
        if owner is not None and not (isinstance(owner, str) and SANDBOX_OWNER_RE.match(owner)):
            return _rejected("sandbox_owner 형식이 올바르지 않다")
        # 중계가 꺼진 Control Plane 은 빈 값을 보낸다. 설치는 막지 않고 빈 값을 넣는다.
        if "owner_browser" in body and not (isinstance(body["owner_browser"], str)
                                            and (body["owner_browser"] == ""
                                                 or OWNER_BROWSER_VALUE_RE.fullmatch(body["owner_browser"]))):
            return _rejected("owner_browser 형식이 올바르지 않다")
    profile = body["profile"]
    rejected = _profile_rejection(profile, request)
    if rejected is not None:
        return rejected
    missing = _missing_profile(body["profile"])
    if missing is not None:
        return missing
    profile_dir = get_profile_dir(body["profile"])
    if not ((profile_dir / MANAGED_MARKER).is_file() or (profile_dir / CONNECTOR_HOST_MARKER).is_file()):
        return _rejected("관리 표식이 없는 profile 이다", 401)
    stage = "status" if request.method.upper() == "GET" else "manifest"
    try:
        if request.method.upper() == "GET":
            import yaml
            config = yaml.safe_load((profile_dir / "config.yaml").read_text(encoding="utf-8")) or {}
            state_path = profile_dir / CONNECTOR_STATE
            # 바인딩 항목은 모양만 보고, manifest 와 맞는지는 아래에서 항목마다 따로 판정한다.
            state = _connector_state(json.loads(state_path.read_text(encoding="utf-8"))) if state_path.exists() else {}
            await asyncio.to_thread(_guard_hide_financial, profile_dir, state)
            config = yaml.safe_load((profile_dir / "config.yaml").read_text(encoding="utf-8")) or {}
            servers = config.get("mcp_servers") or {}
            allowed = (config.get("platform_toolsets") or {}).get("api_server")
            # 이름 대응에서 `tools` 만 계산한 것과 다른 서버들이다. 모양이 달라 `None` 이면 `policy_hook` 이 거짓이므로
            # 여기서는 항목을 거짓으로 만들지 않는다.
            drift = _tool_map_drift(profile_dir, state)
            connectors = []
            for plugin in roots:
                manifest = _connector_manifest(plugin)
                entry = state.get(plugin)
                # 설치하지 않은 플러그인도 현재 바인딩 설치 방식으로 답한다.
                mode = _entry_mode(entry) if entry is not None else BIND_MODE
                if entry is None or manifest is None or servers.get(manifest["mcp_server"]) != entry["server"]:
                    configured = False
                else:
                    # 서버 정의의 `tools` 와 이름 대응의 그 서버 항목이 지금 manifest 와 맞는지는 그 항목만 본다.
                    # 기록과 manifest 의 같음 판정(`_entry_matches_manifest`)은 `tools` 를 보지 않는다. 옛 기록을 가진
                    # 연결의 실행과 probe, 떼기가 끊기지 않게 하고, 상태 조회만 다시 설치할 때까지 거짓으로 답한다.
                    tools_current = (entry["server"].get("tools") == manifest["server"].get("tools")
                                     and (drift is None or manifest["mcp_server"] not in drift))
                    # 바인딩은 Control Plane MCP와 다른 내장 도구를 그대로 둔다.
                    configured = (isinstance(allowed, list) and manifest["mcp_server"] in allowed
                                  and _entry_matches_manifest(plugin, entry)
                                  and _bind_skills_installed(profile_dir, manifest, entry, config)
                                  and tools_current)
                support = await asyncio.to_thread(_guard_support, profile, manifest, entry)
                if support["state"] == "verified" and (not configured or _policy_hook_failure(profile_dir, config, state, drift) is not None):
                    support["state"] = "pending"
                connectors.append({"plugin": plugin, "enabled": entry is not None, "configured": configured,
                                   "mode": mode, **_status_skipped_skills(profile_dir, config, manifest, entry),
                                   **({"execution_guard": support} if manifest is not None
                                   and manifest.get("execution_guard") is not None else {})})
            # 운영 목록에서 빠진 플러그인의 기록은 설치를 끌 수 있게 보이되 쓸 수 있다고 답하지 않는다.
            connectors.extend({"plugin": plugin, "enabled": True, "configured": False, "mode": BIND_MODE}
                              for plugin, entry in state.items() if plugin not in roots)
            # 거짓이면 어느 조건인지 이름만 남긴다. profile 이름, 경로, 파일 내용은 남기지 않는다.
            failure = _policy_hook_failure(profile_dir, config, state, drift)
            if failure is not None:
                logger.warning("dashboard-profile-api: policy_hook 거짓 조건=%s", failure)
            # `tool_guard` 는 그 profile 의 `fos-ctx` 가 사건 실행의 도구 판정을 하는 묶음과 같은가다. 이 묶음의 `fos-ctx` 는
            # 늘 판정을 하므로 `policy_hook` 과 같은 값이다. 옛 대시보드는 이 칸을 내지 않아 Control Plane 이 거짓으로 읽는다.
            return JSONResponse({"profile": body["profile"], "connectors": connectors,
                                 "policy_hook": failure is None, "tool_guard": failure is None}, status_code=200)
        response = {key: body[key] for key in ("profile", "plugin", "enabled", "bind") if key in body}
        if isinstance(response.get("bind"), dict) and {"values", "relay_url"} & set(response["bind"]):
            # 원격 설치의 칸 값과 중계 주소(끝 조각이 표식이다)는 응답에 돌려주지 않는다(스펙 REQ8).
            response["bind"] = {key: value for key, value in response["bind"].items()
                                if key not in ("values", "relay_url")}
        if body["enabled"] and "bind" in body:
            # 붙이는 요청 안에서 보관 파일을 읽는다. 보관 파일 쓰기와 같은 잠금 안이라 그 사이에 바뀌지 않는다.
            # 파일을 읽는 동안 이벤트 루프를 막지 않는다.
            stage = "manifest"
            manifest = await asyncio.to_thread(_connector_manifest, body["plugin"])
            if manifest is None:
                raise ValueError("쓸 수 없는 connector 는 설치하지 않는다")
            if manifest["sandbox_required"]:
                # 실행 공간을 전제로 하는 플러그인은 정책이 적용되는 profile 에만 붙인다. 셸이 지금 켜져 있는지는 보지 않는다.
                # 셸은 붙인 뒤에 켤 수 있기 때문이다(ADR-20261008 connector-binding-guards).
                sandbox = _sandbox_policy()
                if sandbox is None or _sandbox_profile_settings(sandbox, profile) is None:
                    return _sandbox_unavailable()
            owner_attachments = None
            if manifest["owner_attachments_env"] is not None:
                # 경로는 운영 정책의 루트와 Control Plane 이 정한 주인에서만 만든다. 모델, 요청의 다른 칸, manifest 는
                # 경로를 정하지 못한다. 선언하지 않은 플러그인은 `sandbox_owner` 를 받아도 쓰지 않는다(ADR-20261007 connector-owner-attachments).
                if owner is None:
                    return _rejected("사용자 첨부를 읽는 connector 에는 sandbox_owner 가 필요하다")
                sandbox = _sandbox_policy()
                if sandbox is None:
                    return _sandbox_unavailable()
                try:
                    # Control Plane 이 만든 그 주인의 디렉터리를 조각마다 링크 없이 확인한다. 만들지 않는다(ADR-091).
                    await asyncio.to_thread(_sandbox_attachment_path_identity,
                                            pathlib.Path(sandbox["attachment_agent_root"]), owner)
                except (OSError, ValueError, RuntimeError):
                    return _sandbox_unavailable()
                owner_attachments = _sandbox_attachment_agent_directory(sandbox, owner)
            stage = "vault"
            remote = manifest["transport"] == "http"
            values_url = body["bind"].get("values_url")
            relay_url = body["bind"].get("relay_url")
            revision = None
            # 새 Control Plane 은 로컬 플러그인에 값 받기 주소를, 원격 플러그인에 값을 보낸다. 값은 보관 파일에서 읽지 않는다
            # (docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」). 옛 요청은 보관 파일을 읽는다.
            if values_url is not None:
                if remote:
                    return _rejected("원격 플러그인은 values_url 로 설치하지 않는다")
                values = {}
            elif relay_url is not None:
                # 값은 Hermes 쪽에 두지 않는다. Control Plane 중계가 주인의 도구 호출에만 헤더 값을 넣는다.
                # 칸이 없는 원격 플러그인은 지킬 값이 없어 중계하지 않는다(설계 「값 표식」 의 발급 조건).
                if not remote:
                    return _rejected("로컬 플러그인은 relay_url 로 설치하지 않는다")
                if not manifest["fields"]:
                    return _rejected("칸이 없는 원격 플러그인은 relay_url 로 설치하지 않는다")
                values = {}
            else:
                if "values" in body["bind"]:
                    if not remote:
                        return _rejected("로컬 플러그인은 values 로 설치하지 않는다")
                    candidates = body["bind"]["values"]
                else:
                    stored = await asyncio.to_thread(_read_vault, body["bind"]["vault"])
                    if stored is None or stored["connector"] != body["plugin"]:
                        return _rejected("그 connector 의 보관 파일이 없다")
                    # 실행기 정의에 둘 보관 파일 리비전이다. 같은 잠금 안에서 읽어 위의 값과 같은 파일이다.
                    revision = await asyncio.to_thread(_vault_revision, body["bind"]["vault"])
                    candidates = stored["values"]
                # 지금 manifest 에 없는 칸은 버린다. 칸을 뺀 플러그인의 옛 연결도 다시 설치된다. 남은 값은 지금처럼 검사한다.
                fields = {field["key"] for field in manifest["fields"]}
                # 단추로 연결한 연결(OAuth 파일이 있음)은 단추 칸이 비어도 받는다. 보관 파일 잠금은 잡지 않는다. 본 보관 파일을
                # 쓰는 쪽이 보관 파일 잠금 다음 이 전역 잠금을 잡으므로 읽는 동안 파일이 바뀌지 않는다(docs/features/connectors/connector-oauth/design.md).
                oauth = (manifest.get("oauth") is not None
                         and await asyncio.to_thread(_has_oauth, body["bind"]["vault"]))
                values = _vault_values(manifest, {key: value for key, value in candidates.items() if key in fields},
                                       oauth=oauth)
                if values is None:
                    return _rejected("보관 파일의 값이 지금 칸 선언과 맞지 않는다")
            owner_output = None
            if manifest["owner_output_env"] is not None and owner is not None:
                # 경로는 운영 정책의 루트와 Control Plane 이 정한 주인, profile, 플러그인 id 로만 만든다.
                # 실행 공간 정책이 적용되는 profile 에만 준다.
                # 정책이나 키가 없거나 만들지 못하면 빈 값으로 붙인다. 플러그인이 파일 출력만 거절한다(ADR-20261008 connector-output-files).
                sandbox = _sandbox_policy()
                if sandbox is not None and _sandbox_profile_settings(sandbox, profile) is not None:
                    try:
                        owner_output = await asyncio.to_thread(_sandbox_connector_output_directory, sandbox,
                                                               profile, owner, body["plugin"])
                    except (OSError, ValueError, RuntimeError) as error:
                        logger.warning("dashboard-profile-api: 플러그인 출력 디렉터리를 만들지 못해 빈 값으로 붙인다: %s",
                                       type(error).__name__)
            stage = "bind"
            result = await asyncio.to_thread(_connector_bind_config, profile_dir, body["plugin"], True,
                                             body["bind"]["vault"], values, owner_attachments, owner_output,
                                             body.get("owner_browser"), body["bind"].get("guard"), revision,
                                             cycle_off=body["bind"].get("cycle") == "off", values_url=values_url,
                                             relay_url=relay_url,
                                             sandbox_owner=owner)
            if manifest.get("execution_guard") is not None:
                installed = _connector_state(json.loads((profile_dir / CONNECTOR_STATE).read_text(encoding="utf-8")))
                support = await asyncio.to_thread(_guard_support, profile, manifest, installed.get(body["plugin"]))
                if support["state"] == "verified":
                    support["state"] = "pending"
                result["execution_guard"] = support
            return JSONResponse({**response, **result}, status_code=200)
        if not body["enabled"]:
            stage = "bind"
            result = await asyncio.to_thread(_connector_bind_config, profile_dir, body["plugin"], False,
                                             sandbox_owner=owner)
            return JSONResponse({**response, **result}, status_code=200)
    except SandboxAttachmentError:
        return _sandbox_unavailable()
    except FileExistsError as error:
        logger.warning("dashboard-profile-api: connector 요청 실패 단계=%s id=%s exception=%s",
                       stage, body.get("plugin", "unknown"), type(error).__name__)
        return _rejected("운영자 설정과 충돌한다", 409)
    except Exception as error:
        # manifest 내용이나 profile 환경 변수를 응답과 로그에 싣지 않는다.
        logger.warning("dashboard-profile-api: connector 요청 실패 단계=%s id=%s exception=%s",
                       stage, body.get("plugin", "unknown"), type(error).__name__)
        return _rejected("connector 파일 또는 설정을 확인하지 못했다", 503)


async def _check_connector_probe(request):
    """probe 는 그 profile 에 설치한 플러그인의 MCP 서버 이름일 때만 넘긴다."""
    rejected = await _check_skills_list(request)
    if rejected is not None:
        return rejected
    from hermes_cli.profiles import get_profile_dir
    server = PROBE_ROUTE_RE.match(request.url.path).group(1)
    profile_dir = get_profile_dir(request.query_params.getlist("profile")[0])
    managed = (profile_dir / MANAGED_MARKER).is_file()
    if not managed and not (profile_dir / CONNECTOR_HOST_MARKER).is_file():
        return _rejected("관리 표식이 없는 profile 이다", 401)
    state_path = profile_dir / CONNECTOR_STATE
    try:
        import yaml
        if not state_path.is_file():
            return _rejected("설치하지 않은 connector 다", 404)
        state = _connector_state(json.loads(state_path.read_text(encoding="utf-8")))
        roots = _connector_roots()
        target = next((plugin for plugin in state if plugin in roots
                       and (_connector_manifest(plugin) or {}).get("mcp_server") == server), None)
        if target is None:
            return _rejected("설치하지 않은 connector 다", 404)
        # 이 서버의 플러그인 항목만 지금 manifest 의 실행 정의와 맞는지 본다.
        owned = _connector_state(state, target)[target]
        # 플러그인 표식만 있는 profile 은 바인딩 설치만 받는다.
        if not managed and _entry_mode(owned) != BIND_MODE:
            return _rejected("관리 표식이 없는 profile 이다", 401)
        config = yaml.safe_load((profile_dir / "config.yaml").read_text(encoding="utf-8")) or {}
        if (config.get("mcp_servers") or {}).get(server) != owned["server"]:
            return _rejected("운영자 설정과 충돌한다", 409)
        if server not in (config.get("platform_toolsets") or {}).get("api_server", []):
            return _rejected("현재 manifest 와 profile 설정이 다르다", 409)
    except Exception as error:
        # probe 는 상태 확인마다 돈다. 같은 실패는 한 번만 남긴다.
        _warn_once("connector probe %s" % server, error)
        return _rejected("connector 설정을 확인하지 못했다", 503)
    return None
