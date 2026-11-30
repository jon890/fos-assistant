# Phase 02. 웹의 할 일 카드와 옆 패널 두 절, 문서

**Execution profile**: standard

## 목표

기본 대화의 답 아래에 할 일 카드를, 옆 패널 「맡긴 일」 탭에 「다른 대화에서 기다리는 것」 과 「할 일」 절을 그린다.

**범위 외**: 위 막대 한 줄과 입력창 위 줄 지우기(PR1b), 「지금 볼 것」 지우기(PR1b).

## 컨텍스트

**요구사항**: REQ4, REQ6, REQ13

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」 표 아래 「옆 패널의 「맡긴 일」 탭은 세 절이다」, 「할 일과 알림의 새 자리(PR1)」 의 「할 일과 제안 카드」

- 웹 파일 상한은 400줄이다(`scripts/checks/check-file-length.mjs`). `use-conversation-todo.tsx`(396줄)와 `conversation-session-view.tsx`(400줄)에는 연결 몇 줄만 넣고 본문은 새 파일에 둔다.
- 답 아래 카드는 `useConversationTodo` 의 `tasksFor(executionId)` 로 그린다. 할 일 카드도 같은 자리에 붙인다.
- 승인 카드는 `useApprovalList({ conversationId })`, 넘기기 읽기와 닫기는 `lib/handoff-api.ts` 를 그 대화 번호로 부른다.
- 할 일 단추의 요청은 `lib/follow-up-api.ts`, 고치기와 더하기 창은 `FollowUpDialog`. PR1b 가 `components/now/` 를 지우므로 창은 `components/chat/` 로 옮긴다.

## 의도 메모

- PR1b 전까지 위 막대가 없으므로 입력창 위 「맡긴 일 N건」 이 옆 패널의 입구다. 그 수에 `elsewhere` 의 승인과 넘기기를 더한다. 할 일과 제안은 세지 않고, 패널에 보일 할 일이 있으면 수 없이 단추만 보인다.
- 보관함 대화의 넘기기는 「그만할래요」 만 두고 글을 보내지 않는다.
- 할 일 제안은 turn 도중 MCP 도구가 저장하고 사건을 내지 않는다. 할 일 목록은 맡긴 일 카드와 같이 `taskRefresh`(답이 끝남)에도 다시 읽는다.
- 답 아래 자리는 `answerExecutionId` 가 지금 보이는 답(`shownAnswers`)에 있을 때만이다. 다시 생성으로 숨은 답이나 답이 없는 turn 의 줄은 「할 일」 절에 그린다(승인의 `attachedApprovals` 와 같은 규칙).
- 「다른 대화에서 기다리는 것」 의 승인, 거절, 「그만할래요」 가 성공하면 기본 대화의 카드 목록을 다시 읽어 수와 절을 맞춘다. 보관함 대화의 새 승인은 패널을 저절로 열지 않는다.
- 절 순서는 맡긴 일, 다른 대화에서 기다리는 것, 할 일이다. 새 두 절은 제목을 둔다. 대화 제목과 할 일 제목은 평문으로 그린다.
- 「할 일」 절은 제안을 앞에, 챙기는 할 일은 기한 오름차순(기한 없는 것은 뒤)이다. 답 아래의 챙기는 할 일은 상태와 「끝냄」, 「그만둠」, 「고치기」 를 함께 둔다.
- 패널의 내용 판단(`hasContent`)에 두 절의 줄을 더한다. 「지금 할 일이 없어요」 와 「카드가 모두 사라지면 닫기」 가 같은 판단을 쓴다.
- `conversation-session-view.tsx` 는 400줄이라 늘리지 않는다. 기본 대화인지는 `useConversationTodo` 가 받는 값으로 넘기되 같은 파일에서 줄을 줄여 맞춘다.

## 작업 항목

### 1. `app/api/chat/conversations/[conversationId]/follow-ups/route.ts`(새)와 `lib/follow-up-api.ts` 의 읽기.

### 2. `lib/task-card.ts` 의 `safeTaskCards` 가 `elsewhere` 를 읽는다. 모양이 틀린 줄은 버린다.

### 3. `components/chat/follow-up-card.tsx`(새): 제안은 「받아들이기」, 「거절」, 「고치기」, 챙기는 할 일은 「끝냄」, 「그만둠」, 「고치기」.

### 4. `components/chat/use-room-follow-ups.tsx`(새): 읽기와 다시 읽기(`refreshKey`, 할 일을 바꾼 뒤), 답 아래 카드, 「할 일」 절(기한이 있는 것을 앞에, 끝에 「할 일 더하기」).

### 5. `components/chat/elsewhere-section.tsx`(새): 대화마다 제목, 승인 카드, 「그만할래요」 만 있는 넘기기 카드와 「이어서 하려면 비서에게 다시 맡겨 주세요」.

### 6. `use-conversation-todo.tsx` 가 위 셋을 패널과 `tasksFor` 에 잇는다. `conversation-session-view.tsx` 가 기본 대화인지 넘긴다.

### 7. 문서: `docs/features/attention.md` 의 「API(할 일)」, `design.md` 에서 이 PR 이 정한 것(기본 대화가 아니면 빈 응답, 입구의 수).

### 8. 브라우저 테스트 `web/test/browser/room-follow-ups.spec.ts`(새), Node 테스트 `safeTaskCards` 의 `elsewhere`.

### 9. 이 계획 폴더를 지운다.


## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && pnpm test:browser test/browser/room-follow-ups.spec.ts test/browser/todo-panel.spec.ts
scripts/dev/check-local.sh --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/chat/conversations/[conversationId]/follow-ups/route.ts` | 신규 |
| `web/src/lib/follow-up-api.ts` | 수정 |
| `web/src/lib/task-card.ts` | 수정 |
| `web/src/components/chat/follow-up-card.tsx` | 신규 |
| `web/src/components/chat/follow-up-dialog.tsx` | 신규 (`components/now/` 에서 옮김) |
| `web/src/components/now/follow-up-dialog.tsx` | 삭제 (옮김) |
| `web/src/components/now/now-item.tsx` | 수정(import) |
| `web/src/components/now/add-follow-up-button.tsx` | 수정(import) |
| `web/src/components/chat/use-room-follow-ups.tsx` | 신규 |
| `web/src/components/chat/elsewhere-section.tsx` | 신규 |
| `web/src/components/chat/handoff-list.tsx` | 수정(그만두기만 두는 카드) |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/browser/room-follow-ups.spec.ts` | 신규 |
| `web/test/unit/task-card.test.ts` | 수정 |
| `docs/features/attention.md` | 수정 |
| `docs/features/single-chat-ui/design.md` | 수정 |
