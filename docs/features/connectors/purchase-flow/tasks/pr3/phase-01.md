# Phase 01. 플러그인 prepare_offer 와 대시보드 준비 경로의 offer 갈래

**Execution profile**: standard

## 목표

네이버 쇼핑 플러그인이 판매처마다 상품 화면을 다시 읽어 상품 고르기 카드의 원문(`{v: 1}`)을 내고, 대시보드 plugin 이 준비 경로에서 그 도구를 부르고 모양을 검사한다.

**범위 외**: Control Plane 의 저장과 API(phase 2), 웹 카드(phase 3), 모델의 `prepare_checkout` 막기(PR4).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "PR3 상품 고르기 카드"

- 선언 `execution_guard.offer_tool` 은 READ/none 이고 `attended_only` 인 도구 이름이다. 주문서 준비(`kinds` 에 `CHECKOUT`) 선언에만 둔다.
- 대시보드 준비 경로 `POST /api/connectors/<id>/prepare` 는 `hermes_tool` 이 offer 도구면 그 도구를 받은 인자 그대로 한 번 부르고 `{ok: true, result: <offer 원문>}` 을 낸다. 지금 금융 준비 갈래(`_guard_operation`, `_run_connector_prepare`, `_prepare_answer`)와 같은 profile, 지원 확인 검사를 쓴다.
- 시간 제한: 판매처 여러 곳을 차례로 읽으므로 offer 는 `CONNECTOR_EXECUTE_TIMEOUT_SECONDS` 를 쓴다. 지금 준비의 2초는 그대로다.
- 배포 순서(rule-66): 대시보드 plugin, Control Plane, 네이버 쇼핑 묶음 차례. 옛 대시보드와 옛 Control Plane 은 `offer_tool` 키를 모르는 선언으로 거절하므로 묶음이 마지막이다.

offer 원문의 모양(Java 와 Python 이 같은 사례 표 `test/resources/offer-snapshot-v1.json` 으로 검사한다):

```text
{v: 1, title, image_url|null, last_purchase: {amount_krw, paid_at}|null, compare_url|null,
 sellers: [{store, url, price_krw, options: [{name, values: [{label, extra_krw|null, sold_out|null}]}],
            options_unknown, shipping: {fee_krw|null, free_over_krw|null}, regional_extra}] (1~8),
 others: [{store, price_krw, url}] (0~40),
 defaults: {options: [글], quantity}|null}
```

## 의도 메모

- 별도 경로(`/offer`) 대신 준비 경로를 쓴다. 설계가 그 경로로 정했고 profile, 값, 지원 확인을 다시 쓰지 않는다.
- 판매처의 `naver_pay_buy` 가 거짓인 store 주소는 `sellers` 가 아니라 `others` 로 보낸다. 바로 살 수 없는 판매처는 단추가 없다.
- 옵션 묶음은 3개, 값은 묶음마다 50개까지 넣는다. 넘으면 그 판매처는 `options_unknown` 이다(결과 크기를 묶는다).

## 작업 항목

### 1. `connectors/naver-shopping/src/offer.ts` 신규

- `prepareOffer(env, input, deps)`. 입력 `{v: 1, title, sellers: [url](1~8), compare_url?, last_purchase?, defaults?}` 을 검사하고 판매처 주소마다 `productDetail` 로 읽어 위 모양으로 바꾼다. 가격비교 주소는 한 번 읽어 `others` 를 채운다.
- 사람이 해야 하는 화면은 `prepareCheckout` 처럼 넘기기 칸 없는 오류로 끝낸다. 진단 줄은 `prepare_offer` 이름으로 남긴다.

### 2. `connectors/naver-shopping/src/server.ts`, `assistant.json`

- `prepare_offer` 도구를 등록하고(`readOnlyHint: true`) 선언에 `tools.prepare_offer`(READ, attended_only)와 `execution_guard.offer_tool` 을 더한다. 설명은 판매처를 비교한 뒤 카드를 띄울 때 부른다는 것과 입력 칸을 적는다.
- 스킬(`connectors/naver-shopping/skills/**/SKILL.md`)에 비교 뒤 상품 고르기 카드를 띄운다는 줄을 더한다.

### 3. `hermes/plugins/dashboard-profile-api/connector_guard.py`, `connector_prepare.py`, `connector_run.py`, `connector_guard_validation.py`

- `_guard_manifest` 가 `offer_tool` 키를 받는다(READ/none, 주문서 준비 선언에만, `prepare_tool` 과 다른 이름).
- `_guard_operation` 은 offer 도구면 operations 검사 없이 지원 확인까지 하고 도구 이름을 돌려준다. `_run_connector_prepare` 와 `_prepare_answer` 는 offer 도구면 그 도구를 받은 인자로 부르고 `_offer_result` 로 모양을 검사한다.

### 4. 테스트

- `connectors/naver-shopping/tests/offer.test.ts` 신규: 가짜 탭으로 두 판매처와 가격비교 주소를 읽어 모양이 맞음, 바로 살 수 없는 판매처는 `others`, 잘못된 입력은 `NAVER_SHOPPING_INVALID_INPUT`.
- `hermes/tests/test_connector_offer_validation.py` 신규: 사례 표의 통과와 거절 사례, `offer_tool` 선언 검사.
- `test/resources/offer-snapshot-v1.json` 신규.

## 검증

```bash
cd connectors/naver-shopping && bun run typecheck && bun run build && bun --no-env-file test tests/offer.test.ts tests/naver-shopping.test.ts
python3 -m unittest discover -s hermes/tests -p 'test_connector_offer_validation.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_guard_*.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_checkout_validation.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/src/offer.ts` | 신규 |
| `connectors/naver-shopping/src/server.ts` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/skills/**` | 수정 |
| `connectors/naver-shopping/tests/offer.test.ts` | 신규 |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_guard.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_prepare.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_run.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_guard_validation.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/tests/test_connector_offer_validation.py` | 신규 |
| `test/resources/offer-snapshot-v1.json` | 신규 |
