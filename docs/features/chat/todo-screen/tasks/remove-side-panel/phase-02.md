# Phase 02. 옆 패널과 "할 일" 단추 지우기

**Execution profile**: standard

## 목표

기본 대화의 옆 패널("맡긴 일", "내 브라우저" 탭)과 휴대폰 위 막대, 넓은 화면 머리 줄의 "할 일" 단추를 지우고, 승인 알림과 보관함 넘기기 알림의 진입을 패널 제어에서 떼어 작은 hook 으로 옮긴다.

**범위 외**: 작업 과정 패널과 결과물 패널(`SidePanelTarget` 의 `activity`, `artifact`, Esc 닫기)은 그대로 둔다. 위 막대 한 줄(`progress`)의 셈과 누르면 가는 곳도 그대로다.

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/chat/todo-screen/spec.md`, `docs/features/chat/todo-screen/design.md` 의 "옆 패널 지우기(PR2)"

- 패널은 `use-conversation-todo.tsx` 의 `panel`(`TodoPanel`)과 `entry`("할 일" 단추)로 그려지고, `conversation-session-view.tsx` 가 머리 줄(`ConversationHeader`)과 휴대폰 위 막대(`RoomTopBar`, `live-line.tsx`)에 `entry` 를 넘긴다.
- 알림 진입(`?todo=open`, 보관함 대화의 `?handoff=<다른 대화>`)은 지금 `use-todo-panel-control.ts` 가 패널을 열지 않고 `useFlowTodoSeek` 로 흐름 카드에 간다. 같은 동작을 남긴다.
- 끝난 원고 저장은 PR1 의 "할 일" 화면 완료한 일에 있다. 승인 목록의 지난 저장(`approval-list.tsx` 의 `history`)과 그 펼치기(`content-draft-history.tsx`), 이전 저장 더 읽기(`use-content-draft-jobs.ts` 의 `loadMore`)는 패널만 썼다.
- 챙기는 할 일 절(`use-room-follow-ups.tsx` 의 `section`)은 PR1 의 "할 일" 화면이 대신한다. 열린 할 일 수를 점 provider 에 알리는 `reportOpen` 은 남긴다.
- 기본 대화의 머리 줄은 좌우 3rem 칸의 세 칸 줄이다. 단추만 지우고 오른쪽 칸은 빈 칸으로 남긴다(assistant-presence 설계 DECISION2).

## 의도 메모

- 위 막대의 `TopBarSlot` "actions" 자리 자체(`chat-chrome.tsx`, `mobile-top-bar.tsx`)는 지우지 않는다. 비서 캐릭터 띄우기 PR(#1292)이 같은 파일을 고치고 있어, 빈 자리를 지우는 정리는 충돌만 늘린다.
- 끝난 원고 저장은 흐름에서 계속 빼 둔다(처음부터 끝나 있던 저장은 대화에 다시 쌓지 않는다). 이 화면에서 진행 중으로 본 저장은 끝나도 결과를 보이던 지금 동작을 남긴다.

## 작업 항목

### 1. 지우는 파일

`web/src/components/chat/todo-panel.tsx`, `use-todo-panel-control.ts`, `content-draft-history.tsx`, `web/test/browser/todo-panel.spec.ts`.

### 2. `web/src/components/chat/use-flow-entry.ts` (신규)

`useTodoPanelControl` 의 진입 처리만 옮긴다. 입력 `{ conversationId, ready, onEntry }`. `?todo=open` 이나 `?todo=<공개 번호>`, 보관함 대화의 `?handoff=<다른 대화>` 면 `ready` 뒤 `onEntry` 를 부르고 주소에서 그 값을 지운다. 탭 바꾸기와 패널 닫기는 없다.

### 3. `use-conversation-todo.tsx`

`openTodo`, `closePanel`, `todo` 본문, `hasContent`, `showInFlow`, `entry`, `panel`, `panelTarget` 인자를 없애고 `useFlowEntry` 를 부른다. 맡긴 일 카드의 `setPanelTarget`(작업 과정 패널을 여는 데 쓴다)은 남긴다. 머리 주석을 지금 동작으로 고친다.

### 4. `conversation-session-types.ts`, `conversation-session-view.tsx`, `conversation-header.tsx`, `live-line.tsx`

`TodoPanelTarget` 갈래를 지운다. `ConversationHeader` 와 `RoomTopBar` 의 `entry` 를 지우고, `RoomHeader` 의 오른쪽 칸은 `<span aria-hidden="true" />` 로 둔다. `{todo.panel}` 을 지운다.

### 5. `approval-list.tsx`, `use-content-draft-jobs.ts`, `use-room-follow-ups.tsx`, `todo-entry-focus.ts`

- `history`, `openedFor`, `ContentDraftHistory` 를 지운다.
- `useContentDraftJobs` 는 첫 페이지만 읽는다(`older`, `next`, `paged`, `loadingMore`, `loadMore` 를 지운다).
- `section`, `panelCount`, 할 일 더하기 창 상태를 지운다.
- 쓰는 곳이 없어지는 `focusVisible` 을 지운다.

### 6. 브라우저 테스트와 화면 사진

- `helpers.ts` 의 `todoEntry`, `openTodo` 를 지운다.
- `todo-panel.spec.ts` 를 지우며 남길 확인을 옮긴다. `?todo=open` 진입이 흐름 카드로 가고 주소에서 지움, 기다리는 일이 없으면 대화만 연다는 사례는 `approval-card.spec.ts` 로, 넘기기 카드의 "다 했어요" 와 결제 단추 사례는 `handoff-card.spec.ts` 에 이미 있는지 보고 없으면 옮긴다. 패널을 열었다 닫는 사례는 지운다.
- `shell.spec.ts` 와 `assistant-presence.spec.ts` 는 "할 일" 단추가 없음을 확인하게 고친다.
- `room-follow-ups.spec.ts` 의 보관함 대화 진입 사례("살펴보기 넘기기 알림으로 들어오면 기본 대화의 카드로 간다", 보관함 승인 진입)는 남기고, 넘기기 사례에는 `handoff-screen` 이 0개인지 확인을 더한다. 패널 할 일 절 사례는 할 일 화면(`todo-screen.spec.ts`)에 같은 확인이 있으면 지우고, 점은 탭 바의 "할 일" 곳 점(`todo-screen.spec.ts` 의 확인 방식)으로 바꾼다.
- `content-snapshot-save.spec.ts` 의 지난 저장 펼치기와 더 읽기 사례는 지우고, 끝난 저장이 대화에 다시 쌓이지 않는 확인만 남긴다.
- `task-card.spec.ts`, `ask-card.spec.ts`, `stop.spec.ts`, `login-card.spec.ts`, `approval-card.spec.ts` 의 패널 확인은 지우거나 패널이 없다는 확인으로 바꾼다. `stop.spec.ts` 가 "할 일" 단추로 풀이를 띄우던 사례는 다른 단추로 바꾼다.
- `test/screenshots/tour.shots.ts` 의 패널 사진을 지운다.

### 7. 옆 패널을 설명하는 코드 주석(rule-53)

`lib/notification.ts` 의 진입 설명, `approval-list.tsx` 머리 주석, `use-conversation-todo.tsx` 머리 주석을 지금 동작으로 고친다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:node
cd web && pnpm test:browser approval-card.spec.ts room-follow-ups.spec.ts content-snapshot-save.spec.ts task-card.spec.ts ask-card.spec.ts stop.spec.ts shell.spec.ts login-card.spec.ts assistant-presence.spec.ts todo-screen.spec.ts handoff-card.spec.ts
cd web && pnpm test:browser artifact.spec.ts activity-panel.spec.ts
grep -rn '"todo-entry"\|TodoPanel\|openTodo\|todoEntry\|useTodoPanelControl\|handoff-panel\|ContentDraftHistory' web/src web/test
```

