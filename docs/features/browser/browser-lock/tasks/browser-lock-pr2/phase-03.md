# Phase 03. 띠와 보기 전용 화면(웹)

**Execution profile**: standard

## 목표

`owner` 사건으로 다섯 띠를 그리고, 사람이 아닐 때 원격 화면과 `/browser` 의 주소 칸을 막는다.

**범위 외**: 대화 카드(phase 4).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "PR2 화면과 API" 화면 표, 스펙 REQ2(DECISION37 개정)

- 띠는 `web/src/components/browser/screen-hold-band.tsx`, 판정은 `web/src/lib/screen-hold.ts`, 사건은 `use-screen-stream.ts`, 화면은 `browser-screen.tsx` 와 `browser-screen-toolbar.tsx` 다.
- `/browser` 와 대화 패널이 같은 `BrowserScreen` 을 쓴다.

## 의도 메모

- `owner` 사건이 오지 않은 옛 서버에서는 지금처럼 `hold` 와 `tabs.agent` 로 그린다(배포 순서 안전).
- 확인 띠는 `AGENT`, `NONE` 에서만 뜨고 `APPROVED` 에서는 뜨지 않는다.
- HANDED 띠의 "다 했어요" 는 `POST /api/v1/handoffs/{handoffId}/finish` 다. 웹 라우트 `web/src/app/api/handoffs/[handoffId]/finish/route.ts` 를 둔다.

## 작업 항목

### 1. `screen-hold.ts`: 사건에서 띠 종류(`agent`, `approved`, `taken`, `handed`, `idle`)와 이름, 대화 링크, 남은 수를 고르는 순수 함수와 단위 테스트.
### 2. 띠 부품: 글, 단추, 일 이름 링크, " 외 N건".
### 3. 보기 전용: 사람이 아니면 입력을 막고 누르면 확인 띠. 주소 칸과 시작 주소, `/browser` 의 직접 로그인 시작도 막는다.
### 4. 브라우저 테스트: `user-browser-screen.spec.ts` 에 다섯 띠와 보기 전용, 다 했어요.

## 검증

```bash
cd web && pnpm typecheck && pnpm test:node && pnpm lint
cd web && pnpm test:browser user-browser-screen.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/screen-hold.ts` | 수정 |
| `web/src/components/browser/screen-hold-band.tsx` | 수정 |
| `web/src/components/browser/use-screen-stream.ts` | 수정 |
| `web/src/components/browser/browser-screen.tsx` | 수정 |
| `web/src/lib/browser-api.ts` | 수정 |
| `web/src/app/api/handoffs/[handoffId]/finish/route.ts` | 신규 |
| `web/test/unit/screen-hold.test.ts` | 수정 |
| `web/test/browser/user-browser-screen.spec.ts` | 수정 |
