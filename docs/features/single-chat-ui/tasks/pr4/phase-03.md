# Phase 03. 맡긴 일 카드의 「⋯」 메뉴와 그만두기 확인 창

**Execution profile**: standard

## 목표

맡긴 일 카드에 「⋯」 메뉴를 두고 「진행 내역 보기」 와 「그만두기」 를 넣는다. 그만두기는 확인 창을 거쳐 phase-02 의 API 를 부르고 세 답을 화면에 보인다.

**범위 외**: 서버 API(phase-02), 화면 넘기기(phase-04). 위 막대 한 줄과 입력창 위 줄 지우기는 PR1 이다.

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/single-chat-ui/spec.md` 의 REQ9, DECISION11, DECISION28, DECISION29, DECISION38. `docs/features/single-chat-ui/design.md` 의 「그만두기(PR4)」 의 답 표.

- 카드 부품은 `web/src/components/chat/task-card.tsx` 의 `TaskCardView` 다. 대화 안(답 아래)과 옆 패널(`inPanel`)이 같은 부품을 쓴다. 카드 값과 상태 글은 `web/src/lib/task-card.ts` 가 갖고 Node 테스트(`web/test/unit/task-card.test.ts`)가 읽는 모듈이라 상대 import 를 쓴다(rule-59).
- 카드 행동 묶음 `TaskCardActions` 는 `web/src/components/chat/use-conversation-todo.tsx` 가 만든다. 그 파일은 398줄이고 웹 상한은 400줄이다(`scripts/checks/check-file-length.mjs`). 새 상태와 확인 창은 새 파일에 두고 그 파일에는 행동을 잇는 줄만 더한다.
- 카드 목록은 `use-conversation-tasks.ts` 가 읽는다. 다시 읽는 계기는 `refreshKey` 와 `ticks` 다. 승인 거절과 넘기기 닫기는 `ConnectorActionChanged` 사건으로, 실행 끝남은 맡긴 줄의 상태 사건으로 다시 읽게 된다.
- 작업 과정 패널은 `setPanelTarget({ kind: "activity", target: { mode: "saved", executionId } })` 로 연다(`conversation-session-view.tsx` 의 `onOpenSaved` 와 같은 값). `use-conversation-todo.tsx` 는 이미 `setPanelTarget` 을 받는다.
- 「⋯」 와 확인 창의 기존 모양은 `web/src/components/shell/conversation-nav.tsx` 의 대화 메뉴(`DropdownMenu modal={false}`, `TooltipButton`, `Ellipsis`)와 「대화 지우기」 확인 창(`AlertDialog`, `AlertDialogCancel` 에 첫 초점)이다.
- 서버 라우트는 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/close/route.ts` 의 모양을 따른다(rule-55). 라우트 Node 테스트는 `web/test/node/handoff-route.test.ts` 의 모양을 따른다.

## 의도 메모

- 답이 `STOPPED` 인데 다시 읽은 카드가 아직 `RUNNING` 이면(서버가 `STOP_WAIT` 안에 `CANCELLED` 를 적지 못함) 화면은 그 카드를 「그만뒀어요」 로 보인다. 그 뒤 서버 카드가 `SUCCEEDED` 나 `FAILED` 로 바뀌면 서버 값을 따른다(설계 「실패와 일관성」 의 「그만두기와 끝나기가 겹친다」)
- 답이 `ALREADY_ENDED` 인데 답의 카드가 진행 중이나 확인 필요면(다른 창이 멈추는 중이었다) 그 카드도 그만둔 카드로 보인다
- `ALREADY_ENDED` 와 `APPROVED_RUNNING` 의 글은 누른 쪽 카드 안 한 줄로 보이고, 그 카드의 상태가 바뀌면 지운다. 대화 안 카드와 옆 패널 카드는 따로 그려지므로 누른 쪽에만 보인다. 알림 줄이나 토스트를 새로 만들지 않는다
- 서버가 「그만뒀어요」 카드의 `approvalIds` 에 거절한 승인을 넣으므로, 접힌 카드라도 `approvalIds` 가 있으면 대화 안 카드에 승인 카드(「거절됨」)를 그린다. 지금 부품도 상태와 상관없이 그린다
- 메뉴는 대화 안 카드와 옆 패널 카드 모두에 둔다. 「진행 내역 보기」 는 기준 실행 번호(`taskId`)로 연다
- 기각: 카드마다 그만두기 단추를 바로 두기. 스펙 DECISION11 이 「⋯」 안에 두고 확인 창을 거치게 했다

