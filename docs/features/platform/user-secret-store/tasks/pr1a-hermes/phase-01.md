# Phase 01. 실행기 중계 동작

**Execution profile**: standard

## 목표

정의 env 에 값 받기 주소가 있는 실행기는 플러그인 서버 앞의 stdio MCP 중계로 남아, 값 없이 자식을 띄우고 도구 호출의 값 표식으로 받은 값으로 자식을 다시 띄운다.

**범위 외**: 새 정의를 만들고 알아보는 대시보드 코드(phase 02), fos-ctx(phase 03), Control Plane 의 값 받기 경로(PR1b).

## 컨텍스트

**요구사항**: REQ3, REQ8, REQ10

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "실행기", "실행기 정의", "값이 지나는 곳"

- 지금 실행기 `hermes/plugins/dashboard-profile-api/connector_launcher.py` 는 보관 파일을 풀어 `execve` 로 실제 서버가 된다. 이 동작(옛 정의)은 그대로 둔다. `launch(argv, environ)` 가 정의 env `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이 있으면 중계로 간다.
- 실행기는 plugin 패키지 `__init__.py` 를 실행하지 않고 빈 패키지 `_fos_connector_launcher` 로 같은 디렉터리의 모듈만 읽는다(`_modules`). 중계 코드는 새 모듈 `connector_launcher_relay.py` 에 두고 같은 방법으로 읽는다. 표준 라이브러리만 쓴다.
- 인자 모양은 옛 정의와 같다: `<연결 id c<번호>> <플러그인 id> <칸 key>=<env>... [@oauth=<env>] -- <command> <args>...`. `_parse_args` 를 그대로 쓰되, 중계에서는 env 이름이 `FOS_ASSISTANT_CONNECTOR_` 로 시작하면 거절한다.
- 값 받기 요청과 응답(PR1b 의 Control Plane 이 맞춘다): `POST <values_url>` 본문 `{"ticket", "connection", "connector"}`, 200 응답 `{"values": {<칸 key>: <값>}, "oauth_token_url": <http(s) 주소> | null}`. 거절 응답 본문은 `{"error": "<까닭 낱말>"}` 이다(`ticket`, `connection_mismatch`, `run_inactive`, `not_ready`, `reconnect_required`, `key_unavailable`).
- 테스트 도우미는 `hermes/tests/test_connector_launcher.py` 의 `run_definition` 처럼 실제 자식 프로세스를 띄운다.

## 의도 메모

- 자식을 처음부터 값으로 띄우지 않는다. 값은 주인의 실행 중 도구 호출에만 받는다(스펙 DECISION23).
- 메인 스레드는 Hermes 표준 입력을 읽고, 일반 메시지는 처리 줄에 넣는다. 응답(메서드 없는 메시지)과 줄에 없는 요청을 가리키는 `notifications/cancelled` 는 줄을 거치지 않고 바로 자식에 넘긴다. 다시 띄우기를 기다리는 동안 자식이 보낸 sampling 요청의 답이 막히지 않게 하려는 것이다.
- 처리 스레드 하나가 줄을 차례로 처리한다. 다시 띄우는 동안 들어온 메시지는 줄에서 기다린다(설계의 "줄에 세운다").
- 30초 안에 자식의 진행 중 요청이 끝나지 않으면 그 호출에만 `busy` 오류 결과를 답하고 자식은 그대로 둔다. 줄의 다음 호출은 다시 같은 판단을 받는다.
- 값 지문은 `{칸 env: 값}` 과 통로 주소를 정렬한 JSON 의 SHA-256 이다. 처음 자식의 지문은 없음(`None`)으로 두어 값 있는 첫 호출이 늘 다시 띄운다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_launcher.py`

- `VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"`, `RELAY_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_"` 를 더한다.
- `launch` 는 `_modules()` 다음에 `environ` 에 `VALUES_URL_ENV` 가 있으면 `connector_launcher_relay.relay(argv, environ, schema)` 를 부르고 그 종료 코드로 끝난다. 없으면 지금 코드 그대로다.
- 모듈 머리말에 두 동작을 적는다.

### 2. `hermes/plugins/dashboard-profile-api/connector_launcher_relay.py` 신규

- `relay(argv, environ, schema) -> int`: 인자를 읽고(옛 `_parse_args` 와 같은 규칙에 `FOS_ASSISTANT_CONNECTOR_` 앞머리 거절), 값 받기 주소가 `http://` 나 `https://` 가 아니면 `arguments` 로 78 을 낸다.
- 자식 env: 실행기 env 에서 `FOS_ASSISTANT_CONNECTOR_` 로 시작하는 이름을 빼고, 칸 env 와 통로 env 를 받은 값(처음은 빈 값)으로 두고, 실제 command 디렉터리를 PATH 앞에 둔다(옛 `_child_env` 와 같다).
- 자식은 `subprocess.Popen(stdin=PIPE, stdout=PIPE, stderr=None, start_new_session=True)` 로 띄운다.
- 메시지 처리 표는 설계 "실행기" 의 표를 따른다.
  - `initialize` 요청은 기억하고 넘긴다.
  - 자식의 `tools/list` 응답은 도구마다 `inputSchema` 루트의 `additionalProperties: false` 만 지운다.
  - `tools/call` 은 `params.arguments._fos_credential` 을 뗀다. 칸 인자도 `@oauth` 도 없으면 값을 받지 않고 넘긴다. 있으면 표식이 없을 때 `ticket_missing` 오류 결과를 답한다. 표식이 있으면 값 받기를 부르고(5초, redirect 없음, 한 번), 실패하면 까닭 낱말을 담은 오류 결과를 답한다. 받은 값의 지문이 다르면 다시 띄운 뒤 넘긴다.
  - 자식이 Hermes 에 보낸 요청은 그대로 넘기고, 다시 띄운 뒤 옛 자식 세대의 요청에 온 답은 버린다.
