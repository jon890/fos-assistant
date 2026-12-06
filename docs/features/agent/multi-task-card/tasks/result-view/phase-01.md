# Phase 01. 결과 보고 값, 셈, 작업 과정 읽기

**Execution profile**: standard

## 목표

카드 응답의 줄 보고(`subtasks[].report`, `stepCount`)와 카드의 `partial` 을 웹이 계약대로 읽고, 결과 보기가 쓰는 셈과 문구를 Node 테스트로 고정한다. 작업 과정 읽기 웹 라우트를 더한다.

**범위 외**: 화면 부품(phase 02, 03), 문서(phase 04).

## 컨텍스트

서버는 PR2-1, PR2-1b 에서 끝났다. 줄 보고 모양은 `backend/.../connector/handoff/application/dto/SubtaskReportView.java`(`kind`, `basis`, `summary`, `fields[{name, before, after, state, waitLabel, sensitive}]`, `nextAction{label, url}`, `view{site, url}`), 줄은 `SubtaskLineView.java`(`report`, `stepCount`), 카드는 `TaskCardView.java`(`partial`, `startedAt`) 다. 작업 과정 API 는 `GET /api/v1/chat/conversations/{c}/works/{w}/subtasks/{s}/steps` 이고 답은 `SubtaskStepsView(steps[{toolName, connector{service,title,connectorId}, purpose, detail, failed, blocked}], truncated)` 다.

일 종류 코드는 `SubtaskReport.KINDS`(`profile`, `resume`, `shopping`, `ledger`, `schedule`, `research`), 칸 상태는 `applied`, `waiting`, `not_yet` 이다.

웹 파서 패턴은 `web/src/lib/work-card.ts` 의 `safeSubtaskLine`, `safeSubtaskResult` 를 따른다. 결과 라우트 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/result/route.ts` 와 그 테스트 `web/test/node/subtask-routes.test.ts` 를 그대로 본뜬다. Node 테스트가 읽는 lib 는 상대 import 를 쓰고 `web/eslint.config.mjs` 의 `NODE_TEST_READ_FILES` 에 넣는다(rule-59). `web/src` 의 ts, tsx 는 400줄 상한이다(`scripts/checks/check-file-length.mjs`). `task-card.ts` 는 382줄이라 새 함수를 넣지 않는다.

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 단추 주소는 서버가 이미 `https` 만 남기지만 화면도 `new URL(url).protocol === "https:"` 인 것만 보인다(DECISION50). 모양이 틀린 보고는 줄을 버리지 않고 보고만 null 로 둔다. 보고가 없는 줄은 지금 화면 그대로여야 한다(DECISION45).
- 지난 시간은 일 카드에만 DECISION56 형식("방금 맡김", "N분째", "N시간 M분째")을 쓴다. 일이 아닌 카드는 DECISION51 대로 지금 `taskElapsedText` 그대로다.

## 작업 항목

### 1. `web/src/lib/work-report.ts`(신규)

- 타입 `WorkReport`, `ReportField`, `ReportFieldState`, `SubtaskStep`, `SubtaskSteps`.
- `safeWorkReport(value): WorkReport | null`, `safeSubtaskSteps(value): SubtaskSteps | null`.
- `reportFieldCountText(report)`: 칸이 없으면 null, 있으면 `N칸 가운데 M칸 반영`(DECISION52).
- `fieldPill(field)`: `{ text, variant }`. applied 는 "반영함"/`success`, waiting 은 `waitLabel` 이나 "기다림"/`warning`, not_yet 은 "아직"/`outline`(spec "결과 보기" 표).
- `reportLinks(report)`: https 주소인 `nextAction`(글은 label) 과 `view`(글은 `<site>에서 보기`, 사이트가 비면 "사이트에서 보기") 목록.
- `reportPending(report)`: applied 가 아닌 칸이 있는가.
- `workElapsedText(startedAt, now)`: DECISION56.
- `stepText(step)`: 목적이 있으면 목적, 없으면 `toolLabel(toolName, false, connector)`.

### 2. `web/src/lib/work-card.ts` 와 `task-card.ts` 의 파서

`SubtaskLine` 에 `report: WorkReport | null`, `stepCount: number`, `TaskCard` 에 `partial: boolean` 을 더한다. `workStateText(card)` 를 `work-card.ts` 에 두어 끝난 카드의 `partial` 이면 "일부 끝남", 아니면 `taskStateText`.

### 3. 작업 과정 읽기 라우트

`web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/steps/route.ts`(신규, 결과 라우트와 같은 검사), `web/src/lib/handoff-api.ts` 의 `readSubtaskSteps`, `web/src/components/chat/task-stop-actions.ts` 의 `subtaskSteps`, `TaskCardActions.subtaskSteps`.

### 4. 테스트

`web/test/node/work-report.test.ts`(신규): 칸 셈과 칸 없는 보고의 null, 알약 글과 색(waitLabel 유무), 모르는 kind 의 기본 아이콘 키, https 가 아닌 단추 버림, 모양이 틀린 보고 null, 지난 시간 경계(59초, 1분, 59분, 60분, 125분), 목적 없는 줄의 지금 문구. `web/test/node/subtask-routes.test.ts` 에 steps 라우트(경로, 400, 502).

## 검증

```bash
cd web && pnpm typecheck
cd web && node --test test/node/work-report.test.ts test/node/subtask-routes.test.ts
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/work-report.ts` | 신규 |
| `web/src/lib/work-card.ts` | 수정 (보고와 조작 수, 일부 끝남) |
| `web/src/lib/task-card.ts` | 수정 (`partial`) |
| `web/src/lib/handoff-api.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/steps/route.ts` | 신규 |
| `web/src/components/chat/task-stop-actions.ts` | 수정 |
| `web/eslint.config.mjs` | 수정 (Node 테스트 읽기 목록) |
| `web/test/node/work-report.test.ts` | 신규 |
| `web/test/node/subtask-routes.test.ts` | 수정 |
| `web/test/unit/work-card.test.ts` | 수정 (새 칸이 기본값으로 읽히는지) |
