"""## 만든 자리에서 설정 틀을 쓴다

clone 없이 만든 profile 은 `config.yaml` 에 `model` 만 받는다.
그대로 두면 API 경로가 `hermes-api-server` 복합 toolset 으로 떨어져
`terminal`, `file`, `memory` 를 포함한 거의 모든 toolset 이 열린다.
그래서 토큰으로 부른 `POST /api/profiles` 는 처리기가 성공한 뒤 같은 요청 안에서 아래를 한다.

0. 처리기에 넘기는 본문에 `mirror_credentials: false` 를 넣는다. Hermes 의 기본값은 대시보드 profile 의 `.env` 를
   새 profile 로 복사한다
1. 새로 생긴 이름이 정확히 하나이고, 그 `.env` 에 값이 없고 `auth.json` 이 없는지 본다. 있으면 복사가 꺼지지 않은 것이다
2. 본문에 `mcp_token` 이 있으면 그 profile 의 `.env` 에 `MCP_FOS_ASSISTANT_API_KEY` 로 먼저 쓴다
   운영이 `FOS_ASSISTANT_PROFILE_SHARED_ENV` 에 적은 이름이 있으면 그 값도 넣는다. 기본은 비어 있다
3. 같은 디렉터리의 `default-config.yaml.template` 을 쓴다. 기본 모델도 틀의 값이다.
   틀에는 Control Plane MCP 등록과 켤 profile plugin 목록이 들어 있다
4. `.no-bundled-skills` 표식을 쓴다
5. 틀의 `plugins.enabled` 에 있는 plugin 을 `profile-plugins/<이름>/` 에서 그 profile 로 복사한다
6. 쓴 파일을 다시 읽어 `_get_platform_tools(config, "api_server")` 로 계산하고,
   `FORBIDDEN_TOOLSETS` 가 하나도 없는지 본다
7. 관리 표식 `MANAGED_MARKER` 를 쓴다
8. 공유 gateway 에 그 profile 의 plugin 을 다시 읽으라고 알린다. 실패해도 만들기는 성공이다.
   gateway 가 새 profile 을 아직 받지 않았다고 답하면 잠깐 쉬고 다시 알린다(아래 "다시 읽기를 다시 묻는다")

1~7 에서 하나라도 실패하면 새로 생긴 이름을 모두 지우고 500 을 돌려준다.
틀이 없거나, 복사할 plugin 이 없거나, 계산 함수를 읽어 오지 못하거나, 계산이 예외를 내는 경우가 모두 여기 해당한다.
`_get_platform_tools` 는 밑줄로 시작하는 내부 함수라 Hermes 를 올릴 때 이름이 바뀔 수 있다.
그때 넓게 열린 profile 이 남지 않고 만들기가 거절되게 하려는 것이다.

MCP 토큰은 틀에 넣지 않는다. 틀은 `${MCP_FOS_ASSISTANT_API_KEY}` 참조만 두고,
Control Plane 이 토큰을 발급해 만들기 본문의 `mcp_token` 으로 보낸다.
**토큰은 MCP 등록보다 먼저 `.env` 에 있어야 한다.** 8 의 다시 읽기가 그 자리에서 MCP 에 붙는다.
토큰 없이 붙으면 연결이 실패하고 Hermes 가 다시 붙기를 미뤄, 그 사이 첫 대화가 Control Plane 도구 없이 돈다
(2026-12-14 로컬 실측 약 90초). 토큰 없이 만든 profile 은 옛 Control Plane 이 뒤에 `PUT /api/env` 로 넣는다.

**다시 읽기를 다시 묻는다.** gateway 는 새 profile 디렉터리를 보자마자 plugin 을 한 번 찾고(5 의 복사 전이라 `fos-ctx` 가 빠진다),
그 profile 을 받은 목록에 넣는 것은 조금 뒤다. 8 이 그 사이에 닿으면 gateway 가 "home is not served by this gateway" 로
다시 읽기를 거절하고, `fos-ctx` 없이 찾은 목록이 남아 첫 대화의 Control Plane 도구 호출이 `_fos_ctx` 서명 없이 나가 모두 거절된다
(2026-12-16 로컬 실측, 새 profile 6번 중 1번). 그래서 그 답이면 `RELOAD_RETRY_SECONDS` 동안 `RELOAD_RETRY_INTERVAL` 마다 다시 묻는다.

**만들기 전 목록을 읽지 못하면 처리기를 부르지 않는다.**
전후 목록의 차이로 새 이름을 찾으므로, 앞의 목록이 비면 운영 profile 전부가 새 이름으로 보여
되돌리기가 그것을 지운다.

## 판정 전용 profile

본문에 `"kind": "judge"` 가 있으면 위 2~6 대신 `judge-config.yaml.template` 을 쓴다.
plugin 을 복사하지 않고, 계산한 API 도구가 비었는지와 기억, MCP, 대체 provider 가 꺼졌는지를 같은 요청 안에서 본다.
아니면 위와 같이 지우고 500 이다. `GET /api/profiles/<이름>/judge-readiness` 는 그 조건을 지키는지만 답한다.

## 지우기

`DELETE /api/profiles/<이름>` 은 그 profile 에 관리 표식이 있을 때만 토큰으로 받는다.
표식은 위 6 에서만 쓴다. 사람이 대시보드나 CLI 로 만든 profile 과 기본 profile 에는 없다.
그래서 이 토큰으로 지울 수 있는 것은 이 토큰으로 만든 profile 뿐이다.
표식은 파일이라 대시보드를 다시 띄워도 남는다.
"""

