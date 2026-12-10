# Phase 02. 무대 모드, 껍데기, 얇은 줄과 진입점 셋의 코드와 테스트

**Execution profile**: standard

## 목표

넘기기 카드, 로그인 카드, 답 안 브라우저 카드의 원격 화면을 한 껍데기(`ScreenStage`)와 무대 모드(`BrowserScreen` 의 `bar`)로 바꾸고 그 테스트를 새 동작으로 고친다.

**범위 외**: 결정 기록과 흐름 문서는 phase 03 이다. `/browser`(`UserBrowserPanel`)는 지금 꼴(도구 줄)로 둔다. 도구 줄, 스크롤 단추, 크게 보기 부품의 삭제와 `handoffBrowserHref` 삭제는 설계의 2번이다. 비서 글은 4번이다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ8, REQ11

**근거 문서**: `docs/features/browser/handoff-screen/spec.md`, `docs/features/browser/handoff-screen/design.md` 의 "무대 모드", "얇은 줄의 내용", "그림 단추와 원격 입력", "휴대폰 전체 화면과 키보드", "Esc 와 뒤로 가기"

- phase 01 이 만든 `stageLine`, `stageActions`, `handoffSiteName`(`web/src/lib/handoff-stage.ts`), `useScreenEscape`(`web/src/components/browser/use-screen-escape.ts`), `useBackToClose(..., { release: "unmount" })` 를 연결한다.
- 공용 ui 부품은 `web/packages/shared/src/components/ui/` 에 있고 `@/components/ui/...` 로 import 한다.
- 넘기기 화면의 전체 화면 처리(뒤 화면 `inert`, 첫 단추 초점, `role="dialog"`)는 지금 `web/src/components/chat/handoff-screen.tsx` 에 있다. 이것을 `ScreenStage` 로 옮긴다.
- 원격 크기는 `use-screen-stream.ts` 의 `ResizeObserver` 가 그림 칸 크기로 보낸다. 껍데기가 줄면 저절로 다시 보낸다.
- 알림 진입의 검색어는 `HANDOFF_ENTRY_PARAM`(`web/src/lib/notification.ts`)이다.
- 브라우저 테스트의 가짜 화면은 `web/test/browser/fake-screen.ts` 이고 `fake.inputs` 로 원격 입력(`resize` 포함)을 본다. 시간을 기다리지 않고 입력이 도착한 것을 `expect.poll` 로 기다린다(rule-60).

## 의도 메모

- 넘긴 화면의 기준 주소는 화면을 열 때(카드의 "내 브라우저 열기", 알림 진입)와 "다시 열기" 에서만 비운다. 부품 마운트에서 비우면 카드가 답 아래와 맨 아래 사이를 옮길 때 기준이 사라진다(rule-69).
- 일 이름 링크는 이력 칸이 있으면 칸의 표시를 먼저 지우고 `router.replace` 로 간다. 표시를 지우지 않으면 마운트 해제 정리가 `history.back()` 으로 새 화면을 도로 뺀다.
- 무대 모드에서 숨은 글자 칸은 Escape 를 원격 페이지로 보내지 않는다(DECISION37). 붙잡기 단계 처리기가 대개 먼저 끊지만, 화면 밖 층이 열려 처리기가 넘긴 Esc 도 원격으로 보내지 않게 둔다.
- 진입점 셋을 한 phase 에 둔다. 셋이 같은 껍데기, 얇은 줄, Esc 쌓임을 쓰고, 하나만 바꾸면 Esc 쌓임에 든 화면과 안 든 화면이 섞여 데스크톱 Esc 가 화면에 따라 답을 멈추기도 한다. 문서는 phase 03 으로 나눈다.
- 화면을 열 때 기준을 비우는 것은 `open` 이 펼칠 때만(`screen !== handoff.handoffId`)이다. 알림 진입은 렌더 중 상태를 바꾸는 분기에서 부른다.
- 무대 모드에는 화면 위 띠가 없다. 넘기기 화면의 띠 단추를 누르던 테스트는 얇은 줄의 단추로 바꾼다. `HandoffScreen.onGivenBack` 은 `BrowserScreen` 에 그대로 넘긴다.
- `BrowserScreen` 함수 길이 경고(max-lines-per-function)는 main 에서도 이미 넘는다. 무대 모드 그리기는 `StageView` 로 떼어 늘어나는 줄을 줄인다.

## 작업 항목

### 1. `web/src/components/browser/browser-screen.tsx`

