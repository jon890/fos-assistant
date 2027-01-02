"""Control Plane MCP 호출 인자에 run 맥락 `_fos_ctx` 를 덮어쓰고 HMAC 으로 서명한다.

Control Plane 의 `agent_*` 도구는 이 값으로 부모 실행을 찾는다. 계약의 정본은 fos-assistant
`hermes/plugins/fos-ctx/README.md` 의 「`_fos_ctx` 계약」 이고, 이 파일은 그 계약을 그대로 따른다.

- key 는 그 profile 의 MCP 토큰을 SHA-256 한 소문자 16진수 문자열의 UTF-8 바이트다.
  서버는 토큰 원문 대신 이 해시만 저장하므로 같은 key 를 갖는다.
- 서명할 글은 `v1`, 서버 쪽 도구 이름, 루트 session, session, tool_call_id 를 줄바꿈 하나로 잇는다.
  도구 인자는 넣지 않는다. Python 과 Java 의 JSON 직렬화를 글자까지 맞추기 어렵다.

Hermes 는 hook 이 돌려준 `args` 를 원래 인자에 얕게 병합하고 hook 의 키가 뒤에 온다.
그래서 모델이 같은 키를 넣어도 이 값이 이긴다. hook 이 `None` 을 돌려주면 서명 없이 나가고,
hook 이 예외를 던지면 호출이 막힌다.

`agent_*` 와 `memory_read`, `artifact_write`, `follow_up_propose`, `memory_remember`,
`list_media_observations`, `record_media_observation`, `content_draft_write`, `content_draft_read`, `content_draft_image`, `content_draft_preview`, `content_draft_save` 는 서명하지 못하면 막는다.
서버도 서명 없는 호출을 거절하지만, 여기서 막으면 모델이 받는 오류가 원인을 말한다.
그 밖의 Control Plane 도구는 서명할 수 있으면 붙이고 없으면 원래 인자 그대로 보낸다.

## 자식 session 등록

`delegate_task` 의 자식은 부모 run 이 끝난 뒤에도 백그라운드로 돌 수 있다.
그때 Control Plane 은 자식의 MCP 호출에서 요청자를 부모 run 으로 찾지 못하므로,
자식을 만드는 순간 `subagent_start` hook 이 Control Plane 에 자식 session 의 부모와 루트를 등록한다.

- Hermes 는 자식을 만드는 `_build_children` 안에서 부모 스레드로 이 hook 을 동기로 부른다.
  그래서 등록은 자식의 첫 도구 호출보다 먼저 끝난다
- 주소는 환경 변수 `FOS_CTX_SUBAGENT_URL` 이 갖는다. 없으면 등록하지 않는다
- 서명 key 는 `_fos_ctx` 와 같다. 서명할 글은 `v1-subagent`, 부모의 루트 session, 부모 session,
  자식 session 을 줄바꿈 하나로 잇는다. 인증 헤더는 MCP 와 같은 profile 토큰이다
- 제한 시간 `REGISTER_TIMEOUT` 초로 부르고, 연결 실패와 5xx 에만 한 번 더 부른다
- 실패하면 로그만 남긴다. 예외를 내지 않는다. 등록이 없는 자식의 호출은 Control Plane 이 거절한다
- 토큰, 서명, 본문은 로그에 남기지 않는다
- 등록 본문에 `reports_stop: true` 와 hook 이 받은 `child_goal` 을 넣는다. 아래 끝 소식을 보낸다는 표시다

자식이 끝나면 `subagent_stop` hook 이 같은 Control Plane 에 끝 소식(상태와 결과 글)을 보낸다.
Control Plane 은 그 결과로 부모 대화의 다음 답을 연다(fos-assistant ADR-20261117 / native-delegation-wake).

- 주소는 `FOS_CTX_SUBAGENT_URL` 끝에 `/stop` 을 붙인 것이다
- 서명할 글의 첫 줄이 `v1-subagent-stop` 인 것 말고 등록과 같다. 상태와 결과 글은 서명하지 않는다
- 제한 시간과 다시 보내기, 실패 처리, 로그는 등록과 같다. Hermes 는 부모의 마무리 잠금 안에서 이 hook 을 부른다

## 플러그인 정책

profile 디렉터리에 이름 대응 파일 `.fos-connector-tools.json` 이 있으면 그 profile 에서는 플러그인 MCP 도구 호출마다
Control Plane 에 묻고 답대로 한다(fos-assistant ADR-049, ADR-20261204 / connector-binding).
계약의 정본은 fos-assistant `docs/features/connectors/connector-policy/flow.md` 의 「도구 호출 판정」 이고, 이 파일은 그 계약을 그대로 따른다.

대응 파일의 `isolated` 칸이 profile 의 방식을 정한다. 칸이 없으면 참으로 읽는다.

- 옛 설치 profile(`isolated` 가 참): 플러그인마다 만든 전용 profile 이다. Control Plane MCP 가 없고 플러그인 서버만 있다.
  그래서 대응에 없는 `mcp__` 도구와 `execute_code` 를 막는다
- 바인딩 profile(`isolated` 가 거짓): 일반 에이전트의 profile 에 플러그인을 붙인 것이다.
  Control Plane MCP 와 운영자가 넣은 다른 MCP 서버가 함께 있으므로 대응의 서버와 맞는 도구만 묻는다.
  나머지 도구는 대응 파일이 없는 profile 과 같게 둔다. 대응에 그 profile 의 모든 플러그인 서버가 실려 있다는
  대시보드 plugin 의 약속에 기댄다

두 방식에 같이 걸리는 것이다.

- 대응 파일이 없으면 이 절의 처리를 하지 않는다. 일반 에이전트의 도구는 건드리지 않는다
- 대응 파일을 읽지 못하면 `mcp__` 도구와 `execute_code` 를 모두 막는다. Control Plane MCP 의 도구도 막는다.
  옛 설치 profile 일 수 있고, 옛 설치 profile 에는 Control Plane MCP 가 없다. `isolated` 가 boolean 이 아닌 것도 읽지 못한 것이다
- 대응 파일의 서버를 Control Plane MCP 의 접두사보다 먼저 본다. 대응 파일의 서버와 맞는 도구는 등록 이름이
  Control Plane MCP 의 접두사로 시작해도 판정으로 보내고 `_fos_ctx` 를 붙이지 않는다
- 대응 파일의 어느 서버와도 맞지 않는 Control Plane MCP 도구는 위와 같이 `_fos_ctx` 를 붙인다
- 서버는 등록 이름이 `tools` 에 있는 서버를 먼저 고르고, 없을 때만 `prefix` 가 맞는 서버를 고른다.
  `prefix` 가 여럿 맞으면 가장 긴 것을 고른다. 서버 `a` 와 `a__b` 가 함께 있을 때 `a__b` 의 도구가 `a` 로 읽히지 않는다
- session 이나 tool_call_id 가 없으면 막는다
- 주소는 환경 변수 `FOS_CTX_POLICY_URL` 이 갖는다. 주소나 토큰이 없으면 막는다
- 인자는 키를 정렬하고 공백 없이 직렬화한 글로 보내고 그 글을 서명한다. 서명할 글은 `v1-connector-policy`,
  등록 이름, 루트 session, session, tool_call_id, 인자 글의 SHA-256 을 줄바꿈 하나로 잇는다
- 인자 글의 UTF-8 바이트가 `POLICY_ARGS_MAX_BYTES` 를 넘으면 Control Plane 에 보내지 않고 막는다
- 판정 질의가 연결 실패, 시간 초과, 5xx 로 끝나면 같은 요청으로 한 번 더 묻는다. 결제 맥락이 필요한 도구와 이를 구분할 수 없는 옛 대응 파일에서는 한 번만 묻는다. 판정을 받지 못하면 막는다
- 답이 200 의 `allow` 일 때만 통과한다. 200 의 `block` 이고 글이 있으면 그 글로 막고, 그 밖은 정해 둔 글로 막는다
- 막을 때는 늘 비지 않은 글이 든 `block` 을 돌려준다. Hermes 는 글이 없는 `block` 과 `None` 을 통과로 읽는다
- 어떤 예외든 잡아 정해 둔 글로 막는다. 예외를 던지면 본문 일부가 모델에게 간다
- 토큰, 서명, 인자, 응답 본문은 로그에 남기지 않는다

옛 설치 profile 에만 걸리는 것이다.

- `execute_code` 는 막는다. 실행 맥락 없이 도구를 부르는 경로다
- 대응 파일의 어느 서버 `prefix` 와도 맞지 않는 `mcp__` 도구는 막는다

바인딩 profile 에만 걸리는 것이다.

- `execute_code`, 다른 MCP 서버의 도구, 내장 도구는 건드리지 않는다. 관리자가 켠 코드 실행을 플러그인 때문에 끄지 않는다.
  `execute_code` 안에서 부른 플러그인 도구는 hook 에 tool_call_id가 오지 않아 위의 규칙으로 막힌다
- 플러그인 도구의 결과가 글이면 `transform_tool_result` hook 이 `<external-data>` 로 감싼다. 모양은 Control Plane 의
  `ExternalData.wrap` 과 같다. 판정이 막은 호출은 이 hook 에 닿지 않으므로, 여기 닿은 오류 글은 플러그인 서버가 낸 외부 데이터다.
  글이 아닌 결과는 그대로 둔다. 예외는 잡아 None 을 돌려준다. Hermes 는 그때 원래 결과를 그대로 넘기고,
  MCP 결과에 거는 `<untrusted_tool_result>` 감싸기는 남는다

## 도구 판정

플러그인 도구, Control Plane MCP 도구, 첨부 원본 도구가 아닌 호출은 안전 목록(`SAFE_TOOLS`)에 없으면
Control Plane 의 `tool-guard` 경로에 그 session 이 사건 실행 트리인지 묻는다(fos-assistant ADR-20261105 / event-watch).
계약의 정본은 fos-assistant `hermes/plugins/fos-ctx/README.md` 의 「도구 판정」 이다.

- 주소는 `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `tool-guard` 로 바꾼 것이다. 없으면 막는다
- 서명할 글은 `v1-tool-guard`, 등록 이름, 루트 session, session, tool_call_id 를 줄바꿈 하나로 잇는다
- `vision_analyze` 는 이미지가 원격 주소나 data URL 일 때만 안전 목록이다. 로컬 경로면 묻는다
- 안전 목록 가운데 바깥에 닿는 `web_search`, `web_extract`, 원격 이미지의 `vision_analyze` 는 session 마다 처음 한 번 묻고
  허용 답을 그 session 동안 기억한다. 하루 기억 정리 실행에서만 막힌다. 오류와 토큰 없음은 막는다
- session 이 `scheduled-write-judge-` 나 `money-judge-` 로 시작하는 판단 실행이면 안전 목록 도구까지 묻지 않고 막는다
- 안전 목록 밖 호출에 session 이 없으면 권한을 확인할 수 없어 막는다
- session 은 있고 tool_call_id 가 없으면 `code-exec:` 뒤에 무작위 16진수 32자를 붙인 번호로 묻는다. v0.23 의 코드 실행 안의 호출이다
- 200 의 `allow` 만 통과한다. 그 밖과 모든 예외는 막는다

## 승인 관문으로 가는 동작

실행 공간 밖의 위험한 `terminal` 명령과 승인 경로의 `write_file`, `patch`, 비밀값 경로 접근과 모든 `computer_use` 호출을
먼저 막는다. Docker 실행 공간 profile 은 `approvals.mode: off` 로 Hermes 의 사람 승인 대기를 끄고 공간 안의
위험 명령과 승인 경로 쓰기는 Control Plane 도구 판정으로 넘긴다. `approval_guard.py` 가 이 경계를 지킨다.

`skill_manage` 는 막는다. 올린 스킬은 Control Plane 이 쓰고 Hermes 는 읽기만 하는데,
모델이 같은 이름의 로컬 스킬을 만들면 로컬이 먼저 선택되어 올린 스킬이 가려진다.
읽기 전용 마운트로는 이것을 막지 못한다. 근거는 fos-assistant ADR-034 가 갖는다.

## 실행 기록

`post_tool_call` 은 도구마다 걸린 시간과 실패한 도구의 오류를 대기열에 넣고 바로 돌아간다. 데몬 스레드가 모아
Control Plane 의 `/internal/hermes/run-trace` 로 보내고, 실패하면 버린다. 결과는 보내지 않는다.
계약은 README 의 「도구 기록을 보낸다」 가 갖고 구현은 `run_trace.py` 다.

이 plugin 은 profile 마다 `profiles/<이름>/plugins/fos-ctx/` 에 두고 그 profile 에서 켠다.
Hermes 는 plugin 을 HERMES_HOME 마다 따로 읽어, root 에 두면 기본 profile 에만 걸린다.
"""

