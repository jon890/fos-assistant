# Phase 04. 계약과 "지금 반영" API

**Execution profile**: standard

## 목표

계약을 먼저 고치고, 대기 줄 응답에 판단 상태를, 행 조각에 `line` 을 보이고, `LATER` 글 하나를 도는 답에 넣는 `POST .../pending/{pendingId}/steer` 를 연다(REQ3, REQ8).

**범위 외**: 화면(화면 PR).

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "API 와 계약", `contracts/README.md`

- 계약 파일: `contracts/control-plane/common.yaml` 의 `PendingMessageView`, `chat.yaml` 의 `SteerView`, `PendingMessageRequest`, 행 조각 스키마. 조각 파일은 `contracts/changes/`.
- 컨트롤러: `chat/nextturn/presentation/PendingMessageController.java`, 응답 DTO 는 `chat/turn/presentation/ChatDtos` 의 `PendingQueueView`.
- `ContractPathsTest` 가 계약과 컨트롤러 경로를 대조한다.

## 작업 항목

#### 1. 계약

설계 "API 와 계약" 표 그대로. 새 독립 스키마 `PendingJudgment`, 새 경로, `SteerView.state` 설명의 새 값 셋, 조각의 `line`, `steer` 설명, `contracts/changes/mid-turn-message-server.minor.md`.

### 2. 응답

`PendingQueueView` 의 글마다 `judgment`(없으면 빼고 `steering` 은 그대로), 이력 행 조각에 `line`.

### 3. `PendingMessageService.steerNow(user, conversationId, pendingId)`

설계 "지금 반영" 표: 남의 대화와 없는 대화 404, 없는 글 `PENDING_MESSAGE_NOT_FOUND`, `LATER` 가 아니면 `VALIDATION_FAILED`, 다른 글이 판단이나 steer 응답을 기다리면 `CONVERSATION_BUSY`, 넣을 turn 이 없으면 바꾸지 않고 200, 그 밖에는 `steering` 을 세우고 지금 turn 의 루트로 steer. 기능이 그 사용자에게 꺼졌으면 `VALIDATION_FAILED`.

### 4. 테스트

`PendingMessageControllerTest`(위 표의 경우마다), 계약 대조 테스트, 이력 응답에 `line` 이 보이는 테스트.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*PendingMessageController*' --tests '*ContractPaths*' --tests '*ChatHistory*'
node scripts/checks/check-contracts.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/common.yaml` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/mid-turn-message-server.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/presentation/PendingMessageController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/PendingMessageService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/presentation/PendingMessageControllerTest.java` | 수정 |
