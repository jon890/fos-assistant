# 맡은 에이전트의 질문 카드

상태: 일부 구현

covers: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedAskAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/AskContent.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java`, `web/src/lib/delegated-ask.ts`, `web/src/components/chat/delegated-ask-card.tsx`, `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts`

비서가 맡긴 일을 하던 에이전트가 확실하지 않은 것을 만나면, 결과 글로 비서에게 돌려주는 대신 왜 묻는지와 선택지, 권장을 갖춘 질문 카드를 그 일의 카드 안에 올리고, 사람이 고른 답을 받아 같은 일을 이어 가는 기능이다.
사람의 답은 작업 선호로 기억해 다음 같은 종류의 질문에서 권장으로 미리 골라 둔다.
[맡긴 일의 계획과 진행](../delegated-work/README.md) 의 첫 갈래인 중간 질문을 상세화한다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md), 장기 결정은 [ADR-20261205 / delegated-ask](../../../../backend/docs/adr/ADR-20261205-delegated-ask.md) 가 갖는다.

## 지금 동작하는 것

Control Plane 의 저장과 이어 가기, 답 API, 일 카드 안의 질문 카드 화면까지 들어갔다. 질문을 올리는 도구(`ask_user`)가 아직 없어 질문이 생기지 않으므로 사람에게 보이는 동작은 아직 없다.

- 질문은 물은 실행 줄의 칸(`agent_execution.ask_text` 등)에 사용자 데이터 key 로 암호화해 둔다. 저장하는 트랜잭션에서 질문 알림(`DELEGATED_QUESTION`)을 한 번 만든다. 그 알림은 대화에 알림 줄로 남기지 않는다.
- 하위 작업의 실행(자신과 손자) 가운데 열린 질문이 있으면 실행이 끝날 때 그 하위 작업은 넘기기, 승인과 같이 멈춘다(`PAUSED`). 하위 작업이 하나인 일도 열린 질문이 있으면 곧바로 카드가 된다.
- 답 API(`POST /api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer`)는 답을 한 번만 적고 알림을 읽음으로 바꾼 뒤 다시 실행을 청한다. 다시 실행의 입력은 고른 답을 적은 글이고 대화에 메시지를 남기지 않는다. 이미 답했으면 `ASK_ALREADY_ANSWERED`, 줄이 끝났거나 그만뒀으면 `ASK_CLOSED` 다.
- 질문의 상태(열림, 답함, 닫힘)는 답한 시각과 하위 작업 상태로 계산한다. 줄을 그만두거나 실패하면 열린 질문은 닫힘이고 알림이 읽음이 된다. `replaces` 로 고쳐 다시 줄 세운 줄의 옛 질문도 닫힌다.
- 카드 응답(`GET .../tasks`)의 일 카드와 줄에 `asks` 가 있고, 열린 질문이 있는 줄은 확인 필요다.
- 손자(하위 작업 안에서 다시 맡긴 실행)의 질문은 답을 받으면 손자 session 부터 이어 간다. 다음 시도가 답한 순서대로 손자를 하나씩 이어 가고, 남은 손자가 없으면 하위 작업 자신이 "맡긴 실행(<에이전트 이름>)이 답을 받아 이어 간 결과" 를 입력으로 받아 이어 간다. 손자 이어 가기가 실패하면 그 실패를 입력으로 받는다. 한 줄에 질문이 여럿이면 모두 답해야 다시 돈다.
- 화면은 카드 응답의 `asks` 를 일 카드 안에 질문 카드로 그린다. 하위 작업이 둘 이상인 일은 그 줄 안에, 하나인 일은 카드 안에 두고, 어느 쪽이든 그때까지의 결과 보고 아래, 넘기기와 로그인, 승인 카드 위다(큰 작업 카드 스펙 DECISION42). 손자의 질문은 위에 "<에이전트 이름>의 질문" 이름표가 있다. 질문마다 위에 왜 묻는지 한 줄이 있고, 권장 선택지가 미리 골라져 그 바로 아래에 추천 이유가 보인다. 여러 개 고르는 질문은 권장 조합이 골라진다. 선택지가 없으면 직접 입력 칸만 있다.
- 보내면 대화에 메시지를 남기지 않고 웹 라우트를 거쳐 답 API 를 부르고, 성공이든 이미 답했거나 끝난 일이든 카드를 다시 읽는다. 답한 카드는 "답했어요" 와 고른 답을 보이고 누를 수 없다. 닫힌 카드는 흐려지고 그만둔 일이면 "그만둔 일이에요", 그 밖은 "끝나지 못한 일이에요" 를 보인다. 비서 카드와 달리 하루가 지나도 닫히지 않는다.
- 이어 쓸 수 없는 대화에서도 그만두기처럼 답할 수 있다. 답이 메시지로 나가지 않고, 답하지 못하면 그 일이 끝없이 멈춰 있기 때문이다.
- 큰 작업 카드는 끝나면 줄 목록을 접는다. 마지막 확인 필요 줄을 그만둬 일이 끝나면 그 줄의 닫힌 질문 카드도 "작업 목록 보기" 를 펼쳐야 보인다. 끝난 큰 작업 카드는 줄마다의 모습보다 결과 요약을 먼저 보인다는 큰 작업 카드의 접는 규칙을 따른 것이다. 하위 작업이 하나인 일 카드는 접혀도 질문 카드를 보인다.
