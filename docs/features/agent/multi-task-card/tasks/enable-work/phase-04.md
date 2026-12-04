# Phase 04. / 스킬 맡기기가 일을 만들고 그 카드가 질문 아래에 붙는다

**Execution profile**: standard

## 목표

사람이 `/` 목록으로 고른 스킬 맡기기가 자리가 없어도 거절하지 않고 하위 작업 하나인 일로 저장해 줄을 서게 한다. 그 일의 카드는 스킬 질문 메시지 바로 아래에 붙는다(사용자 결정 2026-12-04).

**범위 외**: 예약 작업의 스킬 맡기기(`runScheduled`, `runScheduledOn`)는 끝날 때까지 기다리는 계약이라 지금 그대로다(설계 DECISION14).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "맡기는 도구" 아래 `/` 스킬 맡기기, "카드 응답"

- 지금 `SkillDelegations.delegate` 는 `limiter.hasTurnRoom` 과 서버 전체 자리로 `USER_BUSY` 를 낸다.
- 카드 응답은 이미 `/` 스킬 일에 `anchorMessageId`(질문 메시지)를 준다(`WorkTaskCards`). 웹은 `answerExecutionId` 가 없는 카드를 대화 끝(`looseTaskCards`)에 둔다(`web/src/components/chat/todo-task-slots.tsx`).
- 스킬 맡기기 응답의 `executionId` 는 웹이 읽지 않는다(`web/src/components/chat/use-skill-delegation.ts`).

## 의도 메모

- 질문을 남기고(`SkillDelegationQuestions.ask`) 그 메시지 번호를 `question_message_id` 와 `create_key`(`skill:<메시지 번호>`)에 적는다. 저장에 실패하면 질문을 거둔다(`withdraw`).
- 응답의 `executionId` 는 시작했으면 있고 아니면 null 이다. API 응답 모양은 같고 값만 비어 있을 수 있다.
- 진행 중인 카드가 화면 밖이면 대화 끝에도 보이는 것은 지금 답 아래 카드의 규칙(`looseTaskCards` 의 `active`)과 같다.

## 작업 항목

### 1. `SkillDelegations.delegate` 수정

에이전트와 스킬 검사 뒤 질문을 남기고 `SubtaskScheduler.create` 로 하위 작업 하나인 일(이름은 스킬 이름, 지시는 `command.command().hermesInput()`)을 저장한다. 자리 검사(`hasTurnRoom`, `tryAcquire`)를 지운다. 실행이 붙었으면 그 번호를 돌려준다.

### 2. 응답 모양

`SkillDelegationStarted.executionId` 와 `SkillDelegationResponse.executionId` 를 null 이 될 수 있게 문서 주석을 고치고, `web/src/app/api/chat/skill-delegations/route.ts` 의 타입을 `number | null` 로 바꾼다.

### 3. 웹 카드 자리

`web/src/components/chat/todo-task-slots.tsx` 에 질문 메시지 아래 카드를 모으는 함수를 더하고, `looseTaskCards` 는 `answerExecutionId` 가 없는 카드를 그 질문이 화면에 있으면 빼고 진행 중인데 질문이 화면 밖일 때만 남긴다. 사람 메시지를 그리는 자리에서 그 함수를 부른다.

### 4. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/orchestration/SkillDelegationTest.java`, `SkillDelegationLimitTest.java`: 자리가 없어도 `USER_BUSY` 없이 일이 저장되고 차례가 오면 시작한다. 첫 실행이 질문에 연결된다. 대화와 에이전트, 스킬 검사는 그대로다.
- `web/test/unit/todo-task-slots.test.ts`(없으면 신규): 질문이 화면에 있으면 카드가 질문 아래에만, 질문이 화면 밖이고 진행 중이면 대화 끝에 있다.
- `web/test/browser/` 의 스킬 맡기기 브라우저 테스트(데스크톱, 모바일): `/` 스킬로 맡기면 카드가 질문 바로 아래에 보인다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.orchestration.SkillDelegation*'
pnpm --dir web test:unit
HEAVY_SLOTS=2 orch slot heavy -- pnpm --dir web test:browser skill-delegation.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SkillDelegations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/SkillDelegationStarted.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/presentation/SkillDelegationDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SkillDelegationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SkillDelegationLimitTest.java` | 수정 |
| `web/src/app/api/chat/skill-delegations/route.ts` | 수정 |
| `web/src/components/chat/todo-task-slots.tsx` | 수정 |
| `web/src/components/chat/*.tsx` | 수정 |
| `web/test/unit/*.test.ts` | 신규/수정 |
| `web/test/browser/*.spec.ts` | 신규/수정 |
