# 원 배지 없애기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 이모지를 고른 전문 에이전트로 맡김 줄이 생기는 대화 | `pnpm test:browser agent-team-delegation.spec.ts agent-avatar-specialist.spec.ts` | 맡김 줄과 결과 줄의 이름표가 젤리이고 배지가 "🛍️" 다. 이모지 없는 에이전트의 젤리에 글자 배지가 없다 | 로컬 브라우저 테스트(가짜 Hermes, 데스크톱과 모바일) | worker | 없음 | PR 전 |
| REQ6 | 이모지를 고른 전문 에이전트, 이모지 없는 전문 에이전트, 비서가 있는 사용자 | `pnpm test:browser assistant-presence-name-tags.spec.ts agent-introduction.spec.ts` | 에이전트 목록, 설정, 로그인 화면에 `agent-badge` 와 첫 글자 원이 없고 같은 자리에 젤리가 있다. 비서 젤리는 `data-primary="true"` 다 | 로컬 브라우저 테스트(데스크톱과 모바일, 라이트) | worker | 없음 | PR 전 |
| REQ6 | `web/src` 전체 | `node --test test/repo/no-letter-badge.test.ts` | `AgentBadge`, `initialOf`, 이름 첫 글자를 꺼내는 식이 `lib/app-icon.tsx` 밖에 없어 통과한다 | 로컬 Node | worker | 없음 | PR 전 |
| REQ7 | 이모지와 색을 저장해 둔 비서, 전문 에이전트 | `pnpm test:browser assistant-presence-name-tags.spec.ts` | 비서 설정과 관리자 영역의 비서 상세에 고르기가 없고 살구빛이다. 전문 에이전트의 "이모지 없음" 칸에 글자가 없고 색을 바꾸면 저장 전에 젤리 색이 바뀐다 | 로컬 브라우저 테스트(데스크톱과 모바일) | worker | 없음 | PR 전 |
| REQ7 | 전문 에이전트 만들기 화면 | `pnpm test:browser connector-onboarding.spec.ts` | 만들기 화면의 "이모지 없음" 칸에 글자가 없고 미리보기가 색 젤리다 | 로컬 브라우저 테스트(데스크톱과 모바일) | worker | 없음 | PR 전 |
| REQ7 | 허용 목록과 사용자, 에이전트를 만든 H2 | `./gradlew test --tests 'com.bifos.assistant.agent.AdminAgentPrimaryTest'` | 기본 비서만 `primary` 이고 전문 에이전트, 주인 없는 에이전트, 주인을 바꾼 옛 비서는 거짓이며 허용 목록을 한 번만 읽는다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 위 사용자 | `assistant-presence-name-tags.spec.ts` 의 목록 비서 줄 검사 | 목록 비서 줄의 이름표 젤리가 `data-motion="still"` 이고 `aria-hidden` 이다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ6, REQ7 | 위 사용자 | 360px, 1280px 의 라이트와 다크로 에이전트 목록, 설정, 대화 맡김 줄, 로그인 화면 사진을 찍는다 | 사진에서 원 배지가 보이지 않는다 | 로컬 브라우저 | worker | 없음 | PR 전 |
