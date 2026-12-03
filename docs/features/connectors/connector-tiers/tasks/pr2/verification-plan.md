# 플러그인 등급 PR2 인수 검증 계획

개발 테스트(Python, Java 단위 테스트, 웹 node 테스트)는 phase 의 검증 절이 갖는다. 아래는 인수 검증 사례다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 검사용 플러그인의 `tier` 를 stable, experimental, 없음, 틀린 값으로 바꾼 카탈로그와 표준 플러그인 | `hermes/tests/test_connector_manifest.py`, `test_connector_standard_plugin.py`, `ConnectorAppearancesTest` 실행 | stable 만 안정, 나머지는 실험, 틀린 값은 경고 한 줄과 함께 실험, 플러그인은 빠지지 않음 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 저장소 플러그인 선언 | `test_connectors_contract.py` 실행과 diff 확인 | 안정 셋만 `"stable"`, 토스증권과 커리어는 선언 없음 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ3 | 안정과 실험, 연결함과 연결 안 함이 섞인 가짜 연결 목록 | `pnpm test:browser test/browser/connector-card.spec.ts` | 안정 구역이 먼저, 구역 안은 연결한 것 먼저, 빈 구역과 탭 없음, 탭이 주소를 바꾸지 않고 구역 제목에 초점, 실험 구역에 "연결하기" | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ3 | 필터와 저장한 로그인이 있는 화면 | 대화로 하는 서비스 연결 PR3 의 웹 테스트 | 필터를 거친 플러그인이 등급 구역으로 나뉘고 탭 이동 뒤 필터가 그대로 | 로컬 브라우저 테스트 | worker | 머지(이 PR2 와 대화 연결 PR3) | PR 뒤 |
| REQ4 | 안정과 실험 플러그인, 연결함과 연결 안 함 | `UseCaseControllerTest` 실행 | 실험 플러그인 사례가 두 묶음에서 빠지고 플러그인이 필요 없는 사례는 남음 | 로컬 Spring 테스트(H2) | worker | 없음 | PR 전 |
| REQ5 | 연결된 실험 플러그인과 카탈로그에서 빠진 연결 | `ConnectorConnectionControllerTest`, 브라우저 테스트, `git grep -n tier` 사용처 대조 | 빠진 연결은 실험 구역에서 "지금은 쓸 수 없어요" 와 "연결 확인", 연결된 실험 카드는 상태 표시와 "연결 확인", 도구 정책과 바인딩, 승인 코드는 tier 를 읽지 않음 | 로컬 테스트와 diff | worker | 없음 | PR 전 |
| REQ2 | 대시보드 plugin 을 Control Plane 과 같이 또는 먼저 배포한 홈서버 | "외부 서비스 연결" 화면의 두 구역과 탭, 사용 사례 탭, 네이버 쇼핑 연결 확인을 본다 | 안정 셋이 안정 구역, 토스증권과 커리어, 금융 워크벤치가 실험 구역, 사용 사례 탭에 실험 사례 없음, 네이버 쇼핑 바인딩이 준비 상태로 돌아옴 | 운영 화면 | 코디네이터 | 배포 | PR 뒤 |
