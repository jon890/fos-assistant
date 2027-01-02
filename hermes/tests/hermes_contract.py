# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""plugin이 기대는 Hermes 내부 지점을 한곳에 선언한다.

이 plugin 은 공개 확장점만으로는 열 수 없는 자리를 쓴다(ADR-088).
Hermes 를 올리면 이 지점이 조용히 바뀔 수 있다. v0.21.5 로 올릴 때 `PUT /api/config` 가 500 으로 깨진 것이 그 예다.

`test_hermes_contract.py` 가 두 가지를 본다.

- plugin 이 import 하는 Hermes 이름이 모두 여기 있는지. Hermes 없이 늘 돈다
- 지정한 Hermes 소스에서 여기 적은 지점이 그대로인지. `HERMES_SOURCE` 를 줄 때만 돈다

Hermes 를 올리기 전에 `node scripts/checks/hermes/check-hermes-contract.ts <tag>` 로 새 버전의 소스를 확인한다.
plugin 이 새 지점에 기대게 되면 같은 커밋에서 여기에 더한다.
"""

from dataclasses import dataclass


# 연동 기준 Hermes 버전이다. 상류 저장소의 tag 이름이다. CI 가 이 버전의 소스로 계약을 확인한다.
HERMES_VERSION = "v1.1.2"
# 그 tag 가 가리키는 commit 이다. 상류가 tag 를 옮기면 확인이 실패한다.
HERMES_COMMIT = "d8778557d325ba4ad5c7da02ec9717c7e7b72e66"
HERMES_REPOSITORY = "https://github.com/NousResearch/hermes-agent"
# Claude 구독 실측이 받는 상류 provider 플러그인 저장소와 그 commit 이다. 배포 묶음의 `provider_plugin_commit` 도 이 값을 낸다.
PROVIDER_PLUGIN_REPOSITORY = "https://github.com/NousResearch/hermes-official-plugins"
PROVIDER_PLUGIN_COMMIT = "f8af18119e300bcc4bc6afaa49058ece21fc52d2"

# plugin 이 import 하는 최상위 이름 중 Hermes 의 것이다. 이 이름으로 시작하는 import 는 모두 아래 표에 있어야 한다.
HERMES_PACKAGES = frozenset({"hermes_cli", "hermes_constants", "hermes_state", "gateway", "toolsets", "tools", "plugins",
                             "agent"})
# plugin 이 import 해도 되는 제3자 패키지다. 표준 라이브러리와 이것과 Hermes 밖의 import 가 생기면 시험이 실패한다.
# Hermes 의 다른 최상위 패키지를 쓰기 시작하면 HERMES_PACKAGES 에 더하고 지점을 선언한다.
# GIF/WebP helper는 Hermes core가 이미 고정한 Pillow를 쓴다. 새 의존성을 추가하지 않는다.
NATIVE_IMAGE_PILLOW_VERSION = "13.0.0"
# profile별 적재와 reload가 공유 FIFO의 module 이름을 지우지 않는다는 경계다.
NATIVE_IMAGE_PLUGIN_LOADER = ("hermes_cli/plugins_loader.py", "_directory_module_name", "_evict_modules")

# Hermes 가 고정한 `mcp` SDK 다. 원고 전달의 본문 없는 진단은 이 버전으로 표식을 흘려 확인한다(connector_diagnostics.py).
MCP_SDK_VERSION = "2.3.0"
# 테스트용 SDK 를 설치하는 파일이다. 위 버전과 다르면 test_connector_diagnostics.py 가 실패한다.
MCP_SDK_INSTALLERS = (".github/workflows/ci-backend.yml", ".github/workflows/ci-hermes.yml", ".github/workflows/version-plugin.yml", "scripts/dev/check-local/check-local-actions.ts")
# `httpx2` 는 `mcp` SDK 2 가 함께 설치하는 HTTP 클라이언트다. 원격 MCP 플러그인과 구독 로그인의 클라이언트를 redirect 없이 직접 만든다.
THIRD_PARTY_PACKAGES = frozenset({"yaml", "mcp", "httpx2", "starlette", "PIL"})


@dataclass(frozen=True)
class Call:
    """plugin 이 그 함수를 부르는 모양이다. Hermes 의 시그니처가 이 호출을 받아야 한다."""

    positional: int = 0
    keywords: tuple = ()
    is_async: bool = False
    # plugin 이 돌려받은 값의 모양에 기대면 반환 annotation 을 적는다. 바뀌면 plugin 의 쓰는 곳을 다시 본다.
    returns: str | None = None
    # plugin 이 이 함수를 바꿔 끼우면 Hermes 정의의 인자가 정확히 이 모양이어야 한다.
    exact: bool = False


@dataclass(frozen=True)
class Value:
    """부르지 않고 값이나 타입으로만 쓰는 이름이다. 있기만 하면 된다."""


@dataclass(frozen=True)
class Base:
    """plugin 이 상속하는 class 다.

    `methods` 는 plugin 이 구현한 메서드와 그 키워드 인자다.
    Hermes 가 추상 메서드를 더하면 plugin 의 class 를 만들 수 없게 된다.
    `attributes` 는 plugin 이 class 속성으로 덮어쓰는 이름이다.
    """

    methods: dict
    attributes: tuple = ()


# provider 가 구현하는 메서드다. Hermes 가 키워드 인자로 부른다.
PROVIDER_METHODS = {
    "verify_token": ("token",),
    "start_login": ("redirect_uri",),
    "complete_login": ("code", "state", "code_verifier", "redirect_uri"),
    "verify_session": ("access_token",),
    "refresh_session": ("refresh_token",),
    "revoke_session": ("refresh_token",),
}

# (모듈, 이름) 마다 plugin 이 쓰는 모양이다. 이름에 `.` 이 있으면 class 안의 메서드다.
SYMBOLS = {
    # 인증. provider 를 등록하고 `token_auth_middleware` 를 바꿔 끼운다.
    ("hermes_cli.dashboard_auth", "DashboardAuthProvider"): Base(
        methods=PROVIDER_METHODS, attributes=("name", "display_name", "supports_token", "supports_session")),
    ("hermes_cli.dashboard_auth", "TokenPrincipal"): Call(keywords=("principal", "provider", "scopes")),
    ("hermes_cli.dashboard_auth", "LoginStart"): Value(),
    ("hermes_cli.dashboard_auth", "Session"): Value(),
    ("hermes_cli.dashboard_auth.token_auth", "token_auth_middleware"): Call(positional=2, is_async=True, exact=True),
    ("hermes_cli.dashboard_auth.token_auth", "authenticate_token"): Call(
        positional=1, returns="tuple[Optional[TokenPrincipal], Optional[str]]"),
    # 응답을 본 뒤 되돌리거나 바꾸는 요청은 보내기를 모으는 함수로 바꾼 `call_next` 를 만들어 안쪽 앱을 부른다(inline_response.py).
    ("hermes_cli.inline_http_middleware", "_InlineNext"): Call(positional=4),
    ("hermes_cli.plugins", "PluginContext.register_dashboard_auth_provider"): Call(positional=1),
    ("plugins.dashboard_auth.drain", "assess_secret_strength"): Call(positional=1),
    # profile
    ("hermes_cli.profiles", "list_profile_names"): Call(),
    ("hermes_cli.profiles", "get_profile_dir"): Call(positional=1),
    ("hermes_cli.profiles", "profile_exists"): Call(positional=1),
    ("hermes_cli.profiles", "delete_profile"): Call(positional=1, keywords=("yes",)),
    ("hermes_cli.profiles", "NO_BUNDLED_SKILLS_MARKER"): Value(),
    ("hermes_cli.config", "save_config"): Call(positional=1, keywords=("strip_defaults",)),
    ("hermes_cli.config", "load_env"): Call(),
    ("hermes_constants", "get_default_hermes_root"): Call(),
    ("hermes_constants", "set_hermes_home_override"): Call(positional=1),
    ("hermes_constants", "reset_hermes_home_override"): Call(positional=1),
    ("gateway.control_socket", "reload_gateway_plugins"): Call(
        positional=1, keywords=("profile_home",), returns="Optional[dict[str, Any]]"),
    # 재시작 감지가 공유 gateway 의 pid 를 정리 없이 읽는다(ADR-20261204 / connector-apply).
    ("gateway.status", "get_running_pid"): Call(
        positional=1, keywords=("cleanup_stale",), returns="Optional[int]"),
    # 도구와 실행 공간 설정
    ("hermes_cli.tools_config", "_get_platform_tools"): Call(positional=2, returns="set[str]"),
    ("hermes_cli.tools_config", "_get_plugin_toolset_keys"): Call(),
    # 기동 이관이 문자열로 저장된 옛 허용 목록도 Hermes 와 같게 푼다.
    ("hermes_cli.tools_config", "_coerce_platform_toolsets_value"): Call(positional=2),
    ("hermes_cli.tools_config", "PLATFORMS"): Value(),
    ("hermes_cli.web_server_profiles", "_config_profile_scope"): Call(positional=1),
    ("tools.toolsets", "TOOLSETS"): Value(),
    # 개인 구독 토큰을 쓰기 전에 쓸 설정으로 사진 두 판정을 부른다(Claude 구독 설계 「보조 호출과 하위 에이전트」 의 사진 입력).
    # 둘 가운데 하나라도 원본 전달이 아니면 Hermes 가 사진을 보조 vision 호출로 다른 provider 에 보낸다.
    ("agent.image_routing", "decide_image_input_mode"): Call(positional=3, returns="str"),
    ("agent.image_routing", "_lookup_supports_vision"): Call(positional=3, returns="Optional[bool]"),
    # Grok 구독의 로그인과 갱신, 확인 요청이다(docs/features/admin/ai-subscription-providers/design.md 「로그인의 흐름」).
    # 주소 검사는 회사의 https 주소가 아니면 `AuthError` 를 던진다.
    ("hermes_cli.auth_constants", "AuthError"): Value(),
    ("hermes_cli.auth_constants", "XAI_OAUTH_DISCOVERY_URL"): Value(),
    ("hermes_cli.auth_constants", "XAI_OAUTH_CLIENT_ID"): Value(),
    ("hermes_cli.auth_constants", "XAI_OAUTH_DEVICE_CODE_URL"): Value(),
    ("hermes_cli.auth_constants", "XAI_OAUTH_SCOPE"): Value(),
    ("hermes_cli.auth_constants", "DEVICE_CODE_GRANT_TYPE"): Value(),
    ("hermes_cli.auth_constants", "DEFAULT_XAI_OAUTH_BASE_URL"): Value(),
    ("hermes_cli.auth_xai", "_xai_validate_oauth_endpoint"): Call(positional=1, keywords=("field",), returns="str"),
    ("hermes_cli.auth_xai", "_xai_jwt_exp"): Call(positional=1, returns="Optional[float]"),
    ("hermes_cli.auth_xai", "xai_grok_proxy_headers_for"): Call(positional=1, returns="dict[str, str]"),
    # Grok 의 모델 목록과 강도, 사진 지원이다(같은 설계 「사진 지원」). 로그인 없이 읽는다.
    ("hermes_cli.models_catalog_static", "_xai_curated_models"): Call(returns="list[str]"),
    ("agent.models_dev", "fetch_models_dev"): Call(returns="dict[str, Any]"),
    ("agent.models_dev", "get_model_capabilities"): Call(positional=2, returns="Optional[ModelCapabilities]"),
    ("agent.model_metadata", "is_grok_46_family"): Call(positional=1),
    ("agent.model_metadata", "grok_supports_reasoning_effort"): Call(positional=1),
    ("agent.reasoning_effort", "XAI_GROK46_EFFORTS"): Value(),
    ("agent.reasoning_effort", "XAI_LEGACY_EFFORTS"): Value(),
}

# Grok 구독 provider 플러그인(hermes/model-providers/grok-subscription/plugin)이 채우는 훅과 부르는 함수다. 훅의 이름이나 인자가 바뀌면
# 개인 실행이 말없이 공용 로그인으로 넘어갈 수 있다. 동작은 hermes/tests/live/grok_subscription/run.py 가 실제 gateway 로 본다.
SUBSCRIPTION_PROVIDER_BASE = ("providers/base.py", "ProviderProfile")
SUBSCRIPTION_PROVIDER_CALLS = {
    ("hermes_cli/secret_snapshot.py", "current_profile_secret_snapshot"): Call(),
    ("hermes_cli/auth_constants.py", "DEFAULT_XAI_OAUTH_BASE_URL"): Value(),
    ("providers/__init__.py", "register_provider"): Call(positional=1),
    ("agent/error_classifier.py", "classify_api_error"): Call(
        positional=1, keywords=("model", "approx_tokens"), returns="ClassifiedError"),
}
# 훅의 답을 읽는 자리다. 보조 호출이 다른 로그인으로 넘어갈지를 이 함수들이 훅의 답으로 정한다.
SUBSCRIPTION_AUXILIARY_POLICY = ("agent/auxiliary_error_policy.py", ("should_rotate_credential", "should_fallback"))

# fos-ctx 의 `provider_check.py` 가 gateway 안에서 그 profile 의 provider 등록을 읽고 다시 훑게 하는 지점이다. 파일과 이름마다 부르는 모양이다.
PROVIDER_CHECK_CALLS = {
    ("providers/__init__.py", "provider_source"): Call(positional=1, returns="str | None"),
    ("providers/__init__.py", "get_provider_profile"): Call(positional=1, returns="ProviderProfile | None"),
    ("providers/__init__.py", "refresh_bound_home"): Call(),
    ("hermes_cli/plugins_context.py", "PluginContext.on_unload"): Call(positional=1),
}
# `provider_source` 가 profile 폴더의 플러그인에서 온 등록에 돌려주는 값이다.
PROVIDER_CHECK_USER_SOURCE = "user"
# 다시 훑기를 그만두는 폴더 시각의 나이(나노초)와 다시 보는 주기(초)다. `provider_check.STABLE_SECONDS` 는 둘을 더한 것보다 길어야 한다.
PROVIDER_CHECK_WINDOW = ("_PLUGIN_DIR_MTIME_TICK_NS", "_PLUGIN_DIR_STAMP_TTL_SECONDS")

# 새 profile 을 아직 받지 않은 gateway 가 `reload-plugins` 를 거절하는 답의 `error` 글이다. 대시보드 plugin 이 이 글을 보고 다시 묻는다
# (hermes/docs/contract/profile-provisioning.md 「다시 읽기는 gateway 가 그 profile 을 받은 뒤에야 듣는다」). 글이 바뀌면 다시 묻지 않게 된다.
RELOAD_NOT_SERVED = ("gateway/run_plugin_rewire.py", "reload_plugins_verb", "home is not served by this gateway")

# 이미 있는 이름으로 profile 을 만들 때 Hermes 가 400 의 `detail` 에 넣는 글의 일부다. Control Plane 의 `HttpHermesDashboardClient` 가
# 이 글로 이름 규칙 위반과 구분한다. 글이 바뀌면 이미 쓰이는 이름이 일반 오류로 보인다.
PROFILE_NAME_TAKEN = ("hermes_cli/profiles.py", "_profile_exists_error", "already exists")
# 그 예외를 400 으로 바꾸는 거절 종류의 목록이다. 빠지면 500 이 되어 Control Plane 이 만들었는지 모르는 실패로 읽는다.
PROFILE_CREATE_REFUSALS = ("hermes_cli/profile_provision.py", "CREATE_REFUSALS", "FileExistsError")

# fos-ctx 원본 도구가 기대는 native 이미지 반환 경로다. 함수 본문을 분리 실행하는 검사가 판 변경을 거른다.
NATIVE_ATTACHMENT_REGISTRATION = ("hermes_cli/plugins_context.py", "register_tool",
                                   Call(keywords=("name", "toolset", "schema", "handler")))
NATIVE_ATTACHMENT_FUNCTIONS = {
    "tools/registry.py": ("_normalize_handler_result",),
    "session_rules/turns.py": ("_is_multimodal_tool_result", "_is_text_part", "_multimodal_text_summary"),
    "agent/vision_message_prep.py": ("_is_image_part", "_provider_model_key", "_reset_computer_use_dedup",
                                    "_tool_result_content_for_active_model"),
    "agent/codex_responses_adapter.py": ("_nonblank", "_nonempty_str", "_as_list", "_part_type", "_text_type_for",
        "_iter_content_parts", "_input_image_part", "_chat_content_to_responses_parts", "_split_responses_tool_id",
        "_canonical_call_id_from_fc", "_clamp_responses_call_id", "_tool_output_items"),
    "agent/display.py": ("_detect_tool_failure",),
    "tools/results.py": ("is_user_decline",),
    "agent/tool_executor.py": ("_persist_multimodal_text_parts",),
}
# 개인 구독 실행의 보조 호출과 하위 에이전트가 다른 provider 로 넘어가지 않는 근거다(Claude 구독 설계 「보조 호출과 하위 에이전트」).
# profile 틀이 기본 provider 를 정하고 넘김 설정을 비워 두면 이 함수들이 다른 provider 를 찾지 않는다. 함수가 사라지거나 이름이 바뀌면
# 넘김 규칙이 바뀐 것이라 계약 문서(hermes/docs/contract/upgrade.md 「보조 호출과 하위 에이전트의 provider」)를 다시 확인한다.
AUXILIARY_ROUTING = {
    "agent/auxiliary_client.py": ("_resolve_auto_route", "_ladder_provider_fallback", "_discovery_chain_allowed",
                                  "_try_payment_fallback", "_try_main_agent_model_fallback", "_vision_auto_route"),
    "agent/anthropic_credentials.py": ("resolve_anthropic_token",),
    "agent/vision_message_prep.py": ("_prepare_messages_for_non_vision_model",),
    "agent/subagents/config.py": ("_resolve_delegation_credentials",),
    "agent/subagents/routes.py": ("resolve_task_routes",),
}
# Anthropic 직접 호출을 명시 설정으로 보지 않는 env 이름 집합이다. 개인 구독 토큰의 env 이름이 여기 있어야 다른 로그인 찾기가 그 토큰을 고르지 않는다.
IMPLICIT_ENV_VARS = ("hermes_cli/auth.py", "_IMPLICIT_ENV_VARS")
# provider 를 만들지 못한 실패를 원인과 상관없이 바꾸는 공통 안내다. Claude 구독 선언의 `CONNECT_FAILED` 패턴이 이 영어 글을 잡는다.
# 함수가 이 키를 쓰지 않거나 글이 바뀌면 계약 문서(hermes/docs/contract/upgrade.md 「보조 호출과 하위 에이전트의 provider」)를 다시 확인한다.
RESOLUTION_FAILURE_COPY = ("gateway/run_turn_runner.py", "_resolution_failure_reply", "gateway.errors.no_credentials")
# 이름만 있는 기본 제공자(fos-unselected)가 기대는 자리다. 함수나 글이 바뀌면 계약 문서(hermes/docs/contract/runs-api.md 「기본 제공자가 먼저
# 준비된다」)를 다시 확인한다. 동작은 hermes/tests/live/unselected_provider/run.py 가 실제 gateway 로 본다.
# 파일마다 있어야 하는 함수와 그 파일에 적혀 있어야 하는 글이다.
UNSELECTED_PROVIDER = {
    # 답하기 전 요약이 기본 제공자로 가는 자리와 그것을 거는 메시지 수 설정이다.
    "gateway/run_turn_hygiene.py": (("_hmwa_hygiene_settings", "_hmwa_hygiene_read_config"), ("hygiene_hard_message_limit",)),
    # 요약이 실패했을 때 앞 내용을 지키는 설정이다.
    "agent/agent_init.py": ((), ("abort_on_summary_failure",)),
    # Control Plane 이 한도 안내를 고르는 글이다(HermesRunResult.QUOTA_EXHAUSTED).
    "hermes_cli/auth_codex.py": ((), ("quota exhausted (429)",)),
}
# 대화 뒤의 되돌아보기를 끄는 `auxiliary.background_review.enabled` 를 읽고 지키는 함수다. 바뀌면 끈 호출이 다시 돌 수 있다
# (hermes/docs/contract/settings-api.md 「대화 뒤의 되돌아보기」). test_background_review_contract.py 가 그대로 돌려 본다.
BACKGROUND_REVIEW = {
    "utils/env.py": {"is_truthy_value"},
    "agent/background_review.py": {"_task_block", "load_background_review_settings"},
    "run_agent.py": {"_spawn_background_review"},
}
# Control Plane 이 붙여넣은 글 첨부를 읽은 대화의 출처를 정할 때 기대는 read_file 시작 기록의 모양이다(McpCaptureJudge).
# 경로 대신 파일 이름만 남기고 줄 범위를 주면 뒤에 ` L1-500` 같은 표시를 붙인다. 모양이 바뀌면 붙여넣은 글의 기억에 바깥 글 표시가 다시 붙는다.
READ_FILE_PREVIEW = ("agent/display.py", "_preview_read_file", ("_read_file_line_label", "_tail_trunc"))
# Control Plane MCP 의 화면 사진(browser_page_screenshot)이 기대는 처리다. MCP 그림 조각을 미디어 캐시에 쓰고, 지금 모델이 받으면
# 같은 그림을 native 이미지로 붙인다. 앞 파일의 함수를 뒤 파일의 등록 handler 가 부른다(hermes/docs/contract/tool-hooks.md 「MCP 서버의 tools/call 결과 모양」).
MCP_NATIVE_IMAGE_FUNCTIONS = {
    "tools/mcp/schema.py": ("_cache_mcp_image_block", "_mcp_result_with_native_images", "_mcp_native_image_part"),
    "tools/mcp/handlers.py": ("_make_tool_handler",),
}
# 셋째 칸이 있으면 그 상수의 lambda 가 부르는 같은 파일의 함수 이름이다.
NATIVE_TOOL_EVENT_FIELDS = ("gateway/platforms/api_server_runs.py", "_FIXED_EVENT_FIELDS", ("_call_id",))
# 실패 판정이 JSON 객체의 모양(`status`, `results`)까지 보는 함수와 그 상수다. 현재 기준 버전이 쓰는 함수다.
# 이 판정이 first-frame envelope 를 실패로 잘못 세지 않는지 실제 함수로 확인한다.
NATIVE_FAILURE_SHAPE = ("tools/results.py", "shape_failure_error", "_FAILED_STATUSES")

# 대시보드가 요청마다 이 import 를 다시 해야 바꿔 끼운 함수가 쓰인다.
# 모듈 머리에서 한 번만 import 하게 바뀌면 plugin 이 감싼 것이 쓰이지 않고 토큰 경로가 모두 닫힌다.
# 이 import 를 하는 미들웨어는 `token_authenticated` 를 읽는 미들웨어보다 바깥(나중 등록)이어야 한다.
PER_REQUEST_IMPORT = ("hermes_cli/web_server.py", "hermes_cli.dashboard_auth.token_auth", "token_auth_middleware")

# 위 미들웨어를 등록하는 함수와 그 class 다. class 가 바뀌면 `call_next` 의 모양과 응답을 보내는 때가 달라진다.
INLINE_MIDDLEWARE = ("hermes_cli/web_server.py", "_http_middleware", "InlineHTTPMiddleware")
# plugin 이 받은 `call_next` 에서 꺼내 새 `_InlineNext` 에 넘기는 속성이다. 생성자가 같은 순서로 넣어야 한다.
INLINE_NEXT = ("hermes_cli/inline_http_middleware.py", "_InlineNext", ("_app", "_scope", "_receive"))

# plugin 이 토큰 요청에 다는 `request.state` 칸이다. 대시보드의 쿠키 검사가 이 칸을 보고 넘어가야 한다.
STATE_FLAG = ("token_authenticated", ("hermes_cli/dashboard_auth/middleware.py", "hermes_cli/web_server.py"))

# 자식 session 의 provider 를 읽는 표와 칸이다(ADR-067). profile 디렉터리 아래 `SESSION_DB_FILE` 에 있다.
# Hermes 는 profile scope 의 홈에서 경로를 만들고 SQLite 모듈에서 표를 선언한다.
SESSION_DB_FILE = "state.db"
SESSION_DB_PATH = ("persistence_assembly.py", "_state_db", "hermes_home_key")
SESSION_DB_SCHEMA = "persistence/sqlite/_schema_ddl.py"
SESSION_COLUMNS = {
    "sessions": ("id", "source", "parent_session_id", "model", "billing_provider"),
    "session_model_usage": ("session_id", "model", "billing_provider", "task"),
}
# 로그인 판단 실행의 기록을 지우는 입구(session.py 의 `_session_files_delete_response`)가 기대는 폴더와 파일 이름이다.
# Hermes 는 profile scope 의 홈 아래 이 폴더에 session 의 기록 파일과 요청 덤프를 두고, session 정리가 같은 이름을 지운다.
# 이름이나 폴더가 바뀌면 파일이 남는데도 지운 것으로 적힌다(in-chat-login 설계 「실패와 일관성」).
SESSION_FILES_DIR = ("sessions", "gateway/session_prune.py")
SESSION_FILES = ("persistence/core/artifacts.py", (".json", ".jsonl"), "session_{sid}.json", "request_dump_{session_id}_*.json")
# `sessions.source` 에서 native 하위 에이전트를 가리키는 값이다.
# 위임 도구가 자식 에이전트를 만들 때 `platform=` 으로 넘기고, 그 값이 자식 session 의 `source` 가 된다.
SUBAGENT_SOURCE = ("subagent", "agent/subagents/spawn.py")

# fos-ctx 가 하위 에이전트 등록과 끝 소식에 기대는 lifecycle hook 이다(fos-assistant ADR-037, ADR-20261117 / native-delegation-wake).
# hook 이름마다 부르는 파일과, 그 호출이 넘겨야 하는 키워드 인자 가운데 fos-ctx 가 읽는 것이다.
# 이름이나 인자가 바뀌면 등록이 빠져 하위 에이전트의 호출이 거절되거나, 끝 소식이 빠져 결과로 답이 열리지 않는다.
SUBAGENT_HOOKS = {
    "subagent_start": ("agent/subagents/spawn.py",
                       ("parent_session_id", "parent_subagent_id", "child_session_id", "child_subagent_id",
                        "child_goal")),
    "subagent_stop": ("agent/subagents/results.py",
                      ("parent_session_id", "child_session_id", "child_status", "child_summary")),
}
# fos-ctx 가 실행 기록에 기대는 `post_tool_call` hook 이다(fos-assistant docs/features/agent/run-trace/design.md).
# 부르는 파일과 fos-ctx 가 읽는 키워드 인자, 식별 칸을 넘기는 `CallIds` 의 칸이다. 이름이 바뀌면 기록이 조용히 빠진다.
TOOL_TRACE_HOOK = ("post_tool_call", "tools/calls.py",
                   ("tool_name", "duration_ms", "status", "error_type", "error_message", "result", "args"),
                   ("session_id", "tool_call_id"))
# `post_tool_call` 의 식별 칸을 담는 class 다.
TOOL_TRACE_IDS = ("tools/context.py", "CallIds")
# fos-ctx 가 `tool_describe` 기록에 읽은 도구 이름을 보낼 때 읽는 인자다. 이름이 바뀌면 읽은 도구 이름이 조용히 빈 목록이 된다.
TOOL_DESCRIBE_NAMES_ARG = ("tools/deferral.py", "dispatch_tool_describe", "names")
# Hermes 가 결과에서 판정한 실패에 붙이는 오류 종류다. fos-ctx 는 이 값일 때만 결과의 `error_type` 코드로 바꾼다.
# 이름이 바뀌면 결과의 코드를 쓰지 않고 뭉갠 종류가 그대로 기록된다.
TOOL_RESULT_ERROR_TYPE = ("tools/calls.py", "_tool_result_observer_fields", "tool_error")
# Hermes 가 MCP 서버의 JSON-RPC 오류로 만드는 도구 결과 글의 모양이다. fos-ctx 의 `run_trace._PROTOCOL_ERROR_TYPES` 가 이 글 전체를 보고
# `MCPError: Invalid params` 를 `invalid_params` 로 바꾼다. 모양이 바뀌면 옛 Control Plane 의 인자 오류가 `tool_error` 로만 남는다.
MCP_CALL_FAILED_TEXT = ("tools/mcp/call_failures.py", "_mcp_call_failed_message",
                        'f"MCP call failed: {type(root).__name__}: {_exc_str(root)}{_http_rejection_detail(exc, rejection)}"')
# fos-ctx 의 표준 출력 로그 정책(`stdout_log.py`)이 기대는 지점이다.
# record factory 가 record 에 home 을 담아야 줄에 profile 이름을 붙인다. gateway 의 표준 출력 handler 는 root 의 StreamHandler 다.
STDOUT_LOG_RECORD_HOME = ("hermes_logging.py", "_install_session_record_factory", "hermes_home")
STDOUT_LOG_HANDLER = ("gateway/run_bootstrap.py", "_start_gateway_configure_logging", "StreamHandler")
# INFO 로 대화 내용을 찍어 표준 출력에서 빼는 로거와 그 소스다. 소스가 없어지면 로거 이름이 바뀐 것이니 목록을 다시 본다.
STDOUT_LOG_QUIET_SOURCES = {
    "agent.turn_context": "agent/turn_context.py",
    "agent.tool_executor": "agent/tool_executor.py",
    "cron.scheduler": "cron/scheduler.py",
    "cron.suggestions": "cron/suggestions.py",
    "tools.image_generation_tool": "tools/image_generation_tool.py",
    "tools.vision_tools": "tools/vision_tools.py",
    "tools.mcp.client": "tools/mcp/elicitation.py",
    "tools.web_tools": "tools/web_tools.py",
    "tools.web_tools_extract": "tools/web_tools_extract.py",
    "tools.web_result_cache": "tools/web_result_cache.py",
    "tools.website_policy": "tools/website_policy.py",
    "plugins.web": "plugins/web/_common.py",
    "hermes_plugins.web": "plugins/web/_common.py",
    "hermes_state": "persistence/sqlite/conversation/_store/search.py",
}
# v0.23.5 의 MCP 로거 이름이다. 지금 고정한 소스에는 없지만, Hermes 만 v0.23.5 로 되돌려도 그 글이 나가지 않게 목록에 남긴다.
STDOUT_LOG_QUIET_PREVIOUS = ("tools.mcp_tool",)
# MCP 서버가 사용자에게 입력을 요청하는 글(elicitation)을 찍는 소스, 로거, 문구다. 로거 이름이 바뀌면 그 글이 표준 출력에 나간다.
STDOUT_LOG_ELICITATION = ("tools/mcp/elicitation.py", "tools.mcp.client", "MCP server '%s' elicitation request:")
# 운영과 로컬 이미지가 주는 이 환경 값이 Hermes 의 기본 plugin 자동 설치를 막는다. 막지 못하면 모든 profile 에
# 우리가 고르지 않은 plugin 이 설치된다. 설치 여부를 정하는 함수의 소스, 이름, 환경 값, 막았을 때의 답이다.
DEFAULT_PLUGIN_FETCH_OPT_OUT = ("hermes_cli/default_plugins.py", "fetch_policy", "HERMES_DISABLE_LAZY_INSTALLS", "denied")
# hook 이름 목록과, 제한 시간 worker 로 옮기지 않고 부르는 스레드에서 도는 hook 의 목록이다.
# `subagent_stop` 이 worker 로 옮겨지면 끝 소식과 부모 session 의 결과 줄 순서가 바뀔 수 있다. 설계의 「깨우는 때」 를 다시 본다.
HOOK_NAMES = ("hermes_cli/plugins.py", "VALID_HOOKS")
CALLER_THREAD_HOOKS = ("hermes_cli/plugins_dispatch.py", "_HOOK_CALLER_THREAD_HOOKS", frozenset({"subagent_stop"}))

# plugin 이 감싸 Hermes 처리기로 넘기는 대시보드 경로다. Hermes 가 이 경로를 없애거나 옮기면 감싼 검사가 헛돈다.
HERMES_ROUTES = frozenset({
    ("GET", "/api/profiles"),
    ("POST", "/api/profiles"),
    ("DELETE", "/api/profiles/{}"),
    ("GET", "/api/profiles/{}/soul"),
    ("PUT", "/api/profiles/{}/soul"),
    ("PUT", "/api/env"),
    ("GET", "/api/tools/toolsets"),
    ("PUT", "/api/config"),
    ("GET", "/api/skills"),
    ("PUT", "/api/skills/toggle"),
    ("POST", "/api/mcp/servers/{}/test"),
})

# 감싸는 경로마다 plugin 이 검사하고 보내는 칸이다. 처리기의 인자나 본문 model 의 칸에 있어야 한다.
# 이름이 바뀌면 pydantic 이 모르는 칸을 버려, plugin 이 검사한 profile 과 처리기가 쓰는 profile 이 갈라진다.
HANDLER_FIELDS = {
    ("POST", "/api/profiles"): ("name", "no_skills", "description", "mirror_credentials"),
    ("PUT", "/api/profiles/{}/soul"): ("name", "content"),
    ("PUT", "/api/env"): ("profile", "key", "value"),
    ("PUT", "/api/config"): ("profile", "config"),
    ("GET", "/api/skills"): ("profile",),
    ("PUT", "/api/skills/toggle"): ("profile", "name", "enabled"),
    ("POST", "/api/mcp/servers/{}/test"): ("name", "profile"),
}

# plugin 이 처리기 없이 직접 답하는 경로다. Hermes 가 같은 경로를 만들면 그 기능이 plugin 에 가려진다.
OWN_ROUTES = frozenset({
    ("GET", "/api/connectors"),
    ("PUT", "/api/connectors"),
    ("GET", "/api/connectors/catalog"),
    ("POST", "/api/connectors/{}/call"),
    ("POST", "/api/connectors/{}/execute"),
    ("GET", "/api/profiles/{}/model-defaults"),
    ("GET", "/api/profiles/{}/sessions/{}/provider"),
    ("GET", "/api/model-providers"),
    ("POST", "/api/model-provider-logins/start"),
    ("POST", "/api/model-provider-logins/poll"),
    ("POST", "/api/model-provider-credentials/refresh"),
    ("POST", "/api/model-provider-credentials/verify"),
})

# 바인딩 설치가 재시작 없이 반영되는 데 기대는 지점이다(ADR-20261204 connector-apply).
# 공유 gateway 의 housekeeping 이 profile 마다 `mcp_servers` 와 살아 있는 연결을 맞추고,
# 스킬 색인 캐시 키에 `skills.disabled` 가 들어 있어 plugin 이 바꾼 색인 표식이 그 profile 의 색인을 새로 만들게 한다.
# 이 지점이 바뀌면 붙인 플러그인이 재시작 전까지 보이지 않는데 Control Plane 은 반영됐다고 판정한다.
LIVE_RELOAD = {
    # housekeeping 작업 목록에 MCP 설정 맞추기 작업이 있다. 그 이름 문자열이 있는 파일이다.
    "reconcile_chore": ("gateway/run.py", "MCP config reconcile"),
    # 맞추기 작업을 만드는 함수와, 그 안에서 부르는 맞추기 함수다.
    "reconciler": ("gateway/run_profile_reconcile.py", "_mcp_config_reconciler", "reconcile_mcp_servers_with_config"),
    # 맞추기 함수가 같은 이름의 서버를 다시 연결할지 정하며 견주는 값이다. 뗀 플러그인을 껐다 켜지 않고 다시 붙이는 근거다.
    "reconcile_changed": ("tools/mcp/runtime.py", "reconcile_mcp_servers_with_config", "transport_identity"),
    # 그 값을 설정에서 만드는 class 와, 만드는 데 쓰는 이름들이다. args, env, url 이 다르면 값도 달라야 한다.
    "reconcile_identity": ("tools/mcp/models.py", "ServerSpec", ("TransportIdentity", "_canonical_digest", "_VIEW_POLICY_KEYS")),
    # 스킬 색인을 만드는 함수, 꺼진 스킬 이름을 읽는 함수, 그 결과를 담는 이름, 캐시 키를 담는 이름이다.
    "skill_index_key": ("agent/prompt_builder.py", "_build_skills_system_prompt_inner", "get_disabled_skill_names",
                        "disabled", "cache_key"),
}

# docker profile 의 `approvals.unattended_mode: approve` 를 읽는 지점과 호출 경로다.
# 실행 공간 밖 위험 명령과 승인 파일 쓰기, computer_use 는 APPROVAL_GUARD 를 써 fos-ctx 가 먼저 막는다.
# 실패하면 ADR-20261008 execute-code-unattended 를 다시 본다.
UNATTENDED_APPROVAL = {
    # gateway 가 프로세스 환경에 켜는 ask 표식이다
    # 켜는 함수, 환경 이름, 그 함수를 gateway 기동에서 부르는 함수다
    "exec_ask": ("gateway/run_bootstrap.py", "_start_gateway_own_process_env", "HERMES_EXEC_ASK", "_start_gateway_runtime"),
    # ask 문맥에서는 unattended 모드를 보지 않는 판정 함수들이다. 셸 판정은 첫 함수가 하고 `check_all_command_guards` 가 부른다
    "ask_first": ("approval/gate.py",
                  (("_command_guards", "_unattended_contexts"), ("_run_approval_gate", "_unattended_scan")), "is_ask"),
    # `_unattended_scan` 이 unattended 문맥을 읽는 함수를 부른다
    "scan": ("approval/gate.py", "_unattended_scan", "_unattended_contexts"),
    # is_ask 를 그 환경 변수에서 계산하는 함수다
    "ask_source": ("approval/gate.py", "_presence", "is_ask", "HERMES_EXEC_ASK"),
    # _unattended_contexts 를 부르는 함수 전부다. 첫 칸은 대표 정의 위치이며 호출을 찾는 범위는 시험을 뺀 소스 전체다.
    # 늘면 그 함수가 ask 문맥을 먼저 보는지 확인하고 더한다
    "callers": ("approval/gate.py", "_unattended_contexts",
                frozenset({"_command_guards", "_unattended_scan", "check_execute_code_guard"})),
    # _unattended_scan 을 부르는 함수 전부다. 문맥을 읽는 길이 하나 더 생긴 것이라 같은 방식으로 본다
    "scan_callers": ("approval/gate.py", "_unattended_scan",
                     frozenset({"_run_approval_gate", "check_execute_code_guard"})),
    # 컨테이너 예외를 unattended 판정보다 먼저 보는 execute_code 판정이다
    "execute_code": ("approval/gate.py", "check_execute_code_guard",
                     "_should_skip_container_guards", "_unattended_contexts"),
    # plugin 이 쓰는 키 이름과 그 키가 적용되는 플랫폼이다
    "mode_key": ("approval/context.py", "_get_unattended_approval_mode", "unattended_mode"),
    "platform": ("approval/context.py", "_UNATTENDED_APPROVAL_PLATFORMS", "api_server"),
    # 모드를 읽는 getter 를 직접 부르는 함수다. 지금은 `getattr` 로 이름을 조립해서만 불려 직접 호출이 없다.
    # 직접 부르는 함수가 생기면 그 호출이 ask 문맥을 먼저 보는지 확인하고 더한다. 첫 칸은 대표 정의 위치다
    "getter_callers": ("approval/context.py", "_get_unattended_approval_mode", frozenset()),
}

# 호스트 마운트가 있는 Docker 에서도 mode=off 가 사람 승인보다 먼저 적용되는지 본다.
SANDBOX_APPROVAL = {
    "mode": ("approval/context.py", "_get_approval_mode", "mode", "off"),
    "valid_modes": "_VALID_MODES",
    "guards": ("approval/gate.py", "check_all_command_guards", "_run_approval_gate", "_approved",
               "_should_skip_container_guards"),
    # 위 셸 판정이 부르는 함수다. 실제 판정은 `_command_guards` 가 하고, 설정으로 바꿀 수 없는 차단은 `_floor_verdict` 가 먼저 본다
    "guard_helpers": ("_command_guards", "_floor_verdict", "_bypass_honoured", "_scan_incomplete_block", "_blocked"),
}

# mode=off 가 영향을 주는 호출자를 출처와 함께 확인한다. 새 실행 경로가 생기면 권한 경계를 다시 본다.
SANDBOX_APPROVAL_CALLERS = {
    "_get_approval_mode": frozenset({
        ("agent/terminal_approval_batch.py", "consume_prepared_guard"),
        ("gateway/session_config.py", "read"),
        ("gateway/session_tui_config.py", "flip"),
        ("hermes_cli/approval_mode.py", "_effective_mode"),
        ("hermes_cli/approvals_test.py", "evaluate_command"),
        ("hermes_cli/cli_session_mixin.py", "_show_session_status"),
        ("approval/gate.py", "_run_approval_gate"),
        ("approval/gate.py", "_ask_human"),
        ("approval/gate.py", "_command_guards"),
        ("approval/gate.py", "check_execute_code_guard"),
        ("approval/gate.py", "is_approval_bypass_active_for_session"),
        ("tui_gateway/agent_factory.py", "_load_approval_mode"),
    }),
    "is_approval_bypass_active": frozenset({
        ("agent/codex_runtime.py", "_ensure_codex_session"),
        ("tools/mcp/policy.py", "_trust_granted"),
    }),
    "is_approval_bypass_active_for_session": frozenset({
        ("hermes_cli/cli_session_mixin.py", "_show_session_status"),
        ("approval/gate.py", "is_approval_bypass_active"),
        ("hermes_cli/approval_mode.py", "_enable_preapproved"),
        ("tools/computer_use/tool.py", "_cua_permission_mode"),
    }),
}

# 바꿔 끼우기를 공개 확장점으로 대체하지 못하게 막는 지점이다(ADR-088).
# 상류가 이 시그니처를 바꾸면 메서드 단위 등록이나 쿠키로 넘기기가 생겼을 수 있다. 실패하면 ADR-088 의 판정을 다시 본다.
REVISIT_SIGNALS = {
    ("hermes_cli.dashboard_auth.token_auth", "register_token_route"): ("path",),
    ("hermes_cli.dashboard_auth.token_auth", "is_token_route"): ("path",),
}


# 사건 실행의 도구 판정(fos-assistant ADR-20261105 / event-watch)이 기대는 Hermes 의 도구 목록이다.
# `toolsets.py` 의 `_HERMES_CORE_TOOLS` 와 `TOOLSETS` 의 도구 이름을 모두 모은 것이다. Hermes 를 올려 도구가 생기거나
# 빠지면 `test_tool_guard_contract.py` 가 실패한다. 새 도구는 fos-ctx 의 안전 목록(`SAFE_TOOLS`)에 넣지 않는 한
# 사건 실행에서 막히므로, 넣을지만 정하고 이 목록을 고친다.
HERMES_BUILTIN_TOOLS = frozenset({
    "annotate_preview", "browser_cdp", "browser_dialog", "browser_exec", "browser_vault",
    "clarify", "close_terminal", "computer_use", "cronjob_manage", "delegate_task",
    "desktop_preview", "desktop_project", "discord", "discord_admin", "drive_preview",
    "execute_code", "focus_pane", "gui_tour", "image_generate", "kanban_attach",
    "kanban_attach_url", "kanban_attachments", "kanban_block", "kanban_comment", "kanban_complete",
    "kanban_create", "kanban_heartbeat", "kanban_link", "kanban_list", "kanban_request_changes",
    "kanban_request_review", "kanban_show", "kanban_unblock", "manage_catalog", "manage_connections",
    "memory", "patch", "process_manage", "react_to_message", "read_file",
    "read_terminal", "read_window_below", "search_files", "session_search", "set_theme",
    "setup_beat", "show_tip", "skill_manage", "skill_view", "skills_list",
    "terminal", "text_to_speech", "todo_list", "video_analyze", "video_generate",
    "vision_analyze", "web_extract", "web_search", "write_file", "x_search",
    "xai_video_edit", "xai_video_extend",
})
# 내장 도구가 든 toolset 마다의 도구다. `toolsets.py` 의 `TOOLSETS` 에서 여러 toolset 을 묶은 플랫폼 묶음(`hermes-*`,
# `coding` 등)과 도구가 없는 것을 뺐다. 합치면 `HERMES_BUILTIN_TOOLS` 와 같다. 작업 과정의 도구 이름 검사
# (`test/repo/tool-label-coverage.test.ts`)가 에이전트에 켤 수 있는 toolset 의 도구를 이 표로 고른다.
# Hermes 를 올려 도구가 다른 toolset 으로 옮겨지면 `test_tool_guard_contract.py` 가 실패한다.
HERMES_TOOLSETS = {
    "web": ("web_search", "web_extract"),
    "search": ("web_search",),
    "x_search": ("x_search",),
    "vision": ("vision_analyze",),
    "video": ("video_analyze",),
    "image_gen": ("image_generate",),
    "video_gen": ("video_generate", "xai_video_edit", "xai_video_extend"),
    "computer_use": ("computer_use",),
    "terminal": ("terminal", "process_manage"),
    "skills": ("skills_list", "skill_view", "skill_manage"),
    "browser": ("browser_exec", "browser_cdp", "browser_dialog", "browser_vault"),
    "cronjob": ("cronjob_manage",),
    "file": ("read_file", "write_file", "patch", "search_files"),
    "tts": ("text_to_speech",),
    "todo": ("todo_list",),
    "memory": ("memory",),
    "session_search": ("session_search",),
    "connections": ("manage_connections",),
    "project": ("desktop_project",),
    "desktop_ui": (
        "read_terminal", "close_terminal", "desktop_preview", "drive_preview", "annotate_preview",
        "read_window_below", "focus_pane", "react_to_message", "gui_tour", "show_tip", "set_theme",
    ),
    "onboarding": ("setup_beat",),
    "catalog": ("manage_catalog",),
    "clarify": ("clarify",),
    "code_execution": ("execute_code",),
    "delegation": ("delegate_task",),
    "kanban": (
        "kanban_show", "kanban_list", "kanban_complete", "kanban_block", "kanban_request_review",
        "kanban_request_changes", "kanban_heartbeat", "kanban_comment", "kanban_create", "kanban_link",
        "kanban_unblock", "kanban_attach", "kanban_attach_url", "kanban_attachments",
    ),
    "discord": ("discord",),
    "discord_admin": ("discord_admin",),
}
# 안전 목록의 내장 도구가 든 기본 toolset 이다. 읽기 경계 toolset 밖으로 옮겨지면 안전한지 다시 본다.
TOOL_GUARD_SAFE_TOOLSETS = {
    "web_search": "web", "web_extract": "web", "vision_analyze": "vision",
    "skills_list": "skills", "skill_view": "skills", "todo_list": "todo",
}
# 도구 찾기 중계 이름이다. `tool_call` 은 hook 에 안쪽 이름이 가므로 안전 목록에 넣지 않는다.
TOOL_GUARD_BRIDGE = ("session_rules/tool_call_entries.py", "BRIDGE_TOOL_NAMES", frozenset({"tool_search", "tool_describe", "tool_call"}))
# 코드 실행 안의 도구 호출이 session 을 달고 `handle_function_call` 을 부르는 자리다.
TOOL_GUARD_CODE_CALLS = ("tools/code_execution_rpc.py", "tools/code_kernel.py")
# 위 두 곳이 부르는 함수다. 받은 식별 칸을 그대로 `handle_function_call` 에 넘긴다.
TOOL_GUARD_CODE_DISPATCH = ("tools/code_execution_rpc.py", "dispatch_sandbox_call")


# 모델의 마지막 답에서 비밀값을 가리는 자리와 그 함수다. 모델이 JSON 으로 답하는 칸의 이름이 여기에 걸리면 서버가 답을 읽지 못한다.
ANSWER_REDACTION = ("agent/chat_completion_helpers.py", "_assistant_content_for_storage", "redact_assistant_reply")
ANSWER_REDACTOR = ("agent.redact_phone_policy", "redact_assistant_reply")


# fos-ctx 가 import 하는 Hermes 모듈과 이름이다. plugin 검사는 이 표가 코드와 같은지 보고,
# 소스 계약 테스트는 모듈이 연결 파일이 아닌 실제 파일이고 이름이 정의까지 풀리는지 본다.
FOS_CTX_IMPORTS = {
    "agent.error_classifier": ("FailoverReason",),
    "agent.delegation_context": ("is_delegated_child_context",),
    "agent.file_safety": ("write_approval_key",),
    "agent.secret_scope": ("get_secret",),
    "agent.turn_facade": ("detached_fork_origin",),
    "approval.detection.patterns": ("detect_dangerous_command",),
    "gateway.session_context": ("get_session_env",),
    "gateway.status": ("get_running_pid",),
    "hermes_constants": ("get_default_hermes_root", "get_hermes_home", "reset_hermes_home_override",
                         "set_hermes_home_override"),
    "plugins.web.firecrawl.provider": ("_FIRECRAWL_CLOUD_API_URL", "_extract_scrape_payload"),
    "plugins.web.keyless_mcp": ("keyless_enabled", "provider_tier"),
    "providers": ("get_provider_profile", "provider_source", "refresh_bound_home"),
    "terminal_backends.terminal_scope": ("get_terminal_scope",),
    "tools.builtin.files.guards": ("_resolved_or_raw",),
    "tools.builtin.files.tool": ("_collect_v4a_header_paths",),
    "tools.registry": ("registry",),
    "tools.web_tools_extract": ("_validate_extract_urls",),
    "tools.website_policy": ("check_website_access",),
    "utils.url_safety": ("async_is_safe_url",),
}
# Hermes 가 옮긴 모듈의 {새 이름: 옛 이름} 이다. fos-ctx 는 `moved_modules.moved_module` 로 새 이름을 먼저 부르고,
# 새 이름이 없는 버전에서만 옛 이름을 쓴다. 옛 이름의 연결은 v0.27.0 에서 없어진다.
FOS_CTX_MOVED = {
    "approval.detection.patterns": "tools.approval_detection",
    "terminal_backends.terminal_scope": "tools.terminal_scope",
    "tools.builtin.files.guards": "tools.file_tools_write_guards",
    "tools.builtin.files.tool": "tools.file_tools",
    "utils.url_safety": "tools.url_safety",
}

# fos-ctx 가 Hermes 승인 관문(`_run_approval_gate`)이 여는 동작을 hook 에서 먼저 막는 데 기대는 지점이다(스펙 hermes-upgrade REQ5).
# Docker profile 은 `approvals.mode: off` 로 사람 승인 대기를 없앤다.
# fos-ctx 는 실행 공간 밖의 승인 동작과 호스트 화면 조작을 막는다.
APPROVAL_GUARD = {
    "terminal_scope": ("terminal_backends/terminal_scope.py", "get_terminal_scope", Call()),
    "terminal_backend_key": ("hermes_cli/terminal_env.py", "TERMINAL_CONFIG_ENV_MAP", "backend", "TERMINAL_ENV"),
    # 셸 위험 명령 분류. fos-ctx 가 부르는 함수와, 같은 함수로 관문 대상을 고르는 Hermes 판정 함수다.
    "dangerous": ("approval/detection/patterns.py", "detect_dangerous_command", Call(positional=1)),
    "dangerous_user": ("approval/gate.py", "detect_dangerous_command"),
    # 관문을 부르는 함수와 그 동작을 fos-ctx 의 어느 막기가 맡는지다. 함수가 늘면 fos-ctx 가 그 동작을 막는지 보고 더한다.
    # `request_tool_approval` 은 plugin 의 `approve` 답에서만 불린다. fos-ctx 는 `approve` 를 돌려주지 않는다.
    # 운영의 `terminal` 은 `check_all_command_guards` 에서 판정한다. `SANDBOX_APPROVAL` 이 그 경로를 확인한다.
    # `check_dangerous_command` 는 `_run_approval_gate` 를 직접 부르지 않고 `check_all_command_guards` 와 같은 `_command_guards` 를 쓴다.
    "gate": ("approval/gate.py", "_run_approval_gate"),
    "gate_callers": {
        "request_tool_approval": "plugin approve",
        "_check_approval_required_write": "file write",
        "_request_approval": "computer_use",
        "_ask": "명시적 approvals.tools 규칙",
    },
}
# 승인이 필요한 파일 쓰기 판정이다. 함수를 읽지 못하거나 판정하지 못하면 fos-ctx 가 막는다.
APPROVAL_WRITE_POINTS = {
    "key": ("agent/file_safety.py", "write_approval_key", Call(positional=1)),
    "v4a": ("tools/builtin/files/tool.py", "_collect_v4a_header_paths", Call(positional=1)),
    "resolve": ("tools/builtin/files/guards.py", "_resolved_or_raw", Call(positional=2)),
}
# Hermes 가 `patch` 호출의 편집 종류를 인자 모양으로 정하는 소스, 종류를 담은 클래스, 함수, V4A 본문을 받는 인자 이름이다.
# 본문만 있으면 `mode` 없이도 V4A 패치다. fos-ctx 의 승인 guard 는 그 인자의 머리줄 경로를 검사하므로,
# 인자 이름이나 판정이 바뀌면 비밀값 경로와 승인 경로 검사가 빠진다.
PATCH_SHAPE = ("tools/builtin/files/v4a.py", "PatchShape", "patch_shape", "patch")
# 플러그인 의존성 경고가 클래스 메서드 밖에서 부르는 모듈 함수다.
PLUGIN_DEPENDENCY_HELPERS = ("missing_python_dependencies", "unsatisfied_python_requirements", "_declared_requirements")


# 만든 그림 올리기가 기대는 지점이다(fos-assistant ADR-20261119 / generated-image). plugin 은 이 이름들을 import 하지 않고 동작에만 기댄다.
# `test_generated_image_contract.py` 가 Hermes 소스에서 본다.
# fos-ctx 가 결과에서 주소를 뽑아 Control Plane 에 알리는 두 웹 도구다(fos-assistant ADR-20261121 / found-link-image-source).
# 결과 모양은 `test_found_links_contract.py` 가 Hermes 소스와 대조한다.
WEB_RESULT_TOOLS = ("web_search", "web_extract")
# `web_search` 결과 항목에서 주소를 찾는 칸이다.
WEB_SEARCH_ITEM_FIELDS = ("url", "title", "description")
GENERATED_IMAGE_TOOL = "image_generate"
# `$HERMES_HOME` 아래에서 그림을 쓰는 폴더다. plugin 은 이 폴더 아래의 파일만 읽고 지운다.
GENERATED_IMAGE_CACHE_PARTS = ("cache", "generated", "images")
# provider 의 성공 응답을 만드는 함수와 plugin 이 읽는 키다.
# `host_image` 는 실행 공간이 있을 때 `tools/image_generation_tool.py` 의 `_postprocess_image_generate_result` 가 더한다. plugin 은 있으면 그것을 먼저 읽는다.
GENERATED_IMAGE_RESULT = ("agent/image_gen_provider.py", "success_response", frozenset({"success", "image"}))
# 캐시 폴더를 정하는 파일, 그 안의 상수 이름, provider 쪽에서 `images` 를 붙이는 글이다.
GENERATED_IMAGE_CACHE_SOURCE = ("agent/provider_media.py", "GENERATED_SUBDIR", '{provider_media.GENERATED_SUBDIR}/images')
# `pre_tool_call` 의 `modify` 를 원래 인자 뒤에 병합하는 자리다.
PRE_TOOL_CALL_MODIFY = ("hermes_cli/plugins.py", 'if action == "modify":', "**partial}")
# `transform_tool_result` 에 도구 인자를 넘기는 호출이다.
TRANSFORM_RESULT_ARGS = ("tools/calls.py", 'invoke_hook("transform_tool_result", tool_name=function_name, args=function_args,')
GENERATED_IMAGE_HOST_PATH = ("tools/image_generation_tool.py", 'payload.setdefault("host_image", image)')

# 대시보드 plugin 이 「그림 만들기」 를 켤 때 profile 설정에 넣는 이미지 서비스다(fos-assistant ADR-20261119 / image-gen-defaults).
# 설정의 자리와 키, 서비스 이름, 그 서비스 plugin 의 파일, 설정을 읽는 호출이다. `test_generated_image_contract.py` 가 Hermes 소스에서 본다.
IMAGE_SERVICE = ("image_gen", "provider", "openai-codex")
IMAGE_SERVICE_PLUGIN = "plugins/image_gen/openai-codex/__init__.py"
IMAGE_SERVICE_CONFIG_READ = ("agent/image_gen_registry.py", 'configured_provider_name("image_gen", logger)')
IMAGE_SERVICE_CONFIG_KEY = ("agent/provider_registry.py", 'block.get("provider")')

# 그림을 고칠 바탕 사진을 넘기는 지점이다(fos-assistant ADR-20261120 / image-source). `test_generated_image_contract.py` 가 Hermes 소스에서 본다.
# `image_generate` 가 바탕과 참고를 읽는 인자 이름과 그 자리다. plugin 은 이 두 칸을 사본 경로로 바꾼다.
IMAGE_SOURCE_ARGS = ("tools/image_generation_tool.py", 'args.get("image_url"), args.get("reference_image_urls"), task_id)')
# 실행 공간이 있어도 호스트에서 읽는 media cache 의 하위 폴더 목록이다. plugin 은 그 첫 칸 아래에 사본을 쓴다.
IMAGE_SOURCE_HOST_READ = ("tools/image_source.py", "_MEDIA_CACHE_SUBDIRS")
VISION_SOURCE_ARGS = ("tools/vision_tools.py", 'args.get("image_url", "")',
                      'resolve_image_source(image_url, ResolveContext(task_id=task_id))')
VISION_REPEAT_KEY = ("tools/vision_tools_history_budget.py",
                     'return "file:" + str(Path(os.path.expanduser(stripped)).resolve())',
                     'return get_session_env("HERMES_SESSION_ID", ""), _image_key(image_url)')
# 이미지 서비스(openai-codex)가 받는 입력 장수와, 넘는 것을 버리는 자리다. plugin 의 `MAX_SOURCES` 가 같은 값이다.
IMAGE_SOURCE_LIMIT = ("plugins/image_gen/openai-codex/__init__.py", "_MAX_REFERENCE_IMAGES", 16,
                      "collect_source_images(image_url, reference_image_urls, limit=_MAX_REFERENCE_IMAGES)")
# `image_generate` 의 비율 값과, 비율을 빼면 쓰는 기본값이다(fos-assistant 스펙 generated-image REQ26).
# Control Plane 의 `ArtifactService.IMAGE_RULES` 가 이 값으로 비율을 늘 적게 한다. 기본값이 가로라 빼면 한 사람의 정사각이 지켜지지 않는다.
IMAGE_ASPECT_RATIOS = ("agent/image_gen_provider.py",
                       'VALID_ASPECT_RATIOS: tuple[str, ...] = ("landscape", "square", "portrait")',
                       'DEFAULT_ASPECT_RATIO = "landscape"')
# 비율이 모델에게 보이고 이미지 서비스까지 가는 자리다. 하나라도 바뀌면 그림 규칙이 적은 비율이 그림에 닿지 않을 수 있다.
IMAGE_ASPECT_RATIO_PATH = (
    ("tools/image_generation_tool.py", '"enum": list(VALID_ASPECT_RATIOS)'),
    ("tools/image_generation_tool.py", 'aspect_ratio = args.get("aspect_ratio", DEFAULT_ASPECT_RATIO)'),
    ("tools/image_generation_tool.py", "_dispatch_to_plugin_provider(prompt, aspect_ratio,"),
    ("tools/image_generation_tool.py", 'kwargs: dict[str, Any] = {"prompt": prompt, "aspect_ratio": aspect_ratio}'),
    ("plugins/image_gen/openai-codex/__init__.py", "aspect = resolve_aspect_ratio(aspect_ratio)"),
    ("plugins/image_gen/openai-codex/__init__.py", "size = size_for(aspect)"),
)

# 실행기 중계가 플러그인 도구 호출에서 값 표식 `_fos_credential` 을 받는 길이다(fos-assistant docs/features/platform/user-secret-store/design.md 의 「Hermes 에 기대는 것」).
# `test_connector_credential_contract.py` 가 Hermes 소스에서 본다. 하나라도 바뀌면 로컬 플러그인 도구가 표식 없음으로 실패하거나 Hermes 가 호출 전에 거절한다.
CONNECTOR_CREDENTIAL_POINTS = {
    # `pre_tool_call` 의 `modify` 가 원래 인자 뒤에 병합된다.
    "modify_merge": ("hermes_cli/plugins.py", "**partial}"),
    # `tool_call` 중계는 실제 도구로 hook 을 다시 부르며 다시 판정한다. 안쪽 인자에 `modify` 가 합쳐진다.
    "bridge_hook": ("tools/calls.py", "skip_pre_tool_call_hook=False, skip_tool_request_middleware=False,"),
    # 도구 실행은 hook 이 바꾼 인자로 인자 검사를 받는다.
    "dispatch_checks": ("tools/registry.py", "refusal, unknown, valid = check_tool_args(entry, args)"),
    # 비내장 도구는 루트 `additionalProperties` 가 `false` 일 때만 선언하지 않은 인자를 거절한다. 실행기 중계가 그 칸을 지운다.
    "closed_schema": ("tools/arg_validation.py", 'params.get("additionalProperties") is not False'),
    # 비내장 도구는 모르는 인자 경고를 붙이지 않는다. 경고는 내장 도구의 닫힌 인자 목록에만 붙는다.
    "builtin_only_warning": ("tools/arg_validation.py", "if entry is None or not registry.is_builtin(entry):"),
    # MCP 도구 인자를 그대로 서버에 보낸다.
    "mcp_args": ("tools/mcp/handlers.py", "_call_tool_answering_input(server.session, server_name, tool_name, args,"),
    "mcp_args_sent": ("tools/mcp/handlers.py", "session.call_tool(tool_name, arguments=args,"),
}
# fos-ctx 의 `argument_names.py` 가 플러그인 도구의 인자 이름을 읽는 길이다. `test_argument_names_contract.py` 가 Hermes 소스에서 본다.
# 바뀌면 안내가 붙지 않고 결과만 간다.
ARGUMENT_NAME_POINTS = {
    "registry": ("tools/arg_validation.py", "from tools.registry import ToolEntry, registry, tool_error"),
    "entry": ("tools/registry.py", "def get_entry(self, name: str, *, scope: Optional[str] = None) -> Optional[ToolEntry]:"),
    "parameters": ("tools/arg_validation.py", 'entry.schema.get("parameters")'),
    "open_root": ("tools/arg_validation.py", '_OPEN_ROOT_KEYWORDS = ("anyOf", "oneOf", "allOf", "$ref", "patternProperties")'),
    "hook_args": ("tools/calls.py", 'invoke_hook("transform_tool_result", tool_name=function_name, args=function_args,'),
}
# `handle_function_call` 안에서 hook 이 도구 실행보다 먼저 돈다.
CONNECTOR_CREDENTIAL_ORDER = ("tools/calls.py", "handle_function_call", "_pre_dispatch_guards", "_execute_tool")

# Control Plane 의 MCP 도구 `file_space_read` 가 결과 크기를 맞추며 기대는 지점이다(docs/features/agent/file-space-read/design.md 의 「한 번에 읽는 양」).
# Hermes 는 MCP 결과의 글을 `{"result": 글}` 로 감싼 JSON 으로 만들고, 그 길이가 `mcp_` 도구 기준(50,000자)을 넘으면 앞 1,500자와 저장 경로로 바꾼다.
# Control Plane 은 이 셈대로 잰 결과를 48,000자 아래로 맞춘다. 감싸기나 기준, 길이 비교가 바뀌면 긴 파일 결과가 미리보기로 잘린다.
MCP_RESULT_ENVELOPE = ("tools/mcp/handlers.py", "_render_call_tool_result",
                       'json.dumps({"result": text_result}, ensure_ascii=False)')
MCP_RESULT_LIMIT = ("tools/results.py", "DEFAULT_MCP_RESULT_SIZE_CHARS", 50_000, 'MCP_TOOL_PREFIX: str = "mcp_"',
                    "return min(self.mcp_result_size, self.default_result_size)")
MCP_RESULT_SIZE_CHECK = ("tools/results.py", "maybe_persist_tool_result", "len(content) <= threshold")

# 로컬 실제 검증 스택의 슬롯들이 Codex 로그인 파일 한 벌을 링크로 함께 쓰며 기대는 지점이다(infra/local/README.md 「모델 계정」).
# 로그인 잠금 파일을 정하는 함수와 그것을 부르는 곳이다. auth.json 이 링크면 가리키는 파일 옆의 auth.lock 을 잠근다.
# v0.23.6 까지는 링크 자리의 auth.lock 을 열었고 그것도 같은 파일을 가리키는 링크라, 두 버전이 섞여도 같은 파일을 잠근다.
AUTH_STORE_LOCK = ("hermes_cli/auth_store_paths.py", "store_lock_path", ("hermes_cli/auth.py", "_auth_store_lock"))
# 원자적 저장은 링크를 따라 진짜 파일 자리에 쓰고 링크를 남긴다. 임시 파일도 진짜 파일 옆에 둔다.
ATOMIC_PUBLISH_PATH = ("utils/files.py", "_publish_path")
ATOMIC_WRITE = ("utils/files.py", "_atomic_write", ("mkstemp_beside", "atomic_replace"))

# 로컬 실제 검증 스택이 backend 를 다시 만든 뒤 Hermes 의 MCP 연결이 쉬는 상태로 남았는지 기록으로 읽으며 기대는 문구다(infra/local/stack/mcp-ready.ts 의 fosMcpState).
# 쉬게 두는 기록은 "parking" 을 쓰고, 다시 붙은 기록은 "revived" 를 쓴다.
MCP_PARK_LOGS = (
    "tools/mcp/connection.py",
    (
        "failed initial connection after %d attempts, parking",
        "failed after %d reconnection attempts, parking",
    ),
)
MCP_REVIVE_LOG = ("tools/mcp/connection.py", "MCP server '%s': revived")
# 붙은 기록과 연결 실패 기록이다. 연결해 붙은 줄은 서버 이름 뒤 괄호에 전송 방식(HTTP, stdio)이 온다.
# 스키마 캐시로 붙은 줄은 다른 파일에서 괄호에 lazy 를 쓴다. fosMcpState 는 괄호 안을 가리지 않고 읽는다.
MCP_CONNECT_LOGS = (
    "tools/mcp/manager.py",
    (
        "MCP server '%s' (%s): registered %d tool(s)",
        "Failed to connect to MCP server '%s'",
    ),
)
MCP_LAZY_CONNECT_LOG = ("tools/mcp/handlers.py", "MCP server '%s' (lazy): registered %d tool(s)")

# Control Plane 이 연결마다 목록 변경 알림을 보내며 기대는 지점이다(McpToolListSessions).
# 알림을 받으면 목록을 다시 읽어 같은 이름의 도구도 새 정의로 바꾼다. 재연결은 이미 등록한 도구의 정의를 바꾸지 않는다.
MCP_LIST_CHANGED = ("tools/mcp/connection.py", {
    "_make_message_handler": ("isinstance(payload, globals()['ToolListChangedNotification'])", "self._schedule_tools_refresh()"),
    "_refresh_tools": ("_paginate_full_list(session.list_tools, 'tools', self.name)",
                       "_registration._register_server_tools(self.name, self, self._config)"),
})
MCP_RECONNECT_KEEPS_TOOLS = ("tools/mcp/connection.py", "_register_discovered_tools_if_needed", "if self._registered_tool_names:")
# 알린 뒤 목록을 다시 읽기를 기다리는 시간(60초)이 이 기본 간격보다 짧아야 keepalive 를 알림의 답으로 잘못 보지 않는다.
MCP_KEEPALIVE_SECONDS = ("tools/mcp/models.py", "_DEFAULT_KEEPALIVE_INTERVAL", 180)

# 로컬 실제 검증 스택이 공용 모델 계정의 한도를 auth.json 에서 읽으며 기대는 형식이다(infra/local/model-account/provider-route.ts 의 providerStates).
ACCOUNT_STATUS_VALUES = ("agent/credential_pool/entries.py", {"STATUS_EXHAUSTED": "exhausted", "STATUS_DEAD": "dead"})
ACCOUNT_LIMIT_RECORD = (
    "agent/credential_pool/pool.py",
    "_mark_exhausted",
    {"last_status_at": "time.time()", "last_error_reset_at": "reset_at"},
)
# 위 `reset_at` 을 만드는 함수다. provider 가 알려 준 시각을 쓰고, 일시적 제한으로 본 것은 먼 시각을 버릴 수 있다.
ACCOUNT_LIMIT_RESET_SOURCE = (
    "agent/credential_pool_errors.py", "bench_fields", 'normalized_error.get(\'reset_at\')')
ACCOUNT_LIMIT_FIELDS = (
    "agent/credential_pool/entries.py", "PooledCredential", ("last_status", "last_status_at", "last_error_reset_at"))
ACCOUNT_POOL_WRITE = (
    "hermes_cli/auth.py",
    "write_credential_pool",
    ("_store_section(auth_store, 'credential_pool')", "pool[provider_id] ="),
)
ACCOUNT_RESET_TIME = (
    "agent/credential_pool_timestamps.py",
    "_parse_absolute_timestamp",
    ("agent/credential_pool_errors.py", "_normalize_error_context",
     "parsed_reset_at = _parse_absolute_timestamp(reset_at)"),
)
