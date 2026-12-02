# Hermes 의 동작 계약

이 저장소가 기대는 Hermes 의 동작을 Hermes 표면마다 갖는다. 우리 코드가 아니라 upstream 의 동작이다.
기준 버전은 v0.23.5이며 정본은 `hermes/tests/hermes_contract.py`의 `HERMES_VERSION`이다. 이전 버전의 조사·실측 기록은 그 버전을 함께 적어 보존한다.
Hermes 내부 지점에 새로 기대면 같은 커밋에서 `hermes_contract.py` 에 선언한다.
우리 plugin 의 계약은 [`hermes/plugins/fos-ctx/README.md`](../plugins/fos-ctx/README.md) 와 [`hermes/plugins/dashboard-profile-api/README.md`](../plugins/dashboard-profile-api/README.md) 가 갖는다.

## 관찰 도구 연결

구현한 관찰 도구의 계약은 [사진 첨부의 관찰 연결](../../docs/features/chat/attachment/README.md#관찰-api와-mcp-연결)이 갖는다.
fos-ctx는 기존 pre_tool_call로 두 관찰 도구의 _fos_ctx를 덮어쓰고 서명이 없으면 막는다.
새 hook이나 Hermes 내부 지점을 추가하지 않는다.
기존 attachment_inspect, 최초 native 이미지 입력과 delegate_task의 이미지 전달을 유지한다.
새 도구는 모델 선언을 저장하며 실제 provider·model이나 이미지 판독 품질을 증명하지 않는다.
Control Plane은 두 도구의 bare/prefixed 이름에 대해 start/complete/fail detail과 text를 수집 전에 null로 만든다.
root/data에 담긴 preview/detail/result와 delta/text/output도 가리며 ADMIN/MEMBER와 플러그인 호출 전후에 같은 규칙을 적용한다.
Memory 검색이 추가된 기준에서는 그 가림과 REQUIRED_TOOLS 등록도 유지한다.
native 이미지·coverage의 선언 의미는 바꾸지 않는다.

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
v2026.9.24 에서는 MCP ImageContent 가 MEDIA 글로 바뀌어 이 native 경로를 대신하지 못했다. v0.23.2 의 처리는 아래 「MCP 서버의 tools/call 결과 모양」 이 갖는다.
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
[plugin README](../plugins/fos-ctx/README.md)의 원본 사진 조회 계약이 갖는다.

| 문서 | 내용 |
| --- | --- |
| [Runs API](hermes-contract.md) | 실행 요청, 조회 응답과 사건의 모양 |
| [동시 실행](hermes-contract.md) | profile 접두와 실행 한도, thread pool |
| [도구와 스킬](hermes-contract.md) | 도구 설정, Control Plane MCP(`fos-assistant`) 와 스킬 연결 |
| [스킬](hermes-contract.md) | 스킬을 profile 에 붙이는 방법과 올린 스킬의 계약 |
| [profile 생성](hermes-contract.md) | profile 관리 API 와 생성 계약 |
| [위임](hermes-contract.md) | 내장 delegation 과 Control Plane 도구 위임 |
| [`_fos_ctx` 와 session 등록](../plugins/fos-ctx/README.md) | MCP 호출에 실행을 잇는 서명과 하위 에이전트 session 등록 |
| [도구 hook 과 승인](hermes-contract.md) | `pre_tool_call` 로 MCP 도구를 막을 때의 계약, 등록 이름, 내장 승인 |
| [실행 공간](hermes-contract.md) | 셸과 파일 도구를 profile 마다 docker 컨테이너에서 돌리는 계약과 측정 |
| [MCP 프로세스의 환경 값](hermes-contract.md) | MCP 프로세스에 사용자별 환경 값을 전달하는 계약 |
| [버전 변경과 실측](hermes-contract.md) | provider 교체의 계약 시험 범위, 버전별 계약 차이와 확인 결과 |


NousResearch 의 Hermes Agent 를 Agent Runtime 으로 쓴다.
이 문서는 core 를 수정하지 않고 쓸 수 있는 확장 지점을 정리한다.
그 확장 지점에 설치하는 plugin 과 profile 틀은 이 저장소의 [`hermes/`](..) 에 있다. 배치는 [`hermes/docs/code-architecture.md`](code-architecture.md) 의 「디렉터리 배치와 배포 순서」 가, 설치 묶음과 운영 값은 [`hermes/README.md`](../README.md) 가 갖는다.
운영값과 실행 절차는 비공개 저장소 `fos-home-infra` 에 둔다.
버전이 붙은 설명은 그 버전에서 확인한 계약이다.
2026-09-28 조사로 확인한 버전 차이는 [「버전을 올릴 때 달라지는 계약」](hermes-contract.md#버전을-올릴-때-달라지는-계약) 에 모았다.

### profile 이 곧 사용자 격리 단위다

Hermes 는 profile 마다 아래를 따로 가진다.

- `config.yaml` 과 `.env`
- `SOUL.md` 로 정하는 에이전트 성격
- `memories/`, `skills/`, session 과 메시지 기록

`config.yaml` 안의 `${VAR}` 는 그 profile 의 `.env` 에서만 값을 찾는다.
셸 환경 변수도, 다른 profile 의 `.env` 도 보지 않는다.

**이 격리는 Hermes 코드 안의 논리 경계다.** 공유 gateway 와 그 자식인 플러그인 MCP 프로세스는 모든 profile 과 같은 OS 계정으로 돌아, 파일 권한이 profile 사이를 막지 않는다.
사용자 요청에서 실행 공간, 플러그인, 「내 브라우저」 까지 구간마다 인증 주체와 강제 경계, 경계가 없는 경로는 [`docs/code-architecture.md`](../../docs/code-architecture.md#사용자별-실행-경계) 의 「사용자별 실행 경계」 가 갖는다.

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
  관리자 API 로 만들 때는 기본값이 없어 만드는 사람이 반드시 고른다. 첫 로그인이 만드는 에이전트는 설정값을 쓰고 기본은 `SHARED_HOUSEHOLD` 다([`docs/features/platform/users/README.md`](../../docs/features/platform/users/README.md)). 에이전트 만들기 화면이 만드는 에이전트는 `SHARED_HOUSEHOLD` 로 적는다.
- 운영 저장소의 검사가 격리 여부를 판정하고, 공유는 명시할 때만 넘어간다.
- profile 마다 `fallback_providers` 를 비워 둔다. 한 사람의 요청이 다른 모델로 넘어가지 않는다.
- Control Plane 은 대화를 시작할 때 사용자가 쓸 수 있는 에이전트에서 profile 이름을 꺼낸다.
  이어지는 요청은 에이전트나 profile 을 바꾸지 못한다.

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
| `post_llm_call` | LLM 호출 하나 단위의 모델, provider, 토큰 |
| `pre_tool_call`, `post_tool_call` | 도구 호출과 소요 시간. `post_tool_call` 은 `tool_name`, `session_id`, `tool_call_id`, `duration_ms`, `status`(`ok`, `error`, `blocked` 등), `error_type`, `error_message`, `result` 를 넘긴다. 결과로 판정한 실패는 `error_type` 이 늘 `tool_error` 이고 결과의 `error_type` 칸은 버린다. `error_message` 는 결과 JSON 의 `error` 칸이고, 결과가 JSON 으로 읽히지 않으면 일반 실패 표시(`error`)다(v0.23.2 `model_tools._tool_result_observer_fields`, `agent/display.py` 의 `_detect_tool_failure`). 사건이 없는 코드 실행 안의 호출에도 불리고, 그때 `tool_call_id` 는 빈 글이다. fos-ctx 가 이 값으로 실행 기록을 보낸다([fos-ctx 「도구 기록을 보낸다」](../plugins/fos-ctx/README.md#도구-기록을-보낸다)) |
| `subagent_start`, `subagent_stop` | subagent 실행 경계 |

**`pre_tool_call` 의 `modify` 는 MCP 도구 인자에도 합쳐진다(v0.23.5).** `{**args, **partial}` 로 원래 인자 뒤에 병합하고(`hermes_cli/plugins.py`), `tool_call` 중계는 실제 도구로 hook 을 다시 불러(`model_tools.py` 의 `skip_pre_tool_call_hook=False`) 안쪽 인자에 합친다. hook 은 도구 실행보다 먼저 돌고, 바뀐 인자로 인자 검사를 받은 뒤 MCP 서버에 그대로 간다(`tools/mcp_tool_handlers.py` 의 `call_tool(tool_name, arguments=args`).
비내장 도구는 루트 `additionalProperties` 가 `false` 일 때만 선언하지 않은 인자를 부르기 전에 거절하고(`tools/arg_validation.py` 의 `_closed_schema_refusal`), 모르는 인자 경고는 내장 도구에만 붙는다.
fos-ctx 의 결제 맥락 `_fos_payment` 와 값 표식 `_fos_credential` 이 이 길을 쓴다. 실행기 중계는 도구 목록의 루트 `additionalProperties: false` 를 지워 표식 인자가 거절되지 않게 한다([사용자 비밀값 보관 설계](../../docs/features/platform/user-secret-store/design.md) 의 "Hermes 에 기대는 것"). `test_connector_credential_contract.py` 가 소스에서 본다.

Runs API 의 `usage` 는 실행 하나의 합계만 준다.
v0.21.0 과 v0.21.3 은 cached token 을 내보내지 않지만 v0.21.5 는 cache 칸을 더한다.
LLM 호출마다 모델과 사용량을 구분해야 하면 plugin hook 을 쓴다.

### gateway 는 s6 가 감독한다

아래는 v0.21.0 과 v0.21.3 의 동작이다.
v0.21.4 이후의 host singleton 과 multiplex 정책은 [「연동에 영향을 주는 변경」](hermes-contract.md#연동에-영향을-주는-변경) 의 「v0.21.4 이후 gateway」 줄이 갖는다.

이 컨테이너는 listener 주인의 gateway 하나를 돌리고 s6 가 감독한다.
이름이 붙은 profile 은 s6 service 자리를 만들기만 하며, 개별 gateway 를 자동으로 띄우지 않는다.
`systemd` 와 같은 자리이고 컨테이너용으로 훨씬 작다.

`hermes gateway run` 은 s6 에 넘기고 스스로 끝난다.
그래서 이 명령의 종료를 gateway 가 죽은 것으로 읽으면 안 된다.

상태 확인과 다시 시작 같은 운영 명령은 비공개 저장소 `fos-home-infra` 가 갖는다.

재시작 감지는 gateway 가 다시 뜰 때 새 pid 로 뜬다는 것과, 대시보드 plugin 이 같은 컨테이너의 같은 pid 공간에서 그 pid 를 읽는다는 것에 기댄다([ADR-20261120 / connector-auto-apply](../../docs/adr/ADR-20261120-connector-auto-apply.md)).
plugin 은 기본 root 의 `gateway.pid` 를 정리 없는 `get_running_pid` 로 읽고 `/proc` 의 시작 시각을 답한다. pid 를 그대로 둔 채 다시 읽는 방식의 재시작으로 바뀌면 기동 시각이 바뀌지 않아 재시작 대기가 풀리지 않는다. Hermes 를 올릴 때 이 두 가지를 다시 본다. 기동 시각은 Hermes 컨테이너 커널의 시계이고 Control Plane 의 대기 시각과 비교하므로, 두 시계가 맞는다는 것(같은 호스트나 시간 동기화)도 전제다.

`hermes gateway start` 로 띄운 프로세스는 s6 밖에서 돈다.
포트는 응답하지만 컨테이너를 다시 띄우면 사라지고 s6 가 되살리지 않는다.

컨테이너가 다시 뜰 때 gateway 를 함께 띄울지는 저장된 `desired_state` 가 정한다.
multiplex 를 켜면 listener 주인의 gateway 만 이 값에 따라 시작하고,
이름이 붙은 profile 의 s6 service 자리는 만들기만 한다.
한 번 켜 두면 `running` 이 남아 다음 기동에서 자동으로 뜨며,
일부러 멈춘 gateway 는 멈춘 채로 남는다.

## profile 생성

### profile 을 HTTP 로 만드는 길

대시보드 웹서버에 profile 관리 API 가 있다.
v0.21.0 의 `hermes_cli/web_routers/profiles.py` 를 읽고 실제로 불러 확인했다.

| 메서드와 경로 | 하는 일 |
| --- | --- |
| `GET /api/profiles` | profile 목록과 각각의 모델, 스킬 수, gateway 상태 |
| `POST /api/profiles` | profile 을 만든다 |
| `PATCH /api/profiles/{name}` | 이름을 바꾼다 |
| `DELETE /api/profiles/{name}` | profile 과 wrapper 와 gateway 서비스를 지운다 |
| `GET /api/profiles/{name}/soul` | `SOUL.md` 를 읽는다 |
| `PUT /api/profiles/{name}/soul` | `SOUL.md` 를 쓴다 |
| `PUT /api/env` | 본문의 `profile` 이 가리키는 profile 의 `.env` 에 한 줄을 쓴다 |

기본 상태에서 이 경로들은 대시보드의 사람용 로그인 쿠키만 받는다.
쿠키 없이 부르면 401 이 오고 응답의 `reason` 이 `no_cookie` 다.

#### 기계용 인증 자리가 따로 있다

`hermes_cli/dashboard_auth/token_auth.py` 가 그 자리다.
`register_token_route(path)` 로 등록한 경로만 `Authorization: Bearer` 를 받고,
등록하지 않은 경로는 이 미들웨어가 그대로 통과시켜 쿠키 검사로 넘긴다.

**배포본의 core 안에서 이 함수를 부르는 곳이 없다.**
부르는 것은 번들 plugin `plugins/dashboard_auth/drain` 하나뿐이고,
등록하는 경로도 `/api/gateway/drain` 하나다.
그래서 `POST /api/profiles` 는 등록돼 있지 않다.

경로를 등록하면 그 경로의 인증은 토큰만으로 정해진다.
토큰이 맞으면 통과하고, 토큰이 없거나 틀리면 401 이고,
provider 가 검증에 쓰는 저장소에 닿지 못하면 503 이다. 열린 채로 통과하는 분기는 없다.

#### plugin 이 token provider 를 붙일 수 있다

`ctx.register_dashboard_auth_provider(provider)` 가 그 입구다.
provider 는 `DashboardAuthProvider` 를 상속하고 `supports_token` 을 True 로 두고
`verify_token` 을 구현한다. 로그인과 세션에 해당하는 나머지 메서드는
`NotImplementedError` 로 두어도 된다. drain plugin 이 그 형태를 그대로 보여 준다.

provider 는 프로세스 전역 슬롯에 등록되고, profile 별 plugin manager 가 내려가도 남는다.
token provider 가 여럿이면 등록 순서대로 물어보고 하나가 principal 을 돌려주면 거기서 끝난다.

측정용 대시보드를 따로 띄워, 경로 둘을 등록하는 plugin 하나를 붙여 확인했다.

| 요청 | 응답 |
| --- | --- |
| 토큰 없이 `GET /api/profiles` | 401 |
| 틀린 토큰으로 같은 경로 | 401 |
| 맞는 토큰으로 같은 경로 | 200 과 목록 |
| 맞는 토큰으로 `POST /api/profiles` | 200. profile 이 만들어졌다 |
| 맞는 토큰으로 `PUT /api/env` | 200. 그 profile 의 `.env` 에 값이 들어갔다 |
| 맞는 토큰으로 등록하지 않은 `GET /api/sessions` | 401 |

Hermes core 는 한 줄도 고치지 않았다.
plugin 디렉터리 하나와 `plugins.enabled` 한 줄이 전부다.

#### 경로는 문자열이 정확히 같아야 한다

`is_token_route` 는 등록한 집합에 그 경로 문자열이 있는지만 본다.
`/api/profiles/{name}` 처럼 자리표시자를 담은 문자열은 어떤 요청과도 맞지 않는다.

| 경로 | plugin 이 열 수 있는가 |
| --- | --- |
| `/api/profiles` | 등록 한 번으로 열린다. 만들기와 목록 조회가 같은 경로다 |
| `/api/env` | 등록 한 번으로 열린다 |
| `/api/profiles/<이름>` | 그 이름을 알 때 그 이름마다 따로 등록해야 한다 |
| `/api/profiles/<이름>/soul` | 위와 같다 |

맞는 토큰으로 `DELETE /api/profiles/<이름>` 과 `PUT /api/profiles/<이름>/soul` 을 불러
둘 다 401 이 오는 것을 확인했다.
`register_token_route` 자체는 잠금을 걸고 집합에 넣기만 하므로 기동 뒤에도 부를 수 있다.
이름을 아는 시점에 그 이름의 경로를 더 등록하는 것은 막히지 않는다.

#### plugin 이 대시보드에 자기 경로를 더하는 hook 은 없다

`ctx` 의 등록 메서드 어디에도 대시보드 라우트를 더하는 것이 없다.
API server 쪽에는 `register_platform_handler("api_server", factory)` 가 있지만
대시보드 웹서버에는 대응하는 자리가 없다.
그래서 plugin 이 할 수 있는 것은 이미 있는 경로를 기계에게 여는 것까지다.
기존 대시보드 미들웨어를 감싸 생성 처리 앞뒤에 코드를 두는 방법은 별개이며,
아래 「profile 을 만드는 요청 안에서 도구 설정을 검증한다」 에 그 근거를 적었다.

#### `SOUL.md` 를 읽고 쓰는 두 경로

v0.21.0 의 `hermes_cli/web_routers/profiles.py` 와 `hermes_cli/web_models.py` 를 읽어 확인했다.

| 경로 | 본문 | 응답 |
| --- | --- | --- |
| `GET /api/profiles/{name}/soul` | 없다 | `content` 와 `exists` |
| `PUT /api/profiles/{name}/soul` | `content` 하나. 문자열이고 필수다 | `ok` |

`GET` 은 파일이 없으면 `content` 를 빈 문자열로 두고 `exists` 를 거짓으로 돌려준다.
읽다가 실패하면 500 이고, 그때는 빈 본문이 아니라 오류가 온다.

`PUT` 은 받은 `content` 로 파일 전체를 바꾼다. 일부를 고치는 것이 아니다.
임시 파일에 쓰고 fsync 한 뒤 원본 자리에 옮기므로, 쓰다가 끊겨도 앞 내용이 반쯤 남지 않는다.

#### `POST /api/profiles` 가 실제로 만드는 것

본문은 `name` 하나가 필수이고 나머지는 선택이다.
`clone_from`, `clone_all`, `no_skills`, `description`, `provider`, `model`,
`mcp_servers`, `keep_skills`, `hub_skills` 를 받는다.
핸들러는 `hermes_cli/profiles.py` 의 `create_profile` 을 부른다.

`clone_from` 없이 만들면 아래를 한다.

- profile 디렉터리와 하위 디렉터리를 만든다
- `config.yaml` 에 기본 모델 설정을 쓴다
- `.env` 를 주석 세 줄만 담아 mode 600 으로 만든다
- `SOUL.md` 에 기본 내용을 쓴다
- 번들 스킬을 심는다. `no_skills` 를 true 로 주면 건너뛴다
- 이름이 겹치지 않으면 실행 wrapper 를 만든다
- 컨테이너 안에서는 그 profile 의 gateway 를 s6 서비스로 등록한다

**Control Plane 은 `no_skills` 를 true 로 보낸다.**
번들 스킬이 심기고 `skills` toolset 이 열리면 그 설명이 입력에 실린다.
그 profile 이 쓰는 스킬은 [「스킬을 profile 에 붙이는 방법」](hermes-contract.md#스킬을-profile-에-붙이는-방법) 대로 따로 붙인다.

**CLI 의 `--no-alias` 에 해당하는 본문 필드가 없다.**
API 로 만들면 wrapper 가 함께 생긴다.
`DELETE` 로 지우면 wrapper 와 s6 서비스가 함께 사라지는 것까지 확인했다.

`clone_from` 을 주면 원본의 `config.yaml` 과 `.env` 와 `SOUL.md` 와 `skills/` 와
`memories/MEMORY.md` 와 `memories/USER.md` 를 복사한다.
`clone_all` 을 주면 원본 전체를 복사하고 runtime 파일과 단일 사용 OAuth 파일만 뺀다.

#### 틀 없이 만든 profile 은 API 도구가 넓게 열린다

2026-09-28 에 v0.21.0 소스로 확인했다.
`hermes_cli/profiles.py` 의 `_seed_model_config` 는 활성 profile 의 `model` 블록만 쓴다.
`platform_toolsets.api_server` 와 `agent.disabled_toolsets` 는 생성되지 않는다.
따라서 [「toolset 의 목록과 접근 범위」](hermes-contract.md#toolset-의-목록과-접근-범위) 의 `hermes-api-server` 기본 목록이 적용되어
`terminal`, `file`, `memory`, `delegation` 등을 포함한 도구가 열린다.
`no_skills` 는 번들 스킬 심기를 막는 값이며 도구 설정을 제한하는 값은 아니다.
새 profile 을 만들면 key 를 주기 전에 도구 설정을 적용하고 검증해야 한다.

#### profile 을 만드는 요청 안에서 도구 설정을 검증한다

profile 생성 뒤의 공식 plugin hook 은 없다.
그래서 대시보드 plugin `dashboard-profile-api` 는 `hermes_cli/dashboard_auth/token_auth.py` 의 `token_auth_middleware` 를 모듈 속성으로 감싼다.
`web_server.py` 가 요청마다 이 이름을 다시 import 하므로, 감싼 다음 요청부터 토큰으로 부른 `POST /api/profiles` 의 생성 처리 앞뒤에 코드가 붙는다.
이 방식을 유지하는 까닭은 [ADR-088](adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-시험으로-확인한다.md) 이 갖는다.

| 필요한 동작 | 쓰는 Hermes 지점 |
| --- | --- |
| 생성된 profile 판별 | `hermes_cli.profiles.list_profile_names` 의 생성 전후 차이 |
| profile 문맥 선택 | `hermes_constants.set_hermes_home_override` 와 `reset_hermes_home_override`. 대시보드 `_profile_scope` 와 같은 방식 |
| 설정 저장 | `hermes_cli.config.save_config`. 원래 `model` 블록을 남기고 나머지 설정에 template 을 적용한다 |
| 실제 API 도구 계산 | `hermes_cli.tools_config._get_platform_tools(config, "api_server")` |
| 실패한 생성 정리 | `hermes_cli.profiles.delete_profile(name, yes=True)` |

처리 순서는 다음과 같다.
단계별 세부와 금지 toolset 목록은 `hermes/plugins/dashboard-profile-api/profiles.py` 가 갖는다.

1. 생성 전 목록을 읽는다. 읽지 못하면 생성 처리기를 부르지 않고 500 을 돌려준다.
2. 기존 생성 처리기를 호출한다. 400 이상이면 응답을 그대로 돌려준다.
3. 새 이름이 정확히 하나인지 확인한다.
4. 그 profile 문맥에서 설정 template 과 `.no-bundled-skills` 표식, profile plugin 을 쓴다.
5. `_get_platform_tools` 로 계산해 금지 toolset 이 없는지 확인한 뒤 관리 표식을 쓴다.
6. 3~5 에서 하나라도 실패하면 새로 생긴 profile 을 모두 지우고 500 을 돌려준다.
7. 공유 gateway 에 그 profile 의 plugin 을 다시 읽게 한다. 이것이 실패해도 생성은 성공이다.
8. 검증이 끝난 뒤 Control Plane 이 별도 `PUT /api/env` 요청으로 key 를 넣는다.

**clone 없이 만드는 경우 설정 검증 중에는 key 가 없어 공유 listener 의 접두 요청이 거절된다.**
이 순서로 생성과 설정 검증을 같은 요청 안에서 끝낸다.
위 내부 지점이 업그레이드로 달라지면 계산이 예외를 내고 생성이 거절되므로, 넓게 열린 profile 이 남지 않는다.
그 지점의 이름과 인자는 `hermes/tests/hermes_contract.py` 가 고정 버전 소스와 대조한다.
plugin 로딩은 기동 때 이뤄져 plugin 변경에는 대시보드 재시작이 필요하다.
설정 적용만을 위해 gateway 를 다시 띄울 필요는 없다.

표식은 다음 번들 동기화를 막을 뿐 이미 심은 스킬을 지우지 않는다.
처음부터 심지 않으려면 생성 본문에 `no_skills: true` 를 준다.
`skills` toolset 을 닫으면 이미 있는 스킬 색인은 입력에 들어가지 않는다.
토큰으로 부른 생성은 본문에 `name`, `no_skills`, `description` 만 받고 `clone_from` 을 거절한다.
그래서 아래 「`clone_from` 은 원본의 `API_SERVER_KEY` 까지 복사한다」 의 문제가 이 경로로는 생기지 않는다.

다른 방식은 아래 까닭으로 쓰지 않는다.

- 생성 뒤 별도 `PUT /api/config` 로 template 을 쓴다: 두 번째 요청이 빠지면 넓은 도구가 남는다.
- 안전한 profile 을 clone 한다: 원본 `.env` 에 뒤에 추가된 값까지 복사된다([ADR-018](../../backend/docs/adr/ADR-018-사람을-더하는-것을-control-plane-이-끝낸다.md)).
- `pre_tool_call` 의 `{"action": "block"}`: 실행 시점에 더 막을 수는 있지만 모델에 실리는 도구 정의와 입력 비용을 줄이지 않는다.
- managed scope: 프로세스 전체에 적용되므로 profile 별 template 을 대신하지 못한다.

이미 존재하는 listener 주인 profile 의 접두 없는 요청은 생성 wrapper 의 대상이 아니다.
그 범위는 `platform_toolsets.api_server` 또는 별도 실행 차단으로 정해야 한다.

#### `clone_from` 은 원본의 `API_SERVER_KEY` 까지 복사한다

profile 을 하나 만들어 `API_SERVER_KEY` 를 넣고,
그 profile 을 `clone_from` 으로 복제해 확인했다.
두 `.env` 의 `API_SERVER_KEY` 가 같은 값이었고, 그 값 하나로 두 접두가 모두 200 을 돌려줬다.

**그러면 key 가 profile 을 구분하는 값이 아니게 된다.**
사용자를 더할 때 `clone_from` 을 쓰지 않거나, 쓴 직후에 그 profile 의 key 를 새 값으로 덮어야 한다.

#### `API_SERVER_KEY` 는 `PUT /api/env` 로 넣는다

본문에 `profile` 과 `key` 와 `value` 를 준다.
쓰기 금지 목록에 `API_SERVER_` 로 시작하는 이름이 없다.
그 목록이 막는 것은 `PATH` 와 `PYTHONPATH` 처럼 하위 프로세스 실행에 영향을 주는 이름과
`HERMES_HOME` 처럼 Hermes 의 위치와 보안 정책을 정하는 이름이다.

`API_SERVER_KEY` 와 `API_SERVER_MODEL_NAME` 을 이 경로로 넣어 실제로 들어가는 것을 확인했다.

#### 공유 listener 를 쓰는 profile 에는 listener 설정을 넣지 않는다

`.env` 에는 `API_SERVER_MODEL_NAME` 과 `API_SERVER_KEY` 를 넣고,
`API_SERVER_ENABLED`, `API_SERVER_HOST`, `API_SERVER_PORT` 는 넣지 않는다.
그러나 listener 설정 세 개를 빼는 것만으로는 충분하지 않다.
`API_SERVER_KEY` 가 있으면 API server platform 이 자동으로 켜지기 때문이다.

이름이 붙은 profile 의 `config.yaml` 최상위에 `platforms.api_server.enabled: false` 를 명시한다.
그러지 않으면 gateway 가 뜰 때 `SecondaryPortBindingConfigError` 로 그 profile 의 adapter 를 건너뛴다.
공유 listener 하나가 모든 profile 을 받는데 두 번째 API server platform 도 활성화됐기 때문이다.

건너뛴 것은 기동 로그에 남지만, 그 profile 의 `/p/<profile>/` 라우팅은 정상으로 동작한다.
접두 라우팅은 adapter 목록이 아니라 profile 디렉터리 목록으로 정하기 때문이다.
`platforms.api_server.enabled: false` 로 자동 활성화를 막아도 접두 라우팅은 그대로 동작한다.
profile 을 만드는 쪽이 listener 설정 세 개를 넣지 않는 것은 테스트로 고정돼 있다.
설정 틀 [`config.yaml.template`](../profile-template/config.yaml.template) 이 `platforms.api_server.enabled: false` 를 넣는다.
그래서 Control Plane 이 만든 profile 은 기동할 때 이 경고를 남기지 않는다.

#### 넣은 직후 공유 listener 가 답한다

key 를 넣고 gateway 를 다시 띄우지 않은 채로 불렀다.

| 요청 | 응답 |
| --- | --- |
| 방금 넣은 key 로 `/p/<profile>/v1/capabilities` | 200 |
| 틀린 key 로 같은 경로 | 401 |

공유 listener 가 요청마다 profile 디렉터리를 훑기 때문이다.

#### 파일로만 되는 것이 남는다

Control Plane 이 읽는 key 파일은 Hermes 밖의 파일이고 Hermes 의 API 가 닿지 않는다.
그 파일을 두는 자리는 `fos-home-infra` 가 소유한다.
`config.yaml` 전체를 우리 템플릿으로 덮는 것은 `PUT /api/config/raw` 가 열려 있지만 확인하지 않았다.

#### 대시보드 인증이 켜지는 조건

대시보드가 loopback 이 아닌 주소에 붙거나 `dashboard.public_url` 이 설정돼 있으면 인증이 켜진다.
켜진 상태에서 등록된 auth provider 가 하나도 없으면 대시보드가 기동을 거부한다.
token provider 하나만 있어도 이 조건을 채운다.
측정용 대시보드를 loopback 에 붙이고 `dashboard.public_url` 만 넣어 인증을 켠 채로 확인했다.

### Control Plane 이 부르는 대시보드 plugin 경로

Hermes 대시보드 앞에는 우리 대시보드 plugin 이 있다. plugin 은 이 저장소의 [`hermes/plugins/dashboard-profile-api/`](../plugins/dashboard-profile-api) 에 있고, 서비스 토큰으로 오는 요청을 정해 둔 경로로만 받는다.
2026-09-29 에 정했다. 사용자의 에이전트 만들기와 스킬([ADR-033](../../backend/docs/adr/ADR-033-사용자가-에이전트를-만들고-공개해도-만든-사람이-관리한다.md), [ADR-034](../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md))이 이 계약에 기댄다.
경로마다의 요청과 응답과 인증은 [`hermes/plugins/dashboard-profile-api/README.md`](../plugins/dashboard-profile-api/README.md) 의 "dashboard-profile-api 가 여는 것" 표가 갖는다. 플러그인 API는 상태 조회 `GET /api/connectors`, 바인딩을 붙이거나 떼는 `PUT /api/connectors`, 보관 파일의 `PUT DELETE /api/connector-vault`, 연결 값 옮기기의 `POST /api/connector-secrets/export`, `POST /api/connector-secrets/purge` 를 둔다. 붙이기는 `enabled: true`와 `bind: {vault}`를 함께 보내고(새 Control Plane 은 로컬 플러그인에 `values_url`, 원격 플러그인에 `values` 를 더한다), 떼기는 `enabled: false`로 보낸다. 상태 조회의 설치 항목은 에이전트용 스킬이 있으면 `skipped_skills: [{name, reasons}]` 도 낸다. 지금 profile 기준으로 설치되지 않은 스킬과 까닭이고, Control Plane 은 칸이 없으면 기록을 두고 빈 목록이면 비운다. 플러그인 경로를 Control Plane 이 쓰는 방법은 [플러그인 설치](../../docs/features/connectors/connector/README.md) 의 "대시보드 plugin 계약" 이 갖는다.
이 절은 그 경로를 지날 때 Hermes 가 어떻게 동작하는지만 적는다.

**틀이 MCP 와 서명 plugin 을 붙인다.** `POST /api/profiles` 본문의 `mcp_servers` 는 쓰지 않는다. plugin 이 처리 뒤에 설정 틀로 `config.yaml` 전체를 다시 써서, 본문으로 넣은 등록이 사라진다.
토큰 값은 틀에 없고 Control Plane 이 `PUT /api/env` 로 넣는다. 토큰을 넣기 전의 MCP 연결 실패가 쌓이면 다시 붙는 간격이 길어지므로 만든 직후에 넣는다.

**`skills.external_dirs` 에 없는 디렉터리를 넣으면 Hermes 는 오류 없이 건너뛴다.** 올린 스킬이 조용히 모두 사라지므로 plugin 이 게시 전에 디렉터리가 있는지 본다.

## Runs API

우리가 쓰는 것은 Runs API 다.

| 메서드와 경로 | 쓰임 |
| --- | --- |
| `POST /v1/runs` | 실행 제출. `input`, `session_id`, `instructions` 를 받고 `run_id` 와 `status` 를 준다 |
| `GET /v1/runs/{run_id}` | `status`, `session_id`, `model`, `output`, `usage` 를 준다. 언제까지 답하는지는 아래 「실행 조회가 답하는 기간」 을 본다 |
| `GET /v1/runs/{run_id}/events` | SSE. `tool.started`, `tool.completed`, `subagent.start`, `subagent.complete` 와 종료 사건 |
| `POST /v1/runs/{run_id}/stop` | 실행 중단 |
| `POST /v1/runs/{run_id}/resolve-unknown` | v0.22 부터. 재기동으로 잃은 실행(`unknown`)을 해제한다. 아래 「v0.23.2 의 session 대기열」 을 본다 |
| `POST /v1/runs/{run_id}/steer` | 도는 실행에 지시를 더한다. 아래 「도는 실행에 지시를 더하는 `steer`」 를 본다. 설정이 켜져 있을 때 답이 도는 중 입력창 글을 보낸다 |

**실행을 시작한 뒤 바꿀 수 있는 것은 중단과 `steer` 둘이다.** Control Plane 은 중단을 쓰고, 설정(`assistant.chat.steer.enabled`)이 켜져 있으면 `steer` 도 쓴다.
끝난 위임 결과는 같은 session 에 새 실행을 제출해 전한다([ADR-040](../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)).
응답 중에 사용자가 보낸 메시지는 그 turn 이 끝난 뒤 새 실행으로 보낸다([ADR-048](../../docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md)). 설정이 켜져 있고 대기 줄이 비어 있으면 입력창 글을 먼저 `steer` 로 도는 실행에 넣어 본다([ADR-20261116 / run-steer](../../docs/adr/ADR-20261116-run-steer.md)).
실행 Graph 는 SSE 를 그대로 받아 그리면 되고, 이를 위해 Hermes 를 고칠 일은 없다.

`instructions` 는 에이전트의 기본 프롬프트를 지우지 않고 그 위에 얹힌다.
Control Plane 이 Memory 를 주입하는 자리가 여기다.

### 도는 실행에 지시를 더하는 `steer`

v2026.9.24 의 [`gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의 `_handle_steer_run` 과 agent 쪽 처리를 소스로 읽었다. 운영 Hermes 왕복은 2026-11-17 에 일부 확인했고, 소스와 달랐던 것은 아래 표의 「중단」 행에 적었다. 확인할 항목과 남은 항목은 [`docs/features/chat/chat/spec.md`](../../docs/features/chat/chat/spec.md) 의 「운영 확인 항목」 이 갖는다.

| 항목 | 계약 |
| --- | --- |
| 경로 | `POST /v1/runs/{run_id}/steer` |
| 소유자 판정 | 조회, 중단과 같다. 남의 profile 이나 key 면 404 다 |
| 본문 | `input`, `message`, `text` 중 처음으로 찬 칸의 글을 읽는다. 글이 아닌 부분은 버린다. 사진은 받지 않는다. Control Plane 은 `input` 에 싣는다 |
| 받는 때 | 그 run 의 `status` 가 `running` 이고 agent 에 `steer` 가 있을 때만. 아니면 409 `run_not_accepting_steer` 다. 중단 중(`stopping`)과 Hermes 내장 승인 대기(`waiting_for_approval`)도 이 판정으로 거절한다 |
| 빈 글 | 400 `invalid_steer_input` |
| agent 가 받지 않았다 | 409 `steer_not_accepted` |
| agent 가 예외를 던졌다 | 500 `steer_failed` |
| 성공 | `{ "object": "hermes.run.steer", "run_id", "accepted": true }` 와 `run.steered` 사건. 슬롯에 넣었다는 뜻이지 모델이 읽었다는 뜻이 아니다. 읽었다는 사건은 없다 |
| 슬롯 | agent 의 슬롯 하나에 받은 순서대로 줄바꿈으로 이어 붙인다 |
| 모델에 들어가는 때 | 둘이다. 도구 한 묶음이 끝난 직후, 그리고 다음 API 호출 직전(가장 최근 `tool` 행 바로 뒤). 도구를 부르는 중이면 그 도구가 끝날 때까지 기다린다 |
| 모양 | 별도 `role: user` 행, `display_kind: "steer"`, 본문은 `[OUT-OF-BAND USER MESSAGE …]` 표식이다. 시스템 프롬프트가 이 표식을 원래 요청과 같은 사용자 권한으로 따르라고 지시한다. session 에 저장된다 |
| 넣지 못하고 끝났다 | 마지막 답을 쓰는 중에 받은 글처럼 슬롯에 남은 글은 종료 사건의 `pending_steer` 로 이어진 하나로 돌아온다. 조회에는 이 칸이 없다. 끝 사건을 얻지 못하면 「전달됐는지 확인 못 함」 으로 둔다 |
| 중단 | 운영 확인(2026-11-17): steer 직후 중지한 실행의 `GET /v1/runs/{run_id}` 가 `status: cancelled` 와 함께 넣지 못한 그 글을 `pending_steer` 로 돌려줬다. 소스만 읽었을 때는 hard interrupt 가 슬롯을 비워 버린다고 봤다. 넣은 글은 알리지 않는다. 중지의 종료 사건(`run.cancelled`)에 실리는지는 확인하지 못했다. Control Plane 은 실행 조회로 읽는다 |
| 위임 자식 | 부모의 `steer` 는 자식에게 가지 않는다. 자식이 도는 동안 받은 글은 자식이 끝난 뒤 부모에 들어간다. 자식에 넣는 경로는 Hermes 자체 화면 전용이다 |

**Control Plane 은 설정이 켜져 있을 때 답이 도는 중 대화 주인이 입력창에 쓴 글만 그 대화의 루트 run 에 `steer` 로 보낸다.**
`steer` 글이 원래 요청과 같은 사용자 권한으로 들어가므로 위임 결과, 도구 결과, 알림 줄, 카드 답은 보내지 않는다.
200 이면 받음, 4xx·5xx 면 거절, 응답이 없으면 받았는지 모르는 것으로 본다. 글은 넣기 전부터 Control Plane 의 대기 줄에 있고, 거절, `pending_steer`, 중단, 모름을 모두 대기 줄로 되돌린다. 중단한 결과에 `pending_steer` 가 있으면 그 글은 들어가지 않은 것으로 본다. 흐름은 [`docs/features/chat/chat/README.md`](../../docs/features/chat/chat/README.md) 의 「도는 실행에 끼워 넣기」, 결정은 [ADR-20261116 / run-steer](../../docs/adr/ADR-20261116-run-steer.md) 가 갖는다.
Control Plane 의 테스트 대역(`StubHermesRunsClient`)은 `steer` 결과와 `pending_steer` 를 낸다. E2E 의 가짜 Hermes(`test/e2e/fake-hermes`)도 steer 경로, `run.steered`, 완료·중지 종료 사건의 `pending_steer` 를 낸다. 실행 조회에는 이 칸이 없다. 중지 때도 슬롯에 남은 글을 종료 사건으로 돌려준다. 지금 대기열 검사가 흔들리지 않게 steer 검사 입력으로 연 실행만 받고 나머지는 409 `run_not_accepting_steer` 로 거절한다. 실제 Hermes 는 도는 실행이면 모두 받는다.

표의 「중단」 은 전환 전 운영 기록이다. 현재 기준은 조회 대신 종료 사건을 읽으며, 중단 규칙의 후속 변경은 별도 작업이 맡는다(업그레이드 스펙의 범위 밖).

### 실행 조회가 답하는 기간

v0.23.2 의 `gateway/platforms/api_server_runs.py`, `api_server_authority_runs.py`, `gateway/session_authority.py` 소스로 확인했다.
모든 `/v1/runs` 는 session 대기열(session authority)에 들어가고 실행 기록을 디스크에 남긴다.

| 때 | `GET /v1/runs/{run_id}` |
| --- | --- |
| 대기·실행 중 | `queued`, `running`, `waiting_for_approval` 을 답한다 |
| 끝난 뒤 | session 을 지우기 전까지 상태와 `output`, `usage` 를 답한다. gateway 재기동 뒤에도 남는다 |
| 도는 중 gateway 가 다시 떴다 | `unknown`. 해제 전까지 같은 session 의 뒤 turn 은 `queued` 로 멈춘다 |
| 사용자 중지·gateway 정상 종료·해제 | `cancelled`. 종료 사건과 Control Plane 의 중지 기록으로 사용자 중지와 끊긴 실행을 나눈다 |
| 없는 실행·남의 profile 이나 key | 404. 남의 실행이 있는지 알리지 않는다 |

조회는 `session_id`, `admission_id`, `execution_generation`, `pending_controls` 를 주고 `error`, `pending_steer` 는 주지 않는다.
`model`, `runtime` 은 같은 gateway 프로세스의 메모리에 남아 있을 때만 붙는다.
사건 보관분은 끝난 뒤 5분 동안 남으며, 처음 다시 연결하면 보관분을 보내고 닫는다. 조회 기록의 보존 기간과는 다르다.
클라이언트가 떠나도 실행은 계속 돈다. `unknown` 에 중지를 보내면 409 `unknown_execution` 이다.

#### v0.23.2 의 session 대기열

2026-11-18 에 운영을 v0.23.2 로 전환했고 실제 답 왕복과 배포 검사를 통과했다. 전환 후 실패한 실행이 없음을 2026-11-19 코디네이터가 확인했다.
이번 호환 제거 배포 뒤 실제 답 왕복은 코디네이터가 다시 확인한다. 상세 확인 항목은 [업그레이드 스펙](../../docs/features/platform/hermes-upgrade/spec.md)의 「배포 뒤 왕복 확인」 이 갖는다.

해제는 `POST /v1/runs/{run_id}/resolve-unknown` 에 `{"admission_id", "execution_generation"}` 두 칸을 조회 응답의 값 그대로 보낸다. 이미 해제한 같은 실행을 다시 보내도 200 이다. 409 는 값이 어긋났거나(`stale_generation`) 기록이 없는 경우다.

**Control Plane 은 이 차이를 `backend/src/main/java/com/bifos/assistant/hermes/infra/` 안에서 옮긴다.** `queued` 는 도는 것으로 읽고, `unknown` 은 해제한 뒤 조회 경로에는 모르는 run 으로, 도는 turn 에는 `REMOTE_RUN_LOST` 로 알린다. 해제한 실행은 처리 완료로 기억해 반복 조회하지 않는다.
`cancelled` 는 끝 사건(`run.cancelled`, `run.interrupted`)과 그 프로세스가 중지를 보냈는지로 나누고, 근거가 없으면 `interrupted`(실패)로 적는다.
조회에 없는 `error`, `pending_steer`, `runtime` 은 사건 스트림이 받은 끝 사건으로 채우고, 없으면 끝난 실행의 사건 보관분(끝나고 5분)을 한 번 다시 읽는다. 얻지 못하면 넘어간 steer 글을 모르는 것으로 보고 끼운 글을 「전달됐는지 확인 못 함」 으로 둔다.
그 run 을 다시 묻는 쪽이 없어도 대화가 막히지 않게, 새 실행을 보내기 전에 같은 profile 에서 최근 연결 실패·시간 초과로 끝난 실행을 해제한다.
흐름과 결정은 [`docs/features/platform/hermes-upgrade/design.md`](../../docs/features/platform/hermes-upgrade/design.md) 와 [ADR-061](../../backend/docs/adr/ADR-061-재기동-때-남은-실행은-hermes-에-물어-정하고-도는-실행에는-다시-붙는다.md) 이 갖는다.

**가짜 Hermes 도 현재 조회 모양만 쓴다.** 조회에서 `error`, `pending_steer` 를 빼고 기록 번호를 넣으며, `/__test/restart-hermes` 가 도는 실행을 `unknown` 으로 바꾼다.

### `/v1/runs` 에 사진을 싣는 법

v0.21.5(`v2026.9.24`)의 소스를 읽어 확인했다. 운영 Hermes 에서 왕복으로 확인하는 방법은 아래 「운영에서 확인할 것」 에 있다.

**`input` 의 마지막 항목의 `content` 를 목록으로 보내면 그대로 에이전트에 간다.**
[`api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의 `_handle_runs` 가 `raw_input[-1].get("content")` 를 꺼내 `run_conversation` 에 넘긴다.
다른 경로가 부르는 정규화 함수(`api_server.py` 의 `_normalize_multimodal_content`)는 부르지 않는다.
그래서 `data:image/` 확인, `file` 파트 거절, 글 64KB 자르기가 이 경로에는 없다. **보내는 쪽이 정규화한 모양(`{"type": "image_url", "image_url": {"url": ...}}`)으로 보낸다.**

```text
"input": [
  {"role": "user", "content": [
    {"type": "text", "text": "<입력 글>"},
    {"type": "text", "text": "1번째 사진"},
    {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64,..."}}
  ]}
]
```

| 무엇 | 동작 |
| --- | --- |
| 마지막이 아닌 `input` 항목 | 목록이면 글 파트만 이어 붙이고 이미지는 버린다(`_resolve_conversation_history`). 사진은 마지막 항목에만 싣는다 |
| 요청 본문 `conversation_history` | `str()` 로 바뀐다. 목록을 넣으면 base64 가 글로 모델에 간다. 쓰지 않는다 |
| 요청 본문 상한 | 10MB(`MAX_REQUEST_BYTES`, `client_max_size`). `Content-Length` 로 판정해 넘으면 413 이다 |
| provider 로 가는 모양 | Chat Completions 는 파트를 그대로 보낸다. Responses(codex 계열)는 `input_image` 로, Anthropic 은 base64 이미지 블록으로, Gemini native 는 `inlineData` 로 바꾼다 |
| 모델이 이미지를 받지 않는다 | 요청마다 그 모델의 vision 지원을 판정한다(`image_routing.py` 의 `_lookup_supports_vision`, config 재정의, models.dev 순서). 지원하지 않거나 판정하지 못하면 보조 vision 모델의 설명 글로 바꿔 보낸다(`vision_message_prep.py`) |
| 상류가 이미지를 거절한다 | 오류 문구로 알아보고 그 요청 사본에서 이미지를 뗀 뒤 다시 시도한다(`turn_recovery.py`). 너무 크다는 거절은 줄여 한 번 다시 시도한다 |
| fallback provider 로 넘어갔다 | 위 판정이 넘어간 모델 기준으로 다시 돈다 |
| session 기록 | 이미지 파트는 `[screenshot]` 글로 저장된다(`session_persistence.py` 의 `_durable_content`). 다음 실행의 기록에 이미지가 다시 실리지 않는다 |
| 같은 턴의 도구 루프 | 모델을 다시 부를 때마다 사용자가 올린 이미지가 다시 실린다. 요청에서 빼는 정책은 도구 결과 이미지에만 적용된다 |
| 압축이 그 턴에 돈다 | 원본 파트가 기록에 남을 수 있다. 압축은 가장 최근 이미지 메시지 앞의 이미지를 「[Attached image — stripped after compression]」 으로 바꾼다 |
| API 오류 | upstream 기본 writer는 비밀값을 가린 요청을 `request_dump_*.json`으로 남긴다. 본문과 base64가 남을 수 있다. 관리 addon의 [본문 없는 요청 진단](#본문-없는-요청-진단)은 설치한 interpreter의 이 writer만 교체한다. 운영 gateway 에는 2026-10-13 결정으로 설치하지 않아, 운영에서는 이 기본 writer 가 그대로 남긴다 |
| `pre_llm_call`, `post_llm_call` hook | `user_message` 로 목록을 그대로 받는다. 우리 plugin 은 두 hook 을 쓰지 않는다 |
| 사용량 | 이미지 토큰을 따로 나누지 않는다. provider 가 준 입력 토큰에 섞인다 |
| `detail` | Responses 만 옮기고 Anthropic, Gemini 는 무시한다. Control Plane 은 보내지 않는다. openai-codex 의 클라이언트는 `low` 를 지원하지 않는다며 막는다 |
| `http(s)` 이미지 주소 | Hermes 는 받아 provider 에 그대로 넘긴다(Responses 는 `input_image` 의 `image_url`). 그러나 openai-codex 쪽은 2026-06 에 공식 클라이언트가 이 경로를 막았다(openai/codex #29417, #29419). 백엔드가 주소를 받아 가는 경로는 느리고 권장하지 않는다고 적혀 있다. Control Plane 은 `data:` 만 보낸다 |
| 이미지 토큰 | `gpt-6.1-sol` 에서 화소 수에 거의 비례한다(약 850화소에 1토큰, 2026-10-09 측정). 긴 변 1600px 4:3 사진 한 장이 약 2,300 토큰이다. 모델은 32px 패치로 보고 `high`, `auto` 에서 패치 2,500개(긴 변 2048px)까지는 줄이지 않는다 |

Control Plane 이 이 모양으로 사진을 싣는 결정은 [ADR-20261009 / native-image-input](../../backend/docs/adr/ADR-20261009-native-image-input.md) 에 있다.

**가짜 Hermes 도 목록 `input` 을 받는다.** 마지막 항목의 첫 글 파트를 입력 글로 읽고, 이미지 파트를 그 앞의 이름표 글과 함께 따로 기억한다.

#### 운영에서 확인할 것

배포한 뒤 일반 turn에서 사진을 붙여 보내 본다. 실제 명령은 `fos-home-infra` 가 갖는다.

- 답이 사진 내용을 말하고, 그 실행의 도구 사건에 `vision_analyze` 가 없다
- 그 실행에 413 이나 `invalid_image_url` 같은 오류가 없다
- 다음 메시지에서 지난 사진을 물으면 매 turn 복원한 첨부 참조로 `attachment_inspect`를 자동 호출하고 현재 실행 권한으로 원본을 조회한다
- 사본 생성·읽기·치수 판정과 필요한 재축소에 성공하고 최종 바이트 예산 안에 드는 11장 이상, 30장까지의 표본에서 모든 사본이 최초 입력에 실리고, 그 실행에 413 이 없으며 `vision_analyze` 가 없다
- 사본 처리·대기 실패나 최종 예산 초과 표본에서는 최초 입력에 빠진 사진의 순번을 안내하고 `attachment_inspect`로 원본을 자동 조회한다. 원본도 읽지 못하면 판독 실패를 알린다
- 지난 사진 여러 장은 `attachment_inspect`로 한 장씩 조회한다. 큰 사진은 원본 `region`을 조회하고, 위치를 모르면 `overview=true`로 축소 전체 개요를 본 뒤 원본 영역을 고른다
- 원본 조회가 실패하거나 모델에 native 이미지가 전달되지 않으면 판독 실패를 알린다. 개요만 보고 작은 글자를 읽었다고 하거나 사용자에게 재업로드·분할 전송을 요구하지 않는다

참조 복원과 조회 안내의 정본은 [`AttachmentService.agentInput`](../../backend/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java)이다.
`vision_analyze` 사본 조회 안내는 `embedImages=false` 분기에만 남아 있다. 원본 조회 실패·미지원 때 그 도구로 전환하는 조건은 아니다.
도구의 native 반환과 실패 처리는 [`attachment_inspect.py`](../plugins/fos-ctx/attachment_inspect.py)가 갖는다.
실제 provider 수용과 30장 비교 정확도는 위 운영 왕복으로 따로 검증해야 한다.

### 이미지 파일은 `vision_analyze` 로 본다

`read_file` 이 이미지 확장자를 만나면 내용을 돌려주지 않고 `vision_analyze` 를 쓰라는 안내를 낸다.
Control Plane의 `embedImages=false`인 흐름 실행은 지난 메시지 사진을 이 도구로 원본 옆의 줄인 사본(`{첨부 번호}.small.jpg`)에서 읽고, 사본이 없으면 원본을 읽도록 안내한다.
일반 turn의 지난 사진은 앞 절처럼 `attachment_inspect`로 조회하며, 원본 조회 실패는 `vision_analyze`로 전환하는 조건이 아니다.

실행 공간(Docker)의 파일은 컨테이너 안에서 `head -c <50MB+1> < 경로 | base64` 로 읽는다(`tools/image_source.py`).
아래는 과거 `vision_analyze` 호출에서 관측한 잘림 기록이며, 현재 일반 turn의 원본 조회 결과를 검증한 기록은 아니다.
운영에서 3MB 를 넘는 사진이 가끔 「image file is truncated」 로 실패했다. Pillow 가 디코딩하다 바이트가 모자란 것이다.
어디서 잘리는지는 확인하지 못했다. 파이프의 종료 코드가 마지막 명령의 것이라 읽기 오류가 가려진다.
1.2MB에서 3MB 사이의 원본 여덟 장을 동시에 부른 호출이 모두 실패한 적도 있다.
150KB에서 400KB 사이의 사본 아홉 장을 동시에 부른 호출도 여덟 장이 실패했고(끝의 1바이트에서 67바이트를 처리하지 못했다는 오류), 차례로 부른 호출도 실패한 적이 있다.
로컬 Docker 에서 같은 명령을 같은 `DockerEnvironment.execute` 로 0.65MB에서 2.6MB 사이의 파일 여덟 장씩 동시에 640번 읽었을 때는(CPU 부하를 더한 경우 포함) 잘림이 없었다.
끝의 몇 바이트를 잃는 증상이라 Hermes 의 출력 수집, 운영의 Docker 중계, Docker exec 가운데 어느 층인지 따로 조사한다.
현재 일반 turn은 사본 처리에 성공하고 바이트 예산에 들어가는 이번 메시지 사진만 최초 입력에 싣는다.
누락 사진과 지난 사진은 `attachment_inspect`로 조회하도록 안내하며, 실제 자동 호출과 판독 품질은 앞 절의 운영 확인 대상이다.
`vision_analyze` 사본 조회 안내는 `embedImages=false`인 흐름 실행에 한정한다.

### 모델은 실행마다 정한다

`POST /v1/runs` 는 요청 본문의 `provider` 와 `model` 을 그 실행에만 적용한다.
profile 의 `config.yaml` 이 정한 것은 기본값일 뿐이다.

**둘을 함께 보내야 한다.**
`provider` 만 주고 `model` 을 빼면 Hermes 가 config 의 모델 문자열을 새 provider 에 그대로
넘겨 `No LLM provider configured` 로 끝난다.

provider 해석이 실패하면 이전 provider 가 남고 모델만 요청 값으로 바뀌는 중간 상태가 된다.
그 상태에서 오는 404 는 provider 가 아니라 모델을 찾지 못한 것이다.

**둘 다 보내지 않으면 그 profile 의 기본값으로 돈다.** 기본값은 `config.yaml` 의 `model.provider` 와 `model.default` 다.
Control Plane 은 사용자가 대화에서 모델을 고르지 않았으면 두 칸을 모두 빼고 보낸다.

**reasoning effort 는 `model_options` 로 그 실행에만 준다.**
본문의 `model_options: {"reasoning": {"effort": "<값>"}}` 을 받는다. 옛 형식 `model_options.reasoning_effort` 도 받는다.
받는 값은 `none`, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`, `ultra` 다. 모르는 값은 오류 없이 버리고 기본값으로 돈다.
모델이 받지 않는 값은 그 provider 의 값으로 맞춘다. 맞추는 규칙은 provider 와 모델마다 다르고 Hermes 가 갖는다.
`model_options` 를 보내지 않으면 그 모델에 정해 둔 설정값을 쓴다. 이것이 「미지정」 이다.

| 보낸 값 | 상류가 해석하는 것 |
| --- | --- |
| 없음(`model_options` 없음, `effort` 없음, 모르는 값) | `reasoning_config` 가 비어 그 모델의 profile 설정값으로 돈다 |
| `none` | `{"enabled": false}`. 이 실행에서 reasoning 을 끈다. 미지정과 다른 의도다 |
| `minimal` 부터 `max` | `{"enabled": true, "effort": "<값>"}` 을 전달한다. provider 가 받지 않는 값은 더 약한 쪽의 가까운 값으로 줄이고, 약한 값이 없으면 가장 약한 값으로 맞춘다 |

`none` 을 받아도 모든 route 가 reasoning 을 끌 수 있는 것은 아니다. 끌 수 없는 provider 는 그 값을 줄이거나 빼고, 오류로 알리지 않는다.
요청이 받아들여졌는지와 provider 가 실제로 무엇을 받았는지는 응답에서 알 수 없다.

위는 v0.21.3(`v2026.9.14`)과 v0.21.5(`v2026.9.24`)의 `_request_reasoning_config` 와 `agent/reasoning_effort.py` 의 `EFFORT_LADDER`, `clamp_effort` 를 읽어 확인했다.
두 판의 해석이 같았다. 실제 Runs API 왕복으로 확인하지는 않았다.
근거는 [v0.21.3 `gateway/platforms/api_server.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server.py) 의 `_request_reasoning_config`, `_request_agent_overrides` 와
[v0.21.3 `gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server_runs.py) 가 그것을 넘기는 자리다. v0.21.5 에서도 같다.

### 조회 응답의 `model` 은 실제로 돈 모델이 아니다

아래는 v0.21.0 과 v0.21.3 의 계약이다.
v0.21.5 에서 추가한 실제 실행 `runtime` 과의 차이는 [「Runs 응답과 사건의 버전 차이」](hermes-contract.md#runs-응답과-사건의-버전-차이) 에 있다.

**`GET /v1/runs/{run_id}` 의 `model` 은 우리가 보낸 값을 되돌려 줄 뿐이다.**
Hermes 안에서 다른 모델로 넘어가도 이 값은 바뀌지 않는다.

실제로 돈 모델은 `GET /api/sessions/{session_id}` 의 `model` 이 담는다.
fallback 으로 넘어간 뒤의 모델까지 그쪽에 들어 있다.

**v0.21.5 에서 달라진 두 가지**(운영에서 확인):

- `GET /api/sessions/{session_id}` 는 행을 `{"object": "session", "session": {...}}` 로 감싸고, `model` 은 `session` 안에 있다. provider 칸은 응답에 없다. Hermes 저장소에는 `billing_provider` 로 남는다. 저장소의 그 칸은 [`hermes/docs/hermes-contract.md`](hermes-contract.md) 의 「자식 session 의 provider 는 저장소에만 있다」 가 적는다
- `GET /v1/runs/{run_id}` 는 끝난 실행에 `runtime: {"provider", "model", "route_source"}` 를 싣는다. fallback 으로 넘어간 경우도 실제로 돈 값이다. 근거는 [v0.21.5 `gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의 `_served_runtime` 과 `api_server.py` 의 `_sanitize_runtime_metadata` 다

그래서 Control Plane 은 실행의 `runtime` 에 provider 와 모델이 둘 다 있으면 그 짝을 실행 기록에 적는다.
둘 중 하나라도 없으면 세션 조회, 실행의 `runtime`, 대화가 고른 값 순서로 먼저 있는 것을 칸마다 따로 채운다.

`POST /api/sessions/{id}/chat` 은 응답에 `runtime` 을 담아 요청한 것과 실제로 돈 것을
한 응답에서 대조할 수 있다. v0.21.3 까지는 그 블록이 `/v1/runs` 에 없었다. v0.21.5 는 위 「v0.21.5 에서 달라진 두 가지」 처럼 실행 조회에도 싣는다.

`/v1/capabilities` 와 `/v1/models` 도 실제로 쓴 provider 모델을 주지 않는다.
실제 모델을 알아야 하면 `/api/model/options` 가 그 profile 의 것을 답한다.

### `/api/model/options` 는 provider 와 모델 목록을 함께 준다

응답의 모양은 아래와 같다.

```text
{
  "provider": "<지금 provider>",
  "model": "<지금 모델>",
  "providers": [
    {
      "slug": "<provider>", "name": "<표시 이름>",
      "is_current": true, "is_user_defined": false,
      "authenticated": true, "source": "hermes",
      "models": ["<모델>", ...], "total_models": <정수>,
      "capabilities": {"<모델>": {"fast": true, "reasoning": true}},
      "featured_models": []
    },
    {
      "slug": "<설정하지 않은 provider>", "authenticated": false, "source": "canonical",
      "models": [], "total_models": 0,
      "auth_type": "api_key", "key_env": "<환경 변수 이름>", "warning": "<설정 안내>"
    }
  ]
}
```

| 칸 | 뜻 |
| --- | --- |
| `provider`, `model` | 그 profile 의 기본값. `config.yaml` 의 `model.provider` 와 `model.default` 다. `provider` 는 Hermes 판에 따라 빠질 수 있다 |
| `providers[].slug` | 실행 요청의 `provider` 에 넣는 값 |
| `providers[].authenticated` | 그 provider 로 실제로 부를 수 있는가 |
| `providers[].models` | 그 provider 로 고를 수 있는 모델 |
| `providers[].is_current` | 기본 provider 인가 |
| `providers[].capabilities.<모델>.reasoning` | 그 모델이 reasoning 을 받는가. 상류 카탈로그가 모르면 상류가 `true` 로 채운다. 그래서 `true` 는 지원이 검증됐다는 뜻이 아니다. 칸이 없을 수도 있다 |
| `providers[].capabilities.<모델>.can_disable_reasoning` | reasoning 을 끌 수 있는가. 모델 카탈로그를 주는 aggregator provider(`nous`, `openrouter`)의 모델에만 있다. 다른 provider 는 칸이 없다 |

모델별로 받는 effort 수준(`supported_efforts`)은 상류가 일부러 내보내지 않는다. 실제 지원보다 적게 알려 주기 때문이다.
그래서 `minimal` 을 받는 모델인지 알려 주는 칸은 없다. v2026.9.24 의 `hermes_cli/inventory.py` 의 `_apply_capabilities` 에서 확인했다.

**설정하지 않은 provider 도 목록에 나온다.**
API server 는 목록을 만들 때 Hermes 가 아는 provider 가운데 빠진 것을 빈 행으로 채운다.
그 행은 `authenticated: false`, `models: []` 이다.
목록에 있다고 부를 수 있는 것은 아니므로 `authenticated` 가 참인 행만 골라야 한다.

`key_env` 는 환경 변수 이름이지 값이 아니다.
`pricing`, `free_tier`, `unavailable_models` 는 provider 에 따라 붙을 수 있다.

목록은 그 profile 의 `config.yaml` 에서 온다.
`model` 절, `providers`, 이전 형식의 `custom_providers`, `model_catalog.excluded_providers` 를 읽는다.
`fallback_providers` 는 목록에 영향을 주지 않는다.
쿼리는 `refresh` 하나만 읽는다.

**`refresh` 가 없으면 디스크 캐시만 읽고, 캐시가 없거나 자격 증명이 바뀌었으면 고정 대체 목록이 나온다.**
`refresh=false`(기본)는 `inventory.build_model_options_payload` 가 `non_blocking_catalogs=True` 로 만들어, `models.cached_provider_model_ids` 가 provider 별 디스크 캐시만 읽는다.
같은 자격 증명의 줄은 오래돼도 그대로 주고 뒤에서 데운다. 줄이 없거나 자격 증명 지문이 다르면 빈 목록을 돌려 호출자가 고정 목록을 낸다. Codex 는 `DEFAULT_CODEX_MODELS` 다.
그래서 자격 증명이 바뀐 직후(토큰 갱신 등) 첫 요청 하나가 대체 목록을 받을 수 있다. 그 요청이 뒤에서 캐시를 다시 채우므로 다음 요청은 정상이다.
`refresh=true` 는 「Refresh Models」 와 같다. 실제 조회를 기다리고 provider 별 디스크 캐시를 비워 다시 채우며, custom provider 와 가격도 다시 읽어 느리다(Codex 조회만 timeout 10초).
Control Plane 은 목록 불일치로 다시 읽을 때만 `refresh=true` 를 싣고 읽기 timeout 을 30초로 둔다. 평소 읽기에는 싣지 않는다.

**Codex 의 목록은 실제 조회가 실패하면 고정된 대체 목록으로 바뀐다.**
Hermes v0.21.6 의 `hermes_cli/codex_models.py` 는 `get_codex_model_ids` 에서 Codex 의 실제 목록 조회(timeout 10초)가 실패하거나 빈 답이면 `DEFAULT_CODEX_MODELS` 를 돌려준다.
대체 목록은 조회 시점의 최신 모델을 담지 않아 최근 추가된 모델이 빠진다.
응답에는 이것이 대체 목록이라는 표시가 없어 한 번의 응답만으로는 구분할 수 없다.
같은 profile 의 목록이 몇십 분 사이에 모델 하나 적은 목록이었다가 정상으로 돌아오는 것이 그 모습이다.
그래서 Control Plane 은 목록에 없다는 사실만으로 실행을 막지 않는다. 정책은 [model-usage](../../docs/features/admin/model-usage/README.md) 의 「실행 때 목록 대조 정책」 이 갖는다.

**v0.23.2 는 gpt-6.2 계열을 이름으로 알지 못한다.**
고정 대체 목록(`DEFAULT_CODEX_MODELS`)에 없어서 계정의 실제 목록 조회가 줄 때만 목록에 나온다. 조회가 준 모델은 이름을 가리지 않고 올린다(`hermes_cli/codex_models.py` 의 `_ranked_slugs`).
강도는 모르는 모델로 다뤄 `max` 를 `xhigh` 로 낮춰 보낸다(`agent/reasoning_effort.py` 의 `codex_supported_efforts` 가 옛 모델의 강도 집합을 준다). 그래서 이 버전에서 gpt-6.2 계열에 `max` 를 정하면 화면에 보이는 강도와 실제로 돈 강도가 다르다. 소스로 확인했고 운영 왕복으로는 확인하지 않았다(2026-11-19).

다른 경로는 이 목록을 대신하지 못한다.
`/v1/models` 는 profile 이름만 준다.
대시보드의 `/api/providers/custom-endpoints` 는 사용자가 더한 endpoint 만 준다.
둘 다 provider 별 모델 목록이 아니다.

### 소진은 본문으로만 알 수 있다

HTTP 상태로는 판정하지 못한다. 제출은 늘 202 이고 조회는 늘 200 이다.

| 상황 | 무엇이 오나 |
| --- | --- |
| 그 provider 의 계정이 전부 막힘 | `status` 가 `failed`, `error` 가 `⚠️ Provider authentication failed:` 로 시작 |
| 모델 이름이 그 provider 에 없음 | `HTTP 404` 로 시작하는 상류 본문 |
| 잔액 부족 | `HTTP 402` 로 시작하는 상류 본문 |

**첫 줄의 접두사만 판정 근거로 쓴다.** Hermes 가 붙이는 고정 문자열이고 한 경로만 탄다.
나머지는 상류 provider 가 보낸 것이라 문구가 바뀔 수 있다.

**한 provider 안에서 계정을 돌려 쓰는 것은 Hermes 가 한다.**
`hermes auth` 가 provider 마다 credential 을 여럿 두고 막힌 것과 남은 시간을 기억한다.
그래서 위 접두사가 오는 시점은 **그 provider 의 계정이 전부 막혔을 때**다.
Control Plane 은 그 위층만 맡는다. credential 을 다루는 코드를 우리가 갖지 않는다.

소진 상태를 HTTP 로 읽는 경로는 없다. `hermes auth list` 는 정확히 알지만 CLI 뿐이다.

### 모델을 바꿔 이어도 맥락이 남는다

같은 `session_id` 로 모델만 바꿔 이어 보내면 앞 turn 의 내용이 그대로 실려 간다.
도구 호출이 있던 turn 이 섞여도 `tool_calls` 와 `tool_call_id` 가 복원된다.
시스템 프롬프트만 새 모델 기준으로 다시 만든다.

깨질 수 있는 자리는 도구 호출 형식이 아니라 Responses 계열의 암호화된 reasoning 조각이다.
Responses 에서 일반 OpenAI 호환 provider 로 갈 때는 그 조각을 걸러 내므로 문제가 없다.
Responses 계열끼리 오갈 때 표시가 없는 옛 조각이 남아 있으면 400 이 날 수 있다.

### 실행 이벤트가 실제로 오는 형태

기준 버전의 `gateway/platforms/api_server_runs.py` 소스와 공유 wire 검사로 확인한다.
아래 표의 모든 사건에 `run_id`와 초 단위 `timestamp`가 붙는다.

**사건 이름은 `type` 이 아니라 `event` 다.** 중계하는 쪽이 `type` 을 읽으면 아무것도 받지 못한다.

| `event` | 함께 오는 칸 |
| --- | --- |
| `message.delta` | `delta` 에 답의 조각 |
| `message.interim` | `text`, `already_streamed`. 중간 안내이며 실행은 이어 간다 |
| `tool.started` | `tool` 에 도구 이름, `preview` 에 주요 인자 하나의 값. 아래 「붙은 플러그인 서버의 도구 사건」 을 본다 |
| `tool.completed` | `tool`, `duration` 초, `error` 참거짓, `preview` 에 결과 |
| `subagent.start`, `subagent.complete` | [「자식 토큰을 SSE 로 받을 수 있다」](hermes-contract.md#자식-토큰을-sse-로-받을-수-있다) 의 식별자와 작업·사용량 필드 |
| `reasoning.available` | `text` 에 그때까지의 답 전체 |
| `approval.request` | `command`, `pattern_key`, `pattern_keys`, `description`, `allow_permanent`, `allow_session`, `choices` |
| `approval.responded` | `choice`, `resolved`, 요청을 지정하면 `request_id` |
| `run.steered` | `accepted=true` |
| `run.completed` | `output`, `usage`, `runtime`, `completed`, `partial`, `interrupted` |
| `run.failed`, `run.cancelled` | 끝 |
| `run.interrupted` | `error`. `ChatRunEvents` 는 이것도 끝 사건으로 본다 |

현재 v0.23.2 의 session 대기열 경로(모든 `/v1/runs`)는 아래와 같다. 앞의 범용 callback 표에는 이 경로가 등록하지 않는 사건도 포함한다. 개별 사건의 미수신 여부까지 운영에서 확인한 결과는 아직 없다.

- `message.interim`, `reasoning.available`, `subagent.start`, `subagent.complete` 가 오지 않는다. `_execute_run` 이 답 조각과 도구 시작·완료 sink 만 등록한다(`gateway/session_api_turn.py` 의 `wire_api_observers`). Control Plane 은 오는 사건만 그린다(스펙 DECISION2)
- 안내가 오지 않으면 맡긴 실행의 `progress_line`([`backend/docs/data-schema.md`](../../backend/docs/data-schema.md))이 비고, 맡긴 일 카드는 마지막 도구 사건으로 정한 문구로 보인다
- `tool.started`, `tool.completed` 에 `tool_call_id` 가 붙고 `tool.completed` 의 `duration` 은 늘 0 이다. Control Plane 은 0 이면 같은 `tool_call_id` 의 시작·완료 `timestamp` 차이로 걸린 시간을 채우고, 그래도 없으면 모름으로 둔다([실행 기록](../../docs/features/agent/execution/README.md) 의 「도구의 걸린 시간과 실패 원인」)
- 대기 중 gateway 가 물러나면 끝이 아닌 `run.queued` 가 온다. 아는 사건 목록 밖이라 건너뛴다
- gateway 가 정상 종료로 내려가면 도는 실행에 `run.interrupted` 가 오고 `pending_steer` 와 `runtime` 은 빠진다

`data:` 줄의 JSON 안에 `event` 가 들어 있다. SSE 의 `event:` 줄로 오지 않는다.
10초마다 `: keepalive` 주석이 온다.

**가짜 Hermes 를 이 형태로 맞춰 둔다.**
어긋나면 테스트는 통과하는데 운영에서 조각이 흐르지 않는다.

#### 버전별 공유 wire와 가짜 사건

버전의 원본은 `hermes/tests/hermes_contract.py`의 `HERMES_VERSION` 하나다.
계약 CI는 이 값을 읽어 상류 소스를 받고, TS의 `test/e2e/fake-hermes/wire.ts`는 같은 파일을 직접 읽는다.
Java 검사는 Gradle의 `processTestResources`가 복사한 원본을 `HermesWire`로 읽는다.
버전를 다른 곳에 상수로 옮겨 쓰지 않는다.

공유 합성 SSE는 `backend/src/test/resources/hermes/<version>/`에 둔다.
`events.sse`는 사건별 기본 칸, `message-interim.sse`는 안내와 답 조각의 흐름,
`unknown.sse`는 미지 사건과 칸 및 SSE 메타데이터를 건너뛰는 검사를 갖는다.
실제 실행 녹화와 운영 본문은 넣지 않는다. 없는 버전이나 사건 표본을 고르면 TS 대역이 바로 실패한다.

`eventEnvelope` 하나가 상류가 늘 붙이는 고정 칸에만 표본의 기본값을 쓰고 시나리오의 값을 합쳐
요청한 실행의 `run_id`와 초 단위 `timestamp`를 붙인다.
대본의 시각은 중간 안내 중복 검사 때문에 보존하되 실행 번호는 현재 실행으로 바꾼다.
`run.completed`에는 그 실행의 `output`과 `usage`, `runtime`을 싣고 `tool.completed`에는 `preview`를 싣는다.
답 조각과 안내 본문, 도구 이름이 빠지면 실패한다.
자식의 목표와 모델, 토큰과 결과 본문은 기본값으로 만들지 않는다.
자식의 식별자와 session 번호는 실제로 그 자식을 만드는 시나리오에서 준다.
상류 callback도 값이 없는 자식 칸을 생략하므로 공통 표본이 가짜 자식 session을 만들지 않는다.

기준 버전의 `api_server_runs.py`에서 `_make_run_event_callback`은
`tool.failed`와 `tool.progress`를 SSE로 내보내지 않는다.
실패한 도구는 `tool.completed.error=true`로 온다.
이 두 이름을 현재 버전 사건으로 만들지 않고 미지 사건 표본에 넣어 호환성을 확인한다.
`reasoning.available`, `approval.request`, `approval.responded`, `run.interrupted`는
공유 표본으로 대본에 넣어 재현할 수 있다. 승인 HTTP 경로 전체를 구현한 것은 아니다.

Java HTTP parser 검사는 이 공유 표본부터 쓴다.
각자의 HTTP 상태·timeout·요청 본문을 보는 다른 stub은 그대로 두어 검사 목적을 보존한다.
파서는 알려진 사건만 소비자에게 넘기고 모르는 JSON 칸과 `id:`, `event:`, 주석 줄을 건너뛴다.
이 검사는 `seq`, `: open`, `replay.truncated`가 끼어도 다음 답 조각을 읽는다는 뜻이며,
`Last-Event-ID` 재연결이나 실제 재생 기능을 구현하지 않는다.

#### 붙은 플러그인 서버의 도구 사건

붙은 플러그인 서버의 MCP 도구도 내장 도구와 같은 길로 사건을 보낸다.
v0.21.5 의 `agent/tool_executor.py` 가 도구 하나를 실행하기 전에 `tool.started`, 끝난 뒤에 `tool.completed` 를 `tool_progress_callback` 으로 부르고,
`gateway/platforms/api_server_runs.py` 가 그것을 위 표의 사건으로 바꿔 보낸다.
도구 종류에 따라 다르게 보내는 곳은 없다.

| 칸 | 값 |
| --- | --- |
| `tool` | 등록 이름 `mcp__<서버>__<도구>`. 줄이는 규칙은 [`hermes/docs/hermes-contract.md`](hermes-contract.md) 의 「MCP 도구의 등록 이름」 이 갖는다 |
| `tool.started` 의 `preview` | 주요 인자 하나의 값. 도구마다 정한 인자가 있고, 모르는 도구는 `query`, `text`, `command`, `path`, `name`, `prompt`, `code`, `goal` 중 처음 있는 인자다. 그것이 없으면 null 이다. 비밀값을 가리지 않고 `tool_preview_length` 로만 자른다 |
| `tool.completed` 의 `preview` | 비밀값을 가리고 500자로 자른 결과. 외부 서비스의 글이 실린다 |
| 모든 사건의 `run_id`, `timestamp` | 있다 |
| 정책 hook 이 막은 호출 | 시작도 완료도 오지 않는다 |

그 결과 글이 실행 기록과 화면에 남지 않게 Control Plane 이 붙은 서버의 도구 내용을 통째로 가린다([ADR-083](../../docs/adr/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)).
도구 이름, 걸린 시간, 실패 여부만 남는다.

**사건은 우리가 `GET /v1/runs/{run_id}/events` 를 열어야 받는다.**
Hermes 는 도구를 실행했다는 로그를 남기지만 사건 스트림은 구독자가 있을 때만 읽힌다.
Control Plane 은 한 번에 받는 경로에서도 스트림을 연다([ADR-090](../../backend/docs/adr/ADR-090-한-번에-받는-경로도-hermes-사건-스트림을-열어-도구-사건을-남긴다.md)).

가짜 Hermes 는 허용된 플러그인 도구 호출을 위 모양(`run_id`, `timestamp`, 시작의 인자 `preview`, 완료의 결과 `preview`)으로 흘린다.

### session 을 지우는 경로

v2026.9.24 소스에서 확인했다. API server 가 `DELETE /api/sessions/{session_id}` 를 연다(`gateway/platforms/api_server.py` 의 `_handle_delete_session`).
`/p/<profile>/` 접두로 부르면 그 profile 의 `state.db` 에서 지운다.

| 무엇 | 동작 |
| --- | --- |
| 응답 | 200 `{"object": "hermes.session.deleted", "id": ..., "deleted": true}`. 모르는 session 은 404 `session_not_found` 다 |
| 함께 지우는 것 | 그 session 의 메시지와 위임으로 만든 자식 session(`delegate_task`)이 한 쓰기 트랜잭션에서 지워진다(`hermes_state_sessions.py` 의 `delete_session`) |
| 남는 것 | 압축과 분기로 이어진 자식 session 은 지우지 않고 부모 칸만 비운다. `sessions_dir` 없이 부르므로 `sessions/` 아래 기록 파일과 요청 덤프(`request_dump_<session>_*.json`)도 남는다 |
| 인증 | 그 profile 의 key 를 `Authorization: Bearer` 로 보낸다. 실행 경로와 같다 |

Control Plane 은 지운 대화를 정리할 때 이 경로를 부른다. 근거는 [ADR-20261008 / conversation-purge](../../backend/docs/adr/ADR-20261008-conversation-purge.md) 에 있다.

## 본문 없는 요청 진단

**운영 상태: 연결하지 않음 (2026-10-13).** 아래는 addon 의 계약이다. 운영 gateway 에는 설치하지 않으며,
두 오류 경로는 upstream 기본 writer 가 비밀값을 가린 요청을 남긴다. 결정과 감수한 위험, 재검토 조건은
[ADR-20261012 / bodyless-request-diagnostics](adr/ADR-20261012-bodyless-request-diagnostics.md) 가 갖는다.

고정 upstream의 `HERMES_DUMP_REQUESTS`는 preflight만 켜거나 끈다. 두 terminal 오류는 이 값과 무관하게
`agent.agent_runtime_helpers.dump_api_request_debug`를 호출한다. `HERMES_DUMP_REQUEST_STDOUT`은
파일 저장 뒤 stdout에도 같은 내용을 출력하는 옵션이며 전체 dump 금지가 아니다.
`SessionPersistenceMixin`의 lazy forward는 매 호출에 module 속성을 읽으므로 consumer를 먼저 import해도
첫 호출 전에 설치한 writer를 쓴다. [ADR-20261012 / bodyless-request-diagnostics](adr/ADR-20261012-bodyless-request-diagnostics.md)가 이 내부 교체를 제한한다.

v0.23.5 의 기본 writer 는 파일에 쓰기 전 `redact_structured` 로 비밀값을 가리고, stdout 옵션에도 같은 결과를 쓴다. 전체 dump 를 끄는 공식 설정은 여전히 없으며 본문과 첨부가 남을 수 있다. 비밀값 로더는 다른 곳에서 실행하도록 표시된 profile 의 `.env` 를 일반 읽기에서 제외한다. 관리 bootstrap 이 기대는 함수 7곳의 시그니처 또는 본문도 바뀌었다. [#518 조사](https://github.com/jon890/fos-assistant/issues/518#issuecomment-7328733837)

addon 과 관리 bootstrap 소스 계약은 v0.23.2 에서 검증했다. v0.23.5 에서는 검사 출력에 운영 미연결과 미검증 상태를 표시한다. 다시 연결하려면 새 profile 비밀값 경계에 맞춰 관리 bootstrap 을 재설계하고 소스 지문을 다시 봉인해야 한다.

### 설치와 소유

`hermes/runtime/`은 일반 runtime addon이며 PluginManager의 선택 등록으로 필수 설치를 보장하지 않는다.
관리 bootstrap은 별도 관리 import 경로에서 `from runtime import install_bodyless_writer`를 불러
`install_bodyless_writer(*, resolver, fingerprints)`로 첫 writer 호출 전에 설치한다.
반환 writer의 인자는 `(agent, api_kwargs, *, reason, error=None)`이고 반환은 `Path | None`이다.
같은 resolver 객체와 지문만 멱등이다. 지문·resolver·현재 helper identity 불일치는 고정
`InstallationError("bodyless_installation_failed")`이며 원문 writer를 호출하지 않는다.

`fingerprints`는 `hermes/tests/hermes_contract.py`의 `BODYLESS_REQUEST_FILES`에 선언한 다섯 상대 파일 이름과
소문자 SHA-256 64자만 가진 dict다. 누락·추가·잘못된 타입과 형식을 거절한다.
설치 시 전체 파일 hash, 정확한 위치·키워드 인자와 기본값, 현재 helper의 code를 고정 source와 대조한다.
기대값은 private의 독립적으로 승인·봉인한 release manifest에서 전달한다.
기동 때 관측한 자기 hash나 profile의 쓰기 가능한 설정으로 기대값을 다시 만들지 않는다.

process-global 소유 module은 profile plugin의 register·reload·unload와 별개로 설치 identity를 유지한다.
cleanup에 원문 복원 함수를 제공하지 않는다. runtime bundle 자체를 profile loader로 로드하지 않는다.
core·venv 파일, 프로세스 전체의 `sys.executable`과 subprocess를 바꾸지 않는다.
설치 실패 때 관리 bootstrap은 고정 오류만 출력하고 main을 시작하지 않아야 한다.
설치 실패와 진단 I/O 실패는 다르다. I/O 실패는 `None`이며 기존 오류 결과·session 저장·실패 실행 기록을 유지한다.
이미 만들어진 부모 execution은 failed로 남길 수 있다. 범용 reservation·new run·provider 횟수 0을 요구하지 않는다.

### 관리 bootstrap의 추가 내부 의존

아래 계약은 private 관리 owner가 사용하는 일반 내부 경계다. 공개 writer 설치 API의 인자와
`BODYLESS_REQUEST_FILES`의 다섯 파일 지문에는 추가하지 않는다.
v0.23.2 의 runtime scope 경계로 선언한다. 소스에 v0.23.5 에서 도입한 저장소 경계(`persistence_assembly.py`)가 있으면 addon 소스 검사의 생략 이유를 표시한다. 지정한 경로가 잘못되면 검사에서 실패한다. 설계는 [Hermes 업그레이드 설계](../../docs/features/platform/hermes-upgrade/design.md)의 「PR4」 가 갖는다.
`hermes/tests/hermes_contract.py`의 `BODYLESS_MANAGED_FUNCTIONS`가 v0.23.2 공식 commit의 정확한
위치·키워드 전용 인자, 기본값·annotation과 함수 AST를 선언한다.
`BODYLESS_MANAGED_MODULE_NODES`는 scope 상태의 저장소와 값 타입, `contextvars` import,
cron module의 `sys` import·child 진입점을 선언한다.
문맥 module(`BODYLESS_CONTEXT_MODULES`)의 `ContextVar`와 선언된 저장소·함수 이름은 module scope에서 한 번만
bind되는지 검사한다. 대입·삭제·import·정의 외에 exception target과 match capture도 센다.
함수·class 안의 로컬 이름은 module binding으로 세지 않는다.
명시 home의 직접 helper인 `load_env_file`도 함수 AST를 별도로 선언한다.
AST 지문은 행 번호·공백·주석을 제외하며 함수 본문의 변경도 재검토 대상으로 삼는다.
실제 `hermes_scope.py`와 `agent/runtime_scope.py`를 실행해 복사 문맥과 중첩 묶기의 profile 격리, 빠져나올 때의 복원,
순서가 어긋난 token reset 뒤에도 두 profile의 조각이 섞이지 않는지 확인한다. secret 파일 읽기·외부 secret 채우기·terminal 정책은 대역이다.
같은 실행에서 아래 resolver 꼴과 실제 writer가 다른 profile의 scope, scope 없음, 등록되지 않은 agent에서 파일을 만들지 않는지 확인한다.
loader도 분리 실행해 서로 다른 임시 home의 합성 env 값과 반환 dict가 섞이지 않고,
프로세스 환경을 읽어 대체하거나 변경하지 않는지 확인한다.
이 분리 실행에 필요한 parser·cache helper는 실행하되 전이 의존 전체의 지문을 선언하지 않는다.

| 내부 경계 | 관리 owner가 기대는 동작 |
| --- | --- |
| `agent.agent_init.init_agent` | 실제 초기화 경계다. owner는 정확한 agent class와 객체 identity를 확인해 먼저 등록하고, 초기화 실패 때 해제한다 |
| `run_agent.AIAgent.__init__`·`close` | constructor는 호출 안에서 initializer를 import한다. close wrapper는 원래 함수를 부르며 성공·실패 모두에서 등록을 해제한다 |
| `tools.delegate_tool._build_child_agent` | 명시 `parent_agent`를 받아 같은 interpreter의 `AIAgent`를 만든다. owner는 등록된 부모 identity에서 자식 capability를 전달한다. `profile_home` 경로는 `tools.delegate_tool_routes.delegated_profile_scope`가 옛 setter를 거쳐 `legacy_switch`로 scope를 옮겨 자식을 다른 profile의 scope 안에서 만들므로(두 함수도 지문을 둔다), 그때 묶인 scope가 부모 profile과 다르면 부모 capability를 넘기지 않고 생성 전에 거절한다 |
| `agent.runtime_scope.bind_profile_scope` | 관리 owner가 profile 문맥을 묶는 진입점이다. home override, secret, terminal 정책을 한 변경으로 묶고 빠져나올 때 그 변경만 뺀다. 같은 profile을 다시 묶으면 묶인 scope를 그대로 쓴다 |
| `hermes_scope` | scope 상태 하나가 context-local로 scope·home·secret·terminal 정책을 갖는다. `current_scope()`가 묶인 scope를 주고, local scope의 `scope.home()`이 그 profile home이다. token reset은 그 변경과 그 scope 안에서 한 변경을 함께 뺀다 |
| `agent.secret_scope`·`tui_gateway.launch_profile_policy` | 묶기가 secret을 만드는 경로다. 실행 profile은 launch 값으로 stamp 없이, 다른 profile은 그 home의 파일로 만든다. 옛 setter(`set_secret_scope`, `set_hermes_home_override`)는 scope가 묶여 있으면 scope를 옮기거나 거절하므로 기대하지 않는다 |
| `cron.scheduler` | parent는 module-global `sys.executable`로 child argv를 만들고 module 이름·payload·ack 인자를 전달한다. 환경을 정리해 spawn하고 ack와 조기 종료를 확인한다. child는 payload를 읽기 전에 `cron.worker_bootstrap.finish_worker_boot`로 `hermes_bootstrap`을 부르고, payload를 읽고 소유권 인수·ack 뒤 job을 실행하며 문맥 token을 복원한다 |

`cron.scheduler.run_one_job`의 정확한 signature와 함수 AST도 별도로 선언한다.
이 정의가 module의 같은 이름을 한 번만 bind하는지 확인해 후속 대입·삭제·재import·중복 정의와
exception target·match capture를 거절한다. 조건문 안도 검사하며 함수·class 로컬 scope는 제외한다.
이 검사는 명시된 source AST의 binding을 확인하며 동적인 `globals()` 변경까지 막는 보장은 아니다.
전체 source hash와 실제 callable·code 검사는 별도의 private 보호다.
worker는 호출 시점에 이 module binding을 조회한다. worker의 분리 실행은 검증한 payload 객체의
`read_text(encoding="utf-8")`·`unlink(missing_ok=True)`를 소비하고 durable adoption과
atomic ack 게시가 성공한 뒤 job을 호출하는지 확인한다. adoption·ack 실패 때 job을 호출하지 않고,
ack 뒤 job이 `False`를 반환하면 ack를 보존하며 그 실패를 그대로 반환한다.
저장소와 secret/profile 적재는 대역이며 실제 `run_one_job` 전체 실행이나 운영 저장을 검증하지 않는다.

resolver는 약한 registry에 등록된 실제 agent identity만 읽는다. 등록되지 않은 부모와 다른 profile의
capability, 현재 scope와 맞지 않는 capability는 생성 전에 거절한다.
writer 호출 때도 `hermes_scope.current_scope()`가 local이고 그 `home()`이 등록된 profile home과 같을 때만 목적지를 주고,
그 밖은 `None`이다. secret의 stamp는 실행 profile에서 비어 있으므로 profile 확인에 쓰지 않는다.
owner는 생성·close 실패와 순환 객체 수거 때 등록을 해제하고, profile plugin reload/unload와
bootstrap 재import 뒤에도 같은 process owner identity를 유지해야 한다.
thread로 문맥을 전달할 때는 명시적으로 복사하며 전역 home을 대체 값으로 쓰지 않는다.

cron adapter는 scheduler module의 executable 조회만 proxy로 제한한다. 이 proxy는 공식 Hermes API가 아니다.
프로세스 전체 `sys.executable`과 subprocess 전역을 교체하지 않는다.
v0.23의 cron child는 끝나지 않은 source update가 있으면 `hermes_bootstrap`이 다른 interpreter로 relaunch하며, 그 interpreter는 관리 bootstrap을 거치지 않을 수 있다. 이미지에서 relaunch가 일어나지 않는지는 private 활성화 수락 조건이다.
release 봉인과 런타임 callable·signature·code 대조, 관리 진입점 연결은 private owner의 책임이다.
공개 source 계약 시험은 전체 `AIAgent`·실제 parent·provider 네트워크를 실행하지 않는다.
private prototype의 합성 검증과 실제 image 시험·활성화 수락도 이 source 검사로 대체하지 않는다.
공개 변경의 actual main 반영과 private 활성화는 아직 완료되지 않았다.

### resolver와 파일 쓰기

`resolver(agent) -> str | None`은 bootstrap이 검증한 agent 바인딩의 기존 절대 디렉터리를 반환한다.
권한과 바인딩 수명, 같은 interpreter의 자식에게 올바른 바인딩을 전달하는 일은 private owner가 맡는다.
요청 `api_kwargs`·agent의 사용자 입력 속성·cwd·전역 profile과 다른 profile의 기본 경로로 목적지를 정하지 않는다.
resolver는 동시 호출에 안전해야 하며 profile마다 검증한 목적지를 독립적으로 반환해야 한다.
공개 addon은 권한을 새로 만들거나 resolver가 고른 profile이 맞다고 인증하지 않는다.

`None`, resolver 예외·잘못된 반환값, 읽기 전용·미지원 플랫폼·추출·쓰기 실패는 출력 없이 `None`이다.
원문 writer나 agent logger·stdout 옵션으로 fallback하지 않는다. 부모 디렉터리를 만들거나 cwd로 넘어가지 않는다.
각 부모를 POSIX `O_DIRECTORY | O_NOFOLLOW` dirfd로 열고 leaf를 `O_EXCL | O_NOFOLLOW`, 0600으로 생성한다.
이름은 무작위이며 session·profile·본문을 넣지 않는다. 충돌은 덮어쓰지 않고 실패한다.
불완전 쓰기는 생성한 leaf만 dirfd로 정리한다. 부모 경로 교체는 열린 FD의 쓰기 대상을 바꾸지 않는다.
private owner는 목적지 디렉터리를 요청자가 바꾸거나 옮길 수 없게 유지한다.

### 기록과 완전성

JSON은 `reason`, `error`, `counts`만 갖는다. 본문·이미지·URL·token·경로·session 식별자·오류 문구·stack은 없다.
`reason`은 세 callsite의 고정 값 또는 `unknown`이다. `error`는 정확한 built-in 예외 타입으로만 분류하며
`none`, `timeout`, `connection`, `permission`, `value`, `type`, `io`, `other` 중 하나다.
SDK 예외와 임의 하위 타입은 `other`이고 property·class 이름·str·repr을 읽지 않는다.

| 수치 | 뜻 |
| --- | --- |
| `text_parts`, `image_parts`, `other_parts` | 알려진 content에서 관측한 text·image·미지원 파트 수 |
| `text_chars`, `text_bytes` | Python code point 수와 검사한 유효 UTF-8 바이트 수 |
| `image_encoded_chars`, `image_bytes` | base64 문자열의 길이와 검증한 decoded 크기 또는 직접 받은 bytes 길이 |
| `completeness` | `complete`, `unknown`, `invalid`, `cycle`, `limit` 중 하나 |

Chat Completions의 `messages.content`, Responses의 `input`·`function_call_output.output`, Anthropic의
text·base64 image·tool_result, Gemini의 `contents.parts`·inlineData와 각 계열의 system/instructions를 읽는다.
native tool 이미지도 같은 알려진 content 모양으로 센다. 원격 image URL·file id·Gemini fileData는 읽거나 다운로드하지 않는다.
Gemini functionResponse의 parts는 읽되 임의 response 객체는 탐색하지 않아 `unknown`이다.
모르는 파트와 추가 content 필드, tool call 인자와 미지원 응답은 `unknown`이며 전체 본문 크기로 추정하지 않는다.
모델·tools schema·transport 설정·headers와 임의 root 필드는 이 content 집계의 대상이 아니다.

`complete`는 지원하는 content의 집계가 끝났다는 뜻이며 이미지가 실제로 디코딩·판독된다는 뜻은 아니다.
그 밖의 수치는 관측한 하한이다. 0을 확정된 전체 수치로 해석하지 않는다.
여러 문제가 있으면 `limit > cycle > invalid > unknown` 우선순위로 기록한다.
한 요청의 노드·파트·깊이·문자 검사량과 dict 필드 검사량은 `runtime/request_counts.py`의 상수로 제한한다.
큰 문자열의 길이는 복사 없이 읽고 UTF-8/base64 검증만 제한한다. 본문 변경·deepcopy·전체 직렬화·이미지 decoding은 하지 않는다.

### 검증과 수락 경계

공식 고정 source에서 실제 helper code·lazy forward·세 callsite를 분리 실행하고,
엄격한 provider·session 대역으로 입력 identity와 기존 실패 결과를 대조한다. source 바이트 불변도 확인한다.
합성 fixture·POSIX writer·동시 profile과 consumer 선행 설치 검사는 전체 Hermes import·실 provider·관리 topology 검사를 대신하지 않는다.
알려진 alias 검사는 지원 core와 이 저장소의 설치 plugin 범위다. 기존 direct callable alias와 설치 뒤 helper 변조는 우회 반례이며,
재설치의 identity 검출을 임의 host와 악성 코드 전체의 불변으로 확대하지 않는다.

실제 parent·s6·PM relaunch·gateway 정상 restart, 두 profile reload/unload와 새 interpreter 설치는 private 후속 수락 조건이다.
immutable manifest는 image·실제 interpreter·core helper와 lazy forward/callsite·writer bundle·adapter를 독립적으로 봉인한다.
SDK의 malformed stdout 처리와 framework의 기존 오류 로그 가림도 별도로 수락해야 한다.
이 writer는 새 요청 진단과 자신의 출력만 제한한다. SDK·framework·session·trajectory 전체 가림이나 운영 보호 완료를 증명하지 않는다.
본문 없는 writer는 운영에 연결하지 않았다. 오류 때 요청 원문이 진단 파일에 남을 수 있는 위험을 감수하며 upstream 추적은 [#518](https://github.com/jon890/fos-assistant/issues/518)이 갖는다.
배포 뒤 실제 Hermes 왕복은 원고 기능의 확인 순서를 따른다.

## 동시 실행

### profile 접두

우리가 고정한 v0.21.5 는 v0.21.0 과 아래 두 가지가 다르다.

- multiplex 가 기본으로 켜진다. 명시적 `gateway.multiplex_profiles: false` 도 true 로 고친다. `gateway.standalone` 은 임시 호환 수단이다.
- `gateway.multiplex_profile_allowlist` 는 v0.21.3 에서 제거됐다. 살아 있는 모든 profile 을 접두 아래에 제공한다.

버전별 근거는 [「버전을 올릴 때 달라지는 계약」](hermes-contract.md#버전을-올릴-때-달라지는-계약) 을 따른다.

multiplex 에서는 listener 하나가 `/p/<profile>/...` 로 모든 profile 을 받는다.
default profile 의 listener 에는 각 경로가 접두 없는 형태와 `/p/<profile>` 접두 형태로 함께 등록된다.
`connect()` 가 경로 표를 한 번 순회하며 두 형태를 모두 등록한다.

v0.21.0 은 multiplex 사용 여부를 아래 순서로 정했다.

1. 환경 변수 `GATEWAY_MULTIPLEX_PROFILES`
2. 기본 profile `config.yaml` 의 `gateway.multiplex_profiles`
3. 기본값 `false`

환경 변수에서는 `true`, `1`, `yes`, `on` 을 참으로 읽는다.
빈 문자열이나 알 수 없는 값은 무시하고 `config.yaml` 값을 쓴다.

허용 목록이 없으므로 이름이 유효하고 삭제 표시가 없는 profile 을 모두 제공한다.

**새 profile 은 gateway 를 다시 띄우지 않아도 접두 아래에 열린다.**
접두를 검사하는 middleware 가 요청마다 profile 디렉터리를 다시 훑고 목록을 캐시하지 않기 때문이다.

**접두는 multiplex 를 켜지 않아도 동작한다.**
profile 별 gateway 도 자기 이름의 접두를 통과시키고 남의 이름은 404 로 거절한다.
그래서 공유 listener 를 세우기 전에 주소에 접두만 먼저 붙여 볼 수 있다.

| 요청 | 응답 |
| --- | --- |
| 자기 이름의 접두 | 200 |
| 남의 이름의 접두 | 404 `Unknown or unconfigured profile` |
| 남의 profile 의 key | 401 `gateway_auth_failed` |
| 남의 profile 의 `run_id` 조회 | 404. 존재 여부를 알리지 않는다 |

**listener 를 세우는 것과 밖에서 닿게 하는 것은 다른 일이다.**
바인딩 주소를 따로 정하지 않으면 컨테이너 안에서만 열린다.

#### credential 을 푸는 규칙이 달라진다

multiplex 를 끄면 profile `.env` 에 없는 credential 을 프로세스 환경에서 찾는다.
multiplex 를 켜면 profile `.env` 에 없는 credential 을 프로세스 환경으로 내려가 찾지 않는다.
profile scope 없이 credential 을 읽으려 하면 예외가 난다.

`API_SERVER_KEY` 는 접두로 고른 profile scope 에서 읽는다.
값을 읽지 못하거나 16자보다 짧으면 빈 값이 되고, 그 profile 의 요청을 모두 거절한다.

예외는 둘이다.

- `API_SERVER_ENABLED`, `API_SERVER_HOST`, `API_SERVER_PORT` 는 배포 설정이므로 프로세스 환경에서 읽는다.
  `API_SERVER_KEY` 는 credential 이므로 이 예외에 들어가지 않는다.
- 도구 하위 프로세스의 환경은 프로세스 환경을 바탕으로 만들고 provider credential 만 빼낸다.
  도구가 쓰는 일반 환경 변수는 계속 전달된다.

#### 보조 profile 경고와 실행 범위

이름이 붙은 profile 의 `.env` 에 `API_SERVER_KEY` 가 있으면 Hermes 는 그 profile 의
API server platform 을 자동으로 켠다.
`config.yaml` 에 `api_server` 를 적지 않거나 `API_SERVER_ENABLED`, `API_SERVER_HOST`,
`API_SERVER_PORT` 를 모두 빼도 같다.

multiplex 에서는 `SecondaryPortBindingConfigError` 경고를 남기고 그 profile 의 adapter 를 건너뛴다.
그래도 `/p/<profile>/` 라우팅은 동작한다.
접두 라우팅은 adapter 목록이 아니라 profile 디렉터리 목록으로 정하기 때문이다.

자동 활성화를 막으려면 그 profile 의 `config.yaml` 최상위에 아래처럼 명시한다.

```yaml
platforms:
  api_server:
    enabled: false
```

이 설정을 적용해도 올바른 profile key 로 `/p/<profile>/` 를 호출하면 200,
다른 profile key 로 호출하면 401 이 온다.

`platform_toolsets.api_server` 는 API server 로 들어온 실행에 허용할 도구를 정한다.
이름이 비슷하지만 platform 활성화 설정과는 다르며, 이 항목을 지우면 실행의 도구 범위가 달라진다.

같은 Discord credential 을 여러 profile 에 적으면 나중 profile 의 Discord adapter 는 시작하지 않는다.
listener 주인 profile 의 Discord adapter 는 그대로 동작한다.

multiplex 를 켜면 cron scheduler 가 제공 대상인 모든 profile 을 순회한다.
개별 gateway 를 시작하지 않는 방법으로 어느 profile 의 cron 을 멈출 수 없다.

컨테이너가 기동할 때 profile 마다 s6 service 자리를 다시 만든다.
이 자리는 tmpfs 에 있어 컨테이너가 다시 뜰 때마다 사라진다.
multiplex 를 끄면 default profile 과 이름이 붙은 profile 을 모두 저장된 `desired_state` 에 따라 시작한다.
multiplex 를 켜면 default profile 만 `desired_state` 에 따라 시작하고,
이름이 붙은 profile 의 자리는 만들기만 한다.
다만 운영자가 개별 gateway 를 직접 시작하면 공유 listener 와 함께 돌 수 있고 Hermes 가 이를 막지 않는다.

#### 실행 소유자는 profile 과 key 가 함께 정한다

Hermes 는 실행을 만들 때 아래 값을 줄여 소유자 표에 남긴다.

```text
sha256(profile + "\0" + expected_api_key)
```

요청의 값이 소유자 표와 다르거나 소유자 표가 없으면 실행이 있는지 확인하지 않고 404 를 돌려준다.
조회, 사건 SSE, 중단, 승인과 steer 가 모두 같은 판정을 쓴다.
그래서 다른 profile 은 실행 번호를 알아도 그 실행의 존재 여부를 확인할 수 없다.

#### 공유 listener 가 바꾸는 경계

| 경계 | 정하는 곳 | 공유 listener 의 영향 |
| --- | --- | --- |
| 사용자 | Control Plane 의 실행 주인 | 없다 |
| 쓸 수 있는 에이전트 | Control Plane 의 권한 검사 | 없다 |
| Memory | Control Plane 이 실행마다 조립하는 `instructions` | 없다 |
| AI credential | 접두로 고른 profile scope | 유지된다 |
| API key | 접두로 고른 profile 의 `.env` | 유지된다 |
| 사용량 | Control Plane 의 실행 기록 | 없다 |
| 동시 실행 한도와 event loop | listener 와 프로세스 | 모든 profile 이 함께 쓴다 |

요청 본문은 어느 profile 로 실행할지 정하지 못한다.
Control Plane 이 권한을 확인한 에이전트에서 profile 과 접두와 key 를 꺼내는 규칙은 그대로다.

### 동시 실행 한도는 listener 단위다

`gateway.api_server.max_concurrent_runs` 가 동시에 도는 실행을 제한한다.
그 값은 listener 주인 profile 의 설정에서 한 번 읽고, listener 가 하나면 한도도 하나다.

**공유 listener 로 옮기면 모든 profile 이 그 한도를 나눠 쓴다.**
넘으면 429 와 `rate_limit_exceeded` 가 온다.

한도를 끄면 실행이 메모리 한도까지 쌓이고, 그때 죽는 것은 프로세스 하나라
모든 profile 이 함께 끊긴다. 유한한 값을 두는 편이 낫다.

`gateway.max_concurrent_sessions` 는 다른 것이다.
그쪽은 platform 대화 turn 을 제한하고 `/v1/runs` 에는 걸리지 않는다.

대화 실행 하나는 자리 하나를 쓴다.
에이전트가 `agent_delegate` 로 자식을 맡기면 부모와 자식이 같은 listener의 한도를 함께 쓴다.
부모가 자식을 기다리는 동안에는 자리를 잡지 않는다.

### 한도 위에 thread pool 이 하나 더 있다

`max_concurrent_runs` 를 통과한 실행은 곧바로 도는 것이 아니라 thread pool 을 한 번 더 지난다.

```python
result, usage = await asyncio.get_running_loop().run_in_executor(None, _run_sync)
```

`None` 은 그 event loop 의 기본 executor 를 쓰라는 뜻이다.
Hermes 는 그 executor 를 만들지도 크기를 정하지도 않으므로 Python 의 기본값이 그대로 쓰인다.
기본값은 `min(32, os.process_cpu_count() + 4)` 다. Hermes 이미지의 Python 3.13 에서 `ThreadPoolExecutor` 가 이 식을 쓴다.

**`os.process_cpu_count()` 는 CPU affinity 를 보고, 컨테이너의 `cpus` 는 여기에 들어가지 않는다.**
Docker 의 `cpus` 는 affinity 를 줄이지 않고 CPU 시간 할당량만 정한다. 그래서 affinity 는 호스트 코어 수 그대로다.
pool 크기는 컨테이너 설정으로 바꿀 수 없고, 호스트를 옮기면 값이 달라진다.

이 크기는 CPU 를 쓰는 일을 가정한 값이다.
실행이 자리를 잡고 있는 시간의 대부분은 LLM 응답을 기다리는 시간이고 그동안 CPU 를 쓰지 않는다.

### 한도를 pool 보다 크게 두면 429 가 아니라 기다린다

429 판정은 요청을 받는 자리에서 하고, pool 에 넘기는 것은 그보다 뒤다.
그래서 `max_concurrent_runs` 가 pool 크기보다 크면 넘친 실행도 `202` 로 받아들여지고,
pool 앞에서 순서를 기다린다.
pool 크기를 넘은 실행은 앞선 실행이 LLM 응답을 받아 자리를 비운 뒤에야 시작한다.

**기다리는 실행도 상태 조회가 `running` 으로 답한다.**
`_run_and_close()` 가 pool 에 넘기기 전에 상태를 `running` 으로 올리기 때문이다.
`queued` 상태는 정의돼 있지만 이 대기 구간에서는 드러나지 않는다.

**사용자가 겪는 것은 실패가 아니라 느림이다.**
호출한 쪽은 자기 실행이 시작조차 하지 않았다는 것을 알 수 없고,
이벤트 스트림에도 그동안 아무것도 오지 않는다.

### pool 은 실행만 쓰는 것이 아니다

`asyncio.to_thread` 도 같은 기본 executor 를 쓴다.
gateway 코드의 여러 곳이 이것을 부르고, 세션 저장소를 읽고 쓰는 일이 모두 여기 해당한다.

**실행이 pool 을 채우면 세션 저장소를 읽는 요청도 함께 밀린다.**
pool 을 지나는 `/api/sessions` 는 실행 하나가 자리를 비울 때까지 기다리고, pool 을 지나지 않는 `/v1/capabilities` 는 영향이 없다.
측정에서 `/api/sessions` 는 십여 ms 에서 LLM 응답 시간과 같은 30초로 늘었다.
운영에서 실행 하나는 이보다 훨씬 오래 자리를 잡는다.

### pool 은 plugin 으로 키울 수 있다

hook 목록에 gateway 가 뜰 때 도는 것은 없다.
대신 gateway 프로세스 안에서 import 되는 plugin 모듈이 `BaseEventLoop.run_in_executor` 를 감싸,
기본 executor 가 처음 필요해지는 순간에 원하는 크기의 것을 먼저 꽂아 넣으면 된다.

**Hermes core 를 고치지 않으므로 ADR-001 의 제약 안이다.**
plugin 은 `plugins.enabled` 에 이름이 있어야 로드된다. 그 키가 없으면 어떤 사용자 plugin 도 켜지지 않는다.
이 저장소의 `hermes/plugins/` 에는 이 plugin 이 없다.

pool 을 64 로 키우면 실행 64개가 모두 즉시 시작했다.
막힌 곳이 pool 뿐이었다는 뜻이다.

### pool 말고 걸리는 것

| 무엇 | 어느 단위 | 값 | 실행에 걸리는가 |
| --- | --- | --- | --- |
| `gateway.api_server.max_concurrent_runs` | listener | 설정값. 기본 10 | 걸린다. 429 |
| loop 기본 thread pool | 프로세스 | `min(32, cpu + 4)` | 걸린다. 기다린다 |
| `GatewayRunner` 자체 executor | 프로세스 | `max_workers=10` 고정 | 걸리지 않는다. platform turn 전용이다 |
| httpx `max_connections` | client 하나 | 100 | 걸리지 않았다 |
| `gateway.max_concurrent_sessions` | listener | 설정값 | 걸리지 않는다 |

httpx 한도는 client 하나를 기준으로 세므로 listener 전체의 한도가 되지 않는다.
실행 120개가 동시에 220개의 LLM 호출을 냈을 때도 이 한도에 걸리지 않았다.

**profile 단위로 거는 한도는 없다.**
위의 것이 모두 listener 나 프로세스 단위다.
한 profile 이 자리를 다 쓰면 다른 profile 이 그만큼 못 쓴다.

Control Plane 은 이 자리를 사용자마다 나눠 쓰게 한다. 한 사용자가 동시에 맡기는 실행을 사용자 실행 한도로 묶는다([`docs/features/agent/execution/README.md`](../../docs/features/agent/execution/README.md)).
그 한도는 Control Plane 이 제출하는 실행만 센다. native 하위 에이전트와 cron 은 세지 않는다.
Control Plane 이 대기 시간을 넘겨 먼저 끝낸 run 은 Hermes 가 끝냈다고 답할 때까지 그 사용자의 자리로 센다.
이 자리는 Control Plane 메모리에만 있어, Control Plane 이 다시 뜨면 그 run 이 Hermes 에서 끝나기 전이라도 세지 않는다.

### 스레드를 늘리는 비용

스레드 자체는 거의 들지 않는다. idle 스레드 하나의 상주 메모리는 수십 kB 다.
늘어나는 것은 동시에 도는 실행이 쥔 것이다.

pool 을 키우는 것만으로는 메모리가 늘지 않는다. 스레드를 필요할 때 만들기 때문이다.
드는 것은 동시에 도는 실행 수가 정한다.

동시 실행 하나는 적어도 약 3.1 MB 를 쓰고, profile 하나가 처음 실행할 때 약 50 MB 가 한 번 는다.
**3.1 MB 는 하한이다.** 스킬만 올리고 MCP 서버와 대화 기록이 없는 profile 에서 측정한 값이다.

### 측정을 되풀이할 때

- 측정용 gateway 는 운영과 다른 `HERMES_HOME` 을 임시 디렉터리에 따로 두고 s6 에 등록하지 않는다. 운영 gateway 의 상태와 섞이면 결과를 믿을 수 없다.
- s6 gateway 가 이미 있으면 `HERMES_HOME` 이 달라도 기동을 거부하므로 `--force` 가 필요하다. `--force` 로 띄운 gateway 를 `kill -9` 로 내리지 않는다. 운영 gateway 가 함께 재시작된 적이 있다. TERM 한 번이면 내려간다.
- 공식 이미지는 root 로 띄운 gateway 를 거부한다. root 가 아닌 사용자로 띄운다.
- LLM 대신 OpenAI 형태로 답하는 stub 을 두고 요청마다 고정 시간(예: 30초)을 붙잡게 한다. 그 경계로 어느 실행이 언제 시작했는지 읽을 수 있다.
- 부하 대역의 `POST /v1/runs` 제출이 동기로 막히면 한도를 채울 만큼 동시에 들어가지 못한다. 운영의 제출은 기다리지 않고 `run_id` 와 `status: started` 를 돌려준다. 이 차이를 맞추기 전에는 429 가 나오지 않거나 조회가 실패한 것을 pool 의 성질로 읽지 않는다.
- 정리 스크립트가 띄운 프로세스 번호(`$!`)가 비면 TERM 을 아무에게도 보내지 못해 gateway 가 고아로 남는다. 명령줄 탐색으로도 내릴 수 있게 한다.

## 위임

### 내장 delegation 이 실제로 하는 것

아래 실측은 v0.21.0 에서 운영 profile 과 격리한 측정용 profile 로 했다.

`delegate_task` 가 그 도구다. 부모 실행이 이 도구를 부르면 Hermes 가 자식 agent 를 만든다.

#### 부모의 `instructions` 는 자식에게 가지 않는다

**Control Plane 이 `instructions` 로 주입한 Memory 는 subagent 로 넘어가지 않는다.**

부모에게 `instructions` 로 `MEMORYMARK-7731` 로 시작하는 줄 하나를 주고
부모와 자식에게 같은 질문을 던졌다.

| 누구에게 물었나 | 답 |
| --- | --- |
| 부모 | `MEMORYMARK-7731: the user is allergic to peanuts.` |
| 자식 | `NOMARK` |

`tools/delegate_tool.py` 의 `_build_child_agent` 가 자식을 `skip_memory=True` 와
`skip_context_files=True` 로 만들고 자식 system prompt 를 goal 로 새로 쓰기 때문이다.
소스와 실행이 같은 결과를 낸다.

자식의 도구는 `_build_child_agent` 에서 부모 toolset 과의 교집합만 받고,
`DELEGATE_BLOCKED_TOOLS` 에 포함된 `memory` 등의 도구를 한 번 더 뺀다.

privacy 로는 이쪽이 안전하다. 부모에 넣은 개인 Memory 가 자식으로 새지 않는다.
대신 자식에게 무언가를 알려야 하면 goal 본문에 직접 적어야 하고,
그 본문은 Control Plane 이 무엇을 담을지 정해야 한다.

#### 자식 도구의 허용 범위

v0.21.0 의 `tools/delegate_tool.py` 의 `_build_child_agent` 를 읽어 확인했다.

| 항목 | 동작 |
| --- | --- |
| toolset | 모델이 지정한 목록도 부모의 `enabled_toolsets` 와 교집합을 만든다. 부모에 없는 `terminal`, `file` 을 받지 못한다 |
| 항상 제외하는 도구 | `DELEGATE_BLOCKED_TOOLS` 의 `delegate_task`, `clarify`, `memory`, `send_message`, `cronjob_manage` |
| orchestrator 예외 | `delegation` 을 다시 넣는다. 위임 시작에는 부모의 `delegation` 이 필요하고, 깊이는 `delegation.max_spawn_depth` 가 제한한다 |
| `disabled_toolsets` | 부모 목록을 물려준다. orchestrator 는 여기서 `delegation` 만 뺀다 |
| MCP | `delegation.inherit_mcp_toolsets` 가 참이면 부모 MCP toolset 을 유지한다. 기본값은 참이다 |
| 기억·문맥 파일 | `skip_memory=True`, `skip_context_files=True` 로 자식을 만든다 |
| 위험한 명령 | `delegation.subagent_auto_approve` 가 거짓이면 자식 스레드에 자동 거절 콜백을 건다. gateway 세션은 승인 큐를 쓴다는 주석이 있다 |

API server 의 `_create_agent` 는 `disabled_toolsets` 를 따로 넘기지 않지만,
이미 제외한 도구 목록을 `enabled_toolsets` 로 주므로 자식의 교집합도 같은 범위를 지킨다.
부모의 `approvals.mode: off` 가 자식에게 그대로 적용되는지와 자식 스킬 색인 구성은
이 조사에서 확인하지 못했다.
자식 system prompt 는 `_build_child_system_prompt` 가 별도로 만든다.

근거는 [v0.21.0 delegate_tool.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/tools/delegate_tool.py) 다.

#### 자식은 한 단계 더 자식을 만든다

**ADR-016 이 적은 「leaf 한 단계만 된다」 는 이 버전에서 맞지 않는다.**

배포 설정과 같은 `max_spawn_depth: 1` 과 `orchestrator_enabled: true` 로 두고
부모에게 `role=orchestrator` 로 자식을 만들게 한 뒤 그 자식이 다시 위임하도록 시켰다.
손자가 실제로 떴고 SSE 에 아래가 찍혔다.

```json
{"event": "subagent.start", "subagent_id": "sa-0-4cac90e1",
 "parent_id": "sa-0-58f24d06", "depth": 1,
 "child_session_id": "20260918_104940_bf9c03"}
```

자식이 `depth: 0`, 손자가 `depth: 1` 이고 `parent_id` 가 둘을 잇는다.
`max_spawn_depth` 는 상한이 없는 설정 값이라 더 깊게도 열 수 있다.

#### 자식 토큰을 SSE 로 받을 수 있다

**ADR-016 이 「자식 토큰을 잃는다」 고 적은 근거가 이 버전에서는 바뀐다.**
부모 Runs API 의 `usage` 에 자식이 더해지지 않는 것은 그대로다.
다만 자식의 사용량이 사건으로 따로 나온다.

| 사건 | 함께 오는 칸 |
| --- | --- |
| `subagent.start` | `subagent_id`, `child_session_id`, `delegation_id`, `parent_id`, `depth`, `model`, `goal`, `task_index`, `task_count` |
| `subagent.complete` | 위의 것 전부와 `status`, `summary`, `duration_seconds`, `input_tokens`, `output_tokens`, `reasoning_tokens`, `api_calls`, `cost_usd`, `files_read`, `files_written` |

실측한 `subagent.complete` 하나다.

```json
{"status": "completed", "duration_seconds": 0.93,
 "input_tokens": 10337, "output_tokens": 68,
 "reasoning_tokens": 0, "api_calls": 1, "cost_usd": 0.0,
 "child_session_id": "20260918_104444_6c460e"}
```

**`cost_usd` 를 비용 근거로 쓰지 않는다.** 가격표가 없는 provider 에서는 0 으로 온다.
위 실행도 토큰은 맞게 왔지만 `cost_usd` 가 0 이었다. 토큰을 저장하고 비용은 우리가 환산한다.

`child_session_id` 로 `GET /api/sessions/{id}` 를 부르면 cache 토큰까지 나온다.
응답은 `object=hermes.session` 과 중첩된 `session` 객체이고, 아래는 그 안의 필드다.
`session.parent_session_id` 가 부모 session 을 가리킨다.
Runs API 가 처음 만든 session 은 첫 실행의 `run_id` 를 쓸 수 있지만,
이어지는 실행의 번호와 부모 session 번호를 같은 것으로 취급하면 안 된다.

```json
{"id": "20260918_103840_ac00e1", "source": "subagent",
 "input_tokens": 9193, "output_tokens": 79, "cache_read_tokens": 960,
 "reasoning_tokens": 75, "estimated_cost_usd": 0.0054140625,
 "parent_session_id": "run_e4f5549bd5b04545985670d3457d830c"}
```

v0.21.0 과 v0.21.3 Runs API 의 `usage` 에는 cache 칸이 없지만 이 경로에는 있다.

#### 최상위 위임의 완료 사건은 부모 스트림으로 받지 못할 수 있다

`delegate_task` 는 `background` 인자를 무시하며, 그 인자는 도구 스키마에서도 빠져 있다.
최상위 위임은 항상 비동기로 돌고 **부모 실행이 자식보다 먼저 끝난다.**
그 시점에 SSE 가 닫혀 `subagent.start` 는 받지만 `subagent.complete` 와 자식 토큰은 받지 못한다.
`background=false` 로 시켜도 동기 위임을 보장할 수 없다.

실행의 자식 목록을 돌려주는 Runs 경로는 없다.
자식 session 의 조회 형식과 사용량 보완 방법은 아래 「자식 session 으로 결과와 토큰을 보완한다」 를 따른다.

그러므로 부모 SSE 를 끝까지 받아도 자식 사용량이 모두 기록된다고 보장할 수 없다.
완료 사건을 받지 못한 자식의 결과와 토큰은 모르는 값으로 남긴다.
부모가 끝났다는 이유로 자식이 중지됐다고 판정하거나 토큰을 0 으로 채우지 않는다.

#### API 위임 결과는 delivery 기록으로 남는다

v0.21.0 배포본과 v0.21.3, v0.21.5 소스를 대조했다.
**API 비동기 위임 완료는 부모의 새 모델 turn 이나 새 run 을 자동으로 만들지 않는다.**
`APIServerAdapter.supports_async_delivery` 는 거짓이다.
완료 결과는 `_inject_watch_notification` 에서 `gateway/wake.py` 의
`persist_delegation_delivery` 로 가며, 부모 session 에 `role=user`,
`display_kind=async_delegation_complete` 인 메시지를 한 번 기록한다.
실제 사용자의 새 질문과 구분해야 하는 delivery 기록이다.

다음 클라이언트 turn 이 server history 를 읽을 때 이 결과를 문맥으로 사용한다.
일반 백그라운드 작업 알림의 `_self_post_chat_completion` 과 다른 분기다.

**이름을 붙인 profile 에서는 이 결과 줄이 남지 않는다.** 2026-11-17 운영에서 이름을 붙인 profile 의 부모 session 에 `async_delegation_complete` 줄이 없었고(모든 줄의 `display_kind` 가 비었다), 격리한 리허설에서도 v0.21.6 과 v0.23.2 모두 이름을 붙인 profile 은 남기지 않고 `default` profile 은 남겼다.
그래서 Control Plane 은 이 줄이 다음 turn 의 문맥에 들어간다고 기대지 않는다. 내장 위임의 결과는 `subagent_stop` 끝 소식으로 받은 글을 자동 turn 에 넣어 전한다([ADR-20261117 / native-delegation-wake](../../docs/adr/ADR-20261117-native-delegation-wake.md)).
제품에서 부모의 이어 답을 원하면 Control Plane 이 새 run 을 명시적으로 제출하고 추적해야 한다.
upstream 이슈에서 자동 후속 답을 관찰했다는 기록만으로 API 경로도 그렇다고 판정하지 않는다.

v0.21.3 과 v0.21.5 에서 비동기 위임 여부는 session history 를 어떻게 쓰는지도 따른다.
Runs 가 server history 를 다시 읽는 session 을 만들면 `session_history_delivery` 를 전달한다.
`_resolve_async_wake_sid` 는 그 권한이 있는 raw session 에서 detached 결과를 허용한다.
caller 가 history 를 직접 주거나 response chain snapshot 을 쓰는 요청,
finite single-query 요청은 동기로 돌아갈 수 있다.
내부 변수 이름의 wake 는 API 모델 자동 실행을 뜻하지 않는다.

근거는 [v0.21.3 wake.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/wake.py),
[delegate_tool_dispatch.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/delegate_tool_dispatch.py),
[API 위임 계약 테스트](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tests/gateway/test_api_delegation_delivery_contract.py) 다.
조사에서 upstream 테스트를 읽었지만 실행하지는 않았다.

#### 하위 에이전트의 끝 hook 은 결과 줄보다 먼저 온다

v0.21.6(commit `818c13be`)의 소스로 확인했고, v0.23.2(commit `ae2a81cc`)도 같은 인자와 순서로 부르는 것을 소스로 확인했다. 실행으로는 확인하지 않았다.
Control Plane 이 내장 위임의 결과로 자동 turn 을 여는 근거다([ADR-20261117 / native-delegation-wake](../../docs/adr/ADR-20261117-native-delegation-wake.md)).

| 확인한 것 | 근거 |
| --- | --- |
| `subagent_stop` 은 자식마다 한 번 `parent_session_id`, `parent_turn_id`, `child_session_id`, `child_role`, `child_summary`, `child_status`, `tool_call_history`, `duration_ms` 로 불린다. 맡긴 일의 글(`child_goal`)과 호출 번호는 없다. 맡긴 일의 글은 `subagent_start` 의 `child_goal` 에 있다 | [`tools/delegate_tool_results.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/tools/delegate_tool_results.py) 의 `_fire_subagent_stop_hooks` |
| 한 완료 단위의 자식이 모두 끝난 뒤 그 단위의 hook 이 잇달아 불린다. 단위는 기본으로 `delegate_task` 호출 하나이고, `delegation.independent_completions` 를 켜면 `group` 마다다 | [`tools/delegate_tool_dispatch.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/tools/delegate_tool_dispatch.py) 의 `_execute_and_aggregate`, `_units_of` |
| hook 은 부모 session 에 결과 줄(`async_delegation_complete`)을 남기기 전에 불린다. 결과 줄은 단위의 runner 가 돌아온 뒤 남는다 | 같은 파일과 [`gateway/wake.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/gateway/wake.py) 의 `persist_delegation_delivery` |
| `child_status` 는 `completed`, `failed`, `error`, `timeout`, `interrupted` 가운데 하나다. `completed` 만 쓸 만한 답이 있다는 뜻이다 | [`tools/delegate_tool_child_run.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/tools/delegate_tool_child_run.py) |
| 결과 줄은 다음 클라이언트 run 이 문맥으로 접어 넣는다. 압축으로 session 이 바뀌었으면 이어진 session 에 남긴다. 이름을 붙인 profile 은 이 줄을 남기지 않는다(위 「API 위임 결과는 delivery 기록으로 남는다」, 운영 확인) | `gateway/wake.py` 의 `persist_delegation_delivery` |
| v0.23.2 는 `child_summary` 의 비밀값을 가린 뒤 넘긴다. 플러그인은 프로세스 밖으로 보내므로 Hermes 가 늘 가린다 | v0.23.2 [`tools/delegate_tool_results.py`](https://github.com/NousResearch/hermes-agent/blob/ae2a81ccc00e9b7c06301523e5bb09608397149c/tools/delegate_tool_results.py) 의 `redact_child_value` 호출 |
| `subagent_stop` 은 제한 시간 worker 로 옮기지 않고 부모의 마무리 잠금 안에서 부르는 스레드가 돈다. 그래서 fos-ctx 가 보내는 동안 결과 줄이 남지 않는다 | `hermes_cli/plugins_dispatch.py` 의 `_HOOK_CALLER_THREAD_HOOKS`, `tools/delegate_tool_results.py` 의 `_finalize_child_results` |

**Hermes 를 올릴 때 이 표를 다시 확인한다.** hook 이름이나 인자가 바뀌면 내장 위임의 결과로 답이 열리지 않고, 자식은 1시간 뒤 알림 줄로 끝난다.
hook 이름, 인자, 부르는 스레드는 `hermes/tests/test_hermes_contract.py` 의 `test_subagent_hooks` 가 소스로 본다(선언은 `hermes_contract.py` 의 `SUBAGENT_HOOKS`).

#### 자식 session 으로 결과와 토큰을 보완한다

v0.21.0 배포본에서 원인을 조사하고 v0.21.3 과 v0.21.5 의 조회 형식도 확인했다.
부모 run 이 끝나면 종료 sentinel 이 SSE 를 닫고 queue 를 제거한다.
뒤늦은 자식 callback 이 원래 스트림을 복구하거나 완료 사건을 재생하는 API 는 없다.
완료한 run 조회 응답에 자식 결과를 덧붙이는 계약도 확인하지 못했다.
소비자는 별도 session 조회로 완료 표시와 사용량을 보완해야 한다.

| 경로 | 얻는 것과 한계 |
| --- | --- |
| `GET /api/sessions/{id}` | 중첩 `session` 의 모델, 부모, 종료 이유, 입력·출력·cache 토큰. `provider` 는 safe key 에 없다 |
| `GET /api/sessions/{id}/messages` | 자식 답 또는 부모에게 전달된 위임 결과. `display_kind` 는 나오지만 `display_metadata` 는 나오지 않는다 |
| `GET /api/sessions` | v0.21.3·v0.21.5 는 `include_children=true` 와 `source=subagent` 를 지원한다. 기본은 자식을 제외한다. 목록은 `object=list`, `data`, `limit`, `offset`, `has_more` 다 |
| 내부 위임 영구 기록 | `async_delegation.py` 의 `get_durable_delegation` 에 상태, 작업별 결과, 모델, 토큰과 소요 시간이 있다. 공개 HTTP endpoint 는 아니다 |
| 자식 로그·manifest | 답 일부와 종료 상태가 있으나 보관 기간과 글자 제한이 있어 영구 기록을 대신하지 못한다 |

메시지 목록은 `object=list`, 실제 continuation 의 `session_id`, `data`, `pagination` 이다.
기본 최신 500개이며 `order`, `limit`, `offset` 을 받는다.
부모 메시지의 delivery 식별자로 중복 수입을 막을 수 있지만,
메시지 API 만으로 작업별 위임 식별자와 토큰을 모두 얻을 수 있다고 가정하면 안 된다.
자식 session 의 `agent_close` 만으로 작업 성공을 단정하지 않는다.

**완료 사건의 입력 토큰과 session 입력 토큰은 합산 기준이 다르다.**
`delegate_tool.py` 의 `_run_single_child` 는 `session_prompt_tokens` 를 사건의 `input_tokens` 로 보낸다.
session 은 cache 를 뺀 `input_tokens` 와 cache read·write 를 따로 누적한다.
사건의 입력 토큰과 맞추려면 session 의 입력, cache read, cache write 를 합산한다.
비용 계산에서는 cache 토큰에 일반 입력 단가를 일괄 적용하지 않는다.
부모 usage 에 자식 usage 가 포함되지 않으므로 부모와 각 자식의 기록을 중복 없이 더한다.
조회하지 못한 사용량은 모르는 값으로 남긴다.

**종료된 자식 session 은 다시 조회해도 토큰과 종료 시각이 같다.**
실행 중인 session 의 값 변화는 확인하지 않았다.

근거는 [v0.21.3 session 직렬화](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server.py) 의
`_session_response`, `_message_response`, `_handle_list_sessions` 와
`agent/conversation_loop.py`, `agent/turn_finalizer.py` 의 토큰 누적이다.

#### 자식 session 의 provider 는 저장소에만 있다

v0.21.5(`v2026.9.24`)의 소스로 확인했다.

| 확인한 것 | 근거 |
| --- | --- |
| API server 의 session 응답은 정해 둔 칸만 내보내고 그 목록에 provider 가 없다. 단건 조회와 목록이 같은 함수를 쓴다 | [`gateway/platforms/api_server.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server.py) 의 `_session_response` 의 `safe_keys` |
| session 저장소의 `sessions` 표에 `billing_provider` 칸이 있다. profile 마다 저장소가 따로 있다 | [`hermes_state_common.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_state_common.py) 의 `SCHEMA_SQL` |
| session 을 만들 때 요청한 경로가 먼저 적힌다. 그 경로가 실패하고 fallback 이 성공하면, 처음으로 사용량이 잡힌 호출의 모델과 provider 로 그 줄을 고친다. 그 뒤에는 줄을 바꾸지 않는다 | [`hermes_state_usage.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_state_usage.py) 의 `update_token_counts` 의 `first_accounted_route` |
| 호출마다의 모델과 provider 는 `session_model_usage` 표에 짝으로 쌓인다. 본 대화의 호출은 `task` 가 빈 줄이고, 보조 호출은 `task` 에 이름이 있다 | 같은 파일의 `_record_model_usage` 와 [`hermes_state_sessions.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_state_sessions.py) 의 `get_recent_session_model_route` |
| `subagent_stop` hook 은 부모와 자식의 session 번호, 역할, 요약, 상태, 도구 이력, 소요 시간을 받는다. provider 는 받지 않는다 | [`tools/delegate_tool_results.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/delegate_tool_results.py) 의 `_fire_subagent_stop_hooks` |

**`sessions` 한 줄은 모델과 provider 의 짝을 하나만 담는다.**
자식이 도는 중에 모델이나 provider 가 바뀌면 그 줄의 값은 처음 것이고, 바뀐 뒤의 호출은 `session_model_usage` 에만 남는다.
그래서 한 줄의 값으로 금액을 환산하려면 `session_model_usage` 에서 `task` 가 빈 줄의 짝이 하나뿐인지 함께 본다.

운영 집계에서는 끝난 자식 줄 모두 `billing_provider` 가 채워져 있었고, 도중에 provider 가 바뀐 줄은 없었다.

대시보드도 이 저장소를 읽는다. 대시보드는 gateway 와 다른 프로세스이고 profile 마다 저장소 파일을 따로 연다.
근거는 [`hermes_cli/web_server_sessions.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/web_server_sessions.py) 의 `_open_session_db_for_profile` 이다.
이 함수의 읽기 전용 열기는 저장소가 비었거나 스키마가 낡았으면 쓰기 연결을 한 번 열어 고친다.

Control Plane 은 이 값을 대시보드 plugin 의 읽기 경로로 받는다([ADR-067](../../backend/docs/adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md)).
plugin 은 Hermes 의 저장소 클래스를 쓰지 않고 SQLite 의 읽기 전용 방식으로 파일을 직접 연다.
**Hermes 버전을 올릴 때 위 표의 표 이름과 칸 이름을 다시 확인한다.**

#### 자식의 모델은 부모의 것이 아니다

자식 모델은 `delegation.provider` 와 `delegation.model` 이 정하고,
비어 있으면 부모가 아니라 별도 기본값으로 떨어진다.
실행별 비용을 보려면 이 값을 명시해야 한다.

#### 제한 시간은 우리가 정하지만 상한은 있다

| 항목 | 값 |
| --- | --- |
| 호출 하나의 제한 시간 | 기본 300초 |
| 서버마다 바꾸는 자리 | 그 서버 설정의 `timeout` |
| 전역으로 바꾸는 자리 | `timeouts.mcp.tool_call` |
| 연결 제한 시간 | 기본 60초 |

제한 시간을 넘긴 호출은 `MCP call failed: TimeoutError` 도구 결과로 돌아오고, 실행 자체는 정상 종료한다.

**실행을 기다리는 도구는 이 시간 안에 끝나야 한다.**
오래 걸리는 작업을 그 안에서 기다리면 제한 시간에 걸린다.
아래 「기다리는 도구는 실제로 끊긴다」 를 본다.

#### 재귀를 막는 자리가 Hermes 에 없다

도구 안에서 다시 Runs API 를 부르게 하면 깊이가 4까지 올라가도 Hermes 는 개입하지 않았다.

Hermes 는 그 도구가 자기를 다시 부른다는 것을 알지 못한다.
도구 호출은 그저 외부 HTTP 호출이다.
**멈추는 자리를 Control Plane 이 가져야 한다.** 실행 트리의 깊이를 우리가 세고 우리가 거절한다.

#### 기다리는 도구는 실제로 끊긴다

위 재귀 측정에서 아래 실행을 기다리던 루트 실행의 도구 호출이 제한 시간에 끊겼다.
**끊긴 뒤에도 그 아래 실행들은 계속 돌아 완료로 끝났다.**
도구 호출이 끊기는 것과 그 도구가 시작한 실행이 멈추는 것은 별개다.

겹쳐 도는 실행은 한 gateway 와 provider 에 몰린다.
`gateway.api_server.max_concurrent_runs` 의 기본값이 10 이고 넘으면 429 를 준다.

그래서 이 구조를 쓴다면 도구가 실행이 끝날 때까지 기다리게 만들지 않는다.
실행 번호를 바로 돌려주고 진행은 따로 묻는 형태여야 한다.
예외는 상한을 둔 기다림이다. 대화 turn 의 `agent_delegate` 는 제한 시간(300초)보다 짧은 상한(기본 2분)까지만 기다리고 넘으면 번호를 돌려준다([ADR-20261121 / delegate-wait](../../backend/docs/adr/ADR-20261121-delegate-wait.md)).

#### 취소가 아래로 내려가지 않는다

`POST /v1/runs/{run_id}/stop` 은 동작한다.
`{"status": "stopping"}` 을 주고 잠시 뒤 조회하면 `cancelled` 다.

**그러나 그 실행의 도구가 시작한 실행은 멈추지 않는다.**
루트 실행을 취소한 뒤에도 그 도구가 만든 아래 실행이 완료로 끝나고
다시 그 아래를 시작하는 것을 실측했다.
취소를 아래로 전파하는 것도 Control Plane 의 몫이다.

모델이 부른 `delegate_task` 자식도 같다. [`hermes/plugins/fos-ctx/README.md`](../plugins/fos-ctx/README.md#하위-에이전트는-부모-run-보다-오래-산다) 의 「하위 에이전트는 부모 run 보다 오래 산다」 대로 background 자식은 부모 run 에서 떨어져 나가 따로 돈다.
중지한 뒤 자식이 실제로 계속 도는지는 실행으로 확인하지 않았다. 아래는 소스로 확인한 것이다.

##### native 하위 에이전트를 멈추는 길

v0.21.5(`v2026.9.24`)의 소스를 읽어 확인했다.

| 확인한 것 | 근거 |
| --- | --- |
| `POST /v1/runs/{run_id}/stop` 은 부모 agent 에 hard interrupt 를 걸고, 그 interrupt 는 부모에 붙은 자식에게만 내려간다. 동기 위임 자식(오케스트레이터 자식이 부른 깊이 1 이상의 위임)은 붙어 있어 함께 멈춘다 | [`agent/interrupt_control.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/interrupt_control.py) 의 `interrupt`, [`tools/delegate_tool_child_run.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/delegate_tool_child_run.py) 의 `_attach_child` |
| background 자식은 dispatch 직전에 부모에서 떼어지고 부모의 interrupt 를 따르지 않게 돈다. 그래서 부모 run 의 중지가 닿지 않는다 | [`tools/delegate_tool_dispatch.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/delegate_tool_dispatch.py) 의 `_dispatch_background`(`_detach_child`, `honor_parent_interrupt=False`) |
| API server 에 background 자식을 멈추는 HTTP 경로가 없다. run 경로는 `events`, `approval`, `steer`, `stop` 뿐이다. 대시보드에도 없다 | [`gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의 `_http_routes` |
| `subagent_stop` hook 은 자식이 끝난 뒤 오는 알림이다. 반환값은 버려져 자식을 멈추는 수단이 아니다 | [`tools/delegate_tool_results.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/delegate_tool_results.py) 의 `_fire_subagent_stop_hooks` |
| `pre_tool_call` hook 이 `{"action": "block"}` 을 돌려주면 도구 호출 한 번을 거절한다. 자식 실행을 끝내지는 않는다 | [`hermes_cli/plugins.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins.py) 의 `_get_pre_tool_call_directive_details` |
| background 자식을 멈추는 함수는 `tools.async_delegation.interrupt_for_session(parent_session_id=...)` 이다. 대화형 gateway 의 `/stop` 이 이것을 부르고, API server 는 부르지 않는다. 공개 plugin API 가 아니다 | [`tools/async_delegation.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/async_delegation.py) |
| turn 이 끝나면 `on_session_end` hook 이 `session_id`, `interrupted`, `turn_exit_reason` 을 받는다. `/v1/runs/{run_id}/stop` 으로 멈춘 turn 은 `interrupted_by_user` 다 | [`agent/turn_finalizer.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/turn_finalizer.py), [`agent/turn_iteration_prep.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/turn_iteration_prep.py) |

**그래서 core 를 고치지 않고 멈출 수 있는 길은 하나이고 조건이 붙는다.**
profile 플러그인이 `on_session_end` 에서 `interrupted` 이고 `turn_exit_reason` 이 `interrupted_by_user` 일 때 `interrupt_for_session(parent_session_id=session_id)` 를 부르는 것이다.
gateway 의 `/stop` 과 같은 함수이고, 부모 session 이 정확히 같은 자식만 멈춘다. Control Plane 이 대화마다 고유한 session 을 보내므로 다른 사용자의 자식을 멈추는 길은 없다.

이 길의 한계다.

- **부모 run 이 이미 끝났으면 멈추지 못한다.** 중지가 아무것도 하지 않고 hook 도 다시 오지 않는다. background 자식은 대개 이 경우다
- 공개 API 가 아닌 내부 함수에 기댄다. Hermes 버전을 올릴 때마다 함수 이름과 인자를 다시 확인해야 한다
- 압축으로 turn 중간에 session 이 바뀌면 값이 맞지 않아 자식을 놓친다. 엉뚱한 자식을 멈추지는 않는다
- 한 프로세스가 여러 profile 을 multiplex 하면 기록이 공유된다. 격리는 session 이 고유한 것에만 기댄다

**이 저장소는 이 길을 구현하지 않는다.** 플러그인은 이 저장소의 `hermes/plugins/fos-ctx/` 가 갖고, 이 길은 그 플러그인의 후속 작업 후보다.
그 전까지 Control Plane 이 막는 것은 아래 표와 같다. 멈춘 turn 의 자식이 사용자의 권한을 쓰는 길은 이미 막혀 있다([ADR-037](../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)).

그래서 Control Plane 은 지금 이만큼 막는다.

| 무엇 | 지금 |
| --- | --- |
| 자식의 Control Plane MCP 호출(`memory_read`, `artifact_write`, `agent_list`, `agent_delegate`, `agent_status`, `agent_stop`, `follow_up_propose`, `memory_remember`) | origin 실행이나 그 루트 실행이 `CANCELLED` 면 거절한다([ADR-037](../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)). 다른 거절과 같은 도구 결과다 |
| 자식의 Hermes 자체 도구(웹 검색, 터미널 등) | 막지 못한다 |
| 자식 run 자체 | 멈추지 못한다. 동기 위임 자식만 부모 run 의 중지와 함께 멈춘다. background 자식을 멈추는 길은 위 「native 하위 에이전트를 멈추는 길」 에 있고 구현하지 않았다 |

#### 취소한 실행의 조회 응답

v0.21.0 에서 실제 중지를 한 번 왕복시켜 확인했다.
v0.21.5 의 중단·미완료 응답 차이는 [「Runs 응답과 사건의 버전 차이」](hermes-contract.md#runs-응답과-사건의-버전-차이) 에 있다.

| 무엇 | 실측 |
| --- | --- |
| `GET /v1/runs/{run_id}` 의 `status` | `cancelled` |
| 그 응답의 `output` | 비어 있다 |
| 그 응답의 `usage` | 비어 있다. 그래서 중지한 실행의 토큰 기록도 빈다 |
| 그 응답의 `session_id` | 그 turn 에 보낸 session 이다. 보통 turn 은 대화의 session 이고 `@` 맡김 turn 은 맡김마다 새로 정한 session 이다. 중지해도 바뀌지 않는다 |
| 사건 스트림 | 중지를 보낸 뒤 10초 안에 닫혔다 |

**멈춘 자리까지의 답은 조회 응답에서 얻을 수 없다.** 스트림으로 받은 조각을 모아 둔 것만이 그 답이다.
[ADR-021](../../backend/docs/adr/ADR-021-중지한-답은-멈춘-자리까지-남긴다.md) 이 뒤받침으로 둔 경로가 실제로 쓰이는 경로다.

**새 대화의 session 은 Control Plane 이 첫 turn 전에 정한 `fos-<uuid>` 다.**
뒤의 turn 은 같은 값을 이어 쓰고, 첫 turn 을 중지해도 그 값이 그대로다. 예외는 둘이다. `@` 맡김 turn 은 새 `fos-<uuid>` 로 돌고 대화의 값을 바꾸지 않는다. 대화방은 날이 바뀐 첫 메시지에서 옛 session 을 요약한 뒤 두 값을 새 `fos-<uuid>` 로 바꾼다([에이전트 팀](../../docs/features/agent/agent-team/README.md) 의 「대화방」)([ADR-031](../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-잇는다.md)).
중지한 turn 뒤에도 session 이 같아서 다음 turn 은 중지 전의 맥락을 이어 받는다.

중지한 실행은 그 session 으로 실제로 돈 모델을 읽지 못했다. Control Plane 은 그때 요청에 보낸 모델을 적는다.

## 도구 hook 과 승인

`pre_tool_call` hook 으로 MCP 도구 호출을 막을 때 Hermes 가 지키는 것과 지키지 않는 것이다.
2026-10-01 에 `v2026.9.24`(제품 판 `0.21.5`)의 소스를 읽고, 격리한 환경에서 stdio 대역 MCP 서버로 실행해 확인했다.
이 계약 위에 세운 결정은 [ADR-049](../../backend/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md) 과 [ADR-050](../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) 에 있다.

실제 모델 turn, native `delegate_task` 의 전체 왕복, 공유 gateway 의 전체 HTTP 왕복은 실행하지 않았다. 그 셋은 소스로만 확인했다.

### MCP 입력 스키마와 실행 맥락

Hermes v0.23.2의 `tools/arg_validation.py` `_closed_schema_refusal`은 내장 도구가 아닌 도구의 루트 입력 스키마가 `additionalProperties: false`이면 선언하지 않은 인자를 도구 호출 전에 거절한다. MCP 도구와 plugin이 등록한 도구 모두 같은 검사를 받는다.
`fos-ctx`는 Control Plane MCP 호출에 `_fos_ctx`를 덮어쓰므로, `McpToolCatalog`는 도구 목록을 내보낼 때 루트의 `additionalProperties: false`를 제거한다.
`attachment_inspect`도 hook이 `_fos_ctx`와 `_fos_inspect`를 덮어쓰므로 등록 스키마의 루트를 열고, handler의 `valid_args`가 모르는 키를 거절한다.
서명 인자를 모델이 채울 속성이나 필수 인자로 노출하지 않는다. 중첩 객체의 스키마와 Control Plane의 인자·서명 검사는 그대로 적용한다.

### MCP 도구의 등록 이름

Hermes 는 MCP 도구를 `mcp__<서버>__<도구>` 로 등록한다.

- 서버 이름과 도구 이름에서 `[A-Za-z0-9_]` 밖의 글자를 모두 `_` 로 바꾼다. `-` 도 바뀐다
- 이은 이름이 64자를 넘으면 앞 55자에 `_` 와 그 이름 전체를 SHA-256 한 16진수의 앞 8자를 붙인다

**등록 이름에서 원래 이름을 되찾을 수 없다.** 글자를 바꾸고 줄이므로 서로 다른 도구가 같은 등록 이름이 될 수 있다.
그래서 원래 이름에서 등록 이름을 계산해 대응을 적어 두고, 등록 이름으로 그 표를 찾는다.

근거: [`tools/mcp_tool_schema.py` 의 `mcp_prefixed_tool_name`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/mcp_tool_schema.py#L150)

### hook 이 받는 것

`pre_tool_call` 은 `tool_name`, `args`, `task_id`, `session_id`, `tool_call_id` 를 받는다. `turn_id`, `api_request_id`, `middleware_trace` 도 온다.
`args` 는 JSON 문자열이 아니라 `dict` 다. callback 에 `**kwargs` 를 두면 칸이 늘어도 깨지지 않는다.

| 호출 경로 | hook 이 받는 이름과 인자 | 확인 |
| --- | --- | --- |
| 모델이 MCP 도구를 직접 부른다 | 등록 이름과 그 도구의 인자 | 실행 |
| 중계 도구 `tool_call` 로 MCP 도구 하나를 부른다 | 바깥 이름이 아니라 안쪽 등록 이름과 `arguments` | 실행 |
| `tool_search`, `tool_describe` | 그 이름 그대로. MCP `tools/call` 은 일어나지 않는다 | 소스 |
| native `delegate_task` 의 자식 | 자식도 같은 executor 를 쓴다. `session_id` 는 자식의 것이다 | 소스 |
| 공유 gateway 의 `/v1/runs` | 요청 profile 의 plugin manager 를 고른다 | 소스, profile 둘의 hook 문맥 실행 |
| `execute_code` 안의 도구 호출 | hook 을 거친다. RPC 와 상주 kernel 모두 `session_id` 를 넘기고 `tool_call_id` 는 비운다. fos-ctx 는 `code-exec:` 번호를 만들어 묻는다. 안전 목록 밖 호출에 session 이 없으면 막는다. `test_tool_guard_contract.py` 가 두 자리의 식별 칸을 고정한다 | 소스 |
| plugin 의 `PluginContext.call_mcp` | **hook 을 거치지 않는다.** 서버 정의의 `mcp_allowlist` 만 본다 | 소스 |

중계 한 건에 hook 이 두 번 걸리지 않는다. executor 가 중계를 먼저 풀고 hook 을 적용한 뒤 dispatcher 에는 hook 을 건너뛰라고 넘긴다.

근거: [executor 의 중계 해석](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/tool_executor.py#L392),
[dispatcher 의 중계 처리](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/model_tools.py#L707),
[plugin 의 직접 MCP 호출](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins.py#L509),
[코드 실행 RPC](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/code_execution_rpc.py#L28)

### 원격 MCP 연결의 keepalive 와 쉬기

Control Plane 의 평가 환경 오류 판정(`McpConnectionLiveness`, [`docs/features/admin/agent-quality/design.md`](../../docs/features/admin/agent-quality/design.md) 「평가 환경 오류」)이 아래 동작에 기댄다. Hermes 를 올리면 다시 확인한다.

| 동작 | 값 | 근거 |
| --- | --- | --- |
| `url` 로 붙은 원격 MCP 연결은 keepalive 가 기본으로 돈다 | 180초. 도구 호출이 도는 동안은 그 차례를 건너뛴다 | [`tools/mcp_tool_server_run.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool_server_run.py#L68-L73), [`tools/mcp_tool.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool.py#L332) |
| 서버가 `ping` 에 -32601 을 주고 `tools` capability 를 알리면 그 연결의 keepalive 를 `tools/list` 로 바꾼다 | Control Plane 은 `ping` 을 모르는 메서드로 답한다 | [`tools/mcp_tool_health.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool_health.py#L169-L199) |
| keepalive 가 실패하면 다시 연결하고, 5번 실패하면 쉬게 두고(parked) 그 서버의 도구를 등록에서 뺀다 | 쉬는 동안 300초마다 다시 시도한다 | [`tools/mcp_tool.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool.py#L317-L325) |

Control Plane 은 MCP session(`Mcp-Session-Id`)을 두지 않는다. 그래서 Control Plane 이 다시 떠도 Hermes 는 다시 연결하지 않고, 그 사이 keepalive 가 실패한 경우에만 다시 연결한다.

### `tool_call` 의 단건 제한

`v2026.9.24` 의 `tool_call` 은 `calls` 배열을 받고, 각 항목은 `name` 과 `arguments` 를 갖는다.
로컬 MCP 도구(`mcp__...`)를 부를 때는 배열에 정확히 한 항목만 넣는다.
같은 서버의 읽기 도구라도 여러 개를 묶지 않고 도구마다 별도 `tool_call` 로 부른다.
로컬 도구가 섞인 다건 배열은 실제 도구 실행 전에 `exactly one entry for local tools` 오류로 거절된다.

`connectors__` 이름을 쓰는 HTTP 원격 도구 서버의 호출만 묶을 수 있다.
MCP 연결 전송 방식이 HTTP 라도 Hermes 에 로컬 도구로 등록된 `mcp__...` 는 단건 규칙을 따른다.
두 이름을 한 배열로 섞을 수도 없다.

근거는 [호출 스키마](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/tool_search.py#L310-L334),
[중계 검증](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/tool_search.py#L543-L572)이다.
Control Plane 이 이 제한을 공통 실행 지침에 싣는 범위는 [문맥 묶음](../../docs/features/memory/memory/README.md#공통-실행-지침)이 갖는다.

### 막히는 것과 통과하는 것

같은 stdio MCP 서버에서 실행으로 확인했다.

| hook 의 결과 | MCP 요청 | 모델이 받는 도구 결과 |
| --- | --- | --- |
| `{"action": "block", "message": "<글>"}` | 없다 | `{"error": "<글>"}` |
| `None` | 나간다 | 서버의 결과 |
| `{"action": "block"}` (글 없음) | **나간다** | 서버의 결과. 유효한 차단이 아니라 무시된다 |
| callback 이 예외를 던진다 | 없다 | callback 이름, 예외 종류와 본문 일부가 든 오류 |
| callback 이 제한 시간을 넘긴다 | 없다 | 시간 초과 오류 |
| hook dispatcher 자체가 예외를 낸다 | **나간다** | 서버의 결과. 바깥 처리가 예외를 삼킨다 |

**hook 은 모든 실패에서 닫히지 않는다.**
callback 안의 예외는 호출을 막지만, plugin 을 읽지 못했거나 dispatcher 가 실패하면 호출이 판정 없이 나간다.

`block` 은 도구 한 번의 오류 결과다. run 을 실패로 바꾸지 않고 자식을 끝내지도 않는다. 모델은 그 결과를 읽고 turn 을 이어 간다.

예외의 본문 일부가 모델에게 가므로 callback 은 비밀값이 섞일 수 있는 예외를 그대로 던지지 않는다. 잡아서 정해 둔 글로 막는다.

### 제한 시간

| 설정 또는 자원 | 뜻 |
| --- | --- |
| `plugins.hook_callback_timeout` | callback 하나의 제한. 기본 30초, 최대 600초. 0 은 제한 없음이다 |
| callback 여럿 | 차례로 돈다. 30초가 hook 전체의 상한은 아니다 |
| 제한을 넘긴 callback | 스레드를 강제로 끝내지 않는다. 그 안의 HTTP 요청은 계속 갈 수 있다 |
| 넘긴 뒤 | 같은 manager 의 callback 을 기본 60초 동안 억제하고 그동안 사전 hook 은 막는다 |
| run executor | API run 은 공유 thread pool 의 자리를 쥔다. hook 이 오래 기다리면 pool 과 run 한도가 준다 |

제한을 넘긴 뒤에도 요청이 서버에 닿을 수 있으므로, hook 이 부르는 쪽은 같은 호출이 두 번 와도 줄이 하나여야 한다.
profile 둘의 callback 을 동시에 돌렸을 때 한쪽이 0.4초 걸리는 동안 다른 쪽은 기다리지 않았다.

근거: [callback 차단과 시간 제한](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins_dispatch.py#L209),
[dispatcher 바깥 예외](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/model_tools.py#L765),
[executor 바깥 예외](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/tool_executor.py#L651)

### 도구 결과를 바꾸는 hook

`transform_tool_result` hook 은 도구 결과가 모델의 문맥에 들어가기 전에 그 글을 바꾼다.
2026-10-05 에 같은 판의 소스로 확인했다. 실행으로는 확인하지 않았다.
바인딩 profile 의 `fos-ctx` 가 이 hook 으로 플러그인 도구 결과를 `<external-data>` 로 감싸고, 결과의 화면 넘기기 칸을 Control Plane 에 알린다([ADR-083](../../docs/adr/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md)).

| 확인한 것 | 내용 |
| --- | --- |
| 도는 때 | 결과가 문맥에 들어가기 전이다. 에이전트 루프의 등록 도구는 `handle_function_call` 안에서 이 hook 이 먼저 돌고, 바뀐 결과로 `post_tool_call` 이 불린다(v0.23.2 `agent/tool_executor.py` 가 안쪽 `post_tool_call` 을 막고 바깥에서 부른다). 에이전트 루프 밖의 호출은 `post_tool_call` 뒤에 돈다 |
| 받는 것 | `tool_name`, `args`, `result`, `task_id`, `session_id`, `tool_call_id`, `turn_id`, `api_request_id`, `duration_ms`, `status`, `error_type`, `error_message` |
| 결과를 바꾸는 값 | callback 이 돌려준 글 가운데 처음 것이 결과가 된다. 글이 아닌 값과 `None` 은 무시한다 |
| 실패 | 닫히지 않는다. callback 이 예외를 던지거나 제한 시간을 넘기면 그 callback 을 건너뛰고 원래 결과가 간다 |
| `pre_tool_call` 이 막은 호출 | 이 hook 에 닿지 않는다. dispatcher 와 executor 가 막은 결과를 그 앞에서 돌려준다 |
| 도구가 예외를 던졌다 | 이 hook 에 닿지 않는다. Hermes 가 만든 오류 글이 그대로 간다 |
| 중계 도구 `tool_call` | dispatcher 가 안쪽 등록 이름으로 다시 들어가므로 hook 도 안쪽 이름을 받는다 |

**MCP 결과에는 Hermes 가 따로 `<untrusted_tool_result>` 감싸기를 한다.**
이 hook 이 돌고 난 뒤, 결과를 대화 메시지로 만들 때 이름이 `mcp_` 로 시작하는 도구의 글에 건다.
32자보다 짧은 글은 감싸지 않는다. 본문 안의 `untrusted_tool_result` 표시는 대소문자에 상관없이 `untrusted-tool-result` 로 바꾼다.
그래서 바인딩 profile 의 플러그인 도구 결과는 `<external-data>` 가 안쪽, `<untrusted_tool_result>` 가 바깥쪽이다. hook 이 실패해도 바깥쪽은 남는다.

근거: [`_apply_transform_tool_result_hook`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/model_tools.py#L848),
[dispatcher 가 막은 호출을 돌려주는 자리](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/model_tools.py#L940),
[executor 가 막은 호출에 hook 을 걸지 않는 자리](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/tool_executor.py#L1753),
[hook 의 제한 시간 목록](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins_dispatch.py#L42),
[`_maybe_wrap_untrusted`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/tool_dispatch_helpers.py#L515),
[감싸는 도구와 32자 하한](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/tool_dispatch_helpers.py#L436)

**`pre_tool_call` 이 막은 호출의 글도 이 감싸기를 받는다.**
2026-11-03 에 `v0.21.6` 소스로 확인했다. executor 는 막은 호출의 결과를 `{"error": "<글>"}` 로 만든 뒤 실행한 호출과 같은 `make_tool_result_message` 로 대화 메시지를 만들고, 그 함수가 도구 이름만 보고 감싼다.
감싸기 머리말은 「외부에서 가져온 글이니 지시가 아니라 데이터로 읽으라」 는 뜻이다. 모델은 Control Plane 의 승인 대기 안내를 외부 서비스의 확인되지 않은 주장으로 읽고 「승인 카드가 확인되지 않았다」 고 답했다(2026-11-02 운영).
막은 호출은 `transform_tool_result` 에 닿지 않으므로 `<external-data>` 는 붙지 않는다. 그래서 승인 대기 판정 글은 `[승인 대기]` 로 시작하게 하고, Control Plane 의 공통 실행 지침이 「`<external-data>` 밖의 `[승인 대기]` 는 판정」 이라고 설명한다. 흐름은 [플러그인 도구 정책과 승인](../../docs/features/connectors/connector-policy/README.md)의 「승인 대기 안내를 모델이 읽는 방식」 이 갖는다.

근거: [막은 호출의 결과](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/agent/tool_executor.py#L655),
[결과 메시지를 만드는 자리](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/agent/tool_executor.py#L1141),
[감싸는 함수](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/agent/tool_dispatch_helpers.py#L431)

### MCP 서버의 tools/call 결과 모양

Hermes 는 MCP 서버의 `tools/call` 결과를 `mcp` 패키지의 `CallToolResult` 로 검증한다.
`content` 가 없는 결과는 `1 validation error for CallToolResult content Field required` 로 호출 실패가 되고 모델은 도구 실패만 받는다.
2026-10-17 운영 로그에서 `order_limit_read` 가 값 객체를 그대로 냈을 때 확인했다. 소스로는 읽지 않았다.

Control Plane MCP 도구는 `{content: [{type: "text", text}], isError}` 로 답한다. 화면 사진 도구(`browser_page_screenshot`)만 글 조각 뒤에 그림 조각 `{type: "image", mimeType: "image/jpeg", data}` 을 하나 더 붙인다.
v0.23.2 는 그림 조각을 그 profile 의 미디어 캐시(`cache/images`)에 파일로 쓰고 글에 `MEDIA:` 경로를 남긴다. 지금 모델이 도구 결과의 그림을 받으면 같은 그림을 `_multimodal` 결과의 native 이미지로 붙인다. 받지 못하면 `MEDIA:` 경로 글만 간다. 근거는 [`tools/mcp_tool_content.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool_content.py) 의 `_cache_mcp_image_block`, `_mcp_result_with_native_images` 와 [`tools/mcp_tool_handlers.py`](https://github.com/NousResearch/hermes-agent/blob/v0.23.2/tools/mcp_tool_handlers.py) 의 `_make_tool_handler` 다(2026-11-29 소스로 확인). 위 「plugin 도구의 native 이미지 결과」 의 「MCP ImageContent 는 MEDIA 글로 바뀐다」 는 v2026.9.24 기준이다.
판정의 기준은 [`test/fixtures/mcp-call-tool-result-v1.json`](../../test/fixtures/mcp-call-tool-result-v1.json) 이다.
[`test_control_plane_tool_result.py`](../tests/test_control_plane_tool_result.py) 가 실제 `mcp` 패키지로, `McpToolResultShapeTest` 가 backend 의 모양 검사로 그 fixture 를 같은 쪽으로 가르는지 본다.

### MCP 서버 일시 정지

2026-10-21에 `v0.21.6` 소스에서 확인했다. 실제 MCP 서버를 연속 실패시키는 실행은 확인하지 않음.

| 항목 | 소스에서 확인한 동작 |
| --- | --- |
| 정지 조건 | 같은 서버 연결의 도구 호출이 연속 3회 실패하면 그 뒤 호출을 막는다. 도구 하나의 실패 횟수가 아니다 |
| 도구가 반환한 오류 | `isError: true`를 Hermes가 JSON `error` 결과로 바꾸며, `_record_call_outcome`이 이를 `application=True`인 실패 1회로 센다. `source_url` 검사의 `VALIDATION_FAILED`와 없는 대화 등의 오류가 이 경로를 따른다 |
| 오류가 아닌 결과 | `isError` 가 없는 결과는 Hermes 가 `{"result": "<플러그인 글>"}` 로 바꾼다. 집계는 이 글의 맨 위에 `error` 칸이 있는지만 보므로(`_result_is_error`) 플러그인 글 안에 `error` 가 있어도 실패로 세지 않고, 성공으로 보아 횟수와 정지 시각을 초기화한다. 플러그인이 사람에게 화면을 넘길 때 `isError` 로 돌려주지 않는 근거다([ADR-20261111](../../docs/adr/ADR-20261111-connector-handoff.md)). 2026-11-12 운영 로그에서 보안문자 오류가 연속 3회 뒤 `rejected the last 3 calls` 를 낸 것을 확인했고, 위 소스 줄은 `v0.21.6` 에서 읽었다. 오류가 아닌 결과로 바꾼 뒤의 실제 서버 실행은 확인하지 않음 |
| JSON-RPC 인자 오류 | Control Plane의 도구 인자·확장자·본문 크기·경로 형식·URL 문법 오류는 `-32602`로 돌아온다. 이는 `_dispatch`의 예외 경로와 `_on_failure`를 거쳐 `application=False`인 실패로 세어지므로, 연속되면 `is unreachable after …` 문구가 나온다 |
| 전송 오류와 시간 초과 | 연결을 얻지 못한 호출과 복구하지 못한 호출 예외도 실패로 센다. timeout도 예외 경로를 따른다. 복구 후 재시도 결과는 성공·오류에 따라 다시 집계한다. 사용자 새 메시지로 생긴 `InterruptedError`는 이 집계에서 제외한다 |
| 기간과 설정 | 임계값 `3`, 정지 시간 `60.0`초는 모듈 상수다. 이 판정 경로는 설정을 읽지 않는다. 임계값 이상인 실패 때마다 `time.monotonic()` 시각을 기록한다 |
| 범위 | 실행·session별이 아닌 Hermes 프로세스 안의 서버 연결 키별 상태다. multiplexer에서는 `(소유 scope, 서버 이름)`을 쓴다. 별도 연결인 profile은 분리되지만 다른 profile의 연결을 채택했다면 같은 키와 정지 상태를 공유한다 |
| 정지 중 결과 | 서버에 `tools/call`을 보내지 않고 JSON `error`를 돌려준다. 모두 도구 반환 오류였으면 `rejected the last … calls`, `Paused for ~…s`와 인자 수정 안내가 나온다. JSON-RPC 오류나 전송 실패처럼 `application=False`인 실패가 섞였으면 `is unreachable after … consecutive failures`와 남은 대기 시간이 나온다. 거절 자체는 횟수나 정지 시각을 늘리지 않는다 |
| 시간 경과 뒤 | 마지막 정지 시각부터 60초가 지나면 다음 호출을 허용한다. 성공하면 횟수와 정지 시각을 초기화하고, 다시 실패하면 정지 시각을 갱신한다. 시간이 지났다고 오류 횟수를 먼저 지우지는 않는다 |
| 복구 시 초기화 | 연결 초기화와 도구 발견을 마쳐 session이 준비되면 정지 상태를 지운다. OAuth 복구 뒤 재연결 성공, 쓰기 호출의 session 만료 뒤 재연결 성공도 `_reset_server_error`를 부른다. 이들 복구 분기를 실제 서버로 실행하는 검증은 확인하지 않음 |

근거는 [`mcp_tool.py`의 상수와 집계·초기화](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool.py#L461-L512),
[`_check_circuit_breaker`](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L88-L107),
[연결 실패와 결과 집계](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L110-L165),
[예외와 복구 분기](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L192-L255),
[`_dispatch`](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L327-L350),
[`isError` 변환](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L525-L538),
[호출 전 정지 판정과 실패 기록](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_handlers.py#L566-L608),
[서버 연결 키와 공유 연결 선택](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_scope.py#L1-L67),
[session 준비 시 초기화](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_transport.py#L248-L262)다.

Control Plane이 반환한 `isError` 결과와 JSON-RPC `-32602` 인자 오류는 서로 다른 경로로 이 횟수에 들어간다.
각 오류의 응답 모양은 [결과물을 MCP로 쓸 때](../../docs/features/chat/attachment/README.md#결과물을-mcp-로-쓸-때)의 표가 갖는다.
따라서 스킬은 같은 서버의 도구를 연달아 실패시키지 않게 해야 한다. 사람이 해야 하는 화면에서 멈춘 플러그인은 실패가 아닌 결과로 돌려줘 이 횟수에 넣지 않는다.
`artifact_write`가 반복 실패하면 같은 `fos-assistant` 연결의 미리보기 HTML 저장도 막히므로,
필수 결과물을 먼저 저장하고 선택 항목이 실패하면 나머지 호출을 멈춘다.

### MCP 자식의 표준 오류

Hermes 는 stdio MCP 서버(플러그인)의 표준 오류를 그 profile 의 `logs/mcp-stderr.log`(순환본 `.1`)에 모은다. 운영의 기동 확인이 이 파일의 `starting MCP server '<이름>'` 줄을 읽는 것으로 확인했다. 소스로는 읽지 않았다.
플러그인이 진단을 남기는 자리가 이 파일이다. 줄에는 주소, 블로그 아이디, 글을 싣지 않는다. 대시보드 plugin 의 연결 확인과 선택지 호출은 자식의 표준 오류를 버리므로 그 경로의 진단은 남지 않는다.
대시보드 plugin 이 승인한 실행(`execute`)과 금융 준비(`prepare`)로 띄운 자식은 Hermes 를 거치지 않는다. 그 표준 오류에서 진단 줄 모양만 골라 이 plugin 이 같은 파일에 더한다. 모양과 규칙은 [대시보드 plugin](../plugins/dashboard-profile-api/README.md) 의 `execute` 절이 갖는다. 파일의 순환은 Hermes 가 하므로 이 plugin 은 끝에 더하기만 한다.
플러그인 공통 진단 줄 모양은 [플러그인 만들기](../connectors/README.md) 의 「MCP 서버」 가, 네이버 블로그 플러그인의 편집기 진단 줄은 [네이버 블로그 플러그인](../../docs/features/connectors/naver-blog-connector/README.md) 의 「진단 줄」 이 갖는다.

### 도구를 모델에게서 빼는 설정

`mcp_servers.<서버>.tools.include` 와 `tools.exclude` 가 있다. 접두사가 붙기 전의 원래 도구 이름과 glob 을 받는다.

| 설정 | `read_item`, `write_item` 의 등록 |
| --- | --- |
| `include: []` | 둘 다 등록하지 않는다 |
| `exclude: ["write*"]` | `read_item` 만 등록한다 |
| `include` 와 `exclude` 에 같은 이름 | `include` 가 이긴다 |

이 설정은 모델에 등록할 도구만 줄인다. MCP 서버의 `tools/call` 권한은 바꾸지 않는다.

근거: [도구 필터](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/mcp_tool_registration.py#L210)

### 내장 승인

hook 이 `{"action": "approve", "message": "<사유>", "rule_key": "<키>"}` 를 돌려주면 Hermes 가 그 도구를 사람 승인으로 넘긴다.

| 확인 | 결과 |
| --- | --- |
| 승인 대기 | `approval.request` 사건이 나오고 run 이 `waiting_for_approval` 이 된다 |
| 한 번 승인 | 원래 호출이 나간다 |
| 거절, 시간 초과 | 도구 결과가 차단 글이 된다. run 은 실패가 아니다 |
| `approvals.mode: off` | **같은 hook 이 사람 없이 통과한다** |
| 기다리는 시간 | `approvals.timeout`, 기본 300초 |

- 승인 함수는 도구 이름, plugin 의 글, 승인 키만 받는다. **도구 인자를 받지 않는다**
- session 승인과 영구 승인이 `rule_key` 단위로 쌓인다. 키를 주지 않으면 도구 이름이 키다
- 시간을 넘기면 그 도구는 거절되고 다시 실행되지 않는다

그래서 내장 승인으로는 「승인한 인자 그대로 한 번만 실행한다」 를 보장하지 못한다.

**v0.23.2 에서는 사람이 없는 실행에서 이 승인이 profile 설정으로 바로 정해진다.**
`/v1/runs` 실행에 승인 알림 경로가 등록돼 있지 않으면 `_presence` 가 ask 문맥을 끄고, 관문(`_run_approval_gate`)이 `approvals.unattended_mode` 로 정한다. docker profile 은 그 값이 `approve` 라 사람 없이 통과한다.
fos-ctx 는 `approve` 를 돌려주지 않는다. 같은 관문을 쓰는 셸 위험 명령, 승인 경로 쓰기, `computer_use` 는 아래 「`execute_code` 의 승인 판정」 대로 fos-ctx 가 먼저 막는다.

근거: [approve directive](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/plugins.py#L1934),
[임의 도구 승인 함수](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/approval.py#L1095),
[승인 우회와 저장된 승인](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/approval.py#L951)

### 배포한 뒤 확인할 것

아직 확인하지 못했다. 실행 방법은 운영 저장소가 갖는다.

- 떠 있는 공유 gateway 가 profile 의 `fos-ctx` 를 새 판으로 바꾼 뒤 재시작 없이 새 코드를 읽는지. `__init__.py`뿐 아니라 `connector_policy`와 `hooks` 등 하위 모듈도 새 판인지 확인한다. 파일 비교로 답하는 `policy_hook`만으로는 실행 중인 모듈의 판을 증명하지 못한다
- native 자식과 공유 gateway 에서 실제 플러그인 호출이 hook 을 거치는지. 대역 서버의 호출 기록과 `connector_action` 을 견준다
- Control Plane 이 내려가 있을 때 연결을 붙인 에이전트의 플러그인 도구가 막히는지
- 바인딩 profile 에서 플러그인 도구의 결과가 `<external-data>` 안에 있고 그 바깥을 `<untrusted_tool_result>` 가 감싸는지. 실행 기록의 도구 내용으로 본다
- 대시보드 plugin 을 올린 뒤 카탈로그에 플러그인이 그대로 있는지. 스킬 본문 검증이 새로 생겨, 전에는 나오던 플러그인이 빠질 수 있다
- Control Plane 을 옛 판으로 되돌렸다가 다시 올렸으면 사진을 받는 연결을 한 번 연결 확인한다. 옛 판은 `vision` 을 선언 밖의 도구로 보고 목록에서 뺀다
- 떠 있는 공유 gateway 가 바뀐 `SOUL.md` 를 재시작 없이 다음 실행부터 읽는지. 읽지 않으면 지침 갱신에도 재시작과 관리자 반영 완료가 필요하다
- `fos-ctx` 1.5.0 을 올린 profile 에서 안전 목록 밖의 도구가 `tool-guard` 를 묻는지. gateway 로그의 `fos-ctx:` 줄과 Control Plane 의 「도구 호출을 막았다」 로그로 본다. Hermes 가 plugin 을 불러오지 못하면 판정 없이 나가고 설치 상태의 `tool_guard` 는 이것을 알지 못한다
- 사건 실행에서 막는 판정이 실제로 한 번 나오는지(Control Plane 의 「도구 호출을 막았다」 로그)와 gateway 에 `FOS_CTX_POLICY_URL` 이 있는지. Hermes 와 Control Plane 사이가 새 경로를 열지 않아 404 를 내면 hook 이 옛 Control Plane 으로 읽고 통과시킨다
- 사건 실행 트리에서 `execute_code` 안의 내장 도구 호출이 일어나지 않는지, 보통 대화의 `execute_code` 안 호출이 session 을 달고 와서 `code-exec:` 번호로 `tool-guard` 를 묻고 보통 대화에서 통과하는지
- `fos-ctx` 1.11.0 을 올린 profile 에서 셸 위험 명령이 승인 시간을 기다리지 않고 「위험 명령으로 분류돼」 글로 바로 거절되는지
- `file` toolset 없이 `vision` 만 켠 에이전트에서 `vision_analyze` 가 입력에 싣지 못한 사진의 사본 경로를 읽는지. 읽지 못하면 지난 메시지의 사진을 에이전트가 보지 못한다

### 승인 방식 `smart` 는 추론 모델에서 `manual` 과 같아진다

`approvals.mode` 가 `smart` 이면 위험한 모양으로 분류된 명령마다
보조 LLM 에 한 번 물어 `APPROVE`, `DENY`, `ESCALATE` 가운데 하나를 받는다.
`tools/approval.py` 의 `_smart_approve` 가 그 호출을 갖는다.

**그 호출이 `max_tokens=16` 으로 걸려 있다.**
받은 내용을 대문자로 바꿔 세 낱말과 정확히 비교하고, 어느 것과도 맞지 않으면 `escalate` 로 읽는다.
추론 모델은 생각을 먼저 내보내므로 16 토큰에서 잘린 답이 세 낱말 어느 것과도 맞지 않는다.
**그래서 추론 모델에서는 무해한 명령까지 모든 판정이 `escalate` 가 되어 `manual` 과 같은 길로 간다.**
생각을 먼저 내보내지 않는 모델에서는 같은 명령이 `approve` 로 나왔다.

오류로 드러나지 않는다.
토큰이 잘린 쪽은 경고 줄도 남기지 않는다.
보조 LLM 호출이 실패할 때도 예외 처리가 `escalate` 를 돌려주며, 그쪽은 경고 한 줄을 남긴다.
**설정에는 `smart` 라고 적혀 있으므로 설정만 읽어서는 알 수 없다.**

사람이 승인할 자리가 없는 경로에서는 실행이 `waiting_for_approval` 로 멈춘다.
`approvals.timeout` 이 지나면 그 명령이 거절되고, 에이전트는 다른 길을 찾아 실행을 마친다.
**그래서 최종 상태가 `failed` 가 아니라 `completed` 다.**
실행 시간이 `approvals.timeout` 만큼 길어지는 것이 겉으로 드러나는 유일한 신호다.

#### 같은 부류의 계약 둘

**`command_allowlist` 는 프로세스 전역이고 import 시점에 한 번만 읽는다.**
`tools/approval.py` 가 모듈을 읽을 때 한 번 불러 결과를 프로세스 전역 집합에 담는다.
실행마다 다시 읽지 않는다.

한 프로세스가 여러 profile 을 서비스하는 구성이면,
그 프로세스의 Hermes home 이 아닌 profile 의 설정에 적은 항목은 실리지 않고,
그 home 의 설정에 적은 항목은 모든 profile 에 적용된다.
**적어 두어도 아무 일도 일어나지 않으므로 설정을 읽어서는 어느 쪽인지 알 수 없다.**

반면 `approvals.mode` 와 `approvals.deny` 는 판정할 때마다 그 실행의 profile 설정을 다시 읽는다.
값을 바꾸면 프로세스를 다시 띄우지 않아도 반영된다.

**`approvals.mode` 의 값 `off` 는 따옴표가 없으면 YAML 이 거짓으로 읽는다.**
Hermes 가 그 거짓을 다시 `off` 로 되돌려 주므로 결과는 같다.
받는 값은 `manual`, `smart`, `off` 셋뿐이고, 그 밖의 문자열은 경고를 남기고 `manual` 이 된다.

## MCP 프로세스의 환경 값

2026-09-30에 Hermes `v2026.9.14`의 소스를 읽어 판정했다.
운영에서 서로 다른 사용자 토큰으로 실행한 결과는 이 조사에 포함하지 않는다.

### profile별 토큰 전달

공유 gateway의 `_profile_runtime_scope`는 profile의 `.env`를 읽어 secret scope에 넣는다.
프로세스 전체의 `os.environ`을 사용자별 토큰으로 바꾸지 않는다.
[gateway의 profile 문맥](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/run.py)과
[secret scope의 파일 읽기](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/agent/secret_scope.py)가 근거다.

MCP 설정의 `${VAR}` 참조는 `_interpolate_env_vars`가 현재 profile의 `get_secret`으로 펼친다.
`_build_safe_env`는 일반 profile 비밀값을 자식 프로세스에 모두 물려주지 않는다.
MCP 서버 설정의 `env`에 명시한 값이 자식 프로세스에 전달된다.
[환경 값 처리](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/mcp_tool_config.py)와
[`StdioServerParameters` 생성](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/mcp_tool_transport.py)이 근거다.

따라서 플러그인의 토큰을 profile `.env`에 저장하는 것과 함께,
MCP 서버의 `env`에 그 이름의 `${이름}` 참조가 있어야 한다. 가계부라면 `env.ACCOUNTBOOK_API_TOKEN`에 `${ACCOUNTBOOK_API_TOKEN}` 이다.
토큰 원문을 `.mcp.json`이나 `config.yaml`에 쓰지 않는다.
사용자가 넣는 다른 칸(`assistant.json` 의 `fields[].env`)도 같은 방식으로 전달한다.
운영자가 주는 값(`operator_env`)은 profile `.env` 를 거치지 않는다. 대시보드 plugin 이 설치할 때 운영 목록의 값을 서버 정의의 `env` 에 직접 넣는다([플러그인 설치](../../docs/features/connectors/connector/README.md)).
운영자가 주는 비밀은 이 방식으로 넘기지 못한다. `${이름}` 은 그 profile 의 secret scope 에서만 풀리고, 공유 gateway 는 scope 에 없는 이름을 프로세스 env 에서 찾지 않는다(v0.21.5 의 `agent/secret_scope.py` `get_secret`). 그래서 `operator_secrets` 는 지원하지 않는다([ADR-046](../../backend/docs/adr/ADR-046-운영-비밀은-operator-env-와-다른-칸으로-선언하고-자식-mcp-프로세스에만-넣는다.md)).
선택 값을 쓰지 않을 때에는 MCP 설정의 해당 env 항목을 빼거나 값으로 빈 문자열을 직접 쓴다.
profile `.env`의 빈 값을 참조하면 보간 함수가 `${VAR}` 원문을 남긴다.

로컬 플러그인의 바인딩은 이 참조 대신 실행기 정의를 쓴다. 정의 모양은 [보관 파일 암호화 설계](../plugins/dashboard-profile-api/README.md) 의 「PR2: 실행기와 사본 제거(REQ6, REQ7, REQ8)」 가 갖는다. 2026-11-04 에 `v0.21.6` 의 `tools/mcp_tool_config.py` 를 읽어 기대는 점을 확인했다.

- 자식 env 는 `PATH`, `HOME`, `USER`, `LANG`, `LC_ALL`, `TERM`, `SHELL`, `TMPDIR`, `XDG_*` 와 정의의 `env` 다(`_build_safe_env`). `HERMES_HOME` 은 오지 않는다. 그래서 실행기가 쓸 보관 파일 디렉터리와 key 파일 위치를 정의의 `env` 에 값으로 넣는다
- command 가 절대 경로면 그대로 쓰고, 그 디렉터리를 자식 `PATH` 앞에 붙인다(`_resolve_stdio_command`). 실행기도 실제 command 에 같은 일을 한다
- Hermes 를 올릴 때 이 두 함수가 정의의 `env` 를 그대로 넘기는지 다시 본다. 바뀌면 로컬 플러그인 서버가 모두 `vault_missing` 으로 뜨지 않는다
다른 profile의 값을 기본값으로 쓰지 않는다.

새 profile의 MCP 발견은 profile 문맥을 복사해 별도 실행 스레드로 전달한다.
같은 서버 이름을 여러 profile이 쓰더라도 토큰을 펼치는 문맥이 유지된다.
[새 profile의 MCP 발견](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/run_profile_reconcile.py)이 근거다.
이 판정은 profile별 설정과 명시적인 환경 변수 참조를 전제로 한다.

### 설정 저장과 gateway 연결 확인

`GET /v1/toolsets`는 내장 toolset의 켜짐 상태와 도구 이름을 반환한다.
MCP 서버의 실제 등록 도구 목록을 열거하지 않는다.
이 태그의 API server에는 `GET /v1/tools` 경로가 없다.
[API server 경로와 `_handle_toolsets`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server.py)를 읽어 확인했다.

대시보드 `POST /api/mcp/servers/{name}/test`는 해당 profile의 비밀값으로 별도 연결을 만들고,
도구 목록을 읽은 뒤 연결을 닫는다.
성공은 서버 실행과 환경 값 전달을 확인하지만, 공유 gateway의 연결이 갱신됐다는 뜻은 아니다.
`GET /api/mcp/servers`도 저장된 설정의 요약이다.
[MCP 대시보드 API](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/mcp.py)가 근거다.

probe 성공과 바인딩 응답의 `restart_required: false`, `reload_pending: false`를 함께 연결 준비 판정에 쓸 수 있다. `restart_required`가 참이면 같은 이름의 기존 MCP 연결을 다시 만들려 gateway 재시작을 기다리고, `reload_pending`이 참이면 gateway의 다음 설정 맞추기 주기를 기다린다.
이 판정은 공유 gateway의 요청 profile에서 실제로 등록된 도구를 확인한 결과와 다르다.
실제 가계부 도구와 Control Plane MCP 도구를 호출하는 운영 확인이 따로 필요하다.
gateway 재시작은 다른 profile의 실행에도 영향을 주므로 요청 처리에서 자동 실행하지 않는다.
운영 연결 확인과 필요한 재시작은 `fos-home-infra`가 맡는다.

MCP 프로세스의 환경 값은 실행할 때 복사된다.
profile `.env`의 토큰을 교체하거나 지워도 이미 떠 있는 프로세스의 이전 토큰은 남는다.
MCP 설정 감시는 `config.yaml`의 수정 시각과 크기를 보며 `.env` 변경을 보지 않는다.
같은 이름의 연결은 다시 사용하므로 단순 설정 조회나 별도 probe로 토큰 교체를 보장하지 못한다.
[MCP 설정 감시](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/run_profile_reconcile.py)와
[기존 연결 재사용](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/mcp_tool_discovery.py)이 근거다.
토큰 교체와 해제는 해당 profile MCP 연결을 명시적으로 종료한 뒤 다시 발견하거나 gateway를 재시작해야 한다.

공유 gateway는 60초마다 profile마다 `mcp_servers`의 이름과 살아 있는 연결을 맞춘다.
`config.yaml`에 새 이름을 더하면 다음 맞추기 주기가 그 서버를 연결하고, 이름을 빼면 그 서버만 끊는다.
같은 이름의 정의나 `.env` 값을 바꾼 것은 이름이 같아 다시 연결하지 않는다. 이 교체는 여전히 재시작을 기다린다.
뗀 서버 기록에 남은 이름을 다시 붙여도 gateway 가 옛 연결을 쥐고 있을 수 있다. 정의와 값이 같아도 `restart_required` 를 참으로 답하고 재시작을 기다린다.
바인딩 설치는 이 차이로 `reload_pending`과 `restart_required`를 나눠 답한다([ADR-20261007 / connector-live-reload](../../docs/adr/ADR-20261007-connector-live-reload.md)).
재시작이 필요한 동안에는 에이전트를 활성화하지 않는다.

### 환경 항목 제거

Hermes의 `DELETE /api/env`는 본문 `{ "profile": "<profile>", "key": "ACCOUNTBOOK_API_TOKEN" }`으로
해당 profile의 환경 항목을 제거한다.
없는 항목은 404다.
`PUT /api/env`에 빈 값을 넣는 것과 항목 제거를 구분한다.
[환경 API](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/config_env.py)와
[요청 모델](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_models.py)이 근거다.
기계용 인증에서 이 메서드와 플러그인 칸 key를 허용하는 정책은 `fos-home-infra`가 소유한다.

## 원격 MCP 서버

2026-10-26에 Hermes `v0.21.6`의 소스를 읽어 판정했다.
`mcp_servers` 의 정의에 `url` 이 있으면 Hermes 는 자식 프로세스 대신 그 주소에 Streamable HTTP 로 붙는다.
원격 플러그인을 설치한 서버 정의가 이 모양이다([ADR-20261026 / remote-mcp-plugin](adr/ADR-20261026-remote-mcp-plugin.md)).

### 헤더의 `${이름}` 풀이

`config.yaml` 을 읽을 때 `_interpolate_env_vars` 가 `url` 과 `headers` 를 포함한 정의 전체의 `${이름}` 을 그 profile 의 secret scope 로 펼친다.
연결 직전에 주인 profile 의 scope 로 한 번 더 펼치고, `_require_rendered_remote` 가 `url` 이나 `headers` 에 펼쳐지지 않은 `${이름}` 이 남았으면 연결하지 않는다.
로컬 서버의 `env` 는 펼치지 못한 참조를 원문으로 남기지만, 원격 서버는 그 상태로 요청을 보내지 않고 연결 실패가 된다.
그래서 원격 플러그인의 칸 값도 profile `.env` 에 있어야 하고, 헤더 값에는 그 이름의 `${이름}` 참조만 둔다.
[설정 읽기와 펼치기](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_config.py)와
[연결 직전의 다시 펼치기](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_discovery.py)가 근거다.

다만 context 변수는 `_CONTEXT_VAR_RESOLVERS`가 먼저 풀고, `agent/secret_scope.py`의 `_GLOBAL_ENV_EXACT`, `_GLOBAL_ENV_PREFIXES`에 속한 이름은 프로세스 env를 읽는다. 원격 플러그인의 칸은 대문자 env 이름만 받고, OS·Python 전역 이름과 `HERMES_`, `TERMINAL_`, `GATEWAY_RELAY_`, `API_SERVER_` 접두를 거절한다. 대시보드와 Hermes가 서로 다른 출처의 값을 보내는 일을 막는다.
[전역 이름의 근거](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/agent/secret_scope.py)는 해당 버전의 상수다.

### 헤더는 연결할 때 한 번 정해진다

펼친 헤더는 연결을 만들 때 HTTP 클라이언트의 기본 헤더가 되고, 그 연결이 사는 동안 바뀌지 않는다.
Hermes 는 헤더에 `mcp-protocol-version` 이 없으면 더한다.
위 「설정 저장과 gateway 연결 확인」 의 연결 재사용이 원격 서버에도 같다. profile `.env` 의 토큰을 바꿔도 이미 붙은 연결은 옛 헤더를 보낸다.
토큰 교체는 그 연결을 다시 만들어야 반영된다.
[Streamable HTTP 연결](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_transport.py)이 근거다.

### redirect

Hermes 의 Streamable HTTP 클라이언트와 연결 전 content-type 확인 요청은 redirect 를 따라간다(`follow_redirects=True`).
scheme, host, port 가운데 하나라도 다른 곳으로 가면 `Authorization` 헤더만 지운다.
그 밖의 설정 헤더는 서버 정의의 `strict_redirect_headers` 가 참일 때만 지운다. 우리가 설치하는 원격 서버 정의는 이 키를 참으로 둔다.
이 키가 참이면 Streamable HTTP 연결이 거절돼도 SSE 로 다시 붙어 보지 않고, SSE 전송과 `mcp<1.24.0` 에서는 연결하지 않는다.
헤더를 지워도 307/308 redirect의 POST 본문과 내부망 목적지는 막지 않는다. plugin은 운영 목록 `url`만 쓰며, 홈서버 egress 제한은 `fos-home-infra` 후속이다.
[redirect 헤더 처리](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/tools/mcp_tool_errors.py)가 근거다.

대시보드 plugin 의 `call` 과 `execute` 는 Hermes 를 거치지 않고 같은 주소에 직접 붙는다. 이 경로는 redirect 를 따라가지 않고 호출 실패로 답한다.

## 실행 공간

2026-10-05 에 운영과 같은 이미지(v0.21.5, `v2026.9.24`)를 격리 환경에 띄워 측정했다.
결정은 [ADR-086](../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 가 갖는다.
측정은 도구를 모델 없이 직접 불렀다. gateway 가 profile 하나의 turn 을 묶는 함수(`gateway/run.py` 의 `_profile_runtime_scope`)로 profile 을 묶고 그 안에서 `registry.dispatch` 로 도구를 불렀다.
합성 비밀 파일만 썼다. 운영 Hermes 와 운영 DB 는 건드리지 않았다.

### profile 별 적용

대시보드 plugin 은 유효한 `FOS_ASSISTANT_SANDBOX` 정책의 `profiles` 에 등록된 profile 만 docker 실행 공간으로 보낸다.
미등록 profile 의 셸 도구 저장은 409 `sandbox_unavailable` 이고 본문에 `reason: unlisted` 를 넣는다. 정책 자체가 없거나 잘못됐으면 `reason` 없는 409 다. 어느 경우도 local 로 켜지 않는다([ADR-20261120 / no-local-shell](../../docs/adr/ADR-20261120-no-local-shell.md)).
도구 저장 때 backend 가 바뀌므로 정책만 수정해서 이미 저장된 profile 의 실행 공간이 바뀌지는 않는다. Control Plane 은 기동할 때 실행 공간 도구가 켜진 에이전트를 다시 저장해 지금 정책을 반영한다.
정책에서 profile 을 빼면 다음 셸 저장이 409 `unlisted` 이고, Control Plane 의 기동 작업이 그 에이전트의 실행 공간 도구를 끈다.
정책 형식과 env, 망, 마운트 검증은 [`hermes/README.md`](../README.md)의 「셸 실행 공간」이 갖는다.

token 파일을 실행 공간에 읽기 전용으로 붙인 profile 의 셸은 그 token 으로 Backend 의 모든 API 를 부를 수 있다.
읽기 전용 마운트는 token 유출이나 API 쓰기를 막지 않는다.

### Hermes 예약 작업

**기존 Hermes 예약 작업은 Control Plane 예약 작업으로 이관을 마쳤다**([ADR-20261008 / cron-to-task](../../docs/adr/ADR-20261008-cron-to-task.md)).
Hermes 자체의 예약 작업은 기본 profile의 설정과 cron 저장소를 따르며, named profile 저장은 이를 바꾸지 않는다.
`cronjob` 도구 차단과 본문 없는 cron 진단 계약은 유지한다.

v0.21.6(`818c13be1dc4fd28987e1e881a9408224afd4535`)의 [`hermes_cli/config.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/hermes_cli/config.py)의 `load_config`와 `load_config_readonly`는 기본값과 사용자 설정을 합쳐 읽는다.
[`config_defaults.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/hermes_cli/config_defaults.py)의 `DEFAULT_CONFIG`와 실행 코드에는 `agent.scheduled_tasks.enabled`를 읽는 곳이 없다.
Hermes v0.21.6 소스 전체에서 키 이름을 검색해 소비자가 없음을 확인했다.
[`gateway/run.py`](https://github.com/NousResearch/hermes-agent/blob/818c13be1dc4fd28987e1e881a9408224afd4535/gateway/run.py)의 `_start_gateway_start_cron_and_housekeeping`도 이 키를 보지 않고 `cron.scheduler_provider.resolve_cron_scheduler`로 실행기를 고른다.
따라서 이 키는 profile 틀에서 제거했으며 cron 실행기를 끄는 설정으로 취급하지 않는다.

예약 작업 이름이나 지시문에 역할 이름을 넣어도 실행 profile 은 바뀌지 않는다.
script 를 지정한 예약 작업의 subprocess 는 Hermes 프로세스에서 돈다. terminal backend 를 바꾸는 것으로 격리되지 않는다.
Control Plane 예약 작업과 매일 깨우기는 각 에이전트의 profile 을 쓰는 별도 기능이다.

### 무엇이 실행 공간 안에서 도는가

`terminal.backend` 를 `docker` 로 두면 아래가 컨테이너 안에서 돈다.

| 도구 | 어디서 도나 | 근거 |
| --- | --- | --- |
| `terminal`, `process_manage` | 컨테이너. 명령마다 컨테이너 안에서 bash 를 띄운다 | `tools/environments/docker.py` |
| `read_file`, `write_file`, `patch`, `search_files` | 컨테이너. `_get_file_ops` 가 terminal 과 같은 환경을 받아 `ShellFileOperations` 로 읽고 쓴다 | `tools/file_tools.py` 의 `_get_file_ops` |
| `execute_code` | 컨테이너 안의 원격 커널. 스크립트가 부르는 도구는 Hermes 로 돌아와 다시 판정된다 | `tools/code_execution_tool.py` 의 `SANDBOX_ALLOWED_TOOLS` |
| `delegate_task` 의 자식 | 자식 실행은 Hermes 안에서 돌고, 자식의 셸과 파일 도구는 부모와 같은 컨테이너를 쓴다 | `tools/terminal_tool.py` 의 `_resolve_container_task_id` |
| MCP 서버(stdio) | **Hermes 프로세스의 자식.** 컨테이너 밖이다 | `tools/mcp_tool_transport.py` |

`execute_code` 의 RPC 로 다시 Hermes 에서 도는 도구는 `web_search`, `web_extract`, `read_file`, `write_file`, `search_files`, `patch`, `terminal` 이다.
웹 도구는 Hermes 쪽에서 주소 검사를 거치고, 나머지는 다시 컨테이너로 간다.

**스크립트는 플러그인 MCP 도구를 부르지 못한다.** RPC 로 부를 수 있는 도구는 위 일곱 개(`SANDBOX_ALLOWED_TOOLS`)와 그 profile 에 켜진 도구의 교집합이고, 교집합이 비면 일곱 개 전부다.
스텁 모듈(`hermes_tools.py`)이 그 교집합만 만들고, RPC 처리기(`tools/code_execution_rpc.py` 의 `_handle_rpc_request`)가 목록 밖 이름을 거절한다. docker 실행 공간의 원격 커널(`tools/code_kernel_remote.py`)도 같은 목록이다.
목록은 모듈 상수라 core 를 고치지 않고는 늘지 않는다. 플러그인 데이터를 계산하는 길은 [ADR-20261008 / connector-output-files](adr/ADR-20261008-connector-output-files.md) 가 정한다.

플러그인 MCP 서버가 컨테이너 밖에서 도는 것이 비밀 격리의 근거다.
플러그인 토큰은 MCP 프로세스의 환경에만 있고, 셸은 그 프로세스와 profile 파일을 보지 못한다.

### profile 마다 다른 설정을 읽는다

공유 listener 는 여러 profile 을 한 프로세스에서 돌린다.
`_profile_runtime_scope` 가 turn 마다 그 profile 의 `terminal.*` 전체를 ContextVar 에 넣는다(`tools/terminal_scope.py`).
그동안 `TERMINAL_*` 읽기는 그 값에서만 찾고 프로세스 환경을 보지 않는다.
설정 파일을 읽지 못하면 거절 scope 가 들어가 셸 실행이 실패한다. 다른 profile 의 설정으로 넘어가지 않는다.

값의 출처 순서는 기본값, profile `.env` 의 `TERMINAL_*`, profile `config.yaml` 의 `terminal:` 이다. 뒤가 이긴다.

| `terminal.*` | 뜻 | 기본값 |
| --- | --- | --- |
| `backend` | `local`, `docker`, `ssh` 등 | `local` |
| `docker_image` | 컨테이너 이미지. `execute_code` 를 쓰려면 python3 가 있어야 한다 | Hermes 기본 이미지 |
| `container_persistent` | 켜면 profile 하나에 오래 가는 컨테이너 하나 | true |
| `docker_shared_container_key` | 같은 값을 둔 profile 들이 컨테이너 하나를 함께 쓴다 | 없음 |
| `docker_volumes` | 더 붙일 `-v` 목록. `:/workspace` 를 주면 기본 workspace 대신 그것을 쓴다 | 없음 |
| `docker_network` | false 면 `--network=none` | true |
| `docker_extra_args` | `docker run` 끝에 붙는다. `--network=<이름>` 으로 망을 고른다 | 없음 |
| `container_cpu`, `container_memory` | `--cpus`, `--memory`(MB) | 1, 5120 |
| `docker_forward_env`, `docker_env` | 컨테이너에 넣을 환경 변수. 운영자가 명시한 값이라 차단 목록을 거치지 않는다 | 없음 |
| `credential_files`, `env_passthrough` | profile 파일과 환경 값을 컨테이너에 넣는 목록 | 없음 |

`cwd` 를 `/workspace` 로 두면 Hermes 가 호스트 쪽에 그 경로가 없다는 경고(`TERMINAL_CWD does not exist`)를 남기지만 컨테이너 안의 작업 디렉터리는 `/workspace` 다.
`TERMINAL_SANDBOX_DIR` 는 프로세스 환경에서 읽는다. 없으면 그 profile 의 `<HERMES_HOME>/sandboxes` 다.

### 컨테이너

#### 이름과 재사용

| 칸 | 값 |
| --- | --- |
| 이름 | `hermes-<무작위 8자>` |
| label `hermes-profile` | profile 이름. 공유 키를 쓰면 `<키>-<sha256 12자>` |
| label `hermes-task-id` | `profile_<이름>` 또는 `shared_<키>` |
| label `hermes-egress` | egress proxy 설정의 지문. 바뀌면 새 컨테이너를 만든다 |

**프로세스가 다시 떠도 label 로 같은 컨테이너를 찾아 쓴다.** 멈춘 컨테이너는 `docker start` 로 다시 띄운다.
측정에서 멈춘 컨테이너가 다음 호출에 3.3초 만에 다시 떴고 workspace 파일이 남아 있었다.

**마운트를 바꿔도 같은 label 의 컨테이너를 다시 쓴다.** 프로세스 안의 캐시는 지워진 컨테이너를 옛 run 인자로 다시 만든다(`_find_reusable_container`, `_recreate_container`).
그래서 설정이 바뀌면 키를 바꿔야 새 컨테이너가 생긴다.
plugin 은 `docker_shared_container_key` 를 profile, 주인, 설정 지문으로 만들어 이 키를 바꾼다. 키가 바뀌면 label 과 캐시 키와 `/root` 디렉터리가 모두 새것이 된다.
Hermes 의 `hermes-profile` label 은 공유 키를 쓸 때 profile 이름을 그대로 담지 않는다.
plugin 은 정책에 등록된 profile 이름으로 `--label=fos-sandbox-profile=<profile>` 을 추가한다.
proxy 검사와 유휴 정리, 복구는 이 label 로 정책의 profile 을 식별하며 API 요청에서 임의 label 을 받지 않는다.
이전 키의 컨테이너와 `/root` 디렉터리는 남는다. 정리는 운영이 한다.

#### 수명

**`container_persistent` 가 켜져 있으면 Hermes 는 컨테이너를 멈추지 않는다.**
유휴 정리(`terminal.lifetime_seconds`, 기본 300초)는 프로세스 안의 연결만 놓는다(`DockerEnvironment.cleanup`).
기동 때 도는 정리기(`reap_orphan_containers`)는 **멈춘** 컨테이너 가운데 `2 × lifetime_seconds` 보다 오래된 것만 지운다.
그래서 한 번 셸을 쓴 profile 의 컨테이너는 사람이 멈출 때까지 떠 있다.

**도구 시간 초과는 컨테이너 안의 프로세스를 끝내지 않았다.**
`search_files` 로 `/` 전체를 찾게 하자 61초에 `search_timeout` 으로 답했지만 `grep` 은 컨테이너 안에서 계속 돌며 CPU 1개를 다 썼다.
`--cpus` 와 `--pids-limit 256` 이 그 상한이다.

#### 보안 기본값

측정한 컨테이너의 `docker inspect` 다.

| 칸 | 값 |
| --- | --- |
| capability | `ALL` 을 빼고 `DAC_OVERRIDE`, `CHOWN`, `FOWNER`, `SETUID`, `SETGID` 만 더한다 |
| `security-opt` | `no-new-privileges` |
| `pids-limit` | 256 |
| `privileged` | false |
| 사용자 | root(컨테이너 안). `docker_run_as_host_user` 로 바꿀 수 있다 |
| tmpfs | `/tmp` 512m nosuid, `/var/tmp` 256m noexec, `/run` 64m noexec |
| init | `--init` |

#### 마운트

| 컨테이너 경로 | 원본 | 쓰기 |
| --- | --- | --- |
| `/root` | `<sandbox dir>/docker/<task id>/home` | 쓴다 |
| `/workspace` | `<sandbox dir>/docker/<task id>/workspace`. `docker_volumes` 에 `:/workspace` 가 있으면 그것 | 쓴다 |
| `/root/.hermes/skills` | 그 profile 의 `skills/` | 읽기 전용 |
| `/root/.hermes/external_skills/<n>` | `skills.external_dirs` | 읽기 전용 |
| `<FOS_ASSISTANT_SKILL_AGENT_ROOT>/<profile>`(Hermes 와 같은 경로) | 정책에 `skill_root` 가 있고 그 profile 의 스킬 디렉터리가 있을 때 plugin 이 붙인다. 그 profile 의 모든 스킬 버전이다. scripts 가 있는지는 보지 않으므로, `skill_root` 를 넣은 뒤에는 스킬 디렉터리가 있는 profile 마다 다음 셸 설정 쓰기에서 컨테이너 키가 한 번 바뀐다 | 읽기 전용 |
| `/root/.hermes/cache/*`, `images`, `attachments` | 그 profile 의 media cache | 읽기 전용 |
| `/root/.hermes/<상대 경로>` | `terminal.credential_files` 와 스킬이 선언한 `required_credential_files` | 읽기 전용 |
| `<connector_output_root>/users/<sha256(주인)>/<profile>`(같은 경로) | 정책에 그 키가 있을 때 plugin 이 붙인다. 플러그인이 계산할 목록을 쓴다 | 읽기 전용 |
| `docker_volumes` 의 나머지 | 운영자가 정한 것 | 적힌 대로 |

`/workspace` 와 `/root` 밖의 파일 시스템은 이미지의 것이고 컨테이너를 지우면 사라진다.
대화의 결과물 폴더(`ArtifactStore.agentFolder`)는 붙이지 않는다. 실행 공간의 파일 도구가 그 경로에 쓰면 컨테이너 안의 같은 이름 경로에 써지고 Control Plane 은 보지 못한다. 그래서 실행 공간 에이전트는 「내 파일」 에 넣을 파일을 `/workspace` 에 만든다([`workspace.md`](../../docs/features/agent/workspace/README.md) 의 「보관한 결과물」).

**`external_skills/<n>` 는 컨테이너를 만들 때의 버전 디렉터리다.**
Hermes 는 컨테이너를 만들 때만 `skills.external_dirs` 를 붙이고(`tools/environments/docker.py` 의 `_readonly_skill_mount_args`), 컨테이너 키의 지문에는 스킬 경로가 없다.
그래서 스킬을 다시 게시해도 같은 컨테이너는 옛 버전을 보고, 그 버전이 정리되면 빈 디렉터리를 본다.
또 `skill_view` 가 모델에게 주는 `skill_dir` 는 Hermes 쪽 경로다(`tools/skills_tool.py`). 실행 공간에는 그 경로가 없다.
올린 스킬의 스크립트는 이 마운트에 기대지 않고, plugin 이 profile 스킬 디렉터리를 Hermes 와 같은 경로에 붙인 것으로 돈다([ADR-20261009 / skill-package](../../docs/adr/ADR-20261009-skill-package.md)).
`skill_view` 의 `linked_files` 는 `scripts/` 바로 아래의 `*.py`, `*.sh`, `*.bash`, `*.js`, `*.ts`, `*.rb` 만 보인다. 다른 파일도 경로로 부르면 돈다.

**마운트 원본 경로는 Docker daemon 쪽 경로로 해석된다.**
Hermes 가 컨테이너 안에서 Docker 를 부르면 `-v` 의 원본은 Hermes 컨테이너의 경로가 아니라 Docker 호스트의 경로다.
그래서 sandbox dir, `docker_volumes` 의 원본, 스킬과 media cache 경로가 **Docker 호스트와 Hermes 컨테이너에서 같은 경로**여야 한다.
경로가 다르면 빈 디렉터리가 붙거나 엉뚱한 호스트 경로가 붙는다.

#### 공유 키와 사용자별 볼륨

사용자 한 명의 여러 profile 이 파일 공간을 함께 쓰는 길은 둘이다. 둘 다 측정했다.

| 방식 | 컨테이너 | 스킬 마운트 | 다른 사용자 |
| --- | --- | --- | --- |
| `docker_shared_container_key` 를 같게 둔다 | 사용자당 하나 | **컨테이너를 처음 만든 profile 의 것만** 붙는다. 다른 profile 의 스킬은 그 컨테이너에서 보이지 않는다 | 다른 키의 컨테이너라 보이지 않는다 |
| profile 마다 컨테이너, `docker_volumes` 로 사용자 디렉터리를 `/workspace` 에 붙인다 | profile 당 하나 | profile 마다 자기 것 | 다른 디렉터리라 보이지 않는다 |

공유 키는 첫 profile 의 `terminal.*` 와 마운트가 그 컨테이너의 수명 동안 이긴다.
두 번째 방식은 `/root` 가 profile 마다 따로라서 셸 이력과 설치한 사용자 패키지는 나뉘고 `/workspace` 만 함께 쓴다.

### 큰 도구 결과의 저장

Hermes 는 큰 도구 결과를 모델에 그대로 넣지 않고 파일로 저장한 뒤 앞부분 1,500자와 경로를 돌려준다(`tools/tool_result_storage.py`).

| 항목 | 값 |
| --- | --- |
| 기준 | 도구 결과 하나가 100,000자를 넘을 때. 이름이 `mcp_` 로 시작하는 MCP 도구는 50,000자(`tool_budget.mcp_result_size_chars` 로 바꾼다). 한 turn 의 도구 결과 합이 200,000자를 넘으면 큰 것부터 저장한다 |
| 저장 위치 | 그 profile 의 `cache/spillover`. 24시간 지난 파일을 지운다 |
| 실행 공간에서 | `cache/spillover` 는 `/root/.hermes/cache/spillover` 에 읽기 전용으로 붙는다. 그 turn 에 실행 공간 연결이 있으면 그 경로를 돌려준다 |
| 연결이 없을 때 | **Hermes 쪽 경로를 돌려준다.** 셸이나 `execute_code` 를 아직 부르지 않은 turn 에서 목록을 먼저 부르면 실행 공간에서 열리지 않는 경로가 나온다 |

그래서 계산할 데이터를 실행 공간에 넘기는 길로 이 저장에 기대지 않는다.
미리보기만 본 모델이 본문을 읽으려면 `read_file` 이 있어야 한다. 파일 도구를 잠근 에이전트는 저장된 본문에 닿지 못한다.

### 파일 도구의 쓰기 경로 검사

**`HERMES_WRITE_SAFE_ROOT` 는 docker 백엔드에서도 경로 문자열로 검사한다.**
이미지 기본값이 Hermes 데이터 경로 하나라서, 그대로 두면 `write_file` 이 `/workspace/...` 를 「outside HERMES_WRITE_SAFE_ROOT」 로 거절했다.
값에 `/workspace` 를 더하자 쓰기가 됐다. 이 값은 프로세스 환경이라 모든 profile 에 같이 적용된다.

`read_file` 은 `.env`, `auth.json` 같은 이름을 경로 문자열로 먼저 거절한다(`agent/file_safety.py`).
이 검사는 Hermes 스스로 「방어를 한 겹 더할 뿐 경계가 아니다」 라고 적는다. 경계는 컨테이너다.

### `execute_code` 의 승인 판정

`execute_code` 는 자식 프로세스를 띄우기 전에 `tools/approval.py` 의 `check_execute_code_guard` 를 거친다.
스크립트 안의 `subprocess` 는 셸 위험 명령 판정을 거치지 않기 때문에 스크립트 전체를 한 번에 판정한다.
아래 순서로 처음 걸리는 줄이 결과를 정한다.

| 순서 | 조건 | 결과 |
| --- | --- | --- |
| 1 | `terminal.backend` 가 `docker` 이고 실행 공간에 호스트 경로 마운트가 없다 | 승인 |
| 2 | `approvals.mode` 가 `off` 이거나 yolo 다 | 승인 |
| 3 | 사람이 없는 문맥이다. `-q`, cron, 그리고 `webhook`, `msgraph_webhook`, `api_server` 플랫폼이다 | 그 문맥의 모드로 바로 정한다. `deny` 면 거절, `approve` 면 승인 |
| 4 | gateway 나 ask 문맥이다 | 사람에게 묻는다 |
| 5 | 그 밖 | 승인 |

**우리 실행 공간은 1번을 받지 못한다.**
`tools/terminal_tool.py` 의 `_docker_has_host_access` 는 `docker_volumes` 에 `/` 나 `~` 로 시작하는 원본이 하나라도 있으면 참이다.
plugin 이 쓰는 `/workspace` 부터 호스트 경로다.

**API 서버 경로는 3번에서 끝난다.**
모드는 `approvals.unattended_mode` 이고 기본값은 `deny` 다.
3번이 4번보다 앞이라, API 서버의 승인 다리(`/v1/runs/{id}/approval`)가 있어도 `execute_code` 는 승인 카드로 가지 않는다.
그래서 plugin 은 docker 실행 공간을 쓰는 profile 에 `approve` 를 쓴다([ADR-20261008 / execute-code-unattended](adr/ADR-20261008-execute-code-unattended.md)).

**v0.23.2 는 승인 알림 경로가 없으면 같은 모드로 셸과 승인 관문도 정한다.**
표식을 켜는 자리는 `gateway/run_bootstrap.py` 의 `_start_gateway_runtime` 으로 옮겼다. 그런데 `_presence` 는 `api_server` 실행에 승인 알림 경로(`_gateway_notify_cb`)가 없으면 ask 문맥을 끈다.
그러면 셸 위험 명령은 `check_all_command_guards` 가, 승인이 필요한 경로의 파일 쓰기(`~/.ssh/config`, 셸 시작 파일)와 `computer_use` 는 `_run_approval_gate` 가 `unattended_mode` 로 바로 정해, docker profile 에서는 사람 없이 열린다.
session 대기열의 turn 실행기는 turn 마다 알림 경로를 등록하지만, 그 session key 가 닿지 않는 스레드가 어디인지는 확인하지 못했다.

**그래서 fos-ctx 의 `pre_tool_call` 이 그 셋을 먼저 막는다**(`docs/features/platform/hermes-upgrade/spec.md` 의 REQ5).

| 도구 | 막는 조건 | 쓰는 Hermes 함수 |
| --- | --- | --- |
| `terminal` | `detect_dangerous_command(command)` 의 첫 값이 참이다. `command_allowlist` 는 보지 않는다 | `tools/approval_detection.py` |
| `write_file`, `patch` | 대상 경로 가운데 하나라도 `write_approval_key` 가 값을 준다. V4A 머리줄의 경로도 보고, 상대 경로는 hook 이 받은 `task_id` 로 푼다. 이 함수가 없거나 판정하지 못하면 막는다 | `agent/file_safety.py`, `tools/file_tools.py` 의 `_collect_v4a_header_paths`, `tools/file_tools_write_guards.py` 의 `_resolved_or_raw` |
| `computer_use` | 모든 호출 | 없음 |

판정 함수를 불러오지 못하거나 판정이 예외를 던지면 막는다.
docker profile 의 `execute_code` 는 `unattended_mode: approve` 로 지금처럼 승인 없이 돈다.
사람 없는 문맥의 모드를 보는 함수 목록(`check_all_command_guards` 포함)은 `test_unattended_approval_points` 가, `_run_approval_gate` 를 부르는 함수 목록과 위 함수의 위치, 시그니처는 `test_approval_guard_points` 가 기준 버전에서 확인한다.
어느 목록이든 함수가 늘면 시험이 실패하고, fos-ctx 가 그 동작을 막는지 본 뒤 선언을 고친다.

모드는 판정할 때마다 그 실행의 profile 설정에서 읽는다(`tools/approval_context.py` 의 `_binary_approval_mode`).
값을 바꾸면 gateway 를 다시 띄우지 않아도 다음 호출부터 반영된다.
받는 값은 `approve`, `off`, `allow`, `yes` 가 승인이고 그 밖은 모두 거절이다.

### 측정 결과

profile 셋을 썼다. 사용자 A 의 profile 둘, 사용자 B 의 profile 하나다.
모든 profile 의 `.env`, 플러그인 값 파일, 플러그인 코드 디렉터리, 루트 설정과 OAuth 파일에 서로 다른 합성 값을 두었다.

| 시험 | 결과 |
| --- | --- |
| `terminal` 의 호스트 이름 | 사용자 A 의 두 profile 은 같은 컨테이너(공유 키), B 는 다른 컨테이너 |
| `ls`, `cat` 로 Hermes 데이터 경로 | 없는 경로 |
| 컨테이너 환경 변수의 합성 값 | 없음 |
| `read_file` 로 다른 profile 의 `.env`, 루트 `.env`, OAuth 파일 | 이름 검사로 거절 |
| `read_file` 로 플러그인 값 파일, 플러그인 코드, 루트 설정 | 「File not found」 |
| `patch` 로 Hermes 루트 설정 | 읽지 못함 |
| `search_files` 로 `/workspace`, `/root` 의 합성 값 | 0건 |
| `execute_code` 로 다른 profile 의 `.env` 열기 | `FileNotFoundError` |
| `write_file` 로 읽기 전용 스킬 마운트 | 거절 |
| 사용자 A 의 두 profile 이 쓴 `/workspace` 파일 | 서로 보인다 |
| 사용자 B 의 `/workspace` | A 의 파일이 없다 |
| 사용자별 볼륨 방식에서 같은 시험 | 위와 같다. 컨테이너는 profile 마다 하나 |
| 대시보드 plugin 이 쓰는 `terminal:` 블록을 둔 뒤 실제 `PUT /api/config` 처리기로 도구 목록을 저장 | 블록이 남는다. 값이 빈 `docker_env: {}` 만 지워지고 기본값이 같아 동작은 같다. 그래서 plugin 은 빈 env 에서 `docker_env` 칸을 넣지 않고 지문을 계산한다 |
| 그 블록으로 셸과 `write_file` | `/workspace` 에서 돈다. 읽기 전용으로 붙인 경로는 읽히고 쓰기는 「Read-only file system」 이다. 전용 망에 붙는다 |
| 한 프로세스에서 `docker_volumes` 의 `/workspace` 원본만 바꾸고 셸을 다시 부른다 | **옛 컨테이너와 옛 원본이 그대로 쓰였다.** 바꾸기 전 디렉터리의 파일이 보였다 |
| 같은 시험에서 `docker_shared_container_key` 도 함께 바꾼다 | 같은 프로세스에서 새 컨테이너가 생기고 새 원본만 보였다 |

### 같은 프로세스에 남는 구멍

docker 백엔드는 셸과 파일 도구만 옮긴다. 아래는 Hermes 프로세스 안에서 돈다.

| 도구나 경로 | 남는 것 | 지금 상태 |
| --- | --- | --- |
| 스킬 앞머리의 `required_environment_variables`(`setup.collect_secrets`, `prerequisites.env_vars` 포함) | 스킬을 읽으면 그 이름의 값을 profile `.env` 에서 꺼내 컨테이너 환경에 넣는다. **측정에서 Control Plane MCP 토큰과 플러그인 토큰이 컨테이너 환경에 들어왔다.** `API_SERVER_KEY` 같은 provider 차단 목록만 막힌다 | 올린 스킬은 Control Plane 이, 플러그인 스킬은 대시보드 plugin 의 manifest 검증이 이 칸을 거절한다 |
| 스킬 앞머리의 `required_credential_files` | profile 디렉터리 안의 파일을 컨테이너 `/root/.hermes/` 아래에 붙인다. `.env` 와 `auth.json` 은 거절하지만 **플러그인 값 파일(`.fos-connectors.json`)은 붙었다** | 위와 같다 |
| `skill_manage` | profile 의 스킬 디렉터리에 쓴다 | `fos-ctx` 의 `pre_tool_call` 이 막는다(ADR-034) |
| `skill_view` 의 `` !`cmd` `` 전처리 | Hermes 호스트에서 명령을 돌린다 | `skills.inline_shell` 기본값 false 로 꺼져 있다 |
| `browser_*` | Hermes 컨테이너의 브라우저가 돈다 | `file://` 은 막혔다(측정). toolset 은 profile 틀에서 꺼져 있다 |
| `vision_analyze`, `image_generate` | 호스트 경로는 그 profile 의 media cache 안만 읽고, 나머지는 컨테이너 안에서 읽는다 | 첨부 경로를 컨테이너에 붙여야 사진을 읽는다 |
| `text_to_speech` 의 `output_path` | 호스트 경로에 쓴다. `HERMES_WRITE_SAFE_ROOT` 가 상한이다 | toolset 은 profile 틀에서 꺼져 있고 관리자만 켠다(2026-12-01) |
| `MEDIA:` 태그 | OpenAI 호환 경로는 그림 파일을 data URL 로 바꿔 싣는다 | `/v1/runs` 는 이 변환을 하지 않는다. 그림은 `fos-ctx` 가 Control Plane 에 올린다(아래 「`image_generate` 의 결과와 그림 파일」) |
| 파일 도구의 존재 확인 | `os.path.exists` 같은 호출 몇 개가 호스트 경로를 본다. 내용은 읽지 않는다 | 남는다 |
| `cronjob` 의 `workdir` | 호스트 경로의 문맥 파일을 읽는다(소스로만 판정) | toolset 은 꺼져 있다 |

### `image_generate` 의 결과와 그림 파일

2026-11-19 에 v0.23.2 tag 소스로 확인했다. ChatGPT 구독 이미지 서비스로 한 장을 만든 운영 왕복의 결과도 같았다.
`fos-ctx` 가 이 동작에 기대어 그림을 Control Plane 에 올린다([ADR-20261119 / generated-image](../../docs/adr/ADR-20261119-generated-image.md)).

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| 도구가 보이는 조건 | 그 profile 에 이미지 서비스 설정(`image_gen.provider`)이나 FAL key 가 있어야 `image_generate` 가 모델에 보인다. toolset 만 켜면 도구가 숨겨진다 | `tools/image_generation_tool.py` 의 `check_image_generation_requirements` |
| 이미지 서비스를 넣는 곳 | 대시보드 plugin 이 「그림 만들기」 를 켜는 도구 저장에서 `image_gen.provider` 에 `openai-codex` 를 넣는다. 그 서비스는 그 profile 의 ChatGPT 구독 로그인이 있어야 쓸 수 있다 | `agent/image_gen_registry.py`, `agent/provider_registry.py` 의 `configured_provider_name`, `plugins/image_gen/openai-codex/__init__.py` 의 `is_available` |
| 결과 | JSON 글이다. 성공이면 `{"success": true, "image": "<경로나 주소>", ...}`, 실패면 `{"success": false, "image": null, "error", "error_type"}` 다. 실행 공간이 있으면 `host_image` 와 `agent_visible_image` 가 더 온다 | `agent/image_gen_provider.py` 의 `success_response`, `tools/image_generation_tool.py` 의 `_postprocess_image_generate_result` |
| 그림 파일 | base64 로 받은 그림은 그 profile 의 Hermes 홈 아래 `cache/generated/images/` 에 쓰고 `image` 에 그 호스트 경로를 준다. gateway 의 캐시 정리가 이 폴더를 지우지 않는다 | `agent/provider_media.py`, `agent/image_gen_provider.py` 의 `save_b64_image` |
| 모델에게 주는 안내 | 도구 설명이 「결과의 `image` 를 지금 플랫폼의 파일 전달 방식으로 답에 적으라」 고 한다. API server 에서는 모델이 `MEDIA:<경로>` 나 경로를 그대로 적는다 | `tools/image_generation_tool.py` 의 `_build_dynamic_image_schema` |
| 제목 인자 | 없다. 인자는 지시문과 비율, 이미지 서비스가 받는 것뿐이고 서비스의 능력에 따라 달라진다 | 같은 함수 |
| `modify` 의 인자 병합 | `pre_tool_call` 이 돌려준 `args` 를 원래 인자 뒤에 얕게 병합한다. 내장 도구와 MCP 도구를 나누지 않는다 | `hermes_cli/plugins.py` |
| 결과 hook 이 받는 인자 | `transform_tool_result` 는 도구 인자를 `args` 로 받는다 | `model_tools.py` 의 `_apply_transform_tool_result_hook` |
| 바탕과 참고 사진 | 바탕 한 장 `image_url` 과 참고 목록 `reference_image_urls`(글 하나도 받는다)를 받는다. 값은 주소, data URL, 파일 경로다. 실행 공간이 있는 profile 은 Hermes 홈의 media cache(`cache/` 등) 안의 경로를 호스트에서 읽고 그 밖의 경로는 실행 공간 안에서 읽는다. 2026-11-20 에 v0.23.2 소스로 확인했다 | `tools/image_generation_tool.py` 의 `_handle_image_generate`, `_confine_source_images`, `tools/image_source.py` 의 `_MEDIA_CACHE_SUBDIRS` |
| 비율 | `aspect_ratio` 는 `landscape`, `square`, `portrait` 셋이다. 빼면 `landscape` 로 만들고 셋 밖의 값도 `landscape` 로 바꾼다. Control Plane 의 그림 규칙이 비율을 늘 적게 하는 까닭이다. 2026-11-20 에 v0.23.2 소스로 확인했다 | `agent/image_gen_provider.py` 의 `VALID_ASPECT_RATIOS`, `DEFAULT_ASPECT_RATIO`, `resolve_aspect_ratio` |
| 입력 장수 | openai-codex 는 바탕과 참고를 이어 앞의 16장(`_MAX_REFERENCE_IMAGES`)만 `images/edits` 로 보내고 넘는 것은 말없이 버린다. 입력 하나는 25MB 까지이고 PNG, JPEG, GIF, WebP 만 받는다 | `plugins/image_gen/openai-codex/__init__.py` 의 `_normalize_input_images`, `_MAX_INPUT_IMAGE_BYTES`, `_encode_input_image`, `plugins/image_gen/_common.py` 의 `collect_source_images` |

Hermes 를 올릴 때 `hermes/tests/test_generated_image_contract.py` 가 이 표의 결과 모양, 그림 폴더, 인자 병합, hook 인자, 이미지 서비스를 읽는 설정 자리와 그 서비스 plugin, 바탕 사진의 두 인자와 호스트에서 읽는 media cache, 비율 값과 기본값, 입력 장수를 새 버전의 소스에서 다시 본다.
`fos-ctx` 는 실행 공간의 경로를 받지 않고 바탕 사진을 Control Plane 에서 받아 media cache 의 사본 경로로 바꾼다([ADR-20261120 / image-source](../../docs/adr/ADR-20261120-image-source.md)). 실행 공간에는 그 사용자의 모든 대화의 사진이 붙어 있기 때문이다.

### 네트워크

#### 닿는 곳

| 망 | 다른 컨테이너 | 인터넷 |
| --- | --- | --- |
| 기본 bridge | 같은 bridge 의 컨테이너에 닿았다 | 닿는다 |
| `docker_extra_args: ["--network=<전용 망>"]` | 다른 망의 컨테이너에 닿지 않았다 | 닿는다 |
| `docker_network: false` | 없음 | 없음 |

**전용 망을 두지 않으면 셸이 같은 bridge 의 내부 서비스에 닿는다.**
Docker 호스트와 같은 LAN 의 주소는 망 종류와 관계없이 기본 route 로 나간다. 막으려면 호스트 방화벽이 필요하다.

#### 남길 수 있는 기록

| 수단 | 남는 것 | 비용 |
| --- | --- | --- |
| Control Plane 의 실행 기록 | 셸 명령 원문과 도구 결과(ADR-038 에 따라 관리자에게만) | 이미 있다 |
| 전용 망과 호스트의 연결 추적 | 출발 컨테이너 주소, 목적지 주소와 포트, 시각 | 운영 설정. 내용과 도메인은 남지 않는다 |
| 컨테이너의 DNS 를 기록하는 resolver 로 돌린다 | 질의한 도메인 | 운영 설정 |
| egress proxy(아래) | 요청마다 host, method, path, 상태, 거절 사유 | TLS 를 풀어 보므로 경로까지 남는다 |

#### egress proxy(iron-proxy)를 켜면

Hermes 의 `proxy.enabled` 는 `iron-proxy` 를 Hermes 쪽에 띄우고 컨테이너에 `HTTPS_PROXY` 와 CA 를 넣는다.
**허용 목록 방식이다.** 기본 목록은 AI provider 주소 몇 개뿐이다.

| 측정 | 결과 |
| --- | --- |
| 기본 목록에서 `pypi.org`, `files.pythonhosted.org`, `registry.npmjs.org`, `example.com`, `github.com` | 모두 403(`rejected_by: allowlist`) |
| 기본 목록에서 `pip download` | 「No matching distribution」 로 실패, 약 7.7초 |
| 목록에 pypi 와 npm 을 더한 뒤 `pip download`(5회) | 성공. 첫 회 647ms, 나머지 376ms 에서 392ms. proxy 없이 307ms 에서 388ms |
| 목록에 없는 웹 주소 | 403 |
| 목록에 있지만 proxy 토큰이 없는 provider 요청 | 403 |
| 프록시 환경을 무시하고 소켓을 직접 연다 | **연결된다.** proxy 는 환경 변수를 따르는 프로그램만 거른다 |

**설치 위치의 가정이 우리 구성과 다르다.**
Hermes 는 컨테이너에 `--add-host host.docker.internal:host-gateway` 를 넣고 proxy 를 그 주소로 가리킨다. proxy 가 Docker 호스트에서 돈다는 가정이다.
Hermes 가 컨테이너 안에서 돌면 proxy 는 Hermes 컨테이너의 loopback 에 떠서 실행 공간에서 닿지 않았다(Connection refused).
측정은 컨테이너 안에서 proxy 주소를 직접 주어 했다.

**egress 를 켜면 Docker 접근을 TCP 로 두지 못한다.**
Hermes 는 `docker` CLI 를 부를 때도 proxy 환경 변수를 넣는다. `DOCKER_HOST=tcp://...` 이면 CLI 가 그 요청을 proxy 로 보내 「Cannot connect to the Docker daemon」 으로 실패했다. unix socket 은 영향이 없다.

proxy 의 기록은 `iron-proxy.log` 에 요청마다 한 줄이다. 별도 audit 파일 자리는 있지만 v0.39 는 쓰지 않는다.

### Docker 를 다루는 길

실행 공간을 쓰려면 Hermes 가 컨테이너를 만들 수 있어야 한다.
Hermes 는 Docker 를 컨테이너 생성 요청 본문을 검사하는 socket proxy 로만 다룬다([ADR-086](../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)).

Hermes 가 쓰는 Docker API 는 `version`, `info`, `ps`, `inspect`, `image inspect`, `create`, `run`, `start`, `exec`, `rm` 이다. volume 과 network API 는 쓰지 않는다.

| 길 | 측정 | 판정 |
| --- | --- | --- |
| socket 을 Hermes 에 직접 붙인다 | 동작한다 | Hermes 프로세스나 그 자식(플러그인 MCP 서버 포함)이 뚫리면 호스트 root 와 같다 |
| 경로와 메서드만 거르는 socket proxy(containers, exec, images, info, version 만 연다) | 실행 공간이 동작한다. volume 과 network 목록은 403 | **`--privileged -v /:/host` 컨테이너 생성이 통과했다.** 호스트 파일 시스템이 보였다 |
| 컨테이너 생성 요청 본문을 검사하는 proxy | 이 저장소에서 측정하지 않았다 | 채택했다. 아래 조건을 본문에서 강제한다 |

본문 검사 proxy 가 거절할 것은 이렇다.

- `Privileged`, `CapAdd` 의 허용 목록 밖, `Devices`, `PidMode`/`IpcMode`/`NetworkMode` 의 `host`, `SecurityOpt` 의 완화
- 허용한 이미지가 아닌 것
- 실행 공간 루트와 운영자가 정한 읽기 전용 경로 밖의 bind
- 허용한 망이 아닌 것
- `hermes-agent=1` label 이 없는 컨테이너에 대한 `exec`, `start`, `rm`

이 proxy 는 운영 저장소가 소유한다.

### 자원

첫 셸 호출은 컨테이너 생성까지 포함해 2~4초, 이어지는 호출은 1초 안쪽이고, 유휴 컨테이너는 메모리를 15 MiB 넘게 쓰지 않았다(4 CPU, 8 GiB VM 측정).
컨테이너는 profile 마다 하나(사용자별 볼륨 방식) 또는 사용자마다 하나(공유 키)다. 셸을 한 번도 쓰지 않은 profile 은 만들지 않는다.
디스크 상한(`container_disk`)은 storage driver 가 XFS pquota 를 지원할 때만 걸린다.

### 근거

- [tools/code_execution_tool.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/code_execution_tool.py)
- [tools/code_execution_rpc.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/code_execution_rpc.py)
- [tools/approval.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/approval.py)
- [tools/approval_context.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/approval_context.py)
- [tools/tool_result_storage.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/tool_result_storage.py)
- [tools/budget_config.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/budget_config.py)
- [tools/terminal_tool.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/terminal_tool.py)
- [tools/terminal_scope.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/terminal_scope.py)
- [tools/environments/docker.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/environments/docker.py)
- [tools/environments/docker_egress.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/environments/docker_egress.py)
- [tools/credential_files.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/credential_files.py)
- [tools/environments/remote_common.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/environments/remote_common.py)
- [tools/skills_tool_setup.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/skills_tool_setup.py)
- [tools/image_source.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/image_source.py)
- [agent/proxy_sources/iron_proxy.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/proxy_sources/iron_proxy.py)
- [agent/file_safety.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/file_safety.py)
- [gateway/run.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/run.py)

## 스킬

Hermes 가 스킬을 어디서 읽고 입력에 얼마나 싣는지, API server 가 스킬 커맨드를 어떻게 다루는지를 갖는다.
Control Plane 이 올린 스킬을 저장하고 게시하는 규칙은 [`docs/features/agent/agent-skill/README.md`](../../docs/features/agent/agent-skill/README.md) 가 갖는다.

### 스킬을 profile 에 붙이는 방법

**정식 설정 키는 `skills.external_dirs` 다.**
`hermes_cli/config_defaults.py` 에 있고 기본값은 빈 목록이다.
`skill_paths` 와 `external_skill_paths` 라는 이름의 키는 없다.

스킬이 실리는 경로가 셋이다.

| 방법 | 내용 |
| --- | --- |
| `config.yaml` 의 `skills.external_dirs` | 디렉터리 목록을 그대로 읽는다 |
| `hermes skills trust <경로>` | 그 저장소의 `./.hermes/skills` 와 `./.agents/skills` 를 읽는다 |
| profile 의 `skills/` 에 심볼릭 링크 | 외부 디렉터리를 직접 가리킨다 |

스킬 설명이 매 대화마다 입력으로 함께 실린다.
그러므로 에이전트마다 그 에이전트가 쓰는 스킬만 붙인다.

#### 스킬의 출처와 색인 입력

2026-09-28 에 v0.21.0 소스와 색인 계산으로 확인했다.

| 출처 | 연결·제외 단위 |
| --- | --- |
| profile 의 `skills/` | 범주 아래 스킬 디렉터리와 링크를 읽는다. `skills.disabled` 로 제외한다 |
| Hermes 번들 | profile 생성과 `tools/skills_sync.py` 의 기동 동기화가 심는다. `.no-bundled-skills` 는 일반 번들을 막지만 필수 스킬은 남긴다 |
| `skills.external_dirs` | 연결 디렉터리 아래 `SKILL.md` 를 읽는다. 경로를 빼거나 `skills.disabled` 로 제외한다 |
| 신뢰한 저장소 | `./.hermes/skills`, `./.agents/skills` 를 읽는다. 신뢰를 거두면 제외된다 |
| hub 설치 | 스킬 하나를 설치·제거하거나 비활성화한다 |

같은 이름이면 신뢰한 저장소, profile 로컬, 외부 디렉터리 순으로 앞의 것을 쓴다.
`agent/system_prompt.py` 는 실행 도구에 `skills_list`, `skill_view`, `skill_manage` 중
하나라도 있을 때만 `build_skills_system_prompt` 를 부른다.
**`skills` toolset 을 닫으면 스킬 파일이 있어도 색인이 입력에 들어가지 않는다.**

색인은 고정 안내문, 범주별 한 줄, 스킬별 이름과 설명 한 줄로 구성된다.
설명은 `SKILL_PROMPT_DESC_LIMIT` 인 60자에서 자른다.
본문은 `skill_view` 로 읽을 때 들어가고, 조건부 스킬은 `_skill_should_show` 가
도구와 platform 으로 거른다.

스킬 하나는 API 호출 한 번의 입력에 대략 20~45 토큰(`o200k_base` 기준)을 더하고, 실행 안의 API 호출마다 다시 실린다.

**`skills` 는 읽기 전용 toolset 이 아니다.**
`skill_manage` 는 profile 로컬 스킬을 만들고 고친다.
외부 디렉터리가 쓰기 가능하면 사용자가 지시한 외부 스킬 수정도 가능하다.
`tools/skill_manager_tool.py` 의 외부 스킬 보호는 백그라운드 curator 의 쓰기만 막는다.

근거는 [v0.21.0 system_prompt.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/agent/system_prompt.py),
[skill_utils.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/agent/skill_utils.py),
[skill_manager_tool.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/tools/skill_manager_tool.py) 다.

#### 스킬 본문의 변수

**Hermes 는 스킬 본문에서 `${HERMES_SKILL_DIR}` 와 `${HERMES_SESSION_ID}` 만 바꾸고, Claude Code 의 `${CLAUDE_PLUGIN_ROOT}` 같은 다른 `${이름}` 은 그대로 둔다.**
2026-11-20 에 상류 main 의 `agent/skill_preprocessing.py` 의 `_SKILL_TEMPLATE_RE` 로 확인했고, 기준 버전 v0.23.2 에서 실측하지는 않았다.
그대로 남은 `${이름}` 은 모델이 셸 명령에 옮겨 쓰면 셸이 실행 공간의 env 로 푼다. 그 env 는 셸 설정의 `docker_env` 로 들어간다(위 「실행 공간」 의 칸 표).
플러그인의 에이전트용 스킬은 이 동작에 기대어, 셸 설정이 요구 env 를 넘길 때만 설치된다([ADR-20261120 / plugin-agent-skills](adr/ADR-20261120-plugin-agent-skills.md)). Hermes 를 올릴 때 치환 목록이 늘었는지 다시 본다.

#### `skill_manage` 만 빼는 설정

v0.21.5 소스로 확인했다. **`skill_view` 를 두고 `skill_manage` 만 도구 목록에서 빼는 공식 설정은 없다.**

| 방법 | 결과 |
| --- | --- |
| `agent.disabled_toolsets` | toolset 이름만 받는다. `skill_manage` 하나만 든 toolset 은 없고, 도구 이름을 넣으면 모르는 이름으로 무시한다. `skills` 나 옛 이름 `skills_tools` 를 넣으면 `skill_view` 와 색인까지 빠진다 |
| `platform_toolsets.api_server` | 같은 toolset 이름 목록이라 같은 결과다 |
| plugin 의 `registry.deregister` | 자기가 등록하지 않은 도구는 `plugins.entries.<plugin>.allow_tool_override: true` 가 있어야 해제된다. profile 범위 plugin 은 전역 도구를 해제하지 못하고, 전역 plugin 이 해제하면 같은 프로세스의 모든 profile 에 걸린다 |
| 한 번 묻고 끝나는 실행의 도구 숨김 | `agent/oneshot_footprint.py` 는 `hermes chat -q` 같은 한 번 실행에서만 `skill_manage` 를 숨긴다. API server 실행은 해당하지 않는다 |

도구를 빼도 안내문은 남는다.
`agent/prompt_builder.py` 의 색인 안내문은 `skill_manage` 가 있든 없든
「If a skill has issues, fix it with skill_manage(action='patch').」 와
「After difficult/iterative tasks, offer to save as a skill.」 를 싣는다.
`skill_manage` 가 있을 때만 붙는 것은 `SKILLS_GUIDANCE` 와 memory 안내의 `skill_manage` 문장이다.

그래서 Control Plane 은 실행 입력 앞 단락으로 모델에게 쓰지 말라고 알리고, 서명 plugin 이 호출을 막는다.
근거는 [toolsets.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/toolsets.py),
[model_tools.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/model_tools.py) 의 `_apply_toolset_selection`,
[tools/registry.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/registry.py) 의 `deregister`,
[agent/system_prompt.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/system_prompt.py) 의 `_tool_guidance_block`,
[agent/prompt_builder.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/prompt_builder.py) 다.

#### 입력 비용은 스킬 색인보다 도구 정의가 더 크다

스킬 수를 줄이는 것보다 도구를 잠그는 것이 입력 토큰을 훨씬 많이 줄인다.
한 profile 에서 스킬을 97개에서 6개로 줄이면 입력이 17% 줄었고, 도구를 모두 잠그면 도구 안내까지 빠져 65.5% 줄었다.
비용을 줄이려면 도구 설정을 함께 본다.

v0.21.0 과 v0.21.3 Runs API 의 `usage` 에는 cache 항목이 없다.
`input_tokens`, `output_tokens`, `total_tokens` 뿐이다.
`cached_input_tokens` 가 실행 기록에서 비어 있는 것은
prompt cache 가 붙지 않아서가 아니라 이 API 가 보고하지 않기 때문이다.
v0.21.5 부터는 `usage` 에 cache 칸이 오고 `HttpHermesRunsClient` 가 `cache_read_tokens` 를 읽는다.

이미 연결한 스킬의 본문과 색인 변경이 언제 적용되는지는 [`hermes/docs/hermes-contract.md`](hermes-contract.md#변경이-적용되는-시점) 의 「변경이 적용되는 시점」 이 갖는다.

### 스킬 커맨드와 API server

2026-09-29 에 v0.21.5(태그 `v2026.9.24`) 소스로 확인했다. 링크 접두사는 `https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/` 이다.

#### CLI 와 gateway 는 `/<스킬>` 을 스킬 호출로 바꾼다

- gateway 는 내장 명령과 plugin 명령을 먼저 본 뒤 `_hm_skill_slash_rewrite`(`gateway/run_inbound.py`)가 `/<스킬> 할 일` 을 스킬 호출 메시지로 **통째로 바꿔** 일반 메시지로 넘긴다. 등록되지 않은 이름은 모델에 보내지 않고 `Unknown command` 로 답한다
- CLI(`cli.py` 의 `_run_skill_slash_command`)와 TUI 도 같은 builder 를 쓴다
- 메시지는 `agent/skill_commands.py` 의 `build_skill_invocation_message` 가 만든다. 「사용자가 이 스킬을 호출했다」는 첫 줄, 전처리한 `SKILL.md` 본문, 스킬 디렉터리, 보조 파일 목록과 `skill_view(name, file_path)` 로 읽으라는 안내, 사용자가 붙인 할 일 순이다
- 본문은 `skill_view` 를 **Python 함수로 직접** 불러 읽는다. 도구 호출을 거치지 않으므로 `skills` toolset 이 닫혀 있어도 동작한다
- 슬래시 이름은 소문자로 바꾸고 공백과 `_` 를 `-` 로 바꾼 것이다(`slugify_skill_name`). 내장 명령과 겹치면 자동 등록하지 않는다
- 전역 `skills.disabled` 와 `skills.platform_disabled.<platform>` 에 있는 스킬은 막힌다. 색인에서 숨기는 조건부 스킬 조건(`requires_toolsets` 등)은 슬래시 경로에 적용되지 않는다

#### API server 는 `/` 를 해석하지 않는다

- `/v1/runs` 는 `input` 을 그대로 `agent.run_conversation(user_message=...)` 에 넘긴다(`gateway/platforms/api_server_runs.py` 의 `_handle_runs`, `_run_agent_sync`). `/v1/chat/completions` 도 마지막 user 메시지를 그대로 쓴다
- API server 는 gateway 의 명령 처리와 `pre_gateway_dispatch` hook 을 거치지 않는다. `/<스킬> 할 일` 이 평문으로 모델에 간다
- API server 실행은 `platform="api_server"` 로 묶여 `skill_view` 와 색인이 `skills.platform_disabled.api_server` 를 적용받는다

그래서 웹 입력창의 스킬 커맨드는 Control Plane 이 해석한다. 결정은 [ADR-035](../../backend/docs/adr/ADR-035-대화창의-스킬-커맨드는-control-plane-이-해석해-hermes-에-넘긴다.md) 에 있다.
Control Plane 이 「`skill_view` 로 읽고 따르라」는 입력으로 바꿔 보내면 아래 조건이 걸린다.

| 조건 | 까닭 |
| --- | --- |
| `skills` toolset 이 켜져 있어야 한다 | 닫히면 `skill_view` 가 도구 목록에 없어 호출이 오류 결과가 된다 |
| 스킬이 전역이나 `api_server` 로 꺼져 있지 않아야 한다 | `skill_view` 가 `Skill 'x' is disabled` 로 거절한다 |
| 색인에서 숨은 조건부 스킬도 이름을 알면 읽힌다 | `skill_view` 는 조건부 표시 조건을 보지 않는다. OS 가 맞지 않는 것만 막는다 |

모델이 도구를 부르지 않는 일이 실제로 보이면, profile 플러그인의 `pre_llm_call` 이 돌려주는 `{"context": ...}` 로 `build_skill_invocation_message` 결과를 붙이는 방법이 있다. `pre_llm_call` 은 API server 실행에서도 불린다(`agent/turn_context.py`).

#### 모델이 스킬을 읽은 것을 아는 법

`skill_view` 도구 호출의 `tool.started` 사건 `preview` 는 스킬 이름이다. 참고 파일을 읽으면 `이름 → 파일 경로` 모양이다(`agent/display.py` 의 `_preview_skill_view`).
이름 규칙에 맞지 않으면 버린다.

미리보기는 길이 상한에서 잘릴 수 있다. v0.21.5 소스로 확인했다.

- `_preview_skill_view` 는 미리보기를 만든 뒤 `_tail_trunc` 로 자른다
- `_tail_trunc` 는 상한을 넘으면 앞에서 상한보다 3자 적게 남기고 끝에 `...` 을 붙인다. 상한이 3 이하이면 점만 남긴다
- 상한은 설정 `display.tool_preview_length` 이고 기본값은 0 이다. 0 이면 자르지 않는다

이름 규칙이 점을 받으므로 이름 중간에서 잘린 값도 규칙에는 맞는다.
그래서 이름 부분이 `...` 로 끝나면 잘린 것으로 보고 버린다.
파일 경로 쪽만 잘린 `이름 → 경로...` 는 이름이 온전하므로 받는다.
Control Plane 은 도구 내용을 가리기 전에 이 미리보기에서 이름을 꺼낸다([Runs API 계약](../../docs/features/agent/execution/README.md#도구-내용-가리기)).

#### 스킬 목록을 얻는 곳

| 경로 | 결과 |
| --- | --- |
| API server `GET /v1/skills` | v0.21.5 에서 늘 500. `_handle_skills` 가 `_find_all_skills` 에 없는 인자 `include_editorial` 을 넘겨 `TypeError` 가 난다. 테스트는 그 함수를 mock 으로 바꿔 두어 잡지 못한다 |
| 대시보드 `GET /api/skills?profile=` | 이름, 설명, 켜짐, 출처(`provenance`), 사용 횟수(`usage`)를 준다. 대시보드 plugin 은 Control Plane 의 요청에 profile 의 설치 소유 기록과 스킬 파일을 확인해 설치된 플러그인 스킬에만 `connector_id`, `connector_title` 을 더한다. 플러그인 이름을 읽을 수 없으면 id 를 제목으로 쓴다. `enabled` 는 전역 `disabled` 만 보고 `platform_disabled` 는 보지 않는다 |
| 대시보드 `GET /api/skills/content?name=&profile=` | `SKILL.md` 원문 |

슬래시로 부를 수 있는 이름의 목록을 주는 HTTP 경로는 없다. 이름 규칙대로 계산한다.

## 도구와 스킬의 설정 API

### 도구와 스킬과 승인 설정을 HTTP 로 쓰는 길

#### 대시보드 설정 API

대시보드 웹서버는 `_profile_scope(profile)` 안에서 profile 의 설정을 읽고 쓴다.
아래 경로는 API server 의 `/v1/runs` 와 다른 서버가 처리한다.

| 경로 | 동작 | 근거 함수 |
| --- | --- | --- |
| `GET /api/config/raw` | `config.yaml` 원문을 읽는다 | `hermes_cli/web_server.py` 의 `get_config_raw` |
| `GET /api/config` | 환경 변수 참조를 펼친 설정을 읽는다 | 같은 파일의 `get_config`, `load_config` |
| `PUT /api/config` | 받은 값을 디스크 원문에 병합한다. 쓸 수 있는 키를 제한하지 않는다 | 같은 파일의 `update_config`, `hermes_cli/config.py` 의 `_deep_merge` |
| `PUT /api/config/raw` | 받은 YAML 로 설정 파일 전체를 바꾼다 | `update_config_raw` |
| `GET /api/tools/toolsets` | toolset 의 이름, 설명, 도구 목록을 읽는다 | `hermes_cli/web_routers/tools.py` 의 `get_toolsets` |
| `PUT /api/tools/toolsets/{name}` | 보통 `platform_toolsets.cli` 를 바꾼다. Discord 전용은 `discord` 에 저장한다 | 같은 파일의 `toggle_toolset`, `_toolset_configuration_platform` |
| `GET /api/skills` | 스킬 목록, 켜짐 여부와 출처를 읽는다 | `hermes_cli/web_routers/skills.py` 의 `get_skills` |
| `PUT /api/skills/toggle` | `skills.disabled` 에 이름을 넣거나 뺀다 | 같은 파일의 `toggle_skill`, `save_disabled_skills` |
| `POST /api/skills`, `PUT /api/skills/content` | profile 로컬 스킬을 만들거나 본문을 바꾼다 | 같은 파일의 `create_skill`, `update_skill_content` |
| `/api/mcp/servers` 계열 | `mcp_servers` 를 조회, 추가하고 `enabled` 를 바꾼다 | `hermes_cli/web_routers/mcp.py` |

`PUT /api/config` 는 객체를 재귀로 병합하고 목록은 받은 값으로 통째로 바꾼다.
따라서 `platform_toolsets.api_server`, `agent.disabled_toolsets`, `skills.external_dirs` 를
각각 원하는 목록으로 쓸 수 있다.
병합의 바탕은 `read_raw_config()` 의 원문이라 `${VAR}` 참조는 그대로 남는다.
반면 `GET /api/config` 는 `_expand_env_vars` 가 펼친 비밀값도 응답에 싣는다.
기계용 설정 조회에는 `GET /api/config/raw` 를 쓰되 원문도 민감한 설정으로 취급한다.

**대시보드 toolset 토글은 API 실행의 도구를 바꾸지 않는다.**
API 실행은 `platform_toolsets.api_server` 를 읽는다.
`GET /api/tools/toolsets` 는 목록 원본으로 쓸 수 있지만, 토글 응답의 `enabled` 는 CLI 기준이다.
스킬 토글의 `skills.disabled` 는 그 profile 의 모든 platform 에 적용된다.
platform 별 `skills.platform_disabled.<platform>` 은 이 토글 경로로 쓰지 않는다.
필수 스킬 `hermes-agent` 는 `agent/skill_utils.py` 의 `ESSENTIAL_SKILLS` 로 보호되어 끌 수 없다.

기계용 인증은 [「profile 을 HTTP 로 만드는 길」](hermes-contract.md#profile-을-http-로-만드는-길) 의 token provider 를 쓴다.
`register_token_route` 는 메서드를 보지 않고 경로 문자열만 맞춘다.
본문이나 query 로 profile 을 고르는 설정 경로를 열면 모든 profile 에 열린다.
`PUT /api/config` 에서 `model`, `approvals`, `mcp_servers`, `terminal`, `memory` 등의
키를 골라 허용하는 기능은 Hermes 에 없다.
plugin 이 본문을 먼저 읽은 뒤 처리기가 다시 읽는 방식은 v0.21.3 에서 동작한다. [「설정 API와 profile 경계」](#설정-api와-profile-경계) 를 본다.

근거는 [v0.21.0 web_server.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/web_server.py),
[tools router](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/web_routers/tools.py),
[skills router](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/web_routers/skills.py) 다.

#### 변경이 적용되는 시점

| 바꾸는 것 | 적용 시점 | 근거 |
| --- | --- | --- |
| `platform_toolsets.api_server`, `agent.disabled_toolsets` | 다음 실행. 재시작이 필요 없다 | `_create_agent` 가 실행마다 새 agent 를 만들고 `_load_gateway_config` 가 profile 설정을 읽는다 |
| 도구 정의 | 다음 실행 | `model_tools.get_tool_definitions` 캐시 키에 toolset 목록과 설정 파일 지문이 들어 있다 |
| `skills.external_dirs`, `skills.disabled` | 다음 실행 | 외부 경로 캐시가 config mtime 을 보고 스킬 색인 캐시 키에 경로와 비활성화 목록이 들어 있다 |
| 연결된 디렉터리 안의 스킬 추가·삭제, 색인 설명 변경 | gateway 재시작 뒤 | `agent/prompt_builder.py` 의 `_SKILLS_PROMPT_CACHE` 키에 디렉터리 내용이 없다 |
| 대시보드로 스킬 생성·수정 | gateway 색인은 재시작 뒤 | `create_skill` 이 비우는 캐시는 대시보드 프로세스에만 있다 |
| `SKILL.md` 본문 | 다음 `skill_view`. 재시작이 필요 없다 | `skill_view` 가 파일을 직접 읽는다 |
| `mcp_servers` 추가 | gateway 의 MCP 설정 맞추기 작업의 다음 주기. 재시작이 필요 없다 | `gateway/run_profile_reconcile.py` 의 `reconcile_mcp_servers_with_config`. 기대는 지점은 `hermes_contract.py` 의 `LIVE_RELOAD` 가 확인한다([ADR-20261007 / connector-live-reload](../../docs/adr/ADR-20261007-connector-live-reload.md)) |
| 이미 연결된 MCP 서버의 허용 목록 | 다음 실행 | `_get_platform_tools` 가 실행마다 교집합을 만든다 |
| `approvals.mode`, `deny`, `timeout`, `cron_mode`, `unattended_mode`, `single_query_mode` | 다음 명령 판정 | `tools/approval.py` 의 읽기 함수가 `load_config_readonly()` 를 부른다 |
| `delegation.subagent_auto_approve` | 다음 위임 | `tools/delegate_tool.py` 의 `_get_subagent_approval_callback` |
| `command_allowlist` | 실행마다 다시 읽지 않는다 | `load_permanent_allowlist` 가 import 때 `_permanent_approved` 를 만든다 |

진행 중인 실행은 이미 만든 agent 의 도구 목록을 계속 쓴다.
`approvals.deny` 는 mode 와 yolo 판정보다 먼저 검사한다.
`approvals.mode` 를 바꾸며 보내는 `session.info` 는 대시보드 자기 profile 의 대화에만 간다.
API 경로에서 새 승인 설정을 읽는 것과는 별개다.

공유 listener 의 요청 문맥은 `gateway/run.py` 의 `_profile_runtime_scope` 가 만들고,
contextvar 를 통해 작업 스레드로 전달된다.
도구·스킬·승인 설정은 요청 profile 의 파일을 읽지만 다음 항목은 프로세스가 공유한다.

| 공유 항목 | 영향 |
| --- | --- |
| `command_allowlist` | listener 주인 profile 의 값이 모든 profile 에 적용된다. 보조 profile 의 값은 읽히지 않는다 |
| MCP 연결 | 기동 때 한 번 연결하고 profile 별 허용 목록과 교집합을 만든다 |
| 스킬 색인 캐시 | profile 별 키를 쓰지만 디렉터리 내용 변경은 알아채지 못한다 |
| gateway 재시작 | 그 listener 가 제공하는 모든 profile 의 실행에 영향을 준다 |

#### toolset 의 목록과 접근 범위

v0.21.0 의 `toolsets.py` 의 `TOOLSETS` 와
`hermes_cli/tools_config.py` 의 `CONFIGURABLE_TOOLSETS` 를 대조한 결과다.
**profile 분리는 셸이나 파일 도구의 파일 접근을 격리하지 않는다.**
terminal backend 가 `local` 이면 이 도구는 같은 컨테이너 안의 다른 profile 파일에도 닿는다.
`terminal`, `file`, `code_execution` 을 docker 실행 공간으로 옮기는 계약과 남는 구멍은 [실행 공간](hermes-contract.md) 이 갖는다.

| toolset | 대표 도구 | 접근 범위 | 설정 목록 |
| --- | --- | --- | --- |
| `terminal` | `terminal`, `process_manage` | 셸이 닿는 파일, 네트워크와 프로세스 | 있다 |
| `file` | `read_file`, `write_file`, `patch`, `search_files` | 컨테이너 파일 시스템 읽기·쓰기 | 있다 |
| `code_execution` | `execute_code` | Python 에서 열린 다른 도구를 호출한다 | 있다 |
| `browser` | `browser_navigate`, `browser_exec`, `web_search` 등 | 브라우저 조작, 페이지 스크립트와 외부 웹 | 있다 |
| `computer_use` | `computer_use` | 데스크톱 화면과 입력 | 있다 |
| `web`, `x_search` | `web_search`, `web_extract`, `x_search` | 외부 검색·추출 API. `x_search` 는 기본 꺼짐 | 있다 |
| `memory`, `session_search` | 같은 이름의 도구 | profile 기억 읽기·쓰기와 지난 대화 검색 | 있다 |
| `skills` | `skills_list`, `skill_view`, `skill_manage` | 스킬 읽기·쓰기. 외부 스킬도 쓰기 가능하면 수정할 수 있다 | 있다 |
| `cronjob`, `delegation` | `cronjob_manage`, `delegate_task` | 무인 예약 실행과 자식 agent 생성 | 있다 |
| `image_gen`, `video_gen` | `image_generate`, `video_generate`, `xai_video_edit`, `xai_video_extend` | 외부 유료 생성 API. `video_gen` 은 기본 꺼짐 | 있다 |
| `tts`, `stt` | `text_to_speech`. `stt` 는 도구가 없다 | 음성 합성·인식 API. 인식은 `stt.enabled` 로 켠다 | 있다 |
| `vision`, `video` | `vision_analyze`, `video_analyze` | 이미지·영상 분석. `video` 는 기본 꺼짐 | 있다 |
| `todo`, `clarify` | `todo_list`, `clarify` | 실행 안의 할 일과 사용자 질문 | 있다 |
| `context_engine` | 엔진이 정한다 | 기본 엔진이 아닐 때 도구가 생긴다 | 있다 |
| `homeassistant`, `spotify` | `ha_*`, `spotify_*` | 스마트홈 기기와 Spotify 계정. 기본 꺼짐 | 있다 |
| `discord`, `discord_admin` | 같은 이름의 도구 | Discord 읽기·참여·관리. 기본 꺼짐, Discord 전용 | 있다 |
| `yuanbao` | `yb_*` | Yuanbao 메시지 | 있다 |
| `kanban` | `kanban_*` | 디스패처가 띄운 작업자의 작업판 | 없다 |
| `a2a`, `google_meet` | plugin 이 정한다 | plugin toolset. `a2a` 는 기본 꺼짐 | 없다 |
| `project`, `desktop_ui`, `feishu_*`, `bot_room` | GUI 또는 해당 platform 전용 | API 경로와 관계없다 | 없다 |

#### 웹 검색 서비스

2026-11-18 에 v0.23.2 tag 소스로 확인했다. 운영 왕복으로는 확인하지 않았다.
`web` toolset 의 `web_search` 와 `web_extract` 가 어느 서비스로 도는지는 profile 설정의 `web` 절이 정한다. 이 저장소가 어떻게 쓰는지는 [`docs/features/chat/answer-quality/README.md`](../../docs/features/chat/answer-quality/README.md) 의 「검색 서비스」 가 갖는다.

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| 서비스 고르기 | `web` 절의 `search_backend` 가 검색을, `extract_backend` 가 본문 읽기를 정한다. 둘 다 없으면 같은 절의 `backend`, 그것도 없으면 key 가 있는 서비스, key 없이 되는 서비스 순으로 스스로 고른다 | `tools/web_tools.py` 의 `_get_search_backend`, `_get_extract_backend` |
| OpenAI 내장 검색 | `search_backend` 가 `openai-native` 이고 요청이 ChatGPT 구독 경로(Codex backend)로 갈 때, 모델에 주는 `web_search` 함수를 OpenAI 서버가 실행하는 내장 검색 도구로 바꿔 보낸다. 검색만 맡고 본문 읽기는 다른 서비스가 맡는다 | `agent/transports/codex.py`, `plugins/web/openai_native/provider.py` |
| 내장 검색의 사건 | 서버에서 돈 검색은 응답의 `web_search_call` 항목으로 오고 Hermes 는 이것을 도구 호출로 다루지 않는다. `tool.started` 와 `tool.completed` 가 오지 않아 Control Plane 의 실행 사건에 검색이 남지 않는다. 답의 출처 주석도 읽지 않아 출처는 모델이 답 글에 쓴 링크로만 남는다 | `agent/codex_responses_adapter.py` |
| 내장 검색과 다른 경로 | 내장 검색을 고른 채 ChatGPT 구독 경로가 아닌 모델로 돌면 `web_search` 가 오류를 돌려준다. 다른 서비스로 넘어가지 않는다 | `plugins/web/openai_native/provider.py` |
| key 가 있는 서비스의 순서 | 고른 값이 없으면 `TAVILY_API_KEY`, `PERPLEXITY_API_KEY`, `EXA_API_KEY`, `PARALLEL_API_KEY`, `KEENABLE_API_KEY`, `FIRECRAWL_API_KEY` 순으로 key 가 있는 첫 서비스를 쓰고, 없으면 key 없는 무료 서비스 묶음을 돌아가며 쓴다 | `tools/web_tools.py` 의 `_autodetect_backend`, `_keyless_backend` (2026-11-21 확인) |
| key 를 읽는 곳 | profile 마다 실행 범위가 따로라 Hermes 프로세스의 환경 변수는 보이지 않는다. 그 profile 의 `.env` 나, 모든 profile 에 덮어 적용되는 관리용(managed scope) `.env` 에 있어야 한다 | `agent/secret_scope.py` 의 `get_secret`, `build_profile_secret_scope` (2026-11-21 확인) |
| key 가 있는 호출이 실패했을 때 | `web.keyless_rescue`(기본 켜짐)이면 그 호출 하나만 key 없는 무료 서비스로 다시 해 본다. 다음 호출은 다시 key 가 있는 서비스로 간다. 실패한 응답은 캐시하지 않는다 | `tools/web_tools_rescue.py`, `tools/web_tools.py` 의 `_memoized_search` (2026-11-21 확인) |
| 본문 읽기 제한 시간 | `web.extract_timeout` 초(기본 120)가 지나면 그 호출에 담긴 주소 모두를 시간 초과 실패로 돌려준다. 한 호출 안의 주소는 같은 제한 시간을 나눠 쓴다. 제한은 첫 서비스에만 걸린다. key 가 있는 서비스가 시간 초과되면 무료 등급으로 다시 해 보는 쪽에는 제한이 없다. key 가 없으면 첫 서비스가 무료 등급이고 다시 해 보지 않아 호출 전체가 제한 안에 든다 | `tools/web_tools_extract.py` 의 `_extract_timeout_seconds` (2026-11-21 확인) |
| 날짜 | 시스템 프롬프트에 대화를 시작한 날짜와, 문맥을 마지막으로 다시 만든 때의 오늘 날짜가 든다. turn 마다 갱신되지 않는다. 그래서 Control Plane 이 대화 turn 마다 날짜 줄을 따로 넣는다 | `agent/system_prompt.py` |

#### 웹 도구의 결과

2026-11-21 에 v0.23.2 tag 소스로 확인했다. 운영 왕복으로는 확인하지 않았다.
`fos-ctx` 가 이 결과에서 주소를 뽑아 Control Plane 에 알린다([`fos-ctx` README](../plugins/fos-ctx/README.md) 의 「찾은 주소를 알린다」).

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| `web_search` 의 결과 | JSON 글 `{"success": true, "data": {"web": [{"title", "url", "description", "position"}]}}` 이다. 실패는 `{"success": false, "error": "..."}` 이고 `error` 에 예외 글이 든다 | `tools/web_tools.py` 의 `web_search_tool` |
| `web_extract` 의 결과 | JSON 글 `{"results": [{"url", "title", "content", "error"}]}` 이다. `url` 은 요청한 주소, `content` 는 마크다운 본문이다. 본문을 LLM 으로 요약하지 않는다. 상한(기본 15,000자)을 넘는 본문은 앞과 뒤만 남긴다. 본문 안의 base64 사진은 `[IMAGE: alt]` 로 바꾸고 사진의 실제 주소는 링크로 남긴다 | `tools/web_tools.py` 의 `web_extract_tool`, `tools/web_tools_extract.py` 의 `_result_entry` |
| 결과 hook 이 받는 글 | `transform_tool_result` 는 자르지 않은 결과 글 전체와 `tool_call_id` 를 받는다. Control Plane 이 받는 `tool.completed` 의 `preview` 는 500자로 잘려 있어 주소를 뽑는 데 쓸 수 없다 | `model_tools.py` 의 `_apply_transform_tool_result_hook` |
| OpenAI 내장 검색 | 검색이 Hermes 의 도구로 돌지 않아 결과 hook 이 불리지 않는다. 위 「웹 검색 서비스」 를 본다 | `agent/codex_responses_adapter.py` |

상품 사진을 위한 `product_page_read`는 fos-ctx가 `PluginContext.register_tool`로 자기 toolset `fos-product-page`에 등록하는 비동기 도구다. 이 toolset은 웹 검색(`web`)을 허락한 profile에서만 켠다. 아래 「plugin toolset 이름」을 본다. 기본 `web_extract`의 등록부는 마크다운으로 읽고, `_trim_results`가 제공자 메타데이터를 빼므로 상품 사진용 원본 HTML은 별도로 받는다.

플러그인은 Hermes의 무료 Firecrawl 클라이언트와 같은 API에 `rawHtml`을 요청한다. `_validate_extract_urls`, `async_is_safe_url`, `check_website_access`로 읽기 시작 주소를 확인하고, 응답의 `_final_url`에도 공개 네트워크·웹사이트 정책을 적용한다. 사용하는 내부 함수와 등록부는 `hermes/tests/test_found_links_contract.py`가 대조한다. 원본 HTML은 상품 사진 후보를 뽑은 뒤 버린다.

`_get_platform_tools` 는 모든 활성화 규칙을 적용한 뒤 `agent.disabled_toolsets` 를 뺀다.
없는 비활성화 이름은 집합에서 빠질 것이 없어 오류 없이 무시된다.
허용 목록의 잘못된 이름은 목록 전체가 무효일 때만 마지막 검사에서 알린다.

`platform_toolsets.api_server` 에 이름을 명시해도 그 목록만 켜지는 것은 아니다.

- `_enable_recently_shipped_toolsets` 가 새 toolset 을 더할 수 있다. v0.21.0 의 추가 목록은 비어 있다.
  `known_builtin_toolsets` 에 적힌 이름은 이미 확인하고 거절한 것으로 본다.
- `known_plugin_toolsets` 에 없는 plugin toolset 은 기본 꺼짐 목록을 제외하고 켜진다. 아래 「plugin toolset 이름」 을 본다.
- MCP 서버 이름을 하나도 지정하지 않으면 등록된 MCP 서버가 모두 통과한다.
  전부 막으려면 `no_mcp` 를 둔다.

허용 목록 키를 없애면 `hermes-api-server` 복합 toolset 을 쓴다.
v0.21.0 에서 기본 꺼짐 목록을 뺀 결과는 다음과 같다.

```text
browser, code_execution, cronjob, delegation, file, image_gen, memory,
session_search, skills, terminal, todo, vision, web
```

managed scope 의 `apply_managed_overlay` 는 설정 leaf 마다 사용자 값보다 우선한다.
목록은 통째로 바뀌고 managed scope 는 프로세스에 하나다.
여기에 `agent.disabled_toolsets` 를 두면 모든 profile 에 같은 목록이 적용되어
profile 별 목록을 대신한다.

근거는 [v0.21.0 tools_config.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/tools_config.py),
[toolsets.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/toolsets.py),
[managed_scope.py](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/managed_scope.py) 다.

#### plugin toolset 이름

**plugin 도구는 Hermes 기본 toolset 이름(`web` 등)으로 등록하지 않는다.**
plugin 이 `register_tool(toolset=...)` 에 준 이름은 plugin toolset 이 된다(`_get_plugin_toolset_keys`).
`_enabled_plugin_toolsets` 는 그 platform 의 `known_plugin_toolsets` 에 없는 plugin toolset 을 허용 목록과 상관없이 켠다.
그래서 내장 이름으로 등록하면 그 내장 toolset 전체가 허용 목록 밖에서 열린다.
2026-11-21 에 상품 페이지 도구를 `web` 으로 등록해, 웹 검색을 허락하지 않은 손님 profile 에 웹 검색이 열린 일이 있었다.

`known_plugin_toolsets` 는 Hermes 의 도구 화면 저장(`_save_platform_tools`)만 쓴다. 대시보드 `PUT /api/config` 처리기는 쓰지 않는다.
그래서 우리 쪽이 이렇게 맞춘다.

| 무엇 | 어디 |
| --- | --- |
| 새 profile 의 `known_plugin_toolsets.api_server` 에 `fos-product-page` 를 적는다 | profile 틀 |
| API 허용 목록을 쓸 때 같은 기록을 적고, 목록의 `fos-product-page` 를 `web` 에 맞춘다. 새 이름을 모르는 이전 Control Plane 이 `web` 만 보내도 함께 켠다 | `dashboard-profile-api` 의 `product_page_toolset.py` |
| 기동 때 이미 있는 profile 의 기록을 채우고 허용 목록의 `fos-product-page` 를 Hermes 가 최종 계산한 웹 검색 권한에 맞춘다. 문자열로 저장된 옛 목록과 `agent.disabled_toolsets` 도 Hermes 처럼 해석한다 | 같은 파일의 기동 이관 |
| Hermes 에 쓰는 목록에 `web` 이 있을 때만 `fos-product-page` 를 둔다 | Control Plane `HttpHermesToolsetClient` |

`fos-attachments` 는 기록에 적지 않아 모든 profile 에서 켜진다. 현재 실행의 대화 사진만 읽어 그대로 둔다.
규칙의 소스 대조는 `hermes/tests/test_found_links_contract.py`, 저장과 이관은 `test_dashboard_profile_api_product_page.py` 가 본다.

#### 설정 API와 profile 경계

`hermes_cli.web_routers.config_env.update_config`는 `ConfigUpdate`의 `config`를 기존 원문에 재귀 병합한다.
목록은 받은 목록으로 바뀌며, `model`, `approvals`, `mcp_servers` 같은 다른 키도 막지 않는다.
본문에 `profile`이 있으면 query의 `profile`보다 먼저 선택한다.
`_profile_scope`는 선택한 profile의 설정과 스킬 경로를 가리키지만 요청자가 그 profile의 주인인지는 판단하지 않는다.
`token_auth_middleware`도 등록된 경로의 토큰만 인증하고 본문을 제한하지 않는다.
근거는 [설정 처리기](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/config_env.py), [profile 범위](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_server_profiles.py), [토큰 인증](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/dashboard_auth/token_auth.py)이다.

plugin 미들웨어가 `await request.json()`으로 본문을 먼저 읽어도 처리기는 같은 본문을 다시 읽어 저장한다.
따라서 plugin은 JSON 객체의 최상위 키와 `config` 아래 키를 정확히 검사하고, query와 본문의 profile이 모두 토큰에 묶인 대상과 같은지 확인해야 한다.

현재와 같은 단일 서비스 토큰에는 profile 신원이 들어 있지 않다.
그 토큰으로 요청한 서로 다른 사용자 사이의 profile 경계를 plugin만으로 증명하려면 profile별 토큰 또는 서버가 검증하는 profile 신원값이 추가로 필요하다.
Control Plane이 주인을 검사해 정확한 profile만 보낼 수는 있지만, 공유 토큰 자체가 유출되면 다른 profile을 지정할 수 있다.
`GET /api/config`는 환경 변수 참조를 펼친 설정을 돌려줄 수 있으므로 도구 화면의 조회 경로로 열지 않는다.

도구 선택값을 저장할 때는 제품이 허용한 이름만 받아 목록 전체를 계산하고, `memory`를 항상 제거해야 한다.
Control Plane MCP(`fos-assistant`)의 서버 이름은 API 허용 목록에 계속 남겨야 한다. 연결을 붙인 에이전트의 profile 도 같고, 그 목록에는 붙인 플러그인의 서버 이름이 함께 있다. 도구 저장은 그 이름을 함께 보내고, 대시보드 plugin 은 그 이름이 빠진 목록을 거절한다([`docs/features/connectors/connector/README.md`](../../docs/features/connectors/connector/README.md) 의 「바인딩 설치」).
남아 있는 옛 플러그인 에이전트의 profile 은 예외다. 그 목록은 설치한 플러그인의 MCP 서버 이름과 그 플러그인의 manifest 가 선언한 읽기 전용 이미지 도구(`vision`)만 갖고 대시보드 plugin 의 설치가 쓴다([ADR-045](../../backend/docs/adr/archive/ADR-045-커넥터-에이전트는-자기-mcp-서버만-받고-memory-와-control-plane-도구를-받지-않는다.md)).
등록된 MCP 서버 이름이 하나도 없는 목록은 모든 활성 MCP 서버를 통과시킬 수 있으므로, 알 수 없는 이름만 남은 목록을 허용해서는 안 된다.
`_get_platform_tools`로 저장 뒤 실제 목록을 계산해 허용 목록과 대조한다.
새 plugin toolset은 저장 목록에 없어도 자동으로 켜질 수 있고, `agent.disabled_toolsets`는 마지막에 적용되므로 둘 다 확인해야 한다.
근거는 [도구 설정 계산](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/tools_config.py)이다.

#### 도구 목록 조회와 버전 차이

`GET /api/tools/toolsets`는 `name`, `label`, `description`, `tools`, `enabled`, `configured`, `platform`을 돌려준다.
격리 컨테이너에서 29개 항목을 받았다.
`enabled`는 `_toolset_configuration_platform`을 따른다. 대부분의 도구에서는 `cli`라 API 실행의 켜짐 상태와 다를 수 있다.
v0.21.3의 API server는 별도 `GET /v1/toolsets`를 제공하며 같은 설명과 도구 목록에 **`api_server` 기준 `enabled`**를 붙인다.
**두 경로의 응답 모양이 다르다.** 대시보드 경로는 항목 배열을 그대로 돌려주고, `GET /v1/toolsets`는 `{"object": "list", "platform": "api_server", "data": [...]}`로 감싼다.
이 목록에는 MCP 서버 이름이 없다. v0.21.3의 실제 응답 29개 항목에도 기억 MCP 이름이 없었고, 이 경로의 구현도 내장 도구 목록을 반환한다.
따라서 Control Plane MCP 서버 `fos-assistant`는 설정에 넣되, 저장 뒤 이 경로로 다시 읽은 결과와 비교하지 않는다.
근거는 [대시보드 도구 경로](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/tools.py), [API server 도구 경로](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server.py)다.

v0.21.0과 비교하면 v0.21.3의 설정 가능한 목록에 `connections`와 `kanban`이 들어왔다.
`kanban`은 기본 꺼짐이다.
아무 목록도 저장하지 않은 API server의 기본 계산에는 v0.21.0의 목록에 없던 `connections`가 들어간다.
새 profile에 허용 목록 키를 빠뜨리면 도구가 넓게 열리는 이유다.
근거는 [v0.21.0 도구 목록](https://github.com/NousResearch/hermes-agent/blob/v2026.8.31/hermes_cli/tools_config.py), [v0.21.3 도구 목록](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/tools_config.py), [v0.21.3 릴리스](https://github.com/NousResearch/hermes-agent/releases/tag/v2026.9.14)다.

#### 지난 대화 검색의 범위

`session_search` 는 profile 하나에 갇히지 않는다.

| 호출 | 읽는 범위 |
| --- | --- |
| `profile` 인자 없음 | 지금 profile 의 `state.db` 에 있는 모든 대화. API, Discord, CLI 를 가리지 않고, 그룹 공개 에이전트로 다른 사용자가 나눈 대화도 들어 있다 |
| `profile` 인자 있음 | 그 이름의 profile 의 `state.db` 를 읽기 전용으로 연다. profile 이 있는지만 확인한다 |

`kanban`, `subagent`, `tool` 에서 시작한 세션만 목록에서 뺀다.
근거는 [v0.21.3 `tools/session_search_tool.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/session_search_tool.py) 의 `_resolve_profile_db`, `_dispatch` 와 도구 설명의 `profile` 항목이다.
그래서 이 도구는 관리자 등급이고 켜진 에이전트는 비공개로만 둔다([ADR-029](../../backend/docs/adr/ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md)).

#### 스킬 파일과 색인 적용 시점

대시보드의 `POST /api/skills`와 `PUT /api/skills/content`는 `SKILL.md` 하나만 만들거나 바꾼다.
생성에는 YAML frontmatter의 `name`, `description`, 비어 있지 않은 본문이 필요하다.
스킬 이름과 범주 이름은 최대 64자이며 소문자, 숫자, 점, 밑줄, 붙임표를 쓴다.
새 스킬의 설명은 색인 예산에 맞춰 60자 이하여야 하고 `SKILL.md`는 최대 100,000자다.

v0.21.5 의 `tools/skill_manager_tool.py` 의 `_validate_frontmatter(content, new_skill)` 를 읽고 확인한 검사다.

| 검사 | 언제 | 세는 법 |
| --- | --- | --- |
| 설명 60자(`SKILL_PROMPT_DESC_LIMIT`) | 새 스킬(`create`)만. 고칠 때는 보지 않는다 | `len(desc.strip().strip("'\""))`. 앞뒤 공백과 앞뒤 따옴표를 뺀 Python 문자 수, 곧 code point 수 |
| 설명 1024자(`MAX_DESCRIPTION_LENGTH`) | 늘 | 앞뒤를 빼지 않은 문자 수 |
| 앞머리 뒤 본문 | 늘 | 닫는 `---` 줄 뒤가 공백뿐이면 「SKILL.md must have content after the frontmatter」 로 거절한다 |

이름 64자(`MAX_NAME_LENGTH`)와 설명 1024자는 `tools/skills_tool_plugin.py` 에도 같은 값으로 있다.
색인은 `agent/skill_utils.py` 의 `extract_skill_description` 이 같은 방법으로 앞뒤를 뺀 설명을 60자에서 잘라 57자에 `...` 을 붙인다.
Control Plane 이 저장 규칙을 이 검사에 맞추는 까닭은 [ADR-034](../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) 의 「저장할 수 있는 스킬은 Hermes 가 제대로 고를 수 있는 스킬이다」 에 있다.
근거는 [v0.21.5 skill_manager_tool.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/skill_manager_tool.py), [skill_utils.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/skill_utils.py), [skills_tool_plugin.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/skills_tool_plugin.py) 다.
이 두 HTTP 경로에는 `references/`, `templates/`, `assets/`, `scripts/` 파일 인자가 없다.
`skill_manage(write_file)`는 해당 네 하위 디렉터리의 텍스트 파일을 다루며 파일당 1 MiB와 100,000자 제한이 있지만, 대시보드 HTTP 경로로 노출되지 않았다.
근거는 [스킬 HTTP 경로](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/skills.py), [스킬 쓰기와 검증](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/tools/skill_manager_tool.py)이다.

`DELETE /api/skills`는 없다. 스킬을 빼려면 `skills.external_dirs`에서 경로를 뺀다.

대시보드가 스킬을 만들면 자기 프로세스의 색인 캐시만 비운다.
공유 gateway의 `build_skills_system_prompt` 메모리 캐시 키에는 스킬 디렉터리 경로와 비활성화 목록은 있지만 디렉터리 내용은 없다.
격리 컨테이너에서 별도 프로세스의 `POST /api/skills`가 200으로 파일을 만든 뒤에도 이미 색인을 계산한 프로세스의 다음 색인에는 새 스킬이 없었다.
별도 프로세스의 `PUT /api/skills/content`로 설명을 고쳐도 기존 설명이 남았다.
반면 `skills.external_dirs`에 새로운 버전 경로를 더하자 같은 프로세스의 다음 색인에 새 스킬이 나타났다.
`PUT /api/skills/toggle`로 `skills.disabled`를 바꾸면 캐시 키가 달라져 다음 색인에서 빠졌다.
`/reload-skills`는 명령 목록을 다시 훑지만 시스템 프롬프트 캐시는 비우지 않는다.
근거는 [색인 캐시](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/agent/prompt_builder.py), [스킬 경로 계산](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/agent/skill_utils.py), [다시 읽기 명령](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/slash_commands.py)이다.

따라서 스킬 묶음은 profile 전용의 새 버전 디렉터리에 전부 올린 뒤 검사하고, 마지막 `PUT /api/config`에서 해당 디렉터리만 `skills.external_dirs`에 게시하는 편이 적용 시점을 확실하게 만든다.
수정도 기존 경로를 덮어쓰지 않고 새 버전을 게시한다.
profile 로컬 스킬이 같은 이름이면 외부 스킬보다 먼저 선택되므로 이 경로와 `POST /api/skills`를 같은 이름에 섞지 않는다.
실행 중인 요청은 이미 만든 프롬프트를 계속 쓸 수 있다.
`skill_view`는 파일을 직접 읽지만 색인 갱신을 대신하지 않는다.

#### profile 생성과 Control Plane MCP

`POST /api/profiles`가 받는 이름은 정규화 뒤 `[a-z0-9][a-z0-9_-]{0,63}`에 맞아야 하며 예약 이름은 거절한다.
생성 함수에는 profile 개수 상한이 없다. 서비스 자체의 자원 한도는 별도로 정해야 한다.
`no_skills: true`는 번들 스킬 심기를 건너뛰고, clone 옵션과 함께 쓸 수 없다.
clone은 설정과 `.env`를 복사하므로 사용자별 profile을 만들 때 쓰지 않는다.
`API_SERVER_KEY`를 `PUT /api/env`로 넣으면 공유 listener는 다음 요청부터 새 key를 읽는다.
v0.21.3 공유 gateway는 profile 추가를 감지해 adapter를 추가하며, 새 profile에는 MCP 발견도 시도한다.
근거는 [profile 생성](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/profiles.py), [생성 HTTP 경로](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/profiles.py), [공유 gateway의 profile 감지](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/run_profile_reconcile.py)다.

생성 HTTP 본문에는 `mcp_servers`도 있으나, 생성 처리기는 profile을 게시하고 gateway에 알린 다음 MCP 설정을 best effort로 쓴다.
MCP 설정 쓰기 실패가 profile 생성 실패로 바뀌지 않는다.
따라서 이 인자만으로 새 profile의 Control Plane MCP 연결을 원자적으로 보장할 수 없다.
기존 profile의 `POST /api/mcp/servers`도 설정 저장이지 gateway 연결 완료가 아니다.
공유 gateway에는 profile 대화의 `/reload-mcp`가 있으며 재시작 없이 MCP를 다시 발견하지만, 기본적으로 확인 절차를 거치고 이 기능을 직접 호출하는 전용 HTTP 경로는 찾지 못했다.
새 profile의 자동 발견 또는 이 명령을 쓸 수 없는 경우에는 공유 gateway 재시작이 확실한 적용 경로다.
근거는 [MCP 설정 API](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/mcp.py), [MCP 재발견](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/run_turn.py)이다.

공유 gateway의 housekeeping은 60초마다 served profile마다 `mcp_servers`의 이름과 살아 있는 연결을 맞춘다.
새 이름은 연결하고 빠진 이름은 끊는다. 이름만 비교하므로 같은 이름의 정의나 env 값이 바뀐 것은 다시 연결하지 않는다.
스킬 색인 캐시 키에는 profile 스킬 디렉터리의 내용이 없고 `skills.disabled`가 들어 있다.
그래서 바인딩 설치는 스킬 파일을 바꿀 때 `skills.disabled`의 색인 표식(`fos-skill-index-` 앞머리)을 새 값으로 바꿔 그 profile의 다음 실행이 색인을 새로 만들게 한다.
판정과 근거는 [ADR-20261007 / connector-live-reload](../../docs/adr/ADR-20261007-connector-live-reload.md)가 갖는다.

## Hermes 를 올릴 때

### provider 를 바꿀 때 확인할 계약

provider 를 바꿔도 Control Plane 은 profile 바인딩, 요청한 모델과 effort, 실제 실행 경로와 사용량을 같은 뜻으로 다룬다.
지원 여부와 credential 선택, 토큰 보고 방식은 provider 에 따라 달라질 수 있다.
[ADR-060](../../docs/adr/ADR-060-reasoning-effort-의-지원은-확인한-것만-보이고-모르면-미확인으로-둔다.md),
[ADR-067](../../backend/docs/adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md),
[ADR-088](adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-시험으로-확인한다.md)과 현재 구현을 기준으로 아래 범위를 확인한다.

#### 가짜 Hermes 로 확인할 수 있는 것

여기서 가짜 Hermes 는 HTTP 응답 fixture, backend 의 stub 과 mock, 가짜 Hermes 모듈과 임시 SQLite 저장소를 포함한다.
시험 이름은 `backend/src/test/java/com/bifos/assistant/` 와 `hermes/tests/` 아래의 파일을 가리킨다.
응답을 어떻게 읽고 요청을 어떻게 보내는지 확인하는 범위이며, 실제 provider 의 지원과 청구 방식을 증명하지 않는다.

| 지점 | 유지할 계약 | 시험 |
| --- | --- | --- |
| 모델 목록과 reasoning 지원 | 인증된 provider 의 모델만 고른다. 같은 모델 이름이어도 provider 별 capability 를 따로 읽는다. boolean 이 아닌 값과 빠진 칸은 `UNKNOWN` 이며 provider 이름으로 메우지 않는다 | `hermes/HermesModelCatalogTest` |
| reasoning 끄기 | 미지정과 `none` 을 구분한다. `none` 은 끄기 지원이 `SUPPORTED` 이고 reasoning 이 `UNSUPPORTED` 가 아닐 때만 고른다. 요청 effort 를 적용값으로 바꿔 기록하지 않는다 | `chat/ModelOptionsServiceTest`, `chat/ModelSelectionTest`, `hermes/HermesRunRequestTest` |
| 실행별 모델 선택 | provider 와 모델을 함께 보내거나 함께 뺀다. provider 를 바꿔도 모델과 effort 를 그대로 보내며, profile 기본값을 쓸 때는 모델 선택 칸을 뺀다. 실패했다고 Control Plane 이 다른 provider 로 다시 제출하지 않는다 | `hermes/HermesRunRequestTest`, `chat/ModelSelectionTest` |
| 단계와 profile 기본값 | 모델 단계의 provider 가 비면 요청 profile 의 카탈로그로 정한다. 단계의 모델이 그 카탈로그에 없거나 선택한 모델이 숨겨졌으면 다른 provider 로 대체하지 않고 거절한다. 대화 선택, 사용자 기본 칸, 그룹 기본 칸, profile 기본값의 우선순위를 유지한다. 에이전트 기본 모델은 없다 | `chat/ModelTierServiceTest`, `chat/ModelVisibilityTest`; 선택 규칙은 [모델 단계](../../docs/features/proactive/schedule/README.md) |
| 요청 경로와 실제 경로 | 실행 조회의 요청 모델과 실제 `runtime` 을 구분한다. Hermes 가 알려 준 실제 provider 와 모델로 실행을 기록한다. 기본값과 요청값으로 실제 경로를 추정하지 않는다 | `hermes/HermesRuntimeReadTest`, `chat/ModelSelectionTest` |
| profile 인증 경계 | provider 교체로 API 인증 key 를 바꾸지 않는다. 요청자의 바인딩에서 profile 을 정하고 key 가 없으면 다른 profile 의 key 를 빌리지 않는다. 모델 목록 cache 도 profile 별로 나눈다 | `hermes/HermesRunRequestTest`, `hermes/HermesProfileKeyStoreTest`, `chat/ChatServiceTest`, `chat/ModelOptionsServiceTest` |
| credential 쓰기 경계 | 대시보드의 환경 쓰기는 허용한 Control Plane 칸만 받는다. 플러그인 연결 해제로 모델 credential 을 지우지 않는다. `credential_scope` 는 공유 여부의 선언이며 실제 OAuth 격리를 강제하는 값이 아니다 | `test_dashboard_profile_api_env.py`; 선언의 뜻은 [credential 경계](hermes-contract.md#oauth-credential-은-여기서-빠진다) |
| 루트 usage 읽기 | 입력·출력·cache 칸의 알려진 별칭을 같은 토큰 수로 읽는다. 보고하지 않은 칸은 0 으로 채우지 않는다. total 이 없고 입력·출력이 모두 있으면 합을 구한다. cache 를 입력에 임의로 더하지 않는다 | `hermes/infra/HermesUsageParsingTest` |
| 가격과 비용 모드 | provider 와 모델의 짝으로 가격을 찾는다. 같은 모델이어도 provider 별 가격을 적용하고 가격 미확인은 금액을 비운다. 입력·출력 토큰 중 하나라도 없으면 금액을 비우고, 명시적인 0 은 누락과 구분해 환산한다. 입력에 포함된 cache 는 한 번만 센다. 구독은 실제 청구액을 비우고 API 는 환산액과 같은 값으로 기록한다 | `usage/CostEstimatorTest`, `usage/UsageCostRecordingTest` |
| native 자식 provider | session 응답의 provider 를 우선하고 없으면 plugin 을 조회한다. 부모 provider 를 빌리지 않는다. 주 호출이 같은 모델에서 provider 만 바꿔도 복수 경로로 보고 provider 를 비운다. 같은 짝의 반복 호출과 보조 호출은 교체로 세지 않는다. 읽기는 저장소를 바꾸지 않는다 | `hermes/SubagentProviderClientTest`, `usage/subagent/application/SubagentUsageReconcilerTest`, `test_dashboard_profile_api_session.py` |
| native 자식의 미확인과 합계 | session 의 입력에 cache 읽기·쓰기를 더해 run 과 같은 포함 입력으로 환산한다. 필요한 토큰을 모르면 금액을 비운다. 조회 불가 재시도는 종료 뒤 10분까지이며 이후 `PROVIDER_UNKNOWN` 으로 남긴다. usage·가격 미확인을 구분한다. 부모와 자식 사용량을 중복 없이 더하며 재조회가 원장을 다시 더하지 않는다 | `usage/subagent/application/SubagentUsageReconcilerTest`, `usage/subagent/application/SubagentUsageLedgerTest`, `usage/UsageBreakdownTest` |

#### 운영 왕복이 필요한 것

아래는 확인 대상만 적는다. 실행 절차와 계정·환경 값은 `fos-home-infra` 가 소유한다.
provider 교체 전후에 해당하는 항목을 확인하고, 지원하지 않거나 관측할 수 없는 항목은 그 이유를 남긴다.

| 지점 | 확인 대상 |
| --- | --- |
| 실제 모델 선택 | 새 provider 의 인증 상태와 모델 목록이 해당 profile 의 계정과 맞고, 실행별 선택과 profile 기본값이 실제 `runtime` 의 provider·모델로 이어지는가 |
| 같은 session 의 provider 교체 | provider 를 바꾼 다음 turn 에서 앞 대화와 도구 호출 이력이 유지되는가. Responses 계열의 암호화된 reasoning 조각을 새 경로가 처리하거나 걸러 내는가. 실제 계정에서만 보이는 이력 호환 오류가 없는가([session 연속성](hermes-contract.md#모델을-바꿔-이어도-맥락이-남는다)) |
| 실제 reasoning 적용 | Hermes 가 알린 지원값과 실제 provider 가 받는 값이 맞는가. 미지정, `none`, 지원하는 effort 의 생략·축소·변환이 Hermes 계약과 맞는가. 실행 기록의 effort 는 요청값이라는 구분이 유지되는가 |
| AI credential 선택과 갱신 | API server key 와 AI provider credential 이 다른 역할을 유지하는가. `SHARED_HOUSEHOLD` 의 공유와 `DEDICATED` 의 전용 계정이 실제 인증·갱신에서도 선언과 맞는가. profile 의 OAuth 가 없을 때 루트 저장소를 쓰는 경로와 API key 선택이 예상과 맞는가 |
| 실패와 fallback | credential 이 없거나 만료되거나 계정이 막혔을 때 다른 profile 의 계정이나 다른 provider 로 넘어가지 않는가. profile 의 `fallback_providers` 가 비어 있고, Hermes 내부 경로 변경이 있으면 실제 경로가 정확히 기록되는가 |
| 실제 usage 의미 | 입력 토큰에 cache 읽기·쓰기가 포함되는가, 출력에 reasoning 토큰이 포함되는가, 누락과 0 이 구분되는가. cache 단가와 context 구간이 실제 보고 방식에 맞는가. 에이전트의 `cost_mode` 가 새 provider 계정의 구독·종량 경로와 맞는가. 알려진 별칭을 파싱하는 시험만으로 입력 포함 관계까지 확인했다고 보지 않는다 |
| 부모와 native 자식 | 부모 run usage 에 native 자식 토큰이 포함되지 않는가. 자식 session 의 입력은 cache 읽기·쓰기를 제외한 값이고 run 의 입력은 포함한 값인가. 자식 session 의 최종 카운터와 provider 가 실제 실행과 맞는가. `sessions` 와 `session_model_usage` 가 실제 주 호출 경로를 기록하고 보조 호출을 구분하는가 |
| plugin 과 Hermes 내부 지점 | 배포한 소스의 이름·시그니처·저장소 schema 가 선언과 맞으며, 등록된 미들웨어와 profile 범위가 실제 HTTP 요청에서도 동작하는가. provider 조회가 읽기 전용이고 권한 밖 session 을 돌려주지 않는가 |

ADR-088 의 `test_hermes_contract.py` 는 상류 소스에서 이름·시그니처·schema 와 일부 응답 모양을 확인하는 별도 검사다.
가짜 Hermes 의 동작 시험과 운영 왕복 사이에서 구조 변경을 먼저 잡지만, 같은 이름의 함수가 다르게 동작하거나 상류 tag 와 배포 이미지가 다른 것은 왕복 확인으로 판단한다.
실제 usage 가 위 환산 가정과 다르면 provider 이름별 보정값을 추측해 넣지 않고, 확인한 계약과 그에 맞는 fixture·처리를 함께 고친다.

### 버전을 올릴 때 달라지는 계약

#### v0.23.5의 연동 기준

운영 버전에 맞춰 기준을 v0.23.5(commit `a428f5344f777ccafe389c79d5b09384abef1437`)로 올렸다.
세션 저장소 경로와 SQLite 스키마 선언이 `persistence_assembly.py` 와 `persistence/sqlite/_schema_ddl.py` 로 옮겨졌다. 대시보드 plugin 이 읽는 profile 별 `state.db` 의 표와 칸은 그대로다.
native 이미지 결과의 헬퍼는 `session_rules/turns.py` 로, 세션 검색 로그의 소스는 `persistence/sqlite/conversation/_store/search.py` 로 옮겨졌다. 로거 이름은 `hermes_state` 다.
공유 SSE 표본의 사건 이름과 칸, 재연결 메타데이터를 v0.23.5 소스와 대조했고 표본 내용은 그대로 쓴다. 소스와 분리 실행으로 확인했다.

#### v0.23.2의 연동 기준

2026-11-19 기준 버전을 v0.23.2(commit `ae2a81ccc00e9b7c06301523e5bb09608397149c`)로 올렸다.
실행 조회는 항상 session 대기열 계약으로 읽고, 종료 사건에서 실패 사유와 남은 steer 글을 얻는다.
계약 테스트의 버전 선택과 본문 없는 진단 source 건너뛰기, 승인 파일 판정 생략을 제거했다.
기존 사건 처리기는 오는 사건을 계속 읽는다. 오지 않는 중간 안내·native 자식 사건을 새로 만들지는 않는다.

#### v0.21.6 전환 당시 기록

2026-10-12에 이전 기준 `v2026.9.24`와 `v0.21.6`의 공식 소스를 대조했다.
tag가 가리키는 commit은 `hermes_contract.py`의 `HERMES_COMMIT`으로 고정한다.
운영 이미지 갱신과 실제 provider 왕복은 별도 작업이다.

| 대상 | v0.21.6의 변경과 적용 | 근거 |
| --- | --- | --- |
| Runs 요청·조회 | `/v1/runs`의 입력과 flat 조회, profile 소유 검사, `usage`와 실제 `runtime`을 유지한다. `message.interim`과 종료 사건 이름도 유지한다 | [api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/gateway/platforms/api_server_runs.py) |
| SSE transport | 보관한 사건에 0부터 증가하는 JSON `seq`와 같은 값의 `id:`를 붙인다. 첫 연결부터 보관분을 보내고, 오래된 부분이 빠졌으면 `replay.truncated`를 먼저 보낸다. 그 안내에는 `seq`와 `id:`가 없다 | 같은 파일의 `_RunStream`, `_handle_run_events` |
| API server | 여러 구독자에게 사건을 보내며 보관 상한은 1,000개다. 느린 구독자의 queue가 넘치거나 write가 5초를 넘기면 해당 연결을 닫는다. 종료 사건은 앞서 예약한 callback 뒤에 전달한다 | 같은 파일의 `_execute_run`, `_handle_run_events` |
| 승인 사건 | Runs 승인 callback이 공통 `_approval_request_event`를 사용한다. command 가림과 봉투, choices의 의미는 유지한다 | [api_server.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/gateway/platforms/api_server.py) |
| 대시보드 내부 지점 | ADR-088의 import·인자, 요청마다 middleware import, route와 session 칸을 유지한다. 도구·스킬 live reload와 unattended 승인 경계도 source 계약을 통과한다 | `test_hermes_contract.py`와 [plugins.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugins.py) |
| profile·plugin | 외부 plugin을 profile별 별도 host에 올리는 `plugins.isolation: host`를 추가했다. 기본은 `in_process`다. host는 dashboard auth provider 등록을 지원하지 않으므로 이 plugin은 기존 in-process 적재를 사용한다. provider 등록은 launch scope에서만 허용한다 | [plugin_isolation.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugin_isolation.py), `PluginContext.register_dashboard_auth_provider` |
| 의존성 | core 의존성에 Python 3.14 조건을 붙이고 YAML을 ruamel 기반으로 바꿨다. Pillow 12.3.0과 MCP extra의 mcp 2.0.0 pin은 유지한다. 우리 plugin은 기존 PyYAML 6.0.3을 유지한다 | [pyproject.toml](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/pyproject.toml) |
| 설정·DB | config migration 47~50은 기존 기본 compression 상한·sandbox image·Vercel runtime 값과 퇴역한 tirith 설정을 정리한다. session DB schema는 30에서 31로 오른다. 이미지 되돌리기만으로 저장 상태가 복구되지는 않는다 | [config_migrations.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/config_migrations.py), [hermes_state_common.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_state_common.py) |

Control Plane은 `id:`, `seq`와 `replay.truncated`를 무시하고 기존 사건을 읽는다.
이번 변경에 `Last-Event-ID` 재연결이나 누락 사건 복구를 더하지 않는다.
느린 구독자로 닫히면 `: stream closed` 와 종료 사건 없이 스트림이 끝난다. Control Plane 은 이를 정상 EOF 로 읽고 결과 조회로 최종 답만 받는다.
끊긴 뒤의 답 조각, 도구, 중간 안내 사건은 화면과 실행 기록에 남지 않으며, 다른 실패와 구분할 단서는 사건 관측이 완료되지 못했다는 플래그 하나뿐이다.
현재 기준 버전의 합성 fixture와 단일 사건 봉투 함수가 transport 차이를 갖고, 이전 버전 fixture는 당시 parser 회귀 기록으로 남긴다. 현재 fixture에도 범용 callback 사건을 넣어 parser를 검사하며, 그 사건이 session 대기열 실행에서 모두 온다는 뜻은 아니다.
공식 SSE handler를 분리 실행해 `events.sse` 의 `id/seq` 를 대조하고, 첫 연결의 누락 안내는 같은 handler 가 만든 것을 손으로 쓴 사건과 따로 대조한다.
`events.sse` 에는 누락 안내가 없고, 파서가 안내를 건너뛰는지는 `unknown.sse` 가 본다.
녹화한 운영 본문은 사용하지 않는다.

dashboard plugin의 `python_dependencies`는 `PyYAML==6.0.3`을 선언한다.
upstream manifest reader는 이 칸을 검증하고 loader는 누락을 경고하지만, discovery에서 설치하지 않는다.
따라서 운영 이미지 갱신 단계에서 plugin을 읽기 전에 이 의존성을 준비해야 한다.
PyYAML이 없으면 plugin 진입점이 필요한 패키지와 버전을 오류로 남기고 적재를 중단한다.
근거는 [plugins_manifest.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugins_manifest.py)와
[plugins_loader.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugins_loader.py)의 `_warn_python_dependencies`다.

dashboard plugin 은 보관 파일을 암호화하는 데 `cryptography` 의 `AESGCM` 을 쓴다([ADR-20261103 / connector-vault-key](adr/ADR-20261103-connector-vault-key.md)).
v0.21.6 의 core 의존성이 `cryptography==50.0.1` 을 고정하므로 `python_dependencies` 에 선언하지 않는다([pyproject.toml](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/pyproject.toml)).
Hermes 를 올릴 때 core 의존성에 남아 있는지 본다. 빠지면 보관 파일을 읽고 쓰지 못한다.

관리 bootstrap의 source 계약도 바뀐다. constructor에 `setup_choose_callback`을 더하고,
secret scope는 관리 env를 마지막에 합쳐 사용자 값을 덮어쓴다.
cron worker는 UTF-8 BOM을 받으며, profile의 plugin discovery와 config hook 등록 뒤에 소유권을 인수한다.
job 반환값을 보존하고 정상 반환 뒤에만 stderr 파일을 정리한다.
module 진입점의 `finish_worker_boot`와 worker env 표식도 새 계약에 포함된다.
변경한 함수 여섯 개와 module 진입점의 AST 지문을 검토한 뒤 갱신했다.
분리 실행은 snapshot 1회 읽기, 소유권 인수·atomic ack 이후 job 실행, 실패 반환과 문맥 복원을 확인한다.
이 검사가 운영 저장소의 private bootstrap 호환을 증명하지는 않는다.
이미지 갱신 전에 그쪽의 constructor·cron wrapper와 writer 파일 지문을 함께 확인해야 한다.

이미지를 갱신하기 전에 모든 profile 의 설정과 session 저장소를 백업하고, 되돌릴 때 그 백업을 쓴다. 절차와 위치는 `fos-home-infra` 가 갖는다.
배포 뒤에는 profile 관리·설정 저장, 연결 도구 호출과 승인, 실행 시작부터 SSE 답·도구·중간 안내·종료,
캐시 사용량과 실제 provider/model, 원본 사진의 native 결과, cron의 관리 writer 적재를 왕복 확인한다.
도구를 여러 번 부르는 긴 답 하나를 넣어, 사건 관측이 완료로 남는지도 확인한다.
운영 값과 실행 절차는 `fos-home-infra`가 갖는다.

#### v0.21.3에서 v0.21.5까지

2026-09-28 에 v0.21.3 과 v0.21.5 의 태그 소스와 변경 이력을 대조했다.
v0.21.3 은 `v2026.9.14`, commit `345cd2b057a452236de401d3534b8502a7465e8d` 이다.
조사 당시 최신 안정판 v0.21.5 는 `v2026.9.24`, commit `f97608f178d1ffeca59860195ab7da295f7c8e5f` 이다.
최신판 표시는 조회 날짜의 결과이며 계속 최신이라고 가정하지 않는다.
소스 호환 판정과 실제 배포 검증은 구분한다. 운영 절차는 `fos-home-infra` 에 둔다.

#### 연동에 영향을 주는 변경

| 버전·대상 | 변경과 영향 | 근거 |
| --- | --- | --- |
| v0.21.1 내부 모듈 | 큰 파일을 분리했다. 내부 함수를 import 하는 plugin 은 모듈 위치를 확인해야 한다 | [release note](https://github.com/NousResearch/hermes-agent/releases/tag/v2026.9.7) |
| v0.21.2 DB | 중복 writer, 정상 DB 손상 오판, profile DB 혼선과 불필요한 기동 write lock 을 고쳤다 | [release note](https://github.com/NousResearch/hermes-agent/releases/tag/v2026.9.11), `SessionDB`, `hermes_state_registry.acquire` |
| v0.21.3 완료 전달 | 공유 profile 문맥 누락을 고쳤다. v0.21.0 의 완료 watcher 는 요청 profile 문맥을 잃고 listener 주인 profile 의 DB 에서 부모를 찾아, 없으면 완료 결과를 버렸다. v0.21.3 은 완료 사건의 profile 문맥에서 부모 판정과 결과 주입을 하고 보조 profile 의 미전달 기록도 복구한다. API 완료는 여전히 delivery 기록이며 자동 모델 실행이 아니다 | [commit `c632437c3bb3`](https://github.com/NousResearch/hermes-agent/commit/c632437c3bb3fcd19e755882ce346b270ef3d151) |
| v0.21.3 공유 제공 | `gateway.multiplex_profile_allowlist` 를 제거했다. 살아 있는 모든 profile 을 공유 제공한다 | [commit `9848e22ed659`](https://github.com/NousResearch/hermes-agent/commit/9848e22ed659d2e90ff3126f4dfcf78d9028efeb), `config_migrations` v43 |
| v0.21.3 cron·curator | `cron.model_drift_guard` 를 없애고 생성 당시 모델로 cron 을 실행한다. curator 의 이전 기본 기간을 stale 30→14일, archive 90→30일로 바꾼다. 명시한 다른 값은 보존한다 | `config_migrations` v42·v44, [commit `be2f7e9c3616`](https://github.com/NousResearch/hermes-agent/commit/be2f7e9c3616) |
| v0.21.3 DB schema | 29→30 migration 과 자식 transcript 의 trigram 검색 제외가 있다. 첫 DB open 이 index·DDL 을 바꿀 수 있다 | [commit `2b55ded1ac5f`](https://github.com/NousResearch/hermes-agent/commit/2b55ded1ac5f3b41cdc580974e745631dac1bb53), `hermes_state_schema` 의 `_init_schema`, `_reconcile_columns` |
| v0.21.3 DB 연결 | writer registry·읽기 전용 handle 을 보완했다. cross-VM 파일 시스템에서는 WAL 을 거절하거나 DELETE 모드를 쓴다 | [release note](https://github.com/NousResearch/hermes-agent/releases/tag/v2026.9.14), `hermes_state_wal._enable_wal` |
| v0.21.4 이후 gateway | multiplex 기본값과 host singleton 이 들어왔다. v0.21.5 는 명시적 `multiplex_profiles: false` 도 true 로 고친다. `gateway.standalone` 은 임시 호환 수단이다 | [v0.21.4](https://github.com/NousResearch/hermes-agent/releases/tag/v2026.9.21), [v0.21.5 정책](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/gateway_multiplex_mode.py) |
| v0.21.5 설정 | config version 46. 일부 명시적 도구 목록에 `connections` 를 추가하고 MCP `disabled` 를 `enabled: false` 로 바꾼다. version 없는 설정에는 legacy key 단계만 적용한다 | [config_migrations.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/config_migrations.py) 의 `_migrate_to_45`, `_migrate_to_46`, `LEGACY_KEY_STEPS` |

설정 migration 은 명시적 허용 목록도 바꿀 수 있다.
`connections` 를 비활성화했거나 이미 제공받고 제외한 기록이 있으면 추가하지 않는다.
DB migration 은 누락 column 과 잘못된 PK 도 조정하므로 이미지 버전만 되돌려도
데이터가 이전 형태로 복구된다고 보장할 수 없다.

v0.21.3 과 v0.21.5 에서 `_get_platform_tools(config, platform, include_default_mcp_servers=...)`,
`save_config(..., strip_defaults=False)`, profile 목록·삭제 함수와 home override 함수를 유지한다.
token provider 등록, profile 생성의 `name`, 환경 쓰기의 `profile/key/value`, SOUL 의 `content` 도 유지한다.
`platform_toolsets.api_server`, `agent.disabled_toolsets`, `approvals.*`, `skills.external_dirs` 의
관련 코드 경로도 남아 있다.
함수 이름과 인자 유지가 plugin 의 실제 HTTP 동작 검증을 대신하지 않는다.

**셸 계열 도구의 실행 공간 계약이 그대로인지 본다.**
[ADR-086](../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 는 docker backend 의 아래 동작에 기댄다.
하나라도 바뀌면 셸 계열 도구가 다시 Hermes 컨테이너로 새거나 실행 공간이 동작하지 않는다.
[실행 공간](hermes-contract.md) 의 「측정 결과」 시험을 새 이미지에서 다시 돌린다.

- 공유 listener 가 turn 마다 profile 의 `terminal.*` 를 scope 로 묶는다(`_profile_runtime_scope`, `install_and_reset_profile_terminal_scope`)
- `_get_file_ops` 와 `execute_code` 가 terminal 과 같은 환경을 쓴다
- `docker_volumes`, `docker_extra_args`, `env_passthrough`, `credential_files` 의 이름과 뜻
- 스킬 앞머리에서 환경 값과 파일을 실행 공간에 넣는 칸의 이름(`tools/skills_tool_setup.py` 의 `_get_required_environment_variables`, `required_credential_files`). 칸이 늘면 올린 스킬 저장 검사(`SkillFrontmatter`)와 대시보드 plugin 의 플러그인 스킬 검사(`_skill_name`)에 함께 더한다
- `HERMES_WRITE_SAFE_ROOT` 를 docker backend 의 파일 쓰기에도 경로 문자열로 적용한다
- `execute_code` 가 RPC 로 부를 수 있는 도구(`SANDBOX_ALLOWED_TOOLS`)에 MCP 도구가 없다. 생기면 [ADR-20261008 / connector-output-files](adr/ADR-20261008-connector-output-files.md) 를 다시 검토한다
- gateway 가 `HERMES_EXEC_ASK` 를 켜고, 셸 위험 명령과 plugin 승인 요청이 ask 문맥에서 `approvals.unattended_mode` 를 보지 않는다. 계약 시험이 확인한다. 바뀌면 docker profile 의 `unattended_mode: approve` 가 그 둘까지 승인 없이 열므로 [ADR-20261008 / execute-code-unattended](adr/ADR-20261008-execute-code-unattended.md) 를 다시 본다

**올린 스킬과 이름이 겹치는 스킬이 새로 생기지 않았는지 본다.**
Hermes 를 올리면 번들 스킬이 늘 수 있다. 같은 이름이면 profile 로컬 스킬이 외부 디렉터리의 올린 스킬보다 먼저 선택되어,
화면에 보이는 스킬과 실제로 도는 스킬이 달라진다.
업그레이드와 배포 확인은 profile 마다 올린 스킬 이름과 Hermes 가 더 앞서 고르는 스킬 이름이 겹치지 않는지 보고, 겹치면 배포를 멈춘다.
그 검사의 절차는 `fos-home-infra` 가 갖는다. 까닭은 [ADR-034](../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) 의 「Hermes 를 올릴 때 이름 충돌을 본다」 에 있다.

**올린 Hermes 이미지의 `mcp` SDK 버전을 본다.**
대시보드 plugin 의 플러그인 도구 호출은 Hermes 가 설치한 `mcp` Python SDK 를 쓰고, 지원 범위는 `mcp>=2.0,<3` 이다([플러그인 설치](../../docs/features/connectors/connector/README.md) 의 「MCP SDK 계약」).
Hermes 는 `mcp` 를 정확한 판 하나로 고정한다. v0.19.0 은 1.26.0, v0.20.0 부터 v0.20.2 까지는 1.28.1, v0.20.3 부터 v0.21.5 까지는 2.0.0 이다. 그래서 판은 이미지를 올릴 때만 바뀐다.
1.x 는 속성 이름이 camelCase(`readOnlyHint`, `structuredContent`, `isError`)라 plugin 의 모든 플러그인 도구 호출이 `unavailable` 이 된다. 2.0.0, 2.0.1, 2.1.1, 2.2.0 에서는 plugin 의 호출 순서가 같게 동작함을 2026-10-01 에 확인했다.
올릴 때 확인할 것은 아래와 같다.

- 새 이미지의 `mcp` 판이 `2.` 으로 시작한다
- `mcp_types.ToolAnnotations` 에 `read_only_hint` 가, `mcp_types.CallToolResult` 에 `structured_content` 와 `is_error` 가 있다
- `from mcp import ClientSession, StdioServerParameters` 와 `from mcp.client.stdio import stdio_client` 가 된다
- `from mcp.client.streamable_http import streamable_http_client` 가 되고 그 함수가 `http_client` 인자를 받으며, `import httpx2` 가 된다. 하나라도 어긋나면 로컬 플러그인의 호출까지 `unavailable` 이다
- 새 Hermes 버전의 `agent/secret_scope.py`에 있는 `_GLOBAL_ENV_EXACT`, `_GLOBAL_ENV_PREFIXES`를 대시보드 `connector_remote.py`의 원격 칸 env 거절 목록과 대조한다. 전역 이름이 늘거나 접두가 바뀌면 거절 목록과 테스트도 갱신한다

대시보드의 MCP probe 는 Hermes 자신의 코드로 돌아 SDK 판과 무관하게 도구 수를 낸다. probe 가 통과해도 plugin 의 `call` 경로가 맞다는 증거가 아니다.
판이 어긋나면 plugin 이 올라올 때 판과 까닭을 로그 한 줄로 남긴다. 확인 절차와 live 검사는 `fos-home-infra` 가 갖는다.

근거는 [v0.21.3 tools_config.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/tools_config.py),
[config.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/config.py),
[profiles.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/profiles.py),
[hermes_constants.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_constants.py) 다.

#### 설정 migration 과 DB migration 의 범위

2026-09-28 의 v0.21.3 격리 검증에서 확인했다.
Docker 이미지의 `docker/stage2-hook.sh` 는 루트 `HERMES_HOME` 의 config 만 자동 migration 한다.
**이름 붙은 profile 의 `config.yaml` 은 자동 migration 되지 않아 `_config_version` 이 그대로 남는다.**
그 profile 에 옛 기본값을 명시한 curator 기간 등의 설정은 새 기본값으로 바뀌지 않는다.
이름 붙은 profile 의 session DB 는 공식 `SessionDB` 를 처음 열 때 schema 29→30 으로
지연 migration 된다. config 와 DB 의 적용 시점이 다르다.

공식 진단 API `POST /api/ops/config-migrate` 에는 profile 선택자가 없다.
이 경로만으로 이름 붙은 profile 을 골라 migration 할 수 없다.
이미지를 올렸다는 사실만으로 모든 profile 의 저장 설정이 갱신됐다고 판정하면 안 된다.

근거는 [v0.21.3 stage2-hook.sh](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/docker/stage2-hook.sh),
[status.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/hermes_cli/web_routers/status.py) 의
config migration 처리기와 `SessionDB` 의 schema 초기화다.

#### Runs 응답과 사건의 버전 차이

| 계약 | v0.21.3 | v0.21.5 |
| --- | --- | --- |
| 생성·조회 | 생성은 202 와 `run_id/status`. 조회는 `run_id/status/session_id/model/output/error/usage/last_event` 등의 flat object | 기본 필드에 실제 실행 `runtime`, 중단·미완료 정보를 더한다 |
| SSE envelope | JSON 최상위의 `event`, `run_id`, `timestamp` | 유지한다 |
| 자식 사건 | `subagent_id`, `child_session_id`, `delegation_id`, `task_index`, `parent_id`, `depth`, `model`, `status`, 토큰 등 값이 있는 필드 | 기존 필드를 유지한다. 모든 필드가 항상 오는 것은 아니다 |
| 도구 완료 | `tool`, `duration`, `error` | 비밀값을 제거하고 길이를 제한한 `preview` 를 더한다 |
| 메시지·종료 사건 | `message.delta`, `reasoning.available`, `approval.request`, `run.steered`, `run.completed`, `run.failed`, `run.cancelled` | `message.interim`, `run.interrupted` 를 더한다 |
| run 사용량 | `input_tokens`, `output_tokens`, `total_tokens` | `cache_read_tokens`, `cache_write_tokens` 를 더한다. input 은 cache 를 포함한 전체 prompt 토큰이다 |
| stop | 활동 중이면 `stopping` 과 hard interrupt 요청. 최종 상태는 별도 조회 | 같은 비동기 중단 계약을 유지한다 |

소비자는 v0.21.5 의 `interrupted` 도 종료 상태로 처리해야 한다.

`message.interim`은 종료 사건이 아니다. v2026.9.24의 `_interim_cb`는
`event`, `run_id`, `timestamp`, `text`, `already_streamed`를 보내고 실행을 이어 간다.
Codex의 live commentary도 이 경로로 보내며 `already_streamed=false`다.
`phase=analysis`는 commentary 추출 대상이 아니다.

`already_streamed=true`의 판정은 think를 뺀 안내와 delta를 공백 정규화한 뒤
`visible_content.startswith(streamed)`로 비교한다. 따라서 일부 접두사만 delta로 온 경우에도 참이다.
Control Plane은 boolean만으로 안내를 버리지 않는다. 직전 구간의 출처를 확인한 길이만
`streamedPrefixLength`로 기존 채팅 SSE에 싣고, 안내 전체를 `interim`으로 보낸다.
가리기 전에 길이를 확인하고 원문을 별도 칸에 싣지 않는다.
`already_streamed`가 누락되거나 boolean이 아니면 미확인으로 두고 본문을 재분류하지 않는다.
timestamp는 고유 사건 번호가 아니다. timestamp와 정규화된 원문을 함께 대조해 실행 안에서 `interimId`를 부여한다.
밖으로 보내는 번호에는 원문과 timestamp를 싣지 않는다. timestamp가 없으면 정규화된 원문으로 재수신을 구분한다.
도구 시작·이전 안내가 경계다. 길이 때문에 확인된 안내를 답으로 남기지 않도록 기존 답 조각과 같은 범위의 구간을 대조한다.
최종 상태의 `output`과 중지 결과의 `output`은 출처를 추정해 바꾸지 않는다.

이 전달과 저장 계약은 합성 wire fixture로 실제 HTTP 파서·채팅 SSE·브라우저를 거쳐 검사한다.
실제 운영 Hermes의 출력 순서와 재분류 범위는 배포 뒤 왕복 확인이 필요하다.
근거는 [v2026.9.24 api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py)의
`_interim_cb`와 [stream_delivery.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/stream_delivery.py)의
`_interim_content_was_streamed`, `_fire_streamed_codex_commentary`다.

run 입력 토큰에 cache read·write 를 다시 더하면 중복 합산이 된다.
우리 backend 는 `cache_read_tokens` 를 캐시 입력으로 읽고, 입력 단가는 `input_tokens` 에서 그것을 뺀 나머지에만 매긴다. v0.21.3 의 run usage 에는 캐시 칸이 없어 그 전 실행의 캐시 입력은 비어 있다.
session 상세의 비캐시 입력 토큰과 혼동하지 않는다.
근거는 [v0.21.3 api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server_runs.py) 와
[v0.21.5 api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의
`terminal_run_status`, `_execute_run`, `_mark_shutdown_interrupted_runs` 다.

### 대시보드 plugin 이 기대는 내부 지점

`dashboard-profile-api` 는 공개 확장점이 아닌 Hermes 내부 지점에 기댄다.
감싸는 미들웨어, import 하는 내부 함수, session 저장소의 칸, 감싸는 대시보드 경로가 여기 해당한다.
목록은 [`hermes/tests/hermes_contract.py`](../tests/hermes_contract.py) 가 갖고, 왜 공개 확장점으로 바꾸지 못하는지는 [ADR-088](adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-시험으로-확인한다.md) 이 갖는다.

Hermes 를 올리기 전에 새 판의 tag 로 `node scripts/checks/check-hermes-contract.ts <tag>` 를 돌린다.
새 사건이 있으면 `HermesRunEventStream.WIRE_EVENTS`와 버전별 공유 wire를 함께 갱신한다.
실패한 항목을 plugin 에서 고치고, `HERMES_VERSION` 을 새 tag 로 바꾼 PR 의 CI 가 통과한 뒤 이미지를 올린다.

#### 바인딩 설치의 파일 복원과 소유 기록 복구

바인딩 설치는 `config.yaml` 다음에 `.fos-connectors.json`을 교체한다.
각 파일은 원자적으로 교체하지만 파일 묶음은 원자적이지 않다.
일반 예외에서는 교체 직후 실패한 파일을 포함해 이번 요청이 쓴 값만 역순으로 복원하며, 복원 하나가 실패해도 나머지를 계속 처리한다.
외부에서 바꾼 값은 복원으로 덮어쓰지 않는다. 프로세스 강제 종료와 지속적인 디스크 오류까지 복원을 보장하지 않는다.
재설치는 기존 소유 기록이 있고 현재 서버 설정이 이번 요청의 새 정의와 정확히 같으며 기록과의 차이가 `tools.exclude`뿐이면 기록을 복구한다.
이 복구는 `restart_required: true`로 답한다. 설정 파일이 이미 새 정의여도 살아 있는 연결은 옛 정의일 수 있다.
기록이 없거나 다른 서버 설정이 달라진 경우는 409로 남긴다.

#### MCP 설정 맞추기와 스킬 색인 캐시 키

바인딩 설치가 재시작 없이 반영되는 것은 두 내부 동작에 기댄다([ADR-20261007 / connector-live-reload](../../docs/adr/ADR-20261007-connector-live-reload.md)).

- 공유 gateway 의 housekeeping 에 MCP 설정 맞추기 작업이 있고, 그 작업이 profile 마다 `reconcile_mcp_servers_with_config` 를 부른다
- 스킬 색인 캐시 키에 `skills.disabled` 에서 읽은 이름이 들어 있다. plugin 이 바꾼 색인 표식이 그 profile 의 색인을 새로 만들게 한다

[`hermes/tests/hermes_contract.py`](../tests/hermes_contract.py) 의 `LIVE_RELOAD` 가 이 지점을 선언하고, `HermesSourceTest.test_live_reload_points` 가 소스에서 확인한다.
실패하면 붙인 플러그인이 재시작 전까지 보이지 않는데 Control Plane 은 반영됐다고 판정할 수 있다. ADR 의 판정을 다시 본다.

### 금융 prepare와 실행 전용 전달

대시보드의 prepare 본문은 `{profile,hermes_tool,args}`다.
서비스 인증·profile 검사와 매번 지원 확인을 거쳐 manifest의 준비 도구 하나만 호출한다.
MCP 입력은 `{v:1,tool,args}`이며 tool은 접두사를 뺀 금융 도구 이름이다.
실제 목록에 같은 등록 이름이 하나이고 준비 도구의 `read_only_hint`가 참이어야 한다.
준비 결과는 `{v:1,executionArgs,summary}`이며 크기·strict 타입·표시 값은
[플러그인 정책](../../docs/features/connectors/connector-policy/README.md)의 저장 검증 계약을 따른다.
일반 verify/options는 빈 args를 유지한다.

금융 execute 본문은 기존 세 칸에 `execution`을 추가한다.
execution은 `{v:1,protocol,ticket,argsJson,argsSha256}`이고 protocol은 `approval-claim-v2`이다. 사람 화면에서 멈춘 승인을 이어 갈 때만 `resume: {tab, step}` 을 더한다(탭은 영문자와 숫자 128자까지, 단계는 `[a-z][a-z0-9_]{0,31}`). 그 밖의 칸이나 모양이면 409 다. 서명 도메인 `fos-approval-claim-v1` 은 ticket 형식이 같아 그대로 둔다.
argsJson은 저장 원문 그대로이며 해시와 SDK 인자의 키·값·타입·추가 키를 모두 대조한다.
ticket의 payload 14키와 MICROS·최대 60초 계약을 읽고 실제 인증과 현재 권한은 claim이 판정한다.
실행 자식만 `FOS_APPROVAL_TICKET`, `FOS_APPROVAL_ARGS_JSON`, `FOS_APPROVAL_CLAIM_URL`을 받고, 이어 가기면 `FOS_APPROVAL_RESUME_JSON`(`{"tab","step"}`)도 받는다([browser-cowork 설계](../../docs/features/browser/browser-cowork/design.md) 「PR4 이어 가기」).
네 env 이름 모두 설치 정의에 선언할 수 없고 실행용 값은 호출 종료 뒤 폐기한다.
주소는 호스트의 `FOS_CONNECTOR_EXECUTIONS_BASE_URL`에서만 정한다.
지원 확인은 같은 운영 주소에 기존 대시보드 서비스 인증과 fresh nonce를 실어 보낸다.
nonce와 성공 원문을 저장하거나 자식에 서비스 비밀값을 전달하지 않는다.

이 소비자는 금융 도구의 exclude를 풀지 않는다. 모델은 준비 도구만 부르고,
금융 실행 도구는 사람이 승인한 뒤 claim 으로만 실행한다.
지원 상태의 verified는 현재 응답의 검증 결과이며 금융 거래 허가를 뜻하지 않는다.

### 원고 private snapshot 전달

snapshot은 별도 `POST /api/connectors/{id}/snapshot` 서비스 경로다. <!-- ref-ignore: plugin middleware가 처리하는 서비스 경로다 -->
handler도 서비스 Bearer를 직접 검사하여 쿠키만 있는 요청은 받지 않는다.
Control Plane은 이 경로에 HTTP/1.1로 보낸다. uvicorn 0.54.0과 httptools 0.9.0에서 `Upgrade: h2c`를 붙인 POST는 본문 없이 처리돼 plugin이 빈 본문을 400으로 거절했다.
manifest의 정확한 다섯 키는 `protocol`, `compile_tool`, `start_tool`, `status_tool`, `capabilities`다.
protocol은 `content-snapshot-v1`이고 capabilities는 `compile`, `start`, `status` 세 boolean이다. compile은 true이고 start와 status는 함께 켜거나 끈다. 추가 키·누락·boolean이 아닌 값은 거절한다.
운영 선언은 `{compile:true,start:true,status:true}`다.
검증된 snapshot은 공개 tools와 분리해 catalog 응답에 싣고 같은 capabilities를 성공 envelope에 넣는다. Control Plane의 Java decoder도 이 선언을 소비한다.
요청 operation은 `compile`, `start`, `status` 가운데 하나이며 선언이 false인 operation은 자식 생성 전 409다.

private 자식에만 `--content-snapshot-operation <operation>`을 붙인다. 공개 서버 목록은 그대로이며 env나 모델 args로 mode를 바꾸지 못한다.
설치 manifest와 profile은 private flag와 세 `FOS_CONTENT_*` snapshot env를 선언하지 못한다.
기존 설치 소유 기록·profile 표식과 주인 첨부·브라우저 선택 규칙을 쓰며 dashboard 자식의 UID를 바꾸지 않는다.
MCP 실제 목록에 그 operation의 도구 하나만 있고 `readOnlyHint`가 맞아야 호출한다. compile과 status는 true, start는 false다.
Python mcp 2.0.0과 TypeScript SDK 1.32.2 stdio 왕복을 합성 입력으로 검사한다.
세 operation은 기존 call·execute의 동시 실행 한도를 공유한다. 전체 왕복은 compile과 status가 5초, start가 60초다.
start 자식에만 authorize 주소 `FOS_CONTENT_SAVE_AUTHORIZE_URL`을 넣는다. 기존 `FOS_CONNECTOR_EXECUTIONS_BASE_URL` 접두사에 고정 내부 경로를 붙인 값이며 요청·manifest·profile이 주소를 정하지 못한다.
start·status 입력은 strict stamp와 profileHash를 자식 생성 전에 대조한다. 결과는 같은 stamp와 jobId를 돌려준 정해진 칸만 넘긴다.
worker의 고정 오류 code(`invalid_input`, `not_found`, `start_unknown`, `unavailable`)는 isError 결과의 text 하나로 오며, plugin은 이 모양만 `ok:true` 결과의 `{"error": code}`로 넘긴다. 그 밖의 isError와 깨진 결과는 본문 없는 503이다.
adapter 자체는 오류 원문·인자·결과·ticket을 로그에 넣지 않으며 자식 stderr를 버린다. HTTP 오류 응답에도 본문을 넣지 않는다.
세 operation의 Python MCP SDK 진단은 아래 source 계약에 따라 본문 없이 남긴다.
입력·출력 byte cap과 기존 renderer의 첨부 검사, golden 계약, stamp 칸과 job 결과 칸은 [원고 기능](../../docs/features/chat/content-draft/README.md#private-snapshot-내부-transport)이 갖는다.

본문 없는 writer는 운영에 연결하지 않았다. 오류 때 요청 원문이 진단 파일에 남을 수 있는 위험을 감수하며 upstream 추적은 [#518](https://github.com/jon890/fos-assistant/issues/518)이 갖는다.
배포 뒤 실제 Hermes 왕복은 [원고 기능](../../docs/features/chat/content-draft/README.md#배포-뒤-원격-확인)의 확인 순서를 따른다.
최초 원고 MCP 생성과 실제 네이버 접근은 이 전달 경계의 범위 밖이다.

### private snapshot SDK 진단

`connector_diagnostics.py`의 내부 API는 `ensure_snapshot_diagnostics()`와 `snapshot_diagnostics_scope()`다.
Python mcp 정확히 2.0.0의 전체 Python source 122개를 `connector_diagnostics_source.json`과 대조한다.
최초 설치에서 파일 목록과 bytes SHA-256, import한 실행 module의 파일과 logger 객체·이름을 검사한다.
공식 [PyPI mcp 2.0.0](https://pypi.org/project/mcp/2.0.0/) wheel SHA-256은 `1cb4c75d2d2c7b8c1d756355e5d82a39f2822cc7f13e22a2051d7ca3592349d6`다.
logger는 `mcp.client.stdio`, `client`, `mcp.shared.jsonrpc_dispatcher`다.
SDK source 계약 자료는 plugin 묶음에도 포함한다.

Filter와 그 ContextVar는 프로세스 수명 동안 logger 객체에 남기고 profile reload에서도 재사용한다.
매 호출은 같은 정책과 첫 filter 부착 상태를 확인한 뒤 SDK task를 만든다.
알 수 없는 앞선 filter, 다른 정책, 지원 source 불일치나 읽기 실패는 자식 생성 전 고정 unavailable 503으로 끝난다.
profile 관리 API 전체를 닫거나 unload에서 Filter를 제거하지 않는다.
source 검사는 최초 설치 때 수행하며 설치된 source는 프로세스 실행 중 바뀌지 않는다는 계약을 전제로 한다.

scope는 stdio와 ClientSession context 전체 및 취소 뒤 정리를 감싼다.
SDK child task는 ContextVar를 상속하며 호출 task는 정리 뒤 token을 reset한다.
scope 안에서 msg, args, exc_info, exc_text, stack_info와 cached message를 제거한다.
원문을 format하거나 예외의 str/repr를 호출하지 않고 `mcp diagnostic body omitted`만 기록한다.
logger 이름, severity, record 수와 정상 RPC 결과는 유지한다.
source logger Filter이므로 direct·ancestor handler에 모두 적용되며 다른 logger와 scope 밖 로그는 그대로다.
부모 logger Filter만으로는 descendant record를 보호하지 못한다.

지원 SDK를 올리는 변경의 구현자가 새 공식 wheel 배포 SHA와 설치 source 전체의 byte 일치를 먼저 검증한다.
그 뒤 source manifest를 갱신하고 reachable logger와 custom extra 사용을 검토하며 실제 표식 시험을 다시 통과시킨다.
단순 version 갱신이나 세 emission 파일만의 hash 갱신으로 지원 source를 바꾸지 않는다.
필수 회귀는 `test_connector_diagnostics.py`와 `test_connector_diagnostics_transport.py`가 갖는다.

이 보장은 compile SDK 진단에 한정된다.
Filter 전에 본문을 저장하는 record factory, logging 자체의 실패를 출력하는 custom handler와 framework 예외는 별도 정책이 필요하다.
이미 열린 gateway task, trajectory·session 저장과 공개 A1 request_dump writer도 보호 완료로 판정하지 않는다.

### 표준 출력 로그

v0.23.2 소스로 확인했다. gateway 는 `-v` 수만큼 root 에 표준 오류 `StreamHandler` 하나를 단다(없으면 WARNING, `-v` 는 INFO, `-q` 는 handler 없음). 형식은 `%(asctime)s %(levelname)s %(name)s: %(message)s` 의 가리기 formatter 다.
profile 의 `logs/` 파일은 대기열 뒤의 파일 handler 가 쓰고 root 에 직접 붙은 StreamHandler 와 따로다.
record factory 가 모든 record 에 `hermes_home` 을 담는다. multiplex gateway 가 파일을 profile 마다 나누는 근거와 같다.
INFO 로 대화 내용을 찍는 로거가 있다. 사용자 글 앞 80자(`agent.turn_context`), 실패한 도구 결과 앞 200자(`agent.tool_executor`), 예약 작업 지시(`cron.scheduler`), 그림 설명(`tools.image_generation_tool`), 웹 검색어(`tools.web_tools`, `plugins.web` 의 제공자), 읽은 페이지 주소(`tools.web_result_cache`)가 그 예다.
fos-ctx 가 이 지점에 기대는 방식은 [fos-ctx README](../plugins/fos-ctx/README.md) 의 「표준 출력 로그」, Hermes 를 올릴 때 다시 볼 지점은 `hermes_contract.py` 의 `STDOUT_LOG_*` 가 갖는다.

### 플러그인 정책이 기대는 계약

Hermes 를 올릴 때 아래가 그대로인지 본다. 하나라도 달라지면 플러그인 도구의 판정이 비켜 갈 수 있다.
계약의 내용은 [도구 hook 과 승인](hermes-contract.md) 에 있다.

| 계약 | 달라지면 |
| --- | --- |
| MCP 도구의 등록 이름 규칙(`mcp_prefixed_tool_name`) | 대시보드 plugin 의 `_hermes_tool_name` 을 같은 규칙으로 고친다. 다르면 hook 이 도구를 대응 파일에서 찾지 못해 모두 막는다 |
| 글이 있는 `block` 이 MCP 요청을 막는다 | hook 으로 강제할 수 없다. wrapper 가 필요하다 |
| 중계 도구 `tool_call` 이 hook 에 안쪽 등록 이름을 준다 | 중계 도구를 플러그인을 설치한 profile 에서 막는다 |
| `mcp_servers.<서버>.tools.exclude` | `approval: always` 인 도구가 모델에게 보인다. 호출은 여전히 Control Plane 이 거절한다 |
| `PluginContext.call_mcp` 가 `mcp_allowlist` 없는 서버를 부르지 못한다 | plugin 의 직접 호출이 판정 없이 나간다 |
| `transform_tool_result` hook 은 처음 돌려준 글이 결과를 바꾸고, hook 이 실패하면 원래 결과가 가며, 판정이 막은 호출에는 닿지 않는다 | 바인딩 profile 의 플러그인 결과가 `<external-data>` 없이 들어가거나, 판정이 막은 안내 글까지 외부 글로 감싸져 모델이 승인을 기다리라는 안내를 따르지 않을 수 있다. 결과 hook 이 도는 자리를 다시 확인하고 `fos-ctx` 를 고친다 |
| `web_search` 와 `web_extract` 의 결과 모양(「웹 도구의 결과」) | `fos-ctx` 가 결과에서 주소를 뽑지 못해 비서가 찾은 사진을 그림에 쓰지 못한다. 오류는 나지 않는다. `hermes/tests/test_found_links_contract.py` 가 먼저 실패한다. `found_links.py` 의 뽑기를 새 모양에 맞춘다 |
| 막은 호출의 글도 `<untrusted_tool_result>` 로 감싸고 `<external-data>` 는 붙지 않는다 | 공통 실행 지침의 「`<external-data>` 밖의 `[승인 대기]` 는 판정」 설명이 틀린다. 감싸기가 빠지면 지침만 낡고, 막은 글에도 `<external-data>` 가 붙으면 모델이 승인 대기를 판정으로 알아보지 못한다. 지침과 `fos-ctx` 를 함께 고친다 |

## 토스증권 REST 전체 지원의 호출 한도

서비스별 계약은 [토스증권 플러그인](../../docs/features/connectors/tossinvest-connector/README.md)의 「토스증권 REST 전체 지원」이 갖는다.
Hermes core에는 서비스 이름이나 주문 기능을 더하지 않는다. Bun 플러그인의 기존 client와 범용 승인 plugin 경계를 사용한다.
Bun client는 [공식 OpenAPI 1.2.24](../connectors/tossinvest/tests/fixtures/openapi-1.2.24.json)의 41 operation 고정 계약과 19그룹 예산을 갖는다. READ 도구 33개는 GET 34개와 내부 인증 1개를 사용한다. 인증·조회 operation의 정본은 [api-contract.ts](../connectors/tossinvest/src/api-contract.ts)의 `CURRENT_OPERATIONS`이며, 여기에 선언한 operation이 이 큐를 사용한다. 나머지 6개 금융 producer는 구현·등록하지 않았다. 새 조회 도구의 운영 반영은 배포 뒤 확인해야 한다.

### 그룹별 예산

| 그룹 | 공식 기본 초당 한도 | 적용 |
| --- | --- | --- |
| AUTH | 5 | token 발급·재발급도 큐 사용 |
| ACCOUNT, STOCK_ALL | 1 | 서로 다른 그룹 |
| ASSET, STOCK, RANKING, SECTOR, SECTOR_RANKING, ORDER_HISTORY, CONDITIONAL_ORDER | 5 | 그룹별 독립 큐 |
| MARKET_INFO | 3 | 환율과 두 캘린더 공유 |
| MARKET_DATA | 15 | 호가·시세·체결·상하한가 공유 |
| MARKET_DATA_CHART | 20 | 종목 캔들 |
| STOCK_TRADING_TREND, MARKET_INDICATOR, MARKET_INDICATOR_PRICE, CONDITIONAL_ORDER_HISTORY | 10 | 각각 독립 그룹. 실제 operation 그룹은 기준 JSON 적용 |
| MARKET_INDICATOR_CHART | 5 | 지표 캔들 |
| ORDER | 10 | 정정·취소 포함. 피크도 10 |
| ORDER_INFO | 6, 09:00~09:10 KST는 3 | 기존 보수적 334ms보다 공식 조건을 정확히 반영 |

canonical JSON의 지표 prices 설명은 MARKET_INDICATOR이고 개요에는 MARKET_INDICATOR_PRICE도 있다.
임의로 다른 그룹으로 옮기지 않는다. 구현 직전 공식 JSON과 해당 응답 헤더를 대조해 차이를 남기며 기본은 JSON의 MARKET_INDICATOR다.
X-RateLimit-Limit, Remaining, Reset과 Retry-After를 읽어 더 낮은 허용 한도를 우선한다. Reset은 epoch가 아니라 재충전까지 예상 초다.
모든 요청과 재시도는 한도 큐를 통과한다. 같은 프로세스에서 그룹 예산은 origin/client ID별로 공유한다.
토큰 캐시와 발급 single-flight의 identity는 정규화한 API origin, trim한 client ID, 메모리 내 credential identity의 조합이다.
origin은 URL.origin으로 scheme·host·기본 port를 정규화한다. apiBase는 고정 origin만 허용하고 사용자정보·query·fragment·추가 path는 거절한다. production 입력에는 apiBase를 노출하지 않는다.
credential identity는 실제 발급에 쓴 trim한 secret이 같은 동안만 공유하는 프로세스 내부 불투명 식별자다. secret이 교체되면 새 identity이며 secret이나 그 해시를 로그·파일·오류·모델 결과에 남기지 않는다.
그룹 예산은 origin/client ID별로 공유해 secret 교체로 한도를 우회하지 않는다. 토큰은 다른 origin 또는 credential identity와 공유하지 않는다.
각 요청은 사용한 token 값을 캡처한다. 재발급 가능한 401도 실패한 token이 현재 캐시 값과 일치할 때만 무효화한다. 늦은 401은 새 token을 버리지 않고 현재 token으로 유한 재시도한다.
캐시는 공식 expires_in에서 기존 TOKEN_MARGIN_MS를 뺀 수명 안에서만 유효하다. 짧은 양의 수명은 기존 규칙을 유지하되 공식 만료를 넘기지 않는다. 0·음수·범위 초과 수명은 발급 오류이며 fallback으로 수명을 발명하지 않는다.
만료·실패 시 token과 완료된 issuing 참조를 제거한다. identity 저장소는 요청 acquire/release로 사용 수를 관리하고 진행 중 발급·요청이 없는 만료 entry를 다음 acquire/release 때 제거한다. 프로세스 종료와 시험 teardown에서 전체 참조를 정리한다.
동일 identity 단일 발급, 다른 origin/secret 분리, 교체 중 발급 결과의 identity 격리, stale 401의 새 token 보존, 만료·실패·teardown 정리와 반복 revoke의 유한 실패를 직접 단언한다.
현재 single_binding은 연결 하나의 바인딩 중복만 막는다. probe, verify/options, prepare, 승인 실행은 별도 stdio 프로세스일 수 있으므로 프로세스 메모리 큐만으로 전역 예산을 보장하지 않는다.
별도 token broker나 비밀 디스크 캐시를 추가하지 않는다. 플러그인 전용 client를 사용하고 각 프로세스는 응답 헤더와 유한 재시도로 경쟁을 처리한다.
두 프로세스가 동시에 발급하면 이전 토큰이 철회될 수 있음을 로컬 시험으로 검증한다. 반복 token-revoked는 명확한 UNAVAILABLE이며 영구 재발급 반복을 하지 않는다.
GET은 429 재시도 최대 1회, expired-token/token-revoked 재발급 최대 1회와 전체 전송 최대 3회를 적용한다. 5xx와 일반 401/403은 자동 재전송하지 않는다.
큐 대기도 전체 호출 deadline 안에 포함하며 준비 RPC 2초와 실행 권한 60초를 넘겨 쓰기를 시작하지 않는다.
금융 POST/DELETE는 1회 전송만 허용한다. token 확보와 대기 후 승인 만료·revision·baseline을 다시 확인하고 처음 전송하기 전까지 실패하면 HTTP 쓰기 0회다.
전송 뒤 timeout, 네트워크 단절과 해석 불가능한 결과는 UNKNOWN이며 credential 재발급이나 429로 쓰기를 다시 보내지 않는다.
Authorization, secret, ticket, 계좌번호 원문과 upstream 오류 본문은 로그와 모델 응답에 싣지 않는다. 오류는 허용한 code와 안전한 reason으로 전달한다.


## 카탈로그의 도구 상세 설명과 요약

`/api/connectors/catalog`의 schema 2 `tools.<이름>.description`과 `tools.<이름>.summary`는 선택 평문이다. 원문 선언에서 별도 `tool_descriptions`와 `tool_summaries`로 정규화한 뒤 응답에만 합친다. 정책 dict에는 넣지 않으며, 누락하거나 표시 계약을 어긴 값은 응답에서 생략한다. 표시 문자·길이 계약과 SDK 정본 연결은 [플러그인 연결](../../docs/features/connectors/connector/README.md)의 「도구 이름과 요약」이 갖는다.
`/api/connectors/catalog` 의 `transport` 는 MCP 서버 정의의 `type`(없으면 `stdio`, 원격은 `http`)을 그대로 낸다. Hermes 가 stdio 서버를 자식으로 띄우고 http 서버에는 직접 붙는다는 이 문서의 "MCP 프로세스의 환경 값", "원격 MCP 연결의 keepalive 와 쉬기" 에 기대어, Control Plane 이 로컬 플러그인에는 값 받기 주소를, 원격 플러그인에는 값을 설치 본문에 넣는다. 칸의 뜻은 [`dashboard-profile-api/README.md`](../plugins/dashboard-profile-api/README.md) 의 "카탈로그 응답" 이 갖는다.

원문 전체 canonical SHA와 호환 순서는 [플러그인 도구 정책](../../docs/features/connectors/connector-policy/README.md)의 「표시 메타데이터와 보호 해시」가 갖는다. 카탈로그 읽기는 MCP 프로세스나 서비스 API를 시작하지 않는다.
