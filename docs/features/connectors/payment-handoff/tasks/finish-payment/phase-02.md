# Phase 02. 결제 묶음 만들기, 열기와 마침 단추의 판단, 내역 보고

**Execution profile**: standard

## 목표

결제 넘기기마다 묶음을 만들고, 사람이 넘겨받은 화면을 열 때와 마침 단추를 누를 때 화면을 한 번 판단해 만료면 비서에게 내역을 읽히고, 그 보고로 완료나 결과 모름을 정한다.
없음이면 다음 phase 의 다시 누르기와 다시 열기, 새 승인 카드로 넘길 자리(`RESUBMITTING`, `REOPENING`, `REAPPROVING`)까지 전이한다.

**범위 외**: 실제로 결제 단추를 다시 누르는 경계와 새 승인 카드 연결은 phase 03, 화면 조작 거절과 확정, 팝업은 phase 04, 시간 제한과 기동 정리는 phase 05 다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "비서가 부르는 도구", "상태 전이", "화면 판단(REQ1)", "열기 판단 중 마침 단추", "내역 대조와 날짜만 보이는 주문", "두 경계" 의 이어 가기, 설계 DECISION4~7, DECISION12, DECISION23, DECISION34, DECISION35

- 인증 넘기기는 `PurchasePaymentOutcome.settle` 의 `AUTH_REQUIRED` 분기가 `PAYMENT_AUTH` 를 연다. 같은 트랜잭션에서 그 승인 줄을 묶음 첫 줄로 묶는다(`attemptActionId` 와 `payment_root_id` 는 자기 `id`, `orderSince` 는 실행 줄의 `consumed_at`). 승인 줄에 이미 `payment_root_id` 가 있으면(새 승인 카드) 그 묶음을 `HANDED` 로 보낸다.
- 주문서 넘기기는 새 MCP 도구 `payment_handoff` 가 그 탭으로 `PAYMENT` 넘기기를 열고 묶음을 만든다. 넘기기 줄은 지금 `PurchasePaymentExecutions.preparationHandoff` 처럼 `ConnectorAction.decided` 로 만든 Control Plane 줄이다. 화면 조작의 `HUMAN_STEP` 멈춤(까닭 `payment`)은 요약 없는 주문서 묶음으로 본다(`BrowserPageActRunner`).
- 화면 판단은 `PurchaseOrderScreens` 와 같은 방법(`LoginElements.digest`, `LoginJudgeRuns.run`, 8KB, 도구 없음)으로 `PaymentScreens.judge` 를 둔다. 답은 `COMPLETED`, `EXPIRED`, `ACTIVE`, `UNREADABLE` 과 보이는 상품, 결제 금액, 수량이다. 탭이 없어졌으면(`BrowserLeftTabs.gone`) `EXPIRED` 다.
- 열기 API 는 `POST /api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/view`, 본문 `{"state":"OPENED"|"FOLDED"}` 다. `ConnectorHandoffController` 에 둔다. 계약은 `contracts/control-plane/chat.yaml` 과 `openapi.yaml` 에 먼저 더한다.
- 마침 단추는 `HandoffButtons.close` 의 결제 분기가 묶음 있는 `PAYMENT_AUTH` 와 `PAYMENT` 를 닫은 뒤 `PaymentFlows.finish` 를 부르고 새 결과 `CHECKING` 을 돌려준다. 묶음 있는 `PAYMENT_AUTH` 는 지금 `ConnectorHandoffs.close` 의 `payments.confirm` 예약을 타지 않는다.
- 이어 가기는 맡긴 일이면 그 하위 작업 다시 실행, 없으면 그 대화의 기본 비서 turn 이다. 지금 `HandoffLoginContinuation.resume` 과 `ConnectorSubtaskWaits` 의 길을 쓴다. 정해 둔 글은 사용자 메시지로 저장하지 않는다.
- 하위 기능 자리는 설계 DECISION37 이다. `connector.payment` 를 `connector` 하위 기능 순서의 맨 위에 두고(phase 01 이 `SubFeatureOrder` 와 ADR-20261015 / package-layout 에 더했다), 승인, 주문서, 넘기기가 묶음 전이를 부를 때는 포트 `connector/approval/application/port/PaymentFlowHooks.java` 하나로 부른다. 구현은 `PaymentFlows` 다.
- 판단은 요청 밖 전용 실행기(`connector.payment` 의 `ThreadPoolTaskExecutor`, 종료 대기 켬)에서 돈다.
- 웹은 넘겨받은 화면(`web/src/components/chat/handoff-screen.tsx`)이 결제 넘기기를 펼칠 때 `OPENED`, 접을 때 `FOLDED` 를 한 번 부른다. 닫기 결과 타입에 `CHECKING` 을 더한다.

## 의도 메모

- 열 때 판단 실패와 `UNREADABLE` 은 만료가 아닌 것으로, 마침 단추 뒤 판단 실패는 완료 페이지를 보지 못한 것으로 본다(설계 DECISION7). 어느 쪽이든 다시 누르지 않는 쪽이다.
- 열기 판단 중 온 마침 단추는 판단을 새로 시작하지 않고 들어온 길만 바꾼다(설계 DECISION35).

## 작업 항목

### 1. `PaymentFlows`(application)

