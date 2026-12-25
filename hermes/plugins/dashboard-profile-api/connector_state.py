"""플러그인 소유 기록과 도구 이름 대응, profile 파일의 공통 규칙이다."""

from __future__ import annotations
from .connector.guard.core import _binding_guard

import json
import os
import pathlib

from .common import (
    BASE_ENV_KEYS,
    SKILL_NAME_RE,
    _atomic_private_write,
    logger,
)

from .connector_manifest import (
    _connector_manifest,
    _connector_roots,
    _entry_mode,
    _server_matches,
)

from .connector_policy import (
    _hermes_tool_name,
)

from .connector.binding.cycle import _server_off
from .connector.binding.launch import _is_relay, _launcher_current, _launcher_inner, _launcher_parts
from .connector.transport.remote import _is_remote, _is_remote_relay, _remote_header_env, _remote_record_ok

from .connector_schema import (
    BIND_MODE,
    CONNECTOR_ID_RE,
    CONNECTOR_STATE,
    SERVER_NAME_RE,
    VAULT_ID_RE,
)


# 바인딩 설치가 플러그인의 스킬을 복사하는 profile 안의 디렉터리와, 스킬 디렉터리 아래에서 복사하는 하위 디렉터리다.
PROFILE_SKILLS_DIR = "skills"


# 설치가 profile 에 쓰는 이름 대응 파일이다. 정책 hook 이 Hermes 등록 이름으로 원래 도구 이름을 찾는다(ADR-049).
CONNECTOR_TOOL_MAP = ".fos-connector-tools.json"


# 바인딩 떼기가 뗀 서버 이름을 남기는 기록이다. `{플러그인 id: 서버 이름}` 이다. 소유 기록 곁에 두고 이름 대응을 만들 때 함께 읽는다.
# 떼기 전에 시작한 실행은 그 서버를 쥔 채 돌므로, 대응에서 서버가 빠지면 그 호출이 판정 없이 나간다.
CONNECTOR_DETACHED = ".fos-connector-detached.json"


# 플러그인 도구 호출을 판정하는 hook 을 가진 profile plugin 과, 묶음의 판과 견주는 그 파일들이다.
POLICY_PLUGIN = "fos-ctx"


def _left_server(plugin: str, manifest: dict | None, servers: dict, marks: dict,
                 taken: set[str]) -> tuple[str, dict] | None:
    """소유 기록 없이 설정에 남은 이 플러그인의 서버 이름과 켜진 정의다. 없으면 None 이다.

    붙이기는 설정을 소유 기록보다 먼저 쓰므로 그 사이에 멈추면 이렇게 남는다. 이 plugin 만 쓰는 모양인지 본다.
    이 플러그인 id 를 가리키는 실행기 정의, 선언한 이름의 Control Plane 중계 정의, 선언과 똑같은 원격 정의다.
    끈 채 설치하다 멈춘 정의는 끄기 기록이 있을 때만 이 plugin 이 끈 것으로 본다.
    `taken` 은 다른 플러그인의 소유 기록이 쓰는 서버 이름이다. 원격 정의는 이름과 모양만으로 주인을 가릴 수 없어 건너뛴다.
    """
    for name, server in servers.items():
        if name in taken or not isinstance(server, dict):
            continue
        definition = {**server, "enabled": True}
        if server != definition and not _server_off(server, definition, marks, plugin):
            continue
        parts = _launcher_parts(definition)
        if parts is not None:
            if parts["connector"] == plugin:
                return name, definition
        elif (manifest is not None and name == manifest["mcp_server"] and manifest["transport"] == "http"
              and (_is_remote_relay(definition) or definition == _connector_server(manifest))):
            return name, definition
    return None


def _restore_binding_files(written: list, originals: dict, targets: dict, shared) -> None:
    """한 파일의 복원이 실패해도 나머지를 복원하며 외부 변경은 보존한다."""
    for path in reversed(written):
        try:
            if (path.read_bytes() if path.exists() else None) != targets[path]:
                continue
            value = originals[path]
            if value is None:
                path.unlink(missing_ok=True)
            else:
                _atomic_private_write(path, value)
                if shared(path):
                    os.chmod(path, 0o644)
        except Exception as error:
            logger.warning("dashboard-profile-api: 바인딩 파일 복원 실패 exception=%s", type(error).__name__)


