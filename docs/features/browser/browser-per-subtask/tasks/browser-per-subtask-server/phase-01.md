# Phase 01. 브라우저를 가리키는 값을 사용자와 일로 바꾸기

**Execution profile**: deep

## 목표

browser 패키지가 `Long userId` 로 브라우저를 찾던 것을 `BrowserKey`(사용자, 일의 키)로 받게 한다. 일의 키를 모르는 호출이 컴파일되지 않아 다른 일의 브라우저가 섞이지 않는다.

**범위 외**: 자리 배정과 저장 방식은 phase 02 가 바꾼다. 이 phase 의 저장소 조회는 `BrowserKey.userId()` 로 지금과 같은 줄을 찾는다.

## 컨텍스트

`BrowserTurnKeys.of(AgentExecution)` 이 일의 키를 만든다. 하위 작업은 `subtask:<번호>`, 그 밖은 `turn:<루트 실행 번호>` 다. browser 는 orchestration 을 모르므로 키를 글로만 받는다. 저장한 로그인, 사용자 스위치, 동시 수처럼 사용자 단위인 것은 `Long userId` 를 그대로 받는다.

**요구사항**: REQ1

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- `ScopedValue` 로 지금 일을 암묵적으로 넘기는 안은 기각했다. 비동기 스레드에서 빠지거나 다른 카드로 바뀌어도 컴파일러가 알리지 못한다.
- 승인한 실행과 결제 결정의 키도 카드를 만든 원래 일에서 구한다.

## 작업 항목

### 1. `BrowserKey` 추가

`browser/domain/BrowserKey.java` 에 `record BrowserKey(Long userId, String work)` 를 둔다. 두 값이 비면 거절한다.

### 2. browser 안의 전환

브라우저 하나를 조작하거나 그 상태를 읽는 메서드, 맵의 키와 사건이 `BrowserKey` 를 받는다. 저장 로그인 저장소를 부를 때는 `userId()` 를 쓴다.

### 3. 바깥 호출부의 전환

`orchestration` 에 `BrowserTurnKeys.browserOf(AgentExecution)` 을 두고 mcp, connector, quality, task 의 호출부가 자기 실행이나 카드의 원래 실행에서 키를 구한다.

### 4. 테스트 전환

기존 테스트의 인자를 바꾸고 `BrowserKeyTest` 로 빈 값 거절을 확인한다. 테스트 공용 도우미로 사용자 번호에서 키를 만든다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:compileTestJava
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.browser.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserKey.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/domain/BrowserKeyTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/BrowserTurnKeys.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/**/*.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
