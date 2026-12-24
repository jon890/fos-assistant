# 넘겨받은 브라우저 화면 기술 설계

고침: 2026-12-25 [일마다 브라우저 스펙](../browser-per-subtask/spec.md) DECISION5 가 "직접 할게요" 와 "돌려주기" 를 없앤다. 사람은 비서가 입력을 부탁한 열린 카드로만 화면을 쓴다. 아래에서 그 단추와 사람 잠금(`human_held_at`)을 다루는 줄은 지난 기록이다.

스펙: [`spec.md`](spec.md). 스펙의 PR1(웹 화면 꼴), PR2("내 브라우저" 화면 없애기와 브라우저 칸), PR3(비서가 쓴 한 줄), 그 뒤 사용자가 정한 보기 화면의 사이트 주소(스펙 DECISION38)를 구현할 깊이로 쓴다.
이 설계의 본문은 "PR 나눔" 표의 번호(1번부터 5번)로 PR 을 가리킨다. 스펙 PR1 이 1번, 스펙 PR2 가 2번이고, 스펙 PR3 은 저장소의 층 규칙대로 3번(서버)과 4번(웹)으로 나눈다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `BrowserScreen` 에 무대 모드(`bar` 속성)를 더한다. 무대 모드는 도구 줄(`BrowserScreenToolbar`), "전체 화면" 단추, 위아래 스크롤 단추, 화면 위 띠를 그리지 않고, 화면 아래 얇은 줄(`ScreenBar`)에 한 줄과 글자 단추 둘을 그린다. 휴대폰 폭이면 그 앞에 키보드와 붙여넣기 그림 단추를 둔다. 끊김 알림과 "다시 열기", 사이트 확인 창(`ScreenDialog`), 두 손가락 크게 보기(`use-screen-zoom`)는 지금 그대로다. "새 창으로 열기" 링크를 지운다 |
| REQ2 | 새 껍데기 `ScreenStage` 가 1024px 미만에서 화면 전체를 덮는다. 뒤 화면을 막고(`inert`), 키보드가 올라온 동안 높이를 보이는 화면(`visualViewport`)에 맞춘다. 그림 칸 크기가 바뀌면 지금의 `ResizeObserver` 가 원격 화면 크기를 다시 보낸다 |
| REQ3 | `ScreenStage` 가 1024px 이상에서는 창 오른쪽에 창 폭의 55% 로 열고 대화를 왼쪽에 남긴다. "전체 화면" 단추로 창 전체를 덮고 되돌린다(아래 "오른쪽 영역과 전체 화면"). 도구 줄은 무대 모드라 없다 |
| REQ4 | 진입점(넘기기 카드, 로그인 카드)마다 두 단추의 동작을 순수 함수 `stageActions` 가 정한다. 넘기기 카드는 지금 `done(handoff, action)` 을, 로그인 카드는 "다 했어요" 가 카드의 완료(`onDone`), "그만할래요" 가 화면 접기다. 카드 없는 알림 진입은 지금 코드에서 생기지 않아 만들지 않는다(아래 "카드 없는 알림 진입") |
| REQ5 | 휴대폰은 `ScreenStage` 가 이력 한 칸을 넣어 뒤로 가기가 화면만 접고, 화면이 어떤 길로 내려가든 그 칸을 정리한다. Esc 는 새 훅 `useScreenEscape` 가 창 전체에서 먼저 받아 맨 위 화면만 접는다(아래 "Esc 와 뒤로 가기") |
| REQ6 | 지금의 `watchHandoffScreen` 판정을 그대로 쓰고, 바뀌면 묻는 줄과 "아직이에요" 대신 한 줄의 글을 바꾼다. 화면을 다시 열면 기준을 비워(`waiting`) 그때 받은 첫 탭 목록을 새 기준으로 삼는다 |
| REQ7 | 3번: `browser_login_needed` 에 선택 인자 `message` 를 더하고, 넘기기 줄에 봉인한 안내 칸을 두어 넘기기 응답 `guide` 로 준다. 화면 사건의 탭마다 등록 도메인 `site` 를 더한다. 4번: `guide` 가 있으면 한 줄을 그 글로 바꾸고 "비서의 안내" 와 아래 작은 글을 그린다. 주소를 정하지 못하면 "주소를 확인할 수 없어요" 를 보인다(DECISION10) |
| REQ8 | 답 안 브라우저 카드의 화면도 `ScreenStage` 와 무대 모드로 연다. 한 줄과 단추는 지금 띠(`ScreenHoldBand`)가 쓰던 잠금 상태(`holdBand`)로 정한다. 5번: 얇은 줄 아래 작은 글에 지금 화면의 사이트 주소를 넘겨받은 화면과 같이 보인다(아래 "보기 화면의 사이트 주소(5번)") |
| REQ9 | `/browser` 를 `/connections#browser` 로 보내고, 설정 묶음과 연결 화면 머리의 링크, `/browser` 의 화면 부품을 지운다 |
| REQ10 | 연결 화면 아래에 `BrowserSection` 을 두고 지금의 스위치(`AgentControlSwitch`)와 지우기 API(`DELETE /api/v1/browser`)를 "모든 사이트에서 로그아웃" 으로 쓴다. 서버의 알림 줄 링크를 그 칸으로 바꾼다 |
| REQ11 | 한 줄의 정해 둔 글은 순수 함수 `stageLine` 이 넘기기 종류마다의 글 표와 사이트 이름으로 만든다. 로그인 카드로 연 화면은 그 카드의 제목을 그대로 받는다. Control Plane 이 낸 넘기기의 사이트 이름은 4번부터 붙는다(DECISION6) |

## 책임과 경계

1번과 2번은 웹이 대부분이다. 넘기기의 계약([ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md)), 주인 판정과 가져오기와 돌려주기([브라우저 잠금 설계](../browser-lock/design.md)), 화면 중계와 입력(`GET /api/v1/browser/screen`, `POST /api/v1/browser/screen/input`)은 그대로다.

