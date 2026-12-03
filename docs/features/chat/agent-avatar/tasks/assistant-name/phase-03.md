# Phase 03. 설정 이름 칸과 기다림 글

**Execution profile**: standard

## 목표

설정의 기본 비서 이름 칸을 비워 저장할 수 있게 하고, 기다림 글이 지은 이름을 쓰게 한다.

**범위 외**: 위 막대와 머리 줄(phase 4).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/chat/agent-avatar/design.md` 의 "화면의 지은 이름"

이름 칸은 `web/src/components/agent/agent-introduction-section.tsx`, 기다림 글은 `web/src/components/chat/waiting-indicator.tsx`, 기본 비서 판정은 `web/src/lib/agent.ts` 의 `primary` 칸이다.

## 작업 항목

### 1. `web/src/lib/agent.ts`

`PRIMARY_AGENT_NAME`, `assistantNameOf(agents)`, `subjectOf(name)` 을 더한다.

### 2. 이름 칸

`AgentIntroductionSection` 이 `primary` 를 받아 빈 이름 저장을 허락하고 안내 글을 보인다. 저장 뒤 응답의 이름을 쓴다.

### 3. 기다림 글

`WaitingIndicator` 가 이름을 받아 보이는 글과 읽기 이름을 만든다. `MessageList` 와 대화 뷰가 기본 비서 대화에서만 지은 이름을 넘긴다.

### 4. 테스트

`web/test/node` 에 `assistantNameOf`, `subjectOf` 단위 테스트. 브라우저 테스트 `agent-avatar-name.spec.ts` 의 설정 저장과 다시 열기, 기다림 글.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/agent.ts` | 수정 |
| `web/src/components/agent/agent-introduction-section.tsx` | 수정 |
| `web/src/components/agent/agent-detail-body.tsx` | 수정 |
| `web/src/components/chat/waiting-indicator.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/node/assistant-name.test.ts` | 신규 |
| `web/test/browser/agent-avatar-name.spec.ts` | 신규 |
| `web/test/browser/observe-running.spec.ts` | 수정 (읽기 이름이 지은 이름을 따라가 정규식으로 찾는다) |
| `web/test/browser/flow-progress.spec.ts` | 수정 (같은 까닭) |
