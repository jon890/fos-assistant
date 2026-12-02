# Phase 01. 플러그인이 주문서 채우기를 start 와 sheet 로 나눈다

**Execution profile**: standard

## 목표

네이버 쇼핑 `fill_checkout` 이 이어 가기 단계 `start` 와 `sheet` 를 받으면 나눈 흐름을 쓰고, 단계가 없으면 지금 한 번에 채우기를 그대로 돈다.

**범위 외**: Control Plane 의 판정(phase 3), 구매 탭 허락(phase 4), 옛 채우기 코드 지우기(다음 배포).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "PR1 주문서 채우기를 둘로 나눈다", "배포 순서와 호환"

- `connectors/naver-shopping/src/approval.ts` 의 `readResume` 은 지금 `{tab, step: "product"}` 만 받는다.
- `src/fill.ts` 의 `fillOnPage` 가 옛 한 번에 채우기다. 로그인 확인과 가격 재확인, claim 부분을 `start` 가 다시 쓴다.
- 주문서 칸 읽기는 `src/fill-sheet.ts` 의 `readSheet` 와 `src/fields.ts` 의 `ORDER_SHEET` 다.

## 의도 메모

- 나눈 흐름에서 claim 전 로그인 화면으로 멈추면 이어 갈 단계를 `start` 로 낸다. `product` 로 내면 이어 간 호출이 옛 흐름을 탄다.
- 주문서의 옵션 글과 수량 칸은 실제 주문서에서 재지 못했다(worker 는 실제 계정에 닿지 않는다). `fields.ts` 에 가설로 두고, 읽지 못한 칸은 `checked` 의 거짓으로 낸다. 읽은 값이 승인과 다를 때만 `SHEET_MISMATCH` 다.
- `sheet` 는 ticket 을 대조하지만 claim 을 보내지 않는다.

## 작업 항목

### 1. `src/approval.ts` 의 `readResume`

`{step: "start"}`, `{step: "start" | "product" | "sheet", tab}` 를 받는다. `sheet` 와 `product` 는 탭이 있어야 한다.

### 2. `src/fill-split.ts` 의 나눈 흐름

- `start`: 원문과 ticket 대조, 탭(이어 가면 그 탭), 로그인 쿠키, 가격 재확인(크면 `NAVER_SHOPPING_PRICE_CHANGED`), claim, 탭을 남기고 `{status: "NAVIGATE", tab}`.
- `sheet`: 원문과 ticket 대조(claim 없음), 그 탭이나 새 주문서 탭을 찾아 화면 분류, 최종 금액, 옵션 글, 수량을 읽는다. 결과는 `ORDER_SHEET_READY`(`finalAmountKrw`, `tab`, `checked`), `NOT_SHEET`, `SHEET_MISMATCH`. 금액을 읽지 못하면 `UNKNOWN`.

### 3. `assistant.json` 의 `execution_guard.navigation`

`checkout_pages` 와 `avoid_labels` 를 선언하고 `fill_checkout` 설명을 나눈 흐름에 맞춘다.

### 4. 테스트

`tests/checkout.test.ts` 와 `tests/approval.test.ts` 에 나눈 흐름 사례를 더한다.

## 검증

```bash
cd connectors/naver-shopping && bun run typecheck && bun run build && bun --no-env-file test tests/checkout.test.ts tests/approval.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/src/approval.ts` | 수정 |
| `connectors/naver-shopping/src/fill.ts` | 수정 |
| `connectors/naver-shopping/src/fill-split.ts` | 신규 |
| `connectors/naver-shopping/src/fields.ts` | 수정 |
| `connectors/naver-shopping/src/expressions.ts` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/tests/checkout.test.ts` | 수정 |
| `connectors/naver-shopping/tests/approval.test.ts` | 수정 |
