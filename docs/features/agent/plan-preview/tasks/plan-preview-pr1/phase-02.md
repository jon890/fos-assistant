# Phase 02. 계획 만들기와 고치기, 지키는 검사, 접기와 기한

**Execution profile**: standard

## 목표

비서가 넘긴 단계 목록을 시작하지 않는 계획(`PLANNED` 줄)으로 저장하고, 같은 일 번호로 고치고, 그만두기와 기한으로 접는다. 지금 길(더하기, `replaces`, 그만두기)이 계획을 시작시키거나 반쯤 바꾸지 못하게 한다.

**범위 외**: MCP 인자 해석과 도구 설명(phase 03), 카드 응답(phase 04), 시작 API 와 `agent_plan_start`(PR1-2).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ8, REQ9, REQ10, REQ13, REQ16, REQ17

**근거 문서**: `docs/features/agent/plan-preview/design.md` 의 "계획 만들기", "계획 고치기", "계획을 지키는 검사", "기한", "열린 계획", "접기", "비서가 직접 하던 일", "사람이 없는 실행"

- `orchestration/application` 은 클래스 수 상한(30, rule-75)에 닿아 있다. 새 서비스는 `orchestration.plan.application` 에 둔다. `mcp.browser.application` 처럼 하위 패키지를 두는 선례를 따른다.
- `WorkDelegations.java`(499줄), `SubtaskScheduler.java`(496줄), `Subtasks.java`(492줄)는 상한 500줄에 닿아 있다. 더하는 줄만큼 기존 코드를 옮겨 상한 안에 둔다.
- 줄 저장은 `Subtasks.insertRows` 를, 사용자 잠금 안 트랜잭션은 `Subtasks.locked` 를 쓴다(`WorkDelegations.edit` 와 같다). 두 메서드를 public 으로 열고, `insertRows` 에 마지막 인자 `String planJson` 을 더한다. 값이 있으면 줄마다 `DelegatedSubtask.planned` 로 바꾼 뒤 저장하고 `seal` 은 지금처럼 한 번만 부른다. 지금 호출(`Subtasks.insert`, `WorkDelegations.edit`)은 null 을 넘긴다.
- 줄 수를 맞추려고 `Subtasks.requireOrdered` 를 `WorkStepOrder` 로 옮긴다. `WorkDelegations` 의 `orderOf`, `requireTexts`, `blank`, `length` 도 함께 옮긴다.
- 설정은 생성자에서 읽어 두지 않고 `LiveProperties<DelegationProperties>.current()` 로 부를 때마다 읽는다. 테스트는 `@OverrideProperties` 로 켠다(`@TestPropertySource` 는 rule-17 이 막는다).
- 판정은 사용자 잠금 안에서 최신 줄로 한다(rule-68).

## 의도 메모

- 계획 만들기는 `WorkDelegations.create` 를 거치지 않고 새 서비스 `WorkPlanDrafts` 가 맡는다. `WorkDelegations` 는 499줄이라 넘기기 한 줄도 넣기 어렵고, 계획은 차례 정하기와 기다림을 부르지 않아 길이 다르다. 같은 검사(키, `after`, 순환, 8개)는 `WorkDelegations` 에서 값 record `WorkStepOrder`(application.dto)로 옮겨 둘이 함께 쓴다.
- 일을 만드는 실행(`WorkDelegations.kindOf == WORK`)만 계획을 받는다. 예약 작업, 먼저 살펴보기, 위임의 자식은 지금처럼 거절된다(REQ10). 하위 작업 안이면 "하위 작업 안에서는 계획 없이 맡은 일을 한다" 로 거절한다.
- 고치기는 `seq` 로 맞춰 남는 줄은 고치고(`DelegatedSubtask.rewrite`, 에이전트는 `changeAgent`), 모자라면 계획 JSON 을 넘긴 `insertRows` 로 더하고, 넘치면 지운다(`deletePlanned`). 첫 줄은 지우지 않는다. 모든 줄의 계획 JSON 과 `planned_at` 을 새로 적는다. 같은 고침 요청은 첫 줄의 `edit_keys` 로 알아본다.
- 단계의 순서는 `after` 를 따른 위상 순서이고, 그 순서의 i 번째 단계가 `seq = i` 줄이 된다. 그래서 앞 단계는 늘 작은 `seq` 이고 고치기에서 남는 줄의 `depends_on` 이 지울 줄이나 뒤 줄을 가리키지 않는다.

