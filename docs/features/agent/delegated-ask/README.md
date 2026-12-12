# 맡은 에이전트의 질문 카드

상태: 구현됨

covers: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedAskAnswers.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/AskContent.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpAskTool.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/WaitingAsksInstructions.java`, `backend/core/src/main/resources/quality/bundles/delegated-ask.json`, `web/src/lib/delegated-ask.ts`, `web/src/components/chat/delegated-ask-card.tsx`, `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts`

비서가 맡긴 일을 하던 에이전트가 확실하지 않은 것을 만나면, 결과 글로 비서에게 돌려주는 대신 왜 묻는지와 선택지, 권장을 갖춘 질문 카드를 그 일의 카드 안에 올리고, 사람이 고른 답을 받아 같은 일을 이어 가는 기능이다.
사람이 직접 맡긴 일의 답은 작업 선호로 기억해 다음 같은 종류의 질문에서 권장으로 고를 수 있다.
[맡긴 일의 계획과 진행](../delegated-work/README.md) 의 첫 갈래인 중간 질문을 상세화한다. 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md), 장기 결정은 [ADR-20261205 / delegated-ask](../../../../backend/docs/adr/ADR-20261205-delegated-ask.md) 가 갖는다.
흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

## 지금 동작하는 것

하위 작업으로 맡긴 일(대화에서 맡긴 일, `/` 목록에서 스킬을 골라 맡긴 일, 그 안에서 다시 맡긴 실행)은 질문 카드로 묻는다. 예약 작업과 아침 브리핑에서 맡긴 실행도 물을 때 별도 일을 만든다. 카드에 답하면 그 일을 이어 가고, 끝난 결과는 따로 전한다. 묻는 범위와 묻기, 저장과 멈춤, 답으로 이어 가기는 [흐름 문서](flow.md) 에 있다.

처음 볼 곳은 이렇다.

- 묻는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpAskTool.java`
- 질문 저장과 상태: `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java`
- 답 받기와 이어 가기: `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedAskAnswers.java`
- 질문 카드 화면: `web/src/components/chat/delegated-ask-card.tsx`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.

## 남은 일

설계의 다섯 PR 은 모두 머지됐다. 남은 확인은 모두 품질 묶음 `delegated-ask` 의 문항이 맡고, 사람 계정으로 할 확인은 없다. 아래 두 문항은 운영 결과가 아직 없어 다음 묶음 평가에서 확인하고 그 결과를 기능 완료 증거로 남긴다.

- 질문 카드 답을 기억해 다음 같은 종류의 질문에서 권장으로 고르는지: 맡길 때 그 기억을 정해진 조건이 아니라 권장 후보로 넘기게 고쳤다(#1626). 문항 `card-answer-becomes-recommendation` 이 본다.
- 질문 카드에 답하면 같은 일이 이어지는지: 문항 `answer-continues-same-work` 가 권장 아닌 선택지를 화면과 같은 서비스로 골라, 같은 일의 하위 작업이 다시 돌아 끝나고 새 일을 맡기지 않는지 본다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).
