# Phase 01. 선언의 실패 패턴, 보조 호출 경로의 계약 검사와 실측

**Execution profile**: standard

## 목표

provider 선언의 `failures` 를 실제 gateway 가 낸 실패 글로 채우고, 보조 호출과 하위 에이전트가 다른 provider 로 넘어가지 않는 조건을 계약 검사와 실측으로 고정한다.

**범위 외**: Control Plane 이 실패 종류로 하는 동작(phase 03). 과부하(529)의 실측. Hermes 가 스스로 5분 가까이 다시 시도해 CI 시간 안에 끝나지 않으므로 실측 대신 계약 문서에 측정 결과를 적고 backend 테스트가 그 글을 쓴다.

## 컨텍스트

**요구사항**: REQ7, REQ20

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "provider 선언", "실패 분류", "보조 호출과 하위 에이전트", 검증 전략의 REQ6, REQ19, REQ20 행

- 실측 틀은 `hermes/tests/claude_subscription_live/run.py` 와 `fake_claude.py` 다. 고정 Hermes(`hermes/tests/hermes_contract.py` 의 `HERMES_COMMIT`)와 고정 provider 플러그인(CI 의 `hermes-official-plugins` 커밋)을 받아 실제 gateway 를 띄운다. CI 단계는 `.github/workflows/ci.yml` 의 "Claude 구독 gateway 실측" 이다.
- 2026-12-04 에 같은 틀로 잰 실패 글이다. 실패한 실행의 글은 `GET /v1/runs/{id}` 의 `output` 에 온다(`error` 는 비어 있다).

| 경우 | 가짜 CLI 의 사건 | 실행의 `output` 에 든 글(줄임) |
| --- | --- | --- |
| 여유 비율 도달 | `rate_limit_event` 사용량 96% | `Claude plan limit reached: ... The plan limit resets at 2100-01-01T00:00:00Z.` |
| 사용량 모름 | 사용량 답 없음 | `Could not check whether this Claude account is drawing paid extra usage ...` |
| 세션 한도 | `assistant.error = rate_limit` | `... rate-limited every one of 3 attempts ... Provider said: HTTP 429: Native API error: ...` |
| 결제 | `billing_error` | `Billing or credits exhausted: HTTP 402: Native API error: ...` |
| 인증 | `authentication_failed` | `... rejected your sign-in ... Provider said: HTTP 401: Claude Code is installed but has no usable login ...` |
| 과부하 | `overloaded` | 약 295초 뒤 `... overloaded on all 3 attempts ... Provider said: HTTP 529: Native API error: Overloaded` |
| CLI 없음, profile 에 플러그인 없음 | 없음 | `⚠️ I couldn't connect to the AI model service, so this message wasn't processed. ...` |
| 토큰 없는 profile(로그인 격리) | 없음 | `isolate_profile_logins` 가 든 글 |

- CLI 없음과 플러그인 없음은 같은 글이다. 둘을 구분하는 것은 phase 03 의 다시 쓰기 결과(`changed`)다(설계 "실패 분류" 의 `UNAVAILABLE`).
- 하위 에이전트: 위임 설정이 비면 `tools.delegate_tool_routes.resolve_task_routes(tasks, {}, parent)` 의 경로 자격이 provider, model 모두 `None` 이고 자식은 부모 것을 이어받는다(2026-12-04 고정 소스에서 확인).

## 의도 메모

