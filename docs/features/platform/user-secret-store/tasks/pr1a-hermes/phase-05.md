# Phase 05. 옮기기의 export 와 purge 경로

**Execution profile**: standard

## 목표

Control Plane 의 옮기기 작업이 부를 `POST /api/connector-secrets/export` 와 `POST /api/connector-secrets/purge` 를 연다. export 는 보관 파일이나 옛 `.env` 사본의 값을 주고, purge 는 설정 백업 뒤 바인딩을 중계 정의로 바꾸고 `.env` 칸 줄, 보관 파일, 대기 보관 파일 순서로 지운다.

**범위 외**: 옮기기 작업 자체와 대조(PR1b), OAuth 파일과 원격 사본 지우기(PR2, PR3).

## 컨텍스트

**요구사항**: REQ1, REQ5, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "배포 때 옮기기" 1번과 3번, 스펙 DECISION18, DECISION20

- 서비스 토큰 경로는 `routes.py` 의 `token_auth_middleware` 가 나눈다. 보관 파일 경로(`VAULT_ROUTES`)처럼 서비스 토큰을 보고, 보관 파일 잠금(`connector_oauth_store.vault_lock`) 다음 `PROFILE_WRITE_LOCK` 순서로 잡는다(`connector_vault._connector_vault_request` 와 같다).
- 보관 파일 읽기는 `connector_vault._read_vault`, 지우기는 `connector_vault` 의 지우기 함수와 대기 파일 정리(`connector_oauth_store`)를 쓴다.
- 바인딩 하나를 중계 정의로 바꾸고 `.env` 칸 줄을 지우는 일은 phase 02 의 `connector_binding_migration._migrate_binding(profile_dir, plugin, entry, values_url)` 이 한다. 쓰기 전에 `connector-backups/<시각>/` 에 `config.yaml`, 소유 기록, 이름 대응을 남긴다(`.env` 는 남기지 않는다).
- 옛 `.env` 사본은 옛 정의(`${이름}` 참조) 바인딩이 그 profile `.env` 에 둔 칸 줄이다. `connector_launch._binding_env` 의 `.env` 갈래와 같다.

## 의도 메모