from __future__ import annotations


from .connector_policy import (
    ARGS_TOO_LARGE_MESSAGE,
    CODE_EXECUTION_MESSAGE,
    CODE_EXECUTION_TOOL,
    CONNECTOR_TOOL_MAP,
    CONTEXT_BLOCK_MESSAGE,
    MCP_PREFIX,
    POLICY_ARGS_MAX_BYTES,
    POLICY_BLOCK_MESSAGE,
    POLICY_TIMEOUT,
    POLICY_URL_ENV,
    PREPARE_UNKNOWN_MESSAGE,
    UNKNOWN_SERVER_MESSAGE,
    _block,
    _connector_server,
    _post_json,
    connector_policy,
    read_tool_map,
)

from .context import (
    CTX_VERSION,
    KEY_NAME,
    MAX_DEPTH,
    GUARD_VERSION,
    POLICY_VERSION,
    REGISTER_VERSION,
    STOP_VERSION,
    _read_token,
    _state_db_path,
    build_context,
    post_compaction,
    logger,
    root_session,
    sign,
    sign_policy,
    sign_subagent,
    sign_subagent_stop,
    sign_tool_guard,
    sign_tool_guard_v2,
    signing_key,
)

from .hooks import (
    BLOCK_MESSAGE,
    DELEGATE_IMAGE_MESSAGE,
    EXTERNAL_DATA_CLOSE,
    EXTERNAL_DATA_NOTICE,
    REQUIRED_PREFIX,
    REQUIRED_TOOLS,
    SKILL_MANAGE_MESSAGE,
    SKILL_MANAGE_TOOL,
    TOOL_PREFIX,
    _control_plane_context,
    _delegate_images_allowed,
    _remote_images_only,
    event_guard,
    pre_tool_call,
    transform_tool_result,
    wrap_external_data,
)