def _connector_server(manifest: dict) -> dict:
    """profile 설정에 쓸 서버 정의의 사본이다."""
    server = manifest["server"]
    copied = ({**server, "headers": dict(server["headers"])} if _is_remote(server)
              else {**server, "args": list(server["args"]), "env": dict(server["env"])})
    if "tools" in server:
        copied["tools"] = {"exclude": list(server["tools"]["exclude"])}
    return copied


def _connector_tool_map(state: dict, detached: dict | None = None) -> dict:
    """소유 기록의 플러그인과 뗀 서버 기록으로 만든 이름 대응이다. 형식은 `docs/features/connectors/connector-policy/flow.md` 의 「이름 대응」 이 갖는다.

    바인딩 설치는 `isolated: false` 를 싣고 소유 기록의 모든 서버를 싣는다. manifest 를 읽지 못한 서버는 빈 `tools` 다.
    바인딩 항목의 서버 이름은 기록의 이름이다. 기록의 이름이나 실행 정의가 지금 manifest 와 다르면 그 서버도 빈 `tools` 다.
    떼기는 남는 항목을 manifest 와 견주지 않으므로, 운영자가 manifest 를 바꾼 뒤에도 `config.yaml` 에 남은 서버가 대응에 있어야 한다.
    뗀 서버(`detached`)도 빈 `tools` 로 싣는다. 떼기 전에 시작한 실행이 그 서버를 쥐고 있어도 그 호출을 판정이 막는다.
    같은 이름을 지금 붙은 플러그인이 쓰면 붙은 쪽이 이긴다. 뗀 서버만 남아도 바인딩 profile 이다.
    바인딩 profile 의 hook 은 대응에 없는 서버를 통과시키므로, 서버가 빠지면 그 도구가 판정 없이 나간다(ADR-20261204 / connector-binding).
    manifest 와 맞는 서버만 선언한 오류 코드 목록 `errors` 를 싣는다. 판정에는 쓰지 않고 실행 기록의 오류 종류에만 쓴다.
    manifest 와 맞는 중계 정의 서버는 `credential: true` 를 갖는다. 상품 고르기 카드 도구를 선언한 서버는 그 등록 이름을 `offer_tools` 에 싣는다.
    금융 준비 도구(`execution_guard.prepare_tool`)를 선언한 서버는 그 등록 이름을 `prepare_tools` 에 싣는다.
    manifest 와 맞는 서버는 결제 맥락이 필요한 도구의 등록 이름을 `payment_tools` 에 싣는다. 해당 도구가 없으면 빈 목록을 싣는다.
    """
    roots = _connector_roots()
    detached = detached or {}
    servers = {name: {"connector": plugin, "prefix": _hermes_tool_name(name, ""), "tools": {}}
               for plugin, name in detached.items()}
    for plugin, entry in state.items():
        manifest = _connector_manifest(plugin) if plugin in roots else None
        if manifest is None:
            name = entry["mcp_server"]
            servers[name] = {"connector": plugin, "prefix": _hermes_tool_name(name, ""), "tools": {}}
            continue
        name = manifest["mcp_server"]
        tools = {_hermes_tool_name(name, tool): tool for tool in manifest["tools"]}
        recorded = entry["mcp_server"]
        try:
            matches = _server_matches(manifest, entry["server"])
        except (KeyError, TypeError, AttributeError, ValueError):
            matches = False
        if recorded != name or not matches:
            servers[recorded] = {"connector": plugin, "prefix": _hermes_tool_name(recorded, ""), "tools": {}}
            continue
        # 선언한 오류 코드다. fos-ctx 의 실행 기록이 이 목록에 있는 코드만 그 도구의 오류 종류로 읽는다.
        servers[name] = {"connector": plugin, "prefix": _hermes_tool_name(name, ""), "tools": tools,
                         "errors": sorted(manifest["errors"]),
                         "payment_tools": sorted(full for full, tool in tools.items()
                                                 if manifest["tools"][tool].get("payment_context"))}
        guard = manifest.get("execution_guard") or {}
        if guard.get("prepare_tool") is not None:
            # Control Plane 이 판정 안에서 외부 서비스를 읽어 승인 카드를 만들므로 fos-ctx 가 판정을 더 오래, 한 번만 기다린다.
            servers[name]["prepare_tools"] = [_hermes_tool_name(name, guard["prepare_tool"])]
        offer = guard.get("offer_tool")
        if offer is not None:
            # 상품 고르기 카드 도구는 Control Plane 이 판정 안에서 판매처 화면을 다시 읽으므로 fos-ctx 가 판정을 더 오래 기다린다
            # (fos-assistant purchase-flow 설계 「PR3 상품 고르기 카드」).
            servers[name]["offer_tools"] = [_hermes_tool_name(name, offer)]
        if _is_relay(entry["server"]) or _is_remote_relay(entry["server"]):
            # 중계 정의 서버에만 fos-ctx 가 값 표식(`_fos_credential`)을 넣는다. 옛 정의 서버는 그 인자를 떼어 줄 중계가 없어
            # 닫힌 스키마면 Hermes 가 호출 전에 거절한다(docs/features/platform/user-secret-store/design.md 의 「값 표식」).
            # 원격 중계 정의는 Control Plane 중계가 그 인자를 떼고 표식을 확인한다(같은 설계의 「PR3 원격 중계」).
            servers[name]["credential"] = True
    return {"v": 1, "isolated": False, "servers": servers}


