# Phase 02. 새 실행기 정의의 설치와 알아보기, 이름 대응의 credential, 기동 이관

**Execution profile**: standard

## 목표

바인딩 설치가 `bind.values_url` 을 받으면 값 없는 중계 정의를 쓰고, 대시보드의 비교, 이름 대응, 기동 이관이 새 정의를 맞는 설치로 본다.

**범위 외**: 대시보드 직접 실행 경로의 본문 `values`(phase 04), export 와 purge(phase 05).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ5

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "실행기 정의", "값 표식"(표식은 중계 정의로 바뀐 서버에만), "Control Plane 이 부르는 경로"(바인딩 설치)

- 정의를 만들고 알아보는 코드는 `hermes/plugins/dashboard-profile-api/connector_launch.py` 다(`_launcher_server`, `_launcher_parts`, `_launcher_current`, `_launcher_inner`, `_without_revision`, `_binding_env`). 비교는 `connector_server_match.py` 의 `_server_matches`, 소유 기록 검사는 `connector_state.py` 의 `_connector_state`, 이름 대응은 `connector_state.py` 의 `_connector_tool_map` 이다.
- 설치 요청은 `connector_install.py` 의 `_connector_request` 가 `bind.vault` 로 보관 파일을 읽어 `connector_binding.py` 의 `_connector_bind_config` 에 넘긴다.
- 기동 이관 `connector_binding_migration.py` 의 `_migrate_binding` 은 지금 값의 보관 파일 정의가 아니면 보관 파일 정의로 다시 쓴다. 새 정의를 되돌리지 않게 고친다.
- 옛 Control Plane 은 `bind: {vault}` 만 보낸다. 그 요청은 지금처럼 보관 파일 정의를 쓴다(rule-66).

## 의도 메모

- 새 정의의 env 는 운영자 env, 주인 env, 칸 env 빈 값, 통로 env 빈 값, `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이다. 보관 파일 디렉터리, key 파일, 리비전 env 는 없다. 값을 바꿔도 정의가 그대로라 재설치가 없다(REQ10).
- 원격 플러그인은 PR3 전까지 `bind.values` 를 받아 `.env` 사본을 쓴다. 값의 출처만 보관 파일에서 본문으로 바뀐다.
- 기동 이관은 중계 정의를 옮긴 것으로 본다. 경로가 바뀌어 지금 값과 맞지 않으면 같은 값 받기 주소로 중계 정의를 다시 만든다. 보관 파일을 읽지 않는다.
- 이름 대응의 `credential: true` 는 manifest 와 맞는 중계 정의 서버에만 쓴다. 옛 정의 서버에 쓰면 닫힌 스키마에서 Hermes 가 호출 전에 거절한다(설계 DECISION15).

## 작업 항목

### 1. `connector_launch.py`

- `RELAY_VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"` 와 주소 검사 `_values_url_ok(value)`(http(s), 2048자 이하, 공백과 제어 글자 없음)를 더한다.
- `_relay_server(manifest, server, vault, values_url)` 신규: `_launcher_server` 와 같은 args 를 쓰고, env 는 칸 env 와 통로 env 를 빈 값으로 두고 실행기 env 셋 대신 값 받기 주소를 둔다.
- `_launcher_parts` 결과에 `relay`(값 받기 주소 env 가 있는지)를 더한다. `_is_relay(server)` 를 더한다.
- `_launcher_current`: 중계 정의는 command, 실행기 경로, 칸 대응, 통로 인자, 연결 id 모양, 칸 env 와 통로 env 가 빈 값인지, 값 받기 주소 모양, 보관 파일 env 셋이 없는지를 본다. 보관 파일 정의는 지금 그대로다.
- `_launcher_inner`: 값 받기 주소 env 도 뺀다. `_without_revision` 은 그대로다.
- `_binding_env`: 중계 정의면 `ValueError`(값은 요청 본문이 준다. phase 04 가 본문을 받는다).

### 2. `connector_state.py`