| 자리 | 책임 |
| --- | --- |
| `web/src/components/browser/browser-screen.tsx` | 원격 화면 그리기와 입력. 무대 모드(`bar` 가 있을 때)에서 도구 줄, "전체 화면", 스크롤 단추, 위 띠, Esc 로 묻기를 빼고, 얇은 줄에 쓸 상태를 `bar(ctx)` 로 넘긴다. 도구 줄을 쓰는 꼴은 2번에서 `/browser` 와 함께 지운다 |
| `web/src/components/browser/screen-stage.tsx`(새) | 진입점 셋이 함께 쓰는 껍데기. 휴대폰은 전체 화면 덮기, 뒤 화면 막기(`cover-behind.ts`), 초점, 키보드가 올라온 높이, 뒤로 가기의 이력 칸과 그 정리. 데스크톱은 창 오른쪽과 "전체 화면". Esc 는 두 폭 모두 |
| `web/src/components/browser/screen-bar.tsx`(새) | 얇은 줄의 꼴. 한 줄(두 줄까지), 그 위 "비서의 안내"(4번), 그 아래 작은 글(4번), 그림 단추 둘(휴대폰), 글자 단추 둘, "직접 하시겠어요?" 확인 줄 |
| `web/src/components/browser/use-screen-escape.ts`(새) | 열린 화면의 쌓임과 Esc. DECISION37 이 바뀌면 고칠 곳은 이 파일 하나다 |
| `web/src/lib/handoff-stage.ts`(새) | 순수 함수. `stageLine`(정해 둔 글, "화면이 바뀌었어요" 글), `stageActions`(진입점마다 두 단추의 이름과 뜻). DECISION35 와 REQ11 의 글이 바뀌면 고칠 곳은 이 파일 하나다 |
| `web/src/components/chat/handoff-screen.tsx` | 넘기기 카드 자리 화면. `ScreenStage` 와 무대 모드를 쓰고, "새 창으로 열기" 와 묻는 줄을 지운다. 주소 바뀜 기준은 지금처럼 `useHandoffWatches` 가 넘기기 번호로 든다(rule-69) |
| `web/src/components/chat/login-card.tsx` 의 `LoginScreen` | 로그인 카드 자리 화면. `ScreenStage` 와 무대 모드를 쓰고 "화면 접기" 와 그만두기 링크를 화면 안에서 지운다. 그만두기는 접은 카드에 남는다 |
| `web/src/components/chat/browser-card.tsx` | 보기 화면. `ScreenStage` 와 무대 모드를 쓰고 한 줄과 단추를 잠금 상태로 정한다 |
| `web/src/components/connector/browser-section.tsx`(새, 2번) | 연결 화면의 브라우저 칸. 스위치와 로그아웃 |
| `ConversationBrowserRefusals`, `BrowserToolAccess`(2번) | 사용자가 꺼 둔 때의 알림 줄 링크 글과 비서 도구 거절 결과의 `link` |
| `McpBrowserLoginNeededTool`(입력 틀), `McpBrowserTabCalls`(인자 검사), `BrowserLoginRequester`, `ActionHandoff`, `ConnectorActionBodies`(3번) | 비서 글을 받아 자르고 봉인해 넘기기 줄에 둔다. 지금 `McpBrowserTabCalls.loginNeeded` 는 인자가 하나라도 있으면 거절하므로 `message` 하나만 받게 고친다 |
| `ConnectorHandoffs`, `HandoffView`(3번) | 넘기기 응답에 `guide` 를 더하고, 트랜잭션 안에서 CDP 없이 정할 수 있는 `siteName` 만 채운다 |
| `HandoffViewSites`(새, 3번) | 트랜잭션이 끝난 뒤 탭 주소가 필요한 `siteName` 을 채운다. `ConnectorHandoffs` 를 주입받지 않는다 |
| `BrowserScreenTabs`(3번) | 화면 사건의 탭마다 등록 도메인 `site`(`LoginSites` 의 계산)를 더한다 |

웹에는 공용 접미사 목록이 없어 등록 도메인을 서버가 정한다. `LoginSites` 가 Guava `InternetDomainName` 으로 이미 정하고 있어 같은 값을 쓴다.

## 인터페이스와 데이터

### 무대 모드

```ts
<BrowserScreen ... bar={(ctx: ScreenBarContext) => ReactNode} />
type ScreenBarContext = {
  band: HoldBand | null;       // 지금 띠가 쓰는 잠금 상태
  holds: ScreenHolds;          // 직접 할게요, 돌려주기, 확인 줄
  inputOff: boolean;           // 끊겼거나 보기 전용이면 참
  focusKeys(): void;           // 숨은 글자 칸에 초점을 둔다(키보드 그림 단추)
  send(input: ScreenInput): void; // 붙여넣기 그림 단추
  currentSite: string | null | undefined;  // 4번. 지금 탭의 등록 도메인. 정하지 못하면 null, 첫 화면 사건 전이면 undefined
};
```

`bar` 가 없으면 지금 꼴이다. 1번이 머지된 뒤 2번 전까지 `/browser`(`UserBrowserPanel`)만 이 꼴을 쓰고 2번이 그 꼴과 `BrowserScreenToolbar`, `ScreenScrollControls`, `useScreenFullscreen` 을 지운다. 스크롤은 무대 모드에서도 터치 끌기와 마우스 휠로 된다(`use-screen-pointer`).

### 얇은 줄의 내용

| 화면 | 한 줄 | 왼쪽 단추 | 오른쪽 단추 | 그림 단추(휴대폰) |
| --- | --- | --- | --- | --- |
| 넘기기 카드에서 연 화면 | `stageLine` 의 정해 둔 글. 주소가 바뀌었으면 "화면이 바뀌었어요..." | `handoffActions(need)[0]` | `handoffActions(need)[1]` | 있음 |
| 로그인 카드에서 연 화면 | 로그인 카드 머리의 제목. `login-card.tsx` 안의 `bandText(...)` 가 만든 `title` 을 카드가 `LoginScreen` 에 글로 넘긴다 | "다 했어요"(카드의 완료) | "그만할래요"(화면 접기) | 있음 |
| 보기 화면, 비서가 쓰는 중 | "비서가 쓰는 중이에요: <일 이름>" | "닫기" | "직접 할게요" | 없음 |
| 보기 화면, 가져간 뒤 | "직접 하는 중이에요" | "닫기" | "돌려주기" | 있음 |
| 보기 화면, 그 밖의 잠금 상태 | 지금 띠의 글(`ScreenHoldBand` 의 `TEXT`) | "닫기" | 지금 띠의 단추(없으면 없음) | 사람이 쥔 동안만 |

단추를 누른 일을 서버가 처리하는 동안은 `BarButton.busy` 에 글을 준다. 얇은 줄이 그 단추를 막고 도는 표시와 글을 보이며 화면 낭독기에도 알린다. 글은 카드가 정한다. 로그인 카드의 "다 했어요" 는 "로그인을 확인하고 있어요" 이고, 끝나거나 실패하면 원래 단추로 돌아온다.

넘기기 카드 화면에서 브라우저가 보기 전용이면(넘긴 뒤 비서가 다시 쥔 드문 경우) 지금처럼 화면 누름이 "직접 하시겠어요?" 를 얇은 줄 위에 묻는다. "닫기" 는 보기 화면의 화면 접기다. 일 이름은 지금 띠처럼 그 대화로 가는 링크이고, 누르면 화면을 접은 뒤 간다(DECISION26).

### 그림 단추와 원격 입력

휴대폰 폭에서만 그린다(`useMediaQuery("(min-width: 1024px)") === false`). 지금 도구 줄의 "키보드" 와 "휴대폰에서 붙여넣기" 를 그림으로 옮긴 것이다.

- **키보드**: 그림을 누르면 숨은 글자 칸(`ScreenKeyboard` 의 `input`, `aria-label="화면에 글자 넣기"`)에 초점을 둔다. 사용자 누름 안의 `focus()` 라 휴대폰 키보드가 뜬다. 조합을 마친 글자는 `textInputs` 로 나눠 `text` 입력으로, Enter, Backspace(휴대폰은 `beforeinput`), 방향키 같은 키는 `screenKey` 로 `key` 입력으로 보낸다. 원격 페이지는 지금 초점이 있는 칸에 받는다. 그래서 사용자는 원격 화면의 칸을 먼저 누르고 그림을 누른다
- **붙여넣기**: `navigator.clipboard.readText()` 로 읽어 같은 `text` 입력 길로 보낸다. 거절되면 붙여 넣을 칸(`ScreenPaste` 의 칸)을 얇은 줄 위에 펼친다. 줄이 높아지면 그림 칸이 줄고 원격 크기가 다시 맞는다. 글은 상태와 로그에 남기지 않는다(지금 그대로)
- `inputOff` 면 둘 다 끈다

### 오른쪽 영역과 전체 화면

결정과 까닭은 [ADR-20261222 / handoff-side-panel](../../../../web/docs/adr/ADR-20261222-handoff-side-panel.md) 가 갖는다.

