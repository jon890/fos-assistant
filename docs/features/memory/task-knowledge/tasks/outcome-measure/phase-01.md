# Phase 01. 구매 일 판정과 주별 집계 API

**Execution profile**: standard

## 목표

사 달라고 맡긴 플러그인 구매 일 하나를 실행 기록으로 판정해 그 일의 첫 turn 루트 실행 줄의 `task_outcome` 에 남기고, 관리자가 주별 합계를 API 로 읽게 한다.

**범위 외**: 화면(phase 02), playbook 버전 칸을 채우는 일과 바뀐 때 표시(PR2, PR4b).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/memory/task-knowledge/spec.md` 의 REQ9, DECISION19, DECISION28, `docs/features/memory/task-knowledge/design.md` 의 "구매 일 판정(PR1)" 과 DECISION7, DECISION8

읽을 데이터와 칸의 뜻은 `backend/docs/data-schema.md` 의 `agent_execution`, `connector_action`, `product_offer`, `delegated_subtask`, `subagent_usage_job`, `execution_event` 절이 갖는다.

- 일 하나: `product_offer.status = 'CHOSEN'` 카드, 또는 어느 카드의 `action_id` 도 아닌 위험도 `PURCHASE` 승인 줄(`status` 가 있는 줄. `error_code = 'replaced'` 로 닫힌 줄은 같은 일의 다시 준비라 뺀다). 일의 대화, 사용자, 플러그인, 시작 실행은 카드 줄이나 승인 줄의 칸에서 읽는다
- 결과 판정의 근거는 그 일의 승인 줄 하나다. 카드면 `product_offer.action_id`, 카드가 없으면 그 줄 자신이다
  - 그만둠: 사용자가 스스로 멈춘 일. 넘기기를 `STOPPED` 로 닫았거나(비서가 막혀 넘긴 카드는 뺀다), `status = 'REJECTED'` 이고 `error_code` 가 비었거나 `task_stopped` 다. 만료는 실패다
  - 사람에게 넘김: `handoff_need = 'UNEXPECTED_PAGE'` 이고 `handoff_note` 가 있다(`ConnectorApprovalResume.stuck`). 그 뒤 결제 넘기기에 닿으면 `handoff_need` 가 `PAYMENT` 로 바뀌므로 이 조건에 걸리지 않는다
  - 한 번에 끝남: `status = 'SUCCEEDED'` 이고 `handoff_need = 'PAYMENT'`(결제 넘기기가 열렸다)
  - 판매처를 골랐는데 승인 줄이 없는 카드는 실패다(다시 맡김이 먼저)
  - 한 루트에서 시작한 일이 둘이면 마지막에 시작한 일 하나로 판정한다. 시작 실행이 하위 작업 실행이면 그 일을 맡긴 실행의 루트에 적는다
- 결제 확인 도구(`payment_context` 를 선언한 도구)의 결과는 Control Plane 에 남지 않는다(`execution_event.detail` 은 플러그인 도구 내용을 가린다). 결제 확인은 결제 넘기기 뒤에만 오므로 성공 판정은 결제 넘기기로 한다
- 토큰 합은 `UsageSummaryService` 와 같은 규칙이다. 실행 줄은 `input_tokens + output_tokens`, native 자식은 `SubagentLedgerRow.inclusiveInputTokens()` 와 `outputTokens()` 다
- 시간대는 `ServiceTimeProperties.zone()` 이고 주는 월요일에 시작한다
- 일정 작업 모양은 `attention/application/AttentionEventCleaner.java` 를 따른다(설정한 cron, 테스트는 `-` 로 끈다)
- `quality` 는 `SubFeatureOrder` 에 없는 기능이라 `quality.taskoutcome` 하위 패키지는 구조 규칙의 하위 기능 검사 대상이 아니다. 설계가 이 자리를 정했다
- 관리자 API 는 `admin/quality/presentation/QualityAdminController.java` 에 더하고 `requireAdmin` 을 부른다(rule-82)

## 의도 메모

- **주 색인은 생성 컬럼 대신 앱이 함께 적는 칸이다.** 설계는 `task_outcome` 의 `endedAt` 주를 생성 컬럼으로 두라고 했지만 H2 에 JSON 함수가 없어 테스트 스키마가 만들어지지 않는다(rule-50). 같은 조건부 UPDATE 가 `task_ended_at DATETIME(6)` 을 함께 적고 그 칸에 색인을 둔다. 설계 문서의 그 줄을 같은 커밋에서 고친다
- **일의 turn.** 그 대화의 루트 turn 가운데 일 시작 turn 부터 일의 끝 사이에서, 시작 turn 이거나, 트리가 그 플러그인의 `connector_action` 줄을 남겼거나, 사람의 질문이 없는(`question_message_id` 가 빈) turn 이다. 승인과 넘기기 단추가 연 turn 은 질문이 없거나 그 플러그인 도구를 부른다. 질문이 있고 플러그인을 부르지 않은 turn 은 다른 주제로 보고 뺀다
- **일의 끝.** 결제 넘기기의 닫기(`handoff_closed_at`), 사람 넘기기의 닫기, 승인 줄의 끝(`FAILED`, `REJECTED`, `UNKNOWN`, `EXPIRED` 의 마지막 알려진 시각. `connector_action` 에 끝 시각 칸이 없어 `decided_at`, `executed_at`, `handoff_closed_at` 가운데 가장 늦은 값), 같은 대화의 다음 일 시작 가운데 먼저 오는 것이다. 없으면 마지막 일 turn 의 끝(`finished_at`, 없으면 `started_at`) 뒤 24시간이다
- **다시 맡김(가).** 같은 대화에서 끝 뒤 30분 안에 시작한, 질문이 있는 루트 turn 의 트리가 그 플러그인의 `connector_action` 줄을 남겼다
- **다시 맡김(나).** 같은 사용자의 다른 대화에서 끝 뒤 24시간 안에 만든 그 플러그인의 위험도 `PURCHASE` 승인 줄의 상품 주소가 이 일의 상품 주소와 같다. 주소는 카드면 `choice.url`, 아니면 `ConnectorFinancialSummaries.checkoutUrlOf` 다. 이 일의 주소를 읽지 못하면 다른 결과가 정해지지 않은 경우 `UNDECIDED` 다
- **도구 막힘(`toolBlocked`).** 일의 실행에서 그 플러그인 도구의 실패 사건(`execution_event` 의 `TOOL_COMPLETED` 이고 `error_type` 이 있는 줄, 도구 이름은 그 일의 `connector_action.hermes_tool`)이 있거나 승인 줄이 `FAILED` 다. `workaroundDone` 은 막힘이 있고 결과가 한 번에 끝남이다
- 판정 대상: 시작 turn 의 루트가 `unattended` 이거나 평가 전용 사용자(`app_user.evaluation`)의 일은 판정하지 않고 대기 수에도 세지 않는다
- 판정 시점: 일의 끝 뒤 24시간이 지난 일만 판정한다. 찾는 범위는 설정한 기간(기본 14일) 안에 시작한 일이다
- 기각: 판정을 모델에 맡기기(스펙 DECISION28), `quality_run` 에 남기기(설계 DECISION7)
- 사이트 이름을 코드에 두지 않는다. 플러그인은 `connector_id` 로만 다룬다

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201234861__execution_task_outcome.sql`

