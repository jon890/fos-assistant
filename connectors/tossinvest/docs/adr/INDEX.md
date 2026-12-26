# 토스증권 플러그인 ADR 목록

토스증권 플러그인 하나의 코드가 지키는 결정이다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](../../../../docs/adr/INDEX.md#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-20261204 / tossinvest-account-reads](ADR-20261204-tossinvest-account-reads.md) | 토스증권 계좌의 보유, 잔고, 주문 내역은 승인 없는 읽기 도구로 둔다 | - | Accepted |
| [ADR-20261204 / tossinvest-decimal-values](ADR-20261204-tossinvest-decimal-values.md) | 토스증권의 금액과 수량은 API 가 준 10진수 글 그대로 둔다 | - | Accepted |
| [ADR-20261204 / tossinvest-token-retry](ADR-20261204-tossinvest-token-retry.md) | 토스증권 토큰은 프로세스 메모리에 두고, 무효 토큰과 호출 한도 초과만 한 번 다시 보낸다 | - | Accepted |

## 보관

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-20261008 / tossinvest-connector](archive/ADR-20261008-tossinvest-connector.md) | 토스증권 커넥터는 읽기 도구만 두고, 토큰은 프로세스 메모리에서 한 번에 하나만 다시 받는다 | - | Superseded |

<!-- adr-list end -->
