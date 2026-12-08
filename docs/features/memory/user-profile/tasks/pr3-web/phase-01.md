# Phase 01. 설정의 "내 프로필" 화면에서 다섯 칸을 보고 고치고 확인한다

**Execution profile**: standard

## 목표

`/settings/profile` 이 다섯 칸(부를 이름, 말투, 지역과 시간대, 생일과 기념일, 직업과 회사)을 보이고 칸마다 저장과 비우기를 한다.
확인 전(`PENDING`) 칸은 "기억에서 가져온 값, 확인 전" 과 "확인" 단추를 보이고, `?confirm=<키>` 로 열면 그 칸으로 스크롤해 강조한다.
프로필이 꺼진 사용자(`active=false`)에게는 값만 보이고 고치지 못한다는 안내를 보인다.

**범위 외**: 온보딩 창과 띠(phase 2), 기억 화면 표시(phase 3).

## 컨텍스트

**요구사항**: REQ1, REQ7

**근거 문서**: `docs/features/memory/user-profile/spec.md`(REQ1, REQ7, REQ9, DECISION14, DECISION31), `docs/features/memory/user-profile/design.md` 의 "칸과 검사", "화면 API", "화면(PR3)"

- 계약은 `contracts/control-plane/platform.yaml` 의 `UserProfileView`, `UserProfilePatch` 다. 웹은 생성 타입(`@/lib/contracts/generated/control-plane`)을 쓴다.
- 서버 검사 실패는 `VALIDATION_FAILED` 이고 `reason` 이 `name:NAME_TOO_LONG` 꼴이다. 화면은 칸 이름과 까닭으로 풀어 보인다.
- 설정 화면 선례는 `web/src/components/settings/briefing-settings.tsx` 와 `web/src/app/api/briefing/route.ts` 다.

## 작업 항목

### 1. `web/src/lib/user-profile.ts`

계약 타입 별칭, 칸 키와 이름, 호출 도우미(`fetchUserProfile`, `changeUserProfile`, `confirmUserProfileField`), 오류 `reason` 을 문장으로 바꾸는 `profileErrorText`, 칸 값과 양식 값을 오가는 변환.
### 2. 라우트

`web/src/app/api/me/profile/route.ts`(GET, PATCH), `web/src/app/api/me/profile/[field]/confirm/route.ts`(POST). 브리핑 라우트와 같은 모양이다.
### 3. 칸 입력 `web/src/components/profile/profile-field-inputs.tsx` 와 저장 도우미 `save-profile-field.ts`

칸 하나의 입력과 저장, 확인, 비우기. 입력 글과 계약 값의 변환은 `web/src/lib/user-profile-draft.ts` 에 두고 단위 테스트한다(Node 테스트가 읽으므로 `web/eslint.config.mjs` 의 목록에 올린다). phase 2 의 온보딩 단계가 같은 입력을 쓴다.
### 4. 화면 `web/src/components/profile/user-profile-settings.tsx` 와 `web/src/app/settings/profile/page.tsx`. 설정 묶음 "비서" 의 첫 줄에 "내 프로필"(`settings-area.ts`).
### 5. 테스트

`web/test/unit/user-profile.test.ts`(까닭 문장, 양식 변환), `web/test/node/settings-area.test.ts` 와 `web/test/browser/settings.spec.ts` 의 설정 줄 기대 목록, 브라우저 `web/test/browser/profile.spec.ts`(저장 뒤 다시 열어 값, 상한 넘는 이름의 까닭, 확인 전 칸 확인, 꺼진 사용자 안내, 주소 칸 없음). 넓은 화면과 모바일.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint
cd web && node --test test/unit/user-profile.test.ts test/node/settings-area.test.ts
cd web && pnpm test:browser profile.spec.ts settings.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/user-profile.ts` | 신규 |
| `web/src/app/api/me/profile/route.ts` | 신규 |
| `web/src/app/api/me/profile/[field]/confirm/route.ts` | 신규 |
| `web/src/lib/user-profile-draft.ts` | 신규 |
| `web/src/components/profile/profile-field-inputs.tsx` | 신규 |
| `web/src/components/profile/save-profile-field.ts` | 신규 |
| `web/eslint.config.mjs` | 수정 |
| `web/src/components/profile/user-profile-settings.tsx` | 신규 |
| `web/src/app/settings/profile/page.tsx` | 신규 |
| `web/src/components/shell/settings-area.ts` | 수정 |
| `web/test/unit/user-profile.test.ts` | 신규 |
| `web/test/node/settings-area.test.ts` | 수정 |
| `web/test/browser/settings.spec.ts` | 수정 |
| `web/test/browser/profile.spec.ts` | 신규 |
