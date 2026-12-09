# Phase 02. 카드 서비스와 목록, 그대로 둠 API

**Execution profile**: standard

## 목표

`FollowUpConfirmCards`(show, list, keep)와 두 API 를 만든다. 카드를 만드는 도구 연결은 PR3 이라 이 PR 만 배포돼도 카드가 생기지 않는다.

**범위 외**: 끝내기 도구의 실행 나누기(PR3), 화면(PR2).

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ5, REQ10, REQ11

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/design.md` 의 "카드 저장", "카드 상태", "API", "실패와 일관성"

- 사용자 줄 잠금은 `FollowUpAgentRequests.openNow` 와 같이 `AppUserRepository.findByIdForUpdate` 를 쓴다.
- 사건은 `ReactionLedger.append` 로 부르는 쪽 트랜잭션 안에서 넣는다. `DecisionFeedbackRecorder` 는 쓰지 않는다.
- 대화 권한은 `ConversationAccess.requireOwn` 이다(`RoomFollowUps` 와 같다).
- 계약은 `contracts/control-plane/chat.yaml`(목록), `proactive.yaml`(그대로 둠)이고, `openapi.yaml` 에 경로를 연결하고 `contracts/changes/follow-up-confirm-card-pr1.minor.md` 를 더한다.

## 의도 메모

- 카드가 없을 때의 404 는 새 오류 code 를 만들지 않고 `FOLLOW_UP_NOT_FOUND` 를 쓴다. 화면은 404 와 409 모두 다시 읽기만 한다.
- 상한은 `FollowUpAgentRequests.MAX_DIRECT_PER_EXECUTION` 을 그대로 쓴다.

## 작업 항목

### 1. 계약

목록 `GET /api/v1/chat/conversations/{conversationId}/follow-up-confirms` 와 그대로 둠 `POST /api/v1/follow-ups/{id}/confirms/{answerExecutionId}/keep`, 스키마 `FollowUpConfirmView` 와 상태 enum `FollowUpConfirmState`.

### 2. `FollowUpConfirmCards`

`show(owner, conversationId, rootExecutionId, followUpId)` 는 사용자 줄 잠금, 할 일 다시 읽기(`NOT_OPEN`), 같은 대화의 누르지 않은 카드(`EXISTS`), 상한(`TOO_MANY`), 넣기(`SHOWN`, 열쇠 중복이면 `EXISTS`) 순서다.
`list(user, conversationPublicId)` 는 카드 상태 표대로 상태를 정하고 `ASK` 전부와 그 밖의 최근 100장을 만든 순으로 낸다.
`keep(user, followUpId, answerExecutionId)` 는 카드가 없거나 할 일 줄이 없으면 404, `OPEN` 이 아니면 409 이고, 할 일 줄을 잠근 뒤 그대로 둠 사건을 넣는다.

### 3. 컨트롤러

`ConversationFollowUpController` 에 목록, `FollowUpController` 에 그대로 둠을 더한다.

### 4. 테스트 `FollowUpConfirmCardsTest`

카드 상태 표의 모든 줄, 제목을 고친 뒤 목록 값, 그대로 둠의 404 와 409 와 두 번 누름, 남의 대화 거절, 같은 답과 같은 할 일 두 번, 같은 대화 다른 답의 누르지 않은 카드, 상한 넘김, 나란한 호출, 잠금 전에 끝낸 할 일, 그대로 둠이 상한에 들지 않음, 끝냄 뒤 완료한 일 API, 할 일 목록 API 가 카드 전과 같음, 대화를 지우면 카드 사건이 지워짐. 목록과 그대로 둠 응답은 계약과 대조한다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*FollowUpConfirmCardsTest' --tests '*ContractPathsTest' --tests '*ErrorCodeContractTest'
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/proactive.yaml` | 수정 |
| `contracts/changes/follow-up-confirm-card-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpConfirmCards.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/followup/infra/FollowUpRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/followup/presentation/ConversationFollowUpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/followup/presentation/FollowUpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/followup/presentation/FollowUpDtos.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/followup/FollowUpConfirmCardsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/ProactiveResponseContractTest.java` | 수정 (컨트롤러 생성자) |
