# 앱 승인 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ18 | 합성 승인 화면(안내 문장, `4:59`, 패널 안 단추 둘, 머리말 링크, 다른 호스트 링크) | `web/test/browser/login-screen-script.spec.ts` 를 실행한다 | 안내 문장과 남은 299초, 패널 안 같은 호스트 단추만 오른다. 칸 값과 화면 전체 글은 답에 없다 | 실제 Chromium, 서버 없음 | worker | 없음 | PR 전 |
| REQ18 | 로그인 뒤 같은 주소에 머무는 합성 화면(글쓰기 칸, 단추 41개, "앱" 낱말) | 같은 spec 과 `ApprovalScreenTest`, `BrowserLoginsTest` 를 실행한다 | 승인 화면이 아니라 `approval` 이 없고 카드는 지금 카드다. 그 화면의 단추가 카드에 오르지 않는다(스펙 DECISION62) | 실제 Chromium, JUnit | worker | 없음 | PR 전 |
| REQ18 | 승인 카드에 오른 단추, 바뀐 문서, 바뀐 글, 덮인 단추, 지키지 않는 탭, 모르는 번호, 남의 넘기기 | `BrowserLoginScreenTest`, `LoginApprovalsTest`, `HandoffLoginsTest` 를 실행한다 | 사람이 카드에서 고른 같은 문서의 같은 패널 단추일 때만 마우스 사건이 나가고, 그 밖에는 누르지 않고 새 상태를 돌려준다 | JUnit, 가짜 CDP | worker | 없음 | PR 전 |
| REQ18 | 누른 뒤 인증번호 칸이 생기는 화면 | `LoginApprovalsTest` 와 `web/test/browser/login-card.spec.ts` 의 단추 사례 | 카드가 `CODE` 로 인증번호 칸을 보인다 | JUnit, 실제 Chromium 과 라우트 대역 | worker | 없음 | PR 전 |
| REQ18 | 합성 안내 글이 든 승인 화면 읽기 | `BrowserLoginsTest` 의 로그 잡기 사례 | 안내 글이 로그, 예외 메시지, 진행 기록의 글 칸에 없다 | JUnit | worker | 없음 | PR 전 |
| REQ18 | `SETTLED` 카드를 5분 넘게 둔다 | `login-card.spec.ts` 의 `page.clock` 사례 | 원격 화면이 저절로 열리지 않고 남은 시간이 1초마다 줄어든다 | 실제 Chromium, 라우트 대역 | worker | 없음 | PR 전 |
| REQ19 | 남은 시간 2초의 승인 카드, 시간 지남 문장, 시간이 지나 로그인 화면으로 돌아온 로그인 탭 | `login-card.spec.ts`, `BrowserLoginsTest` | "시간이 지났어요" 와 "다시 요청" 이 보이고 "아이디나 비밀번호가 맞지 않아요" 는 없으며 저장한 줄을 바꾸는 기록이 없다 | 실제 Chromium, JUnit | worker | 없음 | PR 전 |
| REQ19 | 다시 보내는 단추가 있는 승인 화면, 없는 화면(저장값 있음, 없음), 10초 안 두 번째 요청 | `LoginApprovalsTest`, `SavedLoginFillTest`, `login-card.spec.ts` | 단추가 있으면 그것만 누른다. 없으면 처음 주소로 다시 열어 저장값을 넣되 시도 상한을 늘리지 않고 기록은 남긴다. 저장값이 없으면 칸이 보인다. 10초 안의 두 번째 요청은 아무것도 하지 않는다 | JUnit, 실제 Chromium 과 라우트 대역 | worker | 없음 | PR 전 |
| REQ19 | 다시 요청을 5분쯤 한 진행 기록 | `LoginApprovalsTest`, `BrowserLoginsTest` 의 시계 대역 사례 | 처음부터 10분이 지나도 마지막 요청부터 10분 전에는 로그인 탭을 닫지 않고, 카드로 받은 값은 받은 지 10분에 지워진다 | JUnit | worker | 없음 | PR 전 |
| REQ18 | 새 Control Plane 과 옛 웹, `approval` 칸이 없는 응답 | `web/test/unit/handoff-login.test.ts` 의 `approval` 없는 상태 사례, `LoginCardState` 의 6인자 생성자를 쓰는 기존 Java 테스트 | 옛 응답은 `approval: null` 로 읽혀 지금 카드다. 옛 웹은 모르는 칸을 버린다(설계 "실패와 일관성" 의 배포 순서) | Node, JUnit | worker | 없음 | PR 전 |
| REQ18 | 단추를 누르는 동안 2초 다시 읽기가 겹침 | `LoginApprovalsTest` 의 잠금 사례와 `BrowserLoginsTest` 의 겹친 요청 사례 | 누르는 동안의 다시 읽기는 `BROWSER_LOGIN_BUSY` 로 무시되고, 누르기 요청은 잠금을 3초까지 기다린 뒤에도 못 잡으면 `BROWSER_LOGIN_BUSY` 다 | JUnit | worker | 없음 | PR 전 |
| REQ18, REQ19 | 카카오 계정 추가 인증 화면, 네이버 앱 승인 화면, LinkedIn 로그인 뒤 첫 화면 | 사람 계정으로 카드 로그인을 한 번 왕복시키고 두 승인 화면의 보이는 누를 수 있는 요소 수를 센다 | 승인 카드에 안내, 남은 시간, 단추가 보이고 LinkedIn 에는 승인 카드가 없다. 센 값으로 화면 조건의 첫 값 40 을 고친다 | 운영 배포 뒤 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
