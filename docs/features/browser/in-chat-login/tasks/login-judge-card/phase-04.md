# Phase 04. 웹의 새 단계와 카드 다시 읽기

**Execution profile**: standard

## 목표

웹 로그인 카드가 `JUDGING`, `NOT_LOGIN`, `screen` 을 받아 그리고, 카드가 열려 있는 동안 끝나지 않은 모든 단계에서 상태를 다시 읽으며, 승인 단추 글을 자르지 않고 줄을 바꿔 보인다.

**범위 외**: 서버(phase 03).

## 컨텍스트

**요구사항**: REQ18, REQ20, REQ22

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 단계와 카드" 와 그 2026-12-05 줄, "로그인 카드 모양(시안 B)"

- 응답 검사는 `web/src/lib/handoff-login.ts` 의 `safeLoginCardState`, 다시 읽기는 `web/src/components/chat/use-login-card.ts` 의 `useStatePolling`, 그리기는 `login-card.tsx`, `login-form.tsx`, `approval-panel.tsx` 다.
- 웹 파일은 400줄 상한이다(`scripts/checks/check-file-length.mjs`).

## 의도 메모

- `JUDGING` 은 1초, 그 밖의 끝나지 않은 단계는 2초마다 읽는다. 접힌 카드와 보내는 중에는 읽지 않는다. 사람의 요청이 끼면 그 앞 읽기의 응답은 버린다(rule-68).
- 간편 로그인 선택지의 이름은 서버가 제공자 사이트 이름표로 주므로 단추 글 안에 있지 않아도 받는다.

## 작업 항목

### 1. `web/src/lib/handoff-login.ts`

`LoginStep` 에 `JUDGING`, `NOT_LOGIN`, 상태에 `screen` 을 더하고 검사한다. 승인 단추 글은 80자까지 받는다. `NOT_LOGIN` 의 안내 글을 더한다.

### 2. 카드 부품

- `use-login-card.ts`: 펼친 카드의 끝나지 않은 단계에서 다시 읽기.
- `login-form.tsx`: `screen` 이 `primary` 면 큰 "화면에서 직접 할게요". `JUDGING` 은 도는 표시와 "로그인 화면을 읽고 있어요", `NOT_LOGIN` 은 "로그인 화면을 찾지 못했어요" 와 "로그인을 마쳤어요".
- `approval-panel.tsx`: 단추 글 줄 바꿈.

### 3. 테스트

- `web/test/unit/handoff-login.test.ts`: 새 단계와 `screen`, 80자 글.
- `web/test/browser/login-card.spec.ts`: `JUDGING` 뒤 칸이 보이는 흐름, `NOT_LOGIN`, 승인 단추의 긴 글 줄 바꿈, 펼친 카드가 칸 단계에서도 다시 읽어 승인 화면으로 바뀜.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/unit/handoff-login.test.ts test/node/handoff-login-route.test.ts
cd web && pnpm test:browser login-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `web/src/components/chat/login-form.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/approval-panel.tsx` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/node/handoff-login-route.test.ts` | 수정 |