- `ScreenStage` 는 `createPortal` 로 `body` 에 그린다. 조상의 움직임 효과에 `fixed` 가 갇히지 않는다. React 트리의 자리는 카드 안 그대로라 상태와 사건은 지금처럼 흐른다
- 1024px 이상의 오른쪽 꼴은 덮개에 `data-screen-side` 를 달고, `globals.css` 가 `[data-chat-root]` 에 같은 폭(`--screen-side-width`)의 여백을 줘 대화를 비켜 놓는다
- "전체 화면" 은 `aria-pressed` 단추 하나이고 클래스만 바꾼다. `BrowserScreen` 은 다시 마운트되지 않는다
- 옆 자리의 한 번에 하나는 `use-side-slot.ts` 가 지킨다. 화면 껍데기와 작업 과정, 결과물 패널이 같은 자리를 쥔다
- 답 안 브라우저 카드는 화면을 연 동안에도 그림 자리를 남겨 대화가 밀리지 않는다

### 휴대폰 전체 화면과 키보드

`ScreenStage` 는 지금 `HandoffScreen` 의 전체 화면 처리(뒤 화면 `inert`, 초점, `role="dialog"`)를 옮겨 셋이 함께 쓴다. 지금 `browser-card.tsx` 와 `LoginScreen` 의 `fixed inset-0 ... lg:static` 꼴도 이리로 합친다.
아이폰은 키보드가 올라와도 `fixed inset-0` 이 줄지 않는다. 그래서 `ScreenStage` 의 덮개에 `data-screen-stage` 를 달고 `globals.css` 에 `html[data-keyboard="open"] [data-screen-stage]` 의 `top` 과 `height` 를 지금 `useKeyboardViewport` 가 두는 `--keyboard-viewport-top`, `--keyboard-viewport-height` 로 둔다. 숨은 글자 칸은 그 훅의 `EDITABLE` 에 들어 키보드 판정이 지금 코드로 된다. 덮개가 줄면 그림 칸이 줄고, 지금 `useScreenStream` 의 `ResizeObserver`(300ms 뒤)가 `resizeFor` 로 원격 크기를 보낸다(DECISION23). 얇은 줄은 덮개 맨 아래라 키보드 위에 남는다.
덮개는 지금 표시 `data-card-screen` 도 그대로 단다. `globals.css` 의 `body:has([data-card-screen]) [data-tab-bar]` 가 덮는 동안 탭 바를 숨겨, 키보드가 올라온 상태에서도 탭 바가 덮개 위로 나오지 않는다. `hidesTabBar` 는 2번에서 `/browser` 를 뺀다.

### Esc 와 뒤로 가기

지금 코드는 이렇게 나뉜다.

| 자리 | 지금 동작 |
| --- | --- |
| 대화 화면(`use-conversation-effects.ts`) | 창(`window`)의 `keydown` 거품 단계. 이미 막힌 사건(`defaultPrevented`)은 건너뛰고(풀이만 닫은 Esc 는 예외), 패널이 열려 있으면 닫고, 답이 돌면 멈춘다 |
| 넘기기 화면(`handoff-screen.tsx`) | 1024px 미만에서만 덮개의 `onKeyDown` 이 Esc 를 막고 화면을 접는다. 화면 글자 칸과 크게 보기 안의 Esc 는 건드리지 않는다. 1024px 이상은 Esc 를 받지 않아 대화 화면이 답을 멈출 수 있다 |
| 숨은 글자 칸(`ScreenKeyboard`) | Escape 도 `screenKey` 로 원격 페이지에 보내고 막는다 |
| 보기 전용 화면(`BrowserScreen` 의 `dialog`) | Esc 면 "직접 하시겠어요?" 를 묻는다 |
| 브라우저 카드 화면, 로그인 카드 화면 | 따로 받지 않는다 |

바뀐 뒤:

- `useScreenEscape(onClose)` 는 열린 화면을 모듈의 쌓임에 올리고, 첫 화면이 열릴 때 창에 `keydown` 붙잡기 단계(`capture: true`) 처리기 하나를 붙인다. Esc 이고 조합 중이 아니며 안쪽 층이 열려 있지 않으면 `preventDefault` 와 `stopPropagation` 을 부르고 맨 위 화면의 `onClose` 만 부른다. 안쪽 층은 화면 껍데기 자신(`[data-screen-stage]`)과 그 안을 뺀 `[role="dialog"][data-state="open"]`, `[role="alertdialog"][data-state="open"]`, `[role="menu"]`, `[role="listbox"]` 다. 답장 메뉴(`reply-menu.tsx`, `role="menu"`)와 입력창의 스킬 목록(`skill-command-menu.tsx`, `role="listbox"`)이 여기 들어 그 Esc 는 메뉴만 닫는다. 화면 안의 사이트 확인 창(`ScreenDialog`)은 안쪽 층으로 세지 않아 Esc 가 화면을 접는다. 원격 탭의 확인 창은 그 탭에 남는다. 화면을 다시 열면 브라우저 시작 프로세스가 기억한 창을 새 화면 세대에 보내므로, 사람이 그 창에 답할 수 있다(아래 "넘기기 전에 열린 사이트 확인 창"). 붙잡기 단계에서 멈추므로 대화 화면의 처리기와 풀이의 예외(`escapeOnlyClosedTooltip`)에 닿지 않아 답이 멈추지 않는다. 화면을 접어 쌓임이 비면 처리기를 뗀다. 그 뒤의 Esc 는 지금처럼 대화 화면이 받는다
- 무대 모드의 숨은 글자 칸은 Escape 를 원격 페이지로 보내지 않는다. 원격 페이지의 팝업은 그 닫기 단추로 닫는다(DECISION37)
- 무대 모드는 Esc 로 "직접 하시겠어요?" 를 묻지 않는다. 화면 누름은 지금처럼 묻는다(DECISION25)
- 쌓임은 화면 셋(넘기기, 로그인, 브라우저 카드)이 데스크톱에서 함께 열릴 수 있어서 둔다. 맨 나중에 연 것이 먼저 접힌다
- 휴대폰 뒤로 가기는 `ScreenStage` 가 덮는 동안 이력 칸 하나로 받는다. 지금 `useBackToClose` 는 칸을 빼는 길이 돌려준 닫기 하나뿐이라, 부모가 화면을 바로 내리는 길(넘기기 카드의 "다 했어요" 와 "그만할래요" 는 `done()` 이 `setScreen(null)` 로 내린다, 서버가 넘기기를 닫아 목록에서 빠진다)에서 죽은 칸이 남는다. 그래서 `useBackToClose` 에 선택 `release: "unmount"` 를 더하고 `ScreenStage` 가 쓴다. 이 선택이 켜지면 마운트 해제 때 자기가 넣은 칸이 아직 지금 이력 칸이면(표시 키가 `history.state` 에 있으면) `history.back()` 으로 뺀다. 다른 주소로 이미 옮겨 간 뒤라 표시 키가 없으면 빼지 않는다. 선택이 없는 지금 쓰임(`photo-viewer`, `my-files`)은 동작이 같다
- 다른 화면으로 가는 단추(보기 화면의 일 이름)는 칸이 넣어져 있으면 `router.replace` 로 그 칸을 덮어 간다. 훅 머리 주석의 규칙이다. `history.back()` 뒤에 이동하면 늦게 온 뒤로 가기가 새 화면을 도로 뺄 수 있다
- 알림 진입(`?handoff=`)은 부모가 같은 커밋의 effect 에서 `router.replace` 로 검색어를 지운다. 자식 effect 가 먼저 돌아 칸을 넣으면 그 칸을 `router.replace` 가 표시 키 없이 덮고, 앞 칸에 검색어가 남아 뒤로 가기가 화면을 다시 펼친다. 그래서 `ScreenStage` 는 주소에 진입 값(`HANDOFF_ENTRY_PARAM`)이 남아 있는 동안 칸을 넣지 않고, 지워진 뒤에 넣는다. Next 의 `router.replace` 와 `pushState` 순서는 구현 첫 단계에서 브라우저 테스트로 확인한다
- 데스크톱 오른쪽 꼴은 이력 칸을 넣지 않고, "전체 화면" 인 동안에만 넣는다

