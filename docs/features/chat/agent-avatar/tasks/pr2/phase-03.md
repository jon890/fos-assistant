# Phase 03. 위 막대와 넓은 화면 머리 줄의 비서 얼굴

**Execution profile**: standard

## 목표

위 막대 얼굴과 넓은 화면 머리 줄 얼굴을 같은 젤리 캐릭터로 바꾸고, 답의 상태와 답 자리가 보이는지, 확인할 일로 모습을 고른다. 브라우저 상태 줄이 보이는 동안에도 얼굴이 남는다. 바뀐 화면 규칙을 문서에 옮긴다.

**범위 외**: 전문 에이전트 캐릭터(PR3).

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8

**근거 문서**: `docs/features/chat/agent-avatar/spec.md`, `docs/features/chat/agent-avatar/design.md` 의 "얼굴의 모습(PR2)", "화면 자리(PR2)", "다른 기능의 규칙 변경"

- 화면 틀: `web/src/components/shell/app-shell.tsx` 가 `ChatChromeProvider` 값(`setPurpose`, `slots`)을 만들고 `MobileTopBar` 에 `face` 불리언을 준다. `web/src/components/shell/chat-chrome.tsx` 의 `useShellChatPurpose` 가 대화 화면에서 틀로 값을 올리는 꼴이다.
- `web/src/components/shell/mobile-top-bar.tsx` 는 얼굴과 제목을 한 `span` 에 묶어 `group-has-[[data-status-line]]/top:hidden` 으로 함께 숨긴다. 얼굴을 그 묶음 밖으로 뺀다(스펙 DECISION20).
- `web/src/components/shell/assistant-face.tsx` 가 살구빛 동그라미를 그린다. `look?: FaceLook` 을 받아 `AgentJelly`(`className="size-7"`)를 그리게 바꾼다. `data-testid="assistant-face"` 는 유지하고 `data-mood`, `data-motion` 은 안쪽 SVG 가 갖는다.
- 넓은 화면 머리 줄: `web/src/components/chat/conversation-header.tsx` 의 `room` 갈래. 얼굴은 `data-testid="header-assistant-face"` 로 두어 위 막대 얼굴과 구분한다(넓은 화면 검사 `warm-chat-screen.spec.ts` 는 `assistant-face` 가 숨는 것을 본다).
- 확인할 일: `web/src/lib/todo.ts` 의 `progressLine` 이 `needing.length + loose` 로 센다. 그 셈을 `export function needsCount(counts: ProgressCounts): number` 로 꺼내 `progressLine` 이 쓰게 하고, `web/src/components/chat/use-conversation-todo.tsx` 가 `needsAction: boolean` 을 함께 돌려준다.
- phase 02 가 `conversation-session-view.tsx` 에 둔 답 자리 보임 상태를 쓴다.

## 의도 메모

- 화면 틀이 얼굴을 늘 그리고 모습만 받는다(설계 DECISION6). 포털로 얼굴을 넣지 않는다.
- `useShellFace` 의 effect 의존성은 `look.mood` 와 `look.motion` 원시값이다. 객체 자체에 묶으면 그릴 때마다 틀이 다시 그려진다.
- 기본 대화(목적 `ROOM`)만 알린다. 대화 화면이 사라지면 `STILL_FACE` 로 되돌린다.

## 작업 항목

### 1. `web/src/components/shell/chat-chrome.tsx` 수정

`ChatChrome` 에 `setFace: Dispatch<SetStateAction<FaceLook>>` 를 더하고 `export function useShellFace(look: FaceLook | null)` 를 둔다. null 이면 알리지 않는다.

### 2. `web/src/components/shell/app-shell.tsx`, `mobile-top-bar.tsx`, `assistant-face.tsx` 수정

틀이 `useState<FaceLook>(STILL_FACE)` 를 두고 문맥 값에 `setFace` 를 넣는다. `MobileTopBar` 는 `faceLook` 속성을 받아 `AssistantFace` 에 넘기고, 얼굴을 숨김 묶음 밖에 둔다. 제목만 상태 줄이 있으면 숨는다.

### 3. `web/src/lib/todo.ts`, `web/src/components/chat/use-conversation-todo.tsx` 수정

`needsCount` 를 꺼내고 `useConversationTodo` 가 `needsAction` 을 돌려준다. `web/test/unit/todo.test.ts` 에 `needsCount` 사례(카드 확인 필요 1, 느슨한 것 2, 없음 0)를 더한다.

### 4. `web/src/components/chat/conversation-session-view.tsx`, `conversation-header.tsx` 수정

