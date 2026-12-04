# 휴대폰의 기본 대화와 맡긴 일 카드

상태: 구현됨

휴대폰에서 비서와의 대화방 하나로 일을 맡기고, 오래 걸리거나 확인이 필요한 일은 맡긴 일 카드로 다시 찾는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)이 갖고, 이 파일은 지금 동작하는 것을 적고, 남은 일은 맨 아래 「뒤에 할 것」 에 모은다.

covers: `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java`, `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java`, `web/src/components/chat/use-conversation-handoffs.tsx`, `web/src/components/chat/todo-panel.tsx`, `web/src/components/chat/use-conversation-todo.tsx`, `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java`, `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskStop.java`, `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionProgress.java`, `web/src/components/chat/task-card.tsx`, `web/src/components/chat/task-card-menu.tsx`

## 요구

스펙의 PR1(넘기기를 그 카드로만 닫기), PR2(맡긴 일 카드와 「맡긴 일 N건」, 위쪽 안내), PR3(카드의 갱신 문구)를 모두 구현했다. 그 가운데 입력창 위 「맡긴 일 N건」 과 위쪽 「확인할 일 N건」 안내는 [기본 대화 하나 스펙](../single-chat-ui/spec.md) DECISION45 가 위 막대의 한 줄로 바꿨고, 대화 목록과 새 대화 화면(스펙 DECISION7)은 같은 스펙의 DECISION1 이 없앴다. 그 밖의 지금 동작은 [에이전트 팀](../../agent/agent-team/README.md) 의 「대화방」, [사용자 브라우저](../../browser/user-browser/README.md) 의 「대화 위 화면」, [지금 화면과 알림, 할 일](../../proactive/attention/README.md) 이 갖는다.

### 넘기기 카드가 닫히는 때

로그인, 보안 확인 같은 넘기기 카드는 같은 대화에서 다른 질문을 보내거나 화면을 새로 고쳐도 남는다. 시간이 지나도 저절로 닫히지 않는다.

| 닫히는 때 | 그 뒤 |
| --- | --- |
| "다 했어요"(결제는 "결제했어요") | 그 카드만 닫히고 이어 가는 글이 한 번만 간다. 글은 `[네이버 쇼핑]` 처럼 그 카드의 사이트 이름으로 시작하고 "다른 일은 그대로 두세요." 로 끝난다. 남긴 탭이 없어졌거나 연결이 끊겼으면 글을 보내지 않고 대화에 "다시 맡겨 주세요" 알림 줄이 남는다 |
| "그만할래요"(결제는 "사지 않을래요") | 그 카드만 닫히고 비서에게 글을 보내지 않는다. 대화에 "네이버 쇼핑 일은 그만뒀어요. 다른 일은 그대로 이어 가요." 같은 알림 줄이 남는다. 그만두는 글을 보내면 비서가 대화의 다른 일을 멈출 수 있어서다(2026-12-04 운영) |
| 입력창으로 답해 그 플러그인의 다음 호출이 넘기기 없이 끝난다 | 그 카드가 닫히고 남긴 탭도 닫힌다. 다른 플러그인의 성공으로는 닫히지 않는다 |
| 같은 플러그인이 새 넘기기를 낸다 | 앞선 카드가 닫히고 새 카드가 보인다 |

두 창에서 함께 눌러도 이어 가는 글은 한 번만 간다. 승인한 주문서 채우기가 사람을 기다리는 동안의 카드는 「다 했어요」 로만 닫힌다. 구조는 [설계](design.md) 의 「넘기기의 상태」 가 갖는다.

### 맡긴 일 카드

