# Phase 01. 전문 에이전트 캐릭터 부품과 모습 고르기 함수

**Execution profile**: standard

## 목표

에이전트 색과 배지를 단 젤리 캐릭터(`AgentAvatar`)와, 카드와 결과 줄의 모습을 고르는 순수 함수를 만든다. 화면 연결은 phase 2 다.

**범위 외**: 카드, 결과 줄, 답 자리에 붙이는 것(phase 2).

## 컨텍스트

**요구사항**: REQ7, REQ8, REQ9, REQ10

**근거 문서**: `docs/features/chat/agent-avatar/spec.md`, `docs/features/chat/agent-avatar/design.md` 의 "전문 에이전트 캐릭터(PR3)" 부터 "한 번 움직임(PR3)"

- 젤리 그림은 `web/src/components/agent/agent-jelly.tsx`, 상태 함수는 `web/src/lib/jelly-mood.ts`(Node 테스트가 읽어 상대 import 만, rule-59), 색 규칙은 `web/src/lib/agent-badge.ts` 의 `badgeColorClass`, `autoColor`, `initialOf` 다.
- 젤리 색과 움직임은 `web/src/app/globals.css` 의 젤리 절이다. 색 값은 토큰만 쓴다(rule-56).

## 작업 항목

### 1. `web/src/lib/jelly-mood.ts`

- `JellyMotion` 에 `once` 를 더한다.
- 도는 줄 목록에서 모습을 고르는 부분을 `runningMood(items)` 로 빼고 `liveMood` 가 쓴다.
- `taskLook({ state, running, sawActive })`, `resultLook({ status, arrivedLive })` 를 설계 표대로 더한다.
- `DelegatedTools`(실행 번호마다 도는 도구 줄)와 `applyDelegatedTool(state, event)` 를 더한다. 시작 사건이면 더하고, 끝 사건이면 같은 이름과 호출 id 줄을 뺀다.

### 2. `web/src/lib/agent-badge.ts`

`jellyTintClass(color, code)`: 고른 색이나 `autoColor(code)` 로 `jelly-tint-violet` 같은 class 를 낸다. 글자를 조립하지 않고 표로 적는다.

### 3. `web/src/components/agent/agent-avatar.tsx`, `web/src/components/agent/use-latch.ts`

- `PrimaryAgentProvider`(기본 비서 code)와 `AgentAvatar({ agent, mood, motion, className, data-testid })`. 기본 비서면 살구빛 그대로, 그 밖은 tint class 와 왼쪽 위 배지(이모지나 첫 글자). 배지와 그림 모두 `aria-hidden`.
- `useLatch(value)`.

### 4. `web/src/app/globals.css`

- `jelly-tint-*` 여덟 색과 덮는 규칙(라이트, 다크), `agent-avatar` 상자와 배지.
- `data-motion="once"` 의 `done`, `failed` 한 번 움직임과 새 키프레임.

### 5. 단위 테스트

`web/test/unit/jelly-mood.test.ts` 에 `runningMood`, `taskLook`, `resultLook`, `applyDelegatedTool`, `web/test/unit/agent-badge.test.ts`(없으면 새로)에 `jellyTintClass`. 정상 사례와 끝 사건이 시작보다 먼저 온 사례 하나.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && node --test test/unit/jelly-mood.test.ts test/unit/design-tokens.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/jelly-mood.ts` | 수정 |
| `web/src/lib/agent-badge.ts` | 수정 |
| `web/src/components/agent/agent-avatar.tsx` | 신규 |
| `web/src/components/agent/use-latch.ts` | 신규 |
| `web/src/app/globals.css` | 수정 |
| `web/test/unit/jelly-mood.test.ts` | 수정 |
