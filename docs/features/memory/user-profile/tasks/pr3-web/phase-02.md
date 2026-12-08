# Phase 02. 접속 때 온보딩 창을 띄우고 대화 화면 위에 이어 하기 띠를 보인다

**Execution profile**: standard

## 목표

앱 셸이 접속 한 번에 `POST /api/v1/me/onboarding/visit` 를 한 번 부르고 `autoOpen` 이면 남은 단계부터 온보딩 창을 띄운다.
같은 탭의 새로 고침은 `sessionStorage` 표시로 다시 부르지 않는다. 로그아웃하면 표시를 지운다.
띄우지 않은 접속에서 `banner` 가 참이면 대화 화면 위에 "프로필 채우기 이어 하기" 띠를 보이고, 누르면 남은 단계부터 연다.
단계마다 확인(미리 채운 값이면 `confirm`), 고쳐 저장(`PATCH`), 건너뛰기, 닫기가 있다. 저장 뒤 `steps/{step}` 로 끝낸다.

**범위 외**: 기억 화면 표시(phase 3).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/memory/user-profile/spec.md`(REQ2, DECISION16, DECISION17, DECISION18, DECISION24, DECISION31), `docs/features/memory/user-profile/design.md` 의 "온보딩 진행", "화면(PR3)"

- 서버의 접속 판정은 `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/OnboardingSteps.java` 다. 처음 나누기가 끝나지 않은 사용자는 `active=false` 로 띄우지도 띠도 없다.
- 브라우저 테스트의 새 사용자는 기억이 없어 첫 접속에 켜지고 창이 뜬다. 다른 테스트를 가리지 않게 공용 fixture 가 브라우저의 온보딩 요청을 꺼진 응답으로 바꾸고, 온보딩 테스트만 실제 서버를 쓴다.
- 휴대폰 기본 대화는 위 84px 에 비서 묶음이 떠 있다(`mobile-top-bar.tsx`). 띠가 그 아래 가리지 않게 띠를 위 막대보다 위 흐름에 둔다.

## 작업 항목

### 1. `web/src/lib/user-profile.ts` 에 온보딩 호출(`visitOnboarding`, `readOnboarding`, `finishOnboardingStep`)과 접속 표시 키를 더한다. 라우트 `web/src/app/api/me/onboarding/route.ts`(GET), `visit/route.ts`, `steps/[step]/route.ts`(POST).
### 2. `web/src/components/profile/onboarding-provider.tsx`

접속 판정, 창 열기, 띠 상태의 context.
### 3. `web/src/components/profile/onboarding-dialog.tsx`

단계 창. 프로필을 읽어 그 단계의 칸을 `ProfileFieldForm` 으로 보이고 "어떻게 불러드릴까요?" 같은 단계 제목을 둔다.
### 4. `web/src/components/profile/onboarding-banner.tsx`

띠. `web/src/components/shell/app-shell.tsx` 가 대화 주소에서 위 막대 위에 그린다.
### 5. `web/src/lib/sign-out-client.ts`

로그아웃이 성공하면 접속 표시를 지운다.
### 6. 공용 fixture `web/test/browser/fixtures.ts`

옵션 `realOnboarding`(기본 거짓). 거짓이면 `/api/me/onboarding` 요청을 꺼진 응답으로 바꾼다.
### 7. 테스트

`web/test/unit/user-profile.test.ts` 에 단계 제목, 브라우저 `web/test/browser/onboarding.spec.ts`(첫 접속 창, 호칭 단계 뒤 닫고 다시 접속하면 다음 단계, 또 닫으면 띠, 띠로 이어 하기, 새로 고침은 세지 않음, 모두 끝내면 창과 띠 없음, 대화로 바뀐 값이 채워진 단계, 꺼진 사용자). 넓은 화면과 모바일.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint
cd web && node --test test/unit/user-profile.test.ts
cd web && pnpm test:browser onboarding.spec.ts chat.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/user-profile.ts` | 수정 |
| `web/src/app/api/me/onboarding/route.ts` | 신규 |
| `web/src/app/api/me/onboarding/visit/route.ts` | 신규 |
| `web/src/app/api/me/onboarding/steps/[step]/route.ts` | 신규 |
| `web/src/components/profile/onboarding-provider.tsx` | 신규 |
| `web/src/components/profile/onboarding-dialog.tsx` | 신규 |
| `web/src/components/profile/onboarding-banner.tsx` | 신규 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/lib/sign-out-client.ts` | 수정 |
| `web/test/browser/fixtures.ts` | 수정 |
| `web/test/unit/user-profile.test.ts` | 수정 |
| `web/test/browser/onboarding.spec.ts` | 신규 |