def _detached_servers(raw: bytes | None) -> dict:
    """뗀 서버 기록의 본문을 읽는다. 파일이 없으면(`None`) 빈 객체다. 모양이 틀리면 ValueError 다.

    서버 이름은 대응 파일의 접두사가 되므로 `_connector_state` 의 서버 이름 규칙으로 본다.
    """
    if raw is None:
        return {}
    value = json.loads(raw)
    if not isinstance(value, dict) or any(
            not isinstance(plugin, str) or not CONNECTOR_ID_RE.match(plugin)
            or not isinstance(name, str) or not SERVER_NAME_RE.match(name) for plugin, name in value.items()):
        raise ValueError("뗀 서버 기록이 올바르지 않다")
    return value


def _detached_bytes(detached: dict) -> bytes | None:
    """뗀 서버 기록 파일의 본문이다. 남은 것이 없으면 None 이고 파일을 지운다."""
    return (json.dumps(detached, sort_keys=True) + "\n").encode("utf-8") if detached else None


def _tool_map_bytes(tool_map: dict) -> bytes:
    """이름 대응 파일의 본문이다. hook 상태 판정이 바이트로 견주므로 직렬화를 하나로 고정한다."""
    return (json.dumps(tool_map, sort_keys=True, ensure_ascii=False) + "\n").encode("utf-8")


def _connector_state(value, target: str | None = None) -> dict:
    """소유 기록의 모양을 보고, 운영 목록의 플러그인은 지금 manifest 의 실행 정의와 맞는지 본다.

    운영 목록에서 빠진 플러그인의 기록은 모양만 본다. 그 기록으로는 설치를 끄는 것만 한다.
    바인딩 항목(`mode: bind`)은 서버 이름, 보관 파일 이름, 설치한 스킬 이름을 갖는다.
    스킬 이름은 떼기가 지울 디렉터리 이름이라 경로 조각으로 쓸 수 있는지 여기서 본다.
    바인딩 항목은 요청이 가리키는 플러그인(`target`)의 것만 manifest 와 견주고 나머지는 모양만 본다.
    운영자가 플러그인 하나를 바꿔도 같은 profile 에 붙은 다른 플러그인의 실행, probe, 조회, 붙이기가 실패하지 않게 한다.
    맞지 않는 다른 항목은 이름 대응이 빈 `tools` 로 싣는다. 옛 설치 항목은 지금처럼 모두 견준다.
    """
    if not isinstance(value, dict):
        raise ValueError("connector 소유 기록이 올바르지 않다")
    roots = _connector_roots()
    for plugin, entry in value.items():
        if (not isinstance(entry, dict) or not {"server", "allowlist_added"} <= set(entry)
                or set(entry) - {"server", "allowlist_added", "mcp_server", "mode", "vault", "skills", "guard"}
                or not isinstance(entry["allowlist_added"], bool)
                or entry.get("mode") != BIND_MODE):
            raise ValueError("connector 소유 기록의 필드가 올바르지 않다")
        if "guard" in entry:
            _binding_guard(entry["guard"])
        skills = entry.get("skills")
        if (not {"mcp_server", "vault", "skills"} <= set(entry)
                or not SERVER_NAME_RE.match(entry["mcp_server"])
                or not isinstance(entry["vault"], str) or not VAULT_ID_RE.match(entry["vault"])
                or not isinstance(skills, list) or len(set(map(str, skills))) != len(skills)
                or any(not isinstance(name, str) or not SKILL_NAME_RE.match(name) or ".." in name
                       for name in skills)):
            raise ValueError("connector 소유 기록의 바인딩 필드가 올바르지 않다")
        server = entry["server"]
        tools = server.get("tools") if isinstance(server, dict) else None
        # 원격 MCP 의 기록은 원격 정의의 모양으로 본다. 한 항목의 모양 때문에 같은 profile 의 다른 바인딩이 막히지 않게 한다.
        if (not isinstance(server, dict)
                or ("tools" in server and (
                    not isinstance(tools, dict) or set(tools) != {"exclude"} or not isinstance(tools["exclude"], list)
                    or any(not isinstance(item, str) for item in tools["exclude"])))
                or (not _remote_record_ok(server) if _is_remote(server) else (
                    set(server) - {"tools"} != {"command", "args", "env", "enabled"}
                    or not isinstance(server["command"], str) or server["enabled"] is not True
                    or not isinstance(server["args"], list) or any(not isinstance(arg, str) for arg in server["args"])
                    or not isinstance(server["env"], dict)
                    or any(not isinstance(name, str) or not isinstance(item, str)
                           for name, item in server["env"].items())))):
            raise ValueError("소유 기록의 실행 정의 모양이 올바르지 않다")
        # 실행기 정의는 기록의 보관 파일을 연다. 다른 보관 파일을 가리키면 다른 연결의 값이 그 바인딩에 간다.
        launcher = _launcher_parts(server)
        if launcher is not None and launcher["vault"] != entry["vault"]:
            raise ValueError("실행기 정의의 보관 파일이 소유 기록과 다르다")
        if plugin not in roots or plugin != target:
            continue
        if not _entry_matches_manifest(plugin, entry):
            raise ValueError("소유 기록의 실행 정의가 지금 connector 와 다르다")
    return value


