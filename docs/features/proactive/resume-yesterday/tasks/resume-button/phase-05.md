# Phase 05. 브리핑 줄의 [이어 하기] 단추와 누른 뒤의 화면

**Execution profile**: standard

## 목표

기본 대화에 저장된 브리핑 답의 줄 목록 카드에서 `resume` 속성이 있는 줄마다 [이어 하기] 단추를 그린다.
누르면 phase-04 의 API 를 부르고, 살아 있는 카드면 그 카드로 가고, 다시 시켰으면 대기 줄을 바꿔 내 말풍선이 보이게 하고, 이미 풀린 일이면 그 줄 아래 한 줄 문구를 보인다.

**범위 외**: 브라우저 테스트와 문서(phase-06).

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "화면(PR2)", `docs/features/chat/chat-flow-only/README.md` 의 "대화 흐름의 카드로 가기", `docs/features/chat/warm-companion/design.md` 의 "결과 블록(PR3)"

- 결과 블록 해석은 `web/src/lib/result-block.ts` 의 `parseResult`, 카드는 `web/src/components/chat/result-card.tsx` 의 `LinesBody` 다. 속성은 `block-text.ts` 의 `readAttributes` 로 읽고 모르는 속성은 버린다.
- 답 본문은 `web/src/components/chat/answer-body.tsx` 의 `AnswerBody` 가 그리고 `message-bubble.tsx` 가 `turn.id`(저장된 답이면 숫자)와 함께 부른다.
- 메시지 목록 속성을 늘리지 않고 값을 넘기는 선례는 `web/src/components/chat/result-todos.tsx` 의 context(`ResultTodosProvider`)다. `conversation-session-view.tsx` 가 메시지 목록을 그 공급자로 감싼다. 기본 대화 여부는 같은 파일의 `room`(`purpose === "ROOM"`)과 `readOnly` 다.
- 대화 흐름의 카드로 가기는 `web/src/components/chat/todo-entry-focus.ts` 의 `scrollToFlowTodo(conversationId, target)` 와 `FlowTarget`(`elsewhere`, `handoff`)이다. 승인 줄은 `approval-list.tsx` 가 `data-approvals-in-flow` 로 그린다. 선택 카드로 가기는 `message-list.tsx` 의 `jumpTo(messageId, card)` 와 `use-reply-target.ts` 의 `jumpToMessage(..., askIndex)` 다.
- 대기 줄은 `web/src/components/chat/use-pending-queue.ts`(`replaceWith` 가 응답의 줄로 바꾸고 `added` 를 대기 말풍선으로 더한다)와 `use-conversation-session-state.ts` 다. 대기 줄이 찼을 때의 문구는 지금 보내기 실패 문구를 그대로 쓴다.
- Control Plane 프록시 라우트 선례는 `web/src/app/api/briefing/connectors/[connectorId]/route.ts` 다.

## 의도 메모

- 단추는 서버가 메시지와 항목을 다시 보므로, 모델이 다른 답에 `resume` 을 적어도 그 답에는 단추를 그리지 않게 기본 대화의 저장된 ASSISTANT 답에서만 그린다. 다른 답에서는 속성을 버린다.
- 누르면 응답이 올 때까지 단추를 끈다. 빠른 두 번 누름은 화면에서 한 번만 나가고, 서버도 표시로 막는다.
- `RESUMED` 의 대기 줄 반영은 지난 선택 카드의 답을 대기 줄에 넣을 때와 같은 길(`replaceWith`)을 쓴다. 새 장치를 만들지 않는다.
- 문구: `ALREADY_RUNNING` "이미 이어 가고 있어요", `STOPPED` "그만둔 일이에요", `FINISHED` "이미 끝난 일이에요". 그 밖의 실패는 서버 `message` 대신 "이어 하지 못했어요. 다시 눌러 주세요" 다.
- 사용자가 답을 멈춰 대기 줄이 멈춘 때(`held`) 다시 시키는 글은 지금 멈춘 대기 말풍선과 같은 모양으로 남는다. 설계 "다시 시키기" 7번이 이 확인을 계획에 맡겼다. 구현 중에 그 말풍선이 지금 멈춘 줄의 문구와 "보내기" 단추를 그대로 보이는지 확인하고, 다르면 같은 문구로 맞춘다.
- 브리핑 turn 은 답 조각을 흘린다. 단추는 숫자 `turn.id` 의 저장된 답에만 그리므로 흘리는 동안에는 없다. 끝난 뒤 저장된 글(서버가 고친 답)로 바뀌어 그려지는지 구현 중에 한 번 확인하고 결과를 PR 본문에 적는다.

## 작업 항목

### 1. `result-block.ts`

- `ResultItem` 에 `resume: string | null` 을 더한다. `/^r[0-9]{1,3}$/` 에 맞지 않으면 null. 헤더 주석에 `resume` 을 적는다.

### 2. API 와 클라이언트

