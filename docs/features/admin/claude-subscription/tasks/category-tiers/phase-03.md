# Phase 03. 관리자 범주 단계표 읽기와 저장, 공용 목록에서 개인 구독 provider 빼기

**Execution profile**: standard

## 목표

관리자 「모델」 화면이 쓰는 읽기 응답에 공용 범주 이름과 이름 출처, 개인 구독 범주(켜짐, 단계표, 선언의 모델, 설치 가능 여부)를 더하고, 저장이 공용 이름과 개인 구독 범주를 한 트랜잭션으로 쓴다. 공용 범주의 그룹 목록에서 선언의 `hermesProvider` 를 뺀다.

**범위 외**: 사용자 단계 목록 응답(`GET /api/v1/chat/model-tiers`)과 실행 해석(PR2). 화면(phase-04).

## 컨텍스트

**요구사항**: REQ1, REQ16

**근거 문서**: `docs/features/admin/claude-subscription/spec.md` 의 REQ1, REQ16, DECISION36. `docs/features/admin/claude-subscription/design.md` 의 「모델 설정 JSON」, 「보조 호출과 하위 에이전트」 의 공용 실행 표(관리자 화면 줄), 「실패와 일관성」 의 「선언 조회 실패」

- 지금 읽기는 `ModelAdminController.groupModelTiers()` → `ModelTierService.groupTiers(admin)` 이고 저장은 `ChatController.updateGroupModelTiers` → `ModelTierService.saveGroup(user, tiers, defaultTier)` 다. 요청 record 는 `chat/turn/presentation/ChatDtos.java` 의 `UpdateGroupModelTiersRequest` 다.
- `ModelTierService.java` 는 487줄이고 파일 길이 상한이 500 이다. 새 규칙은 새 클래스 `chat/modelchoice/application/GroupModelSettingService.java` 에 둔다. 관리자 읽기 `groupTiers` 는 그 클래스로 옮기고(`GroupModelTiers` 의 칸이 늘어 생성자가 바뀐다), `ModelTierService` 에는 `saveGroup` 의 검증 부분을 꺼낸 메서드 하나만 더한다.
- 공용 목록은 `GroupModelCatalogService.catalogFor(groupId, refresh)` 의 `intersect` 결과다. 숨김 후보(`hideCandidates`)는 바꾸지 않는다.
- phase-02 가 만든 `ModelProviderDeclarations`(`model/provider/application`)와 `ModelSettingStore.update(groupId, UnaryOperator)` 를 쓴다.

## 의도 메모

- 저장 요청의 새 칸 `sharedName`, `personal` 은 null 이면 지금 값을 그대로 둔다. 옛 화면이 보내는 본문이 이름과 개인 구독 범주를 지우지 않게 한다(설계 「범주 고르기」 와 같은 배포 차례 원칙).
- `sharedName` 이 빈 글이면 이름을 지운다(null). 개인 구독 범주를 끄고 칸을 모두 비우면 그 범주를 JSON 에서 뺀다. 둘 다 없으면 v1 로 써서 옛 이미지가 읽는다(설계 「되돌리기」).
- 공용 이름의 기본값은 백엔드가 정하지 않는다. `nameSource`(채운 첫 칸의 provider, 그 칸이 provider 를 비운 옛 정의이거나 모두 비었으면 null)만 내고 화면이 `provider-label.ts` 로 이름을 만든다(설계 DECISION7).
- 개인 구독 칸의 검증은 바뀐 칸만 선언의 모델과 강도로 본다. 끄는 저장은 선언을 읽지 못해도 된다.
- Anthropic 직접 호출 같은 `tokenReaders` provider 는 공용 목록에서 빼지 않는다(설계 DECISION21). 응답에 `tokenReaders` 를 넣어 화면이 안내만 한다.

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java` 수정

`saveGroup` 의 검증 부분(관리자 확인 뒤, `settings.saveTiers` 앞까지)을 `public List<ModelSetting.Stop> validatedTiers(CurrentUser user, List<ModelTierOptions.Tier> tiers)` 로 꺼낸다. `saveGroup` 은 `settings.saveTiers(user.groupId(), validatedTiers(user, tiers), defaultTier)` 가 된다. 동작과 예외는 그대로다. `groupTiers(CurrentUser)` 와 그것만 쓰는 private `stored` 를 지우고 `GroupModelSettingService.read` 로 옮긴다. `ModelTierServiceTest` 의 `groupTiers` 검사 둘(관리자 읽기, 관리자가 아니면 `FORBIDDEN`)은 `GroupModelSettingServiceTest` 로 옮긴다.

### 2. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/GroupModelTiers.java` 수정

