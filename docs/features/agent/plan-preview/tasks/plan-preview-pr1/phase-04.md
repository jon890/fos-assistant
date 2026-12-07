# Phase 04. 카드 응답의 계획과 계약

**Execution profile**: standard

## 목표

카드 응답(`GET /api/v1/chat/conversations/{conversationId}/tasks`)의 일 카드가 시작 전 계획을 `state: PLAN` 과 `plan` 칸으로, 시작한 계획의 조건을 `conditions` 칸으로 보이게 하고, 서버의 다른 카드 소비자가 계획 카드를 세지 않게 한다. 계약을 먼저 고친다.

**범위 외**: 화면(PR2), 시작 API 와 `planChoices` 계약(PR1-2).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ9, REQ16

**근거 문서**: `docs/features/agent/plan-preview/design.md` 의 "카드 응답", "기한", "열린 계획", DECISION7

- 일 카드는 `connector/handoff/application/WorkTaskCards.build` 가 만든다. 하위 작업 하나인 일은 30초 뒤에 카드가 되는데, 계획으로 만든 일(`planned_at` 이 있음)은 바로 카드다(스펙 DECISION13).
- 완료한 일 목록(`FinishedTaskCards`)과 그만둔 일 읽기(`StoppedWorkReads`)는 `DelegatedTaskCards.bundles` 를 읽는다. 카드 그만두기(`DelegatedTaskCards.task`)는 맡긴 일 카드만 고른다.
- `DelegatedTaskCards.java` 는 490줄이다. `bundles` 의 제외 조건 한 줄만 더한다.
- 계약 규칙과 변경 조각은 `contracts/README.md` 가 갖는다. enum 값 추가는 `major` 조각이다.

## 의도 메모

- 웹은 아직 `PLAN` 을 모르지만 계획 보이기가 꺼져 있어 이 PR 에서는 `PLAN` 카드가 생기지 않는다. 켜는 것은 PR2 다(설계 DECISION7, DECISION8).
- 접힌 계획도 `state: PLAN` 이고 `plan.state` 가 `UNSTARTED` 나 `EXPIRED` 다. 읽기 전용 자리의 판정은 웹이 한다(REQ16). 서버는 기한을 계산해 `expiresAt` 과 `plan.state` 를 준다.
- 계획 카드의 하위 작업 줄(`subtasks`)은 지금 계산 그대로 두고 카드 상태만 `PLAN` 으로 덮는다. 진행 줄과 결과 칸은 비운다.

## 작업 항목

### 1. 계약 `contracts/control-plane/chat.yaml`

`TaskCardView.state` enum 에 `PLAN` 을 더한다. 새 스키마 `WorkPlanCard`(`state` enum `PLANNED`, `STARTING`, `EXPIRED`, `UNSTARTED`, `plannedAt`, `expiresAt`, `questions` 의 `key`, `label`, `chips`, `known`, `steps` 의 `subtaskId`, `name`, `summary`)를 두고 `TaskCardView.plan`(nullable)으로 가리킨다. `TaskCardView.conditions`(nullable 문자열)를 더한다. 변경 조각 `contracts/changes/plan-preview-pr1.major.md` 를 더한다.

### 2. `TaskCardState`, `TaskCardView`

`TaskCardState.PLAN` 을 더한다. `TaskCardView` 에 `WorkPlanView.Plan plan` 과 `String conditions` 를 더하고 짧은 생성자와 `with...` 메서드가 두 칸을 넘긴다.

### 3. `WorkTaskCards.build`

`WorkPlans.views(userId, conversationId)` 로 일마다 계획을 읽는다. 계획으로 만든 일은 30초 규칙 없이 카드다. 시작 전이면 상태 `PLAN` 과 `plan`, 시작했으면 지금 상태와 `conditions` 다.

### 4. `DelegatedTaskCards.bundles`

`PLAN` 카드를 빼서 완료한 일 목록과 그만둔 일 읽기가 계획을 세지 않게 한다.

### 5. 테스트 `backend/app/src/test/java/com/bifos/assistant/connector/handoff/PlanTaskCardsTest.java`

- 하위 작업 하나인 계획도 만든 즉시 카드이고 `state` 가 `PLAN`, `plan.state` 가 `PLANNED`, 단계마다 `subtaskId`, `name`, `summary` 가 단계 순서대로 있고 조건 단계는 줄이 아니라 `questions` 다(REQ1, REQ3).
- 시계를 24시간 넘게 옮기면 훑기 전에도 `plan.state` 가 `EXPIRED` 이고, 훑기 뒤에는 `UNSTARTED` 다(REQ9).
- 계획을 만든 답을 다시 만들어도 카드는 그대로 `plan` 을 준다. 읽기 전용 판정은 웹이 하므로 서버 응답은 기한 계산만 바뀐다(REQ16).
- 완료한 일 목록(`FinishedTaskCards.since`)과 `StoppedWorkReads.bundles` 에 계획 카드가 없다.
- 계약 응답 검사를 쓰는 테스트가 있으면 `PLAN` 카드 응답을 대조한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.handoff.PlanTaskCardsTest' --tests 'com.bifos.assistant.connector.handoff.WorkTaskCardsTest' --tests 'com.bifos.assistant.connector.handoff.FinishedTaskCardsTest'
pnpm --dir web contracts:lint
node scripts/contracts/changes.ts check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/plan-preview-pr1.major.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/PlanTaskCardsTest.java` | 신규 |
