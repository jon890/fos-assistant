# Hermes 계약: 확장 지점

Hermes 를 고치지 않고 기대는 표면(plugin 도구의 이미지 결과, profile 격리, API server, plugin hook, gateway 감독)의 동작을 갖는다.

## 확장 지점

### plugin 도구의 native 이미지 결과

고정 v2026.9.24의 공식 `PluginContext.register_tool`은 독립 이름과 toolset, schema, handler를 등록한다.
handler에는 session과 task는 전달하지만 실제 tool call id는 전달하지 않는다.
실제 id는 `pre_tool_call` payload에서 읽고 `action=modify`의 args로 전달한다.
등록 계약은 [공식 plugins.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins.py)에 있다.

반환은 JSON 문자열이나 bare list가 아닌 `_multimodal=True`, `content` list인 Python dict다.
registry가 dict를 보존하고 executor가 긴 text만 spill하며 image 파트는 그대로 둔다.
활성 모델의 vision과 tool 이미지 지원이 참이면 tool content list가 유지되고,
Responses adapter가 `image_url`을 native `input_image`로 옮기며 detail을 보존한다.
v2026.9.24 에서는 MCP ImageContent 가 MEDIA 글로 바뀌어 이 native 경로를 대신하지 못했다. v0.23.2 의 처리는 [MCP 서버의 tools/call 결과 모양](tool-hooks.md#mcp-서버의-toolscall-결과-모양)에 있다.
이 계약은 `hermes/tests/hermes_contract.py`의 `NATIVE_ATTACHMENT_FUNCTIONS`와 소스 실행 검사가 고정한다.

지원 판정에서 이미지가 빠지면 `text_summary`가 모델에 전달된다. 원본 도구의 요약은
native 사진이 없는 경우 판독 실패를 알리라는 조건문이다. 조회 성공과 실제 모델의 픽셀 판독 성공은 구분한다.
HTTP 실패·timeout·손상 결과는 JSON `error` 문자열로 반환해야 `_detect_tool_failure`가 실패로 판정한다.
executor의 `tool.completed.is_error`를 Runs API가 `error`로 내보내며 Control Plane이 대화 사건의 `failed`로 전달한다.
Control Plane은 `/v1/runs`의 `_make_run_event_callback`을 사용한다. 별도 session streaming의
`_tool_progress`는 kwargs를 버리므로 그 경로에서는 같은 실패 사건을 보장하지 않는다.
이 성공 envelope와 detail이 실제 provider에서 수용되는지는 배포 뒤 왕복으로 검증해야 한다.

고정 core의 `pyproject.toml`은 Pillow 13.0.0을 이미 의존성으로 고정한다. GIF/WebP 변환 helper는
이 Pillow와 공개 Image·ImageOps API를 쓰며 WebP codec 가용성도 따로 확인한다.
PNG 원본·crop과 명시적 축소 개요는 같은 native dict 계약을 쓰되 text와 fallback에서 서로 구분한다.
GIF/WebP는 첫 표시 프레임만 확인하며 움직임과 뒤 프레임은 확인하지 않았다고 안내한다.

`plugins_loader.py`는 profile scope마다 다른 directory module 이름을 만들고 reload 때 그 하위 모듈도 지운다.
`_get_plugin_toolset_keys()`는 현재 profile scope에 설치된 plugin의 toolset 이름을 읽는다.
따라서 profile 상대 module의 전역 Semaphore를 프로세스 공유 한도로 사용하지 않는다.
plugin 소유 FIFO는 별도 고정 module 이름에 완성된 객체를 게시해 profile과 reload 사이에 유지한다.
`NATIVE_IMAGE_PLUGIN_LOADER`의 실제 함수를 실행하는 계약 검사가 namespace 분리와 공유 module 보존을 확인한다.
한도는 Python 프로세스별이며 여러 gateway 프로세스의 topology는 운영에서 확인한다.

`fos-ctx`의 서버 권한과 EXIF 표시 좌표, 실패·반복 조회 한도는
[plugin README](../../plugins/fos-ctx/README.md)의 원본 사진 조회 계약이 갖는다.

| 문서 | 내용 |
| --- | --- |
| [Runs API](runs-api.md) | 실행 요청, 조회 응답과 사건의 모양 |
| [동시 실행](concurrency.md) | profile 접두와 실행 한도, thread pool |
| [도구와 스킬](settings-api.md) | 도구 설정, Control Plane MCP(`fos-assistant`) 와 스킬 연결 |
| [스킬](skills.md) | 스킬을 profile 에 붙이는 방법과 올린 스킬의 계약 |
| [profile 생성](profile-provisioning.md) | profile 관리 API 와 생성 계약 |
| [위임](delegation.md) | 내장 delegation 과 Control Plane 도구 위임 |
| [`_fos_ctx` 와 session 등록](../../plugins/fos-ctx/README.md) | MCP 호출에 실행을 잇는 서명과 하위 에이전트 session 등록 |
| [도구 hook 과 승인](tool-hooks.md) | `pre_tool_call` 로 MCP 도구를 막을 때의 계약, 등록 이름, 내장 승인 |
| [실행 공간](sandbox.md) | 셸과 파일 도구를 profile 마다 docker 컨테이너에서 돌리는 계약과 측정 |
| [MCP 프로세스의 환경 값](mcp-connectors.md) | MCP 프로세스에 사용자별 환경 값을 전달하는 계약 |
| [버전 변경과 실측](upgrade.md) | provider 교체의 계약 시험 범위, 버전별 계약 차이와 확인 결과 |


NousResearch 의 Hermes Agent 를 Agent Runtime 으로 쓴다.
이 문서는 core 를 수정하지 않고 쓸 수 있는 확장 지점을 정리한다.
그 확장 지점에 설치하는 plugin 과 profile 틀은 이 저장소의 [`hermes/`](../..) 에 있다. 배치는 [`hermes/docs/code-architecture.md`](../code-architecture.md) 의 "디렉터리 배치와 배포 순서" 가, 설치 묶음과 운영 값은 [`hermes/README.md`](../../README.md) 가 갖는다.
운영값과 실행 절차는 비공개 저장소 `fos-home-infra` 에 둔다.
버전이 붙은 설명은 그 버전에서 확인한 계약이다.
2026-09-28 조사로 확인한 버전 차이는 ["버전을 올릴 때 달라지는 계약"](upgrade.md#버전을-올릴-때-달라지는-계약) 에 모았다.

### profile 이 곧 사용자 격리 단위다

Hermes 는 profile 마다 아래를 따로 가진다.

- `config.yaml` 과 `.env`
- `SOUL.md` 로 정하는 에이전트 성격
- `memories/`, `skills/`, session 과 메시지 기록

`config.yaml` 안의 `${VAR}` 는 그 profile 의 `.env` 에서만 값을 찾는다.
셸 환경 변수도, 다른 profile 의 `.env` 도 보지 않는다.

**이 격리는 Hermes 코드 안의 논리 경계다.** 공유 gateway 와 그 자식인 플러그인 MCP 프로세스는 모든 profile 과 같은 OS 계정으로 돌아, 파일 권한이 profile 사이를 막지 않는다.
사용자 요청에서 실행 공간, 플러그인, "내 브라우저" 까지 구간마다 인증 주체와 강제 경계, 경계가 없는 경로는 [`docs/code-architecture.md`](../../../docs/code-architecture.md#사용자별-실행-경계) 의 "사용자별 실행 경계" 가 갖는다.

#### OAuth credential 은 여기서 빠진다

AI credential 이 어디 있고 profile 사이에 무엇을 함께 쓰는지는 이 절과 다음 절이 갖는다. 다른 문서는 요약만 두고 여기를 가리킨다.

`.env` 와 달리 OAuth 는 profile 로 갈리지 않는다.
profile 에 `auth.json` 이 없으면 루트의 `~/.hermes/auth.json` 을 읽는다.
v0.21.0 의 `tui_gateway/methods_profiles.py` 주석이 그것을 말한다.

> profile reads fall back to the global store, and token refreshes write THROUGH to it

자기 `auth.json` 이 없는 profile 들은 한 로그인을 함께 쓴다.
그러므로 profile 을 나누는 것만으로 credential 이 갈렸다고 볼 수 없다.

profile 이 자기 credential 을 가지려면 둘 중 하나가 있어야 한다.

- 자기 `auth.json`. `hermes -p <profile> login` 이 만든다
- 자기 `.env` 안의 provider API key. `API_SERVER_KEY` 는 여기 해당하지 않는다

루트 `auth.json` 을 복사하는 방식은 쓰지 않는다.
Hermes 주석에 따르면 복사하면 갱신 토큰이 둘로 갈라지고 한쪽 갱신이 다른 쪽을 무효로 만든다.

지금은 그룹이 구독 하나를 함께 쓰기로 정했다. ADR-002 가 그 결정을 담는다.
그래서 격리를 강제하지 않고, 공유하고 있다는 사실을 데이터와 검사로 드러내기만 한다.

#### 우리가 더하는 것

- 에이전트마다 `credential_scope` 를 적는다. `SHARED_HOUSEHOLD` 는 그룹이 함께 쓰는 AI 계정, `DEDICATED` 는 그 profile 만의 계정이다.
  관리자 API 로 만들 때는 기본값이 없어 만드는 사람이 반드시 고른다. 첫 로그인이 만드는 에이전트는 설정값을 쓰고 기본은 `SHARED_HOUSEHOLD` 다([`docs/features/platform/users/flow.md`](../../../docs/features/platform/users/flow.md)). 에이전트 만들기 화면이 만드는 에이전트는 `SHARED_HOUSEHOLD` 로 적는다.
- 운영 저장소의 검사가 격리 여부를 판정하고, 공유는 명시할 때만 넘어간다.
- profile 마다 `fallback_providers` 를 비워 둔다. 한 사람의 요청이 다른 모델로 넘어가지 않는다.
- Control Plane 은 대화를 시작할 때 사용자가 쓸 수 있는 에이전트에서 profile 이름을 꺼낸다.
  이어지는 요청은 에이전트나 profile 을 바꾸지 못한다.
- 개인 구독 범주는 이 공유의 예외다. 사용자가 넣은 토큰을 그 사용자의 비공개 에이전트 profile `.env` 에만 쓰고, 대시보드 plugin 이 provider 플러그인을 그 profile 의 `plugins/model-providers/<이름>/` 에 복사한다. v0.23.5 는 profile 마다 이 자리를 짧은 주기로 다시 훑어 provider 플러그인을 적재하므로(`providers/__init__.py` 의 `_scan_home_layer`) gateway 를 다시 띄우지 않는다. 다만 조회가 겹치면 등록을 잃을 수 있다(아래 "겹친 조회가 provider 등록을 지운다"). 그 플러그인의 설정은 profile `config.yaml` 의 `plugins.entries.<provider 이름>.settings` 에서 매 호출 읽힌다. 쓰기 전에 그 설정으로 Hermes 의 두 사진 판정(`agent/image_routing.py` 의 `decide_image_input_mode`, `_lookup_supports_vision`)을 불러 사진이 다른 provider 로 가지 않는지 본다. 경로와 칸은 [대시보드 plugin README](../../plugins/dashboard-profile-api/README.md) 와 [Claude 구독 설계](../../../docs/features/admin/claude-subscription/design.md) 의 "토큰 반영" 절이 갖는다.

### 겹친 조회가 provider 등록을 지운다

v0.23.5 의 실제 gateway 로 확인했다(2026-12-23).

- `providers/plugin_reload.py` 의 `import_into_layer` 에는 잠금이 없다. 스레드 둘이 같은 플러그인을 처음, 또는 바뀐 뒤 처음 읽으면 늦은 쪽은 모듈이 이미 있는 것만 보고 빈 결과를 만든다. 그 빈 결과가 나중에 반영되면 앞선 등록을 지운다
- 지운 뒤에도 "이 파일들은 읽었다" 는 지문이 남아 다시 읽지 않는다. 그 profile 의 실행은 `Unknown provider` 로 실패한다
- `GET /api/model/options` 의 `authenticated` 는 등록을 잃어도 참이고, `source` 와 `is_user_defined` 는 정상일 때도 잃은 것처럼 나온다. 등록 여부는 gateway 안에서 `providers.provider_source` 로만 볼 수 있었다
- 다시 읽히려면 `plugins/model-providers/` 폴더와 플러그인 파일의 시각이 둘 다 바뀌어야 한다. 폴더째 새 시각의 사본으로 바꾸면 된다. `shutil.copytree` 의 기본값은 파일 시각을 보존해 다시 읽히지 않는다
- 바꾸는 동안에도 조회가 겹치면 다시 잃을 수 있다. Hermes 는 폴더 시각이 2초 넘게 묵을 때까지 1초마다 다시 훑으므로, 그 뒤에도 등록이 남아 있는지 봐야 한다
- 폴더 시각이 묵은 뒤에도 잃을 수 있다. 컴퓨터가 바쁘면 먼저 시작한 조회가 몇 초 뒤에 끝나면서 빈 결과를 반영한다. 등록된 것을 본 뒤에도 간격을 두고 다시 봐야 한다
- 실행 중인 대화는 `<root>/runtime/provider-plugins` 의 고정 사본에서 코드를 읽어, 등록이 남아 있으면 폴더를 바꿔도 끝까지 답했다. 모델을 여러 번 부르는 대화 도중 등록이 사라지면 다음 호출이 실패할 수 있다
- 실행을 시작하는 도중 등록이 사라지면 공통 연결 실패 글 대신 `OpenAI.__init__() got an unexpected keyword argument 'command'` 로 끝나기도 한다. 다른 모델이 답하지는 않는다
- gateway 를 다시 띄우기만 해도 잃는다. 뜰 때 플러그인을 처음 읽는 조회가 겹치기 때문이다. 토큰을 저장한 profile 5개를 두고 4번 다시 띄우며 profile 마다 모델 목록 조회 둘을 겹쳤더니 20건 가운데 8건이 잃었고, 약 35초 뒤에도 돌아오지 않았다. 겹치는 조회가 없으면 3번 모두 잃지 않았다

대시보드 plugin 은 토큰을 저장할 때와 gateway 가 새로 뜬 것을 볼 때 확인한다. 대시보드 plugin 과 fos-ctx 가 이 확인과 다시 읽히기를 맡는다([fos-ctx README](../../plugins/fos-ctx/README.md) 의 "provider 등록 확인에 답한다"). `hermes/tests/claude_subscription_live/registration.py` 가 실제 gateway 로 다시 재는 검사다. Hermes 가 이 겹침을 고치면 확인을 없앨 수 있다.

### API server

profile 마다 API server 를 열 수 있다.
설정은 `config.yaml` 이 아니라 profile `.env` 의 환경 변수로 준다.

| 이름 | 설명 |
| --- | --- |
| `API_SERVER_ENABLED` | 기본값은 false |
| `API_SERVER_HOST` | 기본값은 127.0.0.1 |
| `API_SERVER_PORT` | 기본값은 8642 |
| `API_SERVER_KEY` | 필수. Bearer 토큰으로 검사한다 |
| `API_SERVER_MODEL_NAME` | 기본값은 profile 이름 |

`gateway.multiplex_profiles` 를 켜면 한 서버가 `/p/<profile>/v1/...` 경로로 여러 profile 을 받는다.
profile 마다 자기 `API_SERVER_KEY` 가 필요하고, 다른 profile 의 `run_id` 로 조회하면 404 가 온다.
403 이 아니라 404 인 점이 중요하다. 남의 실행이 있는지조차 알려주지 않는다.

### plugin hook

plugin 은 `~/.hermes/plugins/<이름>/` 에 `plugin.yaml` 과 `__init__.py` 를 두고
`register(ctx)` 에서 도구와 hook 을 등록한다.
hook 목록은 `hermes_cli/plugins.py`의 `VALID_HOOKS`가 갖고, 그중 아래가 우리에게 쓸모 있다.

| hook | 얻는 것 |
| --- | --- |
| `post_llm_call` | 도구 반복을 마치고 답을 얻은 턴에서 한 번 |
| `post_api_request` | 응답을 정규화한 공급자 요청마다 호출한다. `session_id`, `task_id`, `turn_id`, `api_request_id`, `provider`, `api_mode`, `started_at`(epoch 초), `api_duration`(초), `ended_at`(`started_at + api_duration`), `usage`를 준다. `usage` 는 Hermes 가 정규화한 사용량 요약이고 `prompt_tokens` 가 캐시 버킷을 더한 전체 입력, `input_tokens` 가 캐시를 뺀 입력이다. 캐시 읽기를 보고하지 않은 응답도 `cache_read_tokens` 가 0 이다. 응답에 사용량이 없으면 `usage` 가 None 이다(v0.23.5 `agent/api_request_hooks.py`, `agent/usage_pricing.py` 의 `normalize_usage`). 한 응답을 받기까지 Hermes 안에서 다시 시도한 시간이 구간에 들 수 있다 |
| `on_session_end` | 에이전트 턴의 종료. `session_id`, `task_id`, `turn_id`와 완료, 실패, 중단 표시를 준다 |
| `pre_tool_call`, `post_tool_call` | 도구 호출과 소요 시간. `post_tool_call` 은 `tool_name`, `args`, `session_id`, `tool_call_id`, `duration_ms`, `status`(`ok`, `error`, `blocked` 등), `error_type`, `error_message`, `result` 를 넘긴다. `tool_describe` 의 `args` 는 모델이 준 `{"names": [...]}` 그대로다(v0.23.5 `model_tools.py` 의 `_emit_post_tool_call_hook`). 결과로 판정한 실패는 `error_type` 이 늘 `tool_error` 이고 결과의 `error_type` 칸은 버린다. `error_message` 는 결과 JSON 의 `error` 칸이고, 결과가 JSON 으로 읽히지 않으면 일반 실패 표시(`error`)다(v0.23.2 `model_tools._tool_result_observer_fields`, `agent/display.py` 의 `_detect_tool_failure`). 사건이 없는 코드 실행 안의 호출에도 불리고, 그때 `tool_call_id` 는 빈 글이다. fos-ctx 가 이 값으로 실행 기록을 보낸다([fos-ctx "도구 기록을 보낸다"](../../plugins/fos-ctx/README.md#도구-기록을-보낸다)) |
| `subagent_start`, `subagent_stop` | subagent 실행 경계 |
| `post_compaction` | 요약하거나 옛 도구 결과를 비워 모델이 볼 대화가 바뀐 뒤. `session_id`, `old_session_id`, `kind`, `reason`, 앞뒤 토큰 추정을 준다. 대화 내용은 주지 않는다(v0.23.5 `agent/compaction_events.py`). fos-ctx 가 횟수를 세어 `_fos_ctx` 의 `compactions` 로 보낸다 |

**`pre_tool_call` 의 `modify` 는 MCP 도구 인자에도 합쳐진다(v0.23.5).** `{**args, **partial}` 로 원래 인자 뒤에 병합하고(`hermes_cli/plugins.py`), `tool_call` 중계는 실제 도구로 hook 을 다시 불러(`model_tools.py` 의 `skip_pre_tool_call_hook=False`) 안쪽 인자에 합친다. hook 은 도구 실행보다 먼저 돌고, 바뀐 인자로 인자 검사를 받은 뒤 MCP 서버에 그대로 간다(`tools/mcp_tool_handlers.py` 의 `call_tool(tool_name, arguments=args`).
비내장 도구는 루트 `additionalProperties` 가 `false` 일 때만 선언하지 않은 인자를 부르기 전에 거절하고(`tools/arg_validation.py` 의 `_closed_schema_refusal`), 모르는 인자 경고는 내장 도구에만 붙는다.
fos-ctx 의 결제 맥락 `_fos_payment` 와 값 표식 `_fos_credential` 이 이 길을 쓴다. 실행기 중계는 도구 목록의 루트 `additionalProperties: false` 를 지워 표식 인자가 거절되지 않게 한다([사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "Hermes 에 기대는 것"). `test_connector_credential_contract.py` 가 소스에서 본다.

Runs API 의 `usage` 는 실행 하나의 합계만 준다.
v0.21.0 과 v0.21.3 은 cached token 을 내보내지 않지만 v0.21.5 는 cache 칸을 더한다. v0.23.2 부터의 session 대기열 경로는 다시 빼고 보낸다([runs-api](runs-api.md) 의 session 대기열 목록).
LLM 호출마다 모델과 사용량을 구분해야 하면 plugin hook 을 쓴다.

#### 평가의 모델 호출

v0.23.5의 [`normalize_model_response`와 `_fire_post_api_request_hook`](https://github.com/NousResearch/hermes-agent/blob/v0.23.5/agent/turn_response_intake.py)은 도구 반복 중 공급자가 준 응답마다 실행된다. [`_ChildRun.await_child`](https://github.com/NousResearch/hermes-agent/blob/v0.23.5/tools/delegate_tool_child_run.py)는 자식으로도 같은 `run_conversation`을 호출한다. `on_session_end`는 [`finalize_turn`](https://github.com/NousResearch/hermes-agent/blob/v0.23.5/agent/turn_finalizer.py)이 일반 턴과 자식 턴을 마칠 때 호출한다. 같은 파일의 `_apply_output_hooks`가 호출하는 `post_llm_call`은 최종 답 하나에 대응한다. 소스 계약 검사는 부모와 자식의 경로 및 한 턴에서 여러 요청 번호가 나오는 모양을 확인한다.

이 hook은 응답을 정규화하는 경로를 관측한다. 별도 보조 호출, 실패한 요청 시도와 정규화 전에 끝난 실행은 이 신호로 셀 수 없다. 평가에 한해 [fos-ctx](../../plugins/fos-ctx/README.md#평가의-모델-호출을-보낸다)가 호출 순번과 종료 수를 보내고, Control Plane 이 시작한 모든 턴의 왕복 시간과 토큰은 [모델 왕복을 보낸다](../../plugins/fos-ctx/README.md#모델-왕복을-보낸다)가 보낸다. 소스 계약 검사는 hook 이 넘기는 칸과, 공급자 응답을 실제 사용량 요약에 넣었을 때의 캐시 읽기 값을 확인한다.

### gateway 는 s6 가 감독한다

아래는 v0.21.0 과 v0.21.3 의 동작이다.
v0.21.4 이후의 host singleton 과 multiplex 정책은 ["연동에 영향을 주는 변경"](upgrade.md#연동에-영향을-주는-변경) 의 "v0.21.4 이후 gateway" 줄이 갖는다.

이 컨테이너는 listener 주인의 gateway 하나를 돌리고 s6 가 감독한다.
이름이 붙은 profile 은 s6 service 자리를 만들기만 하며, 개별 gateway 를 자동으로 띄우지 않는다.
`systemd` 와 같은 자리이고 컨테이너용으로 훨씬 작다.

`hermes gateway run` 은 s6 에 넘기고 스스로 끝난다.
그래서 이 명령의 종료를 gateway 가 죽은 것으로 읽으면 안 된다.

상태 확인과 다시 시작 같은 운영 명령은 비공개 저장소 `fos-home-infra` 가 갖는다.

재시작 감지는 gateway 가 다시 뜰 때 새 pid 로 뜬다는 것과, 대시보드 plugin 이 같은 컨테이너의 같은 pid 공간에서 그 pid 를 읽는다는 것에 기댄다([ADR-20261204 / connector-apply](../../../docs/adr/ADR-20261204-connector-apply.md)).
plugin 은 기본 root 의 `gateway.pid` 를 정리 없는 `get_running_pid` 로 읽고 `/proc` 의 시작 시각을 답한다. pid 를 그대로 둔 채 다시 읽는 방식의 재시작으로 바뀌면 기동 시각이 바뀌지 않아 재시작 대기가 풀리지 않는다. Hermes 를 올릴 때 이 두 가지를 다시 본다. 기동 시각은 Hermes 컨테이너 커널의 시계이고 Control Plane 의 대기 시각과 비교하므로, 두 시계가 맞는다는 것(같은 호스트나 시간 동기화)도 전제다.

`hermes gateway start` 로 띄운 프로세스는 s6 밖에서 돈다.
포트는 응답하지만 컨테이너를 다시 띄우면 사라지고 s6 가 되살리지 않는다.

컨테이너가 다시 뜰 때 gateway 를 함께 띄울지는 저장된 `desired_state` 가 정한다.
multiplex 를 켜면 listener 주인의 gateway 만 이 값에 따라 시작하고,
이름이 붙은 profile 의 s6 service 자리는 만들기만 한다.
한 번 켜 두면 `running` 이 남아 다음 기동에서 자동으로 뜨며,
일부러 멈춘 gateway 는 멈춘 채로 남는다.
