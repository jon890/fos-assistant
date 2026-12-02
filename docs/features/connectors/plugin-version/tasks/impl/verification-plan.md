# 플러그인 버전과 바뀐 점 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 저장소 플러그인 다섯 | `node scripts/checks/run-hermes-python-tests.ts -- test_plugin_versions.py` 와 정의 파일 diff 를 읽는다 | 다섯 모두 0.x.y, 네이버 쇼핑 `0.1.0`, 커리어 `0.14.1`, 나머지 셋 `0.1.0` | 작업 트리 | worker | 없음 | PR 전 |
| REQ2 | 저장소 플러그인 다섯 | 같은 테스트와 `CHANGELOG.md` diff | 맨 위 항목이 정의 버전과 같고 "버전 기록을 시작했어요" 와 할 수 있는 일 한 줄 | 작업 트리 | worker | 없음 | PR 전 |
| REQ3 | 임시 git 저장소 | `node --test scripts/checks/plugin-versions.test.ts`, 이 브랜치에서 `node scripts/checks/check-plugin-versions.ts origin/main` | 설계 "검증 전략" REQ3 의 경우마다 기대 종료 코드, 이 브랜치는 첫 기록 예외로 통과 | 작업 트리 | worker | 없음 | PR 전 |
| REQ4, REQ5, REQ6 | 테스트 플러그인 사본 | `node scripts/checks/run-hermes-python-tests.ts -- test_connector_release.py` | 정의 순서, 칸마다 비우기, 3개까지 읽기 | 작업 트리 | worker | 없음 | PR 전 |
| REQ4, REQ5, REQ6, REQ7 | 가짜 카탈로그 JSON | `cd backend && ./gradlew test --tests '*ConnectorReleasesTest' --tests '*ConnectorConnectionControllerTest'` | 다시 검사와 응답 칸, 빠진 연결의 null | 작업 트리 | worker | 없음 | PR 전 |
| REQ4, REQ5, REQ6 | 가짜 `/api/connectors` 응답 | `cd web && pnpm test:browser test/browser/connector-card.spec.ts` 와 `node --test test/node/connector-catalog-route.test.ts` | 카드 "자세히" 의 버전, 연결 화면 이름 아래 버전, "바뀐 점" 3개와 전체 기록 링크, 없는 칸은 그리지 않음 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ5 | 빌드한 gmail, naver-blog | `python3 hermes/tests/fixtures/export_argument_catalog.py --check` | 계약 자료가 실제 카탈로그와 같고 새 칸이 있다 | 작업 트리 | worker | 없음 | PR 전 |
| REQ7 | diff | 연결 목록 응답 경로에 역할 분기가 더해지지 않았는지 읽는다 | `ConnectorView` 와 `ConnectorReleases` 에 역할 판단 없음 | 작업 트리 | worker | 없음 | PR 전 |
| REQ4, REQ5 | 배포된 운영 | "외부 서비스 연결" 화면에서 플러그인 하나의 버전 줄과 "바뀐 점" 절을 본다 | 정의 버전과 맨 위 항목이 보인다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
