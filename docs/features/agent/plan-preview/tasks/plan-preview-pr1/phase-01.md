# Phase 01. 시작 전 계획의 저장과 상태

**Execution profile**: standard

## 목표

하위 작업 줄(`delegated_subtask`)이 시작 전 계획을 담을 수 있게 상태 두 값과 칸 셋, 계획 JSON 값, 조건부 update 를 더한다. 뒤 phase 가 이 위에서 계획을 만들고 접는다.

**범위 외**: 계획을 만드는 서비스와 도구(phase 02, 03), 카드 응답(phase 04), 시작 요청과 시작 전이(PR1-2).

## 컨텍스트

**요구사항**: REQ1, REQ9

**근거 문서**: `docs/features/agent/plan-preview/design.md` 의 "계획 저장", "기한", "접기", `backend/docs/data-schema.md` 의 `delegated_subtask`

- 상태 칸은 `@Enumerated(EnumType.STRING)` 이고 `updatable = false` 다. 상태와 시각은 `DelegatedSubtaskRepository` 의 조건부 update 로만 바꾼다(rule-68). 같은 방식을 따른다.
- 모델이 쓴 글은 `SubtaskTexts` 가 `text_key_id` 로 감싼다. 계획 JSON 도 같은 key 로 감싸고 AAD 는 `delegated_subtask:<id>:work_plan_text:user:<user_id>` 다.
- JSON 값은 `orchestration/domain/AskContent.java` 처럼 도메인 record 로 두고, 직렬화는 application 이 `JsonMapper` 로 한다.
- 파일 길이 상한 500줄(rule-44): `Subtasks.java`(492), `SubtaskScheduler.java`(496), `WorkDelegations.java`(499)는 이 phase 에서 고치지 않는다.
- 조건부 update 는 `clearAutomatically = true` 라 부른 뒤 앞서 읽은 엔티티가 떨어져 나간다. 일괄 update 를 먼저 하고 엔티티를 다시 읽어 바꾸는 순서를 지킨다.
- 저장소의 `@Modifying` 쿼리는 트랜잭션 안에서만 부른다(`Subtasks.locked` 나 `TransactionTemplate`).

## 의도 메모

- 상태 칸 주석을 고치려고 `MODIFY COLUMN` 을 쓰지 않는다. 값의 뜻은 `data-schema.md` 가 갖는다.
- `UNSTARTED` 는 끝 상태다(`terminal()` 참). 접을 때 `ended_at`, `work_finished_at` 을 함께 적어 일의 마무리(`settleWorkLocked`)와 결과 답 사건을 거치지 않는다.
- "시작 중" 은 저장 상태가 아니라 `PLANNED` 이고 `start_requested_at` 이 있는 줄이다. 이 PR 은 그 칸을 읽기만 하고 적는 곳은 PR1-2 다.

## 작업 항목

### 1. 마이그레이션 `V20261206142737__delegated_subtask_plan.sql`

`orch queue reserve` 로 받은 번호다. `delegated_subtask` 에 `work_plan_text TEXT NULL`, `planned_at DATETIME(6) NULL`, `start_requested_at DATETIME(6) NULL` 을 더하고 칸마다 한국어 COMMENT 를 단다. 인덱스는 더하지 않는다.

### 2. `SubtaskStatus` 와 엔티티

- `SubtaskStatus` 에 `PLANNED`(계획만 보인 줄, 끝 상태 아님)와 `UNSTARTED`(시작하지 않고 접음, 끝 상태)를 더한다.
- `DelegatedSubtask` 에 세 칸을 더한다. `work_plan_text` 는 엔티티 저장으로 바꾸는 칸(고치기가 다시 감싼다), 두 시각은 `updatable = false` 다. 저장하기 전의 새 줄을 계획 줄로 바꾸는 `planned(String json, Instant now)`(상태 `PLANNED`, `planned_at`, 계획 JSON), 계획 JSON 을 평문으로 바꾸는 `replanText(String json)`, 감싼 글을 적는 `sealPlan(String sealed)` 를 둔다. 계획 줄은 처음부터 `PLANNED` 로 저장해 `WAITING` 으로 보이는 틈이 없고, `SubtaskTexts.seal` 을 한 번만 부른다.
- 새 상태 때문에 컴파일이 깨지는 `switch` 를 고친다. `WorkCardState.line` 은 `PLANNED` 를 `QUEUED`, `UNSTARTED` 를 `STOPPED` 로, `ConnectorBrowserTurnHolders.subtaskState` 는 둘 다 `GONE` 으로 둔다(계획 카드는 phase 04 가 따로 그린다).

