# 플러그인 계정 연결 단추(OAuth) 기술 설계

스펙: [`spec.md`](spec.md). 장기 결정은 [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) 가 갖는다.
서버 비밀값 저장소(`server_secret`, `ServerSecrets`)는 서버 비밀값 기능의 PR1a 가 만든다. 이 설계는 그 인터페이스를 이름으로만 쓴다.

**사용자 비밀값 보관 PR2 개정(2026-12-03).** refresh token 의 자리와 토큰 통로는 [사용자 비밀값 보관 설계](../../platform/user-secret-store/design.md) 의 "PR2 단추 연결" 이 대체했다. 지금 동작은 이렇다.

- refresh token 과 받은 scope 는 연결 줄 암호문의 `oauth` 칸에 있다. 새 Control Plane 은 OAuth 파일과 대기 파일을 쓰지 않는다. 교환은 `stateless: true` 로 refresh token 을 답으로 받고, 갱신과 취소는 본문 `refresh_token` 으로 넘긴다
- begin, commit, token-url 은 부르지 않는다. 대시보드의 그 경로와 OAuth 파일 갈래는 사용자 비밀값 보관 PR3c 에서 지웠다. 교환은 `stateless: true` 만, 갱신과 취소는 본문 `refresh_token` 이 있을 때만 받는다. discard 는 GitHub access token 취소에 쓴다
- 아래 "OAuth 파일", "실행기와 직접 실행", "대시보드 plugin 경로" 의 파일 이야기는 그때의 설계 기록이다. 지금 경로의 계약은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 경로 표가 갖는다
- `k` 표식 주소는 OAuth 파일이 아니라 값 받기 응답으로 건넨다. 그 연결의 값 받기 뒤 2분 안에만 토큰을 준다. 실행 밖 호출은 5분짜리 `d` 표식을 쓴다
- 「새로 만들기」 는 Hermes 쪽 파일을 다시 쓰지 않는다. 통로 주소는 요청마다 새로 만든다
- 같은 연결의 흐름이 둘 돌면 Control Plane 메모리가 마지막에 시작한 흐름만 연결을 쓰게 한다

아래 절의 OAuth 파일, 대기 파일, commit, token-url 서술은 옛 Control Plane 의 갈래로 읽는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `assistant.json` 에 `oauth` 객체를 더한다(아래 「선언」). 대시보드 plugin 의 manifest 검사가 제공자 표에 있는 이름만 받고, 틀리면 카탈로그의 `oauth` 만 null 로 내고 경고 로그를 남긴다(`icon` 과 같은 처리) |
| REQ2 | OAuth 앱 값은 `server_secret` 의 이름 `oauth_app:github:<플러그인 id>`, `oauth_app:google`, `oauth_app:google-agent` 에 둔다. 서버 비밀값 화면은 카탈로그에서 OAuth 를 선언한 플러그인을 읽어 그 줄을 보인다. client ID 와 GitHub App 이름(slug)은 공개 값으로 원문을 보이고 client secret 만 감춘다 |
| REQ3 | 카탈로그 응답(`ConnectorSummary`)에 `oauth: {provider, ready, fields}` 를 더한다. `ready` 는 그 앱 줄의 값이 모두 있고 토큰 통로 주소를 만들 수 있을 때 참이다. 웹은 `ready` 면 단추 위에 `fields` 밖 칸을, 접힌 「직접 입력」 에 `oauth.fields` 에 든 칸을 그린다. 아니면 입력 칸만 그리고 `ADMIN` 에게만 서버 비밀값 링크를 보인다 |
| REQ4 | 시작 요청이 단추 밖 칸 값을 함께 받아 대기 보관 파일에 쓴다. 돌아오면 대시보드가 코드를 교환해 대기 OAuth 파일에 쓰고, Control Plane 이 대기 자리로 확인 도구를 부른 뒤 두 대기 파일을 본 자리로 올린다(아래 「흐름」) |
| REQ5 | 상태 값 검사, 서비스의 `error` 응답, 부분 허락, 확인 도구 실패, 앱 자격 거절을 `ConnectorOAuthCompletion.Outcome` 하나로 모아 웹의 돌아오는 경로가 연결 화면에 까닭과 「다시 시도」 를 그린다. 실패하면 대기 파일을 지운다 |
| REQ6 | Control Plane 의 토큰 통로가 연결 표식을 받아 지금 유효한 access token 을 준다. 통로 주소는 OAuth 파일에 있고 실행기가 칸처럼 `token_env` 로 넣는다. OAuth 파일은 보관 파일 리비전 밖이라 갱신이 서버 정의를 바꾸지 않는다 |
| REQ7 | 대시보드가 서비스 응답을 `ok`, `grant_revoked`, `app_rejected`, `unavailable` 로 나눠 답한다. `grant_revoked` 면 연결을 `PENDING` 과 `auth.reconnectRequired` 로 바꾸고 바뀌는 순간에만 사용자 알림을 남긴다. `app_rejected` 는 연결을 두고 관리자 알림을, `unavailable` 은 그 호출만 실패시킨다 |
| REQ8 | 해제가 바인딩을 모두 뗀 뒤 보관 파일을 지우기 전에 대시보드에 취소를 맡긴다. 실패하거나 건너뛰면 해제를 그대로 잇고 응답의 `oauthRevoke` 에 `status: failed` 와 제공자 설정 주소(`settingsUrl`)를 담는다. GitHub 은 성공해도(`status: revoked`) 앱 설치 화면 주소(`installSettingsUrl`)를 담는다 |
| REQ9 | 연결의 `fields` JSON 에 `auth.method`(`oauth` 나 `manual`)를 둔다. 붙여 넣기 등록은 OAuth 파일을 지우고, 단추 연결의 commit 은 보관 파일을 단추 밖 칸만으로 바꾼다 |
| REQ10 | PR2. Gmail 선언에 `oauth`(google, 두 scope, 칸 `client_id`, `client_secret`, `refresh_token`)를 더하고, Gmail 서버가 토큰 env 가 있으면 통로에서 받고 없으면 지금처럼 스스로 갱신한다 |
| REQ11 | 시작과 돌아오기 API 는 로그인한 사용자의 연결만 다룬다. 상태 값에 사용자 번호가 들어 있고 돌아올 때 요청자와 같아야 한다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `hermes/plugins/dashboard-profile-api` | 제공자 표(로그인·토큰·취소 주소, 갱신 토큰이 바뀌는지, 오류 응답의 분류, 설정 화면 주소). 로그인 주소 만들기, 코드 교환, 갱신, 취소. OAuth 파일과 대기 파일. manifest 의 `oauth` 검사. 실행기와 직접 실행의 `token_env` 넣기 |
| Control Plane `connector.connection` | 상태 값과 PKCE, 시작·돌아오기·확인·해제의 OAuth 갈래, 연결의 `auth` 값, 갱신 주기, 끊김과 알림 |
| Control Plane 토큰 통로 | 표식 검사, access token 메모리(현재 칸과 대기 칸), 연결마다 한 번에 하나인 갱신 |
| Control Plane `crypto` | `oauth_app:*` 와 `connector_oauth_signing` 줄. 서버 비밀값 기능의 저장소를 그대로 쓴다 |
| 웹 `/connections` | 단추, 시작 요청, 돌아오는 경로(`/connections/oauth/callback`), 결과 표시 |
| 플러그인(Gmail, 저장소 밖 커리어) | 토큰 env 가 있으면 도구를 부를 때 그 주소에서 토큰을 받아 쓴다 |

