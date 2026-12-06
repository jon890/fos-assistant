# Phase 01. 일 카드의 하위 작업 줄 값과 셈

**Execution profile**: standard

## 목표

카드 응답의 `subtasks` 와 `workTitle` 을 웹 카드 값으로 읽고, 줄 상태 문구, 머리 셈, 위 막대의 "확인할 일" 셈을 순수 함수로 만든다. 화면(phase 02)이 이 함수만 부르게 한다.

**범위 외**: 화면 부품, API 라우트, 브라우저 테스트(phase 02). 줄의 보고(`report`)와 조작 수(`stepCount`), 질문(`asks`) 읽기(PR2-3 과 질문 카드 화면).

## 컨텍스트

- 서버 모양: `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` 의 `subtasks`, `workTitle` 과 `SubtaskLineView`(`subtaskId`, `name`, `agent`, `state`, `progress`, `handoffIds`, `approvalIds`). 줄 상태 값은 `SubtaskLineState`(`RUNNING`, `QUEUED`, `WAITING_PREVIOUS`, `BROWSER_WAIT`, `NEEDS_ACTION`, `SUCCEEDED`, `FAILED`, `SKIPPED`, `STOPPED`) 다.
- 웹 파서는 `web/src/lib/task-card.ts` 의 `safeTaskCard` 다. 이 파일은 파일 길이 상한(400, `scripts/checks/check-file-length.mjs`)에 가까워, 먼저 카드의 한 줄 값(`TaskProgress`, `taskProgressLine`, `safeProgress`)을 이동만 하는 커밋으로 `web/src/lib/task-progress.ts` 에 옮기고 `task-card.ts` 가 다시 내보낸다. 새 값과 함수는 새 파일 `web/src/lib/work-card.ts` 에 두고, `task-card.ts` 에는 칸과 파서 호출만 더한다.
- 위 막대 셈은 `web/src/lib/todo.ts` 의 `ProgressCounts`, `progressLine` 이고 `web/src/components/chat/use-conversation-todo.tsx` 가 카드마다 열쇠 하나로 센다.
- Node 테스트는 `web/test/unit/task-card.test.ts`, `web/test/unit/todo.test.ts` 의 꼴을 따른다. 런타임 모듈은 상대 import 를 쓴다(rule-59).

**요구사항**: REQ5(줄 상태 문구와 머리 셈), REQ9(위 막대 셈)

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 "하위 작업 줄의 상태" 표, REQ5, REQ9, DECISION16, DECISION20, DECISION53. `docs/features/agent/multi-task-card/design.md` 의 "카드 응답", "하위 작업의 상태"

## 의도 메모

- 머리 셈은 스펙 예시 두 꼴을 그대로 쓴다. "가운데" 와 "중" 이 섞이는 것은 스펙 REQ13 과 REQ5 의 문장을 그대로 따른 의도다.

  | 카드 상태 | 줄 조합 | 머리 셈 |
  | --- | --- | --- |
  | 진행 중, 확인 필요 | 실패, 못 함, 그만둠 없음 | `3건 가운데 1건 끝남` |
  | 진행 중, 확인 필요 | 줄 그만두기 뒤처럼 실패, 못 함, 그만둠이 섞임 | `3건 가운데 1건 끝남, 1건 그만둠` |
  | 끝남, 실패, 그만둠 | 실패, 못 함, 그만둠이 섞임(끝남이 0건이어도) | `4건 중 1건 실패, 1건 못 함`, `2건 중 2건 실패` |
  | 끝남 | 모두 끝남 | `3건 가운데 3건 끝남` |

- 일 이름은 `workTitle`, 없으면 "맡긴 일"(DECISION53). 설계 PR 나눔은 일 이름을 PR2-3 몫으로 적었지만, 여러 줄 카드의 머리에 첫 줄의 에이전트 이름("쇼핑 담당에게 맡긴 일")을 보이면 일을 잘못 부르므로 머리 셈과 함께 이 PR 이 앞당긴다. 하위 작업이 하나인 일 카드는 지금 카드 모양을 그대로 쓴다(DECISION12, REQ11 은 PR2-3).
- "확인할 일" 은 확인 필요 카드마다 1이 아니라 그 카드의 확인 필요 줄 수(최소 1)다. `needing` 은 줄마다 그 카드 열쇠를 넣어 셈과 이동을 함께 유지한다. 셈이 여럿이어도 모두 같은 카드이고 카드 밖의 것이 없으면 그 카드로 간다.
- 기각: 줄 상태 문구를 서버에서 받기. 서버는 상태 값만 주고 문구는 화면 소유다(rule-58).

## 작업 항목

### 1. `web/src/lib/work-card.ts`(신규)

- `SubtaskLineState` 유니언과 `SubtaskLine` 타입(`subtaskId`, `name`, `agent`, `state`, `progress`, `handoffIds`, `approvalIds`).
- `safeSubtaskLines(value: unknown): SubtaskLine[]` 모양이 틀린 줄은 버린다. `progress` 읽기는 `task-progress.ts` 의 `safeProgress` 를 재사용한다.
- `subtaskOpen(state)`, `subtaskStateText(line): string`(스펙 표 문구. 진행 중은 `taskProgressLine` 의 글, 없으면 "진행 중이에요". 브라우저 대기는 `progress.text`, 없으면 "브라우저 차례를 기다려요").
- `isMultiWork(card)`(일 카드이고 줄이 둘 이상), `workCardName(card)`, `workCountText(card)`, `cardNeedsCount(card)`.

### 2. `web/src/lib/task-card.ts`

`TaskCard` 에 `subtasks: SubtaskLine[]`, `workTitle: string | null` 을 더하고 `safeTaskCard` 가 채운다. `withStopped` 는 phase 03 이 바꾼다.

### 3. `web/src/lib/todo.ts`, `web/src/components/chat/use-conversation-todo.tsx`

`progressLine` 의 `card` 를 "needing 이 모두 같은 카드이고 loose 가 0" 이면 그 카드로 바꾼다. 셈은 `needing` 에 `cardNeedsCount(card)` 만큼 열쇠를 넣는다.

### 4. 이 phase 를 검증하는 `web/test/unit/work-card.test.ts`(신규), `web/test/unit/todo.test.ts`

줄 파싱(틀린 줄 버림), 아홉 상태 문구, 머리 셈(위 표의 네 줄과 끝남이 0건인 끝난 카드), 일 이름 기본값, 확인 필요 줄 둘인 카드 하나가 "확인할 일 2건" 이고 누르면 그 카드로 가는 것.

## 검증

```bash
cd web && node --test test/unit/work-card.test.ts test/unit/todo.test.ts test/unit/task-card.test.ts test/unit/open-ask-cards.test.ts test/node/task-stop-route.test.ts test/node/work-stop-route.test.ts
cd web && pnpm typecheck && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/work-card.ts` | 신규 |
| `web/src/lib/task-card.ts` | 수정 (칸과 파서) |
| `web/src/lib/todo.ts` | 수정 (같은 카드로 가기) |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 (줄 단위 셈) |
| `web/test/unit/work-card.test.ts` | 신규 |
| `web/test/unit/todo.test.ts` | 수정 |
| `web/test/unit/task-card.test.ts` | 수정 (일 카드 값의 줄을 계약 모양으로) |
| `web/src/lib/task-progress.ts` | 신규 (task-card.ts 의 한 줄 값을 옮김) |
