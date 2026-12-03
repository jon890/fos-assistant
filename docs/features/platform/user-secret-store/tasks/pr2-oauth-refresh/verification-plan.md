# 사용자 비밀값 보관 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 합성 사용자와 가짜 대시보드, 단추로 연결하는 플러그인 | `ConnectorOAuthFlowTest` 의 돌아오기 사례를 돌리고 연결 줄 암호문을 풀어 본다 | 대시보드 begin 과 commit 호출이 없고, 암호문의 `oauth` 칸에 받은 refresh token 과 scope 가 있다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | `oauth` 칸이 있는 단추 연결 | `ConnectorOAuthTokenTest` 의 갱신 사례로 바뀐 refresh token 을 답하는 가짜 대시보드를 두고 두 번 갱신한다 | 첫 갱신이 저장된 refresh token 을 보내고, 바뀐 값을 암호문에 쓰며, 두 번째 갱신이 그 값을 보낸다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 단추 연결과 값 표식 | `ConnectorOAuthTokenTest`, `ConnectorCredentialsTest` 로 값 받기 전후의 `k` 통로와 실행 밖 `d` 통로를 부른다 | `k` 는 값 받기 전과 2분 뒤 409, 2분 안 200. `d` 는 열림 없이 200, 만료 뒤 401 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 대시보드 plugin 과 가짜 제공자 | `hermes/tests/test_connector_oauth_routes.py` 의 stateless exchange, 본문 refresh token 갱신과 취소 사례 | 대시보드 보관 디렉터리에 OAuth 파일과 대기 파일이 생기지 않고 refresh token 은 응답으로만 나간다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ6 | 실행기와 보관 파일 정의 | `hermes/tests/test_connector_launcher.py` | 보관 파일 정의는 `vault_definition` 으로 끝나고 값과 경로를 쓰지 않는다. 중계 정의는 `test_connector_launcher_relay.py` 대로 돈다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ5 | OAuth 파일만 남은 이미 옮긴 단추 연결과 가짜 대시보드 | `ConnectorSecretMigrationTest` 로 데이터 마이그레이션 뒤 상태에서 한 주기를 돌리고 다시 돌린다 | 암호문에 `oauth` 가 채워지고 purge 에 `oauth_moved` 가 가며 `vault_stored` 가 거짓이다. 재시작 대기가 없다. 두 번째 주기는 대상이 없다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 암호문에도 export 에도 `oauth` 가 없는 단추 연결 | `ConnectorSecretMigrationTest` | 대조 실패로 세고 연결이 다시 연결 필요다. 대시보드 purge 는 부르지 않는다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | OAuth 파일이 있는 대시보드 | `hermes/tests/test_connector_secrets.py` 의 export 와 purge | export 가 `oauth` 를 주고, purge 는 `oauth_moved` 가 있을 때만 OAuth 파일을 지운다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ6 | PR1b Control Plane 이 보내는 본문(rule-66) | `test_connector_oauth_routes.py`, `test_connector_oauth_store.py`, `test_connector_call.py`, `test_connector_secrets.py` 의 옛 본문 사례: `values_in_request` begin, stateless 아닌 exchange, `values_in_request` commit, 본문 `refresh_token` 없는 갱신과 취소, token-url, `oauth: current` call, `oauth_moved` 없는 purge | 지금과 같은 결과이고, `oauth_moved` 없는 purge 는 OAuth 파일을 둔다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ6 | `oauth` 칸이 있는 단추 연결과 바뀐 refresh token 을 쓸 수 없는 상태 | `ConnectorOAuthTokenTest` 의 쓰기 실패 사례 | 갱신 결과가 `UNAVAILABLE` 이고 현재 칸이 비어 있다. 저장된 refresh token 은 그대로다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | `oauth` 칸이 있는 단추 연결 | `ConnectorOAuthRevokeTest` 의 해제 사례 | 취소 요청 본문에 암호문의 refresh token 이 가고, 해제 뒤 두 칸이 비어 있다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | `oauth` 칸이 없는 단추 연결과 옮기기 중 갱신 | `ConnectorSecretMigrationTest` 의 겹침 사례 | 갱신이 옮기기 뒤에 돌고 암호문의 refresh token 을 보낸다. 지워진 파일의 값으로 갱신하지 않는다 | 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 위 테스트의 합성 refresh token, access token, 값 표식 | 위 사례마다 응답 본문과 캡처한 로그 출력에서 합성 값을 찾는다 | 찾지 못한다 | 로컬 python unittest, 메모리 DB 의 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 운영의 단추 연결(Gmail 또는 커리어 GitHub) | 대시보드를 먼저, Control Plane 을 뒤에 배포한 뒤 옮기기 로그를 보고 그 플러그인 도구를 한 번 부른다. Hermes 쪽 OAuth 파일이 남았는지 본다 | 옮기기 로그의 남음 0, 대조 실패 0. 재시작 대기 바인딩이 남았으면 gateway 를 다시 띄운다. 도구가 돈다. OAuth 파일과 대기 파일이 없다(붙여 넣기로 바꾼 연결의 남은 파일이 있으면 따로 알린다) | 운영 배포(fos-home-infra 절차) | 코디네이터 | 배포(대시보드 먼저, Control Plane 뒤) | PR 뒤 |
