# Phase 02. 비서가 지은 이름으로 자기를 부른다

**Execution profile**: standard

## 목표

기본 비서의 대화 실행 지시 끝에 이름 한 줄 구역을 더하고, 평가 문항이 이름을 정할 수 있게 한다.

**범위 외**: 맡긴 일과 전문 에이전트 실행의 지시.

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/chat/agent-avatar/design.md` 의 "이름 구역", "품질 묶음", `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

`ChatTurnRunner` 는 `contextAssembler.withResponseInstructions` 뒤에 `delegationTargets.appendTo` 를 부른다. 이름 구역은 그 뒤에 더한다. 공통 지시 앞부분은 모든 사용자에게 같아야 모델 쪽 캐시가 맞는다.
평가 실행기 `EvalRunner.runQuestion` 이 문항 하나를 돌리고, 평가 사용자의 기본 비서는 `EvaluationUserService.primaryAgent` 가 찾는다.

## 의도 메모

- `chat.turn.application` 은 클래스 수 상한(25)에 닿아 새 클래스를 `context.application` 에 둔다.
- 평가 사용자를 하나 더 두지 않는다. 준비와 비우기가 두 배가 된다.
- 기본 비서 찾기에서 이름 조건을 뺀다. 이름을 바꾼 동안 함께 도는 배포 뒤 확인이 기본 비서를 놓치지 않게 한다.

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/context/application/AssistantNameInstructions.java`

새 클래스. 기본 비서이고 이름을 지었으면 구역을 더한다. 조회가 실패하면 경고만 남기고 지시를 그대로 둔다.

### 2. `ChatTurnRunner.java`

맡길 곳 구역 뒤에 `assistantName.appendTo(context, user, routed.agent())` 를 부른다.

### 3. 품질 묶음

`EvalBundle.EvalQuestion` 에 `primaryName` 을 더하고 `EvalBundles` 검사가 이름 규칙을 본다. `EvalRunner` 가 문항 앞에서 이름을 바꾸고 끝에서 되돌린다. `EvaluationUserService.primaryAgent` 의 이름 조건을 뺀다. `backend/src/main/resources/quality/bundles/agent-avatar.json` 을 더하고 품질 설계 "묶음 파일" 표에 칸을 적는다.

### 4. 테스트

- `AssistantNameInstructionsTest`: 지은 이름, 기본 이름, 전문 에이전트, 조회 실패.
- `ChatServiceTest`: 가짜 Hermes 가 받은 지시에 이름 구역이 공통 지시 뒤에 있고, 이름을 바꾸면 다음 turn 부터 새 이름이며, 기본 이름이면 없다.
- `EvalBundlesTest`: `primaryName` 판정과 잘못된 이름 묶음. `EvalRunnerTest`: 평가 시작 때 되돌리고, 문항 앞에서 바꾸고, 예외로 끝나도 되돌린다.

테스트 준비 데이터의 기본 비서 이름은 profile 이름(예: "dad")이라 지은 이름으로 취급되어 이름 구역이 붙는다. 지시 길이를 세는 기존 테스트는 이름 구역도 문맥 길이로 세므로 기대값을 바꾸지 않아도 된다.

## 검증

```bash
cd backend && ./gradlew test --tests '*AssistantNameInstructions*' --tests '*EvalBundles*' --tests '*EvalRunner*' --tests '*EvaluationUser*' --tests '*ChatServiceTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/AssistantNameInstructions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/EvalBundle.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalBundles.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvaluationUserService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 |
| `backend/src/test/resources/quality/bad-bundles/bad-primary-name/bad-primary-name.json` | 신규 |
| `backend/src/main/resources/quality/bundles/agent-avatar.json` | 신규 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/application/AssistantNameInstructionsTest.java` | 신규 |
