from __future__ import annotations

import json
import os
import pathlib
import re
from typing import Optional
from .common import (
    CONTROL_PLANE_MCP,
    SKILL_ROOT_ENV,
    _failure_kind,
    _atomic_private_write,
    _json_object,
    _missing_profile,
    _profile_rejection,
    _rejected,
    _skill_root,
    logger,
)

from .connector_manifest import (
    BIND_MODE,
    CONNECTOR_STATE,
    _entry_mode,
)

from .connector_output import (
    _sandbox_prepare_connector_output,
)

from .sandbox import (
    SANDBOX_OWNER_RE,
    SANDBOX_TOOLSETS,
    _sandbox_policy,
    _sandbox_profile_settings,
    _sandbox_terminal,
    _sandbox_unavailable,
    _sandbox_validate_attachment_snapshot,
    _sandbox_verify_attachment_directories,
    _sandbox_workspace,
)
from .sandbox_approvals import _with_sandbox_approvals
from .image_service import IMAGE_TOOLSET, _with_image_service
from .product_page_toolset import PRODUCT_PAGE_TOOLSET, _with_product_page, _with_product_page_known


# 올린 스킬의 버전 디렉터리 이름이다. `.` 과 `..` 은 첫 글자 규칙에서 걸린다.
SKILL_VERSION_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
# 버전 디렉터리 아래에서 심볼릭 링크를 찾을 때 볼 항목 수의 상한이다.
# Control Plane 은 스킬마다 파일 20개까지만 받으므로 이 수에 닿으면 정상적인 디렉터리가 아니다.
SKILL_TREE_LIMIT = 5000


def _unlock_api_toolsets(config: dict, allowed: list, platforms: set, calculate, coerce) -> dict:
    """요청한 API 도구를 `agent.disabled_toolsets` 에서 뺀 설정이다.

    Hermes 는 허용 목록을 계산한 뒤 `disabled_toolsets` 를 마지막에 빼므로, 거기 남은 이름은 목록에 있어도 열리지 않는다.
    `disabled_toolsets` 는 모든 platform 에 걸린다. 빼면 다른 platform 에 그 도구가 열리므로, 계산 결과가 바뀌는
    platform 은 지금 계산 결과를 명시 목록으로 먼저 고정한다. 목록이 없어 기본 toolset 을 쓰는 platform 과,
    `[hermes-discord]` 처럼 묶음 이름만 적어 그 묶음이 푼 도구가 바뀌는 platform 이 여기 든다.
    푸는 이름을 운영자가 목록에 직접 적은 platform 은 고정하지 않는다. 그 이름을 지우게 되므로
    부르는 쪽의 다른 platform 검사가 거절하고 운영자가 그 목록을 먼저 고친다.

    `coerce` 는 Hermes 가 저장된 목록 값을 읽는 함수(`_coerce_platform_toolsets_value`)다. 문자열로 저장된 옛 목록도 목록으로 푼다.
    """
    agent = config.get("agent") or {}
    disabled = agent.get("disabled_toolsets")
    if not isinstance(disabled, list) or not set(allowed) & set(disabled):
        return config
    lifted = set(allowed) & set(disabled)
    unlocked = {**config, "agent": {**agent, "disabled_toolsets": [name for name in disabled if name not in allowed]}}
    lists = dict(config.get("platform_toolsets") or {})
    for name in sorted(platforms):
        before = calculate(config, name)
        if calculate(unlocked, name) == before:
            continue
        listed = coerce(lists.get(name), name)
        if isinstance(listed, list) and lifted & {str(entry) for entry in listed}:
            continue
        lists[name] = sorted(before)
    unlocked["platform_toolsets"] = lists
    return unlocked


def _write_checked_config(path: pathlib.Path, original: bytes, config: dict,
                          attachment_guard: Optional[tuple] = None) -> bytes:
    """검사를 마친 설정을 처리기보다 먼저 쓴다. 읽은 뒤 파일이 바뀌었으면 쓰지 않는다."""
    import yaml
    if path.is_symlink() or path.read_bytes() != original:
        raise FileExistsError("검사 뒤 profile 설정이 밖에서 바뀌었다")
    value = yaml.safe_dump(config, sort_keys=False, allow_unicode=True).encode()
    if attachment_guard is not None:
        _sandbox_validate_attachment_snapshot(*attachment_guard)
    _atomic_private_write(path, value)
    return value


