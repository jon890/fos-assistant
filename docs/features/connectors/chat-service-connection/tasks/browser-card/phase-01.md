# Phase 01. 카드 틀과 기본 비서 이름 없애기

**Execution profile**: standard

## 목표

답 아래 카드가 함께 쓰는 틀 `chat-card-frame.tsx` 를 만들고 로그인 카드와 넘기기 카드를 옮긴다. 기본 대화에서 기본 비서의 이름표와 이름을 그리지 않는다.

**범위 외**: 브라우저 카드와 상태 줄(phase 03). 결제 넘기기 카드의 두 단추는 그대로다(PR7).

## 컨텍스트

**요구사항**: REQ11, REQ13

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 「PR5 카드 틀과 이름」

- 로그인 카드: `web/src/components/chat/login-card.tsx`. 넘기기 카드: `web/src/components/chat/handoff-list.tsx` 의 `HandoffCard`.
- 기본 대화는 `conversation-session-view.tsx` 의 `room` 이다. 기본 비서의 답은 `turn.answeredBy` 가 없는 답이다(`@/lib/mention` 의 `answerAgentOf`).
- 머리 줄 `conversation-header.tsx`, 휴대폰 위 막대 `mobile-top-bar.tsx`(제목은 앱 이름), 답 줄 `assistant-row.tsx`, 맡김 줄 `delegation-lines.tsx`.

## 의도 메모

- 기본 비서인지는 서버 변경 없이 웹이 정한다. 보관함 대화와 전문 에이전트 대화는 지금 그대로다.
- 머리 줄의 상태 줄 자리는 phase 03 이 채운다. 이 phase 는 `status` 자리(ReactNode)만 연다.

## 작업 항목

### 1. `web/src/components/chat/chat-card-frame.tsx`

`ChatCardFrame({ title, status, children, actions, expanded, testId })`. 머리(이름과 상태 한 줄), 내용 자리, 단추 자리.

### 2. 로그인 카드와 넘기기 카드가 틀을 쓴다

`login-card.tsx`, `HandoffCard` 의 겉 `section` 을 틀로 바꾼다. `data-testid` 는 그대로 둔다.

### 3. 이름 없애기

- `conversation-header.tsx`: `room` 이면 이름표와 이름 대신 `status` 를 그린다.
- `assistant-row.tsx`: `hideName` 이면 이름표와 이름을 그리지 않는다. `message-list.tsx` 가 `room && !turn.answeredBy` 로 넘긴다.
- `delegation-lines.tsx`: 맡긴 쪽 이름을 숨길 때 「○○ 담당에게 맡김」.
- 숨김 판정은 `assistant-row.tsx` 의 context `RoomAnswers`(대화 화면이 `room` 으로 둔다)와 답 줄의 `agent` prop 이 없는지(대화의 에이전트가 쓴 답)로 한다. `@` 멘션 답과 멘션 기다림 줄은 `agent` 가 있어 이름이 남는다. `message-bubble.tsx` 는 고치지 않는다.
- 휴대폰 위 막대는 기본 대화에서 이미 앱 이름을 보인다. 상태 줄로 바꾸는 것은 phase 03 이다.

### 4. 테스트

`web/test/browser/conversation-header.spec.ts`(새로): 기본 대화의 머리 줄과 기본 비서 답에 이름이 없고 맡김 줄이 「○○ 담당에게 맡김」 이며, 멘션 답과 보관함 대화에는 이름이 있다. 로그인 카드와 넘기기 카드가 같은 틀(`data-card-frame`)인지 본다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && pnpm test:browser test/browser/conversation-header.spec.ts test/browser/login-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/chat-card-frame.tsx` | 신규 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/handoff-list.tsx` | 수정 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/chat/assistant-row.tsx` | 수정 |
| `web/src/components/chat/delegation-lines.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/browser/conversation-header.spec.ts` | 신규 |
| `web/src/components/chat/message-bubble.tsx` | 수정 (`room` 을 답 줄에 넘김) |
| `web/src/components/chat/message-list.tsx` | 수정 (`room` 을 답 줄에 넘김) |
| `web/src/components/chat/message-list-types.ts` | 수정 |
| `web/test/browser/agent-team-delegation.spec.ts` | 수정 (기본 대화의 맡김 줄과 이름) |
| `web/test/browser/agent-team-mention.spec.ts` | 수정 (기본 비서 답의 이름) |
| `web/test/browser/agent-team-room.spec.ts` | 수정 (머리 줄의 이름표) |
| `web/test/browser/login-card.spec.ts` | 수정 (카드 틀 표지) |
