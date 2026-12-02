# 사용자 비밀값 보관 PR1b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 합성 사용자와 칸 있는 로컬 플러그인(가짜 대시보드) | 연결을 등록하고 연결 줄의 두 칸과 대시보드가 받은 요청을 본다(`ConnectorConnectionServiceSecretsTest`) | 암호문이 원문이 아니고 풀면 원문이다. 보관 파일 쓰기 요청이 없고 설치 본문은 `values_url` 이다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ2 | KEK 없는 설정 | 연결을 등록한다 | 409 `SECRET_STORE_UNAVAILABLE`, 연결 줄이 바뀌지 않는다. 웹 노드 테스트가 연결 화면 문구를 본다 | 격리된 H2 Spring 테스트, web node 테스트 | worker | 없음 | PR 전 |
| REQ3 | 합성 사용자 A, B 와 실행 둘 | A 의 허용 판정 표식으로 값을 받고, 같은 표식을 다시 쓰고, B 연결로 쓰고, 실행이 끝난 뒤 쓰고, 하위 에이전트 끝 소식 앞뒤로 쓴다(`ConnectorCredentialsTest`) | 받음, 401, 403, 409 `run_inactive`, 판정 뒤 반영 대기 `not_ready`, 해제 뒤 `reconnect_required`, 끝 소식 뒤와 기한(1시간) 뒤 409, 칸 없는 플러그인은 표식 없음. 거절 로그에 표식과 값이 없다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ4 | 암호문이 있는 연결 | 승인 실행, 금융 준비, 사건 감지, 스냅샷, 브리핑 클라이언트 본문을 본다 | 본문 `values` 가 그 연결의 값이다. 옮기기 전 연결은 `values` 가 없다 | 격리된 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 보관 파일, 사본, 풀 수 없음, 원격, 닿지 못함을 내는 가짜 대시보드 | 옮기기를 두 번 돌린다(`ConnectorSecretMigrationTest`) | 수 로그가 맞고 풀 수 없는 연결은 다시 연결 필요, 두 번째 주기는 바뀌는 것이 없다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ5 | 운영 보관 파일 | 배포 뒤 옮기기 로그의 남음 0, 대조 실패 0 과 gateway 재시작 뒤 도구 왕복 | 연결된 로컬 플러그인마다 도구 호출이 돈다 | 운영(운영 저장소 절차) | 코디네이터 | 배포: PR1a 와 이 PR, 운영 fos-ctx 1.23.0 확인 | PR 뒤 |
| REQ8 | 위 테스트의 합성 값 | 로그 포획과 응답 본문에서 합성 값과 표식을 찾는다 | 없다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ9 | 암호문이 있는 연결 | 해제한다(`ConnectorSecretsRegistrationTest`). 사용자 정리는 데이터 key 를 지우는 지금 경로(`UserPurgeWriter`)가 남은 암호문을 풀리지 않게 한다 | 두 칸이 null 이다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ10 | 암호문이 있는 연결의 로컬 바인딩 | 값을 바꿔 다시 등록한다 | 암호문이 바뀌고 로컬 바인딩을 다시 설치하지 않는다 | 격리된 H2 Spring 테스트 | worker | 없음 | PR 전 |
