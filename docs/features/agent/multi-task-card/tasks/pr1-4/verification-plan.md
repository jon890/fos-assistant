# 큰 작업 카드 PR1-4 인수 검증 계획

이 PR 은 일을 만드는 도구를 켜지 않는다. 일은 테스트가 `SubtaskScheduler.create` 로 만들고, 웹 테스트는 카드 응답을 가짜로 준다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 사람 turn 과 예약 작업 turn 이 맡긴 위임, 깨우기 켜짐 | `backend/src/test/java/com/bifos/assistant/chat/DelegationResultNoticeTest.java` 를 돌린다 | 결과를 전한 자동 turn 뒤 `SYSTEM` 줄이 없고, 묶음의 알림 줄 칸이 비며, 이력 API 의 결과 답 `delivery` 에 묶음 번호와 상태가 있다 | 가짜 Hermes 와 H2 의 Spring 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 결과 답 turn 을 실패시키는 가짜 Hermes, 결과 답 turn 중지 | 같은 테스트의 실패와 중지 사례 | 실패 묶음은 카드 응답 `failedDeliveries` 에 들고 다시 전달로 받으면 "다시 전달" 알림 줄에 상태가 붙어 `failedDeliveries` 에서 빠진다. 중지면 답 메시지 `delivery.status` 가 `STOPPED`. 일 묶음은 어느 자리에도 들지 않는다. Hermes 내장 위임의 알림 줄은 그대로다 | 같다 | worker | 없음 | PR 전 |
| REQ6 | 알림 줄 없는 결과 답의 `FAILED` 묶음, 카드 응답의 `failedDeliveries` | `cd web && pnpm test:browser test/browser/chat-delivery-retry.spec.ts` | 결과 답 아래와 대화 끝에 "결과 다시 전달" 단추가 있고 누르면 다시 전달 API 를 부른다 | Playwright 브라우저 테스트(가짜 API) | worker | 없음 | PR 전 |
| REQ2, REQ6 | 하위 작업 둘인 일 카드 응답, `resultDelivery` 가 `FAILED` 인 일 카드 | `cd web && pnpm test:browser test/browser/task-card.spec.ts` | 일 카드가 맡긴 답 아래 지금 카드 모양으로 보이고, 그만두기가 `/works/{id}/stop` 을 부르며, 실패한 일 카드에 "결과 다시 전달" 이 있다. 넓은 화면과 360px | 같다 | worker | 없음 | PR 전 |
| REQ6 | 위임 결과와 승인 결과가 한 turn 에 섞임, 알림 줄 없는 결과 답, 결과 답 turn 실패 | `ConnectorActionDeliveryTest`, `DelegationResultNoticeTest` 의 해당 사례와 `FailedTurnCandidates` 를 보는 테스트 | 승인 결과의 알림 줄만 남고 그 번호가 맞으며, 결과 답에서 다시 생성이 `MESSAGE_NOT_LATEST` 로 막히고, 결과 답 turn 실패가 사람 turn 의 실패 카드로 세지 않는다 | 가짜 Hermes 와 H2 의 Spring 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 일 카드, 번호 없는 카드 | `cd web && node --test test/unit/task-card.test.ts test/node/work-stop-route.test.ts` | 일 카드를 받고 번호가 모두 없는 카드는 버리며, 카드 열쇠가 `task:`, `work:` 로 갈리고, 새 라우트가 서버 `/works/{workId}/stop` 을 부른다 | Node 테스트 | worker | 없음 | PR 전 |