def _entry_matches_manifest(plugin: str, entry: dict) -> bool:
    """모양을 본 소유 기록 항목이 지금 manifest 의 서버 이름과 실행 정의와 맞는지 본다. manifest 가 없으면 거짓이다."""
    manifest = _connector_manifest(plugin)
    return (manifest is not None and _server_matches(manifest, entry["server"])
            and entry.get("mcp_server", manifest["mcp_server"]) == manifest["mcp_server"])


def _entry_manifest_mismatches(plugin: str, entry: dict) -> tuple[str, ...]:
    """소유 기록과 현재 manifest 가 다른 공개된 정의 칸 이름만 돌려준다."""
    manifest = _connector_manifest(plugin)
    if manifest is None or not isinstance(entry.get("server"), dict):
        return ()
    recorded = _launcher_inner(entry["server"])
    expected = manifest["server"]
    # 실행기 칸(python, 실행기, 칸 대응, 값 받기 주소)이 지금 중계 정의와 다르면 `launcher` 로 알린다. 옛 보관 파일 정의도 여기 든다.
    stale = ["launcher"] if recorded is not entry["server"] and not _launcher_current(manifest, entry["server"]) else []
    if _is_remote_relay(recorded):
        # 중계 정의의 주소와 헤더는 Control Plane 이 정한다. manifest 와 비교할 칸이 없다.
        mismatches = [] if manifest["transport"] == "http" else ["transport"]
    elif manifest["transport"] == "http" or _is_remote(recorded):
        mismatches = [name for name in ("url", "headers", "strict_redirect_headers") if recorded.get(name) != expected.get(name)]
    else:
        mismatches = [name for name in ("command", "args") if recorded.get(name) != expected.get(name)]
        # `_server_matches` 가 선택 칸의 빈 값, 옛 운영자 env 참조, 주인별 디렉터리 값을 호환으로 인정한다.
        # command 와 args 를 현재 값으로 맞춘 뒤에도 다르면 env 정의가 실제로 다르다.
        comparable = {**recorded, "command": expected["command"], "args": expected["args"]}
        if not _server_matches(manifest, comparable):
            mismatches.append("env")
    if entry.get("mcp_server", manifest["mcp_server"]) != manifest["mcp_server"]:
        mismatches.append("mcp_server")
    return tuple(stale + mismatches)


