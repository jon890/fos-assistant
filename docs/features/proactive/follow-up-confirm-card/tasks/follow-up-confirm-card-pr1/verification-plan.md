# 확인 카드 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 기본 대화에 `ASK` 카드 하나 | 할 일 끝냄 API 를 부르고 카드 목록과 완료한 일 API 를 읽는다. 다른 카드에는 그대로 둠 API 를 부른다 | 앞 카드는 `DONE`, 완료한 일에 누른 날로 있다. 뒤 카드는 `KEPT` 이고 할 일은 `OPEN` | H2 통합 테스트 `FollowUpConfirmCardsTest` | worker | 없음 | PR 전 |
| REQ4 | `ASK` 카드 하나 | 할 일 제목과 기한을 고친 뒤 카드 목록을 읽는다 | 카드의 `title`, `dueAt` 이 고친 값이다 | H2 통합 테스트 `FollowUpConfirmCardsTest` | worker | 없음 | PR 전 |
| REQ5 | 카드 상태 표의 다섯 줄 | 할 일을 끝내거나 그만두거나 지우고, 그대로 둠 뒤 그만둔다 | `DONE`, `DROPPED`, `KEPT`, `ASK`, `MISSING` 이 표대로 나온다 | H2 통합 테스트 `FollowUpConfirmCardsTest` | worker | 없음 | PR 전 |
| REQ10 | 한 실행에 상한 수만큼 카드 | 같은 답의 같은 할 일, 다른 답의 같은 할 일, 상한 넘는 할 일, 나란한 호출로 show 를 부른다 | `EXISTS`, `EXISTS`, `TOO_MANY` 이고 나란한 호출에서도 상한을 넘지 않는다 | H2 통합 테스트 `FollowUpConfirmCardsTest` | worker | 없음 | PR 전 |
| REQ11 | `ASK` 카드 하나 | 할 일 목록 API 를 카드 전후로 읽는다 | 응답이 같다 | H2 통합 테스트 `FollowUpConfirmCardsTest` | worker | 없음 | PR 전 |
