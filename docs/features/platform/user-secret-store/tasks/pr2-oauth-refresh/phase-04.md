# Phase 04. 단추 연결의 흐름과 갱신, 취소가 refresh token 을 암호문 칸에서 쓴다

**Execution profile**: standard

## 목표

새 단추 연결은 대시보드에 파일을 남기지 않고 refresh token 을 연결 줄 암호문의 `oauth` 칸에 쓴다. 갱신과 취소는 그 칸의 refresh token 을 요청에 넣고, 갱신이 바꾼 refresh token 을 같은 칸에 쓴다.

**범위 외**: 토큰 통로의 `k` 열림과 `d` 표식, 옮기기(phase 05).

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR2 단추 연결", `docs/features/connectors/connector-oauth/design.md` 의 "흐름", "갱신 주기", "끊김과 알림"

- `connector/oauth/application/ConnectorOAuthFlows.java`: `start` 가 대시보드 begin 으로 `nonce` 를 받고, `exchanged` 가 exchange, 확인 도구, commit 순서로 돈다. `flow.values() == null` 이 옛 대시보드(카탈로그에 `transport` 없음) 갈래다
- `connector/oauth/application/ConnectorOAuthTokens.java`: `refresh(connection)` 이 `oauth.refresh(vault, connectorId, credentials)` 로 파일 갱신을 부른다. 연결마다 `locks` 로 한 번에 하나, `generations` 로 다시 연결 뒤 늦은 응답을 버린다
- `connector/oauth/application/ConnectorOAuthConnections.java`: `revoke` 가 `oauth.revoke(vault, connectorId, credentials, null)` 을 부른다. `ConnectorConnectionService.disconnect` 가 바인딩을 뗀 뒤, 암호문을 비우기 전에 부른다
- `connector/oauth/application/ConnectorOAuthSigning.java`: 서명 비밀을 새로 만들고 연결마다 대시보드 `token-url` 로 OAuth 파일의 통로 주소를 다시 쓴다
- PR2 대시보드가 먼저 배포된다. 그래서 새 Control Plane 은 옛 대시보드 갈래가 필요 없다

## 의도 메모

- `nonce` 는 Control Plane 이 `signer.newRandom()` 으로 만든다. 상태 값 서명, `p` 표식, 대기 칸 key 에 지금처럼 쓴다. 대시보드 begin 은 부르지 않는다
- 실패한 흐름의 discard 는 지금처럼 부른다. 대기 파일이 없어도 대시보드가 GitHub access token 하나만 취소한다(`docs/features/connectors/connector-oauth/design.md` 의 "취소 범위"). 설계의 "새 Control Plane 은 discard 를 부르지 않는다" 는 phase 05 가 이렇게 고쳐 적는다
- 아직 옮기지 않은 단추 연결(암호문에 `oauth` 가 없음)은 지금처럼 파일 갈래로 갱신하고 취소한다. Control Plane 이 뜬 직후 옮기기가 돌기 전에도 끊기지 않게 하려는 것이다. 옮기기가 `oauth` 를 쓰면 새 갈래로 넘어간다
- 갱신이 바꾼 refresh token 은 갱신 잠금 안에서, 주인 행을 잠근 트랜잭션으로 쓴다. 그 사이 다시 연결해 `generations` 가 바뀌었거나 해제됐으면 쓰지 않는다. 쓰지 못하면 그 갱신은 `UNAVAILABLE` 이고 access token 을 현재 칸에 두지 않는다. GitHub 은 옛 refresh token 이 이미 무효라 다음 갱신이 다시 연결 필요로 드러난다(설계 "PR2 단추 연결" 의 갱신 줄과 같은 위험)
- 겹친 흐름: 지금은 나중 begin 이 대기 파일의 `nonce` 를 덮어 앞 흐름의 commit 이 대시보드 409(`ConnectorOAuthFlowConflict`)로 `SUPERSEDED` 가 됐다. 대기 파일이 없어지므로 Control Plane 이 연결마다 마지막으로 시작한 흐름의 `nonce` 를 메모리(`latest`, 연결 번호 key)에 두고, store 콜백 안(주인 행 잠금 안)에서 그 흐름의 `nonce` 가 마지막이 아니면 `ConnectorOAuthFlowConflict` 를 던져 지금처럼 `SUPERSEDED` 로 끝낸다. 나중에 시작한 흐름이 이긴다는 규칙(`docs/features/connectors/connector-oauth/design.md` 의 "동시 돌아오기")이 그대로다. 같은 흐름의 `REAUTHORIZE` 는 같은 `nonce` 라 덮지 않는다
- 서명 비밀을 새로 만들면 통로 주소는 값 받기 응답과 실행 밖 호출 본문에서 매번 새로 만들어지므로 다시 쓸 파일이 없다. 관리자 화면의 응답 모양(`ConnectorOAuthSigningRewrite`)은 그대로 두고 `total` 은 대상 연결 수, `failed` 는 0 으로 답한다. 아직 옮기지 않은 연결의 OAuth 파일 통로 주소는 낡지만, 그 주소는 `oauth: current` call(옮기기 전 실행 밖 호출)만 쓰고 옮기기가 곧 그 파일을 지운다. 받아들인다

