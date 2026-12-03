# Phase 03. 원격 중계 경로

**Execution profile**: standard

## 목표

`/internal/connector-relay/{표식}` 이 Hermes 의 Streamable HTTP 요청을 원격 서버로 넘기고, 도구 호출에만 값 표식을 확인해 헤더 값을 넣는다. 값 없는 목록 요청이 거절되면 `relay_tools` 로 답한다.

**범위 외**: 옮기기(phase 04).

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR3 원격 중계", "값 받기 경로", "값 표식", DECISION11, 스펙 DECISION16, DECISION23

- 표식 확인은 phase 02 의 `ConnectorRelayTokens.verify`. 바인딩이 없거나 연결이 해제됐거나 카탈로그의 그 플러그인이 `relayed()` 가 아니면 404 다
- 도구 호출의 확인은 값 받기와 같다. `connector/secret/application/ConnectorCredentials.redeem` 에 기대 profile 인자를 더해(값 받기 경로는 null) 표식의 profile 이 중계 바인딩의 profile 과 다르면 `connection_mismatch` 다
- 실행기의 실패 글과 같은 글을 쓴다. "연결 값을 받지 못했다(<까닭>). 다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다." `reconnect_required` 는 "다시 연결해 주세요" 로 바꾼다(`hermes/plugins/dashboard-profile-api/connector_launcher_values.py`)
- JWT 없이 받는 경로는 `shared/config/SecurityConfig.java` 의 `permitAll` 과 `shared/auth/ControlPlaneJwtFilter.java` 의 `shouldNotFilter` 두 곳에 더한다(값 받기 경로와 같은 자리)
- 응답 쓰기는 비동기(`StreamingResponseBody`)를 쓰지 않고 요청 스레드에서 `HttpServletResponse` 로 바로 흘린다. 비동기 요청 시간 설정이 없어 오래 걸리는 도구 호출과 알림 스트림이 끊기지 않게 하려는 것이다

## 의도 메모

- 중계가 `initialize` 를 `relay_tools` 로 대신 답하면 원격 session 이 없다. 그때 응답 `Mcp-Session-Id` 를 `fos-relay-<무작위>` 로 준다. 이 접두의 session 은 상태 없이 알아본다. `tools/list` 와 `initialize` 는 `relay_tools` 로, `ping` 은 빈 결과, 알림은 202, `GET` 은 405, `DELETE` 는 200 으로 답한다. 도구 호출은 헤더 값을 넣은 `initialize`, `notifications/initialized` 로 원격 session 을 따로 열고 호출한 뒤 `DELETE` 로 닫는다. 그 `initialize` 의 `protocolVersion` 은 요청의 `MCP-Protocol-Version` 이나 `relay_tools` 의 값이다
- 원격 서버의 401, 403 을 그대로 넘길 때 `WWW-Authenticate` 는 넘기지 않는다. Hermes 가 OAuth 로그인을 시작하지 않게 하려는 것이다
- JSON-RPC 묶음(배열)은 400 으로 거절한다. Hermes 의 MCP 클라이언트는 묶음을 보내지 않는다
- 3xx 는 따라가지 않고 502 로 답한다
- 원격 선언과 플러그인은 `ConnectorCatalogCache` 로 읽는다. keepalive 와 호출마다 대시보드를 부르지 않는다
- `fos-relay-` session 의 그 밖의 요청은 -32601 로 답하고, 대신 답하는 `initialize` 결과의 capabilities 는 `tools` 만 남긴다
- 도구 호출에 원격 서버가 401, 403 으로 답하면 상태를 넘기지 않고 `credential_rejected` 의 `isError` 결과로 답한다("다시 연결해 주세요")
- `relay_tools` 로 답하는 `tools/list` 에서도 루트 `additionalProperties: false` 를 지운다(critic 막음 2)
- `tools/list` 응답은 JSON 이나 SSE 를 읽어 같은 id 의 응답 하나를 JSON 으로 답한다. 도구마다 `inputSchema` 의 루트 `additionalProperties: false` 를 지운다. 그 밖의 응답은 그대로 흘린다
- 로그는 `connector-relay rejected binding=<번호> reason=<낱말>` 한 줄이다. 표식, 주소, 헤더, 본문을 남기지 않는다

