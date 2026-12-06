# Phase 03. 큰 작업 카드 화면

**Execution profile**: standard

## 목표

하위 작업이 둘 이상인 일 카드를 일 이름과 셈이 있는 머리, 하위 작업 줄로 그린다. 끝난 줄은 펼쳐 결과 글을 보고, 끝나지 않은 줄은 그 줄만 그만둔다. 줄 안에 그 줄의 로그인, 넘기기, 승인 카드를 그린다.

**범위 외**: 보고로 그리는 결과 보기(바뀐 칸, 행동 단추, 작업 과정 보기, 일 종류 아이콘, 줄의 결과 한 줄, DECISION56 형식의 지난 시간)와 질문 카드는 PR2-3 과 질문 카드 화면이 맡는다. 하위 작업이 하나인 일 카드의 모양은 바꾸지 않는다. 대화로 고쳐 다시 도는 줄의 옛 결과 펼치기(DECISION32)는 이 PR 이 다루지 않는다. 다시 도는 줄은 끝남이 아니라 펼칠 수 없다.

## 컨텍스트

- 지금 카드 부품은 `web/src/components/chat/task-card.tsx` 의 `TaskCardView` 다. 카드 안 넘기기와 로그인 카드는 `TaskCardActions.handoffsOf`, `loginCardsOf` 가 카드를 받아 카드의 `handoffIds` 로 고른다. 승인은 `renderApproval(id)` 이고 상태와 상관없이 그린다. `use-conversation-todo.tsx` 는 카드의 모든 `approvalIds` 를 카드 밖 승인 목록에서 뺀다.
- 카드 머리 그만두기는 `task-card-menu.tsx` 의 `⋯` 메뉴와 `task-stop-actions.ts` 의 `stopWork` 가 이미 한다(PR1-4). 답 문구는 `task-card.ts` 의 `taskStopNotice` 다.
- 위 막대 한 줄과 알림 진입은 `data-testid="task-card"`, `data-task-key`, `data-flow-todo` 로 카드를 찾는다(`task-stop-actions.ts` 의 `scrollToTask`, `use-chat-place-entry.ts`, `todo-entry-focus.ts`).
- 카드 목록 훅 `use-conversation-tasks.ts` 의 `applyStop` 은 카드 전체를 그만둔 것으로 접는다. `withStopped`(`task-card.ts`)는 그만둔 카드의 넘기기와 한 줄을 비운다.
- 맨 아래 따라가기 신호 `tasksVersion`(`use-conversation-todo.tsx`)은 카드 상태만 열쇠로 쓴다.
- 결과 글은 맡은 에이전트가 쓴 글이라 `@/components/chat/markdown` 의 `Markdown` 으로 그린다(rule-57). 화면 문구는 해요체(rule-58), 색은 테마 토큰만 쓴다(rule-56).
- 기존 `web/test/browser/task-card.spec.ts` 의 `workCard` 대역은 계약에 없는 줄 모양(`title`, `status`)이라 새 파서가 줄을 버린다. 이 대역을 계약 모양의 하위 작업 하나로 고쳐 "하위 작업 하나인 일 카드는 지금 카드 모양" 을 본다.

**요구사항**: REQ2(줄 목록과 상태가 바뀌어도 새 메시지 없음), REQ5(줄 상태 문구, 줄 안의 카드, 머리 셈, 결과를 정리하는 중), REQ6(끝난 줄의 결과 펼치기, "결과 보기"), REQ7(줄과 머리의 그만두기), REQ9(위 막대 셈과 이동)

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 REQ2, REQ5, REQ6, REQ7, REQ9, DECISION11, DECISION19, DECISION27, DECISION45, DECISION53. `docs/features/agent/multi-task-card/design.md` 의 "카드 응답", "그만두기", "줄 읽기 API", "함께 고치는 문서"

## 의도 메모

