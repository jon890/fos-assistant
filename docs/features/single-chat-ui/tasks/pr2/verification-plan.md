# 기본 대화 하나 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | 사례를 선언한 시험 플러그인 사본과 틀린 사례 | `cd hermes && python3 -m unittest discover -s tests -p 'test_connector_use_cases.py'` | 맞는 사례만 카탈로그 `use_cases` 에 순서대로 있고 틀린 사례만 빠지며 플러그인은 남는다 | 로컬 Python 테스트 | worker | 없음 | PR 전 |
| REQ5 | 저장소의 플러그인 네 개 | `cd hermes && python3 -m unittest discover -s tests -p 'test_connectors_contract.py'` | 선언한 사례가 모두 통과한다 | 로컬 Python 테스트 | worker | 없음 | PR 전 |
| REQ5 | 연결 없음, 전문 에이전트에 붙음, 기본 비서에만 붙음, 다시 연결 필요, 꺼진 에이전트에 붙음 | `cd backend && ./gradlew test --tests '*UseCaseControllerTest'` | 위 묶음에는 일반 사례와 전문 에이전트에 붙은 플러그인의 사례만, 나머지는 아래 묶음에 있다. HTTP 응답도 같다 | H2 통합 테스트(가짜 카탈로그) | worker | 없음 | PR 전 |
| REQ5 | 붙은 곳 없음, 전문 에이전트에 붙음, 기본 비서에만 붙음, 개수 상한, 동시 두 요청, 등록 뒤 사례 묶음, 단추 연결 | `cd backend && ./gradlew test --tests '*ConnectorAutoSpecialistTest' --tests '*ConnectorOAuthFlowTest'` | 붙은 곳이 없을 때만 「<서비스> 담당」 을 하나 만들어 붙이고, 상한이면 `FAILED` 와 `READY` 연결, 동시 요청에도 에이전트가 하나다. 등록과 확인 응답에 `autoSpecialist` 가 있고, 붙인 뒤 그 사례가 위 묶음에 있다. 단추 연결이 끝나도 같은 에이전트가 생긴다 | H2 통합 테스트(가짜 Hermes) | worker | 없음 | PR 전 |
| REQ5 | 등록 응답이 `ATTACHED`, `FAILED` 인 연결, 기본 비서에만 붙은 연결, 붙은 곳이 없는 준비된 연결, 단추 연결의 돌아오기 | `cd web && npx playwright test --config test/browser/playwright.config.ts connector-onboarding.spec.ts` | 고르는 화면이 없고 붙였다는 안내, 「다시 만들기」, 제안이 각 상황에 보이며 막다른 화면이 없다 | 브라우저 테스트(가짜 API) | worker | 없음 | PR 전 |
| REQ5 | 일반 사례 묶음 | `cd backend && ./gradlew test --tests '*GeneralUseCasesBundleTest'` | 일반 사례마다 같은 글의 문항이 있다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 배포한 Control Plane 과 평가 전용 사용자 | 관리자 「품질」 화면의 「지금 돌리기」 로 `single-chat-ui` 묶음을 돌린다 | 묶음이 통과 비율 0.85 이상으로 끝난다 | 운영 배포 뒤 평가 | 코디네이터 | 배포 | PR 뒤 |
| REQ5 | 사람 계정, Gmail 처럼 단추로 연결하는 플러그인 | 사람이 연결 화면에서 단추로 연결을 마친다 | 고르는 화면 없이 「Gmail 담당」 에 붙였다는 안내가 보인다 | 운영 배포 뒤 사람 왕복 | 코디네이터 | 배포 | PR 뒤 |
