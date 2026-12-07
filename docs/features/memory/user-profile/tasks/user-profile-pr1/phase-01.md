# Phase 01. 프로필 칸의 저장과 검사

**Execution profile**: standard

## 목표

`app_user` 의 세 칸에 프로필과 진행 상태를 저장하고, 칸 검사를 한 곳에 둔다. 처음 나누기(PR2) 전에는 아무도 켜지지 않는다.

**범위 외**: API(phase 2), 구역(phase 3), 도구(phase 4), 알림(phase 5), 기억 가림(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ9, REQ10

**근거 문서**: `docs/features/memory/user-profile/spec.md`, `docs/features/memory/user-profile/design.md` 의 "저장", "칸과 검사", "켜지는 때"

- 전용 저장소는 `notification/infra/PushDeviceRepository.java` 와 같은 네이티브 쿼리 방식이다. `AppUser` 매핑은 넣기와 고치기에서 뺀다
- 암호화는 `OwnedTextCipher` 와 `KeyOwner.user` 를 쓴다(`subscription/application/ProviderCredentialService.java` 참고). KEK 가 없으면 평문, 있는데 봉인에 실패하면 `MEMORY_ENCRYPTION_UNAVAILABLE`
- 마이그레이션 번호는 지시서가 잡아 준 `V20261206142751` 이다

## 의도 메모

- 시간대 칸은 IANA 이름을 적기만 한다. 예약 작업 시각은 `ServiceTimezone` 그대로다(REQ10)
- 켜짐 판정은 진행 상태의 `seed.state == DONE` 하나다

## 작업 항목

### 1. 마이그레이션과 엔티티 매핑

`V20261206142751__user_profile_fields.sql` 에 `user_profile_text`, `user_profile_key_id`, `user_profile_progress` 를 더한다. `AppUser` 에 읽기 전용 매핑을 둔다.

### 2. `memory.userprofile` 의 domain, infra, application

칸 키 enum, 칸 값 record, `UserProfileValues` 검사, JSON 코덱, 진행 상태, 전용 저장소, `UserProfileService` 의 읽기와 고치기와 확인, 켜짐 판정.

### 3. 테스트

`UserProfileValuesTest`(칸마다 상한, 날짜, 시간대, 기념일 수). 저장과 읽기, 암호문, 꺼진 사용자 거절, null 로 비우기는 phase 5 의 `UserProfileApiTest` 가 본다.

### 4. 이름 바꾸기와 문서

`people.infra.UserProfileRow` 를 `UserHermesProfileRow` 로 바꾼다. `backend/docs/data-schema.md` 의 `app_user` 절과 본문 암호화 표, 루트 `AGENTS.md` 용어 표에 줄을 더한다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*UserProfileValues*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142751__user_profile_fields.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/user/domain/AppUser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileField.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfile.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileValues.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileProgress.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/domain/UserProfileRejectedException.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/infra/UserProfileRepository.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/infra/UserProfileCodec.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileService.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/dto/UserProfileSnapshot.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 (PROFILE_NOT_READY, PROFILE_FIELD_EMPTY) |
| `contracts/control-plane/common.yaml` | 수정 (오류 code) |
| `contracts/changes/user-profile-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/people/infra/UserProfileRow.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/people/infra/UserHermesProfileRow.java` | 신규 (이름 바꿈) |
| `backend/core/src/main/java/com/bifos/assistant/people/infra/AllowedPersonRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/people/application/AllowedPersonProfileNames.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileValuesTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `AGENTS.md` | 수정 |
