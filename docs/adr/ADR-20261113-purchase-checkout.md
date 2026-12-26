## ADR-20261113 / purchase-checkout: 구매는 금융 승인의 틀을 함께 쓰되 위험도를 `PURCHASE` 로 나눈다

**쇼핑과 예매의 구매는 금융 주문의 준비, 승인, 일회용 권한, 결과 판정을 그대로 쓴다. 다만 위험도는 `FINANCIAL` 이 아니라 `PURCHASE` 다.**
무엇을 승인받고 언제 다시 묻는지는 [구매의 마지막 선택](ADR-20261214-purchase-last-choice.md) 이 정한다.

## 왜

구매도 돈이 나가므로 승인한 내용을 고정하고, 한 번만 실행하고, 결과를 모르면 다시 보내지 않아야 한다. 금융 주문이 이미 이 장치를 갖고 있다.

그렇다고 위험도까지 같게 두면 증권 주문의 규칙이 쇼핑에 걸린다.
예를 들어 계좌 허용 목록 검사는 증권 주문에만 맞는다. 위험도가 같으면 검사마다 쇼핑을 골라내야 하고, 하나라도 빠뜨리면 규칙이 섞인다.

## 정한 것

- **위험도**: `PURCHASE` 는 `FINANCIAL` 처럼 언제나 승인을 요구하고 직접 호출을 거절한다. 모델 도구 목록에도 넣지 않는다.
- **주문서 종류**: 보호 선언의 종류 `CHECKOUT` 이 주문서를 채우는 실행이다. 실행 내용의 검증과 결과 판정을 증권 주문과 나눈다.
- **시작하는 실행**: 사람이 연 대화에서만 시작한다. 사람이 없는 실행이 부르면 거절한다.
- **결과 모름**: 구매 단추를 누른 뒤 결과를 모르면 다시 보내지 않고, 사용자에게 화면을 확인해 달라고 넘긴다.
- **사람 기다림**: 구매 단추를 누르기 전에 로그인 같은 사람 화면에서 멈추면 승인을 끝내지 않고 `WAITING` 으로 둔다. 사람이 풀면 새 승인 없이 이어 간다.
- **이어 갈 때의 권한**: 멈출 때 쓰지 않은 ticket 을 거두고 새로 낸다. 전송 권한을 쓰는 것은 그대로 승인 하나에 한 번이다.

## 고르지 않은 방법

- **구매를 `FINANCIAL` 로 두기**: 계좌 검사 같은 증권 규칙마다 쇼핑을 가르는 분기가 들어간다.
- **구매 전용 승인과 실행을 새로 만들기**: 검증, 암호화, 일회용 권한, 결과 모름 처리를 두 벌 갖게 된다.
- **일반 승인 줄로 실행하기**: 카드가 서버가 만든 요약이 아니라 모델이 보낸 인자를 보인다.

## 감수하는 점

- 결과를 모르는 구매는 사용자가 그 사이트에서 직접 확인해야 한다.

---

- **날짜**: 2026-11-13, 사람 기다림 2026-11-17
- **status**: `accepted`
- **정한 사람**: 사용자
- **관련 코드**: [`ToolPolicyDecision`](../../backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ToolPolicyDecision.java), [`ConnectorCheckoutOutcome`](../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorCheckoutOutcome.java), [`PurchasePaymentExecutions`](../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentExecutions.java)
- **관련 문서**: [주문서 채우기의 결과 판정](../features/connectors/connector-policy/flow.md#주문서-채우기의-결과-판정), [이어 가기 설계](../features/browser/browser-cowork/design.md)
- **관련 결정**: [금융 실행 내용의 저장](ADR-20261010-financial-execution-guard.md)