from __future__ import annotations

import asyncio
import json
import os
import pathlib
import re
import shutil
import time
from contextlib import suppress
from typing import Optional
from .common import (
    MANAGED_MARKER,
    PLUGIN_DIR,
    BASE_ENV_KEYS,
    PROFILE_NAME_RE,
    SKILL_NAME_RE,
    _atomic_private_write,
    _env_line,
    _env_line_key,
    _failure_kind,
    _json_object,
    _missing_profile,
    _profile_rejection,
    _rejected,
    _write_managed_marker,
    logger,
)
from .connector_manifest import _connector_catalog
from .connector_manifest_io import _read_assistant_json, _read_connector_roots
from .model_providers import DECLARATION_ROOT, _read_declarations
from .judge_profile import _apply_judge_template


TEMPLATE_PATH = PLUGIN_DIR / "default-config.yaml.template"
# 틀의 plugins.enabled 에 있는 profile plugin 의 원본이다. `hermes/bundle.sh` 가 함께 복사한다.
PROFILE_PLUGIN_DIR = PLUGIN_DIR / "profile-plugins"

# gateway 가 새 profile 을 받기 전에 닿은 다시 읽기를 다시 묻는 시간과 간격이다.
# 틈은 로컬에서 한 번 관측했을 뿐이라 10초로 넉넉한지는 확인하지 못했다. 넘기면 경고 로그만 남는다.
RELOAD_RETRY_SECONDS = 10.0
RELOAD_RETRY_INTERVAL = 0.5
RELOAD_NOT_SERVED = "home is not served by this gateway"

# 틀을 쓴 뒤 API 경로에 하나라도 남으면 만든 것을 지운다.
FORBIDDEN_TOOLSETS = frozenset({"memory", "terminal", "file", "code_execution", "browser"})
# 기존 단일 파일 plugin 을 갱신할 때 하위 모듈을 모두 둔 뒤 진입점을 바꾼다.
PROFILE_PLUGIN_FILES = (
    "plugin.yaml", "context.py", "connector_policy.py", "subagent.py", "product_page_photos.py", "product_page.py", "hooks.py",
    "image_headers.py", "image_conversion.py", "image_helper.py", "image_runtime.py", "attachment_inspect.py",
    "tool_guard.py", "moved_modules.py", "approval_guard.py", "argument_names.py", "handoff.py", "generated_image.py", "image_source.py", "found_links.py", "next_step.py",
    "run_trace.py", "stdout_log.py", "model_calls.py", "provider_check.py", "__init__.py",
)
# POST /api/profiles 본문에 둘 수 있는 키다. clone_from 처럼 다른 profile 의 파일을 끌어오는 키를 막는다.
PROFILE_CREATE_KEYS = frozenset({"name", "no_skills", "description", "kind", "mcp_token"})
# 틀의 Control Plane MCP 등록이 헤더에서 읽는 이름이다. 만들기 본문의 `mcp_token` 을 이 이름으로 쓴다.
MCP_TOKEN_ENV = "MCP_FOS_ASSISTANT_API_KEY"
# Control Plane 이 발급하는 토큰의 모양이다. base64url 이고 `.env` 한 줄에 따옴표 없이 들어간다.
MCP_TOKEN_RE = re.compile(r"[A-Za-z0-9_-]{16,256}")
# 새 에이전트 profile 에 대시보드 profile 의 값을 넣을 env 이름 목록이다. 쉼표로 나누고, 없거나 비면 아무것도 넣지 않는다.
SHARED_ENV = "FOS_ASSISTANT_PROFILE_SHARED_ENV"
SHARED_ENV_NAME_RE = re.compile(r"[A-Z][A-Z0-9_]*")
# 허용 목록에 적어도 옮기지 않는 이름의 앞부분이다. 공유 listener 를 쓰는 profile 에 `API_SERVER_*` 가 들어가면 listener 를
# 따로 열려고 한다. `HERMES_DASHBOARD_*` 는 대시보드 자신의 서비스 토큰과 설정이다.
SHARED_ENV_REFUSED_PREFIXES = ("API_SERVER_", "HERMES_DASHBOARD_")
# 만들기 본문의 kind 로 받는 값이다. 없으면 에이전트 profile 이다.
PROFILE_KINDS = frozenset({"judge"})


