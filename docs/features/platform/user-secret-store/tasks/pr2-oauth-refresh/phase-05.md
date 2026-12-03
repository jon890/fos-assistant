# Phase 05. 토큰 통로의 `k` 열림과 `d` 표식, 옮기기의 OAuth 파일, 문서

**Execution profile**: standard

## 목표

토큰 통로의 `k` 표식은 그 연결의 값 받기 뒤 2분 안에만 토큰을 주고, 실행 밖 호출은 요청마다 5분짜리 `d` 표식 주소를 쓴다. 옮기기가 OAuth 파일의 refresh token 을 암호문의 `oauth` 칸으로 옮기고 대조한 뒤 대시보드에 OAuth 파일을 지우게 한다. 바뀐 동작을 문서에 적고 계획 폴더를 지운다.

**범위 외**: PR3 의 원격 중계와 옛 갈래 지우기.

## 컨텍스트

**요구사항**: REQ5, REQ6, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR2 단추 연결", "배포 때 옮기기"(특히 "단계마다 다시 옮기기"), "값 받기 경로", 설계 DECISION10

- `connector/oauth/application/ConnectorOAuthSigner.java`: `k<연결 번호>.<HMAC>` 과 `p<연결 번호>.<nonce>.<HMAC>` 를 만들고 확인한다(`CURRENT`, `PENDING` 정규식, `markText`). `ConnectorOAuthMark(connectionId, nonce)`
- `connector/oauth/application/ConnectorOAuthPassage.java`: 표식을 확인하고 대기 칸이나 `tokens.refresh(id, FRESH)` 를 준다. `ConnectorTokenController` 가 결과를 200, 401, 404, 409, 503 으로 바꾼다
- `connector/connection/application/port/ConnectionOAuth.java` 의 `tokenUrl(connectionId)` 를 `ConnectorVerifier`(확인, 다시 확인, 실행 밖 호출), `connector/secret/application/ConnectorBindingValues.java`(실행 밖 호출), `connector/secret/application/ConnectorCredentials.java`(값 받기) 가 쓴다
- `connector/secret/application/ConnectorSecretMigration.java`: `seal` 이 암호문이 있으면 `ALREADY`, 없으면 감싸 쓰고 대조해 `MOVED`. `ALREADY` 면 purge 답과 상관없이 재시작 대기로 둔다(`uncertain`). `markReconnect` 는 암호문이 없을 때만 표시한다
- 대상 쿼리 `ConnectorConnectionRepository.findMigrationCandidates` 는 해제하지 않았고 `vault_stored` 가 참이거나 암호문이 없는 연결이다
- 연결의 `fields` JSON 은 단추 연결이면 `"auth":{"method":"oauth",...}` 를 담는다(`ConnectionFieldsConverter`)

## 의도 메모

- 다시 열 대상은 해제하지 않은 단추 연결로 좁힌다. 설계는 "해제하지 않은 모든 연결" 이라 적었지만, 이미 옮긴 직접 입력 연결을 다시 열면 이번 주기에 암호문을 쓰지 않아 `ALREADY` 가 되고, 그 연결의 바인딩이 모두 재시작 대기로 묶여 운영이 gateway 를 다시 시작할 때까지 도구 호출이 막힌다. PR2 에서 Hermes 쪽에 새로 지울 것은 OAuth 파일뿐이라 단추 연결만 열면 된다. 같은 커밋에서 설계의 "단계마다 다시 옮기기" 를 고친다
- 단추 연결의 암호문에 `oauth` 가 없고 export 에 `oauth` 가 있으면, 값은 그대로 두고 `oauth` 만 더해 쓴 뒤 대조한다. 이번 주기에 쓴 것이라 `MOVED` 로 세고 purge 답의 `restart_required` 를 믿는다. 정의가 이미 중계 정의라 재시작 대기가 생기지 않는다
- 단추 연결의 암호문에도 export 에도 `oauth` 가 없으면 refresh token 을 찾을 곳이 없다. 대조 실패로 세고 "다시 연결 필요" 로 둔다. `markReconnect` 의 "암호문이 없을 때만" 조건을 "암호문이 없거나, 단추 연결인데 암호문에 `oauth` 가 없을 때" 로 넓힌다
- 옮기기와 갱신이 겹치면 안 된다. `oauth` 가 없는 단추 연결은 파일 갈래로 갱신하고, GitHub 은 갱신마다 refresh token 이 바뀐다. 옮기기가 export 와 purge 사이에 그 갱신을 끼우면 암호문에 옛 값이 들어가고 새 값의 파일은 지워진다. 기동 직후 옮기기와 첫 예약 갱신이 함께 돈다. 그래서 단추 연결의 옮기기 한 건(export 부터 finish 까지)을 `ConnectionOAuth.underRefreshLock(connectionId, work)`(phase 04 의 `ConnectorOAuthTokens.underRefreshLock` 을 부른다) 안에서 돈다. 그동안 그 연결의 갱신과 통로 요청은 기다린다
- 받아들이는 재시작 대기: `oauth` 를 감싸 쓴 뒤 purge 가 실패하거나, 옮기기 전에 사용자가 새 흐름으로 다시 연결해 암호문에 이미 `oauth` 가 있으면, 다음 주기는 이번 주기에 쓴 것이 없어 지금 규칙대로 그 연결의 바인딩을 모두 재시작 대기로 둔다. 운영이 gateway 를 다시 띄울 때까지 그 연결의 도구가 막힌다. 앞 purge 가 정의를 바꾼 뒤 응답만 잃은 경우를 놓치지 않으려는 지금 규칙을 그대로 둔다. 배포 직후 기동 주기에서 대시보드에 닿으면 생기지 않는다. 운영 요청의 배포 뒤 확인에 "재시작 대기 바인딩이 남았으면 gateway 재시작" 을 적는다
- 암호문이 없는데 export 가 `none` 이면 `oauth` 가 있어도 값을 알 수 없어 지금처럼 대조 실패다
- 단추 연결에 넓힌 "다시 연결 필요" 는 뒤 주기에 옮겨져도 `finish` 가 풀지 않는다(단추 연결의 그 표시는 갱신 거절과 같은 칸이라 지금도 풀지 않는다). refresh token 을 찾을 곳이 없는 연결이라 사용자가 단추로 다시 연결해야 풀린다. 스펙 DECISION18 의 "다시 연결해 주세요" 와 같다
- PR2 Control Plane 은 purge 에 늘 `oauth_moved: true` 를 보낸다. 단추 연결을 붙여 넣기로 바꾼 연결에 남은 OAuth 파일도 그 연결이 옮기기 대상이 될 때 지워진다. 데이터 마이그레이션이 다시 열지 않는 그런 연결의 남은 파일은 운영 확인 항목에 적는다
- `k` 를 연 시각은 메모리에 연결마다 둔다(서버 한 대 전제, 값 표식과 같다). Control Plane 이 다시 뜨면 비어 다음 값 받기가 다시 연다

