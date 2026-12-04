# Phase 03. 비서 설정에서 이모지와 색 고르기를 빼고 관리자 영역도 비서를 알아본다

**Execution profile**: standard

## 목표

비서의 소개 절은 이모지와 색 고르기를 그리지 않고 미리보기가 살구빛 젤리다. 관리자 영역에서 다른 사용자의 비서를 열어도 같다. 원 배지 없애기 전체를 브라우저 테스트로 본다.

**범위 외**: 관리자 응답의 `primary` 칸(phase 01), 원 배지 자리 바꾸기(phase 02), 문서(phase 04).

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8

**근거 문서**: `docs/features/chat/assistant-presence/spec.md`, `docs/features/chat/assistant-presence/design.md` 의 "아이콘 고르기의 '이모지 없음'(PR2)", "관리자 응답의 비서 표시(PR2)"

- `web/src/components/agent/agent-detail-loader.tsx` 가 일반 목록(`/api/v1/agents`)과, 관리자 영역이면 관리자 목록(`/api/v1/admin/agents`)을 읽어 `AgentDetailBody` 에 `primary`(요청자 자신의 기본 비서)를 넘긴다. `AgentDetailBody`(`components/agent/agent-detail-body.tsx`)가 그것을 `AgentIntroductionSection` 과 `AgentAccessSection` 에 넘긴다.
- `primary` 는 빈 이름 저장 허용과 지우기 단추 숨김에 쓰므로 그대로 둔다. 관리자가 다른 사용자의 비서 이름을 비우는 것은 서버가 거절한다.
- 웹 `AdminAgent` 타입은 `web/src/lib/agent.ts` 에 있다.
- 브라우저 테스트 도우미: `web/test/browser/new-person.ts` 의 `signInAsNewPerson`(허용 목록 사람을 더해 기본 비서가 있는 새 사용자로 들어온다), 관리자 세션은 `{ email: TEST_EMAIL, name: "브라우저 테스트" }`(`settings.ts` 의 `TEST_EMAIL`)를 새 테스트 안에서 만들어 `setSession` 으로 둔다. `new-person.ts` 의 `ADMIN` 은 export 하지 않는다.

## 의도 메모

- 모습용 새 속성 `assistant` 를 `AgentIntroductionSection` 에 더한다. `assistant = primary || adminAgent?.primary === true` 는 로더가 계산해 `AgentDetailBody` 를 거쳐 넘긴다.
- 비서 소개 절은 저장할 때 처음 읽은 `icon`, `color` 를 그대로 보낸다(스펙 DECISION14). 상태는 그대로 두고 고르기만 그리지 않으면 된다.
- 미리보기 `AgentAvatar` 에 `primary={assistant}` 를 준다. 대화 화면 밖이라 문맥이 없다.

## 작업 항목

### 1. `web/src/lib/agent.ts`

`AdminAgent` 에 `primary?: boolean` 을 더한다. 주석에 "주인의 기본 비서다. 옛 응답에는 없을 수 있어 없으면 거짓" 을 적는다.

### 2. `agent-detail-loader.tsx`, `agent-detail-body.tsx`

로더가 `assistant` 를 계산해 두 `AgentDetailBody` 호출에 넘기고, 본문이 `AgentIntroductionSection` 에 넘긴다.

### 3. `agent-introduction-section.tsx`

`assistant?: boolean` 속성을 더한다. `assistant` 면 `IntroductionPickers` 를 그리지 않고, 미리보기 `AgentAvatar` 에 `primary={assistant}` 를 준다. 절 설명 주석에 DECISION14 를 적는다.

### 4. 새 브라우저 테스트 `web/test/browser/assistant-presence-name-tags.spec.ts`

`signInAsNewPerson` 으로 들어와 비서에 API 로 이모지 "🍳" 와 색 "GREEN" 을 저장해 둔 사용자로 본다(이모지와 색을 골랐던 비서).

- 비서 설정(`/agents/<비서 code>`)의 소개 절에 "아이콘", "색" 묶음이 없고, 미리보기 `.agent-avatar` 가 `data-primary="true"` 이며 `agent-avatar-badge` 가 없다.
- 전문 에이전트를 API 로 만들어 그 설정을 열면 "이모지 없음" 단추가 있고 그 안에 글자가 없고(`toHaveText("")`) `.agent-avatar` 가 있다. 색 "파랑" 을 누르면 저장 전에 그 칸의 `.agent-avatar` class 에 `jelly-tint-blue` 가 있다. 저장하면 에이전트 목록에서 그 에이전트의 젤리에 배지가 없고, 비서 줄의 젤리는 `data-primary="true"` 다. 목록 어디에도 `agent-badge` 가 없다.
- 관리자 세션으로 `/admin/agents/<그 사용자의 비서 code>` 를 열면 소개 절에 고르기가 없고 미리보기가 `data-primary="true"` 다.
- 세션 쿠키를 지우고 `/signin` 을 열면 카드 안에 `.agent-jelly` 가 있고 `aria-hidden` 이며, 앱 이름 첫 글자만 담은 원이 없다(카드의 첫 요소가 글자를 갖지 않는다).
- 에이전트 목록의 비서 줄 `.agent-avatar` 는 `aria-hidden="true"` 이고 그 안의 `svg` 는 `data-motion="still"` 이다(REQ8).
- 테스트가 API 로 만든 전문 에이전트는 afterEach 에서 그 사용자 세션으로 지운다.

### 5. 전문 에이전트 만들기 화면 `web/test/browser/connector-onboarding.spec.ts`

만들기 화면을 여는 기존 검사(171줄 근처)에 "이모지 없음" 단추에 글자가 없고, 미리보기 `.agent-avatar` 가 있으며 `data-primary` 가 없다는 단언을 더한다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser assistant-presence-name-tags.spec.ts agent-introduction.spec.ts connector-onboarding.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/agent.ts` | 수정 |
| `web/src/components/agent/agent-detail-loader.tsx` | 수정 |
| `web/src/components/agent/agent-detail-body.tsx` | 수정 |
| `web/src/components/agent/agent-introduction-section.tsx` | 수정 |
| `web/test/browser/assistant-presence-name-tags.spec.ts` | 신규 |
| `web/test/browser/connector-onboarding.spec.ts` | 수정 |
