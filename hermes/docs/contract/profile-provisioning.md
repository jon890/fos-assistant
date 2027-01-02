# Hermes 계약: profile 생성

profile 을 대시보드 HTTP 로 만들고 키와 listener 를 넣는 길, Control Plane 이 부르는 대시보드 plugin 경로의 동작을 갖는다.
동작은 v1.1.2 소스로 확인했다. 버전을 적지 않은 실측은 v0.21.0 에서 쟀다.

## profile 생성

### profile 을 HTTP 로 만드는 길

대시보드 웹서버에 profile 관리 API 가 있다([profiles.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/profiles.py#L1221)).

| 메서드와 경로 | 하는 일 |
| --- | --- |
| `GET /api/profiles` | profile 목록과 각각의 모델, 스킬 수, gateway 상태 |
| `POST /api/profiles` | profile 을 만든다 |
| `PATCH /api/profiles/{name}` | 이름을 바꾼다 |
| `DELETE /api/profiles/{name}` | profile 과 wrapper 와 gateway 서비스를 지운다. 신원 정리가 남으면 200 에 `settlement_pending` 과 `retry_command` 를 함께 준다 |
| `GET /api/profiles/{name}/soul` | `SOUL.md` 를 읽는다 |
| `PUT /api/profiles/{name}/soul` | `SOUL.md` 를 쓴다 |
| `PUT /api/env` | 본문의 `profile` 이 가리키는 profile 의 `.env` 에 한 줄을 쓴다 |

기본 상태에서 이 경로들은 대시보드의 사람용 로그인 쿠키만 받는다.
쿠키 없이 부르면 401 이 오고 응답의 `reason` 이 `no_cookie` 다.

#### 기계용 인증 자리가 따로 있다

[token_auth.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/dashboard_auth/token_auth.py#L31) 가 그 자리다.
`register_token_route(path)` 로 등록한 경로만 `Authorization: Bearer` 를 받고,
등록하지 않은 경로는 이 미들웨어가 그대로 통과시켜 쿠키 검사로 넘긴다.

**배포본의 core 안에서 이 함수를 부르는 곳이 없다.**
부르는 것은 번들 plugin `plugins/dashboard_auth/drain` 하나뿐이고,
등록하는 경로도 `/api/gateway/drain` 하나다.
그래서 `POST /api/profiles` 는 등록돼 있지 않다.

경로를 등록하면 그 경로의 인증은 토큰만으로 정해진다.
토큰이 맞으면 통과하고, 토큰이 없거나 틀리면 401 이고,
provider 가 검증에 쓰는 저장소에 접속하지 못하면 503 이다. 열린 채로 통과하는 분기는 없다.

#### plugin 이 token provider 를 붙일 수 있다

[`ctx.register_dashboard_auth_provider(provider)`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/plugins_context.py#L925) 가 그 입구다.
대시보드를 띄운 profile 의 plugin 만 등록할 수 있고, 다른 profile 의 plugin 이 부르면 경고만 남기고 무시한다.
provider 는 `DashboardAuthProvider` 를 상속하고 `supports_token` 을 True 로 두고
`verify_token` 을 구현한다. `supports_session` 은 False 로 둔다.
`verify_session` 과 `revoke_session` 은 `None` 을 돌려주고, 나머지 로그인과 세션 메서드는 `NotImplementedError` 로 둔다.
[drain plugin](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/plugins/dashboard_auth/drain/__init__.py#L89) 이 그 형태를 보여 준다.

provider 는 프로세스 전역 등록부에 들어가고, profile 별 plugin manager 가 내려가도 남는다.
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

[is_token_route](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/dashboard_auth/token_auth.py#L37) 는 등록한 집합에 그 경로 문자열이 있는지만 본다.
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
대시보드 미들웨어를 감싸 생성 처리 앞뒤에 코드를 두는 방법은 별개이며,
아래 "profile 을 만드는 요청 안에서 도구 설정을 검증한다" 에 그 근거를 적었다.

#### `SOUL.md` 를 읽고 쓰는 두 경로

| 경로 | 본문 | 응답 |
| --- | --- | --- |
| [GET /api/profiles/{name}/soul](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/profiles.py#L1388) | 없다 | `content` 와 `exists` |
| [PUT /api/profiles/{name}/soul](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/profiles.py#L1403) | `content` 하나. 문자열이고 필수다 | `ok` |

`GET` 은 파일이 없으면 `content` 를 빈 문자열로 두고 `exists` 를 거짓으로 돌려준다.
읽다가 실패하면 500 이고, 그때는 빈 본문이 아니라 오류가 온다.

`PUT` 은 받은 `content` 로 파일 전체를 바꾼다. 일부를 고치는 것이 아니다.
임시 파일에 쓰고 fsync 한 뒤 원본 자리에 옮기므로, 쓰다가 끊겨도 앞 내용이 반쯤 남지 않는다.

#### `POST /api/profiles` 가 실제로 만드는 것

본문은 `name` 하나가 필수이고 나머지는 선택이다. 받는 칸은 [ProfileCreate](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_models.py#L532) 가 갖는다.
이름은 정규화 뒤 `[a-z0-9][a-z0-9_-]{0,63}` 에 맞아야 하고 예약 이름은 거절한다. profile 개수 상한은 없다.
처리기는 [provision_profile](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profile_provision.py#L225) 을 부르고, 그 안에서 [create_profile](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profiles.py#L1335) 이 디렉터리를 만든다.

`clone_from` 없이 만들면 아래를 한다.

- 숨은 자리에 디렉터리를 다 만든 뒤 이름을 바꿔 게시하고 gateway 에 알린다
- `SOUL.md` 에 본문의 `soul` 이나 기본 내용을 쓴다
- 컨테이너 안에서는 그 profile 의 gateway 를 s6 서비스로 등록한다
- 번들 스킬을 심는다. `no_skills` 를 true 로 주면 필수 스킬 `hermes-agent` 하나만 심는다. clone 과 함께 쓸 수 없다
- 기본 plugin 을 설치한다. `security.allow_lazy_installs: false` 면 설치하지 않는다
- 이름이 겹치지 않으면 실행 wrapper 를 만든다
- 대시보드를 띄운 profile 의 `.env` 와 기본 모델, 음성 설정을 복사한다. `mirror_credentials` 를 false 로 주면 `.env` 에 주석만 두고 기본 모델을 쓰지 않는다. 공용 로그인은 두 경우 모두 루트의 `auth.json` 을 읽는다
- 본문의 `mcp_servers` 를 설정에 쓴다. 실패해도 만들기는 성공으로 답한다

**`.env` 복사는 기본으로 켜져 있다.**
메시징 채널의 토큰과 `API_SERVER_` 로 시작하는 값은 빠지지만, AI 제공자와 도구의 key, 그 밖의 이름은 새 profile 에 그대로 들어간다.
2026-12-24 에 v0.23.5 와 v1.0.8 소스를 가짜 값으로 돌려 두 버전이 같은 것을 확인했다.

**Control Plane 은 `no_skills` 를 true 로 보낸다.**
번들 스킬을 심고 `skills` toolset 을 열면 그 설명이 입력에 들어간다.
그 profile 이 쓰는 스킬은 ["스킬을 profile 에 붙이는 방법"](skills.md#스킬을-profile-에-붙이는-방법) 대로 따로 붙인다.

**dashboard plugin 은 `mirror_credentials: false` 를 넣는다.**
Control Plane 이 보내는 본문은 그대로이고 plugin 이 처리기에 넘기기 직전에 더한다. 기본 모델은 설정 틀이 직접 쓴다.
함께 써야 하는 key 만 운영 허용 목록에 이름으로 적는다([운영 값](../../README.md)). 기본은 비어 있다.
v0.23.6 과 v1.0.8 의 소스로 확인했다. 이미 만든 profile 에 복사된 key 는 이 변경으로 지워지지 않는다.

**CLI 의 `--no-alias` 에 해당하는 본문 필드가 없다.**
API 로 만들면 wrapper 가 함께 생긴다.
`DELETE` 로 지우면 wrapper 와 s6 서비스가 함께 사라지는 것까지 확인했다.

`clone_from` 을 주면 원본의 `config.yaml` 과 `.env` 와 `SOUL.md` 와 `skills/` 와 `plugins/` 와
`memories/MEMORY.md` 와 `memories/USER.md` 를 복사한다.
`clone_all` 을 주면 원본 전체를 복사하고 runtime 파일과 단일 사용 OAuth 파일만 뺀다.
둘 다 `clone_channels` 를 주지 않으면 메시징 채널의 설정과 토큰을 뺀다.

#### 만들기의 거절과 시간 초과

2026-12-23 에 v0.23.5 소스와 로컬 스택으로 확인했다.

| 상황 | 동작 |
| --- | --- |
| 이름이 이미 있다 | 409 가 아니라 400 이고 `detail` 에 `already exists` 가 든 문장이 온다. 이름 규칙 위반도 400 이다 |
| 부른 쪽이 응답을 기다리다 연결을 끊었다 | 만들기는 멈추지 않고 끝까지 돌아 profile 이 남는다 |
| 만드는 중에 같은 이름을 지우라고 부른다 | 대시보드 plugin 이 쓰기 요청을 한 번에 하나씩 처리해, 만들기가 끝난 뒤에 지운다. 지우기를 부른 쪽이 연결을 끊어도 지운다 |

그래서 Control Plane 은 4xx 만 만들지 않은 것으로 읽고, 시간 초과와 연결 끊김, 5xx 뒤에는 그 profile 을 지운다. 지울 조건은 `HermesProfileProvisioner` 가 갖는다.

#### 틀 없이 만든 profile 은 API 도구가 넓게 열린다

만들기는 대시보드를 띄운 profile 의 모델과 음성 설정만 `config.yaml` 에 쓴다([_seed_model_config](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profiles.py#L740)).
`platform_toolsets.api_server` 와 `agent.disabled_toolsets` 는 생성되지 않는다.
따라서 ["toolset 의 목록과 접근 범위"](settings-api.md#toolset-의-목록과-접근-범위) 의 `hermes-api-server` 기본 목록이 적용되어
`terminal`, `file`, `memory`, `delegation` 등을 포함한 도구가 열린다.
`no_skills` 는 번들 스킬 심기를 막는 값이며 도구 설정을 제한하는 값은 아니다.
새 profile 을 만들면 key 를 주기 전에 도구 설정을 적용하고 검증해야 한다.

#### profile 을 만드는 요청 안에서 도구 설정을 검증한다

profile 생성 뒤의 공식 plugin hook 은 없다.
그래서 대시보드 plugin `dashboard-profile-api` 는 `hermes_cli/dashboard_auth/token_auth.py` 의 `token_auth_middleware` 를 모듈 속성으로 감싼다.
[_token_auth_seam](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_server.py#L595) 이 요청마다 이 이름을 다시 import 하므로, 감싼 다음 요청부터 토큰으로 부른 `POST /api/profiles` 의 생성 처리 앞뒤에 코드가 붙는다.
일반 서비스 토큰 요청에는 native 전용 헤더가 없고 peer 경로에도 해당하지 않으므로 같은 인증 함수까지 온다.
이 방식을 유지하는 까닭은 [ADR-088](../adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) 이 갖는다.

| 필요한 동작 | 쓰는 Hermes 지점 |
| --- | --- |
| 생성된 profile 판별 | `hermes_cli.profiles.list_profile_names` 의 생성 전후 차이 |
| profile 문맥 선택 | `hermes_constants.set_hermes_home_override` 와 `reset_hermes_home_override`. 대시보드 `_profile_scope` 와 같은 방식 |
| 설정 저장 | `hermes_cli.config.save_config`. 기본 모델을 포함해 template 을 그대로 쓴다 |
| 실제 API 도구 계산 | `hermes_cli.tools_config._get_platform_tools(config, "api_server")`. 정의는 [tools/toolsets.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L1009) 로 옮겨졌고 이 이름으로도 부를 수 있다 |
| 실패한 생성 정리 | `hermes_cli.profiles.delete_profile(name, yes=True)` |

처리 순서는 다음과 같다.
단계별 세부와 금지 toolset 목록은 `hermes/plugins/dashboard-profile-api/profiles.py` 가 갖는다.

1. 생성 전 목록을 읽는다. 읽지 못하면 생성 처리기를 부르지 않고 500 을 돌려준다.
2. 본문에 `mirror_credentials: false` 를 넣고 기존 생성 처리기를 호출한다. 응답은 바로 내보내지 않고 모아 둔다([응답을 본 뒤에 하는 일](upgrade.md#응답을-본-뒤에-하는-일)). 400 이상이면 모은 응답을 그대로 돌려준다.
   처리기가 예외나 취소로 끝나거나 5xx로 답하면 요청 이름과 값을 로그에 남기지 않고 목록 차이만 진단한다.
   다른 프로세스가 같은 이름을 만들 수 있고 실패 응답에는 생성 주체를 확인할 근거가 없어 이때는 지우지 않는다.
3. 새 이름이 정확히 하나이고 그 profile 에 복사된 key 나 로그인 파일이 없는지 확인한다.
4. 그 profile 문맥에서 본문의 MCP 토큰을 `.env` 에 쓴 뒤 설정 template 과 `.no-bundled-skills` 표식, profile plugin 을 쓴다.
5. `_get_platform_tools` 로 계산해 금지 toolset 이 없는지 확인한 뒤 관리 표식을 쓴다.
6. 3~5 에서 하나라도 실패하면 새로 생긴 profile 을 모두 지우고 500 을 돌려준다. 처리기의 성공 응답은 나가지 않는다.
7. 공유 gateway 에 그 profile 의 plugin 을 다시 읽게 한다. 이것이 실패해도 생성은 성공이다.
8. 검증이 끝난 뒤 Control Plane 이 별도 `PUT /api/env` 요청으로 listener key 와 모델 이름을 넣는다.

이전 Control Plane 과의 전환 배포 호환을 위해 판정 전용 profile 생성 계약을 유지한다(2026-12-20 사용자 결정 이후 새 Control Plane 은 원래 에이전트 profile 에서 판단한다). 본문에 `"kind": "judge"` 가 있으면 4 에서 에이전트 틀 대신 판정 틀(`judge-config.yaml.template`)을 쓰고 profile plugin 을 복사하지 않는다. 5 는 계산한 API 도구가 비었는지와 기억, MCP, 대체 provider 가 꺼졌는지를 본다. Hermes 의 생성 본문 모델은 모르는 칸을 버리므로 `kind` 는 처리기에 전달되지 않는다. 답 중 글 판정 전용 profile 이 쓴다([mid-turn-message 설계](../../../docs/features/chat/mid-turn-message/design.md) 의 "판정 profile").
`GET /api/profiles/<이름>/judge-readiness` 는 그 조건을 지키는지만 `{"version": 1, "ready": bool}` 로 답한다.

**clone 없이 만드는 경우 설정 검증 중에는 key 가 없어 공유 listener 의 접두 요청이 거절된다.**
이 순서로 생성과 설정 검증을 같은 요청 안에서 끝낸다.
위 내부 지점이 업그레이드로 달라지면 계산이 예외를 내고 생성이 거절되므로, 넓게 열린 profile 이 남지 않는다.
그 지점의 이름과 인자는 `hermes/tests/hermes_contract.py` 가 고정 버전 소스와 대조한다.
plugin 로딩은 기동 때 이뤄져 plugin 변경에는 대시보드 재시작이 필요하다.
설정 적용만을 위해 gateway 를 다시 띄울 필요는 없다.

표식은 다음 번들 동기화를 막을 뿐 이미 심은 스킬을 지우지 않는다.
처음부터 심지 않으려면 생성 본문에 `no_skills: true` 를 준다.
`skills` toolset 을 닫으면 이미 있는 스킬 색인은 입력에 들어가지 않는다.
토큰으로 부른 생성은 본문에 `name`, `no_skills`, `description`, `kind`, `mcp_token` 만 받고 `clone_from` 을 거절한다.
그래서 아래 "`clone_from` 은 원본의 `.env` 를 복사한다" 의 문제가 이 경로로는 생기지 않는다. `mirror_credentials` 도 본문에서 받지 않는다. plugin 이 늘 `false` 로 넣어 위의 `.env` 복사는 일어나지 않는다.

다른 방식은 아래 까닭으로 쓰지 않는다.

- 생성 뒤 별도 `PUT /api/config` 로 template 을 쓴다: 두 번째 요청이 빠지면 넓은 도구가 남는다.
- 안전한 profile 을 clone 한다: 원본 `.env` 에 뒤에 추가된 값까지 복사된다([ADR-018](../../../backend/docs/adr/ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md)).
- `pre_tool_call` 의 `{"action": "block"}`: 실행 시점에 더 막을 수는 있지만 모델에 보내는 도구 정의와 입력 비용을 줄이지 않는다.
- managed scope: 프로세스 전체에 적용되므로 profile 별 template 을 대신하지 못한다.

이미 존재하는 listener 주인 profile 의 접두 없는 요청은 생성 wrapper 의 대상이 아니다.
그 범위는 `platform_toolsets.api_server` 또는 별도 실행 차단으로 정해야 한다.

#### `clone_from` 은 원본의 `.env` 를 복사한다

[strip_channel_env_file](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profile_channels.py#L368) 이 메시징 채널의 토큰과 `API_SERVER_KEY` 를 빼고, 나머지 값은 새 profile 에 그대로 남는다.
2026-12-24 에 v1.0.8 소스를 가짜 값으로 돌려 확인했다.
`clone_channels` 를 true 로 주면 `API_SERVER_KEY` 까지 복사되어 key 하나로 두 profile 이 열리고, key 가 profile 을 구분하지 못한다.

사용자를 더할 때는 `clone_from` 을 쓰지 않는다. 원본 사용자의 AI 제공자 key 와 도구 key 가 새 profile 로 넘어간다.

#### `API_SERVER_KEY` 는 `PUT /api/env` 로 넣는다

본문에 `profile` 과 `key` 와 `value` 를 준다.
[쓰기 금지 목록](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/config.py#L113)에 `API_SERVER_` 로 시작하는 이름이 없다.
그 목록이 막는 것은 `PATH` 와 `PYTHONPATH` 처럼 하위 프로세스 실행에 영향을 주는 이름과
`HERMES_HOME` 처럼 Hermes 의 위치와 보안 정책을 정하는 이름이다. 화면에 보이는 가려진 값을 그대로 보내면 400 이다.

`API_SERVER_KEY` 와 `API_SERVER_MODEL_NAME` 을 이 경로로 넣어 실제로 들어가는 것을 확인했다.

#### 공유 listener 를 쓰는 profile 에는 listener 설정을 넣지 않는다

`.env` 에는 `API_SERVER_MODEL_NAME` 과 `API_SERVER_KEY` 를 넣고,
`API_SERVER_ENABLED`, `API_SERVER_HOST`, `API_SERVER_PORT` 는 넣지 않는다.
공유 gateway 는 기본이 아닌 profile 에 `API_SERVER_KEY` 가 있어도 두 번째 API server 를 켜지 않는다([_enable_from_env](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/config_env.py#L101)).
기본 profile 의 listener 가 `/p/<profile>/` 로 이미 받기 때문이다.
접두 라우팅은 adapter 목록이 아니라 profile 디렉터리 목록으로 정한다.

설정 틀 [`config.yaml.template`](../../profile-template/config.yaml.template) 의 `platforms.api_server.enabled: false` 는 없어도 되지만 남겨 두어도 접두 라우팅에 영향이 없다.
key 만 있으면 profile 마다 API server 가 켜지던 옛 버전에서 필요했다.
profile 을 만드는 쪽이 listener 설정 세 개를 넣지 않는 것은 테스트로 고정돼 있다.

#### 넣은 직후 공유 listener 가 답한다

key 를 넣고 gateway 를 다시 띄우지 않은 채로 불렀다.

| 요청 | 응답 |
| --- | --- |
| 방금 넣은 key 로 `/p/<profile>/v1/capabilities` | 200 |
| 틀린 key 로 같은 경로 | 401 |

공유 listener 가 요청마다 [profile 디렉터리를 훑고](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_profile_prefix.py#L56) 그 profile 의 [key 를 읽기](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L1344) 때문이다.

#### 파일로만 되는 것이 남는다

Control Plane 이 읽는 key 파일은 Hermes 밖의 파일이고 Hermes 의 API 로 쓸 수 없다.
그 파일을 두는 자리는 `fos-home-infra` 가 소유한다.
`config.yaml` 전체를 우리 템플릿으로 덮는 것은 `PUT /api/config/raw` 가 열려 있지만 확인하지 않았다.

#### 대시보드 인증이 켜지는 조건

대시보드가 loopback 이 아닌 주소에 붙거나 `dashboard.public_url` 의 호스트가 loopback 이 아니면 인증이 켜진다([should_require_auth](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_server_boundary.py#L222), `public_hosts_engage_gate`).
`--insecure` 로도 끄지 못한다. 데스크톱 앱이 loopback 에 띄운 대시보드만 예외다.
켜진 상태에서 등록된 auth provider 가 하나도 없으면 대시보드가 기동을 거부한다. token provider 하나만 있어도 이 조건을 채운다.
측정용 대시보드를 loopback 에 붙이고 `dashboard.public_url` 만 넣어 인증을 켠 채로 확인했다.

### Control Plane 이 부르는 대시보드 plugin 경로

Hermes 대시보드 앞에는 우리 대시보드 plugin 이 있다. plugin 은 이 저장소의 [`hermes/plugins/dashboard-profile-api/`](../../plugins/dashboard-profile-api) 에 있고, 서비스 토큰으로 오는 요청을 정해 둔 경로로만 받는다.
2026-09-29 에 정했다. 사용자의 에이전트 만들기와 스킬([에이전트의 정한 규칙](../../../docs/features/agent/agent-skill/README.md#정한-규칙), [ADR-034](../../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md))이 이 계약에 기댄다.
경로마다의 요청과 응답과 인증은 [`hermes/plugins/dashboard-profile-api/README.md`](../../plugins/dashboard-profile-api/README.md) 의 "dashboard-profile-api 가 여는 것" 표가 갖는다. 플러그인 API는 상태 조회 `GET /api/connectors`, 바인딩을 붙이거나 떼는 `PUT /api/connectors` 를 둔다. 붙이기는 `enabled: true`와 `bind: {vault}`에 값의 자리 하나를 함께 보내고(로컬 플러그인은 `values_url`, 칸이나 단추 연결이 있거나 로그인 없는 서버라고 적은(`login: none`) 원격 플러그인은 중계 주소 `relay_url`, 그 밖의 원격 플러그인은 `values`), 떼기는 `enabled: false`와 에이전트의 `sandbox_owner` 를 보낸다. 대시보드는 주인 값이 없는 옛 떼기 요청도 받되 셸 설정은 유지한다. 대시보드를 먼저 배포한 뒤 Control Plane 을 배포한다. 상태 조회의 설치 항목은 에이전트용 스킬이 있으면 `skipped_skills: [{name, reasons}]` 도 낸다. 지금 profile 기준으로 설치되지 않은 스킬과 까닭이고, Control Plane 은 칸이 없으면 기록을 두고 빈 목록이면 비운다. 플러그인 경로를 Control Plane 이 쓰는 방법은 [플러그인 설치](../../../docs/features/connectors/connector/flow.md) 의 "대시보드 plugin 계약" 이 갖는다.
이 절은 그 경로를 지날 때 Hermes 가 어떻게 동작하는지만 적는다.

**틀이 MCP 와 서명 plugin 을 붙인다.** `POST /api/profiles` 본문의 `mcp_servers` 는 쓰지 않는다. plugin 이 처리 뒤에 설정 틀로 `config.yaml` 전체를 다시 써서, 본문으로 넣은 등록이 사라진다.

#### MCP 토큰은 틀보다 먼저 넣는다

토큰 값은 틀에 없다. Control Plane 이 profile 을 만들기 전에 토큰을 발급해 만들기 본문의 `mcp_token` 으로 보내고, plugin 이 틀보다 먼저 `.env` 에 쓴다.
위 7 의 다시 읽기는 그 자리에서 profile 의 MCP 등록에 붙는다(`reload-plugins` 가 MCP 맞추기를 함께 돈다).
그때 `${MCP_FOS_ASSISTANT_API_KEY}` 가 `.env` 에 없으면 연결이 "is not set in this profile's .env or secret source" 로 실패하고, Hermes 는 그 서버에 다시 붙기를 미룬다(서버마다 30초에서 600초까지 늘어나는 대기, 주기적인 맞추기가 다시 붙인다).
2026-12-14 로컬 실측에서 만든 뒤 `PUT /api/env` 로 토큰을 넣었을 때 다시 붙기까지 약 90초가 걸렸고, 그 사이 돈 첫 대화가 Control Plane 도구 없이 끝났다.
뒤에 넣은 토큰으로 다시 읽기를 한 번 더 불러도 대기 중인 서버는 건너뛰므로 순서로 막는다.
발급은 Control Plane 이 따로 커밋해 붙는 순간 토큰이 유효하다.

#### 다시 읽기는 gateway 가 그 profile 을 받은 뒤에야 듣는다

공유 gateway 는 새 profile 디렉터리를 보면 곧바로 plugin 을 한 번 찾고, 그 profile 을 받은 목록에 넣는 것은 조금 뒤다.
그 사이에 온 `reload-plugins` 는 `{"reloaded": false, "error": "home is not served by this gateway"}` 로 거절된다([reload_plugins_verb](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_plugin_rewire.py#L124)).
먼저 찾은 목록은 틀이 `fos-ctx` 를 복사하기 전의 것이라, 거절된 채로 두면 첫 대화의 Control Plane 도구 호출이 `_fos_ctx` 서명 없이 나가 모두 거절된다.
2026-12-16 로컬 실측에서 새 profile 6번 중 1번 이렇게 됐다. 그래서 대시보드 plugin 은 이 답을 받으면 잠깐 쉬고 다시 묻는다.

**`skills.external_dirs` 에 없는 디렉터리를 넣으면 Hermes 는 오류 없이 건너뛴다.** 올린 스킬이 조용히 모두 사라지므로 plugin 이 게시 전에 디렉터리가 있는지 본다.
