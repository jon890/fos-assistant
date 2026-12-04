# Phase 01. 판단 실행과 도구 거절, 기록 지우기

**Execution profile**: standard

## 목표

로그인 판단을 Hermes 실행 하나로 묻는 포트와 구현을 만든다. 그 실행의 도구 호출은 실행 줄의 상태와 상관없이 거절하고, 끝나면 Hermes 의 session 과 기록 파일을 지운다.

**범위 외**: 화면 요약, 판단을 부르는 쪽(`LoginJudge`), 카드와 웹. 다음 계획이다.

## 컨텍스트

**요구사항**: REQ25 (판단에 보인 화면 글이 Control Plane 과 Hermes 어디에도 남지 않음)

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 판단 호출", "실패와 일관성"

대화 없는 판정 실행의 선례는 `backend/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` 의 `judge` 다.
실행 줄 표시를 엔티티에 두지 않는 선례는 `unattended` 컬럼과 `AgentExecutionRepository.markUnattended` 다.

## 의도 메모

- 판단 표시 컬럼은 실행 엔티티(`AgentExecution`, 파일 길이 기준 644줄)에 두지 않고 같은 테이블의 읽기 전용 모양 `LoginJudgeMark` 로 둔다. 테스트의 H2 스키마가 엔티티로 만들어지기 때문이다.
- 판단 표시 서비스(`LoginJudgeExecutions`)는 실행 기록 서비스에 기대지 않는다. 도구 판정이 이 서비스를 쓰므로 기대면 빈 순환이 생긴다.
- 모델 칸 설정(`assistant.browser.login.judge-tier`)은 `connector.handoff` 가 받는다. `browser` 는 층 순서상 `model` 을 쓰지 못한다.
- 20초 상한은 `RunWait.LOGIN_JUDGMENT` 로 둔다. 설정 값이 아니라 설계가 정한 값이다.
- 결과를 받지 못한(멈춘) 판단은 Hermes 가 아직 기록을 쓸 수 있어 바로 지우지 않고 점검이 끝난 지 1분 지난 줄을 지운다.

## 작업 항목

### 1. 마이그레이션과 판단 표시

`V20261204142324__agent_execution_login_judge.sql` 이 `login_judge`, `judge_purged_at` 과 색인을 더한다. `LoginJudgeExecutionRepository` 와 `LoginJudgeExecutions` 가 표시, 판단 session 여부, 지운 때, 지울 거리를 다룬다.

### 2. 판단 실행

`ExecutionRecorder.startDetached` 에 session 과 한도 자리를 받는 길을 더한다. `ModelTierService.detachedChoice(user, agent, tier)` 가 정한 칸을, 비었으면 대화 없는 실행의 차례를 쓴다. `HandoffLoginJudgeRuns` 가 포트 `LoginJudgeRuns` 를 구현한다.

### 3. 도구 거절과 추적

`EventToolGuard.decide`, `SessionOwnerResolver.resolve` 가 판단 session 을 상태를 보기 전에 거절한다. `McpCallerResolver` 와 `ConnectorPolicyService` 는 `SessionOwnerResolver` 를 거쳐 거절한다. `RunTraceIntake` 는 판단 session 의 기록을 버린다.

### 4. 기록 지우기

`dashboard-profile-api` 에 `DELETE /api/profiles/<이름>/sessions/<id>/files` 를 더하고 `HermesSessionFilesClient` 가 부른다. `LoginJudgePurge` 가 바로 지우기와 10분 점검을 한다.

### 5. 이 phase 를 검증하는 테스트

`HandoffLoginJudgeRunsTest`(정한 session, 답을 적지 않음, 20초 넘김과 한도 거절), `LoginJudgePurgeTest`, `LoginJudgeExecutionsTest`, `ToolGuardEndpointTest` 와 `SessionOwnerResolverTest`(끝난 줄의 session 도 거절), `RunTraceIntakeTest`, `test_dashboard_profile_api_session.py`(그 session 의 파일만 지움).

## 검증

```bash
cd backend && ./gradlew test --tests '*HandoffLoginJudgeRunsTest' --tests '*LoginJudgePurgeTest' --tests '*LoginJudgeExecutionsTest' --tests '*RunTraceIntakeTest' --tests '*SessionOwnerResolverTest' --tests '*ToolGuardEndpointTest' --tests '*JpaAuditingMigrationTest'
python3 -m unittest discover -s hermes/tests -p "test_dashboard_profile_api_*.py"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204142324__agent_execution_login_judge.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/LoginJudgeMark.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/LoginJudgeExecutionRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/LoginJudgeExecutions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/RunWait.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesRunsClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HermesSessionFilesClient.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/port/LoginJudgeRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginJudgeRun.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLoginJudgeRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/LoginJudgePurge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/config/LoginJudgeProperties.java` | 신규 |
| `backend/src/main/resources/application.yml` | 수정 (`assistant.browser.login.judge-tier`) |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SessionOwnerResolver.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/RunTraceIntake.java` | 수정 |
| `hermes/plugins/dashboard-profile-api/session.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/routes.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/__init__.py` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginJudgeRunsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/LoginJudgePurgeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/usage/execution/LoginJudgeExecutionsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/application/RunTraceIntakeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SessionOwnerResolverTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/ToolGuardEndpointTest.java` | 수정 |
| `hermes/tests/test_dashboard_profile_api_session.py` | 수정 |
