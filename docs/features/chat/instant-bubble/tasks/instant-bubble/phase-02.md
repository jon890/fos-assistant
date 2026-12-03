# Phase 02. 화면이 아는 대기 글과 행 말풍선, 읽음 자리를 정하는 순수 규칙과 상태를 만든다

**Execution profile**: standard

## 목표

화면이 아는 대기 글(대기 줄 읽기, 사건, 저장 응답의 `added`)을 행 `parts` 에 나타나거나 이 창의 취소가 성공했을 때만 지우고, 대기 줄에서 빠졌으면 확인 읽기로 행이 있는지 본다. 행 말풍선 나누기(`sentBubbles`)와 읽음 자리 고르기를 순수 함수로 만들어 Node 테스트로 증명한다.

**범위 외**: 목록과 말풍선 그리기, 메뉴, 브라우저 테스트(phase 3).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ4, REQ6

**근거 문서**: `docs/features/chat/instant-bubble/design.md`("화면" 의 "대기 말풍선을 지우는 때", "확인 읽기", "겹침 막기", "읽음 자리", "실패와 일관성")

- 대기 줄 상태는 `web/src/components/chat/use-pending-queue.ts` 가, 보내기와 취소의 흐름은 `use-conversation-queue.ts` 가 갖는다. 서버 호출은 `web/src/lib/pending-messages.ts` 다.
- 보통 보내기가 `CONVERSATION_BUSY` 로 거절되면 `use-conversation-send.ts` 의 `rejectBeforeStart` 가 띄운 말풍선(`pendingId`)을 지우고 `queueMessage` 로 다시 넣는다. 스펙 DECISION18 대로 이 말풍선을 `added` 를 받을 때까지 두었다가 같은 렌더에서 대기 말풍선으로 바꾼다.
- `user` 사건은 `use-conversation-events.ts` 가 행을 목록에 더한다. 사건에 `parts` 를 함께 받아 행에 둔다.
- 기록 페이지는 `fetchMessagePage(conversationId, cursorQuery({ after }))`(`web/src/lib/chat-api.ts`, `web/src/lib/message-pages.ts`)로 읽고 응답의 `hasNewer` 로 다음 페이지가 있는지 안다. 한 페이지는 단위 30개까지다.
- 화면 단위 테스트 도구(jsdom)가 없다. 상태 규칙은 순수 함수로 빼 `web/test/unit/` 의 Node 테스트로 증명한다. 훅은 그 함수를 부르기만 한다.

## 의도 메모

- 최근 범위를 다시 읽는 `refreshMessages` 는 확인 읽기에 쓰지 않는다. 흐르는 답과 띄운 질문을 버린다(설계 DECISION12).
- 확인 읽기가 받은 페이지를 통째로 합치지 않는다. 임시 번호의 질문과 답이 두 번 보인다.
- 화면 key 와 임시 id 는 `queued-<pendingId>` 로 띄운 말풍선의 `pending-` 접두어와 겹치지 않게 한다.

## 작업 항목

### 1. 타입

- `web/src/components/chat/message-types.ts`: `SentPart = { pendingId: number; length: number; sentAt: string }`, `Turn.parts?: SentPart[] | null`.
- `web/src/lib/chat-event.ts`: `user` 사건의 `parts`.
- `web/src/lib/pending-messages.ts`: `PendingQueue` 에 선택 칸 `added?: PendingMessage | null`. `queuedBubbleItems(queue)` 는 `messageId` 가 비고 `steering` 이 아닌 글, `steerBoxItems(queue)` 는 나머지 가운데 상자에 그릴 글(옛 `visiblePendingItems` 의 steer 부분)을 고른다.

### 2. 순수 규칙 `web/src/components/chat/queued-bubbles.ts`(신규)

Node 테스트가 읽으므로 `web/eslint.config.mjs` 의 `NODE_TEST_READ_FILES` 에 올리고 상대 import 만 쓴다(rule-59).

- `sentBubbles(turn)`: `parts` 로 본문을 잘라 `{ text, sentAt }[]` 를 낸다. 길이 합과 구분자 합이 본문 길이와 다르거나 칸이 비면 본문 하나와 행의 `createdAt` 으로 낸다.
- `rowPendingIds(turns)`: 목록의 행 `parts` 에 있는 대기 번호 집합.
- `QueuedItem = { id; text; createdAt; read: boolean }`. `learn(items, incoming)` 은 번호 순으로 더하되 `messageId` 가 차거나 `steering` 인 글은 빼고(steer 상자가 그린다), `visibleQueued(items, rowIds)` 는 행에 나타난 글을 뺀다. 그리는 쪽이 렌더마다 부르므로 행으로 바뀐 글은 다음 대기 줄 읽기를 기다리지 않고 사라진다. `missingFrom(items, serverIds, rowIds)` 는 서버 줄에서 빠졌지만 행에 없는 번호를 낸다.
- `findRowAcrossPages(fetchPage, afterId, pendingId)`: `afterId` 가 null 이면 최근 페이지(커서 없음), 아니면 `after` 커서로 읽고 그 번호를 `parts` 에 가진 `USER` 행을 찾을 때까지 `hasNewer` 를 따라 다음 페이지로 넘긴다. 찾은 행이나 null 을 돌려준다.
- `applyConfirm(turns, items, pendingId, row)`: 행이 없으면 말풍선을 지운다. 행이 있고 화면에 저장되지 않은 줄(문자열 id)이 없으면 그 행 하나만 번호 순서 자리에 넣는다(이미 있으면 넣지 않는다). 저장되지 않은 줄이 있으면 turns 를 그대로 두고 말풍선을 `read` 로 표시한다.
- `adoptQueued(turns, tempIds)`: 보통 보내기가 대기로 넘어갈 때 띄운 말풍선과 기다림 줄을 뺀다. 대기 줄 훅의 `enqueue(text, steer, onAccepted)` 가 `added` 를 대기 글에 더하는 같은 동기 구간에서 `onAccepted` 로 부르므로 두 상태가 같은 렌더에 반영된다.
- 입력창 위 상자(`pending-queue.tsx`)는 `steerBoxItems` 로 steer 글만 그린다(타입 검사가 옛 `visiblePendingItems` 를 지운 것을 요구한다).
- `readMarkerTarget(visibleTurns, items)`: 보이는 줄 가운데 마지막 `USER` 행(steer 말풍선 제외, 보통 보내기의 띄운 말풍선은 `started` 뒤에만)을 고른다. `read` 인 대기 말풍선이 있으면 그 가운데 마지막 것을 고른다. 최신 화면(`latestView`)이 아니면 고르지 않는다.

