# Phase 02. Control Plane 의 토큰 반영과 맞추기 주기

**Execution profile**: standard

## 목표

토큰을 넣거나 바꾸면 그 사용자의 비공개 에이전트 profile 에 쓰고, 지우면 "지우는 중" 으로 두었다가 도는 실행이 없는 틈에 profile 에서 지운 뒤 항목을 지운다. 뜰 때와 10분마다 모든 에이전트를 있어야 할 상태로 맞춘다.

**범위 외**: 공개 전환과 주인 변경의 port, 새 에이전트 직후 쓰기, 실행 시작 잠금(뒤 PR).

## 컨텍스트

**요구사항**: REQ4, REQ11, REQ12, REQ13

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "토큰 반영", "실패와 일관성".

- 대시보드 클라이언트는 `hermes/infra/HttpHermesModelProviderClient.java` 의 RestClient 와 Bearer 패턴을 따른다.
- 주기 작업은 `connector/connection/application/ConnectorBindingApplier.java` 처럼 `@Scheduled(cron = "${...}")` 와 검사용 `-` 설정을 쓴다.
- 저장은 `ProviderCredentialStore` 가 사용자 줄을 잠그고 다시 읽은 뒤 쓴다(rule-68). 복호화는 `OwnedTextCipher.open` 이고 AAD 는 `ProviderCredentialService.aad` 다.
- 반영 뒤 범주가 보이도록 `ModelOptionsService.refresh(agent)` 로 그 profile 의 목록을 한 번 다시 읽는다.

## 의도 메모

- 에이전트마다 메모리 잠금 하나(`AgentCredentialLocks`)로 차례를 정하고, 보내기 직전에 에이전트와 주인 항목을 다시 읽는다. 트랜잭션 안에서 이 잠금을 기다리지 않는다.
- 선언을 한 번도 읽지 못했으면 주기는 아무것도 보내지 않는다. 선언이 `installable` 이 아니면 쓰기를 건너뛴다.
- 거절(`refused`)을 받으면 경고를 남기고, 도는 실행이 없을 때 `DELETE` 한다.

## 작업 항목

### 1. hermes port

새 port `HermesModelProviderCredentialClient` 에 `putCredential(profile, provider, value, revision)` 과 `deleteCredential(profile, provider)` 를 두고(선언 읽기 port 와 나눠 기존 대역을 건드리지 않는다), 답 record `ModelProviderCredentialWrite(changed, refused, reason)` 를 `hermes.application.dto` 에 둔다. 실패는 `HERMES_UNAVAILABLE`.

### 2. 저장소

`ProviderCredential.removing()`, `ProviderCredentialStore.markRemoving(userId, provider)`(암호문을 비움), `removeIfRemoving(userId, provider, revision)`(잠근 뒤 아직 같은 "지우는 중" 일 때만 지움). `AgentRepository` 에 주인의 지우지 않은 에이전트 목록, `AgentExecutionRepository` 에 `existsByAgentIdAndStatus`.

### 3. `subscription/application/ProviderCredentialReflector.java` (신규)와 `AgentCredentialLocks.java` (신규)

- `reflectOwner(userId)`: 그 사용자의 에이전트마다 선언마다 맞춘다.
- `reconcileAll()`: 지우지 않은 모든 Hermes 에이전트를 맞추고, 사본을 모두 지운 "지우는 중" 항목을 지운다. `ApplicationReadyEvent` 와 `assistant.subscription.reconcile-cron`(10분)이 부른다.
- 에이전트 하나의 규칙: 비공개이고 주인 항목이 "입력됨" 이나 "거절됨" 이면 `PUT`, "지우는 중" 이면 `RUNNING` 실행이 없을 때만 `DELETE`, 그 밖은 `DELETE`.

### 4. `ProviderCredentialService`

저장한 뒤 `reflectOwner` 를 부른다(실패는 경고). 지우기는 `markRemoving` 뒤 `reflectOwner` 를 부른다.

### 5. 사용자 정리 `ProviderCredentialUserPurge`

저장된 항목의 선언마다 그 사용자의 지우지 않은 에이전트 profile 에 `DELETE` 를 보낸 뒤 칸을 비운다. 정리 트랜잭션 안이라 에이전트 잠금은 시도만 하고, 잡지 못하거나 지우기가 실패하면 예외를 던져 정리가 다음 차례에 다시 한다.

### 6. 테스트 `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialReflectorTest.java` (신규)

대역 클라이언트로 본다. 비공개 에이전트에만 `PUT` 이 가고 값이 원문, 공개 에이전트와 다른 사용자 에이전트는 `DELETE`, `RUNNING` 실행이 있으면 지우기를 미루고 끝난 뒤 지우며 항목이 사라짐, 지우는 중에 새로 넣으면 지우지 않음, `refused` 면 `DELETE`, 선언을 읽지 못하면 아무것도 보내지 않음, 로그에 값이 없음, 정리 참여자가 에이전트마다 `DELETE` 를 보낸 뒤 칸을 비우고 실패하면 칸을 남김. `HttpHermesModelProviderCredentialClientTest` 가 HTTP 모양을 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*subscription*' --tests '*HttpHermesModelProvider*'
cd backend && ./gradlew archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesModelProviderCredentialClient.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderCredentialWrite.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderCredentialClient.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/config/SubscriptionProperties.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialUserPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/infra/ProviderCredentialRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesModelProviderCredentialClientTest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/domain/ProviderCredential.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialReflector.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/AgentCredentialLocks.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/agent/infra/AgentRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/application-test.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialReflectorTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/subscription/AiSubscriptionTest.java` | 수정 |
