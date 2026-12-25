# 새 Claude 모델을 코드 PR 없이 고르기 기술 설계

스펙은 [`spec.md`](spec.md) 다. 코드 대조 기준은 2026-12-23 의 main(`c03153bb9`)이다.

## 지금 구조

| 하는 일 | 코드 | 새 모델이 나오면 |
| --- | --- | --- |
| 모델과 강도의 목록 | `hermes/model-providers/claude-subscription/provider.json` 의 `models` | 고친다 |
| 목록을 내는 API | `hermes/plugins/dashboard-profile-api/model_providers.py` 가 `GET /api/model-providers` 로 낸다. Control Plane 의 `ModelProviderDeclarations` 가 30초 간격으로 다시 읽는다 | 그대로다 |
| 저장할 때 확인 | `GroupModelSettingService` 가 바뀐 칸만 선언의 모델과 강도에 있는지 본다 | 그대로다 |
| 저장 | `ModelSettingStore` 가 `group_setting` 의 `MODEL` JSON 에 쓴다 | 그대로다 |
| 옛 이름 변환 | `ModelSettingStore` 의 `CLAUDE_ALIASES` 가 읽을 때 5.5 를 5.6 으로 바꾼다 | 고친다 |
| 실행 | `ModelCategoryChoices.personal` 이 저장된 이름을 그대로 넘긴다. 목록에 있는지 다시 보지 않는다. provider 플러그인은 다른 회사의 모델 이름만 거절하고 나머지는 Claude Code 에 넘긴다 | 그대로다 |
| 사진 지원 표시 | `model_provider_credentials.py` 가 선언의 모델마다 profile 설정에 `supports_vision` 을 쓴다 | 선언을 따라간다 |
| Claude Code 버전 | 로컬 이미지는 `infra/local/hermes.Dockerfile` 의 `CLAUDE_CODE_VERSION`, 운영 이미지는 비공개 운영 저장소가 갖는다 | 둘 다 고친다 |

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1, REQ4 | 대시보드 plugin 이 Claude Code 에 목록을 묻고 결과를 메모리에 둔다. 아래 "목록 읽기" |
| REQ2, REQ6 | 단계표 JSON 에 추가한 이름을 두고, 강도가 빈 칸을 허용한다. 아래 "데이터" 와 "저장할 때 확인" |
| REQ3 | 선언의 `failures` 에 모델 거절 종류를 추가한다. 아래 "모델 거절" |
| REQ5, REQ7, REQ10 | 저장값을 목록에 맞춰 바꾸지 않는다. 옛 이름 변환을 없앤다. 아래 "옛 이름 변환" |
| REQ8 | Control Plane 이 모델 id 로 표시 이름을 만들어 단계 응답에 넣는다. 아래 "표시 이름" |
| REQ9 | 버전을 Dependabot 이 읽는 파일로 옮긴다. 아래 "버전 올림 PR" |

## 바꿀 모듈

### 목록 읽기 (Hermes 대시보드 plugin)

- 선언의 `models` 를 `modelSource: "claude-code"` 로 바꾸고, 새 파일 `claude_code_models.py` 가 목록을 읽는다.
- 설치된 `claude` 를 stream-json 입출력으로 띄워 `initialize` 제어 요청 하나만 보내고 입력을 닫는다. 사용자 메시지를 보내지 않으므로 모델 요청이 없다.
- 빈 임시 설정 폴더를 쓰고, 토큰과 Anthropic 주소를 정하는 환경 변수를 뺀다. 도구, 설정 파일, MCP 서버, 세션 저장을 끈다. 제한 시간은 10초다.
- 답의 `resolvedModel` 을 id 로 쓴다. `default` 행은 버리고 같은 id 는 하나로 합친다. id 끝의 `[1m]` 은 뗀다. provider 플러그인이 아는 모델에는 스스로 다시 붙인다.
- 강도는 `supportedEffortLevels` 가운데 Control Plane 이 아는 값만 둔다. 칸이 없으면 빈 목록이다.
- 결과는 실행 파일의 실제 경로와 수정 시각을 열쇠로 메모리에 둔다. 실패하면 마지막 결과를 계속 내고 1분 뒤 요청부터 다시 읽는다. 읽기는 요청을 막지 않게 따로 돌리고 동시에 하나만 띄운다.
- 목록이 아직 없는 요청은 최대 2초 기다린 뒤 가진 목록으로 답한다. 답이 비거나 모양이 다르면 읽기 실패로 보고 종류만 로그에 남긴다. 목록이 없다고 선언 전체를 빼지 않는다. 빼면 이미 정한 단계의 실행까지 막힌다.

