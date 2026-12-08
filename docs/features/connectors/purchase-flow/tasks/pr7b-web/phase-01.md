# phase 1: 승인 카드를 facts 와 choices 로 그리고 다시 찾기와 다시 하기 단추를 더한다

설계 [PR7 카드 한 장(웹)](../../design.md) 의 PR7b 행을 구현한다. 서버 계약은 PR6b 가 머지했다.

## 인수 조건

1. 승인 카드는 `choices` 의 `points` 묶음을 포인트 선택지로, `payment_method` 묶음을 결제 카드로 그린다. 웹은 옛 칸 `pointChoices`, `cards`, `defaultCardId`, `defaultPointsMode` 를 읽지 않는다. 승인 요청 본문(`pointsMode`, `cardId`)은 그대로다.
2. 승인 카드는 `facts` 를 읽기 전용 줄로 그린다. `shipping` 은 "배송지" 줄이고 모르는 종류는 이름 없는 줄이다(REQ11, DECISION34).
3. 하위 작업 줄 안의 시간이 지난 상품 카드와 구매 승인 카드는 "시간이 지났어요" 와 "다시 찾기" 단추를 보인다. 누르면 `POST /api/product-offers/{id}/retry` 를 한 번 부르고 받은 카드(`RETRIED`)로 바꿔 그린다. 줄 밖 카드는 지금 문구("다시 찾아 달라고 말씀해 주세요")다(REQ15).
4. 카드 상태 `RETRIED` 를 받아 그린다(목록에서 빠지지 않는다).
5. 하위 작업 줄 안의 막힌 주문서 준비 넘기기(`UNEXPECTED_PAGE` 이고 그 줄에 고른 카드가 있음)는 "다시 하기" 단추를 더하고 누르면 `RETRY` 로 닫는다. 거절되면 카드를 남기고 까닭을 보인다(REQ15).

## 바꿀 파일

| 파일 | 변경 |
| --- | --- |
| `web/src/lib/purchase-approval.ts` | 승인 카드 타입과 읽기를 `facts`, `choices` 로 옮긴다 |
| `web/src/components/chat/purchase-approval-section.tsx` | 두 묶음으로 그리고 시간 지남의 다시 찾기 |
| `web/src/lib/product-offer.ts`, `offer-state.ts` | `RETRIED`, 다시 찾기 호출 |
| `web/src/app/api/product-offers/[offerId]/retry/route.ts` | 새 라우트 |
| `web/src/components/chat/product-offer-card.tsx`, `use-product-offers.tsx` | 줄 안 카드의 다시 찾기 |
| `web/src/lib/handoff.ts`, `handoff-list.tsx`, `work-subtask-row.tsx`, `single-task-card.tsx`, `use-conversation-handoffs.tsx`, 닫기 라우트 | 다시 하기 |
| `web/test/node/*`, `web/test/browser/purchase-*.spec.ts` | 테스트 |

## 검증

```bash
# cwd: web/
pnpm typecheck && pnpm lint && pnpm test:node
pnpm test:browser purchase-approval-card.spec.ts product-offer-card.spec.ts purchase-steps.spec.ts
```
