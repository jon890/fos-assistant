# 무중단 배포

상태: 일부 구현

배포가 비서가 하던 일을 끊지 않게 하고 배포를 5분 안에 끝내는 기능이다. 합의한 요구와 결정은 [스펙](spec.md)이, 구조와 경계는 [설계](design.md)가 갖는다.
앱 쪽 계약은 구현했다. 운영 배포가 이 계약을 부르는 절차는 운영 저장소가 아직 갖추지 않았다.

covers: `backend/core/src/main/java/com/bifos/assistant/deploy/`, `backend/shared/src/main/java/com/bifos/assistant/shared/web/SseShutdown.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java`, `web/src/lib/control-plane.ts`

운영 배포가 받지 않기를 켜면 Control Plane 이 새 실행을 막고 끊길 일을 세어, 없어지면 서버를 내려도 된다고 답한다. 화면은 막힌 글을 입력창에 남기고, 내려가는 서버는 열린 SSE 를 먼저 끝내 화면이 다시 붙게 한다.
켜기와 조회, 풀기, 막는 것, 화면의 안내, 내려갈 때의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 받지 않기 상태: `backend/core/src/main/java/com/bifos/assistant/deploy/application/DeployIntake.java`
- SSE 끝내기: `backend/shared/src/main/java/com/bifos/assistant/shared/web/SseShutdown.java`
- 화면의 409 처리: `web/src/lib/control-plane.ts`
