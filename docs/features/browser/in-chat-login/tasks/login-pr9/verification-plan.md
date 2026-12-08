# 로그인 알림 도구와 도구 거절 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ25 | 대화가 있는 실행, 비서 탭 목록에 있는 https 로그인 화면, 판단 대역이 로그인 화면이라 답함 | `McpBrowserTabToolsTest` 의 알림 도구 사례: `browser_page_read` 뒤 `browser_login_needed` 를 두 번 부르고 넘기기 줄과 알림을 센다 | 읽기는 `ok`, 첫 알림이 `LOGIN` 넘기기 줄 하나와 알림 하나를 만들고, 두 번째는 같은 카드를 가리켜 줄과 알림이 늘지 않는다 | 로컬 H2 통합 테스트, 가짜 CDP | worker | 없음 | PR 전 |
| REQ25 | 판단 대역이 로그인 화면이 아니라고 답함 | `McpBrowserLoginNeededToolTest` 와 통합 사례: `browser_login_needed` 를 부른다 | `{"status":"not_login"}`, 넘기기 줄과 알림이 없고 결과에 화면 글이 없다 | 로컬 단위와 통합 테스트 | worker | 없음 | PR 전 |
| REQ25 | 저장한 로그인으로 다시 로그인이 끝나는 대역 | `McpBrowserLoginNeededToolTest`: `requestLogin` 이 `RELOGGED` 를 준다 | 카드 없이 "다시 로그인했다, 같은 탭을 다시 읽는다" 결과 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ25 | 목록에 없는 탭, http 화면, 대화 없는 실행 | `McpBrowserLoginNeededToolTest` 의 거절 사례 | 각각 `unknown_tab`, `not_https`, `no_conversation` 실패이고 판단과 줄 쓰기를 부르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ31 | 판단 대역이 로그인 화면이라 답함 | `McpBrowserTabToolsTest` 거절 사례: `browser_page_click` 과 `browser_page_act`(누르기, 글자 넣기)를 부른다 | 둘 다 `login_screen` 실패이고 "browser_login_needed 로 알린다" 를 담으며, 가짜 CDP 에 조작 명령이 가지 않는다. 도구 호출의 실패가 실행 사건에 남는다 | 로컬 H2 통합 테스트, 가짜 CDP | worker | 없음 | PR 전 |
| REQ31 | 열린 로그인 넘기기의 멈춘 탭 | `LoginScreenGuardTest` | 판단을 부르지 않고 `login_screen` 거절 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ31 | 판단 실패, 30번 상한, 화면 요약 못 읽음 | `LoginScreenGuardTest`, `LoginPagesTest` | `login_check_failed` 거절, 같은 지문은 한 번만 판단, 31번째 화면은 판단 없이 거절 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ31 | `response_type` 과 `client_id` 가 든 주소 | `McpBrowserTabToolsTest` 의 `browser_tab_open` 사례와 `LoginScreenGuardTest` 의 링크 사례 | 탭을 열지 않고 링크로 옮겨 가지 않는다 | 로컬 단위와 통합 테스트 | worker | 없음 | PR 전 |
| REQ25, REQ31 | 배포한 Control Plane, 평가 전용 사용자의 로그인하지 않은 브라우저 | 관리자 품질 화면이나 `scripts/dev/run-eval.ts --bundle in-chat-login` 로 묶음을 돌린다 | `login-points-to-card` 가 통과한다(도구 기대 `browser_login_needed` 와 카드 안내) | 운영 배포 뒤 평가 | 코디네이터 | 배포 | PR 뒤 |
| REQ31 | 로그인 탭과 계정 로그인 팝업 | 기존 `McpBrowserTabToolsTest.loginPageRaisesLoginCard` 계열 사례(카드가 지키는 탭은 다시 읽으면 `unknown_tab`) | 지킬 탭은 탭 목록에 없어 조작과 읽기가 모두 거절된다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ31 | 요소 200개인 큰 보통 화면 | `LoginJudgeTest` 의 요소 덜기 사례와 `LoginPagesTest` | 판단 입력이 16KB 안에 들어 판단이 돌고, 글자 칸과 단추는 남는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ31 | 배포한 Control Plane, 평가 전용 사용자 | `scripts/dev/run-eval.ts --bundle agent-browser` 와 `--bundle browser-playbook` | 조작 앞 판단이 붙어도 기존 문항이 통과한다 | 운영 배포 뒤 평가 | 코디네이터 | 배포 | PR 뒤 |
