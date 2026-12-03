# Phase 03. 화면 조작 쓰기 단계의 기록과 정리

**Execution profile**: standard

## 목표

화면 조작의 쓰기 단계가 단계마다 실행 전에 한 줄을 남기고, 대화를 지우면 원문이, 사용자를 지우면 줄이 지워지게 한다.

**범위 외**: 카드 없는 화면 조작(PR4 가 `McpBrowserTabTools` 에서 같은 맥락을 넘긴다).

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 "쓰기 계약" 과 "바꾸는 길"

- 지금 `BrowserPageActs.act` 를 부르는 곳은 승인 카드의 `BrowserPageActRunner` 뿐이다. 실행기는 승인 줄을 모르므로 `ControlPlaneActionRunner` 에 승인 줄을 받는 기본 메서드를 더한다.
- 키는 승인 줄 번호와 단계 번호다. 요약은 "<호스트> 에서 <누르기/글자 넣기/고르기>를 했다" 다. 원문은 단계의 동작, 요소 이름, 넣은 글이다.
- 사용자 정리는 `UserPurgeWriter.deletePersonalData` 에 넣는다. 이 메서드는 `DELETE_USER` 에서 한 번 더 불려 외래 키가 사용자 줄 삭제를 막지 않는다. 설계의 "단계를 더한다" 를 이 자리로 고친다.

## 작업 항목

### 1. 단계 기록

`BrowserPageActs.act` 가 맥락을 받아 단계마다 `perform` 직전에 기록하고, 끝나면 `DONE`/`FAILED`, 연결이 끊기면 `UNKNOWN` 으로 채운다. 기록 예외면 그 단계를 하지 않고 멈춘다.

### 2. 정리

`ConversationPurgeWriter.purge` 에서 그 대화 공개 번호의 원문을 지운다. `UserPurgeWriter` 에서 사용자 줄을 지운다.

### 3. 이 phase 를 검증하는 `BrowserPageActsWorkLogTest` 와 정리 테스트

단계마다 실행 전에 줄이 있고 끝나면 `DONE`, 기록 실패면 그 단계를 하지 않는지 본다. 대화 정리가 그 대화 줄의 원문만 지우고, 사용자 정리가 그 사용자의 줄만 지우는지 본다.

### 4. 문서

설계의 정리 문장, ADR 상태 줄, 기능 README 의 지금 동작.

## 검증

```bash
cd backend && ./gradlew test --tests '*BrowserPageActs*' --tests '*BrowserPageActRunner*' --tests '*ConversationPurger*' --tests '*UserPurger*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/port/ControlPlaneActionRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/ConversationPurgeWriter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/application/UserPurgeWriter.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsWorkLogTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/worklog/WorkLogPurgeTest.java` | 신규 |
| `docs/features/agent/open-agent-tools/README.md` | 수정 |
| `docs/adr/ADR-20261203-work-log.md` | 수정 |
