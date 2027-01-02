# 사용자 비밀값 보관 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 스펙의 PR1 부터 PR3 까지 전체를 다룬다. 세 단계와 옛 값 옮기기가 모두 끝나 옮기기 코드와 그 설명은 지웠다. 아래는 지금 동작이다.
장기 결정은 [ADR-20261202 / connector-secrets](../../../../connectors/docs/adr/ADR-20261202-connector-secrets.md) 가 갖는다.

코드 대조 기준은 2026-12-02 의 main(`4a26a5770`)과 Hermes v0.23.5 소스(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)다.

## 구현하며 정한 것

- 대시보드 카탈로그 항목의 `transport`(`stdio`, `http`) 칸으로 플러그인이 로컬인지 원격인지 안다
- 암호문이 있으면 Control Plane 이 값을 본문에 넣는다(`ConnectorConnection.valuesInBody`). 칸 없는 플러그인도 빈 값을 감싸 두어 바인딩을 붙일 수 있는지를 한 규칙으로 본다
- "위임 제한 시간 설정" 은 내장 위임 기한(`NativeDelegationSweep.DEADLINE`, 1시간)으로 읽는다
- 단추 연결의 흐름을 버릴 때 Control Plane 은 discard 를 부르고 대시보드는 GitHub access token 취소만 한다. 같은 연결의 흐름이 둘 돌면 Control Plane 메모리가 마지막에 시작한 흐름만 연결을 쓰게 한다
- 서명 비밀을 새로 만들 때 Hermes 쪽 정의를 다시 쓰지 않는다. 통로 주소는 값 받기와 실행 밖 호출이 요청마다 새로 만든다
- 중계 주소는 http(s) 이고 경로의 끝이 `/internal/connector-relay/r<바인딩 번호>.<패딩 없는 base64url HMAC>` 이다. 그 앞 경로 조각은 8개까지 받는다. Control Plane 이 값 받기 주소처럼 `gateway-base-url` 에서 끝의 `/internal/browser-gateway` 만 떼어 만들기 때문이다. 대시보드는 이 모양으로 중계 정의를 알아본다. 소유 기록에 표시를 따로 두지 않는다
- 칸도 단추 연결도 없는 원격 플러그인은 로그인 없는 서버라고 적었을 때(`login: none`)만 중계한다. 지킬 값은 없지만 선언하지 않은 도구를 숨기고 막는 곳이 중계이기 때문이다([법령 검색 설계](../../connectors/law-search/design.md#중계로만-붙이는-까닭)). 대시보드는 그런 플러그인의 `values` 설치를, 그 선언도 없는 플러그인의 `relay_url` 설치를 400 으로 거절한다
- 카탈로그의 원격 항목은 `remote: {url, headers: [{name, prefix, field}], login?}` 를 낸다. `login` 은 로그인 없는 서버라고 적은 플러그인만 `none` 이다. `field` 는 칸 `key` 다. Control Plane 이 값을 칸 key 로 갖고 있어 env 이름을 거치지 않는다. 원격 주소와 헤더 틀을 받는 경계는 [ADR-20261204 / connector-generic-connection](../../../../connectors/docs/adr/ADR-20261204-connector-generic-connection.md)가 정한다
- `relay_tools` 가 없는 칸 있는 원격 연결의 바인딩은 값 사본으로 설치한다. 값 없는 목록 요청을 거절하는 원격 서버면 중계가 답할 목록이 없어 도구가 끊기기 때문이다. 등록은 바인딩 설치 전에 `relay_tools` 를 쓰므로 새 연결은 처음부터 중계로 붙는다
- 등록과 "연결 다시 확인" 은 Control Plane 이 원격 서버에 값을 넣어 직접 붙어 `initialize` 와 `tools/list` 를 받는다. 대시보드의 `tools` 는 `initialize` 결과를 주지 않는다. Control Plane 이 붙지 못하면 중계도 붙지 못하므로 등록과 확인을 실패로 둔다. `relay_tools` 에 담는 목록은 65,489바이트까지다. TEXT 의 65,535바이트에서 쓸 때마다 바뀌는 표식 자리를 뺀 값이다
- 중계가 `initialize` 를 마지막 목록으로 대신 답하면 `Mcp-Session-Id` 를 `fos-relay-<무작위>` 로 준다. 그 session 의 `tools/list`, `initialize` 는 마지막 목록, `ping` 은 빈 결과, 그 밖의 요청은 -32601, 알림은 202, `GET` 은 405, `DELETE` 는 200 이다. 대신 답하는 `initialize` 의 capabilities 는 `tools` 만 남긴다. 마지막 목록으로 답하는 `tools/list` 도 닫힌 스키마를 연다
- 원격 서버의 401, 403 을 넘길 때 `WWW-Authenticate` 는 넘기지 않는다. Hermes 가 OAuth 로그인을 시작하지 않게 하려는 것이다. 값을 넣은 도구 호출이 401, 403 이면 상태 대신 `credential_rejected` 오류 결과로 답한다. 단추로 연결한 플러그인은 401 뒤 토큰을 새로 받고 403 을 `forbidden` 으로 나눈다([토큰 넣기와 갱신](../../connectors/google-drive/design.md#토큰-넣기와-갱신)). 3xx 는 502 다. JSON-RPC 묶음은 400 이다
- 값 표식은 중계 바인딩의 profile 과도 맞아야 한다(`connection_mismatch`)
- 암호문 없는 연결의 확인은 "다시 등록" 이고 실행 밖 호출은 값 없이 가거나 `unavailable` 이다. 바인딩 설치는 `bind.vault` 만 보내고 대시보드가 400 으로 거절해 설치 실패로 남는다. 암호문에 refresh token 이 없는 단추 연결의 갱신은 대시보드를 부르지 않고 `missing`, 취소는 대시보드를 부르지 않고 실패로 답한다
- 중계 대상은 원격이고 칸이나 단추 연결, `login: none` 선언 가운데 하나가 있으며 카탈로그가 `remote` 를 낸 플러그인이다. `remote` 가 없거나 모양이 틀린 카탈로그면 중계가 붙을 곳을 몰라 값 사본으로 두고, 등록과 확인도 원격 서버에 붙지 않는다. 중계 경로는 원격 주소를 읽지 못하면 주소 없이 502 로 답한다
- 대시보드 plugin 에는 보관 key 와 보관 파일, OAuth 파일을 읽고 쓰는 코드가 없다. 보관 파일 경로와 옛 본문(`call` 과 `tools` 의 `vault`, `oauth`, 바인딩 설치의 `bind.vault` 만, `refresh_token` 이 없는 갱신과 취소)은 없거나 400 이다
- 기존 값 옮기기는 운영에서 남은 대상 0 을 확인한 뒤 지웠다. 옮겨지지 않은 연결이 나타나면 값을 다시 넣어 연결한다

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 연결 줄 `connector_connection` 에 암호문 칸 `secrets_sealed` 와 key 번호 칸 `secrets_key_id` 를 더하고, 칸 값 전체를 주인의 데이터 key 로 감싼 JSON 하나로 둔다. Control Plane 은 대시보드에 보관 파일을 쓰지 않고, 바인딩 정의에는 값 대신 값 받기 주소만 둔다. 아래 "값 보관", "실행기 정의" |
| REQ2 | 등록은 확인 도구를 부르기 전에 `OwnedTextCipher.enabled()` 를 보고, 암호화할 수 없으면 아무것도 쓰지 않고 `SECRET_STORE_UNAVAILABLE`(409)로 끝낸다. 연결 화면과 대화 안 연결 카드가 이 코드를 같은 문구로 보인다 |
| REQ3 | 도구 판정이 허용으로 답할 때 Control Plane 이 일회용 값 표식을 함께 주고, fos-ctx 가 그 표식을 도구 인자 `_fos_credential` 로 넣는다. 실행기는 MCP 중계가 되어 그 인자를 떼고, 표식으로 Control Plane 에서 값을 받아 플러그인 서버를 그 값으로 띄운 뒤 호출을 넘긴다. 값 받기 경로는 표식을 한 번만 받고, 판정과 같은 요청자 판정을 다시 해 주인의 실행이 지금 도는지 본다. 아래 "값 표식", "실행기" |
| REQ4 | Control Plane 이 실행 밖에서 대시보드를 부르는 경로(확인과 선택지 `call`, 표준 플러그인 확인 `tools`, 사건 감지 `events`, 원고 스냅샷, 승인한 쓰기 `execute`, 금융 준비 `prepare`)의 요청 본문에 그 연결의 값을 넣는다. 대시보드는 그 값으로 자식 env 를 만든다. 아래 "Control Plane 이 부르는 경로" |
| REQ5 | 배포 때 한 번 옮기는 일은 끝났고 그 코드는 지웠다. 암호문이 없는 연결은 다시 등록한다 |
| REQ6 | PR2. refresh token 을 같은 암호문 JSON 의 `oauth` 칸에 둔다. 갱신은 대시보드가 제공자를 부르는 그대로 하되, Control Plane 이 refresh token 을 요청에 넣고 바뀐 refresh token 을 응답으로 받아 저장한다. 대시보드는 OAuth 파일을 갖지 않는다. 아래 "PR2 단추 연결" |
| REQ7 | PR3. Control Plane 에 Streamable HTTP 중계 경로를 두고 원격 바인딩의 정의 주소를 그 경로로 바꾼다. 중계는 도구 호출에서만 값 표식을 확인해 헤더 값을 넣는다. 아래 "PR3 원격 중계" |
| REQ8 | 값은 Control Plane 메모리, 암호문 칸, 값 받기 응답, 대시보드 요청 본문, 플러그인 자식 env 에만 있다. 값 표식도 비밀로 다뤄 로그와 기록에 남기지 않는다. 아래 "값이 지나는 곳" |
| REQ9 | 해제는 같은 트랜잭션에서 두 칸을 비운다. 사용자 정리는 지금처럼 그 사용자의 데이터 key 를 지우므로(`UserPurgeWriter`) 남은 암호문도 풀리지 않는다 |
| REQ10 | 값을 바꾸면 다음 도구 호출에서 실행기가 받은 값의 지문이 달라진 것을 보고 플러그인 서버를 다시 띄운다. 로컬 바인딩은 정의가 바뀌지 않아 재설치와 재시작 대기가 없다. 중계로 붙은 원격 바인딩도 정의가 그대로다 |
| REQ11 | Hermes 쪽에 값을 푸는 key 와 코드가 없다. 남은 구멍은 [`code-architecture.md`](../../../code-architecture.md) 의 "경계 없음" 1번이 갖는다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| Control Plane `connector.connection` | 값의 원본(암호문 칸), 감싸기와 풀기, 등록과 해제, 실행 밖 호출에 값 넣기 |
| Control Plane 새 값 받기(`connector.connection` 안의 `ConnectorCredentials`) | 값 표식 발급과 확인, 값 받기 경로 `POST /internal/connector-values`, 거절 기록 |
| Control Plane 도구 판정(`ConnectorPolicyController`) | 허용 답에 값 표식을 더한다. 판정 조건과 순서는 바뀌지 않는다 |
| Control Plane `connector.oauth` | PR2 부터 refresh token 을 암호문 칸에서 읽고 쓴다. 토큰 통로가 값을 내준 시각을 본다 |
| Control Plane 원격 중계 | PR3. 원격 바인딩의 MCP 요청을 원격 서버로 넘기고 도구 호출에만 값을 넣는다 |
| fos-ctx | 허용 답의 값 표식을 인자 `_fos_credential` 로 넣고, 표식이 없는데 모델이 그 인자를 보냈으면 `null` 로 덮는다 |
| 대시보드 plugin | 실행기 정의를 쓴다. Control Plane 이 넣은 값으로 자식을 띄운다. 값을 푸는 코드가 없다 |
| 실행기(`connector_launcher.py`) | 플러그인 서버 앞의 stdio MCP 중계. 값 없이 자식을 띄우고, 도구 호출의 값 표식으로 값을 받아 자식을 그 값으로 다시 띄운다 |
| 웹 | 저장 거절 문구와 직접 입력 연결의 "다시 연결 필요" 표시 |

**Hermes core 는 바뀌지 않는다.** 쓰는 자리는 plugin hook(`pre_tool_call` 의 `modify`), MCP 서버 정의(command, args, env, url), 대시보드 plugin 경로뿐이다.
`modify` 로 넣은 인자가 MCP 서버까지 가는 것은 결제 맥락 `_fos_payment` 가 이미 쓰는 길이다([플러그인 도구 정책](../../connectors/connector-policy/flow.md)).

**확인 방식은 Control Plane MCP 와 같다.** Control Plane MCP 는 profile 토큰과 루트 session 서명으로 실행을 찾는다([MCP 요청자](../mcp/flow.md#mcp-요청자)). 도구 판정도 같은 서명과 판정을 쓴다. 값 표식은 그 판정을 통과한 도구 호출 하나에만 나가므로, 값을 받는 조건이 Control Plane MCP 도구를 부르는 조건과 같다(스펙 DECISION1).

**플러그인 코드는 바꾸지 않는다.** 저장소의 로컬 플러그인은 모두 값 없이 도구를 등록하고 값은 도구를 부를 때 env 에서 읽는다(아래 "값 없이 도구 목록을 내지 못하는 플러그인"). 실행기가 값을 받은 뒤 자식을 다시 띄우므로 플러그인은 지금처럼 env 에서 읽는다.

새 테이블은 없다. 연결 값은 연결 하나에 한 벌이라 연결 줄의 칸으로 둔다(스펙 DECISION12).

## 인터페이스와 데이터

### 값 보관

`connector_connection` 에 두 칸을 더한다. 마이그레이션은 PR1 이 새 버전으로 만든다.

| 칸 | 타입 | 뜻 |
| --- | --- | --- |
| `secrets_sealed` | `TEXT NULL` | 칸 값 JSON 을 주인의 데이터 key 로 감싼 암호문. 칸이 없는 플러그인은 빈 값을 감싼다. 해제한 연결은 null 이다 |
| `secrets_key_id` | `BIGINT NULL` | 감쌀 때 쓴 데이터 key 번호. `browser_saved_login.content_key_id` 와 같은 뜻이다 |

풀면 이 모양이다.

```json
{"v": 1, "values": {"<칸 key>": "<값>"}, "oauth": {"provider": "google", "refresh_token": "...", "granted_scopes": ["..."]}}
```

- `values` 는 비밀 칸과 비밀 아닌 칸을 모두 담는다. 실행기와 대시보드가 받는 값은 이 하나다. 비밀 아닌 칸은 지금처럼 `fields.values` 에도 원문으로 남아 화면이 보인다
- `oauth` 는 PR2 가 채운다. PR1 의 단추 연결은 이 칸이 없다
- 감싸기는 `OwnedTextCipher.seal` 이고 AAD 는 `connector_connection.secrets:<연결 번호>:<사용자 번호>` 다. 다른 줄이나 다른 사용자로 옮긴 암호문은 풀리지 않는다
- 엔티티의 넣기와 고치기에서 빼고 전용 쿼리로만 읽고 쓴다. 쓰는 쪽은 지금 등록처럼 주인 행을 잠근 뒤 연결을 다시 읽는다
- 모르는 `v` 나 풀리지 않는 암호문은 오류로 올린다. 빈 값으로 보면 다음 등록이 그 연결의 남은 값을 덮는다
- `vault_stored` 는 옛 옮기기가 "Hermes 쪽에 옮길 값이 남아 있을 수 있다" 를 적던 칸이다. 지금은 새로 참이 되지 않고 해제가 거짓으로 바꾼다. 값은 이 칸과 상관없이 늘 암호문에서 읽는다

### 값이 지나는 곳

| 자리 | 무엇 | 언제 사라지나 |
| --- | --- | --- |
| `secrets_sealed` | 원본 암호문 | 해제, 사용자 정리(데이터 key 삭제) |
| Control Plane 메모리 | 푼 값. 요청 하나 동안 | 요청이 끝날 때 |
| 값 받기 응답 | 그 연결의 값 | 실행기가 받은 뒤 |
| 대시보드 요청 본문 | 실행 밖 호출의 값, 중계 대상이 아닌 원격 바인딩 설치의 값 | 요청이 끝날 때. 대시보드는 중계 대상이 아닌 원격 바인딩의 사본 말고는 파일에 쓰지 않는다 |
| 플러그인 자식 프로세스 env | 실행기가 넣은 값 | 프로세스가 끝날 때. 스펙 "범위 밖" 이 받아들인 남는 구멍이다 |
| 실행기 메모리 | 값의 지문(SHA-256)만 | 실행기가 끝날 때 |

값과 값 표식은 로그, 오류 응답, 실행 기록, `connector_action`, fos-ctx 의 도구 기록에 넣지 않는다. 요청 record 의 `toString` 은 값을 가린다.
값 표식은 모델이 보는 글에 들어가지 않는다. `modify` 는 Hermes 가 도구를 부르기 직전에 인자를 바꾸고, 모델의 원래 호출 글은 바뀌지 않는다. Hermes 가 바꾼 인자를 기록에 남기더라도 표식은 한 번 쓰면 끝나고 5분 뒤 만료된다.

### 값 표식

| 항목 | 값 |
| --- | --- |
| 모양 | 무작위 32바이트의 base64url. Control Plane 메모리에 SHA-256 을 key 로 둔다 |
| 묶이는 것 | 판정 줄 번호(`connector_action`), 연결 번호, profile, 루트 session, session, `tool_call_id` |
| 수명 | 발급 뒤 5분, 한 번. 쓰거나 만료되면 지운다. 판정과 호출 사이는 보통 밀리초이고, 5분은 다른 hook 이나 Hermes 내장 승인이 끼어도 만료되지 않게 둔 여유다 |
| 발급 조건 | 판정이 `allow` 이고, 바인딩의 연결이 칸이나 OAuth 선언을 가졌거나 중계하는 플러그인의 것이고, 그 연결에 암호문이 있다. 칸 없는 로컬 플러그인은 표식 없이 통과한다. 넣을 값이 없는 중계 플러그인의 표식은 주인의 실행인지 확인하는 데만 쓰고, 값을 풀거나 값을 꺼냈다는 작업 기록을 남기지 않는다 |
| 다시 온 판정 | 같은 `dedupe_key` 로 다시 온 허용에도 새 표식을 준다. 앞 표식은 그대로 만료된다 |
| 저장 | 메모리만. 서버 한 대 전제다(단추 연결의 상태 값과 같다). Control Plane 이 그 사이 다시 뜨면 그 호출은 실패한다 |

판정 응답 `ConnectorPolicyResponse` 에 `credential` 칸을 더한다. 허용이고 발급 조건에 맞을 때만 있다. 지금 허용 답(`ConnectorPolicyAnswer`)은 판정 줄 번호와 연결 번호를 담지 않으므로 안쪽 답에 둘을 더해 표식에 묶는다. 응답의 `action_id` 는 지금처럼 허용에서 비운다.

**표식은 중계 정의로 바뀐 서버에만 넣는다.** 대시보드가 이름 대응 파일(`.fos-connector-tools.json`)의 서버마다 `credential: true` 를 쓴다. 중계 정의로 설치할 때만 쓰고, 옛 정의(보관 파일을 읽는 실행기, `${이름}` 정의)에는 쓰지 않는다. 옛 정의의 서버는 인자를 떼어 줄 중계가 없어, 닫힌 스키마면 Hermes 가 `_fos_credential` 을 보고 호출 전에 거절하기 때문이다.
fos-ctx 는 그 서버의 호출이고 `credential` 이 문자열이면 `{"action": "modify", "args": {"_fos_credential": <표식>}}` 를 돌려준다. `payment_context` 가 함께 있으면 두 인자를 한 `args` 에 넣는다. `credential` 이 없거나 `credential: true` 가 아닌 서버인데 모델 인자에 `_fos_credential` 이 있으면 `null` 로 덮는다.

### 값 받기 경로

`POST /internal/connector-values`. JWT 없이 받는다(`SecurityConfig` 의 `permitAll`, `ControlPlaneJwtFilter` 의 건너뛰기, 토큰 통로와 같은 자리). 표식이 곧 권한이다.

요청 `{"ticket": "<표식>", "connection": "c<연결 번호>", "connector": "<플러그인 id>"}`, 응답 `{"values": {"<칸 key>": "<값>"}, "oauth_token_url": "<토큰 통로 주소>" | null}`.

확인 순서는 아래와 같고, 처음 걸린 것으로 거절한다.

| 순서 | 확인 | 거절 |
| --- | --- | --- |
| 1 | 표식이 있고 만료되지 않았다. 찾으면 바로 지운다(한 번) | 401 `ticket` |
| 2 | 표식의 연결 번호와 플러그인이 요청의 것과 같다 | 403 `connection_mismatch` |
| 3 | 표식의 session 으로 요청자 판정(`McpCallerResolver` 와 판정이 쓰는 같은 자료)을 다시 해 실행을 찾고, 그 사용자가 연결의 주인이다. 그리고 아래 "지금 도는 실행" 에 맞는다. 끝난 실행, 중지한 실행, 등록 없는 자식 session, 끝난 하위 에이전트가 여기서 걸린다 | 409 `run_inactive` |
| 4 | 판정 줄이 허용이고 연결과 바인딩이 `READY` 다 | 409 `not_ready` |
| 5 | 암호문이 있다. "다시 연결 필요" 인 연결이 여기서 걸린다 | 409 `reconnect_required` |
| 6 | 풀린다 | 503 `key_unavailable` |

`oauth_token_url` 은 단추 연결이면 토큰 통로 주소(`k` 표식)를 Control Plane 이 만들어 넣는다. 서명은 `ConnectorOAuthSigner` 가 한다.
거절은 `connector-values rejected connection=<번호> reason=<까닭>` 경고 한 줄만 남긴다. 표식, 값, session 은 남기지 않는다(스펙 DECISION15). 연결 상태는 바꾸지 않는다.

**지금 도는 실행.** 요청자 판정은 등록된 하위 에이전트 session 이면 origin 실행이 끝났어도 그 사용자로 본다([요청자 판정이 갈리는 지점](../mcp/flow.md#요청자-판정이-갈리는-지점)). 값 받기는 여기에 조건을 하나 더한다. 스펙 REQ3 의 "아무 실행도 없을 때 거절" 을 지키려는 것이다.

| session | 지금 도는 것으로 보는 조건 |
| --- | --- |
| 루트 session | 그 session 으로 `RUNNING` 인 실행이 있다. 요청자 판정이 이미 이것만 받는다 |
| 등록된 하위 에이전트 session | 등록에 끝 소식(`stopped_at`)이 없고, 등록 뒤 위임 제한 시간 설정의 값이 지나지 않았다 |

지금 끝 소식은 깨울 자식(`wake_eligible`)의 등록에만 적는다(`HermesSessionBindingRepository`). PR1b 가 fos-ctx 가 보내는 모든 끝 소식을 등록에 적게 바꿨다. 깨우기 판정은 지금 그대로 `wake_eligible` 을 본다. 끝 소식이 오지 않은 하위 에이전트도 제한 시간이 지나면 거절된다.

### 실행기

실행기는 지금처럼 Hermes 의 python 이 `-I` 로 여는 독립 스크립트다.
정의 env 에 `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이 있으면 아래 중계로 돈다. 없으면(옛 보관 파일 정의) 띄우지 않고 `vault_definition` 으로 끝난다. 표준 라이브러리만 쓴다.
**실행기는 자식이 되지 않고 자식 앞의 stdio MCP 중계로 남는다.** MCP stdio 는 줄마다 JSON-RPC 메시지 하나다.

| 받은 것 | 하는 일 |
| --- | --- |
| 기동 | 칸 env 를 빈 값으로 둔 env 로 자식을 띄운다. `FOS_ASSISTANT_CONNECTOR_` 로 시작하는 이름은 자식 env 에서 뺀다 |
| Hermes 의 `initialize` | 그 요청을 기억하고 자식에 넘긴다 |
| 자식의 `tools/list` 응답 | 도구마다 `inputSchema` 의 루트 `additionalProperties: false` 를 지우고 넘긴다. Hermes 가 닫힌 스키마에서 선언하지 않은 인자를 막기 때문이다(아래 "Hermes 에 기대는 것"). 속성은 더하지 않는다 |
| Hermes 의 `tools/call` | 인자에서 `_fos_credential` 을 뗀다. 표식이 없으면 자식에 넘기지 않고 오류 결과를 답한다. 있으면 값 받기 경로를 부른다. 받은 값의 지문이 자식을 띄운 값의 지문과 다르면 자식을 다시 띄운다. 그 뒤 호출을 넘긴다 |
| 그 밖의 요청과 알림, 자식의 응답과 요청 | 그대로 넘긴다 |

- **칸 없는 플러그인**: 정의에 칸 인자도 `@oauth` 도 없으면 값을 받지 않는다. `_fos_credential` 만 떼고 넘긴다
- **다시 띄우기**: 새 `tools/call` 을 줄에 세우고, 자식에 넘긴 요청이 모두 답을 받을 때까지 최대 30초 기다린다. 넘으면 줄에 세운 호출에 "잠시 뒤 다시"(`busy`) 오류 결과를 답하고 자식은 그대로 둔다. 기다린 뒤 자식을 일부러 끝낸다고 표시하고, 자식의 표준 입력을 닫고 5초 뒤 process group 에 `SIGTERM`, 다시 5초 뒤 `SIGKILL` 을 보낸다. 자식은 새 session(`start_new_session`)으로 띄워 group 하나다. Gmail, 토스증권, 네이버 블로그처럼 프록시 env 가 있으면 자기를 다시 띄우는 서버의 손자 프로세스도 함께 끝난다. 새 env 로 띄워 기억한 `initialize` 를 실행기 몫의 번호(`fos-launcher-<n>`)로 보내고 그 답은 Hermes 에 넘기지 않는다. `notifications/initialized` 를 보낸 뒤 줄에 세운 호출을 차례로 넘긴다. 줄에 선 호출에 `notifications/cancelled` 가 오면 그 호출을 줄에서 빼고 넘기지 않는다
- **값 받기 실패**: 값과 경로 없이 까닭 낱말 하나를 담은 오류 결과(`isError: true`)를 답한다. 글은 "연결 값을 받지 못했다(<까닭>). 다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다." 다. `reconnect_required` 는 "다시 연결해 주세요" 로 바꾼다. 자식은 그대로 둔다
- **자식이 스스로 끝나면**: 일부러 끝낸 표시가 없을 때만 실행기도 같은 종료 코드로 끝난다. Hermes 가 다시 띄운다
- **자식이 Hermes 에 보낸 요청**(sampling 등): 그대로 넘기고 답도 그대로 돌려준다. 다시 띄우기 중에는 옛 자식의 요청에 온 답을 버린다
- **값 받기 주소**: 정의 env `FOS_ASSISTANT_CONNECTOR_VALUES_URL`. 제한 시간 5초, 다시 부르지 않는다. redirect 를 따라가지 않는다
- 실패를 stderr 에 쓸 때는 지금처럼 까닭 낱말만 쓰고 traceback 을 쓰지 않는다

값 받기 실패는 도구 오류라 Hermes 의 연속 실패 정지 수에 든다([MCP 서버 일시 정지](../../../../hermes/docs/contract/tool-hooks.md#mcp-서버-일시-정지)). 정상 흐름에서는 거절이 생기지 않으므로 받아들인다.

### 실행기 정의

```yaml
command: <대시보드 프로세스의 python>
args: ["-I", <plugin 의 connector_launcher.py>, "c<연결 번호>", <플러그인 id>, "<칸 key>=<env 이름>", ..., ["@oauth=<token_env>"], "--", <실제 command>, <실제 args>...]
env:
  <운영자 env>: <운영 목록의 값>
  <주인 env>: <그 바인딩의 값이나 빈 값>
  <칸 env>: ""
  <oauth.token_env>: ""
  FOS_ASSISTANT_CONNECTOR_VALUES_URL: <Control Plane 이 설치 요청에 넣은 주소>
  FOS_ASSISTANT_CONNECTOR_ATTACH_MARK: <새로 붙일 때마다 만드는 무작위 표시>
enabled: true
```

- 값 받기 주소는 Control Plane 이 바인딩 설치 요청에 넣는다. 호스트는 토큰 통로와 같이 `assistant.browser.gateway-base-url` 의 호스트이고 경로만 다르다. 비어 있으면 칸이나 OAuth 를 가진 로컬 플러그인의 설치를 거절한다
- 붙이기 표시는 떼었다 다시 붙인 정의를 앞의 것과 다르게 한다. 다시 설치할 때는 소유 기록의 표시를 그대로 쓰고, 표시가 없던 바인딩에는 더하지 않는다. 비밀이 아니고 플러그인에는 넘기지 않는다([플러그인 연결](../../connectors/connector/flow.md) 의 "바인딩의 반영 맞추기")
- 리비전이 정의에 없어 값을 바꿔도 정의가 그대로다. 재설치도 재시작 대기도 없다(REQ10)
- `_server_matches` 와 `_launcher_parts` 는 이 정의를 알아본다. 옛 보관 파일 정의는 지금 정의로 보지 않는다
- 대시보드 기동 때 `connector_binding_migration.py` 가 실행기나 python 경로가 바뀐 중계 정의를 지금 경로로 다시 쓴다. 다른 정의는 손대지 않는다
- 옛 설치 profile(`isolated`)의 stdio 서버도 같은 정의를 쓴다

### Control Plane 이 부르는 경로

| 경로 | 보내는 것 |
| --- | --- |
| `POST /api/connectors/{id}/call`(확인, 선택지, 브리핑 줄) | `values` 를 보낸다. 단추 연결은 `oauth_token_url` 을 함께 보낸다 |
| `POST /api/connectors/{id}/tools`(표준 플러그인 확인) | 같다 |
| `POST /api/connectors/{id}/events` | 본문에 `values`, `oauth_token_url` 을 더한다 |
| 원고 스냅샷 | 같다 |
| `POST /api/connectors/{id}/execute`, `prepare` | 같다. 받은 값의 scope 칸이 비지 않았는지는 지금처럼 보고, `execute` 의 `scope_arg` 비교(승인한 인자와 값)도 지금 그대로다 |
| 바인딩 설치 | 로컬은 `values_url` 을 보내고 값은 보내지 않는다. 칸이나 단추 연결이 있거나 로그인 없는 서버라고 적은(`login: none`) 원격은 중계 주소(`relay_url`)를 보낸다. 중계 대상이 아닌 원격은 `values` 를 보내 대시보드가 `.env` 사본을 쓴다 |

실행 밖 호출의 본문에 `values` 가 없으면 대시보드는 자식을 띄우지 않고 거절한다. profile `.env` 나 보관 파일에서 값을 찾지 않는다.
암호문이 없는 연결은 확인과 사건 감지가 돌지 않는다. 사용자가 값을 다시 등록하면 풀린다.

### 등록과 해제

| 흐름 | 바뀌는 것 |
| --- | --- |
| 등록 | 칸 값 검사 뒤, 확인 도구 전에 암호화할 수 있는지 본다. 확인 도구는 `call(values)` 로 부른다. 통과하면 주인 행 잠금 안에서 연결을 `READY` 로 바꾸며 같은 트랜잭션에서 암호문을 쓴다. 보관 파일을 쓰지 않는다 |
| 값 바꾸기 | 등록과 같다. 로컬 바인딩과 중계로 붙은 원격 바인딩은 정의가 그대로다. 사본으로 붙은 원격 바인딩은 다시 설치해 사본을 바꾼다 |
| 단추 연결 시작과 돌아오기 | 단추 밖 칸 값을 Control Plane 메모리의 대기 칸(상태 값과 함께 10분 두는 기억)에 둔다. 연결 커밋과 같은 트랜잭션에서 암호문을 쓴다. 확인 도구(`call`)에는 칸 값을 본문 `values` 로 넣는다. 대시보드는 대기 파일을 쓰지 않는다 |
| 해제 | 바인딩을 모두 떼고 같은 트랜잭션에서 두 칸을 비운다. Hermes 쪽에는 지울 값이 없다 |
| 사용자 정리 | 바뀌지 않는다. 데이터 key 삭제가 남은 암호문을 풀리지 않게 한다 |

저장 거절은 `SECRET_STORE_UNAVAILABLE` 이다. `enabled()` 가 거짓일 때와, `seal` 이 데이터 key 를 풀지 못해 `IllegalStateException` 을 던질 때 모두 이 코드로 바꾼다. 웹의 연결 화면과 대화 안 연결 카드는 이 코드를 "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요." 로 보인다(스펙 DECISION22).

### 다시 연결 필요 표시

"다시 연결 필요" 는 단추 연결이 쓰던 `auth.reconnectRequired` 를 직접 입력 연결에도 쓴다. 웹은 연결 방식과 상관없이 그 표시가 있으면 "다시 연결해 주세요" 를 보인다. 다시 등록하면 표시를 지운다. 직접 입력 연결의 표시는 옛 값을 옮기지 못한 연결에 남은 것이고 지금은 새로 생기지 않는다.

### 값 없이 도구 목록을 내지 못하는 플러그인

2026-12-02 에 소스를 읽어 확인했다(스펙 DECISION23).

| 플러그인 | 방식 | 값 없이 도구 목록 | 고칠 것 |
| --- | --- | --- | --- |
| Gmail | 로컬 | 낸다. 도구 등록이 값을 읽지 않고, 토큰은 도구를 부를 때 env 에서 읽는다 | 없음 |
| 네이버 블로그 | 로컬 | 낸다. `createServer` 가 값과 상관없이 도구를 등록한다 | 없음 |
| 네이버 쇼핑 | 로컬 | 칸이 없다 | 없음 |
| 토스증권 | 로컬 | 낸다. 클라이언트가 호출 때 env 를 읽는다 | 없음 |
| 커리어(`connectors/career`) | 로컬 | 낸다. 운영자 env 만 기동에 필요하고 GitHub 값은 선택이다. 값 없이 뜬 자식은 GitHub 도구가 "연결 안 됨" 으로 답하지만, 실행기가 첫 호출에서 값으로 다시 띄운다 | 없음 |
| 가치투자 온톨로지(저장소 밖, 원격) | 원격 | 내지 못한다. 서버가 `/mcp` 의 모든 요청에 토큰을 요구해 401 로 답한다 | 서버는 고치지 않는다. 중계가 마지막 확인의 목록으로 답한다(DECISION11, 아래 "PR3 원격 중계") |

운영 목록에는 이 저장소가 모르는 플러그인이 더 있을 수 있다. PR1 배포 전에 코디네이터가 운영 목록의 로컬 플러그인마다 값 없이 `tools/list` 가 되는지 운영 저장소 절차로 본다. PR1 은 저장소 플러그인마다 빈 env 로 도구 목록을 받는 테스트를 더한다.

### PR2 단추 연결

| 자리 | 바뀌는 것 |
| --- | --- |
| 암호문 JSON | `oauth` 칸에 provider, refresh token, 받은 scope 를 둔다 |
| 교환(`exchange`) | Control Plane 은 본문에 `stateless: true` 를 넣고, 대시보드는 파일을 쓰지 않고 refresh token 과 받은 scope 를 응답에 담는다. Control Plane 은 그 값을 대기 칸 메모리에 `nonce` 와 함께 10분 둔다 |
| 확인 도구 | 대기 칸의 access token 을 주는 `p` 표식 주소를 `oauth_token_url` 로 넣는다 |
| commit | 대시보드를 부르지 않는다. 연결 커밋과 같은 트랜잭션에서 `oauth` 칸을 쓴다 |
| 갱신(`refresh`) | 본문에 `refresh_token` 을 넣는다. 대시보드는 그 값으로 제공자를 부르고, 바뀐 refresh token 을 응답에 담는다(바뀌지 않으면 받은 값). Control Plane 은 연결의 갱신 잠금과 주인 행 잠금 안에서 바뀐 값을 쓴다. 쓰기 전에 Control Plane 이 멈추면 GitHub 처럼 매번 바뀌는 제공자는 옛 refresh token 이 거절되어 "다시 연결 필요" 가 된다. 응답을 받은 즉시 쓰는 것으로 줄인다 |
| 취소(`revoke`) | 본문에 `refresh_token` 을 넣는다 |
| discard | 흐름을 버릴 때 부른다. GitHub access token 취소만 한다. 같은 연결의 흐름이 둘 돌면 Control Plane 메모리가 마지막에 시작한 흐름만 연결을 쓰게 한다 |
| 토큰 통로 | `k` 표식의 access token 은 값 받기 경로가 그 연결의 표식을 받은 뒤 2분 안에만 준다. 없으면 409 다. 통로 주소는 값을 받은 자식 env 에 남지만, 플러그인은 도구를 부르는 동안 통로를 부르고 그 직전에 값 받기가 있다. 실행 밖 호출은 `k` 를 열지 않고, 요청마다 5분짜리 `d<연결 번호>.<만료 epoch 초>.<HMAC>` 표식 주소를 `oauth_token_url` 로 넣는다. 사건 감지처럼 주기로 도는 호출이 `k` 를 열어 두지 않게 하려는 것이다(스펙 DECISION1) |
| 대시보드 | 파일을 읽지도 쓰지도 않는다. 본문에 `refresh_token` 이 없는 갱신과 취소, `stateless` 가 없는 교환은 400 이다 |

제공자 표와 제공자 호출은 그대로 대시보드에 둔다([ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) 의 "Control Plane 은 서비스 주소를 모른다"). 바뀌는 것은 refresh token 의 자리뿐이다.

### PR3 원격 중계

| 자리 | 하는 일 |
| --- | --- |
| 중계 경로 | `/internal/connector-relay/{표식}`. Streamable HTTP 의 `POST`, `GET`, `DELETE` 를 받는다. JWT 없이 받고 표식이 바인딩을 정한다 |
| 표식 | `r<바인딩 번호>.<HMAC>`. 같은 바인딩이면 늘 같다. 무작위 값이면 다시 설치할 때마다 서버 정의가 바뀌어 반영을 다시 기다린다. 서명 비밀은 서버 비밀값의 새 줄 `connector_relay_signing` 이고 처음 쓸 때 만든다. 표식은 서버 정의에 있어 같은 계정이 읽는다(스펙 DECISION16) |
| 원격 주소와 헤더 틀 | 카탈로그가 원격 플러그인의 주소와 헤더 틀을 `remote: {url, headers: [{name, prefix, field}], login?}` 로 낸다(PR3a). 지금 대시보드가 설치에 쓰는 같은 값이고, `field` 는 칸 key 다. `login` 은 로그인 없는 서버라고 적은 플러그인만 `none` 이다 |
| 첫 `server/discover` 요청 | 표식과 중계 대상을 확인한 뒤 원격에 보내지 않고 같은 요청 번호로 [HTTP 404와 JSON-RPC -32601](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http)을 돌려준다. 클라이언트는 `initialize`로 연결을 이어 갈 수 있다 |
| `initialize`, `ping`, `tools/list`, 알림 | 헤더 값 없이 원격 서버에 넘긴다. `tools/list` 결과의 루트 `additionalProperties: false` 를 지운다. 원격 서버가 401 이나 403 으로 답하면 아래 "마지막 목록" 으로 답한다. 선언한 도구만 받는 플러그인의 목록은 [선언으로 거른다](../../connectors/google-drive/design.md#도구-목록-거르기) |
| 마지막 목록 | 등록과 "연결 다시 확인"(실행 밖 호출이라 값을 넣는다)에서 받은 `initialize` 결과와 `tools/list` 결과를 연결 줄의 새 칸 `relay_tools`(`TEXT NULL`, 비밀 아님)에 둔다. 값 없는 요청이 거절되면 중계가 이 칸으로 `initialize`, `tools/list` 에 답하고 `ping` 에는 빈 결과로 답한다. 칸이 비었으면 원격 서버의 거절을 그대로 넘긴다. 해제하면 비운다 |
| `tools/call` | 선언한 도구만 받는 플러그인이면 거른 목록에 없는 도구를 값을 꺼내기 전에 거절한다. 인자의 `_fos_credential` 을 떼고 값 받기 경로와 같은 확인을 한다. 통과하면 헤더 틀에 값을(단추 연결이면 access token 을) 넣어 넘기고, 아니면 원격 서버에 보내지 않고 오류 결과를 답한다 |
| 응답 | SSE 를 그대로 흘려보낸다. `Mcp-Session-Id` 는 그대로 오간다. redirect 는 따라가지 않는다 |
| 마지막 목록으로 답한 연결의 session | 중계가 `initialize` 를 대신 답했으면 원격 서버에 session 이 없다. 그 연결의 `tools/call` 은 중계가 헤더 값을 넣은 `initialize` 와 `notifications/initialized` 를 먼저 보내 원격 session 을 따로 열고, 그 session 으로 호출을 보낸 뒤 `DELETE` 로 닫는다. 이 연결의 `GET`(서버 알림 스트림)에는 405 로 답한다 |
| 바인딩 설치 | Control Plane 이 `bind: {vault, relay_url}` 을 보내면 대시보드가 정의의 `url` 을 중계 주소로, 헤더를 비우고 `strict_redirect_headers` 를 참으로 두며 이름 대응에 `credential: true` 를 쓴다. `.env` 에 사본을 쓰지 않고 남은 사본 줄을 지운다. 칸과 단추 연결, `login: none` 이 모두 없는 원격 플러그인은 중계하지 않는다 |

**토큰 없이 목록을 내지 못하는 원격 서버.** 가치투자 온톨로지 서버는 `initialize` 부터 401 로 답한다. Claude Code 와 Codex 가 그 401 로 OAuth 로그인을 시작하므로 서버는 고치지 않고 위 "마지막 목록" 으로 답한다(DECISION11).
원격 서버에 도구가 새로 생기거나 바뀌면 사용자가 연결 화면에서 "연결 다시 확인" 을 눌러야 에이전트에 보인다. 값은 주인의 도구 호출에만 나간다는 수준은 서버를 고치는 쪽과 같다.
`listed_tools` 를 넓히지 않고 새 칸을 두는 것은, 그 칸이 표준 플러그인의 상시 허락 판정이 읽는 모양이라 바꾸면 판정의 읽기도 바뀌기 때문이다. 연결 하나에 목록 한 벌이라 새 테이블은 필요 없다.

### Hermes 에 기대는 것

| 동작 | 근거 | 확인 |
| --- | --- | --- |
| `pre_tool_call` 의 `modify` 가 MCP 도구 인자에 얕게 합쳐진다. 중계 도구 `tool_call` 로 부를 때도 안쪽 인자에 합쳐진다 | [확장 지점](../../../../hermes/docs/contract/extension-points.md#확장-지점)과 [hook 이 받는 것](../../../../hermes/docs/contract/tool-hooks.md#hook-이-받는-것), `_fos_payment` 운영 | PR1a 가 계약 검사에 두 경로를 더한다 |
| 닫힌 스키마(`additionalProperties: false`)의 MCP 도구는 선언하지 않은 인자를 부르기 전에 거절한다 | v1.0.8 `tools/arg_validation.py` 의 `_closed_schema_refusal` | 실행기가 스키마를 열므로 거절되지 않는지 계약 검사로 본다 |
| stdio 자식 env 는 정의의 `env` 와 몇 이름뿐이다 | 같은 문서의 "MCP 프로세스의 환경 값" | 지금 그대로 |
| 대화가 없어도 MCP 서버를 띄우고, 원격은 180초마다 keepalive 를 보낸다 | 같은 문서의 "원격 MCP 연결의 keepalive 와 쉬기" | 지금 그대로 |

Hermes 를 올릴 때 첫 두 줄을 다시 본다. `modify` 가 MCP 인자까지 가지 않으면 모든 로컬 플러그인 도구가 `ticket` 으로 실패하고, 계약 검사가 먼저 잡는다.

## 실패와 일관성

- **값 받기와 판정 사이의 경합**: 판정 뒤 연결을 해제하거나 값을 바꾸면 값 받기의 4, 5 가 지금 상태로 다시 본다. 해제한 연결에 값이 나가지 않는다
- **두 profile 의 같은 연결**: 연결 하나를 에이전트 여럿에 붙이면 profile 마다 실행기가 따로 뜬다. 표식이 profile 과 session 에 묶여 서로의 호출로 받지 못한다
- **동시 호출**: 실행기는 다시 띄우는 동안 들어온 호출을 줄에 세운다. 같은 값이면 다시 띄우지 않고 바로 넘긴다
- **값 바꾸기와 도구 호출이 겹침**: 앞 호출은 옛 값으로 돌고 다음 호출이 새 값으로 다시 띄운다. 지금의 재시작 대기보다 빠르다
- **되돌리기**: Hermes 쪽에 옛 보관 파일이 없다(스펙 DECISION8). 보관 파일을 쓰던 이전 이미지로 되돌리면 그 연결들은 다시 등록한다
- **Control Plane 만 되돌림**: 이전 Control Plane 은 표식을 주지 않아 새 정의 서버의 호출이 모두 실패하고, 보관 파일이 없어 확인도 실패한다.
- **Control Plane 이 멈춤**: 판정이 이미 막으므로 값 받기도 멈추는 것은 지금과 같다. 떠 있는 자식은 받은 값을 쥐고 있지만 도구 호출은 판정에서 막힌다
- **값 받기 주소 설정이 비었다**: 칸이나 OAuth 를 가진 로컬 플러그인의 설치를 거절한다. 운영 설정은 이미 브라우저 중계와 토큰 통로가 쓴다

## 검증 전략

| REQ | 경계 | 확인 |
| --- | --- | --- |
| REQ1 | Control Plane 등록, 대시보드 설치 | 합성 사용자의 등록 뒤 암호문 칸이 있고 원문이 아니다. 대시보드 테스트가 설치 뒤 `config.yaml`, `.env`, 설정 백업, 보관 파일 디렉터리에 값이 없는지 본다 |
| REQ2 | Control Plane, 웹 | KEK 없는 설정에서 등록이 409 이고 연결 줄이 바뀌지 않는다. 웹 노드 테스트가 연결 화면과 연결 카드의 문구를 본다 |
| REQ3 | Control Plane 통합, 실행기, fos-ctx | 합성 사용자 A, B 와 실행 둘로 A 의 표식은 A 연결의 값을 받고, 같은 표식을 B 연결로 쓰면 403, 실행이 끝난 뒤 401 이나 409, 두 번째 사용은 401 이다. 등록된 하위 에이전트 session 의 표식은 끝 소식 전에는 받고, 끝 소식 뒤와 제한 시간 뒤에는 409 다. 거절 로그에 값과 표식이 없다. 실행기를 실제로 띄워 대역 서버(받은 env 를 파일로 내는 MCP 서버)로 값 없이 `tools/list` 가 되고, 표식이 있는 호출 뒤 자식 env 에 값이 있으며, 표식 없는 호출은 자식에 가지 않는지 본다. fos-ctx 테스트가 `credential: true` 인 서버에만 `_fos_credential` 을 넣고 그 밖에는 모델 인자를 `null` 로 덮는지 본다. 옛 보관 파일 정의를 실행기가 띄우지 않는지, 다시 띄울 때 손자 프로세스까지 끝나는지 본다 |
| REQ4 | Control Plane, 대시보드 | 확인, 선택지, 사건 감지, 스냅샷, 승인 실행, 금융 준비의 요청 본문에 값이 있고 대시보드 자식 env 가 그 값이다. 본문에 값이 없으면 `.env` 에 옛 사본이 있어도 자식을 띄우지 않는다. 실행이 없을 때도 돈다 |
| REQ5 | 대시보드 기동 | 옮기기는 끝나 그 테스트도 지웠다. 기동 때 경로가 바뀐 중계 정의만 다시 쓰고 다른 정의를 되돌리지 않는지 본다 |
| REQ6 | PR2. Control Plane, 대시보드 | 갱신이 바뀐 refresh token 을 저장하고 다음 갱신이 그 값을 보낸다. 최근 값 내줌이 없으면 토큰 통로가 409 다. Hermes 쪽에 OAuth 파일이 없다 |
| REQ7 | PR3. Control Plane 중계 | 대역 원격 서버로 `tools/list` 는 헤더 없이, 표식 있는 `tools/call` 은 헤더와 함께 가고, 표식 없는 호출은 원격에 닿지 않는다. 값 없는 요청에 401 로 답하는 대역 서버에서 중계가 마지막 목록으로 답하고, 칸이 비었으면 거절을 넘긴다. 설치 뒤 `.env` 에 사본이 없다 |
| REQ8 | 모든 PR | 위 테스트마다 합성 값과 표식이 응답, 로그 출력, 실행 기록, 판정 줄에 없는지 본다 |
| REQ9 | Control Plane | 해제 뒤 두 칸이 null 이다. 사용자 정리 테스트가 데이터 key 삭제 뒤 암호문이 풀리지 않는지 본다 |
| REQ10 | 실행기 | 값을 바꾼 뒤 다음 호출에서 대역 서버가 다시 떠 새 값을 받는다. 같은 값이면 다시 뜨지 않는다 |
| REQ11 | PR3. 운영 | 보관 key 를 뺀 채 띄운 뒤 로컬, 단추, 원격 도구 왕복. 운영 저장소 절차로 코디네이터가 본다. 문서는 리뷰가 본다 |

사람 계정으로 한 번 왕복시킬 것은 PR 마다 운영 배포 뒤 연결된 플러그인 도구 하나씩이다. 실제 계정 연결이 필요한 플러그인이라 품질 묶음으로 대신하지 못한다.

## 다른 기능의 규칙 변경

| 대상 | 고칠 것 | PR |
| --- | --- | --- |
| [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) | refresh token 자리의 대체된 부분 줄(이 PR) | 이 PR |
| [`code-architecture.md`](../../../code-architecture.md) | "사용자별 실행 경계" 의 로컬과 원격 플러그인 줄, "비밀값을 두는 곳", "플러그인 비밀값을 두는 곳", "경계 없음" 1번 | PR1, PR2, PR3 이 각자 바뀐 것만 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `connector_connection` | 두 칸과 `vault_stored` 의 뜻(PR1), `relay_tools`(PR3) | PR1, PR3 |
| [스펙](spec.md) 의 DECISION23 | 원격 서버는 고치지 않고 마지막 목록으로 답한다는 개정(이 PR, 설계 DECISION11) | 이 PR |
| [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "도구 호출 판정" | 응답의 `credential` | PR1 |
| [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 의 "플러그인 도구 호출을 묻는다" | `_fos_credential` 넣기와 이름 대응의 `credential` 표시 | PR1 |
| [MCP 와 토큰](../mcp/flow.md) 의 "하위 에이전트 session 을 등록할 때" | 끝 소식을 모든 등록에 적는다는 것과 값 받기의 "지금 도는 실행" | PR1 |
| [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 "실행기 정의와 옛 보관 파일"(옛 "보관 파일 암호화와 실행기 설계") | 실행기 정의와 실행기 절을 이 설계를 가리키게 줄이고, 보관 파일 절은 PR3 이 지운다 | PR1, PR3 |
| [`hermes/docs/contract/tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md) | 위 "Hermes 에 기대는 것" 의 첫 두 줄과 실행기 정의 | PR1 |
| [`connectors/README.md`](../../../../connectors/README.md) 의 "비밀값과 권한" | 값 없이 도구를 등록하고 값은 도구를 부를 때 env 에서 읽는다는 규칙 | PR1 |
| [플러그인 연결](../../connectors/connector/flow.md) 의 옛 "보관 파일" 과 등록 표 | 값의 자리와 "다시 연결 필요" | PR1 |
| [플러그인 OAuth 연결 설계](../../connectors/connector-oauth/design.md) | OAuth 파일, 대기 파일, 갱신과 취소 본문 | PR2 |
| [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 연결 칸 카드 | 저장 거절 문구(스펙 DECISION22). 카드가 먼저 나가면 PR1 이, PR1 이 먼저 나가면 카드 PR 이 더한다 | 나중에 머지되는 쪽 |
| [Claude 구독 설계](../../admin/claude-subscription/design.md) 의 "토큰 보관" | 없음. 이미 주인의 데이터 key 로 DB 에 두고 그 사용자의 profile 에만 사본을 쓴다(스펙 DECISION3) | |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 값을 플러그인에 건네는 길 | 도구 판정의 허용 답에 일회용 값 표식을 주고 fos-ctx 가 인자로 넣는다. 실행기가 그 표식으로 Control Plane 에서 값을 받는다 | 작성자 | 판정이 이미 Control Plane MCP 와 같은 서명과 요청자 판정으로 실행과 주인을 확인한다. 값을 인자로 바로 넣으면 Hermes 의 인자 기록과 hook 을 거쳐 남을 수 있다. 연결마다 고정 표식으로 받게 하면 같은 계정의 다른 프로세스가 주인의 실행 중 아무 때나 받는다 |
| DECISION2 | 플러그인 코드를 고치지 않는다 | 실행기가 stdio MCP 중계로 남아 값 없이 자식을 띄우고, 값을 받으면 자식을 그 값으로 다시 띄운다 | 작성자 | 플러그인마다 호출 때 값을 받게 고치면 저장소 밖 플러그인까지 바꿔야 한다. 다시 띄우기는 지금의 재시작과 같은 동작이고 첫 호출이나 값이 바뀔 때만 일어난다 |
| DECISION3 | 값 표식의 수명과 자리 | 5분, 한 번, Control Plane 메모리. 판정 줄, 연결, session, `tool_call_id` 에 묶는다 | 작성자 | 판정과 실제 호출 사이는 보통 밀리초이고, 다른 hook 이나 내장 승인이 끼어도 만료되지 않을 여유를 둔다. 한 번 쓰면 끝나 길게 둬도 남는 것이 없다. 서버 한 대 전제는 단추 연결의 상태 값과 같다 |
| DECISION4 | "주인의 실행이 지금 돈다" 의 판정 | 값을 받을 때 판정과 같은 요청자 판정을 다시 하고, 하위 에이전트 session 은 끝 소식이 없고 위임 제한 시간 안일 때만 받는다 | 작성자 | 요청자 판정만 쓰면 하위 에이전트 등록이 남아 있는 한 실행이 모두 끝난 뒤에도 값이 나가 스펙 REQ3 과 어긋난다(독립 검토 2026-12-02). Control Plane MCP 도구의 규칙보다 좁히기만 하므로 스펙 DECISION1 의 확인 방식 안이다 |
| DECISION5 | 값을 두는 칸 | 연결 줄에 암호문 칸 하나와 key 번호 칸. 칸 값과 OAuth 를 한 JSON 으로 감싼다 | 작성자 | 연결 하나에 한 벌이라 칸이면 된다(스펙 DECISION12). 저장한 로그인과 같은 감싸기다 |
| DECISION6 | 저장 거절 오류 코드 | 새 코드 없이 `SECRET_STORE_UNAVAILABLE` 을 쓴다 | 작성자 | 서버 비밀값과 같은 원인(KEK 없음)이다. 화면마다 문구를 정한다 |
| DECISION7 | 옮기기의 주체 | Control Plane 기동 작업이 대시보드에서 값을 받아 감싸고, 대조한 뒤에 지우기와 정의 바꾸기를 시켰다. 끝나서 코드를 지웠다 | 작성자 | 감쌀 key 는 Control Plane 에만 있다. 옮기지 못한 연결은 "다시 연결 필요" 로 두어 판정이 막는다(스펙 DECISION18) |
| DECISION8 | 직접 입력 연결의 "다시 연결 필요" | 단추 연결의 `auth.reconnectRequired` 를 모든 연결에 쓴다 | 작성자 | 화면과 알림이 이미 있는 표시다. 새 상태 값을 만들지 않는다 |
| DECISION9 | 단추 연결의 갱신 주체(스펙 DECISION17) | 제공자 호출은 대시보드에 두고, refresh token 원본은 Control Plane 이 갖고 요청마다 넘긴다 | 작성자 | 제공자 주소는 대시보드에서 관리한다([ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md)). 대시보드가 파일 없이 돌면 Hermes 쪽에 남는 것이 없다 |
| DECISION10 | 토큰 통로의 확인 | `k` 는 값 받기 뒤 2분 안에만 열고, 실행 밖 호출은 요청마다 5분짜리 `d` 표식을 쓴다 | 작성자 | access token 도 값이다(스펙 DECISION1). 실행 밖 호출이 `k` 를 열게 하면 15분마다 도는 사건 감지 때문에 통로가 거의 늘 열려 있다(독립 검토 2026-12-02). 통로 주소를 호출마다 바꾸면 자식을 매번 다시 띄워야 한다 |
| DECISION11 | 토큰 없이 도구 목록을 내지 못하는 원격 서버(가치투자 온톨로지) | 서버는 고치지 않는다. 값 없는 목록 요청이 거절되면 중계가 마지막 확인에서 받은 목록으로 답한다. 목록은 연결 줄의 새 칸 `relay_tools` 에 둔다 | 사용자 2026-12-02 | 서버를 토큰 없이 답하게 고치면 Claude Code 와 Codex 가 401 로 OAuth 로그인을 시작하는 흐름이 바뀌고 다른 저장소 작업이 PR3 앞에 놓인다. 값을 내주는 수준은 두 쪽이 같다. 도구가 바뀌면 "연결 다시 확인" 이 필요한 비용은 받아들인다. 스펙 DECISION23 의 "고친다" 를 원격 서버에 한해 이 처리로 바꾼다 |
| DECISION12 | PR1 의 나눔 | Hermes 묶음(PR1a)과 Control Plane(PR1b) 둘로 나눠 앞의 것을 먼저 배포한다 | 작성자 | plugin 은 한 배포 동안 옛 Control Plane 을 받는다(rule-66). 값은 PR1b 배포 때 한 번에 옮겨진다 |
| DECISION13 | 값 바꾸기의 반영 | 실행기가 값의 지문을 비교해 다음 호출에서 다시 띄운다. 로컬 바인딩은 재설치와 재시작 대기가 없다 | 작성자 | 정의에 리비전을 둘 까닭이 없어진다. 스펙 REQ10 의 "다음 실행부터 새 값" 을 더 빨리 지킨다 |
| DECISION14 | 원격 중계의 서명 비밀 | 서버 비밀값의 새 줄 `connector_relay_signing` | 작성자 | 단추 연결의 서명 비밀을 새로 만들 때 원격 정의를 다시 쓰지 않게 나눈다 |
| DECISION15 | 표식을 넣을 서버 | 대시보드가 이름 대응 파일에서 중계 정의 서버에만 `credential: true` 를 쓰고 fos-ctx 는 그 서버에만 넣는다. 실행기는 정의 모양으로 옛 동작과 중계 동작을 나눈다 | 작성자 | 옛 정의 서버에 넣으면 닫힌 스키마에서 Hermes 가 호출 전에 거절한다. 실행기가 모든 정의를 중계로 돌리면 PR1a 와 PR1b 사이에 옛 Control Plane 이 표식을 주지 않아 모든 도구가 실패한다(독립 검토 2026-12-02) |
| DECISION16 | 옮기기가 정의를 바꾼 바인딩 | 재시작 대기로 두고 운영이 gateway 를 재시작했다. 옮기기와 함께 끝났다 | 작성자 | 재시작 전에는 옛 프로세스가 돌아 표식을 받을 중계가 없었다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION1, DECISION2, DECISION8, DECISION12, DECISION13, 이 설계 DECISION1, DECISION2, DECISION4 | architecture(security) | [ADR-20261202 / connector-secrets](../../../../connectors/docs/adr/ADR-20261202-connector-secrets.md) | 이 설계의 "값 보관", "값 표식", "실행기", 구현 뒤 `code-architecture.md` |
| 스펙 DECISION17, 이 설계 DECISION9, DECISION10 | architecture | 같은 ADR. [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) 에 대체된 부분 줄을 단다 | 이 설계의 "PR2 단추 연결" |
| 이 설계의 "구현하며 정한 것"(카탈로그의 원격 주소와 헤더 틀) | architecture | [ADR-20261204 / connector-generic-connection](../../../../connectors/docs/adr/ADR-20261204-connector-generic-connection.md) 에 카탈로그의 책임을 기록한다 | 이 설계의 "PR3 원격 중계", 대시보드 plugin README 의 "카탈로그 응답" |
| 이 설계 DECISION3, DECISION5 부터 DECISION8, DECISION12 부터 DECISION14 | architecture | 필요 없음. 기존 관례(서버 한 대 메모리, 저장한 로그인의 감싸기, 배포 순서)를 따르는 내부 선택이다 | 이 설계 |
