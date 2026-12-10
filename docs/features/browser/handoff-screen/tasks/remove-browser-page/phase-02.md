# Phase 02. 웹의 내 브라우저 화면을 지우고 연결 화면에 브라우저 칸을 둔다

**Execution profile**: standard

## 목표

메뉴와 연결 화면 머리의 "내 브라우저" 를 지우고 `/browser` 는 `/connections#browser` 로 보낸다. 연결 화면 아래에 스위치와 "모든 사이트에서 로그아웃" 만 있는 "브라우저" 칸을 둔다. 원격 화면의 도구 줄 꼴(무대 모드가 아닌 꼴)을 지운다.

**범위 외**: 서버 글(phase 01), 문서(phase 03), 비서 글 화면(설계 4번).

## 컨텍스트

**요구사항**: REQ9, REQ10

**근거 문서**: `docs/features/browser/handoff-screen/spec.md` 의 REQ9, REQ10, `docs/features/browser/handoff-screen/design.md` 의 "\"외부 서비스 연결\" 화면의 브라우저 칸(2번)", `web/docs/adr/ADR-20261210-handoff-stage.md`

- `BrowserScreen`(`web/src/components/browser/browser-screen.tsx`)은 `bar` 가 있으면 무대 모드, 없으면 도구 줄 꼴이다. 도구 줄 꼴은 `/browser` 의 `UserBrowserPanel` 만 쓴다. 나머지 진입점(`handoff-screen.tsx`, `login-card.tsx`, `browser-card.tsx`)은 모두 `bar` 와 `startUrl={null}` 을 준다.
- 스위치는 `web/src/components/browser/agent-control-switch.tsx`, 확인 창은 `web/packages/shared/src/components/browser/delete-browser-dialog.tsx`(별칭 `@/components/browser/delete-browser-dialog`), 상태 읽기와 지우기는 `web/src/lib/browser-api.ts` 의 `fetchBrowser`, `browserAction("delete")` 다.
- 연결 화면은 `web/src/components/connector/connector-catalog.tsx` 가 그린다.

## 의도 메모

- 시작 주소(`startUrl`, `/browser?url=`)는 `/browser` 만 썼으므로 `BrowserScreen` 과 `useScreenStream` 에서 함께 지운다. 화면 열기는 늘 시작 주소 없이 연다.
- `ScreenHoldBand` 는 무대 모드에서 "직접 하시겠어요?" 확인 줄로만 쓰인다. 위 띠 꼴(상태 글과 단추)은 도구 줄 꼴에만 쓰였으므로 지운다.
- `/browser` 를 열어 원격 화면을 보던 `user-browser-screen.spec.ts` 는 테스트마다 아래처럼 처리한다. 넘기기 카드를 여는 준비는 `handoff-card.spec.ts` 의 도우미(대화 만들기, 넘기기 목록 대역)를 따른다.

  | 테스트 | 처리 |
  |---|---|
  | 프레임 비율과 클릭 좌표, 실제 CDP 스크롤, 터치 누르기와 끌기, 끊김 뒤 다시 열기, 열기 실패, 한글 조합, 사이트 확인 창, 휴대폰 붙여넣기와 두 손가락 확대 | 넘기기 카드 화면으로 옮긴다 |
  | 누르고 글자를 넣고 굴리기, 휠과 키 | 입력과 닫힘 부분만 옮기고 주소 칸, 제목, 스크롤 단추 검사는 버린다 |
  | 보기 전용 화면 누르기가 원격에 가지 않음, 승인한 작업 중에는 묻지 않음, 부탁받은 일의 "다 했어요" 와 이미 마친 일, 돌려주기 응답보다 먼저 온 owner 사건 | 답 안 브라우저 카드의 보기 화면(얇은 줄에 다섯 상태를 그린다)으로 옮겨 `browser-card.spec.ts` 에 둔다 |
  | 전체 화면 둘, 옛 `tab` 인자, 시작 주소 셋, Esc 로 확인 띠 | 지운다. 무대 모드에서 Esc 는 화면을 접는다 |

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
- 안에는 `AgentControlSwitch`(있을 때)와 "모든 사이트에서 로그아웃" 단추만 둔다. 단추는 `exists` 가 참이고 켜거나 끄는 중(`STARTING`, `STOPPING`)이 아닐 때만 누를 수 있다. 확인 창 제목은 "모든 사이트에서 로그아웃할까요?", 확인 단추는 "로그아웃" 이다. 누르면 `DeleteBrowserDialog`(설명 "로그인한 사이트에서 모두 로그아웃돼요. 저장한 로그인은 남아요.")를 띄우고 확인하면 `browserAction("delete")` 뒤 다시 읽는다. 실패는 `describeFailure` 글로 보인다.
- `connector-catalog.tsx` 의 목록 아래(목록 읽기 실패와 상관없이)에 둔다. 주소에 `#browser` 가 있으면 서비스 목록과 칸을 모두 읽은 뒤 그 자리로 스크롤한다. 화면 안 이동(알림 줄 단추)과 주소 직접 열기 둘 다 닿아야 한다.