### 한 줄의 글(REQ6, REQ11)

```ts
stageLine({ need, siteName, changed, doneLabel }) → string
```

정해 둔 글은 종류마다 할 일을 말하는 아래 글이고 앞에 사이트 이름을 둔다.

| `need` | 글 |
| --- | --- |
| `CAPTCHA` | {사이트}에서 그림 글자를 넣어 주세요 |
| `DEVICE_CHECK` | {사이트}에서 본인 인증을 마쳐 주세요 |
| `BOT_CHECK` | {사이트}에서 사람 확인 칸을 눌러 주세요 |
| `UNEXPECTED_PAGE` | {사이트}에서 비서의 설명을 보고 필요한 것을 해 주세요 |
| `PAYMENT` | {사이트}에서 결제해 주세요 |
| `PAYMENT_AUTH` | {사이트}에서 결제 인증을 마쳐 주세요 |
| `TAB_CHECK` | {사이트}에 열린 탭을 확인해 주세요 |
| `HUMAN_STEP` | {사이트}에서 마지막 단추를 직접 눌러 주세요 |
| `HUMAN_BROWSER` | 직접 쓰는 동안 비서가 멈췄어요. 마치면 돌려주세요 |

사이트 이름은 지금 "다 했어요" 글이 쓰는 이름(`HandoffSiteNames.of`)을 목록을 읽은 때 정한 값이다(DECISION30). 플러그인이 낸 넘기기는 그 값이 플러그인 이름(`connectorTitle`)이라 1번에서 웹이 바로 쓴다. Control Plane 이 낸 넘기기(`connectorId` 가 Control Plane 의 값. 화면 조작의 사람 몫 단추와 사람이 쥔 브라우저)는 그 값을 탭 주소로 정해 웹이 알 수 없다. 그래서 1번은 이 경우 이름 없이 글만 보이고(예: "마지막 단추를 직접 눌러 주세요"), 4번부터 넘기기 응답의 `siteName` 으로 붙인다(DECISION6). 스펙 REQ11 과 다른 것은 4번 전까지의 이 두 경우뿐이다.
주소가 바뀌었으면 "화면이 바뀌었어요. 다 마치셨으면 {왼쪽 단추 이름}를 눌러 주세요" 다. 지금 왼쪽 단추 이름("다 했어요", "결제했어요", "인증을 마쳤어요", "돌려주기")이 모두 모음으로 끝나 조사는 "를" 이고, 받침 있는 이름이 생기면 같은 함수가 "을" 을 고른다.

### 진입점마다 단추(REQ4)

```ts
stageActions(entry) → [left, right]  // 각 단추는 { label, kind: "done" | "stop" | "fold" }
entry = { kind: "handoff"; handoff } | { kind: "login"; doneLabel; busy }
```

단추는 이름과 뜻의 종류를 함께 돌려준다. `done` 과 `stop` 은 넘기기를 닫는 단추, `fold` 는 화면만 접는 단추다. 진입점 컴포넌트는 종류마다 정해진 함수 하나를 연결하기만 해, DECISION35 가 바뀌어도 이 함수와 그 단위 테스트만 고친다.

| 진입 | 왼쪽 | 오른쪽 |
| --- | --- | --- |
| 넘기기 카드, 알림 진입(카드가 있다) | `done(handoff, DONE)`. 서버가 카드를 닫고, 처음 닫은 때만 정해 둔 글을 보낸다(지금) | `done(handoff, STOP)`. 글을 보내지 않고 서버가 마무리 답을 연다(지금) |
| 로그인 카드의 "화면 열기" | 지금 `LoginScreen` 의 `onDone`(카드의 완료와 같다). `busy` 면 끈다 | 화면만 접는다. 카드와 그 그만두기는 남는다 |

**결제 넘기기(2026-12-13).** 결제 묶음에 든 넘기기 카드(`PAYMENT`, `PAYMENT_AUTH`)는 단추의 뜻은 같지만 서버가 하는 일이 다르다. 화면을 펼치고 접을 때 웹이 열기 신호(`POST /api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/view`)를 보내고, 서버는 펼친 화면이 만료인지 판단한다. "다 했어요" 를 누르면 닫기 결과가 `CHECKING` 이고, 서버가 넘긴 화면을 판단해 완료, 확정 단추, 팝업 정리, 내역 읽기로 이어 간다. 정해 둔 글을 비서에게 보내지 않는다. 자세한 흐름은 [결제 넘기기 설계](../../connectors/payment-handoff/design.md) 가 갖는다. 한 줄의 결제 상태 글은 같은 기능의 화면 PR 이 더한다.

### 카드 없는 알림 진입

지금 코드에서는 생기지 않는다. 그래서 DECISION35 의 그 문장은 구현하지 않는다.

- 넘기기 화면은 `useConversationHandoffs` 의 `screenFor(handoff)` 로만 그려지고, 그것을 받는 곳은 넘기기 카드(`HandoffCard`)와 맡긴 일 카드 안의 넘기기 줄(`single-task-card.tsx`, `work-subtask-row.tsx`)뿐이다
- 알림 진입(`?handoff=<대화 번호>`, 옛 `open`)은 이 대화에서 성공한 읽기의 가장 최근 열린 넘기기(`latest`)로 화면을 펼친다. 그 넘기기가 이미 닫혔으면 목록에 없어 펼칠 것이 없고 대화만 열린다. 로그인과 연결이면 카드를 펼친다
- 보관함 대화는 `writable` 이 거짓이라 카드가 "그만할래요" 만 그리고 화면을 받지 않는다. 다른 대화의 넘기기 알림은 대화 흐름 진입(`use-flow-entry.ts`)이 그 대화 줄로 데려간다

### 서버의 비서 글(3번)

1. `browser_login_needed` 의 입력 틀(`McpBrowserLoginNeededTool.definition` 의 `properties`)에 선택 인자 `message`(문자열)를 더한다. `McpBrowserTabCalls.loginNeeded` 의 인자 검사는 `message` 하나만 받고, 문자열이 아니거나 다른 인자가 있으면 지금처럼 `invalidParams` 로 거절한다. 도구 설명에 "사람이 무엇을 하면 되는지 한 문장(40자 안). 사이트가 시킨 글을 옮기지 말고, 카드 번호나 비밀번호 같은 값을 적지 않는다" 를 둔다
2. 서버는 줄바꿈, 제어 문자(Cc), 서식 문자(Cf, 방향 바꿈과 영폭 문자 포함)를 빈칸 하나로 바꾸고 앞뒤 빈칸을 지운 뒤, 40자(코드 포인트)를 넘으면 39자에 "…" 를 붙인다(DECISION18). 비면 없는 것으로 본다
3. 그 글은 `ConnectorActionBodies` 가 봉인해 넘기기의 새 컬럼에 둔다. `BrowserLoginRequester.requestLogin` 의 경로마다 이렇게 한다
   - 새 `LOGIN` 넘기기 줄을 적는다(사이트 연결 탭에서 적는 경우 포함): 그 글을 둔다
   - 같은 실행과 탭의 열린 카드를 가리킨다(`dedupe_key`): 앞 글을 둔다. 같은 일이 같은 화면을 다시 알린 것이다
   - 같은 대화의 같은 사이트의 열린 카드를 다시 쓴다(`openCard` 와 `touch`): 새 글로 덮는다. 새 글이 없으면 앞 글을 지운다. 다른 실행이 다시 쓰는 카드에 앞 실행의 안내가 남지 않게 한다
   - 다시 로그인으로 넘기기 줄을 적지 않는다: 글을 버린다
