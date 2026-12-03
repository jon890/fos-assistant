# Phase 02. 실행기의 옛 보관 파일 동작 지우기

**Execution profile**: standard

## 목표

실행기(`connector_launcher.py`)가 보관 파일과 OAuth 파일을 읽어 `execve` 하던 옛 동작을 지우고 중계 동작만 남긴다. 기동 이관이 옛 `${이름}` 정의를 더는 보관 파일 정의로 바꾸지 않게 한다.

**범위 외**: 바인딩 설치의 `bind.vault` 갈래, `_binding_env` 의 보관 파일 읽기, 보관 파일 `PUT`/`DELETE` 경로. 설계 "Control Plane 이 부르는 경로" 대로 PR3 이 지운다.

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "실행기", "실행기 정의", "PR 나눔"

- `hermes/plugins/dashboard-profile-api/connector_launcher.py` 의 `launch` 는 정의 env 에 `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이 있으면 `_relay` 로 가고, 없으면 `_modules`, `_read_values`, `_read_keys`, `_read_token_url`, `_child_env` 로 보관 파일을 풀어 `execve` 한다
- PR1b 옮기기가 운영의 로컬 바인딩을 모두 중계 정의로 바꿨다(운영 확인: 옮기기 7건 정상). 옮기지 못한 연결은 "다시 연결 필요" 라 판정이 그 호출을 막는다
- `connector_binding_migration._migrate_binding` 은 `values_url` 이 없고(기동 이관) 옛 `${이름}` 정의면 보관 파일을 읽어 `_launcher_server` 로 보관 파일 정의를 쓴다. 이 PR 뒤에는 그 정의가 뜨지 않는다

## 의도 메모

- 보관 파일 정의를 알아보는 코드(`_launcher_parts`, `_launcher_current`, `_server_matches`)는 남긴다. 옮기지 못한 바인딩의 떼기와 purge 가 그 정의를 알아봐야 한다
- 보관 파일 정의를 받은 실행기는 까닭 낱말 `vault_definition` 을 stderr 에 쓰고 `EXIT_CONFIG` 로 끝난다. 그 MCP 서버만 뜨지 않는다. 판정이 이미 그 연결의 호출을 막으므로 사용자에게 보이는 동작은 같다

## 작업 항목

### 1. `connector_launcher.py`

- `launch(argv, environ)` 는 `VALUES_URL_ENV` 가 없으면 `connector-launcher: vault_definition` 을 쓰고 `EXIT_CONFIG` 를 돌려준다. 있으면 지금처럼 `_relay` 다. `execve` 인자는 지운다
- `_modules`, `_read_values`, `_read_keys`, `_read_token_url`, `_child_env`, `VAULT_DIR_ENV`, `KEY_FILE_ENV` 를 지운다. `_parse_args` 의 `LAUNCHER_ENV_PREFIX` 검사는 남겨 옛 앞머리 이름을 칸 env 로 받지 않는다
- 모듈 머리 주석을 중계 동작만 남긴 내용으로 고친다

### 2. `connector_binding_migration.py`

`_migrate_binding` 에서 목표가 중계 정의가 아니면(기동 이관이 옛 `${이름}` 정의를 만난 경우) 보관 파일 정의를 쓰지 않고 `left` 로 둔다. 이미 보관 파일 정의인 바인딩의 `kept` 판정은 그대로 둔다. 쓰지 않게 된 import 를 지운다. 머리 주석을 맞춘다.

### 3. `hermes/plugins/dashboard-profile-api/README.md`

"실행기(`connector_launcher.py`)" 절과 파일 표의 실행기 줄을 중계 동작만으로 고친다. 보관 파일 정의는 "PR1b 옮기기가 바꾸지 못한 바인딩에만 남고 뜨지 않는다" 로 적는다. OAuth 경로 표에 phase 01 의 새 본문 키(`stateless`, `refresh_token`, `oauth_moved`, export 의 `oauth`)와 `values_in_request` 없는 begin 의 거절을 더한다.

### 4. 테스트

- `hermes/tests/test_connector_launcher.py`: 보관 파일 정의로 `execve` 하던 사례를 "보관 파일 정의는 `vault_definition` 으로 끝나고 값과 경로를 쓰지 않는다" 로 바꾼다. 정의 비교(`test_definition_comparison_knows_launcher_and_legacy_definitions`)는 남긴다
- `hermes/tests/test_connector_oauth_launch.py`: 실행기가 OAuth 파일의 통로 주소를 넣던 사례(`test_launcher_child_gets_the_token_url_only_when_the_oauth_file_exists`)와 `pending` 호출 사례(`test_pending_call_uses_pending_files_without_the_current_vault`)를 지우거나 새 동작으로 바꾼다
- `hermes/tests/test_connector_oauth_flow.py`, `hermes/tests/test_dashboard_failure_logs.py`: `run_definition` 으로 보관 파일 정의를 띄우던 사례를 중계 정의나 `_binding_env` 로 옮기거나 지운다. 실행기의 `oauth_unreadable` 로그 사례는 실행기에 그 읽기가 없어졌으므로 대시보드 쪽 로그만 본다
- `hermes/tests/test_connector_binding_migration.py`: 기동 이관이 옛 `${이름}` 정의를 `left` 로 두고 파일을 바꾸지 않는다
- `hermes/tests/dashboard_profile_api_support.py` 의 `launched()`: 지금은 정의의 실행기를 열고 `execve` 를 가로채 자식 env 를 읽는다. 보관 파일 정의면 실행기를 열지 않고 `connector_launch._launcher_parts` 로 실제 command 와 args 를, `connector_launch._binding_env(profile_dir, manifest, entry)` 로 칸 env 를 만들어 같은 `(0, {"command", "argv", "env"})` 모양으로 돌려준다(정의 env 에서 `FOS_ASSISTANT_CONNECTOR_VAULT_` 앞머리를 뺀 값에 칸 env 를 얹는다). 이 도우미를 쓰는 테스트(`grep -l 'launched(' hermes/tests/*.py` 로 찾는다. 설치, 첨부, 떼기, env, 바인딩 갱신과 보안, 보관 파일 암호화 테스트 등)는 설치가 쓴 정의와 값이 맞는지를 보는 것이라 그대로 통과해야 한다. 실행기 자체를 여는 확인은 `test_connector_launcher.py` 에만 남긴다
- `test_connector_launcher.py` 의 `run_definition` 은 실행기를 실제로 연다. 보관 파일 정의는 `vault_definition` 으로 끝나는 것을 보게 바꾸고, 그 도우미를 빌려 쓰는 `test_connector_oauth_flow.py` 와 `test_dashboard_failure_logs.py` 의 사례는 위 `launched()` 나 `_binding_env` 로 옮긴다

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_connector_launcher*.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_oauth*.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_binding_migration.py'
python3 -m unittest discover -s hermes/tests -p 'test_dashboard_failure_logs.py'
python3 -m unittest discover -s hermes/tests
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_launcher.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_binding_migration.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/tests/test_connector_launcher.py` | 수정 |
| `hermes/tests/test_connector_oauth_launch.py` | 수정 |
| `hermes/tests/test_connector_oauth_flow.py` | 수정 |
| `hermes/tests/test_dashboard_failure_logs.py` | 수정 |
| `hermes/tests/test_connector_binding_migration.py` | 수정 |
| `hermes/tests/dashboard_profile_api_support.py` | 수정 |
| `hermes/tests/test_connector_vault_encryption.py` | 수정 (필요할 때만) |
