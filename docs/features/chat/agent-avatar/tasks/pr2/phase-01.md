# Phase 01. 젤리 캐릭터 부품과 상태 판정

**Execution profile**: standard

## 목표

비서 젤리 캐릭터 부품(`AgentJelly`)과 그 색과 움직임(`globals.css`), 상태를 고르는 순수 함수(`liveMood`, `faceLook`)를 만든다. 다음 phase 가 화면 자리에 붙인다.

**범위 외**: 화면 자리에 붙이는 일(phase 02, 03), 전문 에이전트 색과 한 번 움직이고 멈추는 모습(PR3).

## 컨텍스트

**요구사항**: REQ5, REQ6, REQ7, REQ8

**근거 문서**: `docs/features/chat/agent-avatar/spec.md`, `docs/features/chat/agent-avatar/design.md` 의 "캐릭터 그림(PR2)", "상태 고르기(PR2)", "얼굴의 모습(PR2)"

- 그림은 사용자가 고른 말랑 젤리 시안이다. 몸 경로는 `M32 11 C46 11 54 27 54 40 C54 50 44 54 32 54 C20 54 10 50 10 40 C10 27 18 11 32 11 Z`, viewBox 는 `0 0 64 64` 다. 몸은 흰빛, 젤리 바탕, 짙은 젤리 세 점 방사 그라데이션(`cx 36% cy 30% r 78%`, 0 흰빛 0.95, 0.28 바탕, 1 짙은 색)으로 칠하고 윤곽선(얇은 선, 투명도 0.55), 윤기(`ellipse 23,20 rx6 ry3.4 rotate(-28)`, 흰빛 0.75), 볼 홍조(`ellipse 20,41` 과 `44,41`, rx3.5 ry2, 투명도 0.28), 바닥 그림자(`ellipse 32,57 rx18 ry3`, 잉크 0.14)를 둔다.
- 상태별 표정과 소품(좌표는 시안 그대로다):
  - idle: 눈 `circle 25,34 r3.2` 와 `39,34`(각각 흰 점 `+1,-1.1 r1.12`), 입 `M29 41 Q32 44 35 41`.
  - thinking: 눈을 `27,32`, `41,32` 로, 입은 `circle 33,42 r1.8` 선, 소품 생각 점 `46,11 r2.2`, `53,8 r2.6`, `60,5 r3`(차례로 깜박임).
  - tool: 눈 `25,36`, `39,36`, 입 `M29 43 L35 43`, 소품 돋보기 `circle 50,49 r6`(card 바탕 선) 과 손잡이 `M54.5 53.5 L60 59`(좌우로 훑음).
  - browser: 눈 `25,33`, `39,33` r2.8, 입 없음, 소품 화면 `rect 14,40 36x21 rx3`(card 바탕 선), 머리 선 `M14 45 L50 45`, 그 안에 잘린 글 줄들이 위로 흐른다(clipPath 는 `useId` 로 id 를 만든다).
  - waiting: 몸을 위로 늘린 기본 모양 `scale(.94,1.08)`(아래 가운데 기준), 눈 `25,32`, `39,32`, 입 `M28 40 Q32 44 36 40`, 소품 물음표 원 `circle 54,12 r8` 과 글자 `?`.
  - done: 웃는 눈 `M21 34 Q25 29 29 34`, `M35 34 Q39 29 43 34`, 입 `M26 40 Q32 47 38 40`, 소품 반짝임 별 `M54 3 L56 9 L62 11 L56 13 L54 19 L52 13 L46 11 L52 9 Z`(success 색).
  - failed: 몸을 녹아내린 기본 모양 `scale(1.1,.82)`, 눈 `25,37`, `39,37` r2.4, 입 `M27 45 Q30 42.5 32 45 Q34 47.5 37 45`, 소품 땀방울 `M52 16 Q56 23 52 26 Q48 23 52 16 Z`.
- 움직임(시안의 키프레임): 몸 출렁임(`jig`, 0.9s 와 느린 1.8s), 늘어남(`stretch` 1.6s), 눌렸다 뛰기(`squashhop` 1.4s), 녹음 출렁(`melt` 2.4s), 점 깜박임, 돋보기 훑기, 글 줄 흐르기, 물음표 들썩임, 반짝임, 눈 깜박임(4s 중 한 번). 상태별 몸 움직임: idle, thinking, browser 는 느린 출렁임, tool 은 빠른 출렁임, waiting 은 늘어남, done 은 눌렸다 뛰기, failed 는 녹음 출렁이다.
- 기존 패턴: 부품 안 꾸밈 SVG 는 `web/src/components/shell/assistant-face.tsx`, `globals.css` 의 화면 전용 애니메이션 절은 `.activity-shimmer-pill` 과 그 아래 `@media (prefers-reduced-motion: reduce)` 를 따른다.
- 색은 rule-56 을 따른다. 부품에 `#` 색을 적지 않고 `globals.css` 의 `:root` 와 `.dark` 에 `--jelly-fill`, `--jelly-deep`, `--jelly-ink`, `--jelly-shine`, `--jelly-blush`, `--jelly-drop` 를 둔다. 라이트 값은 시안의 비서 값(바탕 `#ffe6d6`, 짙은 `#f0a982`, 잉크 `#3a2e28`, 홍조 `#b4501f`, 땀방울 `#7fb3e0`), 다크는 바탕 `#4a2e20`, 짙은 `#2e1b12`, 잉크 `#f6ebe1`, 홍조 `#f2976a`, 땀방울 `#7fb3e0` 다. 소품 바탕은 `var(--card)`, 반짝임은 `var(--success)` 다. `web/test/unit/design-tokens.test.ts` 가 `:root` 와 `.dark` 의 토큰 짝을 보는지 먼저 읽고 맞춘다.
- `lib/tool-kind.ts` 의 `toolKind(name, connector)` 가 종류 번호(`clarify`, `browser`, `computer`)를 준다. 작업 과정 항목(`ActivityItem`)은 `web/src/components/chat/activity/activity-state.ts` 에 있고 도구 이름은 `shownToolName(item)` 이다. 새 모듈은 Node 테스트가 직접 부르므로 상대 import(`../../lib/tool-kind.ts` 꼴)만 쓴다(rule-59). `activity-state.ts` 는 타입만 `import type` 으로 가져온다.

