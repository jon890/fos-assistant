"""일반 에이전트의 profile 에 플러그인을 붙이거나 뗀다."""

from __future__ import annotations
from ..guard.core import _binding_guard

import ast
import json
import os
import pathlib
import time

from ...common import (
    BASE_ENV_KEYS,
    CONTROL_PLANE_MCP,
    _env_line,
    _env_line_key,
    logger,
)

from ..declaration.agent_skills import _bind_skill_names
from .launch import _attach_mark, _relay_server
from ..transport.remote import _is_remote, _is_remote_relay, _remote_relay_server
from ...connector_manifest import (
    _connector_manifest,
    _connector_roots,
    _entry_mode,
)

from ...connector_schema import (
    BIND_MODE,
    CONNECTOR_STATE,
    OWNER_ATTACHMENTS_VALUE_RE,
    OWNER_OUTPUT_VALUE_RE,
)

from .write import _write_binding_files
from .cycle import CONNECTOR_CYCLE, _cycle_bytes, _cycle_elapsed, _cycle_marks, _cycle_now, _server_off
from ...sandbox_connector_mount import _requires_plugin_root, _sandbox_binding_terminal
from ...connector_state import (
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
    _entry_manifest_mismatches,
    _left_server,
    _remove_backup_env_copies,
    _skill_tree_files,
    _tool_map_bytes,
)

from ...connector_status import (
    _policy_plugin_enabled,
)

from ...profiles import (
    _profile_plugin_files,
)

from .output import (
    _sandbox_remove_connector_output,
)



# 스킬 색인 표식의 앞머리다. 공유 gateway 의 스킬 색인 캐시 키에는 스킬 디렉터리 내용이 없고 `skills.disabled` 가 있다.
# 바인딩 설치가 스킬 파일을 바꾸면 없는 스킬 이름인 표식을 새 값으로 바꿔 그 profile 의 색인만 새로 만들게 한다(ADR-20261204 connector-apply).
# 앞머리로만 판정한다. 운영자가 넣은 다른 이름은 건드리지 않는다.
SKILL_INDEX_MARKER_PREFIX = "fos-skill-index-"


def _skills_with_index_marker(skills_config) -> dict | None:
    """`skills` 설정의 `disabled` 에서 옛 색인 표식을 빼고 새 표식 하나를 더한 사본이다. 고칠 수 없는 모양이면 None 이다.

    표식은 매번 새 값이다. 같은 스킬 상태로 돌아와도 gateway 가 옛 캐시 항목을 다시 쓰지 않는다.
    `disabled` 가 문자열이면 Hermes 의 `parse_config_string_list` 처럼 읽어 목록으로 쓴다.
    `[` 로 시작해 목록 리터럴로 읽히면 그 이름들이고, 아니면 그 문자열 하나가 이름 하나다. 쉼표로 나누지 않는다.
    """
    if skills_config is None:
        skills_config = {}
    if not isinstance(skills_config, dict):
        return None
    disabled = skills_config.get("disabled")
    if disabled is None:
        names = []
    elif isinstance(disabled, list):
        names = list(disabled)
    elif isinstance(disabled, str):
        names = [disabled]
        if disabled.strip().startswith("["):
            try:
                parsed = ast.literal_eval(disabled.strip())
            except (ValueError, SyntaxError, TypeError, MemoryError, RecursionError):
                parsed = None
            if isinstance(parsed, list):
                names = [str(item) for item in parsed]
    else:
        return None
    names = [item for item in names if not (isinstance(item, str) and item.startswith(SKILL_INDEX_MARKER_PREFIX))]
    names.append("%s%d" % (SKILL_INDEX_MARKER_PREFIX, time.time_ns()))
    return {**skills_config, "disabled": names}