### 3. 훅

- `use-pending-queue.ts`: 서버 대기 줄과 함께 화면이 아는 대기 글(`QueuedItem[]`)을 갖는다. 대기 줄 읽기, 저장 응답(순번과 상관없이 `added`), 풀기 응답이 `learn` 을 부르고, `missingFrom` 이 있으면 확인 읽기를 부른다. 취소 성공은 그 글을 뺀다.
- 확인 읽기 `web/src/components/chat/use-queued-confirm.ts`(신규): 화면의 마지막 저장 줄 번호로 `findRowAcrossPages` 를 부르고 `applyConfirm` 으로 turns 와 대기 글을 바꾼다. 최근 범위 다시 읽기(`refreshMessages`)는 쓰지 않는다.
- `use-conversation-queue.ts` 의 취소: `PENDING_MESSAGE_NOT_FOUND` 면 확인 읽기 뒤 행이 있으면 "이미 읽었어요" 를 알리고 입력창에 되돌리지 않는다. 행이 없으면 말없이 지운다.
- `use-conversation-send.ts` 의 `CONVERSATION_BUSY`: 띄운 말풍선을 먼저 지우지 않고 `queueMessage` 가 `added` 를 받으면 `adoptQueued` 로 바꾼다. 실패하면 지금처럼 지우고 글을 되돌린다.
- `use-conversation-events.ts` 의 `user` 사건: 행에 `parts` 를 둔다.

### 4. 테스트 `web/test/unit/queued-bubbles.test.ts`(신규)

- `sentBubbles`: 빈 줄이 든 글, 이모지 같은 UTF-16 두 단위 글, 길이가 어긋난 칸, 칸 없는 행.
- `readMarkerTarget`: 읽은 행과 읽기 전 말풍선이 섞인 목록, steer 말풍선, 행 없는 대화, 확인 읽기로 읽음 표시한 대기 말풍선, 최신 화면이 아닌 경우.
- 세 빈틈: 대기 줄 다시 읽기가 `user` 사건보다 먼저 와도 말풍선이 남고(`missingFrom` 이 확인 읽기를 부른다), 다시 붙어 이력을 읽지 않고 보는 중으로 넘어가도 `applyConfirm` 이 행을 넣고, 저장 응답의 줄이 이미 비어도 `added` 로 말풍선이 생긴다. `learn` 은 끼우는 중인 글과 말풍선이 있는 글을 빼고, `visibleQueued` 는 행에 나타난 글을 뺀다(겹침 막기).
- 확인 읽기: `findRowAcrossPages` 가 둘째 페이지의 행을 찾고, 마지막 페이지까지 없으면 null, 저장 줄이 없으면 최근 페이지를 읽는다. `applyConfirm` 이 흐르는 답(저장되지 않은 줄)을 그대로 두고, 같은 행이 이미 있으면 두 번 넣지 않는다.
- 취소 경합: 행이 있으면 말풍선이 남고 되돌릴 글이 없다. 행이 없으면 말풍선이 사라진다.
- `adoptQueued`: 띄운 말풍선과 기다림 줄이 빠지고 같은 결과 안에 대기 글이 생긴다.

## 검증

```bash
cd web && node --test test/unit/queued-bubbles.test.ts test/unit/pending-queue-visibility.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm format:check
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/message-types.ts` | 수정 |
| `web/src/lib/chat-event.ts` | 수정 |
| `web/src/lib/pending-messages.ts` | 수정 |
| `web/src/components/chat/queued-bubbles.ts` | 신규 |
| `web/src/components/chat/use-queued-confirm.ts` | 신규 |
| `web/src/components/chat/use-pending-queue.ts` | 수정 |
| `web/src/components/chat/use-conversation-queue.ts` | 수정 |
| `web/src/components/chat/use-conversation-send.ts` | 수정 |
| `web/src/components/chat/use-conversation-events.ts` | 수정 |
| `web/test/unit/queued-bubbles.test.ts` | 신규 |
| `web/test/unit/pending-queue-visibility.test.ts` | 수정 |
| `web/eslint.config.mjs` | 수정 |
| `web/src/components/chat/conversation-session.tsx` | 수정 |
| `web/src/components/chat/pending-queue.tsx` | 수정 |
