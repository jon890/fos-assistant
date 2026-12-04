# Phase 01. 원본 모듈마다 사용자와 기간으로 끝난 기록을 읽는 입구

**Execution profile**: standard

## 목표

완료한 일이 읽을 네 원본 가운데 셋(닫은 할 일, 승인해 실행한 줄, 결과가 찬 작업 기록)과 보조 조회(대화 사실, 답 본문, 사람 없는 루트)를 사용자와 기간으로 읽는 공개 입구를 만든다.
다음 phase 의 `finishedwork` 가 이 입구만 불러 저장소를 직접 쓰지 않게 하려는 것이다.

**범위 외**: 맡긴 일 카드 읽기(phase 02, 03), 모으기와 분류(phase 04), API(phase 04).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/chat/todo-screen/spec.md`, `docs/features/chat/todo-screen/design.md` 의 "책임과 경계", "줄이 되는 것과 되지 않는 것(PR1)", "실패와 일관성"

- 완료한 일 범위의 첫 순간 `from` 은 서비스 시간대 날짜로 6일 전 0시다. 이 phase 의 입구는 `from` 을 인자로 받기만 한다.
- **질의 하한 넓히기.** 끝난 시각 칸에 색인이 없는 원본은 사용자 색인과 만든 시각으로 넓게 읽고 끝난 시각으로 다시 고른다. 넓히는 폭은 7일이다(`from` 의 7일 전부터 만든 줄). 7일 넘게 걸린 쓰기와 승인은 드물고, 빠져도 작업 기록 화면에는 남는다. 이 값은 각 입구의 상수 `CREATED_WINDOW = Duration.ofDays(7)` 로 두고 Javadoc 에 까닭을 적는다.
  - `work_log`: 색인 `idx_work_log_user_occurred (user_id, occurred_at)`. 조건 `user_id = ? and occurred_at >= from-7일 and result is not null and result_at >= from and kind in (WRITE, SEND, BROWSER)`
  - `connector_action`: 색인 `idx_connector_action_user_created (user_id, created_at)`. 조건 `user_id = ? and created_at >= from-7일 and decided_at is not null and status in (SUCCEEDED, FAILED, UNKNOWN) and executed_at >= from`
  - `follow_up`: 색인 `idx_follow_up_user_status (user_id, status)`. 조건 `user_id = ? and status in (DONE, DROPPED) and closed_at >= from`. 하한을 넓히지 않는다
- 이 phase 의 질의는 JPQL 파생 질의나 이식 가능한 JPQL 이다. MySQL 방언과 동적 조건을 쓰지 않아 `RepositoryQueryMysqlTest` 에 더하지 않는다([rule-51](../../../../../code-rules/rule-51.md)). 네이티브 질의를 쓰게 되면 그 테스트에 더한다.
- 파일 길이 상한 500줄([rule-44](../../../../../code-rules/rule-44.md)). `FollowUpService`(488줄), `ConnectorActionDetails`(424줄), `ContentDraftJobs`(444줄)는 늘리지 않거나 몇 줄만 더한다. 새 읽기는 새 클래스로 둔다.
- 작업 기록 저장소는 `worklog` 밖에서 쓰지 못한다(`WorkLogPlacementTest`). 그 테스트의 메서드 목록 `READS_AND_INSERT` 에 새 질의 이름을 더한다.
- 하위 기능 순서(`SubFeatureOrder`): `connector` 는 `connection, site, briefing, oauth, action, financial, contentdraft, secret, approval, offer, handoff` 순이다. 승인 줄 읽기는 `action` 과 `contentdraft` 를 함께 써야 하므로 `connector.approval` 에 둔다.

## 의도 메모

- 승인 줄의 원고 저장 여부는 도구 이름이나 인자로 고르지 않는다. 지금 승인 목록 응답(`ConnectorActionController.list`)처럼 `contentdraft` 의 job 링크로 정한다.
- 승인 카드 앞붙임(`connector-card:`, `browser-card:`)은 지금 `connector.action` 의 package-private 상수(`ConnectorWorkLogs.CARD_PREFIX`, `BrowserPageActRunner.KEY_PREFIX`)다. `BrowserPageActRunner` 는 클래스도 package-private 이라 상수만 public 으로 바꿔서는 밖에서 읽지 못한다. 두 값을 public 클래스 `ConnectorWorkLogs` 의 `public static final` 상수 `CARD_PREFIX`, `BROWSER_CARD_PREFIX` 로 모으고 `BrowserPageActRunner.KEY_PREFIX` 는 `ConnectorWorkLogs.BROWSER_CARD_PREFIX` 를 가리킨다. 같은 값을 두 벌 두지 않는다.
- 공개 유틸 클래스는 application 에 두지 못한다(`PackageLayoutRules` 의 "public 클래스인데 Spring 빈이 아니다", [rule-70](../../../../../code-rules/rule-70.md)). 순수 계산은 `domain` 에 둔다. 서비스 안의 중첩 타입은 private 이어야 한다(rule-25, `ArchitectureRules.SERVICES_DO_NOT_EXPOSE_NESTED_TYPES`). 응답 record 는 `application/dto` 에 둔다.
- 승인 묶음의 대상 이름(`itemLabel`)은 뒤 PR 이 더한다(index 의 deferred). 이 phase 의 `FinishedApproval` 에는 그 칸이 없다.

## 작업 항목

### 1. 닫은 할 일 읽기

- `backend/src/main/java/com/bifos/assistant/followup/application/dto/ClosedFollowUp.java`(신규): `record ClosedFollowUp(UUID publicId, Long conversationId, Long proposedByExecutionId, String title, Instant dueAt, FollowUpStatus status, Instant closedAt)`. `toString` 은 제목을 빼고 번호와 상태만 낸다(`FollowUpSnapshot` 과 같다).
- `backend/src/main/java/com/bifos/assistant/followup/infra/FollowUpRepository.java`(수정): `List<FollowUp> findByUserIdAndStatusInAndClosedAtGreaterThanEqual(Long userId, Collection<FollowUpStatus> statuses, Instant from)`.
- `backend/src/main/java/com/bifos/assistant/followup/application/ClosedFollowUps.java`(신규, `@Service`): `@Transactional(readOnly = true) List<ClosedFollowUp> since(Long userId, Instant from)`. `DONE`, `DROPPED` 만 읽는다. 끝난 시각 내림차순.

### 2. 결과가 찬 작업 기록 읽기

- `backend/src/main/java/com/bifos/assistant/worklog/application/dto/SettledWorkLog.java`(신규): `record SettledWorkLog(UUID publicId, Long executionId, UUID conversationPublicId, WorkLogKind kind, String target, String summary, String sourceKey, WorkLogResult result, Instant resultAt)`. 원문 칸은 넣지 않는다.
- `backend/src/main/java/com/bifos/assistant/worklog/infra/WorkLogRepository.java`(수정): JPQL `findSettled(userId, kinds, occurredFrom, resultFrom)`. 위 컨텍스트의 조건이다.
- `backend/src/main/java/com/bifos/assistant/worklog/application/WorkLogReads.java`(신규, `@Service`): `@Transactional(readOnly = true) List<SettledWorkLog> settledWrites(Long userId, Instant from)`. 종류는 `WRITE`, `SEND`, `BROWSER` 만 넘긴다(`SHELL`, `SECRET` 은 읽지 않는다, 스펙 DECISION19).
- `backend/src/test/java/com/bifos/assistant/architecture/WorkLogPlacementTest.java`(수정): `READS_AND_INSERT` 에 `findSettled` 를 더한다.

### 3. 사람이 승인해 실행한 줄 읽기

- `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java`(수정): 파생 질의나 JPQL `findDecidedExecuted(userId, statuses, createdFrom, executedFrom)`. 위 컨텍스트의 조건이다. 467줄이라 질의 하나만 더한다.
- `backend/src/main/java/com/bifos/assistant/connector/contentdraft/application/ContentDraftJobs.java`(수정): `Set<UUID> linkedActions(Long userId, Collection<UUID> actionIds)` 를 더한다. 지금 `summaries` 가 쓰는 job 링크 질의를 사용자와 줄 번호로 읽는다(대화를 묻지 않는다). 파일이 500줄을 넘으면 새 클래스 `ContentDraftActionLinks` 로 둔다.
- `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinishedApproval.java`(신규): `record FinishedApproval(UUID publicId, Long originExecutionId, Long conversationId, String connectorId, String pluginName, String toolName, String title, ToolRisk risk, ActionStatus status, Instant executedAt, boolean contentDraft)`. `pluginName` 은 그 커넥터 manifest 의 `title()`, manifest 를 읽지 못했거나 비었으면 `connectorId` 다.
- `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java`(신규, `@Service`): `@Transactional(readOnly = true) List<FinishedApproval> since(Long userId, Instant from)`. 제목은 `ConnectorActionDetails.view(action, ConnectorActionDetails.readManifest(catalog, connectorId))` 의 `title()` 이다. 승인 카드와 같은 규칙이고, 커넥터마다 manifest 를 한 번 읽는다.
- `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorWorkLogs.java`(수정): `CARD_PREFIX` 를 `public static final` 로 바꾸고 `public static final String BROWSER_CARD_PREFIX = "browser-card:"` 를 더한다.
- `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java`(수정): `KEY_PREFIX = ConnectorWorkLogs.BROWSER_CARD_PREFIX`.

### 4. 보조 조회

- `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/ConversationFact.java`(신규): `record ConversationFact(Long id, UUID publicId, ConversationPurpose purpose, boolean deleted)`. `deleted` 는 `deleted_at` 이나 `purged_at` 이 찬 대화다.
- `backend/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationFacts.java`(신규, `@Service`): `Map<Long, ConversationFact> of(Long userId, Collection<Long> ids)` 와 `Map<UUID, ConversationFact> byPublicIds(Long userId, Collection<UUID> publicIds)`. 남의 대화는 맵에 없다. `ConversationRepository` 에 번호 목록과 공개 번호 목록으로 읽는 파생 질의를 더한다(`backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ConversationRepository.java` 수정).
- `backend/src/main/java/com/bifos/assistant/chat/conversation/application/AnswerTexts.java`(신규, `@Service`): `Map<Long, String> ofExecutions(Long conversationId, Collection<Long> executionIds)`(그 실행의 가장 늦은 `ASSISTANT` 메시지 본문)와 `Map<Long, String> ofMessages(Long conversationId, Collection<Long> messageIds)`. 본문은 엔티티의 `content()` 로 연다. `ChatMessageRepository` 에 `findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc` 를 더한다(`backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` 수정). 색인 `ix_chat_message_conversation (conversation_id, id)` 를 탄다.
- `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionAgentQuery.java`(수정): `Set<Long> attendedRoots(Collection<Long> rootIds)` 는 줄이 있고 `unattended` 가 거짓인 루트 번호다. 줄이 없는 루트는 들지 않는다(사람이 없는 쪽, `SessionOwnerResolver.unattendedTree` 와 같은 규칙). 지금 `executions.findAllById` 로 읽는다.

### 5. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/testsupport/FinishedWorkFixture.java`(신규): 완료한 일 테스트들이 할 일, 승인 줄, 작업 기록, 실행, 답을 끝난 시각까지 정해 넣는 도우미. 뒤 phase 의 테스트도 쓴다.

