# Phase 02. 웹의 내 브라우저 화면을 지우고 연결 화면에 브라우저 칸을 둔다

**Execution profile**: standard

## 목표

메뉴와 연결 화면 머리의 "내 브라우저" 를 지우고 `/browser` 는 `/connections#browser` 로 보낸다. 연결 화면 아래에 스위치와 "모든 사이트에서 로그아웃" 만 있는 "브라우저" 칸을 둔다. 원격 화면의 도구 줄 꼴(무대 모드가 아닌 꼴)을 지운다.

**범위 외**: 서버 글(phase 01), 문서(phase 03), 비서 글 화면(설계 4번).

## 컨텍스트

**요구사항**: REQ9, REQ10

**근거 문서**: `docs/features/browser/handoff-screen/spec.md` 의 REQ9, REQ10, `docs/features/browser/handoff-screen/design.md` 의 "\"외부 서비스 연결\" 화면의 브라우저 칸(2번)", `web/docs/adr/ADR-20261210-handoff-stage.md`

- `BrowserScreen`(`web/src/components/browser/browser-screen.tsx`)은 `bar` 가 있으면 무대 모드, 없으면 도구 줄 꼴이다. 도구 줄 꼴은 `/browser` 의 `UserBrowserPanel` 만 쓴다. 나머지 진입점(`handoff-screen.tsx`, `login-card.tsx`, `browser-card.tsx`)은 모두 `bar` 와 `startUrl={null}` 을 준다.
- 스위치는 `web/src/components/browser/agent-control-switch.tsx`, 확인 창은 `web/src/components/browser/delete-browser-dialog.tsx`, 상태 읽기와 지우기는 `web/src/lib/browser-api.ts` 의 `fetchBrowser`, `browserAction("delete")` 다.
- 연결 화면은 `web/src/components/connector/connector-catalog.tsx` 가 그린다.

## 의도 메모

- 시작 주소(`startUrl`, `/browser?url=`)는 `/browser` 만 썼으므로 `BrowserScreen` 과 `useScreenStream` 에서 함께 지운다. 화면 열기는 늘 시작 주소 없이 연다.
- `ScreenHoldBand` 는 무대 모드에서 "직접 하시겠어요?" 확인 줄로만 쓰인다. 위 띠 꼴(상태 글과 단추)은 도구 줄 꼴에만 쓰였으므로 지운다.
- `/browser` 를 열어 원격 화면의 입력 변환을 보던 브라우저 테스트(`user-browser-screen.spec.ts`)는 지우지 않고 넘기기 카드의 원격 화면으로 열도록 옮긴다. 도구 줄, 전체 화면, 스크롤 단추, 주소 칸, 시작 주소, 위 띠만 보던 테스트는 지운다. 위 띠와 확인 줄의 무대 모드 동작은 `browser-card.spec.ts`, `handoff-card.spec.ts` 가 이미 본다.
- `/browser` 의 만들기, 켜기, 끄기를 보던 `user-browser.spec.ts` 는 화면이 없어지므로 지운다. 관리자 브라우저 목록 테스트는 남긴다.

## 작업 항목

### 1. 라우트와 메뉴

- `web/src/app/browser/page.tsx`: `redirect("/connections#browser")` 하나만 남긴다. 검색어는 버린다.
- `web/src/components/shell/settings-area.ts`: "연결" 묶음을 지운다(줄이 "내 브라우저" 하나뿐이다).
- `web/src/components/shell/place-of.ts` 의 `hidesTabBar` 와 `places.tsx` 의 `hidden` 속성, `app-shell.tsx` 의 호출을 지운다(숨길 주소가 없다).
- `web/packages/shared/src/lib/page-head.ts` 의 `browser` 를 지운다.
- `connector-catalog.tsx` 머리의 "내 브라우저" 링크를 지운다.

### 2. 브라우저 칸 `web/src/components/connector/browser-section.tsx`(신규)

- `<section id="browser" aria-labelledby=...>` 와 머리 `h2` "브라우저" 는 읽기 전부터 그린다. `fetchBrowser` 를 한 번 읽어 `enabled` 가 거짓이면 칸을 지운다(`null`). 읽기 실패는 칸 안에 짧은 안내를 둔다.
- 안에는 `AgentControlSwitch`(있을 때)와 "모든 사이트에서 로그아웃" 단추만 둔다. 단추는 `exists` 가 참일 때만 누를 수 있다. 누르면 `DeleteBrowserDialog`(설명 "로그인한 사이트에서 모두 로그아웃돼요. 저장한 로그인은 남아요.")를 띄우고 확인하면 `browserAction("delete")` 뒤 다시 읽는다. 실패는 `describeFailure` 글로 보인다.
- `connector-catalog.tsx` 의 목록 아래(목록 읽기 실패와 상관없이)에 둔다. 주소에 `#browser` 가 있으면 칸이 그려진 뒤 그 자리로 스크롤한다.

