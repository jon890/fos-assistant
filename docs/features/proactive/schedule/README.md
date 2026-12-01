# 예약 작업 기능

상태: 구현됨

정한 시각에 사용자의 권한으로 에이전트를 돌리는 기능이다.

covers: `backend/src/main/java/com/bifos/assistant/task/`, `backend/src/main/java/com/bifos/assistant/chat/**/ScheduledTurn*`, `web/src/components/task/`, `web/src/app/tasks/`, `web/src/lib/task-api.ts`

## 요구

- 사용자가 작업을 만들고 고치고 멈추고 지운다. 작업은 에이전트, 지시, 시각, 놓친 발화 처리, 알림 설정, 모델 단계를 갖는다. 에이전트는 사용자가 고르지 않고 만들거나 고칠 때 요청자의 기본 비서로 정한다.
- 시각이 오면 Control Plane 이 발화를 한 번만 만들고, 그 발화는 주인의 기본 대화(대화방, `conversation.purpose = ROOM`)에서 사람이 보낸 질문과 같은 대화 turn 경로로 돈다. 외부에 쓰려 하면 승인 카드와 알림이 생긴다.
- 발화가 끝나면 작업의 알림 설정에 따라 주인에게 알린다. 알릴 것이 없다고 답한 발화는 조용히 끝난다.
- 사용자당 작업 수, 최소 간격, 하루 발화 수를 제한한다.
- 하지 않는 것은 아래 「다음 단계」 가 갖는다.

바뀔 예정: 가계부를 연결한 사용자에게 말일 저녁마다 그 달 지출 리뷰가 기본 대화에 남는다([월말 지출 리뷰 스펙](../spending-review/spec.md) DECISION1, 사용자 2026-11-30). 플러그인이 선언한 정기 작업을 연결이 처음 준비될 때 그 사용자의 보통 예약 작업으로 만든다(그 스펙 DECISION11, DECISION12, [설계](../spending-review/design.md) 의 「연결이 만든 작업의 수명」). 아직 구현하지 않았다.

예약 작업은 작업의 대화 방식과 상관없이 기본 대화에서 돌고 결과를 거기에 남긴다. 실행마다 새 대화를 열지 않는다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) DECISION44, [ADR-20261130 / room-results](../../../adr/ADR-20261130-room-results.md), 사용자 2026-11-30). 대화 방식 칸(`conversation_mode`, `task.conversation_id`, `conversation.task_id`)은 옛 작업 대화의 목록 묶음이 읽으므로 남기고 새로 쓰지 않는다.

근거는 [ADR-076](../../../../backend/docs/adr/ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md), [ADR-077](../../../../backend/docs/adr/ADR-077-발화는-trigger-와-예정-시각의-유일-제약으로-한-번만-만들고-놓친-발화는-작업마다-정한다.md), [ADR-20261130 / room-results](../../../adr/ADR-20261130-room-results.md)(대체된 [ADR-078](../../../adr/archive/ADR-078-예약-작업의-결과는-실행마다-새-대화가-기본이고-목록은-작업으로-묶는다.md)), [ADR-079](../../../../backend/docs/adr/ADR-079-예약-작업은-사용자당-10개-최소-간격-15분-하루-48번으로-제한한다.md) 이다.
Hermes cron 을 대신하며 모델 단계와 「보고할 것 없음」 을 더한 근거는 [ADR-20261008 / cron-to-task](../../../adr/ADR-20261008-cron-to-task.md) 다.
일정의 본체 컬럼 저장과 작업 기준 발화 잠금은 [ADR-20261016 / task-schedule-columns](../../../../backend/docs/adr/ADR-20261016-task-schedule-columns.md)가 정한다.
칸은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 가 갖는다.

**이 문서의 일반 예약 작업은 `task.kind = TURN` 이다.**
매일 깨우기는 같은 발화 표를 쓰는 `CHECK` 이고, 사용자당 작업 수 상한과 일반 목록에서 뺀다.
설정과 실행 경계는 [`docs/features/proactive/proactive/README.md`](../proactive/README.md)의 「매일 깨우기」가 갖는다.
`CHECK` 는 작업 지시문과 대화 방식 대신 사용자별 점검 대화에서 `ProactiveCheckService.start(SCHEDULED)` 를 부른다.