- `backend/src/test/java/com/bifos/assistant/followup/ClosedFollowUpsTest.java`(신규, `@BackendIntegrationTest`): `from` 바로 앞과 바로 뒤에 닫은 할 일, `REJECTED`, `PROPOSED`, `OPEN`, 남의 할 일을 만들고 `since` 가 `from` 이후의 `DONE`, `DROPPED` 둘만 주는지 본다.
- `backend/src/test/java/com/bifos/assistant/worklog/WorkLogReadsTest.java`(신규): 종류 다섯과 결과 빈 줄, `result_at` 경계 앞뒤, 남의 줄을 넣고 결과가 찬 `WRITE`, `SEND`, `BROWSER` 만 나오는지 본다. 줄은 `WorkLogWriter` 로 넣는다.
- `backend/src/test/java/com/bifos/assistant/connector/approval/FinishedApprovalsTest.java`(신규): `SUCCEEDED`, `FAILED`, `UNKNOWN`(승인함), `REJECTED`, `EXPIRED`, 승인하지 않은 `PENDING`, 실행 시각이 `from` 앞인 줄, 남의 줄을 만들고 앞의 셋만 나오는지, 제목과 `pluginName` 이 채워지는지, 원고 저장 job 링크가 있는 줄의 `contentDraft` 가 참인지 본다.
- 앞붙임 값이 바뀌지 않았는지는 고치지 않는 기존 테스트 `BrowserPageActRunnerTest`, `ConnectorPolicyWorkLogTest` 를 돌려 본다.
- `backend/src/test/java/com/bifos/assistant/chat/ConversationFactsTest.java`(신규): 남의 대화가 빠지고 지운 대화의 `deleted` 가 참인지, `AnswerTexts.ofExecutions` 가 그 실행의 마지막 답 본문을 주는지 본다.
- `backend/src/test/java/com/bifos/assistant/usage/ExecutionAgentQueryTest.java`(신규): `attendedRoots` 가 `unattended` 루트와 없는 번호를 빼는지 본다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ClosedFollowUpsTest' --tests '*WorkLogReadsTest' --tests '*FinishedApprovalsTest' --tests '*BrowserPageActRunnerTest' --tests '*ConnectorPolicyWorkLogTest' --tests '*ConversationFactsTest' --tests '*ExecutionAgentQueryTest' --tests '*WorkLogPlacementTest' --tests '*ArchitectureRulesTest')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/followup/application/dto/ClosedFollowUp.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/followup/application/ClosedFollowUps.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/followup/infra/FollowUpRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/worklog/application/dto/SettledWorkLog.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/application/WorkLogReads.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/worklog/infra/WorkLogRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorWorkLogs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/contentdraft/application/ContentDraftJobs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinishedApproval.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/ConversationFact.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationFacts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/AnswerTexts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ConversationRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionAgentQuery.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/WorkLogPlacementTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/FinishedWorkFixture.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/followup/ClosedFollowUpsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/worklog/WorkLogReadsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/FinishedApprovalsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationFactsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/usage/ExecutionAgentQueryTest.java` | 신규 |