### 3. 도구 줄 꼴 지우기

- `browser-screen.tsx`: `bar` 를 필수로 바꾸고 도구 줄 꼴 분기, `startUrl`, `onClose`, 주소 상태, `useScreenFullscreen` 을 지운다.
- `use-screen-stream.ts`: `startUrl`, `addressRef`, `setAddress` 를 지우고 `openBrowserScreen(null, ...)` 로 연다.
- 세 진입점에서 `startUrl`, `onClose` 속성을 지운다.
- 지우는 파일: `user-browser-panel.tsx`, `browser-screen-toolbar.tsx`, `screen-scroll-controls.tsx`, `use-screen-fullscreen.ts`. 쓰지 않게 된 내보내기(`webUrl` 등)는 테스트가 쓰는지 보고 남기거나 지운다.
- `screen-hold-band.tsx`: 위 띠 꼴을 지우고 확인 줄만 남긴다.
- `browser-screen.tsx` 머리 주석의 흐름 문서 가리킴을 handoff-stage ADR 로 맞춘다.

### 4. 알림 줄 링크 `web/src/lib/system-line-link.ts`

새 끝맺음 `" [브라우저 설정](/connections#browser)"` 와 옛 끝맺음 `" [내 브라우저 설정](/browser)"` 를 둘 다 `href: "/connections#browser"`, `label: "브라우저 설정"` 으로 읽는다.

### 5. 테스트

- `web/test/unit/system-line-link.test.ts`: 옛 줄과 새 줄.
- `web/test/node/settings-area.test.ts`, `web/test/node/place-of.test.ts`: "연결" 묶음과 `/browser` 를 빼고 `hidesTabBar` 테스트를 지운다.
- `web/test/browser/connections-list.spec.ts`: "내 브라우저 화면에는 저장한 로그인 목록이 없다" 를 지우고, 브라우저 칸(스위치와 로그아웃만, 확인 뒤 `DELETE` 한 번, 취소면 없음, 꺼짐이면 칸 없음, 브라우저 없으면 단추 비활성), 머리에 "내 브라우저" 링크 없음, `/browser?tab=x` 가 `/connections#browser` 로 가는 테스트를 더한다.
- `web/test/browser/page-frame.spec.ts`: `/browser` 항목을 지운다.
- `web/test/browser/shell.spec.ts`: "내 브라우저 화면에서는 탭 바가 없다" 를 지운다.
- `web/test/browser/user-browser.spec.ts`: 관리자 목록 테스트만 남기고 나머지를 지운다. 남는 테스트가 그 파일 이름과 맞지 않으면 `admin.spec.ts` 류로 옮기지 않고 파일 이름만 그대로 둔다.
- `web/test/browser/user-browser-screen.spec.ts`: 위 의도 메모대로 넘기기 카드 화면으로 옮긴다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && node --test test/unit/system-line-link.test.ts test/node/settings-area.test.ts test/node/place-of.test.ts
cd web && orch slot heavy -- pnpm test:browser connections-list.spec.ts user-browser-screen.spec.ts user-browser.spec.ts page-frame.spec.ts shell.spec.ts handoff-card.spec.ts login-card.spec.ts browser-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/browser/page.tsx` | 수정(옮기기만) |
| `web/src/components/connector/browser-section.tsx` | 신규 |
| `web/src/components/connector/connector-catalog.tsx` | 수정 |
| `web/src/components/shell/settings-area.ts` | 수정 |
| `web/src/components/shell/place-of.ts` | 수정 |
| `web/src/components/shell/places.tsx` | 수정 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/packages/shared/src/lib/page-head.ts` | 수정 |
| `web/src/components/browser/browser-screen.tsx` | 수정 |
| `web/src/components/browser/use-screen-stream.ts` | 수정 |
| `web/src/components/browser/screen-hold-band.tsx` | 수정 |
| `web/src/components/chat/handoff-screen.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 |
| `web/src/components/browser/user-browser-panel.tsx` | 삭제 |
| `web/src/components/browser/browser-screen-toolbar.tsx` | 삭제 |
| `web/src/components/browser/screen-scroll-controls.tsx` | 삭제 |
| `web/src/components/browser/use-screen-fullscreen.ts` | 삭제 |
| `web/src/lib/system-line-link.ts` | 수정 |
| `web/test/unit/system-line-link.test.ts` | 수정 |
| `web/test/node/settings-area.test.ts` | 수정 |
| `web/test/node/place-of.test.ts` | 수정 |
| `web/test/browser/connections-list.spec.ts` | 수정 |
| `web/test/browser/page-frame.spec.ts` | 수정 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/user-browser.spec.ts` | 수정 |
| `web/test/browser/user-browser-screen.spec.ts` | 수정 |