## 의도 메모

- 상태마다 다른 부품을 만들지 않는다. 한 SVG 에 모두 그리고 `data-mood` 로 보일 것을 고른다(설계 DECISION5). 흑백 스크린샷이 속성만 바꿔 여섯 상태를 찍는다.
- 늘어난 몸과 녹아내린 몸은 애니메이션이 아닌 기본 transform 으로 둔다. 움직임 줄이기에서도 남아야 한다.
- 움직임 줄이기는 `@media (prefers-reduced-motion: reduce)` 에서 `.agent-jelly` 와 그 안 모든 요소의 `animation: none` 이다. JS 로 미디어 질의를 읽지 않는다.

## 작업 항목

### 1. `web/src/components/agent/agent-jelly.tsx` 신규

`export function AgentJelly({ mood, motion, className, "data-testid" })`. `mood: JellyMood`, `motion: JellyMotion` 은 `lib/jelly-mood.ts` 에서 가져온다. 루트 `<svg viewBox="0 0 64 64" aria-hidden="true" focusable="false" className={cn("agent-jelly shrink-0", className)} data-mood data-motion>`. 그림자, 몸 묶음(`g.jelly-body`), 표정 꼴(`.jelly-eyes`, `.jelly-eyes-happy`, `.jelly-mouth-smile` 등), 소품 묶음(`.jelly-prop-thinking` 부터 `.jelly-prop-failed`)을 모두 그린다. 그라데이션과 clipPath id 는 `useId()` 에서 만든다. 클래스 이름과 무엇을 보이는지는 `globals.css` 가 정한다.

### 2. `web/src/app/globals.css` 수정

젤리 토큰(라이트와 다크)과 젤리 절: 기본으로 모든 소품과 표정 꼴을 숨기고 `.agent-jelly[data-mood="…"]` 마다 보일 것을 켠다. 눈 위치 이동은 상태별 `transform` 이다. `[data-motion="loop"]` 에서만 몸과 소품 애니메이션을, `[data-motion="blink"]` 에서는 눈 깜박임만, `still` 은 아무것도 돌지 않는다. 움직임 줄이기 미디어 질의에서 `.agent-jelly, .agent-jelly *` 의 애니메이션을 끈다.

### 3. `web/src/lib/jelly-mood.ts` 신규

- `export type JellyMood = "idle" | "thinking" | "tool" | "browser" | "waiting" | "done" | "failed"`, `export type JellyMotion = "loop" | "blink" | "still"`, `export type FaceLook = { mood: JellyMood; motion: JellyMotion }`, `export const STILL_FACE: FaceLook`.
- `liveMood({ sending, activity }): JellyMood | null`. 설계 "상태 고르기(PR2)" 의 표대로다. 답이 도는 것은 `sending` 이고 `activity.endedAt` 이 null 인 때다. 도는 줄은 `state === "running"` 이고 `kind` 가 `tool` 이나 `subagent` 이며 `delegated` 가 참이 아니고 `parent` 가 없는 줄이다. `activity` 는 구조 타입으로 받는다(`lib` 가 `components` 를 상위 경로로 가져오지 않는다).
- `faceLook({ live, answerVisible, needsAction }): FaceLook`. 설계 "얼굴의 모습(PR2)" 의 표대로다.

### 4. `web/test/unit/jelly-mood.test.ts` 신규

`liveMood`: 답이 돌지 않으면 null, 항목 없음과 비서 안내 줄만 있으면 thinking, `web_search` 도는 중 tool, `browser_page_read` 와 `web_search` 함께면 browser, `computer_use` 면 browser, `clarify` 와 `browser_exec` 함께면 waiting, 끝난(`done`) 브라우저 줄만 있으면 thinking, `parent` 가 있는 브라우저 줄만 돌면 thinking, `subagent` 줄이 돌면 tool, 플러그인 도구(`connector` 있음)면 tool. `faceLook`: 표의 네 줄과, 답이 돌고 보일 때 확인할 일이 있어도 `idle`/`blink`.

## 검증

```bash
cd web && node --test test/unit/jelly-mood.test.ts test/unit/design-tokens.test.ts
cd web && pnpm lint && pnpm typecheck && pnpm format:check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/agent/agent-jelly.tsx` | 신규 |
| `web/src/lib/jelly-mood.ts` | 신규 |
| `web/test/unit/jelly-mood.test.ts` | 신규 |
| `web/src/app/globals.css` | 수정 (젤리 토큰과 젤리 절) |
| `web/test/unit/design-tokens.test.ts` | 수정 (젤리 토큰이 라이트와 다크에 모두 있는지) |
