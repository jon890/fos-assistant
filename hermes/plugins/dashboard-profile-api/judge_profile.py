"""판정 전용 profile 의 설정 틀과 준비 확인이다(답 중 글 판단 설계 「판정 profile」).

만들기 본문의 kind 가 "judge" 면 profiles 의 만들기 처리가 이 틀을 쓴다. 자세한 순서는 profiles 의 머리말이 갖는다.
"""

from __future__ import annotations

from .common import (
    PLUGIN_DIR,
    PROFILE_NAME_RE,
    _failure_kind,
    _rejected,
    _write_managed_marker,
    logger,
)


# 판정 전용 profile 의 틀이다. 만들기 본문의 kind 가 "judge" 면 이 틀을 쓴다(답 중 글 판단 설계 「판정 profile」).
JUDGE_TEMPLATE_PATH = PLUGIN_DIR / "judge-config.yaml.template"
# 판정 profile 이 끈 채 두어야 하는 toolset 이다. 하나라도 켜지면 준비되지 않은 것으로 본다.
JUDGE_DISABLED_TOOLSETS = frozenset({"memory", "session_search", "skills", "context_engine"})


def judge_config_ready(config) -> bool:
    """판정 profile 의 설정 값이 기억, 스킬, MCP, 대체 provider 를 끄는지다. 비밀값을 읽지 않고 설정만 본다."""
    memory = config.get("memory") or {}
    disabled = set((config.get("agent") or {}).get("disabled_toolsets") or [])
    return ((config.get("platform_toolsets") or {}).get("api_server") == ["no_mcp"]
            and memory.get("provider") == "none"
            and memory.get("memory_enabled") is False
            and memory.get("user_profile_enabled") is False
            and config.get("fallback_providers") == []
            and config.get("mcp_servers") == {}
            and JUDGE_DISABLED_TOOLSETS <= disabled)


def judge_ready(config, toolsets) -> bool:
    """판정 profile 이 도구, 기억, 스킬, MCP, 대체 provider 없이 도는지다. 계산한 API 도구가 비어야 한다."""
    return not toolsets and judge_config_ready(config)


def _api_tools_in_scope(profile_dir, config):
    """profile_dir 의 홈과 secret scope 안에서 API 도구를 계산한다.

    계산 함수는 그 profile 의 비밀값(XAI_API_KEY 등)을 읽는다. 공유 gateway 는 multiplex 로 돌아 scope 밖에서 읽으면
    UnscopedSecretError 가 난다. 홈을 먼저 이 디렉터리로 잡고 이름 없이 scope 를 연다. 이름을 넘기면 Hermes 가
    `current` 같은 이름을 대시보드 자신의 별칭으로 풀어, 설정을 읽은 profile 과 비밀값을 읽는 profile 이 달라진다.
    """
    from hermes_cli.tools_config import _get_platform_tools
    from hermes_cli.web_server_profiles import _config_profile_scope
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override

    token = set_hermes_home_override(str(profile_dir))
    try:
        with _config_profile_scope(None):
            return _get_platform_tools(config, "api_server")
    finally:
        reset_hermes_home_override(token)


def _apply_judge_template(name: str) -> None:
    """새 profile 에 판정 틀과 표식을 쓰고, 계산한 API 도구가 비고 틀 값을 지키는지 본다. 실패하면 예외를 낸다.

    plugin 을 복사하지 않는다. 판단은 도구와 hook 없이 글만 받는다.
    """
    import yaml
    from hermes_cli import profiles as profiles_mod
    from hermes_cli.config import save_config
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override

    template = yaml.safe_load(JUDGE_TEMPLATE_PATH.read_text(encoding="utf-8"))
    if not isinstance(template, dict):
        raise ValueError("%s 가 mapping 이 아니다" % JUDGE_TEMPLATE_PATH)
    profile_dir = profiles_mod.get_profile_dir(name)
    config_path = profile_dir / "config.yaml"
    current = {}
    if config_path.is_file():
        current = yaml.safe_load(config_path.read_text(encoding="utf-8")) or {}
    config = {key: value for key, value in template.items() if key != "model"}
    if current.get("model"):
        config = {"model": current["model"], **config}

    token = set_hermes_home_override(str(profile_dir))
    try:
        save_config(config, strip_defaults=False)
        (profile_dir / profiles_mod.NO_BUNDLED_SKILLS_MARKER).touch()
        written = yaml.safe_load(config_path.read_text(encoding="utf-8")) or {}
    finally:
        reset_hermes_home_override(token)
    enabled = _api_tools_in_scope(profile_dir, written)
    if not judge_ready(written, enabled):
        raise ValueError("판정 profile 에 도구나 기억이 열린다: %s" % ", ".join(sorted(enabled)) or "설정")
    _write_managed_marker(profile_dir)
    logger.info("dashboard-profile-api: %s 에 판정 틀을 썼다. API 경로 도구는 없다", name)


def _judge_readiness_response(name):
    """판정 profile 이 도구 없이 도는지만 답한다. 설정과 파일 내용은 돌려주지 않는다."""
    if not isinstance(name, str) or not PROFILE_NAME_RE.fullmatch(name):
        return _rejected("profile 이름이 올바르지 않다", 400)
    try:
        from hermes_cli.profiles import get_profile_dir, profile_exists
        from starlette.responses import JSONResponse
        import yaml

        if not profile_exists(name):
            return _rejected("없는 profile 이다", 404)
        profile_dir = get_profile_dir(name)
        config = yaml.safe_load((profile_dir / "config.yaml").read_text(encoding="utf-8")) or {}
        # 설정만으로 판정 profile 이 아니면 비밀값 범위를 열지 않고 답한다. 에이전트 profile 의 비밀값을 읽지 않으려는 것이다.
        ready = judge_config_ready(config) and judge_ready(config, _api_tools_in_scope(profile_dir, config))
        return JSONResponse({"version": 1, "ready": ready}, status_code=200)
    except Exception as error:
        logger.warning("dashboard-profile-api: 판정 profile 설정을 읽지 못했다: %s", _failure_kind(error))
        return _rejected("profile 설정을 읽지 못했다", 503)