- 패턴은 Java 정규식으로 쓴다(Control Plane 이 읽는다). 이름 붙은 group 은 `(?<resetAt>...)` 다. Python 검사는 `(?<` 를 `(?P<` 로 바꿔 컴파일한다.
- 첫 번째로 맞는 항목이 이긴다. 재설정 시각이 있는 `QUOTA` 항목을 시각 없는 `QUOTA` 항목보다 앞에 둔다. 로그인 격리 글에도 `HTTP 401` 이 들어 있어 `UNAVAILABLE` 을 `AUTH` 보다 앞에 둔다.
- 안내 문구는 스펙 REQ7 의 글이다. 서비스 이름이 들어가므로 선언이 갖는다(설계 DECISION8). `{resetAt}` 자리만 Control Plane 이 바꾼다.
- 과부하를 실측에 넣지 않는 것은 시간 때문이다. 실측 틀에 더하면 CI 15분 상한을 넘을 수 있다.
- 토큰 없는 profile 의 로그인 격리 글은 `UNAVAILABLE` 로 둔다. 데이터베이스에는 토큰이 있는데 profile 에 아직 쓰이지 않은 경우라 다시 쓰기가 고친다. `AUTH` 로 두면 "다시 넣어 주세요" 라는 틀린 안내가 나간다(critic 지적).
- 위임은 가짜 CLI 로 위임 도구를 일으킬 수 없어 고정 Hermes 의 경로 함수 `resolve_task_routes` 를 직접 부르고, 그 함수를 계약 목록에 둔다.

## 작업 항목

### 1. `hermes/model-providers/claude-subscription/provider.json` 의 `failures`

항목은 `{kind, pattern, notice}` 다. 차례대로 아래를 둔다.

| kind | pattern | notice |
| --- | --- | --- |
| `QUOTA` | `The plan limit resets at (?<resetAt>\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z)` | `Claude 구독 한도를 다 썼어요. {resetAt} 뒤에 다시 쓸 수 있어요.` |
| `QUOTA` | `HTTP 429\|Claude plan limit reached\|drawing paid extra usage` | `Claude 구독 한도를 다 썼어요. 한도가 다시 채워진 뒤에 써 주세요.` |
| `BILLING` | `HTTP 402` | `Claude 결제 상태를 확인해 주세요.` |
| `UNAVAILABLE` | `couldn't connect to the AI model service\|isolate_profile_logins` | `Claude 구독을 지금 쓸 수 없어요. 관리자에게 알렸어요.` |
| `AUTH` | `HTTP 401` | `Claude 구독 토큰이 끝났거나 맞지 않아요. 설정의 AI 구독에서 다시 넣어 주세요.` |
| `OVERLOAD` | `HTTP 529` | `Claude 가 지금 붐벼요. 잠시 뒤 다시 보내 주세요.` |

### 2. `hermes/plugins/dashboard-profile-api/model_providers.py` 의 선언 검사

`_valid_declaration` 이 `failures` 항목마다 `kind` 가 다섯 종류 가운데 하나이고 `pattern` 이 컴파일되며(`(?<` 를 `(?P<` 로 바꿔), `notice` 가 글인지 본다. 어긋난 선언은 지금처럼 목록에서 빠진다. `hermes/tests/test_dashboard_profile_api_model_providers.py` 에 잘못된 kind 와 컴파일되지 않는 패턴의 거절 사례를 더한다.

### 3. 계약 검사 `hermes/tests/test_claude_subscription_routing_contract.py` 신규

`hermes/tests/hermes_contract.py` 에 `AUXILIARY_ROUTING` 상수(파일과 함수 이름)를 두고, 고정 소스(`HERMES_SOURCE`)의 AST 에 아래가 있는지 본다. `scripts/checks/check-hermes-contract.ts` 의 `CONTRACT_TESTS` 에 이 파일을 더한다.

- `agent/auxiliary_client.py`: `_resolve_auto_route`, `_ladder_provider_fallback`, `_discovery_chain_allowed`, `_try_payment_fallback`, `_try_main_agent_model_fallback`, `_vision_auto_route`
- `hermes_cli/auth.py`: `_IMPLICIT_ENV_VARS` 가 있고 그 값에 선언의 `credential.env` 가 든다
- `agent/anthropic_credentials.py`: `resolve_anthropic_token`
- `agent/vision_message_prep.py`: `_prepare_messages_for_non_vision_model`
- `tools/delegate_tool_config.py`: `_resolve_delegation_credentials`
- `tools/delegate_tool_routes.py`: `resolve_task_routes`

