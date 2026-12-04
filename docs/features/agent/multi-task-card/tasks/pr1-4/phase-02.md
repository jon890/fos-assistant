# Phase 02. 웹이 일 카드를 지금 카드 모양으로 보이고 일 그만두기와 다시 전달 단추를 둔다

**Execution profile**: standard

## 목표

웹 카드 파서가 일 카드(`taskId` 가 비고 `workId` 가 있음)를 버리지 않고 지금 맡긴 일 카드 모양으로 보인다.
일 카드의 그만두기는 일 그만두기 경로를 부르고, 결과 답이 실패하거나 멈춘 일 카드와 결과 답, 대화 끝에 "결과 다시 전달" 단추가 있다.

**범위 외**: 줄 목록, 줄 상태 문구, 머리 셈, 줄 그만두기 단추, 위 막대 셈은 PR2.

## 컨텍스트

**요구사항**: REQ2, REQ6

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`(REQ2, REQ6, DECISION19), `docs/features/agent/multi-task-card/design.md` 의 "카드 응답" 끝 문단, 결정 DECISION8, DECISION9

- 파서는 `web/src/lib/task-card.ts` 의 `safeTaskCard` 다. `taskId` 나 `answerExecutionId` 가 숫자가 아니면 버린다.
- 카드 열쇠는 모두 `taskId`(number)다. React key 와 갱신 판정(`web/src/components/chat/use-conversation-todo.tsx`), 그만둔 카드 모음 `withStopped` 와 `applyStop`(`web/src/components/chat/use-conversation-tasks.ts`), `scrollToTask`(`web/src/components/chat/task-stop-actions.ts`), `data-task-id`(`web/src/components/chat/task-card.tsx`)가 쓴다. 카드 자리는 `answerExecutionId` 로 정한다.
- 그만두기는 `web/src/lib/handoff-api.ts` 의 `stopTask` 가 `web/src/app/api/chat/conversations/[conversationId]/tasks/[taskId]/stop/route.ts` 를 거쳐 서버의 `/tasks/{taskId}/stop` 을 부른다. 서버에는 `/works/{workId}/stop` 이 이미 있다(PR1-2).
- 다시 전달 단추는 지금 `web/src/components/chat/system-message.tsx` 가 알림 줄 아래에 `turn.delivery` 로 그리고 `onRetryDelivery(deliveryId)` 로 `use-conversation-retry.ts` 까지 간다. phase 1 뒤로는 결과 답 메시지(`ASSISTANT`)의 `delivery`, 일 카드의 `resultDelivery`, 카드 응답의 `failedDeliveries` 에도 온다. 한 묶음은 이 가운데 한 자리에만 온다.
- `web/src` 의 `.ts`, `.tsx` 는 400줄 상한이다(`scripts/checks/check-file-length.mjs`). `message-bubble.tsx`(397줄), `message-list.tsx`(393줄), `use-conversation-todo.tsx`(381줄)는 늘어나는 만큼 기존 코드를 작은 파일로 뺀다.

## 의도 메모

- 카드 열쇠는 `task:<taskId>` 와 `work:<workId>` 글로 바꾼다. 일 번호와 실행 번호는 다른 테이블의 번호라 숫자 하나로 섞으면 그만두기가 엉뚱한 카드를 고른다(설계 DECISION9).
- 다시 전달 단추는 알림 줄에 있던 모양(`delivery-status`, `delivery-retry`)을 작은 컴포넌트로 빼서 알림 줄, 결과 답, 카드, 대화 끝이 함께 쓴다.

## 작업 항목

### 1. 파서와 카드 열쇠

`web/src/lib/task-card.ts`

- `TaskCard` 에 `taskId: number | null`, `workId: number | null`, `anchorMessageId: number | null`, `summarizing: boolean`, `resultDelivery: { id: number; status } | null` 을 더한다. 서버의 카드 응답은 `DeliveryRef(deliveryId, status)` 라 `resultDelivery.deliveryId` 와 `failedDeliveries[].deliveryId` 를 읽어 `id` 로 옮긴다. 이력의 `delivery` 는 `DeliveryView(id, status)` 다. `subtasks` 는 읽지 않는다(PR2).
- `safeTaskCard` 는 `taskId` 와 `workId` 가운데 하나가 숫자이고, `answerExecutionId` 와 `anchorMessageId` 가운데 하나가 숫자일 때 받는다.
- `taskCardKey(card)`: `task:<id>` 나 `work:<id>`. 카드 목록 응답(`safeTaskCards`)에 `failedDeliveries` 를 읽는 `safeFailedDeliveries` 를 더한다. 그만두기 응답(`safeTaskStop`)에는 그 칸이 없다.
- `taskMenu`: 일 카드(`taskId` 가 null)에는 "진행 내역" 항목을 두지 않는다. 그 메뉴는 `taskId` 를 실행 번호로 써서 패널을 연다(`task-stop-actions.ts` 의 `onHistory`). 일의 진행 내역은 PR2 의 줄이 맡는다.
- 진행 한 줄: `summarizing` 이면 "결과를 정리하고 있어요" 를 진행 한 줄로 쓴다(`taskStateText` 옆).

### 2. 열쇠와 자리를 쓰는 곳

- `use-conversation-todo.tsx`, `use-conversation-tasks.ts`, `task-stop-actions.ts`, `task-card.tsx`, `task-card-navigation.ts`, `task-card-menu.tsx` 가 `taskId` 대신 `taskCardKey` 를 쓴다. `withStopped` 는 `Set<string>` 을 받는다. DOM 은 `data-task-key`.
- 카드 자리: `answerExecutionId` 가 없는 카드(`anchorMessageId` 만 있는 일 카드)는 이 PR 에서 대화 끝에만 둔다. 그런 카드는 `/` 스킬 맡기기가 일을 만드는 PR1-5 부터 생기고, 사용자 말풍선 아래 자리는 그때 정한다. 답 아래 자리(`renderTasks`)와 대화 끝(`looseTasks`)에 두 번 그리지 않는다.
- `web/src/lib/todo.ts` 의 `progressLine` 이 카드 번호를 숫자로 받으면 열쇠 글로 바꾼다.
- 다시 생성: `web/src/components/chat/visible-turns.ts` 의 `afterSystem` 을 묶음의 첫 답이 아니어도 참으로 한다. 서버의 `ChatTurnRouting.previousQuestion` 과 같은 규칙이다(phase 1).
- 대화 단위 사건으로 받은 자동 turn 이 끝나거나 실패하면 카드 응답을 다시 읽는다. 지금은 알림 줄의 `system` 사건(`use-conversation-events.ts`)이 계기인데 위임 결과에는 그 사건이 없다.

### 3. 일 그만두기 경로

- `web/src/lib/handoff-api.ts` 에 `stopWork(conversationId, workId)`, 새 라우트 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/stop/route.ts`(기존 `tasks/[taskId]/stop/route.ts` 와 같은 모양, 서버 `/works/{workId}/stop`).
- `task-stop-actions.ts` 가 일 카드면 `stopWork` 를 부른다. 답 모양은 같다(`safeTaskStop`).