def _profile_names() -> Optional[frozenset]:
    """지금 있는 profile 이름을 돌려준다. 읽지 못하면 None 이다."""
    try:
        from hermes_cli.profiles import list_profile_names

        return frozenset(list_profile_names())
    except Exception as error:
        logger.error("dashboard-profile-api: profile 목록을 읽지 못했다: %s", _failure_kind(error))
        return None


def _copy_profile_plugin(name: str, profile_dir: pathlib.Path) -> None:
    """profile plugin 하나를 그 profile 의 plugins/ 로 복사한다. 파일 644, 디렉터리 755 다."""
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", name):
        raise ValueError("profile plugin 이름이 올바르지 않다: %r" % name)
    source = PROFILE_PLUGIN_DIR / name
    if not (source / "plugin.yaml").is_file() or not (source / "__init__.py").is_file():
        raise FileNotFoundError("%s 에 plugin 이 온전하지 않다" % source)
    target = profile_dir / "plugins" / name
    # 처리기가 만든 profile 이라 plugin 이 있을 리 없다. 있으면 무엇이 둔 것인지 모르므로 멈춘다.
    if target.exists():
        raise FileExistsError("%s 가 이미 있다" % target)
    shutil.copytree(source, target, ignore=shutil.ignore_patterns("__pycache__"))
    for current, dirs, files in os.walk(target):
        os.chmod(current, 0o755)
        for file_name in files:
            os.chmod(os.path.join(current, file_name), 0o644)
    os.chmod(target.parent, 0o755)


def _profile_plugin_files(name: str) -> dict[str, bytes] | None:
    """설치 묶음에 든 profile plugin 의 파일 이름과 바이트다. 디렉터리나 파일 하나가 없으면 None 이다.

    저장소에서 바로 읽은 plugin 에는 묶음 디렉터리가 없다. 그때는 견줄 판이 없다.
    """
    source = PROFILE_PLUGIN_DIR / name
    if not source.is_dir() or any(not (source / file_name).is_file() for file_name in PROFILE_PLUGIN_FILES):
        return None
    return {file_name: (source / file_name).read_bytes() for file_name in PROFILE_PLUGIN_FILES}


def _write_mcp_token(profile_dir: pathlib.Path, token: str) -> None:
    """그 profile 의 `.env` 에 MCP 토큰 한 줄을 쓴다. 같은 이름의 줄은 바꾸고 다른 줄은 그대로 둔다. 파일은 600 이다."""
    env_path = profile_dir / ".env"
    lines = env_path.read_text(encoding="utf-8").splitlines(keepends=True) if env_path.exists() else []
    kept = [line if line.endswith("\n") else line + "\n" for line in lines if _env_line_key(line) != MCP_TOKEN_ENV]
    _atomic_private_write(env_path, "".join(kept + [_env_line(MCP_TOKEN_ENV, token)]).encode("utf-8"))
    os.chmod(env_path, 0o600)