- 오류 결과는 `{"jsonrpc": "2.0", "id": <id>, "result": {"content": [{"type": "text", "text": <글>}], "isError": true}}` 이다. 글은 `connector-launcher: 연결 값을 받지 못했다(<까닭>).` 다음 줄 `다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다` 이고, `reconnect_required` 는 다음 방법을 `사용자에게 연결 화면에서 이 연결을 다시 연결해 달라고 알린다` 로, `busy` 는 `잠시 뒤 다시 부른다` 로 쓴다. 값, 주소, 표식을 넣지 않는다.
- 값 받기 응답 검사: `values` 는 문자열 값만 받고 NUL 이 있으면 `invalid_response`. 칸 대응에 없는 key 는 버린다. `oauth_token_url` 은 null 이거나 http(s) 문자열이다. 거절 본문의 `error` 가 `^[a-z_]{1,40}$` 가 아니면 `http_<상태>` 다. 닿지 못하면 `unreachable` 이다.
- 다시 띄우기: 진행 중 요청이 비기를 30초 기다리고, 넘으면 `busy` 를 답한다. 일부러 끝낸다고 표시하고 표준 입력을 닫은 뒤 5초, `SIGTERM` 을 process group 에, 다시 5초 뒤 `SIGKILL`. 새 자식에 기억한 `initialize` 를 `fos-launcher-<n>` 번호로 보내 답(30초 제한)을 버리고 `notifications/initialized` 를 보낸다.
- 줄에 선 호출을 가리키는 `notifications/cancelled` 가 오면 그 호출을 줄에서 빼고 넘기지 않는다.
- 자식이 스스로 끝나면 일부러 끝낸 표시가 없을 때만 같은 종료 코드로 끝난다(`os._exit`). Hermes 표준 입력이 닫히면 자식을 위와 같이 끝내고 0 으로 끝난다.
- stderr 에는 `connector-launcher: <까닭 낱말>` 만 쓴다. traceback 을 쓰지 않는다.

### 3. `hermes/tests/relay_fake_server.py` 신규와 `hermes/tests/test_connector_launcher_relay.py` 신규

- 대역 서버: 표준 라이브러리만 쓰는 줄 단위 JSON-RPC MCP 서버. `initialize`, `tools/list`(루트 `additionalProperties: false` 인 도구 하나), `tools/call`(받은 인자와 자기 env 의 칸 값, pid 를 결과 글로 낸다) 에 답한다. 기동마다 pid 를 파일에 한 줄 더한다. 인자로 손자 프로세스를 하나 띄우는 모드를 둔다.
- 대역 값 받기 서버: `http.server` 를 테스트 안 스레드로 띄우고 표식별 답(값, 거절 낱말, 지연)을 정한다. 받은 요청 본문을 기록한다.
- 사례:
  - 값 없이 뜬 자식이 `tools/list` 에 답하고 Hermes 가 받은 스키마에 루트 `additionalProperties` 가 없다. 이때 값 받기 요청이 없다
  - 표식 있는 호출 뒤 자식의 칸 env 가 받은 값이고 자식 인자에 `_fos_credential` 이 없다. 값 받기 본문이 `{"ticket", "connection", "connector"}` 다
  - 표식 없는 호출은 자식에 닿지 않고 `ticket_missing` 오류 결과다
  - 같은 값의 두 번째 호출은 다시 띄우지 않고(pid 하나), 값이 바뀐 호출은 새 자식이 새 값을 받는다(REQ10)
  - 거절(`run_inactive`, `reconnect_required`)과 닿지 못함이 오류 결과의 까닭 낱말로 나오고, 결과와 stderr 에 값, 표식, 주소가 없다(REQ8)
  - 다시 띄울 때 손자 프로세스까지 끝난다
  - 칸 없는 정의는 값을 받지 않고 `_fos_credential` 만 떼어 넘긴다
- `hermes/tests/test_connector_launcher.py` 의 기존 사례가 옛 정의의 `execve` 동작을 계속 지킨다.

### 4. `hermes/plugins/dashboard-profile-api/README.md` 의 "실행기(`connector_launcher.py`)" 절

중계 동작 한 단락과 설계 "실행기" 를 가리키는 링크를 더한다. 옛 동작 설명은 "보관 파일 정의" 갈래로 남긴다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_connector_launcher_relay test_connector_launcher
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_launcher.py` | 수정 (중계 갈래) |
| `hermes/plugins/dashboard-profile-api/connector_launcher_relay.py` | 신규 |
| `hermes/tests/relay_fake_server.py` | 신규 |
| `hermes/tests/test_connector_launcher_relay.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 (실행기 절) |