맡긴 지 30초를 넘기거나 넘기기, 승인이 생긴 일은 그 일을 맡긴 답 아래에 카드 하나로 보인다. 진행 중과 확인 필요 카드는 맡은 에이전트의 마지막 중간 안내나 도구 문구 한 줄을 두고, 상태 옆에 "N분째" 를 보인다(화면이 1분마다 다시 그리고 서버를 다시 부르지 않는다). 맡길 때 작업 이름(`title`)을 받았으면 머리에 "○○에게 맡긴 일" 대신 그 이름을 보인다. 보이는 모습은 [채팅](../chat/README.md) 의 "맡긴 일 카드", 위 막대 한 줄과 옆 패널은 [사용자 브라우저](../../browser/user-browser/README.md) 의 "대화 위 화면", 상태 모델은 [설계](design.md) 의 "맡긴 일 카드의 상태 모델" 과 "갱신 문구(PR3)" 가 갖는다.

카드에서 대화로 가거나 "결과 보기", "다시 맡기기"를 눌렀는데 그 답이나 결과를 아직 받지 않았으면, 실행 번호나 메시지 번호로 그 주변 기록을 받아 연다([대화 기록 나눠 불러오기](../chat-paging/README.md)).

진행 중과 확인 필요 카드는 그만둘 수 있다(`POST /api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop`). 그만두면 그 카드의 실행과 그 아래 실행, 「다 했어요」 로 이어 간 turn 만 멈추고, 기다리는 승인은 거절(`task_stopped`)로, 열린 넘기기는 그만둠으로 닫는다. 멈춘 실행의 결과 답은 오지 않는다. 승인한 실행이 도는 동안은 아무것도 바꾸지 않는다. 답과 순서, 동시에 눌렀을 때는 [기본 대화 하나 설계](../single-chat-ui/design.md) 의 「그만두기(PR4)」 가 갖는다.

카드의 「⋯」 에는 「진행 내역 보기」(그 일의 작업 과정 패널)가 늘 있고, 「그만두기」 는 진행 중과 확인 필요 카드에만 있다. 「그만두기」 는 「이 일을 그만둘까요?」 확인 창을 거친다. 확인하면 카드가 「그만뒀어요」 로 접히고, 그 카드에 승인 카드가 있었으면 「일을 그만둬서 거절됐어요」 로 남는다. 이미 끝났으면 「이미 끝났어요」, 승인한 실행이 돌면 「승인한 작업을 마무리하는 중이에요」 가 누른 카드 안에 한 줄로 보인다.

## 뒤에 할 것

스펙의 세 PR 이 남긴 것을 여기 한곳에 모은다.

- 배포 뒤 휴대폰에서 실제 Hermes 와 왕복해 본다. 쇼핑 로그인을 기다리는 동안 다른 질문을 보내도 카드가 남는지, 입력창으로 「로그인했어」 를 보내면 그 카드와 남긴 탭이 닫히는지, 카드와 위 막대 한 줄(「맡긴 일 1건 진행 중」, 「확인할 일 1건」)로 그 일을 다시 찾는지, 카드 한 줄이 중간 안내로 바뀌고 대화에 새 줄이 생기지 않는지 본다(AGENTS.md 「Hermes 연동을 바꿨으면 배포 뒤 왕복시켜 본다」)
- 입력창으로 이어 간 turn 을 찾을 때 넘기기를 닫은 호출에 가장 가까운 호출을 고른다. 지금은 넘기기 뒤 처음 판정된 같은 플러그인 호출을 쓴다([설계](design.md) 의 「실패와 일관성」)
- 이어 갈 수 없어 「실패했어요」 로 접힌 카드 안에 결제를 기다리는(`WAITING`) 승인 카드를 그릴지 정한다. 그때 승인 줄이 `WAITING` 으로 남는 한계도 함께 본다([설계](design.md) 의 「실패와 일관성」 의 「기다리는 승인의 「다 했어요」 가 이어 갈 수 없을 때」)
- 같은 플러그인의 넘기기 알림 둘이 순서가 뒤바뀌어 오면 더 새 카드를 닫을 수 있다. 드물고 다음 넘기기가 다시 열어 PR1 이 받아들였다
- 결과를 모르는(`UNKNOWN`) 승인에 맞는 옆 패널 문구를 쓴다. 지금은 다른 승인과 같은 「승인을 기다려요」 다
- 긴 대화에서 카드 조회가 읽는 실행 범위에 하한을 둔다
