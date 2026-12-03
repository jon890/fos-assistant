# 토스증권 플러그인 ADR 목록

토스증권 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261204 / tossinvest-account-reads](ADR-20261204-tossinvest-account-reads.md) | 토스증권 계좌의 보유, 잔고, 주문 내역은 승인 없는 읽기 도구로 둔다 | Accepted |
| [ADR-20261204 / tossinvest-decimal-values](ADR-20261204-tossinvest-decimal-values.md) | 토스증권의 금액과 수량은 API 가 준 10진수 글 그대로 둔다 | Accepted |
| [ADR-20261204 / tossinvest-token-retry](ADR-20261204-tossinvest-token-retry.md) | 토스증권 토큰은 프로세스 메모리에 두고, 무효 토큰과 호출 한도 초과만 한 번 다시 보낸다 | Accepted |

## 보관

결정 전체가 대체되거나 퇴역한 ADR 이다. 파일은 `archive/` 에 있다.

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261008 / tossinvest-connector](archive/ADR-20261008-tossinvest-connector.md) | 토스증권 커넥터는 읽기 도구만 두고, 토큰은 프로세스 메모리에서 한 번에 하나만 다시 받는다 | Superseded. 위 세 ADR 과 [ADR-20261013 / financial-order-opening](../../../../docs/adr/ADR-20261013-financial-order-opening.md) 이 전체 대체 |
