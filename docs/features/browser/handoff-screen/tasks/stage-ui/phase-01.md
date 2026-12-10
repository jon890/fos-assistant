# Phase 01. 한 줄 글, 단추 뜻, Esc 쌓임, 뒤로 가기 칸 정리의 순수 부분

**Execution profile**: standard

## 목표

화면 부품이 연결만 하면 되도록 얇은 줄의 글(REQ6, REQ11), 진입점마다 두 단추의 뜻(REQ4), Esc 를 받을 화면 쌓임(REQ5), 뒤로 가기 이력 칸의 마운트 해제 정리(REQ5)를 먼저 만든다.

**범위 외**: 화면 부품(`ScreenStage`, `ScreenBar`, `BrowserScreen` 무대 모드)과 브라우저 테스트는 phase 02 다. 비서 글(`guide`, `siteName`, 아래 작은 글)은 설계의 4번이다.

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ11

**근거 문서**: `docs/features/browser/handoff-screen/spec.md`, `docs/features/browser/handoff-screen/design.md` 의 "한 줄의 글", "진입점마다 단추", "Esc 와 뒤로 가기"

- 넘기기 종류와 단추 이름은 `web/src/lib/handoff.ts` 의 `HandoffNeed`, `handoffActions(need)` 가 갖는다. 단위 테스트는 `web/test/unit/*.test.ts` 이고 `../../src/lib/x.ts` 처럼 확장자를 붙인 상대 경로로 import 한다. 그래서 새 lib 파일도 런타임 import 는 `./handoff.ts` 처럼 상대 경로로 쓴다(`@/` 별칭은 node 테스트가 풀지 못한다. 타입 import 는 지워져 괜찮다).
- 대화 화면의 Esc 는 `web/src/components/chat/use-conversation-effects.ts` 의 창 `keydown` 거품 단계 처리기다. 이미 막힌 사건은 건너뛰되 `escapeOnlyClosedTooltip(event)` 이면 그래도 받는다. 새 훅은 붙잡기 단계에서 `stopPropagation` 해 이 처리기에 닿지 않게 한다.
- `web/src/components/media/use-back-to-close.ts` 는 `photo-viewer`, `my-files` 가 쓴다. 선택이 없을 때 동작을 바꾸지 않는다.

## 의도 메모

- 사이트 이름은 플러그인 넘기기면 `connectorTitle` 이다. Control Plane 이 낸 넘기기(`HUMAN_STEP`, `HUMAN_BROWSER`)는 1번에서 이름 없이 글만 보인다(설계 DECISION6). Control Plane 넘기기의 판별은 `connectorId` 가 아니라 `need` 로 한다. 설계 표의 두 경우가 정확히 이 두 종류다.
- 쌓임 판정은 DOM 없이 테스트하도록 순수 함수(`escapeFolds`)로 떼고, 훅은 그 함수를 부른다.
- 조사 "를/을" 은 마지막 글자의 받침으로 고른다(한글 음절 `(code - 0xAC00) % 28`).

## 작업 항목

### 1. `web/src/lib/handoff-stage.ts`(신규)

- `stageText(need: HandoffNeed, siteName: string | null): string`: 설계 "한 줄의 글" 표의 정해 둔 글. 사이트 이름이 없으면 `{사이트} ` 와 `{사이트}에서 ` 같은 머리를 빼고 첫 낱말부터 쓴다(예: "마지막 단계를 직접 해 주세요"). `LOGIN`, `CONNECTION` 은 이 화면에 오지 않지만 타입을 다 채우려 "{사이트} 로그인해 주세요", "서비스 연결이 필요해요" 를 둔다.
- `handoffSiteName(handoff: Handoff): string | null`: `HUMAN_STEP`, `HUMAN_BROWSER` 면 null, 그 밖은 `connectorTitle`.
- `stageLine({ need, siteName, changed, doneLabel }): string`: `changed` 면 `화면이 바뀌었어요. 다 마치셨으면 {doneLabel}{를|을} 눌러 주세요`, 아니면 `stageText`.
- `objectParticle(word: string): "를" | "을"`.
- `type StageAction = { label: string; kind: "done" | "stop" | "fold" }`, `type StageEntry = { kind: "handoff"; need: HandoffNeed } | { kind: "login"; doneLabel: string }`, `stageActions(entry): [StageAction, StageAction]`. 넘기기는 `handoffActions(need)` 의 두 이름에 `done`, `stop`. 로그인은 `{ doneLabel, done }`, `{ "그만할래요", fold }`.

