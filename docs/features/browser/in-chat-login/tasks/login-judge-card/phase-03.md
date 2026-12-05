# Phase 03. 카드 조회와 넣기, 누르기에 판단 쓰기

**Execution profile**: standard

## 목표

로그인 카드의 상태를 판단 결과로 채우고, 값 넣기와 제출, 승인 단추와 간편 로그인 단추 누르기가 판단이 고른 요소를 쓰게 한다. 승인 낱말과 단추 글 모양 규칙(`approval`, `providers` 명령, `ApprovalScreen`, `ProviderButton`)을 지운다.

**범위 외**: 웹(phase 04). 2단계 인증 요청, 끝 확인, 다시 로그인의 판단(PR8b). 끝(`DONE`)은 지금처럼 판정 식이 호스트를 떠난 화면과 간편 로그인 끝 규칙으로 정하고 화면이 바뀌기를 기다리는 것도 판정 식이다.

## 컨텍스트

**요구사항**: REQ18, REQ20, REQ22, REQ23, REQ28

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 판단 호출" 의 판단을 부르는 때, "PR8 단계와 카드", "PR8 값 넣기와 제출의 경계"

- 카드 API 는 `HandoffLogins` 가 받아 `BrowserLogins`, `LoginApprovals`, `ProviderLogins` 를 부른다. 진행 기록은 `LoginEntry` 이고 잠금을 쥔 쪽만 바꾼다.
- 판단 실행은 넘기기의 origin 실행(`ConnectorAction.originExecutionId`)으로 돈다. `browser` 는 `connector` 를 쓰지 못하므로 `HandoffLogins` 가 그 번호를 진행 기록에 넘긴다.

## 의도 메모

- 카드 조회는 지금 화면의 지문에 판단이 없으면 뒤에서 판단을 시작하고 `JUDGING` 을 돌려준다. 같은 문서에서 칸을 보이던 카드는 새 판단이 끝날 때까지 앞 상태를 그대로 돌려 입력하던 칸이 사라지지 않게 한다(rule-69).
- 넣기는 카드가 보인 판단을 쓴다. 멈춘 탭에서 판단했으면 새로 연 로그인 탭에서 주소가 같고 고른 요소마다 서명이 하나만 맞을 때 옮기고, 아니면 로그인 탭을 동기로 판단한다(설계 DECISION37).
- 간편 로그인 고르기 본문은 지금 `{name, label}` 을 그대로 쓴다. 서버는 판단이 고른 제공자 단추 가운데 같은 글의 단추만 누른다. `name` 은 제공자 사이트의 이름표다.
- 기억한 방식의 다시 로그인은 기억한 단추 글과 같은 단추 하나를 찾는다. 판단으로 바꾸는 것은 PR8b 다.
- 판정 식과 판단을 합치는 규칙: 카드의 단계는 판단이 정한다. 다만 `DONE` 은 판정 식도 끝이라고 할 때(제출 뒤 로그인 호스트를 떠남, 간편 로그인 끝 규칙)만이고, 판단만 `done` 이면 `SETTLED` 에 `approval` 없이 둔다. 승인 패널(`approval`)은 판단의 `approval` 단계일 때만 오른다.
- 저장값으로 넣는 길(`SavedLoginFill` 의 다시 요청, 간편 로그인, 다시 로그인)은 지금 판정 식 넣기(`driver.fill(LoginForm ...)`)를 그대로 쓴다. 판단으로 바꾸는 것은 PR8b 다.
- 제출 뒤 판단에는 진행 기록이 쥔 아이디와 비밀번호를 가리기 값으로 넘긴다. 화면에 그 글이 그대로 나와도 모델 입력에는 `[입력한 값]` 만 간다.
- 승인 남은 시간은 판단한 시각부터 지난 초를 빼서 보낸다. 같은 지문의 판단을 다시 쓰므로, 빼지 않으면 2초 읽기마다 같은 값이 와 웹의 시계가 멈춘다.
- 간편 로그인 단추를 서버가 누르는 조건: 단추 모양 요소(`button`, `[role=button]`, 링크)이고, 링크면 호스트가 로그인 호스트와 같은 등록 도메인이거나 판단이 그 제공자로 고른 요소이며, 맨 위 요소일 때다. 다시 로그인이 글로 찾을 때는 같은 글의 단추 모양 요소가 하나뿐일 때만 누른다.
- 다시 로그인 중 카드는 `screen: secondary` 다. `screen: primary` 는 `UNKNOWN`, `NOT_LOGIN`, 판단 실패, 호출 상한뿐이다.
- 파일 길이: `BrowserLogins`(499줄)와 `BrowserLoginDriver`(500줄)는 상한에 닿아 있다. 판단으로 카드를 만드는 일은 새 `LoginJudging`, 판단으로 넣는 일은 새 `LoginFill` 에 둔다.

