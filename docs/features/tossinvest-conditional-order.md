# 토스증권 조건주문

사용자가 대화에서 부탁한 토스증권 조건주문(감시가에 닿으면 토스가 나중에 자동으로 주문을 내는 주문)을 승인 카드에서 한 건씩 승인해 만들고 취소하는 기능이다. 합의한 변경과 단계는 [스펙](tossinvest-conditional-order/spec.md)이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `hermes/connectors/tossinvest/src/conditional-tools.ts`

## 요구

아직 운영에 열지 않았다. 지금은 조건주문을 읽기만 한다(`list_conditional_orders`, `get_conditional_order`).
만들기, 정정, 취소의 준비와 한 번 전송은 테스트 entry 에만 연결돼 있다. 도구와 계약, 테스트가 확인한 범위는 [토스증권 플러그인](tossinvest-connector.md) 의 「조건주문 REST 쓰기의 구현 보완안」 부터 「실제 DB producer 왕복」 까지가 갖는다.
