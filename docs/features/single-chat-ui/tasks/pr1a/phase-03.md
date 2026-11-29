# Phase 03. 기억 판정과 보고 열기를 기본 대화에 맞춘다

**Execution profile**: standard

## 목표

예약 turn 뒤 사람의 기억이 제안으로만 내려가지 않게 하고, 옮긴 줄을 답장으로 집은 대화는 바깥 글을 읽은 대화로 본다. 기본 대화를 읽으면 열지 않은 살펴보기 보고를 연 것으로 적는다.

**범위 외**: 브리핑 루트의 제외(PR5).

## 컨텍스트

**요구사항**: REQ13

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「기억 판정」 과 「매일 깨우기의 「열지 않은 보고」」, 설계 DECISION26, 스펙 DECISION52, `docs/features/memory.md` 의 「바로 저장 판정」

- 조건 4 는 `McpMemoryRemember.remember` 의 `externalRead`(`ExecutionEventRepository.existsOutsideToolStartInConversation`), 조건 5 는 `directAllowed` 의 `turnQuestions.hasRunWithoutQuestion` 이다. 그 질의는 `usage/execution/infra/ExecutionQuestionRepository.countRunsWithoutQuestion` 이다.
- 예약 발화의 실행 번호는 `task_run.execution_id` 다. 층 순서에서 `task` 가 `mcp` 위라 `mcp` 가 `task` 를 부르지 못한다.
- 보고 열기는 port `chat/turn/application/port/CheckReportReads` 를 `proactive/check/application/CheckReportReadMarker` 가 구현하고, `ChatConversationQueries.markCheckReportsRead` 가 점검 대화에서만 부른다.

## 의도 메모

- port 구현이 없거나 실패하면 지금처럼 조건 5 에 센다. 기억이 잘못 바로 저장되는 쪽보다 제안으로 남는 쪽이 안전하다.
- 맡긴 결과를 전하는 자동 turn 은 그대로 센다(스펙 DECISION52).

## 작업 항목

### 1. 조건 5 의 예약 turn 제외

- `mcp/application/port/UnaskedRootRuns.java`(새): `boolean existsBesidesScheduled(Long conversationId)`.
- `task/application/ScheduledRootRuns.java`(새)가 구현한다. `TaskRunRepository` 에 질의 하나를 더한다: 그 대화의 질문 없는 루트 실행 가운데 `task_run.execution_id` 로 이어지지 않은 것이 있는가.
- `McpMemoryRemember.directAllowed` 가 port 를 먼저 묻고, 구현이 없으면 지금 `hasRunWithoutQuestion` 을 쓴다.

### 2. 조건 4 의 옮긴 줄 답장

- `ChatMessageRepository` 와 `chat` 의 읽기 서비스에 「이 대화에 옮긴 줄을 답장으로 집은 사용자 메시지가 있는가」 를 더한다. 답장 줄을 읽고 집은 줄의 본문 머리를 Java 에서 본다.
- `McpMemoryRemember` 의 `externalRead` 에 그 값을 더한다.

### 3. 기본 대화를 읽으면 보고를 연다

- `CheckReportReads` 에 `markAllRead(userId, before)` 를 더하고 `CheckReportReadMarker` 가 그 사용자의 열지 않은 보고 가운데 `before` 전에 끝난 것을 연다.
- `ChatConversationQueries.markCheckReportsRead` 가 대화방이면 그것을 부른다.

### 4. 문서

- `docs/features/memory.md` 의 「바로 저장 판정」 표의 조건 4 와 조건 5, 「바뀔 예정」 문단.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java`: 바깥 도구를 쓰지 않은 예약 turn 뒤 사람의 turn 이 바로 저장, 바깥 도구를 쓴 예약 turn 뒤에는 제안, 맡긴 결과를 전한 자동 turn 뒤에는 제안, 옮긴 줄을 답장으로 집은 대화는 `external_read` 제안.
- `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckStartTest.java`: 기본 대화를 읽으면 그 전에 끝난 보고가 열리고 다음 예약 살펴보기가 건너뛰지 않음.

## 검증

```bash
java -version
cd backend && ./gradlew test --tests 'com.bifos.assistant.mcp.McpMemoryRememberToolTest' --tests 'com.bifos.assistant.proactive.ProactiveCheckStartTest' --tests 'com.bifos.assistant.mcp.application.McpToolCatalogTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/port/CheckReportReads.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/UnaskedRootRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckReportReadMarker.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ScheduledRootRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRunRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckStartTest.java` | 수정 |
| `docs/features/memory.md` | 수정 |
