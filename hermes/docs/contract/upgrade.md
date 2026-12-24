# Hermes 계약: Hermes 를 올릴 때

provider 와 Hermes 버전을 바꿀 때 확인할 계약, 버전별 차이, 대시보드 plugin 이 기대는 내부 지점을 갖는다.

## Hermes 를 올릴 때

### provider 를 바꿀 때 확인할 계약

provider 를 바꿔도 Control Plane 은 profile 바인딩, 요청한 모델과 effort, 실제 실행 경로와 사용량을 같은 뜻으로 다룬다.
지원 여부와 credential 선택, 토큰 보고 방식은 provider 에 따라 달라질 수 있다.
[ADR-060](../../../docs/adr/ADR-060-reasoning-effort-의-지원은-확인한-것만-보이고-모르면-미확인으로-둔다.md),
[ADR-067](../../../backend/docs/adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md),
[ADR-088](../adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md)과 현재 구현을 기준으로 아래 범위를 확인한다.

#### 가짜 Hermes 로 확인할 수 있는 것

여기서 가짜 Hermes 는 HTTP 응답 fixture, backend 의 stub 과 mock, 가짜 Hermes 모듈과 임시 SQLite 저장소를 포함한다.
테스트 이름은 `backend/core/src/test/java/com/bifos/assistant/`, `backend/app/src/test/java/com/bifos/assistant/`, `backend/core/src/testFixtures/java/com/bifos/assistant/` 와 `hermes/tests/`, `hermes/plugins/dashboard-profile-api/tests/`, `hermes/plugins/fos-ctx/tests/` 아래의 파일을 가리킨다.
응답을 어떻게 읽고 요청을 어떻게 보내는지 확인하는 범위이며, 실제 provider 의 지원과 청구 방식을 증명하지 않는다.

