# Phase 02. 사용자 한도 5와 하위 작업 4자리

**Execution profile**: standard

## 목표

사용자 실행 한도를 5로 올리고, 하위 작업 안의 위임(손자)이 하위 작업 4자리와 대화 한 자리를 함께 지키게 한다. 루트당 위임 한도에서 하위 작업 자신의 실행을 뺀다.

**범위 외**: 하위 작업을 시작하는 차례 정하기(phase 03).

## 컨텍스트

**요구사항**: REQ3(하위 작업 4개가 돌아도 대화 자리가 남는다)

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "차례 정하기" 한도 판정 표, DECISION10, `docs/adr/ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md`

- 한도 판정은 `usage/execution/application/UserExecutionLimiter.admit` 이 사용자 잠금 안에서 한다. 판정 종류는 `ExecutionRecorder.admissionOf` 가 고른다.
- `usage` 는 `orchestration` 아래 층이라 4자리 셈은 `usage/execution/application/port/` 의 port 로 묻는다(`ConnectorToolNames` 와 같은 모양).

## 의도 메모

- 4자리 셈 = 그 사용자의 `subtask_id` 가 있는 `RUNNING` 실행 줄 수 + `RUNNING` 인데 그 아래 도는 실행 줄이 없는 하위 작업 수.
- 손자 판정은 `BACKGROUND_CHILD` 계산(한 자리를 남긴다)에 4자리가 찼는지를 더한 새 종류다. 차례 정하기와 같은 사용자 잠금을 써야 두 판정이 겹치지 않는다. 그래서 `UserExecutionLimiter` 가 잠금 아래에서 일을 하는 메서드를 연다.

## 작업 항목

### 1. 한도와 판정

- `application.yml` 의 `assistant.user-execution.max-running` 을 5로
- `ExecutionAdmission.SUBTASK_DESCENDANT`, `UserExecutionLimiter.admit` 의 판정, `withUserLock`
- port `usage/execution/application/port/SubtaskSlots.java`
- `ExecutionRecorder.record`: 부모의 `subtask_id` 를 물려 적고 부모에 `subtask_id` 가 있으면 `SUBTASK_DESCENDANT`

### 2. 루트당 한도

`AgentDelegationService.delegate`: origin 이 하위 작업 쪽 실행이면 같은 `subtask_id` 의 손자만, 아니면 `subtask_id` 가 빈 위임만 센다.

### 3. 문서

`docs/features/agent/execution/README.md` 의 "한도끼리의 관계", ADR-069 의 기본값 개정 줄.

### 4. 테스트

`backend/src/test/java/com/bifos/assistant/usage/UserExecutionLimiterTest.java` 에 `SUBTASK_DESCENDANT` 판정 사례를 더한다. 4자리 port 가 찼다고 답하면 거절하고, 아니면 한 자리를 남기는 계산대로 받는다. 실제 하위 작업과 손자로 보는 사례는 phase 03 의 통합 테스트가 맡는다.

## 검증

```bash
cd backend && ./gradlew test --tests '*UserExecutionLimit*' --tests '*UserExecutionLimiterTest' --tests '*AgentDelegationService*' --tests '*SkillDelegationLimitTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/UserExecutionLimiter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/ExecutionAdmission.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/port/SubtaskSlots.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentDelegationService.java` | 수정 |
| `docs/features/agent/execution/README.md` | 수정 |
| `docs/adr/ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usage/UserExecutionLimiterTest.java` | 수정 |
