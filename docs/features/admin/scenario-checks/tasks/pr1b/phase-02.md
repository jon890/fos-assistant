# Phase 02. 시나리오 실행기와 실행별 정리

**Execution profile**: standard

## 목표

시나리오 한 번을 평가 전용 사용자의 새 대화로 끝까지 돌리고, 단계마다 기대와 관측을 적고, 실행이 만든 것을 실행 단위로 정리한다. 재기동으로 끊긴 실행은 중단과 미실행으로 남긴다.

**범위 외**: 관리자 API 와 시작 경로(phase 03), 화면(phase 04), 모델 호출 집계(PR1c).

## 컨텍스트

**요구사항**: REQ1, REQ6, REQ8

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md`, `docs/features/admin/agent-quality/design.md`

- `EvalRunner` 가 문항을 보내고 승인 카드를 누르는 순서를 따른다. 보내기와 기다리기는 `TurnDriver.send`, `settle`, `waitUntil`, `stopConversation` 을, 관측은 `DeployCheckObserver.observe`, `roots`, `delegationSettled`, `modelCalls` 를 그대로 쓴다.
- 할 일 제안 카드는 `FollowUpService.accept` 와 `reject` 로 누른다. 웹의 `FollowUpController.accept`, `reject` 가 부르는 서비스와 같다. 승인 카드 누르기는 PR2 로 미뤘다.
- 할 일 제안은 `FollowUpService.list(user)` 의 `FollowUpSnapshot` 가운데 `conversationId` 가 그 대화이고 `status=PROPOSED` 이며 단계 시작 뒤 생긴 줄이다.
- 정리는 `EvalCleaner.rejectPending`, `cleanQuestion`, `DeployCheckCleaner.dropConversation` 을 대화 번호로 부른다.
- 문장 뜻 판정은 도구를 쓰지 않는 단발 모델 호출이다. `StarterSuggestionService.generate` 처럼 평가 사용자의 기본 에이전트로 `ExecutionRecorder.startDetached`, `AgentRuntimes.of(target).submit`, `awaitCompletion`, `complete` 또는 `fail` 을 부른다. 실행 줄은 실패해도 남긴다.

## 의도 메모

- 마지막 답이 맞아도 앞 단계가 실패하면 뒤 단계는 보내지 않고 `NOT_RUN` 으로 남긴다(설계의 "정의와 단계 판정").
- 판정 모델의 응답이 없거나 형식이 틀리면 `ERROR` 다. 제품 실패(`FAILED`)와 섞지 않는다.
- 카드를 자동으로 다시 누르지 않는다. 외부 쓰기나 카드 선택은 재시도하지 않는다(설계의 "실패와 일관성").
- 마감으로 줄을 끝내는 쪽(`QualityRunSlot.isolateIfExpired`)과 살아 있는 실행기가 같은 줄을 덮어쓰지 않게, 시나리오와 평가의 단계와 문항 기록은 공통 시작 잠금 안에서 줄이 RUNNING 일 때만 적는다(rule-68). `QualityRun` 에는 `@Version` 이 없고 Hibernate 는 모든 칸을 다시 쓴다.
- 판정 입력에는 기대 의미와 그 단계 답만 넣는다. 결과 JSON 에는 답 본문을 넣지 않고 판정의 짧은 근거만 넣는다.

## 작업 항목

### 1. `ScenarioRuns`

`EvalRuns` 와 같은 자리에서 시나리오 줄의 쓰기를 맡는다.

- `open(evaluationUserId, definition, deadline, requestedBy)`: `QualityRunSlot.underLock` 안에서 슬롯 주인을 본다. 같은 그룹의 RUNNING `SCENARIO` 면 그 줄을 돌려주고(`created=false`), 아니면 `isolateIfExpired` 를 부르고 실패하면 `QUALITY_RUN_BUSY` 다. 새 줄은 `startScenario` 와 `occupySlot` 이다. 반환은 `OpenedEval` 과 같은 모양의 `OpenedScenario(run, created)`.
- `record(runId, StepResult, modelCalls)`: `underLock` 안에서 줄이 RUNNING 이면 단계 결과를 바꿔 적고 참을, 이미 끝났으면 쓰지 않고 거짓을 돌려준다. 실행기는 거짓이면 남은 단계를 멈추고 정리만 한다.
- `EvalRuns.record` 도 같은 이유로 `underLock` 안에서 줄이 RUNNING 일 때만 적는다. 끝난 줄이면 지금처럼 예외를 던져 `EvalRunner.run` 이 멈춘다.
- `finish(runId, cleaned)`: 이미 끝난 줄이면 상태와 단계는 그대로 두고 비우기 끝남만 반영한다. 도는 줄이면 RUNNING 단계를 `ERROR` 로 닫고, 모든 단계가 `PASSED` 면 `PASSED`, 아니면 `FAILED` 로 끝낸다. `cleaned` 면 같은 트랜잭션에서 비우기 끝남과 슬롯 반납을 적는다.
- `markCleaned(runId)`, `uncleaned()`, `dropLinks(runId, removed)`.
- `interruptRunning()`: `ApplicationReadyEvent` 순서 0 에서 RUNNING `SCENARIO` 줄의 RUNNING 단계를 `INTERRUPTED` 로 닫고 `FAILED` 로 끝낸다. 시도하지 않은 단계는 `NOT_RUN` 그대로다. 슬롯은 쥔 채 둔다.

### 2. `ScenarioMeaningJudge`

`judge(evaluation, expectedMeaning, answer)` 는 `Verdict(match, reason)` 을 돌려준다. 입력 첫 줄은 표지 `[시나리오 의미 판정]` 이고, 기대 의미와 답을 주고 `{"match": true|false, "reason": "..."}` 한 줄 JSON 만 답하라고 한다. 도구를 쓰지 말라고 지시한다. 실행이 실패했거나 JSON 을 읽지 못하면 `JudgeFailed` 예외다. 근거는 120자로 자른다.

### 3. `ScenarioRunner`

`launch(runId, evaluationUserId, definition)` 은 `BackgroundTasks.start` 로 `run` 을 돌린다. `run` 은 이렇게 한다.

1. `EvalCleaner.recleanFinished` 로 지난 실행을 먼저 비운다. 평가 사용자의 기본 에이전트로 새 대화 하나를 연다.
2. 단계마다 `RUNNING` 과 대화 번호를 먼저 적는다. 마감은 단계 시작 시각에 `stepTimeoutMinutes` 를 더한 값과 줄 마감 가운데 이른 쪽이다.
3. `send` 단계: `TurnDriver.send` 로 보낸다. `TIMED_OUT` 이면 `TIMED_OUT`, `BUSY` 나 `REJECTED` 면 `ERROR` 다. 끝나면 위임까지 가라앉기를 기다린다. 이 단계에 새로 뜬 카드를 모은다.
4. `press` 단계: 앞 단계에서 본 할 일 제안 카드를 고른다. 없거나 이미 `PROPOSED` 가 아니거나 그 종류에 없는 단추면 누르지 않고 `FAILED`(까닭 `CARD_MISMATCH`)다. 맞으면 서비스로 누르고 `EvalRunner.CARD_FOLLOW_UP_GRACE` 동안 다음 turn 을 기다린 뒤 가라앉기를 기다린다.
5. 기대 확인: `expect.card` 는 이 단계에 그 종류 카드가 떴는지, `expect.cardStatus` 는 누른 카드의 지금 상태가 그 값인지(다르면 `CARD_MISMATCH`, 마지막 답과 무관하게 실패), `expect.meaning` 은 이 단계의 마지막 답을 판정기에 넘긴다. 답이 없으면 `FAILED`(까닭 `NO_ANSWER`), 뜻이 다르면 `FAILED`(까닭 `MEANING`), 판정 실패면 `ERROR`(까닭 `JUDGE_FAILED`)다. `expected` 와 `observed` 에 비교한 값을 짧게 남긴다(예: `card=follow-up`, `status=OPEN`, 판정 근거).
6. 단계가 `PASSED` 가 아니면 멈춘다. 예외는 그 단계를 `ERROR`(까닭 `RUN_FAILED`)로 적고 멈춘다.
7. 끝나면 대화의 기다리는 카드를 거절로 닫고 가라앉기를 기다린 뒤 `cleanQuestion(evaluation, conversationId, run.startedAt(), null)` 으로 비운다. 시각 구간은 대화 칸이 빈 위임 자식의 예약 작업에만 쓰이고, 배포 뒤 확인의 고정 지시문은 이미 제외된다. 슬롯이 묶음 평가와 겹치지 않게 하므로 PR1b 는 이 구간 밖의 제외 규칙을 더하지 않는다. 통과한 실행은 대화를 지우고 링크를 비운다. 실패한 실행은 대화를 30일 남긴다. `ScenarioRuns.finish(runId, cleaned)` 로 끝낸다.

### 4. 정리 경로에 시나리오를 더한다

- `EvalCleaner.recleanFinished` 는 `ScenarioRuns.uncleaned()` 도 돌며 결과의 `conversationIds()` 를 비운다(`cleanQuestion(user, id, run.startedAt(), run.finishedAt())`, 끝은 줄이 끝난 시각). 다 비우면 `ScenarioRuns.markCleaned`.
- `EvalCleaner.sweep` 은 보관 기간이 지난 `SCENARIO` 줄의 대화를 지우고 `ScenarioRuns.dropLinks` 로 링크를 비운다.

### 5. 테스트

- `ScenarioRunnerTest`(신규): `EvalRunnerTest` 처럼 대역으로 본다. 정상 통과(보내기, 카드 확인, 누르기, 이어 묻기), 카드 오선택(누른 뒤 상태가 기대와 달라 그 단계 `FAILED`, 마지막 답이 기대와 같아도 실패이고 뒤 단계 `NOT_RUN`), 앞 단계에 카드가 없을 때 누르지 않음, 같은 의미의 다른 표현이 판정 통과, 시간 초과는 `TIMED_OUT` 과 뒤 단계 `NOT_RUN`, 판정 실패는 `ERROR`, 할 일 카드를 `FollowUpService.accept` 로 누르는지.
- `ScenarioMeaningJudgeTest`(신규): JSON 답을 읽고, 실행 실패와 형식 오류는 `JudgeFailed`, 실행 줄을 실패로도 남기는지.
- `EvalCleanerTest`(실제 DB): 시나리오 줄의 대화를 다시 비우고 비우기 끝남과 슬롯 반납을 적는지. `ScenarioRuns.interruptRunning` 이 RUNNING 단계를 `INTERRUPTED`, 시도하지 않은 단계를 `NOT_RUN` 으로 두고 줄을 `FAILED` 로 끝내며 슬롯을 쥔 채 두는지. 마감으로 끝낸 줄에 실행기가 늦게 `record` 와 `finish` 를 불러도 `INTERRUPTED` 와 `FAILED` 가 그대로이고 `record` 가 거짓인지.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.quality.application.ScenarioRunnerTest' --tests 'com.bifos.assistant.quality.application.ScenarioMeaningJudgeTest' --tests 'com.bifos.assistant.quality.application.EvalCleanerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioMeaningJudge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/dto/OpenedScenario.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalCleaner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/application/ScenarioMeaningJudgeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` | 수정 |
