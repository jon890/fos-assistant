# Phase 03. 사용자와 기간으로 맡긴 일 카드와 일 카드를 읽는 입구

**Execution profile**: standard

## 목표

`connector.handoff` 에 `FinishedTaskCards` 를 두어 사용자의 최근 대화에서 맡긴 일 카드와 일 카드를 대화의 카드 응답과 같은 계산으로 만들고, 카드마다 끝난 시각과 묶인 실행 번호, 승인 줄 번호를 함께 돌려준다.
완료한 일의 맡긴 일 줄 상태가 대화의 카드와 어긋나지 않게(설계 DECISION3), 카드 안의 쓰기와 승인을 그 줄에 넣을 수 있게(설계 DECISION15) 하려는 것이다.

**범위 외**: 끝난 카드만 고르기, 사람이 있는 카드 판정, 줄 만들기(phase 04).

## 컨텍스트

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "줄이 되는 것과 되지 않는 것(PR1)", "실패와 일관성" 의 질의 범위, 결정 DECISION3, DECISION15

- 카드 계산은 `DelegatedTaskCards.read(user, conversationId)` 한 벌이다. 대화 하나의 넘기기와 승인 줄, 맡겨 만든 실행, 이어 간 turn, 일 카드(`WorkTaskCards.build`)를 모두 읽는다.
- **대화마다 그 계산을 한 번 부른다.** 설계 "실패와 일관성" 은 대화 묶음 단위로 한 번에 읽으라고 했으나, 카드 계산은 대화마다의 질의(이어 간 turn, 같은 플러그인 호출, 결과 답 자리, 일 목록)로 짜여 있다. 묶음 읽기로 바꾸면 그 계산을 두 벌로 만들거나 크게 고쳐야 해 설계 DECISION3(한 벌)과 PR 크기 상한을 함께 지키지 못한다. 대신 읽을 대화를 줄인다.
  - 후보 대화는 그 사용자의 실행 가운데 `from` 7일 전 이후에 시작한 실행의 대화 전부와, 부르는 쪽이 넘긴 대화(그 기간에 실행한 승인 줄의 대화)다. 위임 없이 루트 turn 이 넘기기만 연 카드(`DelegatedTaskCards.build` 의 `its.stream().anyMatch(TaskActionRow::handoff)`)도 잡으려고 `delegation_key` 로 좁히지 않는다. 색인 `ix_execution_user_started (user_id, started_at DESC)` 를 탄다.
  - 점검 대화(`ConversationPurpose.CHECKS`)는 사람이 없는 일이라 읽지 않는다. 대화 종류는 phase 01 의 `ConversationFacts.of` 로 한 번에 읽는다.
  - 질의 수는 후보 대화 수에 비례하고, 대화 하나의 계산 비용은 대화 화면의 카드 응답 한 번과 같다(그 대화의 기록 전체를 읽는다). 지난 대화 정리(지난 대화 없애기 PR2, #1234)가 main 에 들어간 뒤에는 사람이 있는 대화가 기본 대화 하나라 읽는 대화가 한둘이 된다. 그 전에는 최근 7일에 쓴 보관함 대화 수만큼 읽는다. 이 결정과 전제는 phase 05 가 설계 문서의 "실패와 일관성" 에 고쳐 적는다.
- 카드의 끝난 시각:
  - 맡긴 일 카드는 카드에 묶인 실행(`members`, 기준 실행과 그 아래, 이어 간 turn)의 `finished_at`, 카드 안 넘기기 줄의 `closedAt`, 카드 안 승인 줄의 `executed_at` 가운데 가장 늦은 것이다. 카드가 끝 상태면 묶인 실행이 모두 끝났으므로 설계의 "기준 실행과 이어 간 turn" 과 같은 값이거나 더 늦다. 이 차이도 phase 05 가 설계에 적는다.
  - 일 카드는 결과 답 정리가 끝난 때(`ResultDelivery.lastAttemptFinishedAt`)이고, 결과 답이 없으면 `workStoppedAt`, 그 밖은 `workFinishedAt` 이다. `WorkSubtaskView` 와 `ResultDeliveryReads.byWork` 를 다시 읽는다.
- `TaskActionRow` 에는 지금 승인 실행 시각이 없다. 레코드에 `Instant executedAt` 을 더하고 `ConnectorHandoffRepository.findTaskRows` 의 `select new` 에 `a.executedAt` 을 더한다. 이 레코드를 만드는 곳은 그 JPQL 하나뿐이다(`git grep "new TaskActionRow("` 0건).
- 일 카드의 묶인 실행은 그 일의 하위 작업 실행과 그 아래(`subtask_id` 가 그 일의 하위 작업 번호인 실행)다. `read` 가 이미 `runs` 로 나눠 둔다.
- 일 카드의 사람 판정 기준 실행은 하위 작업 실행이다. 첫 하위 작업의 실행 번호(`runs` 가운데 그 일의 것 아무거나, 루트가 같다)를 준다.

## 의도 메모

- 카드 응답 레코드(`TaskCardView`)에 칸을 더하는 안은 기각했다. 웹이 받는 공개 응답이라 완료한 일 전용 칸이 대화 응답에 섞인다.
- `DelegatedTaskCards` 의 중첩 레코드(`Read`, `Built`, `Card`)를 package-private 으로 여는 안은 기각했다. `@Service` 의 중첩 타입은 private 이어야 한다(rule-25, `ArchitectureRules.SERVICES_DO_NOT_EXPOSE_NESTED_TYPES`, 기준 파일 갱신 없음). 밖으로 낼 묶음은 `application/dto` 의 public record 로 둔다.
- 결과를 모르는 승인처럼 사람이 확인할 일이 남은 카드는 상태가 확인 필요라 끝난 카드가 아니다. 상태 판정은 그대로 둔다.

## 작업 항목

### 1. `TaskActionRow` 에 승인 실행 시각

- `backend/src/main/java/com/bifos/assistant/connector/handoff/domain/TaskActionRow.java`(수정): 마지막 칸 `Instant executedAt` 과 Javadoc `@param`.
- `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java`(수정): `findTaskRows` 의 select 에 `a.executedAt`. 사용자의 후보 대화 번호를 읽는 질의는 실행 저장소에 둔다(아래).
- `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/TaskExecutionRepository.java`(수정): JPQL `select distinct e.conversationId from AgentExecution e where e.userId = :userId and e.startedAt >= :since and e.conversationId is not null` 인 `findConversationIdsStartedSince(userId, since)`.

### 2. `DelegatedTaskCards` 가 카드마다의 묶음을 내보낸다

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardBundle.java`(신규): `record TaskCardBundle(TaskCardView view, List<TaskActionRow> rows, List<AgentExecution> members)`. 맡긴 일 카드는 `rows` 가 그 카드의 판정 줄(`its`), `members` 가 그 카드에 묶인 실행(`build` 의 `entry.getValue()`)이다. 일 카드는 `rows` 가 그 일의 하위 작업 실행이 낸 판정 줄, `members` 가 그 일의 하위 작업 실행과 그 아래(`subtask_id` 가 그 일의 `subtasks[].subtaskId` 가운데 하나인 실행)다.
- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java`(수정):
  - private `Card` 레코드에 `List<AgentExecution> members` 를 더하고 `build` 가 `entry.getValue()` 를 넣는다.
  - private `Read` 레코드에 하위 작업 실행 `runs` 와 그 판정 줄 `runRows` 를 더한다.
  - package-private 메서드 `List<TaskCardBundle> bundles(CurrentUser user, Long conversationId)` 를 더한다. `read` 를 한 번 불러 맡긴 일 카드와 일 카드를 모두 묶음으로 바꾼다. public 메서드의 동작은 바꾸지 않는다.
  - 파일이 500줄을 넘지 않는지 `wc -l` 로 본다. 넘으면 일 카드 묶음 만들기를 `FinishedTaskCards` 쪽으로 옮긴다(그때는 `bundles` 가 `runs`, `runRows` 를 묶음과 함께 돌려주도록 dto 에 칸을 더한다).

### 3. `FinishedTaskCards` 신규

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/FinishedTaskCard.java`(신규):
  `record FinishedTaskCard(String key, Long taskId, Long workId, Long conversationId, TaskCardState state, AgentLabel agent, Instant finishedAt, Long anchorExecutionId, Long answerExecutionId, Long anchorMessageId, Long resultExecutionId, Long resultMessageId, String errorCode, Set<Long> executionIds, Set<UUID> actionIds)`.
  - `key` 는 웹 `taskCardKey` 와 같은 `task:<taskId>`, `work:<workId>` 다.
  - `finishedAt` 은 끝 상태(`SUCCEEDED`, `FAILED`, `STOPPED`)일 때만 차고, 아니면 null.
  - `errorCode` 는 실패 카드의 상태를 정한 실행의 `errorCode()` 다. 그 실행은 `members` 가운데 부모가 없고(`parentExecutionId() == null`) 기준 실행이 아닌 실행(이어 간 turn 의 루트)이 있으면 그 가운데 가장 늦게 시작한 것, 없으면 기준 실행(`view.taskId()` 번호의 실행)이다. 일 카드는 null.
  - `actionIds` 는 카드 안 판정 줄 가운데 승인 줄(`TaskActionRow.approval()`)의 공개 번호다.
- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/FinishedTaskCards.java`(신규, `@Service`):
  `@Transactional(readOnly = true) List<FinishedTaskCard> since(CurrentUser user, Instant from, Collection<Long> moreConversations)`.
  후보 대화를 위 컨텍스트대로 정하고, 점검 대화를 빼고, 대화마다 `delegatedTaskCards.bundles(user, id)` 를 불러 맡긴 일 카드와 일 카드를 모두(끝나지 않은 카드 포함) 돌려준다. 끝나지 않은 카드도 주는 까닭은 부르는 쪽이 그 카드에 묶인 쓰기와 승인을 아직 숨겨야 하기 때문이다(설계 "줄이 되는 것과 되지 않는 것" 의 표).

### 4. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/connector/handoff/FinishedTaskCardsTest.java`(신규, `@BackendIntegrationTest`, `TestClock`). 준비 도우미는 `DelegatedTaskCardsTest` 와 `WorkTaskCardsTest` 의 것을 따른다.
  - 끝난 맡긴 일 카드 하나: 상태, `key`, `finishedAt` 이 기준 실행과 이어 간 turn 가운데 늦은 끝 시각인지, 카드 안 승인의 `executed_at` 이 더 늦으면 그것인지, `executionIds` 에 기준 실행과 이어 간 turn 이 드는지, `actionIds` 에 카드 안 승인 줄이 드는지. 같은 준비 데이터에서 `DelegatedTaskCards.cards(user, conversationId)` 의 같은 열쇠 카드와 상태가 같은지 단언한다
  - 위임 없이 루트 turn 이 넘기기만 열었다가 "다 했어요" 로 닫은 카드: 목록에 있고 `anchorExecutionId` 가 그 루트다
  - 실패한 맡긴 일 카드: `errorCode` 가 실행의 오류 코드다
  - 실행 중인 카드: `finishedAt` 이 null 이고 목록에는 있다
  - 일 카드 하나: `work:<번호>`, 결과 답 정리 시각이 `finishedAt` 이다
  - 점검 대화의 카드와 남의 카드는 없다
  - 후보 기간(`from` 7일 전) 앞에 시작한 맡긴 일만 있는 대화는 읽지 않는다
- `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskCardsTest.java` 는 고치지 않고 다시 돌려 대화의 카드 응답이 그대로인지 본다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*FinishedTaskCardsTest' --tests '*DelegatedTaskCardsTest' --tests '*DelegatedTaskStopTest' --tests '*WorkTaskCardsTest' --tests '*ElsewhereWaitsTest' --tests '*ArchitectureRulesTest')
wc -l backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/handoff/domain/TaskActionRow.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/TaskExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardBundle.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/FinishedTaskCard.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/FinishedTaskCards.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/FinishedTaskCardsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/testsupport/FinishedWorkFixture.java` | 수정 (넘기기 줄 도우미, 일과 결과 답 정리) |