4. 넘기기 응답 `HandoffView` 에 `guide`(nullable)와 `siteName`(nullable)을 더한다. 플러그인 넘기기는 `siteName` 을 null 로 두고 웹이 `connectorTitle` 을 쓴다(DECISION6). Control Plane 이 낸 넘기기만 채운다
   - 읽기 트랜잭션(`ConnectorHandoffs.open`, `readOnly`) 안에서는 CDP 없이 정할 수 있는 값만 채운다. 사이트 연결 인자의 사이트(`ServiceConnectArgs.site` 의 `LoginSites.name`)가 그것이다
   - 탭 주소가 필요한 나머지는 트랜잭션이 끝난 뒤 컨트롤러가 새 부품 `HandoffViewSites` 로 채운다. 이 부품은 `BrowserLeftTabs.url` 과 `LoginSites` 만 쓰고 `ConnectorHandoffs` 를 주입받지 않는다. 지금 `HandoffSiteNames` 의 탭 주소 부분(`tabSite`, `host`)을 둘이 함께 쓰는 정적 도우미로 옮겨, `HandoffSiteNames` 가 `ConnectorHandoffs` 를 아는 지금 방향을 바꾸지 않는다
   - CDP 가 실패하거나 브라우저가 꺼져 있으면 그 넘기기의 `siteName` 은 null 이고 목록 응답은 막지 않는다. 시간 한도는 지금 `BrowserLeftTabs` 의 것이다
   - 한 줄의 이름은 목록을 읽은 때의 값이다. "다 했어요" 글은 닫을 때 다시 정하므로 그사이 탭이 옮겨 가면 둘이 다를 수 있다. 둘 다 같은 넘기기를 가리키는 이름이라 해롭지 않다
   - `guide` 를 푸는 것은 지금 `handoff_note` 컬럼과 같은 길이다. 본문을 지울 때(`ConnectorActionRepository` 의 본문 지우기) `handoff_note` 컬럼과 함께 지운다
5. 화면 사건 `tabs` 의 항목마다 `site`(nullable, 등록 도메인)를 더한다. `LoginSites.site(host)` 가 정하고, 못 정하면 null 이다

데이터: `connector_action` 에 `handoff_guide`(봉인한 글, 길이는 `handoff_note` 와 같게)와 `handoff_guide_key_id` 두 컬럼을 더한다. 새 테이블은 없다. 기존 `handoff_note` 컬럼을 쓰지 않는 까닭은 DECISION3 이다.
계약: `contracts/control-plane/chat.yaml` 의 `HandoffView.guide` 와 `siteName`, `browser.yaml` 의 `BrowserScreenTabs` 항목 `site`. 둘 다 더하기만 하므로 `contracts/changes/` 에 minor 로 적는다.

### 웹의 비서 글(4번)

- `guide` 가 있으면 한 줄 자리에 그 글을 두 줄까지(`line-clamp-2`) 보이고 그 위에 작게 "비서의 안내" 를 둔다. 글은 Markdown 없이 텍스트로만 그린다([ADR-009](../../../../web/docs/adr/ADR-009-에이전트의-답은-신뢰하지-않는-글로-그린다.md), rule-57 보다 엄격하다)
- 그 아래 작은 글은 넘기기 종류(`guide` 가 있을 때만, `stageKind(need)` 의 표: 로그인, 보안 확인, 본인 인증, 사람 확인, 화면 확인, 결제, 결제 인증, 탭 확인, 마지막 단추)와 지금 탭의 `site` 다. `site` 는 `guide` 가 없어도 보이고 `tabs` 사건마다 바뀐다(DECISION21, DECISION30). 받은 `site` 가 null 이면(IP 주소, 공개 접미사 아래가 아닌 호스트, `about:blank` 처럼 `LoginSites.site` 가 정하지 못하는 주소) 같은 자리에 "주소를 확인할 수 없어요" 를 보인다(DECISION10)
- `siteName` 이 있으면 정해 둔 글에 그 이름을 붙인다(DECISION6)
- 카드 제목, 알림, "다 했어요" 글은 바꾸지 않는다(DECISION22)

### 보기 화면의 사이트 주소(5번)

스펙 DECISION38 이다. 서버는 바꾸지 않는다.

- 주소의 출처: 보기 화면도 넘겨받은 화면과 같은 `BrowserScreen` 으로 열고, 같은 화면 사건 SSE(`GET /api/v1/browser/screen`)를 읽는다. 3번이 그 `screen` 사건에 둔 등록 도메인 `site` 는 누가 브라우저를 쥐었는지와 상관없이 오고, `BrowserScreen` 이 이미 `ScreenBarContext.currentSite` 로 얇은 줄에 넘긴다. 그래서 웹은 주소를 새로 받아 오지 않는다
- 표시: `ScreenBar` 의 `site` 스위치를 없애고 세 진입점(넘기기 카드, 로그인 카드, 답 안 브라우저 카드)이 모두 같은 자리에 주소를 그린다. 첫 화면 사건 전에는 비우고, `site` 가 null 이면 "주소를 확인할 수 없어요" 다(DECISION10). 보기 화면에는 비서 글이 없어 넘기기 종류는 붙지 않는다
- 넘기기 응답 `siteName`: 계약에 `maxLength: 100` 을 적고 서버 `HandoffView` 가 100자를 넘는 이름의 앞 100자만 남긴다. 웹 `safeHandoff` 의 100자와 같다. 등록 도메인은 이론상 100자를 넘을 수 있어, 서버가 자르지 않으면 계약의 상한이 지켜지지 않는다
- 검증: 브라우저 테스트 `browser-card.spec.ts` 가 보기 화면의 주소 칸(첫 사건 전 비움, 사건마다 바뀜, null 일 때 대신하는 글)을 데스크톱과 모바일로 본다. 서버 단위 테스트 `HandoffViewSitesTest` 가 100자 자르기를 본다

### "외부 서비스 연결" 화면의 브라우저 칸(2번)

- `BrowserSection` 은 `GET /api/v1/browser` 를 한 번 읽는다. 칸 머리 "브라우저" 와 요소 id `browser` 는 읽기 전부터 그려 `#browser` 로 온 알림 줄 링크가 그 자리에 닿게 한다. 읽은 뒤 기능이 꺼져 있으면(`enabled` 가 거짓) 칸을 지우고, 그때 링크는 화면 맨 위에 머문다
- 스위치는 지금 `AgentControlSwitch` 다
- "모든 사이트에서 로그아웃" 은 브라우저가 있을 때(`exists`)만 누를 수 있다. 확인 창(`DeleteBrowserDialog`)의 설명은 지금 글("로그인한 사이트에서 모두 로그아웃돼요. 저장한 로그인은 남아요.")이고, 확인하면 `DELETE /api/v1/browser` 다. 지금 "지우기" 와 같은 API 라 서버는 바뀌지 않는다
- `/browser` 페이지는 `redirect("/connections#browser")` 하나만 남긴다. 검색어(`url`, `tab`)는 버린다
- 알림 줄: 서버 `ConversationBrowserRefusals` 의 `USER_OFF` 글 끝을 `[브라우저 설정](/connections#browser)` 로 바꾼다. 비서 도구 거절 결과의 `link`(`BrowserToolAccess.refusal` 의 `/browser`)도 `/connections#browser` 로 바꾼다. 비서가 이 링크를 사용자에게 옮겨 쓸 수 있다. 웹 `system-line-link.ts` 는 이 끝맺음을 "브라우저 설정" 단추로 그린다. 이미 저장된 옛 끝맺음(`[내 브라우저 설정](/browser)`)은 바꾸지 않고 글자 그대로 보인다
- 지우는 것: `settings-area.ts` 의 "내 브라우저" 줄, `connector-catalog.tsx` 머리의 링크, `place-of.ts` 의 `/browser`, `user-browser-panel.tsx`, `browser-screen-toolbar.tsx`, `screen-scroll-controls.tsx`, `use-screen-fullscreen.ts`, `handoffBrowserHref`, `PAGE_HEADS.browser`