**제공자 표는 대시보드 plugin 이 갖고 Control Plane 은 제공자 이름을 불투명한 값으로만 다룬다.**
Control Plane 이 아는 것은 이름과 그 이름의 앱 줄 이름 규칙(GitHub 은 플러그인마다, `google` 과 `google-agent` 는 이름마다 하나)뿐이다. 서비스 주소와 응답 모양은 모른다.
플러그인 연결의 공통 경계는 [ADR-20261204 / connector-generic-connection](../../../../connectors/docs/adr/ADR-20261204-connector-generic-connection.md), OAuth 제공자와 인증 주소를 대시보드에서 관리하는 근거는 [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md)에 있다.

**토큰은 Control Plane DB 와 서버 정의에 들어가지 않는다.** refresh token 과 통로 주소는 OAuth 파일에만 있고, refresh token 은 Control Plane 을 지나지 않는다. access token 은 Control Plane 메모리와 토큰 통로 응답에만 있다. client secret 은 서버 비밀값에서 꺼내 교환·갱신·취소 요청마다 대시보드에 보내고 대시보드는 저장하지 않는다.

대시보드는 서비스 토큰으로 오는 Control Plane 요청만 받고 플러그인 프로세스가 부르는 길이 없다.

## 인터페이스와 데이터

### 선언

```json
"oauth": {
  "provider": "github",
  "fields": ["github_token"],
  "token_env": "CAREER_GITHUB_TOKEN_URL"
}
```

