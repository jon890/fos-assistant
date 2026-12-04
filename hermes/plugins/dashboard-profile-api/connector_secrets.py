"""Control Plane 의 연결 값 옮기기가 부르는 export 와 purge 경로다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」).

- export: 그 연결을 옛 정의로 붙인 profile 들의 `.env` 사본을 준다. 보관 파일과 OAuth 파일은 읽지 않는다. 풀 key 가 없고, 남은 파일은
  값을 내주는 데 쓰지 않는다(같은 설계의 「PR3c 구현 개정」, 스펙 DECISION18)
- purge: Control Plane 이 값을 데이터베이스에 옮기고 대조한 뒤 부른다. 바인딩을 값 없는 중계 정의로 바꾸고, `.env` 의 칸 줄,
  그 연결의 남은 보관 파일과 OAuth 파일 순서로 지운다. 파일은 이름으로만 지우고 읽지 않는다. 본문의 `oauth_moved` 는 받고 무시한다.
  원격 플러그인은 `values_url` 대신 profile 마다의 Control Plane 중계 주소 `relay_urls` 를 받아 원격 바인딩을 중계 정의로 바꾸고
  `.env` 사본을 지운다(같은 설계의 「PR3 원격 중계」)

값은 export 응답에만 있다. 로그에는 플러그인 id 와 수, 예외 종류만 쓴다. profile 이름과 경로를 쓰지 않는다.
"""

from __future__ import annotations

import asyncio
import json

from .common import (
    CONNECTOR_HOST_MARKER,
    MANAGED_MARKER,
    PROFILE_NAME_RE,
    _env_line_key,
    _env_value,
    _json_object,
    _rejected,
    logger,
)
from .connector_binding_migration import _migrate_binding
from .connector_launch import _is_launcher, _values_url_ok
from .connector_manifest import _connector_manifest, _connector_roots
from .connector_remote import _is_remote, _is_remote_relay, _remote_relay_url_ok
from .connector_schema import CONNECTOR_ID_RE, CONNECTOR_STATE, VAULT_ID_RE
from .connector_state import _connector_state
from .connector_vault import _field_values, _remove_vault_files, _vault_file_paths

SECRETS_PREFIX = "/api/connector-secrets/"
SECRETS_ACTIONS = frozenset({"export", "purge"})
PROFILES_MAX = 32
# purge 는 로컬이면 값 받기 주소 `values_url`, 원격이면 profile 마다의 중계 주소 `relay_urls` 하나를 받는다.
BODIES = {"export": ({"vault", "connector", "profiles"},),
          "purge": ({"vault", "connector", "values_url", "profiles"}, {"vault", "connector", "relay_urls", "profiles"})}
# 본문에 있어도 되는 키다. Control Plane 이 refresh token 을 데이터베이스에 옮겼다는 옛 표시다(설계 「PR2 단추 연결」).
# 받고 무시한다. 옮기기는 refresh token 이 암호문에 있는 단추 연결만 purge 하므로 남은 OAuth 파일은 늘 지운다.
OPTIONAL = {"export": set(), "purge": {"oauth_moved"}}


class PurgeBlocked(Exception):
    """바꾸지 못하는 바인딩이 있어 아무것도 쓰지 않았다."""


def _bindings(vault: str, connector: str, profiles: list) -> list:
    """요청의 profile 가운데 그 연결(`vault`)로 그 플러그인을 붙인 바인딩이다. `[(profile, 디렉터리, 항목)]` 이다.

    소유 기록의 `vault` 가 요청과 다른 바인딩은 다른 연결이라 다루지 않는다. 없는 profile, 관리 표식이 없는 profile 은 건너뛴다.
    """
    from hermes_cli.profiles import get_profile_dir, profile_exists

    found = []
    for profile in profiles:
        if not profile_exists(profile):
            continue
        directory = get_profile_dir(profile)
        state_path = directory / CONNECTOR_STATE
        if (not ((directory / MANAGED_MARKER).is_file() or (directory / CONNECTOR_HOST_MARKER).is_file())
                or state_path.is_symlink() or not state_path.is_file()):
            continue
        entry = _connector_state(json.loads(state_path.read_text(encoding="utf-8"))).get(connector)
        if entry is not None and entry.get("vault") == vault:
            found.append((profile, directory, entry))
    return found


