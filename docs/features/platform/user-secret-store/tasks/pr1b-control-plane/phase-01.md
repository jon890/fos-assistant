# Phase 01. 암호문 칸과 등록, 해제, 확인

**Execution profile**: standard

## 목표

연결 값의 원본을 `connector_connection` 의 암호문 칸으로 옮긴다. 등록, 단추 연결, 해제, 연결 확인, 바인딩 설치가 보관 파일 대신 암호문 칸을 쓴다.

**범위 외**: 실행 밖 호출의 값(phase 02), 값 표식과 값 받기(phase 03), 옮기기 작업과 웹(phase 04).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ9, REQ10

**근거 문서**: `docs/features/platform/user-secret-store/spec.md`, `docs/features/platform/user-secret-store/design.md` 의 "값 보관", "등록과 해제", "Control Plane 이 부르는 경로"

- 감싸기는 `crypto.domain.OwnedTextCipher.seal(KeyOwner.user(주인), aad, json)` 이다. 저장한 로그인(`browser.login.application.SavedLogins`)이 같은 방식이다
- 대시보드 계약은 `hermes/plugins/dashboard-profile-api/README.md` 의 `call`, `tools`, `PUT /api/connectors`, `connector-oauth/begin`, `commit` 줄이다
- 원격 여부는 카탈로그 항목의 새 `transport` 칸으로 안다. 칸이 없는 옛 대시보드면 원격 여부를 모르는 것으로 보고 지금처럼 `bind.vault` 만 보내고 보관 파일을 쓴다(코디네이터 결정 2026-12-02)

## 의도 메모

- 두 칸은 엔티티에서 읽기만 한다(`insertable = false, updatable = false`). 다른 경로가 오래된 엔티티를 저장해 새 암호문을 덮지 않게 하려는 것이다(rule-68). 쓰기는 저장소의 전용 update 쿼리다
- `vault_stored` 는 "Hermes 쪽에 옮길 값이 남아 있을 수 있다" 로 좁힌다. 바인딩을 붙일 수 있는지는 `vault_stored` 나 암호문이 있는지로 본다

## 작업 항목

### 1. 카탈로그 transport

`hermes/plugins/dashboard-profile-api/connector_manifest.py` 카탈로그 항목에 `transport` 를 더하고, `ConnectorManifest` 에 `transport`(null 이면 모름)를 더해 `ConnectorCatalogDecoder` 가 읽는다.

### 2. 마이그레이션과 엔티티

`V20261201234817__connector_connection_secrets.sql` 이 `secrets_sealed TEXT NULL`, `secrets_key_id BIGINT NULL` 을 더한다. `ConnectorConnection` 에 읽기 전용 칸, `ConnectorConnectionRepository` 에 `writeSecrets`, `clearSecrets`, `readSecrets` 를 둔다.

### 3. `ConnectorSecretStore`

`connector.connection.infra` 에 감싸기와 풀기, JSON 모양(`{"v":1,"values":{...}}`) 을 둔다. 암호화할 수 없으면 `SECRET_STORE_UNAVAILABLE` 이다.

### 4. 등록, 단추 연결, 해제, 확인, 설치

`ConnectorConnectionService`, `ConnectorOAuthFlows`, `ConnectorVerifier`, `ConnectorBindingInstalls`, `HttpHermesConnectorClient`, `HttpHermesConnectorOAuthClient`, `HermesConnectorBodies` 를 고친다. `ConnectionAuth` 가 직접 입력 연결의 다시 연결 필요를 받는다.

### 5. 테스트

`ConnectorSecretStoreTest`, `ConnectorConnectionServiceTest` 의 등록, 해제, 저장 거절 사례, `HttpHermesConnectorClientTest` 의 본문 모양, `ConnectionFieldsConverterTest`.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorSecretStore*' --tests '*ConnectorConnectionService*' --tests '*HttpHermesConnectorClient*' --tests '*ConnectionFieldsConverter*'
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/resources/db/migration/V20261201234817__connector_connection_secrets.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStore.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectorConnection.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorConnectionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthFlows.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorClient.java` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStoreTest.java` | 신규 |