def _diagnose_failed_create(before: frozenset, name: str) -> None:
    """생성 실패 뒤 틀 없는 profile 이 남지 않게 한다. 이름이나 요청값을 기록하지 않는다.

    생성은 profile 쓰기 잠금 안에서 돌아 API 경유 동시 생성이 없다. 요청한 이름 하나만
    새로 생겼으면 이 요청이 만든 것으로 보고 지운다. 여러 이름이 새로 보이면 경합으로
    보고 모두 보존한다.
    """
    # 정리 중 조회나 로그 기록이 실패해도 원래 예외와 응답을 유지한다.
    with suppress(Exception, asyncio.CancelledError):
        after = _profile_names()
        if after is None:
            return
        added = after - before
        if name == "default" or not PROFILE_NAME_RE.fullmatch(name):
            logger.debug("dashboard-profile-api: 생성 실패 뒤 요청 이름을 그대로 대조할 수 없다")
        elif name in before:
            logger.debug("dashboard-profile-api: 생성 실패 전부터 이미 있던 이름이다")
        elif name not in added:
            if added:
                logger.debug("dashboard-profile-api: 생성 실패 뒤 다른 이름만 새로 보인다")
        elif len(added) > 1:
            logger.warning("dashboard-profile-api: 생성 실패 뒤 요청한 이름을 포함해 여러 이름이 새로 보인다. 동시 생성을 확인한다")
        else:
            _remove_created(added)


async def _disable_credential_copy(request) -> str:
    """처리기가 읽을 본문에 `mirror_credentials: false` 를 넣는다. 앞 검사가 본문을 이미 읽은 뒤에 부른다.

    Starlette 의 미들웨어 요청은 읽어 둔 `_body` 를 처리기에 넘긴다. 이 동작이 바뀌어 값이 전해지지 않으면
    `_require_no_credentials` 가 만들기를 거절한다.
    """
    body = await _json_object(request)
    request._body = json.dumps({**body, "mirror_credentials": False}).encode("utf-8")
    return body["name"]


class _ProvisionRefused(ValueError):
    """만들기를 거절한 까닭이다. 로그에 그대로 남으므로 고정 문구만 넣고 이름이나 값은 넣지 않는다."""


def _require_no_credentials(profile_dir: pathlib.Path) -> None:
    """처리기가 만든 profile 에 다른 profile 의 key 나 로그인이 있으면 예외를 낸다. 이름과 값은 적지 않는다."""
    env_path = profile_dir / ".env"
    lines = env_path.read_text(encoding="utf-8").splitlines() if env_path.exists() else []
    if any(_env_line_key(line) for line in lines if not line.lstrip().startswith("#")):
        raise _ProvisionRefused("새 profile 의 .env 에 값이 있다")
    if (profile_dir / "auth.json").exists():
        raise _ProvisionRefused("새 profile 에 로그인 파일이 있다")


def _credential_env_names() -> frozenset:
    """제공자 선언의 토큰 이름과 플러그인 선언의 칸 이름이다. 사용자마다 따로 받는 값이라 새 profile 에 함께 넣지 않는다.

    카탈로그에 더해 선언 파일도 읽는다. 운영자 값이 빠져 카탈로그에 없는 플러그인의 칸도 막는다.
    목록이나 선언에 읽지 못한 것이 하나라도 있으면 막을 이름을 모두 알 수 없으므로 만들기를 거절한다. 무엇을 읽지 못했는지는 경고로 남긴다.
    """
    providers, providers_complete = _read_declarations(DECLARATION_ROOT)
    if not providers_complete:
        raise _ProvisionRefused("제공자 선언을 읽지 못해 %s 의 이름을 확인할 수 없다" % SHARED_ENV)
    catalog = _connector_catalog()
    roots, connectors_complete = _read_connector_roots()
    names = ({field["env"] for manifest in catalog.values() for field in manifest["fields"]}
             | {value["credential"]["env"] for value in providers})
    for plugin, entry in roots.items():
        try:
            declared = _read_assistant_json(entry["root"])
            if declared is not None:
                names |= {field["env"] for field in declared.get("fields") or []}
            elif plugin not in catalog:
                # 선언 파일이 없는 플러그인의 칸은 카탈로그 검증을 통과해야만 안다. 디렉터리가 없는 항목도 여기 든다.
                raise ValueError("선언 파일이 없고 카탈로그에도 없다")
        except Exception as error:
            logger.warning("dashboard-profile-api: 플러그인 %r 의 칸 이름을 읽지 못했다: %s", plugin, _failure_kind(error))
            connectors_complete = False
    if not connectors_complete:
        raise _ProvisionRefused("플러그인 선언을 읽지 못해 %s 의 이름을 확인할 수 없다" % SHARED_ENV)
    return names


