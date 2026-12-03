# Phase 01. 살펴보기마다 새 점검 자리를 만들고 다 쓴 자리를 정리기가 지운다

**Execution profile**: standard

## 목표

`MANUAL`, `SCHEDULED`, `EVENT` 살펴보기가 살펴보기마다 새 `CHECK_RUN` 대화에서 돌고, 도는 실행과 열린 승인, 넘기기가 없어지면 그 대화가 지운 것이 된다.

**범위 외**: 입력과 중복, 건너뛰기, 제안의 열쇠(phase 02), 요약 알림 줄(phase 02), 웹(phase 03).

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/chat/history-removal/design.md` 의 "살펴보기가 도는 자리(PR1)", "실패와 일관성", `docs/adr/ADR-20261203-check-run-spot.md`

- 시작은 `ProactiveCheckService.open` 이 `CheckConversations.findOrCreate` 로 점검 대화를 찾아 이어 쓴다. 이것을 새 자리 만들기로 바꾼다.
- `conversation.purpose` 는 `VARCHAR(16)` 이고 값 제약이 없어 `CHECK_RUN` 에 스키마 마이그레이션이 필요 없다.
- 대화 줄은 purge 뒤에도 남는다(`purged_at` 만 적는다). `proactive_check.conversation_id` 외래 키가 깨지지 않는다.
- 대화 잠금 안에서 짧은 작업을 돌리는 길은 `TurnCancellation.runIfIdle` 이다(`ConnectorActionListener` 가 쓴다). 잠금을 잡은 동안 `open` 은 `CONVERSATION_BUSY` 다.
- 승인과 넘기기는 `connector_action` 한 테이블이다. 열린 상태 집합은 `ConnectorConversationActionPurge.OPEN`, 다음 turn 으로 전하는 끝난 상태는 `ConnectorActionDetails.EXECUTED` 다. 넘기기는 `handoff_at` 이 있고 `handoff_closed_at` 이 빈 줄이다.

## 의도 메모

- 매일 깨우기 건너뛰기는 자리를 만든 뒤 건너뛴 줄을 그 자리로 저장하고 바로 지운 것으로 적는다. `proactive_check.conversation_id` 를 null 로 바꾸는 마이그레이션보다 바뀌는 곳이 적고, 지우지 않은 자리를 남기지 않는다. 기본 대화 번호를 넣는 안은 PR2 마이그레이션과 열지 않은 보고 판정에 기본 대화의 줄이 섞여 버렸다.
- 겹친 시작은 `CheckConversations` 의 사용자, 에이전트 잠금 안에서 `RUNNING` 살펴보기 줄을 보고, 같은 잠금 안에서 그 줄을 저장한다. 그래서 `open` 의 자리 만들기, turn 잠금, 살펴보기 줄 저장을 그 잠금 안으로 옮긴다. 잠금은 메모리에 있어 서버 한 대 전제다(지금과 같다).
- 정리기는 `chat.purge` 에 둔다. 승인 조회 port 를 이미 두는 곳이고(`ConversationActionPurge`), 층 순서상 `chat.turn` 의 잠금을 쓸 수 있다. 설계 표의 `chat.conversation` 자리와 다르지만 의존 방향은 같다.
- Hermes session 을 몇 번까지 이어 쓰는 규칙(`renewsSession`)은 새 자리의 루트 session 이 늘 비어 거짓이 되므로 코드를 남긴다. 지우는 일은 PR1 범위를 넓혀 미룬다.
- 상태 응답과 시작 응답의 `conversationId` 는 phase 03 에서 웹과 함께 지운다. 이 phase 의 `start` 는 아직 자리 식별자를 돌려준다.

## 작업 항목

### 1. `ConversationPurpose` 에 `CHECK_RUN` 과 `isCheck()`

- 값 `CHECK_RUN` 을 더하고 `isCheck()`(CHECK, CHECK_RUN 이면 참)를 둔다.
- `Conversation.startedForCheckRun(...)` 을 더하고 `startedForCheck` 는 새로 쓰는 곳이 없으면 지운다.
- `StoredEnumNamesTest` 의 목록에 `CHECK_RUN` 을 더한다.

### 2. 읽기 경계를 `isCheck()` 로 바꾼다

`EventToolGuard`, `McpFollowUpTools.userDirected`, `SubagentSessionRegistrar`, `ContentDraftImages`, `ContentDraftService`, `FollowUpService.openProposalCount`(phase 02 가 다시 바꾼다), `ChatConversationQueries.markCheckReportsRead`.
`ConversationRepository.existsSessionWithPurpose` 는 목적 묶음(`in :purposes`)을 받게 바꾼다.
`ConversationPurpose.CHECK` 를 `==`, `!=` 로 직접 비교하는 코드를 막는 소스 검사를 `SourceCodeRules` 방식으로 더한다(enum 정의와 `isCheck` 자신은 뺀다).

### 3. 지난 대화 목록에서 `CHECK_RUN` 을 뺀다

`ConversationRepository` 의 첫 쪽과 다음 쪽 질의를 `purpose not in :excluded` 로 바꾸고 `ChatConversationQueries.conversationsOf` 가 `ROOM`, `CHECK_RUN` 을 넘긴다.

### 4. `CheckConversations` 를 새 자리 만들기로 바꾼다

- `find`, `findOrCreate` 대신 `open(user, agent, Supplier<Boolean> running, Function<Conversation, T> inLock)` 꼴의 메서드 하나: 잠금 안에서 `running` 이 참이면 `CONVERSATION_BUSY`, 사용자 자리가 없으면 `USER_BUSY`, 아니면 `startedForCheckRun` 자리를 저장하고 `inLock` 을 부른다. `inLock` 이 예외를 내면 자리를 지운다(`deleteCreated`).
- 제목은 지금 `titleOf` 를 그대로 쓴다.
- 문서 주석의 "하나를 이어 쓴다" 를 고친다.

### 5. `ProactiveCheckService.open` 을 새 자리로 바꾼다

- `BRIEFING` 은 지금 그대로 기본 대화.
- 나머지는 `checkConversations.open` 의 `inLock` 안에서 건너뛰기 판정, turn 잠금(`openBackground` 나 `open`), 살펴보기 줄 저장(`saveLinked`)을 한다. `running` 은 `checks.existsByUserIdAndAgentIdAndStatusAndTriggerNot(user, agent, RUNNING, BRIEFING)`.
- 건너뛰면 줄을 저장한 뒤 `CheckRunSpots.closeSkipped(conversationId)` 로 바로 지운 것으로 적는다.
- `finish` 의 마지막에 정리기의 `tryClose(conversationId)` 를 부른다. 단 `BRIEFING` 은 부르지 않는다. 잠금을 푼 뒤 불러야 하므로 `runCheck` 의 `turns.close(handle)` 다음에 부른다.
- `status` 는 이번 phase 에서 `checkConversations.find` 대신 null 을 넣는다(phase 03 이 칸을 지운다).

### 6. 정리기 `chat.purge.application.CheckRunSpots`

- port `chat.purge.application.port.CheckRunHolds#holds(Long conversationId)`: 열린 승인, 다음 turn 으로 아직 전하지 않은 끝난 승인, 닫지 않은 넘기기가 있으면 참. `connector.action.application.ConnectorCheckRunHolds` 가 구현하고 `ConnectorActionRepository` 에 질의 하나를 더한다.
- `tryClose(id)`: `turns.runIfIdle(id, ...)` 안의 트랜잭션에서 holds 가 거짓이고 `RUNNING` 실행이 없으면 `ConversationRepository.closeCheckRun(id, now)` 를 부른다. 이 갱신은 `purpose = CHECK_RUN and deleted_at is null and not exists RUNNING 실행` 조건을 가진다.
- `closeSkipped(id)`: 같은 갱신을 잠금 없이 부른다(실행이 없는 자리).
- `@Scheduled(cron = "${assistant.chat.purge-cron}")` 으로 매분 지우지 않은 `CHECK_RUN` 대화를 읽어 `tryClose` 한다. 하나가 실패해도 다음으로 넘어가고 로그만 남긴다.

