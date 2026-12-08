# 토스증권 조건주문

상태: 구현됨

covers: `connectors/tossinvest/src/conditional-tools.ts`

사용자가 대화에서 부탁한 토스증권 조건주문(감시가에 닿으면 토스가 나중에 자동으로 주문을 내는 주문)을 승인 카드에서 한 건씩 승인해 만들고 취소하는 기능이다.
준비, 승인 카드, 전송, 거절과 결과 모름의 실제 흐름과 만료일 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md), 구조와 검증 전략은 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 조건주문 도구: `connectors/tossinvest/src/conditional-tools.ts`
- 도구와 계약, 테스트가 확인한 범위: [토스증권 플러그인](../tossinvest-connector/flow.md) 의 "조건주문 REST 쓰기의 구현 보완안" 부터 "실제 DB producer 왕복" 까지
- 열 동작의 결정: [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 의 2026-12-04 개정 절

## 배포 뒤 확인

실제 토스 계좌의 첫 확인(소유자 계좌로 조건주문 하나를 만들고 취소)은 배포 뒤 소유자가 한다. 순서는 [기술 설계의 검증 전략](design.md#검증-전략)의 PR4 첫 실제 확인이 갖는다. 평가 전용 사용자에게는 토스 연결이 없어 조건주문 대화는 품질 묶음으로 보지 못한다.
