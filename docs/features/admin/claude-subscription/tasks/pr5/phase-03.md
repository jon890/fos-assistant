# Phase 03. 실패 종류별 안내, 토큰 거절 표시, 관리자 알림

**Execution profile**: standard

## 목표

개인 구독 범주로 돈 실행이 실패하면 선언의 `failures` 로 종류를 정하고, 대화에 그 안내를 남긴다. 인증 실패는 "인증 실패를 거절로 보는 조건" 을 모두 채울 때만 토큰 항목을 "거절됨" 으로 바꾸고 주인에게 알림 하나를 남긴다. 쓸 수 없음은 다시 쓰기로 플러그인 빠짐을 고치고, 고칠 것이 없었으면 관리자에게 알림 하나를 남긴다.

**범위 외**: 만료 미리 알림(phase 04). 다시 시도와 다른 범주로 돌리기(하지 않는다, 스펙 DECISION13).

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "실패 분류", "인증 실패를 거절로 보는 조건", "토큰 반영" 의 잠금 단락, 설계 DECISION9, DECISION20

- 실행 시작은 `chat/modelchoice/application/ModelExecutionStart.start` 다. 개인 구독 범주(`ResolvedModelTier.category() != null`)는 에이전트 잠금(`AgentProfileChanges.locked`) 안에서 실행 줄을 만든다. 돌려주는 값은 `StartedModelExecution(model, execution)` 이다.
- 대화 실패 갈래는 `chat/turn/application/ChatTurnRunner.runTurn` 의 `executions.fail(..., hermesStatus(result))` 뒤다. 알림 줄은 `ConversationNotices.post(conversationId, text)` 로 남긴다(지금 `IMAGE_UNSUPPORTED_NOTICE` 자리). 맡긴 실행의 실패 갈래는 `orchestration/application/AgentRunner` 의 `!result.succeeded()` 다. 맡긴 실행은 대화 알림 줄을 남기지 않고 토큰 상태와 알림만 처리한다.
- 실패 글은 `RunResult.output()` 에 온다(phase 01 의 실측). `error()` 도 함께 본다.
- 토큰 반영은 `subscription/application/ProviderCredentialReflector` 다. 에이전트마다 `AgentCredentialLocks.with` 안에서 다시 읽고 `HermesModelProviderCredentialClient.putCredential(profile, provider, value, revision)` 을 부른다. 답은 `ModelProviderCredentialWrite(changed, refused, reason)` 다.
- 항목 쓰기는 `subscription/application/ProviderCredentialStore` 가 사용자 행을 잠그고 다시 읽은 뒤 한다(rule-68). `ProviderCredential` 에 `REJECTED` 상태와 `rejectedNoticeAt` 이 이미 있다.
- 알림은 `notification/application/NotificationService` 의 `notify`, `notifyUnlessUnread` 다. `notification.kind` 컬럼은 `VARCHAR(32)`, `target_type` 은 `VARCHAR(20)` 이다.
- 재설정 시각은 서비스 시간대(`shared/config/ServiceTimeProperties.zone()`)로 쓴다. 사용자마다의 시간대 칸은 없다.

## 의도 메모

- 설계의 알림 종류 이름 `SUBSCRIPTION_PROVIDER_UNAVAILABLE` 은 33자라 `kind` 컬럼(32자)에 들어가지 않는다. `SUBSCRIPTION_UNAVAILABLE` 로 쓰고 설계의 그 줄을 같은 PR 에서 고친다. 마이그레이션은 만들지 않는다.
- 알림 갈 곳은 새 `NotificationTargetType` 둘이다. `AI_SUBSCRIPTION`(설정 "AI 구독"), `ADMIN_MODELS`(관리자 "모델"). 둘 다 목록 화면이라 `list()` 가 참이다.
- 실행이 시작할 때 든 `revision` 은 반영기가 메모리에 든 "profile 에 반영됐다고 확인한 번호" 다. Control Plane 을 다시 띄우면 비어 있다가 첫 맞추기에서 채운다. 비어 있으면 거절로 보지 않는다(설계 단계 2, 3).
- port 는 `chat.modelchoice.application.port` 에 둔다(설계 "책임과 경계" 의 port 표). `subscription` 이 구현한다. `ModelCategoryAvailability` 처럼 `ObjectProvider` 로 받는다.
- 다시 쓰기의 답은 셋이다. 자격 없음(아무것도 하지 않음), 바뀜(`changed` 참), 안 바뀜이나 쓰지 못함(`installable` 거짓, 대시보드 거절, 풀지 못함). 쓰지 못함은 관리자에게 알린다. 다시 쓰기는 기존 `write()` 를 쓰지 않는다. `write()` 는 거절 답에서 지우기를 보내는데 실패 처리는 `DELETE` 를 보내지 않는다(설계 "실패 분류" 의 `AUTH`).
- 반영 확인 번호는 (에이전트, 선언) 짝으로 든다.
- 맡긴 실행의 실패는 대화 알림 줄을 남기지 않는다. 대화에는 부모 실행의 결과로 드러난다. 토큰 상태와 관리자 알림은 같다. 대화 줄까지 남길지는 이 PR 에서 정하지 않는다.
- `PROVIDER_BLOCKED` 갈래도 같은 분류를 부른다. 다시 띄운 뒤 결과를 받는 복구 기록(`RecoveredRunRecorder`)은 분류하지 않는다. 그 실행의 대화 turn 이 이미 끝나 알림 줄을 남길 자리가 없다.
- 재설정 시각을 서비스 시간대로 쓰는 것은 설계 "실패 분류" 의 "사용자 시간대" 와 다르다. 사용자마다의 시간대 칸이 없어서다. 설계의 그 줄을 같은 PR 에서 고친다.
- 실패 처리 중 예외는 로그만 남기고 삼킨다. 실행 실패 기록과 원래 예외를 가리지 않는다. 로그에 토큰 값과 예외 메시지를 남기지 않는다.

