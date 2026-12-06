# Phase 02. 웹 카드와 문서

**Execution profile**: standard

## 목표

웹 카드가 `providers`, `codeRequests`, 보안 질문, 그림 글자를 그리고, 간편 로그인을 `{id}` 로 고르며, 원격 화면 뒤 저장 문구를 바꾼다. 기능 README 와 설계를 지금 동작에 맞춘다.

**범위 외**: 한 카드와 닫힌 넘기기, 화면 접기(deferred).

## 컨텍스트

**요구사항**: REQ29, REQ35

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 단계와 카드", "PR8b 카드가 받는 단계 넓히기", "로그인 카드 모양(시안 B)"

- 응답 검사와 호출: `web/src/lib/handoff-login.ts`(`safeLoginCardState`, `callLoginStep`, `loginCardText`)
- 서버 라우트의 본문 검사: `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts`
- 카드: `web/src/components/chat/login-form.tsx`(칸, 선택지, 기억한 방식), `login-card.tsx`, `use-conversation-handoffs.tsx`(제출과 동작 호출)
- 테스트: `web/test/unit/handoff-login.test.ts`, `web/test/node/handoff-login-route.test.ts`, 브라우저 `web/test/browser/login-card.spec.ts`

## 의도 메모

- 서버와 웹은 함께 배포한다. 옛 웹은 `providers` 를 모르고 `options` 가 없어 간편 로그인을 보이지 않고, 옛 서버는 `{id}` 본문을 거절한다.
- 그림은 `data:image/png;base64,` 로 시작하는 값만 `img` 로 그린다. 다른 주소는 응답 검사가 거절한다(외부 주소를 불러오지 않는다).

## 작업 항목

### 1. 응답 검사와 호출

- `LoginStep` 에 `QUESTION`, `CAPTCHA`, `LoginField` 에 `answer`, `captcha` 를 더한다.
- `options`/`LoginOption` 을 `providers`/`LoginChoice{id, name, label}` 로, `method` 를 `LoginChoice` 로 바꾸고 `codeRequests`, `question`, `captcha` 를 검사한다.
- `callLoginStep` 의 `method` 본문은 `{id}` 다. 서버 라우트도 `{id}` 만 다시 만들어 넘긴다.
- `loginCardText`: `reenter` 는 "다음에 자동으로 로그인하도록 아이디와 비밀번호를 저장할까요?", `QUESTION` 은 "화면의 질문에 답해 주세요.", `CAPTCHA` 는 "그림의 글자를 넣어 주세요.".

### 2. 카드

- `login-form.tsx`: 질문 글, 답 칸(가린 칸), 그림과 "다른 그림"(번호로 `action`), 글자 칸, `codeRequests` 단추(번호로 `action`)를 그린다. 간편 로그인과 기억한 방식은 `id` 를 보낸다.

### 3. 문서

- 기능 README 의 카드 API 표와 단계 설명, 설계 "PR8 단계와 카드" 의 `providers`, `method` 행을 이번 동작에 맞춘다.

### 4. 개발 테스트

- `web/test/unit/handoff-login.test.ts`: 새 칸 받기, 그림 주소 거절, 새 문구.
- `web/test/node/handoff-login-route.test.ts`: `method` 본문 `{id}` 만 넘긴다.
- `web/test/browser/login-card.spec.ts`: 질문, 그림 글자, 요청 단추, `providers` 를 데스크톱과 모바일로 돌린다.

## 검증

```bash
cd web && pnpm exec tsc --noEmit
cd web && node --test test/unit/handoff-login.test.ts test/node/handoff-login-route.test.ts
pnpm --dir web test:browser login-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `web/src/lib/handoff-login.ts` | 수정 (응답 검사와 본문) |
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts` | 수정 (`{id}` 본문) |
| `web/src/components/chat/login-form.tsx` | 수정 (새 단계 그리기) |
| `web/test/unit/handoff-login.test.ts` | 수정 (응답 검사) |
| `web/test/node/handoff-login-route.test.ts` | 수정 (본문) |
| `web/test/browser/login-card.spec.ts` | 수정 (카드) |
| `docs/features/browser/in-chat-login/README.md` | 수정 (지금 동작) |
| `docs/features/browser/in-chat-login/design.md` | 수정 (응답 모양 행) |
