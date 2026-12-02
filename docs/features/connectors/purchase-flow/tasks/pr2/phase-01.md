# Phase 01. 가격비교 판매처 목록과 상품 사진 읽기

**Execution profile**: standard

## 목표

상품 정보 보기(`get_product_detail`)의 `catalog` 결과가 판매처 목록을, `store` 와 `catalog` 결과가 사진 주소를 낸다. 비서가 판매처별 가격을 비교해 말할 재료다.

**범위 외**: 판매처 상품 화면을 다시 읽는 카드 금액(PR3), 주문서 채우기(PR1).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "PR2 판매처 목록과 사진"

- 상품 화면이 따로 부르는 요청을 탭이 받아 두는 방식(`src/tab.ts` 의 `watchResponses`, `src/store-api.ts`)을 그대로 따른다. 요청을 새로 보내지 않는다.
- 판매처 응답의 경로와 칸 이름은 아직 실측하지 못했다. `src/fields.ts` 에 "가설" 로 적고, 읽지 못하면 지금처럼 빈 `sellers` 와 `offers_unknown: true` 다. 실측이 오면 그 표만 고친다.

## 의도 메모

- 판매처 목록을 화면 조각(`self.__next_f`)에서 찾는 길은 2026-11-13 실측에서 가려내지 못했다. 설계대로 응답을 읽는다.
- `naver_pay_buy` 는 응답 칸이 아니라 상품 주소가 `store` 갈래일 때만 참이다(설계).

## 작업 항목

### 1. `connectors/naver-shopping/src/fields.ts`

`CATALOG_SELLERS_API`(경로 정규식, 배열 경로 후보, 항목 칸 후보: 판매처, 가격, 배송비, 주소, 배송 표시)와 `PRODUCT.image`, `CATALOG.image` 후보를 가설로 둔다.

### 2. `src/catalog-api.ts`(새 파일), `src/tab.ts`, `src/expressions.ts`, `src/parse-product.ts`, `src/tools.ts`

- 탭이 받아 둘 응답에 가격비교 판매처 응답을 더한다
- `parseSellers(body)` 가 항목마다 `{store, price_krw, shipping_fee_krw, naver_pay_buy, delivery_badge, url}` 을 내고, 판매처나 가격이나 주소를 읽지 못한 항목은 뺀다. 읽지 못한 배송비와 배송 표시는 `null` 이다
- `productDetail` 의 `catalog` 갈래가 응답을 기다려 읽고, 판매처가 하나라도 있으면 `offers_unknown` 을 빼고, 없으면 진단 줄을 남긴다
- `image_url` 은 `https` 주소일 때만 낸다

### 3. `tests/parse.test.ts`, `tests/tools.test.ts`

가짜 응답으로 판매처 칸, 바로 사는지(`classifyUrl(url).kind === "store"`), 다른 묶음 번호의 응답을 고르지 않음, 읽지 못한 칸의 `null`, 사진 주소의 `https` 검사, 응답이 없을 때의 `offers_unknown` 을 본다.

### 4. 도구 설명 `connectors/naver-shopping/assistant.json`

`catalog` 결과의 `sellers` 칸과 `store`, `catalog` 결과의 `image_url` 을 설명하고, `offers_unknown` 이면 `browser_page_read` 로 가격비교 화면을 읽게 한다.

## 검증

```bash
cd connectors/naver-shopping && bun test tests/parse.test.ts tests/tools.test.ts
cd connectors/naver-shopping && bun test
cd connectors/naver-shopping && bunx tsc --noEmit
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/src/fields.ts` | 수정 |
| `connectors/naver-shopping/src/catalog-api.ts` | 신규 |
| `connectors/naver-shopping/src/tab.ts` | 수정 |
| `connectors/naver-shopping/src/expressions.ts` | 수정 |
| `connectors/naver-shopping/src/parse-product.ts` | 수정 |
| `connectors/naver-shopping/src/tools.ts` | 수정 |
| `connectors/naver-shopping/src/urls.ts` | 수정 (가격비교 호스트 내보내기) |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 (버전 0.2.0) |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/tests/parse.test.ts` | 수정 |
| `connectors/naver-shopping/tests/tools.test.ts` | 수정 |