### 4. 실측 `hermes/tests/claude_subscription_live/run.py` 와 `fake_claude.py`

`fake_claude.py` 는 시나리오 `rate_limit`, `billing_error`, `authentication_failed` 에서 Claude Code 의 오류 사건을 내고, `reserve` 의 사건에 재설정 시각(2100-01-01T00:00:00Z)을 넣는다(이미 작업 중 더한 변경을 그대로 쓴다).

`run.py` 에 더한다.

- 선언의 `failures` 로 실행 `output` 을 분류하는 함수. 첫 번째 맞는 항목의 kind 와 group 을 낸다.
- 이미 있는 `reserve` 두 번째 실행은 `QUOTA` 와 `resetAt == 2100-01-01T00:00:00Z`, `unknown` 은 `QUOTA`, `unlinked` 는 `UNAVAILABLE` 이다.
- 새 profile `noplugin`(토큰을 쓴 뒤 플러그인 폴더만 지움)의 Claude 실행은 `UNAVAILABLE` 이다.
- 새 profile `rate_limit`, `billing_error`, `authentication_failed` 의 Claude 실행은 실패이고 각각 `QUOTA`, `BILLING`, `AUTH` 다. 이 세 실행 동안 가짜 외부 endpoint 의 요청 수는 늘지 않는다.
- 하위 에이전트: 토큰을 쓴 profile 의 `config.yaml` 의 `delegation` 칸으로 `resolve_task_routes` 를 불러 자격의 provider 와 model 이 `None` 이다.
- 공용 보조 호출: 토큰을 쓴 profile(기본 provider 는 공용 대역, 가짜 OpenRouter key 있음)을 범위로 공용 provider 의 압축 보조 호출(`agent.auxiliary_client.call_llm`)을 일으켜 실패시킨다. 대조로 가짜 외부 endpoint 가 OpenRouter 요청을 받았는지 보고, Anthropic 주소(`api.anthropic.com`)는 없다. gateway 의 공용 실행은 Hermes 가 몇 분 동안 스스로 다시 시도해 실측 시간을 넘기므로 넣지 않는다.

### 5. 계약 문서 `hermes/docs/contract/upgrade.md`

"보조 호출과 하위 에이전트의 provider" 절을 더한다. 설계 "보조 호출과 하위 에이전트" 표의 사실(고정 버전 기준), 위 실패 글 표, 과부하는 Hermes 가 스스로 다시 시도해 약 5분 뒤 실패한다는 측정, 지키는 검사 셋(틀 검사, 계약 검사, 실측)을 적는다.

## 검증

```bash
python3 -I -m unittest discover -s hermes/tests -p 'test_dashboard_profile_api_model_providers.py'
python3 -I -m unittest discover -s hermes/tests -p 'test_claude_subscription_template.py'
node scripts/checks/check-hermes-contract.ts
```

실측은 고정 Hermes 와 고정 플러그인을 받은 디렉터리에서 돌린다. CI 단계와 같은 명령이고, 로컬에서는 네트워크 격리(`unshare`) 없이 가짜 프록시로만 막는다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/model-providers/claude-subscription/provider.json` | 수정 (`failures`) |
| `hermes/plugins/dashboard-profile-api/model_providers.py` | 수정 (실패 항목 검사) |
| `hermes/tests/test_dashboard_profile_api_model_providers.py` | 수정 |
| `hermes/tests/hermes_contract.py` | 수정 (`AUXILIARY_ROUTING`) |
| `hermes/tests/test_claude_subscription_routing_contract.py` | 신규 |
| `scripts/checks/check-hermes-contract.ts` | 수정 |
| `hermes/tests/claude_subscription_live/fake_claude.py` | 수정 |
| `hermes/tests/claude_subscription_live/run.py` | 수정 |
| `hermes/docs/contract/upgrade.md` | 수정 |