## 넘기기 전에 열린 사이트 확인 창

Chromium 은 창이 열린 때 이미 `Page.enable` 한 연결에 `Page.javascriptDialogOpening` 사건을 보낸다. 그 뒤 새로 붙은 연결에 열린 창을 다시 보내지 않는다. 그래서 브라우저 시작 프로세스의 `Dialogs` 가 탭이 생길 때부터 감시 연결을 열어 두고 창을 기억한다. 화면 서비스가 다시 떠도 시작 프로세스가 그 연결을 유지한다. 원격 화면을 열면 화면 서비스가 선택한 탭의 열린 창을 그 화면의 세대로 전달하고, Control Plane 의 `BrowserScreenSession` 이 첫 그림이나 사람의 첫 입력을 기다리지 않고 창의 종류와 글을 SSE 로 보낸다.

사람이 차지한 화면에서 "확인"이나 "취소"를 고르면 그 답을 창을 처음 받은 연결에 보낸다. `alert` 는 확인만 있고, `confirm` 과 `prompt` 는 사람이 선택한다. `prompt` 에서 확인은 사이트가 준 기본값으로 답한다. 시작 프로세스가 창 열림 사건의 `defaultPrompt` 를 메모리에 기억하고 사람이 확인할 때 `promptText` 로 전달한다. 기본값은 화면 서비스와 로그에 보내지 않는다. 화면 열기, 닫기, 다시 열기만으로 창에 답하지 않는다. 창이 닫혔다는 사건을 받으면 화면에서도 거둔다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  A["서버: 탭의 창 열림을 감시하고 기억"] --> B["사람: 원격 화면 열기"]
  B --> C["서버: 선택된 탭의 창 종류와 글 전달"]
  C --> D{"사람: 확인 / 취소"}
  C --> E["사람: 화면만 접기"]
  E --> B
  D -->|accept / dismiss| F["서버: 감시 연결로 응답 전달"]
  F --> G["서버: 창 닫힘 전달"]
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
  class A,C,F,G rule
  class B,D,E human
```

`browser-image/tests/reconnect-image.mjs` 는 실제 Chromium 의 합성 화면에서 원격 화면을 열기 전에 `alert`, `confirm`, `prompt` 를 띄운 다음 열고, 접었다 다시 열어 사람의 선택이 페이지의 반환값으로 이어지는지 본다. `BrowserScreenSessionTest` 는 첫 그림 전에도 창을 전달하고 사람의 선택만 보내는지 본다.

## 실패와 일관성

| 경우 | 처리 |
| --- | --- |
| 화면을 열지 못한다(브라우저 켜기 실패, 기능 꺼짐) | 지금 `BrowserScreen` 의 안내가 그림 칸 자리에 보이고 얇은 줄의 두 단추는 남는다 |
| 다른 창이 화면을 가져갔다 | 지금 `replaced` 안내와 "다시 열기" 가 보인다. 넘기기 화면의 "다시 열기" 는 지금처럼 화면을 새로 만들어 넘긴 탭으로 다시 옮기고, 주소 기준을 다시 잡는다(DECISION31) |
| 데스크톱에서 화면 둘이 함께 열렸다 | 서버가 한 화면만 두므로 먼저 연 것은 `replaced` 가 된다(지금). Esc 는 맨 나중에 연 것부터 접는다 |
| 휴대폰에서 이력 칸을 넣은 채 화면이 내려갔다(단추, 서버가 넘기기를 닫음) | `ScreenStage` 가 마운트 해제 때 자기 칸이 지금 칸이면 뺀다(위 "Esc 와 뒤로 가기") |
| 비서 글에 사이트가 시킨 가짜 안내가 들어왔다 | "비서의 안내" 표시와 사이트 주소로 사람이 알아본다(DECISION19). 서버는 길이만 자르고 내용으로 막지 않는다 |
| 3번을 배포했는데 웹이 옛것이다 | 새 칸을 읽지 않을 뿐 동작은 같다. 웹 PR 은 서버 PR 이 배포된 뒤 낸다 |
| 옛 알림 줄의 `/browser` 끝맺음 | 단추로 그리지 않고 글자 그대로 보인다. `/browser` 주소를 직접 열면 브라우저 칸으로 간다 |

머지 순서: 2번은 1번이 만든 무대 모드 위에서 도구 줄 꼴을 지우므로 1번 다음이다. 배포는 서로 기다리지 않는다. 2번의 서버 글과 웹 단추는 같은 PR 이라 함께 나간다. 3번이 배포된 뒤 4번을 낸다.

[브라우저 화면 하나 설계](../browser-single-screen/design.md) 의 PR2 가 화면 사건에 `screen` 을 더하고 `tabs` 와 넘기기의 `tab` 을 없앤다. `tabs` 사건과 Control Plane 넘기기의 `tab` 은 그 뒤의 브라우저 PR 이 지웠으므로, 아래와 위의 `tabs` 항목 `site` 는 지금 `screen` 사건의 `site` 로 읽는다. 그 PR 과 이 기능의 1번, 3번은 원격 화면의 같은 부품을 고친다. 어느 쪽이 먼저 머지되든 나중 PR 이 아래로 맞춘다.

- 주소 바뀜 판정은 `watchHandoffScreen` 의 입력(넘긴 탭의 주소)만 바꾼다. 화면 하나 PR2 뒤에는 `attached` 가 거짓인 `screen` 사건의 주소가 입력이고, 글은 이 설계의 REQ6 글이다
- 등록 도메인 `site`: 3번이 화면 하나 PR2 보다 먼저 나가면 `tabs` 항목에 두고, 화면 하나 PR2 가 `screen` 사건을 더할 때 그 사건에도 둔다. 화면 하나 PR2 가 먼저 나가면 3번은 처음부터 `screen` 사건과 아직 남은 `tabs` 둘 다에 둔다. 4번은 `screen` 사건이 있으면 그것을, 없으면 `tabs` 의 `active` 항목을 읽는다

## 검증 전략

| ID | 검증 |
| --- | --- |
| REQ1 | 브라우저 테스트(`handoff-card.spec.ts`, `login-card.spec.ts`, `browser-card.spec.ts`, 데스크톱과 모바일): 주소 칸, 뒤로, 새로고침, 탭 고르기, "새 창으로 열기" 가 없고 얇은 줄의 글자 단추가 둘이다. 모바일에서만 키보드와 붙여넣기 그림 단추가 있다. 끊김 뒤 "다시 열기" 와 사이트 확인 창은 그때 보인다 |
| REQ2 | 같은 테스트(모바일): 덮개가 머리, 입력창, 탭 바를 덮고 화면 입력으로 간 `resize` 가 그림 칸 크기다. 키보드 높이는 브라우저 테스트로 만들 수 없어 단위 테스트로 CSS 변수 규칙을, 실제 아이폰은 사람 계정 왕복 한 번으로 본다 |
| REQ3 | `handoff-side-panel.spec.ts`: 창 오른쪽에 폭의 절반 넘게 열리고 입력창을 쓴다. "전체 화면" 을 오가도 화면 연결과 결제 알림이 다시 가지 않고, 누른 자리의 원격 좌표가 같다 |
| REQ4 | 단위 테스트(`web/test/unit/`): `stageActions` 의 표 전부. 브라우저 테스트: 넘기기 화면의 두 단추가 지금 닫기 요청과 글을 보내고, 로그인 화면의 "그만할래요" 는 닫기 요청 없이 화면만 접고 카드가 남는다 |
| REQ5 | 단위 테스트: `useScreenEscape` 의 쌓임(맨 위만 접기, 다른 창이 열려 있으면 넘기기, 조합 중 무시). 브라우저 테스트: 데스크톱 카드 자리에서 답이 도는 동안 입력창에서 Esc 를 누르면 화면만 접히고 답 멈춤 요청이 가지 않는다. 다시 Esc 면 멈춤 요청이 간다. 모바일 뒤로 가기가 화면만 접고 카드가 남는다. "다 했어요" 로 닫은 뒤 뒤로 가기 한 번이 앞 화면으로 간다(죽은 이력 칸이 없다). 알림으로 들어와 펼친 화면에서 뒤로 가기가 화면만 접고 다시 펼치지 않는다. 안쪽 층(답장 메뉴, 스킬 목록, Radix 확인 창)이 열려 있으면 Esc 가 그 층만 닫는다. 공용 훅 `useBackToClose` 를 고치므로 `photo-viewer` 와 `my-files` 의 기존 브라우저 테스트도 돌린다 |
| REQ6 | 단위 테스트: `stageLine` 의 바뀐 글과 단추 이름별 조사. 브라우저 테스트: 넘긴 탭의 주소가 바뀐 `tabs` 사건 뒤 한 줄이 바뀌고 "아직이에요" 가 없다. 다시 열면 원래 글이다 |
| REQ7 | 서버 단위 테스트: 자르기(40자, 41자, 줄바꿈, 서식 문자, 빈 글), 봉인과 풀기, 본문 지우기, `requestLogin` 경로마다의 글(새 줄, 같은 실행과 탭, 다른 실행이 다시 쓰는 카드). `McpBrowserTabToolsTest`: `message` 가 있는 호출과 없는 호출이 모두 통과하고 다른 인자와 문자열이 아닌 `message` 는 거절. `HandoffViewSites` 단위 테스트: CDP 실패와 꺼진 브라우저에서 null. `ConnectorHandoffEndpointTest`: 응답의 `guide` 와 Control Plane 넘기기의 `siteName`, 읽기 트랜잭션 밖에서 탭 주소를 읽는지. `BrowserScreenTabs` 단위 테스트: `site`. 계약 테스트는 지금 계약 검사가 본다. 웹 브라우저 테스트: "비서의 안내", 두 줄 자르기, 넘기기 종류와 사이트, `site` 가 null 일 때 "주소를 확인할 수 없어요", `guide` 가 없을 때 정해 둔 글. 품질 묶음 `in-chat-login` 에 비서가 로그인 알림에 안내 글을 쓰는지 보는 문항을 더한다 |
| REQ8 | `browser-card.spec.ts`: 보기 화면의 한 줄과 "닫기", "직접 할게요", 가져간 뒤 "돌려주기" 와 모바일 그림 단추, 화면 누름의 확인 줄, Esc 는 묻지 않고 닫는다 |
| REQ9 | 브라우저 테스트: 설정 묶음과 연결 화면 머리에 "내 브라우저" 가 없고 `/browser?tab=x` 가 `/connections#browser` 로 간다 |
| REQ10 | 브라우저 테스트(`connections` 화면): 칸에 스위치와 로그아웃만 있고 확인 뒤 지우기 요청이 간다. 서버 단위 테스트: 꺼 둔 때의 알림 줄 글과 비서 도구 거절의 `link`. 웹 단위 테스트: 줄 끝맺음의 링크 |
| REQ11 | 단위 테스트: `stageLine` 의 정해 둔 글 표 전부와 사이트 이름이 없을 때. 브라우저 테스트: 로그인 화면의 한 줄이 카드 제목과 같다 |

