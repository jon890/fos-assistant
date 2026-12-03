# Phase 02. 원격 사본의 export 와 purge, 카탈로그의 원격 주소와 헤더 틀

**Execution profile**: deep

## 목표

Control Plane 의 옮기기가 원격 연결의 `.env` 사본을 export 로 받고, purge 로 원격 바인딩을 중계 정의로 바꾸며 사본을 지울 수 있게 한다. 카탈로그는 Control Plane 중계가 원격 서버에 붙을 주소와 헤더 틀을 낸다.

**범위 외**: Control Plane 의 옮기기와 중계(PR3b). 보관 파일과 OAuth 파일 읽기 지우기(PR3c).

## 컨텍스트

**요구사항**: REQ5, REQ7, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "배포 때 옮기기", "PR3 원격 중계" 의 "원격 주소와 헤더 틀" 과 "옮기기" 행

- export 와 purge 는 `connector_secrets.py` 다. 지금 purge 는 `manifest["transport"] != "stdio"` 면 400 이고, 바인딩 하나를 바꾸는 일은 `connector_binding_migration._migrate_binding(profile_dir, plugin, entry, values_url, write)` 가 한다. 이 함수는 원격 정의면 `"remote"` 를 돌려주고 손대지 않는다. 기동 이관(`_migrate_bindings`)이 같은 함수를 `values_url` 없이 부른다.
- export 의 옛 사본 읽기는 `_legacy_copy` 이고 원격 정의는 None 이다.
- 카탈로그 항목은 `connector_manifest._connector_catalog_response` 가 만든다. 원격 manifest 의 `server` 는 `{"url": <운영 목록 주소>, "headers": {<이름>: "${ENV}" 나 "Bearer ${ENV}"}, ...}` 이고, 칸(`fields`)은 `key` 와 `env` 를 갖는다. 헤더 값 정규식은 `connector_schema.REMOTE_HEADER_VALUE_RE`(1번 그룹 `Bearer `, 2번 그룹 env 이름)다.
- 테스트 틀은 `hermes/tests/test_connector_secrets.py`(원격 플러그인 `REMOTE` 를 보관 파일 `c3` 로 붙인다)와 `hermes/tests/test_connector_manifest.py` 의 `test_remote_server_installs_the_operator_url_and_declared_headers` 다.

## 의도 메모