### 화면(예약 작업)

`/tasks` 는 내 작업 목록, `/tasks/new` 는 만들기, `/tasks/{id}` 는 고치기와 멈추기, 다시 켜기, 지우기, 최근 실행 목록이다. 실행 줄을 누르면 그 대화로 간다.
설정의 「대화」 묶음에 「예약 작업」 이 있고, `/tasks` 는 설정 틀 안에서 열린다.

- 시각 고르기의 「매일」, 「매주」, 「매달」, 「한 번」 은 화면이 5필드 cron 이나 `ONCE` 로 바꿔 보낸다. 서버는 cron 만 안다
- 에이전트를 고르는 칸이 없다. 작업은 기본 비서로 돈다([비서 중심 대화](../../chat/assistant-hub/README.md) 의 「입구를 비서로 모으기」)
- 실행 줄의 까닭이 `NOTHING_TO_REPORT` 면 조용히 끝냈다는 문구를 보인다

설정의 「지난 대화」 보관함은 `taskId` 가 있는 옛 작업 대화를 날짜 묶음에서 빼고, 맨 위 「예약 작업」 묶음 아래 작업 이름마다 접힌 줄 하나로 모은다. 새 발화는 작업 대화를 만들지 않는다.
제목 찾기는 작업 대화의 제목도 보고, 걸린 대화가 있는 작업 줄은 사용자가 앞서 접어 두었어도 검색어가 바뀌면 다시 펼친다.

## 흐름

```mermaid
sequenceDiagram
    participant W as 화면
    participant C as Control Plane
    participant H as Hermes

    W->>C: POST /api/v1/tasks
    C->>C: 시각을 검사하고 next_fire_at 을 계산한다
    Note over C: 발화기와 시작 단계가 정해 둔 간격마다 차례로 돈다
    C->>C: 발화기가 시각이 지난 작업을 행 잠금으로 읽고 QUEUED 발화와 다음 시각을 한 트랜잭션에 쓴다
    C->>C: 시작 단계가 작업, 주인, 에이전트를 다시 보고 대화를 준비한다
    C->>C: turn 잠금을 얻으면 RUNNING 을 적는다
    C->>C: 알림 줄과 지시를 대화에 저장한다
    C->>H: Memory 를 조립한 run 제출
    H-->>C: 답
    C->>C: 발화를 닫고 알림 설정에 따라 알림을 만든다
    W->>C: GET /api/v1/tasks/{taskId}/runs
```

간격은 `assistant.task.dispatch-cron` 이 정한다.

## 예약 작업

### 작업

칸과 받는 값, 기본값은 `TaskDtos.TaskRequest` 와 `TaskService` 가 갖는다. 아래는 코드만 읽어서는 알기 어려운 규칙이다.

- 에이전트는 만들거나 고칠 때 요청자의 기본 비서(`PrimaryAgents`)로 정한다. 요청 본문의 `agentCode` 는 읽지 않는다. 기본 비서가 없으면 `AGENT_NOT_FOUND`, 주인이 대화를 시작할 수 없으면(`AgentService.requireStartable`) 그 오류다
- 멈추기와 다시 켜기는 에이전트를 바꾸지 않는다. 그래서 배포 전에 전문 에이전트로 만든 작업은 고치기 전까지 그 에이전트로 돈다
- 지시는 발화마다 사용자 메시지로 들어간다. `/이름` 으로 시작하면 사람이 보낸 메시지처럼 그 작업 에이전트의 스킬 커맨드로 돈다. 그 에이전트에 켜진 스킬이 아니면 그 발화는 `FAILED` 로 닫힌다
- 지시가 `/<에이전트 이름> · <스킬>` 로 시작하면 발화 때 대화 turn 없이 그 에이전트에게 그 스킬로 맡기고, 그 실행으로 발화를 닫는다. 에이전트가 없거나 스킬이 켜져 있지 않으면 `FAILED` 다. 결과는 깨우기가 비서 답으로 전한다([비서 중심 대화](../../chat/assistant-hub/README.md) 의 「스킬 맡기기」). 작업 화면의 지시 칸 아래에 두 꼴의 안내가 있다
- 만들거나 고칠 때 지시가 `/이름` 으로 시작하면 그 이름이 기본 비서의 켜진 스킬인지 저장 전에 본다. `/에이전트 이름 · 스킬` 꼴은 보지 않는다. 아니면 저장하지 않고 `SKILL_COMMAND_UNKNOWN`(도구는 `unknown_skill`)이다. 전문 에이전트에만 있던 스킬을 부르는 작업은 시각만 고쳐도 비서로 바뀌어 다음 발화가 실패하기 때문이다

