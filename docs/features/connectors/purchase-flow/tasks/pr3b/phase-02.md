# Phase 02. 웹이 상품 고르기 카드를 카드를 띄운 답 아래에 그린다

**Execution profile**: deep

## 목표

웹이 PR3a 의 카드 API 를 서버 라우트로 옮기고, 카드를 띄운 답 아래에 공통 카드 틀로 그린다. 옵션과 수량을 바꾸면 판매처 단추의 예상 합계가 바뀌고, 단추를 누르면 고르기, "취소" 를 누르면 취소를 보낸다.

**범위 외**: 판매처 단추 한 번 승인과 사용자 메시지(PR4). 브라우저 테스트와 기능 문서(phase 03).

## 컨텍스트

**요구사항**: REQ3, REQ6

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "PR3 상품 고르기 카드"

- Control Plane API(`ProductOfferController`): `GET /api/v1/chat/conversations/{id}/product-offers` 는 `OfferView[]`(`offerId, status, expiresAt, rootExecutionId, snapshot, choice, actionId`), `POST /api/v1/product-offers/{id}/choose` 는 본문 `{seller, options: {묶음 이름: 값 글}, quantity}`, `POST /api/v1/product-offers/{id}/cancel`. 오류 코드는 `PRODUCT_OFFER_NOT_FOUND`, `PRODUCT_OFFER_NOT_OPEN`, `PRODUCT_OFFER_INVALID_CHOICE`, `PRODUCT_OFFER_PREPARE_FAILED` 다. 카드가 바뀌면 서버가 승인 줄과 같은 사건(`ConnectorActionChanged`)을 내 대화의 `refreshKey` 가 바뀐다.
- 예상 합계의 식은 `OfferSnapshot.price` 와 같고 사례 표는 `test/resources/offer-total-v1.json` 이다.
- 서버 라우트와 호출 도우미는 승인 줄의 것(`web/src/lib/connector-action-route.ts`, `web/src/lib/connector-action.ts` 의 `callConnectorApi`)을 따른다(rule-55). 카드 틀은 `web/src/components/chat/chat-card-frame.tsx` 다.
- 답 아래 카드는 `web/src/components/chat/use-conversation-todo.tsx` 의 `tasksFor`(답 아래)와 `looseCards`(대화 맨 아래)가 그린다. 고른 뒤 열린 승인 카드는 같은 답 아래에 지금처럼 그려진다.

## 의도 메모

- 금액은 화면에서 서버로 보내지 않는다. 화면의 합계는 보이기만 하고 서버가 다시 계산한다.
- 옵션 칸은 판매처들의 묶음 이름별로 합치고 값은 이름별로 합친다(설계 DECISION7). 미리 고른 값(`defaults.options`)은 그 글과 같은 값이 있는 묶음에 고른다. 값이 하나뿐인 묶음은 그 값을 고른다. 나머지는 비워 두고 단추를 끈다.
- 옵션을 모르거나 배송비를 모르는 판매처는 단추 없이 가격과 링크만 보인다(설계 DECISION8). 바로 살 수 없는 판매처(`others`)도 같다.
- 수명은 서버 시각 `expiresAt` 이다. 그 시각에 다시 그려 단추를 끄고 "다시 찾아 달라고 말씀해 주세요" 를 보인다. 서버가 `EXPIRED` 로 줘도 같다.
- 고른 옵션의 추가 금액을 읽지 못했으면(`extra_krw` 가 `null`) "옵션 추가 금액은 주문서에서 확인돼요" 를, `regional_extra` 인 판매처에는 "지역 추가 배송비 별도" 를 보인다(설계 "예상 합계").
- 고르기 본문의 `seller` 는 원문 `sellers` 의 0부터 시작하는 번호다(`OfferChoice`).
- 고른 뒤 승인 줄이 아직 없는 카드(`CHOSEN`, `actionId` 없음)는 서버가 같은 값으로 다시 열기를 받는다. 카드에 "승인 카드 다시 열기" 를 둔다.
- 사진은 `referrerPolicy="no-referrer"` 로 그리고 읽지 못하면 자리를 비운다. 화면은 서비스 이름을 모른다.
- 카드가 떠도 옆 패널을 열지 않는다(스펙 DECISION10).

