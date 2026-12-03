# Phase 01. 네이버 쇼핑 플러그인이 상품 고르기 카드 원문을 낸다

**Execution profile**: deep

## 목표

플러그인에 카드 도구 `prepare_offer` 를 더하고 `assistant.json` 의 `execution_guard.offer_tool` 로 선언한다. 판매처마다 상품 화면을 다시 읽어 PR3a 가 정한 카드 원문(`test/resources/offer-snapshot-v1.json` 의 꼴)을 낸다.

**범위 외**: 웹 카드(phase 02), 판매처 단추 한 번 승인(PR4). 모델의 `prepare_checkout` 은 PR4 전까지 그대로 둔다.

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "PR3 상품 고르기 카드", "시간 제한(2026-12-03 구현 정정)"

- PR3a 가 서버 쪽을 끝냈다. 모델이 `offer_tool` 을 부르면 Control Plane(`ProductOfferIntakeService`)이 대시보드 준비 경로로 그 도구를 모델 인자 그대로 한 번 부르고(`connector_prepare.py` 의 `_run_connector_prepare`, 20초), 결과를 `connector_offer_validation.py` 와 `OfferSnapshot.valid` 로 본 뒤 카드 줄을 만든다. 도구는 `readOnlyHint: true` 여야 목록에서 골라진다.
- 결과의 꼴은 `{v: 1, title, image_url, last_purchase, compare_url, sellers, others, defaults}` 이고 칸은 정확히 이것뿐이다. 판매처는 `{store, url, price_krw, options: [{name, values: [{label, extra_krw, sold_out}]}], options_unknown, shipping: {fee_krw, free_over_krw}, regional_extra}` 이다. 판매처 1\~8곳, 옵션 묶음 3개까지, 값 1\~50개, 다른 판매처(`others`) 40곳까지다.
- 상품 화면 읽기는 `src/product-read.ts` 의 `readStore` 와 `src/parse-product.ts` 의 `parseStoreProduct` 를 그대로 쓴다. 가격비교 화면은 `src/tools.ts` 의 `productDetail` 이 `catalog` 결과(`title`, `image_url`, `sellers`)를 낸다.
- 탭은 `src/tab.ts` 의 `workInTab`/`readInTab` 이다. 사람에게 넘긴 탭은 다음 탭 열기가 닫으므로 넘기기 오류를 만나면 그 뒤 판매처를 읽지 않는다.

## 의도 메모

- 카드 제목은 가격비교 화면의 묶음 이름, 없으면 처음 읽은 판매처 상품의 이름이다. 모델이 준 `title` 은 둘 다 없을 때만 쓴다. 금액과 판매처는 모델 값을 쓰지 않는다(설계 "판매처 단추의 금액은 모두 플러그인이 다시 읽은 값").
- 바로 살 수 없는 판매처(`naver_pay_buy` 거짓)는 `others` 로 옮긴다. 옵션 묶음이 3개를 넘거나 값이 빈 묶음이 있거나 옵션을 읽지 못했으면 `options_unknown` 참과 빈 `options` 다. 값이 50개를 넘으면 앞 50개만 넣는다.
- 시간: 14초가 지나면 남은 판매처와 가격비교 화면을 읽지 않는다. 각 탭 읽기의 제한 시간은 시작부터 17초까지 남은 시간이라 대시보드 20초 안에서 끝난다.
- 판매처 이름이나 가격을 읽지 못한 판매처는 빼고, 예상 밖 화면(`unexpected_page`)도 그 판매처만 빼고 다음 판매처를 읽는다. 로그인, 보안 확인, 브라우저를 사람이 쓰는 중, 브라우저에 닿지 않음은 다음 판매처도 막히므로 거기서 멈춘다.
- 바로 살 판매처를 한 곳도 읽지 못하면 첫 오류 코드로, 읽은 곳이 모두 바로 살 수 없는 판매처면 `NAVER_SHOPPING_NOT_BUYABLE` 로 거절한다. 사람이 풀 화면(로그인, 보안 확인)은 탭을 남기고 넘기기 칸 없는 오류로 끝낸다(`prepareCheckout` 과 같다).

## 작업 항목

### 1. `connectors/naver-shopping/src/offer.ts` 신규

- `OFFER_TOOL = "prepare_offer"`, 입력 타입 `OfferInput = {title, sellers: string[], compare_url?, last_purchase?, defaults?}` 와 `checkOfferInput`(판매처 1\~8, 주소는 `classifyUrl` 의 `store`, 같은 주소 하나로, 가격비교 주소는 `catalog`, 지난 구매 `{amount_krw 0\~10억 미만 정수, paid_at 1\~40자}`, 미리 고른 값 `{options 0\~3개 1\~100자, quantity 1\~99}`. 어기면 `NAVER_SHOPPING_INVALID_INPUT`).
- `offerSeller(read: StoreRead, url)` 가 판매처 칸이나 `others` 칸을 만든다.
- `prepareOffer(env, input, deps)` 가 판매처를 차례로 읽고(`readInTab` + `PRODUCT_STATE` + `readStore`), 남은 시간이 있으면 가격비교 화면을 `productDetail` 로 읽어 제목, 사진, 다른 판매처를 채운다. 진단 줄(`logDiagnostic(OFFER_TOOL, ...)`)은 끝날 때 하나다.