from .handoff import (  # noqa: F401 - 계약 테스트가 plugin 에서 꺼내 쓴다
    HANDOFF_VERSION,
    LOGIN_CARD_RESULT,
    RELOGGED_RESULT,
    handoff_of,
    report_handoff,
    sign_handoff,
)
from .generated_image import (  # noqa: F401 - 계약 테스트가 plugin 에서 꺼내 쓴다
    TITLE_PREFIX,
    publish as publish_generated_image,
    sign_generated_image,
    split_title,
    strip_title,
)
from .approval_guard import (
    APPROVAL_WRITE_MESSAGE,
    COMPUTER_USE_MESSAGE,
    DANGEROUS_COMMAND_MESSAGE,
    approval_guard,
)
from .tool_guard import (
    CODE_EXEC_CALL_PREFIX,
    GUARD_BLOCK_MESSAGE,
    GUARD_PATH,
    NO_TOOLS_MESSAGE,
    NO_TOOLS_SESSION_PREFIXES,
    OUTWARD_CALL_PREFIX,
    OUTWARD_TOOLS,
    SAFE_TOOLS,
    SHELL_ARGS_MAX_BYTES,
    SHELL_TOOLS,
    VISION_TOOL,
    guard_url,
    is_safe,
    shell_args,
    tool_guard,
)

