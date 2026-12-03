# Phase 03. 웹의 상품 고르기 카드와 문서

**Execution profile**: standard

## 목표

답 아래에 서비스 이름을 모르는 상품 고르기 카드를 그리고, 옵션과 수량을 바꾸면 판매처 단추의 예상 합계가 바뀌며, "취소" 가 단추를 끈다.

**범위 외**: 판매처 단추 뒤 사용자 메시지(PR4).

## 컨텍스트

**요구사항**: REQ3, REQ6

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "카드 그리기"

- 카드는 `ChatCardFrame` 에 넣고 답 아래 카드 자리(`use-conversation-todo.tsx` 의 `renderLogins`)에 루트 실행 번호로 맞춰 그린다.
- 사진은 `referrerPolicy="no-referrer"` 로 그리고 읽지 못하면 자리를 비운다. `expires_at` 이 지나면 단추를 끄고 "다시 찾아 달라고 말씀해 주세요" 를 보인다. 카드가 떠도 옆 패널을 열지 않는다.
- 예상 합계 식은 `web/src/lib/product-offer.ts` 가 갖고 `test/resources/offer-total-v1.json` 을 노드 테스트가 검사한다.

## 작업 항목

### 1. 화면

`web/src/lib/product-offer.ts`(타입, 합계, 단추 판정, API 호출), `web/src/lib/product-offer-route.ts`(응답 모양 검사), `web/src/app/api/chat/conversations/[conversationId]/product-offers/route.ts`, `web/src/app/api/product-offers/[offerId]/choose/route.ts`, `.../cancel/route.ts`, `web/src/components/chat/product-offer-card.tsx`, `use-product-offers.tsx`, `use-conversation-todo.tsx` 연결.

### 2. 테스트

`web/test/node/product-offer.test.ts`(사례 표, 단추 판정), `web/test/browser/product-offer-card.spec.ts`(넓은 화면과 360px, 최근 구매가와 가격비교 링크, 미리 골라진 옵션과 수량, 옵션이나 수량을 바꾸면 금액이 바뀜, 없는 옵션이면 단추 꺼짐, 바로 살 수 없거나 옵션을 모르는 판매처는 가격과 링크만, 사진 없는 카드, 수명이 지나면 단추가 꺼지고 안내가 보임, 취소 뒤 단추 꺼짐, 다른 가짜 플러그인 이름).

### 3. 문서

`docs/features/connectors/purchase-flow/README.md`(만든 것 PR3), `docs/features/chat/chat/README.md` 의 카드 목록, 네이버 쇼핑 기능 파일의 "실제 계정으로 확인하기" 에 PR3 절차. 계획 폴더는 머지 전에 지운다.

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