대시보드가 도는 곳에서 `claude` 를 실행할 수 있어야 한다. 로컬 이미지는 이 조건을 만족하고, 운영 이미지는 PR2 를 머지하기 전에 코디네이터가 확인한다.

### 저장할 때 확인 (Control Plane)

`GroupModelSettingService` 는 바뀐 칸의 모델이 자동 목록이나 추가한 이름에 있는지 본다.

| 모델 | 받는 강도 |
| --- | --- |
| 자동 목록에 있고 강도 목록이 있다 | 그 목록의 값 |
| 자동 목록에 있고 강도 목록이 비었다 | 빈 값 |
| 직접 추가했다 | Control Plane 이 아는 모든 강도와 빈 값 |

추가하는 이름은 선언의 `modelIdPattern` 으로 확인한다. Claude 의 값은 `^claude-[a-z0-9]+(-[a-z0-9]+)*$` 다. 서비스 이름을 Control Plane 코드에 적지 않으려고 선언에 둔다.
길이는 지금의 모델 이름 상한을 따르고, 범주 하나에 20개까지 받는다.
선언에 이 값이 없으면 추가를 거절한다. 선언에 넣는 작업은 PR2 가 맡으므로 직접 추가는 PR2 를 배포한 뒤부터 된다.

추가한 이름이 하나라도 있으면 범주를 빼지 않는다. 지금은 범주를 끄고 단계를 모두 비우면 범주를 설정에서 빼는데, 그대로 두면 추가한 이름도 함께 사라진다.

### 사진 지원 표시

지금은 선언의 모든 모델에 표시한다. 목록이 자동으로 바뀌고 직접 추가도 생기므로, Control Plane 이 토큰을 쓰는 요청에 단계가 쓰는 모델 id 를 `models` 로 함께 보낸다.
plugin 은 받은 id 와 자동 목록을 합쳐 표시한다. 목록을 읽지 못한 동안에는 앞서 표시한 모델을 지우지 않는다. 직접 추가한 모델은 PR2 를 배포한 뒤부터 사진 지원이 표시된다.

지금 plugin 은 모르는 칸이 든 토큰 요청을 거절한다. 그래서 `models` 는 받는 plugin 을 먼저 배포한 뒤에 보낸다.

- PR2 가 `models` 를 선택 칸으로 받고, 같은 배포에서 선언에 `modelsRead` 를 넣는다.
- 보내는 코드는 PR1 에 있다. 선언에 `modelsRead` 가 있을 때만 `models` 를 보내므로, PR2 를 배포하기 전에는 지금과 같은 네 칸만 보낸다. plugin 을 되돌려도 같다.

 관리자가 단계를 저장하면 `ProviderCredentialReflector` 의 맞추기를 바로 한 번 돌린다. 기다리면 최대 10분 동안 새 모델에 사진을 보낼 수 없다.

### 모델 거절