### 3. 도메인 `orchestration/domain/WorkPlan.java`

record `WorkPlan(int v, List<Question> questions, List<String> known, List<Step> steps, boolean loginCheck, String conditions)`. `Question(key, label, chips)`, `Step(summary)`.
상수: 질문 3개, 칩 1~6개와 칩마다 40자, 단계 설명 80자, 질문 key 40자와 label 40자, `known` 6개와 항목마다 100자, 기한 `TTL = 24시간`.
`problems(int stepCount)` 는 어긴 곳을 칸 이름으로 돌려준다(`AskContent.problems` 와 같은 꼴). `expiresAt(Instant plannedAt, Instant startRequestedAt)` 는 시작 요청이 있으면 그 시각, 없으면 계획 시각에 `TTL` 을 더한다. `expired(plannedAt, startRequestedAt, now)` 는 `now` 가 그 시각과 같거나 뒤면 참이다. 카드, 고치기, 훑기의 `<= cutoff` 가 모두 이 경계를 쓴다.

### 4. `DelegatedSubtaskRepository` 조건부 update

| 메서드 | 조건과 바꾸는 칸 |
| --- | --- |
| `replan(workId, now)` | `status = 'PLANNED' and start_requested_at is null` 인 그 일의 줄에 `planned_at = now` |
| `foldPlan(workId, now)` | `status = 'PLANNED'` 인 그 일의 줄을 `UNSTARTED` 로, `updated_at`, `ended_at`, `work_finished_at` 을 `now` 로 |
| `expirePlans(userId, cutoff, now)` | `status = 'PLANNED'` 이고 (`start_requested_at is null and planned_at <= cutoff` 또는 `start_requested_at <= cutoff`) 인 줄을 `foldPlan` 과 같이 바꾼다 |
| `deletePlanned(ids)` | `status = 'PLANNED'` 인 그 줄을 지운다 |

### 5. `SubtaskTexts`

`seal` 이 `work_plan_text` 가 있으면 같은 key 로 감싼다. `plan(DelegatedSubtask)` 는 계획 JSON 평문을 주고 없거나 풀지 못하면 빈 값이다.

### 6. `backend/docs/data-schema.md`

`delegated_subtask` 절에 두 상태, 세 칸, 계획 JSON 의 암호화(AAD)를 적는다.

### 7. 테스트

- `backend/core/src/test/java/com/bifos/assistant/orchestration/domain/WorkPlanTest.java`: 질문 4개, 칩 7개, 긴 칩과 설명, 단계 수와 설명 수가 다르면 `problems` 가 칸 이름을 준다. 기한 계산이 시작 요청 유무에 따라 다르다.
- `backend/app/src/test/java/com/bifos/assistant/orchestration/WorkPlanRowsTest.java`: `planned` 로 저장한 줄은 차례 정하기(`SubtaskScheduler.schedule`)와 훑기(`sweepOnce`)가 지나도 `PLANNED` 이고 실행 줄이 없다. `foldPlan` 은 `PLANNED` 만 접고 끝난 일로 적는다. `expirePlans` 는 기한이 지난 줄만 접고 시작 요청 뒤 24시간이 안 된 줄은 두며, 접힌 일은 `findUsersWithOpenWork` 에서 빠진다. 암호화가 켜진 테스트 환경에서 계획 JSON 이 감싸져 저장되고 `SubtaskTexts.plan` 으로 풀린다.

## 검증

```bash
cd backend && java -version 2>&1 | head -1
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.orchestration.domain.WorkPlanTest' :app:test --tests 'com.bifos.assistant.orchestration.WorkPlanRowsTest' --tests 'com.bifos.assistant.orchestration.WorkDelegationsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142737__delegated_subtask_plan.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/type/SubtaskStatus.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/WorkPlan.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/infra/SubtaskTexts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorBrowserTurnHolders.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/orchestration/domain/WorkPlanTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/WorkPlanRowsTest.java` | 신규 |