묶음 첫 줄 잠금(사용자, 첫 줄, 승인 줄, 실행 줄 순서)과 `phase` 조건 전이. 공개 메서드: `authHanded(action, row, now)`, `orderSheetHanded(...)`, `view(user, conversationId, handoffId, state)`, `finish(action)`, `report(caller, lookupId, report)`. 내역 결과 표(설계 "내역 대조" 의 들어온 길 표)를 그대로 옮긴다. `DONE` 이나 `UNKNOWN` 으로 닫을 때 그 시도의 승인 줄이 `WAITING` 이면 `resume` 뒤 `PurchasePaymentOutcome.recordConfirmed` 나 `bodies.unknown` 과 `TAB_CHECK` 로 닫는다(설계 "승인 줄 닫기"). 열기에서 `FOUND` 면 열린 `PAYMENT_AUTH` 를 `DONE` 으로 닫는다. 주문서 묶음의 결과 모름은 넘기기를 닫고 대화에 안내 한 줄을 남긴다.

### 2. `PaymentScreens`, 실행기, 이어 가기

`judge(userId, flow, tab, originExecutionId)` 와 완료 대조(인증 넘기기는 어느 승인값과, 주문서 넘기기는 `sheet` 와 상품, 금액, 수량). 내역 읽기 포트 `connector/payment/application/port/PaymentOrderLookup.java` 의 `request(rootId, sources)`(이름과 인자는 설계 그대로, 쇼핑 주문 전환 작업이 같은 포트를 부른다)와 지금 구현 `PaymentContinuations` 는 "범용 브라우저와 작업 지식으로 내역을 새 탭에서 읽고 `payment_orders_report` 로 lookupId 와 함께 보고하라" 는 글로 이어 간다.

### 3. MCP 도구 둘

`mcp` 에 `McpPaymentTools`(정의와 인자 검사)와 `McpPaymentCalls`(핸들러), 포트 `PaymentHandoffs`(application/port). `McpController` 핸들러 표, `McpToolCatalog` 목록과 `ENGLISH_LEADS`, 웹 도구 이름표(`web/packages/shared/src/lib/tool-label-table.ts`, `tool-kind.ts`)에 더한다. 사람 없음 표시가 있는 실행과 먼저 살펴보기 트리는 거절한다.

### 4. 열기 API, 마침 단추, 웹 호출

`ConnectorHandoffController.view`, `HandoffButtons` 결제 분기, `HandoffCloseResult.CHECKING`, 계약 두 파일, `handoff-screen.tsx` 와 API 클라이언트.

### 5. 테스트

- `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentFlowsTest.java`(신규, 가짜 Hermes 와 가짜 판단): 인증 넘기기를 열 때 만료면 판단 1회 뒤 `LOOKUP` 이고 비서 이어 가기가 lookupId 를 받음, 보고 `FOUND` 면 완료와 승인 줄 `SUCCEEDED`, `PAYMENT_AUTH` 닫힘. 마침 단추 뒤 완료 페이지면 내역 없이 완료, 대조가 어긋난 완료 페이지는 `LOOKUP`, 마침 단추 뒤 보고 `NONE` 은 결과 모름과 `TAB_CHECK`, 결제 누르기 경계가 불리지 않음. 열기 판단 중 온 마침 단추가 들어온 길을 바꿔 `ACTIVE` 면 `WRAPPING`, `NONE` 이면 결과 모름. 열 때 `ACTIVE` 면 `HANDED` 로 돌아감. 주문서 넘기기의 완료 페이지 대조는 금액이 다르거나 금액이 없으면 내역 읽기로 감. 늦은 열기는 판단을 다시 하지 않음. 30분 안 `NONE` 은 `RESUBMITTING`, 30분 뒤는 `REAPPROVING`, 이미 다시 누른 시도는 결과 모름. 열 때 `AMBIGUOUS` 와 `UNREADABLE` 은 30분 안과 뒤 모두 다시 누르지 않고 새 카드도 띄우지 않고 결과 모름. lookupId 없는 "다시 찾기" 보고는 결과 모름 인증 묶음을 골라 `NONE` 이면 `REAPPROVING`, 애매와 읽지 못함은 결과 모름 그대로. 같은 lookupId 의 보고 두 번, 기다리지 않는 lookupId 의 늦은 보고, 동시에 온 열기 두 번이 판단과 다시 누르기를 한 번만 부름. 주문서 넘기기의 "결제했어요" 뒤 `NONE` 은 다시 열지 않고 결과 모름.
- `backend/core/src/test/java/com/bifos/assistant/connector/payment/application/PaymentScreensTest.java`(신규): 답 읽기와 완료 대조.
- `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java`: 새 도구의 영어 요지.
- `web/test/unit/tool-label.test.ts`: 새 도구 이름표.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.connector.payment.*' --tests 'com.bifos.assistant.mcp.application.McpToolCatalogTest'
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.payment.PaymentFlowsTest' --tests 'com.bifos.assistant.connector.approval.application.ProductOffersTest'
pnpm --dir web exec vitest run test/unit/tool-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentFlows.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentScreens.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentContinuations.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/port/PaymentFlowHooks.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/port/PaymentOrderLookup.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/config/PaymentHandoffConfig.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/config/PaymentHandoffProperties.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentOutcome.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentExecutions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffCloseResult.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/payment/application/McpPaymentTools.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/payment/application/port/PaymentHandoffs.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpPaymentCalls.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/resources/application.yml` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/payment/application/PaymentScreensTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentFlowsTest.java` | 신규 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `web/src/components/chat/handoff-screen.tsx` | 수정 |
| `web/packages/shared/src/lib/tool-label-table.ts` | 수정 |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
