# Phase 03. 시나리오 관리자 API

**Execution profile**: standard

## 목표

관리자가 시나리오 목록을 읽고, 하나를 골라 시작하고, 실행 목록과 단계별 결과를 읽는다. 다른 실행이 슬롯을 쥐었으면 진행 중이라고 알린다.

**범위 외**: 화면(phase 04), 예약 실행과 알림(PR5).

## 컨텍스트

**요구사항**: REQ5, REQ6, REQ8

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md`, `docs/features/admin/agent-quality/design.md`

- 관리자 API 는 `QualityAdminController` 아래 둔다. 모든 메서드는 `currentUser.requireAdmin()` 으로 시작한다. 묶음 평가의 `EvalService.start`, `list`, `get` 의 모양(202 새로 시작, 200 이미 도는 줄, 커서 쪽 넘기기, 그룹 확인)을 따른다.
- 결과 링크의 대화는 이미 있는 `GET /api/v1/admin/quality/conversations/{publicId}/messages` 가 평가 사용자의 대화만 연다. 실행 트리도 `GET /executions/{id}/tree` 가 평가 사용자 것만 연다. 새 열람 경로를 만들지 않는다.
- 요청 본문은 시나리오 id 하나만 받는다. 사용자, profile, 대상 주소, 계정을 받지 않는다(설계의 "실행과 결과").

## 의도 메모

- 같은 그룹의 도는 시나리오가 있으면 그 줄을 200 으로 돌려준다. 다른 그룹의 실행이나 같은 그룹의 묶음 평가가 슬롯을 쥐었으면 409 `QUALITY_RUN_BUSY` 이고 그 줄은 응답에 넣지 않는다. 화면은 이 코드로 진행 중인 평가가 있다고 안내한다.
- 응답에는 대화 번호(`conversationId`)와 정리 상태(`cleaned`, `isolatedAt`)를 넣지 않는다. 공개 번호(`conversationPublicId`)만 넣는다.

## 작업 항목

### 1. 오류 코드

`ErrorCode` 에 `QUALITY_SCENARIO_UNKNOWN`(400)과 `QUALITY_SCENARIO_RUN_NOT_FOUND`(404)를 더한다.

### 2. `ScenarioService`

- `definitions(admin)`: id, 제목, 버전, 단계 수, 자동 실행 대상 여부.
- `start(admin, scenarioId)`: 평가 사용자가 없으면 `EVALUATION_USER_MISSING`, 기본 에이전트가 없으면 `EVALUATION_USER_NOT_READY`, 모르는 id 면 `QUALITY_SCENARIO_UNKNOWN` 이다. `EvalCleaner.recleanFinished` 를 먼저 부른다. 마감은 `단계 수 x (stepTimeoutMinutes + TurnDriver.STOP_GRACE)` 에 `slotCleanupTimeout` 을 더한다. `ScenarioRuns.open` 이 새 줄을 만들면 `ScenarioRunner.launch` 를 부른다.
- `list(admin, cursor)`, `get(admin, publicId)`: 그룹과 `kind=SCENARIO` 를 확인한다. 아니면 `QUALITY_SCENARIO_RUN_NOT_FOUND`.

### 3. 응답 모양 `ScenarioRunView`, `ScenarioPage`, `ScenarioDefinitionView`

`ScenarioRunView`: `publicId`, `scenarioId`, `version`, `title`, `status`, `trigger`, `startedAt`, `finishedAt`, `elapsedMs`, `interrupted`(단계에 `INTERRUPTED` 가 있음), `steps`. 단계는 `id`, `action`, `status`, `reason`, `expected`, `observed`, `startedAt`, `finishedAt`, `conversationPublicId` 다.

### 4. `QualityAdminController`

| 메서드 | 경로 | 응답 |
| --- | --- | --- |
| GET | `/api/v1/admin/quality/scenarios` | 정의 목록 |
| POST | `/api/v1/admin/quality/scenario-runs` | 본문 `{scenario}`. 새로 시작 202, 이미 도는 같은 그룹 시나리오 200 |
| GET | `/api/v1/admin/quality/scenario-runs` | 최근 순 한 쪽, `cursor` |
| GET | `/api/v1/admin/quality/scenario-runs/{publicId}` | 실행 하나 |

`QualityAdminDtos` 에 `StartScenarioRequest(@NotBlank @Pattern("[a-z0-9][a-z0-9-]{0,63}") String scenario)` 를 더한다.

### 5. `ScenarioApiTest`(신규, `@BackendIntegrationTest`)

실제 DB 와 `StubHermesRunsClient` 로 본다. 실행기가 끝나기를 `TrackingBackgroundTasks.awaitIdle` 로 기다린다. 스텁의 기본 답은 할 일 제안을 띄우지 않는다. 평가 사용자의 기본 에이전트는 `TestPrimaryAgents.ensure` 로 등록한다. 뜻 판정 경로는 phase 02 의 대역 테스트가 본다.

- `MEMBER` 는 목록, 시작, 실행 목록, 상세가 모두 403 이고 줄이 생기지 않는다. 다른 그룹 관리자는 상세가 404 다.
- 평가 사용자 없음 409, 모르는 시나리오 400.
- `follow-up-card` 를 시작하면 202 이고, 실행기가 끝난 뒤 상세에 단계가 정의 순서(`ask`, `accept`, `recall`)대로 있다. 스텁이 할 일 제안을 띄우지 않으므로 `ask` 는 `FAILED`(`CARD_MISMATCH`), 뒤 두 단계는 `NOT_RUN`, 줄은 `FAILED` 다. 응답에 `conversationId"` 와 `cleaned` 가 없다. 줄은 비우기를 끝내 슬롯을 놓았다.
- 같은 그룹의 RUNNING 시나리오가 슬롯을 쥐었으면 200 과 그 줄, 같은 그룹의 RUNNING 평가가 쥐었으면 409 `QUALITY_RUN_BUSY` 이고 그 줄이 응답에 없다.
- 끊긴 실행의 표시: `INTERRUPTED` 단계가 있는 끝난 줄의 상세에서 `interrupted` 가 참이다. 복구 동작 자체는 phase 02 의 `EvalCleanerTest` 가 본다.
- 같은 그룹의 RUNNING 시나리오가 슬롯을 쥐었으면 묶음 평가 시작은 409 `QUALITY_RUN_BUSY` 다(같은 테스트에서 본다).
- 통합 테스트에서 대화를 열기 전에 실행기가 멈추면 단계가 모두 미실행으로만 남아 까닭이 보이지 않았다. `ScenarioRunner` 가 그때 첫 단계를 `ERROR`(`RUN_FAILED`)로 적고 `ScenarioRunnerTest` 가 본다.
- 마감이 지난 RUNNING 시나리오가 슬롯을 쥐었으면 새 시작이 202 다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.admin.quality.ScenarioApiTest' --tests 'com.bifos.assistant.admin.quality.EvalApiTest' --tests 'com.bifos.assistant.quality.application.ScenarioRunnerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioService.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ScenarioRunView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ScenarioPage.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/ScenarioDefinitionView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/StartedScenario.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/ScenarioApiTest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` | 수정 (대화를 열기 전에 멈추면 첫 단계를 실행 오류로 적는다) |
| `backend/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 (API, 정의 파일, 단계 상태) |