- 새 속성 `bar?: (ctx: ScreenBarContext) => ReactNode`. `ScreenBarContext = { band; holds; inputOff; focusKeys(); send(input) }` 를 내보낸다.
- `bar` 가 있으면 `<dialog>` 대신 `<section aria-label="내 브라우저 화면" className="flex min-h-0 flex-1 flex-col gap-2">` 로 그리고, 도구 줄, "전체 화면" 단추, `ScreenScrollControls`, 위 `ScreenHoldBand`, Esc 로 묻기를 그리지 않는다. 끊김 알림과 "다시 열기", 오류 알림, `ScreenDialog` 는 그대로다. 그림 칸 아래에 `bar(ctx)` 를 그린다.
- `ScreenKeyboard` 에 `stage` 속성을 더해 참이면 Escape 를 보내지 않는다.
- `bar` 가 없으면 지금 꼴 그대로다(`/browser`).

### 1-1. `web/src/components/browser/use-screen-escape.ts`

쌓임을 순수 함수 `pushScreen(entry): boolean`(첫 항목이면 참), `popScreen(entry): boolean`(비면 참), `foldTop(event, innerOpen): boolean` 로 떼고 훅은 그것을 부른다. `innerLayerOpen` 은 `Pick<Document, "querySelectorAll">` 을 받아 가짜 문서로 테스트한다. `web/test/unit/screen-escape.test.ts` 에 화면 둘의 맨 위만 접기, 층이 열렸을 때와 조합 중 접지 않기, 껍데기 안의 층을 세지 않기를 더한다.

### 2. `web/src/components/browser/screen-stage.tsx`(신규)

- `ScreenStage({ testId, label, onClose, children })`. 1024px 미만(`useMediaQuery("(min-width: 1024px)") === false`)이면 `fixed inset-0 z-50 flex flex-col bg-background`, 이상이면 `lg:static` 카드 자리. `data-screen-stage`, `data-card-screen`, `data-testid={testId}`, 좁으면 `role="dialog"`, `aria-modal`, `aria-label={label}`.
- 좁으면 뒤 화면 `inert` 와 첫 단추 초점(지금 `HandoffScreen` 코드).
- `useScreenEscape(true, onClose)`.
- `useBackToClose(narrow && !entryPending, onClose, { release: "unmount" })`. `entryPending` 은 `useSearchParams().has(HANDOFF_ENTRY_PARAM)`.
- 일 이름 링크는 phase 01 의 `leaveLayer(router, href)` 를 쓴다.

### 3. `web/src/components/browser/screen-bar.tsx`(신규)

- `ScreenBar({ line, left, right, tools, ctx, notice })`. 단추는 `{ label; onClick; disabled? }`. 위에서부터 `ctx.holds.confirm` 이면 `ScreenHoldBand`(확인 줄만), `notice`, 한 줄(`data-testid="screen-bar-line"`, `line-clamp-2`), 아래 줄(`data-testid="screen-bar-actions"`)에 휴대폰이고 `tools` 면 키보드 그림 단추(`aria-label="키보드"`, `ctx.focusKeys`)와 붙여넣기 그림 단추, 그 뒤 글자 단추 둘.
- `web/src/components/browser/screen-paste.tsx` 에 `icon` 속성을 더해 그림 단추(`aria-label="휴대폰에서 붙여넣기"`)로 그린다. 붙여 넣을 칸은 지금처럼 단추 옆에 펼친다.

### 4. `web/src/components/chat/handoff-screen.tsx`

- `ScreenStage` 와 `BrowserScreen bar` 로 바꾸고 "새 창으로 열기", 묻는 줄, "아직이에요", `escapeBelongsToScreen`, 아래 안내 글을 지운다. 한 줄은 `stageLine({ need, siteName: handoffSiteName(handoff), changed, doneLabel })`, 단추는 `stageActions({ kind: "handoff", need })` 의 `done`, `stop` 을 `handoffActions(need)` 의 두 동작으로 `onDone` 에 넘긴다. 그림 단추는 있다.
- `useHandoffWatches` 의 `notYet` 를 `reset(handoff)` 로 바꾼다. 기준을 `waiting` 으로 비우고 바뀜 표시를 끈다. "다시 열기" 는 `reset` 뒤 화면을 새로 만든다. 쓰이지 않게 된 `rebaseHandoffWatch`(`web/src/lib/handoff.ts`)와 그 단위 테스트(`web/test/unit/handoff.test.ts`)를 지운다.
- `web/src/components/chat/use-conversation-handoffs.tsx`: 카드의 `open` 이 화면을 펼칠 때와 알림 진입으로 펼칠 때 `watches.reset(handoff)` 를 부른다. `onNotYet` 을 `onReset` 으로 바꾼다.

### 5. `web/src/components/chat/login-card.tsx` 의 `LoginScreen`

- `ScreenStage` 와 무대 모드. 한 줄은 카드가 넘기는 `bandText(...)` 의 `title`. 왼쪽 단추는 `doneLabel`(카드의 완료, `busy` 면 끔), 오른쪽은 "그만할래요"(화면 접기). "화면 접기" 와 그만두기 링크를 화면 안에서 지운다. 오류는 얇은 줄의 `notice` 로 보인다.

