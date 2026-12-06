# 맡은 에이전트의 질문 카드

상태: 일부 구현

covers: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedAskAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/AskContent.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java`

비서가 맡긴 일을 하던 에이전트가 확실하지 않은 것을 만나면, 결과 글로 비서에게 돌려주는 대신 왜 묻는지와 선택지, 권장을 갖춘 질문 카드를 그 일의 카드 안에 올리고, 사람이 고른 답을 받아 같은 일을 이어 가는 기능이다.
사람의 답은 작업 선호로 기억해 다음 같은 종류의 질문에서 권장으로 미리 골라 둔다.
[맡긴 일의 계획과 진행](../delegated-work/README.md) 의 첫 갈래인 중간 질문을 상세화한다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md), 장기 결정은 [ADR-20261205 / delegated-ask](../../../../backend/docs/adr/ADR-20261205-delegated-ask.md) 가 갖는다.

## 지금 동작하는 것

Control Plane 의 저장과 이어 가기, 답 API 까지 들어갔다. 질문을 올리는 도구(`ask_user`)와 질문 카드 화면은 아직 없어서 사람에게 보이는 동작은 아직 없다.

- 질문은 물은 실행 줄의 칸(`agent_execution.ask_text` 등)에 사용자 데이터 key 로 암호화해 둔다. 저장하는 트랜잭션에서 질문 알림(`DELEGATED_QUESTION`)을 한 번 만든다. 그 알림은 대화에 알림 줄로 남기지 않는다.
- 하위 작업의 실행(자신과 손자) 가운데 열린 질문이 있으면 실행이 끝날 때 그 하위 작업은 넘기기, 승인과 같이 멈춘다(`PAUSED`). 하위 작업이 하나인 일도 열린 질문이 있으면 곧바로 카드가 된다.
- 답 API(`POST /api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer`)는 답을 한 번만 적고 알림을 읽음으로 바꾼 뒤 다시 실행을 청한다. 다시 실행의 입력은 고른 답을 적은 글이고 대화에 메시지를 남기지 않는다. 이미 답했으면 `ASK_ALREADY_ANSWERED`, 줄이 끝났거나 그만뒀으면 `ASK_CLOSED` 다.
- 질문의 상태(열림, 답함, 닫힘)는 답한 시각과 하위 작업 상태로 계산한다. 줄을 그만두거나 실패하면 열린 질문은 닫힘이고 알림이 읽음이 된다. `replaces` 로 고쳐 다시 줄 세운 줄의 옛 질문도 닫힌다.
- 카드 응답(`GET .../tasks`)의 일 카드와 줄에 `asks` 가 있고, 열린 질문이 있는 줄은 확인 필요다.
- 손자(하위 작업 안에서 다시 맡긴 실행)의 질문은 답을 받으면 손자 session 부터 이어 간다. 다음 시도가 답한 순서대로 손자를 하나씩 이어 가고, 남은 손자가 없으면 하위 작업 자신이 "맡긴 실행(<에이전트 이름>)이 답을 받아 이어 간 결과" 를 입력으로 받아 이어 간다. 손자 이어 가기가 실패하면 그 실패를 입력으로 받는다. 한 줄에 질문이 여럿이면 모두 답해야 다시 돈다.
