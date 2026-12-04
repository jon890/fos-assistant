# Phase 03. 결과 메시지가 읽는 사실 조회

**Execution profile**: standard

## 목표

결과 메시지의 "확인했어요" 줄, 실패한 플러그인 줄, 제안 수, 승인 수를 모델 글이 아니라 Control Plane 이 기록한 사실로 만들 수 있게, 아래층 모듈마다 조회 하나씩을 둔다.

**범위 외**: 조회 결과로 줄을 만드는 일(phase 4).

## 컨텍스트

**요구사항**: REQ2, REQ5, REQ6, REQ9

**근거 문서**: `docs/features/proactive/check-result-message/design.md` 의 "출처 사실", "할 일 제안 카드(PR1)", "승인 줄(PR1)", "줄을 만드는 규칙"

- 실행 트리는 루트 실행과 `root_execution_id` 가 그 루트인 자식 실행이다(`AgentExecutionRepository.findByRootExecutionIdIn`). 사건은 `ExecutionEventRepository.findByExecutionIdInOrderByExecutionIdAscSequenceAsc` 로 읽는다.
- 도구 이름은 다리 도구의 `calledToolName` 을 먼저 쓴다(`chat/turn/application/dto/ActivityUse.nameOf` 와 같은 규칙).
- 정책으로 막은 호출은 `ExecutionEvent.blockedTool()` 이다. `failed` 가 null 인 사건은 세지 않는다.
- 플러그인 도구 이름은 `usage/execution/application/port/ConnectorToolNames` 가 바꾸고 `connector/connection/application/ConnectorToolNameLookup` 이 구현한다.
- 원문 열람 해석은 `chat/conversation/application/SourceReadSummaries` 의 `summarize` 와 `reads` 가 갖는다.
- 승인 수의 상태 묶음은 지금 `connector/handoff/application/ElsewhereWaits.WAITING`(`PENDING`, `UNKNOWN`)이고, 주인이 확인한(`acknowledgedAt` 이 있는) `UNKNOWN` 은 세지 않는다.

## 의도 메모

- 조사 판정은 `connector/action/application/ConnectorWorkLogs.object` 를 `shared/util/KoreanParticles` 로 옮긴다. 화면 `web/src/lib/korean-particle.ts` 와 같은 규칙(한글 받침, 영어 끝 자음, 숫자)이다. 작업 기록 글이 달라지지 않게 `ConnectorWorkLogs` 는 한글이 아닌 끝 글자에서 지금처럼 "을(를)" 을 쓴다.
- 새 조회는 모두 읽기 전용이고 실패하면 부르는 쪽(phase 4)이 빈 사실로 다룬다.

## 작업 항목

### 1. 도구 호출 결과 조회(`usage`)

- `usage/execution/application/dto/ToolOutcome.java`: `ToolOutcome(int succeeded, int failed)`.
- `usage/execution/application/ExecutionToolOutcomes.java`: `Map<String, ToolOutcome> ofTree(Long rootExecutionId)` 와 `List<Long> treeIds(Long rootExecutionId)`. 끝난 사건(`TOOL_COMPLETED`)만 보고 막은 호출과 `failed` 가 null 인 사건은 뺀다.

### 2. 플러그인 id

- `ConnectorToolName` 에 `connectorId`(manifest id) 칸을 더하고 `ConnectorToolNameLookup` 이 채운다.
- `proactive/check/application/dto/EventBatch` 에 `connectorId` 를 더하고 `task/application/EventWatchPoller.wake` 가 `manifest.id()` 로 채운다.

### 3. 웹 원문 주소

`SourceReadSummaries.readUrlsOfTree(Long rootExecutionId)`: 그 트리에서 성공한 `web_extract` 가 읽은 주소 목록. 지금 `summarize` 를 그대로 쓴다.

### 4. 제안 수

`FollowUpRepository.countByProposedByExecutionIdInAndStatus` 와 `FollowUpSuggestions.countProposedBy(Collection<Long> executionIds)`. `FollowUpService` 는 파일 길이 상한에 가까워 고치지 않는다.

### 5. 기다리는 승인 수

`CheckReportApprovalSource.waitingCount(Long rootExecutionId)` 를 더하고 `ConnectorCheckReportApprovals` 가 `ConnectorActionRepository` 의 트리 셈 쿼리로 구현한다. 상태 묶음은 `connector/action/domain/type/ActionStatus` 에 `WAITING`(`PENDING`, `UNKNOWN`)으로 옮기고 `ElsewhereWaits` 와 `ConnectorCheckReportApprovals` 가 함께 쓴다. `connector.approval` 이 `connector.handoff` 를 부르면 하위 기능 순서 검사(`SubFeatureOrder`)가 막는다.

### 6. 조사 도우미

`shared/util/KoreanParticles.java`: `closed(String word)`(받침이 있으면 참, 모르면 null)와 `attach(String word, String closed, String open)`. 붙이는 글은 스펙의 인수 조건 표기("Gmail 을 확인했어요", "네이버 쇼핑을 확인하지 못했어요")를 따라, 이름이 한글로 끝나면 바로 붙이고 한글이 아닌 글자로 끝나면 한 칸 띄운다. `ConnectorWorkLogs.object` 가 이를 쓴다.

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/usage/ExecutionToolOutcomesTest.java`(통합): 루트와 자식의 사건, 다리 도구 이름, 실패 뒤 성공, 막은 호출, `failed` null.
- `ConnectorToolNameLookupTest`: 플러그인 id 가 채워진다.
- `SourceReadSummariesTest`: 트리의 성공 주소만 준다.
- `backend/src/test/java/com/bifos/assistant/proactive/ProactiveSuggestionStoreTest.java`: 실행 번호 묶음의 `PROPOSED` 만 센다.
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorCheckReportApprovalsTest.java`(통합): `PENDING` 과 확인하지 않은 `UNKNOWN` 만 센다.
- `EventWatchPollerTest`: 사건 묶음에 플러그인 id 가 있다.
- `backend/src/test/java/com/bifos/assistant/shared/KoreanParticlesTest.java`: 한글, 영어, 숫자 끝 글자.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ExecutionToolOutcomesTest' --tests '*ConnectorToolNameLookupTest' --tests '*SourceReadSummariesTest' --tests '*ProactiveSuggestionStoreTest' --tests '*ConnectorCheckReportApprovalsTest' --tests '*EventWatchPollerTest' --tests '*KoreanParticlesTest' --tests '*ConnectorWorkLog*' --tests '*ProactiveCheckStartTest' --tests '*CheckReportFactoryTest' --tests '*ElsewhereWaitsTest' --tests '*ConnectorPolicyWorkLogTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/ToolOutcome.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionToolOutcomes.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/ConnectorToolName.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorToolNameLookup.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/EventBatch.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/SourceReadSummaries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/infra/FollowUpRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpSuggestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/port/CheckReportApprovalSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorCheckReportApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ElsewhereWaits.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/type/ActionStatus.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/util/KoreanParticles.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorWorkLogs.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usage/ExecutionToolOutcomesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorToolNameLookupTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/conversation/application/SourceReadSummariesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveSuggestionStoreTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorCheckReportApprovalsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/EventWatchPollerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckStartTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/CheckReportFactoryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/shared/KoreanParticlesTest.java` | 신규 |