| 칸 | 뜻 |
| --- | --- |
| `provider` | 제공자 표의 이름. `github`, `google`, `google-agent`. `google-agent` 는 주소와 규칙이 `google` 과 같고 앱 줄만 따로다([전용 Google 앱](../google-sheets/design.md#전용-google-앱)) |
| `scopes` | Google 만. 요청할 scope 목록. 빈 목록은 틀린 선언이다. GitHub 은 권한이 앱 등록에서 정해져 받지 않는다 |
| `fields` | 로컬 플러그인만. 단추로 연결하면 비워 두는 칸의 key 목록. 하나 이상이고 선언한 칸이어야 한다. 대개 비밀 칸이고, Gmail 의 `client_id` 처럼 공유 앱 값으로 대신하는 비밀 아닌 칸도 된다 |
| `token_env` | 로컬 플러그인만. 토큰 통로 주소를 받을 env 이름. `.mcp.json` 서버 env 의 합에 들어가고 다른 env 이름과 겹치지 않는다 |

로컬 플러그인에는 단추로만 연결하는 선언이 없다. `fields` 가 모든 칸이어도 「직접 입력」 으로 그 칸들을 넣을 수 있다.
원격 플러그인은 `fields` 와 `token_env` 없이 단추로만 연결한다([구글 드라이브 설계](../google-drive/design.md#원격-플러그인의-단추-선언)).

**`oauth.fields` 에 든 칸의 필수 검사는 OAuth 연결에서 건너뛴다.** 칸 값 검사를 하는 세 곳이 OAuth 연결이면 `oauth.fields` 에 든 칸이 비어도 받는다.

| 자리 | 바꿀 것 |
| --- | --- |
| Control Plane `ConnectorValues.validated` | 등록 방식(`oauth`)을 받아 `oauth.fields` 에 든 칸을 필수에서 뺀다 |
| 대시보드 `connector_vault.py` 의 보관 파일 쓰기 검사 | OAuth 파일이 있거나 함께 쓰는 쓰기면 `oauth.fields` 에 든 칸을 필수에서 뺀다 |
| 대시보드 `connector_install.py` 의 설치 검사 | 같은 판정을 쓴다 |

### 서버 비밀값 줄

| 이름 | 값 | 공개 값 |
| --- | --- | --- |
| `oauth_app:github:<플러그인 id>` | client secret | client ID, App 이름(slug) |
| `oauth_app:google` | client secret | client ID |
| `oauth_app:google-agent` | client secret | client ID. `oauth_app:google` 과 같은 값은 저장하지 않는다. 같은 앱이면 해제가 다른 줄의 허락까지 거둔다 |
| `connector_oauth_signing` | 상태 값과 토큰 통로 표식의 HMAC 비밀 | 없음 |

`connector_oauth_signing` 은 처음 쓸 때 Control Plane 이 만든다. 화면에는 「자동 관리」 로 보이고 「새로 만들기」(`POST /api/v1/admin/secrets/connector-oauth/signing/regenerate`)를 누르면 해제되지 않은 모든 OAuth 연결의 OAuth 파일에 새 통로 주소를 다시 쓴다. 연결마다 주인 행을 잠근 뒤 연결을 다시 읽어 쓴다. 돌아오기도 같은 잠금 안에서 주소를 만들어 commit 하므로, 옛 비밀로 만든 주소가 나중에 덮지 않는다. 한 연결의 쓰기가 실패하면 그 수를 답하고 나머지를 잇는다. 실패한 연결은 「새로 만들기」 를 다시 누르거나 그 연결을 다시 연결해 고친다. 진행 중이던 연결 흐름은 상태 값이 무효가 되어 다시 시도해야 한다. 통로 주소가 실행기 밖 파일에 있어 바인딩 재설치와 재시작이 필요 없고, 떠 있는 플러그인은 다음 프로세스부터 새 주소를 받는다. 그 사이 옛 표식은 401 이므로 「새로 만들기」 확인 창이 그 사실을 알린다.

### 연결의 `fields` JSON

`{"values", "secretPrefixes"}` 에 `auth` 를 더한다. 옛 글에는 없고 `manual` 로 읽는다.

```json
"auth": {"method": "oauth", "provider": "github", "reconnectRequired": false}
```

단추 연결은 `oauth.fields` 에 든 칸을 `values` 와 `secretPrefixes` 에 두지 않는다. 테이블과 마이그레이션은 바뀌지 않는다. 칸의 뜻은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「connector_connection」 에 더한다.

### OAuth 파일

사용자 비밀값 보관 PR3c 에서 지웠다. 아래는 그때의 설계 기록이고 지금 코드에는 `connector_vault_format.py` 와 `_vault_revision` 이 없다.

보관 파일(`<보관 파일 id>`) 옆에 **OAuth 파일** `<보관 파일 id>.oauth` 을 둔다. 보관 파일과 같은 key 로 암호화하고 형식은 따로다. 풀기는 실행기가 plugin 패키지 없이 읽는 `connector_vault_format.py` 에 둔다. 보관 파일 key 를 바꿀 때 기동 이관이 OAuth 파일과 대기 파일도 새 key 로 다시 쓰고 「옛 key 파일 수」 에 센다.
보관 파일의 `values` 는 문자열 사전만 받고(`connector_vault_format.py`) 리비전이 파일 메타데이터의 해시(`connector/binding/launch.py` 의 `_vault_revision`)라 둘 다 OAuth 상태를 담기에 맞지 않는다.

| 칸 | 뜻 |
| --- | --- |
| `provider` | 제공자 이름 |
| `refresh_token` | 원문 |
| `granted_scopes` | 받은 scope |
| `token_url` | 토큰 통로 주소. 연결 표식을 담는다 |
| `nonce` | 대기 파일에만 있다. 이 흐름을 가리킨다 |

begin 이 단추 밖 칸을 담은 대기 보관 파일 `<보관 파일 id>.pending` 과, 토큰 없이 `nonce` 만 담은 대기 OAuth 파일 `<보관 파일 id>.oauth.pending` 을 만든다. 교환은 `nonce` 가 같을 때만 대기 OAuth 파일에 토큰을 채운다. commit 은 대기 보관 파일의 값을 지금 보관 파일 쓰기(`_write_vault`)로 본 자리에 써서 값이 같으면 파일을 바꾸지 않고, 대기 OAuth 파일의 내용을 본 연결 통로 주소로 바꿔 본 자리 OAuth 파일로 쓴다. 보관 파일을 rename 하면 값이 같아도 리비전(inode, 수정 시각, 크기)이 바뀌어 재시작 대기가 되기 때문이다. 대시보드가 기동할 때와 대기 파일을 쓸 때 10분 지난 대기 파일을 지운다.

**보관 파일 id 마다 잠금을 두고, 잡는 순서는 보관 파일 잠금이 먼저, 전역 `PROFILE_WRITE_LOCK` 이 나중이다.** 갱신, begin, commit, discard, 취소, 보관 파일 `PUT`·`DELETE` 가 모두 보관 파일 잠금 안에서 읽고 고쳐 쓴다. 본 보관 파일을 쓰는 commit 과 `PUT`·`DELETE` 는 보관 파일 잠금 다음 전역 잠금을 잡는다. 바인딩 설치는 지금처럼 전역 잠금만 잡고 보관 파일 잠금을 잡지 않는다. 그래서 설치가 보관 파일과 리비전을 읽는 동안 본 보관 파일이 바뀌지 않고, 잡는 순서가 거꾸로 되는 일이 없다. 갱신과 취소는 보관 파일 잠금만 잡고 서비스를 부르며 전역 잠금은 잡지 않는다. 그래서 서비스 응답을 기다리는 동안 다른 profile 쓰기가 멈추지 않고, 같은 보관 파일을 쓰려는 요청만 전역 잠금 밖에서 기다린다. 바뀐 refresh token 을 잃지 않으려고 갱신은 서비스 호출부터 파일 쓰기까지 잠금을 놓지 않는다.

### 실행기와 직접 실행

| 경로 | 바꿀 것 |
| --- | --- |
| 실행기 정의(`connector/binding/launch.py`) | OAuth 를 선언한 플러그인이면 실행기 인자에 `@oauth=<token_env>` 를 더하고, 정의 env 의 `token_env` 는 주인 env 처럼 빈 값으로 둔다. `${이름}` 참조를 두면 profile `.env` 에 값이 없을 때 그 글자가 그대로 프로세스에 간다. 인자는 연결 방식과 상관없이 늘 같아 방식을 바꿔도 정의가 그대로다 |
| 정의 해석(`connector/binding/launch.py` 의 `_launcher_parts`, `_launcher_current`, `_launcher_inner`) | `@oauth=` 인자를 칸과 따로 읽는다. 낡은 정의 판정과 `${..}` env 만들기에서 칸으로 세지 않는다 |
| 실행기(`connector_launcher.py` 의 `_parse_args`) | `@oauth` 가 있으면 OAuth 파일을 풀어 `token_url` 을 그 env 에 넣는다. 파일이 없으면(붙여 넣기 연결) 빈 값이다 |
| 직접 실행(`connector_run.py` 가 부르는 `connector/binding/launch.py` 의 `_binding_env`) | 승인한 쓰기와 금융 준비도 요청 본문의 칸 값과 토큰 통로 주소를 넣는다 |
| 확인·선택지 호출(`call`) | 본문 모양 검사에 `oauth` key 를 더한다. `oauth: "current"` 면 본 자리의 보관 파일과 OAuth 파일을, `oauth: "pending"` 이면 대기 보관 파일의 칸 값과 대기 OAuth 파일의 `token_url` 을 넣는다. 처음 연결은 본 자리 보관 파일이 없어도 된다 |

단추 연결을 선언하는 로컬 플러그인은 `assistant.json` 에 확인 도구를 선언한다. Control Plane 은 이 도구를 `call` 로 부른다. **원격 플러그인은 확인 도구를 빼도 된다.** 그러면 Control Plane 이 토큰을 받은 것과, 그 토큰으로 원격 서버의 도구 목록을 받은 것으로 연결을 확인한다. 목록을 받지 못했거나 받은 목록에 선언한 도구가 하나도 없으면 확인 도구가 실패한 때처럼 저장하지 않고 받은 토큰을 접는다. 「연결 다시 확인」 도 새로 받은 토큰으로 목록을 받는다. `/tools` 는 `assistant.json` 이 없는 표준 플러그인의 확인 경로다.

### 대시보드 plugin 경로(서비스 토큰)

| 경로 | 받는 것 | 답하는 것 |
| --- | --- | --- |
| `POST /api/connector-oauth/authorize-url` | 플러그인 id, `mode`(`install`·`authorize`), client ID, App 이름, 돌아오는 주소, 상태 값, PKCE challenge | 로그인 주소. GitHub `install` 은 App 설치 화면, `authorize` 는 일반 허락 화면. Google 은 동의 화면(`access_type=offline`, `prompt=consent`) |
| `POST /api/connector-oauth/begin` | 보관 파일 id, 단추 밖 칸 값 | 대기 보관 파일을 쓰고 `nonce` 를 답한다 |
| `POST /api/connector-oauth/exchange` | 보관 파일 id, `nonce`, client ID 와 secret, 코드, PKCE verifier(있을 때), 돌아오는 주소, 통로 주소 | `outcome`. 성공하면 대기 OAuth 파일을 쓰고 access token 과 만료 시각을 답한다. Google 은 받은 scope 가 요청과 다르면 `scope_denied`. GitHub 은 받은 access token 으로 `GET /user/installations` 를 읽어 그 App 의 설치가 있는지 `installed`(읽지 못하면 null)로 함께 답한다(아래 "GitHub App 설치") |
| `POST /api/connector-oauth/commit` | 보관 파일 id, `nonce`, 본 연결 통로 주소 | 대기 파일 둘을 본 자리로 옮긴다. 대기 파일의 통로 주소는 대기 표식이라 본 자리 OAuth 파일에는 받은 본 연결 주소를 쓴다. 주소가 비면 400 이다. OAuth 파일을 먼저 쓰고, 보관 파일 쓰기가 실패하면 OAuth 파일을 앞 상태로 되돌린다. `nonce` 가 다르면 409 |
| `POST /api/connector-oauth/discard` | 보관 파일 id, `nonce`, client ID·secret, access token | 대기 파일을 지운다. GitHub 은 그 access token 하나만 취소한다. Google 은 취소하지 않는다(아래 「취소 범위」) |
| `POST /api/connector-oauth/refresh` | 보관 파일 id, client ID·secret | `outcome`, access token, 만료 시각. 바뀐 refresh token 은 답하기 전에 OAuth 파일에 쓴다 |
| `POST /api/connector-oauth/revoke` | 보관 파일 id, client ID·secret, access token(있으면) | `outcome`. GitHub 은 access token 이 없으면 보관 파일 잠금 안에서 먼저 갱신해 받는다. Control Plane 은 해제 때 access token 을 넘기지 않는다. 메모리의 토큰은 그 사이 갱신으로 무효가 됐거나 만료됐을 수 있다. 파일은 지우지 않는다. 지금 해제 경로의 보관 파일 `DELETE` 가 보관 파일과 OAuth 파일, 대기 파일 둘을 함께 지운다. 취소를 건너뛰거나 실패해도 refresh token 이 남지 않는다 |
| `POST /api/connector-oauth/token-url` | 보관 파일 id, 새 통로 주소 | OAuth 파일의 `token_url` 만 바꾼다(서명 비밀 교체) |

`outcome` 은 `ok`, `grant_revoked`, `app_rejected`, `scope_denied`, `unavailable`, `missing`(갱신할 OAuth 파일이 없음) 가운데 하나다. 교환 응답에 refresh token 이 없으면 앱 설정(GitHub App 의 토큰 만료 끄기 등) 문제로 보고 `app_rejected` 다. 연결 실패와 5xx 는 본문에 오류 낱말이 있어도 `unavailable` 이다. 일시 장애를 「다시 연결 필요」 로 잘못 보지 않게 한다. 서비스 응답 원문과 토큰은 로그에 쓰지 않는다. 카탈로그 응답은 플러그인마다 정규화한 `oauth` 와 제공자의 설정 화면 주소를 함께 낸다.

### Control Plane API

| 경로 | 하는 일 |
| --- | --- |
| `POST /api/v1/connections/{connectorId}/oauth/start` | 웹이 돌아오는 주소와 단추 밖 칸 값을 보낸다. 칸 값을 지금 등록과 같이 검사한다. 앱 값이 없으면 409 `CONNECTOR_OAUTH_NOT_CONFIGURED`. begin 으로 대기 보관 파일을 쓰고, 상태 값과 PKCE 를 만들어 로그인 주소를 답한다 |
| `POST /api/v1/connections/oauth/complete` | 웹이 받은 `state`, `code`, `error`, GitHub 의 `setup_action` 을 넘긴다. 결과 `ConnectorOAuthCompletion.Outcome` 과 연결 화면으로 갈 플러그인 id, 다시 보낼 로그인 주소(아래 「흐름」)를 답한다 |
| `GET /internal/connector-token/{표식}` | 토큰 통로. JWT 없이 받는다(`SecurityConfig` 에 `permitAll`, 브라우저 중계와 같은 자리). `{access_token, expires_at}` |

**상태 값**은 `v1.<사용자 번호>.<플러그인 id>.<만료 epoch 초>.<무작위 16바이트>.<HMAC>` 이다. 서명할 글에 돌아오는 주소와 begin 의 `nonce` 를 넣는다. PKCE verifier 는 `HMAC(서명 비밀, "pkce" + 무작위 값)` 으로 만들어 저장하지 않는다. 시작 때 받은 begin 의 `nonce`, 단추 밖 칸의 비밀 아닌 값과 비밀 칸 앞부분을 그 무작위 값을 key 로 메모리에 10분 둔다(서버 한 대 전제). complete 는 상태 값의 서명을 그 `nonce` 와 함께 검사하고, 서명이 맞으면 그 기억을 지워 한 번만 받은 뒤 exchange·commit·discard 에 넘긴다.
시작은 보관 파일 이름이 필요해 연결 행이 없으면 `DISCONNECTED` 상태의 행을 먼저 만든다. 시작의 로그인 주소는 늘 `authorize` 다. `install` 은 앱 줄에 App 이름이 있고 돌아온 교환이 설치가 없다고 답했을 때만 쓴다(아래 "GitHub App 설치"). Control Plane 은 제공자 이름으로 나누지 않는다.
`complete` 는 실패도 HTTP 200 의 결과 값으로 답한다. 값의 목록은 [`connector.md`](../connector/flow.md) 의 "단추 연결(OAuth)" 이 갖는다.

**토큰 통로 표식**은 세 가지다. 서명할 글은 `v1`, 종류, 번호, (대기면) `nonce` 다.

| 표식 | 담는 곳 | 주는 토큰 |
| --- | --- | --- |
| `k<연결 번호>.<HMAC>` | 값 받기 응답(PR2 전에는 OAuth 파일). 연결마다 고정 | 그 연결의 값 받기 뒤 2분 안에만 준다. 그 밖이면 409. 메모리의 현재 칸. `auth.reconnectRequired` 면 409. 확인 도구 실패로 `PENDING` 인 연결은 받는다(「연결 다시 확인」 이 이 표식으로 확인 도구를 부른다) |
| `p<연결 번호>.<nonce>.<HMAC>` | 확인 도구 호출 본문(PR2 전에는 대기 OAuth 파일) | 메모리의 대기 칸. 연결 상태를 보지 않는다. 대기 칸이 없으면 404 |
| `d<연결 번호>.<만료 epoch 초>.<HMAC>` | 실행 밖 호출 본문. 요청마다 만들고 5분 산다(PR2) | `k` 와 같되 값 받기를 보지 않는다. 만료 뒤 401 |

표식이 틀리면 401, 연결이 없거나 해제됐으면 404, 갱신이 `unavailable` 이면 503 이다.
표식은 가진 쪽이 곧 권한이다. 통로가 막는 것은 번호를 바꾸거나 위조한 표식이고, 커넥터 코드 자체를 막는 경계는 아니다. 표식이 서버 정의와 `config.yaml` 에 없고 실행기가 띄운 프로세스 env 에만 들어가, 지금 붙여 넣은 토큰과 같은 자리에 있다.

통로 주소의 호스트는 브라우저 중계 설정 `assistant.browser.gateway-base-url` 의 호스트를 쓰고 경로를 `/internal/connector-token/` 로 바꾼다. 플러그인 프로세스에서 Control Plane 에 닿는 주소가 하나이기 때문이다. 비어 있으면 OAuth 플러그인의 `ready` 를 거짓으로 둔다.

### 흐름

```mermaid
---
config:
  look: handDrawn
---
sequenceDiagram
  participant W as 웹
  participant C as Control Plane
  participant D as 대시보드 plugin
  participant S as GitHub·Google
  W->>C: oauth/start(돌아오는 주소, 단추 밖 칸)
  C->>D: begin(칸 값) → nonce
  C->>D: authorize-url(client ID, 상태 값, challenge)
  C-->>W: 로그인 주소
  W->>S: 사용자가 로그인·허락(GitHub App 이 설치되지 않았으면 돌아온 뒤 설치와 저장소 고르기를 한 번 더 한다)
  S->>W: /connections/oauth/callback?code&state
  W->>C: oauth/complete
  C->>D: exchange(client secret, code, p 표식 주소)
  D->>S: 토큰 교환
  D-->>C: ok, access token(대기 칸에 둔다)
  C->>D: 확인 도구 호출(oauth: pending)
  C->>D: commit(nonce, 본 연결 통로 주소)
  C-->>W: 연결됨
```

**PKCE**: Google 과 GitHub `authorize` 주소에는 challenge 를 넣고 교환에 verifier 를 보낸다. GitHub `install` 화면은 challenge 를 받을 자리가 없어 verifier 없이 교환한다. 상태 값은 두 경우 모두 쓴다.

**GitHub App 설치**(2026-12-11 개정): 단추는 설치 화면이 아니라 `authorize` 허락 화면으로 먼저 보낸다.
처음 설계는 설치 화면으로 보내고, 이미 설치된 계정은 설치 화면이 `setup_action=update` 로 돌아온다고 전제했다. 그런데 App 설정의 "설치 때 사용자 인증 요청(Request user authorization during installation)" 을 켜면 Setup URL 이 꺼지고 "업데이트 뒤 돌려보내기(Redirect on update)" 는 켜도 저장되지 않는다. 그래서 이미 설치된 계정이 "Configure" 를 누르면 GitHub 의 설치 설정 화면에서 끝나고 돌아오지 않았다. 같은 App 을 커리어 플러그인도 써서 App 설정을 바꾸는 길은 쓰지 않는다.

- 허락하고 돌아오면 대시보드가 교환한 토큰으로 `GET /user/installations` 를 읽어 `installed` 를 답한다. 사용자 토큰은 자기 App 의 설치만 본다.
- `installed=true` 이면 설치 화면 없이 지금처럼 확인 도구, 연결 커밋으로 끝난다.
- `installed=false` 이면 Control Plane 이 받은 access token 하나만 취소(discard)하고, 같은 대기 `nonce` 로 상태 값을 새로 만들어 `install` 주소를 `REAUTHORIZE` 로 답한다. 웹이 그 주소로 보낸다. App 허락(grant)은 취소하지 않는다. 같은 App 을 쓰는 다른 플러그인 연결의 토큰까지 끊기기 때문이다.
- 설치를 마치면 GitHub 이 "설치 때 사용자 인증 요청" 으로 코드와 `setup_action=install` 을 주며 돌아온다. 이 교환은 설치 여부와 상관없이 연결한다. 고르기를 끝내지 않은 사용자가 설치 화면을 다시 돌지 않게 하려는 것이다.
- 설치가 하나라도 보이면 설치된 것으로 본다. App 이 그 사용자가 속한 조직에만 설치되고 개인 계정에는 없어도 설치 화면을 건너뛴다. 쓸 저장소는 "GitHub 에서 저장소 바꾸기" 로 더한다.
- 다시 보낼 때마다 상태 값은 새로 만들지만 흐름의 만료는 시작 때 정한 10분을 이어 쓴다. 오가는 동안 만료가 늘어나지 않는다.
- `installed` 가 없거나 null 이면(옛 대시보드, 설치 목록을 읽지 못함) 설치된 것으로 보고 연결한다. backend 와 Hermes 가운데 어느 쪽을 먼저 배포해도 연결이 막히지 않는다. 옛 대시보드와 새 Control Plane 이면 설치 안 된 계정은 저장소 없는 연결이 되고, 새 대시보드와 옛 Control Plane 이면 이 칸을 읽지 않아 고치기 전과 같다.
- 설치 화면이 코드 없이 `setup_action` 만 주고 돌아오면 같은 대기 `nonce` 로 `authorize` 주소를 답해 한 번 더 보낸다.

**확인 도구**: 지금 등록의 확인 경로를 쓰되 `oauth: "pending"` 으로 부른다. 통과하면 commit, 메모리 대기 칸을 현재 칸으로 옮기기, 연결 `READY` 와 `auth.method=oauth`, 붙은 바인딩 다시 설치 순서다. 나머지는 지금 등록 표([connector.md](../connector/flow.md) "연결의 등록, 확인, 해제")와 같다. 방식을 바꾸지 않은 다시 연결은 서버 정의가 그대로라 재시작 대기가 생기지 않는다. 붙여 넣기에서 단추로 바꾸면 보관 파일이 바뀌어 지금처럼 재시작 대기가 된다.

**「연결 다시 확인」**(OAuth 연결): 먼저 갱신을 한 번 강제로 하고, 결과에 따라 확인 도구를 부를지 정한다(스펙 DECISION19). 강제 갱신은 확인 도구를 부를 때만 한다. 보관 파일이 없거나 카탈로그에서 빠진 플러그인이면 지금 확인과 같이 끝난다.

| 갱신 결과 | 다시 확인이 하는 일 |
| --- | --- |
| `ok` | `auth.reconnectRequired` 였으면 표시를 지우고 끊김 알림을 읽음으로 바꾼 뒤 `oauth: "current"` 로 확인 도구를 부른다. 표시를 지울 때 연결의 revision 은 바꾸지 않는다 |
| `grant_revoked` | 확인 도구 없이 `CONNECTOR_CREDENTIAL_REJECTED` 로 끝낸다. 연결은 다시 연결 필요로 남는다(「끊김과 알림」) |
| `app_rejected`, `unavailable` | 확인 도구 없이 `CONNECTOR_UNAVAILABLE` 로 끝낸다. 연결 상태는 그대로다. `app_rejected` 는 관리자 알림을 남긴다 |
| `missing` | 막지 않고 확인 도구를 부른다. 확인 도구의 실패가 연결을 `PENDING` 으로 남겨 다시 연결하게 한다 |

### 갱신 주기

Control Plane 의 예약 작업이 10분마다 `READY` 인 OAuth 연결을 훑어, 메모리 현재 칸이 없거나 15분 안에 만료되는 연결을 갱신한다. 재기동 뒤 첫 주기는 모든 OAuth 연결을 갱신한다. 토큰 통로 요청도 같은 갱신 함수를 부른다.
갱신은 연결 번호마다 한 번에 하나다(메모리 잠금). 이미 도는 갱신이 있으면 그 결과를 기다린다. 대시보드의 보관 파일 잠금이 commit, 붙여 넣기 등록과의 겹침을 막는다. 갱신이 OAuth 파일을 읽었을 때 파일이 없으면(그 사이 붙여 넣기로 바뀜) `grant_revoked` 가 아니라 `ok` 없이 끝나고 Control Plane 은 메모리 칸만 지운다.

### 끊김과 알림

알림의 `source_public_id` 는 이름에서 만든 UUID(`UUID.nameUUIDFromBytes`)다. 연결 끊김은 `connector-oauth:connection:<연결 번호>`, 앱 거절은 `connector-oauth:app:<앱 줄 이름>` 이다. 연결과 앱 줄에 공개 번호가 없어 칸을 늘리지 않고 같은 원인을 가리킨다.

| `outcome` | 연결 | 알림 |
| --- | --- | --- |
| `grant_revoked` | 해제되지 않은 단추 연결이면 `PENDING`, `auth.reconnectRequired=true`(확인 실패로 이미 `PENDING` 인 연결에도 표시를 붙인다). 메모리 칸을 지운다. 갱신하는 사이 연결이 바뀌었으면 옛 토큰의 거절이라 바꾸지 않는다 | 그 사용자에게 하나. `target_type` 은 `CONNECTIONS`. 이미 `reconnectRequired` 면 남기지 않는다 |
| `app_rejected` | 바꾸지 않는다 | `ADMIN` 마다 하나. 새 `target_type` `ADMIN_SECRETS`(서버 비밀값 화면). 같은 `source_public_id` 의 읽지 않은 알림이 있으면 남기지 않는다. 그 앱 줄을 바꾸면 그 알림을 읽음으로 바꾼다 |
| `unavailable` | 바꾸지 않는다 | 없다. 그 호출만 「잠시 뒤 다시」(`unavailable`) |

다시 연결(돌아오기 성공)은 `reconnectRequired` 를 비우고 그 연결의 끊김 알림을 읽음으로 바꾼다.

### 취소 범위

| 제공자 | 해제 | 실패한 흐름의 discard |
| --- | --- | --- |
| GitHub | 그 플러그인 App 의 사용자 허락(grant)을 취소한다. 앱 줄이 플러그인마다라(스펙 DECISION9) 값이 다르면 다른 플러그인 연결에 닿지 않는다. 관리자가 두 플러그인의 앱 줄에 같은 App 값을 넣었으면([GitHub 플러그인 스펙](../github/spec.md)의 DECISION6) 취소가 다른 연결의 토큰까지 무효로 만든다. 그래서 같은 사용자의 다른 `READY` 단추 연결의 앱 줄이 해제하는 연결의 앱 줄과 client ID 가 같으면 취소하지 않는다. 앱 줄을 읽지 못한 다른 연결은 같은 App 이 아닌 것으로 본다. 직접 입력한 Google 연결은 다른 서비스라 값을 읽지 못해도 세지 않는다. 같은 GitHub 계정을 두 사용자가 같은 플러그인에 연결했다면 둘 다 끊긴다. 가족 설치에서 드문 일로 받아들인다 | 그 access token 하나만 취소한다. 기존 연결의 허락은 남는다 |
| Google | 같은 사용자의 다른 `READY` 연결 가운데 `provider` 이름이 같은 Google OAuth 연결이 있으면 취소하지 않는다. 단추 연결끼리는 `google` 과 `google-agent` 의 앱이 달라 서로 세지 않는다. Google 은 토큰 하나를 취소해도 그 앱의 허락 전체가 사라져 다른 Google 플러그인 연결까지 끊기기 때문이다. 같은 앱의 client ID 를 직접 입력한 다른 `READY` 연결이 있으면 `provider` 이름이 달라도 취소하지 않고, 그 값을 읽지 못한 Google 연결도 같은 앱으로 본다([비교하는 연결](../google-drive/design.md#해제할-때-같은-앱의-다른-연결)). 없으면 refresh token 을 취소한다 | 취소하지 않는다. 다시 연결하던 기존 Gmail 연결이 함께 끊기지 않게 한다 |

다른 연결이 같은 앱을 써서 취소를 건너뛴 해제는 `oauthRevoke.status: failed` 와 `sharedApp: true` 로 답한다. 단추 연결끼리는 서비스 이름 없이 앱 줄만 비교한다. 여러 플러그인이 나눠 쓰는 앱 줄이면 `provider` 이름이, 플러그인마다 두는 앱 줄이면 client ID 가 같을 때 같은 앱이다. 직접 입력한 연결은 같은 서비스 안에서 입력한 client ID 를 해제하는 연결의 앱과 비교한다([비교하는 연결](../google-drive/design.md#해제할-때-같은-앱의-다른-연결)).
화면은 `sharedApp` 이 참이면 허락을 직접 거두라는 안내 대신 다른 연결이 같은 앱을 쓰고 있어 허락을 남겼다는 안내를 보인다. 직접 거두면 남은 연결까지 끊기기 때문이다. 이 칸을 읽는 화면 변경은 [GitHub 플러그인 설계](../github/design.md)의 "PR1 화면" 이 맡고, 그 전의 화면은 이 칸을 모르고 직접 거두기 안내를 보인다.

### 웹 화면

| 자리 | 하는 일 |
| --- | --- |
| `POST /api/connections/{id}/oauth/start` | 같은 출처 검사 뒤 요청의 `Origin`(없으면 앞단이 넘긴 host 와 scheme)으로 돌아오는 주소 `/connections/oauth/callback` 을 만들어 Control Plane 에 넘긴다. 화면이 돌아오는 주소를 정하지 못한다. 받은 `authorizeUrl` 은 `https://` 만 옮긴다 |
| `/connections/oauth/callback` | 검색어 `state`, `code`, `error`, `setup_action` 을 `POST /api/connections/oauth/complete` 로 한 번 넘긴다. `REAUTHORIZE` 면 받은 주소로 다시 보내고, 플러그인을 알면 `/connections/{id}?oauth=<결과>&reason=<코드>` 로 간다. 모르면 그 자리에 까닭을 보인다 |
| `/connections/{id}` | 결과 검색어를 읽어 보이고 주소에서 지운다(`?agent=` 는 남긴다). 단추를 누를 때 비밀 아닌 칸 값과 시작한 에이전트 번호를 그 탭의 `sessionStorage` 에 15분 두고, 돌아오면 칸 값을 되살리고 돌아오는 화면이 에이전트 번호를 다시 붙인다. 비밀 칸은 두지 않는다. 관리자 안내는 서버가 읽은 역할로 정한다. 단추가 대신하는 칸은 `oauth.fields` 로 고른다 |
| `/admin/secrets` | 앱 줄과 서명 비밀 줄을 서버 비밀값 목록과 따로 읽는다. 앱 줄은 저장할 때마다 client secret 을 다시 받고, 플러그인마다인 앱(GitHub)에만 App 이름 칸을 둔다. 서명 비밀은 확인 창을 거쳐 새로 만든다 |

제공자의 화면 이름(GitHub, Google)은 웹의 `connection-oauth.ts` 가, App 이름 칸이 필요한 제공자는 `connector-oauth-admin-api.ts` 가 갖는다. 주소와 토큰은 다루지 않는다.

## 실패와 일관성

- **돌아오기의 순서**: begin(대기 보관 파일) → 교환(대기 OAuth 파일, 메모리 대기 칸) → 확인 도구 → commit → 연결 커밋 → 바인딩 다시 설치. 확인 도구가 실패하면 discard 한다. commit 전에는 본 자리의 옛 파일과 메모리 현재 칸이 그대로라 실패가 기존 연결을 깨지 않는다
- **commit 뒤 연결 커밋 실패**: 파일은 새 토큰, 연결은 옛 상태다. 연결을 `PENDING` 으로 두고 `CONNECTOR_OPERATION_FAILED` 로 끝낸다. 지금 등록의 「보관 파일 쓰기가 실패한다」 와 같은 복구(다시 연결)다
- **동시 돌아오기**: 나중 begin 이 대기 파일과 `nonce` 를 덮는다. 앞 흐름의 commit 은 `nonce` 가 달라 409 로 끝나고 화면에 「다시 시도」 를 보인다. PR2 부터는 대기 파일 대신 Control Plane 메모리가 마지막에 시작한 흐름을 기억하고, 앞 흐름은 연결을 쓰기 전에 같은 결과로 끝난다. 나중 흐름이 이긴다(스펙 DECISION16). commit 과 연결 커밋은 지금 등록의 사용자 행 잠금 안에서 한다
- **갱신 중 Control Plane 종료**: 대시보드는 바뀐 refresh token 을 OAuth 파일에 쓴 뒤 답한다. 답을 못 받아도 다음 갱신이 새 refresh token 으로 돈다. PR2 부터는 Control Plane 이 답을 받은 즉시 암호문에 쓰고, 쓰지 못하면 access token 을 주지 않는다
- **OAuth 파일 쓰기 실패**: 갱신은 받은 refresh token 을 쓰지 못하면 `unavailable` 로 답하고 access token 을 주지 않는다. GitHub 은 옛 refresh token 이 이미 무효라 다음 갱신이 `grant_revoked` 가 된다. 이 경우를 로그로 구분한다
- **해제**: 바인딩 떼기 → 취소 → 보관 파일 지우기 → 연결 `DISCONNECTED`. 바인딩을 떼지 못했는데 허락만 사라지지 않게 취소는 모두 뗀 뒤에 한다. 취소 실패는 해제를 막지 않는다. 대시보드의 결과가 `ok` 일 때만 `revoked` 이고, 다른 결과와 예외, 건너뛴 경우(카탈로그에서 빠짐, 앱 값 없음, 공유 앱을 다른 연결이 씀)는 `failed` 다. 카탈로그에서 빠진 플러그인은 설정 주소도 알 수 없어 주소 없이 답한다. 취소 뒤 보관 파일 지우기가 실패하면 연결은 `PENDING` 으로 남고, 다시 해제하면 취소는 `failed` 로 끝나 안내가 보인다. 메모리 칸을 지운다
- **배포 순서**: 대시보드 plugin 이 먼저다. 옛 plugin 은 카탈로그에 `oauth` 가 없어 Control Plane 이 단추를 내지 않는다. 옛 Control Plane 은 새 카탈로그의 `oauth` 값을 무시한다. 실행기 인자 `@oauth` 는 새 plugin 이 만든 정의에만 있다. 이미 바인딩이 있는 플러그인에 `oauth` 선언을 더하면(PR2 의 Gmail, 저장소 밖 커리어) 붙여 넣기 바인딩의 정의도 인자가 늘어 한 번 재시작 대기가 된다. 연결 반영 자동화가 없으면 관리자가 반영 완료를 누른다
- **서버 비밀값 PR1a 가 없으면** 이 기능을 시작하지 않는다(스펙 「선행 조건」)

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 대시보드 plugin 의 manifest 검사 테스트(맞는 선언, 모르는 제공자, Google 빈 scope, `token_env` 겹침, 빈 `fields`) |
| REQ2, REQ3 | Control Plane 카탈로그와 관리자 서버 비밀값 API 테스트, 웹 연결 화면 컴포넌트 테스트(`ready` 참·거짓, `ADMIN`·`MEMBER`, 단추 밖 칸) |
| REQ4, REQ5, REQ11 | Control Plane 통합 테스트에서 가짜 대시보드로 시작·돌아오기·실패 경로를 돈다. 상태 값 위조, 만료, 다른 사용자, 재사용, `nonce` 어긋남. 대시보드의 begin·exchange·commit·discard 테스트. 웹 돌아오는 경로 테스트 |
| REQ6 | Control Plane 토큰 통로 테스트(표식 위조, 현재·대기 칸, 만료 직전 갱신, 동시 요청 한 번 갱신). 대시보드 테스트(refresh token 교체 저장, 갱신과 같은 값 commit 뒤 실행기 정의와 리비전이 그대로, 실행기와 `_binding_env` 가 `token_env` 를 넣음, `@oauth` 인자가 낡은 정의로 판정되지 않음, 해제가 OAuth 파일까지 지움, 갱신 중 다른 profile 쓰기가 막히지 않음) |
| REQ7 | `outcome` 별 상태와 알림 테스트(알림 한 번, 다시 연결 뒤 읽음, 앱 줄 바꾸면 관리자 알림 읽음), `ADMIN_SECRETS` 알림을 눌러 서버 비밀값 화면으로 가는 웹 테스트 |
| REQ8 | 해제 테스트(취소 성공, 실패해도 해제, Google 공유 건너뛰기, 응답의 주소) |
| REQ9 | 방식 바꾸기 테스트(붙여 넣기 등록이 OAuth 파일을 지움, commit 이 보관 파일의 `oauth.fields` 에 든 칸을 없앰), 옛 `fields` 글 읽기 |
| REQ10 | PR2. Gmail 플러그인 테스트(토큰 env 있음·없음) |
| 실제 서비스 | 배포 뒤 실제 GitHub App 으로 왕복한다. 설치와 허락, 상태 값 전달, 이미 설치된 계정, 8시간 뒤 갱신, 허락 거두기, 해제와 discard 의 취소 범위. 원격 검증 목록은 plan 이 만든다 |

가짜 대시보드와 실제 대시보드의 경로 모양이 어긋나지 않게 Control Plane 테스트와 plugin 테스트가 같은 JSON 예시 파일을 읽는다(저장소 「배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다」).

## 바꾸는 문서

| 문서 | 바꿀 것 |
| --- | --- |
| [`connectors/README.md`](../../../../connectors/README.md) | 「assistant.json」 표에 `oauth`, 「비밀값과 권한」 에 토큰 통로를 쓰는 규칙 |
| [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) | `connector-oauth` 경로, OAuth 파일, `call` 본문의 `oauth` |
| [`docs/features/connectors/connector/flow.md`](../connector/flow.md) | 등록 표에 단추 흐름, 해제에 취소 |
| [`docs/code-architecture.md`](../../../code-architecture.md) | 「플러그인 비밀값을 두는 곳」 에 OAuth 파일과 access token 의 자리 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `connector_connection.fields` 의 `auth`, 알림의 `ADMIN_SECRETS`(목록 화면이라 공개 번호 없이 가리킨다. `NotificationTargetType.list()` 와 웹의 알림 이동이 함께 바뀐다) |
| [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) | OAuth 제공자 계약 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 제공자 표를 두는 곳 | 대시보드 plugin. Control Plane 은 이름만 안다 | 작성자 | 스펙 DECISION10. 교환·갱신·취소를 보관 파일 옆에서 해 refresh token 이 Control Plane 을 지나지 않는다 |
| DECISION2 | access token 의 자리 | Control Plane 메모리의 현재 칸과 대기 칸. DB 와 파일 밖 | 작성자 | 토큰 통로가 Control Plane 에 있다. 재기동하면 다시 갱신한다. 대기 칸을 나눠 확인 전 토큰이 돌고 있는 바인딩에 가지 않게 한다 |
| DECISION3 | 토큰 통로를 여는 쪽 | Control Plane, 표식은 브라우저 중계와 같은 HMAC 방식 | 작성자 | 플러그인 프로세스에서 닿는 길이 이미 있다 |
| DECISION4 | OAuth 상태를 두는 파일 | 보관 파일 옆의 OAuth 파일. 리비전과 칸 형식 밖 | 작성자 | 보관 파일은 문자열 칸만 받고, 리비전이 바뀌면 다시 설치가 재시작 대기가 된다(스펙 DECISION14) |
| DECISION5 | 통로 주소를 넣는 자리 | 실행기가 OAuth 파일에서 읽어 프로세스 env 에만 넣는다. 서버 정의에는 인자 이름만 | 작성자 | 정의 env 에 두면 만료 없는 표식이 `config.yaml` 에 평문으로 남아 지금 붙여 넣은 토큰보다 약해진다. 직접 실행 경로도 같은 파일을 읽어 함께 풀린다 |
| DECISION6 | 표식의 단위 | 연결마다 고정(`k`)과 흐름마다(`p`) | 작성자 | 바인딩 번호가 아니라 연결로 묶어야 OAuth 파일 하나로 모든 바인딩과 직접 실행이 같은 주소를 쓴다 |
| DECISION7 | 상태 값과 단추 밖 칸의 자리 | 서명한 값, 메모리의 한 번 쓰기 집합과 10분 보관. 비밀 칸은 대기 보관 파일 | 작성자 | 스펙 DECISION12. 테이블을 늘리지 않는다. 서버 한 대 전제(서버 비밀값 설계와 같음) |
| DECISION8 | 서명 비밀 | `connector_oauth_signing` 하나를 상태 값과 통로 표식이 함께 쓰고 Control Plane 이 처음 쓸 때 만든다 | 작성자 | 둘 다 이 기능 안에서만 쓰여 바꿀 때의 영향이 같다. 관리자 일을 늘리지 않는다 |
| DECISION9 | 교환 직후의 자리 | 대기 파일 둘과 `nonce`, 확인 뒤 commit | 작성자 | 확인이 실패하거나 흐름이 겹쳐도 기존 연결 값이 그대로 남는다 |
| DECISION10 | 갱신 주기 | 10분마다 훑고 15분 안에 만료되는 것을 갱신 | 작성자 | 스펙 DECISION17. Google 1시간, GitHub 8시간 토큰에 모두 맞는다 |
| DECISION11 | 통로 주소의 설정 | 브라우저 중계 `gateway-base-url` 의 호스트, 경로는 `/internal/connector-token/` | 작성자 | 운영 설정을 늘리지 않는다 |
| DECISION12 | 돌아오는 주소 | 웹이 자기 공개 주소로 만들어 시작 요청에 보낸다. 상태 값 서명에 넣는다 | 작성자 | Control Plane 에 웹 공개 주소 설정이 없다. 서명에 넣어 바꿔치기를 막는다 |
| DECISION13 | 알림의 원인 번호 | 이름에서 만든 UUID. 새 갈 곳 `ADMIN_SECRETS` | 작성자 | 연결과 앱 줄에 공개 번호가 없다. 칸을 늘리지 않는다 |
| DECISION14 | Google 취소 범위 | 같은 사용자의 다른 Google OAuth 연결이 있으면 해제 때 취소하지 않고 안내. discard 는 취소하지 않음 | 작성자 | 스펙 DECISION6 의 「실패하면 안내」 와 같은 화면이다. Google 은 토큰 하나 취소로 앱 허락 전체가 사라진다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| DECISION1 - DECISION5, 스펙 DECISION4·DECISION10 | architecture(areas: security) | [ADR-20261120 / connector-oauth](../../../../connectors/docs/adr/ADR-20261120-connector-oauth.md) | 이 설계, `connectors/README.md`, 대시보드 plugin README |
| DECISION6 - DECISION14 | architecture | 필요 없음. 이 설계 안의 선택이고 되돌릴 때 외부 계약이 바뀌지 않는다 | 이 설계 |
