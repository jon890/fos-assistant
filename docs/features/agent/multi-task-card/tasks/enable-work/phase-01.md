# Phase 01. 하위 작업 한 번 실행을 SubtaskRunner 로 옮긴다

**Execution profile**: standard

## 목표

`SubtaskScheduler`(493줄)에서 하위 작업 하나를 끝까지 돌리는 부분을 새 클래스로 옮겨, 뒤 phase 가 부모 없는 `/` 스킬 일과 session 바꾸기를 더할 자리를 만든다.
파일 길이 상한(500줄, rule-44)에 걸리지 않게 하려는 이동만 하는 커밋이다.

**범위 외**: 동작 변경. 다음 phase 가 한다.

## 컨텍스트

**요구사항**: REQ1(일을 켜기 전 이동)

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "차례 정하기"

`SubtaskScheduler.launch` 가 가상 스레드에서 `runSubtask` 를 부른다. `runSubtask`, `afterNoRow`, `startableAgent`, `keyOf` 가 한 묶음이고 차례 정하기와 그만두기와 따로 바뀐다.

## 의도 메모

- 그만두기(`stopSubtask`, `stopWork`)를 옮기는 안은 `HandoffButtons`, `ConnectorHandoffController` 와 테스트 여럿의 호출처가 바뀌어 고르지 않았다. 실행 부분은 호출처가 `launch` 하나다.

## 작업 항목

### 1. `SubtaskRunner` 신규

`backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` 에 `runSubtask(Long userId, Long subtaskId)`, `afterNoRow`, `startableAgent`, `static DelegationKey keyOf(DelegatedSubtask)` 를 그대로 옮긴다. 필요한 의존(`DelegatedSubtaskRepository`, `Subtasks`, `AgentDelegationService`, `ChildExecutionRunner`, `AgentService`, `ConversationRepository`, `AppUserRepository`, `AgentExecutionRepository`)만 받는다.

### 2. `SubtaskScheduler` 수정

`launch` 가 `runner.runSubtask` 를 부르고, 옮긴 메서드와 쓰지 않게 된 의존과 import 를 지운다. `keyOf` 를 부르던 테스트가 있으면 `SubtaskRunner.keyOf` 로 바꾼다.

**테스트 예외**: 클래스 사이 이동만 하고 동작이 같다. 기존 하위 작업 테스트가 같은 동작을 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.orchestration.Subtask*' --tests 'com.bifos.assistant.orchestration.Work*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/*.java` | 수정 |
