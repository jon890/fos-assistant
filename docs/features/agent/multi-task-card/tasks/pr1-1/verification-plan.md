# 큰 작업 카드 PR1-1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 한 사용자에 일 둘(하위 작업 넷과 둘), 대역 Hermes 가 답을 붙잡음, 사용자 한도 5 | 두 일을 저장하고 차례 정하기를 부른 뒤 하나를 풀어 끝낸다(`SubtaskSchedulerTest`) | `RUNNING` 넷, `WAITING` 둘. 하나가 끝나면 먼저 저장한 대기 줄이 시작한다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 하위 작업 넷이 돈다 | 사람이 대화에 글을 보낸다 | 거절되지 않고 답이 온다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 하위 작업 셋과 그 손자 하나가 돈다, 넷째 대기 | 차례 정하기를 부르고 사람이 글을 보낸다 | 넷째는 `WAITING` 으로 남고 사람 turn 은 받아들여진다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 하위 작업 넷이 돈다 | 그 가운데 하나의 실행이 손자를 맡긴다 | `BUSY` 로 거절된다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | `max-concurrent-children` 2, 하위 작업 둘이 돈다 | 하나의 실행이 손자를 맡긴다 | `TOO_MANY_CHILDREN` 이 아니고 시작한다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 사용자 한도가 다른 실행으로 찼다, 또는 대역 Hermes 가 429 를 준다 | 차례 정하기를 부른다 | 하위 작업은 `FAILED` 가 아니라 `WAITING`, `resumed_at` 이 적힌다. 자리가 나고 다시 부르면 시작한다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 앞 줄이 실패하는 일, 4자리가 다른 일로 찼다 | 앞 줄 실행을 실패로 끝낸다 | 뒤 줄이 바로 `SKIPPED`, 일의 `work_finished_at` 이 적힌다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
| REQ3 | 다시 줄 선 줄과 먼저 맡긴 줄 | 순서 함수를 부른다(`SubtaskOrderTest`) | 다시 줄 선 줄이 먼저다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ4 | 두 조회와 그 뒤의 가계부 넣기 일 | 저장하고 차례 정하기를 부른 뒤 두 조회를 끝낸다(`SubtaskChainTest`) | 두 조회가 끝나기 전 가계부 줄은 `WAITING` 이고 실행이 없다. 끝나면 시작하고 대역 Hermes 가 받은 입력에 두 결과가 `<external-data>` 안에 있다. 그 사이 대화 메시지 수가 그대로다 | H2 통합 테스트, 대역 Hermes | worker | 없음 | PR 전 |
