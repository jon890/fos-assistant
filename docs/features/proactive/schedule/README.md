# 예약 작업 기능

상태: 구현됨

정한 시각에 사용자의 권한으로 에이전트를 돌리는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/task/`, `web/src/components/task/`, `web/src/app/tasks/`, `web/src/lib/task-api.ts`

사용자나 에이전트, 플러그인 연결이 작업을 만들면, 시각이 올 때 Control Plane 이 발화를 한 번만 만들고 주인의 기본 대화에서 사람이 보낸 질문과 같은 대화 turn 경로로 돌린 뒤 알림 설정대로 알린다.
작업과 시각, 연결이 만든 작업, 모델 단계, 발화와 시작, 보고할 것 없음, 알림과 API 의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 작업 만들기와 고치기: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskService.java`, 시각 검사는 `backend/core/src/main/java/com/bifos/assistant/task/domain/TaskSchedule.java`
- 연결이 만든 작업: `backend/core/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java`
- 발화와 시작, 끝: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskFiring.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunFinisher.java`
- 작업 화면: `web/src/components/task/`

에이전트가 예약을 먼저 제안하고 사람이 받아들이는 것은 [되풀이한 부탁의 예약 제안](../repeat-schedule/README.md)이 갖는다. 받아들이기 전에는 작업을 만들지 않는다.
조건을 기다리는 부탁을 계속 확인하는 것은 [조건 지켜보기](../condition-watch/README.md)가 갖는다. 예약 작업의 한 종류로 설계했고 아직 구현하지 않았다.

## 다음 단계

아래는 아직 만들지 않았다. [흐름 문서](flow.md) 의 표에 그 자리를 남겨 두지 않았다.

- 실패를 다시 하기와 연속 실패에 따른 일시 정지, 주인 권한을 잃었을 때의 일시 정지
- 작업 범위로 기간을 정해 `required` 도구를 미리 허락하는 것
- webhook 과 플러그인 사건 trigger. 넣지 않기로 했다. Control Plane 을 바깥에 여는 결정이 먼저다