## 작업 항목

### 1. `WorkStepOrder`(application.dto)로 검사 옮기기

`WorkDelegations` 의 `orderOf`, `requireTexts`, `blank`, `length` 를 record `WorkStepOrder(List<Integer> order, String problem)` 의 정적 메서드로 옮긴다. 에이전트 코드가 빈 단계를 받을지는 인자로 정한다. `WorkDelegations` 는 `problem` 이 있으면 지금과 같은 글로 `INVALID_STEPS` 거절한다. 동작은 같다.

### 2. `WorkDelegations` 의 지키는 검사

`targetOf` 와 `edit` 의 잠금 안 검사에서 일의 줄이 `PLANNED` 이면 새 거절 `PLAN_NOT_STARTED` 로 "시작하지 않은 계획이다. preview: true 와 work_id 로 단계 목록 전체를 다시 준다" 를 준다. `WorkCreated.Refusal` 에 `PLAN_NOT_STARTED` 와 `PLAN_CLOSED` 를 더한다.

### 3. `Subtasks.stop` 이 계획을 접기

그 일의 줄에 `PLANNED` 가 있으면 줄 하나만 그만두지 않고 `foldPlan` 으로 일 전체를 접고, 접은 줄 번호를 돌려준다. 실행이 없어 멈출 실행은 없다. 줄 그만두기 API, 일 그만두기 API, `agent_stop` 의 `subtask_id`, 맡긴 답의 중지(`stopWorksOfStoppedAnswers`)가 모두 이 길을 지난다.

### 4. `SubtaskScheduler.sweepOnce` 의 기한 정리

사용자마다 훑을 때 `store.locked(userId, now -> subtasks.expirePlans(userId, now.minus(WorkPlan.TTL), now))` 를 부른다. `@Modifying` 쿼리라 트랜잭션 밖에서 부르면 예외가 나 그 사용자의 훑기 전체가 건너뛰어지므로 반드시 `locked` 안에서 부른다. 사용자 잠금이라 고치기와도 겹치지 않는다.

### 5. `DelegationProperties.planPreview`

`@DefaultValue("false") boolean planPreview` 를 더한다(`assistant.delegation.plan-preview`). 지금 열 칸 생성자는 거짓을 넘기는 보조 생성자로 남겨 지금 호출(테스트 포함)을 고치지 않는다. `DelegationPropertiesTest` 에 기본값이 거짓인 사례를 더한다.

### 6. `orchestration.plan.application.WorkPlanDrafts`

- `create(CurrentUser user, AgentExecution origin, String createKey, PlanDraft draft)` 와 `edit(...)` 이 `WorkCreated` 를 돌려준다. 같은 `createKey` 는 먼저 저장한 일을 돌려준다.
- 검사: 실행 종류, 단계마다 `name`, `summary`, `task`, `WorkStepOrder`, `WorkPlan.problems`, 8개. 단계의 `agent_code` 가 비면 `origin.agentId()` 의 에이전트를 `requireStartable` 로 확인해 쓴다(REQ17). 어기면 아무것도 저장하지 않는다.
- 저장: `Subtasks.locked` 안에서 계획 JSON 을 넘긴 `insertRows` 하나. 차례 정하기와 `DelegationWaiter` 를 부르지 않는다. 돌려주는 하위 작업 번호는 `seq` 순이다.
- 고치기 순서: 잠금 안에서 최신 줄을 읽어 판정한 뒤 일괄 update(`deletePlanned`, `changeAgent`, `replan`)를 먼저 하고, 모자란 줄을 `insertRows` 로 더하고, 남는 줄을 다시 읽어 `rewrite` 와 `replanText` 뒤 `seal` 을 한 번 부른다. 돌려주는 번호는 `seq` 순이다.
- 고치기: `WorkPlans.openForEdit` 로 열린 계획인지 보고, 아니면 `PLAN_CLOSED` 와 "이미 시작했다" 또는 "24시간이 지나 접힌 계획이다. work_id 없이 새 계획으로 보인다" 를 준다.

### 7. `orchestration.plan.application.WorkPlans`

