# Hermes 계약: 확장 지점

Hermes 를 고치지 않고 기대는 표면(plugin 도구의 이미지 결과, profile 격리, API server, plugin hook, gateway 감독)의 동작을 갖는다.

## 확장 지점

### plugin 도구의 native 이미지 결과

[`PluginContext.register_tool`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/plugins_context.py#L560)은 독립 이름과 toolset, schema, handler를 등록한다.
handler에는 session과 task는 전달하지만 실제 tool call id는 전달하지 않는다.
실제 id는 `pre_tool_call` payload에서 읽고 `action=modify`의 args로 전달한다.

반환은 JSON 문자열이나 bare list가 아닌 `_multimodal=True`, `content` list인 Python dict다.
registry가 dict를 보존하고 executor가 긴 text만 파일로 저장하며 image 파트는 그대로 둔다.
활성 모델의 vision과 tool 이미지 지원이 참이면 tool content list가 유지되고,
Responses adapter가 `image_url`을 native `input_image`로 옮기며 detail을 보존한다.
MCP 서버가 준 이미지의 처리는 [MCP 서버의 tools/call 결과 모양](tool-hooks.md#mcp-서버의-toolscall-결과-모양)에 있다.
이 계약은 `hermes/tests/hermes_contract.py`의 `NATIVE_ATTACHMENT_FUNCTIONS`와 소스 실행 검사가 고정한다.

지원 판정에서 이미지가 빠지면 `text_summary`가 모델에 전달된다. 원본 도구의 요약은
native 사진이 없는 경우 판독 실패를 알리라는 조건문이다. 조회 성공과 실제 모델의 픽셀 판독 성공은 구분한다.
HTTP 실패, timeout, 손상 결과는 JSON `error` 문자열로 반환해야 `_detect_tool_failure`가 실패로 판정한다.
executor의 `tool.completed.is_error`를 Runs API가 `error`로 내보내며 Control Plane이 대화 사건의 `failed`로 전달한다.
Control Plane은 `/v1/runs`의 `_make_run_event_callback`을 사용한다.
이 성공 envelope와 detail이 실제 provider에서 수용되는지는 배포 뒤 왕복으로 검증해야 한다.

Hermes의 `pyproject.toml`은 Pillow 13.0.0을 의존성으로 고정한다. GIF/WebP 변환 helper는
이 Pillow와 공개 Image, ImageOps API를 쓰며 WebP codec 가용성도 따로 확인한다.
PNG 원본, crop과 명시적 축소 개요는 같은 native dict 계약을 쓰되 text와 fallback에서 서로 구분한다.
GIF/WebP는 첫 표시 프레임만 확인하며 움직임과 뒤 프레임은 확인하지 않았다고 안내한다.

`plugins_loader.py`는 같은 plugin을 여러 profile scope가 읽으면 scope마다 다른 directory module 이름을 만들고, reload 때 그 하위 모듈도 지운다.
`_get_plugin_toolset_keys()`는 현재 profile scope에 설치된 plugin의 toolset 이름을 읽는다.
따라서 profile 상대 module의 전역 Semaphore를 프로세스 공유 한도로 사용하지 않는다.
plugin 소유 FIFO는 별도 고정 module 이름에 완성된 객체를 게시해 profile과 reload 사이에 유지한다.
`NATIVE_IMAGE_PLUGIN_LOADER`의 실제 함수를 실행하는 계약 검사가 namespace 분리와 공유 module 보존을 확인한다.
한도는 Python 프로세스별이며 여러 gateway 프로세스의 topology는 운영에서 확인한다.

`fos-ctx`의 서버 권한과 EXIF 표시 좌표, 실패와 반복 조회 한도는
[plugin README](../../plugins/fos-ctx/README.md)의 원본 사진 조회 계약이 갖는다.

### profile 이 곧 사용자 격리 단위다

Hermes 는 profile 마다 아래를 따로 가진다.

- `config.yaml` 과 `.env`
- `SOUL.md` 로 정하는 에이전트 성격
- `memories/`, `skills/`, session 과 메시지 기록

gateway 가 여러 profile 을 함께 돌릴 때 `config.yaml` 안의 `${VAR}` 와 `${env:VAR}` 는 그 profile 의 값에서만 찾는다(`hermes_cli/config_env_refs.py` 의 `_env_ref_lookup`).
다른 profile 의 `.env` 도, 프로세스의 셸 환경 변수도 보지 않는다. 찾지 못하면 `${VAR}` 글자를 그대로 둔다. 전역으로 정한 이름과, 이 묶음 밖에서 읽는 기본 profile 은 프로세스 환경을 본다.

**이 격리는 Hermes 코드 안의 논리 경계다.** 공유 gateway 와 그 자식인 플러그인 MCP 프로세스는 모든 profile 과 같은 OS 계정으로 돌아, 파일 권한이 profile 사이를 막지 않는다.
사용자 요청에서 실행 공간, 플러그인, "내 브라우저" 까지 구간마다 인증 주체와 강제 경계, 경계가 없는 경로는 [`docs/code-architecture.md`](../../../docs/code-architecture.md#사용자별-실행-경계) 의 "사용자별 실행 경계" 가 갖는다.

#### OAuth credential 은 여기서 빠진다

AI credential 이 어디 있고 profile 사이에 무엇을 함께 쓰는지는 이 절과 다음 절이 갖는다. 다른 문서는 요약만 두고 여기를 가리킨다.

`.env` 와 달리 OAuth 는 profile 마다 나뉘지 않는다.
profile 에 해당 로그인이 없으면 루트의 `auth.json` 을 읽는다([`_load_global_auth_store`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/auth.py#L508)). 루트에서 읽은 로그인을 갱신하면 새 토큰도 루트에 쓴다.

자기 로그인이 없는 profile 들은 한 로그인을 함께 쓴다.
그러므로 profile 을 나누는 것만으로 credential 이 나뉘었다고 볼 수 없다.

profile 이 자기 credential 을 가지려면 둘 중 하나가 있어야 한다.

- 자기 `auth.json`. `hermes -p <profile> login` 이 만든다
- 자기 `.env` 안의 provider API key. `API_SERVER_KEY` 는 여기 해당하지 않는다

루트 `auth.json` 을 복사하는 방식은 쓰지 않는다.
복사하면 갱신 토큰이 둘로 나뉘고 한쪽 갱신이 다른 쪽을 무효로 만든다.

지금은 그룹이 구독 하나를 함께 쓰기로 정했다. ADR-002 가 그 결정을 담는다.
그래서 격리를 강제하지 않고, 공유하고 있다는 사실을 데이터와 검사로 드러내기만 한다.

#### 우리가 더하는 것

- 에이전트마다 `credential_scope` 를 적는다. `SHARED_HOUSEHOLD` 는 그룹이 함께 쓰는 AI 계정, `DEDICATED` 는 그 profile 만의 계정이다.
  관리자 API 로 만들 때는 기본값이 없어 만드는 사람이 반드시 고른다. 첫 로그인이 만드는 에이전트는 설정값을 쓰고 기본은 `SHARED_HOUSEHOLD` 다([`docs/features/platform/users/flow.md`](../../../docs/features/platform/users/flow.md)). 에이전트 만들기 화면이 만드는 에이전트는 `SHARED_HOUSEHOLD` 로 적는다.
- 운영 저장소의 검사가 격리 여부를 판정하고, 공유는 명시할 때만 넘어간다.
- profile 마다 `fallback_providers` 를 비워 둔다. 한 사람의 요청이 다른 모델로 넘어가지 않는다.
- Control Plane 은 대화를 시작할 때 사용자가 쓸 수 있는 에이전트에서 profile 이름을 꺼낸다.
  이어지는 요청은 에이전트나 profile 을 바꾸지 못한다.
- 개인 구독 범주는 이 공유의 예외다. 사용자가 넣은 토큰을 그 사용자의 비공개 에이전트 profile `.env` 에만 쓰고, 대시보드 plugin 이 provider 플러그인을 그 profile 의 `plugins/model-providers/<이름>/` 에 복사한다. Hermes 는 profile 마다 이 자리를 짧은 주기로 다시 훑어 provider 플러그인을 적재하므로(`providers/__init__.py` 의 `_scan_home_layer`) gateway 를 다시 띄우지 않는다. 그 플러그인의 설정은 profile `config.yaml` 의 `plugins.entries.<provider 이름>.settings` 에서 매 호출 읽힌다. 쓰기 전에 그 설정으로 Hermes 의 두 사진 판정(`agent/image_routing.py` 의 `decide_image_input_mode`, `_lookup_supports_vision`)을 불러 사진이 다른 provider 로 가지 않는지 본다. 경로와 칸은 [대시보드 plugin README](../../plugins/dashboard-profile-api/README.md) 와 [Claude 구독 설계](../../../docs/features/admin/claude-subscription/design.md) 의 "토큰 반영" 절이 갖는다.

### 겹친 조회가 provider 등록을 지운다

v0.23.5 의 결함이고 v0.23.6 에서 고쳐졌다. 지금은 한 스레드만 플러그인을 읽고 나머지는 최대 10초 기다리며, 기다리다 포기한 쪽은 등록을 바꾸지 않는다([`import_into_layer`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/providers/plugin_reload.py#L199)).

v0.23.5 에서는 두 조회가 같은 플러그인을 동시에 처음 읽으면 늦은 쪽의 빈 결과가 등록을 지웠고, 그 profile 의 실행이 실패했다(2026-12-23 실제 gateway 로 확인). 실행 답은 공통 연결 실패 글(`I couldn't connect to the AI model service`)이다. 처음에는 `Unknown provider` 로 실패했다고 적었지만 v0.23.5 재현의 실행 답에는 그 글이 나오지 않았고, 다른 경로에서 나오는지는 확인하지 못했다. 그 글은 v0.23.6 부터의 실행 답이다([Hermes 를 올릴 때](upgrade.md) 의 실패 글 표).
대시보드 plugin(`provider_loading.py`)과 fos-ctx(`provider_check.py`)는 저장이나 갱신 뒤 등록을 확인하고, 등록이 빠지면 다시 읽힌다.
`hermes/tests/live/claude_subscription/registration.py` 는 실제 gateway 에서 저장과 목록 조회를 겹쳐 돌린다.
같은 프로세스의 조회가 겹치는 칸에서는 대기를 끝낸 조회의 결과를 의도적으로 늦게 반영하고, 먼저 읽은 스레드의 등록이 유지되는지 확인한다.

### API server

gateway 하나가 `/p/<profile>/v1/...` 경로로 여러 profile 을 받는다. 이 방식은 늘 켜져 있고 `gateway.multiplex_profiles: false` 로 끄지 못한다.
설정은 profile `.env` 의 환경 변수로 준다.

| 이름 | 설명 |
| --- | --- |
| `API_SERVER_KEY` | 필수. Bearer 토큰으로 검사한다. 쓸 수 있는 key 가 있으면 API server 가 켜진다([`_api_server`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/config_env.py#L129)) |
| `API_SERVER_HOST` | 기본값은 127.0.0.1 |
| `API_SERVER_PORT` | 기본값은 8642 |
| `API_SERVER_MODEL_NAME` | 기본값은 profile 이름 |

`API_SERVER_ENABLED` 는 설정 화면의 항목으로만 남아 있고 gateway 는 읽지 않는다.
이름이 붙은 profile 의 `API_SERVER_KEY` 는 따로 listener 를 열지 않고 `/p/<profile>/` 의 인증에만 쓴다. 그래서 profile 마다 자기 key 가 필요하다.
다른 profile 의 `run_id` 로 조회하면 404 가 온다. 403 이 아니라 404 인 점이 중요하다. 남의 실행이 있는지조차 알려주지 않는다.

### plugin hook

plugin 은 `~/.hermes/plugins/<이름>/` 에 `plugin.yaml` 과 `__init__.py` 를 두고
`register(ctx)` 에서 도구와 hook 을 등록한다.
hook 목록은 `hermes_cli/plugins.py`의 `VALID_HOOKS`가 갖고, 그중 아래가 우리에게 쓸모 있다.

| hook | 얻는 것 |
| --- | --- |
| `post_llm_call` | 도구 반복을 마치고 답을 얻은 턴에서 한 번 |
| `post_api_request` | 응답을 정규화한 공급자 요청마다 호출한다. `session_id`, `task_id`, `turn_id`, `api_request_id`, `provider`, `api_mode`, `started_at`(epoch 초), `api_duration`(초), `ended_at`(`started_at + api_duration`), `usage`를 준다. `usage` 는 Hermes 가 정규화한 사용량 요약이고 `prompt_tokens` 가 캐시 버킷을 더한 전체 입력, `input_tokens` 가 캐시를 뺀 입력이다. 캐시 읽기를 보고하지 않은 응답도 `cache_read_tokens` 가 0 이다. 응답에 사용량이 없으면 `usage` 가 None 이다(`agent/api_request_hooks.py`, `agent/usage_pricing.py` 의 `normalize_usage`). 한 응답을 받기까지 Hermes 안에서 다시 시도한 시간이 구간에 들 수 있다 |
| `api_request_error` | 분류된 공급자 요청 오류마다 호출한다. `turn_id`, `platform`, `status_code`, 닫힌 분류 `reason`, `retry_count`, `max_retries`, `retryable` 을 준다(`agent/api_request_hooks.py`, `agent/turn_api_error.py`). 내부 전송 재시도의 전체 수는 아니다. fos-ctx 는 이 안전한 칸만 모으고 오류 본문이나 요청은 읽지 않는다 |
| `on_session_end` | 에이전트 턴의 종료. `session_id`, `task_id`, `turn_id`, `platform` 과 `completed`, `failed`, `interrupted` 표시를 준다. 공급자 실패로 끝난 턴은 닫힌 분류 `failure_class` 와 `failure_attempts` 를 준다. 복구하거나 중단한 턴에는 이 두 값이 없다(`agent/turn_finalizer.py`, `agent/turn_observer_lifecycle.py`). fos-ctx 는 오류 훅을 종료 상태와 구분해 진단하며 되돌아보기는 제외한다 |
| `pre_tool_call`, `post_tool_call` | 도구 호출과 소요 시간. `post_tool_call` 은 `tool_name`, `args`, `session_id`, `tool_call_id`, `duration_ms`, `status`(`ok`, `error`, `blocked` 등), `error_type`, `error_message`, `result` 를 넘긴다. `tool_describe` 의 `args` 는 모델이 준 `{"names": [...]}` 그대로다(`tools/calls.py` 의 `_emit_post_tool_call_hook`). 결과로 판정한 실패는 `error_type` 이 늘 `tool_error` 이고 결과의 `error_type` 칸은 버린다. `error_message` 는 결과 JSON 의 `error` 칸이고, 결과가 JSON 으로 읽히지 않으면 일반 실패 표시(`error`)다(`tools/calls.py` 의 `_tool_result_observer_fields`, `agent/display.py` 의 `_detect_tool_failure`). 사건이 없는 코드 실행 안의 호출에도 불리고, 그때 `tool_call_id` 는 빈 글이다. fos-ctx 가 이 값으로 실행 기록을 보낸다([fos-ctx "도구 기록을 보낸다"](../../plugins/fos-ctx/README.md#도구-기록을-보낸다)) |
| `subagent_start`, `subagent_stop` | subagent 실행 경계 |
| `post_compaction` | 요약하거나 옛 도구 결과를 비워 모델이 볼 대화가 바뀐 뒤. `session_id`, `old_session_id`, `kind`, `reason`, 앞뒤 토큰 추정을 준다. 대화 내용은 주지 않는다(`agent/compaction/compaction_events.py`). fos-ctx 가 화면 읽기의 실패와 함께 세어 `_fos_ctx` 의 `context_losses` 로 보낸다 |

**`pre_tool_call` 의 `modify` 는 MCP 도구 인자에도 합쳐진다.** `{**args, **partial}` 로 원래 인자 뒤에 병합하고(`hermes_cli/plugins.py`), `tool_call` 중계는 실제 도구로 hook 을 다시 불러(`tools/calls.py` 의 `skip_pre_tool_call_hook=False`) 안쪽 인자에 합친다. hook 은 도구 실행보다 먼저 돌고, 바뀐 인자로 인자 검사를 받은 뒤 MCP 서버에 그대로 간다(`tools/mcp/handlers.py` 의 `call_tool(tool_name, arguments=args`).
비내장 도구는 루트 `additionalProperties` 가 `false` 일 때만 선언하지 않은 인자를 부르기 전에 거절한다(`tools/arg_validation.py` 의 `_closed_schema_refusal`). 루트에 `anyOf` 같은 열린 조건이 있으면 거절하지 않는다. 모르는 인자 경고는 내장 도구에만 붙는다.
fos-ctx 의 결제 맥락 `_fos_payment` 와 값 표식 `_fos_credential` 이 이 길을 쓴다. 실행기 중계는 도구 목록의 루트 `additionalProperties: false` 를 지워 표식 인자가 거절되지 않게 한다([사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "Hermes 에 기대는 것"). `test_connector_credential_contract.py` 가 소스에서 본다.

Runs API 의 `usage` 는 실행 하나의 합계만 준다.
우리가 쓰는 session 대기열 경로의 `usage` 에는 cache 칸이 없다(`gateway/run_turn_runner.py`, [runs-api](runs-api.md) 의 session 대기열 목록).
LLM 호출마다 모델과 사용량을 구분해야 하면 plugin hook 을 쓴다.

#### 평가의 모델 호출

[`normalize_model_response`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/turn_response_intake.py#L220)와 [`_fire_post_api_request_hook`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/turn_response_intake.py#L116)은 도구 반복 중 공급자가 준 응답마다 실행된다. [`await_child`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/subagents/child_run.py#L1149)는 자식으로도 같은 `run_conversation`을 호출한다. `on_session_end`는 [`finalize_turn`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/turn_finalizer.py#L646)이 일반 턴과 자식 턴을 마칠 때 호출한다. 같은 파일의 `_apply_output_hooks`가 호출하는 `post_llm_call`은 최종 답 하나에 대응한다. 소스 계약 검사는 부모와 자식의 경로 및 한 턴에서 여러 요청 번호가 나오는 모양을 확인한다.

이 hook은 응답을 정규화하는 경로를 관측한다. 별도 보조 호출, 실패한 요청 시도와 정규화 전에 끝난 실행은 이 신호로 셀 수 없다. 답을 끝낸 뒤 도는 되돌아보기(background review)도 같은 session 으로 두 hook 을 부른다. [`detached_fork_origin`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/turn_facade.py#L23)이 그 턴에서만 `background_review` 를 돌려주고, fos-ctx 는 이 값으로 그 턴을 건너뛴다. 스스로 도는 되돌아보기는 [profile 설정으로 끈다](settings-api.md#대화-뒤의-되돌아보기). 평가에 한해 [fos-ctx](../../plugins/fos-ctx/README.md#평가의-모델-호출을-보낸다)가 호출 순번과 종료 수를 보내고, Control Plane 이 시작한 모든 턴의 왕복 시간과 토큰은 [모델 왕복을 보낸다](../../plugins/fos-ctx/README.md#모델-왕복을-보낸다)가 보낸다. 소스 계약 검사는 hook 이 넘기는 칸과, 공급자 응답을 실제 사용량 요약에 넣었을 때의 캐시 읽기 값을 확인한다.

### gateway 는 s6 가 감독한다

컨테이너에서는 기본 profile 의 gateway 하나가 모든 profile 을 받고 s6 가 감독한다.
`systemd` 와 같은 자리이고 컨테이너용으로 훨씬 작다.
이름이 붙은 profile 은 s6 service 자리를 만들기만 하고 개별 gateway 를 자동으로 띄우지 않는다. `gateway.standalone` 인 profile 만 예외다.

`hermes gateway run` 은 gateway 를 s6 에 넘기고, 그 명령은 gateway 가 아니라 컨테이너를 살려 두는 대기 프로세스로 남는다([`_maybe_redirect_run_to_s6_supervision`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/gateway.py#L4733)).
`hermes gateway start`, `stop`, `restart` 도 s6 로 간다. s6 밖에서 돌리려면 `gateway run --no-supervise` 를 쓴다.

상태 확인과 다시 시작 같은 운영 명령은 비공개 저장소 `fos-home-infra` 가 갖는다.

재시작 감지는 gateway 가 다시 뜰 때 새 pid 로 뜬다는 것과, 대시보드 plugin 이 같은 컨테이너의 같은 pid 공간에서 그 pid 를 읽는다는 것에 기댄다([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)).
plugin 은 기본 root 의 `gateway.pid` 를 정리 없는 `get_running_pid` 로 읽고 `/proc` 의 시작 시각을 답한다. pid 를 그대로 둔 채 다시 읽는 방식의 재시작으로 바뀌면 기동 시각이 바뀌지 않아 재시작 대기가 풀리지 않는다. Hermes 를 올릴 때 이 두 가지를 다시 본다. 기동 시각은 Hermes 컨테이너 커널의 시계이고 Control Plane 의 대기 시각과 비교하므로, 두 시계가 맞는다는 것(같은 호스트나 시간 동기화)도 전제다.

컨테이너가 다시 뜰 때 gateway 를 함께 띄울지는 저장된 `desired_state` 가 정한다([`reconcile_profile_gateways`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/container_boot.py#L89)).
한 번 켜 두면 `running` 이 남아 다음 기동에서 자동으로 뜨며, 일부러 멈춘 gateway 는 멈춘 채로 남는다.
이름이 붙은 profile 에 `running` 이 남아 있으면 그 profile 대신 기본 profile 의 gateway 가 뜬다.