def _restore_config(path: pathlib.Path, original: bytes, written: bytes) -> None:
    # 이 요청이 쓴 값일 때만 복원한다. 바깥의 새 수정은 덮어쓰지 않는다.
    if path.exists() and path.read_bytes() == written:
        _atomic_private_write(path, original)


# profile 설정 때문에 이 목록을 쓸 수 없을 때 400 응답의 `code` 칸에 넣는 값이다.
CONFIG_CONFLICT_CODE = "profile_config_conflict"


def _config_conflict(detail: str):
    """요청은 바르지만 그 profile 의 설정 때문에 쓸 수 없어 거절한다.

    같은 요청을 다시 보내도 운영자가 profile 설정을 고치기 전에는 같은 거절이 난다. Control Plane 은 이 `code` 를 보고
    기다리던 기본 도구를 다시 시도하지 않는다. 상태 코드는 이 칸을 모르는 옛 Control Plane 과 같게 400 으로 둔다.
    """
    from starlette.responses import JSONResponse

    return JSONResponse({"detail": detail, "code": CONFIG_CONFLICT_CODE}, status_code=400)


def _toolset_rejection(allowed) -> Optional[object]:
    """요청한 API 도구 목록의 모양만 본다. 계산은 `_check_config_update` 가 한다."""
    if not isinstance(allowed, list) or any(not isinstance(name, str) for name in allowed):
        return _rejected("도구 이름은 문자열 목록이어야 한다")
    if "memory" in allowed or CONTROL_PLANE_MCP not in allowed:
        return _rejected("memory 는 끄고 Control Plane MCP 는 허용해야 한다")
    return None


def _skill_dir_rejection(profile: str, entry, root: pathlib.Path) -> Optional[object]:
    """게시할 버전 디렉터리 경로 하나를 본다. `<root>/<profile>/<version>` 이어야 한다."""
    if not isinstance(entry, str) or not entry:
        return _rejected("스킬 경로는 문자열이다")
    if any(ch in entry for ch in "~$\\\0") or not entry.startswith("/"):
        return _rejected("스킬 경로는 치환 없는 절대 경로다")
    parts = entry.split("/")[1:]
    if any(part in ("", ".", "..") for part in parts):
        return _rejected("스킬 경로에 빈 조각이나 . 이나 .. 이 있다")
    root_parts = str(root).rstrip("/").split("/")[1:]
    if (len(parts) != len(root_parts) + 2 or parts[:len(root_parts)] != root_parts
            or parts[len(root_parts)] != profile
            or not SKILL_VERSION_RE.match(parts[len(root_parts) + 1])):
        return _rejected("스킬 경로는 %s/<profile>/<version> 이어야 한다" % root)

    path = pathlib.Path(entry)
    # Hermes 는 없는 디렉터리를 오류 없이 건너뛴다. 잘못 게시하면 올린 스킬이 말없이 사라진다.
    if not path.is_dir():
        return _rejected("스킬 디렉터리가 없다")
    # 링크를 따라간 경로가 원래 문자열과 같아야 한다. 루트나 profile 디렉터리가 링크여도 걸린다.
    if str(path.resolve()) != entry:
        return _rejected("스킬 경로에 심볼릭 링크가 있다")
    # skill_view 는 파일을 그대로 읽는다. 링크가 다른 profile 의 .env 를 가리키면 그 토큰이 모델에게 간다.
    seen = 0
    for current, dirs, files in os.walk(path):
        for child in dirs + files:
            seen += 1
            if seen > SKILL_TREE_LIMIT:
                return _rejected("스킬 디렉터리의 항목이 너무 많다")
            if os.path.islink(os.path.join(current, child)):
                return _rejected("스킬 디렉터리 안에 심볼릭 링크가 있다")
    return None


def _operator_skill_dirs(saved: dict, profile: str, root: pathlib.Path) -> list:
    """저장된 external_dirs 가운데 Control Plane 이 게시한 것이 아닌 항목이다."""
    raw = (saved.get("skills") or {}).get("external_dirs") or []
    if isinstance(raw, str):
        raw = [raw]
    prefix = "%s/%s/" % (str(root).rstrip("/"), profile)
    return [entry for entry in raw if not (isinstance(entry, str) and entry.startswith(prefix))]