## 작업 항목

### 1. port `chat/modelchoice/application/port/PersonalCredentialFailures.java` 신규

- `String appliedRevision(Long agentId, String declarationId)`: 반영기가 그 profile 에 반영됐다고 확인한 번호. 없으면 null
- `void authFailed(Long agentId, String declarationId, String revisionAtStart)`
- `void unavailable(Long agentId, String declarationId)`

### 2. 실행 시작이 번호를 든다

`StartedModelExecution` 에 `appliedRevision` 칸을 더하고 지금 두 인자 생성자는 null 로 채운다. `ModelExecutionStart.start` 의 잠금 안 갈래가 `appliedRevision(agent.id(), fresh.category())` 을 읽어 넣는다.

### 3. `chat/modelchoice/application/PersonalRunFailures.java` 신규

`Optional<String> handle(StartedModelExecution<?> started, Agent agent, RunResult result)`.
범주가 없으면 비어 있다. 선언의 `classify(output + "\n" + error)` 가 맞으면 종류에 따라 port 를 부르고(`AUTH` → `authFailed`, `UNAVAILABLE` → `unavailable`), 안내 문구를 돌려준다. `{resetAt}` 은 서비스 시간대의 `M월 d일 HH:mm` 으로 바꾼다. 맞는 항목이 없으면 비어 있고 지금 일반 실패 그대로다.

`ChatTurnRunner` 의 일반 실패 갈래가 결과 안내를 `notices.post` 로 남긴다. `AgentRunner` 의 실패 갈래는 `handle` 을 불러 부수 동작만 하고 안내는 버린다.

### 4. `subscription/application/ProviderCredentialFailures.java` 신규(port 구현)

- `ProviderCredentialReflector` 에 에이전트별로 반영 확인 번호를 드는 메모리 지도를 더한다. `putCredential` 이 거절이 아닌 답을 주면 그 번호를 적고, 지우기에 성공하면 뺀다. 같은 잠금 안이다. 그리고 잠금 안에서 그 에이전트 하나를 지금 항목으로 다시 쓰는 메서드를 둔다. 답은 위 의도 메모의 셋이다.
- `authFailed`: 에이전트 잠금 안에서 에이전트와 주인 항목을 다시 읽는다. 자격이 없거나, 항목이 `ACTIVE` 가 아니거나, `revisionAtStart` 가 비었거나 항목 번호와 다르면 끝낸다. 같으면 다시 쓰고, 안 바뀜(같은 번호의 값이 이미 있음)일 때만 `ProviderCredentialStore.markRejected(ownerId, provider, revision)` 을 부른다. 이 메서드는 한 트랜잭션에서 사용자 행을 잠그고 다시 읽어 같은 번호의 `ACTIVE` 일 때만 `REJECTED` 와 `rejectedNoticeAt` 을 쓰고 `SUBSCRIPTION_TOKEN_REJECTED` 알림(갈 곳 `AI_SUBSCRIPTION`)을 함께 남긴다. `DELETE` 는 보내지 않는다.
- `unavailable`: 잠금 안에서 자격을 다시 읽고 없으면 끝낸다. 다시 써서 바뀜이면 끝낸다. 안 바뀜이나 쓰지 못함이면 주인 그룹의 `ADMIN` 마다 `notifyUnlessUnread(..., SUBSCRIPTION_UNAVAILABLE, 갈 곳 ADMIN_MODELS, 원인 = 선언 id 로 만든 고정 UUID)` 를 한 트랜잭션에서 남긴다.
- 알림 글의 서비스 이름은 선언의 `providerLabel` 에서 온다. 코드에 서비스 이름을 쓰지 않는다.
- 토큰을 넣거나 바꾸면 `ProviderCredential.saved` 가 알림 시각을 비우고 `ACTIVE` 로 돌아간다(지금 동작). 테스트로만 확인한다.

