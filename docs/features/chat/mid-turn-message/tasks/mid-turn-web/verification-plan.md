# 답 중 보낸 글의 의도 판단 화면 PR 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1, REQ3 | 판단 상태마다의 대기 글 | `web/test/unit/queued-bubbles.test.ts`, `pending-queue-visibility.test.ts` | `JUDGING` 과 `steering` 은 "확인하는 중" 이고 취소 불가, `LATER` 는 "답이 끝나면 할게요", 멈추는 글은 "멈췄어요", 판단 중이거나 넣는 중인 글이 있으면 답이 끝났어도 입력창 글이 대기 경로로 간다 | Node 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 테스트 사용자에게 기능을 켜고 끼운 글을 받는 실행을 붙잡음 | `web/test/browser/chat-steer.spec.ts` 방향 바꾸기 사례 | 답 위 말풍선에 "지금 답에 반영할게요", 대기 말풍선과 입력창 위 상자 없음, 새로 고쳐도 같은 자리 | 로컬 브라우저(데스크톱, 모바일) | worker | 없음 | PR 전 |
| REQ3 | 같은 준비, 표식 없는 글 | `chat-steer.spec.ts` 지금 반영 사례와 답이 먼저 끝나는 사례 | "답이 끝나면 할게요" 와 "지금 반영", 누르면 답 위 "지금 답에 반영할게요". 누르기 전에 답이 끝나면 단추가 사라지고 글은 다음 차례 질문이 된다 | 로컬 브라우저 | worker | 없음 | PR 전 |
| REQ4 | 같은 준비, 순수 중지 표식 | `chat-steer.spec.ts` 중지 사례 | 답이 멈추고 그 아래 "멈췄어요" 말풍선, "답을 받지 못했어요" 없음, 새로 고쳐도 같은 순서 | 로컬 브라우저 | worker | 없음 | PR 전 |
| REQ4, REQ8 | 같은 준비, 이어서 할 요청이 있는 중지 표식 | `chat-steer.spec.ts` 중지와 이어서 할 요청 사례 | 답이 멈추고 그 글로 다음 차례가 열리며 그 말풍선 아래 "멈췄어요", 새로 고쳐도 같다 | 로컬 브라우저 | worker | 없음 | PR 전 |
| REQ6, REQ8 | 조각 `line` 과 새 steer 상태 값 | `steer.test.ts`, `queued-bubbles.test.ts` | 조각마다 "답이 끝나서 이어서 할게요" 나 "멈췄어요", 새 상태 글, 답보다 늦게 저장된 "멈췄어요" 는 실시간에도 답 아래 | Node 단위 테스트 | worker | 없음 | PR 전 |
| REQ9 | `INTENT_JUDGED` 사건이 있는 판단 노드 | `web/test/unit/intent-judgment.test.ts`, `activity-state.test.ts` | "판단: …" 한 줄과 실패 사유, 대화의 작업 과정에는 없음 | Node 단위 테스트 | worker | 없음 | PR 전 |
| REQ10 | 기능 꺼짐(기본) | `chat-queue.spec.ts`, `ask-card.spec.ts`, `open-ask-cards.spec.ts` | 지금 대기열과 카드 답 대기 말풍선 테스트가 그대로 통과 | 로컬 브라우저(데스크톱, 모바일) | worker | 없음 | PR 전 |
