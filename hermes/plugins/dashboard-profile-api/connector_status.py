"""profile 의 플러그인 스킬과 정책 hook 이 설치한 판인지 확인한다."""

from __future__ import annotations

import json
import pathlib

from .common import _warn_once
from .connector.declaration.agent_skills import _agent_skill_plan
from .connector.binding.launch import _is_launcher
from .connector_manifest import _connector_manifest, _connector_roots
from .connector.transport.remote import _is_remote_relay
from .connector_state import (
    CONNECTOR_DETACHED,
    CONNECTOR_TOOL_MAP,
    POLICY_PLUGIN,
    PROFILE_SKILLS_DIR,
    _connector_tool_map,
    _detached_servers,
    _skill_tree_files,
    _tool_map_bytes,
)

from .profiles import (
    _profile_plugin_files,
)

# `_policy_hook_failure` 가 이름 대응의 차이를 받지 않았음을 나타낸다. 받은 값 `None` 은 모양이 다르다는 뜻이라 구분한다.
_UNSET = object()


def _bind_skills_installed(profile_dir: pathlib.Path, manifest: dict, entry: dict, config: dict) -> bool:
    """소유 기록의 스킬이 지금 설치해야 할 스킬과 같고, 설치한 파일이 plugin 의 본문과 같은지 본다. 읽다가 예외가 나면 거짓이다.

    설치해야 할 스킬은 플러그인 스킬 전부와, `_agent_skill_plan` 이 지금 profile 설정으로 고른 에이전트용 스킬이다.
    셸 조건이나 이름 겹침이 바뀌면 거짓이 되어 정의 어긋남 점검이 다시 설치한다(ADR-20261120 plugin-agent-skills).
    """
    try:
        agent_skills = manifest.get("agent_skills") or {}
        install, _ = _agent_skill_plan(profile_dir, config, manifest, entry["skills"])
        expected = {skill for skill in manifest["skills"] if skill not in agent_skills} | install
        if sorted(entry["skills"]) != sorted(expected):
            return False
        skills_dir = profile_dir / PROFILE_SKILLS_DIR
        if skills_dir.is_symlink():
            return False
        for skill in entry["skills"]:
            files = manifest["skills"][skill]
            found = _skill_tree_files(skills_dir / skill)
            if found is None or {key: path.read_bytes() for key, path in found.items()} != files:
                return False
        return True
    except Exception as error:
        _warn_once("bind_skills", error)
        return False


def _policy_plugin_enabled(config: dict) -> bool:
    """profile 설정이 정책 hook plugin 을 켜고 도구 덮어쓰기를 막는지 본다. 읽다가 예외가 나면 거짓이다.

    `plugins.enabled` 에 있고 `plugins.disabled` 에 없으며 `plugins.entries.fos-ctx.allow_tool_override` 가 `false` 여야 한다.
    """
    try:
        plugins = config["plugins"]
        disabled = plugins.get("disabled") or []
        return (isinstance(plugins["enabled"], list) and POLICY_PLUGIN in plugins["enabled"]
                and isinstance(disabled, list) and POLICY_PLUGIN not in disabled
                and plugins["entries"][POLICY_PLUGIN]["allow_tool_override"] is False)
    except Exception as error:
        _warn_once("policy_plugin_config", error)
        return False


def _tool_map_shape(tool_map: dict) -> bytes:
    """이름 대응에서 서버마다의 `tools` 값을 지운 직렬화다. 칸 이름은 남긴다.

    `errors` 는 칸째로 뺀다. 실행 기록의 오류 종류에만 쓰여 판정을 바꾸지 않으므로, 그 칸이 없는 옛 대응 파일을
    낡은 설치로 보지 않는다. 결제 맥락이 필요한 도구가 없을 때도 옛 설치를 유지한다.
    옛 대응 파일은 다음 설치나 붙이기가 다시 쓸 때까지 정책을 한 번만 묻는다.
    """
    servers = {name: {**{key: value for key, value in server.items() if key != "errors" and not (key == "payment_tools" and value == [])}, "tools": None}
               for name, server in tool_map["servers"].items()}
    return _tool_map_bytes({**tool_map, "servers": servers})


