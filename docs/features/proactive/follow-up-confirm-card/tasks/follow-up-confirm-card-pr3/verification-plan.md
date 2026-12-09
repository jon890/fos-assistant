# 끝내기 도구의 카드 연결 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1, REQ3 | 챙기는 할 일 하나, 웹 도구를 쓴 사람 메시지 루트 실행 | `McpFollowUpDirectToolTest` 의 카드 사례로 `follow_up_done` 을 부른다 | 결과 `confirm`, 오류 아님, 끝냈다고 하지 않는 글, 할 일 `OPEN`, 카드 사건 한 줄 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 같은 글이 든 할 일 둘, 받아들이지 않은 제안 | 카드 실행과 바로 끝냄 실행에서 각각 부른다 | 여럿은 `ambiguous`, 제안은 `not_accepted`, 카드 사건 없음, 상태 그대로 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 바깥 글을 읽은 대화의 맡긴 실행, 살펴보기 트리, 예약 작업 실행, 점검 목적 대화 | `McpFollowUpDirectToolTest` 의 `otherRunsKeepBehaviorAfterOutsideText`, `checkConversationNeitherFinishesNorCards` | 맡긴 실행, 살펴보기, 점검 대화는 `not_directed`, 예약 작업은 `done`, 카드 사건 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 카드 실행 | 같은 할 일을 다음 답에서 다시 부르고, 한 답에서 서로 다른 할 일을 상한보다 많이 부른다 | 두 번째는 `confirm_exists` 이고 사건이 늘지 않는다. 넘은 호출은 `too_many` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 없음 | 카드 결과 글과 `tools/list` 의 `follow_up_done` 설명을 읽는다 | `work_tree_list`, `finished` 문장이 있고 작업 보드 구역 안내는 바뀌지 않았다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 이 기능 묶음 파일 | `EvalBundlesTest` 를 돌린다 | 묶음이 읽히고 기대 값이 설계와 같다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ9 | 배포된 서비스 | 관리자 품질 화면에서 `follow-up-confirm-card` 와 `work-tree` 묶음을 돌린다 | 두 묶음 통과, 예시 주소가 실제로 읽힌다 | 운영 평가 사용자 | 코디네이터 | 배포 | PR 뒤 |
| REQ1, REQ12 | 배포된 서비스 | 사람 계정으로 웹 글을 읽은 뒤 끝내기, 카드 끝냄, "끝났지?" 를 한 번 왕복한다 | 카드가 보이고 누른 뒤 완료 열 확인으로 끝났다고 답한다 | 운영 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
