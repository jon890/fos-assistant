# Phase 02. 「저장한 로그인」 화면

**Execution profile**: standard

## 목표

「내 브라우저」(`/browser`) 에 「저장한 로그인」 부분을 더해 사이트마다 이름, 아이디, 날짜, 상태, 스위치, 지우기, 최근 기록과 「지운 로그인의 기록」 을 보인다.

**범위 외**: 대화 로그인 카드의 저장 안내(`notice`)는 PR1 의 남은 PR 이 카드 API 와 함께 그린다.

## 컨텍스트

**요구사항**: REQ9, REQ11

**근거 문서**: `docs/features/in-chat-login/spec.md` 의 REQ9, `docs/features/in-chat-login/design.md` 의 「PR2 목록 API」

- 서버 라우트는 `web/src/app/api/browser/agent-control/route.ts` 처럼 `rejectCrossOrigin` 과 `callControlPlane` 을 쓴다(rule-55).
- 스위치와 오류 문구는 `web/src/components/browser/agent-control-switch.tsx` 를 따른다.
- 화면 문구는 해요체와 제품 용어(rule-58)를 쓴다.

## 의도 메모

- 부분은 `UserBrowserPanel` 밖, 페이지에 따로 둔다. 브라우저가 없거나 기능이 꺼져도 저장한 로그인은 남기 때문이다(스펙 DECISION38).

## 작업 항목

### 1. 서버 라우트와 도우미

`web/src/app/api/browser/saved-logins/route.ts`(GET), `web/src/app/api/browser/saved-logins/[site]/route.ts`(PATCH, DELETE), `web/src/lib/saved-logins.ts`(타입, 호출, 상태와 기록 문구).

### 2. 화면

`web/src/components/browser/saved-logins.tsx`, `web/src/app/browser/page.tsx` 에 붙이기, `user-browser-panel.tsx` 의 지우기 확인 창 문구에 「저장한 로그인은 남아요」.

### 3. 테스트

`web/test/unit/saved-logins.test.ts`(문구 도우미), `web/test/browser/saved-logins.spec.ts`(목록, 스위치, 지우기, 지운 로그인의 기록, 꺼진 기능 안내, 비밀번호 칸 없음).

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm format:check
cd web && node --test test/unit/saved-logins.test.ts
cd web && pnpm test:browser test/browser/saved-logins.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/browser/saved-logins/route.ts` | 신규 |
| `web/src/app/api/browser/saved-logins/[site]/route.ts` | 신규 |
| `web/src/lib/saved-logins.ts` | 신규 |
| `web/src/components/browser/saved-logins.tsx` | 신규 |
| `web/src/app/browser/page.tsx` | 수정 |
| `web/src/components/browser/user-browser-panel.tsx` | 수정 |
| `web/test/unit/saved-logins.test.ts` | 신규 |
| `web/test/browser/saved-logins.spec.ts` | 신규 |