from .subagent import (
    REGISTER_TIMEOUT,
    REGISTER_URL_ENV,
    STOP_PATH,
    _deliver,
    _post,
    build_registration,
    build_stop,
    stop_url,
    subagent_start,
    subagent_stop,
)




from .stdout_log import ensure_stdout_log_policy
from .model_calls import on_session_end, post_api_request
from .model_diagnostics import api_request_error
from .run_trace import (
    TRACE_PATH,
    build_tool_record,
    post_tool_call,
    sign_trace,
    trace_url,
)

from .provider_check import watch as watch_provider_checks
from .attachment_inspect import TOOL as INSPECT_TOOL, SCHEMA as INSPECT_SCHEMA, handle as inspect_attachment
from .product_page import (TOOL as PRODUCT_PAGE_TOOL, TOOLSET as PRODUCT_PAGE_TOOLSET, SCHEMA as PRODUCT_PAGE_SCHEMA,
                           handle as read_product_page)


def register(ctx):
    ensure_stdout_log_policy()
    watch_provider_checks(ctx)
    ctx.register_tool(name=INSPECT_TOOL, toolset="fos-attachments", schema=INSPECT_SCHEMA,
                      handler=inspect_attachment)
    ctx.register_tool(name=PRODUCT_PAGE_TOOL, toolset=PRODUCT_PAGE_TOOLSET, schema=PRODUCT_PAGE_SCHEMA,
                      handler=read_product_page, is_async=True)
    ctx.register_hook("pre_tool_call", pre_tool_call)
    ctx.register_hook("subagent_start", subagent_start)
    ctx.register_hook("subagent_stop", subagent_stop)
    ctx.register_hook("transform_tool_result", transform_tool_result)
    ctx.register_hook("post_tool_call", post_tool_call)
    ctx.register_hook("post_api_request", post_api_request)
    ctx.register_hook("api_request_error", api_request_error)
    ctx.register_hook("on_session_end", on_session_end)
    ctx.register_hook("post_compaction", post_compaction)
    logger.info("fos-ctx: Control Plane MCP 호출에 _fos_ctx 를 서명해 붙이고 skill_manage 를 막고 자식 session 을 등록하고 끝 소식을 보내고 "
                "플러그인 도구와 안전 목록 밖의 도구 호출을 Control Plane 에 묻고 바인딩 profile 의 플러그인 도구 결과를 감싸고 "
                "도구마다 걸린 시간과 실패한 도구의 오류를 실행 기록으로 보낸다")