## 작업 항목

### 1. `web/src/lib/product-offer.ts` 신규

- 타입 `ProductOffer`, `OfferSnapshot`, `OfferSeller`, `OfferOther`, 상태 `OPEN | CHOSEN | CANCELLED | EXPIRED`.
- `offerTotal(seller, options, quantity): number | null` 은 `OfferSnapshot.price` 와 같은 식이다.
- `offerGroups(sellers)`(합친 옵션 칸), `initialChoice(snapshot)`(미리 고른 값), `sellerUsable(seller)`.
- 호출 도우미 `readProductOffers`, `chooseProductOffer`, `cancelProductOffer` 는 `callConnectorApi` 를 쓴다.
- `web/src/lib/connector-action-error.ts` 에 카드 오류 문구를 더한다.

### 2. `web/src/lib/product-offer-route.ts` 와 서버 라우트 셋

- `safeOffer` 가 응답 계약의 칸만 복사하고 원문 모양을 다시 본다(어긋난 카드는 목록에서 뺀다).
- `web/src/app/api/chat/conversations/[conversationId]/product-offers/route.ts`(GET), `web/src/app/api/product-offers/[offerId]/choose/route.ts`, `.../cancel/route.ts`(POST). 고르기 본문은 `json-body` 도우미로 읽어 `{seller, options, quantity}` 만 넘긴다.

### 3. `web/src/components/chat/product-offer-card.tsx`, `use-product-offers.tsx` 신규, `use-conversation-todo.tsx` 수정

- 카드: 머리(상품 이름, 상태 한 줄), 사진, 지난 구매, 가격 비교 링크, 옵션 고르기 칸, 수량 칸, 판매처 줄(단추나 가격과 링크), 다른 판매처, "취소". 보내는 동안 단추를 끄고, 실패하면 문구를 보인다.
- 훅: 대화와 `refreshKey` 로 목록을 읽고, `rootExecutionId` 가 보이는 답이면 그 답 아래, 아니면 대화 맨 아래에 그린다. 고르기와 취소의 응답으로 그 카드를 바꾼다.
- `tasksFor` 의 맨 앞(승인 카드 위)에 그 답의 상품 고르기 카드를 두고 `looseCards` 와 `tasksVersion` 에 더한다.

### 4. 이 phase 를 검증하는 테스트

- `web/test/unit/product-offer.test.ts`: `test/resources/offer-total-v1.json` 의 모든 사례가 `offerTotal` 과 같다. 합친 옵션 칸, 미리 고른 값.
- `web/test/node/product-offer-route.test.ts`: `safeSnapshot` 이 `test/resources/offer-snapshot-v1.json` 의 모든 사례에서 Control Plane 과 같은 판정을 낸다. `safeOffer` 가 계약 밖 칸을 버리고, `safeChoiceBody` 가 금액 칸을 버리고 틀린 본문을 거절한다.
- `tasksFor` 의 일찍 끝나는 조건에 카드를 더한다.

## 검증

```bash
cd web && node --test test/unit/product-offer.test.ts test/node/product-offer-route.test.ts
cd web && pnpm lint && pnpm format:check && pnpm typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/product-offer.ts` | 신규 |
| `web/src/lib/product-offer-route.ts` | 신규 |
| `web/src/lib/connector-action-error.ts` | 수정 (카드 오류 문구) |
| `web/src/app/api/chat/conversations/[conversationId]/product-offers/route.ts` | 신규 |
| `web/src/app/api/product-offers/[offerId]/choose/route.ts` | 신규 |
| `web/src/app/api/product-offers/[offerId]/cancel/route.ts` | 신규 |
| `web/src/components/chat/product-offer-card.tsx` | 신규 |
| `web/src/components/chat/use-product-offers.tsx` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 (카드 자리) |
| `web/test/unit/product-offer.test.ts` | 신규 |
| `web/test/node/product-offer-route.test.ts` | 신규 |
