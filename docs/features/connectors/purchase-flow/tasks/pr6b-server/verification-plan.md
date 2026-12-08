# 구매 흐름 PR6b 서버 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ15 | 멈춘(`PAUSED`) 하위 작업이 띄운 상품 카드의 수명이 지남 | `SubtaskProductOffersTest` 의 다시 찾기 사례. 다시 찾기 API 를 두 번 부르고 기다림 port 를 읽는다 | 카드가 한 번만 `RETRIED` 로 바뀌고 `choice.retried_at` 이 있다. 두 번째 요청은 바뀐 카드를 받는다. 다시 실행 입력에 다시 찾기 글과 카드 번호가 있고 기준 실행 앞에 누른 것은 다시 넣지 않는다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ15 | 수명 안의 카드, 하위 작업이 아닌 카드, 멈추지 않은 하위 작업의 카드 | 같은 테스트에서 다시 찾기 API 를 부른다 | 카드 상태가 바뀌지 않고 그대로 돌려준다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ15 | 수명이 지난 구매 승인 카드 | 같은 테스트에서 다시 찾기 API 를 부른다 | `CHOSEN` 에서 `RETRIED` 로 바뀌고 준비 권한이 끝난다. 기다림은 끝난 기다림이 된다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ15 | 하위 작업의 주문서 준비가 막혀 생긴 넘기기 | `SubtaskProductOffersTest` 의 다시 하기 사례. 넘기기 닫기에 `RETRY` 를 보내고 기다림 port 와 `approval_resume` 을 부른다 | 넘기기가 `RETRY` 로 닫히고 다시 실행 입력에 처음부터 다시 하라는 글과 카드 번호가 있다. 같은 카드 번호의 `approval_resume` 이 같은 준비 권한으로 `START` 부터 다시 한다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ15 | 하위 작업이 아닌 넘기기 | 넘기기 닫기에 `RETRY` 를 보낸다 | `VALIDATION_FAILED` 로 거절하고 넘기기는 열린 채다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ11 | 플러그인이 주문서에서 배송지 한 줄을 읽음 | `SubtaskProductOffersTest` 의 승인 카드 사례. 준비 대역이 `shipping` 을 주고 카드 응답을 읽는다 | `purchaseApproval.facts` 에 `shipping` 줄이 있고 `choices` 에 `points`(ALL, NONE)와 `payment_method`(등록 카드) 묶음이 있다. 옛 칸 `pointChoices`, `cards` 도 그대로다. 숫자가 많은 배송지 글은 빠진다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ11 | 숫자가 많은 배송지 글 | `CheckoutDraftShippingTest` | 별칭 한 줄은 남고 주소 본문, 연락처, 긴 글은 버린다. 배송지가 없어도 승인 카드가 뜬다 | Gradle 단위 테스트 | worker | 없음 | PR 전 |
