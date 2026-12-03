# Phase 01. 대시보드 준비 경로와 fos-ctx 의 카드 도구 갈래

**Execution profile**: standard

## 목표

대시보드 plugin 이 준비 경로에서 선언의 카드 도구를 부르고 원문(`{v: 1}`)의 모양을 검사하며, fos-ctx 가 그 판정만 25초까지 기다린다. 플러그인의 `prepare_offer` 는 PR3b 다.

**범위 외**: Control Plane 의 저장과 API(phase 2), 플러그인의 카드 도구와 웹 카드(PR3b), 모델의 `prepare_checkout` 막기(PR4).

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

### 3. `hermes/plugins/dashboard-profile-api/connector_guard.py`, `connector_prepare.py`, `connector_run.py`, `connector_guard_validation.py`

- `_guard_manifest` 가 `offer_tool` 키를 받는다(READ/none, 주문서 준비 선언에만, `prepare_tool` 과 다른 이름).
- `_guard_operation` 은 offer 도구면 operations 검사 없이 지원 확인까지 하고 도구 이름을 돌려준다. `_run_connector_prepare` 와 `_prepare_answer` 는 offer 도구면 그 도구를 받은 인자로 부르고 `_offer_result` 로 모양을 검사한다.

### 4. 테스트

- `hermes/tests/test_connector_offer_validation.py` 신규: 사례 표의 통과와 거절 사례, `offer_tool` 선언 검사.
- `test/resources/offer-snapshot-v1.json` 신규.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_connector_offer_validation.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_guard_*.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_checkout_validation.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_guard.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_prepare.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_run.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_guard_validation.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_state.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_offer_validation.py` | 신규 |
| `hermes/plugins/fos-ctx/connector_policy.py` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `hermes/tests/test_connector_offer_validation.py` | 신규 |
| `test/resources/offer-snapshot-v1.json` | 신규 |
