## ADR-20261204 / work-result-answer: 맡긴 일의 결과는 일 하나가 모두 끝났을 때 알림 줄 없는 결과 답 하나로 전한다

- **status**: `accepted`
- Date: 2026-12-04
- **decision-type**: `architecture`
- **현재 규칙의 원본**: [큰 작업 카드 스펙](../../../docs/features/agent/multi-task-card/spec.md)(DECISION3, DECISION9, DECISION19, DECISION24, DECISION25, DECISION27, DECISION30), 구조는 같은 폴더 [`design.md`](../../../docs/features/agent/multi-task-card/design.md) 의 "일 하나의 결과 답", 코드는 `orchestration.application.WorkResultSource` 와 `WorkFinisher`, `chat.turn.application.ChatDeliveryTurns`
- [ADR-040](ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 의 "맡긴 자식 실행이 끝나면 부모 대화의 다음 turn 을 연다" 를 하위 작업에서 부분 대체한다. 하위 작업 실행이 끝날 때마다가 아니라 일이 끝났을 때 한 번 연다
- [ADR-075](../../../docs/adr/ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md) 의 "묶음은 알림 줄을 저장하는 트랜잭션에서 생긴다" 를 부분 대체한다. 일의 묶음은 알림 줄 없이 생기고, 자동 turn 을 열 수 없는 일은 실행 없는 `FAILED` 묶음으로 시작한다

### 결정

**일의 모든 하위 작업이 끝 상태가 되면, 끝남인 하위 작업이 있는 일만 그 일 하나를 담은 자동 turn 을 연다.** 알림 줄("결과가 도착했어요")을 만들지 않는다.
일 하나는 혼자 한 turn 이다. 다른 결과와 섞지 않고, 다른 일과 합치지 않는다. 다음 결과는 그 turn 이 닫힌 뒤 다음 turn 으로 연다.
그만둔 일과 끝남이 없는 일은 결과 답을 쓰지 않고 하위 작업 실행 줄에 전했다고만 적는다.

전달 묶음의 항목은 `("WORK", <일 번호>)` 하나이고 `work_id` 에 일 번호를 적는다. 다시 전달은 일의 줄에서 같은 입력을 다시 만든다.
깨우기가 꺼졌거나, 대화 에이전트가 꺼지거나 지워졌거나, 자동 turn 상한에 닿아 열 수 없으면 그 일을 기다리게 두지 않는다. 결과를 전했다고 적고 실행 없는 `FAILED` 묶음(까닭 코드를 적음)으로 남겨 사용자가 카드에서 다시 전달로 받는다.

### 맥락

사용자는 일 하나를 맡기면 하위 작업마다 "끝났어요" 가 뜨지 않고, 모두 끝나면 합친 결과 하나로 끝나길 바랐다(스펙 DECISION3, DECISION9).
지금 위임은 맡긴 실행이 끝날 때마다 자동 turn 이 결과를 받고 그 앞에 알림 줄을 남긴다. 하위 작업이 셋이면 답이 셋이다.
하위 작업의 결과가 모두 모여야 끝나는 일(조회 둘을 가계부에 넣기)은 결과를 합친 답이 있어야 끝난다.

### 대안 기각

- **결과를 카드 안에만 두고 답을 쓰지 않는다**: 결과를 합쳐야 끝나는 일을 끝내지 못한다
- **함께 끝난 일들을 한 답으로 합친다**: "일 하나에 결과 답 하나" 가 깨지고, 카드의 "결과 보기" 가 갈 곳이 여럿이 된다(스펙 DECISION25)
- **자동 turn 을 열 수 없는 일을 열 수 있을 때까지 기다리게 둔다**: 카드가 "결과를 정리하고 있어요" 에 멈춘 채 남는다. 지금 위임 결과는 그렇게 기다리지만, 일은 카드가 다시 전달 단추를 갖는다(스펙 DECISION19)
- **묶음 항목을 하위 작업의 결과 실행으로 둔다**: 다시 전달이 위임 결과로 읽어 일의 입력이 아니라 위임 결과 입력을 만든다

### 영향

- 하위 작업 실행 줄은 위임 결과 직접 조회(`findUndeliveredResults`)에서 빠지고 `WorkResultSource` 로만 전해진다
- 맡긴 답이 기다리는 시간 안에 일이 모두 끝나면 맡긴 답이 바로 결과를 쓰는 길은 일을 만드는 도구를 켜는 단계가 [ADR-20261121 / delegate-wait](ADR-20261121-delegate-wait.md) 를 함께 고쳐 더한다

### 확인

- `backend/src/test/java/com/bifos/assistant/orchestration/WorkResultAnswerTest.java`, `WorkResultAbandonTest.java`
