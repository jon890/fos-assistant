# Phase 02. 웹의 상품 고르기 카드와 문서

**Execution profile**: standard

## 목표

답 아래에 서비스 이름을 모르는 상품 고르기 카드를 그린다. 옵션과 수량을 바꾸면 판매처 단추의 예상 합계가 바뀌고, 판매처 단추가 고르기를, "취소" 가 취소를 부른다.

**범위 외**: 판매처 단추 뒤 사용자 메시지와 바로 시작(PR4).

## 컨텍스트

**요구사항**: REQ3, REQ6

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "카드 그리기", "예상 합계", "옵션 칸 모양"

- API: `GET /api/v1/chat/conversations/{id}/product-offers`, `POST /api/v1/product-offers/{id}/choose` `{seller, options: {묶음: 값}, quantity}`, `POST /api/v1/product-offers/{id}/cancel`. 응답은 `OfferView`(`offerId, status, expiresAt, rootExecutionId, snapshot, choice, actionId`).
- 카드는 `ChatCardFrame` 에 넣고 `use-conversation-todo.tsx` 의 답 아래 카드 자리에 루트 실행 번호로 맞춰 그린다. 답에 붙지 않으면 대화 맨 아래(`looseCards`).
- 사진은 `referrerPolicy="no-referrer"`, 읽지 못하면 자리를 비운다. `expiresAt` 이 지나면 단추를 끄고 "다시 찾아 달라고 말씀해 주세요" 를 보인다. 옆 패널을 열지 않는다.
- 고르면 승인 카드가 열리므로 승인 목록을 다시 읽게 한다.
- 예상 합계 식은 `web/src/lib/product-offer.ts` 가 갖고 `test/resources/offer-total-v1.json` 을 노드 테스트가 검사한다.
- 응답은 Next 라우트가 계약 칸만 옮긴다(rule-55, `connector-action-route.ts` 의 방식).

## 작업 항목

### 1. 화면

`web/src/lib/product-offer.ts`(타입, 합계, 옵션 묶음 합치기), `web/src/lib/product-offer-route.ts`(응답 모양 검사), Next 라우트 셋, `web/src/components/chat/product-offer-card.tsx`, `use-product-offers.tsx`, `use-conversation-todo.tsx` 연결.

### 2. 테스트

`web/test/node/product-offer.test.ts`(사례 표, 묶음 합치기, 응답 모양), `web/test/browser/product-offer-card.spec.ts`(넓은 화면과 360px, 지난 구매와 가격비교 링크, 미리 고른 값, 옵션이나 수량을 바꾸면 금액이 바뀜, 없는 옵션이면 단추 꺼짐, 옵션을 모르는 판매처와 다른 판매처는 가격과 링크만, 사진 없는 카드, 수명 지난 카드, 고르기 요청 본문, 취소 뒤 단추 꺼짐).

### 3. 문서와 품질 묶음

`docs/features/connectors/purchase-flow/README.md`(만든 것), `docs/features/chat/chat/README.md` 의 카드 목록, 네이버 쇼핑 기능 README 의 실제 계정 확인 절차, `backend/src/main/resources/quality/bundles/` 의 구매 흐름 묶음 문항. 계획 폴더는 머지 전에 지운다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && node --test test/node/product-offer.test.ts
cd web && pnpm test:browser test/browser/product-offer-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/product-offer.ts` | 신규 |
| `web/src/lib/product-offer-route.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/product-offers/route.ts` | 신규 |
| `web/src/app/api/product-offers/[offerId]/choose/route.ts` | 신규 |
| `web/src/app/api/product-offers/[offerId]/cancel/route.ts` | 신규 |
| `web/src/components/chat/product-offer-card.tsx` | 신규 |
| `web/src/components/chat/use-product-offers.tsx` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/test/node/product-offer.test.ts` | 신규 |
| `web/test/browser/product-offer-card.spec.ts` | 신규 |
| `docs/features/connectors/purchase-flow/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