| 상태 | 뜻 | 바꾸는 것 |
| --- | --- | --- |
| `ACTIVE` | 시각이 오면 발화한다 | 만들기, 다시 켜기 |
| `PAUSED` | 발화하지 않는다. 이미 만든 `QUEUED` 발화는 열지 않고 `SKIPPED`(`PAUSED`)로 닫는다 | 멈추기 |
| `ARCHIVED` | 지운 작업. 목록과 발화에서 빠진다. 대화와 발화 기록은 남는다 | 지우기 |

다시 켜면 `next_fire_at` 을 지금 뒤의 첫 시각으로 다시 계산한다. 멈춘 동안의 시각은 놓친 발화로 세지 않는다.
작업을 고칠 때는 작업 수 상한을 보지 않고, 시각이 바뀌었을 때만 시각을 다시 검사한다. 그래서 이미 발화한 `ONCE` 작업도 이름과 지시를 고칠 수 있다.
발화는 작업의 에이전트가 아니라 기본 대화의 에이전트(기본 비서)로 돈다. 배포 전에 전문 에이전트로 만든 작업도, 그 전문 에이전트를 지운 작업도 기본 비서로 돈다. 지시가 그 전문 에이전트의 `/스킬` 이면 그 발화는 `FAILED` 다. 옛 작업 대화는 그대로 남는다.

에이전트도 대화에서 요청자의 작업을 만들고 고치고 멈추고 다시 켠다(`task_` 로 시작하는 Control Plane MCP 도구). 검사와 에이전트를 정하는 규칙은 이 절과 같다. 맡긴 실행이 부른 도구도 맡은 에이전트가 아니라 기본 비서로 만든다. 도구로 만든 작업도 대화를 적지 않고 결과는 기본 대화에 남는다. 하루 발화 수를 넘는 cron 은 에이전트 도구가 만들 때 거절한다. 지우기는 승인 카드를 띄우고 사용자가 승인해야 지운다. 기본값과 대상 찾기는 [서비스 개념 설계](../../agent/service-concepts/design.md) 의 「PR2 예약 작업 도구」 가 갖는다.

#### 연결이 만든 작업

플러그인이 `assistant.json` 의 `scheduled_tasks` 로 정기 작업을 선언하면(선언 형식은 [`hermes/connectors/README.md`](../../../../hermes/connectors/README.md) 의 「정기 작업 선언」), 사용자가 그 플러그인을 연결할 때 이 작업이 저절로 생긴다. 사용자는 보통 작업처럼 보고 고치고 멈추고 지운다. 규칙의 원본은 [월말 지출 리뷰 설계](../spending-review/design.md) 의 「연결이 만든 작업의 수명」 과 「발화」 이고, 결정은 [ADR-20261130 / plugin-routines](../../../adr/ADR-20261130-plugin-routines.md) 가 갖는다.

