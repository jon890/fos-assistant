# 커리어 근거 PR4 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ12 | `start_use_case` 가 있는 것, 없는 `id`, 선언 없는 플러그인 | `python3 -m unittest discover -s hermes/tests -p 'test_connector_*.py'` | 맞는 `id` 만 카탈로그에 나오고 틀린 칸은 그 칸만 빠진다. 커리어 플러그인이 사례와 시작 사례를 갖는다 | 로컬 Python | worker | 없음 | PR 전 |
| REQ12 | 시작 사례가 있는 연결과 준비 전 바인딩 | `web/test/browser/connector-onboarding.spec.ts`, `web/test/unit/connector-onboarding.test.ts` | 준비 전에는 단추가 비활성이고, 준비되면 눌러 기본 대화에 글이 사용자 메시지로 간다. 시작 사례가 없으면 단추가 없다 | 로컬 Playwright, Node | worker | 없음 | PR 전 |
| REQ13 | 셸이 필요한 매니페스트, 정책이 받거나(성공) 거절(409)하는 대역 | `SpecialistAgentCreatorTest`, `ConnectorAutoSpecialistTest` | 받으면 붙이기 전에 셸, 파일, 코드 실행이 켜지고, 409 와 그 밖의 실패면 셸 없이 만들어 붙는다. 셸이 필요 없으면 도구를 쓰지 않는다. 자동 만들기와 다시 만들기가 같은 결과다 | 로컬 Gradle H2 | worker | 없음 | PR 전 |
| REQ13 | 셸 켜진 에이전트, 셸 꺼지고 `sandbox_env_missing` 인 바인딩, 셸 켜졌는데 `sandbox_env_missing` 인 바인딩, 단추 연결로 돌아온 화면 | `web/test/browser/connector-onboarding.spec.ts` | 셸 경고, 셸 없음 안내, 빠진 스킬 문구가 각각 보이고 단추 연결로 돌아와도 같다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ12, REQ13 | 두 번째 사용자가 셸 정책이 받는 profile 로 커리어를 처음 연결 | 연결 화면에서 자동 만들기 뒤 안내의 셸 경고와 시작 단추를 보고 단추를 누른다 | 셸 경고가 보이고 준비 뒤 단추가 눌리며 기본 대화에서 비서가 시작 단계를 진행한다 | 운영 배포본, 사람 계정 | 코디네이터 | 배포: PR3 과 PR4, 운영의 `connector_root` 설정 | PR 뒤 |
| REQ12 | 평가 사용자에 커리어 플러그인을 붙인 에이전트 | 관리자 "품질" 화면이나 `scripts/dev/run-eval.ts --bundle career-evidence` | `start-button` 문항이 시작 단계 질문을 받는다 | 운영 배포본 | 코디네이터 | 배포 | PR 뒤 |
