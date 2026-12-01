# Phase 01. 조건주문 승인 표시 블록

**Execution profile**: standard

## 목표

조건주문을 승인하기 전에 실제 실행 값과 자동 주문 또는 취소 안내를 읽을 수 있게 한다.

**범위 외** 고액 동의와 운영 도구 개방

## 컨텍스트

**요구사항**: REQ2, REQ3

**근거 문서**: `docs/features/connectors/tossinvest-conditional-order/spec.md`, `docs/features/connectors/tossinvest-conditional-order/design.md`

## 의도 메모

기존 일반 주문의 summary 는 표시 블록이 없어도 열어야 한다.

## 작업 항목

### 1. 토스 플러그인에서 실행 원문과 취소할 원주문으로 표시 블록을 만든다.
### 2. Python 과 Java 에서 공통 모양, 원문 참조, 크기를 검사한다. 승인 줄 응답에는 저장 scope 값과 manifest 의 이름을 붙인다.
### 3. 웹 서버가 응답을 투영하고 승인 카드가 범위, 행, 안내를 그린다. 열린 요약이 없는 줄은 거절만 남긴다.
### 4. 공통 vector, 각 모듈 테스트를 고치고 금융 승인 ADR 의 표시 방식 개정을 추가한다.

테스트는 `hermes/tests/test_connector_conditional_validation.py`, `web/test/browser/approval-card.spec.ts` 에서 경계와 표시를 고정한다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p test_connector_conditional_validation.py
cd hermes/connectors/tossinvest && bun test tests/conditional-trading.test.ts tests/conditional-financial.test.ts
cd backend && orch slot heavy -- ./gradlew test --tests '*ConnectorConditionalSnapshotTest'
cd web && node --experimental-strip-types --test test/node/connector-action-route.test.ts
cd web && orch slot heavy -- pnpm test:browser approval-card.spec.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialSummaries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorConditionalSnapshot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionSnapshot.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorOrderSnapshot.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConditionalSnapshotTest.java` | 수정 |
| `docs/adr/ADR-20261013-financial-order-opening.md` | 수정 |
| `hermes/connectors/tossinvest/src/prepare-conditional.ts` | 수정 |
| `hermes/connectors/tossinvest/tests/conditional-financial.test.ts` | 수정 |
| `hermes/connectors/tossinvest/tests/conditional-trading.test.ts` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_conditional_validation.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_guard_validation.py` | 수정 |
| `hermes/tests/test_connector_conditional_validation.py` | 수정 |
| `test/resources/conditional-snapshot-v1.json` | 수정 |
| `web/src/components/chat/financial-summary.tsx` | 수정 |
| `web/src/lib/connector-action-route.ts` | 수정 |
| `web/src/lib/connector-action.ts` | 수정 |
| `web/test/browser/approval-card.spec.ts` | 수정 |
| `web/test/node/connector-action-route.test.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/PreparedActionDisplay.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorPreparedDisplay.java` | 신규 |
| `web/src/components/chat/prepared-display.tsx` | 신규 |
| `web/src/lib/prepared-display-route.ts` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionDetails.java` | 수정 |
| `web/test/node/financial-limits-route.test.ts` | 수정 |
| `web/src/lib/prepared-display.ts` | 신규 |
