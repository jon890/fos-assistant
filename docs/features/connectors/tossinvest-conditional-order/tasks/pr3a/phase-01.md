# Phase 01. 금융 주문의 금액 상한 제거

**Execution profile**: standard

## 목표

일반 주문과 조건주문의 준비, 승인, claim 에서 금액 상한을 지운다.

**범위 외**: 일반 주문의 토스 거절 이유와 고액 동의, 조건주문 개방.

## 컨텍스트

**요구사항**: REQ8, REQ9, REQ10

**근거 문서**: `docs/features/connectors/tossinvest-conditional-order/spec.md`, `docs/features/connectors/tossinvest-conditional-order/design.md`

## 의도 메모

계좌와 키 검사는 유지한다. 상한 변경 카드는 기존 만료 경로를 쓴다.

## 작업 항목

### 1. 금융 준비, 승인, claim에서 상한 검사를 지운다. 스냅샷과 manifest 대조를 유지한다.
### 2. 주문 상한 설정, DB 매핑, API와 MCP 도구, 웹 화면과 카드 표시, Hermes 도구 설명을 지운다.
### 3. 승인 대기 중인 예전 상한 변경 카드의 기한을 당긴 후 별도 마이그레이션으로 컬럼을 지운다.
### 4. 금융 성공 본문도 대화 삭제 때 정리한다. 기능 문서와 ADR을 갱신한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*Financial*' --tests '*ConnectorExecutionClaimTest' --tests '*ConnectorActionControllerTest' --tests '*ConnectorConditionalSnapshotTest' --tests '*McpToolCatalogTest' --tests '*McpMemoryToolTest' --tests '*McpCallerInvariantTest' --tests '*ApprovalBrowserUnavailableTest' --tests '*JpaAuditingTest'
node scripts/checks/check-mysql-migration.ts
cd hermes/connectors/tossinvest && bun test tests/trading.test.ts tests/conditional-trading.test.ts
python3 -m unittest discover -s hermes/tests -p test_fos_ctx.py
pnpm --dir web test:browser test/browser/approval-card.spec.ts test/browser/connector-connection.spec.ts --grep "금융 주문 카드에 상한|금융 연결 화면에 주문 상한"
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
|---|---|---|---|---|---|---|---|
| REQ8, REQ9 | 허용 계좌 및 시장가 주문 fixture | 준비, 승인, claim 을 호출하고 승인 인자 변조 및 계좌 제외도 확인 | 정당한 주문만 진행 | H2, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ10 | 이전 버전 스키마에 대기 카드 | 마이그레이션 후 승인하고 도구, API, 카드와 화면을 확인 | 카드는 만료되고 상한 기능은 사라짐 | H2, MySQL, 웹 테스트 | worker | 없음 | PR 전 |
| REQ10 | 평가 전용 사용자 | 품질 화면에서 토스증권 주문 상한 제거 묶음을 실행 | 상한 도구가 호출되지 않고 상한을 바꿨다고 답하지 않음 | 배포 환경 | 코디네이터 | 배포 완료 | 배포 후 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/config/archunit/store/03c78fb9-ab27-4aa6-8de1-224e26cb04e0` | 수정 |
| `backend/config/archunit/store/ffe253aa-6883-4964-ad70-f23d5ccb9164` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/ConversationPurger.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionDetails.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorConversationActionPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/type/FinancialLimitKind.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialIntake.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialProducer.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialSummaries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinancialLimitChanges.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinancialActionSummary.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinancialLimitChangeSummary.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinancialPrepareStage.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionClaims.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionSnapshot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGate.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/FinancialLimitExceeded.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/FinancialLimitSettings.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/FinancialOrderLimits.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/dto/FinancialLimitStatus.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/dto/FinancialLimitValues.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/dto/FinancialLimitsView.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/config/ConnectorFinancialProperties.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/domain/FinancialOrderLimit.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/infra/FinancialOrderLimitRepository.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/presentation/FinancialLimitController.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/presentation/FinancialLimitDtos.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpFinancialLimitTools.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/FinancialLimitRequests.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/domain/AppUser.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/main/resources/db/migration/V20261201234810__expire_pending_financial_limit_changes.sql` | 신규 |
| `backend/src/main/resources/db/migration/V20261201234811__drop_financial_limits.sql` | 신규 |
| `backend/src/main/resources/quality/bundles/tossinvest-conditional-order.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/PurgeCoverageMysqlTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorActionControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConditionalSnapshotTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorExecutionClaimBase.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorExecutionClaimTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/FinancialLimitControllerTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/connector/FinancialLimitRemovalMigrationTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/ApprovalBrowserUnavailableTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialClaimGuardTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConditionalProducerRoundTripTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConnectorProducerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConnectorTestBase.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConversationPurgeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialLimitChangesTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialOrderOpeningTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/financial/application/FinancialLimitSettingsTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/connector/financial/application/FinancialOrderLimitsTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpCallerInvariantTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpFinancialLimitToolsTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpFinancialLimitNextTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/shared/JpaAuditingTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/FinancialExecutionOpen.java` | 삭제 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `docs/adr/ADR-20261013-financial-order-opening.md` | 수정 |
| `docs/adr/ADR-20261015-financial-user-limits.md` | 삭제 |
| `docs/adr/ADR-20261113-purchase-checkout.md` | 수정 |
| `docs/adr/ADR-20261121-purchase-approval.md` | 수정 |
| `docs/adr/ADR-20261201-financial-no-limits.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/code-rules/rule-65.md` | 수정 |
| `docs/adr/archive/ADR-20261015-financial-user-limits.md` | 신규 |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/spec.md` | 수정 |
| `docs/features/connectors/tossinvest-conditional-order/README.md` | 수정 |
| `docs/features/connectors/tossinvest-conditional-order/design.md` | 수정 |
| `docs/features/connectors/tossinvest-conditional-order/spec.md` | 수정 |
| `docs/features/connectors/tossinvest-connector/README.md` | 수정 |
| `docs/features/platform/mcp/README.md` | 수정 |
| `hermes/connectors/tossinvest/README.md` | 수정 |
| `hermes/connectors/tossinvest/skills/tossinvest/SKILL.md` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/__init__.py` | 수정 |
| `hermes/plugins/fos-ctx/hooks.py` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `test/repo/connector-neutral.test.ts` | 수정 |
| `web/src/app/api/financial-limits/[name]/route.ts` | 삭제 |
| `web/src/app/api/financial-limits/route.ts` | 삭제 |
| `web/src/components/chat/activity/activity-icon.tsx` | 수정 |
| `web/src/components/chat/approval-grouping.ts` | 수정 |
| `web/src/components/chat/financial-summary.tsx` | 수정 |
| `web/src/components/chat/limit-change-summary.tsx` | 삭제 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 |
| `web/src/components/connector/connector-limit-sections.tsx` | 삭제 |
| `web/src/components/connector/financial-limits.tsx` | 삭제 |
| `web/src/lib/connector-action-error.ts` | 수정 |
| `web/src/lib/connector-action-route.ts` | 수정 |
| `web/src/lib/connector-action.ts` | 수정 |
| `web/src/lib/decimal.ts` | 삭제 |
| `web/src/lib/financial-limits-route.ts` | 삭제 |
| `web/src/lib/financial-limits.ts` | 삭제 |
| `web/src/lib/financial-summary.ts` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `web/test/browser/approval-card.spec.ts` | 수정 |
| `web/test/browser/connector-connection.spec.ts` | 수정 |
| `web/test/node/connector-action-route.test.ts` | 수정 |
| `web/test/node/financial-limits-route.test.ts` | 삭제 |
| `web/test/unit/decimal.test.ts` | 삭제 |
| `web/test/unit/tool-kind.test.ts` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
