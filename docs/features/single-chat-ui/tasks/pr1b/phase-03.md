# Phase 03. 설정에 「대화」·「계정」 묶음과 「지난 대화」 보관함을 둔다

**Execution profile**: standard

## 목표

설정 묶음에 「지난 대화」, 「예약 작업」, 「기억」, 「화면 밝기」, 「로그아웃」, `ADMIN` 만의 「관리자 화면」 을 두고, 「외부 서비스 연결」 을 설정에서 뺀다. 보관함은 지난 대화를 읽고 「지우기」 만 둔다.

**범위 외**: 아침 브리핑 설정(PR5). 알림 목록(phase 6 에서 지운다).

## 컨텍스트

**요구사항**: REQ2(웹), REQ4(설정 묶음, `/tasks`·`/memory` 가 설정 틀)

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「화면 틀」 의 설정 묶음 줄, spec DECISION21, DECISION22, DECISION35

- 묶음 배열은 `components/shell/settings-area.ts` 의 `SETTINGS_GROUPS` 이고 `isSettingsArea` 가 설정 틀 경로를 정한다.
- 이름 메뉴의 항목(화면 밝기, 관리자 화면, 로그아웃, 역할을 읽지 못한 때의 「다시 읽기」)은 `components/shell/account-menu.tsx` 에 있다.
- 지난 대화 목록은 `components/shell/conversation-nav.tsx`(제목 찾기, 날짜·예약 작업 묶음, 이름 바꾸기·지우기 메뉴)와 `conversations-provider.tsx` 가 그린다.
- 보관함 대화의 읽기 전용 안내는 `components/chat/read-only-notice.tsx` 다.

## 의도 메모

- 보관함 화면은 `conversation-nav.tsx` 를 옮겨 쓰고 이름 바꾸기를 뺀다. 새로 쓰지 않는다.
- 「화면 밝기」 와 「로그아웃」 은 주소가 없는 줄이라 묶음 목록 안에서 바로 동작한다.
- 「대화로」 는 늘 `/` 다(`back-to-chat.ts`).

## 작업 항목

### 1. `settings-area.ts`, `settings-shell.tsx`

- 「대화」 묶음(`/settings/history`, `/tasks`, `/memory`), 「계정」 묶음(화면 밝기, 관리자 화면, 로그아웃)을 더하고 「외부 서비스 연결」 줄을 뺀다.

### 2. `app/settings/history/page.tsx`(신규), `components/shell/conversation-nav.tsx` → 보관함 목록

- 이름 바꾸기 메뉴를 지우고 「지우기」 만 둔다. 확인 창을 거친다.

### 3. `account-menu.tsx` 의 항목을 설정의 「계정」 묶음 부품(`settings-account.tsx`)으로 옮기고 `account-menu.tsx` 를 지운다

### 4. `back-to-chat.ts` 는 늘 `/`, 보관함 대화 화면의 휴대폰 뒤로 가기는 「지난 대화」

### 5. 테스트

- `web/test/node/settings-area.test.ts` 를 새 묶음으로 고친다.
- 브라우저: `settings.spec.ts`, `account-menu.spec.ts`(설정 「계정」 으로), `theme.spec.ts`, `sign-out.spec.ts`, `admin-area.spec.ts` 의 입구. 보관함의 최근 순서, 제목 찾기, 「지우기」 만 있는 메뉴, 읽기 전용 안내와 「대화로」.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/node/settings-area.test.ts
cd web && pnpm test:browser test/browser/settings.spec.ts test/browser/account-menu.spec.ts test/browser/theme.spec.ts test/browser/sign-out.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/settings-area.ts` | 수정 |
| `web/src/components/shell/settings-shell.tsx` | 수정 |
| `web/src/components/shell/settings-account.tsx` | 신규 |
| `web/src/components/shell/account-menu.tsx` | 삭제 |
| `web/src/components/shell/conversation-nav.tsx` | 수정 |
| `web/src/components/shell/back-to-chat.ts` | 수정 |
| `web/src/app/settings/history/page.tsx` | 신규 |
| `web/test/node/settings-area.test.ts` | 수정 |
| `web/test/browser/settings.spec.ts` | 수정 |
| `web/test/browser/account-menu.spec.ts` | 수정 |
