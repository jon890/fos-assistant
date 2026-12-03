# Phase 03. Control Plane 의 대시보드 클라이언트와 암호문 JSON 의 `oauth` 칸

**Execution profile**: standard

## 목표

Control Plane 이 phase 01 의 새 대시보드 본문을 보내고 받을 수 있게 포트와 HTTP 클라이언트를 넓히고, 연결 줄 암호문 JSON 에 `oauth` 칸을 읽고 쓴다.

**범위 외**: 흐름, 갱신, 통로, 옮기기의 동작 변경(phase 04, 05). 이 phase 는 새 메서드를 더하고 지금 호출처는 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "값 보관", "PR2 단추 연결"

- `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorOAuthClient.java` 와 `hermes/infra/HttpHermesConnectorOAuthClient.java`: 대시보드 `/api/connector-oauth/<action>` 클라이언트. `Token` 은 `hermes/application/dto/ConnectorOAuth.java` 의 record 다
- `hermes/application/port/HermesConnectorSecretsClient.java` 와 `hermes/infra/HttpHermesConnectorSecretsClient.java`: export, purge
- `connector/connection/infra/ConnectorSecretStore.java`: `{"v":1,"values":{...}}` 를 감싸고 푼다. `open` 은 값 사전만 돌려준다. 모르는 모양은 `IllegalStateException`
- 대시보드 계약은 phase 01 의 표다

## 의도 메모

- 암호문 JSON 의 버전 `v` 는 1 그대로 둔다. `oauth` 는 선택 칸이고, 설계 "값 보관" 의 모양이 처음부터 그 칸을 두었다. 옛 Control Plane(PR1b)은 `values` 만 읽어 `oauth` 가 있어도 풀린다
- `seal(connection, values)` 는 `oauth` 칸 없이 쓴다. 붙여 넣기 등록이 단추 연결을 붙여 넣기로 바꿀 때 refresh token 이 남지 않는다(지금 OAuth 파일을 지우는 것과 같다)
- 포트에서 `begin`, `beginValuesInRequest`, `commit`, `commitValuesInRequest`, `replaceTokenUrl` 은 phase 04 가 호출을 지운 뒤 지운다. 이 phase 에서는 두어 컴파일을 유지한다

## 작업 항목

### 1. `connector/connection/domain/ConnectionSecrets.java` (신규)

`record ConnectionSecrets(Map<String, String> values, OAuthGrant oauth)` 와 안쪽 `record OAuthGrant(String provider, String refreshToken, List<String> grantedScopes)`. 둘 다 `toString` 이 값을 가린다. `withOAuth(OAuthGrant)` 와 `withRefreshToken(String)` 도우미를 둔다.

### 2. `ConnectorSecretStore`

- `seal(ConnectorConnection, Map<String,String> values, OAuthGrant oauth)` 를 더하고 지금 `seal(connection, values)` 는 `oauth` 없이 이것을 부른다
- `openSecrets(long connectionId, long userId)` 와 `openSecrets(ConnectorConnection)` 은 `Optional<ConnectionSecrets>` 다. 지금 `open` 은 그 `values` 를 돌려주게 바꾼다
- `oauth` 칸은 provider, refresh_token(빈 글 아님), granted_scopes(문자열 배열)를 받는다. 모양이 틀리면 `IllegalStateException`

### 3. `ConnectorOAuth` dto 와 `HermesConnectorOAuthClient`

- dto 에 `record Grant(Token token, String refreshToken, List<String> grantedScopes)` 를 더한다. `toString` 은 outcome 만 쓴다
- 포트에 `Grant exchangeStateless(Exchange request)`, `Grant refresh(String vault, String connectorId, Credentials credentials, String refreshToken)`, `Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken, String refreshToken)` 를 더한다
- HTTP 클라이언트: exchange 에 `stateless: true` 를 넣고 응답의 `refresh_token`(필수, 빈 글이면 `UNAVAILABLE`)과 `granted_scopes`(문자열 배열, 없으면 빈 목록)를 읽는다. 갱신은 본문에 `refresh_token` 을 넣고 응답의 `refresh_token` 을 읽는다. 없으면 보낸 값으로 본다. 취소는 본문에 `refresh_token` 을 넣는다

### 4. `HermesConnectorSecretsClient`

- `Exported` 에 `ExportedOAuth oauth`(provider, refreshToken, grantedScopes. `toString` 가림)를 더한다. 응답에 `oauth` 가 있으면 source 와 상관없이 읽고, 모양이 틀리면 `DashboardCallFailed.malformed("oauth")`
- `purge(String vault, String connectorId, String valuesUrl, List<String> profiles, boolean oauthMoved)` 로 바꿔 참이면 본문에 `oauth_moved: true` 를 넣는다. 지금 호출처는 `false` 로 맞춘다(phase 05 가 참으로 바꾼다)
- `Exported` 에 `oauth` 없는 2인자 생성자를 둔다. 지금 테스트의 `new Exported(source, values)` 가 그대로 컴파일된다

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStoreTest.java`: `oauth` 칸 왕복, `seal(values)` 가 앞의 `oauth` 를 지운다, 틀린 `oauth` 모양은 `IllegalStateException`, PR1b 모양(`oauth` 없음) 읽기
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorOAuthClientTest.java`: stateless exchange 본문과 응답 해석, 본문 `refresh_token` 갱신의 바뀐 값과 빠진 값, 취소 본문
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorValuesTest.java`(secrets 클라이언트 사례가 이미 여기 있다): export 의 `oauth` 읽기와 틀린 모양, purge 의 `oauth_moved`
- `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java`: 4인자 purge mock 을 5인자로 맞춘다

## 검증

```bash
java -version
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ConnectorSecretStoreTest' --tests '*HttpHermesConnectorOAuthClientTest' --tests '*HttpHermesConnectorValuesTest' --tests '*ConnectorSecretMigrationTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectionSecrets.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorOAuth.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorOAuthClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorOAuthClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorSecretsClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorSecretsClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigration.java` | 수정 (purge 인자 맞추기) |
| `backend/src/test/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStoreTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorOAuthClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorValuesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java` | 수정 |