def _write_shared_env(profile_dir: pathlib.Path) -> None:
    """운영이 허용한 이름만 대시보드 profile 의 `.env` 에서 새 profile 로 옮겨 적는다. 원본에 없는 이름은 건너뛰고 경고로 남긴다.

    원본은 사람이 쓴 파일이라 Hermes 의 읽기로 읽는다. 줄 끝 주석과 따옴표가 Hermes 가 보는 값과 같게 풀린다.
    """
    names = [name.strip() for name in os.environ.get(SHARED_ENV, "").split(",") if name.strip()]
    if not names:
        return
    if any(not SHARED_ENV_NAME_RE.fullmatch(name) or name in BASE_ENV_KEYS
           or name.startswith(SHARED_ENV_REFUSED_PREFIXES) for name in names) or _credential_env_names() & set(names):
        raise _ProvisionRefused("%s 에 넣을 수 없는 이름이 있다" % SHARED_ENV)
    from hermes_cli.config import load_env

    source = load_env()
    values = {name: source.get(name) or "" for name in names}
    # `${이름}` 은 새 profile 에서 그 profile 의 값으로 풀린다. 가리키는 이름이 없어 빈 값이 된다.
    if any(part in value for value in values.values() for part in ("\r", "\n", "\0", "${")):
        raise _ProvisionRefused("%s 의 값에 줄바꿈이나 다른 이름의 참조가 있어 옮길 수 없다" % SHARED_ENV)
    missing = [name for name, value in values.items() if not value]
    if missing:
        logger.warning("dashboard-profile-api: %s 의 %s 는 대시보드 profile 에 값이 없어 건너뛰었다",
                       SHARED_ENV, ", ".join(missing))
    env_path = profile_dir / ".env"
    kept = env_path.read_text(encoding="utf-8") if env_path.exists() else ""
    if kept and not kept.endswith("\n"):
        kept += "\n"
    added = "".join(_env_line(name, value) for name, value in values.items() if value)
    _atomic_private_write(env_path, (kept + added).encode("utf-8"))
    os.chmod(env_path, 0o600)


def _apply_template(name: str, mcp_token: Optional[str] = None) -> None:
    """새 profile 에 설정 틀과 plugin 과 표식을 쓰고 API 경로 도구를 계산한다. 실패하면 예외를 낸다.

    `mcp_token` 이 있으면 틀보다 먼저 `.env` 에 쓴다. 틀이 MCP 등록을 넣는 순간부터 Hermes 가 붙을 수 있다.
    """
    import yaml
    from hermes_cli import profiles as profiles_mod
    from hermes_cli.config import save_config
    from hermes_cli.tools_config import _get_platform_tools
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override

    template = yaml.safe_load(TEMPLATE_PATH.read_text(encoding="utf-8"))
    if not isinstance(template, dict):
        raise ValueError("%s 가 mapping 이 아니다" % TEMPLATE_PATH)
    plugins = (template.get("plugins") or {}).get("enabled") or []
    if not isinstance(plugins, list):
        raise ValueError("틀의 plugins.enabled 가 목록이 아니다")

    profile_dir = profiles_mod.get_profile_dir(name)
    _write_shared_env(profile_dir)
    if mcp_token is not None:
        _write_mcp_token(profile_dir, mcp_token)
    config_path = profile_dir / "config.yaml"

    token = set_hermes_home_override(str(profile_dir))
    try:
        # 틀의 값이 Hermes 기본값과 같아도 파일에 남긴다. 운영 검사가 파일을 읽어 판정한다.
        save_config(template, strip_defaults=False)
        (profile_dir / profiles_mod.NO_BUNDLED_SKILLS_MARKER).touch()
        for plugin in plugins:
            _copy_profile_plugin(str(plugin), profile_dir)
        written = yaml.safe_load(config_path.read_text(encoding="utf-8")) or {}
        enabled = _get_platform_tools(written, "api_server")
    finally:
        reset_hermes_home_override(token)

    leaked = FORBIDDEN_TOOLSETS & set(enabled)
    if leaked:
        raise ValueError("API 경로에 %s 가 열린다" % ", ".join(sorted(leaked)))
    # 표식은 마지막에 쓴다. 표식이 있는 profile 은 모든 검사를 지난 것이다.
    _write_managed_marker(profile_dir)
    logger.info(
        "dashboard-profile-api: %s 에 설정 틀과 plugin %s 을 썼다. API 경로 도구는 %s 다",
        name, ", ".join(str(p) for p in plugins) or "없음", ", ".join(sorted(enabled)) or "없음",
    )


