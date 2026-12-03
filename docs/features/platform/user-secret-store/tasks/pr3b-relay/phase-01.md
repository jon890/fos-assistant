# Phase 01. 대시보드 계약: 카탈로그의 원격 선언, 중계 주소 설치, 원격 purge

**Execution profile**: standard

## 목표

Control Plane 이 PR3a 대시보드가 내는 카탈로그의 `remote` 를 읽고, 원격 바인딩 설치에 `bind.relay_url` 을, 원격 purge 에 `relay_urls` 를 보낼 수 있게 한다.

**범위 외**: 중계 주소를 만드는 서명(phase 02), 중계 경로(phase 03), 옮기기의 원격 갈래(phase 04).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR3 구현 개정", "PR3 원격 중계", `hermes/plugins/dashboard-profile-api/README.md` 의 `/api/connector-secrets/purge` 줄과 "카탈로그 응답"

- 카탈로그 원격 항목: `remote: {url, headers: [{name, prefix, field}]}`. `field` 는 칸 `key` 다. 로컬 항목에는 칸이 없다. 대시보드 쪽은 `hermes/plugins/dashboard-profile-api/connector_remote.py` 의 `_catalog_remote`
- 설치 본문 `bind` 모양은 `{vault}`, `{vault, values_url}`, `{vault, values}`, `{vault, relay_url}` 가운데 하나다(`connector_install.py` 의 `BIND_SHAPES`). 칸 없는 원격 플러그인의 `relay_url` 설치는 400 이다
- 원격 purge 는 `{vault, connector, relay_urls: {profile: 주소}, profiles}` 이고 `relay_urls` 의 키가 `profiles` 와 같고 값이 서로 다르다. `oauth_moved` 는 받고 무시한다
- 지금 카탈로그 해석은 `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java`, 본문은 `HermesConnectorBodies.bind`, purge 는 `HttpHermesConnectorSecretsClient.purge`

## 의도 메모

- `ConnectorManifest` 는 생성자가 겹겹이 있다. 새 칸은 맨 뒤 정식 생성자에 더하고, 지금 정식 생성자(26 인자)는 `remoteServer` 를 null 로 넘기는 생성자로 남긴다. 테스트의 기존 생성자 호출을 바꾸지 않으려는 것이다
- `remote` 를 읽지 못하면(모양이 틀림) null 로 두고 카탈로그의 나머지는 읽는다. null 인 원격 플러그인은 중계할 수 없어 phase 02 가 설치를 거절한다
- 원격 주소와 헤더 틀은 비밀이 아니지만 운영 목록의 값이라 `toString` 과 로그에 넣지 않는다

## 작업 항목

### 1. `hermes/application/dto/ConnectorRemote.java` 신규

`record ConnectorRemote(String url, List<Header> headers)` 와 `record Header(String name, String prefix, String field)`. `toString` 은 헤더 수만 낸다.

### 2. `ConnectorManifest` 에 `remoteServer` 칸

정식 생성자 맨 뒤에 `ConnectorRemote remoteServer` 를 더하고(`remote()` 는 이미 원격 여부를 뜻하는 메서드라 칸 이름을 달리한다), 앞 정식 생성자는 null 로 위임한다. `relayed()` 를 더한다: `remote()` 이고 `fields` 가 비지 않았다. 칸 없는 원격 플러그인은 중계하지 않는다(설계 PR3 구현 개정).

### 3. `ConnectorCatalogDecoder` 가 `remote` 를 읽는다

`url` 이 글이고 `headers` 가 `{name, prefix, field}` 글 배열일 때만 읽는다. `field` 는 그 항목 `fields[].key` 가운데 하나여야 한다. 아니면 null.

### 4. `HermesConnectorClient.BindValues` 에 `relayUrl`

세 칸(`valuesUrl`, `values`, `relayUrl`) 가운데 정확히 하나. `HermesConnectorBodies.bind` 는 `relay_url` 을 넣는다. `toString` 은 `BindValues[relayUrl]`.

### 5. `HermesConnectorSecretsClient.purgeRemote`

`List<Purged> purgeRemote(String vault, String connectorId, Map<String, String> relayUrls, List<String> profiles)`. `HttpHermesConnectorSecretsClient` 가 `relay_urls` 본문을 보낸다. 409 는 `PurgeBlocked`, 답 읽기는 지금 `purge` 와 같은 도우미를 쓴다.

### 6. 테스트

`backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorValuesTest.java` 에 사례를 더한다.

- 카탈로그의 원격 항목에서 `remote` 의 주소와 헤더 틀을 읽고, 로컬 항목과 모양이 틀린 항목은 null 이다. 칸 없는 원격 항목은 `relayed()` 가 거짓이다
- 원격 설치 본문이 `bind: {vault, relay_url}` 이고 `values` 가 없다
- 원격 purge 본문이 `relay_urls` 와 `profiles` 를 담고 `values_url` 이 없다

`HermesConnectorBodiesTest` 에 `relay_url` 본문 사례를 더한다.

## 검증

```bash
java -version 2>&1 | head -1
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.hermes.HttpHermesConnectorValuesTest' --tests 'com.bifos.assistant.hermes.infra.HermesConnectorBodiesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorRemote.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HermesConnectorBodies.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorClient.java` | 수정 (필요하면 `BindValues` 넘기기) |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorSecretsClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorSecretsClient.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorValuesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesConnectorBodiesTest.java` | 수정 |