| 지점 | 유지할 계약 | 시험 |
| --- | --- | --- |
| 모델 목록과 reasoning 지원 | 인증된 provider 의 모델만 고른다. 같은 모델 이름이어도 provider 별 capability 를 따로 읽는다. boolean 이 아닌 값과 빠진 칸은 `UNKNOWN` 이며 provider 이름으로 메우지 않는다 | `hermes/HermesModelCatalogTest` |
| reasoning 끄기 | 미지정과 `none` 을 구분한다. `none` 은 끄기 지원이 `SUPPORTED` 이고 reasoning 이 `UNSUPPORTED` 가 아닐 때만 고른다. 요청 effort 를 적용값으로 바꿔 기록하지 않는다 | `chat/ModelOptionsServiceTest`, `chat/ModelSelectionTest`, `hermes/HermesRunRequestTest` |
| 실행별 모델 선택 | provider 와 모델을 늘 함께 보낸다. 비운 실행은 제출하지 않는다. provider 를 바꿔도 모델과 effort 를 그대로 보낸다. 실패했다고 Control Plane 이 다른 provider 로 다시 제출하지 않는다 | `hermes/HermesRunRequestTest`, `chat/ModelSelectionTest` |
| 단계와 profile 기본값 | 모델 단계의 provider 가 비면 요청 profile 의 카탈로그로 정한다. 단계의 모델이 그 카탈로그에 없거나 선택한 모델이 숨겨졌으면 다른 provider 로 대체하지 않고 거절한다. 대화 선택, 사용자 기본 칸, 그룹 기본 칸, profile 기본값의 우선순위를 유지한다. 에이전트 기본 모델은 없다 | `chat/ModelTierServiceTest`, `chat/ModelVisibilityTest`; 선택 규칙은 [모델 단계](../../../docs/features/proactive/schedule/README.md) |
| 요청 경로와 실제 경로 | 실행 조회의 요청 모델과 실제 `runtime` 을 구분한다. Hermes 가 알려 준 실제 provider 와 모델로 실행을 기록한다. 기본값과 요청값으로 실제 경로를 추정하지 않는다 | `hermes/HermesRuntimeReadTest`, `chat/ModelSelectionTest` |
| profile 인증 경계 | provider 교체로 API 인증 key 를 바꾸지 않는다. 요청자의 바인딩에서 profile 을 정하고 key 가 없으면 다른 profile 의 key 를 빌리지 않는다. 모델 목록 cache 도 profile 별로 나눈다 | `hermes/HermesRunRequestTest`, `hermes/HermesProfileKeyStoreTest`, `chat/ChatServiceTest`, `chat/ModelOptionsServiceTest` |
| credential 쓰기 경계 | 대시보드의 환경 쓰기는 허용한 Control Plane 칸만 받는다. 플러그인 연결 해제로 모델 credential 을 지우지 않는다. `credential_scope` 는 공유 여부의 선언이며 실제 OAuth 격리를 강제하는 값이 아니다 | `test_env.py`; 선언의 뜻은 [credential 경계](extension-points.md#oauth-credential-은-여기서-빠진다) |
| 루트 usage 읽기 | 입력·출력·cache 칸의 알려진 별칭을 같은 토큰 수로 읽는다. 보고하지 않은 칸은 0 으로 채우지 않는다. total 이 없고 입력·출력이 모두 있으면 합을 구한다. cache 를 입력에 임의로 더하지 않는다 | `hermes/infra/HermesUsageParsingTest` |
| 가격과 비용 모드 | provider 와 모델의 짝으로 가격을 찾는다. 같은 모델이어도 provider 별 가격을 적용하고 가격 미확인은 금액을 비운다. 입력·출력 토큰 중 하나라도 없으면 금액을 비우고, 명시적인 0 은 누락과 구분해 환산한다. 입력에 포함된 cache 는 한 번만 센다. 구독은 실제 청구액을 비우고 API 는 환산액과 같은 값으로 기록한다 | `usage/CostEstimatorTest`, `usage/UsageCostRecordingTest` |
| native 자식 provider | session 응답의 provider 를 우선하고 없으면 plugin 을 조회한다. 부모 provider 를 빌리지 않는다. 주 호출이 같은 모델에서 provider 만 바꿔도 복수 경로로 보고 provider 를 비운다. 같은 짝의 반복 호출과 보조 호출은 교체로 세지 않는다. 읽기는 저장소를 바꾸지 않는다 | `hermes/SubagentProviderClientTest`, `usage/subagent/application/SubagentUsageReconcilerTest`, `test_session.py` |
| native 자식의 미확인과 합계 | session 의 입력에 cache 읽기·쓰기를 더해 run 과 같은 포함 입력으로 환산한다. 필요한 토큰을 모르면 금액을 비운다. 조회 불가 재시도는 종료 뒤 10분까지이며 이후 `PROVIDER_UNKNOWN` 으로 남긴다. usage·가격 미확인을 구분한다. 부모와 자식 사용량을 중복 없이 더하며 재조회가 원장을 다시 더하지 않는다 | `usage/subagent/application/SubagentUsageReconcilerTest`, `usage/subagent/application/SubagentUsageLedgerTest`, `usage/UsageBreakdownTest` |

#### 운영 왕복이 필요한 것

아래는 확인 대상만 적는다. 실행 절차와 계정·환경 값은 `fos-home-infra` 가 소유한다.
provider 교체 전후에 해당하는 항목을 확인하고, 지원하지 않거나 관측할 수 없는 항목은 그 이유를 남긴다.

| 지점 | 확인 대상 |
| --- | --- |
| 실제 모델 선택 | 새 provider 의 인증 상태와 모델 목록이 해당 profile 의 계정과 맞고, 실행별 선택과 profile 기본값이 실제 `runtime` 의 provider·모델로 이어지는가 |
| 같은 session 의 provider 교체 | provider 를 바꾼 다음 turn 에서 앞 대화와 도구 호출 이력이 유지되는가. Responses 계열의 암호화된 reasoning 조각을 새 경로가 처리하거나 걸러 내는가. 실제 계정에서만 보이는 이력 호환 오류가 없는가([session 연속성](runs-api.md#모델을-바꿔-이어도-맥락이-남는다)) |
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

#### v1.0.8의 연동 기준

기준을 v1.0.8(commit `a6a705983d77be85fa50121eb5f7768f4f6c321d`)로 올렸다. 미리 배포한 v1.1.0 은 대상이 아니다.

| 대상 | 달라진 것과 적용 |
| --- | --- |
| 소스 위치 | v0.23.6 이 남긴 옛 모듈 파일 일부가 없어졌다. 옛 이름의 import 는 `hermes_agent/compat` 이 프로세스 안에서 새 모듈로 연결한다(v0.27.0 까지). 파일 도구는 `tools/builtin/files/`, MCP 는 `tools/mcp/` 의 여러 파일, 계정 한도는 `agent/credential_pool/` 이다. 계약 선언은 새 위치를 가리킨다 |
| 승인 판정 | 셸 판정이 `_command_guards` 로 합쳐지고, 설정으로 바꿀 수 없는 차단은 `_floor_verdict` 가 먼저 본다. `approvals.mode: off` 의 결과는 같다. [실행 공간 승인 판정](sandbox.md#execute_code-의-승인-판정) |
| `browser_exec` | 코드를 호스트에서 돌리는 도구라 같은 승인 판정을 거친다. `browser` toolset 은 열지 않아 영향이 없다 |
| 원격 저장소 쓰기 | 사람이 시키지 않은 실행의 `main` push 와 PR 머지를, 그 문맥의 승인 모드가 `deny` 면 거절한다. `approvals.mode: off` 는 이 검사에 이르지 않아 지금 실행 공간의 판정은 같다(2026-12-24 판정 함수 실측) |
| 로그인 잠금 | `auth.json` 이 링크면 가리키는 파일 옆의 `auth.lock` 을 잠근다. 링크 자리의 `auth.lock` 도 같은 파일을 가리키는 링크면 두 버전이 같은 파일을 잠근다. `auth.json` 만 링크한 배치는 두 버전을 함께 띄우지 않는다 |
| 설정과 DB | 설정 버전이 56에서 60으로, session DB schema 가 34에서 35로 오른다. Hermes 는 내려가기를 지원하지 않으므로 올리기 전에 백업한다 |
| PyYAML | 6.0.4 다. `mcp` 2.3.0 고정은 같다. 새 코드가 6.0.3 이미지에서 돌면 plugin 의존성 경고만 남는다 |

공유 SSE 표본은 사건 이름과 칸을 v1.0.8 소스와 대조했고 내용은 그대로 쓴다.

##### v1.0.8 의 기본값 변화

| 바뀐 기본값 | 이 저장소의 선택 |
| --- | --- |
| 하위 에이전트의 250단계 제한이 없어졌다 | 새 기본값을 따른다(2026-12-24 결정). 단계 상한이 없다. 자식이 언제 끝나는지는 [위임](delegation.md) 의 "하위 에이전트의 단계 제한" 이 갖는다 |
| plugin 자동 업데이트가 켜졌다 | 새 기본값을 따른다(2026-12-24 결정) |
| 기본 plugin 을 스스로 설치한다 | 막는다. 이미지의 `HERMES_DISABLE_LAZY_INSTALLS=1` 이 막으므로 설정은 고치지 않는다 |

- 자동 업데이트는 Hermes 의 설치 기록과 `.git` 이 있는 plugin 을 대상으로 한다([plugins_provenance.py](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_provenance.py)). fos-ctx, 연결 plugin, Claude 구독 provider 는 폴더를 복사해 두어 대상이 아니다.

#### v0.23.6의 연동 기준

기준을 v0.23.6(commit `a6d60eda2aa6d0bf59189a79647ca8e35600a141`)으로 올렸다.
이 버전은 여러 요청이 같은 순간에 provider plugin 을 읽을 때 등록이 지워지던 문제를 고쳤다. 저장소의 우회 코드는 되돌릴 수 있는 동안 남긴다.

| 대상 | 달라진 것과 적용 |
| --- | --- |
| 소스 위치 | 큰 모듈을 `agent/`, `tools/`, `approval/`, `terminal_backends/`, `utils/` 아래로 옮겼다. 옛 모듈 이름은 v0.27.0 까지 `hermes_agent/compat` 이 연결한다. plugin 의 import 는 새 이름을 먼저 부르고, 계약 테스트는 옛 이름의 선언을 실패로 본다. 계약 선언은 새 위치를 가리킨다 |
| MCP 로거 | `tools.mcp_tool` 이 `tools.mcp.client` 가 됐다. 표준 출력 로그 정책은 두 이름을 모두 조용히 한다 |
| 실패 글 | provider plugin 이 등록되지 않은 실행은 `Unknown provider` 로 답한다. 아래 실패 글 표가 갖는다 |
| 내장 도구 | `feishu_doc`, `feishu_drive` toolset 이 core 에서 빠져 plugin 이 됐다 |
| `execute_code` 승인 | `/v1/runs` 실행은 `approvals.unattended_mode` 를 보지 않고 승인을 요청한다. profile 에 `approvals.mode: off` 가 있으면 두 버전 모두 바로 승인된다. [실행 공간 승인 판정](sandbox.md#execute_code-의-승인-판정) |
| `patch` 도구 | `mode` 가 인자에서 빠지고 인자 모양으로 편집 종류를 정한다. 본문만 있으면 V4A 패치다. fos-ctx 의 승인 guard 는 `mode` 를 보지 않고 본문의 경로를 검사하며, 계약 테스트가 이 판정을 본다 |
| 기본 plugin | Hermes 가 `hermes-mobile-app-connector` 를 모든 profile 에 스스로 설치한다. 운영과 로컬 이미지의 `HERMES_DISABLE_LAZY_INSTALLS=1` 이 막는다. 계약 테스트가 이 환경 값이 설치를 거절하는지 본다 |
| 설정과 DB | 설정 버전이 54에서 56으로, session DB schema 가 33에서 34로 오른다. Hermes 는 내려가기를 지원하지 않으므로 올리기 전에 백업한다. 짧은 대화 하나로는 v0.23.5 로 되돌린 뒤에도 이어 가고 지울 수 있었다 |

PyYAML 6.0.3 과 `mcp` 2.3.0 고정은 v0.23.5 와 같다.
공유 SSE 표본은 사건 이름과 칸을 v0.23.6 소스와 대조했고 내용은 그대로 쓴다.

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
| 의존성 | core 의존성에 Python 3.14 조건을 붙이고 YAML을 ruamel 기반으로 바꿨다. Pillow 12.3.0과 MCP extra의 mcp 2.0.0 pin은 유지한다. 우리 plugin은 기존 PyYAML 6.0.3을 유지한다 | [pyproject.toml](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/pyproject.toml) | <!-- version-ok: Hermes 올리기의 의존성 변경 기록 -->
| 설정·DB | config migration 47~50은 기존 기본 compression 상한·sandbox image·Vercel runtime 값과 퇴역한 tirith 설정을 정리한다. session DB schema는 30에서 31로 오른다. 이미지 되돌리기만으로 저장 상태가 복구되지는 않는다 | [config_migrations.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/config_migrations.py), [hermes_state_common.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_state_common.py) |

Control Plane은 `id:`, `seq`와 `replay.truncated`를 무시하고 기존 사건을 읽는다.
이번 변경에 `Last-Event-ID` 재연결이나 누락 사건 복구를 더하지 않는다.
느린 구독자로 닫히면 `: stream closed` 와 종료 사건 없이 스트림이 끝난다. Control Plane 은 이를 정상 EOF 로 읽고 결과 조회로 최종 답만 받는다.
끊긴 뒤의 답 조각, 도구, 중간 안내 사건은 화면과 실행 기록에 남지 않으며, 다른 실패와 구분할 단서는 사건 관측이 완료되지 못했다는 플래그 하나뿐이다.
현재 기준 버전의 합성 fixture와 단일 사건 봉투 함수가 transport 차이를 갖고, 이전 버전 fixture는 당시 parser 회귀 기록으로 남긴다. 현재 fixture에도 범용 callback 사건을 넣어 parser를 검사하며, 그 사건이 session 대기열 실행에서 모두 온다는 뜻은 아니다.
공식 SSE handler를 분리 실행해 `events.sse` 의 `id/seq` 를 대조하고, 첫 연결의 누락 안내는 같은 handler 가 만든 것을 손으로 쓴 사건과 따로 대조한다.
`events.sse` 에는 누락 안내가 없고, 파서가 안내를 건너뛰는지는 `unknown.sse` 가 본다.
녹화한 운영 본문은 사용하지 않는다.

dashboard plugin의 `python_dependencies`는 `PyYAML==6.0.4`를 선언한다.
upstream manifest reader는 이 칸을 검증하고 loader는 누락을 경고하지만, discovery에서 설치하지 않는다.
따라서 운영 이미지 갱신 단계에서 plugin을 읽기 전에 이 의존성을 준비해야 한다.
PyYAML이 없으면 plugin 진입점이 필요한 패키지와 버전을 오류로 남기고 적재를 중단한다.
근거는 [plugins_manifest.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugins_manifest.py)와
[plugins_loader.py](https://github.com/NousResearch/hermes-agent/blob/v0.21.6/hermes_cli/plugins_loader.py)의 `_warn_python_dependencies`다.

dashboard plugin 은 `cryptography` 를 쓰지 않는다. 보관 파일을 암호화하던 코드는 사용자 비밀값 보관 PR3c 에서 지웠다
([사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "PR3c 구현 개정").

관리 bootstrap의 source 계약도 바뀐다. constructor에 `setup_choose_callback`을 더하고,
secret scope는 관리 env를 마지막에 합쳐 사용자 값을 덮어쓴다.
cron worker는 UTF-8 BOM을 받으며, profile의 plugin discovery와 config hook 등록 뒤에 소유권을 인수한다.
job 반환값을 보존하고 정상 반환 뒤에만 stderr 파일을 정리한다.
module 진입점의 `finish_worker_boot`와 worker env 표식도 새 계약에 포함된다.
변경한 함수 여섯 개와 module 진입점의 AST 지문을 검토한 뒤 갱신했다.
분리 실행은 snapshot 1회 읽기, 소유권 인수·atomic ack 이후 job 실행, 실패 반환과 문맥 복원을 확인한다.
이 관리 bootstrap 계약과 그 addon 은 2026-12-02 에 지웠다([본문 없는 요청 진단](runs-api.md#본문-없는-요청-진단)).

이미지를 갱신하기 전에 모든 profile 의 설정과 session 저장소를 백업하고, 되돌릴 때 그 백업을 쓴다. 절차와 위치는 `fos-home-infra` 가 갖는다.
배포 뒤에는 profile 관리·설정 저장, 연결 도구 호출과 승인, 실행 시작부터 SSE 답·도구·중간 안내·종료,
캐시 사용량과 실제 provider/model, 원본 사진의 native 결과를 왕복 확인한다.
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
[ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 는 docker backend 의 아래 동작에 기댄다.
하나라도 바뀌면 셸 계열 도구가 다시 Hermes 컨테이너로 새거나 실행 공간이 동작하지 않는다.
[실행 공간](sandbox.md#측정-결과) 의 "측정 결과" 테스트을 새 이미지에서 다시 돌린다.

- 공유 listener 가 turn 마다 profile 의 `terminal.*` 를 scope 로 묶는다(`_profile_runtime_scope`, `install_and_reset_profile_terminal_scope`)
- `_get_file_ops` 와 `execute_code` 가 terminal 과 같은 환경을 쓴다
- `docker_volumes`, `docker_extra_args`, `env_passthrough`, `credential_files` 의 이름과 뜻
- 스킬 앞머리에서 환경 값과 파일을 실행 공간에 넣는 칸의 이름(`tools/skills_tool_setup.py` 의 `_get_required_environment_variables`, `required_credential_files`). 칸이 늘면 올린 스킬 저장 검사(`SkillFrontmatter`)와 대시보드 plugin 의 플러그인 스킬 검사(`_skill_name`)에 함께 더한다
- `HERMES_WRITE_SAFE_ROOT` 를 docker backend 의 파일 쓰기에도 경로 문자열로 적용한다
- `execute_code` 가 RPC 로 부를 수 있는 도구(`SANDBOX_ALLOWED_TOOLS`)에 MCP 도구가 없다. 생기면 [ADR-20261008 / connector-output-files](../adr/ADR-20261008-connector-output-files.md) 를 다시 검토한다
- gateway 가 `HERMES_EXEC_ASK` 를 켜고, 셸 위험 명령과 plugin 승인 요청이 ask 문맥에서 `approvals.unattended_mode` 를 보지 않는다. Docker profile 의 `approvals.mode: off` 가 승인 대기보다 먼저 적용되고 셸의 강제 차단은 그보다 앞에 있는지 계약 테스트로 확인한다. [실행 공간 승인 판정](sandbox.md#execute_code-의-승인-판정)을 다시 본다

**올린 스킬과 이름이 겹치는 스킬이 새로 생기지 않았는지 본다.**
Hermes 를 올리면 번들 스킬이 늘 수 있다. 같은 이름이면 profile 로컬 스킬이 외부 디렉터리의 올린 스킬보다 먼저 선택되어,
화면에 보이는 스킬과 실제로 도는 스킬이 달라진다.
업그레이드와 배포 확인은 profile 마다 올린 스킬 이름과 Hermes 가 더 앞서 고르는 스킬 이름이 겹치지 않는지 보고, 겹치면 배포를 멈춘다.
그 검사의 절차는 `fos-home-infra` 가 갖는다. 까닭은 [ADR-034](../../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) 의 "Hermes 를 올릴 때 이름 충돌을 본다" 에 있다.

**올린 Hermes 이미지의 `mcp` SDK 버전을 본다.**
대시보드 plugin 의 플러그인 도구 호출은 Hermes 가 설치한 `mcp` Python SDK 를 쓰고, 지원 범위는 `mcp>=2.0,<3` 이다([플러그인 설치](../../../docs/features/connectors/connector/flow.md) 의 "MCP SDK 계약").
Hermes 는 `mcp` 를 정확한 판 하나로 고정한다. v0.19.0 은 1.26.0, v0.20.0 부터 v0.20.2 까지는 1.28.1, v0.20.3 부터 v0.21.5 까지는 2.0.0, v0.23.5 는 2.3.0 이다. 그래서 판은 이미지를 올릴 때만 바뀐다.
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
우리 backend 는 `cache_read_tokens` 를 캐시 입력으로 읽고, 입력 단가는 `input_tokens` 에서 그것을 뺀 나머지에만 매긴다. v0.21.3 의 run usage 에는 캐시 칸이 없어 그 전 실행의 캐시 입력은 비어 있다. v0.23.2 부터의 session 대기열 경로도 캐시 칸을 빼고 보내 지금 실행의 캐시 입력은 비어 있다([runs-api](runs-api.md) 의 session 대기열 목록).
session 상세의 비캐시 입력 토큰과 혼동하지 않는다.
근거는 [v0.21.3 api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.14/gateway/platforms/api_server_runs.py) 와
[v0.21.5 api_server_runs.py](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/gateway/platforms/api_server_runs.py) 의
`terminal_run_status`, `_execute_run`, `_mark_shutdown_interrupted_runs` 다.

### 이름만 있는 기본 제공자

[기본 제공자가 먼저 준비된다](runs-api.md#기본-제공자가-먼저-준비된다) 의 설정이 새 버전에서도 듣는지 아래를 확인한다.

| 확인 | 방법 |
| --- | --- |
| 이름만 있는 제공자로 나간 모델 요청이 0번이다. 답하기 전 요약의 기준이나 `context_length` 를 읽는 자리가 바뀌면 깨진다 | `hermes/tests/live/unselected_provider/run.py` |
| 요약이 실패하면 실행이 실패로 남는다 | 같은 검사 |
| 한도가 찬 실행의 종료 사건에 `quota exhausted (429)` 가 있다 | 같은 검사, `hermes/tests/contract/test_unselected_provider.py` |
| 실제 Claude 가 문맥 초과로 거절한 뒤 고른 모델이 요약하고 다시 답한다. 거절 글을 Hermes 가 문맥 초과로 나누는 것에 기댄다 | 실제 구독으로 한 번 돌린다. 문맥 한도가 작은 모델을 쓴다 |
| 기본 제공자를 요청보다 먼저 준비하는 순서가 없어졌다면 이 설정을 뺄 수 있다 | `gateway/run_turn_runner.py` 의 `_run_sync_scoped` |

### 보조 호출과 하위 에이전트의 provider

개인 구독 범주(Claude 구독)로 도는 실행의 보조 호출과 하위 에이전트가 다른 provider 나 Anthropic 직접 호출로 넘어가지 않는 근거다. 고정 버전(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)의 소스와 실측으로 확인했다. 결정은 [Claude 구독 설계](../../../docs/features/admin/claude-subscription/design.md) 의 "보조 호출과 하위 에이전트" 가 갖는다.

| 사실 | 근거 |
| --- | --- |
| 보조 호출은 실행의 provider 와 모델을 먼저 쓴다 | `agent/auxiliary_client.py` 의 `_resolve_auto_route` |
| 실패하면 보조 호출 설정의 `fallback_chain`, profile 의 `fallback_providers` 차례로 찾는다. profile 틀은 둘 다 비워 둔다 | 같은 파일의 `_ladder_provider_fallback` |
| 다른 로그인을 찾는 단계는 기본 provider 가 정해진 세션에서 거절한다 | 같은 파일의 `_discovery_chain_allowed`, `_try_payment_fallback` |
| `CLAUDE_CODE_OAUTH_TOKEN` 만으로는 Anthropic 직접 호출을 명시 설정으로 보지 않는다 | `hermes_cli/auth.py` 의 `_IMPLICIT_ENV_VARS` |
| 보조 provider 를 명시한 작업만 기본 모델로 넘어간다 | `_try_main_agent_model_fallback` |
| 사진 보조 호출은 실행 provider 로 만들지 못하면 다른 provider 를 찾는다. 그래서 토큰 쓰기와 실행 전에 사진 판정 둘을 부른다 | `_vision_auto_route`, `agent/vision_message_prep.py` 의 `_prepare_messages_for_non_vision_model` |
| profile `.env` 의 토큰은 Anthropic 직접 호출이 읽는다. 그래서 토큰을 읽을 수 있는 profile 의 공용 실행에서 그 provider 를 막는다 | `agent/anthropic_credentials.py` 의 `resolve_anthropic_token` |
| 위임 설정이 비면 하위 에이전트는 부모의 provider 와 모델을 이어받는다 | `agent/subagents/config.py` 의 `_resolve_delegation_credentials` |

**provider 플러그인의 실패가 실행 결과에 오는 모양.** 실패한 실행의 글은 `GET /v1/runs/{id}` 의 `output` 에 오고 `error` 는 비어 있다. 고정 provider 플러그인과 가짜 Claude Code CLI 로 잰 글이다. Control Plane 은 선언(`hermes/model-providers/<id>/provider.json`)의 `failures` 패턴으로 이 글을 나눈다.

| 경우 | `output` 에 드는 글 |
| --- | --- |
| 여유 비율에 닿아 막음. ask 와 stop 만 해당한다. 지금 선언은 notify 라 실측이 이 글을 만들지 않는다 | `Claude plan limit reached (resets at <UTC ISO 시각>): ...`. 플러그인 0.5.3 까지는 `The plan limit resets at <UTC ISO 시각>.` 이었고 패턴은 둘 다 읽는다 |
| 사용량을 알 수 없어 막음. ask 와 stop 만 해당한다. notify 는 이 조회로 거절하지 않는다 | `Could not check whether this Claude account is drawing paid extra usage ...` |
| 세션 한도 | `... rate-limited every one of 3 attempts ...` 와 `Provider said: HTTP 429: ...` |
| 결제 | `Billing or credits exhausted: HTTP 402: ...` |
| 인증 | `... rejected your sign-in ...` 와 `Provider said: HTTP 401: ...`. 플러그인이 로그인 없음만 알리면 `Claude Code isn't signed in ...` |
| 없는 모델(404) | Hermes 가 스스로 세 번 시도하고 약 10초 뒤 `... didn't answer after 3 attempts ...` 와 `Provider said: HTTP 404: Incomplete upstream response (first upstream attempt: status 404, ..., upstream said: model: <모델>): API Error: 400 HERMES_MODEL_ADMISSION_CONSUMED ...` 로 끝난다. 뒤의 400 은 플러그인이 Claude Code 의 재시도를 막은 응답이라 까닭이 아니다. 2026-12-24 에 로컬 스택에서 실제 Claude 로 세 번 쟀다. `run.py` 의 가짜 CLI 는 이 글을 만들지 못해 공식 문서의 글로 종류만 보고, 실제 글은 `test_dashboard_profile_api_model_providers.py` 가 본다 |
| Claude Code 버전이 낮아 못 쓰는 모델(400) | 실제 Claude 로는 재지 못했다. 가짜 Claude Code 가 공식 문서의 글을 내게 하면 `Provider said: Native API error: API Error: 400 Claude Code <버전> does not support this model; ...` 로 온다. 없는 모델은 같은 방법으로 잰 글과 실제 글이 달랐으므로 이 글도 실제와 다를 수 있다 |
| 과부하 | Hermes 가 스스로 다시 시도하고 약 5분 뒤 `... overloaded on all 3 attempts ...` 와 `HTTP 529: ...` |
| 실행을 시작하는 도중 provider 등록이 사라짐 | `OpenAI.__init__() got an unexpected keyword argument 'command'`. 연결 실패(`CONNECT_FAILED`)로 나눈다 |
| CLI 없음, profile 에 플러그인 없음 | `I couldn't connect to the AI model service, so this message wasn't processed. ...` 둘이 같은 글이다 |
| v0.23.6 이상에서 gateway 가 provider 를 모름(profile 에 플러그인 없음) | `Unknown provider 'claude-subscription-directsdk-experimental'. ...`. 연결 실패(`CONNECT_FAILED`)로 나눈다. 다른 provider 이름은 나누지 않는다 |
| 토큰 없는 profile(로그인 격리) | `isolate_profile_logins` 가 든 글 |

토큰 없는 profile 의 글은 쓸 수 없음(`UNAVAILABLE`)으로 나눈다. 데이터베이스에 토큰이 있는데 profile 에 아직 쓰이지 않은 경우라 다시 쓰기가 고친다.
`couldn't connect` 글은 Hermes 공통 `gateway.errors.no_credentials` 안내다. `gateway/run_turn_runner.py` 의 `_resolution_failure_reply` 가 provider 를 만들지 못한 실패를 원인과 상관없이 이 글로 바꾸므로, CLI 없음과 플러그인 없음 말고 다른 로그인 문제도 같은 글이다. 그래서 원인을 가리지 못한 연결 실패(`CONNECT_FAILED`)로 나누고 다시 쓰기와 관리자 알림을 연결하지 않는다.

지키는 검사는 셋이다. 틀 검사(`hermes/tests/test_claude_subscription_template.py`)가 넘김 설정이 빈 것을 본다. 계약 검사(`test_claude_subscription_routing_contract.py`)가 위 표의 함수와 상수를 본다. 실측(`hermes/tests/live/claude_subscription/run.py`)이 한도에 가까워도 요청을 보내고, 사용량 답이 없어도 요청을 보내고, 한도, 결제, 인증, 모델 거절, 쓸 수 없음의 글이 선언대로 나뉘고 실패 중 외부 요청이 없는 것, 위임 경로가 부모를 이어받는 것, 토큰을 쓴 profile 에서 공용 provider 의 압축 보조 호출이 공용 대역에 요청을 보내고 Anthropic 은 부르지 않는 것을 본다. gateway 의 공용 실행은 공용 대역이 실패하면 Hermes 가 몇 분 동안 스스로 다시 시도해 실측에 넣지 않는다. 위임은 가짜 CLI 로 위임 도구를 일으킬 수 없어 고정 Hermes 의 경로 함수(`agent/subagents/routes.py` 의 `resolve_task_routes`)를 직접 부른다. 과부하는 다시 시도 시간 때문에 실측에 넣지 않는다.

겹친 조회가 provider 등록을 지우는 동작([확장 지점](extension-points.md) 의 "겹친 조회가 provider 등록을 지운다")은 `hermes/tests/live/claude_subscription/registration.py` 로 따로 잰다. CI 에 연결하지 않았으므로 Hermes 를 올릴 때 직접 돌린다. 인자는 차례로 provider 플러그인 원본 폴더, 상황마다 반복할 횟수(기본 3), 겹칠 조회 수(기본 2, 4 를 권한다), 쉼표로 나눈 상황 이름(기본 전체)이다. gateway 를 다시 띄우는 상황(`restarted`)은 이름을 줄 때만 돌고, 반복 횟수만큼 다시 띄운다.

### 대시보드 plugin 이 기대는 내부 지점

`dashboard-profile-api` 는 공개 확장점이 아닌 Hermes 내부 지점에 기댄다.
감싸는 미들웨어, import 하는 내부 함수, session 저장소의 칸, 감싸는 대시보드 경로가 여기 해당한다.
목록은 [`hermes/tests/hermes_contract.py`](../../tests/hermes_contract.py) 가 갖고, 왜 공개 확장점으로 바꾸지 못하는지는 [ADR-088](../adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) 이 갖는다.

Hermes 를 올리기 전에 새 판의 tag 로 `node scripts/checks/check-hermes-contract.ts <tag>` 를 돌린다.
새 사건이 있으면 `HermesRunEventStream.WIRE_EVENTS`와 버전별 공유 wire를 함께 갱신한다.
실패한 항목을 plugin 에서 고치고, `HERMES_VERSION` 을 새 tag 로 바꾼 PR 의 CI 가 통과한 뒤 이미지를 올린다.
provider 플러그인을 다른 commit 으로 받으면 같은 파일의 `PROVIDER_PLUGIN_COMMIT` 을 바꾼다.
두 값은 배포 묶음의 `release.json` 에 들어가고, 운영 배포는 실행 중인 Hermes 와 다르면 멈춘다([ADR-20261201 / publish-images](../../../docs/adr/ADR-20261201-publish-images.md) 9절). 그래서 이 값을 바꾼 commit 은 운영 Hermes 를 올린 뒤에야 배포된다. 날짜를 운영 저장소와 맞춘다.

관리자 화면의 Claude 모델 목록은 대시보드가 도는 곳에 설치된 Claude Code CLI 의 `initialize` 답에서 온다. 기대는 칸은 `models[].value`, `resolvedModel`, `supportedEffortLevels` 와 `claude_code_version` 이다. 로그인하지 않은 답에는 계열마다 최신 모델만 있다(2.1.355 와 2.1.357 로 확인).
새 모델은 CLI 의 최소 버전이 있다. Opus 5.6 과 Sonnet 5.6 은 2.1.354 이상이어야 한다. `release.json` 은 CLI 버전을 담지 않으므로, 새 모델을 고르려면 운영 이미지의 CLI 를 올린다. CLI 를 올리면 `hermes/tests/claude_subscription_live/models.py` 가 답의 모양을 확인한다.

#### 바인딩 설치의 파일 복원과 소유 기록 복구

바인딩 설치는 `config.yaml` 다음에 `.fos-connectors.json`을 교체한다.
각 파일은 원자적으로 교체하지만 파일 묶음은 원자적이지 않다.
일반 예외에서는 교체 직후 실패한 파일을 포함해 이번 요청이 쓴 값만 역순으로 복원하며, 복원 하나가 실패해도 나머지를 계속 처리한다.
외부에서 바꾼 값은 복원으로 덮어쓰지 않는다. 프로세스 강제 종료와 지속적인 디스크 오류까지 복원을 보장하지 않는다.
재설치는 기존 소유 기록이 있고 현재 서버 설정이 이번 요청의 새 정의와 정확히 같으며 기록과의 차이가 `tools.exclude`뿐이면 기록을 복구한다.
이 복구는 `restart_required: true`로 답한다. 설정 파일이 이미 새 정의여도 살아 있는 연결은 옛 정의일 수 있다.
기록이 없거나 다른 서버 설정이 달라진 경우는 409로 남긴다.

#### MCP 설정 맞추기와 스킬 색인 캐시 키

바인딩 설치가 재시작 없이 반영되는 것은 두 내부 동작에 기댄다([ADR-20261204 / connector-apply](../../../docs/adr/ADR-20261204-connector-apply.md)).

- 공유 gateway 의 housekeeping 에 MCP 설정 맞추기 작업이 있고, 그 작업이 profile 마다 `reconcile_mcp_servers_with_config` 를 부른다
- 스킬 색인 캐시 키에 `skills.disabled` 에서 읽은 이름이 들어 있다. plugin 이 바꾼 색인 표식이 그 profile 의 색인을 새로 만들게 한다

[`hermes/tests/hermes_contract.py`](../../tests/hermes_contract.py) 의 `LIVE_RELOAD` 가 이 지점을 선언하고, `HermesSourceTest.test_live_reload_points` 가 소스에서 확인한다.
실패하면 붙인 플러그인이 재시작 전까지 보이지 않는데 Control Plane 은 반영됐다고 판정할 수 있다. ADR 의 판정을 다시 본다.

### 금융 prepare와 실행 전용 전달

대시보드의 prepare 본문은 `{profile,hermes_tool,args}`다.
서비스 인증·profile 검사와 매번 지원 확인을 거쳐 manifest의 준비 도구 하나만 호출한다.
MCP 입력은 `{v:1,tool,args}`이며 tool은 접두사를 뺀 금융 도구 이름이다.
실제 목록에 같은 등록 이름이 하나이고 준비 도구의 `read_only_hint`가 참이어야 한다.
준비 결과는 `{v:1,executionArgs,summary}`이며 크기·strict 타입·표시 값은
[플러그인 정책](../../../docs/features/connectors/connector-policy/flow.md)의 저장 검증 계약을 따른다.
일반 verify/options는 빈 args를 유지한다.

금융 execute 본문은 기존 세 칸에 `execution`을 추가한다.
execution은 `{v:1,protocol,ticket,argsJson,argsSha256}`이고 protocol은 `approval-claim-v2`이다. 사람 화면에서 멈춘 승인을 이어 갈 때만 `resume: {tab, step}` 을 더한다(탭은 영문자와 숫자 128자까지, 단계는 `[a-z][a-z0-9_]{0,31}`). 나눈 주문서 채우기의 첫 호출은 탭 없이 `resume: {step}` 이다. 그 밖의 칸이나 모양이면 409 다. 서명 도메인 `fos-approval-claim-v1` 은 ticket 형식이 같아 그대로 둔다.
argsJson은 저장 원문 그대로이며 해시와 SDK 인자의 키·값·타입·추가 키를 모두 대조한다.
ticket의 payload 14키와 MICROS·최대 60초 계약을 읽고 실제 인증과 현재 권한은 claim이 판정한다.
실행 자식만 `FOS_APPROVAL_TICKET`, `FOS_APPROVAL_ARGS_JSON`, `FOS_APPROVAL_CLAIM_URL`을 받고, 이어 가기면 `FOS_APPROVAL_RESUME_JSON`(`{"tab","step"}`)도 받는다([browser-cowork 설계](../../../docs/features/browser/browser-cowork/design.md) "PR4 이어 가기").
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
Python mcp 2.3.0과 TypeScript SDK 1.32.2 stdio 왕복을 합성 입력으로 검사한다.
세 operation은 기존 call·execute의 동시 실행 한도를 공유한다. 전체 왕복은 compile과 status가 5초, start가 60초다.
start 자식에만 authorize 주소 `FOS_CONTENT_SAVE_AUTHORIZE_URL`을 넣는다. 기존 `FOS_CONNECTOR_EXECUTIONS_BASE_URL` 접두사에 고정 내부 경로를 붙인 값이며 요청·manifest·profile이 주소를 정하지 못한다.
start·status 입력은 strict stamp와 profileHash를 자식 생성 전에 대조한다. 결과는 같은 stamp와 jobId를 돌려준 정해진 칸만 넘긴다.
worker의 고정 오류 code(`invalid_input`, `not_found`, `start_unknown`, `unavailable`)는 isError 결과의 text 하나로 오며, plugin은 이 모양만 `ok:true` 결과의 `{"error": code}`로 넘긴다. 그 밖의 isError와 깨진 결과는 본문 없는 503이다.
adapter 자체는 오류 원문·인자·결과·ticket을 로그에 넣지 않으며 자식 stderr를 버린다. HTTP 오류 응답에도 본문을 넣지 않는다.
세 operation의 Python MCP SDK 진단은 아래 계약에 따라 본문 없이 남긴다.
입력, 출력 byte cap과 기존 renderer의 첨부 검사, golden 계약, stamp 칸과 job 결과 칸은 [원고 기능](../../../docs/features/chat/content-draft/flow.md#private-snapshot-내부-transport)이 갖는다.

모델 호출 오류 때 요청 원문이 진단 파일에 남을 수 있다. 그 위험과 추적은 [본문 없는 요청 진단](runs-api.md#본문-없는-요청-진단)이 갖는다.
배포 뒤 실제 Hermes 왕복은 [원고 기능](../../../docs/features/chat/content-draft/flow.md#배포-뒤-원격-확인)의 확인 순서를 따른다.
최초 원고 MCP 생성과 실제 네이버 접근은 이 전달 경계의 범위 밖이다.

### private snapshot SDK 진단

`connector_diagnostics.py`의 내부 API는 `ensure_snapshot_diagnostics()`와 `snapshot_diagnostics_scope()`다.
설치된 SDK(`mcp`, `mcp_types`)의 로거를 모두 찾아 가린다. 이름을 고정하지 않으므로 SDK 가 로거를 늘리거나 바꿔도 보호가 이어지고, SDK 버전이 올랐다는 까닭만으로 기능이 멈추지 않는다.
찾는 것은 이름이 `mcp`, `mcp_types` 패키지로 시작하는 로거와 그 패키지 모듈의 최상위 변수에 있는 로거뿐이다. 클래스 속성이나 함수 안에서 다른 이름으로 만든 로거는 찾지 못한다. 그래서 아래 표식 테스트가 필수다.
본문이 남지 않는지는 고정 Hermes 가 쓰는 SDK 로 표식을 흘려 CI 에서 확인한다. 그 버전은 `hermes/tests/hermes_contract.py` 의 `MCP_SDK_VERSION` 이고, Hermes 의 고정이나 CI 가 설치하는 버전과 다르면 테스트가 실패한다.

Filter와 그 ContextVar는 프로세스 수명 동안 logger 객체에 남기고 profile reload에서도 재사용한다.
매 호출은 같은 정책과 첫 filter 부착 상태를 확인한 뒤 SDK task를 만든다.
처음 붙일 때 다른 filter 가 이미 있으면 맨 앞에 넣는다. 먼저 있던 filter(원격 플러그인 호출이 붙인 것 등)는 본문을 지운 record 만 본다.
붙인 뒤에 우리 filter 가 빠지거나 그 앞에 다른 filter 가 끼어든 경우, 다른 정책, SDK 모듈에서 로거를 찾지 못한 경우는 자식 생성 전 고정 unavailable 503으로 끝난다.
profile 관리 API 전체를 닫거나 unload에서 Filter를 제거하지 않는다.
나중에 import 된 SDK 모듈의 로거는 다음 호출에서 더한다.

scope는 stdio와 ClientSession context 전체 및 취소 뒤 정리를 감싼다.
SDK child task는 ContextVar를 상속하며 호출 task는 정리 뒤 token을 reset한다.
scope 안에서 msg, args, exc_info, exc_text, stack_info와 cached message를 제거한다.
원문을 format하거나 예외의 str/repr를 호출하지 않고 `mcp diagnostic body omitted`만 기록한다.
logger 이름, severity, record 수와 정상 RPC 결과는 유지한다.
로거마다 붙인 Filter이므로 direct·ancestor handler에 모두 적용되며 다른 logger와 scope 밖 로그는 그대로다.
부모 logger Filter만으로는 descendant record를 보호하지 못한다.

Hermes 를 올려 `MCP_SDK_VERSION` 이 바뀌면 CI 의 설치 버전도 함께 바꾸고 표식 테스트를 통과시킨다.
필수 회귀는 `test_connector_diagnostics.py`와 `test_connector_diagnostics_transport.py`가 갖는다.

이 보장은 compile SDK 진단에 한정된다.
Filter 전에 본문을 저장하는 record factory, logging 자체의 실패를 출력하는 custom handler와 framework 예외는 별도 정책이 필요하다.
이미 열린 gateway task, trajectory·session 저장과 공개 A1 request_dump writer도 보호 완료로 판정하지 않는다.

### 표준 출력 로그

v0.23.2 소스로 확인했다. gateway 는 `-v` 수만큼 root 에 표준 오류 `StreamHandler` 하나를 단다(없으면 WARNING, `-v` 는 INFO, `-q` 는 handler 없음). 형식은 `%(asctime)s %(levelname)s %(name)s: %(message)s` 의 가리기 formatter 다.
profile 의 `logs/` 파일은 대기열 뒤의 파일 handler 가 쓰고 root 에 직접 붙은 StreamHandler 와 따로다.
record factory 가 모든 record 에 `hermes_home` 을 담는다. multiplex gateway 가 파일을 profile 마다 나누는 근거와 같다.
INFO 로 대화 내용을 찍는 로거가 있다. 사용자 글 앞 80자(`agent.turn_context`), 실패한 도구 결과 앞 200자(`agent.tool_executor`), 예약 작업 지시(`cron.scheduler`), 그림 설명(`tools.image_generation_tool`), 웹 검색어(`tools.web_tools`, `plugins.web` 의 제공자), 읽은 페이지 주소(`tools.web_result_cache`), MCP 서버가 사용자에게 입력을 요청하는 글 앞 200자(`tools.mcp_tool`, v0.23.6 부터 `tools.mcp.client`)가 그 예다.
fos-ctx 가 이 지점에 기대는 방식은 [fos-ctx README](../../plugins/fos-ctx/README.md) 의 "표준 출력 로그", Hermes 를 올릴 때 다시 볼 지점은 `hermes_contract.py` 의 `STDOUT_LOG_*` 가 갖는다.

### 플러그인 정책이 기대는 계약

Hermes 를 올릴 때 아래가 그대로인지 본다. 하나라도 달라지면 플러그인 도구의 판정이 비켜 갈 수 있다.
계약의 내용은 [도구 hook 과 승인](tool-hooks.md) 에 있다.

| 계약 | 달라지면 |
| --- | --- |
| MCP 도구의 등록 이름 규칙(`mcp_prefixed_tool_name`) | 대시보드 plugin 의 `_hermes_tool_name` 을 같은 규칙으로 고친다. 다르면 hook 이 도구를 대응 파일에서 찾지 못해 모두 막는다 |
| 글이 있는 `block` 이 MCP 요청을 막는다 | hook 으로 강제할 수 없다. wrapper 가 필요하다 |
| 중계 도구 `tool_call` 이 hook 에 안쪽 등록 이름을 준다 | 중계 도구를 플러그인을 설치한 profile 에서 막는다 |
| `mcp_servers.<서버>.tools.exclude` | `approval: always` 인 도구가 모델에게 보인다. 호출은 여전히 Control Plane 이 거절한다 |
| `PluginContext.call_mcp` 가 `mcp_allowlist` 없는 서버를 부르지 못한다 | plugin 의 직접 호출이 판정 없이 나간다 |
| `transform_tool_result` hook 은 처음 돌려준 글이 결과를 바꾸고, hook 이 실패하면 원래 결과가 가며, 판정이 막은 호출에는 닿지 않는다 | 바인딩 profile 의 플러그인 결과가 `<external-data>` 없이 들어가거나, 판정이 막은 안내 글까지 외부 글로 감싸져 모델이 승인을 기다리라는 안내를 따르지 않을 수 있다. 결과 hook 이 도는 자리를 다시 확인하고 `fos-ctx` 를 고친다 |
| [`web_search` 와 `web_extract` 의 결과 모양](settings-api.md#웹-도구의-결과) | `fos-ctx` 가 결과에서 주소를 뽑지 못해 비서가 찾은 사진을 그림에 쓰지 못한다. 오류는 나지 않는다. `hermes/tests/contract/test_found_links_contract.py` 가 먼저 실패한다. `found_links.py` 의 뽑기를 새 모양에 맞춘다 |
| 막은 호출의 글도 `<untrusted_tool_result>` 로 감싸고 `<external-data>` 는 붙지 않는다 | 공통 실행 지침의 "`<external-data>` 밖의 `[승인 대기]` 는 판정" 설명이 틀린다. 감싸기가 빠지면 지침만 낡고, 막은 글에도 `<external-data>` 가 붙으면 모델이 승인 대기를 판정으로 알아보지 못한다. 지침과 `fos-ctx` 를 함께 고친다 |
