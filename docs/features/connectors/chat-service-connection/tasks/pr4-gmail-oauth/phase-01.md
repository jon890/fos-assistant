# Phase 01. 단추가 대신하는 칸에 비밀 아닌 칸을 받는다

**Execution profile**: standard

## 목표

`assistant.json` 의 `oauth.fields` 가 선언한 칸 key 면 비밀 칸이 아니어도 받는다. Gmail 의 `client_id`(비밀 아닌 칸)를 단추가 대신하게 하려는 것이다.

**범위 외**: Gmail 선언과 서버 변경(phase 02).

## 컨텍스트

**요구사항**: REQ5(플러그인 계정 연결 단추 스펙 REQ10)

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 「PR4 Gmail 단추 연결」, `docs/features/connectors/connector-oauth/design.md` 의 「선언」 과 REQ10

연결 단추 설계의 REQ10 은 Gmail 의 `oauth.fields` 를 `client_id`, `client_secret`, `refresh_token` 으로 정했다. 같은 설계의 「선언」 표와 두 검사는 `oauth.fields` 를 `secret: true` 칸으로 막아 둘이 어긋난다. 공유 Google 앱의 client ID 는 서버 비밀값에서 오므로 `client_id` 칸도 단추가 대신해야 한다.

칸 값의 저장과 필수 검사는 이미 방식과 상관없이 `oauth.fields` 로 고른다(`ConnectorValues.validated`, `stored`, `connector_vault.py` 의 `_vault_values`, 웹 `connector-connection-panel.tsx` 의 `folded`). 막는 것은 아래 두 선언 검사뿐이다.

## 의도 메모

- 기각: Gmail `client_id` 를 `secret: true` 로 바꾸기. 기존 붙여 넣기 연결의 `fields` JSON 이 `values` 에 원문을 두고 있어, 바꾸면 기존 연결의 화면과 저장 모양이 달라진다.
- 배포 순서: 대시보드가 먼저 나가고 옛 Control Plane 이 새 Gmail 선언을 읽으면 `oauth` 만 버리고 입력 칸 연결은 남는다(rule-66).

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_oauth_providers.py` 의 `_normalize_oauth`

`secret_keys` 대신 선언한 모든 칸 key 로 검사한다. 오류 문구도 「선언한 칸 key 의 비지 않은 목록」 으로 바꾼다.

### 2. `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` 의 `readOAuth`

`secretKeys` 대신 선언한 칸 key 목록과 대조한다. 예외 문구는 「fields 는 겹치지 않는 선언 칸 목록이어야 한다」.

### 3. 테스트

- `hermes/tests/test_connector_oauth_manifest.py`: `non secret field` 사례를 「선언하지 않은 칸」 으로 바꾸고, 비밀 아닌 칸을 넣은 선언이 통과하는 사례를 더한다.
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java`: `brokenFields` 를 선언에 없는 key 로 바꾸고, 비밀 아닌 칸(`scope`)을 넣은 선언이 통과하는 사례를 더한다.

### 4. 문서

- `docs/features/connectors/connector-oauth/design.md` 「선언」 표의 `fields` 뜻
- `hermes/connectors/README.md` 「assistant.json」 의 `oauth` 줄
- `docs/features/connectors/connector-oauth/spec.md` 의 REQ1, REQ3, DECISION18 문구(REQ10 과 맞춘다), `docs/features/connectors/connector/README.md` 카탈로그 줄, `web/src/lib/connection-oauth.ts` 주석

## 검증

```bash
node scripts/checks/run-hermes-python-tests.ts test_connector_oauth_manifest.py
cd backend && ./gradlew test --tests '*HttpHermesConnectorClientTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_oauth_providers.py` | 수정 |
| `hermes/tests/test_connector_oauth_manifest.py` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `docs/features/connectors/connector-oauth/design.md` | 수정 |
| `hermes/connectors/README.md` | 수정 |
| `docs/features/connectors/connector-oauth/spec.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `web/src/lib/connection-oauth.ts` | 수정 (주석) |