- 신규 `web/src/app/api/briefing/resume/route.ts`: `POST` 를 `/api/v1/briefing/resume` 로 넘긴다.
- 신규 `web/src/lib/briefing-resume.ts`: `type ResumeResult` 와 `resumeBriefing(messageId: number, itemId: string): Promise<PendingResult<ResumeResult>>`. `ResumeResult` 는 `{ outcome: "LIVE" | "RESUMED" | "ALREADY_RUNNING" | "STOPPED" | "FINISHED"; conversationId?: string; defaultChat?: boolean; target?: { kind: "approval" | "handoff" | "ask" | "question"; id: string | null; messageId: number | null; askIndex: number | null }; queue?: PendingQueue }` 이다. 문구 고르기 `resumeNotice(outcome)` 도 여기 둔다.

### 3. 단추와 공급자

- 신규 `web/src/components/chat/briefing-resume.tsx`: `BriefingResumeProvider`(값은 `(messageId, itemId) => Promise<ResumeResult | null>` 또는 null)와 `useBriefingResume()`. 아래 4절의 연결 방식대로 `MessageList` 가 감싼다.
- `AnswerBody` 에 `resumeMessageId?: number` 를 더해 `ResultCard` 로 넘긴다. `message-bubble.tsx` 는 ASSISTANT 이고 `typeof turn.id === "number"` 이고 흘리는 중이 아닐 때만 준다.
- `ResultCard` 의 `LinesBody` 는 `item.resume` 이 있고 공급자 값과 `resumeMessageId` 가 있을 때 줄 오른쪽(좁은 폭은 문장 아래)에 `button`(이름 "이어 하기", `data-testid="resume-button"`, 높이 44px 이상)을 그린다. 누르면 끄고 부른 뒤 결과의 문구를 그 줄 아래 `data-testid="resume-notice"` 로 보인다. `LIVE` 와 `RESUMED` 뒤에는 단추를 다시 켠다.

### 4. 누른 결과 처리

- 공급자 함수(세션 쪽)가 결과에 따라:
  - `LIVE` 이고 `defaultChat`: `approval` 은 `scrollToFlowTodo(conversationId, { approval: id })`, `handoff` 는 `{ handoff: id }`, `ask` 는 `jumpTo(messageId, { askIndex })` 와 같은 길, `question` 은 대상 없이 `scrollToFlowTodo`.
  - `LIVE` 이고 다른 대화: `scrollToFlowTodo(null, { elsewhere: conversationId })`.
  - `RESUMED`: 응답의 `queue` 로 `usePendingQueue` 의 줄을 바꾼다. `PendingQueueControl` 에 응답을 받아 줄을 바꾸는 `adopt(fetcher)` 같은 입구를 `replaceWith` 위에 하나 더한다.
  - 실패 `PENDING_QUEUE_FULL` 은 지금 대기 줄이 찼을 때의 문구를 쓴다.
- `todo-entry-focus.ts` 의 `FlowTarget` 에 `{ approval: string }` 을 더하고 선택자는 `[data-approval-open="<id>"]` 다. `approval-list.tsx` 에서 승인 카드 하나마다(대화 흐름의 승인 묶음 안 카드와 맡긴 일 카드 안에 붙여 그리는 `renderAttached` 의 카드 모두) `data-approval-open={action.actionId}` 를 단다. 묶음 요소에 달지 않는다.
- 연결 방식: `jumpTo` 는 `MessageList` 안의 핸들러(`message-list.tsx` 의 `jumpTo`)라 세션 쪽에서 부를 수 없다. 그래서 `BriefingResumeProvider` 는 `MessageList` 가 그린다. `MessageList` 에 속성 `onResume?(messageId: number, itemId: string): Promise<ResumeResult | null>` 을 더하고, 세션 쪽(`conversation-session-view.tsx`)은 API 호출과 `RESUMED` 의 대기 줄 반영만 하는 함수를 기본 대화이고 쓸 수 있을 때만 넘긴다. 받은 결과로 카드로 가는 일(`LIVE`)은 `MessageList` 안의 공급자 함수가 `jumpTo` 와 `scrollToFlowTodo` 로 한다.

### 5. 테스트

- `web/test/unit/result-block.test.ts`: `resume="r1"` 은 `"r1"`, `resume="x"` 와 없는 속성은 null.
- 신규 `web/test/unit/briefing-resume.test.ts`: `resumeNotice` 가 결과마다 정한 문구이고, 모르는 결과는 null.
- 타입과 린트가 통과한다.

## 검증

```bash
cd web && pnpm test:node
cd web && pnpm typecheck
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/result-block.ts` | 수정 |
| `web/src/lib/briefing-resume.ts` | 신규 |
| `web/src/app/api/briefing/resume/route.ts` | 신규 |
| `web/src/components/chat/briefing-resume.tsx` | 신규 |
| `web/src/components/chat/result-card.tsx` | 수정 |
| `web/src/components/chat/answer-body.tsx` | 수정 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/todo-entry-focus.ts` | 수정 |
| `web/src/components/chat/approval-list.tsx` | 수정 |
| `web/src/components/chat/use-pending-queue.ts` | 수정 |
| `web/src/components/chat/*.ts` | 신규/수정 |
| `web/src/components/chat/*.tsx` | 신규/수정 |
| `web/test/unit/result-block.test.ts` | 수정 |
| `web/test/unit/briefing-resume.test.ts` | 신규 |
