# Phase 01. 넘기기 카드 자리의 원격 화면과 넘기기 알림 진입

**Execution profile**: standard

## 목표

넘기기 카드의 "내 브라우저 열기" 가 옆 패널 대신 그 카드 바로 아래(1024px 미만은 전체 화면)에 원격 화면을 펼치고, 기본 대화의 넘기기 알림이 그 카드로 가서 화면을 펼치게 한다.

**범위 외**: 옆 패널 파일과 "할 일" 단추 지우기(phase 02), 문서와 ADR(phase 03).

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/chat/todo-screen/spec.md`, `docs/features/chat/todo-screen/design.md` 의 "카드 자리의 원격 화면(PR2)", "넘기기 알림 진입(PR2)"

- 지금 "내 브라우저 열기" 는 `web/src/components/chat/use-conversation-handoffs.tsx` 의 `open` 이 `setPanelTarget({ kind: "todo", tab: "browser", handoff })` 로 옆 패널을 연다. 패널 본문은 `web/src/components/chat/handoff-browser.tsx` 다.
- 같은 화면에 원격 화면을 카드 자리에 여는 부품이 이미 둘 있다. `browser-card.tsx` 와 `login-card.tsx` 가 `fixed inset-0 z-50 ... lg:static lg:bg-transparent lg:p-0` 로 1024px 미만은 전체 화면, 이상은 카드 자리로 연다. 펼침 상태는 부르는 hook 이 들고 있다(`useConversationHandoffs` 의 `loginScreen`).
- 넘기기 카드는 `handoff-list.tsx` 의 `HandoffCard` 하나이고, 대화 흐름(`otherCard`)과 맡긴 일 카드 안(`task-card.tsx`)에서 같은 부품을 쓴다.
- 크게 보기의 뒤 화면 막기와 초점 가두기는 `web/src/components/browser/use-screen-fullscreen.ts` 가 형제 요소에 `inert` 를 거는 방식이다.
- 대화 화면 전체의 Esc 는 `use-conversation-effects.ts` 가 받고 `event.defaultPrevented` 면 건너뛴다.
- 맨 아래 따라가기는 `FLOW_SEEK_EVENT`(`todo-entry-focus.ts`)를 메시지 스크롤에 보내면 멈춘다(`use-page-anchors.ts`).
- 알림 진입의 기다림은 `useFlowTodoSeek`(처음 읽기가 끝난 뒤 다음 그림 두 번)가 갖는다.

## 의도 메모

- 화면 부품은 `handoff-browser.tsx` 를 `handoff-screen.tsx`(`HandoffScreen`)로 옮겨 패널 머리를 떼고 쓴다. 새 부품을 따로 만들면 주소 바뀜 묻기와 단추가 두 벌이 된다.
- 주소 바뀜의 기준 주소(`watch`, `lastTabs`)와 "화면이 바뀌었어요" 표시는 넘기기 번호를 열쇠로 hook 이 갖는다. 같은 넘기기 카드가 답 아래와 대화 맨 아래 사이를 옮기면 부품이 다시 만들어져 부품 안 ref 는 사라진다(rule-69).
- 전체 화면 표시는 `data-card-screen` 하나를 세 전체 화면(넘기기, 브라우저 카드, 로그인 카드)에 달고 `globals.css` 의 `body:has(...)` 규칙 하나로 1024px 미만에서 탭 바를 숨긴다.

## 작업 항목

### 1. `web/src/components/chat/handoff-screen.tsx` (`handoff-browser.tsx` 를 옮겨 고침)

- 패널 머리(`<h3>` 제목 줄)를 없애고 "새 창으로 열기" 링크만 위 줄에 둔다. "새 창으로 열기" 는 화면을 접는다(`onClose`). 화면 닫기는 `BrowserScreen` 도구 줄의 지금 "닫기"(`browser-screen-toolbar.tsx`, `onClose`)를 그대로 쓰고 따로 단추를 더하지 않는다.
- 밖 상자는 `data-testid="handoff-screen"`, `data-card-screen=""`, `fixed inset-0 z-50 overflow-auto bg-background p-3 lg:static lg:z-auto lg:bg-transparent lg:p-0` 로 둔다.
- 주소 바뀜 상태를 props 로 받는다: `watch: { current: HandoffWatch }`, `lastTabs`, `changed: boolean`, `onChanged(changed: boolean)`. 부품 안 `useRef` 와 `useState(changed)` 를 없앤다.
- 1024px 미만에서 펼쳐질 때(`useMediaQuery("(min-width: 1024px)") === false`. 처음 값 null 이면 막지 않는다) 초점을 화면 안의 첫 단추로 옮기고, 상자의 조상 형제에 `inert` 를 건다(`use-screen-fullscreen.ts` 의 방식). 접히면 되돌린다.
- 1024px 미만의 상자 keydown 에서 Esc(조합 중이 아니고, 대상이 `input[aria-label="화면에 글자 넣기"]` 나 `section[aria-modal="true"]` 안이 아닐 때)는 `preventDefault` 하고 `onClose` 를 부른다. 초점은 hook 이 그 카드의 `[data-handoff-open="<번호>"]` 단추로 돌린다.

### 2. `web/src/components/chat/use-conversation-handoffs.tsx`

- 상태 `screen: string | null`(펼친 넘기기 번호)과 넘기기 번호별 `Map` ref(기준 주소, 마지막 탭), 번호 묶음 상태 `changedIds` 를 둔다.
- `open(handoff)` 은 `inChatHandoff` 가 아니면 `screen` 을 그 번호로 바꾸고 메시지 스크롤에 `FLOW_SEEK_EVENT` 를 보낸다. 다른 카드에서 열면 앞의 것이 접힌다. 펼친 카드의 "내 브라우저 열기" 를 다시 누르면 접는다. 새 넘기기가 생겨도 저절로 펼치지 않는다.
- `close()` 는 `screen` 을 비우고 다음 그림에서 그 카드의 "내 브라우저 열기" 에 초점을 준다.
- `done` 은 그 넘기기가 펼친 것이면 `screen` 을 비운다. 다시 읽은 목록에 펼친 넘기기가 없으면 `screen` 을 비운다.
- `setPanelTarget`, `panelTarget`, `closePanel` 인자와 반환의 `browser` 를 없앤다.
- `HandoffCard` 에 `screen` 노드(펼친 넘기기면 `HandoffScreen`, 아니면 null)를 넘기는 `screenFor(handoff)` 를 반환하고, `otherCard` 와 맡긴 일 카드(`handoffsOf` 를 쓰는 `task-card.tsx`)가 쓴다.
- 알림 진입(`entry === "here"`)은 읽은 뒤 가장 최근 넘기기가 로그인이나 연결이면 지금처럼 로그인 카드를 펼친다. 그 밖이면 `screen` 을 그 번호로 두고 반환 값 `entrySeek`(찾아갈 넘기기 번호, 없으면 null)에 그 번호를 둔다. `useFlowTodoSeek` 는 `use-conversation-todo.tsx` 에서 이 hook 뒤에 만들어지고 `handoffs.othersVersion` 을 쓰므로 `seek` 를 인자로 받을 수 없다. `use-conversation-todo.tsx` 의 effect 가 `entrySeek` 를 보고 `seek({ handoff })` 를 부른 뒤 `clearEntrySeek()` 로 비운다. 어느 경우든 주소에서 값을 지운다. 열 넘기기가 없으면 대화만 연다.

### 3. `web/src/components/chat/handoff-list.tsx`, `task-card.tsx`

- `HandoffCard` 에 `screen?: ReactNode` 를 받아 카드 본문 아래에 그린다. 펼친 동안 "내 브라우저 열기" 는 `aria-expanded` 를 참으로 둔다.
- `TaskCardActions` 에 `screenFor(handoff)` 를 더해 맡긴 일 카드 안 넘기기도 그 카드 안에서 펼친다.

### 4. `web/src/components/chat/todo-entry-focus.ts`

- `scrollToFlowTodo` 와 `useFlowTodoSeek` 의 `target` 을 `{ elsewhere: string } | { handoff: string }` 로 넓힌다. `handoff` 면 `[data-handoff-open="<번호>"]` 를 찾아 그 카드로 스크롤한다.

### 5. `web/src/components/chat/use-conversation-todo.tsx`

- `handoffs.entrySeek` 를 보는 effect 에서 `seekFlowTodo({ handoff })` 를 부르고, `TaskCardActions` 에 `screenFor` 를 넘긴다. `useTodoPanelControl` 의 `onEntry` 는 `{ elsewhere }` 모양으로 넘긴다. 패널의 "내 브라우저" 탭(`handoffs.browser`)을 지운다. 탭 머리는 phase 02 가 패널째 지운다.

### 6. 탭 바 숨김

- `browser-card.tsx` 의 `browser-card-screen`, `login-card.tsx` 의 `login-card-screen` 상자에 `data-card-screen=""` 을 단다.
- `web/src/app/globals.css` 에 1024px 미만에서 `body:has([data-card-screen]) [data-tab-bar] { display: none; }` 를 더한다.

### 7. 브라우저 테스트 `web/test/browser/handoff-card.spec.ts`

패널을 보던 사례를 카드 자리로 다시 쓴다. 데스크톱과 모바일 project 둘 다 돈다.

- "내 브라우저 열기" 가 카드 아래에 `handoff-screen` 을 펼치고, 넓으면 카드 안(`position` 이 fixed 가 아님), 좁으면 전체 화면(뷰포트를 덮음)과 탭 바 숨김
- 두 카드에서 차례로 열면 앞의 것이 접힘
- 새 답이 와도 펼친 채
- 다른 곳(사용 사례 탭)에 갔다 오면 접힘
- "다 했어요" 와 결제 단추, 주소 바뀜 묻기와 "아직이에요", "화면 닫기" 뒤 카드가 남음, "새 창으로 열기"
- 좁은 화면에서 Esc 가 화면만 접고 답을 멈추지 않으며 초점이 "내 브라우저 열기" 로 돌아옴
- 맡긴 일 카드 안 넘기기가 그 카드 안에서 펼침
- 알림 진입(`?handoff=<번호>`, `?handoff=open`)이 가장 최근 넘기기 카드로 스크롤하고 화면을 펼침, 열 넘기기가 없으면 대화만
- 1023px 과 1024px 경계 한 번
- 서버가 넘기기를 닫아 다시 읽은 목록에서 빠지면 화면도 접힘, 새 넘기기가 생겨도 저절로 펼치지 않음(지금 303줄 사례)
- 넘기기가 생기거나 닫혀도 열어 둔 작업 과정 패널은 그대로(지금 350줄 사례)
- 사람이 브라우저를 쓰는 중 카드(탭 없음)의 화면과 "돌려주기"(지금 441줄 사례)

휴대폰 폭은 mobile project(390px) 대신 `page.setViewportSize({ width: 360, height: 780 })` 로 맞춘다(`todo-screen.spec.ts` 가 예).

### 8. `web/test/browser/todo-panel.spec.ts`

"내 브라우저" 탭과 `handoff-panel` 을 보던 사례(대화 흐름 승인과 넘기기 사례의 "내 브라우저" 탭 부분, "할 일" 탭을 보는 중에 기억한 넘기기가 닫히는 사례)를 지운다. 파일 전체는 phase 02 가 지운다.

### 9. 옆 패널을 설명하는 코드 주석(rule-53)

`handoff-list.tsx` 머리 주석, `use-conversation-handoffs.tsx` 머리 주석과 진입 주석, `browser-screen.tsx` 의 `onTabs`, `onReopen`, `conversationId`, `onGivenBack` 설명을 카드 자리 화면으로 고친다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:node
cd web && pnpm test:browser handoff-card.spec.ts todo-panel.spec.ts activity-panel.spec.ts
cd web && pnpm test:browser login-card.spec.ts browser-card
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/handoff-screen.tsx` | 신규(`handoff-browser.tsx` 를 옮겨 고침) |
| `web/src/components/chat/handoff-browser.tsx` | 삭제 |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `web/src/components/chat/handoff-list.tsx` | 수정 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/components/chat/todo-entry-focus.ts` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/app/globals.css` | 수정 |
| `web/test/browser/handoff-card.spec.ts` | 수정 |
| `web/test/browser/todo-panel.spec.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 (맡긴 일 카드 안 넘기기 화면) |
| `web/src/components/chat/use-todo-panel-control.ts` | 수정 (진입 대상 모양) |
| `web/src/components/browser/browser-screen.tsx` | 수정 (주석) |