plan 이 볼 항목(재검 verify 의 비차단 지적):

- 이력 칸을 빼는 마운트 해제 정리는 칸을 넣는 effect 와 따로 둔다. `reactStrictMode` 개발 서버의 가짜 해제와 재마운트에서 칸을 빼지 않아야 한다. 브라우저 테스트는 빌드 결과로 돌아 이것을 잡지 못하므로 개발 서버에서 한 번 확인한다
- REQ8 브라우저 테스트에 "일 이름 링크로 간 뒤 뒤로 가기가 새 대화 화면을 도로 빼지 않는다" 를 더한다
- 4번은 첫 탭 목록 사건 전에는 사이트 주소 칸을 비우고, 사건이 와서 `site` 가 null 일 때만 "주소를 확인할 수 없어요" 를 보인다. 화면을 열 때마다 경고처럼 깜박이지 않게 한다
- 3번은 주소 파싱(`host`)만 정적 도우미로 옮긴다. 사이트 이름의 우선순위(사이트 연결 인자, 플러그인 대상, 탭 주소)는 한 곳에서 정해 `HandoffSiteNames.of` 와 `HandoffViewSites` 가 함께 부른다
- 3번의 `HandoffViewSites` 는 한 목록 응답 안에서 같은 사용자의 탭 목록을 한 번만 읽는다

원격 화면 크기(`resize`)와 입력을 보는 브라우저 테스트는 시간을 기다리지 않고 입력 요청이 도착한 것을 기다린다(rule-60).
실제 휴대폰에서의 키보드, 붙여넣기 권한, 두 손가락 크게 보기는 브라우저 테스트가 만들 수 없다. 1번 배포 뒤 사람 계정으로 네이버 보안 확인 같은 넘기기 하나를 왕복시켜 보고 까닭을 PR 본문에 적는다. 3번의 비서 글은 품질 묶음으로 본다.

## 다른 기능 문서의 고침

| 파일 | 고칠 것 | 언제 |
| --- | --- | --- |
| [서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) | 머리에 고침 줄. 본문 DECISION19 의 링크와 REQ4 의 브라우저 칸에 개정 문장 | 고침 줄은 이 설계 PR, 본문은 2번 |
| [앱 틀 스펙](../../chat/app-shell/spec.md) | 머리에 고침 줄. 본문 REQ4 의 "연결" 묶음과 주소 목록에서 `/browser` 를 빼는 개정 문장 | 고침 줄은 이 설계 PR, 본문은 2번 |
| [기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) | 머리에 고침 줄. 본문 REQ3 과 DECISION19 의 탭 바를 숨기는 곳에서 `/browser` 를 빼는 개정 문장. 넘겨받은 화면과 보기 화면의 전체 화면은 이미 DECISION19 의 개정(카드 자리의 원격 화면)에 든다 | 고침 줄은 이 설계 PR, 본문은 2번 |
| [브라우저 화면 하나 설계](../browser-single-screen/design.md) | "원격 화면" 의 끝 묻기와 도구 줄 줄에 이 설계를 가리키는 개정 문장 | 이 설계 PR |
| [사용자 브라우저 흐름](../user-browser/flow.md) | "대화 위 화면" 과 "로그인 화면" 을 새 꼴로 | 1번, 2번 |
| [대화 안 로그인 흐름](../in-chat-login/flow.md), [브라우저 잠금 흐름](../browser-lock/flow.md) | 로그인 화면의 단추, 띠가 얇은 줄로 옮긴 것 | 1번 |
| [ADR-20261204 / handoff-in-card](../../../../web/docs/adr/archive/ADR-20261204-handoff-in-card.md) | 새 웹 ADR [ADR-20261210 / handoff-stage](../../../../web/docs/adr/ADR-20261210-handoff-stage.md) `handoff-stage` 가 대체한다(DECISION1) | 1번 |

