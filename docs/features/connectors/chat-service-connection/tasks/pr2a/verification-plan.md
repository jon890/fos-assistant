# 서비스 연결 PR2 전반 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 플러그인이 맡지 않는 사이트, 첫 화면이 로그인 화면인 합성 탭 | `ServiceConnectsTest` 와 `McpServiceConnectToolTest` 실행 | `service_connect` 줄에 `LOGIN` 넘기기와 탭, 알림 한 건, 카드 이름은 `LoginSites` 의 이름, 도구 줄에 사이트 | 백엔드 테스트(H2, 가짜 브라우저) | worker | 없음 | PR 전 |
| REQ1 | 첫 화면이 로그인 화면이 아닌 합성 탭(TimeTree 와 같은 경우) | 같은 테스트의 `not_login_page` 사례 | 줄 없음, 결과에 탭 번호, 그 탭의 자동 로그인 신호가 `then` 을 이어받은 `service_connect` 줄을 적음 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ1 | 같은 사이트의 열린 연결 카드 | 두 번째 `service_connect` 를 `then` 참으로 부름 | 새 탭 없음, 같은 넘기기 번호, 인자 `then` 참, 변경 사건 한 건. 닫힌 뒤 새 실행이면 새 줄 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ3 | `mail.google.com` 을 맡는 합성 카탈로그, 관리자가 끈 플러그인 | 맡는 주소와 그 아래 호스트, `google.com`, 옮겨 간 주소, 관리자가 막은 사이트로 도구를 부르고 카탈로그 읽기를 실패시킴 | 맡는 주소는 브라우저를 열지 않고 `plugin_site`(번호, 상태, 주소)나 `plugin_disabled` 와 알림 줄. `google.com` 은 사이트 연결로 감. 막은 사이트는 `blocked_site`, 카탈로그를 못 읽으면 열지 않음 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ3 | 틀린 선언, 겹치는 선언, `owner_browser_env` 와 함께 쓴 선언 | `test_connector_owned_sites.py` 실행 | 그 칸만 버리고 플러그인은 남음, 겹친 호스트는 둘 다 빠짐 | Hermes Python 테스트 | worker | 없음 | PR 전 |
| REQ2 | `then` 거짓과 참의 `service_connect` 로그인 카드 | 카드를 `done` 으로 닫음(단추 API, 뒤에서 끝난 재로그인 둘 다) | 거짓: 글을 보내지 않고 저장 안내 뒤에 "연결됐어요. 이제 ○○ 일을 맡겨 주세요". 참: 지금처럼 이어 감 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ15 | 저장한 로그인이 있는 사이트의 두 단계 로그인 | `SavedLoginsTest`, `BrowserReloginTest` 실행 | 푸는 단계마다 접근 사건이 먼저 커밋되고 결과가 붙음, 목록 아이디도 사건, 기록 저장 실패면 풀지 않음 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ12 | 합성 아이디와 비밀번호 | 위 테스트들이 도구 결과, 동작 줄 인자, 기록 JSON, 알림 줄, 잡은 로그에서 합성 값을 찾음 | 어디에도 없음 | 백엔드 테스트 | worker | 없음 | PR 전 |
| REQ1 | 평가 전용 사용자, 배포된 대시보드 카탈로그와 Control Plane | 관리자 품질 화면이나 `scripts/dev/run-eval.ts --bundle chat-service-connection`, `--bundle service-concepts` | TimeTree 문항이 `service_connect` 를 부르고 연결 완료 말이 없음, 특정할 수 없는 서비스는 주소를 물음 | 배포 뒤 운영 평가 | 코디네이터 | 배포(대시보드 plugin 먼저, 그다음 Control Plane) | PR 뒤 |
| REQ1 | 사람 계정의 실제 사이트 | 대화에서 "TimeTree 연결해 줘" 로 실제 로그인 카드까지 왕복 | 브라우저 카드와 로그인 카드, 로그인 뒤 연결 알림 줄 | 배포 뒤 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
