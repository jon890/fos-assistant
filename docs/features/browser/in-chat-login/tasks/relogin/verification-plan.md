# 다시 로그인 인수 검증 계획

REQ5 의 승인한 주문서 채우기는 이 PR 에서 빠졌다(index 의 deferred). 그 사례와 `ConnectorApprovalResumeTest` 는 그 PR 이 갖는다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 저장한 로그인과 로그인 넘기기 알림(`relogin: true`) | `HandoffReloginsTest` 와 `ConnectorHandoffEndpointTest` 를 돌린다 | 상한 안 `DONE` 이면 `{"relogged": true}`, 그동안 목록과 알림에 카드가 없고 닫은 까닭이 `RELOGGED` 다. 넘으면 대기 메시지로 이어 간다 | H2 와 가짜 운전기 | worker | 없음 | PR 전 |
| REQ4 | fos-ctx 의 로그인 넘기기 결과 | `hermes/tests/test_fos_ctx.py` 를 돌린다 | `relogged` 응답이면 결과가 `[다시 로그인]` 글이고, 아니면 결과가 그대로다. 로그인 밖 넘기기는 기다리지 않는다 | pytest | worker | 없음 | PR 전 |
| REQ5 | 운전기 결과마다의 가짜 운전기 | `BrowserReloginTest` 를 돌린다 | 확실한 틀림만 `RECHECK`, `SETTLED` 는 탭이 남아 카드가 이어받고, 시도는 실제 시도만 센다 | H2 와 가짜 운전기 | worker | 없음 | PR 전 |
| REQ12 | 사람 잠금, 진행 중 카드, 동시 두 요청 | `BrowserReloginTest` 를 돌린다 | 시도하지 않거나 운전기가 한 번 돈다. 다시 로그인 중 카드 `POST` 는 `BROWSER_LOGIN_BUSY` 다 | H2 와 가짜 운전기 | worker | 없음 | PR 전 |
| REQ14 | 설정 값을 끈 상태 | `BrowserReloginTest` 를 돌린다 | 다시 로그인을 하지 않고 기록도 없다 | H2 | worker | 없음 | PR 전 |
| REQ15 | 상관없는 실행과 로그인 화면이 아닌 탭 | `BrowserReloginTest`, `HandoffReloginsTest` 를 돌린다 | `BLOCKED` 기록과 `SAVED_LOGIN_BLOCKED` 알림 한 건, 읽지 않은 알림이 있으면 더하지 않는다 | H2 | worker | 없음 | PR 전 |
| REQ4 | 상한을 넘겨 도는 다시 로그인 | `HandoffReloginsTest` 를 돌린다 | 상한 뒤 카드가 목록에 보이고 카드 상태가 `relogging` 이다. 끝나 `DONE` 이면 넘기기를 `DONE` 으로 닫고 대기 메시지를 넣으며, 아니면 미룬 알림을 낸다 | H2 와 가짜 운전기 | worker | 없음 | PR 전 |
| REQ4 | `SETTLED` 로 끝난 다시 로그인 | `HandoffReloginsTest` 를 돌린다 | 응답이 `relogged` 가 아니고 카드가 로그인 탭을 이어받으며 성공 알림 줄이 없다 | H2 와 가짜 운전기 | worker | 없음 | PR 전 |
| REQ4 | 옛 fos-ctx 의 알림(`relogin` 없음) | `ConnectorHandoffEndpointTest` 를 돌린다 | 기다리지 않고 바로 `{}` 로 답하고 뒤에서 다시 로그인한다 | H2 | worker | 없음 | PR 전 |
| REQ4 | 에이전트 도구가 로그인 화면을 만남 | `McpBrowserTabToolsTest` 를 돌린다 | 다시 로그인이 `DONE` 이면 넘기기 줄을 적지 않고 탭을 새로 고쳐 다시 읽은 화면 글을 돌려준다 | H2 와 가짜 브라우저 | worker | 없음 | PR 전 |
| REQ4 | 공통 실행 지침 | `ContextAssemblerTest` 를 돌린다 | `<external-data>` 밖의 `[다시 로그인]` 을 Control Plane 의 판정으로 읽으라는 절이 있다 | 단위 | worker | 없음 | PR 전 |
| REQ4 | 다시 로그인 성공 | `HandoffReloginsTest` 를 돌린다 | 대화에 "저장한 로그인으로 ○○에 다시 로그인했어요" 알림 줄이 남는다 | H2 | worker | 없음 | PR 전 |
| REQ5 | `rate_limited` 뒤 1시간, 같은 실행의 두 번째 로그인 화면 | `BrowserReloginTest` 를 돌린다 | 같은 실행은 시도하지 않고, 시도 수가 줄면 다른 실행에서 다시 된다 | 단위 | worker | 없음 | PR 전 |
| REQ12 | 로그인 카드가 연 원격 화면(로그인 잠금이 쥔 탭) | `BrowserReloginTest` 를 돌린다 | 시도하지 않는다. `/browser` 화면은 사람 잠금이나 로그인 잠금이 아니라 막지 않는다 | 단위 | worker | 없음 | PR 전 |
| REQ15 | 저장 줄이 없는 사이트, 로그인을 막는 사이트 | `BrowserReloginTest`, `SavedLoginsTest` 를 돌린다 | 줄이 없으면 기록하지 않고, 막는 사이트는 `site_blocked` 를 기록하되 알리지 않는다 | H2 | worker | 없음 | PR 전 |
| REQ4 | 운영 배포와 사람 계정 | 쿠키를 지운 뒤 플러그인과 에이전트 도구로 로그인 사이트를 다시 연다 | 카드 없이 이어지고 모델이 `[다시 로그인]` 을 따라 다시 부른다 | 운영 환경의 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