브라우저 영역 스펙(사용자 브라우저, 브라우저 잠금, 화면 하나, 함께 보기, 대화 안 로그인)의 고침 줄은 스펙 PR 이 이미 달았다. 그 본문의 개정 문장은 그 요구사항을 바꾸는 PR 이 단다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 결정 기록 | 새 웹 ADR `handoff-stage`(넘겨받은 화면과 보기 화면은 한 껍데기와 얇은 줄로 열고, 열린 동안 Esc 는 어디서든 화면만 접는다)를 1번이 만들고 [ADR-20261204 / handoff-in-card](../../../../web/docs/adr/archive/ADR-20261204-handoff-in-card.md) 를 대체해 보관으로 옮긴다 | 작성자 | 그 ADR 의 "새 창으로 열기", "1024px 이상은 Esc 를 받지 않는다", 넘기기 화면만의 덮개가 모두 바뀐다. 부분 대체가 셋이라 현행 결정을 새 ADR 에 모은다(`docs/adr/INDEX.md` 의 작성 규칙). ADR 은 구현과 한 PR 로 올린다 |
| DECISION2 | 진입점 셋의 화면 | `BrowserScreen` 에 무대 모드를 더하고 껍데기 `ScreenStage` 와 얇은 줄 `ScreenBar` 를 셋이 함께 쓴다 | 작성자 | 지금 셋이 같은 덮개 꼴을 따로 들고 있다. 입력 변환, 확인 창, 다시 열기, 잠금 상태를 두 벌로 두지 않는다. 도구 줄 꼴은 2번에서 `/browser` 와 함께 없어진다 |
| DECISION3 | 비서 글을 둘 칸 | 넘기기 줄에 새 봉인 컬럼 `handoff_guide` 를 둔다. 지금 `handoff_note` 컬럼을 쓰지 않는다 | 작성자 | 맡긴 일의 결과 판정(`TaskSignals.handoffNote`, `TaskOutcomeJudge`)이 `handoff_note` 가 있으면 "비서가 주문서에 닿지 못해 넘겼다" 로 읽어, 로그인 줄에 같은 컬럼을 쓰면 그 판정이 틀어진다. 또 `note` 에는 Control Plane 이 정한 확인 안내와 구매 화면의 비서 글이 섞여 있어 "비서의 안내" 를 붙일지 정할 수 없고, 카드에도 보인다. 비서 글은 화면 한 줄에만 쓴다(스펙 DECISION22) |
| DECISION4 | Esc 를 받는 자리 | 창의 붙잡기 단계에서 맨 위 화면이 받고 사건을 멈춘다. 다른 창, 확인 창, 메뉴가 열려 있으면 넘긴다 | 작성자 | 스펙 DECISION37 의 "어디서 누르든" 은 입력창의 Esc 도 포함한다. 거품 단계에서 막으면 풀이 예외(`escapeOnlyClosedTooltip`)가 막힌 Esc 도 대화 화면에 넘겨 답이 멈출 수 있다 |
| DECISION5 | 결정이 바뀔 때 고칠 곳 | 단추의 뜻은 `handoff-stage.ts` 의 `stageActions`, Esc 는 `use-screen-escape.ts` 한 곳에 둔다 | 작성자 | 스펙 DECISION35, DECISION37 은 코디네이터가 대신 정해 사용자 확인을 기다린다. 값이 바뀌어도 그 파일과 그 단위 테스트만 고친다 |
| DECISION6 | Control Plane 이 낸 넘기기의 정해 둔 글 | 1번은 사이트 이름 없이 정해 둔 글만 보인다(예: "마지막 단추를 직접 눌러 주세요"). 3번(서버)이 넘기기 응답에 `siteName` 을 더하고 4번(웹)부터 붙인다. 플러그인이 낸 넘기기는 1번부터 이름이 붙는다 | 코디네이터 대리 2026-12-10 | 밤사이 대신 정했고 아침에 사용자 확인을 받는다. 사람 몫 단추와 사람이 쥔 브라우저의 넘기기는 "다 했어요" 글의 사이트 이름을 서버가 탭 주소로 정해 웹이 모른다. 플러그인 이름 "에이전트의 브라우저 조작" 을 붙이면 문장이 어색하다. 서버 PR 을 앞에 두면 휴대폰 화면이 늦어져 스펙 DECISION20 의 뜻과 어긋난다. 스펙 REQ11 과 다른 점은 4번 전까지의 이 두 경우뿐이다 |
| DECISION7 | 등록 도메인을 정하는 곳 | 서버가 화면 사건의 탭마다 `site` 로 준다 | 작성자 | 웹에는 공용 접미사 목록이 없다. 서버는 `LoginSites` 로 이미 정한다 |
| DECISION8 | 알림 줄의 링크 글 | 새 줄은 `[브라우저 설정](/connections#browser)` 이다. 이미 저장된 옛 줄의 링크는 바꾸지 않는다 | 작성자 | 줄은 대화 기록이라 고치지 않고, 하위 호환을 만들지 않으므로 웹에 옛 끝맺음을 읽는 코드를 두지 않는다. "내 브라우저" 화면이 없어져 그 이름을 쓰지 않는다 |
| DECISION9 | 스펙 PR3 의 나눔 | 서버 PR 과 웹 PR 둘로 낸다 | 작성자 | 저장소 규칙이 기능을 backend PR 다음 web PR 로 나눈다(AGENTS.md "머지는 PR 로 한다"). 서버 칸은 더하기만 해 웹 없이 먼저 나가도 동작이 같다 |
| DECISION10 | 사이트 주소를 정하지 못했을 때 | 빈칸 대신 같은 자리에 "주소를 확인할 수 없어요" 를 보인다 | 코디네이터 대리 2026-12-10 | 밤사이 대신 정했고 아침에 사용자 확인을 받는다. 독립 verify 가 찾은 빈칸이다. IP 주소나 내부 호스트처럼 등록 도메인을 정하지 못하는 주소가 가장 의심해야 할 페이지라, 빈칸으로 두면 가짜 페이지를 알아보는 장치(스펙 DECISION19)가 가장 필요한 때 꺼진다. 화면 글이라 되돌리기 쉽다 |

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 웹 화면 꼴 | REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ8, REQ11 | - |
| 2 | 내 브라우저 화면 없애기와 브라우저 칸 | REQ9, REQ10 | 1 |
| 3 | 비서 글 서버 | REQ7 | - |
| 4 | 비서 글 화면 | REQ7 | 3 |
| 5 | 보기 화면의 사이트 주소 | REQ8(스펙 DECISION38) | 4 |

- **1번**: 스펙의 PR1 이다. 화면 흐름을 바꾸므로 `검사:전체` 라벨을 붙인다. 새 웹 ADR 과 흐름 문서 고침을 함께 담는다. `/browser` 는 이 PR 동안 지금 꼴이다
- **2번**: 스펙의 PR2 다. 서버의 알림 줄 글 한 줄은 웹 단추와 짝이라 같은 PR 에 둔다(작은 연결). 1번이 만든 무대 모드 위에서 도구 줄 꼴을 지우므로 1번 다음에 머지한다. 다른 영역 스펙 셋의 본문 개정을 함께 담는다
- **3번**: 스펙 PR3 의 서버 쪽이다. 마이그레이션, 계약 두 곳, MCP 도구 설명(모델 지시문)을 바꾸므로 위험 라벨을 붙이고 독립 verify 를 받는다. 품질 묶음 문항을 더한다
- **4번**: 스펙 PR3 의 웹 쪽이다. 3번이 배포된 뒤 낸다
- **5번**: 4번 머지 뒤 사용자가 정한 스펙 DECISION38 이다. 웹 화면에 계약 `siteName` 상한과 그 서버 자르기 한 줄을 작은 연결로 함께 둔다
