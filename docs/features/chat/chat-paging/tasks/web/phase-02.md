# Phase 02. 요청 상태 훅과 화면 연결

**Execution profile**: standard

## 목표

대화를 열 때와 끝부분을 다시 읽을 때 새 조회를 쓰고, 맨 위와 빈 구간 끝의 감시 요소로 자동으로 이어 받는다.

**범위 외**: 브라우저 테스트와 문서(phase 03).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ6, REQ7, REQ8

**근거 문서**: `docs/features/chat/chat-paging/design.md` 의 "스크롤", "받지 않은 줄로 이동", "실패와 일관성"

- 지금 처음 열기는 `use-conversation-observation.ts`, 다시 읽기는 `use-conversation-history.ts` 의 `refreshMessages` 가 맡는다.
- `message-list.tsx` 는 400줄 상한에 닿아 있어 감시 요소와 위치 유지는 새 훅, 구간 표시는 새 컴포넌트로 둔다.
- 대화 전환 중 응답은 `selectionVersion` 비교로 버린다(REQ3).

## 작업 항목

### 1. `web/src/components/chat/use-message-pages.ts` 신규

받은 범위 상태, 끝마다 요청 중와 실패 상태, `loadEdge(edge)`, `openMessage(target)`(받은 줄에 없으면 `around`/`aroundExecution` 으로 받고 그린 뒤 이동), `refreshLatest()`.

### 2. `web/src/components/chat/use-page-anchors.ts` 신규

`IntersectionObserver` 하나로 맨 위와 빈 구간 끝을 본다. 앞에 붙이기 전 맨 위에 보이는 줄과 위치를 적고 `useLayoutEffect` 로 `scrollTop` 을 맞춘다.

### 3. `web/src/components/chat/page-gap.tsx` 신규

빈 구간 표시, 불러오는 중, "다시 시도".

### 4. 연결

`use-conversation-session-state.ts`(받은 범위 상태, 기억 사용 기준값을 끝부분으로 좁힘), `use-conversation-history.ts`(`refreshMessages` 가 최근 30개를 합친 전체를 돌려줌), `use-conversation-observation.ts`(처음 열기), `use-conversation-retry.ts`(다시 전달 뒤 원래 알림 줄 주변을 덮음), `use-memory-uses.ts`(실행 번호를 100개씩 나눠 묻고 합침), `message-list.tsx`(범위마다 그리기와 감시 요소, 끝부분 신호로 "새 메시지"), `use-conversation-todo.tsx`(카드의 이동을 `openMessage` 로).

### 5. `web/test/node/message-page-memory.test.ts`

기억 사용 실행 번호를 100개씩 나누는 함수(`executionIdChunks`)와 끝부분 신호(`tailSignal`)가 앞 페이지에서 바뀌지 않는지 확인한다.

## 검증

```bash
cd web && node --test test/node/message-page-memory.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm test:node
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/use-message-pages.ts` | 신규 |
| `web/src/components/chat/use-page-anchors.ts` | 신규 |
| `web/src/components/chat/page-gap.tsx` | 신규 |
| `web/src/components/chat/use-conversation-session-state.ts` | 수정 |
| `web/src/components/chat/use-conversation-history.ts` | 수정 |
| `web/src/components/chat/use-conversation-observation.ts` | 수정 |
| `web/src/components/chat/use-conversation-retry.ts` | 수정 |
| `web/src/components/chat/use-memory-uses.ts` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/message-list-types.ts` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/test/node/message-page-memory.test.ts` | 신규 |
