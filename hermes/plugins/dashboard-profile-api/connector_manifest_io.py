"""플러그인 운영 목록과 manifest 원문을 읽는다."""

from __future__ import annotations

import os
import pathlib

from .common import _warn_once, logger
from .connector.guard.core import _strict_json
from .connector_schema import CONNECTOR_AGENT_ROOT_ENV, CONNECTOR_COMMAND_ENV, CONNECTOR_ID_RE, CONNECTOR_ROOTS_ENV
from .connector.transport.remote import _portable_remote_server


def _connector_roots() -> dict[str, dict]:
    """운영 목록이다. 읽지 못한 항목은 경고만 남기고 뺀다. 형식은 `_read_connector_roots` 가 갖는다."""
    return _read_connector_roots()[0]


def _read_connector_roots() -> tuple[dict[str, dict], bool]:
    """운영 목록과, 그 목록을 빠짐없이 읽었는지를 함께 돌려준다. 읽지 못해 뺀 것이 하나라도 있으면 뒤의 값이 False 다.

    목록은 `{"<플러그인 이름>": {"root", "command", "env", "url"}}` 다.

    환경 변수 목록에 묶음 루트 바로 아래의 플러그인을 더한다. 같은 이름은 환경 변수의 항목이 이긴다.
    환경 변수에 적은 항목이 틀려 버려져도 그 이름을 묶음의 것으로 채우지 않는다. 운영자가 정한 주소나 env 없이 다른 정의로 붙지 않게 한다.
    환경 변수 전체를 읽지 못하면 어느 이름을 적었는지 알 수 없어 빈 dict 다.

    환경 변수의 값은 이름마다 문자열(plugin 디렉터리)이나
    `{"root": "<plugin 디렉터리>", "command": "<실행 파일>", "env": {"<이름>": "<값>"}, "url": "<원격 MCP 주소>"}` 다.
    문자열은 `{"root": 그 값}` 으로 읽는다. `url` 은 없으면 None 이고, 모양은 원격 MCP 서버 정의를 읽을 때 본다.
    """
    raw = os.environ.get(CONNECTOR_ROOTS_ENV, "").strip()
    try:
        value = _strict_json(raw) if raw else {}
    except ValueError:
        value = None
    if not isinstance(value, dict) or any(not isinstance(entry, (str, dict)) for entry in value.values()):
        # 값에는 운영 경로가 들어 있어 로그에 싣지 않는다.
        logger.warning("dashboard-profile-api: %s 가 문자열이나 object 값의 JSON object 가 아니다", CONNECTOR_ROOTS_ENV)
        return {}, False
    roots = {}
    for name, entry in value.items():
        if isinstance(entry, str):
            entry = {"root": entry}
        root, command, env, url = entry.get("root"), entry.get("command"), entry.get("env", {}), entry.get("url")
        if (set(entry) - {"root", "command", "env", "url"} or not isinstance(root, str)
                or not (command is None or isinstance(command, str)) or not isinstance(env, dict)
                or not (url is None or isinstance(url, str))
                or any(not isinstance(key, str) or not isinstance(item, str) for key, item in env.items())):
            logger.warning("dashboard-profile-api: %s 의 %s 항목 모양이 올바르지 않아 버렸다", CONNECTOR_ROOTS_ENV, name)
            continue
        if not os.path.isabs(root) or (command is not None and not os.path.isabs(command)):
            logger.warning("dashboard-profile-api: %s 의 %s 경로가 절대 경로가 아니라 버렸다", CONNECTOR_ROOTS_ENV, name)
            continue
        roots[name] = {"root": pathlib.Path(root), "command": command, "env": dict(env), "url": url}
    listed_all = len(roots) == len(value)
    bundled, bundled_all = _bundled_connectors(set(value))
    for name, root in bundled.items():
        roots[name] = {"root": root, "command": _connector_command(), "env": {}, "url": None}
    return roots, listed_all and bundled_all


def _connector_agent_root() -> str:
    """배포한 플러그인 묶음의 루트다. 없으면 빈 문자열이고, 경로의 모양은 쓰는 쪽이 본다."""
    return os.environ.get(CONNECTOR_AGENT_ROOT_ENV, "").strip()


def _bundled_connectors(listed: set) -> tuple[dict[str, pathlib.Path], bool]:
    """묶음 루트 바로 아래의 플러그인 디렉터리와, 빠짐없이 읽었는지다. `listed` 의 이름은 보지 않는다.

    링크인 디렉터리, manifest 를 읽지 못하는 디렉터리, 이름이 manifest 와 다른 디렉터리는 뺀다.
    뺀 디렉터리의 이름이 플러그인 이름의 모양이면 빠짐없이 읽지 못한 것이다. 플러그인 이름이 될 수 없는 디렉터리는 세지 않는다.
    배포가 디렉터리를 지우면 다음 요청부터 목록에서 빠진다.
    """
    raw = _connector_agent_root()
    if not raw:
        return {}, True
    if not os.path.isabs(raw):
        logger.warning("dashboard-profile-api: %s 가 절대 경로가 아니다", CONNECTOR_AGENT_ROOT_ENV)
        return {}, False
    try:
        with os.scandir(raw) as entries:
            # 링크의 대상은 보지 않는다. 끊어졌거나 순환하는 링크 하나를 따라가다 난 오류로 묶음 전체가 빠지지 않게 한다.
            names = sorted((entry.name, entry.is_symlink()) for entry in entries
                           if entry.is_symlink() or entry.is_dir(follow_symlinks=False))
    except OSError as error:
        _warn_once("플러그인 묶음 루트", error)
        return {}, False
    found, complete = {}, True
    for name, linked in names:
        if name in listed or not CONNECTOR_ID_RE.fullmatch(name):
            continue
        root = pathlib.Path(raw) / name
        try:
            if linked:
                raise ValueError("묶음 루트의 항목이 링크다")
            if _read_plugin_manifest(root).get("name") != name:
                raise ValueError("플러그인 manifest 의 이름이 디렉터리와 다르다")
        except Exception as error:
            # 목록은 요청마다 읽는다. 같은 실패는 한 번만, 경로가 든 예외 메시지 없이 남긴다.
            _warn_once("묶음의 플러그인 %r" % name, error)
            complete = False
            continue
        found[name] = root
    return found, complete