### 2. `web/src/components/browser/use-screen-escape.ts`(신규)

- 모듈 쌓임 `const stack: { close: () => void }[]`.
- 순수 함수 `escapeFolds(event: { key: string; isComposing: boolean }, innerOpen: boolean): boolean`: Esc 이고 조합 중이 아니고 안쪽 층이 없을 때만 참.
- `innerLayerOpen(doc: Document): boolean`: `[role="dialog"][data-state="open"]`, `[role="alertdialog"][data-state="open"]`, `[role="menu"]`, `[role="listbox"]` 가운데 `[data-screen-stage]` 자신이나 그 안이 아닌 것이 있는가.
- `useScreenEscape(open: boolean, onClose: () => void)`: 열린 동안 쌓임에 올린다. 쌓임이 비어 있다가 첫 항목이 들어올 때 `window.addEventListener("keydown", handler, { capture: true })`, 비면 뗀다. 처리기는 `escapeFolds` 가 참이면 `preventDefault()`, `stopPropagation()` 뒤 맨 위 항목의 `close` 만 부른다. `onClose` 는 ref 로 최신 값을 쓴다.
- 테스트용으로 `escapeStackSize()` 를 내보낸다.

### 3. `web/src/components/media/use-back-to-close.ts`

`useBackToClose(open, onBack, options?: { release?: "unmount" })`. `release: "unmount"` 면 칸을 넣는 effect 와 따로 둔 effect 가 열린 동안 `alive` ref 를 켜고, 정리에서 끈 뒤 `setTimeout(0)` 안에서 `alive` 가 다시 켜지지 않았고(가짜 해제 뒤 재마운트가 아님) `pushed.current` 이며 `history.state` 에 `LAYER_KEY` 가 있으면 `pushed.current = false` 뒤 `history.back()` 한다. 다른 화면으로 가는 쪽을 위해 모듈 함수 `leaveLayer(router, href)` 를 더한다. 지금 칸에 표시가 있으면 `history.replaceState` 로 표시를 지우고 `router.replace(href)`, 없으면 `router.push(href)` 다. `leaveLayer` 는 phase 02 에서 쓰고 그때 더해도 된다.

### 4. 단위 테스트

- `web/test/unit/handoff-stage.test.ts`(신규): `stageText` 표의 모든 `need`(사이트 이름 있음, 없음), `handoffSiteName` 의 두 Control Plane 종류, `stageLine` 의 바뀐 글("다 했어요를", "결제했어요를", "인증을 마쳤어요를", "돌려주기를", 받침 있는 가짜 이름 "확인을"), `stageActions` 표 전부.
- `web/test/unit/screen-escape.test.ts`(신규): `escapeFolds` 의 Esc, 다른 키, 조합 중, 안쪽 층 열림. 쌓임(`pushScreen`, `popScreen`, `foldTop`)의 맨 위만 접기와 `innerLayerOpen` 의 껍데기 안 층 빼기는 phase 02 에서 쌓임을 순수 함수로 뗄 때 더한다.

## 검증

```bash
cd web && node --test test/unit/handoff-stage.test.ts test/unit/screen-escape.test.ts test/unit/handoff.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-stage.ts` | 신규 |
| `web/src/components/browser/use-screen-escape.ts` | 신규 |
| `web/src/components/media/use-back-to-close.ts` | 수정 |
| `web/test/unit/handoff-stage.test.ts` | 신규 |
| `web/test/unit/screen-escape.test.ts` | 신규 |