- 연결이 `READY` 가 되면 선언마다 줄을 하나 만든다(`Asia/Seoul`, `SKIP`, 늘 알림). 작업 수 상한에 닿으면 만들지 않고 연결 화면이 「예약 작업이 가득 차 「<제목>」 을 켜지 못했어요」 를 보인다. 이 작업도 상한에 센다
- 연결을 해제하면 켜진 줄을 멈추고, 다시 연결하면 지금 뒤 다음 시각으로 다시 켠다. 사람이 멈추거나 지운 줄은 건드리지 않는다. 지운 선언은 다시 만들지 않는다
- 기동 직후와 매일 04:00(`assistant.task.connector-task-sweep-cron`) 이미 연결한 사용자의 빠진 줄을 만들고, 해제된 연결의 켜진 줄을 멈춘다. 평가 전용 사용자는 뺀다
- 발화하면 그 연결이 `READY` 로 붙은 전문 에이전트에게 선언한 스킬로 맡긴다. 기본 비서에만 붙었으면 기본 비서의 `/<스킬>` 로 돌고, 붙은 곳이 없으면 `SKIPPED`(`AGENT_UNAVAILABLE`), 카탈로그를 읽지 못하면 `FAILED` 다. 선언이 빠졌으면 보통 작업처럼 돈다. 사람이 지시를 `/` 로 시작하게 고쳐도 스킬 커맨드로 다시 읽지 않는다
- Hermes 입력 끝에만 「이번 실행 시각」 과 「직전 실행 시각」 두 줄을 붙인다. 직전 실행은 연결의 칸 값이 마지막으로 바뀐 뒤 시작해 성공한 앞선 발화다. 없으면 「직전 실행 시각: 없음」 이다
- 작업 화면은 `M H L * *` 를 「매달 말일」 로 보이고 날 고르기에 「말일」 이 있다

#### 시각

검사와 오류는 `TaskSchedule` 이 갖는다.
`CRON` 은 지금부터 1년 안의 예정 시각을 펼쳐, 이어지는 두 시각의 간격이 `assistant.task.min-interval` 보다 짧으면 거절한다. 다음 시각이 없는 cron 도 거절한다. `ONCE` 는 지금보다 뒤여야 한다.

`CRON` 의 예정 시각은 그 작업의 시간대로 계산한다. 서머타임이 있는 시간대에서 없는 시각은 그날 건너뛰고, 겹친 시각은 두 번 돈다. 두 번의 예정 시각은 서로 다른 순간이라 발화 기록도 두 줄이다.
`ONCE` 는 한 번 발화하면 `next_fire_at` 이 비고 작업은 `ACTIVE` 로 남는다. 화면은 「다음 실행 없음」 으로 보인다.

#### 모델 단계

작업마다 어느 칸(`INSTANT`, `MEDIUM`, `HIGH`, `EXTRA_HIGH`, `PRO`)으로 돌지 정한다. 칸의 뜻은 [모델 단계와 실행 기록](../../admin/model-usage/README.md) 이 갖는다.
작업 화면의 선택지는 관리자가 채운 칸에 그 칸의 모델과 강도를 함께 보인다. 비운 칸과 「기본값」 은 이름만 보인다. 「기본값」 은 발화할 때 정해져 만들 때의 모델과 달라질 수 있어서다. 단계 목록을 읽지 못하면 칸 이름만 보이고 저장은 그대로 된다.

| 작업의 `model_tier` | 예약 turn 의 모델 |
| --- | --- |
| 비어 있다 | 기본 대화의 모델 선택대로 돈다. 선택이 없으면 사용자 기본 칸, 그룹 기본 칸 순서로 돌고 둘 다 없으면 요청에 모델을 싣지 않는다 |
| 값이 있다 | 그 turn 만 그 단계로 돈다(`ModelTierService.resolveForTurn`) |

기본 대화의 모델 선택은 예약 turn 이 바꾸지 않는다. 사람이 고른 모델이 예약 turn 마다 바뀌지 않게 하려는 것이다([기본 대화 하나 설계](../../chat/single-chat-ui/design.md) DECISION27).
단계 정의가 비어 있으면 그 단계는 요청에 모델을 싣지 않아 Hermes profile 의 값으로 돈다. 작업을 저장할 때 단계 정의를 확인하지 않는다.
그 단계의 모델을 그 에이전트가 제공하지 않거나 그룹이 숨겼으면 Hermes 에 보내기 전에 거절되고, 발화는 `FAILED`(`FAILED`)로 끝나 `TASK_FAILED` 를 알린다.