def _connector_command() -> str | None:
    """플러그인 MCP 서버를 실행할 파일의 기본 절대 경로다. 없거나 절대 경로가 아니면 None 이다."""
    command = os.environ.get(CONNECTOR_COMMAND_ENV, "").strip()
    if not command:
        return None
    if not os.path.isabs(command):
        logger.warning("dashboard-profile-api: %s 가 절대 경로가 아니다", CONNECTOR_COMMAND_ENV)
        return None
    return command


def _read_connector_json(root: pathlib.Path, relative: str):
    path = root / relative
    if path.resolve() != path or not path.is_file():
        raise ValueError("%s 가 없거나 링크다" % relative)
    return _strict_json(path.read_text(encoding="utf-8"))


def _read_plugin_manifest(root: pathlib.Path) -> dict:
    """Claude Code, 이식형, Codex manifest 순으로 있는 것을 읽어 앞선 것을 돌려준다.

    여럿 있으면 이름이 같아야 한다. 스킬 목록은 합치지 않는다.
    합치면 Claude Code 나 Codex 에서 보이는 스킬과 assistant 가 설치하는 스킬이 달라진다.
    """
    return _read_plugin_manifests(root)[0]


class _MissingPluginRoot(ValueError):
    """등록한 설치 디렉터리 자체가 없다. 선택 설치 여부는 목록만으로 알 수 없다."""


def _read_plugin_manifests(root: pathlib.Path) -> list[dict]:
    """있는 manifest 를 Claude Code, 이식형, Codex 순으로 모두 읽는다. 버전은 이 순서로 찾는다."""
    # 없는 파일과 링크를 가른다. 링크는 `_read_connector_json` 이 거절한다.
    present = [relative for relative in (".claude-plugin/plugin.json", "plugin.json", ".codex-plugin/plugin.json")
               if os.path.lexists(root / relative)]
    if not present:
        try:
            root.lstat()
        except FileNotFoundError as error:
            raise _MissingPluginRoot("설치 디렉터리가 없다") from error
        raise ValueError("플러그인 manifest 가 없다")
    manifests = [_read_connector_json(root, relative) for relative in present]
    if any(not isinstance(manifest, dict) for manifest in manifests):
        raise ValueError("플러그인 manifest 는 객체여야 한다")
    if any(manifest.get("name") != manifests[0].get("name") for manifest in manifests[1:]):
        raise ValueError("플러그인 manifest 의 이름이 다르다")
    return manifests


def _read_assistant_json(root: pathlib.Path):
    """assistant 전용 선언을 읽는다. `assistant.json` 이 있으면 그것, 없으면 옛 이름 `connector.json` 이다.

    둘 다 있으면 거절한다. 하나를 골라 읽으면 작성자가 옛 파일을 지우지 않은 채 다른 값을 읽는 일을 모른다.
    둘 다 없으면 None 이다. 표준 플러그인으로 읽는다(ADR-20261101 plugin-without-assistant-json).
    """
    present = [relative for relative in ("assistant.json", "connector.json") if os.path.lexists(root / relative)]
    if len(present) == 2:
        raise ValueError("assistant.json 과 connector.json 이 함께 있다")
    if not present:
        return None
    return _read_connector_json(root, present[0])


def _read_mcp_definition(root: pathlib.Path, plugin: dict):
    """manifest 의 `mcpServers` 경로, 없으면 `.mcp.json` 이나 이식형 `mcp.json` 을 읽는다.

    인라인 정의(객체)는 받지 않는다. 경로는 플러그인 안의 링크 없는 파일이어야 한다.
    """
    present = [name for name in (".mcp.json", "mcp.json") if os.path.lexists(root / name)]
    if len(present) > 1:
        raise ValueError(".mcp.json 과 mcp.json 이 함께 있다")
    relative = plugin.get("mcpServers", present[0] if present else ".mcp.json")
    if not isinstance(relative, str):
        raise ValueError("MCP 정의 경로가 올바르지 않다")
    relative = relative.removeprefix("./")
    path = pathlib.Path(os.path.normpath(root / relative))
    if not relative or path == root or not path.is_relative_to(root):
        raise ValueError("MCP 정의 경로가 올바르지 않다")
    mcp = _read_connector_json(root, relative)
    if isinstance(mcp, dict) and "mcpServers" in mcp:
        # 이식형 문서의 schema 주소는 실행 설정이 아니다. 나머지 모양은 기존 검증에 맡긴다.
        mcp.pop("$schema", None)
        servers = mcp["mcpServers"]
    else:
        servers = mcp
    if isinstance(servers, dict):
        for name, server in servers.items():
            if isinstance(server, dict) and server.get("type") in ("http", "streamable-http"):
                servers[name] = _portable_remote_server(name, server)
    return mcp
