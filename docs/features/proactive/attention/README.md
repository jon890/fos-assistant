# 지금 화면과 알림, 할 일

상태: 구현됨

비서가 제안한 일을 사람이 눌러 바로 진행하고, 대화 밖에서 생긴 일을 알림으로 남기는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/followup/`, `backend/core/src/main/java/com/bifos/assistant/notification/`, `web/src/components/notification/`, `web/src/app/now/`, `web/src/lib/notification-api.ts`

비서가 할 일을 제안하면 기본 대화의 제안 카드로 보이고, 사람이 "지금 하기" 를 누르면 카드에 보인 글로 바로 시작한다. 할 일에서 사람이 고르는 것은 지금 하기, 하지 않기, 다르게 하기 셋이고, 비서가 하는 동안은 카드에 진행 중과 대화 링크를 보인다. 완료한 일에는 끝남이나 하지 않음을 보인다. 누르지 않은 제안은 비서가 시작하지 않는다.

사용자가 같은 일을 대화에서 부탁하면 비서가 그 제안을 내리고 답 아래에 되돌릴 수 있는 한 줄로 알린다.

승인 요청이나 예약 작업 결과 같은 원인이 생기면 알림 줄을 남기고 사용자 단위 SSE 와 웹 푸시로 알린다.
지금 볼 항목을 고르던 판정과 그 API, 관리자 지표는 부르는 화면이 없어 지웠다.
할 일의 상태와 제안 도구, 제안 억제, 알림 종류와 웹 푸시의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 할 일: `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpService.java`, 제안 도구는 `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/service/McpFollowUpProposeTool.java`, 대화에서 시작한 제안은 `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpChatStarts.java`
- 알림: `backend/core/src/main/java/com/bifos/assistant/notification/application/NotificationService.java`, 웹 푸시는 `backend/core/src/main/java/com/bifos/assistant/notification/application/PushDispatcher.java`

## 정한 규칙

- **먼저 알리기의 기본값은 알리지 않음이다**(2026-10-04). 모든 변화를 보이면 사용자가 직접 걸러야 한다. 아침 브리핑은 기본이 켜짐이고, 설계 중인 중요한 메일은 Gmail 에 연결하면 켜진다. 중요한 메일은 조용한 시간이 끝난 뒤 모아서 한 번 보낸다. [아침 브리핑 규칙](../proactive/README.md#아침-브리핑-규칙) [중요한 메일의 규칙](../mail-watch/README.md#정한-규칙)
- **알림과 할 일은 다르다**(사용자 결정 2026-10-04). 알림은 일어난 일의 목록이고, 할 일은 아직 남은 일이다. 할 일을 끝내도 알림의 읽음 상태는 바뀌지 않는다.
- **비서가 스스로 떠올린 할 일은 제안으로만 만든다**(사용자 결정 2026-10-04). 잘못 뽑은 일이 바로 챙길 목록에 들어가지 않게 한다. 사용자가 직접 시킨 할 일은 바로 만든다(2026-11-20).
- **제안은 사용자가 누를 때만 시작한다**(사용자 결정 2026-12-25). 누르면 카드에 보인 글을 사용자 메시지로 보낸다. 누르지 않은 제안은 비서가 시작하지 않는다([스펙](spec.md#비서의-제안을-바로-진행하기)).
- **할 일에서 사람이 고르는 것은 셋이다**(사용자 결정 2026-12-28). 비서가 해 주기, 하지 않기, 다른 방향으로 하기다. 마쳤다는 뜻의 단추를 두지 않고, 마친 일은 비서가 닫는다([스펙](spec.md#할-일의-세-가지-선택)).
- **할 일의 주인은 요청자다**(2026-10-04). 도구를 부른 실행에서 서버가 정하고, 도구 인자로 사용자나 대화를 받지 않는다. 남의 목록에 넣는 길을 막기 위해서다.
- **거절한 제안을 되풀이하지 않는다**(2026-10-04). 같은 제목은 한동안 다시 제안하지 못하고 한 대화에 열린 제안 수에도 상한이 있다. 사용자가 직접 시킨 할 일에는 쓰지 않는다(2026-12-25).
- **할 일은 기억으로 두지 않는다**(2026-10-04). 할 일에는 상태와 기한이 있고, 기억에 넣으면 대화마다 지식처럼 실린다.
- **할 일 제목은 로그와 실행 사건에 남기지 않는다**(2026-10-04). 제목에 개인 내용이 들어갈 수 있다. 화면은 평문으로만 그린다.