- 카드 부품은 감싸는 `TaskCardView` 가 고른다. 지금 부품을 `SingleTaskCardView` 로 두고 `isMultiWork` 면 새 `WorkCardView` 를 그린다. 한 부품 안에서 줄 수로 갈라 hook 순서가 바뀌지 않게 한다. 새 카드도 `data-testid="task-card"`, `data-task-key`, `data-state`, `data-flow-todo` 를 그대로 단다.
- 머리: 일 이름(`workCardName`), 상태 글(`taskStateText`), 머리 셈(`workCountText`), 진행 중이면 지금 `taskElapsedText` 의 "N분째", 끝남이면 "결과 보기", `⋯` 메뉴. 결과를 정리하는 중이면 머리 아래 한 줄이 "결과를 정리하고 있어요" 다(`taskProgressLine(null, true, true)`, DECISION19). 다시 전달 단추는 지금 카드처럼 머리 아래다.
- 진행 중과 확인 필요 카드는 줄을 늘 보인다. 끝난 카드(끝남, 실패, 그만둠)는 한 줄로 접고 "작업 목록 보기" 로 펼치고 "접기" 로 접는다(DECISION45, REQ7 의 "이미 끝난 줄의 결과는 펼쳐 볼 수 있다"). 보고가 있으면 접지 않는 규칙(DECISION46, DECISION53)은 PR2-3 이 더한다.
- 줄: 맡은 에이전트 이름표와 줄 이름, 상태 문구(`subtaskStateText`). 끝남인 줄만 펼칠 수 있고 펼칠 때 결과 글을 한 번 읽는다. 글이 없으면 "결과 글이 없어요", 읽지 못하면 "결과를 불러오지 못했어요" 를 줄 안에 보인다.
- 줄 안의 카드: 확인 필요인 줄은 그 줄의 로그인과 넘기기 카드를 보인다. 승인 카드는 줄이 보이는 동안 줄의 상태와 상관없이 그 줄 안에 그린다(승인한 실행과 그만둔 줄의 거절된 승인도 보인다). 줄이 접혀 안 보이는 끝난 카드는 카드의 `approvalIds` 를 머리 아래에 그려 승인이 늘 한 번 보이게 한다.
- 줄 그만두기: 끝나지 않은 줄(`subtaskOpen`)에만 "그만두기" 단추를 두고 확인 창을 거친다. 확인 창 제목은 "이 작업을 그만둘까요?", 설명은 "이 작업 뒤에 이어지는 작업도 함께 그만둬요. 다른 작업은 계속해요." 다. 답이 오면 답의 카드로 바꾼다(`applyCard`, 카드가 비면 다시 읽기만). `STOPPED` 는 줄이 "그만뒀어요" 가 되어 글이 없고, `ALREADY_ENDED` 와 `APPROVED_RUNNING` 은 `taskStopNotice` 의 글을 그 줄 안에 보인다. 실패 답은 확인 창에 오류 글을 보이고 창을 닫지 않는다(지금 `TaskCardMenu` 와 같다).
- 머리 그만두기 직후 서버가 아직 진행 중으로 읽어도 `withStopped` 가 끝나지 않은 줄을 그만둠으로, 줄의 넘기기와 한 줄을 비운다. 접힌 그만둔 카드를 펼쳐도 옛 넘기기 카드가 보이지 않는다.
- `tasksVersion` 에 줄 번호와 줄 상태를 더해 줄이 바뀌면 맨 아래 따라가기가 다시 잰다.
- 기각: 줄 그만두기를 `⋯` 메뉴에 넣기. 스펙이 줄의 "그만두기" 를 단추로 정했다(REQ7, DECISION11).

## 작업 항목

### 1. 화면 부품

- `web/src/components/chat/work-card.tsx`(신규): 머리, 접힘과 펼침, 결과를 정리하는 중, 다시 전달 단추, 접힌 카드의 승인.
- `web/src/components/chat/work-subtask-row.tsx`(신규): 줄 이름, 맡은 에이전트, 상태 문구, 그만두기 단추와 확인 창, 답 글, 끝난 줄의 결과 펼치기, 줄의 로그인, 넘기기, 승인 카드.
- `web/src/components/chat/task-card.tsx`: 감싸는 `TaskCardView`, `TaskCardActions` 의 `handoffsOf`, `loginCardsOf` 를 넘기기 번호 목록으로 받게 바꾸고 `onStopSubtask`, `subtaskResult` 를 더한다.
- `web/src/lib/task-card.ts`: `withStopped` 가 끝나지 않은 줄을 그만둠으로 바꾼다.
- `web/src/components/chat/task-stop-actions.ts`, `use-conversation-tasks.ts`, `use-conversation-todo.tsx`: 줄 그만두기와 결과 읽기, `applyCard`, `tasksVersion`.

### 2. 이 phase 를 검증하는 테스트