def _remove_backup_env_copies(profile_dir: pathlib.Path) -> None:
    """이전 판이 백업에 남긴 `.env` 사본을 지운다. 백업 디렉터리가 없으면 아무것도 하지 않는다."""
    backups = profile_dir / "connector-backups"
    if not backups.is_dir():
        return
    for stale in backups.glob("*/.env"):
        try:
            stale.unlink()
        except OSError as error:
            logger.warning("dashboard-profile-api: 백업의 옛 env 사본을 지우지 못했다: %s", type(error).__name__)


def _entry_field_env(plugin: str, entry: dict) -> set:
    """소유 기록 항목의 플러그인이 profile `.env` 에 두는 이름이다.

    manifest 가 있으면 칸의 env 이름이고, 운영 목록에서 빠졌으면 기록의 서버 정의가 `${이름}` 으로 참조하던 이름이다.
    원격 MCP 의 기록이면 헤더 값이 참조하던 이름이다.
    """
    manifest = _connector_manifest(plugin) if plugin in _connector_roots() else None
    if manifest is not None:
        return {field["env"] for field in manifest["fields"]}
    if _is_remote(entry["server"]):
        return _remote_header_env(entry["server"])
    return {key for key, value in _launcher_inner(entry["server"])["env"].items() if value == "${%s}" % key}


def _bind_entry_shape(entry) -> None:
    """떼기가 쓰는 바인딩 항목의 모양만 본다. 지금 manifest 의 실행 정의와는 견주지 않는다.

    항목이 객체이고 `mode` 가 `bind` 여야 한다. 서버 이름과 스킬 이름은 설정에서 지울 키와 지울 디렉터리 이름이라
    경로 조각으로 쓸 수 있는지 `_connector_state` 와 같은 규칙으로 본다.
    """
    skills = entry.get("skills") if isinstance(entry, dict) else None
    if (not isinstance(entry, dict) or entry.get("mode") != BIND_MODE
            or not isinstance(entry.get("mcp_server"), str) or not SERVER_NAME_RE.match(entry["mcp_server"])
            or not isinstance(skills, list) or len(set(map(str, skills))) != len(skills)
            or any(not isinstance(name, str) or not SKILL_NAME_RE.match(name) or ".." in name for name in skills)):
        raise ValueError("connector 소유 기록의 바인딩 필드가 올바르지 않다")


def _bind_entry_env(manifest: dict | None, entry: dict) -> set:
    """떼기가 profile `.env` 에서 지울 이름이다.

    기록의 서버 정의가 `${이름}` 으로 참조하는 이름은 늘 지운다. 원격 MCP 의 기록이면 헤더 값이 참조하는 이름이다. 운영 목록에서 빠졌거나 실행 정의가 바뀌어도 설치할 때 쓴
    이름이 거기 남아 있다. manifest 가 있고 기록의 실행 정의가 지금과 같으면 칸의 env 이름도 지운다.
    Control Plane 이 쓰는 이름은 지우지 않는다.
    """
    # 실행기 정의는 칸 env 를 `${이름}` 으로 펼쳐 본다. 떼기가 `.env` 에 남은 옛 사본도 지운다.
    server = _launcher_inner(entry.get("server"))
    env = server.get("env") if isinstance(server, dict) else None
    names = {key for key, value in env.items() if isinstance(key, str) and value == "${%s}" % key} \
        if isinstance(env, dict) else set()
    if _is_remote(server):
        names |= _remote_header_env(server)
    if manifest is not None:
        try:
            matches = _server_matches(manifest, server)
        except (KeyError, TypeError, AttributeError, ValueError):
            matches = False
        if matches:
            names |= {field["env"] for field in manifest["fields"]}
    return names - BASE_ENV_KEYS


def _skill_tree_files(directory: pathlib.Path) -> dict | None:
    """profile 에 설치한 스킬 디렉터리 하나의 정규 파일이다. `{상대 경로: 경로}` 다. 없으면 None 이다.

    그 아래 어느 항목이든 링크이면 예외다. 링크를 따라 profile 밖의 파일을 지우거나 읽지 않는다.
    """
    if directory.is_symlink():
        raise ValueError("스킬 디렉터리가 링크다")
    if not directory.is_dir():
        return None
    files = {}
    for current, dirs, names in os.walk(directory):
        for child in dirs + names:
            if os.path.islink(os.path.join(current, child)):
                raise ValueError("스킬 디렉터리 아래에 링크가 있다")
        for name in names:
            path = pathlib.Path(current) / name
            files[path.relative_to(directory).as_posix()] = path
    return files