- purge 본문은 로컬이면 지금처럼 `{vault, connector, values_url, profiles}`(+`oauth_moved`), 원격이면 `{vault, connector, relay_urls, profiles}` 다. `relay_urls` 는 `{profile: 중계 주소}` 이고 키가 `profiles` 와 같아야 하며 값이 서로 겹치면 400 이다. 원격 중계 표식이 바인딩마다 달라 profile 마다 주소를 받는다. 플러그인 방식과 본문이 맞지 않거나 칸이 없는 원격 플러그인이면 400 이다. 원격 본문의 `oauth_moved: true` 는 받고 무시한다. 원격 플러그인에는 OAuth 파일이 없고, PR2 Control Plane 의 purge 클라이언트가 이 키를 늘 보낸다.
- 원격 purge 는 그 연결(`vault`)의 원격 바인딩마다 `_migrate_binding(..., relay_url=...)` 으로 정의를 중계 정의로 바꾸고 `.env` 의 칸 줄을 지운다. 모든 바인딩을 먼저 검사하고 하나라도 `left` 면 아무것도 쓰지 않는다(지금 로컬과 같다). 남은 보관 파일과 대기 보관 파일도 지운다. 응답과 `restart_required` 규칙은 로컬과 같다(정의를 바꿨거나 사본이 남아 있었으면 참).
- 기동 이관은 `relay_url` 없이 부르므로 원격 정의(사본 정의, 중계 정의 모두)를 지금처럼 `remote` 로 세고 손대지 않는다.
- export 는 원격 사본 정의 바인딩의 `.env` 칸 값을 `source: env` 로 준다. 중계 정의 바인딩은 사본이 없어 읽지 않는다.
- 이 변화는 지금 운영 중인 PR2 Control Plane 에도 닿는다. PR2 옮기기는 원격 연결에도 export 를 부른다. 지금은 원격 사본을 읽지 않아 보관 파일이 없고 암호문도 없는 원격 연결이 `none` 으로 "다시 연결 필요" 에 남는다. PR3a 뒤에는 `env` 와 사본 값을 받아 감싸 쓰고 `READY` 로 돌린다(스펙 DECISION19, DECISION20 과 같은 방향). 암호문이 이미 있는 원격 연결은 PR2 Control Plane 이 export 값을 비교하지 않으므로 바뀌는 것이 없다.
- 카탈로그는 원격 항목에만 `"remote": {"url": <운영 목록 주소>, "headers": [{"name", "prefix", "field"}]}` 를 더한다. `prefix` 는 `"Bearer "` 나 `""`, `field` 는 칸 `key` 다. Control Plane 이 값을 칸 key 로 갖고 있어 env 이름을 거치지 않게 하려는 것이다. 칸이 없는 원격 플러그인은 `headers` 가 빈 목록이다. 옛 Control Plane 은 모르는 칸을 읽지 않는다(rule-66). 운영 목록 주소가 서비스 토큰을 가진 Control Plane 에 가는 것은 설계가 정한 것이고, 로그에는 쓰지 않는다.
- 응답과 로그에 값, profile 이름, 경로, 중계 주소를 쓰지 않는다. 중계 주소의 표식도 비밀로 다룬다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_binding_migration.py`

`_migrate_binding(profile_dir, plugin, entry, values_url=None, write=True, relay_url=None)`. 원격 정의이고 `relay_url` 이 없으면 지금처럼 `"remote"`. 있으면 manifest 가 `http` 이고 `_server_matches(manifest, server)` 이며 설정과 소유 기록이 기록 그대로일 때 목표를 `_remote_relay_server(manifest["server"] 사본, relay_url)` 로 두고 같은 쓰기 순서(백업, `config.yaml`, 소유 기록, 이름 대응, `.env`)로 쓴다. 지울 `.env` 줄은 manifest 칸 env 와 기록 헤더가 참조하는 env 다. 이미 같은 주소의 중계 정의이고 사본 줄이 없고 이름 대응이 맞으면 `"kept"`.

### 2. `hermes/plugins/dashboard-profile-api/connector_secrets.py`

- `BODIES` 와 `_body_problem` 이 원격 본문(`relay_urls`)을 받는다. 로컬은 `values_url`, 원격은 `relay_urls` 만 받는다.
- `_purge` 가 원격이면 원격 바인딩만 대상으로 위 함수를 부른다. 로컬이면 지금 그대로다.
- `_legacy_copy` 가 원격 사본 정의 바인딩의 `.env` 칸 값도 읽는다.

### 3. `hermes/plugins/dashboard-profile-api/connector_manifest.py`

`_connector_catalog_response` 의 원격 항목에 `remote` 칸을 더한다. 헤더 틀을 만드는 `_catalog_remote(manifest)` 는 원격 정의를 아는 `connector_remote.py` 에 둔다(`connector_manifest.py` 는 파일 길이 상한에 닿아 있다).

### 4. 테스트

`hermes/tests/test_connector_secrets.py`:

- 원격 사본 정의 바인딩(보관 파일 `c3` 를 지운 상태)의 export 가 `{"source": "env", "values": {"token": REMOTE_VALUE}}` 다.
- 원격 purge 뒤 정의가 중계 정의, 이름 대응에 `credential: true`, `.env` 에 `REMOTE_TOKEN` 줄 없음, 남은 보관 파일 없음, `restart_required` 참. 같은 요청을 다시 보내면 `restart_required` 가 거짓이고 바뀌는 것이 없다.
- 원격 플러그인에 `values_url`, 로컬 플러그인에 `relay_urls`, `relay_urls` 키가 `profiles` 와 다르거나 값이 겹치거나 주소 모양이 틀리면 400 이다. 원격 본문의 `oauth_moved: true` 는 받는다.
- 다시 하기: `.env` 를 쓰기 전에 멈춘 바인딩(정의는 중계, 사본 줄 남음)에 다시 보내면 `restart_required` 가 참이고 줄이 지워진다. 이름 대응을 쓰기 전에 멈춘 바인딩(`credential` 없음)은 다시 보내면 `credential: true` 가 생긴다. 다른 중계 주소로 바뀐 정의는 새 주소로 다시 쓴다.
- PR2 Control Plane 순서: 보관 파일과 암호문 없이 원격 사본만 있는 연결에 export 를 보내면 `env` 와 사본 값을 준다.
- 운영자가 바꾼 원격 정의가 섞이면 409 이고 아무것도 쓰지 않는다.
- 응답, 로그, profile 파일, 백업 어디에도 합성 값이 없다. 중계 표식은 응답, 로그, `.env`, 이름 대응에 없다(REQ8).
- 기존 `원격 바인딩은 정의와 .env 사본을 그대로 둔다` 사례는 로컬 purge 가 원격 바인딩을 건드리지 않는다는 뜻으로 남긴다.

`hermes/tests/test_connector_manifest.py`: 칸이 없는 원격 플러그인은 `remote.headers` 가 빈 목록이다. 원격 카탈로그 항목의 `remote` 가 `{"url": REMOTE_URL, "headers": [{"name": "Authorization", "prefix": "Bearer ", "field": "token"}]}` 이고 로컬 항목에는 `remote` 가 없다. 지금의 `assertNotIn(REMOTE_URL, ...)` 은 `remote` 칸 밖에 주소가 없는지로 바꾼다.

기동 이관이 원격 중계 정의를 되돌리지 않는 사례는 phase 01 의 `test_connector_relay_binding.py` 가 이미 본다.

### 5. 문서

- `hermes/plugins/dashboard-profile-api/README.md` 의 경로 표에서 export, purge, 바인딩 설치 행과 "카탈로그 응답" 절의 "주소와 헤더는 내지 않는다" 를 고친다.
- `docs/features/connectors/connector/README.md` 의 "대시보드 plugin 계약" 에 카탈로그의 `remote` 와 바인딩 설치의 `relay_url` 을 더한다.
- `backend/docs/adr/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md` 에 "Control Plane 은 서비스 주소를 모른다" 의 대체된 부분 줄을 단다. 원격 플러그인의 운영 목록 주소와 헤더 틀은 Control Plane 중계가 붙으려고 카탈로그로 받는다. 서비스 코드를 Control Plane 에 두지 않는다는 것은 그대로다.
- `docs/features/platform/user-secret-store/design.md` 에 "PR3 구현 개정"(중계 주소 정규식, 칸 없는 원격은 중계하지 않음, 카탈로그 `remote` 모양, purge 본문)을 더하고 "결정 기록 연결" 표에 ADR-043 대체 줄을 더하며 "PR 나눔" 표의 PR3 을 PR3a, PR3b, PR3c 로 나눈다. "PR3 원격 중계" 표의 원격 주소와 헤더 틀, 바인딩 설치, 옮기기 행에 정한 본문 모양을 적는다.
- `hermes/docs/hermes-contract.md` 는 Hermes 동작이 바뀌지 않아 고치지 않는다.

## 검증

```bash
(cd hermes/tests && python3 -m unittest test_connector_secrets test_connector_manifest test_connector_relay_binding test_connector_binding_migration test_connector_standard_plugin)
(cd hermes/tests && python3 -m unittest discover -s .)
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_binding_migration.py` | 수정 (원격 중계 정의로 바꾸기) |
| `hermes/plugins/dashboard-profile-api/connector_secrets.py` | 수정 (원격 purge, 원격 사본 export) |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 (카탈로그 remote) |
| `hermes/tests/test_connector_secrets.py` | 수정 |
| `hermes/tests/test_connector_manifest.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_remote.py` | 수정 (카탈로그 헤더 틀 `_catalog_remote`) |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `docs/features/platform/user-secret-store/design.md` | 수정 (PR3 구현 개정, PR 나눔, 결정 기록) |
| `docs/features/connectors/connector/README.md` | 수정 (대시보드 plugin 계약) |
| `backend/docs/adr/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md` | 수정 (대체된 부분 줄) |

## 인수 검증 계획

`verification-plan.md` 를 본다.
