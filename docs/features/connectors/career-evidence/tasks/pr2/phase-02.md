# Phase 02. agent_delegate 의 with_user_message

**Execution profile**: standard

## 목표

기본 비서가 사용자가 붙여 넣은 글을 모델 출력 없이 원문 그대로 다른 에이전트에 넘기게 한다.

**범위 외**: 화면(phase 03), 커리어 스킬 문구(PR1 에서 끝남).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "근거를 맡기는 길" 과 "실패와 일관성"

- 도구 인자는 `McpController.agentDelegate` 가 검사하고 `McpToolService.delegate` 가 `AgentDelegationService.delegate` 를 부른다. 스키마는 `McpToolCatalog` 가 갖는다.
- 루트 실행의 질문 메시지는 `ExecutionQuestions.messageIdOf(rootId)` 가 준다. 먼저 살펴보기와 예약 작업은 질문이 없다.
- 첨부 권한은 `Agent.acceptsAttachments()` 와 주인 확인(`ChatTurnRouting.requireAttachmentOwner`)과 같은 규칙이다.

## 의도 메모

- 원문 첨부는 질문 메시지에 묶고 이름은 "보낸 글.txt", 주인은 메시지를 보낸 사용자다. 새 칸과 테이블은 없다.
- 같은 실행에서 다시 부르면 같은 메시지의 같은 내용 첨부를 다시 쓴다. 사용자가 같은 이름으로 올린 다른 파일과 섞이지 않게 내용까지 비교한다.
- 권한 확인을 통과하기 전에는 첨부를 만들거나 다시 쓰거나 경로를 넘기지 않는다.

## 작업 항목

### 1. 원문 첨부 `chat/attachment/application/SentTextAttachments.java`(신규)

- 질문 메시지의 본문을 UTF-8 TXT 문서 첨부로 저장하거나 이미 있는 같은 첨부를 찾아 실행 공간 경로를 돌려준다.

### 2. 도구

- `McpToolCatalog` 의 `agent_delegate` 스키마에 선택 boolean `with_user_message` 와 설명 문장을 더한다.
- `McpController.agentDelegate` 가 세 번째 인자를 받는다(boolean 이나 null 만).
- 원문 넘기기 판정은 새 클래스 `mcp/application/McpDelegateOriginal.java` 가 갖는다. `McpToolService` 와 `McpController` 는 500줄 상한까지 몇 줄 남지 않았다.
- `McpToolService.delegate` 가 참일 때 대상 에이전트가 요청자 소유의 `PRIVATE` 인지 보고, 질문 메시지가 없으면 `invalid_input` 으로 거절하고, 저장에 실패하면 맡기지 않는다. 통과하면 경로를 `task` 앞에 적는다.
- `DelegationTargetsInstructions.HEADER` 에 "붙여 넣은 글을 근거나 원문으로 넘길 때는 요약하지 말고 `with_user_message` 를 켠다" 를 더한다.

### 3. 테스트 `McpDelegateUserMessageTest`

- 8,000자 메시지가 바이트 그대로 저장되고 맡은 실행 입력에 경로가 적힌다.
- 그룹 공개 에이전트, 다른 사용자의 에이전트로 맡기면 첨부와 실행이 생기지 않고, 이미 만든 첨부가 있어도 경로가 넘어가지 않는다.
- 질문 없는 루트는 거절된다. 같은 실행에서 다시 부르면 첨부가 하나다.

## 검증

```bash
cd backend && ./gradlew test --tests '*McpDelegateUserMessageTest' --tests '*McpToolServiceTest' --tests '*McpDelegateWaitTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/attachment/application/SentTextAttachments.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpDelegateOriginal.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpDelegateUserMessageTest.java` | 신규 |
| `docs/features/agent/agent-team/README.md` | 수정 |
