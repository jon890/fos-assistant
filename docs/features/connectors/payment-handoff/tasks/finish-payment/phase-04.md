# Phase 04. 본인 확인 클릭 막기, 키패드 표시, 확정 단추, 팝업 정리

**Execution profile**: standard

## 목표

결제를 넘긴 동안 비서가 그 탭을 누르지 못하게 하고, 숫자 키패드를 사람만 다루는 덩어리로 표시하며, 결제 뒤 확정 단추와 팝업 닫기를 승인 범위 안에서만 한 번씩 누른다.

**범위 외**: 시간 제한 일정은 phase 05, 작업 지식 글은 phase 06 이다.

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "본인 확인 화면의 클릭 막기", "확정 단추(REQ5)와 팝업(REQ6)", 설계 DECISION8, DECISION19

- 거절은 `McpBrowserTabTools` 가 화면 조작 도구(`browser_page_click`, `browser_page_act`, `browser_page_open`)를 실행하기 전에 포트 `PaymentHandoffGuard.open(executionRootId)` 로 묻는다. 결제 넘기기의 묶음이 `HANDED` 인 동안 그 묶음을 연 실행 트리 전체를 **탭과 상관없이** 거절한다. 인증 창이 새 탭으로 떠도 막힌다. 읽기 도구와 `browser_tab_open` 은 막지 않는다. `CHECKING` 뒤의 상태(`LOOKUP`, `REOPENING`, `WRAPPING` 등)는 막지 않는다. 내역 읽기, 다시 열기, 팝업 정리가 같은 트리의 조작을 쓴다. 거절 상태는 `payment_handoff_open`, 결과 글은 "사람이 결제 화면을 마칠 때까지 화면을 누르지 않는다" 다.
- `mcp` 는 `connector` 보다 아래라 포트로만 부른다. 포트는 phase 02 와 같은 자리 `mcp/payment/application/port/` 에 두고 구현은 `connector/payment/application/` 에 둔다.
- 키패드 표시는 사이트 이름을 보지 않는다. page-read.js 가 한 덩어리 안에서 이름이 숫자 한 글자이거나 빈 단추가 10개 이상 모인 것을 키패드로 보고 그 단추에 human_only, reason `secret` 을 붙인다.
- 확정 단추: 인증 넘기기의 마침 단추 뒤 판단이 `ACTIVE` 면 `PaymentScreens.confirmTarget` 판단을 한 번 한다. 상품과 최종 금액이 보이고 보이는 값이 모두 승인값과 같을 때만 `PaymentSubmission.confirm(rootId, approvalActionId, target)` 이 그 요소를 `BrowserPageActs` 로 한 번 누른다. 승인 줄이 `WAITING` 일 때 `confirm_claimed_at` 을 조건부로 적은 경우에만 연다. 판단 사이에 승인 줄이 끝났으면 누르지 않고 내역 읽기로 간다. 누른 뒤 판단을 한 번 더 해 완료 페이지면 완료, 아니면 다시 누르지 않고 내역 읽기로 간다. 주문서 넘기기는 이 길이 없다.
- 팝업: 확정 단추가 없거나 누른 뒤에도 `ACTIVE` 면 `WRAPPING` 에서 비서를 이어 가 팝업을 거절 쪽으로 닫게 한다. 포트 `PaymentPopupGrant` 는 로그인 화면 거절 다음, 구매 탭 허락(`BrowserPurchaseGrant.act`) 앞에서 본다. `WRAPPING` 묶음의 넘긴 탭에서 온 클릭 하나짜리 `browser_page_act` 만 대상이다. Control Plane 이 그 탭을 읽고 `PaymentScreens.declineTarget` 판단을 한 번 해, 판단이 고른 거절 단추가 비서가 고른 요소와 같을 때만 카드 없이 누른다. 사람 몫 요소, 판단이 거절 단추를 고르지 못한 화면, 다른 요소는 거절하고 "사람에게 넘긴다" 를 돌려준다. 한 `WRAPPING` 에서 3번까지다. 넘긴 탭이 아니면 아무것도 하지 않고 구매 탭 허락으로 간다.
- `WRAPPING` 의 이어 가기 turn 이 끝나면 화면 판단을 한 번 더 해 완료 페이지면 완료, 아니면 내역 읽기로 간다. turn 끝은 지금 이어 가기 실행의 끝 사건을 받는다.