## 작업 항목

### 1. `ConnectorOAuthFlows`

- 필드 `Map<Long, String> latest` 를 둔다. `start` 가 흐름을 기억할 때 그 연결의 값을 새 `nonce` 로 바꾼다. 확인 실패, 거절, 성공으로 흐름이 끝나면 값이 그 `nonce` 일 때만 지운다(`remove(id, nonce)`)
- `start`: 카탈로그가 `transport` 를 알려 주지 않으면 `CONNECTOR_UNAVAILABLE` 로 끝낸다(새 대시보드가 먼저 배포된다). `secrets.requireAvailable()` 을 늘 부르고, begin 대신 `signer.newRandom()` 을 `nonce` 로 쓴다. `Flow.values` 는 늘 있다
- `exchanged`: `oauth.exchangeStateless` 를 부르고 `Grant` 의 refresh token 과 받은 scope 를 `Flow` 에 이어 쓸 수 있게 지역 값으로 둔다. 확인 도구는 `verifier.stored(..., pendingUrl)` 하나다. store 콜백은 먼저 `latest` 가 이 흐름의 `nonce` 인지 보고 아니면 `ConnectorOAuthFlowConflict` 를 던진다. 그다음 `secrets.seal(connection, flow.values(), new OAuthGrant(provider, refreshToken, grantedScopes))` 를 쓰고 대시보드 commit 은 부르지 않는다. 옛 갈래(`verifier.vault(..., PENDING)`, `oauth.commit`, `secrets.clear`)를 지운다. `store(..., vaultStored)` 인자는 거짓이다
- discard 는 지금처럼 부른다

### 2. `ConnectorOAuthTokens`

- `refresh(ConnectorConnection)`: `secrets.openSecrets(connection)` 의 `oauth` 가 있으면 `oauth.refresh(vault, connectorId, credentials, refreshToken)` 을 부르고, 성공한 답의 refresh token 이 다르면 `persistRotated(connection, generation, rotated)` 로 쓴다. 없으면 지금처럼 파일 갈래다. 암호문을 풀지 못하면 `UNAVAILABLE`
- `persistRotated`: 새 의존 `ConnectorSecretStore`, `ConnectorBindingService`(주인 잠금 `lockOwner`), `TransactionTemplate`(`ConnectorOAuthFlows` 와 같이 Spring Boot 기본 bean)을 받는다. 트랜잭션 안에서 `lockOwner(userId)` 뒤 연결을 다시 읽고 암호문을 다시 풀어, 해제되지 않았고 `generations` 가 같고 저장된 refresh token 이 이번에 보낸 값과 같을 때만 `secrets.seal(connection, 다시 푼 values, oauth.withRefreshToken(rotated))` 을 쓴다. 조건이 틀리거나 예외면 거짓이고, 그 갱신은 `UNAVAILABLE` 로 끝내며 access token 을 현재 칸에 두지 않는다
- 연결별 갱신 잠금을 밖에서 잡을 수 있게 `public <T> T underRefreshLock(long connectionId, Supplier<T> work)` 를 더한다. 지금 `refresh(connectionId, ahead)` 의 `synchronized (locks.computeIfAbsent(...))` 와 같은 잠금 객체다. phase 05 의 옮기기가 쓴다
- 지금 결과별 처리(`GRANT_REVOKED`, `APP_REJECTED`, `MISSING`)는 그대로다

