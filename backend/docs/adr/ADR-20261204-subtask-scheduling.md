## ADR-20261204 / subtask-scheduling: Control Plane 이 비서가 정한 하위 작업 목록과 앞뒤를 저장해 차례대로 시작한다

- **status**: `accepted`
- Date: 2026-12-04
- **decision-type**: `architecture`
- **현재 규칙의 원본**: [큰 작업 카드 스펙](../../../docs/features/agent/multi-task-card/spec.md)(DECISION1, DECISION5, DECISION10, DECISION14, DECISION15, DECISION23), 구조는 같은 폴더 [`design.md`](../../../docs/features/agent/multi-task-card/design.md) 의 "하위 작업 줄", "차례 정하기", "앞 결과 넘기기", 코드는 `orchestration.subtask.application` 의 `SubtaskScheduler`, `SubtaskCreation`, `SubtaskAttempts`, `Subtasks`
- [ADR-20261204 / agent-boundary](../../../docs/adr/ADR-20261204-agent-boundary.md)(옛 [ADR-017](../../../docs/adr/archive/ADR-017-무엇을-할지는-hermes-가-정하고-control-plane-은-경계만-갖는다.md)) 의 "Control Plane 은 workflow engine 이 되지 않는다" 를 부분 대체한다. 무엇을 몇 개로 나누고 누구에게 맡길지는 그대로 Hermes 의 비서가 정한다

### 결정

**비서가 일 하나를 하위 작업 목록과 앞뒤로 넘기면 Control Plane 이 그 목록을 `delegated_subtask` 에 저장하고 차례대로 시작한다.**
앞 하위 작업이 모두 끝난 줄만 시작 후보이고, 시작할 때 앞 하위 작업의 결과를 `<external-data>` 로 감싸 지시 뒤에 붙인다. 비서를 다시 부르지 않는다.
한 사용자의 하위 작업은 모든 일을 합쳐 4자리(하위 작업 자신과 그 안에서 맡긴 실행)까지 돌고, 넘치면 기다린다. 다시 줄 선 줄이 먼저다.
사용자 실행 한도는 5로 올려 하위 작업 4개가 돌아도 대화 한 자리가 남게 한다. 하위 작업 안에서 맡긴 실행은 한 자리를 남기는 판정과 4자리 판정을 같은 사용자 잠금 안에서 받는다.
사용자 한도나 Hermes 의 동시 실행 상한에 닿아 시작하지 못한 하위 작업은 실패가 아니라 다시 줄 선다. 앞 하위 작업이 실패하면 뒤 줄은 시작하지 않고 `SKIPPED`, 그만뒀으면 `STOPPED` 다.

Control Plane 은 비서가 정한 순서만 지킨다. 실패한 하위 작업을 다시 시도하거나, 순서를 바꾸거나, 에이전트를 고르지 않는다.

### 맥락

사용자는 일 하나를 맡기면 하위 작업이 동시에 돌고, 앞 결과가 필요한 작업은 그 결과를 받아 이어 가길 바랐다(스펙 DECISION10).
비서가 앞 결과를 받을 때마다 다시 불려 다음을 맡기면 대화에 중간 답이 쌓이고, 무엇이 남았는지 처음부터 보이지 않는다.
지금 위임은 맡길 때 한도에 닿으면 거절된다. 하위 작업은 바쁘다는 까닭으로 거절되지 않고 줄을 서야 한다(스펙 REQ3).

### 대안 기각

- **비서가 앞 결과를 받아 다음을 맡긴다**: 하위 작업마다 비서 turn 이 열려 대화에 중간 답이 쌓이고 남은 일이 보이지 않는다. 스펙 DECISION10 이 고르지 않았다
- **모두 독립으로 맡긴다**: 앞 결과가 필요한 일을 끝내지 못한다
- **맡긴 답의 실행 줄에 하위 작업 목록을 JSON 으로 둔다**: 넷이 함께 끝날 때 한 줄을 잠가야 하고, 사용자의 차례 대기 줄을 색인으로 찾지 못한다
- **손자도 줄을 세운다**: 하위 작업 안의 기다림이 사람에게 보이지 않는 곳에 쌓인다. 손자는 닿으면 지금처럼 거절된다

### 결과

- 얻는 것: 무엇을 나눌지는 비서가 정하고, 차례와 앞 결과 넘기기는 정해진 동작이 된다. 대화 한 자리가 늘 남는다
- 감당할 것: 사용자마다의 잠금과 하위 작업 줄이 차례를 정해 서버가 한 대여야 한다(ADR-069 와 같은 전제). 사용자 한도를 5로 올려 Hermes listener 의 동시 실행 상한에 더 자주 닿을 수 있다. 바쁨은 다시 줄 서기로 막지만 운영 값이 맞는지 배포 전에 확인한다. 사건을 놓치면 1분 훑기가 같은 판정을 다시 한다
- 확인 방법: 차례와 한도의 통합 테스트(`SubtaskSchedulerTest`), 앞 결과 넘기기(`SubtaskChainTest`), 순서 단위 테스트(`SubtaskOrderTest`)
