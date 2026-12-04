# Phase 02. 이름표 자리의 원 배지를 젤리 캐릭터로 바꾼다

**Execution profile**: standard

## 목표

원 배지 부품 `AgentBadge` 와 이름 첫 글자 함수 `initialOf` 를 지우고, 그 자리마다 움직이지 않는 `AgentAvatar` 를 둔다. 원 배지가 다시 생기지 않게 저장소 정적 검사를 더한다.

**범위 외**: 비서 소개 절의 고르기 숨김(`assistant` 속성), 관리자 영역, 새 기능 브라우저 테스트는 phase 03 이 한다. `initialOf` 를 지우면 아이콘 고르기의 첫 칸과 로그인 화면도 첫 글자를 잃으므로 그 둘은 이 phase 가 함께 바꾼다(작업 항목 4, 6).

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/chat/assistant-presence/spec.md`, `docs/features/chat/assistant-presence/design.md` 의 "원 배지 없애기(PR2)" 와 "검증 전략"

- `web/src/components/agent/agent-avatar.tsx` 의 `AgentAvatar` 는 기본 비서면 살구빛, 아니면 `jellyTintClass` 색과 왼쪽 위 배지(`agent-avatar-badge`)를 그린다. 기본 비서는 문맥 `PrimaryAgentProvider`(대화 화면만 둔다)의 code 와 비교한다.
- 원 배지 자리와 크기(`sm` 24px 는 `size-6`, `md` 32px 는 `size-8`): `chat/delegation-lines.tsx` 의 맡김 줄, `@` 맡김 줄, 요청자 줄(24px), `chat/assistant-row.tsx` 의 답 옆(32px), `chat/conversation-header.tsx` 의 다른 에이전트 대화 머리 줄(24px), `app/agents/page.tsx` 목록(32px), `agent/agent-introduction-section.tsx` 의 미리보기(32px), `agent/specialist-agent-form.tsx` 의 미리보기(32px).
- `AgentIdentity`, `AnswerAgentProvider`, `useAnswerAgent` 는 `components/agent/agent-badge.tsx` 에 그대로 둔다.
- `lib/agent-badge.ts` 의 `badgeColorClass` 는 색 고르기 견본이 계속 쓴다.

## 의도 메모

- `AgentAvatar` 에 선택 속성 `primary?: boolean` 을 더한다. 주면 문맥보다 앞선다(설계 DECISION11). 목록은 `agent.primary === true` 를, 만들기 미리보기는 `false` 를 준다.
- 이모지가 없으면 배지 span 을 그리지 않는다(스펙 DECISION5). 이름 첫 글자는 어디에도 그리지 않는다.
- 소개 절 미리보기는 이 phase 에서 `primary` 를 넘기고, phase 03 이 `assistant` 로 바꾼다.

## 작업 항목

### 1. `AgentAvatar`

`primary?: boolean` 을 더해 `const primary = props.primary ?? (agent.code !== null && agent.code === primaryCode)` 로 판정한다. 배지는 `!primary && agent.icon` 일 때만 그린다. `initialOf` import 를 지운다. 주석의 "이름 첫 글자 배지" 를 고친다.

### 2. 원 배지 자리를 `AgentAvatar mood="idle" motion="still"` 로 바꾼다

위 "컨텍스트" 의 자리마다 같은 크기 class 로 바꾼다. `assistant-row.tsx` 의 첫 칸 grid 폭(`2rem`)은 그대로다.

### 3. `AgentBadge` 와 `initialOf` 를 지운다

`components/agent/agent-badge.tsx` 에서 `AgentBadge` 와 `SIZES` 를, `lib/agent-badge.ts` 에서 `initialOf` 를 지운다. `test/repo/agent-badge.test.ts` 의 `initialOf` 단언을 지우고 테스트 이름을 "할 수 있는 일 줄" 로 바꾼다.

### 4. `IntroductionPickers` 의 첫 칸

`initialLetter` 속성을 지우고, 첫 `Choice` 를 `label="이모지 없음"`, 내용 `AgentAvatar agent={{ name: "", code, icon: null, color }} primary={false} mood="idle" motion="still" className="size-5"` 로 바꾼다. 두 호출부(`agent-introduction-section.tsx`, `specialist-agent-form.tsx`)에서 `initialLetter` 를 뺀다.

### 5. 원 배지 재발 정적 검사

새 `test/repo/no-letter-badge.test.ts`: `trackedWorktreeFiles`(같은 폴더의 `worktree-files.ts`)로 `web/src` 의 `.ts`, `.tsx` 를 읽어 `AgentBadge`, `initialOf`, `Array.from(name)[0]` 처럼 이름의 첫 글자를 꺼내는 식(`Array.from(<식별자>...)[0]`, `.charAt(0)`, `[...<식별자>][0]`)이 나오면 실패한다. 예외는 `web/src/lib/app-icon.tsx` 하나다. 금지 식을 담은 문자열로 판정 함수가 잡는지와 예외가 빠지는지를 함께 본다.
로그인 화면의 `Array.from(name)[0]` 도 이 검사에 걸리므로 같은 phase 에서 젤리로 바꾼다(아래 6).

### 6. 로그인 화면

`app/signin/page.tsx` 의 첫 글자 원을 48px `AgentJelly mood="idle" motion="still" className="size-12"` 로 바꾼다. 젤리 기본 토큰이 살구빛이다.

### 7. 기존 브라우저 테스트

- `agent-introduction.spec.ts`: 목록 카드의 `agent-badge` 대신 `.agent-avatar` 와 그 안 `agent-avatar-badge` 의 "🛍️" 를 본다. 아이콘을 고르지 않은 사례는 첫 글자 "장" 대신 같은 카드에 `.agent-avatar` 가 1개이고 `agent-avatar-badge` 가 0개인지 본다. 테스트 이름을 고친다.
- `agent-team-delegation.spec.ts`: 맡김 줄의 이름표를 `agent-avatar-badge` 의 "🛍️" 로 본다.
- `agent-avatar-specialist.spec.ts`: 이모지 없는 에이전트의 첫 글자 "쇼" 단언을 배지 0개로 바꾼다. 주석도 고친다.
- `conversation-header.spec.ts`: `@` 맡김 답(`answers.last()`) 옆에 `.agent-avatar` 가 있는지 더한다(답 옆 자리, REQ6).
- `warm-chat-screen.spec.ts`, `conversation-header.spec.ts`, `agent-team-room.spec.ts`, `composer-start-agent.spec.ts`: `agent-badge` 가 없다는 단언을 같은 자리에 이름표 젤리(`.agent-avatar`)가 없다는 단언으로 바꾼다.

## 검증

각 줄은 저장소 root 에서 실행한다.

```bash
node --test test/repo/no-letter-badge.test.ts test/repo/agent-badge.test.ts
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser agent-introduction.spec.ts agent-team-delegation.spec.ts agent-avatar-specialist.spec.ts warm-chat-screen.spec.ts conversation-header.spec.ts agent-team-room.spec.ts composer-start-agent.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/agent/agent-avatar.tsx` | 수정 |
| `web/src/components/agent/agent-badge.tsx` | 수정 |
| `web/src/lib/agent-badge.ts` | 수정 |
| `web/src/lib/agent.ts` | 수정 (아이콘 주석) |
| `web/src/components/chat/delegation-lines.tsx` | 수정 |
| `web/src/components/chat/assistant-row.tsx` | 수정 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/app/agents/page.tsx` | 수정 |
| `web/src/components/agent/agent-introduction-section.tsx` | 수정 |
| `web/src/components/agent/specialist-agent-form.tsx` | 수정 |
| `web/src/app/signin/page.tsx` | 수정 |
| `test/repo/no-letter-badge.test.ts` | 신규 |
| `test/repo/agent-badge.test.ts` | 수정 |
| `web/test/browser/agent-introduction.spec.ts` | 수정 |
| `web/test/browser/agent-team-delegation.spec.ts` | 수정 |
| `web/test/browser/agent-avatar-specialist.spec.ts` | 수정 |
| `web/test/browser/warm-chat-screen.spec.ts` | 수정 |
| `web/test/browser/conversation-header.spec.ts` | 수정 |
| `web/test/browser/agent-team-room.spec.ts` | 수정 |
| `web/test/browser/composer-start-agent.spec.ts` | 수정 |
