# Phase 02. 중계 주소, 마지막 목록 칸, 등록과 확인, 원격 설치, 옛 갈래 지우기

**Execution profile**: standard

## 목표

원격 바인딩을 중계 주소로 설치하고, 등록과 "연결 다시 확인" 이 원격 서버의 `initialize` 와 `tools/list` 결과를 `relay_tools` 에 쓰게 한다. Control Plane 이 보관 파일로 값을 보내던 옛 갈래를 지운다.

**범위 외**: 중계 경로 자체(phase 03), 옮기기(phase 04). 대시보드의 보관 파일 읽기(PR3c).

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR3 구현 개정", "PR3 원격 중계", "Control Plane 이 부르는 경로", DECISION11, DECISION14

- 중계 주소는 `<gateway-base-url 에서 끝의 /internal/browser-gateway 를 뗀 것>/internal/connector-relay/r<바인딩 번호>.<패딩 없는 base64url HMAC-SHA256>` 이다. 서명할 글은 `v1\nrelay\n<바인딩 번호>`. 서명 비밀은 서버 비밀값 `connector_relay_signing` 이고 처음 쓸 때 만든다. 패턴은 `connector/oauth/application/ConnectorOAuthSigner.java` 의 `secret()` 과 `base()`, 대시보드가 받는 모양은 `connector_remote.py` 의 `REMOTE_RELAY_URL_RE`
- `connector.connection` 은 하위 기능 순서의 맨 아래라 `connector.secret` 을 쓰지 못한다(`backend/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java`). `connection.application` 은 클래스 25개로 상한이다. 그래서 서명은 `connection.infra` 에 두고, 원격 서버를 부르는 일은 `connection.application.port` 의 포트로 두고 `connector.secret.infra` 가 구현한다(`ConnectionOAuth` 포트와 같은 방식)
- 운영 Java 파일은 500줄 상한이다. `ConnectorConnectionService.java` 는 이미 500줄이라 옛 갈래를 지워 자리를 만든다
- `relay_tools` 는 `connector_connection` 의 새 칸(`TEXT NULL`, 비밀 아님)이다. 모양은 `{"v":1,"initialize":<initialize 결과>,"tools":<tools/list 결과>}`. 65535 바이트를 넘으면 확인 실패로 본다

## 의도 메모

- 등록과 확인에서 원격 서버에 직접 붙는 쪽을 골랐다. 대시보드의 `tools` 는 도구 이름과 읽기 표시만 주고 `initialize` 결과를 주지 않는다. 중계도 같은 원격 서버에 붙어야 하므로, Control Plane 이 붙지 못하면 등록을 실패로 두는 것이 맞다
- 칸 없는 원격 플러그인은 지금처럼 `values` 설치(빈 값)로 둔다. 대시보드가 그 `relay_url` 설치를 거절한다
- 지우는 옛 갈래: 카탈로그가 방식을 모를 때 보관 파일에 쓰던 등록(`putVault`), 암호문 없는 연결의 보관 파일 확인(`verifier.vault`, `callWithVault`, `listToolsWithVault`), 실행 밖 호출 전 `runTokenUrl` 로 `k` 를 열던 갈래, 원격 바인딩의 `values` 사본 설치. 암호문이 없는 연결은 확인에서 "다시 등록" 이고 실행 밖 호출은 값 없이 간다. PR2 배포 전에 운영이 옮기기 남음 0 을 확인했다
- 단추 연결 시작의 `transportKnown` 검사와 바인딩 설치의 "암호문 없으면 vault 만" 갈래는 둔다. 해제 전 다시 연결 필요 연결의 바인딩이 설치 실패 표시로 바뀌지 않게 하려는 것이다

## 작업 항목

### 1. 마이그레이션 `relay_tools`

`orch queue reserve --kind migration` 이 낸 경로에 `ALTER TABLE connector_connection ADD COLUMN relay_tools TEXT NULL COMMENT ...` 한 줄. `ConnectorConnection` 에 `relayTools` 칸, `relayTools()`, `recordRelayTools(String)`. 해제(`disconnected`)가 비운다. `recordRelayTools` 는 값이 있던 연결(암호문이나 `vault_stored`)의 목록을 처음 쓸 때 `vault_stored` 를 참으로 둔다. 붙은 바인딩에 사본이 남았을 수 있어서다. 확인이 옮기기보다 먼저 돌거나 원격 purge 가 실패해도 기존 후보 조회로 다시 뽑힌다(critic 막음 1). 새 연결은 두지 않는다. `ConnectorConnectionRepository.findRelayCandidates(disconnected)`: 해제하지 않았고 `relay_tools` 가 빈 연결 번호.

### 2. `connector/connection/infra/ConnectorRelayTokens.java` 신규

`Optional<String> relayUrl(long bindingId)`, `Optional<Long> verify(String token)`(고정 시간 비교, 바인딩 번호). 주소를 만들 수 없거나 비밀을 쓸 수 없으면 빈 값.

### 3. 포트 `connection/application/port/ConnectorRelayProbe.java` 와 구현 `connector/secret/infra/RemoteMcpProbe.java`, 전송 `RemoteMcpTransport.java`

