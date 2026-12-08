# 인수 검증 계획: pr7b-web

| 인수 조건 | 확인 |
| --- | --- |
| 1, 2 | `purchase-approval-card.spec.ts` 가 옛 칸 없이 `facts`, `choices` 만 준 카드로 금액, 기본값, 승인 본문, 배송지 줄을 본다. `purchase-approval.test.ts` 가 읽기 규칙을 본다 |
| 3, 4 | `purchase-steps.spec.ts` 가 시간이 지난 줄의 상품 카드와 승인 카드에서 다시 찾기를 한 번 부르고 `RETRIED` 를 그리는지, `product-offer-card.spec.ts` 가 줄 밖 카드의 지금 문구를 본다 |
| 5 | `purchase-steps.spec.ts` 가 줄 안 막힌 넘기기의 다시 하기가 `RETRY` 를 보내고, 거절이면 까닭을 보이는지 본다 |

데스크톱과 모바일 두 폭으로 돌린다.
