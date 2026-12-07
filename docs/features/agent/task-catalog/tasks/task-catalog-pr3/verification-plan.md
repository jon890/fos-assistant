# 맡길 일 목록 PR3a 인수 검증 계획

화면은 PR4 다. 이 PR 은 서버 API 와 브리핑 이어 하기의 변경만 본다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 로그인 넘기기, 선택 카드, 8일 된 멈춤, 짚은 멈춤 | `./gradlew :app:test --tests '*TaskCatalogResumeTest'` | 짚은 일도 들고, 숨긴 멈춤과 다시 시킨 멈춤은 빠지며, 8일 된 일은 없다. 브리핑에서 다시 시킨 멈춤도 빠진다 | 가짜 Hermes 와 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 같은 테스트 | 같은 테스트의 이어 하기 사례 | 살아 있는 승인은 `LIVE`, 지운 대화와 없는 열쇠는 `STOPPED`, 로그인은 `RESUMED` 와 기록 구역, 동시 두 번은 메시지 하나, 취소와 가득 참 뒤 다시 든다, 놓은 뒤 새 판정 줄이면 `ALREADY_RUNNING`, 브리핑과 탭이 서로의 다시 시킴을 본다 | 같다 | worker | 없음 | PR 전 |
| REQ14 | 같은 테스트 | 숨기기와 되돌리기 사례 | 숨긴 일이 빠지고 되돌리면 돌아오며, 같은 일의 새 멈춤은 다시 든다 | 같다 | worker | 없음 | PR 전 |
| REQ16 | 합성 사용자 둘 | `./gradlew :app:test --tests '*TaskCatalogControllerTest'` | 남의 열쇠로 이어 하기는 `STOPPED`, 숨기기와 되돌리기는 아무것도 바꾸지 않는다 | MockMvc | worker | 없음 | PR 전 |
| REQ7, REQ8 | 브리핑 기존 테스트 | `./gradlew :app:test --tests '*Briefing*'` | 브리핑 동작이 그대로다 | 같다 | worker | 없음 | PR 전 |
