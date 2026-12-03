# Phase 04. 넓은 화면 머리 줄의 이름과 위 막대 이어받기

**Execution profile**: standard

## 목표

이름을 지은 사용자의 넓은 화면 기본 대화 머리 줄에 그 이름을 보이고, 따뜻한 동반자 PR4 가 만든 휴대폰 위 막대 이름을 이어받으며, 개정한 다른 기능의 규칙 줄을 고친다.

**범위 외**: 얼굴 그림(따뜻한 동반자 PR4, 이 스펙 PR2). 휴대폰 위 막대 이름 자체의 구현(코디네이터가 따뜻한 동반자 PR4 에 맡겼다).

## Blocked 조건 (선택)

- 따뜻한 동반자 PR4 가 main 에 머지되지 않았다 → 머리 줄과 문서는 먼저 하고, 휴대폰 위 막대 확인과 `shell.spec.ts`, `agent-team-room.spec.ts` 맞추기는 머지 뒤 main 을 합쳐 한다.

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/chat/agent-avatar/design.md` 의 "화면의 지은 이름", "다른 기능의 규칙 변경"

넓은 화면 머리 줄은 `conversation-header.tsx` 의 `room` 갈래다. 브라우저 상태 줄은 `data-status-line` 을 가진 요소이고 휴대폰 위 막대는 `group-has-[[data-status-line]]` 로 제목을 숨긴다.
브라우저 테스트의 검사 사용자 기본 비서는 "브라우저 비서" 라 지은 이름으로 취급된다.

## 작업 항목

### 1. 머리 줄

`ConversationHeader` 가 `assistantName` 을 받아 `room` 일 때 왼쪽에 말줄임 한 줄로 보이고, 상태 줄이 있으면 숨긴다.

### 2. 위 막대 이어받기

main 을 합친 뒤 위 막대 제목이 이름을 바꾼 뒤 대화 곳으로 돌아오면 새 이름인지 브라우저 테스트로 본다. 겹치는 구현은 하지 않는다.

### 3. 문서

대화로 하는 서비스 연결 스펙에 개정 줄을 넣는다. 기능 README 를 지금 동작으로 고치고 `node scripts/docs/move-features.ts` 를 돌린다.

### 4. 테스트

`agent-avatar-name.spec.ts` 에 넓은 화면 머리 줄, 짓지 않은 사용자, 긴 이름 말줄임을, `browser-card.spec.ts` 에 상태 줄 동안 이름이 숨는 것을 더한다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node && pnpm test:browser agent-avatar-name.spec.ts browser-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/browser/agent-avatar-name.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `docs/features/connectors/chat-service-connection/spec.md` | 수정 |
| `docs/features/chat/agent-avatar/README.md` | 수정 |
| `docs/features/chat/README.md` | 수정 |