칸을 더한다: `String sharedName`, `String nameSource`, `boolean providersRead`, `List<PersonalCategoryView> personal`. 중첩 record `PersonalCategoryView(String id, String categoryName, boolean declared, boolean installable, boolean enabled, List<ModelTierOptions.Tier> tiers, List<ModelProviderDeclaration.Model> models, List<String> tokenReaders)`. 지금 두 칸(`tiers`, `groupDefaultTier`)은 그대로 둔다.

### 3. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelSettingService.java` 신규

- `GroupModelTiers read(CurrentUser admin)`: 관리자가 아니면 `FORBIDDEN`. `ModelTierService.groupTiers` 와 같은 공용 칸에 위 새 칸을 채운다. `personal` 은 읽은 선언과 저장된 범주의 합집합이다. 저장만 되고 선언에 없으면 `declared` 거짓
- `void save(CurrentUser user, List<ModelTierOptions.Tier> tiers, ModelTier defaultTier, String sharedName, Map<String, PersonalCategoryInput> personal)`: 관리자가 아니면 `FORBIDDEN`. 공용 칸은 `modelTiers.validatedTiers` 로 검증한다. 트랜잭션 밖에서 검증을 끝내고 `settings.update` 로 한 번에 쓴다
- `dto/PersonalCategoryInput(boolean enabled, List<ModelTierOptions.Tier> tiers)`(서비스 안의 중첩 타입은 private 이어야 해서 dto 로 둔다). 검증 규칙
  - 칸 다섯이 한 번씩, provider 는 비어야 하고, 모델과 강도는 함께 있거나 함께 없다. 아니면 `VALIDATION_FAILED`
  - 저장된 값과 모델이나 강도가 다른 칸은 선언의 `models` 에 그 모델이 있고 강도가 그 모델의 `efforts` 에 있어야 한다. 선언을 읽지 못했거나 그 id 가 없으면 `VALIDATION_FAILED`
  - 저장된 값이 꺼짐(또는 없음)인데 `enabled` 가 참이면, 곧 켜는 저장이면 선언을 읽었고 그 id 가 있으며 `installable` 이어야 한다. 아니면 `VALIDATION_FAILED`. 이미 켜진 범주를 그대로 둔 저장은 이 조건을 보지 않는다(설계는 켜기만 막는다)
  - `enabled` 가 참이면 채운 칸이 하나 이상이어야 한다
  - 끄고 칸을 모두 비우면 그 범주를 뺀다
- `sharedName` 은 앞뒤 공백을 떼고 64자를 넘으면 `VALIDATION_FAILED`, 빈 글이면 null 로 쓴다

### 4. `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelCatalogService.java` 수정

`catalogFor(groupId, refresh)` 가 `intersect` 결과에서 `ModelProviderDeclarations.personalProviders()` 에 든 slug 를 뺀다. 클래스 Javadoc 에 까닭 한 문장.

### 5. 그룹 저장 경로를 `admin` 으로 옮긴다

`ChatController` 는 생성자를 직접 둔 클래스라 의존을 하나 더하면 생성자를 부르는 테스트 열 곳이 함께 바뀐다. 관리자 전용 저장이기도 해서(rule-84) 경로 `PUT /api/v1/chat/model-tiers/group` 은 그대로 두고 처리기를 `admin` 의 새 컨트롤러로 옮긴다.

- `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java`, `ChatDtos.java`: `updateGroupModelTiers` 와 `UpdateGroupModelTiersRequest`, `ModelTierDefinitionRequest` 를 지운다
- `backend/src/main/java/com/bifos/assistant/admin/model/presentation/ModelAdminDtos.java`: 위 두 record 를 옮기고 `String sharedName`, `Map<String, PersonalCategoryRequest> personal`(둘 다 nullable)을 더한다. `PersonalCategoryRequest(boolean enabled, @NotNull List<@NotNull ModelTierDefinitionRequest> tiers)`
- `backend/src/main/java/com/bifos/assistant/admin/model/presentation/GroupModelTierController.java` 신규: `@RequestMapping("/api/v1/chat")` 의 `PUT /model-tiers/group` 이 첫 줄에서 `requireAdmin` 을 부르고(admin 엔드포인트 규칙) `GroupModelSettingService.save` 를 부른다. 새 칸이 null 이면 null 로 넘긴다

### 6. 그 경로를 쓰는 테스트