## 작업 항목

### 1. `web/src/lib/task-card.ts` 의 메뉴 항목과 그만두기 답

- `taskMenu(state: TaskCardState): ("history" | "stop")[]` — 진행 중과 확인 필요는 둘 다, 끝남·실패·그만둠은 `history` 만이다.
- `type TaskStopResult = "STOPPED" | "ALREADY_ENDED" | "APPROVED_RUNNING"` 와 `safeTaskStop(value: unknown): { result: TaskStopResult; card: TaskCard | null } | null` — 모양이 틀리면 null. `card` 는 기존 `safeTaskCard` 로 읽는다.
- `taskStopNotice(result): string | null` — `ALREADY_ENDED` 는 「이미 끝났어요」, `APPROVED_RUNNING` 은 「승인한 작업을 마무리하는 중이에요」, `STOPPED` 는 null.

### 2. 서버 라우트와 lib 도우미

- 새 `web/src/app/api/chat/conversations/[conversationId]/tasks/[taskId]/stop/route.ts` 의 `POST`. `taskId` 는 양의 정수 글자만 받고 아니면 `invalidConnectorActionRequest()`. Control Plane 의 같은 경로에 본문 없이 POST 하고, 답을 `safeTaskStop` 으로 읽어 틀리면 502 다.
- `web/src/lib/handoff-api.ts` 에 `stopTask(conversationId, taskId)` 를 더한다(`callConnectorApi`).

### 3. 새 `web/src/components/chat/task-card-menu.tsx`

- `TaskCardMenu({ card, onHistory, onStop })` — `Ellipsis` 단추(`aria-label` 「맡긴 일 메뉴」)와 `DropdownMenu`. 항목은 `taskMenu(card.state)` 를 따른다. 「그만두기」 를 고르면 `AlertDialog` 를 연다. 제목 「이 일을 그만둘까요?」, 설명 「멈춘 일은 다시 시작하지 않아요. 기다리는 승인은 거절돼요.」, 「취소」(첫 초점)와 「그만두기」(destructive, 누르는 동안 loading). 「그만두기」 는 `onStop(card)` 의 Promise 를 기다린 뒤 창을 닫고, 그 결과의 `taskStopNotice` 를 카드 안 한 줄(`data-testid="task-card-notice"`, `role="status"`)로 보이도록 부모에게 돌려준다. 실패하면 창 안에 오류 글을 보이고 창을 닫지 않는다.
- `TaskCardView`(`task-card.tsx`)의 머리 줄 끝에 이 메뉴를 둔다. `TaskCardActions` 에 `onHistory(card)` 와 `onStop(card): Promise<{ ok: true; notice: string | null } | { ok: false; message: string }>` 를 더한다. 알림 글은 `TaskCardView` 의 지역 상태로 그 카드 안에 그린다.

### 4. `use-conversation-tasks.ts` 와 `use-conversation-todo.tsx` 의 연결

- `useConversationTasks` 가 `applyStop(taskId, result, card)` 를 돌려준다. `STOPPED` 이거나, `ALREADY_ENDED` 인데 답의 카드가 진행 중이나 확인 필요면 그 번호를 그만둔 번호 집합에 넣는다. 집합에 있는 카드가 진행 중이나 확인 필요로 읽히면 `state: "STOPPED"`, `progress: null`, `handoffIds: []` 로 바꿔 내보낸다. 그 밖의 답은 답의 카드로 그 카드를 바꾼다. 어느 답이든 다시 읽기(`ticks`)를 올린다.
- `use-conversation-todo.tsx` 의 `taskActions` 에 `onHistory`(작업 과정 패널을 `taskId` 로 연다)와 `onStop`(`stopTask` 를 부르고 `applyStop` 한 뒤 알림 글을 돌려준다)을 더한다. 이 둘을 만드는 함수 `taskStopActions({ conversationId, setPanelTarget, applyStop })` 는 새 파일 `web/src/components/chat/task-stop-actions.ts` 에 둔다. `use-conversation-todo.tsx` 의 여유가 2줄뿐이라, 그 파일 맨 위의 `scrollToTask` 함수(7줄)도 같은 새 파일로 옮겨 import 한다. 커밋 전에 `node scripts/checks/check-file-length.mjs` 로 400줄 안인지 본다.