## 작업 항목

### 1. `connector/secret/application/ConnectorRelay.java` 신규

요청 하나(방법, 표식, 헤더, 본문)를 받아 위 규칙대로 원격 요청을 정하고 결과를 쓴다. 값과 헤더 값은 이 요청 동안만 쥔다.

### 2. `connector/secret/presentation/ConnectorRelayController.java` 신규

`POST`, `GET`, `DELETE` `/internal/connector-relay/{token}`. 본문은 1 MiB 까지 받는다. 응답은 `Cache-Control: no-store`.

### 3. `RemoteMcpTransport` 로 전송

phase 02 의 `RemoteMcpTransport` 로 원격 요청 하나를 보내고 상태, 헤더, 본문 스트림을 돌려주는 메서드를 더한다. `POST` 응답 대기는 5분, `GET` 은 제한 없이 둔다.

### 4. `ConnectorCredentials.redeem` 의 profile 확인

`redeem(ticket, connection, connectorId, expectedProfile)`. 값 받기 경로(`ConnectorValuesController`)는 null 을 넘긴다.

### 5. 보안 설정

`SecurityConfig` 와 `ControlPlaneJwtFilter` 가 `/internal/connector-relay/` 아래 `POST`, `GET`, `DELETE` 를 JWT 없이 받는다.

### 6. 테스트

`backend/src/test/java/com/bifos/assistant/connector/secret/ConnectorRelayTest.java` 신규. `@BackendIntegrationTest` 에 JDK `HttpServer` 대역 원격 서버를 두고 카탈로그를 그 주소로 둔다. 실제 HTTP 로 중계 경로를 부른다.

- `initialize`, `tools/list` 는 헤더 값 없이 가고, `tools/list` 의 루트 `additionalProperties: false` 가 빠진다
- 실행 중 허용 판정이 준 표식이 있는 `tools/call` 은 헤더 틀대로 값을 넣어 가고, 인자에서 `_fos_credential` 이 빠진다. SSE 응답이 그대로 온다
- 표식 없는 호출, 다른 profile 의 표식, 실행이 끝난 뒤의 표식, 두 번 쓴 표식은 원격 서버에 닿지 않고 `isError` 결과다
- 값 없는 요청에 401 로 답하는 대역 서버에서 `relay_tools` 가 있으면 그것으로 `initialize` 와 `tools/list` 에 답하고 `fos-relay-` session 을 준다. 그 session 의 도구 호출은 원격 session 을 따로 열어 값과 함께 가고 `DELETE` 로 닫힌다. `relay_tools` 가 비었으면 401 을 넘기고 `WWW-Authenticate` 가 없다
- 마지막 목록으로 답한 `tools/list` 에서도 루트 `additionalProperties: false` 가 빠진다
- 원격 서버의 3xx 는 따라가지 않고 502 다. 도구 호출의 401 은 `isError` 결과이고 `WWW-Authenticate` 가 없다
- 틀린 표식과 해제한 연결의 표식은 404 다
- 테스트마다 응답 본문과 출력 로그에 합성 값과 표식이 없다(REQ8)

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.connector.secret.ConnectorRelayTest' --tests 'com.bifos.assistant.connector.ConnectorCredentialsTest' --tests 'com.bifos.assistant.architecture.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorRelay.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/presentation/ConnectorRelayController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/infra/RemoteMcpTransport.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorCredentials.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/presentation/ConnectorValuesController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/secret/ConnectorRelayTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorCredentialsTest.java` | 수정 (`redeem` 인자) |
