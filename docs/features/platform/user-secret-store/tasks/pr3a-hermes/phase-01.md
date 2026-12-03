# Phase 01. 원격 바인딩의 중계 정의 설치와 대조

**Execution profile**: deep

## 목표

Control Plane 이 원격 바인딩 설치에 `bind.relay_url` 을 보내면 대시보드가 값 사본 없이 Control Plane 중계 주소를 가리키는 원격 정의를 쓰고, 그 정의를 manifest 와 맞는 정의로 알아보며 이름 대응에 `credential: true` 를 둔다.

**범위 외**: purge, export, 카탈로그(phase 02). Control Plane 중계 경로 자체(PR3b).

## 컨텍스트

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR3 원격 중계" 표와 "값 표식", `hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md`

- 원격 정의는 `connector_remote._remote_server` 가 만든다. 모양은 `{"url", "headers", "strict_redirect_headers": true, "enabled": true}` 에 선택 `tools.exclude` 다. 소유 기록 모양 검사는 `_remote_record_ok`, manifest 대조는 `_remote_server_matches`(`connector_server_match._server_matches` 가 부름)다.
- 바인딩 설치는 `connector_install._connector_request` 가 `bind` 모양(`BIND_SHAPES`)을 보고 `connector_binding._connector_bind_config` 를 부른다. 로컬의 `values_url` 갈래(`connector_launch._relay_server`)가 같은 일을 하는 선례다. 지금 원격은 `bind.values` 로 값을 받아 `.env` 에 사본을 쓴다.
- 이름 대응(`connector_state._connector_tool_map`)은 `_is_relay(entry["server"])` 인 서버에만 `credential: true` 를 쓴다. fos-ctx 는 이 표시가 있는 서버의 호출에만 `_fos_credential` 을 넣는다(`hermes/plugins/fos-ctx/connector_policy.py` 의 `_credential_args`). 원격 서버에도 같은 표시가 있어야 Control Plane 중계가 표식을 받는다.
- 테스트 대역은 `hermes/tests/dashboard_profile_api_support.py` 의 `remote_connector`(서버 이름 `remote`, 칸 `token` 이 `Authorization: Bearer ${REMOTE_TOKEN}`)다. 설치 테스트 틀은 `hermes/tests/test_connector_relay_binding.py` 다.

## 의도 메모