def _reload_profile_plugins(name: str) -> None:
    """공유 gateway 에 그 profile 의 plugin 을 다시 읽게 한다. 실패해도 만들기는 그대로 둔다.

    Hermes 는 profile plugin 을 그 profile 의 첫 hook 호출 때 읽는다.
    처리기가 만든 직후 gateway 가 profile 을 받으면서 plugin 을 한 번 찾으므로,
    그 뒤에 넣은 plugin 이 빠진 목록이 남지 않게 다시 찾게 한다.
    gateway 가 그 profile 을 아직 받지 않았다고 답하면 받을 때까지 잠깐 다시 묻는다(모듈 설명의 "다시 읽기를 다시 묻는다").
    """
    try:
        from gateway.control_socket import reload_gateway_plugins
        from hermes_cli.profiles import get_profile_dir
        from hermes_constants import get_default_hermes_root

        root = pathlib.Path(get_default_hermes_root())
        home = get_profile_dir(name)
        deadline = time.monotonic() + RELOAD_RETRY_SECONDS
        while True:
            answer = reload_gateway_plugins(root, profile_home=home)
            not_served = bool(answer) and not answer.get("reloaded") and answer.get("error") == RELOAD_NOT_SERVED
            if not not_served or time.monotonic() >= deadline:
                break
            time.sleep(RELOAD_RETRY_INTERVAL)
    except Exception as error:
        logger.error("dashboard-profile-api: %s 의 plugin 을 다시 읽게 하지 못했다: %s", name, _failure_kind(error))
        return
    if answer and answer.get("reloaded"):
        logger.info(
            "dashboard-profile-api: gateway 가 %s 의 plugin %s 을 다시 읽었다",
            name, ", ".join(answer.get("plugins") or []) or "없음",
        )
    else:
        logger.warning(
            "dashboard-profile-api: gateway 가 %s 의 plugin 을 다시 읽지 않았다: %s",
            name, (answer or {}).get("error", "응답 없음"),
        )


def _remove_created(names) -> None:
    """틀을 쓰지 못한 profile 을 지운다. 지우지 못한 것은 로그로 남긴다."""
    from hermes_cli import profiles as profiles_mod

    for name in sorted(names):
        try:
            profiles_mod.delete_profile(name, yes=True)
            logger.warning("dashboard-profile-api: 틀을 쓰지 못한 %s 를 지웠다", name)
        except Exception:
            logger.exception(
                "dashboard-profile-api: 틀을 쓰지 못한 %s 를 지우지 못했다. 사람이 지운다", name
            )


def _provision(created, kind=None, mcp_token=None) -> bool:
    """만든 profile 에 틀을 쓴다. 실패하면 만든 것을 모두 지우고 False 를 돌려준다. kind 가 "judge" 면 판정 틀을 쓴다.

    `mcp_token` 은 에이전트 profile 의 `.env` 에 틀보다 먼저 쓴다. 판정 profile 에는 앞 검사가 받지 않는다.
    """
    try:
        if len(created) != 1:
            raise ValueError("새로 생긴 profile 이 하나가 아니다: %d개" % len(created))
        from hermes_cli.profiles import get_profile_dir

        _require_no_credentials(get_profile_dir(next(iter(created))))
        if kind == "judge":
            _apply_judge_template(next(iter(created)))
        else:
            _apply_template(next(iter(created)), mcp_token)
    except Exception as error:
        reason = str(error) if isinstance(error, _ProvisionRefused) else _failure_kind(error)
        logger.error("dashboard-profile-api: 새 profile 에 설정 틀을 쓰지 못했다: %s", reason)
        _remove_created(created)
        return False
    _reload_profile_plugins(next(iter(created)))
    return True


