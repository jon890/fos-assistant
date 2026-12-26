## ADR-20261013 / financial-digest-key-rotation: 금융 해시 key 를 바꾸면 이전 key 의 열린 줄이 끝날 때까지 금융을 닫는다

**이전 key 로 만든 줄 가운데 끝나지 않은 것이 하나라도 있으면 금융의 준비, 승인, 전송을 모두 거절한다.**

## 왜

같은 주문이 이미 있는지는 주문 내용을 비밀 key 로 계산한 해시(`request_key`)로 찾는다.
key 를 바꾸면 같은 주문도 다른 해시가 되어, 이전 key 로 저장한 줄을 찾지 못한다.

예를 들어 결과를 모르는 주문이 남아 있는데 key 를 바꾸면, 이미 나갔을 수 있는 주문을 새 주문으로 받을 수 있다.
금융은 주문을 놓치는 것보다 잠시 닫히는 쪽이 안전하고, key 교체는 드문 운영 작업이다.

## 정한 것

- **key 식별자**: 해시 값 앞에 어느 key 로 만들었는지를 적는다. 식별자로 key 를 알아낼 수는 없다.
- **닫는 조건**: 끝나지 않은 금융 줄이 지금 key 나 지금 승인 방식으로 만든 것이 아니면 닫는다.
- **끝난 줄**: 보지 않는다. 보면 key 를 한 번 바꾼 뒤로 계속 닫힌다.
- **검사하는 때**: 준비, 승인, 전송 직전의 확인(claim)이 모두 같은 검사를 지난다.
- **바꾸기 전**: 열린 금융 줄이 없는지 먼저 확인한다. 결과를 모르는 줄은 토스증권에서 확인한 뒤 정리한다. 방법은 `fos-home-infra` 가 갖는다.

## 고르지 않은 방법

- **이전 key 도 함께 보관해 모두 대조하기**: 하나라도 빠지면 다시 놓친다. 유출 때문에 key 를 바꿨다면 유출된 key 를 계속 쓰게 된다.

## 감수하는 점

- key 를 바꾼 뒤 결과를 모르는 줄이 남아 있으면 운영자가 정리할 때까지 금융이 닫힌다.
- 식별자가 짧아 서로 다른 두 key 가 같은 식별자를 가질 확률이 아주 조금 있다. 그때는 교체를 알아채지 못한다.

---

- **날짜**: 2026-10-13
- **status**: `accepted`
- **정한 사람**: 기록 없음
- **관련 코드**: [`ConnectorFinancialGate`](../../core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGate.java), [`FinancialDigest`](../../core/src/main/java/com/bifos/assistant/connector/financial/application/FinancialDigest.java), `ConnectorConditionalSnapshotTest`
- **관련 결정**: [금융 실행 내용의 저장](../../../docs/adr/ADR-20261010-financial-execution-guard.md)
