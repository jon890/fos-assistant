# Phase 01. 할 일 판정의 바깥 글 범위

**Execution profile**: standard

## 목표

할 일 바로 적기(`follow_up_propose`)와 바로 끝내기(`follow_up_done`)가 기본 대화에서 바깥 글을 읽었는지 볼 때, 대화 전체가 아니라 바로 앞 session 의 시작부터 보게 한다. 옮겨 온 줄 답장도 바깥 글로 센다.

**범위 외**: 끝내기의 카드 실행(PR3), 기억 판정의 범위(바꾸지 않는다), 품질 묶음 문항.

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/spec.md` 의 DECISION16, `docs/features/proactive/follow-up-confirm-card/design.md` 의 "실행 나누기"

- 기억 판정은 `McpCaptureJudge.externalRead` 가 `TurnQuestions.externalReadSince`(지금 session 시작)부터 바깥 도구 시작 사건과 `repliedToTransfer` 를 본다.
- 할 일 판정은 `McpFollowUpTools.userDirected` 가 `ExecutionEventRepository.existsOutsideToolStartInConversation` 으로 대화 전체를 보고 답장은 세지 않는다.
- 실행 줄의 `hermes_session_id` 는 압축 교체와 상관없이 대화의 루트 session 이다(`ChatTurnLifecycle`). 요약 실행은 대화 밖 실행이라 대화의 실행에 없다.
- `agent_execution` 에 `conversation_id` 로 시작하는 색인은 `(conversation_id, result_delivered_at, status)` 뿐이다.

## 의도 메모

- 앞 session 은 "그 대화의 루트 실행 가운데 위임 키가 없고, 지금 session 시작 앞에 시작했고, 지금 루트가 아닌 session 을 쓴 것 중 가장 늦은 것" 의 session 이다. 부모 없는 위임 실행(`/` 스킬, 예약 스킬)은 `RunSession.fresh()` 로 새 session 을 쓰므로 뺀다. 시작 시각은 `sessionStartedAt` 과 같은 계산(첫 루트 실행과 첫 질문 가운데 이른 것)을 쓴다.
- 지금 session 시작이 없거나 앞 session 이 없으면 대화 전체를 본다(엄격한 쪽).
- 기억 쪽 동작은 바꾸지 않는다. 공용 판정으로 옮기기만 한다.

## 작업 항목

### 1. `ConversationSessionExecutions` 에 앞 session 쿼리

`findRootSessionsBefore(conversationId, currentRoot, before, Pageable)` 가 위 조건의 `hermesSessionId` 를 시작 시각 내림차순으로 준다.

### 2. 색인 마이그레이션 `V20261206142805__agent_execution_conversation_started_index.sql`

`CREATE INDEX idx_agent_execution_conversation_started ON agent_execution (conversation_id, started_at);`

### 3. `RoomContext.previousSessionStartedAt` 와 `TurnQuestions.followUpReadSince`

`sessionStartedAt` 의 계산을 session id 를 받는 도우미로 빼서 함께 쓴다.

### 4. `McpCaptureJudge.externalRead(conversationId, since, internalTools)` 공용 판정

기억의 `externalRead(conversationId)` 와 `McpFollowUpTools.userDirected` 가 함께 쓴다. 할 일은 `followUpReadSince` 와 할 일 도구 목록을 준다.

### 5. `McpFollowUpDirectToolTest` 에 범위 사례

`follow_up_propose` 와 `follow_up_done` 각각: 지금 session 의 바깥 글(제안, `not_directed`), 바로 앞 session 의 바깥 글(제안, `not_directed`), 그보다 앞 session 의 바깥 글(바로 챙김, 끝냄), 옮겨 온 줄 답장(지금 session, 질문이 실행보다 먼저 저장된 바로 앞 session 은 막고 그저께는 막지 않는다), 어제 읽은 뒤 `/` 스킬 위임 실행이 있는 경우(막는다), 앞 session 이 없는 기본 대화의 앞선 바깥 글(대화 전체를 봐서 제안, `not_directed`).

### 6. 문서

설계의 "다른 기능의 규칙 변경" 표에서 PR4 줄: 서비스 개념 설계의 바로 만들기 판정 서술, MCP 흐름의 할 일 도구 줄, 플러그인 정책 흐름의 RF-13(출처 표시로)과 RF-14(범위와 남는 위험), 이 기능 README 상태 줄, 설계의 앞 session 정의(위임 실행 제외).

## 검증

```bash
cd backend && ./gradlew :app:test --tests 'com.bifos.assistant.mcp.McpFollowUpDirectToolTest' --tests 'com.bifos.assistant.mcp.McpMemoryRememberToolTest' --tests 'com.bifos.assistant.mcp.McpFollowUpToolTest'
```

```bash
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 기본 대화와 세 날짜의 session, 각 session 의 바깥 도구 사건 | `McpFollowUpDirectToolTest` 의 범위 사례를 돌린다 | 지금과 바로 앞 session 의 바깥 글, 답장은 제안과 `not_directed`, 그보다 앞의 바깥 글은 바로 챙김과 끝냄 | 격리된 H2 통합 테스트 | 코디네이터 | 없음 | PR 전 |
| REQ8 | 기억 판정 기존 사례 | `McpMemoryRememberToolTest` 를 돌린다 | 모두 통과(기억 범위 그대로) | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/ConversationSessionExecutions.java` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261206142805__agent_execution_conversation_started_index.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java` | 수정 |
| `docs/features/agent/service-concepts/design.md` | 수정 |
| `docs/features/platform/mcp/flow.md` | 수정 |
| `docs/features/connectors/connector-policy/flow.md` | 수정 |
| `docs/features/proactive/follow-up-confirm-card/README.md` | 수정 |
| `docs/features/proactive/follow-up-confirm-card/design.md` | 수정 |