- 실패 종류 `MODEL_REJECTED` 를 추가한다. 대화에는 선언의 안내 글을 보이고, 관리자에게 모델 이름과 단계를 알린다. 같은 모델의 알림은 하루 한 번만 보낸다.
- 없는 모델(404)과 Claude Code 버전이 낮은 경우(400)를 이 종류로 나눈다. 로컬 스택에서 없는 모델을 실제 Claude 로 돌리니 `Provider said: HTTP 404: ... (first upstream attempt: status 404, ..., upstream said: model: <모델>)` 이 왔다. 버전이 낮은 경우는 가짜 Claude Code 로만 측정했다. 선언의 패턴은 `first upstream attempt: status 404[^)]*upstream said: model:|There's an issue with the selected model|does not support this model` 이다. PR2 는 이 패턴으로 관리자 알림까지 실제 Claude 로 확인한다. 측정한 글은 [Hermes 계약 목록](../../../../hermes/docs/contract/upgrade.md) 이 갖는다.
- Control Plane 은 다시 시도하거나 다른 모델로 넘기지 않는다. Hermes 는 스스로 같은 모델로 세 번까지 시도한 뒤 실패로 끝낸다.

### 옛 이름 변환

`CLAUDE_ALIASES` 를 없앤다. 남겨 두면 직접 추가한 `claude-opus-5-5` 가 5.6 으로 바뀐다.
없애기 전에 저장된 `MODEL` JSON 의 별칭과 5.5 이름을 지금 변환 결과로 한 번 고쳐 쓰는 마이그레이션을 같은 PR 에 둔다. 그러지 않으면 배포 뒤 옛 저장값이 5.5 로 돌아간다.

### 표시 이름

PR2 가 선언에 넣는 `modelNamePrefix`(`claude-`)를 떼고 첫 낱말의 첫 글자를 대문자로 쓴 뒤 숫자를 점으로 연결한다. 끝의 여덟 자리 날짜는 뺀다.
`claude-sonnet-5-6` 은 "Sonnet 5.6", `claude-haiku-4-5-20251001` 은 "Haiku 4.5" 다. 이 모양이 아니면 id 를 그대로 쓴다.
선언에 이 값이 없는 동안에는 선언에 적힌 이름을 쓰고, 목록에 없는 모델은 id 를 쓴다.
Claude Code 의 `displayName` 은 로그인하지 않으면 "Sonnet" 처럼 버전이 빠지고, 목록에서 사라진 모델에는 없어서 쓰지 않는다.

### 버전 올림 PR

- 로컬 이미지의 버전을 `infra/local/claude-code/package.json` 의 의존성으로 옮기고 Dockerfile 이 그 값을 읽는다. 지금의 Dockerfile `ARG` 는 Dependabot 이 npm 패키지 버전으로 보지 않는다.
- `.github/dependabot.yml` 에 그 폴더를 주간으로 추가한다. Dependabot 의 PR 은 일반 PR 처럼 CI 가 돈다. 워크플로가 기본 토큰으로 연 PR 은 CI 를 시작하지 못해 쓰지 않는다.
- CI 는 고정된 버전을 설치해 로그인 없이 목록을 읽고, 모델이 하나 이상이고 id 와 강도의 모양이 맞는지 본다. 읽은 모델 이름은 실행 요약에 적는다.
- 운영 이미지의 버전은 비공개 운영 저장소에 같은 설정을 둬야 올라간다. 그 작업은 코디네이터가 그 저장소에 요청한다. 이 저장소의 PR 만 머지하면 운영 목록은 바뀌지 않는다.

## 데이터

새 테이블과 컬럼은 없다. `group_setting` 의 `MODEL` JSON 만 바뀐다.

| 칸 | 바뀌는 것 | 까닭 |
| --- | --- | --- |
| `personal.<선언 id>.addedModels` | 추가한 모델 id 의 목록. 없으면 빈 목록으로 읽는다. 비어 있지 않으면 범주를 빼지 않는다 | 단계에서 빼거나 범주를 꺼도 후보로 남아야 한다 |
| `personal.<선언 id>.tiers[].reasoningEffort` | 모델이 있어도 null 일 수 있다 | 강도를 받지 않는 모델이 있다 |

JSON 버전은 2 를 유지한다. 옛 서버로 되돌리면 모르는 칸을 무시하고 읽고, 그 서버에서 저장하면 추가한 이름은 사라지지만 단계의 값은 남는다. PR1 의 테스트가 이 두 모양을 옛 형식의 해석으로 읽어 확인한다.

