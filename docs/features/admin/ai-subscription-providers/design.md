# ChatGPT 와 Grok 구독 연결 기술 설계

스펙은 [`spec.md`](spec.md), 흐름은 [`flow.md`](flow.md) 다. 우리 코드의 대조 기준은 2026-12-28 의 main(`baf14cd1cc`)이다.

Hermes 의 동작은 고정해 쓰는 v1.0.8 의 소스를 읽어 확인했다. Grok 이 기대는 동작은 실제 gateway 와 가짜 회사 서버로도 쟀다([잰 결과](#구현-전에-잴-것)). **실제 구독으로 잰 것은 아직 없다.** 이 문서의 `auth.py:508` 같은 표기는 그 버전의 [Hermes 소스](https://github.com/NousResearch/hermes-agent/tree/v1.0.8)에서 파일과 줄이다.

## 핵심 결정

1. **갱신 토큰은 Control Plane 만 갖고, 갱신도 Control Plane 만 시작한다.** profile 에는 곧 만료되는 접근 토큰만 쓴다.
2. **Hermes provider 이름을 공용 계정과 다르게 쓴다.** 우리가 작은 provider 플러그인을 만들어 이름을 나눈다. Hermes core 는 고치지 않는다.
3. **로그인을 기다리는 상태는 Control Plane 이 DB 에 암호화해 둔다.** 회사와 통신하는 코드는 Hermes 대시보드 plugin 에 두고, 그 plugin 은 상태를 갖지 않는다.

나머지는 [Claude 구독 설계](../claude-subscription/design.md)의 장치를 그대로 쓴다. 범주 고르기, 토큰 반영과 10분 맞추기, 에이전트별 잠금, 실패 종류의 동작이 여기 든다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 선언의 `appearance` 와 `credential.login` 을 보고 화면이 카드를 그린다. [선언](#선언) |
| REQ2, REQ3, REQ4, REQ5, REQ6 | [로그인의 흐름](#로그인의-흐름) |
| REQ7 | [연결 직후 확인](#연결-직후-확인) |
| REQ8 | [토큰의 갱신](#토큰의-갱신), [실행 중 만료](#실행-중-만료) |
| REQ9, REQ10 | [공용 계정과의 구분](#공용-계정과의-구분) |
| REQ11 | [저장](#저장) |
| REQ12 | [모델 목록과 관리자 설정](#모델-목록과-관리자-설정) |

## 책임과 경계

| 모듈 | 맡는 것 | 맡지 않는 것 |
| --- | --- | --- |
| 선언 `provider.json` | 회사 이름, 표식, 연결 방법, 실패 글과 안내 | 토큰 |
| provider 플러그인(새로 만듦) | 그 구독으로 모델을 부르는 방법. 접근 토큰을 profile 에서 읽는다 | 갱신, 로그인 |
| 대시보드 plugin | 코드 받기, 승인됐는지 한 번 묻기, 갱신 한 번, 확인 요청 한 번. 회사마다 다른 주소와 답을 같은 모양으로 바꾼다 | 상태 저장, 되풀이해 묻기 |
| Control Plane 의 `subscription` | 토큰 원본, 기다리는 로그인, 갱신할 때 정하기, 알림 | 회사의 주소와 답 모양 |
| 화면 | 카드, 코드 보이기, 상태 다시 읽기 | 토큰 다루기. 단추로 연결하는 회사의 토큰은 브라우저에 가지 않는다 |

### 선언

`hermes/model-providers/<선언 id>/provider.json` 에 칸을 더한다. 선언 id 는 `chatgpt-subscription` 과 `grok-subscription` 이다.

| 칸 | 뜻 |
| --- | --- |
| `credential.login` | 로그인 종류. `codex-device` 와 `xai-device` 다. 있으면 단추로 연결하고, 없으면 토큰을 붙여 넣는다 |
| `credential.guide` | 기존 칸. 코드 로그인을 먼저 켜야 한다는 안내, 회사 설정에서 승인을 지우는 방법, 본인 계정만 연결하라는 안내를 넣는다 |
| `appearance` | 우리가 만든 표식의 색과 글자. 회사 로고를 넣지 않는다 |
| `appearance.color`, `appearance.letters` | 색은 화면이 가진 색 이름(`slate` 등), 글자는 영문 한두 자다. 색 값은 받지 않는다 |
| `modelSource` | 새 값 `hermes-codex` 와 `hermes-xai`. [모델 목록과 관리자 설정](#모델-목록과-관리자-설정) |
| `listed` | `false` 이면 `GET /api/model-providers` 가 그 선언을 내지 않는다. 연결 화면이 나오기 전에 관리자가 켜지 못하게 한다. 네 로그인 경로와 토큰 쓰기, 지우기는 그대로 돈다. PR4 가 Grok 선언에서 이 칸을 지운다 |

`hermesProvider` 에는 `openai-codex` 와 `xai-oauth` 를 쓰지 않는다. `credential.env` 도 `XAI_API_KEY` 처럼 Hermes 가 이미 읽는 이름을 쓰지 않는다. `tokenReaders` 는 빈 목록이다.

플러그인 원본은 선언 폴더 안의 `plugin/` 에 둔다. `model_providers.py` 의 `_plugin_source` 는 이 폴더를 먼저 보고, 없으면 지금처럼 운영이 둔 원본을 본다. 설치할 수 있는지 답하는 자리와 토큰을 쓰는 자리가 이 함수를 함께 쓴다. 배포 묶음은 `model-providers` 폴더를 통째로 담으므로 묶는 방법은 바뀌지 않는다.

## 토큰의 갱신

### 원본을 한 곳에 두는 까닭

두 회사의 갱신 토큰은 갱신할 때마다 바뀐다. OpenAI 는 이미 쓴 갱신 토큰이 다시 오면 그 로그인 전체를 취소한다(`auth_codex.py:215-219`, `:503-514`). xAI 도 매번 새 토큰을 준다(`auth_xai.py:109`).

한 사용자에게 비공개 에이전트가 여럿이면 profile 도 여럿이다. Hermes 의 갱신 잠금은 저장 파일마다 따로라서(`auth.py:698-710`) 갱신 토큰을 profile 마다 복사하면 서로를 끊는다. [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 도 로그인 파일을 복사하지 않기로 정했다.

| 대안 | 버린 까닭 |
| --- | --- |
| 갱신 토큰을 profile 마다 복사 | 한 profile 이 갱신하면 나머지가 끊긴다 |
| 사용자마다 로그인 파일 하나를 두고 profile 에서 링크 | 잠금은 하나가 되지만(`auth_store_paths.py:34`) 갱신 토큰이 평문 파일로 남는다. 공용 로그인과 같은 provider 이름을 써야 해 구분도 어렵다 |
| **Control Plane 이 갖고 접근 토큰만 profile 에 쓰기** | 골랐다. 갱신하는 곳이 하나이고 갱신 토큰은 암호화된 채로만 남는다 |

### 갱신하는 때

| 때 | 동작 |
| --- | --- |
| 개인 구독 실행을 시작하기 전 | 접근 토큰의 남은 시간이 5분보다 짧으면 갱신하고 그 profile 에 쓴 뒤 시작한다 |
| 그 구독으로 도는 실행이 있는 동안 | 1분마다 남은 시간을 보고 5분보다 짧으면 갱신한다. 도는 에이전트의 profile 에 먼저 쓴다 |
| 하루 동안 갱신하지 않았다 | 하루 한 번 갱신한다. 갱신 토큰의 유휴 만료 기간은 두 회사 모두 확인하지 못했다 |

만료 시각은 회사의 답에 있는 `expires_in` 이나 접근 토큰의 `exp` 로 안다. xAI 의 접근 토큰은 약 15분짜리가 많다(`auth_xai.py:187-198`). ChatGPT 의 수명은 확인하지 못했다.

Grok 의 갱신 요청은 대시보드 plugin 이 직접 보낸다. Hermes 의 `refresh_xai_oauth_pure`(`auth_xai.py:417`)는 전체 마감 시간과 답 크기의 상한이 없어 쓰지 않고, 회사의 답을 가르는 기준만 같게 한다. ChatGPT 도 `refresh_codex_oauth_pure`(`auth_codex.py:517`)를 그대로 쓰지 않고 같은 마감과 상한을 둔다. 갱신 한 번의 마감은 Control Plane 이 Hermes 의 답을 기다리는 한도(기본 30초)보다 짧은 20초다. 이 한도를 줄이면 마감도 함께 줄인다.

### 갱신의 차례와 경합

1. `(사용자, 선언)` 마다 하나인 메모리 잠금을 쥔다. 같은 토큰의 갱신은 동시에 하나만 돈다.
2. 항목을 다시 읽는다. 다른 요청이 이미 갱신했으면 그 값을 쓴다.
3. 대시보드 plugin 에 갱신을 한 번 부탁한다. 이때 DB 의 행 잠금은 쥐지 않는다.
4. 사용자 줄을 잠그고 항목을 다시 읽는다. `revision` 이 그대로이고 상태가 `REMOVING` 이 아닐 때만 새 토큰을 저장한다. 연결을 끊었거나 다시 연결했으면 받은 토큰을 버린다.
5. 에이전트마다 지금의 `PUT` 으로 접근 토큰을 쓴다. 갱신만 했으면 모델 목록을 다시 읽지 않는다.

연결 끊기는 `revision` 을 바꾸지 않고 상태만 `REMOVING` 으로 바꾼다. 그래서 번호와 상태를 함께 본다. 갱신이 거절돼 `REJECTED` 로 바꿀 때도 같은 조건을 본다. 조건이 맞지 않으면 상태를 바꾸지 않고 알림도 보내지 않는다.

잠금 순서는 구독 잠금, 에이전트 잠금, 행 잠금이다. 에이전트 잠금을 쥔 채 구독 잠금을 기다리지 않는다. 그래서 실행 시작은 갱신을 마친 뒤에 에이전트 잠금을 쥔다.

3번과 4번 사이에 서버가 꺼지거나, 회사가 토큰을 바꾼 뒤 답이 끊기면 새 토큰을 잃는다. 다음 갱신이 거절되고 사용자는 "다시 연결" 을 보게 된다. 두 시스템에 함께 저장할 방법이 없어 이 경우는 받아들인다.

| 갱신의 답 | 처리 |
| --- | --- |
| 새 토큰 | 저장하고 profile 에 쓴다 |
| 다시 로그인해야 함(`refresh_token_reused`, `invalid_grant`, xAI 의 400 과 401) | 항목을 `REJECTED` 로 바꾸고 알림을 한 번 보낸다 |
| xAI 의 403 | 항목을 `REJECTED` 로 바꾸고 알림을 한 번 보낸다. 카드는 "이 계정의 구독으로는 쓸 수 없어요" 를 보인다 |
| 429, 5xx, 연결 실패 | 항목을 그대로 두고 1분 뒤에 다시 한다 |

### 실행 중 만료

Hermes 는 모델 요청이 401 을 받으면 provider 플러그인의 `refresh_runtime_credentials` 를 부르고, 새 토큰을 받으면 클라이언트를 다시 만든다(`credential_auth_recovery.py:91-97`, `client_lifecycle.py:932-950`). 우리 플러그인은 여기서 회사에 갱신을 요청하지 않고 profile 의 `.env` 를 다시 읽는다. 1분마다 도는 갱신이 만료 5분 전에 새 토큰을 써 두므로 읽기만 하면 된다.

Grok 은 만료를 403 이나 200 스트림 안의 오류 `unauthenticated:bad-credentials` 로 알리기도 한다. 이 글은 `is_stale_credential_error` 가 만료로 판단하게 한다(`turn_api_error.py:368-382`).

이 훅은 거절된 토큰을 받지 않아 다시 읽은 토큰이 앞과 같은지 모른다. 그래서 늘 지금 토큰을 돌려준다. Hermes 가 다시 보내기를 한 번으로 제한하므로, 토큰이 그대로면 요청이 하나 더 나간 뒤 인증 실패로 끝난다. Control Plane 은 이 실패를 받으면 바로 거절로 적지 않고 갱신을 한 번 해 본다. 성공하면 "다시 보내 주세요" 를 보이고, 다시 로그인해야 한다는 답이면 `REJECTED` 로 바꾼다.

## 저장

새 테이블과 새 칸을 만들지 않는다. `app_user.provider_credentials` 의 JSON 항목에 아래를 더한다.

| 항목 칸 | 뜻 |
| --- | --- |
| `sealed` | 기존 칸. 단추로 연결한 항목은 접근 토큰과 갱신 토큰을 묶은 JSON 을 주인의 데이터 key 로 암호화한다. AAD 는 지금 규칙 그대로다 |
| `prefix` | 기존 칸. 단추로 연결한 항목은 비운다. 화면에 토큰 앞부분을 보일 까닭이 없다 |
| `accessExpiresAt`, `refreshedAt` | 접근 토큰의 만료 시각과 마지막 갱신 시각 |
| `rejection` | 거절된 까닭. `RELOGIN` 과 `UNSUPPORTED` |

`savedAt` 은 연결한 날이고 갱신으로 바뀌지 않는다. `revision` 은 갱신할 때마다 새로 정한다. 실행 실패를 거절로 볼 때 옛 토큰의 실패를 제외하는 지금 규칙이 그대로 맞는다.

만료 30일 전 알림은 선언에 `lifetimeDays` 가 있을 때만 보낸다. 단추로 연결하는 선언에는 이 값이 없다. 지금 `HttpHermesModelProviderClient` 는 `lifetimeDays` 나 `noticeBeforeDays` 가 없으면 토큰 칸 전체를 읽지 않아 카드가 나오지 않는다. PR2 가 두 값을 선택 값으로 바꾼다.

토큰이 밖으로 나가지 않게 하는 경계는 다음과 같다.

- **데이터베이스**: 암호문만 있다. 사용자를 지우면 같은 줄과 함께 지워진다.
- **profile**: 주인의 비공개 에이전트에만 접근 토큰이 있다. 공개로 바꾸거나 주인이 바뀌면 지금 규칙대로 먼저 지운다.
- **갱신 토큰**: Control Plane 과 대시보드 plugin 사이의 요청 본문에만 원문이 있다. plugin 은 파일과 로그에 쓰지 않는다. 회사가 준 오류 글도 그대로 답하지 않고 정한 코드로 바꾼다.
- **도구 실행**: 선언한 env 는 플러그인의 `secret_env_vars` 로 하위 프로세스의 환경에서 뺀다(`base.py:385`, `local_env_policy.py:712-737`).
- **웹 응답과 실행 기록**: 토큰과 회사의 내부 로그인 번호를 넣지 않는다. 요청과 응답 record 의 `toString` 은 값을 가린다.

같은 운영 서버 계정으로 도는 프로세스가 profile 환경 파일을 읽을 수 있다는 위험은 [Claude 구독 설계](../claude-subscription/design.md#토큰-자리의-갈림)와 같다. 여기서는 파일에 접근 토큰만 있어, 읽히더라도 만료 뒤에는 쓸 수 없다.

## 공용 계정과의 구분

### 이름을 나누는 까닭

Hermes 의 `openai-codex` 와 `xai-oauth` 는 profile 에 로그인이 없으면 루트의 공용 로그인을 읽는다(`auth.py:803-820`, `:928-946`). 개인 구독이 같은 이름을 쓰면 개인 토큰이 빠졌을 때 말없이 공용 계정으로 답한다.

우리 플러그인은 다른 이름과 `auth_type="api_key"` 를 쓴다. `resolve_api_key_secret` 훅이 `.env` 의 토큰을 돌려주면 Hermes 는 다른 곳을 찾지 않는다(`auth.py:378-381`). 토큰이 없을 때도 훅이 빈 값을 돌려줘 공용 로그인으로 넘어가는 길을 막는다.

훅은 지금 profile 의 `.env` 파일만 읽는다. Hermes 의 `get_env_value_prefer_dotenv` 는 파일에 없으면 프로세스 환경을 본다. 이것을 썼을 때 토큰이 없는 profile 의 보조 호출이 앞서 돈 다른 profile 의 개인 토큰으로 나가는 것을 쟀다.

### 플러그인이 채울 훅

| 훅 | 하는 일 |
| --- | --- |
| `resolve_api_key_secret` | 지금 profile 파일에서 우리 env 이름만 읽는다 |
| `seed_pool_credentials` | 빈 목록을 돌려준다. 토큰이 Hermes 의 로그인 파일에 옮겨져 갱신 뒤에도 남는 것을 막는다 |
| `ambient_credentials` | 참. env 만 보고 이 provider 를 스스로 고르지 않게 한다 |
| `api_mode_for_model` | 늘 `codex_responses` 를 돌려준다. 주 실행과 보조 호출이 같은 방식으로 돈다(`runtime_provider.py:269-301`, `auxiliary_client.py:5049-5055`) |
| `refresh_runtime_credentials`, `is_stale_credential_error` | [실행 중 만료](#실행-중-만료) |
| `classify_api_error` | 어떤 실패에서도 다른 로그인으로 바꾸기와 다른 provider 로 넘기기를 끈다. 401, 402, 403, 429 와 아는 글은 직접 나누고, 나머지는 장애와 연결 실패까지 Hermes 의 판단을 받아 넘기기만 끈다. 글이 짧은 400 만 예외다([보조 호출](#보조-호출)) |
| `live_context_length` | ChatGPT 만 채운다. 모델의 맥락 길이를 Hermes 는 `openai-codex` 라는 이름일 때만 스스로 찾는다(`model_metadata.py:2072-2092`). Grok 은 목록의 모든 모델에서 `xai-oauth` 와 같은 값이 나와 필요 없다 |

ChatGPT 계정 머리글과 Grok 구독용 머리글은 이름이 아니라 주소로 정해져(`client_lifecycle.py:56`, `auth_xai.py:303-341`) 이름을 바꿔도 붙는다. Codex 의 전용 압축은 이름으로 정해져 꺼지고 보통 압축으로 돈다(`agent_init.py:1829-1832`).

### 보조 호출

제목과 요약 같은 보조 호출에는 이름만 나눠서는 막히지 않는 길이 있다. 보조 호출이 401 을 받으면 Hermes 는 **주소만 보고** 공용 provider 를 골라 그 로그인을 갱신하고 다시 보낸다(`auxiliary_client.py:3640-3653`, `:7503-7534`). 402 와 429 일 때도 주소로 공용 로그인을 고른다(`:3401-3428`, `:7485-7500`).

`classify_api_error` 훅은 보조 호출에서도 실제 provider 이름으로 불린다(`auxiliary_client.py:4437-4448`, `:7287-7295`). 이 훅이 `should_rotate_credential` 과 `should_fallback` 을 거짓으로 돌려주면 위 길이 모두 멈춘다(`auxiliary_error_policy.py:65-66`, `:83-90`). 이 구분에서 가장 약한 자리라 실측 검사(`hermes/tests/live/grok_subscription/run.py`)로 고정한다. 훅을 빼고 돌리면 401 과 만료된 403 에서 공용 토큰으로 간 요청이 나온다.

실패는 200 스트림 안의 오류로도 온다. 이때는 상태 코드가 없고 Hermes 가 글을 보고 인증 실패로 나눠 공용 로그인으로 넘어간다. 아는 글만 막았을 때 `unauthorized` 에서 공용 요청이 나가는 것을 쟀다. 그래서 글을 늘리지 않고 Hermes 가 스스로 나눈 모든 결과에서 넘기기를 끈다. 500, 연결 끊김, 시간 초과도 같다. 훅이 답하지 않으면 profile 의 `fallback_providers` 에 적힌 공용 provider 로 나가는 것을 쟀다.

글이 짧은 400 하나만 훅이 답하지 않는다. Hermes 는 이 답을 긴 대화에서만 길이 초과로 보고 대화를 줄여 다시 보내는데, 훅은 대화의 길이를 받지 못한다. 길이에 따라 Hermes 의 답이 갈리면 Hermes 가 정하게 한다. 이 답에서는 profile 틀이 비워 둔 `fallback_providers` 가 넘기기를 막는다.

긴 대화의 연결 끊김은 줄이지 않고 같은 크기로 다시 보낸 뒤 실패로 끝낸다. Hermes 는 이때도 길이 초과로 볼 수 있지만, 공용 provider 로 넘기지 않는 것이 먼저라 훅이 답한다.
`grok-4.5` 와 `grok-4.6` 은 Hermes 도 이때 줄이지 않아 차이가 없다.

### 반대 방향과 하위 에이전트

- **공용 실행이 개인 토큰을 쓰는 길**: Hermes 는 플러그인이 선언한 `hostnames` 로도 provider 를 고른다(`provider_route_hooks.py:39-48`). 우리 플러그인은 `hostnames` 를 선언하지 않는다. 선언하면 주소가 같은 공용 실행이 우리 훅을 부를 수 있다.
- **하위 에이전트**: 부모의 provider 와 토큰을 이어받는다(`agent/subagents/config.py:242`, `:289-313`). 부모가 개인 구독이면 자식도 개인 구독이다.
- **그림 만들기**: 어떤 범주로 답하든 공용 계정으로 돈다. 지금 Claude 구독으로 답할 때와 같고 스펙의 범위 밖이다. REQ9 의 "모델 요청 0건" 은 글을 만드는 호출을 센다.

## 로그인의 흐름

### 두 회사의 절차

| 항목 | ChatGPT | Grok |
| --- | --- | --- |
| 코드 받기 | `auth.openai.com` 의 Codex 기기 로그인(`auth_codex.py:1289-1420`) | `auth.x.ai` 의 표준 기기 로그인(`auth_xai.py:624-704`) |
| 여는 화면 | 코드를 직접 넣는다 | 코드가 채워진 주소를 함께 준다 |
| 거절 | 알 수 없다. 회사가 "아직" 과 거절을 같은 403, 404 로 답한다 | `access_denied` 로 알 수 있다 |
| 만료 | 15분 | 회사가 주는 `expires_in`. 15분보다 길면 15분에 끝낸다 |
| 미리 할 일 | ChatGPT 보안 설정에서 기기 코드 로그인을 켜야 한다([OpenAI 안내](https://learn.chatgpt.com/docs/auth)) | 확인된 것이 없다 |

그래서 ChatGPT 화면에서 거절하면 카드는 만료될 때까지 "승인을 기다리는 중" 으로 남는다. 사용자는 "취소" 로 먼저 끝낼 수 있다.

### 상태를 두는 곳

기다리는 로그인은 `provider_credentials` JSON 의 `logins` 목록에 선언마다 하나만 둔다.

| 칸 | 뜻 |
| --- | --- |
| `loginId` | 우리가 정한 번호. 취소와 뒤늦은 답을 구분한다 |
| `provider`, `state` | 선언 id 와 `WAITING`, `DENIED`, `EXPIRED`, `UNSUPPORTED`, `FAILED` |
| `keyId`, `sealed` | 회사가 준 내부 로그인 값의 암호문. AAD 에 `loginId` 를 넣는다 |
| `userCode`, `verificationUrl`, `expiresAt`, `intervalSeconds` | 화면에 보일 코드와 주소, 끝나는 시각, 묻는 간격 |

화면이 아니라 Control Plane 의 배경 작업이 회사에 묻는다. 간격은 회사가 준 값을 지키고, `slow_down` 을 받으면 5초 늘린다.

| 일 | 동작 |
| --- | --- |
| 두 탭에서 누른다 | 사용자 줄을 잠그고 `WAITING` 이 있으면 그 코드를 돌려준다. 회사에 코드를 받는 요청은 구독 잠금 안에서 하나만 보낸다 |
| 취소한다 | `logins` 의 줄을 지운다. 그 뒤에 온 승인은 `loginId` 가 없어 저장하지 않는다 |
| 만료됐다 | `EXPIRED` 로 바꾸고 암호문을 비운다 |
| Control Plane 이 다시 떴다 | `WAITING` 인 줄을 읽어 다시 묻는다 |
| Hermes 가 다시 떴다 | 대시보드 plugin 에 상태가 없어 다음에 물을 때 이어진다 |
| 이미 연결한 구독을 다시 연결한다 | 앞 항목을 그대로 두고, 성공하면 한 트랜잭션에서 바꾼다. 실패하면 앞 항목이 남는다 |
| 끊는 중(`REMOVING`)에 연결한다 | `CONFLICT` 로 거절하고 잠시 뒤 다시 하라고 안내한다 |
| 관리자가 그 회사를 껐다 | 기다리는 줄을 지운다 |

승인된 답을 받은 직후 서버가 꺼지면 그 승인은 잃는다. 코드는 한 번만 쓸 수 있어 만료나 실패로 끝나고, 사용자가 다시 연결한다.

### 연결 직후 확인

토큰을 받으면 저장하기 전에 짧은 모델 요청을 한 번 보낸다. 모델은 관리자가 정한 단계 가운데 가장 낮은 단계의 것이다. 로그인은 되는데 구독이 거절되는 계정이 있기 때문이다. Hermes 문서도 표준 SuperGrok 이 403 으로 거절될 수 있다고 적는다([Hermes 안내](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/website/docs/guides/xai-grok-oauth.md), [이슈 26847](https://github.com/NousResearch/hermes-agent/issues/26847)).

| 답 | 처리 |
| --- | --- |
| 성공 | 저장하고 "연결됨" |
| 구독 거절(402, 403) | 토큰을 버리고 `UNSUPPORTED`. 카드는 "이 계정의 구독으로는 쓸 수 없어요" |
| 한도 소진(429) | 저장하고 "연결됨". 한도가 돌아오면 쓸 수 있다 |
| 토큰 거절(401, 만료를 알리는 403) | 몇 초 뒤 같은 토큰으로 한 번 더 확인한다. 아래 둘째 확인의 표를 따른다 |
| 모델 이름 거절, 회사 장애, 연결 실패 | 저장하고 "연결됨". 토큰이 틀렸다는 뜻이 아니다. 실제 실행의 실패 글이 까닭을 보인다 |

첫 답이 토큰 거절이었을 때만 둘째 확인을 하고, 토큰이 맞다는 근거가 있는 답에서만 저장한다.

| 둘째 답 | 처리 |
| --- | --- |
| 성공, 한도 소진, 모델 이름 거절 | 저장하고 "연결됨" |
| 구독 거절 | 토큰을 버리고 `UNSUPPORTED` |
| 토큰 거절, 회사 장애, 연결 실패 | 토큰을 버리고 `FAILED`. 카드는 "연결하지 못했어요" 와 "다시 연결" 을 보인다 |

토큰이 거절됐는데 저장하면 사용자가 연결됐다고 잘못 안다. 방금 받은 토큰이 잠깐 거절된다는 근거도 없다. `FAILED` 는 다시 연결하면 될 수 있고 `UNSUPPORTED` 는 그 계정으로는 되지 않으므로 까닭을 나눠 보인다. 다시 연결하던 중이면 어느 거절에서도 앞 연결을 그대로 둔다.

Grok 은 한도 소진과 구독 없음을 같은 403 글로 알린다([실패 글](#실패-글)). 그래서 한도를 다 쓴 Grok 계정도 연결할 때는 거절로 보인다. 안내에 "한도를 다 쓴 상태라면 한도가 돌아온 뒤 다시 연결해 주세요" 를 넣는다.

## API

웹 API 의 계약은 `contracts/control-plane/admin/subscription.yaml` 을 먼저 고친다.

| 경로 | 하는 일 |
| --- | --- |
| `GET /api/v1/ai-subscriptions` | 항목에 `method`(`TOKEN`, `LOGIN`), `appearance`, `login`(상태, 코드, 주소, 끝나는 시각), 거절된 까닭을 더한다 |
| `POST …/{provider}/login` | 연결을 시작한다. 이미 기다리면 같은 코드를 답한다 |
| `DELETE …/{provider}/login` | 취소한다. 끝난 상태의 글을 지울 때도 쓴다 |
| `PUT …/{provider}` | 지금 그대로 토큰을 받는다. 단추로 연결하는 선언이면 거절한다 |
| `DELETE …/{provider}` | 지금 그대로 연결을 끊는다. 기다리는 로그인도 함께 지운다 |

화면은 `WAITING` 인 동안 3초마다 목록을 다시 읽고, 탭이 가려지면 멈춘다.

대시보드 plugin 에는 상태 없는 경로를 더한다. 인증은 지금 서비스 토큰 경로와 같고, 답은 정한 코드와 필요한 값만 갖는다.

| 경로 | 하는 일 |
| --- | --- |
| `POST /api/model-provider-logins/start` | 코드, 주소, 간격, 만료와 회사의 내부 로그인 값을 답한다 |
| `POST /api/model-provider-logins/poll` | 회사에 한 번 묻는다. `PENDING`, `SLOW_DOWN`, `APPROVED`(토큰 포함), `DENIED`, `EXPIRED`. 잠깐의 장애는 `UNAVAILABLE` 로 답하고 다음에 다시 묻는다. 그 밖의 거절은 `FAILED` 다 |
| `POST /api/model-provider-credentials/refresh` | 한 번 갱신한다. `REFRESHED`(토큰 포함), `RELOGIN`, `UNSUPPORTED`, `UNAVAILABLE` |
| `POST /api/model-provider-credentials/verify` | 모델 요청을 한 번 보낸다. `SUCCESS`, `UNSUPPORTED`, `QUOTA`, `AUTH`, `MODEL_REJECTED`, `UNAVAILABLE` |

본문과 답의 칸은 [대시보드 plugin README](../../../../hermes/plugins/dashboard-profile-api/README.md) 가 갖는다.

## 모델 목록과 관리자 설정

관리자 화면의 모델 목록은 Hermes 가 가진 정적 목록에서 읽는다. 로그인이 없어도 읽을 수 있어 관리자의 개인 계정이 필요 없다. ChatGPT 는 `_codex_curated_models`(`models_catalog_static.py:68`), Grok 은 `_xai_curated_models`(`:111-126`)다. 강도는 `codex_supported_efforts`(`reasoning_effort.py:191`)와 Grok 의 강도 목록에서 읽는다.

계정에 따라 목록에 없는 모델을 쓸 수 있거나 목록의 모델을 쓰지 못할 수 있다. 목록에 없는 이름은 관리자가 지금처럼 직접 추가한다. 쓰지 못하는 모델은 `MODEL_REJECTED` 로 알린다.

### 사진 지원

지금 토큰 쓰기는 선언의 모든 모델을 사진을 받는 모델로 표시한다. Claude 는 그래도 맞지만, 두 회사의 목록에는 글만 받는 모델이 있을 수 있다. 그런 모델 하나를 거짓으로 표시하면 토큰 쓰기 전체가 거절된다.

그래서 **사진을 받는 모델만 고를 수 있게 한다.** 대시보드 plugin 이 목록을 만들 때 Hermes 의 모델 정보(`get_model_capabilities`, `agent/models_dev.py:1032`)를 회사의 기본 provider 이름으로 조회한다. 이 정보는 로그인 없이 읽는다.

| 사진 지원 | 목록에 있는 모델 | 관리자가 직접 추가하는 모델 |
| --- | --- | --- |
| 받는다 | 목록에 둔다 | 받는다 |
| 받지 않는다 | 뺀다 | 까닭을 보이고 거절한다 |
| 정보가 없다 | 뺀다 | 받는다. 새로 나온 모델을 막지 않기 위해서다. 화면에 사진 지원을 확인하지 못했다고 보인다 |

뺀 모델은 목록과 함께 `omittedModels` 로 낸다. 까닭은 `NO_IMAGE_INPUT`(받지 않는다), `NO_TEXT_OUTPUT`(그림이나 동영상을 만든다), `UNKNOWN`(정보가 없다)이다. 관리자가 직접 추가할 때 Control Plane 이 앞의 둘은 까닭을 보이고 거절하고, `UNKNOWN` 과 어디에도 없는 이름은 받는다.

모델 정보 자체를 읽지 못하면 모든 모델이 "정보가 없다" 가 된다. 이때는 빼지 않고 마지막 목록을 `modelsRead: false` 로 낸다. 한 번도 읽지 못했으면 목록이 비고, 이미 정한 단계의 실행은 그대로 된다.

정보가 없는 모델이 실제로 사진을 받지 않으면 사진을 보낸 실행이 회사의 거절로 실패하고, 글만 있는 실행은 된다. 이때도 공용 계정으로 넘어가지 않는다. 2026-12-27 의 모델 정보에서 Grok 의 글 모델은 모두 사진을 받는다. `grok-composer-2.5-fast` 는 정보가 없어 빠지고, `grok-imagine-` 으로 시작하는 모델은 글로 답하지 않아 빠진다. ChatGPT 목록은 PR5 가 확인해 PR 본문에 적는다.

### 켜기와 단계표

켜기와 단계표는 **설치 전체의 설정**에 둔다. 그룹마다 두던 설정을 설치 전체 하나로 바꾸는 [PR 3372](https://github.com/jon890/fos-assistant/pull/3372) 이 머지된 뒤의 구조를 따른다. 이 기능은 그룹 단위 칸을 새로 만들지 않는다.

### 실패 글

| 종류 | ChatGPT | Grok |
| --- | --- | --- |
| `QUOTA` | `HTTP 429` 와 `usage_limit_reached` | 403 "run out of available resources or do not have an active Grok subscription" |
| `BILLING` | 402 | `personal-team-blocked:spending-limit`(`error_classifier.py:160`). 상태 코드 없이 온 결제 오류는 Hermes 가 붙이는 `Billing or credits exhausted` |
| `AUTH` | 401 | 401, `unauthenticated:bad-credentials`(`error_classifier.py:1068`) |

Grok 의 403 글은 한도 소진과 구독 없음을 구분하지 않는다(`error_classifier.py:1109`). 실행 중에 이 글이 나오면 `QUOTA` 로 보고 "한도를 다 썼거나 이 구독으로 쓸 수 없어요" 라고 안내한다. 연결은 끊지 않는다.

ChatGPT 의 한도가 돌아오는 시각은 글이 아니라 별도 칸에 있다. 우리가 부르는 Hermes API 로 그 칸이 나오는지는 확인하지 못했다. 나오지 않으면 시각 없이 안내한다. 정규식은 소스와 테스트에 있는 글로 시작하고 실측으로 고친다.

Grok 의 패턴은 가짜 회사 서버의 답이 실행 결과에 오는 글로 맞췄다. 한도의 403 은 플러그인이 결제 문제로 나눠야 회사의 글이 결과에 남는다. 다른 종류로 나누면 Hermes 가 자기 글로 바꿔 한도인지 알 수 없다. 429 는 Hermes 가 같은 토큰으로 세 번까지 보낸다.

## 약관

2026-12-28 에 확인했다. 허용된다고 분명히 적은 문장을 찾은 것과 아닌 것을 나눠 적는다.

### OpenAI

- [이용약관](https://openai.com/policies/row-terms-of-use/): "You may not share your account credentials or make your account available to anyone else"
- [Codex App Server](https://learn.chatgpt.com/docs/app-server): "App-server authentication has never been permitted for commercial or hosted services."
- 같은 문서는 기존 로컬과 오픈소스 연동을 두고 "you can continue using it, though we recommend migrating to Sign in with ChatGPT" 라고 적는다.
- [Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source): "These docs explain ChatGPT plan usage for open-source and locally hosted apps. If you're interested in offering it in a paid or remotely hosted app, complete the interest form."

**분명하지 않다.** 가족이 비상업 오픈소스 서버 한 대에서 각자 자기 계정을 연결하는 경우를 다룬 문장은 찾지 못했다. 우리 서비스를 "hosted service" 로 볼 수 있어, 허용된다고 적지 않는다.

공식 Sign in with ChatGPT 로 바로 가지 않는 까닭은 셋이다. 로그인을 마치면 `127.0.0.1` 로만 돌아와([로그인 문서](https://developers.openai.com/siwc/token-sharing-open-source/sign-in)) 서버에 접속해 쓰는 우리 화면으로는 돌아오지 못한다. 기기 코드 방식은 문서에 없다. 고정한 Hermes 에서 이 방식의 구현을 찾지 못했다.

사용자는 이 점을 알고 코드로 승인하는 방법을 골랐다(스펙 DECISION5). OpenAI 가 막아 공식 로그인으로 바꾸게 되면 `credential.login` 에 새 종류를 더하고 추론 주소를 바꾼다. 토큰의 보관, 갱신, 구분은 이 설계를 그대로 쓴다.

### xAI

- [xAI 발표](https://grok.com/news/grok-hermes): "Starting today, you can use your Grok subscription directly inside Hermes Agent.", "Connecting Grok to your Hermes agent is available on every tier."
- [이용약관 보관본](https://ai.info/policies/xai/terms-of-service-consumer): "You may not share your account credentials or make your account available to anyone else"

Hermes 에서 자기 구독을 쓰는 것은 회사가 직접 발표했다. 가족이 한 서버에서 각자 자기 계정을 연결하는 경우는 **분명하지 않다**. 공식 약관 페이지는 자동 접속을 막아 원문을 직접 보지 못했고, 보관본은 2026-12-01 의 내용이다. 모든 요금제에서 된다는 발표는 위의 403 보고와 엇갈린다.

두 회사 모두 계정 공유를 막는다. 그래서 토큰은 주인의 비공개 에이전트에서만 쓰고, 카드에는 본인 계정만 연결하라는 안내를 둔다.

## 구현 전에 잴 것

고정한 Hermes 와 가짜 회사 서버로 아래를 잰다. 하나라도 틀리면 설계를 고친 뒤 다음 PR 로 간다. Grok 은 다섯 줄 모두 맞았다. ChatGPT 는 PR5 가 같은 검사로 잰다.

| 잴 것 | 틀렸을 때 | Grok 의 결과 |
| --- | --- | --- |
| 보조 호출이 401, 402, 403, 429 를 받아도 공용 로그인으로 간 요청이 0건이다 | 개인 구독 실행의 보조 호출에 provider 를 명시하는 길을 찾는다. 막지 못하면 만들지 않는다 | 맞다. 제목과 압축 모두 공용 요청 0건이다. 연결 끊김, 시간 초과, 500 은 `fallback_providers` 에 공용을 넣고도 0건이다 |
| 주 실행의 401 뒤에 다시 읽기가 `classify_api_error` 와 함께 불린다 | 401 만 훅에서 다르게 답한다 | 맞다. 새 토큰이 있으면 그 토큰으로 이어서 답한다 |
| gateway 가 도는 중에 `.env` 의 새 토큰을 다시 읽는다. 환경값을 캐시하는 조건은 소스로 확인하지 못했다 | 플러그인이 profile 의 env 파일을 직접 읽는다 | 맞다. 재시작 없이 다음 실행과 도는 실행이 새 토큰을 쓴다. 다른 profile 의 값이 섞이지 않게 파일만 읽는다 |
| 토큰만 바꾼 `PUT` 이 provider 등록을 잃게 하지 않는다 | 갱신용 `PUT` 에서 플러그인 파일과 설정을 건드리지 않는 길을 나눈다 | 맞다. 세 번 바꾸는 동안 플러그인 폴더와 설정 파일이 바뀌지 않았다 |
| 공용 `openai-codex` 와 `xai-oauth` 실행이 개인 토큰을 읽지 않는다 | 플러그인의 이름, 별칭, env 를 다시 고른다 | 맞다. 성공, 401, 429 의 실행과 보조 호출에서 개인 토큰 0건이다 |

## 함께 고칠 곳

- `hermes/plugins/fos-ctx/model_calls.py` 의 provider 이름 표. 캐시와 추론 토큰이 0 일 때 그 값을 믿을지 정한다. Grok 이 쓰지 않은 칸에도 0 을 적는지 실제 구독으로 보기 전이라 넣지 않는다. 넣지 않으면 0 을 모르는 값으로 본다.
- `hermes/tests/hermes_contract.py` 의 계약 선언. 이 설계가 기대는 Hermes 훅과 보조 호출 경로를 더해, Hermes 를 올릴 때 바뀐 것을 알게 한다.
- `HttpHermesModelProviderClient` 와 `ModelProviderDeclaration` 의 수명 칸(PR2). 없어도 되는 값으로 바꾸고 새 선언 칸을 읽는다.
- `docs/code-architecture.md` 의 "비밀값을 두는 곳" 과 `backend/docs/data-schema.md` 의 `provider_credentials` 줄(PR2). 갱신 토큰과 기다리는 로그인이 이 칸에 들어간다고 적는다.
- `hermes/docs/contract/` 의 계약 문서와 대시보드 plugin README 의 경로 표.
- [Claude 구독 설계](../claude-subscription/design.md#codex-계정으로-넓힐-때)의 "Codex 계정으로 넓힐 때". 이 문서로 가는 링크로 바꾼다.

## 검증 전략

| 대상 | 방법 |
| --- | --- |
| 로그인 상태, 두 탭, 취소와 승인의 경합, 만료, 재시작 | 백엔드 통합 테스트. 가짜 대시보드 plugin 과 멈춘 시계를 쓴다 |
| 갱신의 경합, 답의 종류별 처리 | 백엔드 통합 테스트. 같은 토큰으로 실행 둘을 함께 시작해 갱신 요청이 하나인지 본다 |
| 회사의 답을 정한 코드로 바꾸기, 로그에 토큰이 없음 | 대시보드 plugin 테스트. 가짜 토큰을 넣고 로그와 답을 찾는다 |
| 공용 계정과의 구분 | 고정한 Hermes 를 실제로 띄우고 가짜 회사 서버가 받은 토큰을 센다. 자리는 `hermes/tests/live/` 다 |
| 화면 | 브라우저 테스트. 카드의 상태마다 한 번씩 본다 |

## PR 나누기와 순서

Grok 을 먼저 끝까지 만들고 ChatGPT 를 이어서 만든다(스펙 DECISION6).

| 순서 | PR | 담는 것 | 예상 크기 | 앞서 필요한 것 |
| --- | --- | --- | --- | --- |
| 1 | hermes | Grok provider 플러그인과 선언, 로그인과 갱신과 확인 경로, 모델 목록, 계약 선언, 실측 검사, ADR | C | 없음. "구현 전에 잴 것" 을 이 PR 의 첫 커밋으로 잰다 |
| 2 | backend | API 계약, 새 선언 칸 읽기, 사진 지원을 모르는 모델의 표시, JSON 칸, 기다리는 로그인, 연결 직후 확인과 저장 | B | PR1, PR 3372 |
| 3 | backend | 갱신과 실행 중 갱신, 인증 실패의 처리, 알림 | B | PR2 |
| 4 | web | 카드 화면, 관리자 화면의 사진 지원 안내, Claude 의 "관리" 펼침, 단추 연결과 상태마다의 글 | B | PR3 |
| 5 | hermes | ChatGPT provider 플러그인과 선언, 로그인과 갱신 경로의 ChatGPT 부분, 실측 검사 | B | PR4 의 실제 확인 |

PR1 부터 PR3 까지는 화면에 연결 단추가 없다. 관리자가 Grok 을 켜는 것은 PR4 를 배포한 뒤다. 크기가 D 가 되면 PR1 에서 실측 검사를 따로 나눈다.

### 머지 전 실제 확인

로그인 토큰의 저장과 권한을 바꾸므로 PR2 부터는 모두 머지 전에 실제 구독으로 검증한다. `위험:보안` 라벨 대상이고, PR1 과 PR5 는 `위험:Hermes연동` 도 붙는다. 모델이 답하는 칸은 3번 반복해 모두 통과해야 한다.

회사 화면에서 승인하는 일은 사용자가 자기 구독 계정으로 화면에서 직접 한다. 거절과 만료처럼 실제 계정으로 만들기 어려운 답은 가짜 회사 서버로 만들고, 그렇게 했다고 PR 에 적는다.

PR1 의 경로는 부르는 곳이 없어 실제 구독의 칸을 PR2 에서 돈다. PR1 은 공용 요청과 개인 토큰 요청 0건, 로그인 경로의 답을 가짜 회사 서버로 잰다. 승인 직후 첫 확인의 답은 방금 받은 토큰이 잠깐 거절되는 일이 있는지 보려고 기록한다.

| PR | 칸 |
| --- | --- |
| 5 | 실제 ChatGPT 구독으로 글과 사진에 답하기, 확인 요청, 갱신 한 번, 하위 에이전트와 제목 만들기, 보조 호출의 401, 402, 403, 429 에서 공용 요청 0건, 공용 실행에서 개인 토큰 요청 0건 |
| 2 | 실제 Grok 구독으로 글과 사진에 답하기, 확인 요청, 갱신 한 번, 하위 에이전트와 제목 만들기. 승인 직후 첫 확인의 답을 기록하기. 첫 확인이 토큰 거절이고 둘째가 토큰 거절이거나 장애인 연결. 승인, 취소한 뒤의 승인, 만료, 거절, 두 탭, 기다리는 중 Control Plane 과 Hermes 재시작, 다시 연결, 다른 사용자와 공개 에이전트의 profile 에 토큰 없음, 로그와 응답에 토큰 없음 |
| 3 | 만료 직전의 실행 시작, 토큰 수명보다 긴 실행, 에이전트 둘을 함께 실행, 회사 설정에서 승인을 지운 뒤의 알림 하나, 갱신하는 동안 연결 끊기 |
| 4 | 실제 화면에서 연결, 취소, 거절, 다시 연결, 연결 끊기. Claude 토큰 바꾸기. 좁은 화면과 넓은 화면 |

## 기술 결정

| ID | 결정 | 버린 대안과 까닭 |
| --- | --- | --- |
| DECISION1 | Control Plane 이 갱신 토큰의 원본을 갖고 갱신한다 | [원본을 한 곳에 두는 까닭](#원본을-한-곳에-두는-까닭) |
| DECISION2 | 우리 이름의 provider 플러그인을 만든다 | Hermes 의 기본 provider 를 그대로 쓰면 개인 토큰이 빠졌을 때 공용 로그인으로 답한다 |
| DECISION3 | 기다리는 로그인을 사용자 줄의 JSON 에 둔다 | 메모리에 두면 재시작할 때 잃는다. 사용자마다 몇 줄뿐이라 새 테이블은 만들지 않는다 |
| DECISION4 | 회사와의 통신은 대시보드 plugin 이 한다 | Control Plane 이 직접 하면 회사의 주소와 답 모양이 두 곳에 생긴다. Hermes 에 이미 있는 상수와 주소 검사를 쓴다 |
| DECISION5 | Hermes 대시보드의 기존 기기 로그인을 쓰지 않는다 | 상태가 메모리에만 있고 결과를 profile 에 저장한다(`web_server_oauth.py:275-303`) |
| DECISION6 | 연결 직후 모델 요청을 한 번 보낸다 | 보내지 않으면 "연결됨" 을 본 뒤 첫 대화에서 거절을 알게 된다. 요청 하나만큼 구독 한도를 쓴다 |

### ADR 로 남길 결정

DECISION1 과 DECISION2 는 되돌리면 저장한 데이터와 Hermes 연동을 함께 바꿔야 한다. [ADR-20261228 / subscription-token-refresh](../../../adr/ADR-20261228-subscription-token-refresh.md) 가 갖는다. [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 의 "주인의 토큰은 주인의 비공개 에이전트에서만 쓴다" 는 그대로다.