### 발화와 시작

#### 발화

작업마다 트랜잭션 하나에서 그 작업 줄을 행 잠금으로 다시 읽고 처리한다. 한 작업의 실패는 그 작업만 되돌리고 다른 작업의 발화를 막지 않는다.

| 상황 | 처리 |
| --- | --- |
| 예정 시각이 지난 지 `assistant.task.missed-grace` 안이다 | 그 시각으로 `QUEUED` 를 만든다 |
| 그보다 늦었고 놓친 발화가 `RUN_ONCE` 다 | 지금 앞의 예정 시각 가운데 가장 늦은 것 하나로 `QUEUED` 를 만든다 |
| 그보다 늦었고 `SKIP` 이다 | 그 시각으로 `SKIPPED`(`MISSED`)를 하나 남긴다. 알리지 않는다 |
| 그 사용자의 24시간 안 발화와 모델을 부른 사건 실행([먼저 살펴보기](../proactive/README.md) 의 「사건 감지」)을 합친 수가 `assistant.task.max-runs-per-day` 에 닿았다 | `SKIPPED`(`DAILY_LIMIT`)로 남기고 알린다 |
| 같은 `(task_id, scheduled_for)` 줄이 이미 있다 | 새로 만들지 않는다. `next_fire_at` 만 옮긴다 |

어느 경우든 같은 트랜잭션에서 `next_fire_at` 을 지금 뒤의 첫 예정 시각으로 옮긴다. `ONCE` 는 비운다.

#### 시작

| 상황 | 처리 |
| --- | --- |
| 작업이 `PAUSED` 나 `ARCHIVED` 가 됐다 | `SKIPPED`(`PAUSED`). 알리지 않는다 |
| 주인이 허용 목록에서 꺼졌다(ADR-059) | `SKIPPED`(`OWNER_REVOKED`). 볼 사람이 없어 알리지 않는다 |
| 기본 비서가 없거나 기본 대화의 에이전트를 지웠거나 껐거나 주인이 더는 쓸 수 없다 | `SKIPPED`(`AGENT_UNAVAILABLE`)와 알림 |
| 그 줄을 만든 때에서 `assistant.task.start-timeout` 이 지났다 | `SKIPPED`(`BUSY`)와 알림. 예정 시각이 아니라 만든 때부터 센다. 놓친 발화로 늦게 만든 줄도 그만큼 열 기회를 갖는다 |
| 대화를 준비한다 | 주인의 기본 대화를 찾고 없으면 만들어 줄에 적는다(`RoomConversations`). 배포 전에 그 줄이 미리 만든 작업 대화가 있으면 메시지가 없을 때 지운다 |
| turn 잠금이 `CONVERSATION_BUSY` 나 `USER_BUSY` 다 | `QUEUED` 로 두고 다음 tick 에 다시 본다. 사람이 기본 대화에서 답을 기다리는 동안 발화하면 여기 걸린다 |
| 잠금을 얻었다 | 줄과 작업을 차례로 잠그고 다시 읽는다. 작업이 `ACTIVE` 가 아니면 `SKIPPED`(`PAUSED`)로 닫는다. `ACTIVE` 면 `RUNNING` 을 적고 가상 스레드에서 turn 을 돌린다 |

**건너뛴 줄은 대화 칸을 비운다.** 대화를 준비한 줄이 어느 까닭으로든 `SKIPPED` 가 되면 줄의 대화 칸을 비운다. 기본 대화에 남긴 것이 없기 때문이다. 기본 대화는 지우지 않고, 배포 전에 미리 만든 작업 대화만 메시지가 없을 때 지운다.
메시지 저장과 빈 대화 삭제는 같은 대화 줄을 쓰기 잠금으로 읽고 순서를 정한다. 삭제가 먼저 끝나면 늦은 메시지 저장은 `CONVERSATION_NOT_FOUND` 로 거절되어 대화 없는 메시지를 남기지 않는다. 이 보호는 `ChatMessageRepository` 의 모든 저장 경로에 적용한다. 목록에서 숨긴 대화는 지운 것이 아니라서 늦은 실행 결과를 저장할 수 있다.

