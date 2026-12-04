# Phase 02. 답 자리의 비서 캐릭터

**Execution profile**: standard

## 목표

기본 비서 대화의 답 자리에서 기다림 점 대신 생각 중 캐릭터를, 도는 작업 과정 알약 앞에 지금 상태의 캐릭터를 둔다. 답 자리 캐릭터가 스크롤 상자 안에 보이는지 대화 화면에 알린다.

**범위 외**: 위 막대와 넓은 화면 머리 줄 얼굴(phase 03), 다른 에이전트 대화의 캐릭터(PR3, 설계 DECISION9).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ8

**근거 문서**: `docs/features/chat/agent-avatar/spec.md`, `docs/features/chat/agent-avatar/design.md` 의 "화면 자리(PR2)", "얼굴의 모습(PR2)"

- 기다림 점은 `web/src/components/chat/waiting-indicator.tsx` 가 그리고, `web/src/components/chat/message-list.tsx` 가 `waiting` 일 때 "pending-assistant" 줄에 넣는다. live 작업 과정 블록(`liveActivityBlock`)은 같은 파일이 만들어 기다림 줄이나 흘러나오는 답 줄(`liveActivity`)에 넣는다.
- `web/src/components/chat/activity/activity-block.tsx` 의 live 모드는 도는 동안(`running`) 청록 알약 한 줄이다. 알약 안 종류 아이콘(`activity-signal`)과 글은 그대로 둔다.
- 대화 화면 `web/src/components/chat/conversation-session-view.tsx` 가 `sending`, `activity`, `currentAgent?.primary` 를 갖는다. 캐릭터는 `currentAgent?.primary` 가 참일 때만이다.
- phase 01 의 `AgentJelly`, `liveMood` 를 쓴다.

## 의도 메모

- 캐릭터 부품은 상태가 바뀌어도 같은 요소를 유지한다(속성만 바뀜). 알약과 기다림 줄의 key 를 상태에 묶지 않는다(rule-69).
- 보이는지 판정은 `IntersectionObserver(root: scrollRef.current, threshold: 0)` 다. 스크롤 사건마다 위치를 재지 않는다. `IntersectionObserver` 가 없으면 보이는 것으로 알린다(설계 "실패와 일관성").
- 캐릭터 요소가 사라지면(답이 끝나거나 글만 흐르는 답) 보이지 않음(false)을 알린다(설계 DECISION7).

## 작업 항목

### 1. `web/src/components/chat/waiting-indicator.tsx` 수정

선택 속성 `avatar?: ReactNode` 를 받는다. 있으면 점 셋 자리에 그것을 두고 점은 그리지 않는다. 움직임 줄이기에서 글이 보이는 지금 규칙(`motion-reduce:inline`)은 그대로라 캐릭터 옆에 글이 함께 보인다.

### 2. `web/src/components/chat/activity/activity-block.tsx` 수정

live 모드 속성에 `avatar?: ReactNode` 를 더한다. 도는 동안(`running`)이고 `avatar` 가 있으면 토글 단추를 `flex items-center gap-2` 줄로 감싸 왼쪽에 `avatar` 를 둔다. 끝나면 그리지 않는다.

### 3. `web/src/components/chat/message-list.tsx` 수정

- 새 속성 `liveMood?: JellyMood | null`(없거나 null 이면 지금 그대로)과 `onLiveAvatarVisible?(visible: boolean): void`.
- `liveMood` 가 있으면 `<AgentJelly data-testid="live-avatar" mood={liveMood} motion="loop" className="size-7" />` 을 감싼 `span` 에 관찰용 ref 를 달아 기다림 표시와 live 작업 과정 블록에 넘긴다.
- 관찰 hook 은 새 파일 `web/src/components/chat/use-in-scroll-view.ts` 의 `useInScrollView(scrollRef, onChange)` 로 두고 콜백 ref 를 돌려준다. 요소가 붙으면 관찰을 시작하고, 떨어지면 false 를 알린다.
- `message-list.tsx` 는 rule-44 의 파일 길이 상한 안에 있는지 `node scripts/checks/check-file-length.mjs` 로 확인한다.

### 4. 답 자리 캐릭터 훅

캐릭터 노드와 대화 끝 표지 노드는 새 파일 `web/src/components/chat/live-avatar.tsx` 의 `useLiveAvatar(scrollRef, mood, onVisible)` 가 만든다. 캐릭터가 있으면 캐릭터가, 없으면(글만 흐르는 답) 대화 끝 표지가 보이는지로 답 자리 보임을 알린다(설계 DECISION7). `message-list.tsx` 는 파일 길이 상한(400줄) 안에 있어야 해서 이 훅으로 뺀다. 대화 화면이 `liveMood` 를 넘기는 일은 phase 03 이 얼굴과 함께 한다.

### 5. `web/test/browser/agent-avatar-motion.spec.ts` 신규(REQ4, REQ5, REQ8 부분)

`web/test/browser/activity-progress.spec.ts` 의 `script` 와 `SCRIPT_PAUSE_EVENT` 꼴을 따른다. 움직임을 보는 검사는 `test.use({ reducedMotion: "no-preference" })` 를 둔 describe 안에 둔다. 휴대폰은 360px.
- REQ4: 첫 사건 전 멈춤을 둔 스크립트로 보내면 "pending-assistant" 안 `live-avatar` 가 `data-mood="thinking"` 이고 `waiting-indicator` 안에 점(`.animate-pulse`)이 없다.
- REQ5: `web_search` 시작 뒤 멈춤 → `tool`, 끝나고 `browser_page_read` 시작 뒤 멈춤 → `browser`, 끝나고 `clarify` 시작 뒤 멈춤 → `waiting`, 끝나고 멈춤 → `thinking`. 답이 끝나면 `live-avatar` 가 0개이고 접힌 작업 과정 줄만 남는다.
- REQ8(답 자리): 움직임 줄이기(`reducedMotion: "reduce"`)에서 기다리는 동안 `live-avatar` 와 "답을 준비하고 있어요" 글이 함께 보이고, 캐릭터 요소들의 `animation-name` 이 모두 `none` 이고, 캐릭터가 `aria-hidden="true"` 다.
- 실패 사례: 다른 에이전트 대화는 PR3 까지 그대로라 이 phase 의 브라우저 검사 대상이 아니다. 대신 `liveMood` 를 넘기지 않으면 점이 그대로인 것을 기존 `web/test/browser/flow-progress.spec.ts` 의 `activity-signal` 검사가 계속 통과하는지로 본다.

## 검증

```bash
cd web && pnpm test:browser agent-avatar-motion.spec.ts flow-progress.spec.ts activity-progress.spec.ts
cd web && node --test test/unit/jelly-mood.test.ts
cd web && pnpm lint && pnpm typecheck && pnpm format:check
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/waiting-indicator.tsx` | 수정 |
| `web/src/components/chat/activity/activity-block.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/use-in-scroll-view.ts` | 신규 |
| `web/src/components/chat/live-avatar.tsx` | 신규 |
| `web/src/components/chat/message-list-types.ts` | 수정 |
| `web/test/browser/agent-avatar-motion.spec.ts` | 신규 |