### 7. 보고 후보와 열린 보고 표시

- `OwnConversations` 에 `reportHomesOf(user, ids)`: 요청자의 대화 가운데 지우지 않았거나 `CHECK_RUN` 인 것. `ProactiveReportCandidates` 가 이것을 쓴다.
- `CheckReportReadMarker.markRead` 는 옛 `CHECK` 대화에서만 불린다(지금 동작 유지).

### 8. 테스트

- `CheckConversationsTest`, `ProactiveCheckServiceTest` 등 기존 단위 테스트를 새 동작에 맞춘다. 겹친 시작이 `CONVERSATION_BUSY`, 매번 새 자리, 건너뛰면 자리가 지운 것.
- `CheckRunSpotsMysqlTest`(Testcontainers): 열린 승인이 있으면 남고, 승인을 결정하고 전달을 적으면 지운다. `ROOM`, `CHECK` 대화는 `closeCheckRun` 으로 지워지지 않는다. `RUNNING` 실행이 있으면 지우지 않는다.
- `ProactiveCheckServiceIntegrationTest`(있으면 고치고 없으면 서비스 통합 테스트에 사례를 더한다): 세 계기 뒤 정리기를 돌리면 기본 대화 밖 지우지 않은 대화가 0건이고, 옛 `CHECK` 대화는 그대로다.
- 경계 테스트(`EventToolGuardTest` 등)에 `CHECK_RUN` 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*CheckConversations*' --tests '*ProactiveCheck*' --tests '*CheckRunSpots*' --tests '*EventToolGuard*' --tests '*StoredEnumNames*' --tests '*SourceCodeRules*' --tests '*ProactiveReportCandidates*' --tests '*ChatConversation*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/type/ConversationPurpose.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/Conversation.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/CheckConversations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ConversationRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/OwnConversations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/CheckRunSpots.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/port/CheckRunHolds.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorCheckRunHolds.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/attention/application/ProactiveReportCandidates.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubagentSessionRegistrar.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/contentdraft/application/ContentDraftImages.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/contentdraft/application/ContentDraftService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/SourceCodeRules.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/purge/CheckRunSpotsMysqlTest.java` | 신규 |
