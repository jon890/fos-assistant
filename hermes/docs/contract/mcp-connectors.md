# Hermes 계약: 플러그인 MCP 서버

플러그인 MCP 서버에 값을 넘기는 길, 원격 MCP 서버의 헤더, 도구 정의의 갱신, 카탈로그 응답, 토스증권 REST 호출 한도를 갖는다.

## MCP 프로세스의 환경 값

Hermes v1.0.8 소스로 확인했다.
운영에서 서로 다른 사용자 토큰으로 실행한 결과는 포함하지 않는다.

### profile별 토큰 전달

공유 gateway의 `_profile_runtime_scope`는 profile의 `.env`를 읽어 secret scope에 넣는다.
프로세스 전체의 `os.environ`을 사용자별 토큰으로 바꾸지 않는다.
[gateway의 profile 문맥](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/run.py#L1658-L1676)과
[secret scope의 파일 읽기](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/secret_scope.py#L312-L324)가 근거다.

MCP 설정의 `${VAR}` 참조는 `_interpolate_env_vars`가 현재 profile의 `get_secret`으로 펼친다.
`_build_safe_env`는 일반 profile 비밀값을 자식 프로세스에 모두 물려주지 않는다.
MCP 서버 설정의 `env`에 명시한 값이 자식 프로세스에 전달된다.
[환경 값 처리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/transport.py#L949-L981)와
[`StdioServerParameters` 생성](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L1235-L1252)이 근거다.

따라서 플러그인의 토큰을 profile `.env`에 저장하는 것과 함께,
MCP 서버의 `env`에 그 이름의 `${이름}` 참조가 있어야 한다. 가계부라면 `env.ACCOUNTBOOK_API_TOKEN`에 `${ACCOUNTBOOK_API_TOKEN}` 이다.
토큰 원문을 `.mcp.json`이나 `config.yaml`에 쓰지 않는다.
사용자가 넣는 다른 칸(`assistant.json` 의 `fields[].env`)도 같은 방식으로 전달한다.
운영자가 주는 값(`operator_env`)은 profile `.env` 를 거치지 않는다. 대시보드 plugin 이 설치할 때 운영 목록의 값을 서버 정의의 `env` 에 직접 넣는다([플러그인 설치](../../../docs/features/connectors/connector/flow.md)).
운영자가 주는 비밀은 이 방식으로 넘기지 못한다. `${이름}` 은 그 profile 의 secret scope 에서만 풀리고, 공유 gateway 는 scope 에 없는 이름을 프로세스 env 에서 찾지 않는다([`get_secret`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/secret_scope.py#L245-L276)). 그래서 `operator_secrets` 는 지원하지 않는다([ADR-046](../../../connectors/docs/adr/ADR-046-운영-비밀은-operator-env-와-다른-칸으로-선언하고-자식-mcp-프로세스에만-넣는다.md)).
선택 값을 쓰지 않을 때에는 MCP 설정의 해당 env 항목을 빼거나 값으로 빈 문자열을 직접 쓴다.
비어 있거나 없는 값을 `${VAR}` 하나로 참조한 env 항목은 자식에게 넘기지 않는다. 다른 글과 섞어 쓴 참조는 `${VAR}` 원문이 남는다.

로컬 플러그인의 바인딩은 이 참조 대신 실행기 정의를 쓴다. 정의 모양은 [사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "실행기 정의" 가 갖는다. 기대는 점은 이렇다.

- 자식 env 는 `PATH`, `HOME`, `USER`, `LANG`, `LC_ALL`, `TERM`, `SHELL`, `TMPDIR`, `XDG_*`, 그 profile 의 `HERMES_HOME`, 정의의 `env` 다(`_build_safe_env`). 외부 비밀 저장소를 연결했으면 거기서 온 값 가운데 Hermes 가 직접 쓰지 않는 것도 온다. 실행기가 쓸 값 받기 주소는 정의의 `env` 에 값으로 넣는다
- command 가 절대 경로면 그대로 쓰고, 그 디렉터리를 자식 `PATH` 앞에 붙인다([`_resolve_stdio_command`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/transport.py#L1122-L1156)). 실행기도 실제 command 에 같은 일을 한다
- Hermes 를 올릴 때 이 두 함수가 정의의 `env` 를 그대로 넘기는지 다시 본다. 바뀌면 실행기가 값 받기 주소를 받지 못해 로컬 플러그인 서버가 모두 뜨지 않는다

다른 profile의 값을 기본값으로 쓰지 않는다.

새 profile의 MCP 발견은 profile 문맥을 복사해 별도 실행 스레드로 전달한다.
같은 서버 이름을 여러 profile이 쓰더라도 토큰을 펼치는 문맥이 유지된다.
[새 profile의 MCP 발견](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/run_profile_reconcile.py#L536-L546)이 근거다.
이 판정은 profile별 설정과 명시적인 환경 변수 참조를 전제로 한다.

### 설정 저장과 gateway 연결 확인

`GET /v1/toolsets`는 내장 toolset의 켜짐 상태와 도구 이름을 반환한다.
MCP 서버의 실제 등록 도구 목록을 열거하지 않는다.
API server에는 `GET /v1/tools` 경로가 없다.
[API server 경로와 `_handle_toolsets`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server.py#L2340-L2368)를 읽어 확인했다.

대시보드 `POST /api/mcp/servers/{name}/test`는 해당 profile의 비밀값으로 별도 연결을 만들고,
도구 목록을 읽은 뒤 연결을 닫는다. 대시보드 프로세스가 그 서버에 이미 연결돼 있으면 새로 연결하지 않고 그 연결의 도구 목록을 답한다. 쿼리 `refresh=true`를 주면 항상 새로 연결한다.
성공은 서버 실행과 환경 값 전달을 확인하지만, 다른 프로세스인 공유 gateway의 연결이 갱신됐다는 뜻은 아니다.
`GET /api/mcp/servers`도 저장된 설정의 요약이다.
[MCP 대시보드 API](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/web_routers/mcp.py#L197-L228)와
[`probe_or_live_mcp_server`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/mcp_config.py#L768-L827)가 근거다.

probe 성공과 바인딩 응답의 `restart_required: false`, `reload_pending: false`를 함께 연결 준비 판정에 쓸 수 있다. `restart_required`가 참이면 같은 이름의 기존 MCP 연결을 다시 만들려 gateway 재시작을 기다리고, `reload_pending`이 참이면 gateway의 다음 설정 맞추기 주기를 기다린다.
이 판정은 공유 gateway의 요청 profile에서 실제로 등록된 도구를 확인한 결과와 다르다.
실제 가계부 도구와 Control Plane MCP 도구를 호출하는 운영 확인이 따로 필요하다.
gateway 재시작은 다른 profile의 실행에도 영향을 주므로 요청 처리에서 자동 실행하지 않는다.
운영 연결 확인과 필요한 재시작은 `fos-home-infra`가 맡는다.

MCP 프로세스의 환경 값은 실행할 때 복사된다. 값을 바꾸면 연결을 다시 만들어야 새 값을 쓴다.
공유 gateway는 60초마다 profile마다 `mcp_servers`와 그 profile이 만든 연결을 맞춘다.

| 바뀐 것 | 다음 맞추기 주기에 하는 일 |
| --- | --- |
| 새 이름 | 그 서버를 연결한다 |
| 빠졌거나 `enabled: false`인 이름 | 그 서버만 끊는다 |
| 같은 이름의 command, args, env, url, headers. `${이름}`으로 참조한 `.env` 값도 펼친 뒤 비교한다 | 그 서버만 끊고 새 값으로 다시 연결한다 |
| 같은 이름의 `tools` 필터, `timeout` 같은 노출 설정 | 연결을 두고 설정만 바꾼다. 바꾸지 못하면 다시 연결한다 |

v0.23.5는 이름만 비교해 정의나 `.env` 값의 교체가 gateway 재시작을 기다렸다. 우리 plugin은 지금도 그 교체에 `restart_required`를 참으로 답해, 도는 답이 끝난 뒤 그 서버만 껐다 켜게 한다.

뗀 이름을 다시 붙이는 것은 다음 맞추기에 맡긴다.
[설정 맞추기](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/runtime.py#L766-L835)와
[맞추기 작업](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/run_profile_reconcile.py#L728-L753)이 근거다. 2026-12-26 에 v1.0.8 이미지에서 맞추기 함수를 직접 돌려, 명령 인자나 정의에 적은 env 가 바뀐 서버가 새 프로세스로 바뀌는 것을 확인했다. gateway 를 띄운 채 `.env` 값만 바꾼 경우는 재지 않았다.

바인딩 설치는 이 차이로 `reload_pending`과 `restart_required`를 나눠 답한다([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)).
재시작이 필요한 동안에는 에이전트를 활성화하지 않는다.

### 환경 항목 제거

Hermes의 `DELETE /api/env`는 본문 `{ "profile": "<profile>", "key": "ACCOUNTBOOK_API_TOKEN" }`으로
해당 profile의 환경 항목을 제거한다.
없는 항목은 404다.
`PUT /api/env`에 빈 값을 넣는 것과 항목 제거를 구분한다.
[환경 API](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/web_routers/config_env.py#L1309-L1324)와
[요청 모델](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/web_models.py#L46-L48)이 근거다.
우리 대시보드 plugin 은 이 메서드를 기계용 인증에 열지 않는다. 플러그인 칸 값은 profile 환경 파일에 두지 않기 때문이다.

## 원격 MCP 서버

`mcp_servers` 의 정의에 `url` 이 있으면 Hermes 는 자식 프로세스 대신 그 주소에 Streamable HTTP 로 붙는다.
원격 플러그인을 설치한 서버 정의가 이 모양이다([ADR-20261026 / remote-mcp-plugin](../../../connectors/docs/adr/ADR-20261026-remote-mcp-plugin.md)).

### 헤더의 `${이름}` 풀이

`config.yaml` 을 읽을 때 `_interpolate_env_vars` 가 `url` 과 `headers` 를 포함한 정의 전체의 `${이름}` 을 그 profile 의 secret scope 로 펼친다.
연결 직전에 주인 profile 의 scope 로 한 번 더 펼치고, `_require_rendered_remote` 가 `url` 이나 `headers` 에 펼쳐지지 않은 `${이름}` 이 남았으면 연결하지 않는다.
그 서버에는 요청을 보내지 않고 연결 실패가 된다.
그래서 원격 플러그인의 칸 값도 profile `.env` 에 있어야 하고, 헤더 값에는 그 이름의 `${이름}` 참조만 둔다.
[설정 읽기와 펼치기](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/transport.py#L1303-L1355)와
[연결 직전의 다시 펼치기](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/manager.py#L166-L181)가 근거다.

다만 context 변수는 `_CONTEXT_VAR_RESOLVERS`가 먼저 풀고, `hermes_cli/profile_env.py`의 `_GLOBAL_ENV_EXACT`, `_GLOBAL_ENV_PREFIXES`에 속한 이름은 프로세스 env를 읽는다. 원격 플러그인의 칸은 대문자 env 이름만 받고, OS 와 Python 의 전역 이름과 `HERMES_`, `TERMINAL_`, `GATEWAY_RELAY_`, `API_SERVER_` 접두를 거절한다. 대시보드와 Hermes가 서로 다른 출처의 값을 보내는 일을 막는다.
[전역 이름의 상수](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/profile_env.py#L25-L68)가 근거다.

### 헤더는 연결할 때 한 번 정해진다

펼친 헤더는 연결을 만들 때 HTTP 클라이언트의 기본 헤더가 되고, 그 연결이 사는 동안 바뀌지 않는다.
`mcp-protocol-version` 헤더는 정의의 `protocol` 이 `legacy` 나 `handshake` 이고 헤더에 없을 때만 Hermes 가 직접 더한다.
profile `.env` 의 토큰을 바꾸면 위 "설정 저장과 gateway 연결 확인" 의 맞추기가 연결을 다시 만들 때까지 옛 헤더를 보낸다.
[Streamable HTTP 연결](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L1282-L1307)이 근거다.

### redirect

Hermes 의 Streamable HTTP 클라이언트와 연결 전 content-type 확인 요청은 redirect 를 따라간다(`follow_redirects=True`).
scheme, host, port 가운데 하나라도 다른 곳으로 가면 `Authorization` 헤더만 지운다.
그 밖의 설정 헤더는 서버 정의의 `strict_redirect_headers` 가 참일 때만 지운다. 우리가 설치하는 원격 서버 정의는 이 키를 참으로 둔다.
이 키가 참이면 SSE 전송으로는 연결하지 않는다. Streamable HTTP 가 거절돼 SSE 로 다시 시도할 때도 요청을 보내기 전에 실패한다.
헤더를 지워도 307/308 redirect의 POST 본문과 내부망 목적지는 막지 않는다. plugin은 운영 목록 `url`만 쓰며, 운영 환경의 egress 제한은 `fos-home-infra` 후속이다.
[redirect 헤더 처리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/errors.py#L434-L475)와 [SSE 거절](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L1140-L1144)이 근거다.

대시보드 plugin 의 `call` 과 `execute` 는 Hermes 를 거치지 않고 같은 주소에 직접 붙는다. 이 경로는 redirect 를 따라가지 않고 호출 실패로 답한다.

### 도구 정의의 갱신

2026-12-24 에 Hermes `v0.23.5` 의 소스를 읽고, 같은 버전의 이미지에서 실제 MCP 클라이언트로 확인했다.
`v1.0.8` 은 소스만 대조했다(2026-12-24). 알림 처리와 다시 연결할 때의 등록은 `tools/mcp/connection.py` 에, keepalive 기본 간격은 `tools/mcp/models.py` 에 있고 아래 표의 동작은 같다.
`v1.0.8` 은 목록을 다시 읽는 사이 연결이 바뀌면 그 결과를 버린다. 새 연결이 다시 알림을 받으므로 갱신이 빠지지 않는다.

Hermes 는 연결할 때 `tools/list` 를 읽어 도구를 프로세스 메모리에 등록하고, 같은 내용을 profile 의 `mcp_schema_cache.json` 에도 쓴다.
이 파일을 읽어 등록하는 것은 서버 정의에 `lazy: true` 가 있을 때뿐이다. 우리는 이 키를 쓰지 않으므로 파일은 메모리에 등록한 정의의 사본이다. 파일을 지워도 메모리의 정의는 바뀌지 않는다.

| 일어난 일 | 등록한 도구 정의와 파일 |
| --- | --- |
| MCP 서버만 다시 떴다. 연결이 끊기지 않았다 | 그대로다. keepalive 가 `tools/list` 인 연결도 그 응답을 버린다 |
| 연결이 끊겨 다시 연결했다 | 그대로다. 목록을 다시 읽지만 도구가 이미 등록돼 있으면 읽기 전용 표시만 새로 쓴다 |
| 연결이 쉬는 상태(parked)가 됐다가 되살아났다 | 바뀐다. 쉴 때 도구를 등록에서 뺐기 때문이다 |
| `serverInfo.version` 이 바뀌었다 | 그대로다. 비교하지 않는다 |
| `notifications/tools/list_changed` 를 받았다 | 바뀐다. 목록을 다시 읽어 같은 이름의 도구를 새 정의로 바꾼다. 연결과 진행 중인 호출은 끊기지 않는다 |
| gateway 를 다시 띄웠다 | 바뀐다 |

[다시 연결할 때의 등록과 알림 처리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py), [keepalive 기본 간격](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/models.py), [캐시 파일](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/schema.py)이 근거다.

Control Plane 은 Hermes 가 어느 정의를 등록해 두었는지 알 수 없다. 내려간 사이 Hermes 가 다시 연결하면, 새 정의의 목록을 읽어 간 연결도 등록은 옛 정의다.
그래서 추측하지 않고 연결마다 한 번 이 알림을 보낸다(`McpToolListSessions`).

- `initialize` 응답의 `Mcp-Session-Id` 로 연결을 구분한다. 알린 기록은 메모리에만 있어, Control Plane 이 다시 뜨면 끊기지 않은 연결에도 다시 한 번 알린다. 떠 있는 동안 정의가 바뀌어도 알린다.
- 연결하며 읽는 첫 `tools/list` 에는 알리지 않고 그다음 요청에 알린다. 첫 목록에 알리면 Hermes 의 최초 등록과 알림 처리가 겹쳐, 도구가 새로 생겼다는 경고가 남는다.
- 알릴 때는 요청에 SSE 로 답하고 응답 앞에 알림을 끼운다. keepalive 의 `ping` 에도 끼운다. 서버가 먼저 보내는 스트림(`GET`)은 열지 않는다. 그 밖의 응답은 JSON 이다.
- 알린 뒤 60초(`assistant.mcp-tool-list.refresh-wait`) 안에 `tools/list` 가 오지 않으면 알림이 사라진 것으로 보고 다음 요청에 다시 알린다.
- 정의가 그대로여도 연결마다, Control Plane 이 다시 뜰 때마다 목록을 한 번 더 읽는다.
- 대화가 없는 연결은 다음 keepalive(기본 180초)에 알림을 받는다. 그 전에 시작한 실행은 옛 정의로 돈다.

## 토스증권 REST 전체 지원의 호출 한도

서비스별 계약은 [토스증권 플러그인](../../../docs/features/connectors/tossinvest-connector/flow.md)의 "토스증권 REST 전체 지원"이 갖는다.
Hermes core에는 서비스 이름이나 주문 기능을 더하지 않는다. Bun 플러그인의 기존 client와 범용 승인 plugin 경계를 사용한다.
Bun client는 저장소가 고정한 [공식 OpenAPI 원문](../../../connectors/tossinvest/tests/fixtures/openapi-1.2.32.json)의 operation 계약과 그룹 예산을 갖는다. 인증과 조회 operation의 정본은 [api-contract.ts](../../../connectors/tossinvest/src/api-contract.ts)의 `CURRENT_OPERATIONS`이며, 여기에 선언한 operation이 이 큐를 사용한다. 그 밖의 operation(금융 producer 등)은 이 큐에 등록하지 않았다. 새 조회 도구의 운영 반영은 배포 뒤 확인해야 한다.

### 그룹별 예산

| 그룹 | 공식 기본 초당 한도 | 적용 |
| --- | --- | --- |
| AUTH | 5 | token 발급·재발급도 큐 사용 |
| ACCOUNT, STOCK_ALL | 1 | 서로 다른 그룹 |
| ASSET, STOCK, RANKING, SECTOR, SECTOR_RANKING, ORDER_HISTORY, CONDITIONAL_ORDER | 5 | 그룹별 독립 큐 |
| MARKET_INFO | 3 | 환율과 두 캘린더 공유 |
| MARKET_DATA | 15 | 호가·시세·체결·상하한가 공유 |
| MARKET_DATA_CHART | 20 | 종목 캔들 |
| STOCK_TRADING_TREND, MARKET_INDICATOR, MARKET_INDICATOR_PRICE, CONDITIONAL_ORDER_HISTORY | 10 | 각각 독립 그룹. 실제 operation 그룹은 기준 JSON 적용 |
| MARKET_INDICATOR_CHART | 5 | 지표 캔들 |
| ORDER | 10 | 정정·취소 포함. 피크도 10 |
| ORDER_INFO | 6, 09:00~09:10 KST는 3 | 기존 보수적 334ms보다 공식 조건을 정확히 반영 |

canonical JSON의 지표 prices 설명은 MARKET_INDICATOR이고 개요에는 MARKET_INDICATOR_PRICE도 있다.
임의로 다른 그룹으로 옮기지 않는다. 구현 직전 공식 JSON과 해당 응답 헤더를 대조해 차이를 남기며 기본은 JSON의 MARKET_INDICATOR다.
X-RateLimit-Limit, Remaining, Reset과 Retry-After를 읽어 더 낮은 허용 한도를 우선한다. Reset은 epoch가 아니라 재충전까지 예상 초다.
모든 요청과 재시도는 한도 큐를 통과한다. 같은 프로세스에서 그룹 예산은 origin/client ID별로 공유한다.
토큰 캐시와 발급 single-flight의 identity는 정규화한 API origin, trim한 client ID, 메모리 내 credential identity의 조합이다.
origin은 URL.origin으로 scheme·host·기본 port를 정규화한다. apiBase는 고정 origin만 허용하고 사용자정보·query·fragment·추가 path는 거절한다. production 입력에는 apiBase를 노출하지 않는다.
credential identity는 실제 발급에 쓴 trim한 secret이 같은 동안만 공유하는 프로세스 내부 불투명 식별자다. secret이 교체되면 새 identity이며 secret이나 그 해시를 로그·파일·오류·모델 결과에 남기지 않는다.
그룹 예산은 origin/client ID별로 공유해 secret 교체로 한도를 우회하지 않는다. 토큰은 다른 origin 또는 credential identity와 공유하지 않는다.
각 요청은 사용한 token 값을 캡처한다. 재발급 가능한 401도 실패한 token이 현재 캐시 값과 일치할 때만 무효화한다. 늦은 401은 새 token을 버리지 않고 현재 token으로 유한 재시도한다.
캐시는 공식 expires_in에서 기존 TOKEN_MARGIN_MS를 뺀 수명 안에서만 유효하다. 짧은 양의 수명은 기존 규칙을 유지하되 공식 만료를 넘기지 않는다. 0·음수·범위 초과 수명은 발급 오류이며 fallback으로 수명을 발명하지 않는다.
만료·실패 시 token과 완료된 issuing 참조를 제거한다. identity 저장소는 요청 acquire/release로 사용 수를 관리하고 진행 중 발급·요청이 없는 만료 entry를 다음 acquire/release 때 제거한다. 프로세스 종료와 시험 teardown에서 전체 참조를 정리한다.
동일 identity 단일 발급, 다른 origin/secret 분리, 교체 중 발급 결과의 identity 격리, stale 401의 새 token 보존, 만료·실패·teardown 정리와 반복 revoke의 유한 실패를 직접 단언한다.
현재 single_binding은 연결 하나의 바인딩 중복만 막는다. probe, verify/options, prepare, 승인 실행은 별도 stdio 프로세스일 수 있으므로 프로세스 메모리 큐만으로 전역 예산을 보장하지 않는다.
별도 token broker나 비밀 디스크 캐시를 추가하지 않는다. 플러그인 전용 client를 사용하고 각 프로세스는 응답 헤더와 유한 재시도로 경쟁을 처리한다.
두 프로세스가 동시에 발급하면 이전 토큰이 철회될 수 있음을 로컬 시험으로 검증한다. 반복 token-revoked는 명확한 UNAVAILABLE이며 영구 재발급 반복을 하지 않는다.
GET은 429 재시도 최대 1회, expired-token/token-revoked 재발급 최대 1회와 전체 전송 최대 3회를 적용한다. 5xx와 일반 401/403은 자동 재전송하지 않는다.
큐 대기도 전체 호출 deadline 안에 포함하며 준비 RPC 15초와 실행 권한 60초를 넘겨 쓰기를 시작하지 않는다.
금융 POST/DELETE는 1회 전송만 허용한다. token 확보와 대기 후 승인 만료·revision·baseline을 다시 확인하고 처음 전송하기 전까지 실패하면 HTTP 쓰기 0회다.
전송 뒤 timeout, 네트워크 단절과 해석 불가능한 결과는 UNKNOWN이며 credential 재발급이나 429로 쓰기를 다시 보내지 않는다.
로그와 모델 응답에서 Authorization, secret, ticket, 계좌번호 원문을 제외한다. 오류는 허용한 코드와 제한한 외부 오류 상세를 전달한다. 외부 오류는 카탈로그의 `upstream_errors` 에 선언된 코드에서만 결과 turn 에 외부 글로 감싼다.

## 카탈로그의 도구 상세 설명과 요약

`/api/connectors/catalog`의 schema 2 `tools.<이름>.description`과 `tools.<이름>.summary`는 선택 평문이다. 원문 선언에서 별도 `tool_descriptions`와 `tool_summaries`로 정규화한 뒤 응답에만 합친다. 정책 dict에는 넣지 않으며, 누락하거나 표시 계약을 어긴 값은 응답에서 생략한다. 표시 문자, 길이 계약과 SDK 정본 연결은 [플러그인 연결](../../../docs/features/connectors/connector/flow.md)의 "도구 이름과 요약"이 갖는다.
`/api/connectors/catalog` 의 `transport` 는 MCP 서버 정의의 `type`(없으면 `stdio`, 원격은 `http`)을 그대로 낸다. Hermes 는 [stdio 서버를 자식으로 띄우고](#mcp-프로세스의-환경-값) [http 서버에는 직접 연결한다](tool-hooks.md#원격-mcp-연결의-keepalive-와-쉬기). 이에 따라 Control Plane 은 로컬 플러그인에는 값 받기 주소를, 칸이나 단추 연결이 있거나 로그인 없는 서버라고 적은(`login: none`) 원격 플러그인에는 그 바인딩의 Control Plane 중계 주소(`bind.relay_url`)를 설치 본문에 넣는다. 칸과 단추 연결, `login: none` 이 모두 없는 원격 플러그인과 마지막 목록이 없는 옛 원격 연결은 값을 넣는다. 칸의 뜻은 [`dashboard-profile-api/README.md`](../../plugins/dashboard-profile-api/README.md) 의 "카탈로그 응답" 이 갖는다.

원문 전체 canonical SHA와 호환 순서는 [플러그인 도구 정책](../../../docs/features/connectors/connector-policy/flow.md)의 "표시 메타데이터와 보호 해시"가 갖는다. 카탈로그 읽기는 MCP 프로세스나 서비스 API를 시작하지 않는다.

## 사용자 브라우저 화면 도구

Hermes는 Control Plane이 노출한 `browser_page_open`, `browser_page_read`, `browser_page_screenshot`, `browser_page_click`, `browser_page_act`로 사용자의 지금 화면을 다룬다. 창 번호는 Control Plane이 관리한다. 주소로 가기는 지금 창에서 이동한다. 사이트가 팝업을 열면 다음 읽기는 그 팝업을 보고, 닫히면 앞 화면으로 돌아온다.