### 3. `ConnectorOAuthConnections.revoke`

암호문의 `oauth` 가 있으면 `oauth.revoke(vault, connectorId, credentials, null, refreshToken)` 이고 없으면 지금 파일 갈래다. 풀지 못하면 `FAILED` 다. 공유 앱 판정은 그대로다.

### 4. `ConnectorOAuthSigning`

`regenerate` 는 서명 비밀만 새로 만들고 대시보드를 부르지 않는다. 반환값은 위 의도 메모대로다. `rewrite` 와 쓰지 않는 의존을 지운다. 클래스 머리 주석을 고친다.

### 5. 포트 정리

`HermesConnectorOAuthClient` 와 HTTP 클라이언트에서 `begin`, `beginValuesInRequest`, `commit`, `commitValuesInRequest`, `replaceTokenUrl` 을 지운다. `ConnectorOAuth.VaultAccess.PENDING` 을 지운다(쓰는 곳은 `ConnectorOAuthFlows` 의 옛 갈래뿐이다). `HttpHermesConnectorClientTest` 의 `VaultAccess.PENDING` 사례(1412줄 근처)를 지운다.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthFlowTest.java`: 돌아오기가 begin 과 commit 없이 연결을 만들고 암호문의 `oauth` 에 refresh token 과 scope 가 있다. 확인 실패와 거절의 지금 사례가 그대로 통과한다. 겹친 흐름 사례(지금 `commit` 의 409 를 흉내 내는 358줄 근처)는 "같은 연결로 두 흐름을 시작하고 앞 흐름이 먼저 돌아오면 `SUPERSEDED`, 나중 흐름은 `CONNECTED`" 로 바꾼다. 카탈로그에 `transport` 가 없으면 시작이 끝난다. 실패한 흐름이 discard 를 부른다
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthTokenTest.java`: `oauth` 가 있는 연결의 갱신이 그 refresh token 을 보내고, 바뀐 값을 암호문에 쓰며 다음 갱신이 그 값을 보낸다. 같은 값이면 쓰지 않는다. 갱신 중 다시 연결하면 바뀐 값을 쓰지 않는다. 바뀐 값을 쓰지 못하면(KEK 없음을 흉내 내거나 저장된 값이 달라짐) 결과가 `UNAVAILABLE` 이고 현재 칸이 비어 있다. `oauth` 가 없는 연결은 파일 갈래를 부른다
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthRevokeTest.java`: 해제가 암호문의 refresh token 으로 취소한다. `oauth` 없는 연결은 파일 갈래다
- `backend/src/test/java/com/bifos/assistant/admin/secret/ConnectorOAuthSigningAdminControllerTest.java`: 새로 만들기가 대시보드를 부르지 않고 대상 수를 답한다
- 각 테스트에서 refresh token 과 access token 이 로그 출력과 응답에 없는지 본다(지금 테스트의 출력 확인 방식을 따른다)

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ConnectorOAuthFlowTest' --tests '*ConnectorOAuthTokenTest' --tests '*ConnectorOAuthRevokeTest' --tests '*ConnectorOAuthCheckTest' --tests '*ConnectorOAuthSigningAdminControllerTest' --tests '*ConnectorOAuthCompleteAutoSpecialistTest' --tests '*HttpHermesConnectorOAuthClientTest' --tests '*HttpHermesConnectorClientTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthFlows.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthTokens.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthConnections.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthSigning.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorOAuthClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorOAuthClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorOAuth.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthFlowTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthTokenTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthRevokeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/secret/ConnectorOAuthSigningAdminControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorOAuthClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