def _legacy_copy(directory, manifest: dict, entry: dict) -> dict | None:
    """옛 정의(`${이름}` 참조) 로컬 바인딩과 사본 정의 원격 바인딩의 `.env` 칸 값이다. 그런 정의가 아니거나 사본이 없으면 None 이다.

    원격 중계 정의는 사본이 없다. 실행기 정의의 `.env` 에 남은 줄은 정의가 참조하지 않아 값의 원본이 아니다.
    """
    server = entry["server"]
    if _is_remote_relay(server) or _is_launcher(server):
        return None
    env_path = directory / ".env"
    if env_path.is_symlink() or not env_path.is_file():
        return None
    text = env_path.read_text(encoding="utf-8")
    values = {field["key"]: _env_value(text, field["env"]) for field in manifest["fields"]}
    values = {key: value for key, value in values.items() if value}
    return values or None


def _export(vault: str, connector: str, manifest: dict, profiles: list) -> dict:
    """옮길 값을 고른다. `{"source", "values"}` 다. 사본이 없으면 `none` 이다.

    보관 파일과 OAuth 파일은 읽지 않는다. 남은 파일이 있어도 `none` 이라, 암호문이 있는 연결은 purge 로 가 그 파일을 지우고
    암호문이 없는 연결은 Control Plane 이 「다시 연결 필요」 로 둔다(설계 「배포 때 옮기기」 의 6).
    """
    copies = [copy for copy in (_legacy_copy(directory, manifest, entry)
                                for _, directory, entry in _bindings(vault, connector, profiles)) if copy is not None]
    if not copies:
        return {"source": "none"}
    # profile 마다 값이 다르면 어느 것이 맞는지 고르지 않는다(스펙 DECISION20).
    if any(copy != copies[0] for copy in copies):
        return {"source": "unreadable"}
    # 단추로 채우는 칸은 비어도 받는다. 암호문이 없는 단추 연결은 refresh token 이 없어 Control Plane 이 대조 실패로 본다.
    values = _field_values(manifest, copies[0], oauth=manifest.get("oauth") is not None)
    if values is None:
        return {"source": "unreadable"}
    return {"source": "env", "values": values}


def _purge(vault: str, connector: str, manifest: dict, values_url: str | None, profiles: list,
           relay_urls: dict | None = None) -> dict:
    """바인딩을 중계 정의로 바꾸고 Hermes 쪽 파일을 지운다. 바꾸지 못하는 바인딩이 하나라도 있으면 아무것도 쓰지 않는다.

    로컬 플러그인은 `values_url` 로 그 연결의 로컬 바인딩을, 원격 플러그인은 `relay_urls[profile]` 로 그 연결의 원격 바인딩을 바꾼다.
    남은 보관 파일과 OAuth 파일은 서버 정의에 들지 않아 재시작을 알릴 까닭이 아니다.
    """
    remote = relay_urls is not None
    targets = [(profile, directory, entry) for profile, directory, entry in _bindings(vault, connector, profiles)
               if _is_remote(entry["server"]) == remote]

    def migrate(profile, directory, entry, write=True):
        return _migrate_binding(directory, connector, entry, None if remote else values_url, write=write,
                                relay_url=relay_urls[profile] if remote else None)

    field_env = {field["env"] for field in manifest["fields"]}
    copies = any(_legacy_copy(directory, manifest, entry) is not None for _, directory, entry in targets) or any(
        (directory / ".env").is_file() and not (directory / ".env").is_symlink()
        and {_env_line_key(line) for line in (directory / ".env").read_text(encoding="utf-8").splitlines()}
        & field_env for _, directory, entry in targets)
    # Hermes 쪽에 값이 남아 있으면 앞 주기가 정의를 바꾼 뒤 지우기 전에 멈췄을 수 있다. 이미 중계 정의인 바인딩도 재시작을 알린다.
    # 보관 파일은 있는지만 보고 읽지 않는다. OAuth 파일은 정의와 상관없어 보지 않는다.
    leftover = copies or any(path.exists() for path in _vault_file_paths(vault)[:2])
    for profile, directory, entry in targets:
        if migrate(profile, directory, entry, write=False) == "left":
            raise PurgeBlocked()
    results = []
    for profile, directory, entry in targets:
        outcome = migrate(profile, directory, entry)
        if outcome == "left":
            raise PurgeBlocked()
        results.append({"profile": profile, "restart_required": outcome == "moved" or leftover})
    # 정의를 다 바꾼 뒤 지운다. 앞에서 멈추면 파일이 남고 다음 주기가 다시 한다.
    removed = _remove_vault_files(vault)
    logger.info("dashboard-profile-api: 연결 값 purge id=%s 바인딩 %d, 정의 바꿈 %d, 지운 파일 %d", connector,
                len(results), sum(1 for item in results if item["restart_required"]), removed)
    return {"ok": True, "profiles": results}


