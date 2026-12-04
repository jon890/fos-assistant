# Phase 01. 큰 얼굴의 모습과 지금 하는 일의 글

**Execution profile**: standard

## 목표

큰 얼굴이 답 자리 보임과 상관없이 답의 상태로 움직이게 하고, 작업 과정 알약의 문장과 대상을 순수 함수 하나로 옮겨 위 막대 한 줄이 같은 글을 쓸 수 있게 한다.

**범위 외**: 위 막대와 머리 줄 배치, 지금 하는 일 줄 부품, 새 대화 캐릭터(phase 02). 이 phase 로 깨지는 `agent-avatar-motion.spec.ts` 의 눈 깜박임 단언은 브라우저 테스트를 마지막 phase 에서 돌리므로 phase 02 가 함께 고친다.

## 컨텍스트

**요구사항**: REQ2, REQ4

**근거 문서**: `docs/features/chat/assistant-presence/spec.md`, `docs/features/chat/assistant-presence/design.md` 의 "큰 얼굴의 모습(PR1)", "이름 아래 한 줄(PR1)"

- `web/src/lib/jelly-mood.ts` 의 `faceLook({ live, answerVisible, needsAction })` 은 답 자리가 보이면 `idle`, `blink` 를 돌려준다. 스펙 DECISION6 으로 이 분기를 없앤다.
- `web/src/components/chat/use-jelly-face.ts` 는 `answerVisible` 상태를 갖고 `liveAvatar.onVisible` 로 받는다. `web/src/components/chat/waiting-indicator.tsx` 의 `useLiveAvatar` 가 `useInScrollView` 로 캐릭터와 `tail` 표지를 관찰해 알린다. 쓰는 곳이 사라지므로 관찰, `tail`, `web/src/components/chat/use-in-scroll-view.ts` 를 지운다(설계 DECISION6).
- 작업 과정 알약의 문장은 `web/src/components/chat/activity/activity-block.tsx` 의 `latestLabel`, `latestTarget` 계산이다. 이것을 `web/src/components/chat/activity/activity-summary.ts` 의 `runningLine(state)` 로 옮긴다. 이 파일은 Node 테스트가 직접 읽으므로 상대 경로와 `.ts` 확장자로 가져온다(rule-59). `activityLabel` 은 `./activity-state.ts`, `isReadableDetail` 은 `../../../lib/tool-label.ts` 다.
- 지금 `useJellyFace` 는 대화 에이전트 행(`currentAgent`)이 없으면 `live` 를 null 로 둔다. 큰 얼굴은 행이 없어도 `liveMood` 로 정한다(설계 "실패와 일관성"). 답 자리 캐릭터는 지금처럼 행이 있을 때만 둔다.

## 의도 메모

- `runningLine` 은 `ActivityState` 전체를 받아 도는 블록이 아니면(`endedAt !== null`) 의미가 없다. 호출자가 도는 동안에만 부른다. 끝난 상태에서 불러도 "준비하고 있어요" 를 돌려주지 않도록 `latest` 를 `endedAt === null` 일 때만 고른다.
- 큰 얼굴의 `live` 를 phase 02 의 지금 하는 일 줄도 쓰므로 `useJellyFace` 가 `live`(큰 얼굴용, 행과 무관)도 돌려준다.

## 작업 항목

### 1. `web/src/lib/jelly-mood.ts`

`faceLook` 의 인자에서 `answerVisible` 을 지운다. `live !== null` 이면 `{ mood: live, motion: "loop" }`, 아니면 지금 규칙(`needsAction` 이면 `waiting`, `loop`, 아니면 `STILL_FACE`)이다. 주석을 assistant-presence 스펙 DECISION6 으로 고친다.

### 2. `web/src/components/chat/activity/activity-summary.ts`

`runningLine(state: ActivityState): { label: string; target: string | null }` 을 더한다. `state.endedAt === null` 일 때 `items.findLast(item => item.state === "running" || item.kind === "interim")` 를 `latest` 로 고르고, 라벨은 `interim` 이면 `"비서 안내: "` 를 앞에 붙인 `activityLabel(latest)`, 없으면 `"준비하고 있어요"` 다. 대상은 `latest.kind === "tool" && latest.detail && isReadableDetail(latest.name)` 일 때 `latest.detail` 이다.

### 3. `web/src/components/chat/activity/activity-block.tsx`

`latestLabel`, `latestTarget` 을 `runningLine(props.state)` 로 바꾼다(도는 live 블록일 때만). `RunningLine` 에 넘기는 `latest` 항목은 그대로 둔다.

### 4. `web/src/components/chat/use-jelly-face.ts`, `web/src/components/chat/waiting-indicator.tsx`, `web/src/components/chat/message-list.tsx`

`useJellyFace` 에서 `answerVisible` 상태를 지우고, 큰 얼굴은 `liveMood({ sending, activity })` 로, 답 자리 캐릭터는 `currentAgent` 가 있을 때만 같은 값으로 둔다. 돌려주는 값에 `live`(큰 얼굴용)를 더한다. `LiveAvatar` 에서 `onVisible` 을 지우고 `useLiveAvatar(live)` 는 `avatar` 만 돌려준다. `MessageList` 의 `live.tail` 과 `scrollRef` 인자를 지운다. `use-in-scroll-view.ts` 를 지운다.

### 5. 이 phase 를 검증하는 `web/test/unit/jelly-mood.test.ts`, `web/test/unit/running-line.test.ts`

`jelly-mood.test.ts` 의 `faceLook` 단언에서 `answerVisible` 을 지우고, 답이 돌면 늘 그 상태와 `loop` 인지(확인할 일 유무와 상관없이) 본다.
새 `running-line.test.ts` 는 검색 도구가 도는 상태(대상이 검색어), 비서 안내가 마지막인 상태("비서 안내: " 머리말), 첫 사건 전 빈 상태("준비하고 있어요"), 읽을 수 없는 도구의 `detail` 은 대상이 null 인지 본다.

## 검증

```bash
cd web && node --test test/unit/jelly-mood.test.ts test/unit/running-line.test.ts test/unit/activity-state.test.ts
cd web && pnpm typecheck && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/jelly-mood.ts` | 수정 |
| `web/src/components/chat/activity/activity-summary.ts` | 수정 |
| `web/src/components/chat/activity/activity-block.tsx` | 수정 |
| `web/src/components/chat/use-jelly-face.ts` | 수정 |
| `web/src/components/chat/waiting-indicator.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/use-in-scroll-view.ts` | 삭제 |
| `web/eslint.config.mjs` | 수정 (`activity-summary.ts` 를 Node 테스트가 읽는 파일 목록에 더한다, rule-59) |
| `web/test/unit/jelly-mood.test.ts` | 수정 |
| `web/test/unit/running-line.test.ts` | 신규 |
| `web/test/unit/activity-state.test.ts` | 수정 (바뀌지 않으면 그대로 둔다) |