마지막 grep 은 아무것도 내지 않아야 한다. 패널이 없다는 확인(`getByTestId("todo-panel")` 이 0개)은 테스트에 남아도 된다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/todo-panel.tsx` | 삭제 |
| `web/src/components/chat/use-todo-panel-control.ts` | 삭제 |
| `web/src/components/chat/content-draft-history.tsx` | 삭제 |
| `web/src/components/chat/use-flow-entry.ts` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/conversation-session-types.ts` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/chat/live-line.tsx` | 수정 |
| `web/src/components/chat/approval-list.tsx` | 수정 |
| `web/src/components/chat/use-content-draft-jobs.ts` | 수정 |
| `web/src/components/chat/use-room-follow-ups.tsx` | 수정 |
| `web/src/components/chat/todo-entry-focus.ts` | 수정 |
| `web/test/browser/todo-panel.spec.ts` | 삭제 (`flow-entry.spec.ts` 로 옮김) |
| `web/test/browser/flow-entry.spec.ts` | 신규 (패널 사례를 빼고 흐름 진입과 넘기기 카드 단추 사례를 옮김) |
| `web/test/browser/helpers.ts` | 수정 |
| `web/test/browser/room-follow-ups.spec.ts` | 수정 |
| `web/test/browser/content-snapshot-save.spec.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 |
| `web/test/browser/ask-card.spec.ts` | 수정 |
| `web/test/browser/stop.spec.ts` | 수정 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/assistant-presence.spec.ts` | 수정 |
| `web/test/screenshots/tour.shots.ts` | 수정 |
| `web/src/lib/notification.ts` | 수정 (주석) |
| `web/src/components/chat/follow-up-card.tsx` | 수정 (주석) |
| `web/src/components/chat/task-stop-actions.ts` | 수정 (주석) |
