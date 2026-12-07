# 답 중 보낸 글의 의도 판단 서버 PR 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 테스트 사용자에게 기능을 켜고 Stub Hermes 로 도는 turn | 입력창 글(`steer: true`)을 대기 경로로 더한다. `MidTurnJudgeFlowIntegrationTest` | 응답이 판단을 기다리지 않고 글에 `JUDGING` 과 루트 실행 번호가 붙고 판정 profile 실행이 한 번 돈다 | backend 통합 테스트(H2, Stub Hermes) | worker | 없음 | PR 전 |
| REQ2, REQ5 | 판정 결과가 `steer`, 애매, 오류, 시간 초과 | 같은 테스트의 사례 | steer 요청 본문이 그 글이고 받으면 `DELIVERED` 행, 거절이면 `LATER`, 실패와 애매도 steer 로 가고 답을 멈추지 않는다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | `LATER` 글이 있는 도는 turn | `POST .../pending/{id}/steer` 의 표 경우마다. `PendingMessageControllerTest` | 표의 응답 코드와 steer 요청, 답이 끝난 뒤면 줄 그대로 200 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 판정 결과가 순수 중지, 이어서 할 요청이 있는 중지, 맡긴 일 중지 | 통합 테스트 사례 | 순수 중지는 `STOPPED` 행만 남고 새 실행 없음, 이어서 할 요청은 그 글만 다음 차례이고 다른 대기 글은 멈춤, 맡긴 일 중지는 그 일만 그만두고 답은 계속 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 넣은 글이 `pending_steer` 로 돌아오거나 판단 중 답이 끝남 | 통합 테스트 사례 | 돌아온 글은 `CARRIED_OVER` 로 다음 차례, 판단 중 끝나면 `CARRY` 와 질문 행 조각 `line`, 같은 글이 두 번 steer 되지 않음 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 끝나지 않은 맡긴 일이 있는 대화 | `OpenWorksInputTest`, 품질 묶음 `mid-turn-message` 형식 검사 | 입력 앞에 감싼 목록 구역, 꺼지면 지금 구역 | backend 단위 테스트 | worker | 없음 | PR 전 |
| REQ7 | 배포 뒤 기능을 켠 설치 | 관리자 품질 화면이나 `scripts/dev/run-eval.ts --bundle mid-turn-message` | 세 문항이 기대 도구를 부르거나 건너뜀 | 운영 평가 전용 사용자 | 코디네이터 | 배포(화면 PR 까지)와 기능 켜기 | PR 뒤 |
| REQ8 | 판단 상태가 있는 대기 줄과 이력 | 대기 줄 응답과 이력 응답 테스트 | 글마다 `judgment`, 조각마다 `line`, `STOPPED`, `ALREADY_DONE` 행이 같은 자리 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 판단 성공, 실패, Hermes 에 닿기 전 실패 | `MidTurnJudgeRunsTest` | 루트를 부모로 둔 에이전트 없는 줄과 `INTENT_JUDGED` 사건, 사용자 글 없음, 정리 작업이 지움 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 기능 설정 꺼짐(기본) | 지금 대기열 테스트와 `PendingMessage*` 테스트 | 판단 표시가 붙지 않고 지금 대기열 그대로 | backend 테스트 | worker | 없음 | PR 전 |
| REQ11 | 화면 PR 까지 배포 | 스펙 "운영 확인 항목" 과 설계 "운영 확인과 켜기" | 결과 수치만 남기고 켜거나 돌아간다 | 운영(`fos-home-infra` 절차) | 코디네이터 | 배포(화면 PR 까지) | PR 뒤 |
| REQ1, REQ2 | 판단하는 사이 취소, 지연 정리, 기동 정리가 그 글을 바꾼다 | `MidTurnJudgeServiceTest` 의 경합 사례 | 결과를 버리고 `INTENT_JUDGED` 의 `applied` 가 비며 글은 바꾼 쪽 상태로 남는다(rule-68) | backend 단위 테스트 | worker | 없음 | PR 전 |
| REQ6 | 판단 실패, steer 응답 없음, 멈춘 줄의 `SEND_FIRST` | `MidTurnJudgeFlowIntegrationTest` 의 두 번 실행 방지 사례 | 판단 실패는 steer 한 번뿐이고 다시 판단하지 않음, 응답 없음은 멈춘 줄, `SEND_FIRST` 만 줄에서 빠지고 남은 글은 다음 질문에 다시 들어가지 않음 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ9 | 판단 줄과 로그인 판단 줄이 함께 도는 사용자 | `MidTurnJudgeLimitTest` | 판단 줄은 실행 한도에 세지 않고 로그인 판단 줄은 센다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 테스트 지원 경로가 꺼진 서버 | `MidTurnSwitchTest` 와 `PUT /api/v1/test-support/mid-turn/me` 가 없는지 보는 통합 테스트 | 운영 설정에는 목록 구현이 없어 누구에게도 켜지지 않고 경로가 404 | backend 테스트 | worker | 없음 | PR 전 |
| REQ1 | 판정 profile 을 만드는 plugin | `hermes/tests/test_dashboard_profile_api_profiles.py` | 판정 틀로 만들고 도구가 열리면 지우고 500, 준비 확인 | hermes plugin 테스트 | worker | 없음 | PR 전 |
| REQ2, REQ10 | 테스트 지원 경로로 그 사용자만 켠 E2E 와 브라우저 서버 | `test/e2e/scenarios/chat-steer.ts`, `web/test/browser/chat-steer.spec.ts` | 판단 표식으로 넣기가 되고 나머지 대기열 테스트는 끈 채 그대로 | E2E 가짜 Hermes, 로컬 브라우저 | worker | 없음 | PR 전 |