### 5. 이 phase 를 검증하는 테스트

- `web/test/browser/task-card.spec.ts` 의 「휴대폰 폭에서 카드의 작은 단추는…44px 이상이다」 사례에 「⋯」 단추를 더한다.
- `web/test/unit/task-card.test.ts` 에 `taskMenu` 의 상태별 항목, `safeTaskStop` 의 정상과 틀린 모양, `taskStopNotice` 의 글을 더한다.
- 새 `web/test/node/task-stop-route.test.ts` — `handoff-route.test.ts` 처럼 Control Plane 호출을 대역해, 틀린 `taskId` 는 400, 정상 답은 그대로, 모양이 틀린 답은 502 를 본다.
- `web/test/browser/task-card.spec.ts` 에 사례를 더한다. 카드 목록과 그만두기 답은 `page.route` 로 대역한다.
  - 진행 중과 확인 필요 카드의 「⋯」 에 「진행 내역 보기」 와 「그만두기」 가 있고, 끝난·실패·그만둔 카드에는 「진행 내역 보기」 만 있다
  - 그만둔 카드의 `approvalIds` 에 있는 거절된 승인이 접힌 카드 안에 「거절됨」 승인 카드로 보인다
  - 답이 `ALREADY_ENDED` 인데 답의 카드가 진행 중이면 그 카드가 「그만뒀어요」 로 보이고 「이미 끝났어요」 가 함께 보인다
  - 「진행 내역 보기」 는 작업 과정 패널을 연다(패널 제목 「작업 과정」, 실행 트리 읽기 경로가 `taskId` 로 불린다)
  - 「그만두기」 → 확인 창 「취소」 는 아무것도 부르지 않는다. 확인하면 stop 경로가 한 번 불리고 카드가 「그만뒀어요」 로 접힌다
  - 답이 `ALREADY_ENDED` 면 「이미 끝났어요」 와 답의 끝난 카드, `APPROVED_RUNNING` 이면 「승인한 작업을 마무리하는 중이에요」 가 보이고 카드는 진행 중 그대로다

### 6. 문서

- `docs/features/mobile-default-chat.md` 의 「맡긴 일 카드」 그만두기 단락에 「⋯」 의 항목과 확인 창, 세 답의 화면 글을 더한다(phase-02 가 만든 단락을 잇는다). `covers:` 에 `task-card-menu.tsx` 를 더한다.

## 검증

```bash
cd web && pnpm lint && pnpm format:check && pnpm typecheck
cd web && node --test test/unit/task-card.test.ts test/node/task-stop-route.test.ts
cd web && pnpm test:browser task-card.spec.ts
node scripts/checks/check-file-length.mjs
```

브라우저 테스트는 공통 규칙의 무거운 검사 대기열(`orch slot heavy`)로 감싸 돌린다. 기대값은 모두 종료 코드 0 이다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/task-card.ts` | 수정 (`taskMenu`, `safeTaskStop`, `taskStopNotice`) |
| `web/src/lib/handoff-api.ts` | 수정 (`stopTask`) |
| `web/src/app/api/chat/conversations/[conversationId]/tasks/[taskId]/stop/route.ts` | 신규 |
| `web/src/components/chat/task-card-menu.tsx` | 신규 |
| `web/src/components/chat/task-stop-actions.ts` | 신규 |
| `web/src/components/chat/task-card.tsx` | 수정 (메뉴와 알림 줄) |
| `web/src/components/chat/use-conversation-tasks.ts` | 수정 (`applyStop`) |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 (`onHistory`, `onStop`, `scrollToTask` 이동) |
| `web/src/components/chat/approval-rejected.tsx` | 신규 (거절된 승인 카드의 한 줄. `approval-card.tsx` 가 400줄 상한에 닿아 따로 둔다) |
| `web/src/components/chat/approval-card.tsx` | 수정 (거절된 줄의 한 줄) |
| `web/src/components/chat/approval-list.tsx` | 수정 (카드에 딸린 거절된 줄을 그 카드 안에 그린다) |
| `web/test/unit/task-card.test.ts` | 수정 |
| `web/test/node/task-stop-route.test.ts` | 신규 |
| `web/test/browser/task-card.spec.ts` | 수정 |
| `docs/features/mobile-default-chat.md` | 수정 |