포트: `Optional<String> snapshot(ConnectorRemote remote, Map<String, String> values)`. 구현은 `java.net.http.HttpClient`(redirect 따르지 않음, 연결 10초, 응답 30초)로 헤더 틀에 값을 넣어 `initialize`, `notifications/initialized`, `tools/list`(`nextCursor` 를 5쪽까지 이어 붙인다)를 보내고 session 이 있으면 `DELETE` 로 닫는다. 응답은 JSON 이나 SSE 둘 다 읽는다. 실패는 빈 값이고 경고에는 플러그인 id 와 까닭 낱말만 남긴다. 원격 요청 하나를 보내는 일은 `RemoteMcpTransport` 로 나눠 phase 03 의 중계가 함께 쓴다. 통합 테스트는 포트만 대역으로 둔다(`BackendIntegrationTest` 의 `@MockitoBean`).

### 4. 등록과 확인

`ConnectorConnectionService.register` 는 `manifest.relayed()` 면 확인 도구 뒤에 `snapshot` 을 받고, 못 받으면 `ConnectorErrors.unavailable()` 로 끝낸다. 받은 것은 같은 트랜잭션의 `write` 에서 `recordRelayTools` 로 쓴다. 옛 대시보드 보관 파일 갈래(`putVault`, `secrets.clear`)를 지운다. 확인(`check`)은 암호문이 있을 때만 확인하고(`prepare` 가 `legacyVault` 를 보지 않는다), `relayed()` 면 `ConnectorVerifier.sealed` 뒤에 `snapshot` 을 받아 `recordCheck` 가 확인 통과 때 쓴다. 못 받으면 확인 실패다. `ConnectorVerifier.vault`, `callVault`, `callStored` 의 보관 파일 갈래를 지운다. 암호문 없는 `callStored` 는 `CallResult.failure(ConnectorCallError.UNAVAILABLE)` 다. `recordCheck` 의 "다시 등록" 조건도 `valuesStored()` 대신 `valuesInBody()` 를 본다.

### 5. 원격 설치

`ConnectorBindingAttempt` 에 `relayed` 칸을 더하고 `ConnectorInstallAttempts` 가 `declared.relayed()` 로 채운다. `ConnectorBindingInstalls.bindValues` 는 암호문이 있고 `relayed` 면 `BindValues(relayUrl)`. 주소를 만들 수 없으면 `IllegalStateException`(값 받기 주소가 빌 때와 같다).

### 6. 실행 밖 호출 값

`ConnectorBindingValues.forBinding` 의 `!valuesInBody` 갈래에서 `runTokenUrl` 을 지운다. 값 없이 보낸다.

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/ConnectorSecretsRegistrationTest.java`: "원격 플러그인의 바인딩은 푼 값을 설치 본문에 넣는다" 를 "칸 있는 원격 바인딩은 중계 주소로 설치하고 값을 본문에 넣지 않으며 등록이 relay_tools 를 쓴다" 로 바꾼다. 칸 없는 원격 플러그인은 `values` 설치이고 `relay_tools` 를 받지 않는다. 원격 서버에 붙지 못하면 등록이 실패하고 암호문이 생기지 않는다. 옛 대시보드 사례는 지운다. "옮기기 전 연결은 값 없이 보낸다" 는 `runTokenUrl` 없이 값 없이 보내는지 본다. 확인 사례에 원격 `relay_tools` 갱신을 더한다
- `backend/src/test/java/com/bifos/assistant/connector/secret/infra/RemoteMcpProbeTest.java` 신규: JDK `HttpServer` 대역 원격 서버로 헤더 틀에 값이 들어가고, JSON 과 SSE 응답을 모두 읽고, `nextCursor` 의 다음 쪽을 받고, 401 이면 빈 값이며, 경고 로그에 값과 주소가 없다
- 지운 갈래(`putVault`, `callWithVault`, `listToolsWithVault`, `runTokenUrl`)에 기대던 기존 테스트를 고친다. `connector` 패키지 테스트 전체를 돌려 찾는다
- `ConnectorRelayTokens` 의 서명 왕복과 틀린 서명 거절은 `backend/src/test/java/com/bifos/assistant/connector/ConnectorRelayTokensTest.java` 신규

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.connector.ConnectorSecretsRegistrationTest' --tests 'com.bifos.assistant.connector.secret.infra.RemoteMcpProbeTest' --tests 'com.bifos.assistant.connector.ConnectorRelayTokensTest' --tests 'com.bifos.assistant.connector.*' --tests 'com.bifos.assistant.hermes.*' --tests 'com.bifos.assistant.architecture.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234837__connector_connection_relay_tools.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectorConnection.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorConnectionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorRelayTokens.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/port/ConnectorRelayProbe.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/infra/RemoteMcpProbe.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/infra/RemoteMcpTransport.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/infra/RemoteMcpReply.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/infra/RemoteMcpFailure.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorVerified.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthConnections.java` | 수정 (확인 전 `k` 열기 지우기) |
| `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 (포트 대역) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorVerifier.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorBindingInstalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorInstallAttempts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorBindingAttempt.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorBindingValues.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorSecretsRegistrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/infra/RemoteMcpProbeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionServiceTest.java` | 수정 (지운 갈래에 기대던 사례) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionServiceLockTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorBindingServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorBindingCycleTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthCheckTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorGuardBindingRoundTripTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorBindingHttpFixture.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorRelayTokensTest.java` | 신규 |
