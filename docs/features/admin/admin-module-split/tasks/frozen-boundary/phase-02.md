# Phase 02. 관리자가 기능 dto 만 쓰게 하고 얼림을 없앤다

**Execution profile**: standard

## 목표

남은 얼린 10줄을 기능의 application 과 application.dto 로 옮기고, `ADMIN_USES_ONLY_FEATURE_APPLICATION` 을 얼림 없이 위반 0 으로 돌린다. 관리자 API 의 응답 JSON 필드는 바꾸지 않는다.

**범위 외**: Gradle 모듈 분리, 웹 패키지 분리, `requireAdmin` 을 관리자 밖에서 부르는 다른 얼린 기록.

## 컨텍스트

얼린 줄의 남은 의존은 다섯이다.

- `AgentAdminService` 가 `AgentConnectorBindings`, `Agent`, `AgentRepository`, `AppUser`, `AppUserRepository` 를 쓴다.
- `AgentAdminDtos` 가 `Agent` 를 쓴다.
- `AgentTokenAdminDtos` 가 `AgentToken` 을 두 경로로 쓴다. 발급 응답과 목록이다.
- `PeopleAdminDtos` 가 `AllowedPerson` 을 쓴다.
- `ToolsetAdminDtos` 가 `AgentToolPolicy` 를 쓴다. 소스에 import 는 없고 `AgentToolView.tier()` 의 반환 타입이 정책 클래스다.

`AgentAdminService` 와 `AgentCreateCommand`, `AgentUpdateCommand` 는 `admin.agent` 에 둔다. `AGENT_ADMIN_APPLICATION_PLACEMENT` 가 이 위치를 강제한다. 서비스를 `agent.application` 으로 옮기면 그 검사의 거절 사례가 된다.

최신 수정 명령 `AgentUpdateCommand` 에는 주인 메일이 없다. 주인을 바꾸는 필드를 입력 dto 에 넣지 않는다(ADR-20261205 / no-owner-change).

`quality` 가 이미 `agent` 를 의존한다. `agent.application` 이 `EvaluationUserService` 를 부르면 최상위 패키지 순환이 생긴다. 평가 사용자 번호는 관리자 서비스가 읽어 수정 dto 의 `Long` 으로 넘긴다.

`agent.application` 직하 클래스는 19개, `user.application` 은 4개, `mcp.application` 은 26개다. 상한은 30이다. 새 서비스는 `agent.application` 에 하나, `user.application` 에 하나만 둔다. mcp 와 people 에는 서비스 클래스를 추가하지 않는다.

등록의 현재 순서는 중복 코드 검사, 주인 번호 조회, 주소 확인, 그룹 안전 확인, 저장, 실행 공간 키 갱신, 커밋 뒤 기본 도구 예약이다. 주인 번호를 관리자 서비스가 먼저 찾으면 없는 사용자 오류가 중복 코드 오류보다 먼저 난다. 입력 dto 는 주인 메일을 가지고, 기능 서비스가 중복 코드 검사 다음에 `UserIds` 를 부른다. 저장되는 값은 번호다.

수정 트랜잭션은 `AgentProfileChanges.update` 가 연다. `create` 에만 `@Transactional` 이 있다. 기능 서비스의 `register` 가 그 애너테이션을 갖고, `revise` 는 `profileChanges.update` 를 그대로 부른다. 관리자 서비스는 트랜잭션을 열지 않는다.

**요구사항**: REQ2, REQ5

**근거 문서**: `docs/features/admin/admin-module-split/spec.md`, `docs/features/admin/admin-module-split/design.md`, `docs/code-rules/rule-81.md`, `backend/docs/code-architecture.md`

## 의도 메모

- 응답 JSON 필드 이름과 값 변환(enum 은 이름, color 는 null 가능, runtime 은 `runtimeName`)은 `AdminAgentView` 와 같게 유지한다.
- 등록 응답의 primary 는 지금처럼 false 다.
- 담당 경로 밖의 `backend/docs/code-architecture.md` 와 `docs/code-rules/rule-81.md` 는 설계가 이 경계와 얼림 문구를 바꾸므로 이 커밋에서 고친다.
- `AgentToolPolicy` 클래스는 domain 에 남긴다. 관리자로 나가는 등급만 문자열이다.

## 작업 항목

### 1. 사용자 번호 조회

`backend/src/main/java/com/bifos/assistant/user/application/UserIds.java` 를 만든다. `@Service` 이고 `AppUserRepository.findByEmail` 만 부른다. `Long idByEmail(String email)` 은 없으면 `ApiException(ErrorCode.VALIDATION_FAILED, "no such user")` 를 던지고, 있으면 `id()` 를 돌려준다. 빈 메일 처리는 넣지 않는다.

### 2. 에이전트 등록 기능 서비스와 dto

`backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentRegistration.java` record. 필드는 `code`, `name`, `hermesProfile`, `apiBaseUrl`, `costMode`, `credentialScope`, `visibility`, `ownerEmail`. 타입은 `AgentCreateCommand` 와 같다.

`backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentRevision.java` record. 필드는 `enabled`, `visibility`, `apiBaseUrl`, `proactiveCheckWritesAllowed`, `runtime`, `adminId`, `evaluationUserId`. `adminId` 와 `evaluationUserId` 는 `Long` 이고 null 일 수 있다. `CurrentUser` 는 넣지 않는다.

`backend/src/main/java/com/bifos/assistant/agent/application/dto/ManagedAgent.java` record. `AdminAgentView` 와 같은 필드를 문자열과 값으로 가진다. `costMode`, `credentialScope`, `visibility`, `color` 는 enum 이름이고 color 는 null 일 수 있다. `runtime` 은 `Agent.runtimeName()` 이다. static `of(Agent agent, boolean connectorRemoved, boolean primary)`.

`backend/src/main/java/com/bifos/assistant/agent/application/AgentRegistrationService.java`. 의존은 지금 `AgentAdminService` 가 쓰는 `AgentRepository`, `AgentLifecycleService`, `AgentEndpointProbe`, `AgentConnectorBindings`, `AgentRuntimeSetting`, `AgentDefaultToolsets`, `AgentProfileChanges`, `UserIds`, `AgentCapabilitiesReader`, `PrimaryAgents` 다. `EvaluationUserService` 는 넣지 않는다.

- `register(AgentRegistration)` 는 `@Transactional` 이고 지금의 `create` 본문을 그대로 옮긴다. 주인 번호는 빈 메일이면 PRIVATE 거절(`a private agent needs an owner`)과 GROUP null 을 유지하고, 메일이 있으면 `UserIds.idByEmail` 을 부른다. 반환은 `ManagedAgent.of(saved, false, false)`.
- `list()` 는 지우지 않은 에이전트를 `ManagedAgent` 로 바꾼다. `connectorRemoved` 는 `AgentCapabilitiesReader.read` 의 결과에서 지금 컨트롤러가 읽는 필드와 같게 채운다. `primary` 는 `PrimaryAgents.ownersPrimaryIds` 에 그 에이전트 id 가 있으면 true 다.
- `revise(String code, AgentRevision)` 는 지금의 `update` 와 `updateLocked` 를 옮긴다. `runtimeSetting.apply` 의 관리자 번호와 평가 사용자 번호는 revision 의 Long 을 쓴다. 반환 `ManagedAgent` 의 primary 는 저장 뒤 `ownersPrimaryIds` 로 채운다.

### 3. 관리자 에이전트 어댑터

`AgentAdminService` 는 `AgentRegistrationService` 와 `EvaluationUserService` 만 의존한다. `create` 는 명령을 `AgentRegistration` 으로 바꿔 `register` 를 부른다. `list` 는 `list` 를 부른다. `update` 는 명령의 `CurrentUser` 에서 `adminId` 를 꺼내고, admin 이 있으면 `evaluationUsers.idIn(admin.groupId())` 로 `evaluationUserId` 를 채워 `revise` 를 부른다. `@Transactional` 을 붙이지 않는다. 반환은 `ManagedAgent` 다.

`AgentAdminController` 생성자는 `AgentAdminService`, `CurrentUserProvider` 만 받는다. `AgentCapabilitiesReader` 와 `PrimaryAgents` 필드를 뺀다. `create`, `list`, `update` 는 `ManagedAgent` 를 `AdminAgentView` 로 바꾼다.

`AgentAdminDtos.AdminAgentView` 는 `Agent` 대신 `ManagedAgent` 로 `from` 을 만든다. `list` 와 `updated` 도우미가 엔티티를 받으면 지운다. JSON 필드 이름은 유지한다.

### 4. 토큰 보임 값

`backend/src/main/java/com/bifos/assistant/mcp/application/dto/AgentTokenView.java` record. 필드는 `id`, `profileName`, `label`, `createdAt`, `lastUsedAt`, `revokedAt`. static `of(AgentToken)`.

`IssuedToken` 은 `AgentTokenView token` 과 `rawToken` 을 가진다. `profileName()` 은 view 에서 읽는다. `AgentTokenService.issue` 가 view 로 감싸고, `list` 는 `List<AgentTokenView>` 를 돌려준다.

`AgentTokenAdminDtos` 는 `AgentToken` 을 쓰지 않는다. `IssuedTokenResponse.from` 과 `TokenResponse.from` 은 view 의 접근자를 쓴다. 컨트롤러의 `list` 매핑 대상만 view 로 바꾼다.

### 5. 사람 보임 값

`backend/src/main/java/com/bifos/assistant/people/application/dto/PersonSnapshot.java` record. 접근자는 `id`, `email`, `displayName`, `hermesProfile`, `enabled`, `lastLoginAt`, `purgeScheduledAt`. static `of(AllowedPerson)`.

`PersonAccess` 의 첫 컴포넌트를 `PersonSnapshot` 으로 바꾼다. `PersonAccessService` 가 엔티티를 잠그고 바꾸는 코드는 그대로 두고, `PersonAccess` 를 만들 때만 snapshot 으로 감싼다.