### 4. 다시 전달 단추

- 새 `web/src/components/chat/delivery-retry.tsx`: `system-message.tsx` 의 상태 글과 단추를 옮긴 컴포넌트(`FAILED`, `STOPPED` 일 때만 그림). `system-message.tsx` 는 이것을 쓴다.
- 결과 답: `message-bubble.tsx` 가 `ASSISTANT` 턴의 `turn.delivery` 로 같은 컴포넌트를 그린다.
- 카드: `task-card.tsx` 가 끝난 일 카드의 `resultDelivery` 로 그리고 `TaskCardActions` 에 `onRetryDelivery` 를 더한다. "결과 보기" 는 `resultExecutionId` 로 간다(지금 규칙).
- 대화 끝: `failedDeliveries` 마다 같은 컴포넌트를 카드 목록 끝(`use-conversation-todo.tsx` 의 대화 끝 자리)에 그린다.
- 카드와 대화 끝의 단추는 `useConversationTodo` 를 부르는 `conversation-session-view.tsx` 가 지금 알림 줄에 넘기는 `retryDeliveryTurn` 을 함께 넘긴다. 다시 전달을 시작한 뒤와 끝난 뒤에 카드 응답을 다시 읽어(`use-conversation-tasks.ts` 의 다시 읽기) 카드 상태와 `failedDeliveries` 를 바꾼다. `use-conversation-retry.ts` 의 줄 찾기(`turn.delivery?.id === deliveryId`)는 다시 그릴 줄을 찾는 것이라 줄이 없어도 다시 전달은 시작된다.

