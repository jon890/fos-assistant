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
조건을 기다리는 부탁을 계속 확인하는 것은 [조건 지켜보기](../condition-watch/README.md)가 갖는다. 예약 작업의 한 종류(`WATCH`)다.

## 정한 규칙

값은 설정 `assistant.task` 가 갖는다. 구조의 까닭은 [ADR-076](../../../../backend/docs/adr/ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md) 과 [ADR-077](../../../../backend/docs/adr/ADR-077-발화는-trigger-와-예정-시각의-유일-제약으로-한-번만-만들고-놓친-발화는-작업마다-정한다.md) 이 갖는다.

- **작업은 사용자당 10개까지다**(사용자 결정 2026-10-04). 사람 없이 도는 실행의 비용이 그룹이 함께 쓰는 AI 계정에 쌓이기 때문이다. 매일 깨우기와 아침 브리핑은 세지 않는다.
- **반복 간격은 15분 이상이다**(사용자 결정 2026-10-04). 더 짧은 시각은 발화할 때가 아니라 저장할 때 거절해, 무엇이 안 되는지 바로 알게 한다.
- **기간이 정해진 되풀이는 종료일에 끝난다**(사용자 신고 2026-12-28). 그날의 마지막 시각까지 실행하고 작업은 지우지 않는다. 서버가 종료일 뒤에 다시 떠도 밀린 실행을 하지 않는다. 규칙은 [흐름 문서의 "시각"](flow.md#시각) 이 갖는다.
- **24시간 안에 48번까지 돈다**(사용자 결정 2026-10-04). 달력의 하루로 세면 자정 앞뒤로 두 배가 돌 수 있어 발화 시각에서 거꾸로 24시간을 센다. 모델을 부른 사건 실행은 함께 세고, 아침 브리핑과 건너뛴 발화는 세지 않는다.
  [중요한 메일 설계](../mail-watch/design.md)를 적용하면 메일 확인은 이 발화 한도에서 빠지고, 사용자가 추가한 지켜보기만 작업 수 한도에 든다.
- **상한을 넘은 회차는 다시 돌리지 않는다**(사용자 결정 2026-10-04). 건너뛴 기록과 알림을 남긴다.
- **결과는 이 서비스의 대화와 알림으로만 받는다**(사용자 결정 2026-10-08). 외부 채널의 토큰을 새로 맡지 않기 위해서다.
- **알릴 것이 없으면 조용히 끝낸다**(2026-10-08). 새 결과가 없는 날에도 알림이 오면 진짜 알림을 놓친다. 비서가 답 전체를 정해 둔 표시로 끝낸 때만 그렇게 보고, 실패해서 빈 답과 섞지 않는다.

## 다음 단계

아래는 아직 만들지 않았다. [흐름 문서](flow.md) 의 표에 그 자리를 남겨 두지 않았다.

- 실패를 다시 하기와 연속 실패에 따른 일시 정지, 주인 권한을 잃었을 때의 일시 정지
- 작업 범위로 기간을 정해 `required` 도구를 미리 허락하는 것
- webhook 과 플러그인 사건 trigger. 넣지 않기로 했다. Control Plane 을 바깥에 여는 결정이 먼저다
