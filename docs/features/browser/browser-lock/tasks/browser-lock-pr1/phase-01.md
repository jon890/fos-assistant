# Phase 01. 브라우저 차례 줄을 browser.lock 하위 패키지로 옮긴다

**Execution profile**: standard

## 목표

`browser.application` 이 클래스 상한(30)에 닿아 있어 잠금의 새 부품을 둘 자리가 없다. 차례 줄 두 클래스를 새 하위 패키지 `browser.lock.application` 으로 옮겨 뒤 phase 의 자리를 만든다. 동작은 바꾸지 않는다.

**범위 외**: 차례 줄의 동작 변경(phase 03).

## 컨텍스트

`browser` 는 `SubFeatureOrder.ORDER` 에 없는 기능이라 `browser.login`, `browser.runcard` 처럼 하위 패키지와 루트 역할 패키지를 함께 둔다. 패키지 순환은 최상위 패키지 사이만 본다(`TopLevelPackageCycles`).

**요구사항**: REQ9(동작을 바꾸지 않고 옮긴 차례 줄의 기존 테스트가 그대로 통과한다)

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "책임과 경계", `backend/docs/code-architecture.md` 의 "패키지 배치 규칙"

## 의도 메모

- `BrowserTurnHolders` 포트와 `BrowserTurnAnswer`, `BrowserTurnGranted` 는 옮기지 않는다. 부르는 쪽이 많고 상한과 상관없다.
- 저장소 규칙대로 이동만 하는 커밋이다(AGENTS.md "머지는 PR 로 한다").

## 작업 항목

### 1. `BrowserTurns`, `BrowserTurnLine` 을 `browser.lock.application` 으로 옮긴다

package 줄과 import 만 바꾼다. `BrowserTurnLine` 은 package-private 이라 같은 패키지로 함께 옮긴다.

### 2. 부르는 쪽과 테스트의 import 를 고친다

`BrowserTurnsTest` 를 `browser/lock/application/` 으로 옮기고, 아래 변경 파일 표의 부르는 쪽 import 를 고친다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserTurnsTest' --tests '*BrowserLoginDriverTest' --tests '*HandoffLoginTurnsMovedOnTest'
cd backend && ./gradlew :app:test --tests '*BrowserTurnFlowTest' --tests '*WorkTaskCardsTest' --tests '*MovedOnLoginFlowTest' --tests '*ArchitectureRulesTest'
```

**테스트 예외**: 이동만 하므로 새 테스트가 없다. 옮긴 `BrowserTurnsTest` 와 부르는 쪽 테스트를 그대로 돌린다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTurns.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTurnLine.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnLine.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserTurnsTest.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginTurnsMovedOnTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserTurnRequests.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLoginTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/BrowserTurnFlowTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/MovedOnLoginFlowTest.java` | 수정 |
| `backend/docs/adr/ADR-20261205-browser-turn.md` | 수정 (코드 자리) |