### 2. `src/server.ts`, `assistant.json`, `skills/naver-shopping/SKILL.md`

- `server.registerTool("prepare_offer", ...)` 를 `readOnlyHint: true` 와 zod 입력으로 등록한다.
- `assistant.json` 의 `tools.prepare_offer` 는 `READ`, `attended_only: true`, 설명과 요약을 쓴다. `execution_guard.offer_tool: "prepare_offer"` 를 더한다. 설명과 `description` 의 연결 기본 문구에 "상품 고르기 카드" 를 넣는다.
- 스킬의 "사기" 절을 카드로 바꾼다. 사겠다고 하면 비교한 바로 사는 판매처(하나여도) 주소로 `prepare_offer` 를 한 번 부르고, 카드에서 옵션, 수량, 판매처를 고르게 한다. 판매처 단추는 지금 승인 카드를 띄운다. 카드를 만들지 못했다는 답이면 서버 답(`ProductOfferIntakeService` 의 실패 문구)대로 까닭과 비교 결과를 글로 알리고, 사용자가 다시 요청하면 다시 부른다. 주문서 준비(`prepare_checkout`)는 판매처 단추 뒤 Control Plane 이 부르므로 스킬이 부르게 하지 않는다. 지난 구매에서 찾은 상품이면 `last_purchase` 에 그 주문의 `{amount_krw, paid_at}` 을, 가격비교 상품이면 `compare_url` 을, 상품명과 지난 수량으로 짐작한 옵션과 수량을 `defaults` 에 넣게 한다. "지킬 것" 과 "전에 산 상품" 의 옵션을 묻는 문장, `find_shopping_purchases` 설명의 `prepare_checkout` 안내도 카드로 바꾼다.
- `.claude-plugin/plugin.json` 버전을 올리고 `CHANGELOG.md` 에 사람이 읽는 줄을 더한다.

### 3. 이 phase 를 검증하는 `connectors/naver-shopping/tests/offer.test.ts`

가짜 탭(`tests/fake-browser.ts`, `tests/fake-shop.ts` 의 패턴)으로:
- 테스트 도우미 `tests/offer-shape.ts` 에 카드 원문 모양 검사를 두고, 그 검사가 `test/resources/offer-snapshot-v1.json` 의 모든 사례와 같은 판정을 내는지 먼저 본다. 그 검사로 플러그인 결과를 본다.
- 판매처 둘(옵션 있음, 바로 살 수 없음)과 가격비교 주소: `sellers` 하나, `others` 에 바로 살 수 없는 판매처와 가격비교의 나머지 판매처가 든다.
- 한 곳도 읽지 못하면 오류 코드로 거절한다. 입력 거절(판매처 0곳, 가격비교 주소가 아님).
- 시간 예산을 넘기면 남은 판매처를 읽지 않는다(예산을 주입할 수 있게 `deps.budgetMs` 를 둔다).
- `tests/tools.test.ts` 나 `naver-shopping.test.ts` 의 도구 목록 검사가 새 도구를 기대하면 함께 고친다. `tests/skill.test.ts` 에 스킬이 카드로 사기를 안내하는지 더한다.

## 검증

```bash
cd connectors/naver-shopping && bun test tests/offer.test.ts tests/skill.test.ts tests/naver-shopping.test.ts
cd connectors/naver-shopping && bun test
cd connectors/naver-shopping && bunx tsc --noEmit
node scripts/checks/check-connectors.ts
python3 -m unittest discover -s hermes/tests -p test_connectors_contract.py
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/src/offer.ts` | 신규 |
| `connectors/naver-shopping/src/server.ts` | 수정 (도구 등록) |
| `connectors/naver-shopping/assistant.json` | 수정 (도구와 `offer_tool`) |
| `connectors/naver-shopping/skills/naver-shopping/SKILL.md` | 수정 (카드로 사기) |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/tests/offer.test.ts` | 신규 |
| `connectors/naver-shopping/tests/skill.test.ts` | 수정 |
| `connectors/naver-shopping/tests/offer-shape.ts` | 신규 (모양 검사 도우미) |
| `connectors/naver-shopping/tests/naver-shopping.test.ts` | 수정 (`execution_guard` 비교) |
| `connectors/naver-shopping/README.md` | 수정 (도구 목록 줄) |
