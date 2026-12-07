# Phase 04. 대화 turn 지시가 단계가 붙은 부탁을 따르게 하고 품질 문항을 둔다

**Execution profile**: standard

## 목표

대화 turn 의 turn 전용 지시에 "단계가 붙은 부탁" 규칙이 있고, 기능 묶음 `task-catalog.json` 이 템플릿 시작 동작을 본다.

**범위 외**: 계획 미리보기의 도구 설명(`questions`, `known`), 제안 문항(PR3).

## 컨텍스트

**요구사항**: REQ4, REQ18

**근거 문서**: `docs/features/agent/task-catalog/design.md` 의 "시작 글과 비서의 지시", "검증 전략"

- `ChatTurnLifecycle.turnInstructions` 는 공통 지시(지문을 뜬 뒤) 뒤에 `AskFormat` 안내, turn 종류 지시, 대화 범위면 오늘 날짜 줄을 붙인다. 새 안내는 대화 범위(`TurnIntent.scope(intent).conversation()`)일 때 날짜 줄 앞에 붙인다. 지문(`instructions_hash`)은 공통 지시만 세므로 바뀌지 않는다.
- 시작 글 꼴: `<목표 글>\n\n이렇게 해 줘\n1) ...\n2) ...`(설계 "시작 글").

## 작업 항목

### 1. `chat/turn/application/TaskStepsGuide.java`(새)와 `ChatTurnLifecycle.turnInstructions`

### 2. 테스트

- `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/TaskStepsGuideTest.java`(새): 안내가 세 규칙을 담는다.
- `backend/app/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java`: 대화 turn 지시가 안내를 담고 날짜 줄로 끝나며 `instructions_hash` 가 공통 지시만의 지문이다. 지금 순서를 대조하는 테스트(`ChatRegenerateTest` 등)를 새 순서로 맞춘다.
- 예약 작업과 살펴보기 turn 에는 안내가 없다.

### 3. `backend/core/src/main/resources/quality/bundles/task-catalog.json`(새)

"템플릿으로 시작한 일은 모르는 조건을 먼저 묻는다"(조건을 모르는 시작 글에 찾기 도구를 부르지 않고 조건을 묻는다), 대화에 이미 있는 조건은 묻지 않는다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*TaskStepsGuideTest' --tests '*EvalBundlesTest' :app:test --tests '*ChatServiceTest' --tests '*ChatRegenerateTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/TaskStepsGuide.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/TaskStepsGuideTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatRegenerateTest.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/task-catalog.json` | 신규 |
