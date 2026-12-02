# Phase 01. 토큰 항목 저장과 경로(backend)

**Execution profile**: standard

## 목표

사용자가 넣은 개인 구독 토큰을 주인의 데이터 key 로 감싸 `app_user.provider_credentials` 에 두고, 넣기와 지우기, 목록 경로를 연다.

**범위 외**: profile 에 쓰기와 지우기(PR4), 실패 분류와 알림, 만료 점검(PR5).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ13

**근거 문서**: `docs/features/admin/claude-subscription/spec.md`, `docs/features/admin/claude-subscription/design.md` 의 "토큰 보관", "책임과 경계"

- 칸과 쿼리 꼴은 `notification/infra/PushDeviceRepository.java`, `PushDevicesCodec.java`, `PushDeviceService.java` 를 따른다. 엔티티는 넣기와 고치기에서 뺀다.
- 암호화는 `crypto.domain.OwnedTextCipher` 의 `seal(KeyOwner.user(id), aad, value)`. AAD 는 `app_user.provider_credentials:<사용자 번호>:<선언 id>`.
- port `chat.modelchoice.application.port.PersonalCredentials` 와 `people.application.port.UserPurgeParticipant` 를 구현한다.
- 선언 칸 `credential` 은 대시보드 응답에 이미 있다. `HttpHermesModelProviderClient` 가 읽어 `ModelProviderDeclaration` 에 더한다.

## 의도 메모

- 이 PR 은 profile 에 쓰지 않으므로 지우기는 "지우는 중" 을 거치지 않고 항목을 바로 지운다. PR4 가 반영 주기와 함께 `REMOVING` 으로 바꾼다. 상태 enum 에는 `REMOVING` 을 미리 둔다.
- 화면 안내 문구는 선언의 `credential.guide` 가 갖는다. Control Plane 과 웹이 서비스 이름을 모르게 한다.

## 작업 항목

### 1. 마이그레이션과 엔티티

`V20261201234818__provider_credentials.sql` 로 `app_user.provider_credentials TEXT NULL`. `AppUser` 에 넣기와 고치기에서 뺀 매핑.

### 2. 선언의 credential 칸

`ModelProviderDeclaration.Credential(pattern, lifetimeDays, noticeBeforeDays, guide)` 와 파싱. 정규식이 Java 에서 컴파일되지 않으면 그 선언을 버린다. `hermes/model-providers/claude-subscription/provider.json` 에 `credential.guide` 를 더한다.

### 3. `subscription` 패키지

- domain: `ProviderCredential`, `ProviderCredentials`, `type/CredentialState`
- infra: `ProviderCredentialRepository`, `ProviderCredentialsCodec`
- application: `ProviderCredentialService`(목록, 넣기, 지우기), `StoredPersonalCredentials`, `ProviderCredentialUserPurge`
- presentation: `AiSubscriptionController` `GET/PUT/DELETE /api/v1/ai-subscriptions[/{provider}]`. 요청 record 의 `toString` 은 값을 가린다
- `ErrorCode` 에 `SUBSCRIPTION_NOT_OFFERED`, `SUBSCRIPTION_TOKEN_FORMAT`, `SUBSCRIPTION_TOKEN_UNSTORABLE`
- `TopLevelPackageOrder.ORDER` 에 `subscription` 을 `people` 과 `connector` 사이에 넣는다

### 4. 테스트

`backend/src/test/java/com/bifos/assistant/subscription/` 에 서비스, 컨트롤러, codec, 정리 참여자 테스트. 합성 토큰이 데이터베이스 표 문자열, 응답, 로그에 없음.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.subscription.*' --tests '*TopLevelPackageOrderTest' --tests '*HttpHermesModelProviderClient*' --tests '*ModelCategoryAvailabilityTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234818__provider_credentials.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/user/domain/AppUser.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderDeclaration.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/` | 신규 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/subscription/` | 신규 |
| `hermes/model-providers/claude-subscription/provider.json` | 수정 |
