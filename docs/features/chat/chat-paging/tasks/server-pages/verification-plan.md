# 대화 기록 나눠 받기 서버 PR 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 알림 줄과 말풍선이 섞인 40줄 대화 | `MessagePageApiTest` 의 최근 30개 사례를 돌리고 응답 `messages` 를 센다 | 단위 30개가 번호 오름차순으로 오고 `hasOlder` 참, `hasNewer` 거짓. 맨 앞이 질문이면 정확히 30개 | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ1 | 30개 경계가 답에 걸린 대화, 경계가 조용한 예약 묶음의 지시와 답에 걸린 대화 | `MessagePageApiTest` 의 경계 사례 | 그 묶음의 질문까지 오고, 예약 묶음은 시작 알림 줄부터 온다. 더 온 줄은 30개에 세지 않는다 | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 70줄 대화 | `before=<받은 가장 오래된 번호>` 를 `hasOlder` 가 거짓이 될 때까지 되풀이 | 겹치는 번호가 없고 모두 합치면 전체 이력과 같다. 마지막 응답의 `hasOlder` 가 거짓 | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 경계에 걸친 답의 버전 사슬 | 최근 30개를 받는다 | 사슬의 앞 버전이 모두 같은 응답에 오고 30개에 세지 않는다 | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 다른 사용자의 대화, 다른 대화의 메시지 번호와 실행 번호 | 커서로 다른 대화의 번호, 남의 대화 경로, 인자 둘을 준다 | 각각 `MESSAGE_NOT_FOUND`(404), `CONVERSATION_NOT_FOUND`(404), `VALIDATION_FAILED`(400) | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 첨부와 전달 상태가 있는 앞선 줄 | 최근 30개 조회에서 범위 밖 줄의 부가 정보 조회 인자를 확인한다 | 부가 정보 조회가 이번 줄 번호만 받는다(저장소 메서드 인자 검사) | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 두 대화의 답 실행이 기억을 읽은 기록 | `GET .../memory-uses?executionIds=` 에 다른 대화 실행을 섞는다 | 그 대화 실행의 항목만 온다 | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 같은 대화 | 인자 없는 옛 `GET .../messages` 를 부른다 | 지금처럼 배열 하나로 전체 이력이 온다(기존 테스트 통과) | backend H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ2 | 새 단위 질의 | `RepositoryQueryMysqlTest` | 새 저장소 메서드가 MySQL 에서 실행된다 | MySQL 테스트 컨테이너 | worker | 없음 | PR 전 |