async def _check_profile_create(request):
    """만들기 본문의 키를 제한한다. 이름 규칙과 중복은 Hermes 처리기가 판정한다."""
    body = await _json_object(request)
    if body is None:
        return _rejected("JSON 객체가 필요하다")
    if not set(body) <= PROFILE_CREATE_KEYS or not isinstance(body.get("name"), str):
        return _rejected("name, no_skills, description, kind, mcp_token 만 받는다")
    if "kind" in body and body["kind"] not in PROFILE_KINDS:
        return _rejected("kind 는 judge 만 받는다")
    if "mcp_token" in body:
        # 판정 profile 은 MCP 를 끈 틀이라 토큰을 둘 곳이 없다. 받으면 쓰이지 않는 비밀값이 남는다.
        if "kind" in body:
            return _rejected("판정 profile 은 mcp_token 을 받지 않는다")
        if not isinstance(body["mcp_token"], str) or not MCP_TOKEN_RE.fullmatch(body["mcp_token"]):
            return _rejected("mcp_token 형식이 올바르지 않다")
    if "no_skills" in body and not isinstance(body["no_skills"], bool):
        return _rejected("no_skills 는 true 나 false 다")
    if "description" in body and not isinstance(body["description"], str):
        return _rejected("description 은 문자열이다")
    return None


async def _check_skills_list(request):
    """스킬 목록은 profile 하나를 query 로 정확히 받는다. 없으면 대시보드 자기 profile 이 읽힌다."""
    params = request.query_params
    profiles = params.getlist("profile")
    if set(params.keys()) != {"profile"} or len(profiles) != 1:
        return _rejected("query 에 profile 하나만 필요하다")
    rejected = _profile_rejection(profiles[0], request)
    if rejected is not None:
        return rejected
    try:
        return _missing_profile(profiles[0])
    except Exception as error:
        logger.error("dashboard-profile-api: profile 을 확인하지 못했다: %s", _failure_kind(error))
        return _rejected("profile 을 확인하지 못했다", 500)


async def _check_skill_toggle(request):
    """스킬 켜고 끄기를 지정한 profile 의 이름 하나로 제한한다."""
    body = await _json_object(request)
    if body is None or set(body) != {"profile", "name", "enabled"}:
        return _rejected("profile, name, enabled 만 필요하다")
    rejected = _profile_rejection(body["profile"], request)
    if rejected is not None:
        return rejected
    if not isinstance(body["name"], str) or not SKILL_NAME_RE.match(body["name"]):
        return _rejected("스킬 이름이 올바르지 않다")
    if not isinstance(body["enabled"], bool):
        return _rejected("enabled 는 true 나 false 다")
    try:
        return _missing_profile(body["profile"])
    except Exception as error:
        logger.error("dashboard-profile-api: profile 을 확인하지 못했다: %s", _failure_kind(error))
        return _rejected("profile 을 확인하지 못했다", 500)


def _delete_check(name: str):
    """지우기 검사를 만든다. 관리 표식이 있는 profile 만 받는다."""

    async def check(request):
        if name == "default" or not PROFILE_NAME_RE.match(name):
            return _rejected("지울 수 없는 profile 이다", 401)
        try:
            from hermes_cli.profiles import get_profile_dir, profile_exists

            if not profile_exists(name):
                return _rejected("없는 profile 이다", 404)
            if not (get_profile_dir(name) / MANAGED_MARKER).is_file():
                return _rejected("이 토큰으로 만든 profile 이 아니다", 401)
        except Exception as error:
            logger.error("dashboard-profile-api: 지울 profile 을 확인하지 못했다: %s", _failure_kind(error))
            return _rejected("profile 을 확인하지 못했다", 500)
        return None

    return check


def _model_defaults_response(name):
    """profile 설정에서 공개 가능한 모델 기본값 세 칸만 돌려준다."""
    if not isinstance(name, str) or not PROFILE_NAME_RE.fullmatch(name):
        return _rejected("profile 이름이 올바르지 않다", 400)
    try:
        from hermes_cli.profiles import get_profile_dir, profile_exists
        from starlette.responses import JSONResponse
        import yaml

        if not profile_exists(name):
            return _rejected("없는 profile 이다", 404)
        config = yaml.safe_load((get_profile_dir(name) / "config.yaml").read_text(encoding="utf-8")) or {}
        model = config.get("model") or {}
        agent = config.get("agent") or {}
        if not isinstance(model, dict) or not isinstance(agent, dict):
            return _rejected("profile 설정을 읽지 못했다", 503)

        def public_text(value):
            return value if isinstance(value, str) and value.strip() else None

        return JSONResponse({"provider": public_text(model.get("provider")),
                             "model": public_text(model.get("default")),
                             "reasoningEffort": public_text(agent.get("reasoning_effort"))}, status_code=200)
    except Exception as error:
        logger.warning("dashboard-profile-api: 모델 기본값을 읽지 못했다: %s", _failure_kind(error))
        return _rejected("profile 설정을 읽지 못했다", 503)