**멈추기와 지우기는 시작과 작업 줄 잠금으로 순서를 정한다.** 멈추기, 다시 켜기, 지우기, 고치기는 작업 줄을 잠그고 읽고, 시작 단계는 `RUNNING` 을 적기 직전에 같은 줄을 잠그고 상태를 다시 본다.
그래서 멈추기가 먼저 커밋되면 그 발화는 Hermes 에 보내지 않고 `SKIPPED`(`PAUSED`)로 닫힌다. `RUNNING` 이 먼저 커밋됐으면 그 발화는 끝까지 돈다. 멈추기는 이미 도는 발화를 멈추지 않는다.
잠그는 순서는 늘 `task_run` 다음 `task` 다. 교착을 막기 위해서다.

turn 은 위임 결과를 전하는 자동 turn 과 같은 모양으로 돈다(`DelegationWakeService.runAutoTurn`).
먼저 기본 대화의 「날이 바뀐 첫 메시지」 판정을 받는다([에이전트 팀](../../agent/agent-team/README.md) 의 「대화방」). 날을 넘었으면 앞 이야기를 요약하고 session 을 바꾼 뒤, 그 turn 입력 앞에도 요약 단락을 붙인다. 새 session 의 첫 성공이 예약 turn 이어도 요약이 Hermes 에 들어가게 하려는 것이다.
그다음 「예약 작업 「이름」 을 시작했어요」 알림 줄(`SYSTEM`)을 남기고 지시를 사용자 메시지로 저장하고, 대화의 자동 turn 수를 0 으로 돌린다. 지시 뒤에는 사용자가 화면에 없을 수 있다는 안내를 붙인다.

| turn 이 끝난 모양 | `task_run` | 알림 |
| --- | --- | --- |
| 답을 마쳤다 | `SUCCEEDED`, 루트 실행 번호 | `ALWAYS` 면 `TASK_SUCCEEDED` |
| 답 전체가 `[SILENT]` 다 | `SUCCEEDED`(`NOTHING_TO_REPORT`). 아래 「보고할 것 없음」 | 없음 |
| 사용자가 중지했다 | `CANCELLED`, 루트 실행 번호 | 없음 |
| 예외로 끝났다 | `FAILED`(`FAILED`). 실행 줄을 만든 뒤면 그 루트 실행 번호도 적는다 | `NEVER` 가 아니면 `TASK_FAILED` |

쓰기 도구를 불러 승인을 기다리는 turn 도 답을 마치면 `SUCCEEDED` 다. 승인은 [플러그인 도구 정책](../../connectors/connector-policy/README.md) 의 「승인이 필요한 호출」 그대로 따로 살고, [알림](../attention/README.md) 의 `APPROVAL_REQUESTED` 가 사람을 부른다.

#### 보고할 것 없음

새 글이 없는 날처럼 에이전트가 알릴 것이 없다고 판단하면 조용히 끝낸다.
지시문에 「알릴 것이 없으면 다른 글 없이 `[SILENT]` 만 답한다」 를 적는다.

- 판정은 turn 의 마지막 답 글에서 앞뒤 공백을 뗀 값이 정확히 `[SILENT]` 일 때만이다. 대소문자도 같아야 한다. 다른 글이 붙으면 보통 완료다
- 그 발화는 `SUCCEEDED` 이고 `reason` 은 `NOTHING_TO_REPORT` 다. 알림 설정과 관계없이 `TASK_SUCCEEDED` 를 만들지 않는다
- 기본 대화를 숨기지 않는다. 화면이 시작 알림 줄과 지시, `[SILENT]` 답의 묶음을 「예약 작업 「이름」 · 알릴 것이 없어 조용히 끝났어요」 한 줄로 접는다. 알아보는 근거는 메시지 내용(시작 알림 줄의 글과 답 글)이다
- 배포 전에 숨긴 옛 작업 대화에 사용자가 질문을 보내면 `hidden_at` 을 비워 다시 목록에 보인다
- 사용자가 중지했거나 turn 이 실패한 발화는 답 글이 `[SILENT]` 여도 이 규칙을 쓰지 않는다
- 그 turn 이 맡긴 위임의 결과는 기본 대화에 그대로 쌓인다. 승인 요청은 `APPROVAL_REQUESTED` 알림으로 따로 간다

