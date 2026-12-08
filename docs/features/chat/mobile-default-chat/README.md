# 휴대폰의 기본 대화와 맡긴 일 카드

상태: 구현됨

휴대폰에서 비서와의 대화방 하나로 일을 맡기고, 오래 걸리거나 확인이 필요한 일은 맡긴 일 카드로 다시 찾는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)이 갖고, 남은 일은 맨 아래 "뒤에 할 것" 에 모은다.

covers: `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java`, `web/src/components/chat/use-conversation-handoffs.tsx`, `web/src/components/chat/use-conversation-todo.tsx`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java`, `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskStop.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionProgress.java`, `web/src/components/chat/task-card.tsx`, `web/src/components/chat/task-card-menu.tsx`

맡긴 일 카드와 넘기기 카드가 생기고 닫히는 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

## 뒤에 할 것

스펙의 세 PR 이 남긴 것을 여기 한곳에 모은다.

- 배포 뒤 휴대폰에서 실제 Hermes 와 왕복해 본다. 쇼핑 로그인을 기다리는 동안 다른 질문을 보내도 카드가 남는지, 입력창으로 「로그인했어」 를 보내면 그 카드와 남긴 탭이 닫히는지, 카드와 위 막대 한 줄(「맡긴 일 1건 진행 중」, 「확인할 일 1건」)로 그 일을 다시 찾는지, 카드 한 줄이 중간 안내로 바뀌고 대화에 새 줄이 생기지 않는지 본다(AGENTS.md 「Hermes 연동을 바꿨으면 배포 뒤 왕복시켜 본다」)
- 입력창으로 이어 간 turn 을 찾을 때 넘기기를 닫은 호출에 가장 가까운 호출을 고른다. 지금은 넘기기 뒤 처음 판정된 같은 플러그인 호출을 쓴다([설계](design.md) 의 「실패와 일관성」)
- 이어 갈 수 없어 「실패했어요」 로 접힌 카드 안에 결제를 기다리는(`WAITING`) 승인 카드를 그릴지 정한다. 그때 승인 줄이 `WAITING` 으로 남는 한계도 함께 본다([설계](design.md) 의 「실패와 일관성」 의 「기다리는 승인의 「다 했어요」 가 이어 갈 수 없을 때」)
- 같은 플러그인의 넘기기 알림 둘이 순서가 뒤바뀌어 오면 더 새 카드를 닫을 수 있다. 드물고 다음 넘기기가 다시 열어 PR1 이 받아들였다
- 결과를 모르는(`UNKNOWN`) 승인에 맞는 승인 카드 문구를 쓴다. 지금은 다른 승인과 같은 "승인을 기다려요" 다
- 긴 대화에서 카드 조회가 읽는 실행 범위에 하한을 둔다
