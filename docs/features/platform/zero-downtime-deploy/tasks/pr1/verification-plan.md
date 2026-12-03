# 무중단 배포 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 운영 토큰을 넣은 테스트 설정, 사용자 한 명과 대화 하나 | 받지 않기를 켠 뒤 메시지 보내기, 대기 글 지금 보내기, 승인 거절, 관리자 평가 시작을 부르고, 같은 때 중지를 부른다(`DeployIntakeApiTest`) | 막는 요청은 409 `SERVICE_UPDATING` 이고 메시지 줄, 대기 줄, 실행 줄, 승인 상태가 그대로다. 중지는 평소 응답이다. `OpensRunCoverageTest` 가 표의 메서드에만 annotation 이 있음을 본다 | Spring Boot 테스트(H2), CI 의 MySQL job | worker | 없음 | PR 전 |
| REQ1 | 409 `SERVICE_UPDATING` 을 돌려주는 가짜 응답 | 보내기 hook 과 control-plane 연결 거절 테스트를 돌린다 | 글과 사진이 입력창에 남고 대기 메시지로 넣지 않는다. 연결 거절은 409 `SERVICE_UPDATING` 이 된다 | node 테스트 | worker | 없음 | PR 전 |
| REQ2 | QUEUED 예약 발화 줄 | 받지 않는 동안 `TaskRunStarter.startQueued` 를 부르고, 푼 뒤 다시 부른다 | 받지 않는 동안 시작하지 않고 줄은 QUEUED 다. 푼 뒤 시작한다 | Spring Boot 테스트 | worker | 없음 | PR 전 |
| REQ3 | RUNNING 실행 줄, EXECUTING 승인 줄, PENDING 승인 줄 | 조회 요청을 부른다 | 종류별 수와 `WAITING` 이다. PENDING 만 있으면 `DRAINED` 다 | Spring Boot 테스트 | worker | 없음 | PR 전 |
| REQ4 | 전하지 않은 위임 결과가 있는 대화 | 기다리는 중에 `tryNext` 를 부르고, `DRAINED` 뒤에 부르고, 푼다 | 기다리는 중에는 turn 이 열리고, `DRAINED` 뒤에는 열리지 않다가 풀림 사건 뒤 열린다 | Spring Boot 테스트 | worker | 없음 | PR 전 |
| REQ5 | 고정 시계 | 켠 뒤 3분을 넘겨 조회와 일정을 부른다 | `ABORTED` 로 닫히고 새 요청을 받는다. `DRAINED` 인 줄은 3분이 지나도 `DRAINED` 다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ7 | 열린 줄이 있는 DB | 메모리 사본을 비우고 다시 읽어 상태를 보고, `drained_at` 뒤 15분을 넘겨 일정을 부른다 | 다시 읽어도 거절하고, 15분 뒤 저절로 풀리며 관리자 알림 줄이 생긴다 | Spring Boot 테스트 | worker | 없음 | PR 전 |
| REQ8 | 실제 포트를 여는 context | 열린 SSE 가 있을 때 SSE 종료 lifecycle 을 멈추고, 정상 종료 설정을 확인한다 | 등록된 emitter 가 모두 끝나고, 서버 설정이 정상 종료다 | Spring Boot 테스트 | worker | 없음 | PR 전 |