### 3. 도구 줄 꼴 지우기

- `browser-screen.tsx`: `bar` 를 필수로 바꾸고 도구 줄 꼴 분기, `startUrl` 과 그 뒤처리(`startPending`, `firstOwner`, `onTakenOver` 의 주소 열기), `onClose`, 주소 상태, `useScreenFullscreen` 을 지운다. `screen-stage.tsx` 주석의 `useScreenFullscreen` 가리킴도 고친다.
- `use-screen-stream.ts`: `startUrl`, `addressRef`, `setAddress` 를 지우고 `openBrowserScreen(null, ...)` 로 연다.
- 세 진입점에서 `startUrl`, `onClose` 속성을 지운다.
- 지우는 파일: `user-browser-panel.tsx`, `browser-screen-toolbar.tsx`, `screen-scroll-controls.tsx`, `use-screen-fullscreen.ts`. 쓰지 않게 된 내보내기(`webUrl` 등)는 테스트가 쓰는지 보고 남기거나 지운다.
- `screen-hold-band.tsx`: 위 띠 꼴과 `ask` 를 지우고 확인 줄만 남긴다. `BAND_TEXT` 는 `browser-card.tsx` 가 쓰므로 남긴다.
- `browser-screen.tsx` 머리 주석의 흐름 문서 가리킴을 handoff-stage ADR 로 맞춘다.

### 4. 알림 줄 링크 `web/src/lib/system-line-link.ts`

새 끝맺음 `" [브라우저 설정](/connections#browser)"` 와 옛 끝맺음 `" [내 브라우저 설정](/browser)"` 를 둘 다 `href: "/connections#browser"`, `label: "브라우저 설정"` 으로 읽는다.

### 5. 테스트

- `web/test/unit/system-line-link.test.ts`: 옛 줄과 새 줄.
- `web/test/node/settings-area.test.ts`, `web/test/node/place-of.test.ts`: "연결" 묶음과 `/browser` 를 빼고 `hidesTabBar` 테스트를 지운다.
- `web/test/browser/connections-list.spec.ts`: "내 브라우저 화면에는 저장한 로그인 목록이 없다" 를 지우고, 브라우저 칸(스위치와 로그아웃만, 확인 뒤 `DELETE` 한 번, 취소면 없음, 꺼짐이면 칸 없음, 브라우저 없으면 단추 비활성), 머리에 "내 브라우저" 링크 없음, `/browser?tab=x` 가 `/connections#browser` 로 가는 테스트, 읽기 실패 안내와 로그아웃 실패 글, 스위치를 누르면 요청이 가는 테스트를 더한다. 새 끝맺음과 옛 끝맺음의 알림 줄이 있는 대화에서 "브라우저 설정" 을 누르면 서비스 목록 응답을 늦춰도 칸 머리가 화면 안에 보이는 테스트를 더한다.
- `web/test/browser/page-frame.spec.ts`: `/browser` 항목을 지우고 `/connections` 의 `action` 을 거짓으로 바꾼다(머리 링크가 없어진다).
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
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/settings.spec.ts` | 수정 |
| `web/src/components/browser/screen-paste.tsx` | 수정 |
| `web/src/components/browser/screen-bar.tsx` | 수정 |
| `web/src/components/browser/screen-stage.tsx` | 수정 |
