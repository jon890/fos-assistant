# 맡은 에이전트의 질문 카드

상태: 일부 구현

covers: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedAskAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/AskContent.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpAskTool.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/WaitingAsksInstructions.java`, `backend/core/src/main/resources/quality/bundles/delegated-ask.json`, `web/src/lib/delegated-ask.ts`, `web/src/components/chat/delegated-ask-card.tsx`, `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts`

비서가 맡긴 일을 하던 에이전트가 확실하지 않은 것을 만나면, 결과 글로 비서에게 돌려주는 대신 왜 묻는지와 선택지, 권장을 갖춘 질문 카드를 그 일의 카드 안에 올리고, 사람이 고른 답을 받아 같은 일을 이어 가는 기능이다.
사람의 답은 작업 선호로 기억해 다음 같은 종류의 질문에서 권장으로 미리 골라 둔다.
[맡긴 일의 계획과 진행](../delegated-work/README.md) 의 첫 갈래인 중간 질문을 상세화한다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md), 장기 결정은 [ADR-20261205 / delegated-ask](../../../../backend/docs/adr/ADR-20261205-delegated-ask.md) 가 갖는다.

## 지금 동작하는 것

하위 작업으로 맡긴 일(대화에서 맡긴 일, `/` 목록에서 스킬을 골라 맡긴 일, 그 안에서 다시 맡긴 실행)은 질문 카드로 묻는다. 예약 작업 turn, 예약 작업의 스킬 맡기기, 아침 브리핑처럼 일을 만들지 않는 맡기기는 아직 묻지 못하고 물을 것을 결과 글에 적는다. 그 맡기기를 일로 올리는 것은 설계의 PR5 다.

- 맡겨서 도는 실행의 지시 끝에 "사람에게 물어야 할 것을 결과 글에 쓰지 않고 `ask_user` 로 묻는다" 가 붙는다. 비서 대화 turn 의 `<ask>` 안내는 그대로다.
- `ask_user` 는 질문마다 왜 묻는지 한 줄(`why`)을, 선택지가 있는 질문에는 권장(`recommended`)과 그 이유(`reason`)를 받는다. 빠지거나 상한을 넘으면 저장하지 않고 고칠 칸을 적어 거절해 맡은 에이전트가 붙여 다시 부른다. 하위 작업 번호가 없는 실행, 내장 하위 에이전트, 그만두는 중이거나 끝난 일, 이미 물은 실행, 맡긴 실행이 아직 도는 실행은 거절한다. 판정은 사용자 잠금 안에서 질문 저장, 알림과 함께 한다. 인자와 결과는 실행 기록에 남지 않는다.
- 도구 설명이 묻는 기준을 담는다. 확실하지 않으면 묻고, 묻기 전에 개인 맥락 주제 문서를 읽고, 질문 카드 답에서 넓혀 남긴 선호는 물으며 권장으로 고르고 이유에 기억에서 왔다고 쓰며, 사람이 직접 말해 둔 선호는 묻지 않고 따른다. 비밀값은 묻지 않는다.
- 비서가 맡긴 답을 쓰며 일을 기다리는 중에 맡은 에이전트가 질문을 올리면 기다림이 바로 풀리고, 비서는 질문을 되풀이하지 않고 카드에서 골라 달라는 한 줄로 답을 끝낸다. `agent_status` 는 질문을 올린 실행의 결과 글 대신 "질문 대기", "답을 받아 이어 가는 중", "끝남" 과 부른 쪽에 맞는 안내를 주고, 일 목록의 줄마다 답을 기다리는 질문의 이름을 감싸서 보인다.
- 비서의 대화 turn 지시에 그 대화에서 답을 기다리는 질문 목록이 맡은 에이전트가 쓴 글로 감싸여 들어간다. 입력창 글이 그 답이면 카드에서 골라 달라고 하고, 일의 범위를 바꾸는 말이면 고쳐 맡긴다. 비서가 답을 넘기는 도구는 없다.
- 하위 작업의 승인한 동작이 실패했거나 결과를 모르면, 같은 동작을 바로 다시 시도하지 않고 다른 방법이나 다시 할지를 질문 카드로 물을 수 있다. 거절과 만료 뒤에는 지금처럼 묻지 않고 마무리한다.
- 블로그 문체 스킬은 정리한 문체를 보이고 질문 카드로 기억할지 묻는다. 기억하기를 고르면 같은 Hermes 세션에서 이어 가며 카드에 보인 문체를 저장한다. 길게 정리한 문체는 완료 결과에 둔다.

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
