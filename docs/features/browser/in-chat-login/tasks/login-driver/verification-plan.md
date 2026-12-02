# 카드로 넣는 로그인 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 합성 로그인 화면(아이디·비밀번호, 아이디만, 인증번호, 같은 호스트로 돌아옴, 보안문자, 카드 번호 칸) | `web/test/browser/login-form-script.spec.ts` 와 `LoginFormTest` 를 돌린다 | 화면마다 설계 단계 표의 단계가 나오고 카드 번호 칸은 `CODE` 가 아니다 | 로컬 Chromium, JUnit | worker | 없음 | PR 전 |
| REQ2 | 가짜 CDP 위의 로그인 화면과 열린 `LOGIN` 넘기기 | `BrowserLoginsTest`, `ConnectorHandoffLoginControllerTest` 로 `GET`, 아이디·비밀번호 `POST`, 인증번호 `POST` 를 차례로 부른다 | 단계가 `CREDENTIALS`, `CODE`, `DONE` 으로 바뀌고 응답에 값과 화면 글이 없다 | JUnit, H2 | worker | 없음 | PR 전 |
| REQ2 | 가로채는 카드 API 응답 | `web/test/browser/login-card.spec.ts` | 단계마다 칸과 문구가 맞고 `UNKNOWN` 이면 그 자리에 화면이 열리며 `DONE` 이면 닫기 API 가 한 번 불린다 | Playwright | worker | 없음 | PR 뒤 |
| REQ3 | 저장 기능 켜짐, 합성 사용자 | `BrowserLoginsTest` 의 끝 단계 저장 사례 | 묻지 않고 한 줄이 저장되고 `notice` 가 `saved` 다. 스위치 꺼짐, 새 비밀번호 흐름, 아이디 모름은 저장하지 않는다 | JUnit, H2 | worker | 없음 | PR 전 |
| REQ7 | 합성 비밀번호 `fos-test-secret-…` | 카드 요청을 돈 뒤 응답, 예외, DEBUG 로그, 진행 기록의 `toString` 을 훑는다. 멈춘 탭에 붙은 연결로 `Input.insertText` 가 가지 않는지 본다. 잠금 동안 중계 연결이 닫히고 새 연결이 `BROWSER_LOGIN_BUSY` 다 | 합성 값이 어디에도 없고, 값은 새 로그인 탭에만 들어가며, 실패 끝에서 칸이 비워진다 | JUnit | worker | 없음 | PR 전 |
| REQ7 | 4KB 넘는 본문, 다른 출처 | `web/test/node/handoff-login-route.test.ts` | 400 과 403 이고 Control Plane 을 부르지 않는다 | node test | worker | 없음 | PR 전 |
| REQ8 | 다른 사이트, `http`, 넣기 직전 주소 바뀜, 비밀번호 칸 둘, 같은 등록 도메인의 다른 호스트, 막는 호스트 | `BrowserLoginDriverTest` | 어느 경우에도 `Input.insertText` 가 가지 않는다 | JUnit | worker | 없음 | PR 전 |
| REQ2, REQ3 | 사람 계정과 실제 사이트 | 배포 뒤 대화에서 네이버 카드 로그인과 2단계 인증 칸, 같은 호스트로 돌아오는 사이트 하나를 카드로 마치고 「저장한 로그인」 목록을 본다 | 브라우저를 열지 않고 로그인이 끝나고 목록에 그 사이트가 보인다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
