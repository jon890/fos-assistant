# Phase 01. 대시보드 OAuth 경로의 파일 없는 갈래와 옮기기 경로의 OAuth 칸

**Execution profile**: standard

## 목표

대시보드가 refresh token 을 파일에 두지 않고 요청과 응답으로만 주고받는 새 갈래를 열고, 옮기기 export 와 purge 가 OAuth 파일을 다루게 한다. PR1 의 대기 보관 파일 갈래(옛 begin, commit, `call` 의 `oauth: pending`)를 지운다.

**범위 외**: 실행기(phase 02), Control Plane(phase 03 부터). values_in_request begin, commit, discard, token-url, 본문에 `refresh_token` 이 없는 갱신과 취소의 파일 갈래는 지우지 않는다. PR2 배포 동안 PR1b Control Plane 이 부르고 PR3 이 지운다(rule-66).

## 컨텍스트

**요구사항**: REQ5, REQ6, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "PR2 단추 연결", "배포 때 옮기기", `docs/features/connectors/connector-oauth/design.md` 의 "대시보드 plugin 경로(서비스 토큰)", `docs/code-rules/rule-66.md`

지금 코드:

- `hermes/plugins/dashboard-profile-api/connector_oauth.py`: `BODIES` 가 경로마다 받는 키를 정한다. `_exchange_locked` 는 `_pending_with` 로 대기 OAuth 파일의 `nonce` 를 보고 `_fill_pending` 으로 refresh token 을 파일에 쓴다. `_refresh_locked` 와 `_revoke_locked` 는 `_read_oauth` 로 파일의 refresh token 을 읽는다. begin 은 `values_in_request` 가 없으면 대기 보관 파일(`.pending`)을 쓴다
- `connector_oauth_store.py`: `_begin(vault, connector, values, provider)` 가 values 가 None 이 아니면 대기 보관 파일을 쓰고, `_commit(..., values_in_request)` 이 거짓이면 대기 보관 파일을 읽어 본 보관 파일을 쓴다. `_read_pending_values` 는 그 갈래와 `connector_run.py` 의 `oauth: "pending"` 만 쓴다
- `connector_run.py`: `call` 본문의 `oauth` 가 `pending` 이면 대기 보관 파일과 대기 OAuth 파일의 통로 주소를 넣는다. PR1b 는 `values` 와 `oauth_token_url` 로 부른다
- `connector_secrets.py`: `_export` 는 `{source, values}` 를 답한다. `_purge` 는 보관 파일과 대기 보관 파일만 지우고 OAuth 파일은 둔다

새 Control Plane(phase 03 부터)이 보내는 것:

| 경로 | 새 본문 | 대시보드가 하는 일 |
| --- | --- | --- |
| exchange | 지금 키에 `stateless: true` | 대기 OAuth 파일을 보지도 쓰지도 않는다. `nonce`, `token_url` 은 받기만 하고 쓰지 않는다. 성공하면 지금 답에 `refresh_token`, `granted_scopes`(받은 scope 목록)을 더한다 |
| refresh | 지금 키에 `refresh_token` | 파일을 읽지도 쓰지도 않는다. 제공자는 manifest 의 `oauth.provider` 로 고른다. 성공하면 지금 답에 `refresh_token`(바뀌었으면 새 값, 아니면 받은 값)을 더한다 |
| revoke | 지금 키에 `refresh_token` | 파일을 읽지 않는다. GitHub 은 access token 이 없으면 받은 refresh token 으로 파일 없이 갱신해 받는다 |
| export | 그대로 | 답에 `oauth: {provider, refresh_token, granted_scopes}` 를 더한다. 그 연결의 OAuth 파일이 있고 같은 플러그인의 것일 때만 넣는다. 풀지 못하면 `source: "unreadable"` 이다. 보관 파일이 없어 `source` 가 `none` 이어도 OAuth 파일이 있으면 `oauth` 를 넣는다 |
| purge | 지금 키에 선택 키 `oauth_moved: true` | 그 키가 참일 때만 보관 파일, 대기 보관 파일 다음에 OAuth 파일과 대기 OAuth 파일도 지운다(`connector_oauth_store._delete_all`). 키가 없는 PR1b 의 purge 는 지금처럼 OAuth 파일을 둔다 |

