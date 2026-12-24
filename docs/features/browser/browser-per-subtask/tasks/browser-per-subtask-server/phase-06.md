# Phase 06. 맡긴 일을 로그인보다 먼저 시작하고 문서 맞추기

**Execution profile**: deep

## 목표

계획을 확인하면 로그인을 기다리지 않고 하위 작업을 바로 시작한다. 문서와 결정 기록을 새 동작에 맞춘다.

**범위 외**: 계획 카드의 조건 질문과 시작 확인은 그대로다.

## 컨텍스트

`McpPlanTools` 의 `login_check` 와 `agent_plan_start`, `WorkPlanStarts` 의 로그인 보류가 시작을 미룬다. 관련 스펙은 `docs/features/agent/plan-preview/spec.md` 다.

**요구사항**: REQ8

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- 저장된 계획의 `login_check` 값은 읽을 때 무시한다.
- 결정: 일마다 컨테이너와 프로필을 새로 만들고 카드로만 화면을 연다. 현재 원본은 기능 설계다.

## 작업 항목

### 1. 사전 로그인 제거

도구 인자, 시작 도구, 보류와 재개, 관련 사건을 지우고 확인 뒤 바로 대기열에 넣는다.

### 2. 지시 갱신

`McpWorkTools` 와 작업 지식의 글을 하위 작업이 각자 로그인한다는 내용으로 바꾼다.

### 3. ADR 과 문서

`docs/adr/ADR-20261224-browser-per-work.md` 를 더하고 부분 대체한 ADR 에 표시한다. 설계의 "함께 바뀌는 문서" 를 고친다.

### 4. 테스트

`WorkPlanStartsTest` 에서 저장된 `login_check` 가 있어도 바로 대기열에 들어가는지 본다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.orchestration.plan.*' --tests 'com.bifos.assistant.mcp.plan.*'
node --test test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/orchestration/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/**/*.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
| `docs/adr/ADR-20261224-browser-per-work.md` | 신규 |
| `docs/adr/*.md` | 수정 |
| `docs/features/browser/**/*.md` | 수정 |
| `docs/features/agent/**/*.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