## 작업 항목

### 1. 화면 다루기 서비스

`BrowserLoginScreen` 을 지우고 `LoginPage` 를 둔다. 요약 읽기, 판단이 고른 요소 누르기(로그인 잠금이 지키는 탭, 같은 문서, 같은 서명, 맨 위 요소일 때만), 글로 단추 하나 찾기.

### 2. 카드 상태

- `LoginStep` 에 `JUDGING`, `NOT_LOGIN` 을 더한다. `LoginCardState` 에 `screen`(`primary`, `secondary`)을 더한다.
- `LoginCards` 가 판단으로 상태를 만든다. 단계 대응은 설계 "PR8 판단 호출" 의 단계 표다. 승인 단추 글은 쓰임의 한국어 이름, 목록 밖이면 화면 글이다. 간편 로그인 선택지는 판단의 제공자다.
- `BrowserLogins.view` 는 진행 기록을 만들고 지금 화면의 판단으로 카드를 만든다. 호출 상한과 판단 실패는 `UNKNOWN` 과 `screen: primary` 다.

### 3. 넣기와 제출

`BrowserLoginDriver` 의 넣기가 판단이 고른 칸에 넣고, 판단의 제출 단추가 넣은 칸과 같은 양식의 단추 모양 요소이고 맨 위 요소면 누르고 아니면 Enter 를 보낸다. 넣기 전 경계는 설계 "PR8 값 넣기와 제출의 경계" 의 1 부터 3 이다.

### 4. 누르기

`LoginApprovals` 의 단추와 다시 요청, `ProviderSteps.press`, `ProviderLogins`, `ProviderRelogin` 이 판단이나 기억한 글로 고른 요소를 `LoginPage` 로 누른다. `approval`, `providers`, `press` 명령과 `ApprovalScreen`, `ProviderButton` 을 지운다. `LoginJudgeNoSiteRulesTest` 의 파일 목록에서 `ProviderButton.java` 를 빼고 새 화면 다루기 서비스를 더하며, `login-screen.js` 에 승인 낱말과 단추 글 모양 규칙(`APPROVE`, `SHAPES`, `GENERAL`)이 없는지 본다.

### 5. 테스트

`BrowserLoginsTest`, `LoginApprovalsTest`, `ProviderLoginsTest`, `BrowserReloginTest`, `BrowserLoginDriverTest`, `LoginPageTest`(옛 `BrowserLoginScreenTest`), `ConnectorHandoffLoginControllerTest` 를 판단 대역으로 고친다. 정상 하나와 실패 하나씩: 판단 전 `JUDGING`, 판단 실패의 `UNKNOWN`, 로그인 화면 아님의 `NOT_LOGIN`(꾸민 넣기 요청이 와도 넣지 않음), 판단이 고른 제출 단추와 Enter, 비밀번호 칸이 둘인 화면에 넣지 않음, 쓰임 값의 승인 단추, 제출 뒤 판단 대역이 받은 입력에 합성 아이디와 비밀번호가 없음, 같은 지문을 다시 읽으면 남은 시간이 준다, 판단만 `done` 이면 `SETTLED`. `login-screen-script.spec.ts` 에 실제 Chromium 에서 보기 단추가 앞에 있어도 고른 로그인 단추의 좌표만 돌려주는 사례를 더한다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.browser.login.*' --tests 'com.bifos.assistant.connector.handoff.*' --tests '*BrowserLoginRequesterTest' --tests '*LoginJudgeNoSiteRulesTest' --tests '*ArchitectureRules*'
cd web && pnpm test:browser login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginPage.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginScreen.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/ApprovalScreen.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/ProviderButton.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/*.java` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/*.java` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/LoginStep.java` | 수정 |
| `backend/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginScreenTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/browser/login/ApprovalScreenTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/browser/login/**/*.java` | 신규/수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/**/*.java` | 신규/수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