- `backend/src/test/java/com/bifos/assistant/chat/ModelTierRequestValidationTest.java`: standalone 구성에 `GroupModelTierController` 를 더해 그룹 저장의 400 검사가 그대로 돈다
- `backend/src/test/java/com/bifos/assistant/admin/model/ModelCatalogRefreshRouteTest.java`: `ModelAdminController` 생성자의 `ModelTierService` 를 `GroupModelSettingService` 로 바꾼다

### 7. `backend/src/main/java/com/bifos/assistant/admin/model/presentation/ModelAdminController.java` 수정

`groupModelTiers()` 가 `GroupModelSettingService.read` 를 부른다.

### 8. 문서

- `backend/docs/data-schema.md` 의 `MODEL` 문단: v2 의 칸(`shared.name`, `shared.tiers`, `personal.<선언 id>`)과 새 칸이 없으면 v1 로 쓴다는 것
- `docs/features/admin/model-usage/README.md` 의 「모델 선택」: 관리자가 공용 범주 이름을 정하고 개인 구독 범주를 켜고 단계표를 정한다는 지금 동작, 공용 그룹 목록에서 개인 구독 provider 를 뺀다는 것. 사용자 쪽은 아직 공용 범주 하나뿐이라는 것

### 9. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/chat/modelchoice/GroupModelSettingServiceTest.java` 신규(가짜 저장소, 가짜 선언, mock `ModelTierService` 대신 실제 `ModelTierService` 를 `ModelTierServiceTest` 의 fixtures 처럼 만든다)
  - v1 설정에서 첫 칸 provider 가 `openai-codex` 면 `nameSource` 가 그 값, 첫 채운 칸의 provider 가 null 이거나 모두 비었으면 null
  - 관리자가 아니면 읽기와 저장 모두 `FORBIDDEN` 이고 저장소가 바뀌지 않는다
  - 선언 목록이 비었거나 읽지 못했을 때 켜기 저장은 `VALIDATION_FAILED`, `installable` 거짓도 같다. 이미 켜진 범주가 있는 그룹에서 선언을 읽지 못하는 동안 공용 이름만 바꾸는 저장은 된다
  - 선언을 읽지 못했으면 읽기 응답의 `providersRead` 가 거짓이고, 읽었는데 선언이 없으면 `providersRead` 참에 `personal` 이 비었다
  - 선언에 없는 모델 id, 그 모델이 받지 않는 강도는 `VALIDATION_FAILED`
  - Instant 에 `haiku`, Medium 에 `sonnet` 을 켜서 저장하면 다시 읽을 때 남고 JSON 이 v2 다
  - `sharedName` 을 `OpenAI` 로 저장하면 읽기에 그대로 나온다. 빈 글로 저장하고 개인 구독 범주를 끄고 비우면 JSON 이 v1 이다
  - `sharedName`, `personal` 이 null 인 저장은 저장된 이름과 범주를 지우지 않는다
- `backend/src/test/java/com/bifos/assistant/chat/modelchoice/GroupModelCatalogServiceTest.java` 수정: 선언의 `hermesProvider` 는 그룹 목록에서 빠지고, `anthropic` 같은 다른 provider 는 남는다
- `GroupModelSettingServiceTest` 에 REQ1 사례를 둔다: 선언이 있지만 개인 구독을 켜지 않은 그룹에서 Anthropic 직접 호출 모델을 공용 단계로 저장하고 다시 읽으면 같고 옛 모양(v1)이다. 그룹 목록은 mock 으로 정한다
- `backend/src/test/java/com/bifos/assistant/chat/ModelTierPersistenceTest.java` 수정: 실제 저장소에서 공용 이름과 개인 구독 범주를 `update` 로 저장하면 v2 한 줄로 남고 다시 읽으면 같으며, 둘을 지우면 v1 로 돌아간다

## 검증

```bash
cd backend && ./gradlew test --tests '*GroupModelSettingServiceTest' --tests '*GroupModelCatalogServiceTest' --tests '*ModelTierPersistenceTest' --tests '*ModelTierServiceTest' --tests '*ModelTierRequestValidationTest' --tests '*ModelSelectionTest'
cd backend && ./gradlew archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/GroupModelTiers.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelSettingService.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/PersonalCategoryInput.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelCatalogService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/model/presentation/ModelAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/model/presentation/GroupModelTierController.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelTierRequestValidationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/model/ModelCatalogRefreshRouteTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/model/presentation/ModelAdminController.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/admin/model-usage/README.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/modelchoice/GroupModelSettingServiceTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/modelchoice/GroupModelCatalogServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelTierPersistenceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelTierServiceTest.java` | 수정 |