## 작업 항목

### 1. `ConnectorOAuthSigner` 와 `ConnectorOAuthMark`

- `callUrl(long connectionId)`: `d<연결 번호>.<만료 epoch 초>.<HMAC>` 주소다. 만료는 지금부터 5분(`CALL_TTL`). 서명할 글은 `markText("d", id, <만료 epoch 초>)` 꼴로 종류와 만료를 넣는다
- `verifyMark` 가 `d` 를 알아보고 만료가 지났으면 빈 값이다. `ConnectorOAuthMark` 에 표식 종류(`CURRENT`, `CALL`, `PENDING`)를 더한다

### 2. `ConnectorOAuthPassage` 와 열림 기록

- `ConnectorOAuthTokens` 에 `opened(long connectionId)` 와 `openedWithin(long connectionId, Duration)` 을 둔다. 2분(`RUN_WINDOW`). `forget` 이 그 기록도 지운다
- `k` 표식은 지금 확인 뒤 `openedWithin` 이 거짓이면 409 로 답하는 결과(`GRANT_REVOKED` 와 같은 상태 코드)다. 연결 상태는 바꾸지 않는다. `d` 는 지금 `k` 의 확인과 같고 열림을 보지 않는다
- `ConnectorTokenController` 의 상태 코드 설명 주석을 맞춘다

### 3. `ConnectionOAuth` 포트와 쓰는 곳

- `tokenUrl(connectionId)` 의 뜻을 "실행 밖 호출의 `d` 주소" 로 바꾸고 `ConnectorOAuthConnections` 가 `signer.callUrl` 을 준다
- `runTokenUrl(connectionId)` 를 더한다. 열림을 기록하고 `k` 주소를 준다
- `<T> T underRefreshLock(long connectionId, Supplier<T> work)` 를 더하고 `ConnectorOAuthConnections` 가 `tokens.underRefreshLock` 으로 넘긴다
- `ConnectorCredentials.redeem` 은 단추 연결이면 `runTokenUrl` 을 쓴다. `ConnectorVerifier` 와 `ConnectorBindingValues` 는 `tokenUrl` 그대로이되, 아직 암호문에 refresh token 이 없는 단추 연결(보관 파일 정의로 값을 읽는 연결)은 값 받기를 거치지 않으므로 `runTokenUrl` 로 통로를 연다. PR3 에서 지운다

### 4. `ConnectorSecretMigration`

- `seal` 이 `secrets.openSecrets` 로 지금 암호문을 읽어 위 의도 메모대로 갈린다. 감싸 쓸 때 단추 연결이면 export 의 `oauth` 를 `OAuthGrant` 로 함께 쓰고, 대조는 값과 `oauth` 를 함께 본다
- `purge` 는 늘 `oauthMoved` 를 참으로 보낸다(phase 03 의 인자)
- `migrate(connection, manifest, files)` 는 단추 연결이면 `oauth.underRefreshLock(connection.id(), () -> 지금 본문)` 으로 감싼다
- `markReconnect` 조건을 넓힌다

### 5. 데이터 마이그레이션 `backend/src/main/resources/db/migration/V20261201234824__reopen_oauth_connection_migration.sql`

이 버전은 `orch queue reserve` 로 예약했다. DML 만 둔다.

