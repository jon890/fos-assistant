# PR5b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ12 | 도는 대화 실행이 있는 profile | v2 서명으로 `terminal` 호출을 판정에 묻고 `work_log` 를 조회 | 허용, `SHELL` 줄 하나, 원문이 주인 key 로 봉인 | H2 Spring 테스트(`ShellWorkLogEndpointTest`) | worker | 없음 | PR 전 |
| REQ12 | 데이터 key 를 쓸 수 없는 사용자 | 같은 셸 호출을 묻는다 | 막는 답, 줄 없음 | H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ12 | 옛 fos-ctx 질의(v1) | v1 서명으로 셸 호출을 묻는다 | 허용, 원문 없는 줄 | H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ12 | fos-ctx 와 가짜 Control Plane | 셸 계열 호출과 64 KiB 넘는 인자를 보낸다 | 본문에 `args` 와 v2 서명, 큰 인자는 앞부분과 길이, 해시 | pytest(`hermes/tests/test_fos_ctx.py`) | worker | 없음 | PR 전 |
| REQ12 | 저장한 로그인이 있는 사용자 | 다시 로그인을 한 번 돌린다 | `SECRET` 줄 하나, 원문 없음, 기록 실패면 값을 풀지 않음 | 단위 테스트(`BrowserReloginTest`, `SavedLoginsTest`) | worker | 없음 | PR 전 |
| REQ12 | 표식을 받은 실행 | 표식으로 연결 값을 받는다 | `SECRET` 줄 하나, 기록 실패면 `key_unavailable` 거절 | H2 Spring 테스트(`ConnectorCredentialsTest`, `ConnectorSecretsRegistrationTest`) | worker | 없음 | PR 전 |
| REQ13 | 91일 전 사건이 든 사용 기록 | 사건을 더하고 정리를 돌린다 | 91일 전 항목이 남는다 | 단위 테스트(`SavedLoginHistoryTest`) | worker | 없음 | PR 전 |
| REQ12 | 배포된 Control Plane 과 새 fos-ctx | 사람 계정이 아닌 평가 사용자로 셸 명령 한 번 | 작업 기록 줄이 생기고 셸이 막히지 않음 | 운영 배포 뒤 | 코디네이터 | 배포: Control Plane 뒤 fos-ctx | PR 뒤 |
