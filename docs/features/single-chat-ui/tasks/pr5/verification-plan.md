# 아침 브리핑 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ11 | 브리핑 줄이 없는 기존 사용자와 새로 로그인한 사용자 | `BriefingSchedulesTest` 로 기동 `ensure` 와 첫 로그인을 부르고 `GET /api/v1/briefing` 을 읽는다 | 둘 다 켜짐, `07:00`, `Asia/Seoul`. 두 번 불러도 줄 하나. `PAUSED` 줄은 그대로 꺼짐. 평가 사용자는 줄 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 켜진 브리핑 줄 | `PUT /api/v1/briefing` 으로 `08:30` 을 보내고 줄을 읽는다. `enabled=false` 를 보내고 07시 tick 을 돌린다 | `next_fire_at` 이 다음 08:30(Asia/Seoul). 끈 뒤에는 발화 줄이 생기지 않는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 하루 발화 상한에 닿은 사용자, 기본 대화에서 답이 도는 사용자, 7시를 놓친 서버 | 발화기 tick 을 돌린다 | 상한에 닿아도 브리핑은 `QUEUED`. 도는 답이 있으면 `QUEUED` 로 남고 끝난 뒤 돈다. 놓친 시각은 `MISSED` 로 건너뜀 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 답을 남긴 첫 브리핑과 둘째 브리핑, 열지 않은 앞 브리핑 | `BriefingRunTest` 로 두 번 돌린다 | 첫 답 뒤에만 「아침 브리핑은 설정의 「아침 브리핑」 에서…」 알림 줄. 앞 브리핑을 열지 않아도 둘째가 돈다 | H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ11 | 설정 화면 | `pnpm test:browser briefing-settings` (360px, 넓은 화면) | 「아침 브리핑」 이 켜짐과 07:00 으로 보이고 바꾼 값을 저장한다 | 브라우저 테스트(route 대역) | worker | 없음 | PR 전 |
| REQ12 | 일정·Gmail 플러그인이 붙은 전문 에이전트와 등록 기기가 있는 사용자 | `BriefingRunTest` 로 07:00 에 가짜 Hermes 답을 돌린다 | 기본 대화에 `ASSISTANT` 답 하나, `MORNING_BRIEFING` 한 건(글은 정한 글, 갈 곳은 기본 대화) | H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ12 | 06:00 으로 바꾼 사용자, `[SILENT]` 답, 연결 없는 사용자 | 같은 테스트 | 06:00 은 대화에만 남고 알림 없음. `[SILENT]` 는 메시지와 알림 없음. 연결 없음은 Hermes 를 부르지 않고 `NO_CONNECTIONS` | H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ12 | 브리핑 트리 | `BriefingDelegationTest`, `EventToolGuard` 테스트, 쓰기 경계 계약 테스트 | 판정 plugin 이 있는 전문 에이전트에게만 맡김. 맡은 실행의 셸·브라우저 도구가 막힘. 플러그인 쓰기는 승인 카드, `DESTRUCTIVE` 는 거절. 다른 살펴보기 트리는 지금처럼 `CHECK_TARGET` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 바깥 도구를 쓰지 않은 브리핑 뒤, 메일을 읽은 브리핑 뒤의 기본 대화 | 사람이 「내 생일은 3월 2일이야, 기억해」 를 보내고 `memory_remember` 를 부른다 | 앞은 바로 저장, 뒤는 제안 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 배포한 운영, 사람 계정의 브리핑 시각을 가까운 시각으로 바꿈 | 그 시각을 기다려 기본 대화와 휴대폰 푸시를 보고 푸시를 누른다 | 기본 대화에 브리핑 답, 휴대폰에 「오늘 아침 브리핑이 도착했어요」, 누르면 기본 대화가 열림 | 운영 배포 뒤 실제 휴대폰 | 코디네이터 | 배포 | PR 뒤 |