`agent_execution` 에 `task_outcome VARCHAR(1024) NULL`(JSON 글. H2 의 JSON 칸은 문자열 인자를 JSON 문자열로 저장한다), `task_ended_at DATETIME(6) NULL` 을 더하고 `idx_agent_execution_task_ended (task_ended_at)` 를 만든다. 한국어 COMMENT 를 단다. DDL 만 둔다. 테스트 스키마가 엔티티로 만들어지므로 `AgentExecution` 에 `insertable = false, updatable = false` 로 매핑한다(`unattended` 와 같다). 파일 길이 기준(`scripts/checks/file-length-baseline.json`)을 그만큼 올리고 까닭을 커밋에 적는다.

### 2. `connector.offer.application.PurchaseTaskFacts` (새 클래스)와 `dto`

플러그인 구매 일의 사실만 읽어 돌려주는 읽기 전용 빈이다. 판정은 하지 않는다.

- `List<PurchaseTask> startedBetween(Instant from, Instant to)`: 위 "일 하나" 의 목록. 값은 시작 시각, 사용자, 대화, 시작 실행, 플러그인, 카드 여부, 상품 주소(읽지 못하면 빈 값), 승인 줄 사실(상태, `error_code`, 넘기기 need, 열린 시각, 닫은 시각, 닫은 까닭, 메모 있음, 마지막 알려진 시각)
- `List<PurchaseTask> purchasesOf(Long userId, String connectorId, Instant from, Instant to)`: 다시 맡김(나)에 쓸 같은 사용자의 일
- `List<PluginCall> callsIn(Collection<Long> originExecutionIds)`: 그 실행들이 남긴 `connector_action` 줄의 시작 실행, 플러그인, `hermes_tool`
- `Optional<String> titleOf(String connectorId)`: `ConnectorCatalogCache.find(id).map(ConnectorManifest::title)`
- `ConnectorFinancialSummaries.checkoutUrlOf` 를 `public` 으로 바꾼다
- 저장소 쿼리는 `ConnectorActionRepository`, `ProductOfferRepository` 에 Spring Data 메서드로 더한다(rule-51 의 자동 수집 대상)

### 3. `quality.taskoutcome` (새 하위 패키지)

