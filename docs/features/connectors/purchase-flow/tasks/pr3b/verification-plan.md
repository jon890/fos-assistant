# 구매 흐름 PR3b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 가짜 탭의 판매처 상품 화면 둘(하나는 바로 살 수 없음)과 가격비교 화면 | `cd connectors/naver-shopping && bun test tests/offer.test.ts` | 카드 원문이 PR3a 의 모양 검사를 통과하고, 바로 살 수 없는 판매처와 가격비교의 나머지 판매처는 `others` 에만 있다. 금액은 화면에서 읽은 값이다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ3 | 실제 `assistant.json` 과 플러그인 README | `node scripts/checks/check-connectors.ts` 로 묶음을 만든 뒤 `python3 -m unittest discover -s hermes/tests -p test_connectors_contract.py` | 선언과 도구 설명, README 도구 목록이 대시보드의 플러그인 계약을 통과하고 `offer_tool` 이 READ, `attended_only` 도구로 받아들여진다 | 로컬 검사 | worker | 없음 | PR 전 |
| REQ3 | 답 하나와 그 답을 루트로 한 카드 목록(route 대역) | `cd web && pnpm test:browser product-offer-card.spec.ts` | 넓은 화면과 360px 에서 답 아래에 사진, 이름, 지난 구매, 판매처 단추와 예상 합계, 비교 링크가 보인다. 옵션과 수량을 바꾸면 합계가 바뀌고 없는 값이면 단추가 꺼진다. 사진을 못 읽으면 자리가 없다. 수명이 지나면 단추가 꺼진다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ3 | `test/resources/offer-total-v1.json` | `cd web && node --test test/unit/product-offer.test.ts` | 모든 사례에서 화면 합계가 서버 사례 값과 같다 | 로컬 node 테스트 | worker | 없음 | PR 전 |
| REQ3 | 새 웹 파일 전부 | 아래 "서비스 이름 검사" 명령 | 종료 코드가 1(맞는 줄 없음)이다. 브라우저 테스트의 카드 원문도 서비스 이름이 없는 합성 값이다 | 로컬 셸 | worker | 없음 | PR 전 |
| REQ6 | 열린 카드(route 대역) | 브라우저 테스트에서 "취소" 를 누르고 요청을 본다. turn 을 열지 않는 서버 동작은 PR3a 의 `ProductOffersTest` 가 갖는다 | 취소 요청 한 번, 단추가 꺼지고 고르기 요청이 없다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ3, REQ6 | 배포된 서비스, 네이버 쇼핑을 연결한 사람 계정 | 네이버 쇼핑 기능 파일 "실제 계정으로 확인하기" 의 상품 고르기 카드 절차 | 카드가 답 아래에 뜨고, 판매처 단추가 지금 주문서 승인 카드를 열고, 취소는 turn 을 열지 않는다 | 운영 서비스와 사람의 내 브라우저 | 코디네이터 | 배포: 이 PR 과 PR3a | PR 뒤 |

### 서비스 이름 검사

```bash
rg -n -i -e naver -e 네이버 web/src/lib/product-offer.ts web/src/lib/product-offer-route.ts web/src/components/chat/product-offer-card.tsx web/src/components/chat/use-product-offers.tsx web/src/app/api/product-offers web/src/app/api/chat/conversations/\[conversationId\]/product-offers
```