- 계획 JSON 의 읽기와 쓰기(`JsonMapper`), 열린 계획 판정. 기한은 `WorkPlan.expired` 하나로 판정한다. 열린 계획은 줄이 `PLANNED`, 기한 안, 대화가 `ConversationEntry.writable`, 계획을 만든 답(`origin_execution_id` 의 ASSISTANT 메시지)을 다른 줄이 `replaces_message_id` 로 가리키지 않는다. 답이 아직 저장되지 않았으면 지금 버전으로 본다. 고치기는 여기에 `start_requested_at` 이 빈 것을 더한다.
- `views(userId, conversationId)`: 일마다 `WorkPlanView`(dto). 시작 전이면 `plan`(상태 `PLANNED`, `STARTING`, `EXPIRED`, `UNSTARTED`, `plannedAt`, `expiresAt`, `questions`, `known`, 단계마다 `subtaskId`, `name`, `summary`), 시작했으면 `conditions`. phase 04 가 쓴다.

### 8. `WorkViews.open`

인자 없는 `agent_status` 의 일 목록에서 기한이 지난 계획은 뺀다. 열린 계획은 줄 상태 `PLANNED` 로 그대로 보인다.

### 9. dto

`orchestration/plan/application/dto/` 에 `PlanStep(key, name, summary, agentCode, task, afterKeys)`, `PlanDraft(steps, questions, known, loginCheck, workId, title)`, `WorkPlanView` 를 둔다.

### 10. 테스트 `backend/app/src/test/java/com/bifos/assistant/orchestration/WorkPlanDraftsTest.java`

`SubtaskTestSupport` 를 상속한다. 사례마다 한국어 `@DisplayName` 을 단다.

- 셋으로 만든 계획은 줄 셋이 `PLANNED` 이고 실행 줄이 없으며 차례 정하기와 훑기 뒤에도 그대로다. 4자리 셈(`countRunningSlots`)이 0 이다(REQ1).
- 줄 이름과 순서가 단계와 같고 질문은 줄이 아니라 계획 JSON 이다(REQ3).
- 질문 4개, 칩 7개, 긴 칩은 저장하지 않고 거절한다(REQ4).
- 같은 `work_id` 로 고치면 일 번호가 같고 줄이 늘거나 줄며 `planned_at` 이 새로 적힌다. 같은 요청은 다시 고치지 않는다(REQ8).
- 시계를 23시간 뒤로 옮겨 고치면 그때부터 24시간 열려 있고, 기한 뒤 고치기는 `PLAN_CLOSED` 다. 훑기 뒤 줄이 `UNSTARTED` 이고 열린 일 목록에서 빠진다(REQ9). 시계는 테스트 지원의 고정 시계를 쓴다.
- 사람이 없는 실행, 먼저 살펴보기, 위임의 자식, 하위 작업 안의 계획은 거절되고 줄이 생기지 않는다(REQ10).
- 같은 대화의 다른 turn 이 정상으로 닫히거나 다른 답이 중지로 닫혀도 계획은 그대로다(REQ9 의 다른 말).
- 다른 대화의 `work_id` 로 고치면 `NOT_FOUND` 다(rule-49).
- 시작한 일에 `stopWork` 를 부르면 지금처럼 일 전체를 그만둔다.
- 계획에 `work_id` 더하기와 `replaces` 는 `PLAN_NOT_STARTED` 로 거절되고 줄이 `WAITING` 이 되지 않는다. 줄 그만두기는 계획 전체를 `UNSTARTED` 로 접는다. 계획을 만든 답을 멈추면 계획이 접힌다(REQ13).
- 계획을 만든 답을 다시 만들었거나 대화가 쓸 수 없으면 고치기가 `PLAN_CLOSED` 다(REQ16).
- `agent_code` 를 비운 단계의 줄은 계획을 만든 turn 의 에이전트가 맡는다(REQ17).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.orchestration.*' :app:test --tests 'com.bifos.assistant.orchestration.*' --tests 'com.bifos.assistant.connector.handoff.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkStepOrder.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkCreated.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/config/DelegationProperties.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/WorkPlanDrafts.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/WorkPlans.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/dto/PlanStep.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/dto/PlanDraft.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/dto/WorkPlanView.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/orchestration/DelegationPropertiesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/WorkPlanDraftsTest.java` | 신규 |
