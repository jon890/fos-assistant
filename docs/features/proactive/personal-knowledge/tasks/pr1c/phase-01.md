# Phase 01. 처음 채우기 계기와 실행 작업

**Execution profile**: standard

## 목표

배포 마이그레이션이 그때 있는 사용자(평가 전용 사용자 제외)마다 처음 채우기 줄을 넣고, `KnowledgeSeedRunner` 가 한 번에 한 사용자씩 기본 비서로 살펴보기 계기 `KNOWLEDGE_SEED` 를 열어 지식 문서 초안을 `knowledge_write` 제안으로 5개까지 받는다.

**범위 외**: 알림 줄의 `/memory` 링크를 웹이 그리는 것(phase 2), 기능 README 와 스키마 문서(phase 2), 지식 제안을 `/memory` 검토 목록에 보이는 것(나 PR).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/proactive/personal-knowledge/spec.md`, `docs/features/proactive/personal-knowledge/design.md` 의 "처음 채우기(PR1)", "실패와 일관성", "검증 전략"

- 살펴보기 시작은 `ProactiveCheckService.open` 을 쓴다. 자리는 점검 대화(`CheckConversations.findOrCreate`)이고 `turns.openBackground` 로 연다. 쓰기 허용은 거짓이다.
- 처음 채우기는 사용자 하루 발화 상한(`TaskFiring` 이 예약 실행과 `EVENT` 살펴보기만 센다)에 들지 않는다. 계기가 다르므로 따로 막을 것이 없다.
- 답과 보고, 무소식 줄을 남기지 않는다. `CheckAnswer(text="", notice=false, omit=true)` 와 `CheckOutcome.NOTHING_NEW` 로 적는다. 실패해도 점검 대화에 실패 알림 줄을 남기지 않는다.
- MCP 도구 판정은 `McpController.CHECK_TREE_TOOLS` 와 `writeAllowedInCheck` 다. 처음 채우기 트리에서만 `knowledge_write` 를 받는다. 바로 저장 판정은 사람 질문이 없어 늘 제안이 된다(`McpCaptureJudge.directAllowed`).
- 기록 상한은 `KnowledgeDocuments.guarded` 가 `MemoryCaptureService.PER_EXECUTION_MAX`(3)로 센다. `KnowledgeWriteRequest` 에 상한을 넣고 `McpKnowledgeTools` 가 계기를 보고 5 나 3 을 고른다. `memory` 가 `proactive` 를 부르지 않게 하기 위해서다.
- 기본 비서는 `PrimaryAgents.of`, 꺼진 에이전트는 `AgentService.requireStartable` 의 `AGENT_DISABLED` 다. 준비 판정은 `checkEvent` 처럼 toolset 을 보지 않으므로, 아침 브리핑처럼 그 profile 에 판정 plugin(`readToolGuard`)이 있어야 열고 위험한 도구는 `EventToolGuard` 가 처음 채우기 트리로 막는다. 배포 중이면 `DeployIntake.admitAuto` 가 비어 이번 차례를 건너뛴다(`EventWatchPoller.checkAll` 과 같다).
- 할 일 제목은 `FollowUpService.openAndProposedOf` 에서 읽고 `ExternalData.wrap` 으로 감싼다(rule-57).

## 의도 메모

- 끝남은 이벤트 리스너가 아니라 다음 차례의 폴링으로 본다. `RUNNING` 줄의 살펴보기가 끝났고 루트 실행도 끝났으면 그때 결과를 적는다. 서버가 다시 떠 `ProactiveCheckRecovery` 가 줄만 닫고 다시 붙은 turn 이 계속 돌면 그 turn 이 끝나기를 기다려, 제안을 놓치고 다시 여는 일을 막는다.
- `proactive.check.application` 이 클래스 상한(25)에 닿아 있어 작업과 엔티티, 저장소는 새 하위 기능 `proactive.seed` 에 둔다. `SubFeatureOrder` 와 ADR-20261015 / package-layout 의 하위 기능 표에 더한다.
- 도는 turn 판정은 `UserExecutionLimiter.used`(그 사용자가 쥔 자리) 로 한다. `TurnCancellation` 은 파일 길이 상한에 닿아 있다.
- 시작이 `USER_BUSY`, `CONVERSATION_BUSY`, `PROACTIVE_CHECK_UNAVAILABLE` 로 거절되면 시도 수를 올리지 않고 다음 차례에 다시 본다. `AGENT_DISABLED`, `AGENT_NOT_FOUND` 는 `SKIPPED` 다. `beforeRun` 이 살펴보기 줄과 같은 트랜잭션에서 줄을 `RUNNING` 과 살펴보기 번호로 바꾼다.
- 상태 갱신은 조건부 `UPDATE`(지금 상태가 기대한 값일 때만)로 한다(rule-68). 같은 줄을 두 차례가 함께 고치지 않게 한다.
- 시도 상한은 3 이다. 한 번이라도 지식 제안을 만든 실행은 실패여도 `DONE` 이다.
- 같은 점검 대화의 다음 살펴보기가 처음 채우기를 "지난 살펴보기" 로 읽지 않게 `ProactiveCheckInput` 의 두 조회와 상태 화면의 마지막 살펴보기 조회에서 `KNOWLEDGE_SEED` 를 뺀다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201234847__knowledge_seed.sql`

