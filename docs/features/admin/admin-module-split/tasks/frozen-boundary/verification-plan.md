# 얼린 관리자 경계 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 이 브랜치의 서버 테스트가 컴파일된다 | `HEAVY_SLOTS=2 orch slot heavy -- ./backend/gradlew -p backend test --tests com.bifos.assistant.architecture.ArchitectureRulesTest.adminUsesOnlyFeatureApplication` 를 저장소 루트에서 실행한다 | 종료 코드 0. 규칙 정의에 `.freeze()` 가 없고 `backend/config/archunit/store/e1be49e6-a286-4c59-8ec4-4ca4590de81e` 와 `stored.rules` 의 그 줄이 없다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 관리자 에이전트 API 의 기존 컨트롤러 테스트 | `HEAVY_SLOTS=2 orch slot heavy -- ./backend/gradlew -p backend test --tests com.bifos.assistant.agent.AgentProactiveCheckWritesAdminTest --tests com.bifos.assistant.agent.AgentApiBaseUrlUpdateTest` | 종료 코드 0. 테스트가 기대하는 JSON 필드 이름과 값은 이 PR 앞에서 적힌 그대로다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 등록이 주소 검사나 실행 공간 갱신에서 실패하는 기존 단위 테스트 | `AgentAdminServiceTest` 에서 중복 코드 거절, 연결이 붙은 에이전트의 그룹 변경 거절을 실행한다 | 저장이 호출되지 않고 기본 도구 예약도 시작되지 않는다. 오류 코드는 `VALIDATION_FAILED` 와 `AGENT_CONNECTIONS_REQUIRE_PRIVATE` 이다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 등록 저장 뒤 실행 공간 갱신이 거절되는 통합 테스트 | `HEAVY_SLOTS=2 orch slot heavy -- ./backend/gradlew -p backend test --tests com.bifos.assistant.agent.AgentRegistrationRollbackTest` 를 저장소 루트에서 실행한다 | 종료 코드 0. 오류 코드는 `AGENT_SANDBOX_UNAVAILABLE` 이다. 에이전트 행이 없고 `default-toolsets-` 작업이 시작하지 않는다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ5 | 이 브랜치의 커밋 | `git log --oneline origin/main..HEAD` 로 커밋을 본다 | 첫 구현 커밋은 집계 record 의 패키지 이동과 그로 사라진 얼린 줄 삭제만 담는다. 다음 구현 커밋이 dto 와 서비스 경계와 얼림 제거를 담는다 | 로컬 git | worker | 없음 | PR 전 |
