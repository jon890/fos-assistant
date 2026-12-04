# Phase 02. 카드, 결과 줄, 보관함 답 자리에 캐릭터를 붙이고 문서를 맞춘다

**Execution profile**: standard

## 목표

맡긴 일 카드, 결과 도착 줄, 내장 위임 결과 줄, 다른 에이전트 대화의 답 자리가 phase 1 의 `AgentAvatar` 를 쓴다.

**범위 외**: 맡김 줄, 승인 카드 요청자, 에이전트 목록의 이름표(스펙 DECISION27).

## 컨텍스트

**요구사항**: REQ7, REQ8, REQ9, REQ10

**근거 문서**: `docs/features/chat/agent-avatar/design.md` 의 "전문 에이전트 캐릭터(PR3)" 표

- 카드: `web/src/components/chat/task-card.tsx`. 카드 `taskId` 는 맡긴 실행 번호이고 `delegation_activity` 의 `executionId` 와 같다(backend `DelegatedTaskCards` 의 `new TaskCardView(anchor.id(), ...)`).
- 사건: `web/src/components/chat/use-conversation-effects.ts` 의 `delegation_activity` 갈래, 상태는 `use-conversation-session-state.ts`.
- 결과 줄: `delegation-lines.tsx` 의 `ResultArrivalLines`, `system-message.tsx` 의 `native-result-line`, 알림 줄 사건은 `use-conversation-events.ts` 의 `system` 갈래.
- 답 자리: `use-jelly-face.ts`, `waiting-indicator.tsx` 의 `useLiveAvatar`.
- `web/src` 는 파일당 400줄 상한이다. `message-list.tsx`, `message-bubble.tsx`, `conversation-session-view.tsx` 는 건드리지 않는다.

## 작업 항목

### 1. 상태와 문맥

- `use-conversation-session-state.ts` 에 `delegatedTools` 상태, effects 의 `delegation_activity` 갈래에서 `applyDelegatedTool` 로 갱신.
- `conversation-session.tsx` 가 `PrimaryAgentProvider`(에이전트 목록의 `primary` code)와 `DelegatedToolsProvider` 로 감싼다.
- `Turn` 에 `arrivedLive?: boolean`, `system` 사건 줄에만 참.

### 2. 화면

- `task-card.tsx`: `AgentBadge` 대신 `size-6` `AgentAvatar`(test id `task-avatar`), 모습은 `taskLook`, `sawActive` 는 `useLatch(taskActive(card))`.
- `ResultArrivalLines` 와 내장 위임 결과 줄: `size-5` `AgentAvatar`(test id `result-avatar`), `resultLook` 과 `useLatch(turn.arrivedLive)`.
- `use-jelly-face.ts`: 대화 에이전트가 있으면 답 자리 캐릭터를 둔다. `useLiveAvatar` 는 `useAnswerAgent()` 로 `AgentAvatar` 를 그린다.

### 3. 브라우저 테스트

- 새 `web/test/browser/agent-avatar-specialist.spec.ts`: 카드 응답과 대화 단위 SSE 를 대역해 REQ9 의 모습 전환, REQ10 의 결과 줄 `once` 와 새로 고친 뒤 `still`, 기본 대화의 내장 위임 결과 줄이 배지 없는 캐릭터, 움직임 줄이기에서 카드 캐릭터의 애니메이션이 없음.
- `agent-avatar-motion.spec.ts` 의 흑백 스크린샷에 전문 에이전트 20px 줄을 더한다.
- 기존 `task-card.spec.ts`, `agent-team-delegation.spec.ts` 의 `agent-badge` 단언이 깨지면 새 test id 로 고친다.

### 4. 문서

- `docs/features/chat/agent-avatar/README.md`: 전문 에이전트 캐릭터 절, `상태:` 줄을 `구현 완료` 로 바꾸고 `node scripts/docs/move-features.ts`.
- `web/docs/code-architecture.md` 의 색 표에 `jelly-tint-*`.
- 이 계획 폴더를 지운다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:node
cd web && pnpm test:browser test/browser/agent-avatar-specialist.spec.ts test/browser/agent-avatar-motion.spec.ts
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/use-conversation-session-state.ts` | 수정 |
| `web/src/components/chat/use-conversation-effects.ts` | 수정 |
| `web/src/components/chat/conversation-session.tsx` | 수정 |
| `web/src/components/chat/message-types.ts` | 수정 |
| `web/src/components/chat/use-conversation-events.ts` | 수정 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/components/chat/delegation-lines.tsx` | 수정 |
| `web/src/components/chat/system-message.tsx` | 수정 |
| `web/src/components/chat/use-jelly-face.ts` | 수정 |
| `web/src/components/chat/waiting-indicator.tsx` | 수정 |
| `web/test/browser/agent-avatar-specialist.spec.ts` | 신규 |
| `web/test/browser/agent-avatar-motion.spec.ts` | 수정 |
| `docs/features/chat/agent-avatar/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
