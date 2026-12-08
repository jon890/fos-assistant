# 브라우저 잠금 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 아무도 쓰지 않는 브라우저(가짜 화면 사건 owner NONE) | `/browser` 화면을 누르고 글자를 치고 주소 칸에 주소를 넣는다 | 입력 요청이 가지 않고 "직접 하시겠어요?" 확인 띠가 뜬다. 주소 칸이 막혀 있다. "직접 할게요" 뒤에는 입력이 간다 | 로컬 브라우저 테스트(데스크톱, 모바일) `user-browser-screen.spec.ts` | worker | 없음 | PR 전 |
| REQ1 | 주인이 NONE 인 화면 세션 | `BrowserScreenSession` 단위 테스트로 누르기, 글자, 주소, 시작 주소를 보낸다 | CDP 로 가지 않는다. 탭 고르기와 크기는 간다 | Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 다섯 주인(AGENT, APPROVED, HUMAN TAKEN, HUMAN HANDED, NONE)의 가짜 owner 사건 | 화면을 열고 사건을 차례로 보낸다 | 띠 글과 단추가 스펙 REQ2 대로 바뀐다. 일 이름을 누르면 그 대화로 간다. HANDED 의 "다 했어요" 는 finish API 를 부른다 | 로컬 브라우저 테스트(데스크톱, 모바일) | worker | 없음 | PR 전 |
| REQ2 | 다른 사용자의 대화와 하위 작업이 있는 DB | `ConnectorBrowserOwnerLabels` 통합 테스트로 이름을 고른다 | 그 사용자 자신의 이름만 나온다. 열 수 없는 대화는 conversationId 가 없다 | Gradle 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 다른 대화의 결제 카드와 이 대화의 로그인 카드가 함께 열린 사용자 | finish API 로 로그인 카드 하나를 마친다 | 그 카드만 닫히고 결제 카드는 남는다. CONTINUE 카드면 서버가 글을 넣는다. 열 수 없는 대화의 카드도 마친다. 남의 카드는 없는 카드와 같은 응답이다 | Gradle 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ4 | 답의 작업 과정에 browser_tab_keep 줄이 있는 대화 | 답을 연다 | "열어 둔 탭" 카드가 보이고 누르면 옆 패널 화면이 그 탭으로 열린다. 탭이 없으면 "탭이 닫혔어요" | 로컬 브라우저 테스트 `browser-card.spec.ts` | worker | 없음 | PR 전 |
| REQ7 | 열린 HUMAN_BROWSER 카드 | 카드의 단추를 누른다 | 단추 글이 "돌려주기" 이고 `POST /give-back` 에 그 카드 번호가 간다 | 로컬 브라우저 테스트 `handoff-card.spec.ts` | worker | 없음 | PR 전 |
| REQ8 | 사람이 쥔 동안 기다리는 답(browser_turn_wait 줄 detailKind browser_human)과 하위 작업 줄(browserWait reason HUMAN) | 대화를 연다 | 두 곳에 "브라우저를 돌려주시면 이어 할게요" 와 "돌려주기" 가 보이고 누르면 give-back 이 간다 | 로컬 브라우저 테스트와 web 단위 테스트 | worker | 없음 | PR 전 |
| REQ9 | 다른 일이 쥔 동안 기다리는 답과 하위 작업 줄 | 대화를 연다 | "다른 작업이 브라우저를 쓰는 중이에요(앞에 N건)" 이 보이고 돌려주기 단추는 없다 | web 단위 테스트 | worker | 없음 | PR 전 |
| REQ11 | 승인 줄 목록 응답에 browserQueue QUEUED, GAVE_UP | 승인 카드를 그린다 | 스펙 REQ11 의 두 글이 보인다 | web 단위 테스트, Gradle 단위 테스트(목록 응답에 browserQueue) | worker | 없음 | PR 전 |
| REQ2, REQ7 | 배포한 서비스와 사람 계정 | 가져오기, 돌려주기, 띠 글과 일 이름, 부탁 카드의 다 했어요를 실제로 한 번 왕복한다 | 띠가 2초 안에 바뀌고 멈춘 일이 이어 간다 | 운영 배포 뒤 사람 계정 | 코디네이터 | 배포(이 PR 과 PR1 #1554) | PR 뒤 |