def _connector_bind_config(profile_dir: pathlib.Path, plugin: str, enabled: bool,
                           vault: str | None = None, values: dict | None = None,
                           owner_attachments: str | None = None, owner_output: str | None = None,
                           guard: dict | None = None,
                           cycle_off: bool = False, values_url: str | None = None, *,
                           sandbox_owner: str | None = None, relay_url: str | None = None) -> dict:
    """일반 에이전트의 profile 에 플러그인을 붙이거나 뗀다. 실패하면 같은 요청 안에서 이 요청이 쓴 파일만 되돌린다.

    붙이기는 로컬 플러그인이면 `values_url` 로 값 없는 중계 정의를 쓰고 `.env` 의 칸 줄을 지운다. `values_url` 이 없으면 붙이지 않는다
    (docs/features/platform/user-secret-store/design.md). 원격이면 값을 `.env` 에 쓴다.
    `relay_url` 을 주면 원격 플러그인은 `.env` 사본 대신 그 Control Plane 중계 주소를 가리키는 헤더 없는 정의를 쓴다(같은 설계의 「PR3 원격 중계」).
    그리고 서버를 더하고, API 도구 목록에 서버 이름을 더하고,
    plugin 의 스킬을 그 profile 의 스킬로 복사한다(에이전트용 스킬은 `_bind_skill_names`). Control Plane MCP 등록, 다른 도구 이름, `SOUL.md` 는 건드리지 않는다.
    새로 붙이기는 그 profile 에서 정책 hook plugin 이 켜져 있어야 한다. 꺼진 profile 에 붙이면 도구 호출이 판정 없이 나간다.
    이미 붙은 플러그인을 다시 설치하는 것은 hook 이 꺼져 있어도 받는다. 그때 그 바인딩은 hook 상태로 `PENDING` 에 남는다.
    떼기는 그 서버와 이름과 env 와 스킬만 지운다(ADR-20261204 / connector-binding).
    떼기는 서버 이름을 뗀 서버 기록에 남기고 이름 대응에 빈 `tools` 로 남긴다. 대응 파일은 지우지 않는다.
    뗀 기록에 남은 이름을 다시 붙이는 것도 새 이름처럼 답한다. 새로 붙인 정의는 늘 앞의 것과 다르므로(로컬은 붙이기 표시, 중계하는 원격은 바인딩 번호)
    gateway 가 옛 연결을 아직 쥐었거나 쉬게 두었어도 다음 맞추기가 새로 연결한다.
    중계하지 않는 원격 플러그인만 예외로 재시작을 기다린다. 정의에 표시를 넣을 자리가 없어 옛 연결이 그대로 남을 수 있다.
    같은 플러그인을 같은 이름으로 다시 붙이면 그 기록을 지운다.
    공유 gateway 는 주기마다 profile 의 `mcp_servers` 와 살아 있는 연결을 맞춘다. 새 이름은 연결하고 빠진 이름은 끊는다.
    그래서 새 서버를 더하거나 스킬, 이름 대응만 바꾼 설치는 재시작 없이 반영되므로 `reload_pending` 을 참으로 답한다.
    이미 있던 서버의 정의나 그 서버의 `.env` 값을 바꾼 붙이기는 `restart_required` 를 참으로 답한다. 도는 답이 끝난 뒤 그 서버만 껐다 켜게 하려는 것이다.
    `fos-ctx` plugin 파일을 바꾸면 `plugin_updated` 가 참이고 `reload_pending` 은 거짓이다. 그것만으로 재시작을 기다린다.
    떼기는 재시작이 필요 없다고 답한다. 다음 실행은 도구 목록에서 이름이 빠져 그 서버를 받지 않고,
    떼기 전에 시작해 그 서버를 쥔 실행의 호출은 대응에 남은 서버를 보고 hook 이 묻고 판정이 막는다.
    스킬 파일을 바꾸면 같은 쓰기에서 `skills.disabled` 의 색인 표식을 새 값으로 바꿔 gateway 가 그 profile 의 스킬 색인을 새로 만들게 한다.
    `skills.disabled` 가 고칠 수 없는 모양이면 붙이기는 거절하고, 떼기는 표식 없이 뗀다(ADR-20261204 connector-apply).
    manifest 가 `owner_attachments_env` 를 선언했으면 `owner_attachments` 를 그 이름으로 서버 정의에 직접 넣는다.
    다시 설치할 때마다 받은 주인의 값으로 다시 쓴다(ADR-20261007 connector-owner-attachments).
    manifest 가 `owner_output_env` 를 선언했으면 `owner_output` 을 그 이름으로 넣는다. 없거나 모양이 틀리면 빈 값이다.
    떼기는 설정을 다 쓴 뒤 설치했던 그 출력 디렉터리를 지운다(ADR-20261008 connector-output-files).
    이전 manifest에 브라우저 변수가 남아 있어도 중계 주소를 넣지 않는다.
    """
    import yaml
    if profile_dir.resolve() != profile_dir:
        raise ValueError("profile 경로에 심볼릭 링크가 있다")
    config_path = profile_dir / "config.yaml"
    state_path = profile_dir / CONNECTOR_STATE
    env_path = profile_dir / ".env"
    tool_map_path = profile_dir / CONNECTOR_TOOL_MAP
    detached_path = profile_dir / CONNECTOR_DETACHED
    cycle_path = profile_dir / CONNECTOR_CYCLE
    skills_dir = profile_dir / PROFILE_SKILLS_DIR
    plugin_dir = profile_dir / "plugins" / POLICY_PLUGIN
    bundled = (_profile_plugin_files(POLICY_PLUGIN) if enabled else None) or {}
    plugin_values = {plugin_dir / file_name: value for file_name, value in bundled.items()}
    plugin_dirs = (plugin_dir.parent, plugin_dir) if plugin_values else ()
    for path in (config_path, state_path, env_path, tool_map_path, detached_path, cycle_path, skills_dir, *plugin_dirs,
                 *plugin_values):
        if path.is_symlink():
            raise ValueError("profile 설정에 심볼릭 링크가 있다")
    _remove_backup_env_copies(profile_dir)
    originals = {path: path.read_bytes() if path.exists() else None
                 for path in (config_path, state_path, env_path, tool_map_path, detached_path, cycle_path, *plugin_values)}
    saved = yaml.safe_load(originals[config_path]) or {}
    detached = _detached_servers(originals[detached_path])
    marks = _cycle_marks(originals[cycle_path])
    keep_off = False
    if not originals[state_path]:
        state = {}
    elif enabled:
        # 다시 붙이기는 기록의 모양만 확인한다. 현재 manifest 와의 비교는 실행과 probe 가 계속 맡고,
        # 설치는 같은 보관 파일로 새 실행 정의를 기록해 manifest 변경을 반영한다.
        state = _connector_state(json.loads(originals[state_path]))
    else:
        # 떼기는 기록 전체를 지금 manifest 와 견주지 않는다. 운영자가 실행 정의를 바꾼 뒤에도 떼야 `.env` 의 비밀이 남지 않는다.
        state = json.loads(originals[state_path])
        if not isinstance(state, dict):
            raise ValueError("connector 소유 기록이 올바르지 않다")
    if any(_entry_mode(entry) != BIND_MODE for entry in state.values()):
        raise FileExistsError("옛 설치가 있는 profile 에 바인딩을 하지 않는다")
    servers = dict(saved.get("mcp_servers") or {})
    platform = dict(saved.get("platform_toolsets") or {})
    allowed = platform.get("api_server")
    owned = state.get(plugin)
    taken = {entry.get("mcp_server") for other, entry in state.items() if other != plugin}
    if not enabled and owned is not None:
        _bind_entry_shape(owned)
    manifest = _connector_manifest(plugin) if plugin in _connector_roots() else None
    env_lines = originals[env_path].decode("utf-8").splitlines(keepends=True) if originals[env_path] else []
    previous_skills = list(owned["skills"]) if owned else []
    # 떼면 지울 출력 디렉터리다. 설치 기록의 서버 정의에 그 모양으로 들어간 값만 본다.
    removed_outputs = []

    if enabled:
        if manifest is None:
            raise ValueError("쓸 수 없는 connector 는 설치하지 않는다")
        if owned is not None:
            mismatches = _entry_manifest_mismatches(plugin, owned)
            if mismatches:
                logger.warning("dashboard-profile-api: connector 재설치 정의 차이 단계=bind id=%s mismatches=%s",
                               plugin, ",".join(mismatches))
        # 목록이 없는 profile 에 이름 하나만 든 목록을 만들면 내장 도구와 Control Plane MCP 가 모두 닫히고,
        # MCP 이름이 하나도 없던 목록에 이름을 더하면 운영자의 다른 MCP 서버가 막힌다.
        if not isinstance(allowed, list) or CONTROL_PLANE_MCP not in allowed:
            raise FileExistsError("API 도구 목록에 Control Plane MCP 가 없는 profile 이다")
        # 이 설치는 plugin 파일만 맞추고 profile 의 plugin 설정은 쓰지 않는다. 운영자가 끈 hook 을 대신 켜지 않는다.
        # 이미 붙은 플러그인을 다시 설치하는 것은 받는다. 연결 확인이 다시 설치하고, hook 상태가 거짓이라 반영 완료가 `READY` 로 두지 않는다.
        if not owned and not _policy_plugin_enabled(saved):
            raise FileExistsError("정책 hook plugin 이 켜져 있지 않은 profile 이다")
        name = manifest["mcp_server"]
        if owned is not None and owned["mcp_server"] != name:
            raise FileExistsError("설치한 MCP 서버 이름이 지금 connector 와 다르다")
        if not owned and name in taken:
            raise FileExistsError("다른 플러그인이 쓰는 MCP 서버 이름이다")
        if owned and name not in servers:
            raise FileExistsError("설치한 MCP 서버가 밖에서 지워졌다")
        field_env = [field["env"] for field in manifest["fields"]]
        # 원격 중계 정의의 기록은 헤더가 비어 칸 env 를 참조하지 않는다. purge 가 `.env` 를 쓰기 전에 멈춰 남은 사본 줄도
        # 이 바인딩의 것으로 보고 지운다.
        previous_owned_env = (_bind_entry_env(manifest if _is_remote_relay(owned["server"]) else None, owned)
                              if owned else set())
        others = set()
        for other, entry in state.items():
            if other != plugin:
                # 현재 manifest 칸과 기록이 참조한 옛 칸 모두 다른 바인딩의 값으로 보호한다.
                others |= _entry_field_env(other, entry) | _bind_entry_env(None, entry)
        present = {_env_line_key(line) for line in env_lines}
        for env_name in field_env:
            if env_name in BASE_ENV_KEYS or env_name in others or (env_name in present and env_name not in previous_owned_env):
                raise FileExistsError("다른 설정이 쓰는 환경 변수와 겹친다")
        # manifest 의 칸 이름이 바뀌어도 같은 소유 기록의 옛 `${이름}` 참조 줄은 남기지 않는다.
        # 현재 manifest 칸은 새 값으로만 쓰고, 다른 바인딩과 기본 env 가 쓰는 이름은 지우지 않는다.
        cleanup_env = (set(field_env) | previous_owned_env) - others - BASE_ENV_KEYS
        server = _connector_server(manifest)
        # Hermes 는 빈 변수의 참조를 그대로 남긴다. 값이 없는 선택 칸은 빈 값을 명시한다.
        for field in manifest["fields"]:
            if field["env"] in manifest["optional_env"] and not values.get(field["key"]):
                server["env"][field["env"]] = ""
        if manifest["owner_attachments_env"] is not None:
            # 경로는 요청 처리가 운영 정책과 `sandbox_owner` 로 만든 값만 받는다. 없으면 설치하지 않는다.
            if not isinstance(owner_attachments, str) or not OWNER_ATTACHMENTS_VALUE_RE.match(owner_attachments):
                raise ValueError("주인의 첨부 디렉터리 없이 사용자 첨부를 읽는 connector 를 설치하지 않는다")
            server["env"][manifest["owner_attachments_env"]] = owner_attachments
        if manifest["owner_output_env"] is not None:
            # 출력 디렉터리가 없어도 붙이기는 막지 않는다. 빈 값을 받은 플러그인은 파일 출력만 거절한다.
            server["env"][manifest["owner_output_env"]] = (
                owner_output if isinstance(owner_output, str) and OWNER_OUTPUT_VALUE_RE.fullmatch(owner_output) else "")
        if manifest["owner_browser_env"] is not None:
            # 옛 설치의 변수 모양만 남기고 브라우저 주소는 전달하지 않는다.
            server["env"][manifest["owner_browser_env"]] = ""
        if not _is_remote(server):
            if values_url is None:
                raise ValueError("로컬 플러그인은 값 받기 주소 없이 붙이지 않는다")
            server = _relay_server(manifest, server, vault, values_url, _attach_mark(owned, servers.get(name), plugin))
        elif relay_url is not None:
            server = _remote_relay_server(server, relay_url)
        previous = servers.get(name)
        # 이 plugin 이 끈 서버는 소유 기록의 정의로 본다. `enabled` 만 다르다(ADR-20261204 connector-apply).
        # 설정은 소유 기록보다 먼저 쓴다. 설정이 이번에 쓸 정의와 완전히 같으면 그 사이에 멈춘 설치로 보고 이어서 쓴다.
        recorded = owned["server"] if owned else server
        off = any(_server_off(previous, definition, marks, plugin) for definition in (recorded, server))
        if off:
            previous = recorded
        if name in servers and previous != recorded and previous != server:
            raise FileExistsError("운영자가 등록하거나 바꾼 MCP 서버가 있다")
        servers[name] = server
        allowed = [item for item in allowed if item != "no_mcp"]
        if name not in allowed:
            allowed.append(name)
        direct_remote = _is_remote(server) and not _is_remote_relay(server)
        # 있던 줄은 그 자리에서 바꾸고 새 줄은 뒤에 붙인다. 같은 값으로 다시 붙이면 파일이 그대로다.
        wanted = {field["env"]: _env_line(field["env"], values[field["key"]]) for field in manifest["fields"]
                  if values.get(field["key"]) and direct_remote}
        kept = []
        for line in env_lines:
            key = _env_line_key(line)
            if key not in cleanup_env:
                kept.append(line)
            elif key in wanted:
                kept.append(wanted.pop(key))
        if kept and not kept[-1].endswith("\n"):
            kept[-1] += "\n"
        kept.extend(wanted.values())
        new_env = "".join(kept).encode("utf-8") if kept or originals[env_path] is not None else None
        # 이 플러그인 칸의 값이 바뀌었는지다. 떠 있는 서버 프로세스는 옛 값을 쥐고 있다.
        env_changed = ([line for line in env_lines if _env_line_key(line) in field_env]
                       != [line for line in kept if _env_line_key(line) in field_env])
        # 뗀 이름은 gateway 가 이미 끊었거나, 아직 쥐었으면 다음 맞추기가 달라진 정의를 보고 새로 연결한다.
        # 중계하지 않는 원격 플러그인은 정의가 같을 수 있다. 그러면 맞추기가 옛 연결을 두므로 재시작을 요구한다.
        restart = (previous is not None and (previous != server or env_changed
                   or (owned is not None and previous != owned["server"]))) or (direct_remote and name in detached.values())
        # 끄기 요청이거나 끈 지 최소 시간 전이면 꺼진 채 새 정의를 쓴다. 지났으면 켠다. 끈 동안 gateway 가 옛 연결을 끊었다.
        keep_off = cycle_off or (off and not _cycle_elapsed(marks, plugin))
        if keep_off:
            servers[name] = {**server, "enabled": False}
            if not off:
                # 켜진 서버를 끌 때만 시각을 새로 적는다. 남은 옛 기록의 시각으로 켜기를 앞당기지 않는다.
                marks[plugin] = _cycle_now()
        elif off:
            marks.pop(plugin)
        restart = restart and not keep_off and not off
        saved = _sandbox_binding_terminal(profile_dir, saved, sandbox_owner, {*state, plugin},
                                  requires_plugin_root=_requires_plugin_root(manifest))
        # 붙이기 응답은 빠진 에이전트용 스킬(`skipped_skills`)을 함께 낸다. 떼기는 그 칸이 없다(ADR-20261120 plugin-agent-skills).
        skills, skipped_field = _bind_skill_names(profile_dir, saved, manifest, previous_skills, owned is None)
        state[plugin] = {"server": server, "allowlist_added": True, "mcp_server": name,
                         "mode": BIND_MODE, "vault": vault, "skills": skills}
        if guard is not None:
            state[plugin]["guard"] = _binding_guard(guard)
        if detached.get(plugin) == name:
            detached.pop(plugin)
        desired = {skills_dir / skill / relative: data
                   for skill in skills for relative, data in manifest["skills"][skill].items()}
    else:
        left = _left_server(plugin, manifest, servers, marks, taken) if not owned else None
        if left is not None:
            # 소유 기록을 쓰기 전에 멈춘 붙이기다. 그때는 스킬과 `.env` 를 아직 쓰지 않았으므로 서버와 이름만 지운다.
            owned = {"mcp_server": left[0], "server": left[1]}
        if not owned:
            return {"changed": False, "restart_required": False, "plugin_updated": False, "reload_pending": False}
        restart = False
        name = owned["mcp_server"]
        # 기록과 다른 정의는 이 설치가 쓴 것이 아니다. 지우지 않고 멈춘다. 밖에서 이미 지워졌으면 지울 것이 없다.
        if name in servers and servers[name] != owned["server"] and not _server_off(
                servers[name], owned["server"], marks, plugin):
            raise FileExistsError("운영자가 바꾼 MCP 서버가 있다")
        marks.pop(plugin, None)
        servers.pop(name, None)
        installed_env = owned["server"].get("env")
        removed_outputs = [value for value in (installed_env.values() if isinstance(installed_env, dict) else ())
                           if isinstance(value, str) and OWNER_OUTPUT_VALUE_RE.fullmatch(value)]
        if isinstance(allowed, list):
            allowed = [item for item in allowed if item != name]
        field_env = _bind_entry_env(manifest, owned) if left is None else set()
        kept = [line for line in env_lines if _env_line_key(line) not in field_env]
        new_env = "".join(kept).encode("utf-8") if originals[env_path] is not None else None
        state.pop(plugin, None)
        saved = _sandbox_binding_terminal(profile_dir, saved, sandbox_owner, state)
        detached[plugin] = name
        skills, skipped_field = [], {}
        desired = {}

    # 이 플러그인이 전에 설치한 스킬의 파일 가운데 이번에 쓰지 않는 것은 지운다.
    stale = []
    for skill in previous_skills:
        found = _skill_tree_files(skills_dir / skill) or {}
        stale.extend(path for path in found.values() if path not in desired)
    for path in desired:
        for parent in path.relative_to(skills_dir).parents:
            if (skills_dir / parent).is_symlink():
                raise ValueError("스킬 경로에 심볼릭 링크가 있다")
        if path.is_symlink():
            raise ValueError("스킬 경로에 심볼릭 링크가 있다")
    for path in (*desired, *stale):
        originals[path] = path.read_bytes() if path.exists() else None

    if isinstance(allowed, list):
        platform["api_server"] = allowed
    updated = {**saved, "mcp_servers": servers, "platform_toolsets": platform}
    if stale or any(originals[path] != data for path, data in desired.items()):
        marked = _skills_with_index_marker(saved.get("skills"))
        if marked is not None:
            updated["skills"] = marked
        elif enabled:
            raise FileExistsError("skills.disabled 를 고칠 수 없는 profile 이다")
        # 떼기는 표식 없이 뗀다. 운영자가 설정을 바꿔도 떼야 `.env` 에 비밀이 남지 않는다.
    targets = {cycle_path: _cycle_bytes(marks),
               config_path: yaml.safe_dump(updated, sort_keys=False, allow_unicode=True).encode(),
               state_path: (json.dumps(state) + "\n").encode(), env_path: new_env,
               detached_path: _detached_bytes(detached),
               # 마지막 바인딩을 떼도 대응 파일은 뗀 서버를 싣고 남는다. 떼기 전에 시작한 실행이 그 서버를 쥐고 있다.
               tool_map_path: _tool_map_bytes(_connector_tool_map(state, detached)) if state or detached else None,
               **desired, **{path: None for path in stale}}
    # 쓰는 순서는 어디서 멈춰도 같은 요청으로 이어 갈 수 있게 정한다.
    # 서버를 끌 때는 끄기 기록이 설정보다 먼저, 켜거나 뗄 때는 나중이다. 「설정은 꺼짐, 기록 없음」 이 남으면 409 로 막힌다.
    if plugin not in marks:
        targets[cycle_path] = targets.pop(cycle_path)
    # 떼기는 소유 기록을 맨 나중에 쓴다. 먼저 지우면 멈춘 뒤 다시 떼도 할 일이 없다고 보아 `.env` 의 비밀과 스킬이 남는다.
    if not enabled:
        targets[state_path] = targets.pop(state_path)
    # plugin 파일은 맨 뒤에 쓴다. 앞의 쓰기가 실패하면 plugin 은 손대지 않은 채 남는다.
    targets.update(plugin_values)
    plugin_updated = any(originals[path] != value for path, value in plugin_values.items())
    if all(originals[path] == value for path, value in targets.items()):
        return {"changed": False, "restart_required": False, "plugin_updated": False, "reload_pending": False,
                "cycle_available": False, "cycle_off": keep_off, **skipped_field}
    _write_binding_files(profile_dir, originals, targets, plugin_values, skills_dir,
                         (config_path, state_path, tool_map_path, detached_path))
    for value in removed_outputs:
        # 플러그인이 읽은 데이터가 뗀 뒤에 남지 않게 한다. 지우지 못해도 떼기는 끝난 것이다.
        _sandbox_remove_connector_output(value, profile_dir.name, plugin)
    # 파일을 모두 지운 스킬 디렉터리는 빈 디렉터리만 남는다. 지우지 못해도 설치는 끝난 것이다.
    for skill in previous_skills:
        for current, dirs, names in os.walk(skills_dir / skill, topdown=False):
            try:
                os.rmdir(current)
            except OSError:
                pass
    # 끄기 답은 반영 예정을 요구하지 않는다. 켜는 때는 Control Plane 이 정한다.
    return {"changed": True, "restart_required": restart, "plugin_updated": plugin_updated,
            "reload_pending": not restart and not plugin_updated and not keep_off,
            "cycle_available": restart and not plugin_updated, "cycle_off": keep_off, **skipped_field}
