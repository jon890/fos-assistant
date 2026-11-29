# Phase 01. 위임 멈춤 코드를 DelegationRuns 로 옮기기(이동만)

**Execution profile**: standard

## 목표

`AgentDelegationService` 의 끊긴 실행 멈춤(`stopDetached`)과 기다리지 않는 멈춤을 `DelegationRuns` 로 옮긴다. 동작은 바꾸지 않는다. phase-02 가 새 메서드를 더할 자리를 만든다.

**범위 외**: 새 멈춤 동작(`stopSubtree`)은 phase-02 다.

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「그만두기(PR4)」 6, `backend/docs/code-architecture.md` 의 `AgentDelegationService` 와 `DelegationRuns` 문단.

- `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentDelegationService.java` 는 496줄이고 운영 Java 상한은 500줄이다(`scripts/checks/check-file-length.mjs`).
- private `stopDetached(AgentExecution)` 는 `AgentService.findById` 로 에이전트를 찾아 `runtimes.of(target).stop(target, runId)` 를 부른다. `stop(...)` 과 `stopRunningChildrenOf(...)` 가 부른다.
- `stopRunningChildrenOf` 의 반복문 몸(이 서버가 돌리면 `requestStop()` 뒤 run 번호가 있으면 `runs.sendStop`, 아니면 run 번호가 있을 때 `stopDetached`)은 phase-02 의 `stopSubtree` 가 같은 모양으로 쓴다.
- `DelegationRuns` 는 package-private 이고 `AgentDelegationService` 생성자 안에서만 만든다(`new DelegationRuns(` 는 한 곳).
- 루트 AGENTS.md 「머지는 PR 로 한다」 가 이동만 하는 커밋과 동작을 바꾸는 커밋을 나누라고 한다. 그래서 이 phase 는 이동만 한다.

## 의도 메모

- 로그 문구, 예외 처리, 반환 값을 그대로 옮긴다. 이름만 바뀌는 메서드는 없다
- 기각: `stopSubtree` 를 새 클래스로 따로 두기. 설계가 `AgentDelegationService.stopSubtree` 로 정했고, 옮길 코드가 있어 상한을 지킬 수 있다

## 작업 항목

### 1. `DelegationRuns.java` 로 옮기기

- 생성자에 `AgentService agents` 를 더한다. `AgentDelegationService` 생성자가 `new DelegationRuns(children, turns, runtimes, events, checkGuard, agents)` 로 넘긴다.
- `boolean stopDetached(AgentExecution execution)` 를 옮긴다(Javadoc 과 로그 그대로).
- `void stopWithoutWaiting(AgentExecution execution)` 를 둔다. `stopRunningChildrenOf` 반복문 몸을 그대로 옮긴 것이다.

### 2. `AgentDelegationService.java` 정리

- `stop(...)` 은 `runs.stopDetached(execution)` 를 부른다. `stopRunningChildrenOf` 의 반복문은 `RUNNING` 이고 `delegationKey` 가 있는 자식마다 `runs.stopWithoutWaiting(child)` 를 부른다.
- 쓰지 않게 된 필드(`agents` 는 `list`, `delegate` 가 계속 쓰므로 남는지 확인한다)와 import 를 정리한다.

### 3. 이 phase 를 검증하는 `AgentDelegationServiceTest.java`

옮긴 길 가운데 테스트가 없는 것 하나를 더한다. 「살펴보기 트리의 이 서버가 돌리지 않는 도는 위임 자식(run 번호 있음)을 멈추면 Hermes 에 중지만 보낸다」: 실행 줄을 `RUNNING` 과 `hermesRunId` 로 직접 넣고 `stopRunningChildrenOf(origin.id())` 를 부르면 `stub().stopped()` 에 그 run 번호가 있고 줄은 `RUNNING` 그대로다. 이 사례는 옮기기 전 코드에서도 통과해야 한다(이동 전후 동작이 같다는 증거). 동작이 같으므로 기존 멈춤 테스트도 그대로 통과해야 한다. `AgentDelegationServiceTest` 의 「도는 위임 실행을 멈추면…」, 「끊긴 위임 실행의 profile 이…」, 「끊긴 위임 실행의 에이전트 행이 없으면…」, 「살펴보기 트리의 도는 자식을 멈추면…」 사례와 `ProactiveCheckEndTest` 가 이 경로를 지난다.

### 4. 문서

- `backend/docs/code-architecture.md` 의 `DelegationRuns` 문장(「실제 실행과 실행 중인 위임의 등록·조회·중지」)에 끊긴 실행에 중지를 보내는 것도 맡는다고 고친다.

## 검증

```bash
cd backend && java -version
cd backend && ./gradlew test --tests '*AgentDelegationServiceTest' --tests '*AgentDelegationServiceRaceTest' --tests '*ProactiveCheckEndTest' --tests '*UserExecutionLimitDelegationTest'
cd backend && ./gradlew qualityCheck
node scripts/checks/check-file-length.mjs
```

Gradle 은 공통 규칙의 무거운 검사 대기열(`orch slot heavy`)로 감싸 돌린다. 기대값은 모두 종료 코드 0 이다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentDelegationService.java` | 수정 (멈춤 코드 이동) |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegationRuns.java` | 수정 (`stopDetached`, `stopWithoutWaiting`) |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceTest.java` | 수정 (끊긴 자식 멈춤 사례) |
| `backend/docs/code-architecture.md` | 수정 |
