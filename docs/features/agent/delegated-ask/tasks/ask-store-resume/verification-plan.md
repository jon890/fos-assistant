# 질문 저장과 이어 가기 인수 검증 계획

질문을 만드는 도구는 PR4 가 켠다. 이 PR 의 사례는 테스트가 `DelegatedAsks.open` 으로 질문을 만든다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 하위 작업 하나인 일, 실행 중에 그 실행 줄에 질문을 연다 | 실행을 끝내고 답 API 로 답한 뒤 가짜 Hermes 가 받은 입력과 대화 메시지 수를 본다(`DelegatedAskResumeTest`) | 줄이 `PAUSED` 가 됐다가 답 뒤 같은 session 으로 다시 돌아 `SUCCEEDED`. 두 번째 입력에 답 줄(`<header>: <답>`)이 있고 대화 메시지 수는 그대로. 질문 알림은 읽음 | H2 통합 테스트, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ4 | 실행이 도는 동안 답한다 | 실행을 끝낸다(`DelegatedAskResumeTest`) | 멈추지 않고 바로 다시 실행해 답 줄을 받는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 답한 질문에 다시 답한다 | 답 API 를 두 번 부른다(`DelegatedAskResumeTest`) | 두 번째는 409 와 "이미 답했어요" | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 질문을 기다리며 멈춘 줄 | 줄 그만두기 뒤 카드 응답과 답 API 를 본다(`DelegatedAskResumeTest`) | 질문 상태 `CLOSED`, `closedReason` `STOPPED`, 답 API 409. 알림은 읽음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 질문을 연 실행이 실패한다 | 카드 응답을 본다(`DelegatedAskResumeTest`) | 질문 상태 `CLOSED`, `closedReason` `ENDED` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ6 | 하위 작업 하나인 일, 30초 전 | 질문을 연 뒤 카드 응답을 본다(`DelegatedAskResumeTest`) | 카드가 바로 나오고 줄과 카드가 확인 필요(`NEEDS_ACTION`), `asks` 에 질문이 있다 | H2 통합 테스트 | worker | 없음 | PR 전 |
