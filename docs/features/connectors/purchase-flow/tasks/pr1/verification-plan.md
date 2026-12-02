# 구매 탭 허락 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 가짜 네이버 상품 화면과 가짜 주문서(`connectors/naver-shopping/tests/fake-shop.ts`) | `cd connectors/naver-shopping && bun run test` 의 `checkout.test.ts` 나눈 흐름 사례 | `start` 는 claim 뒤 `NAVIGATE` 와 탭을 내고 구매하기를 누르지 않는다. `sheet` 는 주문서면 `ORDER_SHEET_READY` 와 확인한 칸, 주문서가 아니면 `NOT_SHEET`, 상품이나 수량이 다르면 `SHEET_MISMATCH` 다. 단계 없는 옛 요청은 지금처럼 한 번에 채운다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ7 | `WAITING` 이고 단계가 `agent` 인 승인 줄과 그 탭 | `PurchaseTabGrantsTest`, `McpPurchaseGrantTest`, `McpBrowserTabToolsTest` 의 허락 사례 | 승인한 상품 주소의 조작은 카드 없이 돌고 결과에 `grant: purchase` 가 있다. 주문서 주소, 승인과 다른 고르기 칸 값, 다른 수량 글자, 피할 이름의 단추는 거절된다. 다른 탭과 끝난 줄은 지금처럼 카드를 띄운다 | 로컬 Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ7 | 사람 몫 결제 단추가 있는 화면 | `BrowserPageActsTest` 의 `allowHuman` 사례 | 허락이 받은 마지막 결제 단추만 누르고 비밀 칸에는 넣지 않는다. 실행 직전 주소가 바뀌면 하지 않는다 | 로컬 Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ7 | 단계 `agent` 로 기다리는 승인 줄 | `CheckoutApprovalTest` 의 나눈 흐름 사례 | 첫 실행이 `resume.step=start` 를 보내고 `NAVIGATE` 면 줄이 `WAITING`(agent)이며 넘기기 카드가 없다. `approval_resume` 은 새 카드 없이 `sheet` 로 같은 줄을 잇는다. `stuck` 은 `UNEXPECTED_PAGE` 넘기기와 비서의 설명을 남기고 탭을 둔다. `end` 는 승인을 끝낸다. 수명이 지나면 허락도 끝난다 | 로컬 Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ7 | 대시보드 plugin | `hermes` pytest 의 guard 검사 | 탭 없는 `resume: {step}` 과 `execution_guard.navigation` 을 받고, 모양이 틀리면 거절한다 | 로컬 pytest | worker | 없음 | PR 전 |
| REQ7 | 배포한 홈서버, 좁은 화면 상품 | 사용자가 [네이버 쇼핑 기능 파일](../../../naver-shopping/README.md) 의 "실제 계정으로 확인하기" PR1 절차를 돈다 | 승인 뒤 비서가 카드 없이 주문서까지 가고 결제 넘기기 카드가 뜬다. 실제 결제는 하지 않는다 | 운영 | 코디네이터 | 배포(대시보드 plugin 먼저) | PR 뒤 |
