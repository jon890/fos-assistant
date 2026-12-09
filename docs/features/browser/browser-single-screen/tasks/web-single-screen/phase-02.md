# Phase 02. 웹 원격 화면: 탭 고르기 없애기와 넘긴 화면의 끝 묻기

**Execution profile**: standard

## 목표

원격 화면 도구 줄에서 탭 고르기를 없애고 주소 칸과 제목만 둔다. 넘기기 카드와 로그인 카드는 시작 탭 없이 지금 화면을 연다.

**범위 외**: 답의 브라우저 카드와 기다림 줄(phase 03).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/browser/browser-single-screen/design.md` 의 "원격 화면", "PR2 화면과 API", `docs/code-rules/rule-55.md` 부터 `rule-62.md`, `rule-69.md`

- 화면 부품: `web/src/components/browser/browser-screen.tsx`, `browser-screen-toolbar.tsx`, `use-screen-stream.ts`, `screen-input.ts`, `user-browser-panel.tsx`, `web/src/app/browser/page.tsx`.
- 넘기기 화면: `web/src/components/chat/handoff-screen.tsx`, `use-conversation-handoffs.tsx`, `web/src/lib/handoff.ts` 의 `watchHandoffTab`, `rebaseHandoffWatch`, `handoffBrowserHref`, `safeHandoff`.
- 로그인 카드: `web/src/components/chat/login-card.tsx`, `use-login-card.ts`(`screenTab`).
- 서버는 phase 01 부터 `screen` 사건 `{title, url, attached}` 를 보낸다. `tabs` 사건도 한 배포 동안 오지만 웹은 무시한다.

## 의도 메모

- 넘기기 응답의 `tab` 은 이번에도 온다. 웹은 그 값을 쓰지 않고, 어떤 `need` 든 비어 와도 받는다(다음 브라우저 PR 이 서버에서 비운다).
- 끝 묻기의 기준 주소는 넘기기 번호마다 대화 화면의 hook 이 든다(rule-69). 카드가 자리를 옮겨도 남아야 한다.
- 옛 서버용 띠 판정(`tabs` 의 `agent`)은 없앤다. `owner` 사건이 잠금 PR2 부터 늘 온다. `web/src/lib/screen-hold.ts` 의 `holdBand` 세 번째 인자 `watchingAgentTab` 과 그 분기를 지운다.
- 플러그인이 넘긴 탭은 서버가 `attached` 거짓으로 보낸다. 그래서 결제나 본인 인증 넘기기에서도 그 탭의 주소가 기준이 된다.

## 작업 항목

### 1. 화면 사건과 입력

- `use-screen-stream.ts`: `screen` 사건을 받아 상태 `screen` 으로 두고 주소 칸에 초점이 없으면 주소를 맞춘다. `startTab`, `followAgent`, `onTabs`, `tabs` 상태와 `tab` 입력 보내기를 없애고 `onScreen` 을 둔다.
- `screen-input.ts`: `ScreenInput` 에서 `tab` 을 빼고 `screenTabId` 를 지운다. `web/test/unit/browser-screen-input.test.ts` 의 `screenTabId` 테스트도 지운다.
- `lib/screen-hold.ts`: `holdBand(owner, hold)` 로 줄이고 `web/test/unit/screen-hold.test.ts` 를 맞춘다.
- `browser-screen-toolbar.tsx`: 탭 고르기(`NativeSelect`)를 없애고 주소 칸 위에 제목 한 줄(`data-testid="screen-title"`, 한 줄 말줄임)을 둔다.
- `browser-screen.tsx`, `user-browser-panel.tsx`, `app/browser/page.tsx`: `startTab`, `followAgent` 와 `/browser` 의 `tab` 인자를 없앤다.

### 2. 넘기기 카드와 로그인 카드

- `lib/handoff.ts`: `watchHandoffScreen(state, screen)` 과 `rebaseHandoffWatch(screen)` 으로 바꾼다. `attached` 가 참인 사건은 상태를 바꾸지 않고 묻지 않는다. 처음 받은 `attached` 거짓 사건의 주소가 기준이고, 그 뒤 `attached` 거짓 사건의 주소가 `#` 뒤를 빼고 다르면 `changed` 다. `handoffBrowserHref` 는 늘 `/browser` 다. `safeHandoff` 는 `tab` 이 null 이면 `need` 와 상관없이 받는다.
- `handoff-screen.tsx`, `use-conversation-handoffs.tsx`: `onTabs` 를 `onScreen` 으로 바꾸고 `startTab` 을 없앤다.
- `login-card.tsx`, `use-login-card.ts`: `screenTab` 과 `tab` 넘기기를 없앤다.

### 3. 테스트

- `web/test/unit/handoff.test.ts`: 딸린 창 사건은 묻지 않음, 주소가 바뀌면 물음, "아직이에요" 뒤 새 기준, `tab` 이 빈 LOGIN 넘기기를 받음.
- `web/test/browser/user-browser-screen.spec.ts`: 탭 고르기 없음(`getByLabel("탭")` 0개), 제목과 주소가 `screen` 사건을 따름, `tab` 입력을 보내지 않음.
- `web/test/browser/handoff-card.spec.ts`, `login-card.spec.ts`: `tabs` 사건을 `screen` 사건으로 바꾸고, 딸린 창이 뜨고 닫혀도 묻지 않음과 주소가 바뀌면 물음을 본다. `tab` 입력 기대는 "보내지 않는다" 로 바꾼다.
- `web/test/browser/fake-screen.ts` 에 `screen` 사건 도우미가 필요하면 더한다.

## 검증

브라우저 테스트는 마지막 phase 에서 돌린다.

```bash
pnpm --dir web test:node
pnpm --dir web exec tsc --noEmit
pnpm --dir web lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/browser/use-screen-stream.ts` | 수정 |
| `web/src/components/browser/screen-input.ts` | 수정 |
| `web/src/components/browser/browser-screen-toolbar.tsx` | 수정 |
| `web/src/components/browser/browser-screen.tsx` | 수정 |
| `web/src/components/browser/user-browser-panel.tsx` | 수정 |
| `web/src/app/browser/page.tsx` | 수정 |
| `web/src/lib/handoff.ts` | 수정 |
| `web/src/components/chat/handoff-screen.tsx` | 수정 |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 (`startTab` 없애기) |
| `web/src/lib/screen-hold.ts` | 수정 |
| `web/test/unit/handoff.test.ts` | 수정 |
| `web/test/unit/browser-screen-input.test.ts` | 수정 |
| `web/test/unit/screen-hold.test.ts` | 수정 |
| `web/test/browser/user-browser-screen.spec.ts` | 수정 |
| `web/test/browser/handoff-card.spec.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/browser/fake-screen.ts` | 수정 |
