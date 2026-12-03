## ADR-20261201 / financial-no-limits: 금융 주문의 금액 상한을 없애고 주문마다 승인받는다

- **status**: `accepted`
- Date: 2026-12-01
- **decision-type**: `domain-policy`
- **areas**: `connector`

### 맥락

금액을 미리 계산할 수 없는 시장가 수량 주문은 상한과 비교할 값이 없어 승인 카드까지 가지 못했다. 운영 최대치와 사용자 상한은 주문할 때 확인하는 금액과 별도로 관리해야 했다.

### 결정

서비스의 한 건 금액과 수량, 하루 합계 상한을 모두 제거한다. 금융 실행 전에는 key 파일과 계좌 허용 목록을 확인한다. 준비 결과의 형식과 승인 스냅샷, claim의 현재 권한과 일회 소비 검사는 그대로 적용한다. 사용자는 카드에서 계좌와 주문 내용을 보고 매번 승인한다. 토스의 고액 동의는 [조건주문 설계](../features/connectors/tossinvest-conditional-order/design.md)의 별도 승인 흐름으로 다룬다.

[ADR-20261015 / financial-user-limits](archive/ADR-20261015-financial-user-limits.md)를 대체한다. [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md)에서 상한을 개방 조건으로 둔 부분과 USD 상한 비교, 가격 없는 시장가 수량 주문을 닫던 결정을 대체한다.

### 결과

상한 설정, API, 도구와 화면을 제거한다. 마이그레이션은 대기 중인 상한 변경 카드의 기한을 먼저 당기고 상한 컬럼을 지운다. 이후 승인은 기존 만료 처리로 끝난다. 예전 서버 버전으로 되돌리려면 이전 스키마도 복원해야 한다.