### 5. 400줄 상한을 지키는 분리

- `message-bubble.tsx`(397줄): 사용자 말풍선 갈래(`if (user) {` 블록, 말풍선 나누기와 인용 상자)를 새 `web/src/components/chat/user-message-bubbles.tsx` 로 옮기고 `DeliveryRetry` 를 더한다.
- `use-conversation-todo.tsx`(381줄): 답 아래 카드 자리를 만드는 `tasksFor` 를 새 `web/src/components/chat/todo-task-slots.tsx` 로 옮기고 대화 끝 단추와 `anchorMessageId` 자리를 그 파일에 둔다.
- `conversation-session-view.tsx`(389줄)는 넘기는 인자 한두 줄만 더한다. 넘으면 같은 방법으로 뺀다.

### 6. 테스트

- `web/test/unit/task-card.test.ts`: 일 카드를 받고 `taskId`, `workId` 가 모두 없거나 자리 번호가 모두 없는 카드는 버린다. `taskCardKey`. `failedDeliveries` 파싱.
- `web/test/node/task-stop-route.test.ts` 와 같은 모양의 새 `web/test/node/work-stop-route.test.ts`.
- 브라우저 테스트 `web/test/browser/task-card.spec.ts`: 일 카드(하위 작업 둘)가 맡긴 답 아래 지금 카드 모양으로 보이고, 그만두기가 `/works/{id}/stop` 을 부르고, `resultDelivery` 가 `FAILED` 인 일 카드에 "결과 다시 전달" 이 있다. 넓은 화면과 360px.
- 브라우저 테스트 `web/test/browser/chat-delivery-retry.spec.ts`: 알림 줄 없는 결과 답 아래의 단추와 대화 끝 단추. 옛 알림 줄 아래 단추 사례는 그대로 둔다.
- `web/test/browser/agent-team-delegation.spec.ts`: 결과 도착 줄 사례를 알림 줄이 없는 응답에 맞춘다.

### 7. 기능 문서 상태

- `docs/features/agent/multi-task-card/tasks/pr1-3/` 를 지운다. 그 계획의 phase 는 PR1-3 이 구현했고 미룬 두 phase 는 이 계획이 갖는다.
- `docs/features/agent/multi-task-card/README.md`: 끝난 일은 알림 줄 없는 결과 답 하나로 오고, 일 카드가 지금 카드 모양으로 보이며, 일을 만드는 길은 아직 켜지 않았다고 고친다. `상태:` 줄은 `일부 구현` 그대로다.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint
cd web && node --test test/unit/task-card.test.ts test/node/task-stop-route.test.ts test/node/work-stop-route.test.ts
cd web && pnpm test:browser test/browser/task-card.spec.ts test/browser/chat-delivery-retry.spec.ts test/browser/agent-team-delegation.spec.ts
node scripts/checks/quality.ts check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/task-card.ts` | 수정 |
| `web/src/lib/handoff-api.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/stop/route.ts` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/use-conversation-tasks.ts` | 수정 |
| `web/src/components/chat/task-stop-actions.ts` | 수정 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/components/chat/task-card-navigation.ts` | 수정 |
| `web/src/components/chat/task-card-menu.tsx` | 수정 |
| `web/src/components/chat/delivery-retry.tsx` | 신규 |
| `web/src/components/chat/system-message.tsx` | 수정 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/use-conversation-retry.ts` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/user-message-bubbles.tsx` | 신규 |
| `web/src/components/chat/todo-task-slots.tsx` | 신규 |
| `web/src/lib/todo.ts` | 수정 |
| `web/src/components/chat/visible-turns.ts` | 수정 |
| `web/test/unit/task-card.test.ts` | 수정 |
| `web/test/node/work-stop-route.test.ts` | 신규 |
| `web/test/node/task-stop-route.test.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 |
| `web/test/browser/chat-delivery-retry.spec.ts` | 수정 |
| `web/test/browser/agent-team-delegation.spec.ts` | 수정 |
| `docs/features/agent/multi-task-card/README.md` | 수정 |
| `docs/features/agent/multi-task-card/tasks/pr1-3/` | 삭제 |
