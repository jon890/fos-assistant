# Phase 02. Gmail 선언과 토큰 통로

**Execution profile**: standard

## 목표

Gmail 플러그인이 Google OAuth 를 선언하고, 단추로 만든 연결은 토큰 통로에서 access token 을 받는다. 붙여 넣은 연결은 지금처럼 스스로 갱신한다.

**범위 외**: 공통 장치(제공자 표, 흐름, 토큰 통로, 갱신, 취소)는 이미 main 에 있다. 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ5(플러그인 계정 연결 단추 스펙 REQ10)

**근거 문서**: `docs/features/connectors/connector-oauth/design.md` 의 「선언」, 「실행기와 직접 실행」, 「Control Plane API」, `hermes/connectors/README.md` 「비밀값과 권한」

- 실행기는 `oauth` 를 선언한 플러그인을 띄울 때 OAuth 파일의 `token_url` 을 `token_env` 에 넣는다. 붙여 넣기 연결이면 빈 값이다.
- 토큰 통로 `GET /internal/connector-token/{표식}` 는 `{access_token, expires_at}` 이고 실패는 본문 없이 401(표식 틀림), 404(연결 없음), 409(다시 연결 필요), 503(갱신 못 함)이다(`ConnectorTokenController`).
- Gmail 도구는 모두 `Gmail.token()`(`hermes/connectors/gmail/src/gmail-client.ts`)으로 토큰을 받는다. 바꿀 곳은 이 함수 하나다.

## 의도 메모

- 기존 붙여 넣기 Gmail 바인딩의 실행기 정의에는 `@oauth` 인자가 없다. 배포 뒤 정의 어긋남 점검이 다시 설치해 그 서버만 껐다 켜기 전까지, 승인한 쓰기의 직접 실행과 새 메일 감시는 「실행 정의가 다르다」 로 실패한다(연결 단추 설계 「실패와 일관성」 의 배포 순서). 코드로 막지 않고 운영 확인을 다시 설치 뒤에 한다.
- 사람 계정 왕복은 계정 연결이 필요한 플러그인이라 품질 묶음으로 할 수 없다. 이 까닭을 PR 본문에 적는다.

## 작업 항목

### 1. `hermes/connectors/gmail/assistant.json`

`"oauth": {"provider": "google", "scopes": ["https://www.googleapis.com/auth/gmail.modify", "https://www.googleapis.com/auth/gmail.settings.basic"], "fields": ["client_id", "client_secret", "refresh_token"], "token_env": "GMAIL_OAUTH_TOKEN_URL"}`

### 2. `hermes/connectors/gmail/.mcp.json`

서버 env 에 `"GMAIL_OAUTH_TOKEN_URL": "${GMAIL_OAUTH_TOKEN_URL}"` 를 더한다.

### 3. `hermes/connectors/gmail/src/gmail-client.ts` 의 `token()`

`GMAIL_OAUTH_TOKEN_URL` 이 비어 있지 않으면 그 주소에 `GET` 하고 `access_token` 을 돌려준다. 401, 404, 409 는 `GMAIL_UNAUTHORIZED`(다시 연결), 그 밖의 실패는 `GMAIL_UNAVAILABLE` 이다. 진단 칸 단계는 `token`. 비어 있으면 지금 경로 그대로다. 받은 토큰은 저장하지 않고 도구 호출마다 받는다.

### 4. 테스트 `hermes/connectors/gmail/tests/token-passage.test.ts`

가짜 서버로 통로 주소를 주고: 통로의 토큰으로 `get_profile` 이 돌고 Google 토큰 주소를 부르지 않는다. 409 면 `GMAIL_UNAUTHORIZED`, 503 이면 `GMAIL_UNAVAILABLE`. 통로 주소가 빈 값이면 refresh token 경로를 쓴다. `contracts.test.ts` 에 선언의 `oauth` 와 `.mcp.json` env 가 맞는지 더한다.

### 5. 문서

- `docs/features/connectors/gmail-connector/README.md`: 단추 연결과 토큰 env, 오류 대응
- `hermes/connectors/gmail/README.md`: 단추 연결이 기본이고 붙여 넣기는 「직접 입력」

## 검증

```bash
cd hermes/connectors/gmail && bun run typecheck && bun run build
cd hermes/connectors/gmail && bun test tests/token-passage.test.ts tests/contracts.test.ts
cd hermes/connectors/gmail && bun run test
node scripts/checks/run-hermes-python-tests.ts
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | Gmail 선언 | 대시보드 카탈로그 테스트로 실제 `hermes/connectors/gmail` 선언을 읽는다 | `oauth` 가 provider google, 두 scope, 세 칸, `app_scope: shared` 로 나온다 | 로컬 Python 테스트 | worker | 없음 | PR 전 |
| REQ5 | 통로 주소 있음·없음 | `token-passage.test.ts` | 통로 토큰으로 도구가 돌고, 빈 값이면 refresh token 경로 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ5 | 운영에 Google OAuth 앱 값 | 배포 뒤 사람 계정으로 「외부 서비스 연결」 의 Gmail 화면에서 「Google 로 연결」, 허락, 메일 찾기, 1시간 뒤 다시 메일 찾기. 붙여 넣은 기존 연결도 메일 찾기 | 연결됨, 도구가 재시작 없이 돈다, 기존 연결도 돈다 | 운영 | 코디네이터 | 배포(운영 Google 앱 등록과 서버 비밀값 입력 뒤. 붙여 넣은 연결 확인은 정의 어긋남 점검의 다시 설치 뒤) | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/connectors/gmail/assistant.json` | 수정 |
| `hermes/connectors/gmail/.mcp.json` | 수정 |
| `hermes/connectors/gmail/src/gmail-client.ts` | 수정 |
| `hermes/connectors/gmail/tests/support.ts` | 수정 (통로 경로 허용) |
| `hermes/connectors/gmail/tests/token-passage.test.ts` | 신규 |
| `hermes/connectors/gmail/tests/contracts.test.ts` | 수정 |
| `hermes/tests/test_connector_oauth_manifest.py` | 수정 (실제 Gmail 선언 사례) |
| `docs/features/connectors/gmail-connector/README.md` | 수정 |
| `hermes/connectors/gmail/README.md` | 수정 |
