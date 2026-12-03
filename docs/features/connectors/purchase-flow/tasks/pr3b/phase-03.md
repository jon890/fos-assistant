# Phase 03. 카드 화면을 브라우저에서 확인하고 기능 문서를 맞춘다

**Execution profile**: standard

## 목표

상품 고르기 카드가 넓은 화면과 360px 에서 답 아래에 그려지고, 옵션과 수량이 단추 금액을 바꾸고, 고르기와 취소가 서버로 가는지 브라우저 테스트로 본다. 지금 동작을 기능 문서에 적는다.

**범위 외**: 실제 네이버 계정 확인. 배포 뒤 사람이 기능 파일의 절차로 돈다.

## 컨텍스트

**요구사항**: REQ3, REQ6

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "검증 전략"

- 브라우저 테스트는 `web/test/browser/browser-card.spec.ts` 처럼 실제 답을 만들고 카드 API 를 route 로 바꿔 상태를 만든다. 읽기 전에 `web/test/browser/README.md` 를 읽는다.
- 품질 묶음 문항은 더하지 않는다. 평가 전용 사용자는 사람이 직접 연결해야 하는 네이버 쇼핑을 연결하지 않았고 묶음 판정은 카드를 보지 못한다. 대신 네이버 쇼핑 기능 파일의 "실제 계정으로 확인하기" 에 절차를 더한다(코디네이터 결정 2026-12-04, 루트 `AGENTS.md` 의 "배포 뒤 기능 묶음" 예외).

## 작업 항목

### 1. `web/test/browser/product-offer-card.spec.ts` 신규

- 카드 칸(사진, 이름, 지난 구매, 판매처별 단추와 금액, 비교 링크, 다른 판매처, 취소)이 답 아래에 보인다.
- 옵션이나 수량을 바꾸면 단추 금액이 바뀌고, 그 판매처에 없는 값이면 단추가 꺼진다. 옵션을 모르는 판매처는 단추가 없다.
- 단추를 누르면 고르기 요청이 `{seller, options, quantity}` 로 가고 금액은 가지 않는다.
- "취소" 를 누르면 취소 요청이 가고 단추가 꺼지며 새 답이 생기지 않는다.
- 수명이 지난 카드는 단추가 꺼지고 "다시 찾아 달라고 말씀해 주세요" 가 보인다. 사진을 읽지 못하면 사진 자리가 없다.
- 넓은 화면과 360px(`page.setViewportSize`) 두 폭에서 돈다. 미리 고른 값이 골라져 있고, 바로 살 수 없는 판매처에 단추가 없는지도 본다.
- "취소" 가 turn 을 열지 않는 것은 서버 동작이라 PR3a 의 `ProductOffersTest` 가 갖는다. 이 테스트는 화면이 고르기 요청을 보내지 않는 것만 본다.

### 2. 문서

- `docs/features/connectors/purchase-flow/README.md` 의 "만든 것" 에 PR3b 를 더하고 마지막 문단을 지금 동작으로 고친다.
- `docs/features/connectors/naver-shopping/README.md` 에 도구 `prepare_offer` 와 "실제 계정으로 확인하기" 의 상품 고르기 카드 절차를 더한다.
- `docs/features/chat/chat/README.md` 의 답 아래 카드 목록에 상품 고르기 카드를 더한다.
- 이 계획 폴더(`docs/features/connectors/purchase-flow/tasks/pr3b/`)를 지운다.

## 검증

```bash
cd web && pnpm test:browser product-offer-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/test/browser/product-offer-card.spec.ts` | 신규 |
| `docs/features/connectors/purchase-flow/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
