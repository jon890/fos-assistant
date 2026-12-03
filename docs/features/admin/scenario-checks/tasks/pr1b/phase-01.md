# Phase 01. 시나리오 정의와 결과 모양, 실행 마감

**Execution profile**: standard

## 목표

시나리오 정의 파일을 읽고, `quality_run` 에 시나리오 종류와 결과 JSON, 실행 마감을 더한다. 마감이 지난 채 RUNNING 으로 남은 실행은 다음 시작이나 하루 정리가 끝내고 슬롯을 놓는다.

**범위 외**: 시나리오를 실제로 돌리는 실행기(phase 02), 관리자 API(phase 03), 화면(phase 04).

## 컨텍스트

**요구사항**: REQ5, REQ8

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md`, `backend/docs/adr/ADR-20261203-quality-run-slot.md`

- 실행 슬롯은 `QualityRunSlot` 이 공통 시작 잠금 아래 트랜잭션으로 쥐고 놓는다. 지금 `isolateIfExpired` 는 끝난 줄만 보고 `evalResult()` 를 불러 `EVAL` 만 다룬다.
- 묶음 평가 줄은 `QualityRun.startEval` 과 `EvalResult` 를 쓴다. 시나리오도 같은 표에 `kind=SCENARIO` 로 둔다. 결과 JSON 은 설계가 분리하라고 했으므로 `ScenarioResult` 를 새로 둔다.
- `kind` 는 `VARCHAR(32)` 이고 CHECK 제약이 없어 새 값에 마이그레이션이 필요 없다. 실행 마감만 새 컬럼이다.
- 묶음 파일을 읽는 `EvalBundles` 의 방식(`PathMatchingResourcePatternResolver`, 파일 이름이 id)을 따른다.

## 의도 메모

- 마감을 결과 JSON 이 아니라 컬럼에 둔다. `EVAL` 과 `SCENARIO` 가 같은 판정을 쓰고, 옛 줄은 NULL 이라 지금처럼 마감 없이 둔다.
- 시나리오 폴더는 설정 값으로 두지 않는다. `QualityProperties` 생성자를 바꾸면 그 레코드를 만드는 기존 테스트가 모두 바뀐다.
- 정의 파일은 임의 URL 이나 명령을 받지 않는다. 지원하는 행동은 `send` 와 `press` 뿐이다(설계의 "정의와 단계 판정").

## 작업 항목

### 1. `backend/src/main/resources/db/migration/V20261201234833__quality_run_deadline.sql`

`ALTER TABLE quality_run ADD COLUMN deadline_at DATETIME(6) NULL COMMENT ...`. 예약 번호는 `orch queue reserve` 로 받았다.

### 2. 도메인

- `QualityRunKind` 에 `SCENARIO` 를 더한다.
- `ScenarioDefinition` 레코드: `id`, `title`, `version`, `stable`, `environment`(지금은 `chat`), `stepTimeoutMinutes`(없으면 5), `steps`. 단계 `Step(id, send, press, expect)`. `send` 와 `press` 가운데 하나만 있다. `Press(card, value)`, `Expect(card, cardStatus, meaning)`. 카드 종류는 지금 `follow-up`(단추 `accept`, `reject`) 하나다. 승인 카드는 PR2 가 더한다. 종류별 단추 목록은 이 레코드의 상수가 갖는다.
- `ScenarioStepStatus`: `NOT_RUN`, `RUNNING`, `PASSED`, `FAILED`(제품이 기대와 다름), `TIMED_OUT`, `ERROR`(판정 실패, 준비 실패), `INTERRUPTED`(재기동이나 마감으로 끊김).
- `ScenarioResult` 레코드: `scenarioId`, `version`, `title`, `environment`, `steps`, `cleaned`, `isolatedAt`. 단계 `StepResult(id, action, status, reason, expected, observed, startedAt, finishedAt, conversationId, conversationPublicId)`. `expected` 와 `observed` 는 짧은 요약 문자열 목록이다. `started(definition)` 은 모든 단계를 `NOT_RUN` 으로 둔다. `withStep`, `withSteps(UnaryOperator)`, `markCleaned`, `markIsolated`, `conversationIds()` 를 둔다. 읽기와 쓰기는 `EvalResult` 처럼 `JsonMapper` 로 한다.
- `QualityRun`: `deadlineAt` 컬럼, `startScenario(groupId, trigger, requestedBy, ScenarioResult, deadline, now)`, `scenarioResult()`, `recordScenario(result, modelCalls)`, `replaceScenario(result)`. `startEval` 의 시그니처는 그대로 두고, 마감은 `limitUntil(deadline)` 으로 따로 적는다. 기존 호출부와 테스트를 바꾸지 않으려는 것이다. 종류를 가리지 않는 `cleaned()`, `markCleaned()`, `markIsolated(now)`, `pastDeadline(now)` 와, 마감이 지난 RUNNING 줄을 끝내는 `expire(now)` 를 둔다. `expire` 는 RUNNING 단계나 문항을 `INTERRUPTED` 로 닫고 `FAILED` 로 끝낸다.

### 3. `ScenarioDefinitions`(`quality.infra`, 정의 파일을 읽는 저장소)

`classpath*:quality/scenarios/*.json` 을 읽어 id 순으로 둔다. 파일 이름과 `id` 가 다르거나, 단계가 비었거나, 한 단계에 `send` 와 `press` 가 함께 있거나 둘 다 없거나, 모르는 카드 종류나 단추면 기동을 멈춘다. `all()`, `find(id)`.

### 4. 첫 시나리오 `backend/src/main/resources/quality/scenarios/follow-up-card.json`

할 일 제안 카드가 뜨는 말을 보내고(`expect.card=follow-up`), `accept` 를 누른 뒤(`cardStatus=OPEN`), 이어 물어 그 할 일을 말하는지(`meaning`) 본다. `stable=false`.

### 5. 슬롯 마감 판정

- `QualityRunSlot.isolateIfExpired` 는 종류를 가리지 않는다. 끝난 줄은 지금처럼 정리 기한으로 격리한다. RUNNING 줄은 `pastDeadline` 이면 `expire` 하고 격리 시각을 적고 슬롯을 놓는다. 경고 로그를 남긴다.
- `EvalRuns.open` 은 마감을 받아 새 줄에 `limitUntil` 로 적는다. `EvalService.start` 는 고른 묶음마다 `문항 수 x (문항 상한 + TurnDriver.STOP_GRACE)` 를 더하고 `slotCleanupTimeout` 을 한 번 더해 마감을 정한다.
- `EvalRuns.uncleaned` 와 `EvalCleaner.recleanFinished`, `sweep` 은 이 phase 에서 바꾸지 않는다. 시나리오 정리는 phase 02 가 더한다.

### 6. 테스트

- `QualityRunTest`: 시나리오 줄 만들기와 결과 읽기, `expire` 가 RUNNING 단계를 `INTERRUPTED` 로 닫고 `FAILED` 로 끝내는지, 마감이 없는 줄은 `pastDeadline` 이 거짓인지.
- `ScenarioDefinitionsTest`(신규): 저장소의 시나리오 파일이 모두 읽히고, 잘못된 정의(두 행동, 모르는 단추)는 예외인지.
- `EvalApiTest`: 마감이 지난 같은 그룹의 RUNNING 평가가 슬롯을 쥐었으면 새 시작이 202 로 새 줄을 만들고, 앞 줄은 `FAILED` 와 격리 시각을 갖는지. 마감 전이면 지금처럼 200 인지.
- `EvalCleanerTest`: `EvalRuns.open(...)` 에 마감 인자(null)를 더한다. `EvalRunnerTest` 는 고치지 않고 회귀로만 다시 돌린다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.quality.domain.QualityRunTest' --tests 'com.bifos.assistant.quality.infra.ScenarioDefinitionsTest' --tests 'com.bifos.assistant.quality.application.EvalCleanerTest' --tests 'com.bifos.assistant.quality.application.EvalRunnerTest' --tests 'com.bifos.assistant.admin.quality.EvalApiTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234833__quality_run_deadline.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/type/QualityRunKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/type/ScenarioStepStatus.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/ScenarioDefinition.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/ScenarioResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/QualityRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/infra/ScenarioDefinitions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalService.java` | 수정 |
| `backend/src/main/resources/quality/scenarios/follow-up-card.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/domain/QualityRunTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/infra/ScenarioDefinitionsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/EvalApiTest.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 (`deadline_at` 컬럼과 `SCENARIO` 결과 모양) |