- `web/test/unit/task-card.test.ts`: `withStopped` 가 끝나지 않은 줄만 그만둠으로 바꾼다.
- `web/test/browser/task-card.spec.ts`: 일 카드 대역을 계약 모양의 하위 작업 하나로 고친다.
- `web/test/browser/work-card.spec.ts`(신규). 넓은 화면과 360px 에서 아래를 본다.
  - 하위 작업 셋인 진행 중 카드: 머리에 일 이름과 `3건 가운데 1건 끝남`, 줄 셋의 이름, 맡은 에이전트, 상태 문구. 끝나지 않은 줄에만 "그만두기". 위 막대 "맡긴 일 1건 진행 중" 을 누르면 그 카드로 간다. 카드 응답이 바뀌어도 대화 메시지 수가 그대로다.
  - 확인 필요 줄 둘(하나는 넘기기, 하나는 승인): 위 막대 "확인할 일 2건", 넘기기 카드와 승인 카드가 각자 그 줄 안에 보인다.
  - 끝난 줄을 펼치면 결과 글이 보이고, 결과 읽기가 실패하면 "결과를 불러오지 못했어요" 다.
  - 줄의 "그만두기" 는 확인 창을 거쳐 줄 그만두기 경로를 한 번 부르고 그 줄이 "그만뒀어요" 가 되며 카드는 진행 중이다. 답이 `APPROVED_RUNNING` 이면 그 줄에 "승인한 작업을 마무리하는 중이에요" 가 보인다.
  - 머리의 `⋯` 그만두기는 일 그만두기 경로를 부르고 카드가 "그만뒀어요" 로 접히며, "작업 목록 보기" 로 펼치면 끝난 줄의 결과가 보인다(DECISION27).
  - 결과를 정리하는 중인 카드는 머리 아래 "결과를 정리하고 있어요" 다.
  - 끝난 카드는 한 줄로 접히고 머리에 `4건 중 1건 실패, 1건 못 함`, "결과 보기" 를 누르면 결과 답으로 간다. 결과 답이 실패한 카드에는 "결과 다시 전달" 이 있다.

## 검증

```bash
cd web && node --test test/unit/work-card.test.ts test/unit/todo.test.ts test/unit/task-card.test.ts test/node/subtask-routes.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && pnpm test:browser work-card.spec.ts task-card.spec.ts todo-screen.spec.ts approval-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/work-card.tsx` | 신규 |
| `web/src/components/chat/work-subtask-row.tsx` | 신규 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/lib/task-card.ts` | 수정 (withStopped) |
| `web/src/components/chat/task-stop-actions.ts` | 수정 |
| `web/src/components/chat/use-conversation-tasks.ts` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/test/unit/task-card.test.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 (일 카드 대역) |
| `web/test/browser/work-card.spec.ts` | 신규 |
| `docs/features/chat/chat/README.md` | 수정 ("맡긴 일 카드" 의 큰 작업 카드) |
| `docs/features/chat/single-chat-ui/README.md` | 수정 (위 막대의 확인할 일 셈과 이동) |
| `docs/features/browser/user-browser/README.md` | 수정 (위 막대 셈) |
| `docs/features/agent/multi-task-card/README.md` | 수정 (구현한 단계) |
| `docs/features/agent/multi-task-card/design.md` | 수정 (구현한 단계) |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 하위 작업 셋인 진행 중 일 카드 응답(대역) | 대화를 열고 카드 응답을 바꿔 다시 읽게 한다 | 답 아래 카드 하나에 세 줄(이름, 맡은 에이전트, 상태 문구), 대화 메시지 수 그대로 | 로컬 브라우저 테스트(넓은 화면, 360px), `web/test/browser/work-card.spec.ts` | worker | 없음 | PR 전 |
| REQ5 | 확인 필요 줄 둘, 실패와 못 함 줄이 있는 끝난 카드, 결과를 정리하는 카드 응답 | 대화를 연다 | 줄 안에 넘기기와 승인 카드, 끝난 카드 머리 `4건 중 1건 실패, 1건 못 함`, 정리 중 카드의 "결과를 정리하고 있어요" | 같은 브라우저 테스트와 `web/test/unit/work-card.test.ts` | worker | 없음 | PR 전 |
| REQ6 | 끝난 줄이 있는 카드와 줄 결과 API 대역 | 끝난 줄을 펼치고, 끝난 카드의 "결과 보기" 를 누른다 | 결과 글이 보이고 읽기 실패면 "결과를 불러오지 못했어요", "결과 보기" 가 결과 답으로 간다 | 같은 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ7 | 진행 중 줄이 있는 카드와 줄, 일 그만두기 API 대역 | 줄의 그만두기와 머리 `⋯` 의 그만두기를 확인한다 | 줄 그만두기 경로를 한 번 부르고 그 줄만 그만둠, 머리 그만두기는 카드를 그만둠으로 접고 펼치면 끝난 줄의 결과가 보인다 | 같은 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ9 | 위와 같다 | 위 막대 한 줄을 읽고 누른다 | 진행 중 카드 하나면 "맡긴 일 1건 진행 중", 확인 필요 줄 둘이면 "확인할 일 2건", 누르면 그 카드로 간다 | 같은 브라우저 테스트와 `web/test/unit/todo.test.ts` | worker | 없음 | PR 전 |
