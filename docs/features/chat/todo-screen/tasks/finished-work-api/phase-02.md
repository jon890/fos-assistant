# Phase 02. 맡긴 일 카드의 상태 계산을 같은 하위 기능 안의 클래스로 옮긴다

**Execution profile**: standard

## 목표

`DelegatedTaskCards` 의 private 상태 계산 `state(...)` 를 package-private 클래스 `TaskCardStates` 로 그대로 옮긴다.
다음 phase 가 대화 하나를 읽는 카드 계산을 완료한 일 입구와 함께 쓰도록 고칠 때 파일 길이 상한 500줄을 넘지 않게 하려는 것이다. 지금 492줄이다.

**범위 외**: 동작 변경. 카드 계산을 바꾸거나 새 입구를 더하는 일은 phase 03 이다.

## 컨텍스트

**요구사항**: REQ3, REQ4(phase 03 의 준비)

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "책임과 경계" 의 `connector.handoff` 줄과 결정 DECISION3

- 저장소 규칙: 리팩터링은 이동만 하는 커밋과 동작을 바꾸는 커밋을 나눈다(루트 `AGENTS.md` 의 "머지는 PR 로 한다").
- 같은 꼴의 선례가 있다. 일 카드의 상태 계산은 이미 `WorkCardState`(`backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkCardState.java`)로 떨어져 있다. 그 모양(`@NoArgsConstructor(access = AccessLevel.PRIVATE)` final 클래스, static 메서드, 한국어 Javadoc)을 따른다.

## 의도 메모

- `Tasks` 내부 클래스(약 100줄)를 옮기는 안은 기각했다. 이동 줄이 운영 코드 줄 수에 두 번(삭제와 추가) 세어져 PR 크기 상한을 더 빨리 쓴다. `state` 는 약 40줄이고 이미 순수 계산이다.

## 작업 항목

### 1. `TaskCardStates` 신규와 `DelegatedTaskCards` 의 호출 바꾸기

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/TaskCardStates.java`(신규): `static TaskCardState of(AgentExecution anchor, List<AgentExecution> bound, List<AgentExecution> members, List<TaskActionRow> its)`. 본문과 주석은 `DelegatedTaskCards.state` 를 글자 그대로 옮긴다.
- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java`(수정): `state(...)` 를 지우고 `TaskCardStates.of(...)` 를 부른다. 쓰이지 않게 된 import 를 지운다.

**테스트 예외**: 메서드를 다른 클래스로 옮기기만 해 동작이 같다. 카드 상태는 기존 `DelegatedTaskCardsTest` 가 그대로 본다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*DelegatedTaskCardsTest' --tests '*DelegatedTaskStopTest' --tests '*WorkTaskCardsTest' --tests '*ArchitectureRulesTest')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/TaskCardStates.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 |