def _bound_connectors(profile_dir: pathlib.Path) -> dict:
    """소유 기록에서 플러그인마다 바인딩으로 설치한 서버 이름을 읽는다.

    기록은 JSON 모양만 본다. `_connector_state` 는 manifest 의 실행 정의가 바뀌면 예외를 내어,
    운영자가 플러그인을 바꾸면 그 플러그인이 붙은 모든 에이전트의 도구 저장이 실패하기 때문이다.
    """
    path = profile_dir / CONNECTOR_STATE
    if not path.is_file():
        return {}
    state = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(state, dict):
        raise ValueError("connector 소유 기록이 올바르지 않다")
    return {plugin: entry["mcp_server"] for plugin, entry in state.items()
            if _entry_mode(entry) == BIND_MODE and isinstance(entry.get("mcp_server"), str)}


async def _check_config_update(request):
    """공유 토큰의 설정 쓰기를 profile 별 API 도구 목록과 올린 스킬 경로로 제한한다.

    처리기는 API 도구 목록을 통째로 바꾼다. 그래서 바인딩 설치가 더한 플러그인 서버 이름은
    Control Plane 이 목록에 함께 보낸다는 계약이다. 그 이름이 하나라도 빠진 요청은 409 로 거절한다(ADR-20261204 / connector-binding).
    조용히 지워지면 붙은 플러그인의 도구가 말없이 사라진다.
    """
    body = await _json_object(request)
    if body is None or set(body) - {"sandbox_owner", "require_sandbox", "ensure_image_service"} != {"profile", "config"}:
        return _rejected("profile 과 config 와 sandbox_owner, require_sandbox, ensure_image_service 만 받는다")
    # Hermes 처리기는 config 와 profile 만 읽으므로 나머지 칸은 이 검사만 쓴다.
    owner = body.get("sandbox_owner")
    if "sandbox_owner" in body and not (isinstance(owner, str) and SANDBOX_OWNER_RE.match(owner)):
        return _rejected("sandbox_owner 형식이 올바르지 않다")
    # 도구 저장의 판정은 바꾸지 않는다. 정책에 없는 profile 의 실행 공간 도구 저장은 이 값과 상관없이 거절한다
    # (ADR-20261120 / no-local-shell). 옛 Control Plane 호환으로 받고, 스크립트 스킬 게시의 skill_root 검사에만 쓴다.
    require_sandbox = body.get("require_sandbox", False)
    if not isinstance(require_sandbox, bool):
        return _rejected("require_sandbox 는 참 거짓 값이다")
    # 참이면 같은 쓰기에서 profile 설정에 이미지 서비스를 넣는다. Control Plane 이 「그림 만들기」 를 켜는 저장에 보낸다.
    ensure_image_service = body.get("ensure_image_service", False)
    if not isinstance(ensure_image_service, bool):
        return _rejected("ensure_image_service 는 참 거짓 값이다")
    profile = body["profile"]
    rejected = _profile_rejection(profile, request)
    if rejected is not None:
        return rejected

    config = body["config"]
    if (not isinstance(config, dict) or not config
            or not set(config) <= {"platform_toolsets", "skills"}):
        return _rejected("도구 목록과 스킬 경로 설정만 쓸 수 있다")
    platform = config.get("platform_toolsets")
    if platform is not None:
        if not isinstance(platform, dict) or set(platform) != {"api_server"}:
            return _rejected("api_server 목록만 쓸 수 있다")
        rejected = _toolset_rejection(platform["api_server"])
        if rejected is not None:
            return rejected
        # 상품 페이지 toolset 을 web 에 맞춘 목록으로 검사하고 저장한다. 처리기가 본문 목록을 쓴 뒤 경로가 이 목록으로 바꾼다.
        sent = platform["api_server"]
        platform = {"api_server": _with_product_page(sent)}
    if ensure_image_service and (platform is None or IMAGE_TOOLSET not in platform["api_server"]):
        return _rejected("ensure_image_service 는 image_gen 을 켜는 도구 저장에만 쓴다")
    sandbox = None
    if platform is not None and SANDBOX_TOOLSETS & set(platform["api_server"]):
        sandbox = _sandbox_policy()
        if sandbox is None:
            return _sandbox_unavailable()
        if _sandbox_profile_settings(sandbox, profile) is None:
            # local 로 켜면 셸이 Hermes 프로세스의 사용자로 돌아 다른 profile 의 .env 와 플러그인 값 파일에 닿는다.
            return _sandbox_unavailable("unlisted")
        if owner is None:
            return _rejected("격리할 셸 도구에는 sandbox_owner 가 필요하다")
    skills = config.get("skills")
    skill_dirs = None
    if skills is not None:
        # create_dir 같은 다른 skills.* 키는 받지 않는다. 모델이 스킬을 쓰는 자리를 바꾼다.
        if not isinstance(skills, dict) or set(skills) != {"external_dirs"}:
            return _rejected("skills 는 external_dirs 만 쓸 수 있다")
        skill_dirs = skills["external_dirs"]
        if not isinstance(skill_dirs, list) or len(skill_dirs) > 1:
            return _rejected("external_dirs 는 경로 0개나 1개의 목록이다")
        root = _skill_root()
        if root is None:
            logger.error("dashboard-profile-api: %s 가 없거나 절대 경로가 아니다", SKILL_ROOT_ENV)
            return _rejected("스킬 루트가 설정되지 않았다", 500)
        # 경로 검사는 profile 설정을 읽지 않는다. 운영 검사가 없는 profile 이름으로 이 분기를 본다.
        for entry in skill_dirs:
            rejected = _skill_dir_rejection(profile, entry, root)
            if rejected is not None:
                return rejected
    # 실행 공간이 있어야 하는 스킬 게시다. 셸 도구가 켜져 있고, 정책에 등록된 profile 이고,
    # 스킬 디렉터리를 붙일 `skill_root` 가 있어야 스크립트가 실행 공간 안에서 돈다(ADR-20261009 skill-package).
    if require_sandbox and skills is not None and (
            sandbox is None or sandbox.get("skill_root") is None):
        return _sandbox_unavailable()

    try:
        import yaml
        from hermes_cli.profiles import get_profile_dir
        from hermes_cli.tools_config import (
            PLATFORMS, _coerce_platform_toolsets_value, _get_platform_tools, _get_plugin_toolset_keys)
        from hermes_cli.web_server_profiles import _config_profile_scope
        # Hermes 가 옮긴 모듈이다. 옛 이름의 연결은 v0.27.0 에서 없어진다. 새 이름이 없는 버전에서만 옛 이름을 쓴다.
        try:
            from tools.toolsets import TOOLSETS
        except ModuleNotFoundError as error:
            if error.name not in ("tools", "tools.toolsets"):
                raise
            from toolsets import TOOLSETS

        missing = _missing_profile(profile)
        if missing is not None:
            return missing
        config_path = get_profile_dir(profile) / "config.yaml"
        original = config_path.read_bytes()
        saved = yaml.safe_load(original) or {}
        if not isinstance(saved, dict):
            raise ValueError("profile 설정이 객체가 아니다")
        mcp_names = set((saved.get("mcp_servers") or {}).keys())
        builtins = set(TOOLSETS)

        updated = dict(saved)
        if platform is not None:
            allowed = platform["api_server"]
            # profile 에만 설치한 plugin 의 toolset 도 그 profile 범위에서 읽는다.
            with _config_profile_scope(profile):
                # 상품 페이지 toolset 은 fos-ctx 가 없는 profile 에서도 받는다. Hermes 는 목록의 모르는 이름을 무시한다.
                known = builtins | _get_plugin_toolset_keys() | mcp_names | {CONTROL_PLANE_MCP, PRODUCT_PAGE_TOOLSET}
            if set(allowed) - known:
                return _rejected("모르는 도구 이름이 있다")
            bound = _bound_connectors(get_profile_dir(profile))
            if set(bound.values()) - set(allowed):
                return _rejected("연결된 플러그인의 도구 이름이 빠졌다", 409)
            if CONTROL_PLANE_MCP not in mcp_names and not (set(allowed) & builtins):
                return _rejected("내장 도구가 하나 이상 필요하다")
            updated["platform_toolsets"] = {**(saved.get("platform_toolsets") or {}), **platform}
            # 알려진 이름으로 적어 두어야 목록에 없을 때 꺼진다. 없으면 Hermes 가 plugin toolset 을 기본으로 켠다.
            updated = _with_product_page_known(updated)
        if sandbox is not None:
            # 칸 일부만 고치면 운영자가 남긴 local 설정이나 값 전달 칸이 섞인다. 통째로 바꾼다.
            try:
                os.makedirs(_sandbox_workspace(sandbox, owner), exist_ok=True)
                _sandbox_prepare_connector_output(sandbox, profile, owner)
                prepared = _sandbox_verify_attachment_directories(sandbox, owner)
                updated["terminal"] = _sandbox_terminal(sandbox, profile, owner, prepared, bound=bound)
                updated = _with_sandbox_approvals(saved, updated)
                request.state.fos_checked_attachments = (sandbox, owner, prepared)
            except OSError:
                return _sandbox_unavailable()
        if skill_dirs is not None:
            # PUT /api/config 는 목록을 통째로 바꾼다. 운영자가 넣은 경로가 있으면 지우지 않고 멈춘다.
            if _operator_skill_dirs(saved, profile, root):
                return _rejected("Control Plane 이 게시하지 않은 스킬 경로가 이미 있다", 409)
            updated["skills"] = {**(saved.get("skills") or {}), "external_dirs": list(skill_dirs)}
        if ensure_image_service:
            # toolset 만 켜면 Hermes 가 `image_generate` 를 모델에 보이지 않는다. 이미 있는 서비스는 덮어쓰지 않는다.
            updated = _with_image_service(saved, updated)

        existing_platforms = saved.get("platform_toolsets") or {}
        platforms = (set(PLATFORMS) | set(existing_platforms) |
                     set(saved.get("platforms") or {})) - {"api_server"}
        # 계산 함수가 기본 toolset 을 고를 때 그 profile 의 비밀값을 읽는다(XAI_API_KEY 등).
        # 공유 gateway 는 multiplex 로 돌아 profile scope 밖에서 읽으면 UnscopedSecretError 가 난다.
        # 대시보드의 설정 처리기와 같은 scope 를 쓴다.
        with _config_profile_scope(profile):
            if platform is not None:
                updated = _unlock_api_toolsets(updated, platform["api_server"], platforms, _get_platform_tools,
                                               _coerce_platform_toolsets_value)
            effective = set(_get_platform_tools(updated, "api_server"))
            other_changed = any(_get_platform_tools(saved, name) != _get_platform_tools(updated, name)
                                for name in platforms)
        if platform is not None and ("memory" in effective or effective - set(platform["api_server"])):
            return _config_conflict("요청 목록에 없는 API 도구가 열린다")
        if other_changed:
            return _config_conflict("다른 platform 의 도구 목록이 바뀐다")
        if skill_dirs and "skills" not in effective:
            return _rejected("skills 도구가 꺼진 채로 스킬을 게시할 수 없다")
        # 처리기의 병합은 본문의 키만 쓴다. 본문에 없는 disabled_toolsets, 고정 목록, terminal, approvals, image_gen,
        # known_plugin_toolsets 는 plugin 이 먼저 쓴다.
        # terminal 이 그대로여도 approvals 만 바뀌면 쓴다. 이미 docker 인 profile 을 다시 저장해 승인 값을 넣는다.
        if (updated.get("agent") != saved.get("agent") or updated.get("terminal") != saved.get("terminal")
                or updated.get("approvals") != saved.get("approvals")
                or updated.get("image_gen") != saved.get("image_gen")
                or updated.get("known_plugin_toolsets") != saved.get("known_plugin_toolsets")):
            request.state.fos_checked_config = (config_path, original, updated)
        if platform is not None and platform["api_server"] != sent:
            request.state.fos_api_toolsets = (config_path, sent, platform["api_server"])
    except Exception as error:
        logger.error("dashboard-profile-api: profile 설정을 검증하지 못했다: %s", _failure_kind(error))
        return _rejected("profile 설정을 검증하지 못했다", 500)
    return None
