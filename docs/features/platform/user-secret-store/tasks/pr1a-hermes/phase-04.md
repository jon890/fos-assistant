# Phase 04. 대시보드 직접 실행 경로가 본문 values 를 받는다

**Execution profile**: standard

## 목표

Control Plane 이 실행 밖에서 부르는 대시보드 경로가 본문의 `values` 와 `oauth_token_url` 로 자식 env 를 만들고, 본문에 없으면 지금처럼 보관 파일이나 `.env` 를 읽는다.

**범위 외**: Control Plane 이 값을 넣는 것(PR1b), 단추 연결의 refresh token(PR2).

## 컨텍스트

**요구사항**: REQ4, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "Control Plane 이 부르는 경로", "등록과 해제" 의 단추 연결 행

- `connector_run.py` 의 `_connector_call_request`(call, tools)는 이미 `values` 를 받지만 통로 주소는 `vault` 와 `oauth` 로만 받는다. `oauth_token_url` 을 `values` 와 받는다.
- `connector_events.py` 의 `_connector_events_request`, `connector_snapshot.py` 의 `_connector_snapshot_request` 와 `_snapshot_env`, `connector_run.py` 의 `_connector_execute_request`(execute, prepare)는 `connector_launch._binding_env` 로 칸 env 를 읽는다. 본문 `values` 가 있으면 그것을 쓴다.
- `connector_prepare.py` 의 `_guard_operation` 은 `fresh_env = _binding_env(...)` 로 값을 다시 읽어 비교한다. 본문 `values` 가 있으면 값이 한 곳에서만 오므로 그 비교를 건너뛰고, 값이 비지 않았는지와 `scope_arg` 비교는 그대로 한다.
- OAuth 경로 `connector_oauth.py` 의 `begin` 과 `commit`, 저장 `connector_oauth_store.py` 의 `_begin`, `_commit` 은 대기 보관 파일과 본 보관 파일을 쓴다. 새 Control Plane 은 `values_in_request: true` 를 보내고, 그때는 OAuth 대기 파일만 다룬다(옛 갈래는 PR2 가 지운다).

## 의도 메모

- 본문 `values` 는 칸 key 로 받은 문자열 사전이다. 모르는 key 는 버리고(옛 manifest 의 칸이 남은 연결), 문자열이 아니거나 CR, LF, NUL 이 있으면 실행하지 않는다. 없는 칸은 빈 값이다. 확인 도구 `call` 은 지금처럼 모르는 key 와 형식을 엄격히 본다.
- `oauth_token_url` 은 `values` 와 함께, `oauth` 를 선언한 플러그인에만 받는다. 빈 글이나 http(s) 주소다. 옛 `vault` 와 `oauth` 모양과 섞지 않는다.
- 단추 연결의 대기 중 확인(설계의 `call` 의 `oauth: pending`)은 `{"tool", "values", "oauth_token_url": <exchange 에 보낸 대기 표식 주소>}` 다. Control Plane 은 `exchange` 본문의 `token_url` 로 그 주소를 이미 안다. 이 모양을 README 에 적어 PR1b 와 맞춘다.
- 중계 정의 바인딩에 본문 `values` 가 없으면 실행하지 않는다(`unavailable`). 값을 읽을 곳이 없다.
- 응답과 로그에 값을 넣지 않는다. 기존 경고 줄은 예외 종류만 쓴다.

## 작업 항목

### 1. 본문 값 읽기 도우미

`connector_launch.py` 에 `_request_field_env(manifest, body)` 를 더한다. 본문에 `values` 가 없으면 None, 있으면 `{칸 env: 값}` 과 통로 env(`oauth_token_url` 또는 빈 값)를 돌려주고, 모양이 틀리면 `ValueError` 다.
`_binding_env(profile_dir, manifest, entry, body=None)` 는 본문 값이 있으면 그것을, 없으면 지금처럼 읽는다.

### 2. 경로마다 본문 검사

