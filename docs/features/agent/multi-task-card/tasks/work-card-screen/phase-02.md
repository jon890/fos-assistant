# Phase 02. 큰 작업 카드 화면

**Execution profile**: standard

## 목표

하위 작업이 둘 이상인 일 카드를 일 이름과 셈이 있는 머리, 하위 작업 줄로 그린다. 끝난 줄은 펼쳐 결과 글을 보고, 끝나지 않은 줄은 그 줄만 그만둔다. 확인 필요인 줄 안에 그 줄의 로그인, 넘기기, 승인 카드를 그린다.

**범위 외**: 보고로 그리는 결과 보기(바뀐 칸, 행동 단추, 작업 과정 보기, 일 종류 아이콘)와 질문 카드는 PR2-3 과 질문 카드 화면이 맡는다. 하위 작업이 하나인 일 카드의 모양은 바꾸지 않는다.

## 컨텍스트

- 지금 카드 부품은 `web/src/components/chat/task-card.tsx` 의 `TaskCardView` 다. 카드 안 넘기기와 로그인 카드는 `TaskCardActions.handoffsOf`, `loginCardsOf` 가 카드를 받아 카드의 `handoffIds` 로 고른다. 승인은 `renderApproval(id)` 다.
- 카드 머리 그만두기는 `task-card-menu.tsx` 의 `⋯` 메뉴와 `task-stop-actions.ts` 의 `stopWork` 가 이미 한다(PR1-4).
- 서버 API: `POST /api/v1/chat/conversations/{c}/works/{w}/subtasks/{s}/stop`(답은 `TaskStopView`, 카드는 그만둔 뒤의 일 카드), `GET .../works/{w}/subtasks/{s}/result`(`subtaskId`, `status`, `text`). 웹 라우트는 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/stop/route.ts` 의 꼴(rule-55, 같은 출처 검사, 번호 검사, 모양 검사)을 따른다.
- 결과 글은 맡은 에이전트가 쓴 글이라 `@/components/chat/markdown` 의 `Markdown` 으로 그린다(rule-57). 화면 문구는 해요체(rule-58), 색은 테마 토큰만 쓴다(rule-56).
- 카드 목록 훅 `use-conversation-tasks.ts` 의 `applyStop` 은 카드 전체를 그만둔 것으로 접는다. 줄 그만두기는 카드를 접지 않고 답의 카드로 바꾸기만 한다.
- 브라우저 테스트는 `web/test/browser/task-card.spec.ts`(747줄)의 꼴을 따르되 새 파일 `web/test/browser/work-card.spec.ts` 에 둔다. 카드 목록과 줄 API 는 `page.route` 로 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 360px 이다.

**요구사항**: REQ2(줄 목록과 상태가 바뀌어도 새 메시지 없음), REQ5(줄 상태 문구, 확인 필요 줄 안의 카드, 머리 셈), REQ6(끝난 줄의 결과 펼치기, "결과 보기"), REQ7(줄과 머리의 그만두기), REQ9(위 막대 셈)

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 REQ2, REQ5, REQ6, REQ7, REQ9, DECISION11, DECISION27, DECISION45, DECISION53. `docs/features/agent/multi-task-card/design.md` 의 "카드 응답", "그만두기", "줄 읽기 API", "함께 고치는 문서"

## 의도 메모

- 카드 부품은 `TaskCardView` 를 감싸는 쪽이 고른다. 한 부품 안에서 줄 수로 갈라 hook 순서가 바뀌지 않게, 지금 부품을 `SingleTaskCardView` 로 두고 `isMultiWork` 면 새 `WorkCardView` 를 그린다.
- 끝난 여러 줄 카드는 한 줄로 접고 "작업 보기" 로 펼쳐 줄과 끝난 줄의 결과를 본다(DECISION45, REQ7 의 "이미 끝난 줄의 결과는 펼쳐 볼 수 있다"). 보고가 있으면 접지 않는 규칙(DECISION46, DECISION53)은 PR2-3 이 더한다.
- 확인 필요인 줄은 펼친 채 그 줄의 카드를 보인다. 진행 중 카드의 줄은 늘 보인다.
- 결과 글은 펼칠 때 한 번 읽고 그 줄이 보이는 동안 다시 읽지 않는다. 읽지 못하면 줄 안에 "결과를 불러오지 못했어요" 를 보인다.
- 기각: 줄 그만두기를 `⋯` 메뉴에 넣기. 스펙이 "줄의 그만두기" 를 단추로 정했다(REQ7, DECISION11).

## 작업 항목

### 1. 웹 라우트와 API 함수

- `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/stop/route.ts`(신규): 일 그만두기 라우트와 같은 검사와 답.
- `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/result/route.ts`(신규): GET, 모양 검사 `safeSubtaskResult`(`work-card.ts`).
- `web/src/lib/handoff-api.ts`: `stopSubtask`, `readSubtaskResult`.

### 2. 화면 부품

- `web/src/components/chat/work-card.tsx`(신규): 머리(일 이름, 상태, 셈, N분째, 결과 보기, `⋯`), 접힘과 펼침, 다시 전달 단추.
- `web/src/components/chat/work-subtask-row.tsx`(신규): 줄 이름, 맡은 에이전트, 상태 문구, 그만두기 단추와 확인 창, 끝난 줄의 결과 펼치기, 확인 필요 줄의 로그인, 넘기기, 승인 카드.
- `web/src/components/chat/task-card.tsx`: 감싸는 `TaskCardView` 와 `TaskCardActions` 의 `handoffsOf`, `loginCardsOf` 를 넘기기 번호 목록으로 받게 바꾸고 `onStopSubtask`, `subtaskResult` 를 더한다.
- `web/src/components/chat/task-stop-actions.ts`, `use-conversation-tasks.ts`, `use-conversation-todo.tsx`: 줄 그만두기를 부르고 답의 카드로 바꾸는 `applyCard`.

### 3. 라우트 Node 테스트 `web/test/node/subtask-routes.test.ts`(신규)

`web/test/node/work-stop-route.test.ts` 의 꼴로 두 라우트의 번호 검사, 같은 출처 검사, 모양이 틀린 답의 502 를 본다.

### 4. 이 phase 를 검증하는 `web/test/browser/work-card.spec.ts`(신규)

넓은 화면과 360px 에서 아래를 본다.

- 하위 작업 셋인 진행 중 카드: 머리에 일 이름과 `3건 가운데 1건 끝남`, 줄 셋의 이름, 맡은 에이전트, 상태 문구. 위 막대 "맡긴 일 1건 진행 중". 카드 응답이 바뀌어도 대화 메시지 수가 그대로다.
- 확인 필요 줄 둘: 위 막대 "확인할 일 2건", 그 줄 안에 넘기기 카드.
- 끝난 줄을 펼치면 결과 글이 보인다.
- 줄의 "그만두기" 는 확인 창을 거쳐 줄 그만두기 경로를 한 번 부르고 그 줄이 "그만뒀어요" 가 되며 카드는 진행 중이다.
- 끝난 카드는 한 줄로 접히고 머리에 `4건 중 1건 실패, 1건 못 함`, 펼치면 줄과 끝난 줄의 결과가 보이고 "결과 보기" 가 있다.

## 검증

```bash
cd web && node --test test/unit/work-card.test.ts test/unit/todo.test.ts test/unit/task-card.test.ts test/node/subtask-routes.test.ts test/node/work-stop-route.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && pnpm test:browser work-card.spec.ts task-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/stop/route.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/result/route.ts` | 신규 |
| `web/src/lib/handoff-api.ts` | 수정 |
| `web/src/lib/work-card.ts` | 수정 (결과 모양 검사) |
| `web/src/components/chat/work-card.tsx` | 신규 |
| `web/src/components/chat/work-subtask-row.tsx` | 신규 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/components/chat/task-stop-actions.ts` | 수정 |
| `web/src/components/chat/use-conversation-tasks.ts` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/test/browser/work-card.spec.ts` | 신규 |
| `docs/features/chat/chat/README.md` | 수정 ("맡긴 일 카드" 의 큰 작업 카드) |
| `docs/features/browser/user-browser/README.md` | 수정 (위 막대 셈) |
| `docs/features/agent/multi-task-card/README.md` | 수정 (구현한 단계) |
| `docs/features/agent/multi-task-card/design.md` | 수정 (구현한 단계) |
| `web/test/node/subtask-routes.test.ts` | 신규 |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 하위 작업 셋인 진행 중 일 카드 응답(대역) | 대화를 열고 카드 응답을 바꿔 다시 읽게 한다 | 답 아래 카드 하나에 세 줄(이름, 맡은 에이전트, 상태 문구), 대화 메시지 수 그대로 | 로컬 브라우저 테스트(넓은 화면, 360px), `web/test/browser/work-card.spec.ts` | worker | 없음 | PR 전 |
| REQ5 | 확인 필요 줄 둘과 실패, 못 함 줄이 있는 카드 응답 | 대화를 연다 | 확인 필요 줄 안에 넘기기 카드, 끝난 카드 머리 `4건 중 1건 실패, 1건 못 함` | 같은 브라우저 테스트와 `web/test/unit/work-card.test.ts` | worker | 없음 | PR 전 |
| REQ6 | 끝난 줄이 있는 카드와 줄 결과 API 대역 | 끝난 줄을 펼친다 | 결과 글이 보이고, 끝난 카드의 "결과 보기" 가 있다 | 같은 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ7 | 진행 중 줄이 있는 카드와 줄 그만두기 API 대역 | 줄의 그만두기를 눌러 확인한다 | 줄 그만두기 경로를 한 번 부르고 그 줄이 그만둠, 카드는 진행 중 | 같은 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ9 | 위와 같다 | 위 막대 한 줄을 읽는다 | 진행 중 카드 하나면 "맡긴 일 1건 진행 중", 확인 필요 줄 둘이면 "확인할 일 2건" | 같은 브라우저 테스트와 `web/test/unit/todo.test.ts` | worker | 없음 | PR 전 |