- `_connector_tool_map`: manifest 와 맞는 서버이고 `_is_relay(entry["server"])` 면 `"credential": True` 를 더한다.
- `_connector_state` 의 실행기 정의 검사는 중계 정의에도 같다(연결 id 가 기록의 `vault` 와 같아야 한다).

### 3. `connector_install.py` 와 `connector_binding.py`

- 요청 검사: `bind` 의 키는 `vault` 에 `values_url` 이나 `values` 가운데 하나를 선택으로 더한 것과 `guard`, `cycle` 이다. `values_url` 은 `_values_url_ok`, `values` 는 문자열 사전이다.
- `values_url` 이 있으면 로컬 플러그인만 받는다(원격이면 400). 보관 파일을 읽지 않고, 칸 값 없이 `_connector_bind_config(..., vault, {}, ..., values_url=...)` 를 부른다. 정의는 `_relay_server` 다. `.env` 의 칸 줄은 지금처럼 지운다.
- `values` 가 있으면 원격 플러그인만 받는다(로컬이면 400). `_vault_values(manifest, values, oauth=_has_oauth(vault))` 로 검사하고 `.env` 사본을 쓴다.
- 둘 다 없으면 지금 코드 그대로다.
- `_connector_bind_config` 의 빈 선택 칸 처리(`values.get`)가 빈 사전에서도 돈다.

### 4. `connector_binding_migration.py`

- `_migrate_binding(profile_dir, plugin, entry, values_url=None)` 로 바꾼다. `values_url` 이 없고 기록이 중계 정의면 그 정의의 주소를 쓴다.
- 중계로 가는 갈래는 보관 파일을 읽지 않고 `_relay_server(manifest, legacy, entry["vault"], values_url)` 를 목표로 한다. 이미 지금 값과 같으면 정의를 그대로 둔다(`kept`). `.env` 의 칸 줄 지우기는 같다.
- 기동 이관(`values_url` 인자 없음)은 보관 파일 정의를 지금처럼 다룬다.

### 5. 테스트

- `hermes/tests/test_connector_relay_binding.py` 신규:
  - `bind.values_url` 설치 뒤 `config.yaml` 의 정의가 중계 정의이고, `config.yaml`, `.env`, 설정 백업, 보관 파일 디렉터리에 합성 값이 없다(REQ1). 이름 대응의 그 서버에 `credential: true` 가 있고 상태 조회가 `configured: true` 다
  - 옛 `bind: {vault}` 설치는 지금처럼 보관 파일 정의이고 이름 대응에 `credential` 이 없다
  - 같은 요청을 다시 보내면 바뀌는 것이 없다(`changed: false`)
  - 로컬에 `values`, 원격에 `values_url` 은 400 이다. 원격 `values` 설치는 `.env` 에 사본을 쓴다
  - 중계 정의가 있는 profile 에서 기동 이관을 돌려도 정의가 그대로다. 실행기 경로만 바뀐 중계 정의는 같은 주소의 중계 정의로 다시 쓴다
  - 중계 정의를 Hermes 처럼 띄우면(phase 01 의 대역 서버) 값 없이 `tools/list` 가 된다
- `hermes/tests/launcher_support.py` 에 `relay_entry(case, profile, connector, values_url, vault="c1")` 를 더해 다른 테스트가 중계 정의 바인딩을 만들 수 있게 한다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_connector_relay_binding test_connector_launcher test_connector_binding_migration test_dashboard_profile_api_connector_binding_install test_dashboard_profile_api_connector_binding_refresh
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_launch.py` | 수정 (중계 정의) |
| `hermes/plugins/dashboard-profile-api/connector_state.py` | 수정 (credential) |
| `hermes/plugins/dashboard-profile-api/connector_install.py` | 수정 (bind.values_url, bind.values) |
| `hermes/plugins/dashboard-profile-api/connector_binding.py` | 수정 (중계 정의 설치) |
| `hermes/plugins/dashboard-profile-api/connector_binding_migration.py` | 수정 (중계 정의 유지) |
| `hermes/tests/launcher_support.py` | 수정 (relay_entry) |
| `hermes/tests/test_connector_relay_binding.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 (실행기 정의, 기동 이관, 이름 대응) |