#### 기동할 때

`RUNNING` 으로 남은 `task_run` 은 `FAILED`(`INTERRUPTED`)로 닫고 `NEVER` 가 아니면 `TASK_FAILED` 를 알린다. 다시 돌리지 않는다. 쓰기가 두 번 일어날 수 있다.
발화기는 이 정리가 끝난 뒤에야 돈다. 그 전에 연 줄을 정리가 닫지 않게 하기 위해서다.
그 turn 의 실행 줄은 [대기열과 중지](../../chat/chat/README.md) 의 「기동할 때 남은 실행 정리」 가 따로 정한다. 답이 대화에 늦게 남을 수 있다.
`QUEUED` 줄은 그대로 두고 다음 tick 이 연다.

### 알림(예약 작업)

[알림](../attention/README.md) 의 종류에 `TASK_SUCCEEDED`, `TASK_FAILED`, `TASK_SKIPPED` 셋을 더한다. 받는 사람은 작업 주인이다.
제목과 까닭 한 줄, 누르면 가는 곳은 `TaskNotices` 가 갖는다.
`TASK_FAILED` 는 발화가 기본 대화에 시작 알림 줄을 남겼으면 그 대화로, 남기기 전에 실패했으면(지시의 스킬을 모름) 그 작업으로 간다. 남기기 전에 실패한 발화는 대화 칸을 비운다([기본 대화 하나 설계](../../chat/single-chat-ui/design.md) DECISION28). `TASK_SKIPPED` 는 그 작업으로 간다.

알림 설정이 `ON_FAILURE` 면 `TASK_FAILED` 와 `TASK_SKIPPED` 만, `NEVER` 면 아무것도 만들지 않는다. 알림은 `task_run` 의 상태를 바꾸는 트랜잭션 안에서 만든다.
까닭 한 줄은 화면 문구다. 오류 코드와 내부 원인은 넣지 않는다. 까닭이 없는 `reason` 은 알리지 않는다.

### API(예약 작업)

경로와 요청, 응답 모양은 `TaskController` 와 `TaskDtos` 가, 설정 키와 기본값은 `application.yml` 의 `assistant.task` 와 `TaskProperties` 가 갖는다.
로그인한 사용자 자신의 작업만 다룬다. 남의 작업, 없는 작업, 지운 작업은 같은 404 로 답한다.
`modelTier` 를 고칠 때 비우면 작업의 단계를 지운다. `missedPolicy`, `notify` 는 비우면 기본값이다. `conversationMode` 는 받아 저장하지만 발화가 읽지 않는다.
`fireAt` 은 시간대 없는 날짜와 시각이고 `timeZone` 으로 해석한다. 응답의 `fireAt` 은 저장한 UTC 시각을 그 작업의 시간대로 바꾼 값이다.
실행 목록의 `conversationId` 는 기본 대화나, 배포 전 발화의 옛 작업 대화(숨긴 것 포함)다.

### 다음 단계

아래는 아직 만들지 않았다. 이 문서의 표에 그 자리를 남겨 두지 않았다.

- 실패를 다시 하기와 연속 실패에 따른 일시 정지, 주인 권한을 잃었을 때의 일시 정지
- 작업 범위로 기간을 정해 `required` 도구를 미리 허락하는 것
- 에이전트가 작업을 제안하고 사람이 받아들이는 것. 받아들이기 전에는 발화하지 않는다
- webhook 과 플러그인 사건 trigger. 넣지 않기로 했다. Control Plane 을 바깥에 여는 결정이 먼저다