`const live = currentAgent?.primary ? liveMood({ sending, activity }) : null` 을 `MessageList` 에 `liveMood` 로 넘기고 `onLiveAvatarVisible` 로 받은 값을 `useState` 로 둔다. `const look = room ? faceLook({ live, answerVisible, needsAction: todo.needsAction }) : null` 을 만들고 `useShellFace(look)` 를 부른다. `ConversationHeader` 는 `face?: FaceLook` 을 받아 `room` 이면 왼쪽에 `<AssistantFace look={face} data-testid="header-assistant-face" />` 를 두고 그 옆 열에 이름과 상태 줄, 맡긴 일 한 줄이 온다. 이름만 상태 줄이 있으면 숨는다.

### 5. 기존 브라우저 테스트 수정

- `web/test/browser/browser-card.spec.ts`: 휴대폰에서 상태 줄이 보이는 동안 `assistant-face` 가 숨는다는 단언을 보인다는 단언으로 바꾸고 주석을 스펙 DECISION20 으로 고친다.
- `web/test/browser/shell.spec.ts`, `warm-chat-screen.spec.ts`, `agent-team-room.spec.ts`, `composer-start-agent.spec.ts` 의 `assistant-face` 단언이 그대로 맞는지 돌려 확인한다.

### 6. `web/test/browser/agent-avatar-motion.spec.ts` 수정(REQ6, REQ7, REQ8 부분)

- REQ6: 답이 도는 동안(멈춤 사건) 360px 위 막대 얼굴이 `data-motion="blink"`, `data-mood="idle"` 이다. 이 대화에 이전 답을 여러 개 쌓아 둔 뒤 메시지 스크롤 상자를 맨 위로 올리면 얼굴이 답 자리의 `data-mood` 와 같은 값의 `loop` 가 된다. 답이 끝나고 확인할 일이 없으면 `idle`/`still` 이다. 넓은 화면 머리 줄 얼굴(`header-assistant-face`)도 같은 순서로 본다. 브라우저 상태 줄은 `browser-card.spec.ts` 의 상태 줄 준비를 따라 띄우고 그동안 얼굴이 보이는지 본다. 확인할 일이 있으면 `waiting`/`loop` 인 것은 묻는 카드가 남는 스크립트(`web/test/browser/ask-card.spec.ts` 의 준비)로 본다.
- REQ7: 360px 라이트와 다크에서 위 막대 얼굴 SVG 를 `page.evaluate` 로 여섯 번 복제해 `data-mood` 를 여섯 상태로, `data-motion="still"` 로 바꾼 줄을 만들고, 28px 줄과 20px 줄에 `filter: grayscale(1)` 을 씌워 `testInfo.attach` 로 스크린샷을 남긴다. 이 검사는 운영 코드에 테스트 전용 경로를 두지 않는다(rule-62).
- REQ8(얼굴): 움직임 줄이기에서 위 막대 얼굴 안 요소의 `animation-name` 이 모두 `none` 이고 `aria-hidden="true"` 다.

### 7. 문서

- `docs/features/chat/warm-companion/spec.md` 와 `docs/features/connectors/chat-service-connection/spec.md` 머리의 고침 줄: 얼굴 그림이 비서 젤리 캐릭터이고 브라우저 상태 줄이 보이는 동안에도 얼굴이 남는다(agent-avatar 스펙 DECISION19, DECISION20). 넓은 화면 머리 줄의 얼굴(DECISION13)을 PR1 의 고침 줄에 더한다.
- `docs/features/chat/warm-companion/README.md` 위 막대 문단, `web/docs/code-architecture.md` 의 위 막대 문단과 색 표(젤리 토큰).
- `docs/features/chat/agent-avatar/README.md` 에 "비서 캐릭터" 절을 더하고 `상태:` 줄은 "일부 구현" 그대로 둔다(PR3 남음).

## 검증

```bash
cd web && node --test test/unit/jelly-mood.test.ts test/unit/todo.test.ts test/unit/open-ask-cards.test.ts test/unit/design-tokens.test.ts
cd web && pnpm lint && pnpm typecheck && pnpm format:check
cd web && pnpm test:browser agent-avatar-motion.spec.ts browser-card.spec.ts warm-chat-screen.spec.ts shell.spec.ts agent-team-room.spec.ts composer-start-agent.spec.ts flow-progress.spec.ts activity-progress.spec.ts
node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/chat-chrome.tsx` | 수정 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/shell/assistant-face.tsx` | 수정 |
| `web/src/lib/todo.ts` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 (답 자리 상태와 얼굴 모습) |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/test/unit/todo.test.ts` | 수정 |
| `web/test/browser/agent-avatar-motion.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `docs/features/chat/warm-companion/spec.md` | 수정 |
| `docs/features/connectors/chat-service-connection/spec.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
| `docs/features/chat/agent-avatar/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