discard 는 지금 코드 그대로 대기 파일 없이도 돈다(`_discard_locked` 가 대기 파일이 없으면 nonce 를 보지 않고, GitHub access token 만 취소한다). 새 Control Plane 은 실패한 흐름에서 GitHub access token 을 취소하려고 지금처럼 discard 를 부른다.

## 의도 메모

- purge 가 늘 OAuth 파일을 지우게 하지 않는다. PR2 대시보드가 먼저 배포된 동안 PR1b 옮기기가 남은 대상을 purge 하면 refresh token 을 데이터베이스에 옮기기 전에 파일이 사라진다. 새 키로 Control Plane 이 옮겼다고 알릴 때만 지운다
- exchange 의 stateless 본문 키는 지금 키를 그대로 두고 `stateless` 만 더한다. Control Plane 이 같은 Exchange 값을 그대로 쓰고, 대시보드 본문 검사도 선택 키 하나만 는다
- 갱신의 바뀐 refresh token 은 응답에만 둔다. 쓰지 못할 파일이 없으므로 `rotated_write_failed` 갈래는 파일 갈래에만 남는다

## 작업 항목

### 1. `connector_oauth.py`

- `BODIES` 의 `exchange` 선택 키에 `stateless`, `refresh` 와 `revoke` 선택 키에 `refresh_token` 을 더한다. `_body_problem` 은 `stateless` 를 `true` 만 받고, `refresh_token` 은 `_text` 로 본다
- begin 과 commit 은 `values_in_request: true` 가 있는 본문만 받는다. 없으면 400(`values_in_request 가 필요하다`)이다. begin 의 옛 갈래(`_vault_values` 로 칸을 검사하고 대기 보관 파일을 쓰는 부분)를 지운다. `BODIES` 의 begin 과 commit 필수 키에 `values_in_request` 를 넣고 `BEGIN_IN_REQUEST` 를 지운다
- `_exchange_locked`: `stateless` 면 `_pending_with` 와 `_fill_pending` 을 건너뛰고 응답에 `refresh_token`, `granted_scopes` 를 더한다. 검사(`scope_denied`, refresh token 없음의 `app_rejected`)는 두 갈래가 같다
- 새 함수 `_refresh_stateless(provider_name, refresh_token, client_id, client_secret) -> dict` 를 만들어 제공자 호출과 결과 해석을 하고, `_refresh_locked` 는 파일을 읽은 뒤 이 함수를 불러 바뀐 값만 파일에 쓰게 바꾼다. 경로 처리에서 본문에 `refresh_token` 이 있으면 파일 잠금 안에서 이 함수를 바로 부른다
- `_revoke_locked(vault, connector, body)` 의 시그니처를 `_revoke_locked(manifest, vault, connector, body)` 로 바꾼다. 본문에 `refresh_token` 이 있으면 파일 대신 그 값과 `manifest["oauth"]["provider"]` 를 쓴다. GitHub 의 access token 없는 취소는 `_refresh_stateless` 로 받는다. 없으면 지금 파일 갈래 그대로다
- 로그는 지금처럼 경로, 플러그인 id, `outcome` 만 쓴다

### 2. `connector_oauth_store.py`

- `_begin(vault, connector, provider)` 로 바꿔 대기 보관 파일을 쓰지 않고 앞 흐름의 것은 지운다
- `_commit(vault, nonce, token_url)` 은 지금 `values_in_request` 갈래만 남긴다. 대기 보관 파일 읽기와 본 보관 파일 쓰기, 되돌리기 코드를 지운다
- `_read_pending_values` 를 지운다. 모듈 머리 주석의 `.pending` 설명을 "PR1 전 Control Plane 이 쓰던 대기 보관 파일. 남은 것은 대기 파일 정리와 purge 가 지운다" 로 고친다

### 3. `connector_run.py`

`call` 본문의 `oauth` 는 `current` 만 받는다. `pending` 갈래와 `_read_pending_values` import 를 지우고 거절 문구를 맞춘다.

