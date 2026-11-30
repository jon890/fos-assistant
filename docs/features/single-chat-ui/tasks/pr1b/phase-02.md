# Phase 02. 화면 틀을 아래 탭 바와 왼쪽 옆 막대로 바꾸고 새 대화 길을 없앤다

**Execution profile**: standard

## 목표

사이드바와 서랍을 지우고 네 곳(대화, 사용 사례, 연결, 설정)을 휴대폰은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대로 그린다. `/new` 와 새 대화 단축키를 없앤다.

**범위 외**: 설정 묶음과 보관함(phase 3), 위 막대의 맡긴 일 한 줄(phase 4), 사용 사례 내용(phase 5), 「지금 볼 것」 단추와 화면(phase 6).

## 컨텍스트

**요구사항**: REQ1(웹), REQ3

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「화면 틀」, 「대화를 하나로」 의 주소 표

- 지금 틀은 `web/src/components/shell/app-shell.tsx` 의 `ShellBody` 가 사이드바(`sidebar.tsx`), 서랍(`Sheet`), 접기(`sidebar-collapsed.ts`), 단축키(`use-shortcuts.ts`), 휴대폰 위 막대(`mobile-top-bar.tsx`)를 그린다.
- 설정 틀(`settings-shell.tsx`)과 관리자 틀(`admin-shell.tsx`)은 따로 그린다. 설정 틀도 옆 막대 오른쪽에 들어간다.
- 화면 넘기기의 옆 패널 시트는 `components/chat/todo-panel.tsx` 다.

## 의도 메모

- 네 곳의 배열은 `components/shell/places.ts` 하나가 갖고 탭 바와 옆 막대가 같이 읽는다. 골라진 곳 판정(`placeOf(pathname, roomId)`)은 Node 테스트로 본다.
- 보관함 대화(`/chat/` 아래의 기본 대화가 아닌 것)는 「설정」 이 골라진다. 기본 대화의 번호는 `GET /api/chat/conversations/room` 으로 한 번 읽는다.
- 키보드는 입력창 focus 와 `visualViewport` 높이로 본다. 옆 패널 시트가 열리면 `document.body` 의 `data-sheet-open` 표지로 숨긴다.
- `/` 는 기본 비서가 없으면 `/new` 로 넘기지 않고 그 자리에서 안내와 잠긴 입력창을 그린다(spec DECISION18).

## 작업 항목

### 1. `components/shell/places.ts`(신규), `tab-bar.tsx`(신규), `side-rail.tsx`(신규)

### 2. `app-shell.tsx`, `mobile-top-bar.tsx`

- 사이드바, 서랍, 접기, 단축키의 새 대화·검색을 지운다. 위 막대는 제목만 둔다(「지금 볼 것」 단추는 phase 6 까지 남긴다).
- `sidebar.tsx`, `sidebar-collapsed.ts`, `main-nav.tsx`, `room-link.tsx`, `use-shortcuts.ts`(사이드바 접기만 남지 않으면) 를 지운다.

### 3. 주소

- `app/new/page.tsx` 는 `/` 로 넘긴다. `app/(home)/page.tsx` 는 `AGENT_NOT_FOUND` 면 잠긴 화면을 그린다. `NEW_CONVERSATION_PATH` 를 쓰는 곳을 `/` 로 바꾼다.

### 4. 테스트

- `web/test/node/places.test.ts`: 곳 판정.
- 브라우저: `shell.spec.ts`, `nav.spec.ts` 를 새 틀로 고친다. 360px 의 탭 바와 골라진 곳, 넓은 화면의 옆 막대, 입력창 focus 와 `/browser` 의 숨김, 단축키 없음, `/new` 넘기기.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/node/places.test.ts
cd web && pnpm test:browser test/browser/shell.spec.ts test/browser/nav.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/places.ts` | 신규 |
| `web/src/components/shell/tab-bar.tsx` | 신규 |
| `web/src/components/shell/side-rail.tsx` | 신규 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/shell/settings-shell.tsx` | 수정 |
| `web/src/components/shell/sidebar.tsx` | 삭제 |
| `web/src/components/shell/sidebar-collapsed.ts` | 삭제 |
| `web/src/components/shell/main-nav.tsx` | 삭제 |
| `web/src/components/shell/room-link.tsx` | 삭제 |
| `web/src/app/new/page.tsx` | 수정 |
| `web/src/app/(home)/page.tsx` | 수정 |
| `web/test/node/places.test.ts` | 신규 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/nav.spec.ts` | 수정 |
