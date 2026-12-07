# 맡길 일 목록 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | 저장소의 선언 파일 | `node --test test/repo/use-case-looks.test.ts` 와 `general.json`, 세 플러그인 `assistant.json` 을 스펙 "첫 묶음 템플릿" 표와 대조 | 표의 템플릿이 모두 있고 범주가 맞으며, 모두 단계 2개 이상, 서버 범주 상수와 웹 범주 표가 같다 | 로컬 저장소 | worker | 없음 | PR 전 |
| REQ5 | 단계가 틀린 선언 | `python3 -m unittest discover -s hermes/tests -p 'test_connector_use_cases.py'`, `./gradlew :core:test --tests '*HttpHermesConnectorClientTest' --tests '*UseCases*'` | 1개, 5개, 41자, 문자열 아님인 사례만 빠지고 플러그인은 남는다. `general.json` 의 검사는 같은 `ConnectorUseCase.validSteps` 를 쓴다(`UseCasesStepsTest`) | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 플러그인이 필요 없는 사례만 있는 사용자 | `./gradlew :app:test --tests '*UseCaseControllerTest'` | 목록 응답 카드마다 `steps` 배열이 있다 | 로컬 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 쇼핑 비교 템플릿 선언 | `naver-shopping/assistant.json` 과 `general.json` 의 글을 읽는다 | "3만 원", "무선 마우스" 같은 예시 조건이 없다 | 로컬 저장소 | worker | 없음 | PR 전 |
| REQ4 | 가짜 Hermes | `./gradlew :app:test --tests '*ChatServiceTest'` | 대화 turn 지시에 단계 규칙이 있고 `instructions_hash` 는 공통 지시만의 지문이다 | 로컬 통합 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ18 | 배포한 운영 환경, 평가 전용 사용자 | 관리자 "품질" 화면이나 `scripts/dev/run-eval.ts --bundle task-catalog` 와 `--bundle single-chat-ui` | 조건을 모르는 시작 글에 찾기 도구를 부르지 않고 조건을 묻는다. 대화에 있는 조건은 묻지 않는다. 묶음 통과 비율을 넘는다 | 운영 배포 뒤 평가 전용 사용자 | 코디네이터 | 배포(이 PR) | PR 뒤 |
| REQ5 | 배포한 운영 환경, 평가 전용 사용자 | `scripts/dev/run-eval.ts --bundle single-chat-ui` | 플러그인이 필요 없는 13개 템플릿이 조건을 받은 뒤 끝까지 답한다(예약 작업이 필요한 것은 작업을 만든다) | 운영 배포 뒤 평가 전용 사용자 | 코디네이터 | 배포(이 PR) | PR 뒤 |
| REQ5 | 배포한 운영 환경, Gmail, 네이버 블로그, 네이버 쇼핑을 연결한 사람 계정 | 플러그인 템플릿 8개 가운데 읽기 위주 셋(답장할 메일 골라내기, 임시저장 글 둘러보기, 상품 비교해서 고르기)을 시작 글로 한 번씩 보낸다. 묶음은 사람이 연결해야 하는 플러그인을 쓸 수 없어 사람 계정으로 한다 | 조건을 물은 뒤 그 플러그인 도구로 끝까지 답한다. 쓰기와 결제는 승인과 사람에게 넘긴다 | 운영 배포 뒤 사람 계정 | 코디네이터 | 배포(이 PR) | PR 뒤 |
| REQ4 | 배포한 운영 환경 | `scripts/dev/run-eval.ts --bundle service-concepts` | 단계 없는 날씨 예약 부탁에 지역을 되묻는 기존 문항이 그대로 통과한다 | 운영 배포 뒤 평가 전용 사용자 | 코디네이터 | 배포(이 PR) | PR 뒤 |
