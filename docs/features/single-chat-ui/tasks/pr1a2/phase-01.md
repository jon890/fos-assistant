# Phase 01. Control Plane 의 기본 대화 할 일 API 와 elsewhere

**Execution profile**: standard

## 목표

기본 대화가 할 일과 제안, 보관함 대화의 기다리는 것을 읽을 API 를 만든다. 화면(phase 02)이 이 응답으로만 그린다.

**범위 외**: 화면, 위 막대 한 줄(PR1b), 상태를 바꾸는 할 일 API(지금 `FollowUpController` 그대로).

## 컨텍스트

**요구사항**: REQ4(할 일과 제안이 기본 대화의 카드), REQ6(맡긴 일 카드 응답의 셈), REQ13(다른 대화의 승인과 넘기기를 기본 대화에서 처리)

**근거 문서**: `docs/features/single-chat-ui/spec.md`, `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」, 「할 일과 알림의 새 자리(PR1)」

- 층 순서(`TopLevelPackageOrder.ORDER`): `usage` < `chat` < `followup` < `connector`. 위층만 아래층을 부른다.
- `FollowUpService` 는 496줄이다(Java 파일 상한 500). 새 읽기는 새 클래스에 둔다.
- 대화의 목적은 `Conversation.purpose()`(`ConversationPurpose.ROOM`)로 본다. 주인 확인은 `ConversationAccess.requireOwn(user, UUID)`.
- 보관함 대화의 제목과 지움 여부는 `OwnConversations.activeOf(user, ids)` 로 읽는다(`ApprovalCandidates` 가 같은 길을 쓴다).

## 의도 메모

- 두 API 모두 기본 대화가 아닌 대화를 물으면 비어 있다. 보관함 대화는 PR1b 뒤 읽기 전용이라 이 절이 필요 없다.
- `follow_up.proposed_by_execution_id` 는 하위 실행일 수 있어 루트 실행 번호(`treeRootId`)로 바꿔 답 아래 자리를 정한다.

## 작업 항목

### 1. `GET /api/v1/chat/conversations/{id}/follow-ups`

- `followup.application.dto.FollowUpSnapshot` 에 `proposedByExecutionId` 를 더한다(`FollowUpService.snapshots` 한 곳에서 채운다).
- `usage.execution.application.ExecutionAgentQuery` 에 실행 번호별 루트 실행 번호를 읽는 `treeRootIdsOf` 를 더한다.
- `followup.application.RoomFollowUps`(새): 기본 대화면 `FollowUpService.openAndProposedOf` 의 줄마다, 그 줄의 대화가 기본 대화이고 제안한 실행이 있으면 그 루트 실행 번호를 붙인다.
- `followup.presentation.ConversationFollowUpController`(새)와 응답 `RoomFollowUpView(FollowUpView followUp, Long answerExecutionId)`.

### 2. 맡긴 일 카드 응답의 `elsewhere`

- `TaskCardsView` 에 `elsewhere: List<ElsewhereWaiting>` 를 더한다. `ElsewhereWaiting(UUID conversationId, String title, int approvals, int handoffs)`.
- `connector.handoff.infra.ConnectorHandoffRepository` 에 그 사용자의 다른 대화에서 기다리는 승인(`PENDING`, `UNKNOWN`)과 열린 넘기기 줄을 읽는 쿼리.
- `connector.handoff.application.ElsewhereWaits`(새)가 대화마다 세고 지우지 않은 보관함 대화만 남긴다. 최근 고친 대화가 앞이다.
- 기본 대화인지는 `ElsewhereWaits` 가 본다. `ConnectorHandoffController.tasks` 는 결과를 붙이기만 한다.

### 3. 테스트

- `DelegatedTaskCardsTest` 옆 `ElsewhereWaitsTest`: 기본 대화를 물으면 보관함의 기다리는 승인(`PENDING`, `UNKNOWN`)과 열린 넘기기를 세고, 끝난 승인, 닫힌 넘기기, 지운 대화, 기본 대화 자신의 줄은 빼고, 다른 대화를 물으면 비어 있다.
- `RoomFollowUpsTest`: 기본 대화의 답이 제안한 줄과 그 답이 맡긴 하위 실행이 제안한 줄에 루트 실행 번호, 다른 대화의 제안은 번호 없음, 기본 대화가 아니면 빈 목록, 남의 대화는 `CONVERSATION_NOT_FOUND`.

## 검증

```bash
cd backend && ./gradlew test --tests '*ElsewhereWaitsTest' --tests '*RoomFollowUpsTest' --tests '*DelegatedTaskCardsTest' --tests '*ArchitectureRules*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/followup/application/dto/FollowUpSnapshot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/RoomFollowUps.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/followup/presentation/ConversationFollowUpController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/followup/presentation/FollowUpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionAgentQuery.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ElsewhereWaits.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/domain/WaitingRow.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 (응답의 새 칸) |
| `backend/src/main/java/com/bifos/assistant/followup/application/dto/RoomFollowUp.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardsView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/ElsewhereWaiting.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ElsewhereWaitsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/followup/RoomFollowUpsTest.java` | 신규 |
