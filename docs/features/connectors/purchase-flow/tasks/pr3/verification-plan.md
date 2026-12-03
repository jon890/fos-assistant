# 상품 고르기 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | fos-ctx 이름 대응의 `offer_tools` | `hermes/tests/test_fos_ctx.py` 의 카드 도구 대기 사례 | 카드 도구 호출만 긴 판정 시간까지 기다리고 다른 호출은 3초에 막힌다 | 로컬 unittest | worker | 없음 | PR 전 |
| REQ3 | 사례 표 `test/resources/offer-snapshot-v1.json` | Java `OfferSnapshotTest` 와 Python `test_connector_offer_validation` 을 돌린다 | 두 쪽이 모든 사례를 같게 통과시키거나 거절한다 | 로컬 Gradle, unittest | worker | 없음 | PR 전 |
| REQ3 | 가짜 Hermes 가 offer 원문을 돌려주는 모델 호출 | `ProductOffersTest` 의 만들기와 조회 사례를 돌린다 | 줄이 `OPEN`, 30분 수명으로 남고 모델에는 카드를 띄웠다는 답이 간다. 대화 카드 목록에 루트 실행 번호와 함께 보인다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ3 | 고르기 | `ProductOffersTest` 의 고르기 사례 | 서버가 다시 계산한 합계를 `choice` 에 적고 지금 승인 카드(`PENDING`)가 열린다. 같은 카드를 두 번 고르면 거절된다. 30분이 지나면 거절된다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ3 | 판매처마다 옵션이 다른 카드 | `ProductOffersTest` 의 고르기 거절 사례 | 없는 옵션, 품절 값, 옵션을 모르는 판매처, 범위 밖 수량을 서버가 거절하고 승인 줄을 만들지 않는다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ6 | 열린 카드 | `ProductOffersTest` 의 취소 사례 | 줄이 `CANCELLED` 가 되고 단추가 꺼진다. 승인 줄과 turn 이 생기지 않는다 | 로컬 H2 | worker | 없음 | PR 전 |
