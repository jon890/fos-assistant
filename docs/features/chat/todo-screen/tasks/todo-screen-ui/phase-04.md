# Phase 04. "대화에서 보기" 진입, 문서, 브라우저 테스트

**Execution profile**: standard

## 목표

대화 화면이 주소의 `at`(또는 `atMessage`)과 `card` 를 한 번 읽어 그 답을 열고 카드나 답 자리로 스크롤한다. 바뀐 화면을 문서에 반영하고 브라우저 테스트를 두 폭으로 돌린다.

**범위 외**: 옆 패널 지우기(PR2).

## 컨텍스트

- 앞 기록 열기는 `components/chat/use-message-pages.ts` 의 `openMessage({ executionId } | { messageId })`, 답 이동은 `paging.jumpTo(messageId)`. 다시 생성으로 숨은 버전 선택은 `jumpTo` 가 지금처럼 한다.
- 카드 스크롤은 `task-stop-actions.ts` 의 `scrollToTask(key)`, 맨 아래 따라가기 멈춤은 `todo-entry-focus.ts` 의 `FLOW_SEEK_EVENT`.
- 진입 처리 선례는 `use-todo-panel-control.ts`(주소 값을 읽고 `router.replace` 로 지운다)와 `useFlowTodoSeek`(처음 읽기가 끝난 뒤 다음 그림 두 번).
- `useConversationTodo` 가 `paging`, `messagesLoading` 을 받는다. 새 hook 을 거기서 부른다.

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "대화에서 보기(PR1)", "다른 기능 문서의 개정", "검증 전략"

## 의도 메모

- `/` 를 거치지 않으므로 `roomEntryQuery` 를 늘리지 않는다(설계 DECISION11).
- 브라우저 테스트의 완료한 일 응답은 `page.route` 대역으로 준다. 줄을 고르는 서버 규칙은 backend 통합 테스트가 이미 본다. "대화에서 보기" 의 진입은 실제 기본 대화의 실행 번호로 본다.

## 작업 항목

### 1. `web/src/components/chat/use-chat-place-entry.ts`(새), `use-conversation-todo.tsx` 에서 부름

처음 읽기가 끝난 뒤 한 번: 답을 열고(`openMessage`), 그 답 메시지로 `jumpTo`, 다음 그림 두 번 뒤 `card` 가 있으면 `scrollToTask(card)` 와 `FLOW_SEEK_EVENT`. 주소에서 `at`, `atMessage`, `card` 를 지운다. 순서는 `task-card-navigation.ts` 의 `goTo`(답 열기, 이동, 다음 그림 두 번 뒤 카드 스크롤)와 같게 하고, 그 안의 `answerOf` 를 내보내 같이 쓴다.

### 2. 문서

- `docs/features/chat/single-chat-ui/spec.md` REQ3, DECISION4, DECISION34 개정 줄(다섯 곳)
- `web/docs/code-architecture.md` 화면 목록 `/todo`, 곳 목록과 너비 표
- `docs/features/chat/warm-companion/design.md`, `docs/features/chat/app-shell/README.md` 의 네 곳 줄
- `docs/features/proactive/attention/README.md` "할 일" 절
- 이 기능 README 의 지금 동작, `covers:`, `상태:`, 설계의 PR 진행 줄

### 3. 브라우저 테스트

- 새 `web/test/browser/todo-screen.spec.ts`: 다섯 곳과 점(열린 할 일이 생기면 점, 끝내면 사라짐), 챙기는 할 일 순서와 제안 안 보임, 줄마다 끝냄과 그만둠과 고치기, 끝냄과 그만둠 뒤 오늘 묶음으로 옮김, 할 일 더하기, 빈 상태, 완료한 일 날짜 머리와 접기와 종류마다 상태마다 한 줄(대역), 펼치고 접기, 안의 줄 "N건 더 보기", 단추가 없는 줄, 남의 할 일이 보이지 않고 끝냄과 그만둠과 고치기가 404.
- "대화에서 보기" 진입: 가짜 Hermes 로 실제 맡긴 일 카드를 만든 기본 대화(`task-card.spec.ts` 의 준비 도우미)에서 그 카드로 스크롤, 맨 아래 30개 밖의 답(`chat-paging.spec.ts` 의 준비 방식)은 주변을 받아 열고 그 답으로 감, `atMessage` 는 그 메시지로 감. 대역 완료한 일 줄의 `chat` 에 실제 번호를 넣는다.
- 점이 붙으면 "할 일" 링크 이름이 바뀌므로 `loading.spec.ts` 의 이름 정확 일치 찾기를 확인한다.
- `shell.spec.ts`, `warm-chat-screen.spec.ts`, `loading.spec.ts`, `motion.spec.ts` 의 곳 수와 순서.

## 검증

```bash
cd web && pnpm lint && pnpm format:check && pnpm typecheck && pnpm test:node
cd web && pnpm test:browser todo-screen.spec.ts shell.spec.ts warm-chat-screen.spec.ts loading.spec.ts motion.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/use-chat-place-entry.ts` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/test/browser/todo-screen.spec.ts` | 신규 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/warm-chat-screen.spec.ts` | 수정 |
| `web/test/browser/loading.spec.ts` | 수정 |
| `web/test/browser/motion.spec.ts` | 수정 |
| `docs/features/chat/single-chat-ui/spec.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
| `docs/features/chat/app-shell/README.md` | 수정 |
| `docs/features/chat/single-chat-ui/README.md` | 수정 |
| `web/src/components/chat/task-card-navigation.ts` | 수정 (`answerOf` 내보내기) |
| `docs/features/proactive/attention/README.md` | 수정 |
| `docs/features/chat/todo-screen/README.md` | 수정 |
| `docs/features/chat/todo-screen/design.md` | 수정 |