def _body_problem(action: str, body) -> str | None:
    if body is None or not any(shape <= set(body) <= shape | OPTIONAL[action] for shape in BODIES[action]):
        return "%s 만 필요하다" % " 나 ".join(", ".join(sorted(shape)) for shape in BODIES[action])
    if "oauth_moved" in body and body["oauth_moved"] is not True:
        return "oauth_moved 는 true 만 받는다"
    profiles = body["profiles"]
    if (not isinstance(body["vault"], str) or not VAULT_ID_RE.match(body["vault"])
            or not isinstance(body["connector"], str) or not CONNECTOR_ID_RE.match(body["connector"])
            or not isinstance(profiles, list) or len(profiles) > PROFILES_MAX or len(set(map(str, profiles))) != len(profiles)
            or any(not isinstance(name, str) or name == "default" or not PROFILE_NAME_RE.match(name) for name in profiles)
            or ("values_url" in body and not _values_url_ok(body["values_url"]))):
        return "본문 모양이 올바르지 않다"
    relay_urls = body.get("relay_urls")
    if "relay_urls" in body and (not isinstance(relay_urls, dict) or set(relay_urls) != set(profiles)
                                 or any(not _remote_relay_url_ok(url) for url in relay_urls.values())
                                 or len(set(relay_urls.values())) != len(relay_urls)):
        # 중계 표식은 바인딩마다 달라 profile 끼리 겹치지 않는다.
        return "relay_urls 는 profiles 마다 다른 중계 주소다"
    return None


async def _connector_secrets_request(request, action: str, write_lock: asyncio.Lock):
    """`/api/connector-secrets/<action>` 하나를 처리한다. 토큰 검사는 부르는 쪽이 했다.

    전역 `write_lock` 안에서 바인딩 설치와 겹치지 않게 한다.
    """
    from starlette.responses import JSONResponse

    body = await _json_object(request)
    problem = _body_problem(action, body)
    if problem is not None:
        return _rejected(problem)
    connector = body["connector"]
    manifest = _connector_manifest(connector) if connector in _connector_roots() else None
    if manifest is None:
        return _rejected("쓸 수 있는 connector 가 아니다", 404)
    if action == "purge" and ("relay_urls" in body) != (manifest["transport"] == "http"):
        return _rejected("로컬 플러그인은 values_url, 원격 플러그인은 relay_urls 로만 바꾼다")
    if action == "purge" and "relay_urls" in body and not manifest["fields"]:
        # 칸이 없는 원격 플러그인은 지킬 값이 없어 중계하지 않는다(설계 「값 표식」 의 발급 조건).
        return _rejected("칸이 없는 원격 플러그인은 중계 정의로 바꾸지 않는다")
    try:
        async with write_lock:
            if action == "export":
                answer = await asyncio.to_thread(_export, body["vault"], connector, manifest, body["profiles"])
            else:
                answer = await asyncio.to_thread(_purge, body["vault"], connector, manifest, body.get("values_url"),
                                                 body["profiles"], body.get("relay_urls"))
        return JSONResponse(answer, status_code=200)
    except PurgeBlocked:
        logger.warning("dashboard-profile-api: 연결 값 purge 가 바꾸지 못하는 바인딩을 만나 아무것도 쓰지 않았다 id=%s", connector)
        return _rejected("운영자 설정과 충돌하는 바인딩이 있다", 409)
    except Exception as error:
        logger.warning("dashboard-profile-api: 연결 값 %s 실패 id=%s: %s", action, connector, type(error).__name__)
        return _rejected("연결 값을 다루지 못했다", 503)