def _tool_map_drift(profile_dir: pathlib.Path, state: dict) -> set[str] | None:
    """이름 대응 파일의 모양이 계산한 것과 같으면 `tools` 만 다른 서버 이름의 집합을 돌려준다.

    모양은 `v`, `isolated`, 서버 이름 목록, 서버마다의 `connector` 와 `prefix` 다. 하나라도 다르거나,
    대응 파일이나 뗀 서버 기록이 링크이거나, 읽다가 예외가 나면 `None` 이다.
    서버별 `tools` 가 낡아도 hook 은 접두사로 서버를 잡아 묻는다. 서버가 빠지거나 접두사가 다르면 판정 없이 나가므로
    모양만 profile 단위로 본다(ADR-20261009 connector-install-drift).

    대응 파일이 없을 때는 계산한 대응에 서버가 없으면 빈 집합이다. 연결을 한 번도 붙이지 않았거나 모두 뗀 profile 이다.
    hook 은 파일이 없으면 플러그인이 없는 profile 로 읽는데, 판정할 플러그인 서버가 없으니 거치지 않는 도구도 없다.
    계산한 대응에 서버가 있는데 파일이 없으면 그 서버의 도구가 판정 없이 나가므로 `None` 이다.
    """
    try:
        detached_path = profile_dir / CONNECTOR_DETACHED
        map_path = profile_dir / CONNECTOR_TOOL_MAP
        if detached_path.is_symlink() or map_path.is_symlink():
            return None
        detached = _detached_servers(detached_path.read_bytes() if detached_path.exists() else None)
        expected = _connector_tool_map(state, detached)
        try:
            raw = map_path.read_bytes()
        except FileNotFoundError:
            return set() if not expected["servers"] else None
        found = json.loads(raw)
        servers = found["servers"]
        # hook 은 서버 하나의 `tools` 모양이 틀려도 파일 전체를 읽지 못한다. 그런 파일은 서버별 차이로 다루지 않는다.
        if not isinstance(servers, dict) or not all(
                isinstance(server, dict) and isinstance(server.get("tools"), dict)
                and all(isinstance(key, str) and isinstance(value, str) for key, value in server["tools"].items())
                for server in servers.values()):
            return None
        # 모양은 `tools` 를 뺀 나머지다. 직렬화해 견주므로 칸이 빠지거나 더해지거나 `true` 와 `1` 처럼 형이 달라도 다르다.
        if _tool_map_shape(found) != _tool_map_shape(expected):
            return None
        return {name for name, server in servers.items()
                if _tool_map_bytes(server["tools"]) != _tool_map_bytes(expected["servers"][name]["tools"])}
    except Exception as error:
        _warn_once("tool_map", error)
        return None


def _config_has_unmapped_plugin_server(config: dict, mapped) -> bool:
    """profile 설정의 `mcp_servers` 에 이름 대응(`mapped`)에 없는 플러그인 서버가 있는지 본다. 모양을 읽지 못하면 참이다.

    붙이기는 설정을 소유 기록과 대응 파일보다 먼저 쓰므로, 그 사이에 멈추면 설정에만 플러그인 서버가 남는다.
    hook 은 대응에 없는 서버의 도구를 묻지 않으므로 거짓으로 답해야 한다. 뗀 서버는 대응에 있어 hook 이 묻는다.
    플러그인 서버는 운영 목록의 플러그인이 선언한 서버 이름이거나 실행기 정의, 원격 중계 정의다.
    """
    servers = config.get("mcp_servers") or {}
    if not isinstance(servers, dict):
        return True
    declared = set()
    for plugin in _connector_roots():
        manifest = _connector_manifest(plugin)
        if manifest is not None:
            declared.add(manifest["mcp_server"])
    return any(name not in mapped and (name in declared or _is_launcher(server) or _is_remote_relay(server))
               for name, server in servers.items())


