# Phase 04. 화면 넘기기의 「휴대폰에서 붙여넣기」 와 두 손가락 확대

**Execution profile**: standard

## 목표

「내 브라우저」 화면에 「휴대폰에서 붙여넣기」 단추를 두고, 두 손가락으로 보이는 화면만 키우고 옮길 수 있게 한다. 웹만 바꾼다.

**범위 외**: Control Plane 의 화면 입력 계약(`UserBrowserDtos`, `BrowserScreenSession`)은 바꾸지 않는다. 그만두기(phase-02, phase-03).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/single-chat-ui/spec.md` 의 REQ10, DECISION12, DECISION30, DECISION31. `docs/features/single-chat-ui/design.md` 의 「붙여넣기와 확대(PR4)」. 글자 입력의 비밀값 규칙과 웹의 약속은 `docs/features/user-browser.md` 의 「로그인 화면」 이 갖는다.

- 화면 부품은 `web/src/components/browser/browser-screen.tsx` 의 `BrowserScreen` 이다. 글자 보내기는 `screen-input.ts` 의 `textInputs(text)` 로 나눈 `{type: "text"}` 입력을 `send` 로 보내는 길 하나다(`ScreenKeyboard.flushText`). 이 길이 로그와 오류 응답에 글을 남기지 않는다.
- 에이전트가 쥔 탭은 `viewOnly`(`!stream.hold.human && tabs.some(tab => tab.active && tab.agent)`)이고, 닫힌 화면과 합친 `inputOff` 로 입력을 막는다. 툴바(`browser-screen-toolbar.tsx`)는 `disabled || viewOnly` 로 단추를 끈다.
- 그림은 `screen-frame.tsx` 의 `<img>` 하나다. 영역(`areaRef`)은 `overflow-hidden touch-none` 이다. 누르기 좌표는 `use-screen-pointer.ts` 가 `img.getBoundingClientRect()` 와 `containedBox` 로 그린 영역을 구해 `ratio` 로 비율 좌표를 낸다. 그림에 CSS 변환을 걸면 `getBoundingClientRect` 가 변환한 사각형을 주므로, 같은 `ratio` 계산이 변환을 거꾸로 푼 원격 좌표가 된다.
- 지금 터치는 첫 포인터만 따른다. `web/test/browser/user-browser-screen.spec.ts` 의 「터치로 누르면 누르기로, 세로로 끌면 휠로 간다」 가 두 번째 손가락을 무시하는 것을 본다. 두 손가락이 확대가 되므로 그 단언을 바꾼다.
- 원격 화면 Node 테스트는 `web/test/unit/browser-screen-input.test.ts` 다. 브라우저 테스트의 가짜 원격 화면은 `web/test/browser/fake-screen.ts` 다.

## 의도 메모

- 확대 수학은 새 순수 모듈 `screen-zoom.ts` 에 둔다. 배율은 1~4배이고, 이동은 그림이 영역을 덮도록 자른다(빈 틈이 보이지 않게). 배율이 1 로 돌아오면 이동도 0 이다
- 변환은 `<img>` 에 `transform: translate(x, y) scale(s)` 와 `transform-origin: 0 0` 으로 건다. 원격 페이지 크기(`resize`)와 `mobile` 값은 바꾸지 않는다(spec DECISION31)
- 두 손가락이 닿는 순간 첫 손가락의 누르기와 끌기는 버린다. 두 손가락 중에는 원격에 아무것도 보내지 않는다. 손가락을 모두 뗀 뒤 다음 누름부터 다시 판정한다
- 배율이 1 보다 크면 한 손가락 끌기는 보이는 부분 이동이고 원격에 휠을 보내지 않는다. 누르기(움직임이 `TAP_SLOP` 이하)는 지금처럼 누른 자리를 원격에 누른다. 마우스와 휠은 배율과 상관없이 지금 그대로다
- 확대는 에이전트가 쥔 보기 전용 화면에서도 된다. 스펙 REQ10 과 DECISION30 이 에이전트가 쥔 탭에서 막는 것은 붙여넣기 단추뿐이고, DECISION12 의 까닭(작은 글자를 읽는다)은 지켜볼 때도 같다. 보기 전용이면 `useScreenPointer` 가 원격에 아무것도 보내지 않고, 첫 포인터가 닿을 때 지금처럼 「직접 할게요」 묻기 띠(`holds.viewOnlyPointer.onPointerDown`)를 부른 뒤 두 손가락 확대와 확대 중 이동만 한다
- 둘째 손가락이 그림 밖 여백에 닿아도 확대를 시작한다. 그림 안인지(`inside`)는 첫 누르기 판정에만 쓴다
- 좌표를 푸는 계산은 브라우저의 `getBoundingClientRect` 가 맡는다(변환 원점 `0 0`, 같은 비율 확대와 이동이라 `containedBox` 와 `ratio` 가 그대로 맞는다). 설계 「검증 전략」 의 「Node 테스트: 변환을 푼 좌표 계산」 은 확대 수학의 Node 테스트와, 이동한 뒤 가운데에서 벗어난 점을 누르는 브라우저 테스트로 대신한다. 설계 문서에 그렇게 적는다
- 붙여넣기는 `navigator.clipboard.readText()` 가 있고 성공해 글이 있으면 바로 보낸다. API 가 없거나 거절되거나 빈 글이면 붙여 넣을 칸이 있는 창을 띄운다. 창의 「넣기」 가 같은 길로 보낸다. 읽은 글을 화면 상태나 로그에 남기지 않고, 창의 칸은 보낸 뒤 비운다
- 기각: 확대한 동안 원격 브라우저 크기를 줄여 글자를 키우기. 로그인 사이트의 동작이 바뀐다(spec DECISION31)

## 작업 항목

### 1. 새 `web/src/components/browser/screen-zoom.ts`

순수 함수다. Node 테스트가 읽으므로 상대 import 를 쓴다(rule-59).

- `type Zoom = { scale: number; x: number; y: number }`, `const NO_ZOOM`, `MIN_ZOOM = 1`, `MAX_ZOOM = 4`
- `clampZoom(zoom, area: { width: number; height: number }): Zoom` — 배율을 1~4 로 자르고, `x` 를 `[area.width * (1 - scale), 0]`, `y` 를 `[area.height * (1 - scale), 0]` 로 자른다
- `pinchZoom(start: Zoom, from: Pinch, to: Pinch, area): Zoom` — `Pinch = { distance: number; midX: number; midY: number }`(영역 안 좌표). 배율은 `start.scale * to.distance / from.distance`, 시작 때 두 손가락 가운데 있던 그림의 점이 지금 가운데로 오게 이동을 정한 뒤 `clampZoom`
- `panZoom(zoom, dx, dy, area): Zoom` — 이동에 끈 거리를 더하고 `clampZoom`
- `zoomTransform(zoom): string` — `translate(${x}px, ${y}px) scale(${scale})`

### 2. `use-screen-pointer.ts` 와 `screen-frame.tsx` 의 두 손가락 확대

- `useScreenPointer` 가 터치 포인터를 번호별로 모은다. 둘째 터치가 닿으면 확대 상태로 들어가 `press` 를 비우고(원격에 보내지 않음) 시작 배율과 `Pinch` 를 적는다. 두 포인터의 움직임마다 `pinchZoom` 으로 배율을 바꾼다. 손가락을 모두 떼면 확대 상태를 끝낸다.
- 한 손가락 터치에서 배율이 1 보다 크면 끌기는 `panZoom` 이고 휠을 보내지 않는다. 누르기는 지금처럼 `mouse` 의 `down`, `up` 이다.
- 반환 값에 `zoom` 을 더한다. 프레임 크기(`frameHeight`)나 영역 크기가 바뀌면 `clampZoom` 으로 다시 자른다.
- `ScreenFrame` 은 `zoom` 을 받아(없으면 `NO_ZOOM`) `<img>` 의 `style` 에 `transform` 과 `transformOrigin: "0 0"` 을 건다. `pointer` 묶음과 `zoom` 을 따로 받아 `{...pointer}` 가 DOM 속성으로 `zoom` 을 넘기지 않게 한다.
- `useScreenPointer` 에 `viewOnlyPress?: () => void` 를 더한다. 있으면 위 의도 메모의 보기 전용 동작이다. `browser-screen.tsx` 는 `pointer={viewOnly ? holds.viewOnlyPointer : pointer}` 대신 늘 `pointer` 를 넘기고, `viewOnly` 일 때 `viewOnlyPress` 로 `holds.viewOnlyPointer.onPointerDown`(없으면 아무것도 하지 않음)을 넘긴다. 에이전트 띠의 기존 사례(「에이전트가 쓰는 탭은 띠의 「직접 할게요」 로 넘겨받고…」)가 그대로 통과해야 한다.

### 3. 새 `web/src/components/browser/screen-paste.tsx` 와 툴바

- `ScreenPaste({ send, off })` — `Button`「휴대폰에서 붙여넣기」(`off` 면 꺼짐). 누르면 위 의도 메모의 순서로 읽어 `textInputs(text).forEach(send)` 로 보낸다. 창은 `web/src/components/ui/dialog.tsx` 의 `Dialog` 이고 제목 「붙여넣을 글」, `Textarea`(라벨 「붙여넣을 글」), 「넣기」(빈 칸이면 꺼짐)와 「취소」 다. 보낸 뒤 칸을 비우고 창을 닫는다.
- `BrowserScreenToolbar` 에 `paste?: ReactNode` 를 받아 「키보드」 단추 뒤에 그린다. `BrowserScreen` 이 `<ScreenPaste send={send} off={inputOff} />` 를 넘긴다.

### 4. 이 phase 를 검증하는 테스트

- 새 `web/test/unit/screen-zoom.test.ts` — `clampZoom` 의 배율 상한·하한과 이동 자르기, `pinchZoom` 이 가운데 점을 고정하고 두 배로 벌리면 배율 2 인 것, `panZoom` 이 가장자리에서 멈추는 것, 배율 1 이면 이동 0.
- `web/test/browser/user-browser-screen.spec.ts`(mobile 프로젝트에서 360px 로 줄여 본다)에 사례를 더한다. 포인터 사건은 기존 사례처럼 `dispatchEvent` 로 만든다.
  - 클립보드 읽기를 `addInitScript` 로 대역해 「123456」 을 돌려주면 「휴대폰에서 붙여넣기」 한 번에 `{type: "text", text: "123456"}` 하나만 간다
  - 클립보드 읽기가 거절되면 창이 뜨고, 칸에 넣은 글이 「넣기」 로 같은 모양으로 간다. 그 글이 다른 요청 주소에 들어가지 않는다
  - 에이전트가 쥔 탭(`tabs` 사건의 `agent: true`)에서는 단추가 꺼져 있다
  - 두 손가락을 벌리면 그림의 `transform` 배율이 1 보다 커지고 원격에 `mouse`·`wheel`·`resize` 입력이 가지 않는다
  - 확대한 뒤 한 손가락으로 끌면 이동이 바뀌고 `wheel` 이 가지 않는다
  - 두 배로 벌리고 옆으로 옮긴 뒤 영역의 1/4 지점을 누르면, 보내진 `mouse` 의 `x`, `y` 가 그림의 `transform` 에서 읽은 `x`, `y`, `s` 로 계산한 원격 비율과 0.02 안에서 같다(가운데를 누르면 변환을 무시해도 0.5 라 이 단언이 약해진다)
  - 에이전트가 쥔 탭에서도 두 손가락 확대가 되고 원격에 입력이 가지 않는다
  - 기존 「터치로 누르면 누르기로, 세로로 끌면 휠로 간다」 의 두 번째 손가락 단언을 「두 손가락은 누르기를 보내지 않는다」 로 바꾼다
- 마지막 phase 라 phase-03 의 `web/test/browser/task-card.spec.ts` 도 함께 돌려 두 화면 변경이 겹쳐도 통과하는지 본다.

### 5. 문서

- `docs/features/user-browser.md` 의 「로그인 화면」 웹 약속 목록에 붙여넣기(같은 글자 길, 읽지 못하면 칸, 보기 전용에서 꺼짐)와 두 손가락 확대(보이는 그림만, 1~4배, 확대 중 끌기는 이동)를 더한다. 두 손가락을 따르지 않는다는 문장이 있으면 고친다.
- `docs/features/single-chat-ui/design.md` 「붙여넣기와 확대(PR4)」 에 좌표를 푸는 방법(변환한 그림의 사각형으로 비율을 낸다)과 보기 전용에서는 확대하지 않는 것을 적는다.

## 검증

```bash
cd web && pnpm lint && pnpm format:check && pnpm typecheck
cd web && node --test test/unit/screen-zoom.test.ts test/unit/browser-screen-input.test.ts test/unit/task-card.test.ts
cd web && pnpm test:browser user-browser-screen.spec.ts task-card.spec.ts
node scripts/checks/check-file-length.mjs
```

브라우저 테스트는 공통 규칙의 무거운 검사 대기열(`orch slot heavy`)로 감싸 돌린다. 기대값은 모두 종료 코드 0 이다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/browser/screen-zoom.ts` | 신규 |
| `web/src/components/browser/screen-paste.tsx` | 신규 |
| `web/src/components/browser/use-screen-zoom.ts` | 신규 (손가락 상태. `useScreenPointer` 의 함수 길이 경고를 늘리지 않으려 나눈다) |
| `web/src/components/browser/screen-hold-band.tsx` | 수정 (`viewOnlyPointer` 대신 `viewOnlyPress`) |
| `web/src/components/browser/use-screen-pointer.ts` | 수정 (두 손가락 확대와 이동) |
| `web/src/components/browser/screen-frame.tsx` | 수정 (`transform`) |
| `web/src/components/browser/browser-screen.tsx` | 수정 (붙여넣기와 확대 연결) |
| `web/src/components/browser/browser-screen-toolbar.tsx` | 수정 (`paste`) |
| `web/test/unit/screen-zoom.test.ts` | 신규 |
| `web/test/browser/user-browser-screen.spec.ts` | 수정 |
| `docs/features/user-browser.md` | 수정 |
| `docs/features/single-chat-ui/design.md` | 수정 |
