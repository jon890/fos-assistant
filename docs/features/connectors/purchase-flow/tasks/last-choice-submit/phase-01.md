# Phase 01. 맡긴 탭과 브라우저 판정

**Execution profile**: deep

## 목표

맡긴 탭과 브라우저 판정을 구현하고 새 접수 전환 전의 동작을 유지한다.

**범위 외**: 플러그인 결제, 화면과 작업 지식, 신규 접수 전환, 운영 접근.

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8, REQ16, REQ17

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`, `docs/features/connectors/payment-handoff/design.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

- 제출 전 기록이 복구의 유일한 근거다. 실제 결제 없이 격리된 저장소와 브라우저로 확인한다.

## 작업 항목

### 1. 맡긴 탭과 브라우저 판정

계약에서 선택이 끝난 뒤의 카드 동작을 명시한다. 일반 대화의 현재 작업과 브라우저 회차를 잠금 안에서 대조해 봉인된 탭에서만 purchaseAssigned를 발급한다. 이동 전 표시와 직접 열린 자식 탭을 기록한다. 인증과 금융 양식은 막고 이전 요청은 기존 주문서 넘기기를 유지한다.

BrowserScreenLink.Rules에 서버가 확인한 탭을 넣는다. BrowserServiceScreens가 screen.read와 screen.act에만 purchaseAssigned=true와 tabId를 넣고, 조작 전에는 직전 읽기의 개정과 탭, 화면 회차를 잠금 안에서 다시 확인한다. 승인과 일반 조작에는 신호가 없다.

### 2. 회귀 검사

`BrowserServiceScreensTest`에서 screen.read와 screen.act에만 해당 탭과 신호가 들어가고 일반 요청에는 빠지는지 검증한다.

`BrowserPurchaseGrantTest`, `acts.test.ts`에서 인수 검증 표의 해당 사례를 테스트한다. 거절된 요청은 클릭하지 않았는지 확인하고 기존 구매도 함께 돌린다.

## 검증

```bash
pnpm --dir web contracts:lint
orch slot heavy -- node --test browser-image/tests/acts.test.ts
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*BrowserServiceScreensTest" --tests "*BrowserPurchaseGrantTest"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/test/java/com/bifos/assistant/browser/service/application/BrowserServiceScreensTest.java` | 수정 |
| `contracts/control-plane/common.yaml` | 수정 |
| `contracts/changes/purchase-assigned.patch.md` | 신규 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/screen-service.ts` | 수정 |
| `browser-image/service/acts.ts` | 수정 |
| `browser-image/service/screenshot.ts` | 수정 |
| `backend/core/src/main/resources/browser/page-read.js` | 수정 |
| `browser-image/tests/acts.test.ts` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserScreenLink.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/PurchasePreparationGrants.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutPreparationGrants.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/LastChoiceOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/LastChoice.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrantTest.java` | 수정 |
