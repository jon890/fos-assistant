# Phase 02. 설정 "AI 구독" 화면(web)

**Execution profile**: standard

## 목표

설정에 "AI 구독" 화면을 두고 토큰 넣기, 바꾸기, 지우기와 상태, 안내를 보인다.

**범위 외**: 거절됨 알림과 다시 넣기 안내 문구(PR5). 화면은 상태 `REJECTED` 를 "다시 넣어 주세요" 로만 그린다.

## 컨텍스트

**요구사항**: REQ2, REQ3

**근거 문서**: `docs/features/admin/claude-subscription/spec.md` REQ2, REQ3, DECISION19, DECISION20

- 서버 라우트는 `web/src/app/api/briefing/route.ts` 꼴(`callControlPlane`, `readJsonBody`, `errorResponse`). 화면은 `web/src/components/settings/briefing-settings.tsx` 꼴.
- 설정 묶음은 `web/src/components/shell/settings-area.ts` 의 `SETTINGS_GROUPS`. "AI 구독" 줄은 목록 응답이 비지 않을 때만 그린다.
- 오류 문구는 `web/src/components/error-message.ts`.

## 의도 메모

- 목록이 비면(관리자가 켜지 않았고 남은 토큰이 없음) 설정 줄도 없고, 주소로 들어와도 "지금 넣을 수 있는 AI 구독이 없어요" 만 보인다.

## 작업 항목

### 1. 서버 라우트와 lib

`web/src/app/api/ai-subscriptions/route.ts`(GET), `web/src/app/api/ai-subscriptions/[provider]/route.ts`(PUT, DELETE), `web/src/lib/ai-subscription.ts`.

### 2. 화면

`web/src/app/settings/ai-subscription/page.tsx`, `web/src/components/settings/ai-subscription-settings.tsx`. 형식 오류는 칸 아래, 저장할 수 없음은 알림 줄. 꺼진 범주는 지우기만.

### 3. 설정 줄

`settings-area.ts` 에 조건부 줄, `settings-shell.tsx` 가 목록을 읽어 보인다.

### 4. 테스트

`web/test/node/settings-area.test.ts` 갱신, `web/test/browser/ai-subscription-settings.spec.ts` 신규(가짜 응답으로 넣기, 형식 오류, 꺼진 범주).

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && node --test test/node/settings-area.test.ts
cd web && pnpm test:browser test/browser/ai-subscription-settings.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/ai-subscriptions/route.ts` | 신규 |
| `web/src/app/api/ai-subscriptions/[provider]/route.ts` | 신규 |
| `web/src/lib/ai-subscription.ts` | 신규 |
| `web/src/app/settings/ai-subscription/page.tsx` | 신규 |
| `web/src/components/settings/ai-subscription-settings.tsx` | 신규 |
| `web/src/components/shell/settings-area.ts` | 수정 |
| `web/src/components/shell/settings-shell.tsx` | 수정 |
| `web/src/components/error-message.ts` | 수정 |
| `web/test/node/settings-area.test.ts` | 수정 |
| `web/test/browser/ai-subscription-settings.spec.ts` | 신규 |
