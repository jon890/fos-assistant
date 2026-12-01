# Phase 03. 브라우저 카드와 상태 줄

**Execution profile**: standard

## 목표

답 안에 브라우저 카드를 그리고, 머리 줄과 휴대폰 위 막대에 마지막 답의 상태 줄을 둔다. 「에이전트 화면 보기」 단추를 지운다.

**범위 외**: 백엔드(phase 02). 웹 중계 route 는 이 phase 가 만든다.

## 컨텍스트

**요구사항**: REQ9, REQ10, REQ11

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 「PR5 브라우저 카드」, 「PR5 상태 줄」

- 브라우저 활동 판정은 지금 `web/src/lib/agent-browser.ts` 의 `agentUsesBrowser` 다. 이 파일과 `agent-browser.tsx` 는 지운다.
- 원격 화면 부품은 `web/src/components/browser/browser-screen.tsx` 의 `BrowserScreen` 이고 `startTab` 으로 탭을 연다.
- 도구 종류는 `web/src/lib/tool-kind.ts` 에 둔다.

## 의도 메모

- 그림은 카드가 보이고(`IntersectionObserver`) 끝나지 않았을 때만 2초마다 부른다. 끝나면 버린다.
- 카드 높이는 그림 유무와 상관없이 같다(rule-69).

## 작업 항목

### 1. `web/src/lib/status-line.ts`

상태 줄과 카드 상태를 정하는 순수 함수. 우선순위는 설계 표 그대로다.

### 2. `web/src/components/chat/browser-card.tsx`

카드 틀 위에 사이트 이름, 상태 한 줄, 그림. 누르면 `BrowserScreen` 을 카드 자리(좁은 화면은 전체)에 연다.

### 3. 상태 줄 자리

`conversation-header.tsx` 와 위 막대 제목 자리에 상태 줄. 누르면 그 답의 카드로 옮긴다.

### 4. 지우기

`agent-browser.ts`, `agent-browser.tsx`, 그 테스트와 패널 종류 `agent-browser`.

### 5. 웹 중계 route

`web/src/app/api/chat/conversations/[conversationId]/executions/[executionId]/browser-card/route.ts` 와 `browser-frame/route.ts`. 그림은 그대로 넘기고 `Cache-Control: no-store` 를 둔다.

### 6. 테스트

`web/test/node/status-line.test.ts`, `web/test/browser/browser-card.spec.ts`.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && node --test test/node/status-line.test.ts
cd web && pnpm test:browser test/browser/browser-card.spec.ts test/browser/conversation-header.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/status-line.ts` | 신규 |
| `web/src/components/chat/browser-card.tsx` | 신규 |
| `web/src/lib/agent-browser.ts` | 삭제 |
| `web/src/components/chat/agent-browser.tsx` | 삭제 |
| `web/src/app/api/chat/conversations/[conversationId]/executions/[executionId]/browser-card/route.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/executions/[executionId]/browser-frame/route.ts` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/use-todo-panel-control.ts` | 수정 |
| `web/src/components/chat/conversation-session-types.ts` | 수정 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `web/test/unit/agent-browser.test.ts` | 삭제 |
| `web/test/browser/agent-browser.spec.ts` | 삭제 |
| `web/test/node/status-line.test.ts` | 신규 |
| `web/test/browser/browser-card.spec.ts` | 신규 |