### 4. `connector_secrets.py`

- `_export` 가 `connector_oauth_store._read_oauth(vault)` 로 OAuth 파일을 읽어 위 표대로 `oauth` 를 더한다. 다른 플러그인의 파일이면 `unreadable` 이다
- `BODIES["purge"]` 에 선택 키 `oauth_moved` 를 받게 `_body_problem` 을 고친다(값은 `true` 만). `_purge(..., oauth_moved)` 는 참일 때 OAuth 파일과 대기 OAuth 파일이 있으면 지우고 지운 수에 더한다. 그 파일들이 남아 있었으면 `leftover` 처럼 재시작을 알릴 까닭은 없다(정의에 들지 않는다)
- 모듈 머리 주석의 "OAuth 파일(PR2)과 원격 사본(PR3)은 둔다" 를 새 동작으로 고친다

### 5. 테스트

- `hermes/tests/test_connector_oauth_routes.py`: stateless exchange 가 대기 파일 없이 refresh token 과 scope 를 답하고 파일을 만들지 않는다. 본문 `refresh_token` 갱신이 파일 없이 돌고 바뀐 값을 답한다(바뀌지 않으면 받은 값). 본문 `refresh_token` 취소(Google, access token 없는 GitHub). `values_in_request` 없는 begin 이 400 이다. 응답과 로그 출력에 토큰이 없는지 본다(지금 테스트의 로그 확인 방식을 따른다)
- `hermes/tests/test_connector_oauth_store.py`, `test_connector_oauth_flow.py`: 옛 갈래(대기 보관 파일을 쓰는 begin, 보관 파일을 쓰는 commit)를 기대하던 사례를 지우거나 values_in_request 갈래로 바꾼다
- `hermes/tests/test_connector_call.py`: `oauth: pending` 이 400 이다. `current` 사례는 그대로 통과한다
- `hermes/tests/test_connector_oauth_launch.py`: 4인자 `_begin` 과 `oauth="pending"` 을 쓰는 `test_pending_call_uses_pending_files_without_the_current_vault` 를 "`pending` 은 400" 사례로 바꾼다. 이 파일은 이 phase 의 검증 패턴에 든다
- PR1b 호환(rule-66): `values_in_request` begin, stateless 아닌 exchange, `values_in_request` commit, 본문 `refresh_token` 없는 갱신과 취소(파일 갈래), token-url, `oauth: current` call, `oauth_moved` 없는 purge 가 지금과 같은 결과인지 위 테스트 파일의 지금 사례가 계속 통과하는 것으로 본다. 빠진 사례(token-url, 파일 갈래 취소)가 있으면 더한다
- `hermes/tests/test_connector_secrets.py`: export 의 `oauth`(보관 파일과 함께, 보관 파일 없이 `none` 과 함께, 다른 플러그인 파일이면 `unreadable`). purge 가 `oauth_moved` 없이는 OAuth 파일을 두고, 있으면 지운다

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_connector_oauth*.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_call.py'
python3 -m unittest discover -s hermes/tests -p 'test_connector_secrets.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_oauth.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_oauth_store.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_run.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_secrets.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_launch.py` | 수정 (`_oauth_token_url` 의 pending 인자 지움) |
| `hermes/tests/fixtures/connector-oauth/exchange-stateless-request.json` | 신규 |
| `hermes/tests/fixtures/connector-oauth/exchange-stateless-response.json` | 신규 |
| `hermes/tests/fixtures/connector-oauth/refresh-stateless-request.json` | 신규 |
| `hermes/tests/fixtures/connector-oauth/refresh-stateless-response.json` | 신규 |
| `hermes/tests/test_connector_oauth_routes.py` | 수정 |
| `hermes/tests/test_connector_oauth_store.py` | 수정 |
| `hermes/tests/test_connector_oauth_flow.py` | 수정 |
| `hermes/tests/test_connector_call.py` | 수정 |
| `hermes/tests/test_connector_oauth_launch.py` | 수정 |
| `hermes/tests/test_connector_secrets.py` | 수정 |