### 5. 알림 종류와 갈 곳

`NotificationKind` 에 `SUBSCRIPTION_TOKEN_REJECTED`, `SUBSCRIPTION_TOKEN_EXPIRING`, `SUBSCRIPTION_UNAVAILABLE` 을, `NotificationTargetType` 에 `AI_SUBSCRIPTION`, `ADMIN_MODELS` 를 더한다. `web/src/lib/notification.ts` 의 두 타입과 `notificationHref` 에 `/settings/ai-subscription`, `/admin/models` 를 더한다. `docs/features/proactive/attention/README.md` 의 "알림 종류" 에 세 줄을 더한다.

### 6. 테스트

- `ProviderCredentialFailuresTest`(가짜 대시보드 클라이언트): 설계 검증 전략 REQ7, REQ8 행의 사례.
  - 같은 번호로 다시 썼고 바뀐 것이 없으면 `REJECTED` 와 알림 하나. 같은 실패가 이어져도 알림은 하나다.
  - 새 값이 데이터베이스에만 커밋되고 profile 에는 옛 번호인 동안 시작한 실행의 인증 실패는 거절이 아니다.
  - 다시 쓰기가 `changed` 참이면(줄 어긋남) 거절이 아니다.
  - 조건 확인 뒤 사용자 행을 잠그기 전에 새 토큰이 저장되면 거절을 쓰지 않는다.
  - 같은 에이전트에 다른 실행이 `RUNNING` 인 동안의 인증 실패가 `DELETE` 를 보내지 않는다.
  - 새 토큰을 넣으면 `ACTIVE` 로 돌아온다.
  - `UNAVAILABLE` 에서 다시 쓰기가 `changed` 참이면 관리자 알림이 없고, 거짓이면 관리자마다 하나, 읽지 않은 채 있으면 늘지 않는다. 자격이 없으면 아무것도 보내지 않는다.
- 같은 테스트: Control Plane 을 다시 띄워 번호가 빈 실행(`revisionAtStart == null`)의 인증 실패는 거절이 아니다. 반영기가 거절이 아닌 답에서만 번호를 적고 지우기 성공 때 뺀다. 겹친 새 저장은 가짜 대시보드 클라이언트의 `putCredential` 안에서 새 토큰을 저장하는 훅으로 재현한다(rule-60, 시간에 기대지 않음). `installable` 거짓이면 관리자 알림이 간다.
- `ProviderCredentialFailuresTest` 안에서: 개인 구독 범주의 시작이 잠금 안에서 반영 확인 번호를 읽어 `StartedModelExecution` 에 넣고, 공용 범주는 null 이다.
- `ChatTurnRunnerPersonalFailureTest`(가짜 Hermes 실패 응답은 실측과 같이 `output` 에 글을 둔다, rule-64. 패턴과 안내는 저장소의 선언 파일을 그대로 읽는다): 개인 구독 실행이 한도(시각 있음, 없음), 인증, 쓸 수 없음, 결제, 과부하 글로 실패하면 실행 줄이 실패이고 대화에 그 안내 알림 줄이 남으며 Hermes 요청이 한 번이다. 재설정 시각은 서비스 시간대로 바뀐다. 맞는 패턴이 없는 실패는 안내 줄을 더하지 않는다. 관리자 알림 수는 `ProviderCredentialFailuresTest` 가 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ProviderCredentialFailuresTest' --tests '*ChatTurnRunnerPersonalFailureTest' --tests '*ProviderCredentialReflectorTest' --tests '*AgentRunner*' --tests '*ChatAttachmentTurnTest'
cd backend && ./gradlew archTest
cd web && node --test test/unit/notification.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/port/PersonalCredentialFailures.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/PersonalRunFailures.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelExecutionStart.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/dto/StartedModelExecution.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialFailures.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialReflector.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationTargetType.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/subscription/domain/ProviderCredential.java` | 수정 (거절됨, 만료 알림 시각) |
| `web/src/lib/notification.ts` | 수정 |
| `docs/features/proactive/attention/README.md` | 수정 |
| `docs/features/admin/claude-subscription/design.md` | 수정 (알림 종류 이름, 재설정 시각의 시간대) |
| `backend/docs/data-schema.md` | 수정 (목록 화면 갈 곳에 두 값) |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialNotices.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerSubmitFailureTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerConnectorContextTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/subscription/ProviderCredentialFailuresTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatTurnRunnerPersonalFailureTest.java` | 신규 |
| `web/test/unit/notification.test.ts` | 수정 |