```sql
UPDATE connector_connection SET vault_stored = TRUE WHERE status <> 'DISCONNECTED' AND fields LIKE '%"method":"oauth"%';
```

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthSignerTest.java`: `d` 표식의 서명, 만료, 다른 번호, 위조
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthTokenTest.java`: `k` 는 값 받기 전 409, 값 받기 뒤 2분 안 200, 2분 뒤 409. `d` 는 열림 없이 200, 만료 뒤 401
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthTokenTest.java`: 값 받기 쪽 `runTokenUrl` 이 `k` 이고 열림을 남기며, `tokenUrl` 은 `d` 이고 열지 않는다
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthFlowTest.java`: 암호문을 가진 연결의 다시 확인 통로 주소가 `d` 다. `k` 를 받는 사례는 먼저 통로를 연다
- `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java`: 암호문에 `oauth` 가 없는 단추 연결이 export 의 `oauth` 로 채워지고 `oauth_moved` purge 뒤 `vault_stored` 가 거짓이다. 재시작 대기가 생기지 않는다. 암호문과 export 모두 `oauth` 가 없으면 다시 연결 필요다. 다시 돌리면 바뀌는 것이 없다. 직접 입력 연결은 지금 사례 그대로다
- 새 마이그레이션 파일은 `test/repo/migration-immutable.test.ts` 와 `node scripts/checks/check-migration-versions.mjs` 가 본다. `test/repo/migration-checksums.json` 갱신이 필요하면 그 검사의 안내를 따른다
- `ConnectorSecretMigrationTest` 에 겹침 사례: export 를 흉내 내는 mock 이 답하기 전에 다른 스레드가 같은 연결의 `ConnectorOAuthTokens.refresh` 를 부르면, 그 갱신은 옮기기가 끝난 뒤에 돌고 암호문의 refresh token 으로 간다

### 7. 문서

- `docs/features/platform/user-secret-store/design.md`: "단계마다 다시 옮기기" 를 단추 연결만 다시 여는 것으로, "PR2 단추 연결" 표의 begin/commit/discard 줄을 "새 Control Plane 은 discard 만 부르고, 대기 파일이 없으면 GitHub access token 취소만 한다" 로, 옮기기 줄에 `oauth_moved` 를, export 에 `oauth` 칸을 적는다. 맨 위 개정 목록에 PR2 구현 개정을 더한다
- `docs/features/platform/user-secret-store/README.md`: 요구 절에 단추 연결의 refresh token 이 암호문의 `oauth` 칸에 있다는 것과 `k`, `d` 통로를 적고, covers 를 맞춘다
- `docs/features/connectors/connector-oauth/design.md`: "OAuth 파일", "대시보드 plugin 경로", "토큰 통로 표식", "흐름", 239줄 근처 "동시 돌아오기"(대시보드 409 대신 Control Plane 의 마지막 흐름 기억) 를 지금 동작(파일 없음, `stateless`, 본문 `refresh_token`, `k` 열림, `d`)으로 고치거나 사용자 비밀값 설계를 가리키게 줄인다
- `docs/adr/ADR-20261120-connector-oauth.md`: 9줄의 "대체된 부분" 줄이 이미 있다. 끝의 "아직 구현하지 않았다" 를 지우고 `d` 표식을 한 구절 더한다
- `docs/code-architecture.md`: "비밀값을 두는 곳", "플러그인 비밀값을 두는 곳" 의 OAuth 파일 줄을 암호문 칸으로 바꾼다
- `backend/docs/data-schema.md` 의 `connector_connection`: 암호문 JSON 의 `oauth` 칸과 `vault_stored` 를 PR2 가 단추 연결에 다시 연다는 것
- 계획 폴더 `docs/features/platform/user-secret-store/tasks/pr2-oauth-refresh/` 를 지운다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ConnectorOAuthSignerTest' --tests '*ConnectorOAuthTokenTest' --tests '*ConnectorCredentialsTest' --tests '*ConnectorOAuthCheckTest' --tests '*ConnectorSecretMigrationTest' --tests '*ConnectorSecretsRegistrationTest' --tests '*ConnectorOAuthFlowTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew qualityCheck
node scripts/checks/check-migration-versions.mjs origin/main
HEAVY_SLOTS=2 orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthSigner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/dto/ConnectorOAuthMark.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthPassage.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthTokens.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthConnections.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/presentation/ConnectorTokenController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/port/ConnectionOAuth.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorCredentials.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigration.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorVerifier.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorBindingValues.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthFlowTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/secret/ConnectorOAuthSigningAdminControllerTest.java` | 수정 |
| `backend/src/main/resources/db/migration/V20261201234824__reopen_oauth_connection_migration.sql` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthSignerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthTokenTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/application/ConnectorSecretMigrationTest.java` | 수정 |
| `docs/features/platform/user-secret-store/design.md` | 수정 |
| `docs/features/platform/user-secret-store/README.md` | 수정 |
| `docs/features/connectors/connector-oauth/design.md` | 수정 |
| `docs/adr/ADR-20261120-connector-oauth.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/connector-oauth/README.md` | 수정 |
| `docs/features/connectors/gmail-connector/README.md` | 수정 |
