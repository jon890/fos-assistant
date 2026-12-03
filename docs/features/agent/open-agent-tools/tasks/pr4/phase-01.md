# Phase 01. 일반 쓰기는 바로 실행하고 돈은 사람에게 맡긴다

**Execution profile**: standard

## 목표

일반 쓰기를 한 턴에서 실행하고 확인 결과를 마지막 답에 담는다.

**범위 외**: 작업 기록 저장 구조와 먼저 살펴보기의 도구 구성.

## 컨텍스트

**요구사항**: REQ9, REQ10

**근거 문서**: `docs/features/agent/open-agent-tools/spec.md`, `docs/features/agent/open-agent-tools/design.md`

## 작업 항목

### 1. 플러그인 판정과 등록

`ToolPolicyDecision`에서 일반 호출의 승인 필요 판정을 허용으로 바꾸고 `ConnectorPolicyService`에서 허락 조회를 뺀다. 금융 접수와 읽기 경계의 판정을 유지한다. Hermes 에서는 금융과 구매 도구를 직접 호출 목록에서 뺀다.
### 2. `McpBrowserTabTools`에서 `BrowserPageActs`를 바로 호출한다. 결과 변환은 별도 파일에 두어 500줄 제한을 지킨다. `page-read.js`의 돈과 비밀 칸 판정, 모델의 넘기기 표시, 기존 넘기기 카드를 사용한다. 쓰기 뒤 화면을 다시 읽으라고 안내한다.
### 3. 기존 허락을 DML로 거두고, 승인 요청에서 새 허락을 거부하며 웹에서 허락 선택과 목록을 뺀다.
### 4. 판정과 직행 조작 테스트

`backend/src/test/java/com/bifos/assistant/connector/ToolPolicyDecisionTest.java` 와 `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` 를 고친다. MySQL 마이그레이션 테스트와 평가 문항을 고친다. PR5a의 쓰기 기록이 먼저 합쳐졌는지 머지 전에 확인한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ToolPolicyDecisionTest' --tests '*McpBrowserTabToolsTest' --tests '*BrowserPageActsTest'
cd web && pnpm test:browser:pure page-read-script
node scripts/checks/check-mysql-migration.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 테스트 사이트의 입력, 제출, 결제 버튼과 일반 쓰기 도구 | 일반 쓰기를 맡기고 결제 버튼에서 넘기기를 확인한다 | 일반 쓰기는 즉시 실행되고 같은 사이트 조작 카드와 확인 답이 하나씩 보인다. 결제 입력은 발생하지 않는다 | 격리 브라우저와 API | worker | 없음 | PR 전 |
| REQ10 | 유효한 허락과 이미 거둔 허락이 있는 행 | 배포 전후 시각을 비교하고 웹 승인을 확인한다 | 유효했던 허락만 새로 거둬지고 새 허락이 생기지 않는다 | 격리 MySQL과 웹 | worker | 없음 | PR 전 |
| REQ9 | 평가 전용 사용자 | 기능 묶음에서 승인 카드 없이 쓰기 요청을 실행한다 | 한 답에서 결과를 확인해 알려준다 | 배포 환경 | 코디네이터 | 배포 완료 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageClick.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ToolPolicyDecision.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorGrantLookup.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTabRequests.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/domain/BrowserToolNotices.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/src/main/resources/browser/page-read.js` | 수정 |
| `backend/src/main/resources/db/migration/V20261201234839__revoke_legacy_connector_grants.sql` | 신규 |
| `backend/src/main/resources/quality/bundles/open-agent-tools.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/MysqlMigrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ApprovalNotificationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorActionServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConversationGrantTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorPendingReplaceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorPolicyEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/StandardPluginPolicyTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ToolPolicyDecisionTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRequesterTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActGrantTest.java` | 수정 |
| `docs/features/agent/open-agent-tools/README.md` | 수정 |
| `docs/features/agent/open-agent-tools/design.md` | 수정 |
| `docs/features/browser/agent-browser/README.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `hermes/tests/dashboard_profile_api_support.py` | 수정 |
| `hermes/tests/test_dashboard_profile_api_connector_binding_install.py` | 수정 |
| `hermes/tests/test_dashboard_profile_api_connector_install_plugin.py` | 수정 |
| `web/src/components/chat/approval-buttons.tsx` | 수정 |
| `web/src/components/chat/approval-card.tsx` | 수정 |
| `web/src/components/chat/conversation-grant-list.tsx` | 삭제 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 |
| `web/src/components/connector/connector-grants.tsx` | 삭제 |
| `web/src/components/connector/connector-tools.tsx` | 수정 |
| `web/src/lib/connection.ts` | 수정 |
| `web/test/browser/approval-card.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/connector-connection.spec.ts` | 수정 |
| `web/test/browser/content-snapshot-save.spec.ts` | 수정 |
| `web/test/browser/conversation-grant.spec.ts` | 수정 |
| `web/test/browser/page-read-script.spec.ts` | 수정 |
| `web/test/node/connector-tools.test.ts` | 수정 |
| `web/test/unit/connector-tool-label.test.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccess.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/BrowserStartPolicy.java` | 수정 |
| `backend/src/main/resources/browser/financial-domains.json` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `docs/code-rules/rule-65.md` | 수정 |
| `test/repo/connector-neutral.test.ts` | 수정 |
