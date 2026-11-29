# Phase 01. 예약 작업을 기본 대화에서 돌린다

**Execution profile**: standard

## 목표

예약 작업(`task.kind = TURN`)의 발화가 대화 방식과 상관없이 주인의 기본 대화(`conversation.purpose = ROOM`)에서 기본 비서로 돌게 한다. 실행마다 새 대화가 생기지 않게 하려는 것이다.

**범위 외**: 옮긴 줄과 알림 줄(phase 02), 기억 판정(phase 03), 화면의 조용한 예약 turn 접기(phase 04).

## 컨텍스트

**요구사항**: REQ13

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사람이 없을 때 생긴 결과의 자리」, `docs/adr/ADR-20261130-room-results.md`

- 발화 시작은 `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` 의 `prepare`, `conversationFor`, `withTaskTier`, `finishSafely`, `skip` 이다.
- 기본 대화는 `chat/room/application/RoomConversations.findOrCreate(CurrentUser)` 가 찾고 없으면 만든다. 기본 비서가 없으면 `AGENT_NOT_FOUND` 를 던진다.
- 예약 turn 은 `ChatService.runScheduledTurn` → `ChatTurnRunner.runTurn` 이고 의도는 `TurnIntent.Scheduled(notice)` 다. 대화방의 날 바뀜은 `ChatTurnRunner.roomLead` 가 `Fresh` 와 `Regenerate` 에만 건다.
- 모델 단계는 `ModelTierService.resolve(user, conversation, agent)` 가 대화의 선택으로 정한다. 단계 하나로 정하는 내부 메서드 `resolveTier(user, tier, agent, strict, deferHidden)` 가 있다.
- 실패 알림의 갈 곳은 `TaskNotices.conversationOrTask` 가 발화의 `conversationId` 로 정한다.

## 의도 메모

- 대화 방식 칸(`conversation_mode`, `task.conversation_id`, `conversation.task_id`)은 지우지 않는다. 새로 쓰지 않을 뿐이다. 옛 작업 대화의 목록 묶음이 `task_id` 를 읽는다.
- 모델 단계를 대화에 적지 않는다(설계 DECISION27). 사람이 기본 대화에서 고른 모델이 바뀌기 때문이다.
- 「보고할 것 없음」 은 대화를 숨기지 않는다. 기본 대화를 숨기면 사람의 대화가 목록에서 사라진다.

## 작업 항목

### 1. `TaskRunStarter` 가 기본 대화를 쓴다

- `conversationFor` 를 `RoomConversations.findOrCreate(owner)` 로 바꾼다. `AGENT_NOT_FOUND` 면 `AGENT_UNAVAILABLE` 로 건너뛴다.
- `agentUsable` 은 작업의 에이전트가 아니라 기본 대화의 에이전트로 본다. 지운 전문 에이전트의 작업도 기본 비서로 돈다. `CHECK` 는 지금처럼 작업의 에이전트를 본다.
- `discardEmptyTaskConversation`, `hideTaskConversation`, `startForTask`, `tasks.useConversation` 을 `TURN` 발화에서 부르지 않는다.
- 작업의 `modelTier` 는 `Prepared` 에 담아 `ChatService.runScheduledTurn` 에 넘긴다.
- turn 이 대화에 시작 알림 줄을 남기기 전에 실패하면 발화의 대화를 지워(`TaskRun.forgetConversation`) 실패 알림이 작업으로 가게 한다. 시작 알림 줄을 남겼는지는 `onEvent` 로 받은 `system` 사건으로 안다.

### 2. 예약 turn 의 모델 단계와 날 바뀜

- `TurnIntent.Scheduled` 에 `ModelTier tier` 를 더한다. `ChatTurnRunner` 는 단계가 있으면 `ModelTierService.resolveForTurn(user, conversation, agent, tier)`(새, 공개)로 그 turn 에만 쓴다.
- `ChatTurnRunner.roomLead` 가 `Scheduled` 에도 `rollIfNewDay` 와 `carriedLead` 를 건다.

### 3. `task_` 도구와 작업 API 가 대화 방식을 받지 않는다

- `mcp/application/McpTaskTools.java` 의 도구 정의와 처리에서 대화 방식 인자를 뺀다. 요청에 와도 읽지 않는다.

### 4. 문서

- `docs/features/schedule.md` 의 결과 대화와 「보고할 것 없음」 절을 기본 대화로 고친다.
- ADR-078 을 `superseded` 로 바꿔 `docs/adr/archive/` 로 옮기고 `docs/adr/INDEX.md` 와 ADR-20261130 / room-results 의 「아직 구현하지 않았다」 를 고친다.

### 5. 테스트

`backend/src/test/java/com/bifos/assistant/task/TaskRunStarterTest.java` 를 기본 대화 기준으로 고친다. `NEW_PER_RUN`·`SINGLE` 두 작업이 같은 기본 대화에서 돌고 새 대화를 만들지 않음, 전문 에이전트 작업이 기본 비서로 돎, `[SILENT]` 가 대화를 숨기지 않음, 작업 단계가 그 turn 에 쓰이고 대화의 선택은 그대로, 날을 넘긴 예약 turn 이 요약 뒤에 돎, 메시지를 남기기 전 실패한 발화의 알림 갈 곳이 작업.

## 검증

```bash
java -version
cd backend && ./gradlew test --tests 'com.bifos.assistant.task.TaskRunStarterTest' --tests 'com.bifos.assistant.task.TaskPrimaryAgentTest' --tests 'com.bifos.assistant.task.ConversationTaskLabelTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/TurnIntent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpTaskTools.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskRunStarterTest.java` | 수정 |
| `docs/features/schedule.md` | 수정 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/adr/ADR-20261130-room-results.md` | 수정 |
| `docs/adr/ADR-078-예약-작업의-결과는-실행마다-새-대화가-기본이고-목록은-작업으로-묶는다.md` | 삭제 |
| `docs/adr/archive/ADR-078-예약-작업의-결과는-실행마다-새-대화가-기본이고-목록은-작업으로-묶는다.md` | 신규 |
| `docs/adr/ADR-085-매일-깨우기는-예약-작업을-다시-쓰고-다섯-칸-보고를-지금-화면에-올린다.md` | 수정 |
| `backend/docs/adr/ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
