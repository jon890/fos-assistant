## ADR-20261010 / financial-execution-guard: 사용자가 승인한 금융 주문의 내용은 저장한 뒤 바꾸지 않는다

**준비할 때 실제로 보낼 내용과 카드에 보일 내용을 함께 저장하고, 승인과 전송은 그 저장한 내용만 쓴다.**
전송 권한은 승인 하나에 한 번만 쓸 수 있다.

## 왜

모델이 부른 인자와 실제로 보낼 주문은 다를 수 있다. 준비하면서 빠진 값을 채우고 수량이나 금액을 정리하기 때문이다.
모델의 인자만 보고 승인하면 사용자가 본 값과 나간 주문이 달라진다.

예를 들어 "10만 원어치" 를 준비하면서 수량을 정했다면, 카드에는 정한 수량이 보여야 하고 그 수량이 그대로 나가야 한다.

## 정한 것

- **따로 저장**: 모델 인자, 실제로 보낼 인자, 카드의 표시 값을 구분해 저장하고 서로 맞는지 검사한다.
- **바꾸지 않기**: 저장한 뒤에는 실행 내용과 표시 값을 고치지 않는다. 승인 줄을 지우면 함께 지운다.
- **암호화**: 본문은 사용자 데이터 key 로 봉인하고 사용자, 줄, 칸에 묶는다. 풀지 못하거나 원문 해시가 다르면 거절한다.
- **엄격히 읽기**: 빠진 키, 모르는 키, 중복 키, 다른 타입이 있으면 거절한다.
- **같은 주문의 기준**: 사용자, 플러그인, 도구, 계좌와 정리한 실행 인자로 판단한다. 카드의 글이나 주문 번호는 쓰지 않는다.
- **한 번만 보내기**: 플러그인은 전송 직전에 Control Plane 에 일회용 권한(ticket)을 내고 확인(claim)을 받아야 보낸다. 확인은 한 번만 성공한다.
- **권한 다시 보기**: 확인할 때 연결, 바인딩, 플러그인 선언이 준비할 때와 같은지 다시 대조한다.
- **HTTP 와 잠금**: 플러그인 선언을 HTTP 로 읽는 동안 DB 연결과 잠금을 쥐지 않는다. 읽은 뒤 새 트랜잭션에서 사용자, 승인 줄, 실행 내용 순으로 잠그고 다시 대조한다.
- **남기지 않는 것**: key 값과 권한 원문을 DB 나 로그에 남기지 않는다.

## 고르지 않은 방법

- **모델 인자만 승인하기**: 준비하면서 채우거나 정리한 값과 사용자가 본 값이 달라진다.
- **표시 글이나 주문 번호로 같은 주문을 가리기**: 같은 주문을 새 요청으로 읽을 수 있다.
- **HTTP 를 기다리는 동안 잠그고 있기**: 바깥 응답이 늦으면 그 사용자의 다른 일까지 멈춘다.

---

- **날짜**: 2026-10-10
- **status**: `accepted`
- **정한 사람**: 기록 없음
- **관련 코드**: [`ConnectorExecutionSnapshot`](../../backend/core/src/main/java/com/bifos/assistant/connector/financial/domain/ConnectorExecutionSnapshot.java), [`ConnectorExecutionGuard`](../../backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionGuard.java)
- **관련 문서**: [금융 실행 내용의 저장과 검증](../features/connectors/connector-policy/flow.md#금융-실행-내용의-저장과-검증), [저장 모델](../../backend/docs/data-schema.md), [사용자 데이터 암호화](../../backend/docs/adr/ADR-20261008-data-encryption.md)
- **관련 결정**: [주문을 여는 방식](ADR-20261013-financial-order-opening.md), [보내지 않은 주문의 판정](ADR-20261012-financial-unsent-proof.md)