## API 계약

`contracts/control-plane/` 를 먼저 고친다. 늘리는 경로는 이름 하나를 더하고 빼는 `PATCH` 하나다.

| 자리 | 변경 |
| --- | --- |
| `admin/model.yaml` 의 `PersonalCategoryView` | `modelsRead`(이번에 읽었는가), `runtimeVersion`(읽은 Claude Code 버전, nullable), `addedModels` 를 추가한다 |
| `admin/model.yaml` 의 `Model` | `source`(`LISTED`, `ADDED`)를 추가한다. `efforts` 는 빌 수 있다 |
| `admin/model.yaml` 의 `PATCH /api/v1/admin/model-tiers/personal/{categoryId}/added-models` | `change`(`ADD`, `REMOVE`)와 `model` 을 받아 저장된 목록에서 이름 하나만 더하거나 뺀다. 단계표 저장은 `addedModels` 를 받지 않고 저장된 이름을 그대로 둔다. 화면이 앞서 읽은 단계표를 다시 저장하지 않아 그사이의 다른 저장이 남는다 |
| `common/model-tier.yaml` 의 `Tier` | `modelLabel`(nullable)을 추가한다 |
| 대시보드 `GET /api/model-providers` | `models` 의 모양은 그대로 두고 `modelsRead`, `runtimeVersion`, `modelIdPattern`, `modelNamePrefix` 를 추가한다 |
| 대시보드 `PUT /api/model-provider-credentials` | 선택 칸 `models` 를 추가한다. 받는 plugin 을 먼저 배포한다(위 "사진 지원 표시") |

지금 Control Plane 은 `models` 나 `efforts` 가 빈 선언을 받지 않는다(`HttpHermesModelProviderClient`). 모르는 실패 종류는 그 항목만 버린다. 그래서 선언의 새 값은 받는 Control Plane 을 먼저 배포하고 plugin 을 나중에 바꾼다([rule-66](../../../code-rules/rule-66.md)). 토큰 요청의 `models` 만 순서가 반대다.

## 실패 처리

| 경우 | 동작 |
| --- | --- |
| Claude Code 가 없거나 시간이 넘거나 답의 모양이 다르다 | 마지막 목록을 낸다. 없으면 빈 목록과 `modelsRead: false` 다 |
| 대시보드에 연결하지 못한다 | 지금처럼 Control Plane 이 마지막으로 읽은 선언을 쓴다 |
| 저장된 모델이 목록에 없다 | 실행하고 화면에만 표시한다 |
| Claude 가 모델을 거절한다 | `MODEL_REJECTED` 로 끝낸다 |
| 가격표에 새 모델이 없다 | 지금처럼 금액을 비운다. 실행은 막지 않는다 |
| provider 플러그인이 새 모델을 아직 모른다 | 실행은 되지만 문맥 크기를 100만 토큰으로 늘리지 못할 수 있다. 플러그인을 올리면 풀린다 |

## 검증 방법

| 대상 | 방법 |
| --- | --- |
| 목록 읽기 | 녹화한 답으로 단위 테스트를 한다. 빈 답, 시간 초과, 모르는 강도, 강도 없는 모델, 중복 id 를 본다 |
| 실제 CLI | CI 가 고정 버전을 로그인 없이 실행한다(REQ9) |
| 저장과 되돌리기 | `ModelSettingStore`, `GroupModelSettingService` 테스트. 직접 추가, 쓰는 이름의 삭제 거절, 강도 없음, 목록에 없는 값 유지, 마이그레이션 전후를 본다. 꺼진 빈 범주에 이름만 추가하고 다시 읽어 남는지도 본다 |
| 토큰 요청의 `models` | 선언에 `modelsRead` 가 없으면 네 칸만, 있으면 단계의 모델도 보내는지 Control Plane 테스트로 본다. PR2 는 `models` 가 있는 요청과 없는 요청을 모두 받는지 본다 |
| 모델 거절 | `hermes/tests/live/claude_subscription/run.py` 의 가짜 CLI 에 404 와 400 을 추가해 안내 종류를 본다 |
| 화면 | 관리자 모델 화면과 모델 단추의 브라우저 테스트를 데스크톱과 모바일에서 돌린다 |
| 로컬 실제 검증 | 바꿀 흐름의 칸마다 로컬 스택에서 돌린다. Claude Code 2.1.352 와 2.1.355 를 바꿔 끼워 REQ1 과 REQ7 을, 없는 모델 이름으로 REQ3 을 본다. LLM 이 판단하는 칸이 없어 세 번 반복하는 조건은 해당하지 않는다 |

