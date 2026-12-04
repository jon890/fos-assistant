# Phase 02. 큰 비서, 이름 아래 한 줄, 새 대화 캐릭터와 문서 개정

**Execution profile**: standard

## 목표

기본 대화의 휴대폰 위 막대와 넓은 화면 머리 줄 가운데에 44px 비서, 이름, 이름 아래 한 줄을 두고, 한 줄은 브라우저 상태 줄, 지금 하는 일, 맡긴 일 한 줄 가운데 하나를 고른다. 새 대화 화면 인사 위에 96px 캐릭터를 두고 바뀐 규칙을 다른 기능 문서에 개정 줄로 남긴다.

**범위 외**: 원 배지 없애기(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ8

**근거 문서**: `docs/features/chat/assistant-presence/spec.md`, `docs/features/chat/assistant-presence/design.md` 의 "가운데 묶음(PR1)", "묶음을 보일지(PR1)", "이름 아래 한 줄(PR1)", "새 대화 캐릭터(PR1)", "다른 기능의 규칙 변경"

- 휴대폰 위 막대는 `web/src/components/shell/mobile-top-bar.tsx` 의 `MobileTopBar` 이고 화면 틀 `web/src/components/shell/app-shell.tsx` 가 `face` 조건(대화 경로이고 보관함 대화가 아님)과 `faceLook` 을 넘긴다. 대화 화면은 `web/src/components/shell/chat-chrome.tsx` 의 `TopBarSlot`(`subtitle`, `actions`, `status`) 포털로 줄과 단추를 넣는다.
- 넓은 화면 머리 줄은 `web/src/components/chat/conversation-header.tsx` 이고 기본 대화(`room`)면 왼쪽에 `AssistantFace` 와 이름, 상태 줄을 둔다.
- 브라우저 상태 줄은 `web/src/components/chat/use-browser-cards.tsx` 의 `status`(`data-status-line` 단추), 맡긴 일 한 줄은 `web/src/components/chat/use-conversation-todo.tsx` 의 `progress`(`task-progress` 단추)다.
- `web/src/components/chat/conversation-session-view.tsx` 는 395줄이고 웹 파일 길이 상한은 400줄이다(`scripts/checks/check-file-length.mjs`). 한 줄 고르기와 포털은 새 파일로 뺀다. `web/src/components/chat/message-list.tsx` 도 400줄이라 스크롤 입구는 phase 01 에서 비운 줄 안에서 더하고 넘치면 작은 훅 파일로 뺀다.

- 새 대화 화면의 인사는 `web/src/components/chat/start-screen.tsx` 의 `StartScreenHeader` 다. 이미 `agents`, `loading`, `agentsError` 를 받는다. 지은 이름은 `web/src/lib/agent.ts` 의 `assistantNameOf(agents)`, 기본 비서는 `primaryCode(agents)` 로 안다.
- 젤리는 `web/src/components/agent/agent-jelly.tsx` 의 `AgentJelly`(`mood`, `motion`, `className`)다. 움직임 줄이기와 `aria-hidden` 은 그 부품이 갖는다.
- 키보드 표지는 `web/src/components/shell/use-keyboard-viewport.ts` 가 `html[data-keyboard="open"]` 으로 둔다. 숨김 CSS 는 `web/src/app/globals.css` 에 둔다.

## 의도 메모

- 위 막대 가운데 묶음은 화면 틀이 늘 그리고 모습과 보임만 받는다(설계 DECISION7). 대화 화면이 포털로 얼굴을 넣지 않는다.
- 좌우 3rem 칸의 grid 로 가운데를 맞춘다(설계 DECISION2). `absolute` 가운데와 `1fr auto 1fr` 은 버렸다.
- 기존 test id `top-bar-title`, `assistant-face`, `header-assistant-face`, `header-assistant-name` 은 그대로 쓴다. 머리 줄 가운데 칸은 `header-presence`, 위 막대 가운데 묶음은 `top-bar-presence`, 지금 하는 일 줄은 `live-line` 이다. `conversation-status` 는 없앤다.

- 목록을 읽는 동안 같은 높이의 빈 자리를 잡아 목록이 늦게 와도 인사와 입력창이 밀리지 않게 한다(rule-69). 읽기 실패나 기본 비서가 없으면 자리를 지우고 지금 안내를 보인다.
- 숨김은 CSS 두 개(`html[data-keyboard="open"]`, `@media (max-height: 30rem)`)로만 한다(설계 DECISION8). React 상태를 쓰지 않아 입력창이 다시 그려지지 않는다.

## 작업 항목

### 1. 새 `web/src/components/shell/assistant-presence.tsx`

`AssistantPresence({ look, title, line, faceTestId, titleTestId, "data-testid" })` 세로 묶음. 44px `AssistantFace`(`className="size-11"`), `title` 이 있으면 `text-sm leading-5 font-medium truncate` 제목 줄, 늘 높이 16px(`h-4 text-xs leading-4`)를 잡는 한 줄 자리(`line` 노드, 가운데 정렬). 묶음은 `min-w-0 items-center`. `aria-live` 를 달지 않는다.
`web/src/components/shell/assistant-face.tsx` 는 안의 젤리를 `size-full` 로 그리고 바깥 크기를 `className` 이 정한다. 기본 `size-7` 는 그대로다.

### 2. `web/src/components/shell/chat-chrome.tsx`

`ShellPresence = "pending" | "shown" | "start"` 와 `setPresence`, `useShellPresence(presence)`(`useLayoutEffect`, 정리 때 `pending`)를 더한다. `status` slot 을 지운다.

### 3. `web/src/components/shell/app-shell.tsx`, `web/src/components/shell/mobile-top-bar.tsx`

화면 틀이 `presence` 상태(처음 `pending`)를 갖고 `chrome` 에 `setPresence` 를 넣는다. `MobileTopBar` 는 `face` 가 참이고 `presence !== "start"` 면 `h-22` 세 칸 grid(`grid-cols-[3rem_minmax(0,1fr)_3rem]`)로 그리고, `presence === "shown"` 일 때만 가운데에 `AssistantPresence`(제목 `title ?? appName`, 얼굴 `assistant-face`, 제목 `top-bar-title`, 한 줄 자리는 `subtitle` slot ref)를 둔다. `face` 가 참이고 `start` 면 56px 한 줄에 오른쪽 단추 자리만 둔다. 그 밖(보관함 대화, 대화 밖 화면)은 지금 한 줄 그대로다. 제목을 숨기던 `group-has-[[data-status-line]]` 를 지운다.

### 4. 새 `web/src/components/chat/live-line.tsx`

`LiveLine({ state, onClick })` 단추(`data-testid="live-line"`)는 `runningLine(state)` 의 `label` 과 `target` 을 한 칸 띄워 한 줄 말줄임으로 그린다. 걸린 시간은 없다.
`useRoomChrome({ notFound, settling, startScreen, room, todo, live, activity, conversationId })` 훅을 같은 파일에 둔다. 묶음 보임은 조건 없이 `notFound ? "shown" : settling ? "pending" : startScreen ? "start" : "shown"` 이다(대화 줄이 오기 전에도 빈 대화면 `start` 라 얼굴이 보였다 사라지지 않는다). 한 줄은 기본 대화에서만 `todo.status ?? (live && activity ? <LiveLine/> : null) ?? todo.progress` 다. `RoomTopBar({ line, entry })` 가 `TopBarSlot` 의 `subtitle`, `actions` 에 넣는다. 지금 하는 일 줄을 누르면 그 대화의 `[data-testid="message-scroll"][data-conversation-id]` 안에서 `[data-live-answer], [data-testid="pending-assistant"]` 를 찾아 `scrollIntoView({ block: "end" })` 한다. ref 를 그리는 동안 넘기면 React lint(`Cannot access refs during render`)가 막으므로 DOM 찾기를 쓴다.

### 5. `web/src/components/chat/conversation-session-view.tsx`, `web/src/components/chat/conversation-header.tsx`

대화 화면은 `useRoomChrome` 을 부르고 `TopBarSlot` 세 줄을 `RoomTopBar` 로 바꾼다. 파일은 400줄을 넘지 않는다. 머리 줄은 `room` 이면 세 칸 grid 의 가운데 칸(`header-presence`)에 `presence === "shown"` 일 때만 `AssistantPresence`(제목 `assistantName`, 얼굴 `header-assistant-face`, 제목 `header-assistant-name`, 한 줄 `line`)를 두고 오른쪽 칸에 `entry` 를 둔다. 높이는 `presence !== "start"` 일 때만 묶음 80px 에 `pb-3` 를 더한 `h-23` 으로 고정하고, 새 대화 화면은 지금 높이다. 왼쪽 얼굴을 지운다. 기본 대화가 아닌 대화(`AgentHeader`)는 지금 그대로다.

### 6. `web/src/components/chat/message-bubble.tsx`

흐르는 답 줄(`MessageBubble` 의 `streaming`)에 `data-live-answer` 를 단다. 첫 글 전의 `pending-assistant` 줄은 test id 로 찾는다. `MessageList` 와 그 속성 타입은 바꾸지 않는다.

### 7. 이 phase 를 검증하는 새 `web/test/browser/assistant-presence.spec.ts` 와 기존 브라우저 테스트

새 사용자 도우미(`signInAsNewPerson`, `saveName`)는 `agent-avatar-name.spec.ts` 에서 `web/test/browser/new-person.ts` 로 옮겨 두 spec 이 함께 쓴다. 지금 하는 일 줄은 위 막대와 머리 줄 두 곳에 그려지므로 `filter({ visible: true })` 로 본다. 새 spec 은 360px 와 1280px 에서 "토리" 사용자의 가운데 묶음(얼굴 44px, 제목, 가로 가운데 차이 1px 안), 이름 짓기 전(휴대폰 앱 이름, 넓은 화면 제목 없음), 가짜 Hermes 검색 도구가 도는 동안 한 줄이 알약과 같은 문장과 대상이고 걸린 시간이 없는지, 위로 스크롤한 뒤 누르면 도는 답 줄 끝이 보이는지, 답이 끝나면 줄이 사라지는지, 위 막대와 머리 줄 높이가 한 줄 유무와 상관없이 같은지, 브라우저 도구 동안 큰 얼굴과 답 자리 캐릭터가 모두 `browser`, `loop` 인지, 캐릭터가 `aria-hidden` 이고 한 줄 조상에 `aria-live` 가 없는지 본다.
기존 단언을 새 규칙에 맞춘다. `agent-avatar-motion.spec.ts`(답 자리가 보이면 눈만 깜박인다, 새 대화 화면에서 위 막대 얼굴을 본뜨는 "여섯 상태" 사진은 인사 위 캐릭터 `start-assistant` 를 본뜬다), `browser-card.spec.ts`(상태 줄이 보이면 제목이 숨는다), `warm-chat-screen.spec.ts`(얼굴이 제목 왼쪽), `agent-team-room.spec.ts`, `agent-avatar-name.spec.ts`, `conversation-header.spec.ts`, `shell.spec.ts`, `composer-start-agent.spec.ts`(`conversation-status`, 위 막대 제목 자리).


### 8. `web/src/components/chat/start-screen.tsx`, `web/src/app/globals.css`

읽는 중 빈 자리와 이름 줄은 이름 유무와 상관없이 같은 높이(캐릭터 96px 와 이름 줄 24px)를 잡는다. 그래야 목록이 늦게 와도, 이름을 지은 사용자와 짓지 않은 사용자 모두 입력창이 밀리지 않는다.

`StartScreenHeader` 의 `h1` 앞에 `data-testid="start-assistant"` 묶음(`data-start-assistant` 표지)을 둔다. 목록을 읽었고 실패하지 않았고 기본 비서가 있으면 96px(`size-24`) `AgentJelly`(`idle`, `blink`)와 지은 이름(`start-assistant-name`, 없으면 그리지 않음)을 그리고, 읽는 중이면 같은 높이의 빈 자리만 둔다. 실패나 기본 비서 없음이면 묶음을 그리지 않는다. `globals.css` 에 `html[data-keyboard="open"] [data-start-assistant]` 와 `@media (max-height: 30rem)` 숨김을 더한다.

### 9. 문서 개정

설계 "다른 기능의 규칙 변경" 표의 PR1 줄을 고친다. 에이전트 아바타 스펙(REQ2, REQ6, DECISION5, DECISION13, DECISION20)과 설계("얼굴의 모습(PR2)", "화면 자리(PR2)", DECISION7), 따뜻한 동반자 스펙(REQ9, DECISION23), 대화로 하는 서비스 연결 스펙(REQ10, DECISION48)의 맨 위 `고침:` 줄, 따뜻한 동반자 README 와 에이전트 아바타 README 의 위 막대 문단, `web/docs/code-architecture.md` 의 화면 틀 그림과 위 막대 문단, 할 일 화면 설계의 "옆 패널 지우기(PR2)" 개정 줄, 이 기능 README 의 상태와 지금 동작이다. README `상태:` 줄을 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

### 10. 새 대화 화면을 검증하는 `web/test/browser/assistant-presence.spec.ts` 사례

메시지 없는 "토리" 사용자의 360px, 1280px 새 대화 화면에 96px 캐릭터(`blink`)와 "토리" 가 있고 위 막대와 머리 줄 가운데에 얼굴이 없는지, 이름을 짓지 않으면 캐릭터만 있는지, 첫 메시지 뒤 큰 캐릭터가 없고 위 막대 묶음이 있는지, `data-keyboard="open"` 에서 캐릭터가 숨고 입력창이 보이는 영역 안에 있는지, 움직임 줄이기에서 큰 얼굴과 새 대화 캐릭터의 `animation-name` 이 모두 `none` 인지 본다. `warm-chat-screen.spec.ts`, `composer-start-agent.spec.ts` 의 빈 기본 대화 위 막대 단언을 새 대화 화면 규칙에 맞춘다.

## 검증

```bash
cd web && node --test test/unit/jelly-mood.test.ts test/unit/running-line.test.ts test/unit/activity-state.test.ts
cd web && pnpm typecheck && pnpm lint
cd web && pnpm test:browser test/browser/assistant-presence.spec.ts test/browser/agent-avatar-motion.spec.ts test/browser/agent-avatar-name.spec.ts test/browser/agent-team-room.spec.ts test/browser/browser-card.spec.ts test/browser/warm-chat-screen.spec.ts test/browser/conversation-header.spec.ts test/browser/shell.spec.ts test/browser/composer-start-agent.spec.ts test/browser/start-screen.spec.ts
node scripts/docs/move-features.ts --check
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/assistant-presence.tsx` | 신규 |
| `web/src/components/shell/assistant-face.tsx` | 수정 |
| `web/src/components/shell/chat-chrome.tsx` | 수정 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/chat/live-line.tsx` | 신규 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/test/browser/assistant-presence.spec.ts` | 신규 |
| `web/test/browser/new-person.ts` | 신규 (새 사용자로 들어오기, 이름 저장, 대본 보내기 도우미를 `agent-avatar-name.spec.ts` 에서 옮긴다) |
| `web/test/browser/agent-avatar-motion.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/warm-chat-screen.spec.ts` | 수정 |
| `web/test/browser/agent-team-room.spec.ts` | 수정 |
| `web/test/browser/agent-avatar-name.spec.ts` | 수정 |
| `web/test/browser/conversation-header.spec.ts` | 수정 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/composer-start-agent.spec.ts` | 수정 |
| `web/src/components/chat/start-screen.tsx` | 수정 |
| `web/src/app/globals.css` | 수정 |
| `docs/features/chat/agent-avatar/spec.md` | 수정 |
| `docs/features/chat/agent-avatar/design.md` | 수정 |
| `docs/features/chat/agent-avatar/README.md` | 수정 |
| `docs/features/chat/warm-companion/spec.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/connectors/chat-service-connection/spec.md` | 수정 |
| `docs/features/chat/todo-screen/design.md` | 수정 |
| `docs/features/chat/assistant-presence/README.md` | 수정 |
| `docs/features/chat/assistant-presence/design.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/**/README.md` | 신규/수정 |
| `web/test/browser/start-screen.spec.ts` | 수정 (바뀌지 않으면 그대로 둔다) |