### 6. `web/src/components/chat/browser-card.tsx`

- `ScreenStage` 와 무대 모드. 한 줄은 잠금 상태로 정한다. `agent` 는 "비서가 쓰는 중이에요: <일 이름>", `taken` 은 "직접 하는 중이에요", 그 밖은 지금 띠 글(`screen-hold-band.tsx` 의 `TEXT` 를 내보내 쓴다). 일 이름은 그 대화로 가는 링크이고 누르면 화면을 접고 `leaveLayer` 로 간다. 왼쪽 "닫기", 오른쪽은 `agent`, `idle` 이 "직접 할게요", `taken` 이 "돌려주기", `handed` 가 "다 했어요", `approved` 는 없다. 그림 단추는 `taken`, `handed` 에만.

### 7. `web/src/app/globals.css`

1024px 미만에서 `html[data-keyboard="open"] [data-screen-stage]` 의 `top` 과 `height` 를 `--keyboard-viewport-top`, `--keyboard-viewport-height` 로 둔다. `web/test/unit/screen-stage-css.test.ts`(신규)가 그 규칙이 있는지 본다.

### 8. 브라우저 테스트

- `web/test/browser/handoff-card.spec.ts`
  - 고칠 기존 사례: 처음 사례(91줄 근처)의 `handoff-open-window`, 도구 줄 "닫기", 글자 칸 Esc 가 원격으로 가는 단언, `screen-title` 기다림(그림 칸 기다림으로). "Esc 는 화면만 접고" 사례의 초점 대상. 주소 바뀜 사례(386줄 근처)는 "아직이에요" 대신 한 줄 글이 바뀌고 다시 열면 원래 글로, 딸린 창 사례는 남긴다. "사람이 브라우저를 쓰는 중" 사례(594줄 근처)는 띠 대신 얇은 줄로. "새 창으로 열기" 사례는 지운다.
  - 새 사례: 도구 줄과 "새 창으로 열기", "전체 화면" 이 없고 글자 단추가 둘, 한 줄이 "네이버 쇼핑 기기 인증을 해 주세요", 모바일만 그림 단추. 데스크톱 카드 자리에서 답이 도는 동안 입력창의 Esc 가 화면만 접고 중지가 남으며 다시 Esc 면 멈춘다. 모바일 뒤로 가기가 화면만 접고 카드가 남고, "다 했어요" 로 닫은 뒤 뒤로 가기 한 번이 앞 화면으로 간다. 알림으로 펼친 화면에서 뒤로 가기가 화면만 접고 다시 펼치지 않는다. 모바일에서 원격 `resize` 가 그림 칸 크기다. 끊긴 뒤 "다시 열기" 가 보인다.
- `web/test/browser/login-card.spec.ts`: "화면 접기" 대신 "그만할래요" 가 닫기 요청 없이 화면만 접고 카드가 남는다. 한 줄이 카드 제목과 같고 도구 줄이 없다. `screen-title` 기다림(73, 82, 379, 571줄 근처)을 그림 칸 기다림으로 바꾼다.
- `web/test/browser/browser-card.spec.ts`: 보기 화면의 한 줄과 "닫기", "직접 할게요", 가져간 뒤 "직접 하는 중이에요", "돌려주기" 와 모바일 그림 단추, 화면 누름의 확인 줄, Esc 가 묻지 않고 닫으며 닫아도 사람이 쥔 채다, 일 이름 링크로 간 뒤 뒤로 가기가 새 대화를 도로 빼지 않는다.
- `web/test/browser/task-card.spec.ts`: 넘기기 화면의 도구 줄 "닫기" 대신 Esc 로 접는다.

## 검증

브라우저 테스트는 느린 e2e 라 phase 03 의 검증에서 돈다.

```bash
cd web && node --test test/unit/screen-stage-css.test.ts test/unit/handoff-stage.test.ts test/unit/screen-escape.test.ts test/unit/handoff.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm format:check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/browser/browser-screen.tsx` | 수정 |
| `web/src/components/browser/screen-stage.tsx` | 신규 |
| `web/src/components/browser/screen-bar.tsx` | 신규 |
| `web/src/components/browser/screen-paste.tsx` | 수정 |
| `web/src/components/browser/screen-hold-band.tsx` | 수정 |
| `web/src/components/browser/use-screen-escape.ts` | 수정 |
| `web/src/lib/handoff.ts` | 수정 |
| `web/test/unit/handoff.test.ts` | 수정 |
| `web/test/unit/screen-escape.test.ts` | 수정 |
| `web/src/components/chat/handoff-screen.tsx` | 수정 |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 |
| `web/src/app/globals.css` | 수정 |
| `web/test/unit/screen-stage-css.test.ts` | 신규 |
| `web/test/browser/handoff-card.spec.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 |
