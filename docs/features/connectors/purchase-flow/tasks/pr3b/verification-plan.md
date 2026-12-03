# 상품 고르기 카드(PR3b) 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 가짜 탭의 판매처 두 곳과 가격비교 화면 | `connectors/naver-shopping/tests/offer.test.ts` 를 돌린다 | 판매처마다 다시 읽은 가격, 옵션, 배송비가 원문에 있고 바로 살 수 없는 판매처는 `others` 에만 있다. 원문이 사례 표의 모양이다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ3 | 사람이 없는 실행 | `ProductOffersTest` 의 사람 없는 실행 사례 | `ATTENDED_ONLY` 로 거절되고 카드 도구 호출과 카드 줄이 없다 | 로컬 H2 | worker | 없음 | PR 전 |
| REQ3 | 옵션이 판매처마다 다른 카드 | `web/test/browser/product-offer-card.spec.ts` 를 넓은 화면과 360px 로 돌린다 | 옵션을 바꾸면 단추 금액이 바뀌고, 그 판매처에 없는 옵션이면 단추가 꺼진다. 사진 없는 카드도 그려진다. 화면 코드에 서비스 이름이 없다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ3 | 사례 표 `test/resources/offer-total-v1.json` | `web/test/node/product-offer.test.ts` | 웹 합계가 서버와 같은 값을 낸다 | 로컬 node 테스트 | worker | 없음 | PR 전 |
| REQ6 | 열린 카드 | 브라우저 테스트의 취소 사례 | 취소 요청이 가고 단추가 꺼진다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ3 | 실제 네이버 계정과 내 브라우저 | 네이버 쇼핑 기능 README "실제 계정으로 확인하기" 의 카드 절차를 사용자가 돈다. 승인하지 않는다 | 카드와 승인 카드가 보인다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