`knowledge_seed(user_id PK FK app_user ON DELETE CASCADE, state VARCHAR(16), attempts INT, proactive_check_id BIGINT NULL, updated_at DATETIME(6))`. DDL 과 DML 을 나눠 `V20261201234848__knowledge_seed_users.sql` 이 `evaluation = FALSE` 인 사용자마다 `PENDING` 줄을 넣는다.

### 2. `proactive.check` 의 도메인과 저장소

- `CheckTrigger.KNOWLEDGE_SEED`, `ProactiveCheckService.transferLine` 의 case.
- `proactive.seed` 의 `KnowledgeSeed` 엔티티, `KnowledgeSeedState`(`PENDING`, `RUNNING`, `DONE`, `SKIPPED`, `FAILED`), `KnowledgeSeedRepository`(조건부 갱신).
- `ProactiveCheckGuard.isKnowledgeSeedTree` 를 새로 두고 `eventRunningOn` 이 처음 채우기도 본다. `EventToolGuard.judge` 가 처음 채우기 트리를 막는다.

### 3. 시작과 실행

- `ProactiveCheckService.startKnowledgeSeed(user, agentCode, beforeRun)`: 준비 판정 없이(읽기 경계라 `checkEvent` 와 같은 판정을 쓴다) 점검 대화에서 연다. 읽지 않은 보고로 건너뛰지 않는다. 실패 알림 줄을 남기지 않는다.
- `ProactiveCheckRun`: 계기가 `KNOWLEDGE_SEED` 면 `ProactiveCheckInstructions.KNOWLEDGE_SEED_RULES` 와 처음 채우기 입력(시각, `<external-data>` 로 감싼 `OPEN` 할 일 제목)을 쓰고, 답은 `ProactiveCheckResults.silentAnswer`(결과 `NOTHING_NEW`, 대화에 남기지 않음)다. 멈춤 알림 줄도 남기지 않는다(`stoppedNotice` 가 null, `CheckTurn` 과 `ChatTurnLifecycle` 이 null 을 받는다).
- `KnowledgeSeedRunner`(새로 만든다): `@Scheduled(cron = "${assistant.knowledge-seed.run-cron}")`. 도는 줄이 있으면 끝났는지 보고 정리한다. 없으면 `PENDING` 하나를 골라 연다. 기본 비서가 없거나 꺼졌으면 `SKIPPED`. 판정 plugin 이 없으면 열지 않고 한 시간마다 시도 하나로 세어 세 번째에 `SKIPPED`. 그 사용자가 자리를 쥐고 있으면(`UserExecutionLimiter.used`) 건너뛴다.
- 끝나면 그 트리의 지식 제안 수(새로 만드는 `KnowledgeDocuments.countProposals`, `AgentExecutionRepository.findIdsInTree`)를 세어 1 이상이면 새로 만드는 `RoomNotices.post` 로 기본 대화에 알림 줄을 남긴다.
- 상태 조회와 일정 응답의 "마지막 살펴보기", `ProactiveCheckInput` 의 "지난 살펴보기" 와 기억 경계에서 `KNOWLEDGE_SEED` 를 뺀다.

### 4. MCP 와 기록 상한

- `McpController.writeAllowedInCheck`: 처음 채우기 살펴보기면 `knowledge_write` 를 받는다.
- `KnowledgeWriteRequest.captureLimit`, `KnowledgeDocuments.guarded` 가 그 값을 쓴다. `TOO_MANY` 결과 글은 숫자를 적지 않는다.

### 5. 테스트

- `KnowledgeSeedRunnerTest`(통합, fake Hermes): 마이그레이션 DML 이 평가 전용 사용자를 뺀 줄을 만든다: 제안 5개 상한, 제안이 있을 때만 알림 줄 하나, `DONE` 줄은 다시 돌지 않음, 줄 없는 사용자는 돌지 않음, 기본 비서 없음은 `SKIPPED`, 실패 시 시도 수와 `FAILED`.
- `McpKnowledgeToolTest`: 처음 채우기 트리에서 `knowledge_write` 가 제안이 되고 여섯 번째, `knowledge_archive`, `memory_remember` 가 거절된다. 다른 살펴보기 트리는 여전히 거절된다(나 PR 이 모든 살펴보기 트리에 열면 그쪽 판정을 따른다).
- `ToolGuardEndpointTest`: 처음 채우기 turn 의 셸과 파일 쓰기가 막힌다.
- 사용자 정리 분류(`purge/tables.tsv`, `fixture.sql`)에 `knowledge_seed` 를 더한다. 삭제 결과는 CI 의 MySQL 검사가 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*KnowledgeSeed*' --tests '*KnowledgeDocuments*' --tests '*McpKnowledge*' --tests '*ProactiveCheck*' --tests '*ToolGuardEndpointTest' --tests '*PurgeClassificationTest' --tests '*StoredEnumNamesTest' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234847__knowledge_seed.sql` | 신규 |
| `backend/src/main/resources/db/migration/V20261201234848__knowledge_seed_users.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/seed/domain/KnowledgeSeed.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/seed/domain/type/KnowledgeSeedState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/seed/infra/KnowledgeSeedRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/seed/application/KnowledgeSeedRunner.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ProactiveCheck.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/port/CheckTurn.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ProactiveScheduleService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryCaptureRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/docs/adr/ADR-20261015-package-layout.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/ToolGuardEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/type/CheckTrigger.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/RoomNotices.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/application-test.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/KnowledgeSeedRunnerTest.java` | 신규 |
