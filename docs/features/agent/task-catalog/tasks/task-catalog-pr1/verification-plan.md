# 맡길 일 목록 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | 저장소의 선언 파일 | `node --test test/repo/use-case-looks.test.ts` 와 `general.json`, 세 플러그인 `assistant.json` 을 스펙 "첫 묶음 템플릿" 표와 대조 | 표의 템플릿이 모두 있고 범주가 맞으며, 모두 단계 2개 이상, 서버 범주 상수와 웹 범주 표가 같다 | 로컬 저장소 | worker | 없음 | PR 전 |
| REQ5 | 단계가 틀린 선언 | `cd hermes && python3 -m pytest tests/test_connector_use_cases.py -q`, `./gradlew :core:test --tests '*HttpHermesConnectorClientTest' --tests '*UseCases*'` | 1개, 5개, 41자, 문자열 아님인 사례만 빠지고 플러그인은 남는다. `general.json` 이 틀리면 기동이 멈춘다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 플러그인이 필요 없는 사례만 있는 사용자 | `./gradlew :app:test --tests '*UseCaseControllerTest'` | 목록 응답 카드마다 `steps` 배열이 있다 | 로컬 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 쇼핑 비교 템플릿 선언 | `naver-shopping/assistant.json` 과 `general.json` 의 글을 읽는다 | "3만 원", "무선 마우스" 같은 예시 조건이 없다 | 로컬 저장소 | worker | 없음 | PR 전 |
| REQ4 | 가짜 Hermes | `./gradlew :app:test --tests '*ChatServiceTest'` | 대화 turn 지시에 단계 규칙이 있고 `instructions_hash` 는 공통 지시만의 지문이다 | 로컬 통합 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ18 | 배포한 운영 환경, 평가 전용 사용자 | 관리자 "품질" 화면이나 `scripts/dev/run-eval.ts --bundle task-catalog` 와 `--bundle single-chat-ui` | 조건을 모르는 시작 글에 찾기 도구를 부르지 않고 조건을 묻는다. 대화에 있는 조건은 묻지 않는다. 묶음 통과 비율을 넘는다 | 운영 배포 뒤 평가 전용 사용자 | 코디네이터 | 배포(이 PR) | PR 뒤 |
