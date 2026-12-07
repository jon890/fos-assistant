# Phase 02. 화면 API 와 온보딩 진행

**Execution profile**: standard

## 목표

`/api/v1/me/profile` 과 `/api/v1/me/onboarding` 경로를 계약과 함께 만든다.

**범위 외**: 화면(PR3), 기억 목록의 `profileMoving`(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ6

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "화면 API", "온보딩 진행"

- 계약을 먼저 고친다(`contracts/README.md` 의 "API 를 바꾸는 순서"). `me` 접두는 `platform.yaml` 이고 변경 조각은 `contracts/changes/user-profile-pr1.minor.md`
- 오류 code `PROFILE_NOT_READY` 를 `ErrorCode` 와 `common.yaml` 에 더한다

## 작업 항목

### 1. 계약과 오류 code

### 2. `OnboardingSteps`, 접속 판정, 컨트롤러와 DTO

### 3. 테스트

`OnboardingVisitsTest`(첫 접속 띄움, 두 번째 다시, 세 번째 띠, 모두 끝냄, 새 단계). API 통합 테스트는 알림까지 함께 보므로 phase 5 의 `UserProfileApiTest` 가 맡는다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*OnboardingVisits*'
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/platform.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/OnboardingSteps.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileOnboarding.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/presentation/UserProfileController.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/presentation/UserProfileDtos.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/OnboardingVisitsTest.java` | 신규 |