def _policy_hook_failure(profile_dir: pathlib.Path, config: dict, state: dict, drift=_UNSET) -> str | None:
    """그 profile 에서 플러그인 도구 호출이 정책 hook 을 거치지 않는 첫 조건의 이름이다. 모두 통과하면 `None` 이다.

    조건은 `docs/features/connectors/connector-policy/flow.md` 의 「hook 이 켜져 있는지」 가 갖는다. 확인한 시점의 파일만 본다.
    `drift` 는 같은 요청에서 이미 계산한 `_tool_map_drift` 의 값이다. 주지 않으면 여기서 계산한다.

    - `plugin_config`: 설정이 `fos-ctx` 를 켜지 않았거나 도구 덮어쓰기를 막지 않는다
    - `plugin_bundle`: 대시보드 묶음의 `fos-ctx` 를 읽지 못한다
    - `plugin_files`: 설치한 `fos-ctx` 파일이 묶음과 다르거나 링크다
    - `detached`: 뗀 서버 기록이 링크다
    - `tool_map`: 이름 대응 파일의 모양이 계산한 것과 다르거나 읽지 못한다. 서버마다의 `tools` 는 보지 않는다.
      계산한 대응에 서버가 없으면 파일이 없어도 통과한다. 설정에 대응에 없는 플러그인 서버가 남아 있으면
      파일이 있든 없든 통과하지 못한다
    - `unreadable`: 읽다가 예외가 났다
    """
    try:
        if not _policy_plugin_enabled(config):
            return "plugin_config"
        bundled = _profile_plugin_files(POLICY_PLUGIN)
        if bundled is None:
            return "plugin_bundle"
        for file_name, value in bundled.items():
            installed = profile_dir / "plugins" / POLICY_PLUGIN / file_name
            if installed.is_symlink() or installed.read_bytes() != value:
                return "plugin_files"
        if (profile_dir / CONNECTOR_DETACHED).is_symlink():
            return "detached"
        if (_tool_map_drift(profile_dir, state) if drift is _UNSET else drift) is None:
            return "tool_map"
        map_path = profile_dir / CONNECTOR_TOOL_MAP
        mapped = json.loads(map_path.read_bytes())["servers"] if map_path.exists() else {}
        if _config_has_unmapped_plugin_server(config, mapped):
            return "tool_map"
        return None
    except Exception as error:
        _warn_once("policy_hook", error)
        return "unreadable"


def _status_skipped_skills(profile_dir: pathlib.Path, config: dict, manifest, entry) -> dict:
    """상태 응답 항목에 더할 `skipped_skills` 칸이다. 설치된 바인딩이면 낸다. 에이전트용 스킬 선언이 없으면 빈 목록이다.

    붙이기 응답이 아니라 지금 profile 기준으로 다시 계산한다. 붙인 뒤에 생긴 이름 겹침이나 옛 설치가 남긴 겹침은
    설치 상태 판정이 어긋남으로 보지 않아 재설치가 없으므로, 이 칸이 아니면 까닭이 어디에도 남지 않는다.
    계산이 실패하면 칸을 빼서 Control Plane 이 기존 기록을 지우지 않게 한다.
    """
    try:
        if entry is None or manifest is None:
            return {}
        if not manifest.get("agent_skills"):
            # 선언이 사라졌으면 이전에 남긴 기록을 Control Plane 이 비우게 빈 목록을 낸다.
            return {"skipped_skills": []}
        _, skipped = _agent_skill_plan(profile_dir, config, manifest, entry["skills"])
        return {"skipped_skills": [{"name": name, "reasons": reasons} for name, reasons in sorted(skipped.items())]}
    except Exception as error:
        _warn_once("skipped_skills", error)
        return {}


def _policy_hook_active(profile_dir: pathlib.Path, config: dict, state: dict) -> bool:
    """그 profile 에서 플러그인 도구 호출이 정책 hook 을 거치는지 본다. 조건은 `_policy_hook_failure` 가 갖는다."""
    return _policy_hook_failure(profile_dir, config, state) is None