- export 응답 `{"source": "vault" | "env" | "none" | "unreadable", "values": {...}}`. `values` 는 `vault`, `env` 일 때만 있다. 보관 파일이 다른 플러그인의 것이거나 풀리지 않으면 `unreadable` 이다. 보관 파일이 없으면 요청의 profile 가운데 그 플러그인의 옛 정의 바인딩을 가진 것의 `.env` 를 읽는다. 사본은 `_vault_values` 로 필수 칸이 모두 있어야 하고 profile 마다 값이 다르면 `unreadable` 이다. 사본도 없으면 `none` 이다.
- purge 는 모든 profile 을 먼저 검사하고, 하나라도 바꾸지 못하면(운영자가 바꾼 정의, 심볼릭 링크) 아무것도 쓰지 않고 409 로 답한다. 보관 파일을 지우지 않고 다음 주기에 다시 한다.
- 요청을 받을 때 그 연결의 보관 파일이나 `.env` 사본이 남아 있었으면, 이미 중계 정의인 바인딩도 `restart_required: true` 로 답한다. 앞 주기가 정의를 바꾼 뒤 파일 지우기 전에 멈췄으면 그 재시작 대기를 다음 주기가 다시 알려야 하기 때문이다.
- export 와 purge 는 소유 기록의 `vault` 가 요청의 `vault` 와 같은 바인딩만 다룬다. 다른 연결의 사본을 이 연결의 값으로 읽거나 다른 연결의 정의를 바꾸지 않는다.
- 보관 파일 key 를 잠깐 쓸 수 없으면(`VaultKeyUnavailable`) export 는 503 으로 답한다. Control Plane 은 대시보드에 닿지 못한 것과 같이 그 연결을 이번 주기에만 건너뛴다(설계 "배포 때 옮기기" 1번). 풀기 실패와 모양 오류만 `unreadable` 이다. 원격 바인딩은 건너뛴다(PR3 전까지 사본을 둔다). OAuth 파일은 두고(PR2), 보관 파일과 대기 보관 파일만 지운다.
- purge 응답 `{"ok": true, "profiles": [{"profile", "restart_required"}]}`. 정의를 바꿨으면 `restart_required` 가 참이다.
- 요청 검사: `vault` 는 `VAULT_ID_RE`, `connector` 는 운영 목록의 id, `profiles` 는 중복 없는 profile 이름 목록(32개 이하), `values_url` 은 phase 02 의 `_values_url_ok`. 없는 profile 은 건너뛴다.
- 응답에 값과 경로를 넣지 않는다. 로그에는 값, profile 이름, 경로를 넣지 않고 플러그인 id 와 수, 예외 종류만 쓴다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_secrets.py` 신규

- `SECRETS_PREFIX = "/api/connector-secrets/"`, `SECRETS_ACTIONS = {"export", "purge"}`.
- `_connector_secrets_request(request, action, write_lock)`: 본문 검사, 잠금, `asyncio.to_thread` 로 `_export(...)` 나 `_purge(...)`.
- `_export(vault, connector, profiles)` 와 `_purge(vault, connector, values_url, profiles)`.

### 2. `routes.py`

`OAUTH_PREFIX` 갈래 옆에 `SECRETS_PREFIX` 갈래를 더한다. 서비스 토큰이 없으면 401 이다. `hermes_contract.OWN_ROUTES` 에 `POST /api/connector-secrets/export` 와 `purge` 를 더한다.

### 3. `hermes/tests/test_connector_secrets.py` 신규

- 보관 파일이 있으면 export 가 `vault` 와 값을 준다. 다른 플러그인의 보관 파일, 풀 수 없는 파일은 `unreadable` 이다
- 보관 파일 없이 옛 정의와 `.env` 사본만 있으면 `env` 와 값을 준다. 두 profile 의 사본 값이 다르면 `unreadable`, 필수 칸이 빠졌으면 `unreadable`, 아무것도 없으면 `none` 이다
- purge 뒤 그 profile 의 정의가 중계 정의, 이름 대응에 `credential: true`, `.env` 에 칸 줄 없음, 보관 파일과 대기 보관 파일 없음, 백업 디렉터리에 `config.yaml` 이 있고 백업과 설정 파일 어디에도 합성 값이 없다. `restart_required` 가 참이다(REQ1, REQ5)
- 같은 purge 를 다시 보내면 바꾸는 것이 없고 `restart_required` 가 거짓이다
- 운영자가 바꾼 정의가 있는 profile 이 섞이면 409 이고 어느 profile 의 정의도 바뀌지 않으며 보관 파일이 남는다
- 정의만 바뀌고 보관 파일이 남은 상태에서 purge 를 다시 보내면 `restart_required` 가 참이다
- 소유 기록의 `vault` 가 다른 바인딩은 export 가 읽지 않고 purge 가 바꾸지 않는다
- key 를 쓸 수 없으면 export 가 503 이다
- 원격 바인딩은 정의와 `.env` 사본을 그대로 둔다
- 서비스 토큰이 없으면 401 이다
- 응답과 로그 출력에 합성 값이 없다(REQ8)

### 4. 문서

- `hermes/plugins/dashboard-profile-api/README.md` 에 두 경로의 본문과 응답, 잠금 순서를 적는다.
- `hermes/connectors/README.md` 의 "비밀값과 권한" 에 "값 없이 도구를 등록하고, 칸 값은 도구를 부를 때 env 에서 읽는다" 를 더한다(설계 "다른 기능의 규칙 변경").
- `hermes/docs/hermes-contract.md` 의 "Control Plane 이 부르는 대시보드 plugin 경로" 에 새 경로를 더한다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_connector_secrets test_dashboard_profile_api_routes test_hermes_contract
cd hermes/tests && python3 -m unittest discover -s .
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_secrets.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/routes.py` | 수정 (경로 갈래) |
| `hermes/tests/hermes_contract.py` | 수정 (OWN_ROUTES) |
| `hermes/tests/test_connector_secrets.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/connectors/README.md` | 수정 (비밀값과 권한) |
| `hermes/docs/hermes-contract.md` | 수정 (대시보드 경로) |

## 인수 검증 계획

`verification-plan.md` 를 본다.
