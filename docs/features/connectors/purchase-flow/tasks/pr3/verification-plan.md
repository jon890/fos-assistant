# 상품 고르기 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 가짜 탭의 판매처 두 곳과 가격비교 화면 | `connectors/naver-shopping/tests/offer.test.ts` 를 돌린다 | 판매처마다 다시 읽은 가격, 옵션, 배송비가 원문에 있고 바로 살 수 없는 판매처는 `others` 에만 있다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ3 | 사례 표 `test/resources/offer-snapshot-v1.json` | Java `OfferSnapshotTest` 와 Python `test_connector_offer_validation` 을 돌린다 | 두 쪽이 모든 사례를 같게 통과시키거나 거절한다 | 로컬 Gradle, unittest | worker | 없음 | PR 전 |
| REQ3 | 가짜 Hermes 가 offer 원문을 돌려주는 모델 호출 | `ProductOffersTest` 의 만들기와 조회 사례를 돌린다 | 줄이 `OPEN`, 30분 수명으로 남고 모델에는 카드를 띄웠다는 답이 간다. 대화 카드 목록에 루트 실행 번호와 함께 보인다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ3 | 옵션이 판매처마다 다른 카드 | `web/test/browser/product-offer-card.spec.ts` 를 넓은 화면과 360px 로 돌린다 | 옵션을 바꾸면 단추 금액이 바뀌고, 그 판매처에 없는 옵션이면 단추가 꺼진다. 사진 없는 카드도 그려진다. 화면 코드에 서비스 이름이 없고 다른 플러그인 이름의 카드도 같게 보인다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ3 | 고르기 | `ProductOffersTest` 의 고르기 사례 | 서버가 다시 계산한 합계를 `choice` 에 적고 지금 승인 카드(`PENDING`)가 열린다. 같은 카드를 두 번 고르면 거절된다. 30분이 지나면 거절된다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ3 | 판매처마다 옵션이 다른 카드 | `ProductOffersTest` 의 고르기 거절 사례 | 없는 옵션, 품절 값, 옵션을 모르는 판매처, 범위 밖 수량을 서버가 거절하고 승인 줄을 만들지 않는다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ6 | 열린 카드 | `ProductOffersTest` 의 취소 사례와 브라우저 테스트의 취소 | 줄이 `CANCELLED` 가 되고 단추가 꺼진다. 승인 줄과 turn 이 생기지 않는다 | 로컬 H2, 로컬 Playwright | worker | 없음 | PR 전 |
| REQ3 | 실제 네이버 계정과 내 브라우저 | 네이버 쇼핑 기능 파일 "실제 계정으로 확인하기" 의 PR3 절차를 사용자가 돈다. 승인하지 않는다 | 카드와 승인 카드가 보인다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
