# Phase 01. 동의 카드와 계정 고르기 카드

**Execution profile**: standard

## 목표

카드 단계 `CONSENT` 면 "<제공자> 계정의 아래 정보를 <사이트>에 알려 줘도 될까요?", 화면의 항목 글, "동의하고 계속", "그만할래요" 를 보인다.
카드 단계 `ACCOUNT` 면 서버가 준 계정 항목 글을 단추로 보이고, 동의 안내가 함께 있으면 고르는 것이 곧 동의라는 안내와 항목도 보인다.
두 단계 모두 사람이 누를 때만 서버가 준 번호(`consent.allow`, `accounts[].id`)로 `login/action` 을 부른다.

**범위 외**: 서버의 `screen` 값과 판단, 누르기 확인(PR9b3 가 정했다).

## 컨텍스트

**요구사항**: REQ26(동의 카드, 계정 목록에서 고르기), REQ30(동의와 처음 쓰는 조합의 계정 항목은 사람이 카드에서 누른 뒤에만 누른다)

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 동의와 계정 고르기" 와 "로그인 카드 모양(시안 B)"

- 카드 상태 타입과 응답 검사는 PR9b3 가 `web/src/lib/handoff-login.ts`, `web/src/lib/handoff-login-steps.ts` 에 더했다(`consent`, `accounts`).
- 단추를 보내는 길은 `use-login-card.ts` 의 `pressApproval(id)` 다. 보내는 동안 `sending` 으로 막는다.
- 서버는 두 단계에 `screen: primary` 를 준다. 웹은 그릴 것이 있으면(동의의 허용 번호, 계정 항목) 큰 화면 단추 대신 카드를 그리고 "화면에서 직접 할게요" 는 작은 글 단추로 둔다.

## 작업 항목

### 1. `web/src/components/chat/login-consent.tsx`(신규)

동의 부분과 계정 목록 부분. 화면 글은 글자 그대로 그린다.

### 2. `web/src/components/chat/login-form.tsx`

두 단계에서 새 부분을 그리고, 그릴 것이 있으면 큰 화면 단추를 두지 않는다.

### 3. `web/src/components/chat/login-card.tsx`

두 단계를 사람이 할 것이 정해진 단계로 두어 접힌 카드도 펼치고, 머리 띠 글을 정한다.

### 4. `web/src/lib/handoff-login.ts`

두 단계의 안내 글(`loginCardText`)과 타입 주석.

### 5. 테스트

- `web/test/browser/login-card.spec.ts`: 동의 카드와 계정 고르기 카드(인수 검증 계획의 사례).
- `web/test/unit/handoff-login.test.ts`: 두 단계의 안내 글.

### 6. 문서

기능 README 의 지금 동작, 설계 "PR9b3 구현에서 정한 것" 의 웹 줄. 끝나면 이 계획서 폴더를 지운다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ26 | 가로챈 카드 API 가 `CONSENT` 와 `consent` 를 준다 | `web/test/browser/login-card.spec.ts` 의 동의 사례 | 접힌 카드가 펼쳐지고 질문, 항목, "동의하고 계속" 이 보이며 큰 "화면에서 직접 할게요" 는 없다. 누르면 `{action: allow}` 를 한 번 보낸다 | Playwright 데스크톱, 모바일 | worker | 없음 | PR 전 |
| REQ26 | `ACCOUNT` 와 `accounts` 두 개, 동의 안내 있음과 없음 | 같은 파일의 계정 고르기 사례 | 항목 글이 단추로 보이고 고른 항목 번호를 보낸다. 동의 안내가 있으면 안내와 항목이 함께 보인다 | Playwright 데스크톱, 모바일 | worker | 없음 | PR 전 |
| REQ30 | 동의 카드 | 같은 사례에서 사람이 누르기 전 action 요청 수를 본다 | 사람이 누르기 전에는 action 이 0 번이다 | Playwright | worker | 없음 | PR 전 |
| REQ26 | 카드 상태 | `web/test/unit/handoff-login.test.ts` | 두 단계의 안내 글 | node test | worker | 없음 | PR 전 |
| REQ26, REQ30 | 사람 계정과 처음 쓰는 제공자 조합 | 배포 뒤 대화에서 동의 화면이 나오는 간편 로그인을 카드로 마친다 | 동의 카드와 계정 카드가 보이고 누른 뒤 로그인이 끝난다 | 운영 | 코디네이터 | 배포 | PR 뒤 |

## 검증

```bash
pnpm --dir web typecheck && pnpm --dir web lint
(cd web && node --test test/unit/handoff-login.test.ts)
pnpm --dir web test:browser login-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/login-consent.tsx` | 신규 |
| `web/src/components/chat/login-form.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