- `quality/taskoutcome/infra/TaskOutcomeRepository`: `Repository<AgentExecution, Long>` 의 native 쿼리. 대화의 루트 turn 목록, 트리와 하위 작업 실행의 토큰 합과 실행 수, 자식 원장 토큰, 실패 도구 사건, `unattended` 와 평가 사용자 여부, 칸이 빈 줄만 쓰는 조건부 UPDATE(`task_outcome IS NULL`), 기간의 판정한 줄 읽기
- `quality/taskoutcome/domain/TaskOutcomeJudge`: 일 하나의 사실을 받아 결과를 정하는 순수 함수 클래스. 앞 줄이 먼저인 판정 표(그만둠, 사람에게 넘김, 다시 맡김, 한 번에 끝남, 실패)와 `UNDECIDED`
- `quality/taskoutcome/domain/type/TaskOutcomeKind`: `ONE_SHOT`, `RETRIED`, `HANDED_OFF`, `FAILED`, `ABANDONED`, `UNDECIDED`
- `quality/taskoutcome/application/TaskOutcomeJob`: 매시간 도는 판정 작업. 일마다 사실을 모아 판정하고 JSON `{v: 1, connector, outcome, tokens, executionCount, toolBlocked, workaroundDone, playbook: null, endedAt}` 와 `task_ended_at` 을 쓴다. 일 하나의 예외는 로그만 남기고 다음 일로 간다
- `quality/taskoutcome/application/TaskOutcomeReport`: 관리자 읽기. 기간의 판정한 줄을 플러그인과 주로 묶어 일 수, 결과별 수, 한 번에 끝난 비율(`ONE_SHOT / (전체 - ABANDONED - UNDECIDED)`, 분모가 0 이면 null), 일당 token 평균, 판정 대기 수를 낸다. 같은 `v` 끼리만 센다. 사용자와 그룹 칸, 본문은 없다
- `quality/taskoutcome/config/TaskOutcomeProperties`: `assistant.quality.task-outcome.cron`(기본 매시 23분), `lookback`(14d), `settle`(24h), `retry-window`(30m), `reorder-window`(24h). `application.yml` 과 `application-test.yml`(cron `-`)에 넣는다

### 4. 관리자 API

`GET /api/v1/admin/quality/task-outcomes?weeks=` (기본 8, 1~26). `connector` 인자는 선택이고 주면 그 플러그인만 낸다. 응답은 `{ weeks, connectors: [{ connector, title(선언 제목, 없으면 id), version(센 규칙 버전), pending(찾는 기간 안에 시작해 아직 판정하지 않은 판정 대상 일 수), weeks: [{ weekStart(서비스 시간대 월요일), tasks, oneShot, retried, handedOff, failed, abandoned, undecided, oneShotRate, tokensPerTask }] }] }` 이다. 주는 최근 주부터이고 일이 없는 주도 든다. `admin/quality/presentation/QualityAdminController.java` 에 더하고 응답 DTO 는 `quality.taskoutcome.application.dto` 에 둔다.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/quality/taskoutcome/TaskOutcomeJudgeTest.java`: 판정 표의 줄마다, 30분과 24시간 경계 안과 밖, 주소를 읽지 못한 `UNDECIDED`
- `backend/src/test/java/com/bifos/assistant/quality/taskoutcome/TaskOutcomeJobTest.java`(`@BackendIntegrationTest`): SQL 로 실행 줄, 카드, 승인 줄을 만들어 작업을 돌린다. 카드만 띄운 일 제외, 다른 주제 turn 의 토큰 제외, 맡은 하위 작업 실행과 자식 원장 토큰 합, 평가 사용자와 사람이 없는 실행 제외, 두 번 돌려도 한 번만 쓴다, 끝 뒤 24시간이 안 된 일은 쓰지 않는다
- `backend/src/test/java/com/bifos/assistant/admin/quality/TaskOutcomeApiTest.java`: `ADMIN` 은 주별 값, `MEMBER` 는 403, 응답 JSON 에 사용자, 그룹, 대화 칸이 없다

### 6. 문서

- `backend/docs/data-schema.md` 의 `agent_execution` 절에 두 칸의 뜻과 쓰는 길
- `backend/docs/code-architecture.md` 의 "`attention` 밖의 패키지는 `connector` 를 import 하지 않는다" 에 `quality.taskoutcome` 이 `connector.offer.application.PurchaseTaskFacts` 를 읽는 예외
- `docs/features/memory/task-knowledge/design.md` 의 "구매 일 판정(PR1)" 에서 생성 컬럼 줄을 `task_ended_at` 칸으로 고친다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*TaskOutcome*' --tests '*ArchitectureRules*' --tests '*RepositoryQuerySweepTest*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234861__execution_task_outcome.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/offer/application/PurchaseTaskFacts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/offer/application/dto/PurchaseTask.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/offer/application/dto/PluginCall.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialSummaries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/offer/infra/ProductOfferRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/infra/TaskOutcomeRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/domain/TaskOutcomeJudge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/domain/type/TaskOutcomeKind.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/application/TaskOutcomeJob.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/application/TaskOutcomeReport.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/application/dto/` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/taskoutcome/config/TaskOutcomeProperties.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/application-test.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/taskoutcome/TaskOutcomeJudgeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/quality/taskoutcome/TaskOutcomeJobTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/TaskOutcomeApiTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/docs/code-architecture.md` | 수정 |
| `docs/features/memory/task-knowledge/design.md` | 수정 |
