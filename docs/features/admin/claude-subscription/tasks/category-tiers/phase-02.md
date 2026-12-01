# Phase 02. 선언 읽기 port 와 캐시, 모델 설정 JSON v2

**Execution profile**: standard

## 목표

Control Plane 이 대시보드 plugin 의 선언 목록을 읽어 30초 동안 들고 있고, 모델 설정 JSON 이 공용 범주 이름과 개인 구독 범주 단계표를 담는 v2 를 읽고 쓴다. v1 은 그대로 읽고, 새 칸이 없으면 v1 로 쓴다.

**범위 외**: 관리자 읽기와 저장 규칙, 화면(phase-03, phase-04). 실행 해석과 사용자 응답(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ16

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 「provider 선언」, 「모델 설정 JSON」, 「실패와 일관성」 의 「선언 조회 실패」 와 「되돌리기」

- HTTP 클라이언트는 `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesGatewayClient.java` 모양(대시보드 주소와 서비스 토큰, `RestClient`, 필드 이름 `client`)을 따른다. 테스트는 `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesGatewayClientTest.java` 처럼 `MockRestServiceServer` 와 `ReflectionTestUtils.setField(client, "client", ...)` 를 쓴다.
- 층 순서(`backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java`)는 `hermes` < `model` < `chat` 이다. 캐시는 `model.provider` 에 두어 `chat` 이 읽는다.
- `ModelSettingStore`(`chat/modelchoice/application/ModelSettingStore.java`)의 `decode` 는 모르는 버전을 `IllegalStateException` 으로 올린다. 옛 코드가 v2 를 읽지 못하므로 새 칸이 없는 저장은 v1 으로 써야 이미지를 되돌릴 수 있다.
- `ModelSetting` 의 `tiers()` 는 공용 범주 단계표로 뜻을 유지한다. 지금 호출부(`ModelTierService`, `FakeModelSettingStore`, 테스트)가 그대로 돈다.
- `BackendIntegrationTest` 는 Hermes 클라이언트를 `@MockitoBean` 으로 둔다. 새 port 도 넣어야 통합 테스트가 실제 HTTP 를 부르지 않는다. mock 의 기본 답(빈 목록)은 「선언 없음을 읽었다」 로 읽힌다.

## 의도 메모

- 30초 주기를 스케줄러 대신 「읽을 때 30초가 지났으면 다시 읽기」 로 한다. 관리자 화면과 저장만 읽는 PR1 에서는 같은 효과이고 테스트가 시각을 고정 시계로 다룬다(rule-60).
- 읽기 실패는 마지막 목록을 유지한다. 한 번도 읽지 못했으면 `Optional.empty()` 다. 「선언 없음」 과 「읽지 못함」 을 구분해야 관리자 화면이 켜기를 막는 까닭을 다르게 보인다.

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderDeclaration.java` 신규

record `ModelProviderDeclaration(String id, String categoryName, String providerLabel, String hermesProvider, List<Model> models, List<String> tokenReaders, boolean installable)` 와 중첩 record `Model(String id, String label, List<String> efforts)`. `Optional<Model> model(String id)` 를 둔다. 토큰 형식과 가격, 실패 패턴은 뒤 PR 이 더한다.

### 2. `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesModelProviderClient.java` 신규

`List<ModelProviderDeclaration> listProviders()`. 읽지 못하면 `ApiException(HERMES_UNAVAILABLE)` 를 던진다고 Javadoc 에 적는다.

### 3. `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderClient.java` 신규

`GET {dashboardBaseUrl}/api/model-providers` 를 서비스 토큰으로 부른다. `providers` 배열의 항목마다 칸을 읽는다. 필수 칸은 `id`, `categoryName`, `providerLabel`, `hermesProvider`(비지 않은 문자열), `models`(비지 않은 배열, 항목마다 `id`, `label`, 비지 않은 문자열 배열 `efforts`), `tokenReaders`(문자열 배열), `installable`(참 거짓)이다. 필수 칸이 빠진 항목은 경고 로그(선언 id 만)와 함께 버린다. 응답 모양이 배열이 아니거나 요청이 실패하면 `HERMES_UNAVAILABLE`.

### 4. `backend/src/main/java/com/bifos/assistant/model/provider/application/ModelProviderDeclarations.java` 신규

`@Service`. `HermesModelProviderClient` 와 `Clock` 을 받는다. 여러 요청이 함께 부르므로 `current()` 는 `synchronized` 다. 상태 필드 이름은 `known`(목록), `askedAt`(마지막으로 물은 시각)이다.

- `Optional<List<ModelProviderDeclaration>> current()`: 마지막 읽은 시각에서 30초가 지났거나 없으면 다시 읽는다. 실패하면 경고 로그 하나를 남기고 마지막 목록을 돌려준다. 한 번도 읽지 못했으면 비어 있다. 실패 뒤 다시 묻는 것도 30초 간격이다
- `Optional<ModelProviderDeclaration> find(String id)`
- `Set<String> personalProviders()`: 읽은 선언들의 `hermesProvider`. 읽지 못했으면 빈 집합

### 5. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/ModelSetting.java` 수정

- 칸 `String sharedName`, `Map<String, PersonalCategory> personal` 를 더한다. 지금 3인자 생성자는 `sharedName = null`, `personal = Map.of()` 로 남긴다
- 중첩 record `PersonalCategory(boolean enabled, List<Stop> tiers)`. 칸 다섯이고 `Stop.provider` 는 늘 null 이다. `hasFilledTier()`
- `withSharedName(String)`, `withPersonal(String id, PersonalCategory 또는 null 이면 뺀다)`, `boolean usesLegacyShape()`(이름이 null 이고 personal 이 비었다)
- `withTiers`, `withHidden` 이 새 칸을 보존한다

### 6. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelSettingStore.java` 수정

- `VERSION = 2`, `LEGACY_VERSION = 1`
- `encode`: `usesLegacyShape()` 면 지금 v1 모양 그대로, 아니면 `{version: 2, shared: {name, tiers}, personal: {<id>: {enabled, tiers: [{tier, model, reasoningEffort}]}}, defaultTier, hidden}`. personal 칸도 다섯 칸과 순서를 검사한다
- `decode`: 버전 1 이면 지금 해석, 2 면 새 모양. 버전 2 에 `shared` 나 `shared.tiers`, `personal` 이 없거나 범주 항목이 null 이면 `IllegalStateException`(빈 `personal` 객체는 받는다). 그 밖의 버전도 지금처럼 `IllegalStateException`
- `@Transactional public void update(Long groupId, UnaryOperator<ModelSetting> change)`: 잠그고 읽은 뒤 바꿔 쓴다. 관리자 저장이 쓴다. 지금 `update(Long, ModelSetting)` private 메서드 이름은 `write` 로 바꾼다
- 클래스 Javadoc 에 v1 로 되돌려 쓰는 까닭을 한 문단 더한다

### 7. `backend/src/test/java/com/bifos/assistant/chat/FakeModelSettingStore.java` 수정

`update(Long, UnaryOperator<ModelSetting>)` 를 덮어 `saves++` 하고 들고 있는 값에 적용한다.

### 8. `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` 수정

`@MockitoBean(types = {...})` 에 `HermesModelProviderClient.class` 를 더한다.

### 8-1. `backend/src/test/java/com/bifos/assistant/testsupport/IntegrationTestIsolation.java` 수정

`reset` 에 `ModelProviderDeclarations` 의 `known`, `askedAt` 를 `ReflectionTestUtils.setField` 로 비우는 줄을 더한다. 공용 컨텍스트에서 앞 검사의 선언 캐시가 다음 검사에 남지 않게 한다(rule-60).

### 9. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/chat/modelchoice/ModelSettingJsonTest.java` 신규: v1 JSON 을 읽으면 `sharedName` null, `personal` 빈 것, 칸은 그대로. 이름도 personal 도 없는 설정은 지금 코드가 쓰던 v1 key 집합(`version`, `tiers`, `defaultTier`, `hidden`)만 담은 고정 기대 문자열과 같게 쓰고 다시 읽으면 같다. 옛 이미지가 읽는 모양을 지키는 검사다. 이름이나 personal 이 있으면 `"version":2` 로 쓰고 다시 읽으면 같다. 버전 3 은 `IllegalStateException`
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesModelProviderClientTest.java` 신규: 서비스 토큰 헤더, 선언 칸 읽기, 필수 칸이 빠진 항목 버림, 500 이면 `HERMES_UNAVAILABLE`
- `backend/src/test/java/com/bifos/assistant/model/provider/ModelProviderDeclarationsTest.java` 신규: 가짜 client 와 `TestClock` 으로 30초 안에는 한 번만 부름, 30초 뒤 다시 부름, 실패하면 마지막 목록 유지, 한 번도 못 읽으면 비어 있음

## 검증

```bash
cd backend && ./gradlew test --tests '*ModelSettingJsonTest' --tests '*HttpHermesModelProviderClientTest' --tests '*ModelProviderDeclarationsTest' --tests '*ModelTierPersistenceTest' --tests '*ModelTierServiceTest' --tests '*TopLevelPackageOrderTest'
cd backend && ./gradlew archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderDeclaration.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesModelProviderClient.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderClient.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/model/provider/application/ModelProviderDeclarations.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/ModelSetting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelSettingStore.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/FakeModelSettingStore.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/IntegrationTestIsolation.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/modelchoice/ModelSettingJsonTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesModelProviderClientTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/model/provider/ModelProviderDeclarationsTest.java` | 신규 |