- call, tools: 모양 `{"values", "oauth_token_url"?}` 을 더한다.
- events: `{"profile", "since"}` 에 선택 `values`, `oauth_token_url`.
- snapshot: `{"profile", "operation", "args"}` 에 선택 `values`, `oauth_token_url`.
- execute, prepare: 지금 키에 선택 `values`, `oauth_token_url`. `_guard_operation` 은 `"values" in body` 면 `fresh_env` 비교를 건너뛴다.

### 3. OAuth `begin`, `commit` 의 `values_in_request`

- `BODIES` 의 `begin` 은 `values` 대신 `values_in_request: true` 도 받는다. 그때 `_begin(vault, connector, None, provider)` 이 대기 보관 파일을 쓰지 않고 OAuth 대기 파일만 쓴다.
- `commit` 은 선택 `values_in_request: true` 를 받는다. 그때 `_commit` 은 대기 보관 파일을 읽지 않고 OAuth 파일만 본 자리로 옮기며 보관 파일을 쓰지 않는다. 남은 대기 보관 파일은 지운다.
- 두 키의 값은 `true` 만 받는다.

### 4. 테스트

- `hermes/tests/test_connector_call.py`: `values` 와 `oauth_token_url` 로 부르면 자식 env 의 통로 env 가 그 주소다. `vault` 와 `oauth_token_url` 은 400 이다.
- `hermes/tests/test_connector_execute.py`: 보관 파일 없이 중계 정의 바인딩(`launcher_support.relay_entry`)에 본문 `values` 로 실행하면 자식 env 가 그 값이다. 본문 없으면 `unavailable`. 옛 보관 파일 정의는 본문 없이 지금처럼 돈다.
- `hermes/tests/test_connector_events.py`, `hermes/tests/test_connector_snapshot.py`: 본문 `values` 가 자식 env 에 간다. 본문 없는 옛 요청은 지금 결과와 같다.
- `hermes/tests/test_connector_guard_transport.py`(금융 준비와 승인 실행): 본문 `values` 가 있으면 scope 칸이 비었을 때 `scope` 단계로 멈추고, 값이 있으면 보관 파일 없이 통과한다.
- `hermes/tests/test_connector_oauth_routes.py`: `values_in_request` 의 begin 은 대기 보관 파일을 쓰지 않고, commit 은 보관 파일을 쓰지 않는다. begin(`values_in_request`), exchange, 대기 확인 `call`(values 와 대기 표식 주소), commit(`values_in_request`)을 한 번에 지나는 사례를 둔다. 옛 begin, commit 은 지금 그대로다.
- `hermes/tests/test_connector_standard_plugin.py`: `tools` 경로가 본문 `values` 와 `oauth_token_url` 로 붙는다.
- 사례마다 응답 본문과 로그 출력에 합성 값이 없다(REQ8).

### 5. `hermes/plugins/dashboard-profile-api/README.md`

Control Plane 이 부르는 경로 표나 해당 절에 `values`, `oauth_token_url`, `values_in_request` 를 적는다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_connector_call test_connector_execute test_connector_events test_connector_snapshot test_connector_oauth_routes test_connector_oauth_flow test_connector_standard_plugin test_connector_conditional_validation test_connector_guard_transport
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_launch.py` | 수정 (_request_field_env) |
| `hermes/plugins/dashboard-profile-api/connector_run.py` | 수정 (call, execute 본문) |
| `hermes/plugins/dashboard-profile-api/connector_events.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_snapshot.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_prepare.py` | 수정 (fresh_env) |
| `hermes/plugins/dashboard-profile-api/connector_oauth.py` | 수정 (values_in_request) |
| `hermes/plugins/dashboard-profile-api/connector_oauth_store.py` | 수정 (values_in_request) |
| `hermes/tests/test_connector_call.py` | 수정 |
| `hermes/tests/test_connector_execute.py` | 수정 |
| `hermes/tests/test_connector_events.py` | 수정 |
| `hermes/tests/test_connector_snapshot.py` | 수정 |
| `hermes/tests/test_connector_oauth_routes.py` | 수정 |
| `hermes/tests/test_connector_guard_transport.py` | 수정 |
| `hermes/tests/test_connector_standard_plugin.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
