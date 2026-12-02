# Phase 03. Control Plane 이 나눈 흐름을 판정하고 비서를 기다린다

**Execution profile**: standard

## 목표

승인한 주문서 채우기가 `start` 로 시작해 `NAVIGATE` 면 승인 줄을 비서 기다림(`WAITING`, 단계 `agent`)으로 두고, `approval_resume` 이 `sheet` 로 이어 가거나 `stuck` 으로 넘기기 카드를 연다.

**범위 외**: 구매 탭 허락(phase 4).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "멈출 때", "깨우기", "실패와 일관성"

- 결과 판정은 `ConnectorCheckoutOutcome.settle`, 이어 가기는 `ConnectorApprovalResume.resume`, MCP 도구는 `McpApprovalResumeTool` 이다.
- 첫 실행은 `ConnectorFinancialApproval.run` 이 `resume` null 로 부른다. `navigation` 을 선언한 플러그인의 주문서 채우기만 `Resume(null, "start")` 로 보낸다.
- 자동 turn 은 `ConnectorActionResultSource` 가 `WAITING` 줄도 전한다.

## 의도 메모

- 비서 기다림의 탭은 `need` 가 빈 넘기기에 둔다. 넘기기 카드 목록과 알림은 `need` 가 있는 줄만 본다.
- 비서에게 줄 안내(탭 번호, 승인한 옵션, 수량)는 Control Plane 이 쓴 글로 결과 글에 봉인한다. 자동 turn 이 이 글을 `WAITING_INPUT` 대신 쓴다.
- `stuck` 의 글과 주문서 칸을 읽지 못한 안내는 새 컬럼 `handoff_note`(봉인, `handoff_note_key_id`)에 두고 넘기기 카드가 보인다.

## 작업 항목

### 1. `HttpHermesConnectorGuard` 가 탭 없는 `resume` 을 보낸다.
### 2. `ConnectorCheckoutOutcome.settle` 이 `NAVIGATE`, `NOT_SHEET`, `SHEET_MISMATCH`, `checked` 를 판정한다.
### 3. `ConnectorApprovalResume` 이 단계 `agent` 에서 넘기기 닫힘을 요구하지 않고 `sheet` 로 이어서 한다. `stuck`, `end` 를 받는다.
### 4. 마이그레이션 `handoff_note`, `handoff_note_key_id`(예약 번호), `ActionHandoff` 와 넘기기 카드 응답, 웹 카드가 그 글을 보인다.
### 5. 테스트: `CheckoutApprovalTest`, `ConnectorCheckoutOutcomeTest`.

## 검증

```bash
cd backend && ./gradlew test --tests '*CheckoutApprovalTest' --tests '*ConnectorCheckoutOutcome*' --tests '*McpApprovalResume*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorCheckoutOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorApprovalResume.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpApprovalResumeTool.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/CheckoutApprovalTest.java` | 수정 |
