# Phase 02. 답 API 와 카드 응답의 질문

**Execution profile**: standard

## 목표

사람이 카드에서 고른 답을 받아 저장하고 멈춘 하위 작업의 다시 실행을 청하며, 카드 응답에 질문과 그 상태를 넣고 열린 질문이 있는 줄을 확인 필요로 보인다.

**범위 외**: 질문 카드 화면(PR3).

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/agent/delegated-ask/design.md` 의 "답하기", "카드 응답"

- 일 그만두기 API 본보기는 `connector/handoff/presentation/ConnectorHandoffController.java` 의 `/works/{workId}/stop` 이다. 답 API 는 `orchestration` 의 presentation 에 둔다.
- 카드 조립은 `connector/handoff/application/WorkTaskCards.java` 다. 줄 상태는 `WorkCardState.line(status, previous, needsAction)` 이 계산한다. `DelegatedTaskCards.java` 는 상한에 가까워 고치지 않는다.

## 의도 메모

- 답 API 는 카드를 다시 만들지 않는다. 카드를 만드는 `WorkTaskCards` 는 `connector`(층 위)라 `orchestration` 이 부르지 않는다. 화면은 카드 조회를 다시 읽는다.
- 그만두기와 답은 같은 사용자 잠금에서 줄 상태를 보고 바꾼다(rule-68).

## 작업 항목

### 1. `orchestration/application/DelegatedAskAnswers.java` 와 `orchestration/presentation/DelegatedAskController.java`

`POST /api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer`. 본문 `answers` 는 질문마다 고른 값의 배열이다. 요청자의 그 대화의 일과 그 일의 하위 작업 실행의 질문이 아니면 `CONVERSATION_NOT_FOUND`. 답 수와 하나 고르기, 길이를 검사해 400. 사용자 잠금 안에서 줄이 끝 상태면 409 와 닫힘 문구, 이미 답했으면 409 와 "이미 답했어요". 저장 뒤 알림을 읽음으로 바꾸고, 커밋 뒤 `SubtaskScheduler.requestResume` 을 부른다.

### 2. 카드 응답의 `asks`

`SubtaskLineView` 와 `TaskCardView` 에 `asks` 를 더한다. 줄은 그 하위 작업의 질문, 카드는 줄마다의 것을 모은 것이다. 열린 질문이 있는 `PAUSED` 줄은 확인 필요다. 하위 작업이 하나인 일도 열린 질문이 있으면 30초 전에 카드다.

### 3. 이 phase 를 검증하는 `DelegatedAskResumeTest`, `WorkTaskCardsTest`

답 API 로 답하면 멈춘 줄이 같은 session 으로 다시 돌고 대화 메시지가 늘지 않는다. 두 번 답하면 409, 그만둔 줄에 답하면 409 다. 카드 응답에 질문과 상태(`OPEN`, `ANSWERED`, `CLOSED` 와 `STOPPED`, `ENDED`)가 나오고, 하위 작업 하나인 일이 30초 전에 카드로 나온다. `WorkTaskCardsTest` 는 바뀐 생성자에 맞춘다.

## 검증

```bash
cd backend && ./gradlew test --tests '*DelegatedAskResumeTest' --tests '*WorkTaskCardsTest' --tests '*WorkCardStateTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAskAnswers.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/presentation/DelegatedAskController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/DelegatedAskView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/DelegatedAskResumeTest.java` | 수정 |
