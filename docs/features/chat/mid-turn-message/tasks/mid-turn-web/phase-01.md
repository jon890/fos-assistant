# Phase 01. 대기 말풍선의 판단 한 줄과 지금 반영, steer 말풍선 글

**Execution profile**: standard

## 목표

답 중 보낸 글의 판단 상태를 대화 말풍선에서 보이고, 입력창 위 steer 상자를 없애 모든 글이 대화 말풍선으로 보이게 한다.

**범위 외**: 관리자 실행 트리의 판단 줄과 브라우저 테스트(phase 02). 서버와 계약은 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ8, REQ10

**근거 문서**: `docs/features/chat/mid-turn-message/spec.md`, `docs/features/chat/mid-turn-message/design.md` 의 "대기 글의 판단 상태", "말풍선의 한 줄", "화면(화면 PR)"

서버 응답 모양(계약 `contracts/control-plane/common.yaml` 의 `PendingJudgment`, `chat.yaml` 의 `SteerView.state`, 행 조각 `line`, `POST .../pending/{pendingId}/steer`)은 서버 PR 에서 머지됐다.
대기 말풍선 규칙은 `web/src/components/chat/queued-bubbles.ts` 와 `queued-bubble.tsx`, steer 글은 `steer.ts` 와 `steer-status.tsx`, 행 말풍선은 `user-message-bubbles.tsx`, 보내기 경로는 `use-conversation-queue.ts`, 입력창 위 상자는 `pending-queue.tsx` 와 `queued-list-props.ts` 다.
steer 사건에는 대기 번호가 없다. 받은 글의 대기 말풍선은 지금 확인 읽기(`missingFrom`, `findRowAcrossPages`)가 행을 찾지 못해 지운다.

## 의도 메모

- 판단 상태는 늘 바뀌므로 `learn` 한 값이 아니라 렌더할 때 지금 대기 줄의 글로 덮어 그린다. 줄에서 빠진 글은 마지막으로 본 상태를 쓴다.
- 멈춘 줄의 steer 말풍선 글(`messageId`)은 입력창 위 상자 대신 그 행 말풍선 아래에 "보내기 취소" 와 "보내기" 를 둔다. "보내기" 는 한 곳이다.
- 알 수 없는 steer 상태 값은 상태 글을 그리지 않는다(계약이 값이 더해질 수 있다고 적었다).

## 작업 항목

### 1. `web/src/lib/pending-messages.ts`

`PendingMessage.judgment?: PendingJudgment | null` 타입, `steerPending(conversationId, pendingId)`, 대기 말풍선 판정을 `messageId == null` 로 넓히고 `steerBoxItems` 를 지운다. `heldSteerItems`(멈춘 줄의 messageId 글)를 더한다.

### 2. `web/src/app/api/chat/conversations/[conversationId]/pending/[pendingId]/steer/route.ts`

`forwardPending` 으로 `POST /api/v1/chat/conversations/{id}/pending/{pendingId}/steer` 를 넘긴다.

### 3. `queued-bubbles.ts`, `queued-bubble.tsx`

`QueuedItem` 에 `judgment`, `steering` 을 두고, 판단 한 줄(`queuedLine`)과 취소 가능(`cancellable`)을 순수 함수로 둔다. 판단 없는 글끼리는 마지막 하나만 상태 글이다. `LATER` 는 답이 도는 동안 "지금 반영" 단추를 그린다.

### 4. `steer.ts`, `steer-status.tsx`, `chat-event.ts`, `user-message-bubbles.tsx`

새 글 표, 조각 `line` 한 줄, 멈춘 줄의 steer 말풍선 메뉴와 보내기.

### 5. `use-conversation-queue.ts`, `use-pending-queue.ts`, `conversation-session-view.tsx`, `queued-list-props.ts`

판단 중이거나 멈추는 중인 글이 있으면 대기 경로로 보낸다. "지금 반영" 호출. 입력창 위 상자를 그리지 않는다.

### 6. 단위 테스트

`web/test/unit/queued-bubbles.test.ts`, `steer.test.ts`, `pending-queue-visibility.test.ts` 를 새 규칙으로 고친다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:node
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/pending-messages.ts` | 수정 |
| `web/src/lib/chat-event.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/pending/[pendingId]/steer/route.ts` | 신규 |
| `web/src/components/chat/queued-bubbles.ts` | 수정 |
| `web/src/components/chat/queued-bubble.tsx` | 수정 |
| `web/src/components/chat/steer.ts` | 수정 |
| `web/src/components/chat/steer-status.tsx` | 수정 |
| `web/src/components/chat/user-message-bubbles.tsx` | 수정 |
| `web/src/components/chat/use-conversation-queue.ts` | 수정 |
| `web/src/components/chat/use-pending-queue.ts` | 수정 |
| `web/src/components/chat/queued-list-props.ts` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/pending-queue.tsx` | 수정 |
| `web/test/unit/queued-bubbles.test.ts` | 수정 |
| `web/test/unit/steer.test.ts` | 수정 |
| `web/test/unit/pending-queue-visibility.test.ts` | 수정 |
