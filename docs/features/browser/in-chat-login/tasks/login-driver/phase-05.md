# Phase 05. 대화 카드의 칸과 웹 서버 라우트, 문서

**Execution profile**: standard

## 목표

로그인 카드가 단계에 맞는 아이디·비밀번호·인증번호 칸과 「로그인」 을 보이고, 값을 웹 서버 라우트로 바이트 그대로 넘긴다. 기능 README 의 지금 동작을 고친다.

**범위 외**: 카드 자동 펼치기와 `reenter`(뒤 PR).

## 컨텍스트

**요구사항**: REQ2, REQ7

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 의 단계 표, 설계 DECISION19

- 카드는 `web/src/components/chat/login-card.tsx`, 넘기기 모양은 `web/src/lib/handoff.ts`, 닫기 라우트는 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/close/route.ts` 다.
- 출처 검사는 `web/src/lib/same-origin.ts`, 본문을 흘려보내는 호출은 `web/src/lib/control-plane.ts` 의 스트림 호출을 쓴다.

## 의도 메모

- 문구는 웹이 단계와 `notice` 코드로 정한다. 응답을 받으면 비밀번호와 인증번호 칸을 비운다.
- `SETTLED` 면 2초마다 `GET`, `DONE` 이 되면 닫기 API 를 `DONE` 으로 부른다. 5분이 지나면 화면을 연다. `UNKNOWN` 은 그 자리에 화면을 연다.

## 작업 항목

### 1. `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts`

`GET` 은 그대로 넘기고 응답 모양을 본다. `POST` 는 출처를 보고 본문을 4KB 상한까지 바이트로 읽어 넘는 순간 400 으로 끊는다. 본문을 해석하지 않는다.

### 2. `web/src/lib/handoff-login.ts`

카드 상태 타입과 `safeLoginCardState`.

### 3. `web/src/components/chat/login-card.tsx`

단계 표대로 칸과 단추를 그린다. `autocomplete` 는 `username`, `current-password`, `one-time-code`.

### 4. 문서

`docs/features/browser/in-chat-login/README.md` 의 요구와 지금 동작, 설계의 책임 표(`BrowserLoginHold` 의 자리), 상태 줄. 끝난 계획서 폴더를 지운다.

### 5. 테스트

- `web/test/unit/handoff-login.test.ts`: 응답 모양 판정.
- `web/test/node/handoff-login-route.test.ts`: 다른 출처 거절, 4KB 넘는 본문 400, 본문 그대로 넘김.
- `web/test/browser/login-card.spec.ts`: 칸이 보이고 넣으면 비밀번호 칸이 비며, `wrong` 문구, `CODE` 단계, `SETTLED` 의 「로그인을 마쳤어요」, `DONE` 에서 닫기 호출, `UNKNOWN` 에서 화면.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm exec vitest run test/unit/handoff-login.test.ts
cd web && node --test test/node/handoff-login-route.test.ts
cd web && pnpm exec playwright test test/browser/login-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts` | 신규 |
| `web/src/lib/handoff-login.ts` | 신규 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 신규 |
| `web/test/node/handoff-login-route.test.ts` | 신규 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