## 작업 항목

### 1. 넘긴 동안 거절

`mcp/payment/application/port/PaymentHandoffGuard.java`, `connector/payment/application/PaymentHandoffGuards.java`, `McpBrowserTabTools` 의 조작 앞 거절, `browser-tools.json` 의 오류 설명.

### 2. 키패드 표시

`backend/core/src/main/resources/browser/page-read.js` 의 `reasonOf` 와 덩어리 묶음.

### 3. 확정 단추

`PaymentScreens.confirmTarget`, phase 03 의 `connector/payment/application/PaymentSubmissions.java` 에 `confirm` 구현, `ConnectorActionExecution.claimConfirm`(승인 줄 `WAITING` 조건은 구현이 잠근 뒤 본다), `PaymentFlows.finish` 의 `ACTIVE` 분기에서 확정 단추를 팝업 정리보다 먼저 부름.

### 4. 팝업 거절 단추와 WRAPPING 끝

`mcp/payment/application/port/PaymentPopupGrant.java` 와 구현, `PaymentScreens.declineTarget`, `McpBrowserTabTools.actPage` 의 허락 순서, 이어 가기 turn 끝의 재판단.

### 5. 테스트

- `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java`: `HANDED` 동안 그 실행 트리의 click, act, open 이 넘긴 탭과 다른 탭 모두 `payment_handoff_open` 으로 거절, 읽기와 `browser_tab_open` 은 허용, `LOOKUP` 과 `REOPENING` 동안은 조작 허용, 다른 실행 트리는 허용.
- `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentWrapUpTest.java`(신규, 가짜 판단과 가짜 실행기): 확정은 값이 모두 같을 때 한 번만 누름, 금액이 보이지 않거나 옵션이 다르면 누르지 않음, 두 번째 confirm 거절, 판단 사이에 승인 줄이 끝나면 누르지 않고 `LOOKUP`, 누른 뒤 완료 페이지가 아니면 다시 누르지 않고 `LOOKUP`, 주문서 넘기기는 confirm 이 불리지 않음. 팝업은 판단이 고른 거절 단추와 같은 요소만 누름, 비서가 "가입하기" 를 고르면 거절, 판단이 고르지 못하면 거절, 3번 뒤 거절, `WRAPPING` 이 아니거나 넘긴 탭이 아니면 구매 탭 허락으로 감. `WRAPPING` 의 이어 가기 turn 끝에 완료 페이지면 완료, 아니면 `LOOKUP`.
- `web/test/browser/page-read-script.spec.ts` 와 `web/test/browser/payment-keypad.spec.ts`(신규, 가짜 결제 화면): 숫자 한 글자 단추와 빈 단추를 섞은 키패드가 human_only 로 읽히고, 넘긴 동안 조작 도구를 불러도 HTML 이 센 키패드 클릭 수가 0.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.mcp.application.McpBrowserActPlanTest' :app:test --tests 'com.bifos.assistant.connector.approval.application.Payment*'
orch slot heavy -- pnpm --dir web test:browser:pure page-read-script.spec.ts payment-keypad.spec.ts
```

## 변경 파일

앞 회차 커밋이 넘긴 동안 거절(`PaymentHandoffGuard`)과 키패드 표시를 먼저 넣었다. 이 표는 남은 확정 단추와 팝업 커밋의 파일이다.

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/payment/application/port/PaymentPopupGrant.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentPopupGrants.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/domain/BrowserToolText.java` | 수정 |
| `backend/core/src/main/resources/mcp/browser-tools.json` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentFlows.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentSubmissions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentContinuations.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentFlow.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActPlanTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/PaymentWrapUpTest.java` | 신규 |
| `web/test/browser/payment-keypad.spec.ts` | 신규 |
| `web/test/browser/playwright.pure.config.ts` | 수정 |
| `docs/features/connectors/payment-handoff/design.md` | 수정 |