## PR 나누기와 순서

| 순서 | PR | 담는 것 | 앞서 필요한 것 |
| --- | --- | --- | --- |
| 1 | backend | 계약, 직접 추가, 빈 강도와 빈 목록 받기, 표시 이름, 모델 거절 종류, 옛 이름 변환 제거와 마이그레이션. 토큰 요청에 `models` 를 보내는 코드(선언에 `modelsRead` 가 있을 때만) | 없음(흐름은 2026-12-23 에 승인받았다) |
| 2 | hermes | Claude Code 에서 목록 읽기, 선언의 `models` 제거, 선언에 `modelIdPattern` 과 `modelNamePrefix` 추가, 토큰 요청의 `models` 받기와 사진 지원 표시의 대상 변경, 실패 패턴, CI 의 실제 CLI 확인. 선언에서 Sonnet 을 찾는 `infra/local/model-account/personal-subscription.ts` 도 새 목록을 읽게 고친다 | PR1 배포, 운영 이미지 조건 확인 |
| 3 | web | 직접 추가와 삭제, 목록 상태 안내, "강도 없음", 표시 이름 | PR1 과 PR2 배포. 이름 형식과 표시 이름, 사진 지원이 PR2 의 선언과 plugin 에서 온다 |
| 4 | infra | 버전 파일 이동과 Dependabot 설정 | PR2 의 CI 확인 |

배포 순서는 PR1, PR2, PR3 이다. PR3 의 구현은 PR1 의 계약으로 먼저 시작해도 된다. 운영 저장소의 자동 PR 은 PR4 와 같은 때에 그 저장소에서 연다.
PR1 은 `위험:마이그레이션` 과 `위험:Hermes연동`, PR2 는 `위험:Hermes연동`, PR4 는 `위험:배포설정` 라벨 대상이다.

## 기술 결정

| ID | 결정 | 버린 대안과 까닭 |
| --- | --- | --- |
| DECISION1 | plugin 이 CLI 의 `initialize` 답을 직접 읽는다 | Agent SDK 를 설치하면 같은 값을 얻지만 이미지에 의존성이 하나 늘고, SDK 가 함께 가져온 CLI 와 실행에 쓰는 CLI 가 달라질 수 있다 |
| DECISION2 | profile 의 Hermes 모델 목록을 쓰지 않는다 | provider 플러그인도 같은 방법으로 목록을 내지만 로그인한 계정마다 다르고, 강도가 없으며, 고정된 옛 모델을 덧붙인다 |
| DECISION3 | 추가한 이름을 기존 JSON 에 둔다 | 새 테이블은 그룹 설정 한 줄에 딸린 짧은 목록에 비해 크다. 테이블을 늘리지 않는다는 사용자 결정(2026-11-01)도 따른다 |
| DECISION4 | 배포 묶음의 `release.json` 에 Claude Code 버전을 넣지 않는다 | 넣고 비교하면 두 저장소의 버전이 같아질 때까지 배포가 멈춘다. 버전이 달라도 목록은 설치된 것을 따라간다 |

표시 규칙은 [ADR-20261119 / tier-model-names](../../../adr/ADR-20261119-tier-model-names.md) 의 2026-12-23 개정이 갖는다. 구현할 때 [Hermes 계약](../../../../hermes/docs/contract/upgrade.md) 의 버전 절을 고친다.