- 중계 정의는 `{"url": <relay_url>, "headers": {}, "strict_redirect_headers": true, "enabled": true}` 와 manifest 정의의 `tools.exclude` 다. 헤더를 비워 Hermes 가 `.env` 를 참조하지 않는다.
- 중계 주소의 모양은 http(s) 이고 경로의 끝이 `/internal/connector-relay/r<숫자>.<패딩 없는 base64url>` 이다. 그 앞 경로 조각은 `connector_schema.OWNER_BROWSER_VALUE_RE` 와 같은 글자 규칙으로 8개까지 받는다. Control Plane 은 값 받기 주소처럼 `gateway-base-url` 에서 끝의 `/internal/browser-gateway` 만 떼어 주소를 만들기 때문이다(`ConnectorBindingInstalls`). 쿼리, fragment, 계정 정보, `$`, 공백과 제어 글자는 받지 않는다(`_remote_url_ok` 와 같은 규칙에 경로 검사를 더한다). 정의만 보고 중계 정의인지 알아보려면 경로 모양이 필요하다. 소유 기록에 새 키를 두면 옛 대시보드로 되돌릴 때 기록 모양 검사가 깨진다.
- 중계 정의는 manifest 의 주소나 헤더와 비교하지 않는다. 주소는 Control Plane 이 바인딩마다 정하고, 원격 서버 주소와 헤더 틀은 Control Plane 이 카탈로그에서 읽는다.
- 옛 Control Plane 의 `bind.values` 갈래와 `bind.vault` 만 보내는 갈래는 그대로 둔다(rule-66). 로컬 플러그인에 `relay_url` 이 오면 거절한다.
- 칸이 없는 원격 플러그인은 중계로 바꾸지 않는다. 지킬 값이 없고, 설계가 칸 없는 플러그인에는 값 표식을 주지 않기로 했기 때문이다(설계 "값 표식" 의 발급 조건). 그런 플러그인에 `relay_url` 이 오면 400 이다. PR3b 의 Control Plane 도 보내지 않는다. 이 정의는 보관 파일과 상관없어 PR3c 가 옛 경로를 지워도 끊기지 않는다(#1156 과 다른 점).
- 값은 어디에도 없어야 한다. 중계 표식(주소의 끝 조각)은 `config.yaml` 의 그 서버 정의, 소유 기록, 설정 백업에만 있고 설치 응답, 로그, `.env`, 이름 대응에는 없다. 설치 응답의 `bind` 에서 `relay_url` 도 뺀다.
- 원격 사본 정의에서 중계 정의로 바꾸면 정의가 달라져 `restart_required` 가 참이다. 지금 계산(`previous != server`)이 그대로 맞다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_remote.py`

- `REMOTE_RELAY_PATH_RE`(경로 `^/internal/connector-relay/r[0-9]{1,19}\.[A-Za-z0-9_-]{1,256}$`)와 `_remote_relay_url_ok(url) -> bool`.
- `_is_remote_relay(server) -> bool`: 원격 정의이고 `headers == {}`, `strict_redirect_headers is True`, 주소가 중계 모양이다.
- `_remote_relay_server(server: dict, relay_url: str) -> dict`: manifest 정의 사본(`server`)에서 주소를 바꾸고 헤더를 비운 중계 정의. 주소가 틀리면 `ValueError`.
- `_remote_server_matches(expected, recorded)` 가 `_is_remote_relay(recorded)` 도 맞다고 본다.

### 2. `hermes/plugins/dashboard-profile-api/connector_state.py`

- `_connector_tool_map`: `_is_relay(server) or _is_remote_relay(server)` 이면 `credential: true`.
- `_entry_manifest_mismatches`: 중계 정의면 `url`, `headers` 를 비교하지 않는다.

### 3. `hermes/plugins/dashboard-profile-api/connector_install.py`, `connector_binding.py`

- `BIND_SHAPES` 에 `{"vault", "relay_url"}` 를 더하고 `_remote_relay_url_ok` 로 검사한다. 로컬 플러그인이면 400 "로컬 플러그인은 relay_url 로 설치하지 않는다". 원격이면 `values = {}` 로 보관 파일을 읽지 않는다.
- `_connector_bind_config(..., relay_url=None)`: 원격이고 `relay_url` 이 있으면 `server = _remote_relay_server(server, relay_url)`. `.env` 의 그 칸 줄은 지금 정리 규칙(`cleanup_env`)이 지운다.
- 응답 본문의 `bind` 에서 `values` 처럼 `relay_url` 도 뺀다. 칸이 없는 원격 플러그인의 `relay_url` 은 400 이다.
- 다시 설치 때 기록이 원격 중계 정의면 `previous_owned_env` 에 manifest 칸 env 도 넣는다(`_bind_entry_env(manifest, owned)`). purge 가 `.env` 를 쓰기 전에 멈춰 사본 줄이 남았을 때 다시 설치가 409 로 막히지 않고 그 줄을 지운다.

### 3-1. `hermes/plugins/dashboard-profile-api/connector_launch.py`

`_binding_env` 가 로컬 중계 정의처럼 원격 중계 정의도 `ValueError("중계 정의 바인딩의 값은 요청 본문으로만 받는다")` 로 거절한다. 빈 `.env` 를 읽어 헤더 오류로 늦게 실패하지 않게 한다.

### 4. `hermes/tests/test_connector_relay_binding.py`

- 원격 바인딩을 `relay_url` 로 설치하면 `config.yaml` 정의가 중계 정의이고 헤더가 비었으며 `tools.exclude` 가 남는다. `.env` 와 profile 파일 어디에도 합성 값이 없다. 이름 대응의 그 서버에 `credential: true` 가 있다.
- `bind.values` 로 설치한 사본 정의에서 `relay_url` 로 다시 설치하면 `restart_required` 가 참이고 `.env` 의 `REMOTE_TOKEN` 줄이 사라진다. 같은 `relay_url` 로 다시 보내면 `changed` 가 거짓이다.
- 상태 조회(`GET /api/connectors`)가 중계 정의 바인딩을 `configured: true` 로 답한다. probe 경로 검사(`/api/mcp/servers/remote/test`)가 중계 정의를 받는다.
- 앞 경로 조각이 있는 중계 주소(`https://host/base/internal/connector-relay/r7.abc`)도 받는다.
- 로컬 플러그인에 `relay_url`, 칸이 없는 원격 플러그인에 `relay_url`, 쿼리나 다른 끝 경로가 붙은 주소, `$` 가 든 주소는 400 이다.
- 설치 응답과 로그 출력에 합성 값과 중계 표식이 없고, `.env` 와 이름 대응에도 중계 표식이 없다(REQ8). 값은 profile 파일과 백업 어디에도 없다.
- `.env` 에 사본 줄이 남은 원격 중계 정의 바인딩을 다시 설치하면 409 없이 그 줄이 지워진다.
- `bind.values` 갈래(옛 Control Plane)는 지금처럼 `.env` 에 사본을 쓴다(기존 `test_bind_shape_follows_transport` 유지).
- 중계 정의 바인딩을 떼면 서버 정의와 이름 대응 항목이 빠진다.

## 검증

```bash
(cd hermes/tests && python3 -m unittest test_connector_relay_binding test_connector_manifest test_dashboard_profile_api_connector_binding_install test_fos_ctx test_connector_launcher)
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_remote.py` | 수정 (중계 주소 모양, 중계 정의, 대조) |
| `hermes/plugins/dashboard-profile-api/connector_state.py` | 수정 (이름 대응 credential, 차이 로그) |
| `hermes/plugins/dashboard-profile-api/connector_install.py` | 수정 (bind.relay_url) |
| `hermes/plugins/dashboard-profile-api/connector_binding.py` | 수정 (relay_url 인자) |
| `hermes/plugins/dashboard-profile-api/connector_launch.py` | 수정 (원격 중계 정의의 `.env` 읽기 거절) |
| `hermes/tests/test_connector_relay_binding.py` | 수정 |
