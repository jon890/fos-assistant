# Phase 02. 사람이 시작한 구매 범위 기록

**Execution profile**: deep

## 목표

사람이 시작한 구매 범위 기록으로 사람의 선택을 요청 범위 안에서만 사용한다.

**범위 외**: 실제 제출과 인증 복구, 신규 접수 전환.

## 컨텍스트

**요구사항**: REQ4, REQ8

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`

## 의도 메모

- 기존 카드에서 새 권한을 얻지 않도록 새 형식을 분리한다.

## 작업 항목

### 1. 사람이 시작한 구매 범위 기록

최초 실행에 접수 방식과 첫 외부 조회 시각을 남긴다. 하위 작업을 처음 넣을 때 사용자 잠금 안에서 원래 질문과 범위를 저장한다. 조회 뒤 등록, 다른 작업 교체, 옛 계획은 막는다. 일반 접수는 이전 방식을 유지한다. agent_execution.last_choice는 기존과 신규 모두 기본 false, external_read_at은 미조회이면 null이다. PurchaseRequests가 McpController의 브라우저 호출과 ConnectorPolicyService의 플러그인 정책 진입 전 사용자와 루트를 순서대로 잠그고 첫 시각을 기록한다. Subtasks.insertRows는 같은 순서로 최초 루트의 사람 질문을 읽고 delegated_subtask의 purchase_question_id, purchase_scope(LOOKUP, PREPARE, BUY)에 최초 질문과 범위를 저장한다. 두 경로 중 한 담당은 하위 작업 번호와 카드의 binding_id로 구별한다. 조회 뒤 등록, 계획 축소와 승격 거절, 교체 시 권한 제거, 기존 계획을 각각 확인한다.

### 2. 회귀 검사

`PurchaseRequestsTest`에서 인수 검증 계획의 해당 사례를 재현하고 기존 구매에서 새 선택이 나타나지 않는지 확인한다. `McpWorkToolsTest`와 `McpPlanToolsTest`에서 구매 범위를 생략하거나 정상 값과 잘못된 값을 보내고 `WorkPlanStartTest`, `PlanPreviewInstructionRunTest`에서 기존 계획을 확인한다. `McpBrowserTabToolsTest`와 `SubtaskProductOffersTest`에서 도구로 조회한 뒤의 등록 거절을 확인한다. `WorkDelegationsTest`에서 단계 추가와 교체가 구매 권한을 주지 않는지 확인한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests "*PurchaseRequestsTest" --tests "*WorkDelegationsTest" --tests "*WorkPlanDraftsTest" --tests "*McpWorkToolsTest" --tests "*McpPlanToolsTest" --tests "*WorkPlanStartTest" --tests "*PlanPreviewInstructionRunTest" --tests "*McpBrowserTabToolsTest" --tests "*SubtaskProductOffersTest"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/AgentExecution.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/NewSubtask.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkStep.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/dto/PlanStep.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/plan/application/WorkPlanDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/type/PurchaseScope.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/tree/application/PurchaseRequests.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpWorkCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpPlanCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/ProductOffer.java` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261206142835__purchase_last_choice.sql` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/PurchaseRequestsTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpWorkTreeCheckTreeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpFileSpaceReadTreeTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpPlanToolsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
