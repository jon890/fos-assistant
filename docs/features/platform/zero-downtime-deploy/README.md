# 무중단 배포

상태: 일부 구현

배포가 비서가 하던 일을 끊지 않게 하고 배포를 5분 안에 끝내는 기능이다. 합의한 요구와 결정은 [스펙](spec.md)이, 구조와 경계는 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.
앱 쪽 계약은 구현했다. 운영 배포가 이 계약을 부르는 절차는 운영 저장소가 아직 갖추지 않았다.

covers: `backend/core/src/main/java/com/bifos/assistant/deploy/`, `backend/core/src/main/java/com/bifos/assistant/shared/web/SseShutdown.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java`, `web/src/lib/control-plane.ts`

## 받지 않기

운영 배포는 서비스 토큰으로 세 요청을 부른다. 경로와 답의 모양은 설계의 "운영 저장소에 넘길 계약" 이 갖는다.

- 켜기는 `deploy_pause` 에 열린 줄 하나를 만든다. 강제 표시면 곧바로 끊길 일이 없다고 답한 상태다. 이미 열려 있으면 같은 번호의 지금 상태를 돌려주고 강제 표시는 보지 않는다
- 조회는 끊길 일을 종류별로 세어 기다리는 중이면 `WAITING` 과 남은 시간을, 처음 0 이면 `DRAINED` 를 답한다. 켠 지 3분이 지나도 기다리는 중이면 접고(`ABORTED`) 다시 받는다
- 풀기는 그 줄을 닫는다. 이미 닫힌 번호도 성공으로 답한다
- `DRAINED` 뒤 15분이 지나도 풀지 않으면 서버가 풀고 모든 그룹의 관리자에게 `DEPLOY_NOT_RELEASED` 알림을 남긴다. 그 번호의 조회는 `RELEASED` 로 답한다
- 열린 줄은 DB 에 있어 Control Plane 이 다시 떠도 받지 않기가 이어진다

## 막는 것

| 갈래 | 기다리는 중 | 끊길 일 없다고 답한 뒤 |
| --- | --- | --- |
| 사람과 관리자의 실행을 여는 요청(`@OpensRun`) | 409 `SERVICE_UPDATING` | 409 `SERVICE_UPDATING` |
| 예약 발화, 사건 감지, 추천 질문 | 시작하지 않음 | 시작하지 않음 |
| 대기 메시지, 위임 결과, 승인 결과의 다음 turn | 연다 | 열지 않고 저장된 채 둔다. 풀리면 기동 뒤 깨우기를 다시 한다 |

중지, 조회, 대기 글 삭제, 로그인 카드 요청, 돌던 에이전트의 도구 호출은 막지 않는다.
Hermes 에 제출하는 네 자리는 끊길 일이 없다고 답한 뒤의 제출을 오류 로그와 함께 거절한다.

끊길 일은 도는 실행 줄, 열린 turn 자리, Hermes 에 보낸 중지가 확인되지 않은 실행, 도는 예약 발화, 곧 전할 위임과 승인 결과, 실행 중인 승인한 외부 호출, 진행 중인 배포 뒤 확인과 평가, 갈래를 지나 아직 이들에 잡히지 않은 시작이다.

## 화면

409 `SERVICE_UPDATING` 은 시작 전 거절이라 글과 사진이 입력창에 남고 "업데이트 중이에요. 잠시 뒤 다시 보내 주세요." 를 보인다.
Control Plane 이 재시작하는 틈의 연결 거절도 웹 서버가 같은 응답으로 바꾼다.

## 내려갈 때

`server.shutdown=graceful` 로 이미 받은 짧은 요청은 마저 끝낸다. 열린 SSE 는 웹 서버의 정상 종료보다 먼저 `SseShutdown` 이 끝내고, 화면은 재연결로 다시 붙는다.