`PersonRegistrar.register` 의 반환을 `PersonSnapshot` 으로 바꾼다. `PeopleAdminController.create` 와 `PeopleAdminDtos` 는 snapshot 만 쓴다. `AllowedPerson` import 를 관리자 클래스에서 뺀다.

### 6. 도구 등급 문자열

`AgentToolView.tier` 타입을 `String` 으로 바꾼다. `AgentToolService` 가 `AgentToolPolicy.tierOf(...).name()` 을 넣어 만든다. `AgentDtos.ToolsetView.from` 과 `ToolsetAdminDtos` 의 `source.tier().name()` 을 `source.tier()` 로 바꾼다. `AgentToolPolicy` 는 domain 에 둔다.

### 7. 얼림 제거와 문서

`ArchitectureRulesTest.adminUsesOnlyFeatureApplication` 에서 `FreezingArchRule.freeze(...)` 를 벗기고 규칙을 바로 `check` 한다. 표시 이름에서 새로 생긴 위반만 본다는 뜻이 있으면 그 뜻을 빼 규칙 이름과 맞춘다.

`backend/config/archunit/store/e1be49e6-a286-4c59-8ec4-4ca4590de81e` 파일을 삭제한다. `backend/config/archunit/store/stored.rules` 에서 이 UUID 줄을 삭제한다.

`backend/docs/code-architecture.md` 의 `ADMIN_USES_ONLY_FEATURE_APPLICATION` 기준 파일 칸을 얼림이 아닌 값으로 고친다. 에이전트 관리자 등록 절은 기능 서비스가 저장, 실행 공간 키, 커밋 뒤 기본 도구를 맡고 관리자 서비스는 명령과 평가 사용자 번호만 넘긴다고 고친다.

`docs/code-rules/rule-81.md` 의 기준 파일에 남은 줄을 후속 작업으로 줄인다는 문장은, 이 규칙에 얼린 줄이 없다고 고친다.

### 8. 테스트 생성자

아래 테스트는 새 생성자에 맞춘다. JSON 과 오류 코드 기대값은 바꾸지 않는다. 엔티티에 대한 `save` 검증은 `AgentRegistrationService` 에 넣은 mock 으로 유지한다.

- `backend/src/test/java/com/bifos/assistant/agent/AgentAdminServiceTest.java`
- `backend/src/test/java/com/bifos/assistant/agent/AgentApiBaseUrlUpdateTest.java`
- `backend/src/test/java/com/bifos/assistant/agent/AgentProactiveCheckWritesAdminTest.java`
- `backend/src/test/java/com/bifos/assistant/people/PersonRegistrarTest.java`
- `backend/src/test/java/com/bifos/assistant/people/HermesProfileProvisionerTest.java` 의 `IssuedToken` 생성. mock 엔티티 대신 `AgentTokenView` 실값을 넣는다.

`AgentProactiveCheckWritesAdminTest` 의 목록 JSON 이 primary true 를 기대하면, 그 계산에 쓰는 `PrimaryAgents` 와 프로필 조회를 `AgentRegistrationService` 에 넣는다.

## 검증

정상 경로는 관리자 목록 JSON 의 필드가 그대로인 것이고, 실패 경로는 중복 코드와 연결이 붙은 에이전트의 그룹 변경이 같은 오류로 거절되는 것이다. 구조 검사는 얼림 없이 통과해야 한다.

```bash
HEAVY_SLOTS=2 orch slot heavy -- ./backend/gradlew -p backend test --tests com.bifos.assistant.architecture.ArchitectureRulesTest.adminUsesOnlyFeatureApplication --tests com.bifos.assistant.agent.AgentAdminServiceTest --tests com.bifos.assistant.agent.AgentApiBaseUrlUpdateTest --tests com.bifos.assistant.agent.AgentProactiveCheckWritesAdminTest --tests com.bifos.assistant.people.PersonRegistrarTest --tests com.bifos.assistant.people.HermesProfileProvisionerTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/user/application/UserIds.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentRegistrationService.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentRegistration.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentRevision.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/ManagedAgent.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/dto/AgentTokenView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/people/application/dto/PersonSnapshot.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/application/AgentAdminService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/presentation/AgentAdminController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/agent/presentation/AgentAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/AgentTokenService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/dto/IssuedToken.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/mcp/presentation/AgentTokenAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/application/PersonAccessService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/application/PersonRegistrar.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/people/application/dto/PersonAccess.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/people/presentation/PeopleAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/people/presentation/PeopleAdminController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentToolView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/presentation/AgentDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/toolset/presentation/ToolsetAdminDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/ArchitectureRulesTest.java` | 수정 |
| `backend/config/archunit/store/stored.rules` | 수정 |
| `backend/config/archunit/store/e1be49e6-a286-4c59-8ec4-4ca4590de81e` | 삭제 |
| `backend/docs/code-architecture.md` | 수정 |
| `docs/code-rules/rule-81.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentAdminServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentApiBaseUrlUpdateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentProactiveCheckWritesAdminTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/people/PersonRegistrarTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/people/HermesProfileProvisionerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/people/FirstAdminBootstrapTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialReflectorTest.java` | 수정 |
