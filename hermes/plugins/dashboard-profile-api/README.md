# dashboard-profile-api plugin

Hermes 대시보드에 설치하는 plugin 이다. Control Plane 이 profile 과 도구, 스킬, 플러그인을 HTTP 로 다루는 경로를 연다.
설치와 운영 값은 [`hermes/README.md`](../../README.md), Hermes 쪽 동작은 [`hermes/docs/contract/INDEX.md`](../../docs/contract/INDEX.md) 가 갖는다.

## dashboard-profile-api 가 여는 것

인증은 모두 `Authorization: Bearer <대시보드 서비스 토큰>` 이고 없거나 틀리면 401 이다.
Control Plane 이 이 경로들을 부르는 순서와 뜻은 부르는 쪽 문서가 갖는다. 플러그인 경로는 [플러그인 설치](../../../docs/features/connectors/connector/flow.md) 의 "대시보드 plugin 계약" 이, 에이전트 만들기는 [에이전트](../../../docs/features/agent/agent-skill/README.md) 가 갖는다.

| 요청 | 쓰임 | 본문이나 query | 성공 | 실패 |
| --- | --- | --- | --- | --- |
| `GET /api/profiles` | 이름이 이미 있는지 본다 | 없음 | 200 | |
| `POST /api/profiles` | profile 을 만들고 같은 요청 안에서 설정 틀과 서명 plugin 과 관리 표식을 둔다 | `name`, `no_skills`, `description`, `kind`, `mcp_token` 을 받고 다른 키는 거절한다. Control Plane 은 `{name, no_skills: true, mcp_token}` 을 보내고, 답 중 글 판정 profile 은 `mcp_token` 없이 `kind: "judge"` 를 더해 판정 틀(도구, 기억, MCP 없음)로 만든다. `mcp_token` 은 설정 틀보다 먼저 `.env` 의 `MCP_FOS_ASSISTANT_API_KEY` 로 쓴다 | 200. 이때 안전한 도구 목록, Control Plane MCP 등록과 그 토큰, 서명 plugin 켜짐, 관리 표식이 모두 있다 | 400 이름 규칙, 이미 있는 이름(Hermes 는 409 가 아니라 400), 허용하지 않는 키, `mcp_token` 모양, 판정 profile 의 `mcp_token`. 500 틀 적용 실패(만든 것은 지웠다) |
| `DELETE /api/profiles/<이름>` | 관리 표식이 있는 profile 을 지운다 | 없음 | 200 | 401 관리 표식이 없는 profile. 404 없는 profile. 두 번째 호출의 404 는 「이미 지움」 으로 읽는다 |
| `PUT /api/env` | 그 profile 의 `.env` 에 정해 둔 key 한 줄을 쓴다 | `{profile, key, value}`. key 는 `API_SERVER_KEY`, `API_SERVER_MODEL_NAME`, `MCP_FOS_ASSISTANT_API_KEY` 뿐 | 200 | 400 다른 key(운영자 env 이름 포함), 카탈로그 플러그인의 `fields[].env`(칸 값은 Control Plane 이 갖는다), `default`, 형식. 404 없는 profile |
| `GET /api/connectors/catalog` | 운영 목록에 있고 검증을 통과한 플러그인의 manifest 를 낸다 | `schema: 3` 항목도 넣는다. query `include` 는 읽지 않는다 | `[{id, schema, title, description, icon, link, readme_url, link_kind, tier, version?, changes?, changelog_url?, fields[], verify, mcp_server, transport, toolsets, attachments, single_binding, tools, skills, owner_browser, owner_browser_login_url, unknown_errors, use_cases?, companions?}]`. 아래 "카탈로그 응답" 이 칸을 갖는다 | |
| `POST /api/connectors/<id>/call` | Control Plane 이 본문에 넣은 값으로 그 플러그인의 선택지, 연결 확인, 브리핑 줄 도구를 한 번 부른다 | `{tool, values, oauth_token_url?}`. `oauth_token_url` 은 단추 연결을 선언한 플러그인의 `values` 와만 받고 그 통로 주소를 `token_env` 로 넣는다. 원격 플러그인이면 그 주소에서 access token 을 받아 `Authorization: Bearer` 로 보내고, 원격 서버의 401 은 `credential_rejected`, 403 은 `unavailable` 이다. 대기 중 확인이면 `exchange` 에 보낸 대기 표식 주소다. 없으면 통로 주소는 빈 값이다. 앞 서버의 `owner_browser` 칸은 무시한다. 보관 파일을 읽던 `{tool, vault}` 와 `oauth` 는 받지 않는다 | `{ok: true, result}` 또는 `{ok: false, error: <공통 어휘>}` | 400 본문 모양 |
| `POST /api/connectors/<id>/execute` | Control Plane 이 승인한 호출을 그 profile 의 값과 받은 인자로 한 번 실행한다 | `{profile, hermes_tool, args}` 와 선택 `values`, `oauth_token_url`. 새 Control Plane 은 그 연결의 값을 `values` 로 넣고, 그때는 Hermes 쪽 파일을 읽지 않으며 금융 준비의 scope 값 다시 읽기도 하지 않는다. 중계 정의 바인딩은 `values` 가 없으면 실행하지 않는다(`unavailable`). 중계 주소는 본문으로 받지 않고 설치한 서버 정의에서 읽는다 | `{ok: true, result}` 또는 `{ok: false, error: <공통 어휘>}`. 도구를 찾아 부른 응답에는 부르기 직전 `tools/list` 의 `read_only`(그 도구의 `readOnlyHint` 가 참인가)를 더한다 | 504 실행됐는지 모른다 |
| `POST /api/connectors/<id>/events` | 사건 감지를 선언한 플러그인의 조회 도구를 그 profile 의 값으로 불러 새 항목을 낸다 | `{profile, since, known}` 과 선택 `values`, `oauth_token_url`. `since` 는 0 이상의 정수 초고, `known` 은 이미 본 식별자 배열(1000개까지)이다. 답에서 빼고, 그것만 든 쪽은 쪽 상한에 세지 않는다. 값의 자리는 `execute` 와 같다 | `{ok: true, items: [{id, received_at, labels}], truncated, timed_out}` 또는 `{ok: false, error: <공통 어휘>}` | 404 사건 감지를 선언하지 않았거나 설치하지 않은 플러그인 |
| `POST /api/connectors/<id>/send-file` | 사용자가 보내 달라고 한 파일 하나를 `file_send` 로 선언한 도구에 넘긴다. 도구 이름과 받는 사람은 받지 않는다. `address` 는 Control Plane 이 보내기 직전에 읽은 본인 주소이고 도구가 대조할 때만 쓴다 | `{file: {name, type, content_base64, address}, values}` 와 선택 `oauth_token_url` | `{ok: true, result}` 또는 `{ok: false, error: <공통 어휘>}` | 404 선언하지 않은 플러그인, 413 선언한 상한을 넘은 파일, 504 보냈는지 모름 |
| `POST /api/connectors/<id>/prepare` | Control Plane 이 금융 준비를 위해 그 플러그인의 준비 도구(`execution_guard.prepare_tool`)를 한 번 부른다. 주문을 보내지 않는다. `hermes_tool` 이 상품 고르기 카드 도구(`execution_guard.offer_tool`)면 그 도구를 `args` 그대로 한 번 부르고 결과의 모양만 본다(`connector/guard/offer_validation.py`, 시간 제한은 `execute` 와 같다) | `{profile, hermes_tool, args}` | `{ok: true, result: {v, executionArgs, summary}}`, 상품 고르기 카드 도구면 `{ok: true, result: <카드 원문>}`. 또는 `{ok: false, error: <공통 어휘>, stage, code}`. `stage` 는 멈춘 검사의 고정 단계 코드, `code` 는 플러그인이 선언한 오류 코드나 SDK 입력 거절 코드이고 없으면 `-` 다. 준비 도구가 선언된 코드로 거절했고(`stage` 가 `prepare_tool`) 그 코드의 복구 어휘와 허용한 정수와 boolean 세부 값이 있으면 `recovery`, `details` 에 싣는다. 인자, 계좌, 원격 응답은 싣지 않는다. Control Plane 은 `prepare_tool` 의 선언 코드, 복구 어휘와 세부 값만 모델에게 전하고 나머지는 로그에만 남긴다([ADR-20261013 / financial-order-opening](../../../docs/adr/ADR-20261013-financial-order-opening.md)) | 409 금융 보호 맥락을 확인하지 못했다. 504 시간 제한을 넘겼다 |
| `POST /api/connectors/<id>/tools` | 표준 플러그인(`schema: 3`)의 연결 확인. Control Plane 이 본문에 넣은 값으로 MCP 서버에 붙어 `tools/list` 만 받는다. 도구는 부르지 않는다 | `{values}`. `values` 에는 `call` 과 같이 `oauth_token_url` 을 더할 수 있다. 시간 제한과 동시 한도는 `call` 과 같다 | `{ok: true, tools: [{name, read_only}]}`. `read_only` 는 `readOnlyHint` 가 참일 때만 참이다. 붙지 못하면 `{ok: false, error: "unavailable"}`, 원격 서버가 401 이나 403 으로 답하면 `credential_rejected` 다 | 400 `schema: 3` 이 아닌 플러그인, 본문 모양 |
| `GET /api/connectors?profile=<p>` | 플러그인의 상태를 읽는다 | query `profile` | `{profile, policy_hook, connectors: [{plugin, enabled, configured, mode, skipped_skills?}]}`. 설치된 항목의 `mode` 는 항상 `bind` 다. 설치 항목은 `skipped_skills: [{name, reasons}]` 도 낸다(에이전트용 스킬 선언이 없으면 빈 목록. 지금 profile 기준으로 빠진 스킬과 까닭. 계산이 실패하면 칸을 뺀다) | 401 관리 표식과 플러그인 표식이 모두 없다 |
| `PUT /api/connectors` | profile 에 플러그인을 붙이고 뗀다 | `enabled: true` 는 `{profile, plugin, enabled: true, bind: {vault, 값의 자리}, sandbox_owner?, owner_browser?}` 이며 `bind.vault` 와 값의 자리 하나가 필수다. Control Plane 이 그 에이전트의 `sandbox_owner` 를 함께 보낸다. `owner_attachments_env` 를 선언한 플러그인은 `sandbox_owner` 가 필요하다. `owner_output_env` 를 선언한 플러그인은 `sandbox_owner` 와 `connector_output_root` 가 있고 profile 에 실행 공간 정책이 적용될 때만 출력 디렉터리를 받고, 아니면 빈 값으로 붙는다. 떼면 그 디렉터리를 지운다. 앞 서버가 보낸 `owner_browser`는 형식만 확인하고 저장하지 않는다. 선언하지 않은 플러그인은 이 값을 쓰지 않는다. `enabled: false` 는 `{profile, plugin, enabled: false, sandbox_owner?}` 로 바인딩을 뗀다. 붙이기와 떼기는 실행 공간 주인을 받으면 기존 docker 셸의 설치본 마운트를 갱신한 뒤 스킬을 정리한다. Control Plane 은 로컬 플러그인에 `bind: {vault, values_url}` 을 보내 값 없는 중계 정의를 쓰게 한다. 칸이나 단추 연결이 있거나 로그인 없는 서버라고 적은(`login: none`) 원격 플러그인에는 `bind: {vault, relay_url}` 을 보내고, plugin 은 그 Control Plane 중계 주소를 가리키는 헤더 없는 정의(`{url, headers: {}, strict_redirect_headers: true, enabled: true}` 와 manifest 의 `tools.exclude`)를 쓰고 `.env` 사본을 지우며 이름 대응에 `credential: true` 를 둔다. 중계 주소는 http(s) 이고 경로의 끝이 `/internal/connector-relay/r<숫자>.<패딩 없는 base64url>` 이며 그 앞 경로 조각은 8개까지다. 칸과 단추 연결, `login: none` 이 모두 없는 원격 플러그인과 로컬 플러그인은 `relay_url` 을 받지 않는다. 단추로만 연결하거나 로그인 없는 서버라고 적은 원격 플러그인은 `relay_url` 만 받는다. 그 밖의 원격 플러그인(중계 대상이 아닌 것)에는 `bind: {vault, values}` 를 보내 그 값으로 `.env` 사본을 쓴다. 보관 파일로 설치하던 `bind.vault` 만의 요청은 받지 않는다. 응답의 `bind` 에는 `values` 와 `relay_url` 을 넣지 않는다 | `{profile, plugin, enabled, changed, restart_required, plugin_updated, reload_pending}`. 붙이기는 `skipped_skills: [{name, reasons}]` 도 낸다(빠진 에이전트용 스킬과 까닭, 이름 순, "바뀐 것 없음" 에도 있다). 떼기와 옛 대시보드 plugin 은 이 칸을 내지 않는다. 바인딩의 서버와 스킬, 기존 docker 셸 설정을 갱신한다 | 400 값의 자리가 없거나 플러그인 방식과 맞지 않는다, `relay_url` 모양이 틀렸거나 로컬 플러그인이나 칸과 단추 연결, `login: none` 이 모두 없는 원격 플러그인이다, `enabled: true` 인데 `bind.vault` 가 없거나 `owner_browser` 가 문자열이 아니거나 중계 주소 모양이 아니다. 401 표식. 409 운영자 설정과 충돌한다, 사진 도구에 실행 공간 정책이 없거나 profile 에 적용되지 않는다, `owner_attachments_env` 를 선언한 플러그인에 실행 공간 정책이 없거나 그 주인의 첨부 디렉터리를 링크 없이 확인하지 못했다, `sandbox_required` 를 선언한 플러그인을 붙이는데 profile 에 실행 공간 정책이 적용되지 않는다. 실행 공간 사유의 409 는 본문 `code` 가 `sandbox_unavailable` 이고, 운영자 설정 충돌은 그 `code` 를 넣지 않는다. 400 그 플러그인에 `sandbox_owner` 가 없다 |
| `POST /api/connector-oauth/authorize-url` | 단추 연결의 제공자 로그인 주소를 만든다 | `{connector, mode, client_id, redirect_uri, state}` 와 선택 키 `app_slug`, `code_challenge`. GitHub `install` 은 `app_slug` 로 App 설치 화면 주소에 `state` 만 붙인다. `authorize` 는 PKCE challenge(`S256`)를 붙이고, Google 은 선언 scope, `access_type=offline`, `prompt=consent`, `include_granted_scopes=false` 를 더한다 | `{url}` | 400 형식, 제공자와 맞지 않는 `mode`. 404 `oauth` 를 선언하지 않은 플러그인 |
| `POST /api/connector-oauth/exchange` | 받은 코드를 토큰으로 바꾼다 | `{vault, connector, nonce, client_id, client_secret, code, redirect_uri, token_url, stateless: true}` 와 선택 키 `code_verifier`. `nonce` 와 `token_url` 은 받기만 한다 | `{outcome}`. `ok` 면 `access_token`, `expires_at`(epoch 초나 null), `refresh_token`, `granted_scopes` 를 더한다. 파일을 쓰지 않는다. refresh token 이 없는 응답은 `app_rejected`, Google 이 선언 scope 를 다 주지 않으면 `scope_denied` 다 | 400 `stateless` 가 없다 |
| `POST /api/connector-oauth/discard` | 실패한 흐름을 접는다 | `{vault, connector, nonce, client_id, client_secret}` 와 선택 키 `access_token`. GitHub 은 그 access token 하나를 취소하고 Google 은 취소하지 않는다 | `{ok: true}` | |
| `POST /api/connector-oauth/refresh` | access token 을 새로 받는다 | `{vault, connector, client_id, client_secret, refresh_token}` | `{outcome}`. `ok` 면 `access_token`, `expires_at`, 제공자가 바꾼 refresh token(바꾸지 않았으면 받은 값)을 `refresh_token` 으로 답한다. 파일을 읽지도 쓰지도 않는다 | 400 `refresh_token` 이 없다 |
| `POST /api/connector-oauth/revoke` | 해제 때 제공자의 허락을 취소한다 | `{vault, connector, client_id, client_secret, refresh_token}` 와 선택 키 `access_token`. GitHub 은 access token 이 없으면 본문의 refresh token 으로 먼저 갱신해 받아 허락(grant) 전체를 취소하고, Google 은 refresh token 을 취소한다 | `{outcome}` | 400 `refresh_token` 이 없다 |
| `POST /api/mcp/servers/<서버>/test?profile=<p>` | 그 profile 에 설치한 플러그인의 MCP 서버만 probe 한다 | 없음 | `{ok, tools: [{name}]}` | |
| `GET /api/gateway` | 공유 gateway 의 기동 시각을 읽는다. Control Plane 의 재시작 감지와 관리자 다시 확인이 재시작 대기 시각과 비교한다([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)) | 없음 | `{started_at}`. 기본 root 의 gateway pid 를 정리 없는 부름(`get_running_pid(..., cleanup_stale=False)`)으로 읽고 리눅스 `/proc` 의 시작 tick 과 `btime` 으로 구한 epoch 초다. pid 가 없거나 읽지 못하면 `null` 이다. 파일을 쓰지 않아 profile 쓰기 잠금을 잡지 않는다 | |
| `GET /api/tools/toolsets` | 도구 이름과 설명을 읽는다 | 없음 | 200 | |
| `PUT /api/config` (도구) | 지정한 profile 의 API 도구 목록을 쓴다. `terminal`, `file`, `code_execution`, `vision`, `image_gen`, `video_gen` 가운데 하나라도 있으면 profile 의 `terminal:` 을 실행 공간 설정으로 다시 쓴다. 같은 쓰기에서 `approvals.mode` 를 `off` 로, `approvals.unattended_mode` 를 `approve` 로 둔다("셸 실행 공간") | `{profile, config: {platform_toolsets: {api_server: [...]}}, sandbox_owner?, require_sandbox?, ensure_image_service?}`. `ensure_image_service` 는 참 거짓 값이고, 참이면 같은 쓰기에서 profile 설정에 이미지 서비스를 넣는다(아래 "이미지 서비스"). `sandbox_owner` 는 `^[a-z][a-z0-9-]{0,63}$` 이고 실행 공간 도구를 켜는 저장에서 필수다. `require_sandbox` 는 참 거짓 값이다. 도구 저장의 판정은 바꾸지 않고 스크립트 스킬 게시의 `skill_root` 검사에만 쓴다. 옛 Control Plane 호환으로 받는다 | 200 | [ADR-029](../../../backend/docs/adr/ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md) 그대로. 409 소유 기록의 바인딩 서버 이름이 목록에 빠졌다 |
| `PUT /api/config` (스킬 게시) | 지정한 profile 의 올린 스킬 경로를 쓴다 | `{profile, config: {skills: {external_dirs: [<Hermes 쪽 스킬 루트>/<profile>/<버전>]}}, sandbox_owner?, require_sandbox?}`. 버전 이름은 `v[0-9]{13}-[a-z0-9]{4}` 다(`v` 뒤에 UTC 밀리초 13자리와 소문자 영숫자 4자). 목록은 0개나 1개. 0개는 게시 해제. 도구 목록을 같은 본문에 둘 수 있다. `scripts/` 가 든 스킬을 게시할 때 Control Plane 은 지금 도구 목록과 `require_sandbox: true` 를 함께 보낸다. 그때 plugin 은 목록에 실행 공간 도구가 있고, profile 에 실행 공간 정책이 적용되고, 정책에 `skill_root` 가 있어야 받는다. 이 판정이 없는 옛 plugin 은 `require_sandbox` 를 셸 도구에만 적용해 그대로 받으므로, 이 판정을 가진 plugin 을 Control Plane 보다 먼저 배포한다 | 200 | 400 경로 형식, 다른 profile 의 prefix, 둘 이상, 심볼릭 링크, 없는 디렉터리, `skills` 도구가 꺼진 채 게시. 409 운영자가 넣은 다른 외부 경로가 있다. 409 `sandbox_unavailable` 은 `require_sandbox` 인데 위 셋 가운데 하나가 없다. 404 없는 profile |
| `GET /api/skills?profile=<p>` | 지정한 profile 의 스킬 목록을 읽는다 | query `profile` 하나 | 200 `[{name, description, category, enabled, usage, provenance, connector_id?, connector_title?}]`. 플러그인 출처는 그 profile 의 설치 소유 기록에 있는 스킬에만 붙는다. `enabled` 는 전역 `skills.disabled` 만 반영 | 400 query 누락, 둘 이상, `default`. 404 |
| `PUT /api/skills/toggle` | 지정한 profile 의 스킬 하나를 켜고 끈다 | `{profile, name, enabled}` | 200 `{ok, name, enabled}` | 400, 404 |
| `GET PUT /api/profiles/<이름>/soul` | 그 profile 의 SOUL.md 를 읽고 쓴다 | `PUT` 은 `{content}` | 200 | |
| `GET /api/profiles/<이름>/model-defaults` | 그 profile 설정의 `provider`, `model`, `reasoningEffort` 세 값만 읽는다. 기본 profile 도 읽는다 | 없음 | 200 `{provider, model, reasoningEffort}`. 없는 값은 `null`. 설정 전체와 비밀값은 반환하지 않는다. [모델 단계와 실행 기록](../../../docs/features/admin/model-usage/flow.md) 의 "profile 기본 강도" 를 따른다 | 400 이름 형식. 404 없는 profile. 503 설정을 읽지 못함 |
| `GET /api/model-providers` | Control Plane 이 개인 구독 범주의 provider 선언을 읽는다. 30초마다 다시 읽는다 | 없음 | 200 `{providers: [{...선언, models, modelsRead, omittedModels, runtimeVersion, installable}]}`. 앞의 네 칸은 읽은 모델 목록, 이번에 읽었는지, 목록에서 뺀 모델과 까닭, 목록을 읽은 프로그램의 버전이다(아래 "모델 목록 읽기"). `listed: false` 인 선언은 내지 않는다. 선언은 묶음의 `model-providers/<id>/provider.json` 가운데 모양이 맞고 폴더 이름과 `id` 가 같은 것이다. 칸은 [Claude 구독 설계](../../../docs/features/admin/claude-subscription/design.md) 의 「provider 선언」 이 갖는다. `installable` 은 provider 플러그인의 원본이 있는가다. 선언 폴더 안의 `plugin/` 을 먼저 보고, 없으면 대시보드 환경 변수 `FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT`(절대 경로) 아래에서 선언의 `plugin` 폴더를 찾는다 | 401 토큰 |
| `PUT /api/model-provider-credentials` | 관리 표식이 있는 profile 에 개인 구독 토큰을 쓴다. 선언의 provider 플러그인 폴더를 원본(위 `installable` 이 찾는 자리)에서 profile 의 `plugins/model-providers/<plugin>/` 로 복사하고, `config.yaml` 에 선언의 `pluginSettings`(`plugins.entries.<hermesProvider>.settings`, 값 안의 `{profileHome}` 은 그 profile 디렉터리)와, 읽은 목록과 요청의 `models` 를 합친 모델마다 `providers.<hermesProvider>.models.<모델>.supports_vision: true` 를, `.env` 에 `credential.env` 줄을, 마지막에 표식 파일 `.fos-model-provider-<선언 id>.json` 을 쓴다. 표식에는 비밀이 아닌 `revision` 과, 선언이 묶음에서 사라져도 지울 수 있게 쓴 자리를 정하는 선언 칸(`hermesProvider`, `plugin`, `credential.env`, `pluginSettings`, 모델 id)만 둔다. 플러그인 폴더, 설정, 토큰 줄, 표식이 이미 같으면 쓰지 않는다. 설정과 표식에는 pluginSettings 가 들어 있어 그 값만 달라도 다시 쓴다 | `{profile, provider, value, revision, models?}`. `provider` 는 선언 id, `value` 는 선언 정규식에 맞는 한 줄, `models` 는 단계가 쓰는 모델 id 의 목록이다. 이 칸을 모르는 이전 Control Plane 의 요청도 받는다 | 200 `{changed, refused, reason}`. profile 의 `model.provider` 가 선언 `tokenReaders` 에 있으면 `PROVIDER_READS_TOKEN`, 쓸 설정으로 부른 Hermes 의 두 사진 판정(`decide_image_input_mode`, `_lookup_supports_vision`)이 어느 모델에서든 원본 전달이 아니면 `IMAGE_NOT_NATIVE` 로 거절하고 아무것도 쓰지 않는다. 값은 답과 로그에 남기지 않는다. 답한 뒤 gateway 가 provider 를 등록했는지 뒤에서 확인한다(아래 "provider 등록 확인") | 400 형식, 401 토큰이나 관리 표식, 404 profile 이나 선언, 409 플러그인 원본 없음, 503 `PROVIDER_NOT_REGISTERED` |
| `DELETE /api/model-provider-credentials` | 위 쓰기가 남긴 env 줄, 설정 key, 플러그인 폴더, `{profileHome}` 아래 폴더, 표식을 지운다. 다른 key 는 남긴다. 목록과 단계에서 빠진 모델의 `supports_vision` 도 표식에 남은 id 로 찾아 지우고, 쓰기도 같이 지운다. 목록을 읽지 못한 동안의 쓰기는 지우지 않는다. 토큰 줄을 가장 먼저, 표식을 마지막에 지워 중간에 멈춰도 다음 지우기가 나머지를 지운다. 선언이 묶음에서 사라졌으면 표식에 남긴 선언 칸으로 지운다 | `{profile, provider}` | 200 `{changed, refused: false, reason: null}`. 없는 profile, 관리 표식이 없는 profile, 선언도 표식도 없는 provider, 이미 지운 것도 아무것도 지우지 않고 성공이다 | 400, 401 토큰 |
| `POST /api/model-provider-credentials/image-check` | 현재 profile 설정으로 Hermes 의 입력 모드와 모델의 사진 지원을 각각 판정한다 | `{profile, provider, model}`. provider 와 모델은 실행에 보낼 값이다 | 200 `{mode, supportsVision}`. `supportsVision` 은 참, 거짓 또는 `null`(모름)이다 | 400 형식, 401 토큰, 404 없는 profile, 500 판정 실패 |
| `POST /api/model-provider-logins/start` | 단추로 연결하는 선언(`credential.login`)의 로그인 코드를 받는다. 아래 네 경로는 상태를 두지 않는다(아래 "구독 로그인") | `{provider}`. 선언 id 다 | 200 `{outcome: "STARTED", userCode, verificationUrl, intervalSeconds, expiresInSeconds, login}`. `login` 은 물을 때 그대로 돌려줄 내부 값이다. 받지 못하면 `{outcome}` 이 `UNAVAILABLE` 이나 `FAILED` 다 | 400 형식, 401 토큰, 404 단추로 연결하지 않는 선언, 500 |
| `POST /api/model-provider-logins/poll` | 승인됐는지 회사에 한 번 묻는다 | `{provider, login}` | 200 `{outcome}`. `PENDING`, `SLOW_DOWN`, `DENIED`, `EXPIRED`, `UNAVAILABLE`, `FAILED` 다. `APPROVED` 이면 `accessToken`, `refreshToken`, `expiresInSeconds`(모르면 `null`)가 함께 온다 | 위와 같다 |
| `POST /api/model-provider-credentials/refresh` | 토큰을 한 번 갱신한다. 회사가 갱신 토큰을 매번 바꾸므로 답을 저장하기 전에 다시 부르지 않는다 | `{provider, refreshToken}` | 200 `{outcome}`. `REFRESHED` 는 `poll` 과 같은 세 칸을 갖는다. `RELOGIN` 은 다시 로그인, `UNSUPPORTED` 는 쓸 수 없는 계정, `UNAVAILABLE` 은 잠깐의 실패다 | 위와 같다 |
| `POST /api/model-provider-credentials/verify` | 짧은 모델 요청을 한 번 보내 그 구독으로 답이 오는지 본다. 구독 한도를 요청 하나만큼 쓴다 | `{provider, value, model}`. `value` 는 접근 토큰이다 | 200 `{outcome}`. `SUCCESS`, `UNSUPPORTED`, `QUOTA`, `AUTH`, `MODEL_REJECTED`, `UNAVAILABLE` 이다 | 위와 같다 |
| `GET /api/profiles/<이름>/sessions/<session id>/provider` | 그 profile 의 자식 session 한 줄에서 provider 와 모델만 읽는다. 기본 profile 도 읽는다 | 없음 | 200 `{provider, model}`. 아래 「자식 session 의 provider」 가 칸을 갖는다 | 400 이름이나 session 번호 형식. 404 없는 profile, 없는 session, 자식이 아닌 session. 503 저장소를 읽지 못함 |
| `DELETE /api/profiles/<이름>/sessions/<session id>/files` | 그 profile 의 `sessions/` 아래에서 그 session 의 기록 파일(`<id>.json`, `<id>.jsonl`, `session_<id>.json`)과 요청 덤프(`request_dump_<id>_*.json`)를 지운다. id 는 글자 그대로 맞춘다. 로그인 판단 실행의 기록을 지울 때 쓴다 | 없음 | 200 `{removed}`. 지울 파일이 없어도 200 이다 | 400 이름이나 session 번호 형식. 404 없는 profile. 503 지우지 못함 |
| `GET /api/profiles/<이름>/judge-readiness` | 그 profile 이 답 중 글 판정 profile 조건(API 도구 없음, 기억과 MCP와 대체 provider 꺼짐)을 지키는지만 답한다. 설정 내용은 돌려주지 않는다 | 없음 | 200 `{version, ready}` | 400 이름 형식. 404 없는 profile. 503 설정을 읽지 못함 |

표의 「그 profile」 은 있고 `default` 가 아닌 이름이다.
기본 profile 은 400 이고 없는 profile 은 404 다. `model-defaults` 와 자식 session 의 provider 경로는 기본 profile 도 받는다.
본문과 query 에 profile 이 둘 다 있으면 같아야 한다.

### 모델 목록 읽기

선언의 `modelSource` 가 `claude-code` 이면 PATH 의 `claude` 를 띄워 `initialize` 제어 요청 하나만 보내고 답의 모델과 강도를 쓴다. 사용자 메시지가 없어 모델 요청이 나가지 않는다.
빈 임시 설정 폴더와 최소한의 환경 변수만 주므로 누구의 로그인도 쓰지 않는다.

- 결과는 실행 파일이 바뀔 때까지 메모리에 둔다. 목록이 아직 없는 요청은 최대 2초 기다리고, 넘으면 `modelsRead: false` 로 답한다. 읽기 자체의 제한은 10초다.
- 실행 파일이 없거나, 시간이 넘거나, 답의 모양이 다르면 마지막 목록과 `modelsRead: false` 를 내고 1분 뒤 요청부터 다시 읽는다. 선언은 빼지 않는다. 빼면 이미 정한 단계의 실행까지 막힌다.
- 실제 Claude Code 의 답은 CI 가 `hermes/tests/live/claude_subscription/models.py` 로 확인한다.

`hermes-xai` 이면 Hermes 가 가진 xAI 모델 목록과 강도를 쓴다(`hermes_models.py`). 로그인은 필요 없다. 사진을 받고 글로 답하는 모델만 두고, 뺀 모델은 `omittedModels` 에 `{id, reason}` 으로 낸다.

| `reason` | 뜻 |
| --- | --- |
| `NO_IMAGE_INPUT` | 사진을 받지 않는다 |
| `NO_TEXT_OUTPUT` | 그림이나 동영상을 만드는 모델이라 글로 답하지 않는다 |
| `UNKNOWN` | Hermes 의 모델 정보에 없다. 새로 나온 모델일 수 있다 |

모델 정보 자체를 읽지 못하면 모든 모델을 빼지 않고 마지막 목록과 `modelsRead: false` 를 낸다. 정보를 받고 다시 받는 간격은 Hermes 가 정한다.

### 구독 로그인

`model_provider_logins.py` 가 네 경로를 받고, 회사마다 다른 일은 선언의 `credential.login` 이 고른 모듈이 한다. `xai-device` 는 `xai_login.py` 다. 되풀이해 묻기, 토큰 보관, 갱신할 때 정하기는 Control Plane 이 한다.

- 토큰과 기기 코드는 본문과 답으로만 오가고 파일과 로그에 쓰지 않는다. 로그에는 선언 id, 한 일, `outcome` 만 남긴다
- 회사의 오류 글은 보낸 값을 되돌려 담을 수 있어 답과 로그에 옮기지 않는다
- 토큰을 실은 요청은 다른 주소로 돌려보내도 따라가지 않는다
- 경로마다 전체 마감 시간이 하나다. 회사와의 연결, 요청 여럿, 답을 끝까지 읽는 시간을 모두 합친다. 넘기면 연결을 끊고 `UNAVAILABLE` 로 답한다
- 답은 1 MiB 까지만 읽는다. 더 크거나 압축한 답은 끊고 `UNAVAILABLE` 로 답한다. 구독 확인의 거절과 갱신의 400, 401, 403 은 본문을 읽지 못해도 상태 코드로 정한다

| 경로 | 최대 시간 | 회사에 보내는 요청 |
| --- | --- | --- |
| `start` | 20초 | 주소 조회와 코드 받기 |
| `poll` | 20초 | 승인 확인 |
| `refresh` | 20초 | 주소 조회와 갱신 |
| `verify` | 25초 | 모델 요청 |

모두 Control Plane 이 Hermes 의 답을 기다리는 한도(기본 30초)보다 짧다. 그 한도가 먼저 끝나면 갱신에 성공하고도 새 토큰을 잃는다.

### provider 등록 확인

v0.23.5 의 gateway 는 조회가 겹치면 갓 복사한 provider 플러그인의 등록을 잃었다. v0.23.6 에서 고쳐졌고, 아래 확인은 그 결함 때문에 만든 코드다([Hermes 계약](../../docs/contract/extension-points.md) 의 "겹친 조회가 provider 등록을 지운다"). `provider_loading.py` 가 토큰 쓰기 요청마다 바로 답한 뒤, 뒤에서 gateway 안의 fos-ctx 에게 파일로 묻는다. 파일의 칸은 [fos-ctx README](../fos-ctx/README.md) 의 "provider 등록 확인에 답한다" 가 갖는다.

- 등록돼 있거나 답이 없으면 플러그인을 바꾸지 않는다. v0.23.5 에서는 멀쩡한 플러그인을 바꾸면 오히려 등록을 잃을 수 있었다
- 잃었으면 플러그인 폴더를 새 시각의 사본으로 바꾸고 다시 묻는다. 확인 한 번마다 최대 30번이고, 60초가 지나면 새로 바꾸지 않는다. 다시 볼 때 되살리면 다시 보기를 처음부터 시작하므로 전체는 더 길어질 수 있다. 되살린 횟수의 합이 30번에 이르면 새로 시작하지 않는다. 매번 마지막 다시 보기에서 잃는 최대 경우에는 기다리는 시간만 약 17분(1,050초)이고, 확인하는 시간은 따로 든다
- 갓 바꿨거나 다시 읽혔으면 등록된 것을 본 뒤에도 5초, 10초, 20초 간격으로 다시 본다. 먼저 시작한 조회가 늦게 끝나 등록을 지울 수 있기 때문이다. 다 볼 때까지는 `CHECKING` 이고, 기다리는 동안에는 다른 profile 에 차례를 내준다
- 상태는 `CHECKING`(확인 중), `REGISTERED`(등록됨), `UNKNOWN`(답 없음), `FAILED`(끝내 등록되지 않음)로 구분해 메모리에 두고 로그에 남긴다. 로그에는 profile 이름과 상태, 다시 읽힌 횟수만 있다
- `FAILED` 로 끝났으면 오류 로그를 남기고, 바뀐 것 없이 온 다음 쓰기 요청에 `503` `PROVIDER_NOT_REGISTERED` 로 답하면서 다시 확인한다. 되살아나면 그다음부터 성공으로 답한다
- profile 마다 확인은 하나만 돈다. 확인 중에 요청이 겹치면 새로 만들지 않고, 그사이 토큰이나 플러그인이 바뀌었으면 끝난 뒤 한 번 더 확인한다. 동시에 확인하는 profile 은 넷까지다
- gateway 가 새로 뜨면 저장 요청이 없어도 확인한다. `provider_restart.py` 가 2초마다 gateway 의 pid 와 기동 시각을 보고, 달라지면 토큰 표식과 플러그인 폴더가 있는 profile 마다 위 확인을 시작한다. 대시보드가 다시 떠 상태가 비었을 때도 같다. 살피기는 대시보드가 받은 첫 요청이 시작한다. 컨테이너의 생존 확인도 요청이다. gateway 프로세스도 이 plugin 을 읽지만 거기서는 살피지 않는다
- 새로 뜬 뒤의 확인은 플러그인을 바꾼 것으로 치지 않아, 등록이 있으면 파일을 그대로 둔다. 플러그인을 처음 읽는 동안에도 등록이 비어 보이므로, 잃었다는 답을 5초 간격으로 두 번 받았을 때만 다시 읽힌다. 답이 없으면 3초 간격으로 10분까지 다시 묻고, 기다리는 동안에는 다른 profile 에 차례를 내준다. 등록된 것을 봐도 5초, 10초, 20초 간격으로 다시 본다
- 저장 요청이 온 profile 의 gateway 가 답하지 않을 때는 이렇게 다룬다. 토큰이나 플러그인을 갓 바꿨으면 60초까지 다시 묻고, 그래도 답이 없으면 `UNKNOWN` 으로 끝낸 뒤 그다음 맞추기가 다시 확인한다
- 토큰을 지우는 요청은 그 profile 의 확인도 바로 끝낸다. 플러그인을 지운 뒤에도 Hermes 는 메모리의 등록을 들고 있어, 물어서는 지운 것을 알 수 없다. profile 폴더가 없어져도 끝낸다
- 확인하는 동안 profile 쓰기 잠금을 쥐지 않는다. 바꾸기 직전에 잠금 안에서 표식을 다시 보고, 그사이 토큰이 지워지거나 바뀌었으면 그만둔다

### 자식 session 의 provider

API server 의 session 응답은 provider 를 주지 않는다. 그 값은 Hermes 의 session 저장소에만 있다.
이 경로는 그 값을 Control Plane 에 읽어 준다. 근거는 [ADR-067](../../../backend/docs/adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md) 에,
저장소의 어느 칸이 무엇을 뜻하는지는 [`hermes/docs/contract/delegation.md`](../../docs/contract/delegation.md#자식-session-의-provider-는-저장소에만-있다) 의 "자식 session 의 provider 는 저장소에만 있다" 에 있다.

| 항목 | 값 |
| --- | --- |
| session 번호 | `[A-Za-z0-9_-]` 1자에서 128자. 아니면 400 |
| 읽는 파일 | 그 profile 디렉터리의 `state.db`. 없으면 404 |
| 여는 방식 | Python `sqlite3` 의 `mode=ro` URI. Hermes 의 저장소 클래스를 쓰지 않는다. 제한 시간은 2초다 |
| 대상 | `sessions` 표에서 `id` 가 같고 `source` 가 `subagent` 인 줄. 없으면 404 |
| `model` | 그 줄의 `model`. 비었으면 `null` |
| `provider` | 그 줄의 `billing_provider`. 비었으면 `null` |
| 짝이 둘 이상 | `session_model_usage` 에서 그 session 의 `task` 가 빈 줄을 `(model, billing_provider)` 로 묶어 둘 이상이면 `provider` 를 `null` 로 준다. 한 금액으로 환산할 수 없는 자식이다 |
| 짝이 하나인데 provider 가 다르다 | 그 짝의 `billing_provider` 가 `sessions` 줄의 값과 다르면 `provider` 를 `null` 로 준다. 어느 쪽이 맞는지 알 수 없다 |
| 읽기 실패 | 파일을 열지 못했거나 표나 칸이 없으면 503. 까닭을 응답과 로그에 싣지 않는다 |

이 둘 말고는 어느 칸도 내보내지 않는다. 대화 본문, system prompt, 토큰 수, 다른 종류의 session 은 이 경로로 읽지 못한다.
저장소를 쓰는 연결을 열지 않는다. 그래서 이 경로는 `state.db` 의 내용을 바꾸지 못한다.
쓰는 연결이 하나도 없을 때 읽으면 SQLite 가 WAL 보조 파일(`state.db-shm`, `state.db-wal`)을 만들 수 있다. 그 디렉터리에 쓸 수 없고 보조 파일도 없으면 열지 못해 503 이다.

**Hermes 버전을 올리면 표 이름과 칸 이름을 다시 확인한다.** 이름이 바뀌면 이 경로가 503 으로 답하고 Control Plane 은 그 자식을 가격 미확인으로 남긴다.

**카탈로그 응답.** `fields[]` 는 manifest 의 칸 그대로(`env`, `options` 포함)이고 `verify` 는 `{tool}` 이다. `schema: 3` 과 확인 도구를 선언하지 않은 원격 플러그인은 `verify` 가 null 이다. `owner_browser` 는 `owner_browser_env` 를 선언했는지이고 env 이름은 내지 않는다. `owner_browser_login_url` 은 선언한 `https` 주소나 null 이다. 옛 대시보드 plugin 은 두 칸을 내지 않고 Control Plane 은 거짓과 null 로 읽는다. `transport` 는 MCP 서버 정의의 방식으로 로컬이면 `stdio`, 원격이면 `http` 다. Control Plane 이 바인딩 설치에 값 받기 주소(`bind.values_url`)와 값(`bind.values`) 가운데 무엇을 보낼지를 이 칸으로 고른다. 원격 플러그인만 `remote: {url, headers: [{name, prefix, field}], login?}` 를 더 낸다. Control Plane 중계가 원격 서버에 붙을 운영 목록 주소와 헤더 틀이고, `prefix` 는 `"Bearer "` 나 빈 글, `field` 는 칸 `key` 다. `assistant.json` 에 고정 도구 선택값을 선언하면 `{name, value}` 로 내며, 인증 헤더에는 고정값을 받지 않는다. 칸과 고정값이 없는 원격 플러그인은 `headers` 가 빈 목록이다. `login` 은 로그인 없는 서버라고 적은 플러그인만 `none` 을 낸다. `oauth` 에는 앱 client ID 를 직접 넣는 칸이 있을 때만 그 key 를 `client_id_field` 로 낸다. 어느 칸인지는 제공자 표가 갖고, Control Plane 은 해제할 때 같은 앱인지 비교하는 데 쓴다. 옛 Control Plane 은 이 칸을 읽지 않는다. 이 칸이 없는 옛 대시보드 plugin 이면 Control Plane 은 방식을 모르는 것으로 보고 `bind.vault` 만 보낸다. 값의 자리가 없는 설치는 대시보드가 400 으로 거절해 설치 실패로 남는다([사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md)). `upstream_errors` 는 `errors` 에서 `upstream: true` 를 선언한 코드 목록이다. `unknown_errors` 는 `outcome_unknown` 코드마다 선언한 `retry_key` 이름이나 null 이다. 옛 대시보드 plugin 은 내지 않고 Control Plane 은 어느 코드도 받지 않는 것으로 읽는다([ADR-092](../../../docs/adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)). `use_cases` 는 검사를 통과한 사용 사례가 하나 이상일 때만 `{id, title, prompt, description?, category?, icon?, steps?}` 배열로 낸다. 없으면 칸이 없고 옛 Control Plane 은 읽지 않는다. 형식은 [`connectors/README.md`](../../../connectors/README.md) 의 "사용 사례 선언" 이 갖는다.
`companions` 는 함께 연결하면 좋은 플러그인의 `[{id, reason}]` 이고 선언한 순서다. 선언이 없거나 하나라도 틀리면 칸이 없다. 이 plugin 은 그 `id` 가 카탈로그에 있는지 보지 않고, 없는 `id` 는 Control Plane 이 화면에 답할 때 뺀다. 형식은 [`connectors/README.md`](../../../connectors/README.md) 의 `assistant.json` 표가 갖는다.
`toolsets` 와 `attachments` 는 manifest 에 없으면 빈 목록과 거짓이다. 옛 대시보드 plugin 은 두 칸을 내지 않고, Control Plane 은 없는 칸을 같은 기본값으로 읽는다.
`single_binding` 은 boolean 이고 선언이 없으면 거짓이다. 옛 대시보드 plugin 은 이 칸을 내지 않고, Control Plane 은 없는 칸을 거짓으로 읽는다. `sandbox_required` 는 싣지 않는다. 대시보드가 바인딩 설치에서 직접 판정한다([ADR-20261008 / connector-binding-guards](../../../connectors/docs/adr/ADR-20261008-connector-binding-guards.md)).
`tools` 는 `{<이름>: {risk, approval, title, grant, outbound, conversation_grant, identifiers, description, arg_labels}}` 이고 `approval`, `grant`, `outbound`, `conversation_grant`, `identifiers` 는 기본값을 채운 값이다. 옛 대시보드 plugin 은 `conversation_grant` 를 내지 않고, Control Plane 은 없는 칸을 거짓으로 읽는다. `attended_only` 는 선언이 참일 때만 넣고, boolean 이 아닌 선언은 그 플러그인을 카탈로그에서 뺀다. `payment_context` 도 참일 때만 넣고, boolean 이 아니거나 `READ` 가 아닌 도구의 선언은 그 플러그인을 카탈로그에서 뺀다. `pending` 은 선언한 도구의 정책에만 `"replace"` 로 넣고, 다른 값이거나 `approval` 이 `required` 가 아닌 도구의 선언은 그 플러그인을 카탈로그에서 뺀다. `secret_arguments` 도 선언한 도구의 정책에만 이름 배열로 넣고, 빈 배열, 형식이 틀리거나 겹친 이름, `identifiers` 와 같은 이름의 선언은 그 플러그인을 카탈로그에서 뺀다. `scheduled_write` 도 선언한 도구의 정책에만 적은 칸(`items`, `ids`, `undone_by`) 그대로 넣고, [조건](../../../docs/features/proactive/scheduled-write-permission/design.md#도구-선언) 에 맞지 않는 선언은 그 플러그인을 카탈로그에서 뺀다. `formula_free` 도 선언한 도구의 정책에만 인자 이름 하나로 넣고, 형식이 틀리거나 `READ` 도구에 적은 선언은 그 플러그인을 카탈로그에서 뺀다. `unmarked_read` 도 참일 때만 넣고, boolean 이 아니거나 `READ` 가 아닌 도구에 참으로 적은 선언은 그 플러그인을 카탈로그에서 뺀다. 이 칸들을 모르는 옛 대시보드 plugin 은 모르는 칸이 있는 도구 선언으로 보고 그 플러그인을 카탈로그에서 뺀다. `schema: 1` 은 `verify.tool` 과 `options.tool` 만 `READ` 로 담는다.
`arg_labels`는 도구별 승인 인자 표시 이름이며 누락·불량 선언과 schema 1은 빈 객체다.
정규화 manifest의 `tool_arg_labels`는 정책과 분리하고 카탈로그에서만 합친다. 설치 정책과 guard snapshot에는 넣지 않는다.
검증과 원래 키 호환은 [승인 인자 표시 이름](../../../docs/features/connectors/connector-policy/flow.md#승인-인자-표시-이름)이 갖는다.
`schema` 가 없는 응답은 `1` 로 읽는다. `operator_env` 의 이름과 값, `errors` 는 담지 않는다.
`skills` 는 붙인 에이전트에 설치할 수 있는 스킬의 이름 목록이고 이름 순이다. `plugin.json` 의 스킬과 `assistant.json` 의 `agent_skills` 스킬을 합친다. 이름은 `SKILL.md` 앞머리의 `name` 이고, 없으면 디렉터리 이름이다. 본문은 담지 않는다.
`agent_skills` 는 에이전트용 스킬이 있을 때만 응답에 넣는 `[{name, sandbox_env}]` 다. 옛 대시보드 plugin 은 내지 않는다. 설치 조건은 [플러그인 만들기](../../../connectors/README.md) 의 「에이전트용 스킬」 이 갖는다.
`fields` 가 빈 목록인 플러그인도 받는다. 값을 받지 않는 일반 MCP 서버다.
`icon`은 `{media_type, data}`이거나 null이다. `link`와 `readme_url`은 각각 500자 이하의 HTTPS, ASCII 주소나 null이다. 주소 하나가 틀려도 그 칸만 비우고 플러그인과 다른 칸은 유지한다. `link_kind`는 `project`거나 `service`이며 없거나 모르는 값은 `service`다. `tier`는 `stable`이거나 `experimental`이고 항목마다 늘 넣는다. 선언이 없으면 `experimental`이고, 모르는 값은 플러그인 번호와 칸 이름만 남긴 경고 한 줄과 함께 `experimental`이다. 표준 플러그인도 `experimental`이다. 옛 Control Plane은 이 칸을 읽지 않는다. Control Plane은 옛 응답의 주소를 null로 읽고 웹에 `readmeUrl`, `linkKind`로 낸다. 두 링크의 검사와 화면 계약은 [플러그인 카드 ADR](../../../connectors/docs/adr/ADR-20261008-connector-card.md)의 "두 링크로 확장한 계약"이 갖는다.
`version`, `changes`, `changelog_url`은 값이 있을 때만 넣는다. 이 칸을 모르는 옛 Control Plane은 읽지 않는다. `version`은 정의 파일(Claude Code, 이식형, Codex 순)에서 `version` 칸이 있는 첫 값이고 `0.2.0` 같은 숫자 세 자리다. `changes`는 플러그인 root의 `CHANGELOG.md`에서 읽은 최근 1~3개 버전의 `[{version, date, items[]}]`이고 버전이 없으면 읽지 않는다. `changelog_url`은 `assistant.json`의 같은 칸이며 `readme_url`과 같은 링크 검사를 쓴다. 셋 가운데 무엇이 틀려도 그 칸만 빠진다. 변경 기록의 꼴은 [플러그인 만들기](../../../connectors/README.md)의 "버전과 바뀐 점"이 갖는다.

**`POST /api/profiles` 는 틀을 쓰지 못하면 만든 것을 지운다.**
plugin 은 처리기에 넘기는 본문에 `mirror_credentials: false` 를 넣어 대시보드 profile 의 key 를 새 profile 로 복사하지 않는다. 그래도 새 `.env` 에 값이 있으면 지우고 500 이다.
함께 넣을 key 는 운영이 `FOS_ASSISTANT_PROFILE_SHARED_ENV` 에 이름을 적은 것뿐이다. 판정 profile 에는 넣지 않는다.
그 목록에 이름이 있는데 아래 가운데 하나라도 읽지 못하면, 사용자마다 따로 받는 값의 이름인지 확인할 수 없어 만든 것을 지우고 500 이다. 카탈로그 조회는 읽지 못한 것만 빼고 답한다. 허용 목록이 비어 있으면 선언을 읽지 않는다.

- 플러그인 목록: 환경 변수 전체나 항목 하나의 모양이 틀림, 묶음 루트를 열지 못함, 묶음의 플러그인 디렉터리가 링크(끊어진 것 포함)이거나 manifest 가 없거나 깨졌거나 이름이 다름
- 플러그인 선언: `assistant.json` 을 읽지 못함. 선언 파일이 없는 플러그인은 카탈로그 검증을 통과하지 못하거나 디렉터리가 없음
- 제공자 선언: `provider.json` 이 깨졌거나 모양이 틀림, 선언 디렉터리가 없음

본문은 `name`, `no_skills`, `description`, `kind`, `mcp_token` 만 받는다. `clone_from` 은 다른 profile 의 `.env` 를 끌어오므로 400 이다.
clone 없이 만든 profile 은 그대로 두면 API 경로에 거의 모든 toolset 이 열린다.
plugin 이 `default-config.yaml.template` 을 쓰고 `_get_platform_tools` 로 계산해,
`memory`, `terminal`, `file`, `code_execution`, `browser` 가 하나라도 남으면 지우고 500 을 돌려준다.
틀이 켜는 plugin 을 `profile-plugins/` 에서 찾지 못해도 같다. 순서와 분기는 plugin 의 docstring 이 소유한다.

틀에는 Control Plane MCP 등록(토큰은 `${MCP_FOS_ASSISTANT_API_KEY}` 참조)과 `plugins.enabled: [fos-ctx]` 가 들어 있다.
만든 뒤 plugin 이 공유 gateway 에 그 profile 의 plugin 을 다시 읽게 해 첫 실행부터 hook 이 돈다.
gateway 가 그 profile 을 아직 받지 않았다고 답하면 10초 동안 0.5초마다 다시 묻는다([profile 만들기 계약](../../docs/contract/profile-provisioning.md) 의 "다시 읽기는 gateway 가 그 profile 을 받은 뒤에야 듣는다").
MCP 도구는 만든 뒤 1~2분 안에 붙는다. 이유는 운영 저장소의 Hermes 운영 문서가 갖는다.

**틀은 묶음을 만들 때 plugin 옆에 복사된다.** 저장소에는 `profile-template/config.yaml.template` 한 벌만 둔다.
틀이나 fos-ctx 를 고쳤으면 묶음을 다시 만들어 설치하고 대시보드를 다시 띄워야 새 profile 에 반영된다.

**사람이 대시보드에서 만드는 profile 에는 틀을 쓰지 않는다.** 쿠키로 들어온 요청은 plugin 이 손대지 않는다.

**`DELETE` 는 관리 표식 `.fos-assistant-managed` 가 있는 profile 에만 열린다.**
표식은 토큰으로 만든 profile 에 plugin 이 모든 검사를 지난 뒤 마지막에 쓴다.
사람이 만든 profile 과 기본 profile 은 401 이다. 파일이라 대시보드를 다시 띄워도 남는다.

**`PUT /api/env` 는 [plugin 의 허용 목록](common.py) 에 있는 key 만 받는다.**
기본 key 는 plugin 이 갖는다. 플러그인 칸 key(카탈로그 manifest 의 `fields[].env`)는 받지 않는다. 그 값은 Control Plane 이 갖고, 로컬 플러그인은 실행기가 값 받기로, 원격 플러그인은 Control Plane 중계가 넘긴다. `DELETE /api/env` 는 어느 key 든 토큰으로 열지 않아 401 이다.
본문은 `{profile, key, value}` 이고 값은 한 줄이어야 한다.
provider credential 은 이 토큰으로 쓰지 못한다.

### 플러그인

**plugin 은 플러그인의 이름을 코드에 두지 않는다.**
운영 목록의 plugin 디렉터리마다 `assistant.json` 을 읽어 카탈로그로 내고, 선택지와 확인 도구를 대신 부른다. `assistant.json` 이 없으면 옛 이름 `connector.json` 을 같은 규칙으로 읽고, 둘 다 있으면 그 플러그인을 카탈로그에서 뺀다([ADR-20261026 / plugin-standard-format](../../../connectors/docs/adr/ADR-20261026-plugin-standard-format.md)).
둘 다 없으면 표준 플러그인으로 읽는다. 아래 「`assistant.json` 이 없는 플러그인」 이 규칙을 갖는다.
`assistant.json` 의 형식은 [플러그인 연결](../../../connectors/README.md) 의 "assistant.json" 이 소유한다. 플러그인 경로가 설치와 확인에서 뜻하는 것은 [플러그인 설치](../../../docs/features/connectors/connector/flow.md) 의 "대시보드 plugin 계약" 이 소유한다. 근거는 [ADR-20261204 / connector-generic-connection](../../../connectors/docs/adr/ADR-20261204-connector-generic-connection.md) 에 있다.

**운영 목록은 묶음 루트의 플러그인 디렉터리와 환경 변수의 항목을 합친 것이다.**

환경 변수 `FOS_ASSISTANT_CONNECTOR_AGENT_ROOT` 가 가리키는 묶음 루트 바로 아래의 플러그인은 저절로 목록에 든다. 새 플러그인을 배포하면 대시보드를 다시 띄우지 않아도 다음 요청부터 카탈로그에 나온다.

- 이름은 디렉터리 이름이고 `root` 는 그 디렉터리, `command` 는 `FOS_ASSISTANT_CONNECTOR_COMMAND` 의 값이다. `env` 는 비고 `url` 은 없다
- 링크인 디렉터리, 플러그인 manifest 가 없거나 읽지 못하는 디렉터리, manifest 의 `name` 이 디렉터리 이름과 다른 디렉터리는 넣지 않는다. 묶음 루트의 경로에 링크가 있으면 하나도 넣지 않는다. 까닭은 경로 없이 경고 로그에 한 번 남긴다
- 플러그인을 빼는 것은 배포가 그 디렉터리를 지우는 것이다. 이름을 따로 적어 두는 파일은 없다. 그 플러그인을 붙인 profile 은 다른 플러그인을 그대로 쓰고, 빠진 플러그인은 떼기만 된다
- 묶음 루트가 없거나 절대 경로가 아니면 환경 변수의 항목만 쓴다

환경 변수 `FOS_ASSISTANT_CONNECTOR_ROOTS` 에는 묶음에 없는 다른 저장소의 플러그인과 `operator_env` 나 `url` 값이 필요한 플러그인을 적는다. 플러그인 이름마다 값 하나를 둔 JSON object 다.
같은 이름이 묶음에도 있으면 환경 변수의 항목을 통째로 쓴다.

```json
{
  "<플러그인 이름>": {
    "root": "<plugin 디렉터리>",
    "command": "<MCP 서버를 실행할 파일>",
    "env": { "<operator_env 이름>": "<값>" }
  },
  "<원격 MCP 플러그인 이름>": {
    "root": "<plugin 디렉터리>",
    "url": "<원격 MCP 일 때 필수 주소>"
  },
  "<다른 플러그인 이름>": "<plugin 디렉터리>"
}
```

- 값이 문자열이면 `{"root": 그 값}` 으로 읽는다
- `command` 가 없으면 `FOS_ASSISTANT_CONNECTOR_COMMAND` 를 쓴다. 둘 다 없거나 실행 권한이 없으면 그 플러그인은 쓸 수 없다
- `assistant.json` 이 `operator_env` 로 적은 이름은 모두 `env` 에 값이 있어야 한다. 그 값은 설치할 때 서버 정의에 직접 들어가고 profile `.env` 를 거치지 않는다
- 경로는 절대 경로다. 모양이 틀린 항목은 그 항목만 버린다. 묶음에 같은 이름이 있어도 대신 넣지 않는다
- 값 전체를 JSON object 로 읽지 못하면 어느 이름을 적었는지 알 수 없어 묶음의 플러그인도 넣지 않는다
- `url` 은 MCP 정의의 서버가 `type: http` 나 `streamable-http` 인 플러그인만 받는다. 그 플러그인의 항목에 `command` 나 `env` 가 있으면 그 항목을 버린다. 규칙은 [ADR-20261026 / remote-mcp-plugin](../../../connectors/docs/adr/ADR-20261026-remote-mcp-plugin.md) 이 갖는다

**plugin 디렉터리에서 manifest, MCP 정의, assistant 선언, 스킬을 읽는다.** 플러그인 manifest 는 `.claude-plugin/plugin.json`, root `plugin.json`, `.codex-plugin/plugin.json` 이다. MCP 정의는 manifest 의 `mcpServers` 경로나 root `.mcp.json`, `mcp.json` 이다. assistant 선언은 `assistant.json` 이다.
하나라도 검증에 실패하면 그 플러그인은 카탈로그에서 빠지고 경고 로그 한 줄이 남는다. 대시보드와 다른 플러그인은 그대로 돈다.

- manifest 가 여럿이면 `name` 이 모두 같아야 한다. 위 목록의 순서로 앞선 manifest 의 스킬과 MCP 정의 경로를 쓴다. `hooks`, `commands`, `agents` 같은 다른 칸은 읽지 않는다
- MCP 정의는 서버 하나만 둔다. 그 이름이 플러그인의 MCP 서버 이름이다. `.mcp.json` 과 `mcp.json` 이 함께 있으면 명시한 경로와 상관없이 카탈로그에서 뺀다. 이식형 MCP 정의의 `$schema` 는 실행 설정에 쓰지 않는다
- 서버의 `type` 이 `http` 나 `streamable-http` 이면 원격 MCP 다. 아래 로컬 실행형의 `command`, `args`, `env` 규칙 대신 「원격 MCP 플러그인」 의 규칙을 따른다
- 서버의 `command` 는 쓰지 않고 운영 목록의 실행 파일로 바꾼다
- 서버의 `args` 가운데 `${CLAUDE_PLUGIN_ROOT}/` 로 시작하는 것은 plugin 디렉터리 안의 링크 없는 파일이어야 하고 실제 경로로 바꾼다. 그 밖의 `$` 치환은 받지 않는다
- 서버의 `env` 는 자기 이름의 `${이름}` 참조만 둔다. 선택 칸은 `${이름:-}` 도 된다
- 값이 없는 선택 칸은 설치할 때 서버 정의에 빈 값을 명시한다. Hermes 는 빈 변수의 참조를 그대로 남기기 때문이다

**`assistant.json` 이 없는 플러그인은 카탈로그에 `schema: 3` 으로 낸다**([ADR-20261101 / plugin-without-assistant-json](../../../connectors/docs/adr/ADR-20261101-plugin-without-assistant-json.md)).
선언은 `connector/declaration/standard.py` 가 manifest 와 MCP 정의에서 만들고, 그 뒤 검증은 `assistant.json` 과 같다.

- 제목은 manifest 의 `displayName`, 없으면 `name` 이다. 설명은 `description` 이다
- 로컬 서버의 `env` 는 `${이름}` 이면 필수 칸, `${이름:-}` 이면 선택 칸이 된다. 다른 값이 하나라도 있으면 카탈로그에서 뺀다. 원격 서버는 헤더 값의 `${이름}` 마다 필수 칸이다
- 칸은 모두 `secret: true` 이고 key 는 env 이름의 소문자, 표시 이름은 env 이름이다. env 이름은 원격 칸과 같은 규칙으로 Hermes 전역 이름을 거절한다
- 운영 목록 항목에 `env` 가 있으면 뺀다. 확인 도구와 선택지 도구가 없어 `call` 이 부를 도구가 없다. `tools` 는 비고 `tools.exclude` 도 없다
- 카탈로그 응답은 이 항목을 늘 넣고, `verify` 는 null 이다

**원격 MCP 플러그인은 자식 프로세스를 띄우지 않고 Streamable HTTP 로 붙는다.**

- 이식형 서버의 `extensions["com.openai"].auth` 는 생략하거나 `type: none`, `api_key` 를 쓴다. `api_key` 의 `headerScheme: bearer` 는 `Authorization: Bearer ${<이름>}`, `custom_header` 는 `headerName` 의 `${<이름>}` 헤더로 바꾼다. 칸 env 이름은 서버 이름을 대문자로 바꾸고 하이픈을 `_` 로 바꾼 뒤 `_API_KEY` 를 붙인다. 기존 원격 칸·헤더 검증을 그대로 거친다
- `oauth`, `mixed`, `basic` 과 알 수 없는 인증 방식, 잘못된 인증 선언은 항목 전체를 카탈로그에서 뺀다. `.app.json`, `interface`, `onboardingSkill`, `hooks` 와 위젯 UI 는 읽거나 실행하지 않는다. 서버의 `_meta` 와 인증 이외의 `extensions` 설정도 설치할 서버 정의에 싣지 않는다
- 주소는 운영 목록의 `url` 이 필수이고 MCP 정의의 `url` 은 무시한다. 플러그인 갱신으로 토큰의 목적지가 바뀌지 않는다. 계정 정보, 쿼리, fragment, `$` 치환이 있으면 그 플러그인을 카탈로그에서 뺀다
- 헤더는 MCP 정의의 `headers` 와 `assistant.json` 의 `headers` 를 합친 것이다. 값은 `${이름}` 이나 `Bearer ${이름}` 이고 `${이름}` 은 필수 칸 하나다. `assistant.json` 에 선언한 `X-MCP-Tools` 에는 쉼표로 이은 도구 이름을 고정값으로 받는다. 같은 헤더 이름이 둘에 있으면 카탈로그에서 뺀다
- `operator_env`, `owner_attachments_env`, `owner_output_env`, `owner_browser_env`, `snapshot`, `execution_guard` 를 선언하면 카탈로그에서 뺀다
- `assistant.json` 의 `oauth` 는 `provider` 와 `scopes` 만 받는다. `call` 과 `execute` 는 `oauth_token_url` 에서 받은 access token 을 `Authorization: Bearer` 로 보낸다. 통로의 redirect 는 따라가지 않고, 통로가 409 로 답하면 `call` 은 `credential_rejected`, `execute` 는 `unavailable` 이다. 통로에서 토큰을 받지 못한 그 밖의 경우는 둘 다 `unavailable` 이다. 다시 연결하라는 표시와 알림은 토큰 갱신이 거절될 때 Control Plane 이 남긴다. 위의 이식형 서버 `auth` 와는 다른 선언이다
- 설치하는 서버 정의는 `{"url", "headers", "strict_redirect_headers", "enabled"}` 와 `tools.exclude` 다. 헤더의 `${이름}` 은 profile `.env` 가 채운다. `strict_redirect_headers` 는 참이고, Hermes 가 다른 origin 으로 가는 redirect 에서 설정 헤더를 모두 지우게 한다
- 아래 `call` 과 `execute` 는 같은 주소에 직접 붙고, 칸 값은 헤더에만 넣는다. redirect 는 같은 호스트로 가는 것도 따라가지 않는다. 주소와 헤더 값, 인자를 로그에 싣지 않는다
- 도구 오류는 `{"error": {...}}` 와 함께 맨 위의 `{code, message, details}` 모양도 읽는다. `error` 키가 있으면 그것만 보고, 없으면 맨 위 `code` 와 `details` 객체의 값으로 오류 객체를 만든다. `message` 는 버린다. 모든 플러그인에 같다
- 칸 env 이름은 `^[A-Z][A-Z0-9_]{0,127}$` 이고 Hermes 전역 이름과 접두는 거절한다. 목록과 근거는 원격 MCP ADR 이 갖는다
- `Accept-Encoding: identity` 를 보내고 이 헤더를 플러그인이 덮어쓰지 못하게 한다. `content-encoding` 이 없거나 `identity` 인 응답만 받고 다른 압축 응답은 읽기 전에 닫는다
- 허용한 응답은 SDK 가 모으기 전에 일반 본문과 SSE 이벤트 하나마다 10 MiB 로 제한한다. SSE 연결의 누적 크기는 제한하지 않는다
- 원격 호출 동안 SDK 와 HTTP 라이브러리의 로그는 수준과 상관없이 남기지 않는다. 주소와 인자가 WARNING 이상의 예외 문구에도 실리기 때문이다
- probe 는 Hermes 가 붙는다. redirect 처리는 [Hermes 계약](../../docs/contract/mcp-connectors.md#원격-mcp-서버) 의 "원격 MCP 서버" 를 따른다

**`POST /api/connectors/<id>/call` 은 자식 프로세스를 띄운다.** 원격 MCP 플러그인은 위 규칙대로 그 주소에 붙는다.

- 자식이 받는 환경 변수는 요청의 칸 값, 운영 목록의 `env`, MCP SDK 가 늘 더하는 기본 env(`HOME`, `LOGNAME`, `PATH`, `SHELL`, `TERM`, `USER`)뿐이다. `owner_attachments_env` 와 `owner_output_env` 를 선언한 플러그인에는 그 이름을 빈 값으로 준다. 이 경로에는 바인딩 주인이 없기 때문이다.
  옛 선언의 `owner_browser_env`에는 빈 값만 넣는다. 대시보드가 띄우는 확인, 승인 실행, 스냅샷, 사건 조회에는 중계 주소를 넘기지 않는다. 대화 중 쓰는 기존 실행기 정의의 값은 다시 붙일 때 비운다.
  `values` 의 모르는 칸은 `invalid_input` 이다.
  대시보드 프로세스의 다른 env(서비스 토큰, 다른 플러그인의 값)는 넘어가지 않는다. `PATH` 는 대시보드의 값 대신 실행 파일이 있는 디렉터리만 준다
- 후보 값은 디스크, 응답, 로그에 남기지 않는다. 자식의 stderr 도 대시보드 로그로 보내지 않는다
- 도구는 인자 없이 부른다. 값은 환경 변수로만 간다
- profile 쓰기 잠금 밖에서 돈다. 도구를 기다리는 동안 다른 profile 요청이 멈추지 않는다
- 시간을 넘기거나 예외가 나면 SDK 의 정리 구간이 자식의 stdin 을 닫고, 끝나지 않으면 프로세스 묶음을 죽인 뒤에 응답한다
- `mcp` SDK 는 이 경로 안에서 import 한다. SDK 가 없으면 이 경로만 `unavailable` 이고 나머지는 그대로 돈다

**`POST /api/connectors/<id>/execute` 는 Control Plane 이 승인한 호출만 부른다. 대시보드는 승인 여부를 다시 확인하지 않는다.**

- 그 profile 에 관리 표식이나 플러그인 표식과 그 플러그인의 소유 기록이 있어야 한다. 플러그인 표식만 있는 profile 은 소유 기록의 그 항목이 바인딩 설치여야 한다. 자식의 env 는 그 바인딩의 칸 값과 운영 목록의 `env` 다. 칸 값은 Control Plane 이 요청 본문 `values` 로 넣는다. 본문이 없으면 옛 정의와 사본 정의 원격 바인딩만 그 profile `.env` 에서 읽고, 실행기 정의는 값을 읽을 자리가 없어 자식을 띄우지 않고 `{ok: false}` 다. `owner_attachments_env` 를 선언한 플러그인은 설치한 서버 정의의 그 값을 더한다. `owner_output_env` 는 빈 값이다. 대시보드는 옛 `owner_browser_env`에 빈 값만 전달한다. 설치한 실행기 정의는 다시 붙일 때 갱신한다
- 인자와 결과를 로그에 싣지 않는다
- 자식의 표준 오류는 원문을 옮기지 않는다. 진단 줄 모양(`{"<이름>_diagnostic": {...}}` 한 칸짜리 JSON 으로 값이 낱말뿐인 것, 실행기의 `connector-launcher: <이유>`, `_` 로 이은 대문자 코드 한 낱말)만 골라 그 profile 의 MCP 표준 오류 로그(`logs/mcp-stderr.log`)에 더한다. 시간 초과로 끊겨도 그때까지 나온 줄을 남긴다. 로그 디렉터리가 없거나 링크면 남기지 않는다. 금융 준비(`prepare`)도 같다. 고르는 규칙은 `connector_child_log.py` 가 갖는다
- 실행되지 않은 것이 분명한 실패는 `{ok: false}` 로, 시간 초과와 도구 호출을 보낸 뒤의 실패는 504 로 답한다. 504 는 실행됐는지 모른다는 뜻이다
- 도구가 `errors` 표에서 `outcome_unknown` 인 코드로 실패해도 504 로 답한다. 본문은 `{detail, code}` 이고, 그 코드가 `retry_key` 를 선언했으면 `retry: {<retry_key>: <값>}` 을 더한다. `upstream: true` 를 선언한 코드는 실패 답과 504 본문에 길이를 제한한 `upstream` 을 더한다([ADR-092](../../../docs/adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)). `call` 에서는 그 코드를 `unavailable` 로 돌려준다
- 요청과 응답은 [플러그인 연결](../../../docs/features/connectors/connector-policy/flow.md) 의 "플러그인 승인" 이 소유한다. 근거는 [ADR-050](../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) 에 있다

**`POST /api/connectors/<id>/events` 는 Control Plane 이 실행 밖에서 새 항목이 있는지만 보는 경로다([ADR-20261105 / event-watch](../../../docs/adr/ADR-20261105-event-watch.md)).**

- profile 확인과 자식의 env 는 `execute` 와 같다. 다만 첨부, 출력, 브라우저 env 는 모두 빈 값이다
- 선언의 `tool` 이 `tools/list` 에서 읽기 전용이 아니면 부르지 않는다. 쪽은 4쪽까지 읽고 전체 제한은 30초다. 동시 호출 한도는 `call`, `execute` 와 함께 쓴다
- 항목마다 식별자, 받은 시각, 라벨만 돌려주고 `skip_labels` 가 붙은 항목은 뺀다. 도구 결과의 다른 칸은 응답과 로그에 싣지 않는다
- 선언 칸은 [플러그인 만들기](../../../connectors/README.md) 의 「사건 감지 선언」 이 갖는다

**소유 기록 `.fos-connectors.json` 은 바인딩할 때의 서버 정의를 갖는다.**

| 상태 | 설치한 적 없는 profile | 이미 설치한 profile |
| --- | --- | --- |
| 운영 목록에서 빠졌다 | 상태 조회에 나오지 않고 설치는 400 이다. 제거는 끌 것이 없어 `changed: false` 로 성공한다 | 상태 조회는 `configured: false` 다. 제거는 되고 probe 는 404 다 |
| 실행 파일을 받지 못했다 | 설치가 503 이다 | 상태 조회, 제거, probe 가 모두 503 이다 |
| 설치한 뒤 실행 파일, plugin 경로, 실행 정의의 command·args, 운영자 env 값이 바뀌었다 | 해당 없음 | 상태 조회, 제거, probe 가 모두 503 이다 |

운영 목록에서 빠진 플러그인을 제거하면 plugin 이 그 기록의 서버 env 가 `${이름}` 으로 참조하던 key 를 profile `.env` 에서 함께 지운다. Control Plane 이 그 이름을 더는 알 수 없기 때문이다.
값이 바뀌어 503 이 된 profile 은 값을 되돌리면 다시 읽힌다.
바인딩의 실행과 probe 는 요청이 가리키는 플러그인의 항목만 견준다. 상태 조회는 바뀐 바인딩 항목만 `configured: false` 로 답하고, 같은 profile 의 다른 플러그인은 probe 와 실행과 붙이기가 그대로 된다.
바인딩 설치는 기록의 형식과 실제 설정의 소유권을 확인한 뒤, command, args, env 가 바뀌었어도 새 manifest 로 다시 설치한다. 연결 값은 Control Plane 에 그대로 있다. 떼기는 바인딩 항목을 지금 manifest 와 비교하지 않는다.

바인딩 설치는 `config.yaml`, `.fos-connectors.json`, `.env`, 뗀 서버 기록, 도구 이름 대응, 스킬, 정책 plugin 파일을 차례로 교체한다. 로컬 플러그인의 설치는 `.env` 에서 그 칸 줄을 지우기만 한다.
파일마다 임시 파일을 원자적으로 교체하며, 예외가 나면 이번 요청이 쓴 값이 남은 파일만 역순으로 복원한다.
교체 직후 예외가 난 파일도 복원하고, 한 파일의 복원이 실패해도 나머지 파일을 계속 복원한다.
복원 실패 로그에는 예외 종류만 남긴다. 여러 파일 전체의 교체는 원자적이지 않으며 프로세스 강제 종료나 지속적인 디스크 오류는 복원을 막을 수 있다.

설정을 소유 기록보다 먼저 쓰므로, 그 사이에 멈추면 설정에만 새 정의가 남는다. 현재 서버 설정이 이번 요청으로 만들 새 정의와 정확히 같으면 재설치가 이어서 쓴다. 소유 기록이 없거나 옛 정의여도 받는다.
소유 기록이 옛 정의였으면 `restart_required: true`로 답한다. gateway가 옛 서버를 쥐고 있을 수 있기 때문이다.
설정이 새 정의와도 소유 기록과도 다르면 운영자의 변경으로 보고 계속 409다.
소유 기록 없이 이 plugin이 쓴 모양의 서버만 남았으면 떼기도 그 서버와 도구 목록의 이름을 지운다. `.env`는 건드리지 않는다. 다른 모양의 서버는 그대로 두고 `changed: false`로 답한다.
다른 플러그인의 소유 기록이 쓰는 서버 이름은 남은 서버로 보지 않는다. 소유 기록이 없는 플러그인이 그 이름으로 붙이면 설정이 새 정의와 같아도 409이고, 떼면 `changed: false`다.
떼기는 소유 기록을 맨 나중에 써서, 멈춘 뒤 다시 떼면 나머지를 마친다.
연결 확인과 관리자 반영 완료의 재설치, 재시작 대기 흐름은 [플러그인 설치](../../../docs/features/connectors/connector/flow.md) 의 "바인딩의 반영 맞추기" 가 갖는다.
**플러그인은 바인딩으로만 붙인다.** 관리 표식이나 플러그인 표식이 있고, `platform_toolsets.api_server` 목록에 Control Plane MCP 가 있고, `fos-ctx` 가 켜진 profile 이 받는다. `enabled: true` 요청은 로컬 플러그인이면 중계 정의를 쓰고 칸 값을 어디에도 복사하지 않는다. 원격 플러그인이면 `bind.relay_url` 일 때 그 Control Plane 중계 주소의 헤더 없는 정의를 쓰고 남은 사본 줄을 지우며, `bind.values` 일 때는 그 값을 profile `.env` 에 복사한다. 둘 다 서버 이름만 더한다. 다른 API 도구와 Control Plane MCP 등록은 그대로 두며, 스킬 디렉터리를 그 profile 의 `skills/` 로 복사한다. `SOUL.md` 는 읽지도 쓰지도 않는다.

대응 파일은 `isolated: false` 를 싣고 소유 기록의 모든 서버와 뗀 서버 기록 `.fos-connector-detached.json` 의 서버를 싣는다.
이미 있던 서버의 정의나 그 서버의 `.env` 값이 바뀌면 붙이기의 `restart_required` 가 참이다. v1.0.8 은 바뀐 정의를 스스로 다시 연결하지만([Hermes 계약](../../docs/contract/mcp-connectors.md)) 도는 답의 호출이 끊기지 않게 이 답은 그대로 두었다. 새 이름과 뗀 이름을 다시 붙이기, 스킬, 이름 대응만 바뀐 붙이기는 `restart_required` 가 거짓이고 `reload_pending` 이 참이다([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)).
바인딩을 떼면 `restart_required` 는 거짓이고, 바뀐 것이 있으면 `reload_pending` 이 참이다. 도구 목록에서 이름을 빼므로 다음 실행부터 막힌다. 떼기 전에 시작한 실행의 호출은 대응에 남은 서버로 판정이 막는다.
`reload_pending` 은 바뀐 것이 있고 `restart_required` 와 `plugin_updated` 가 모두 거짓일 때 참이다. `plugin_updated` 가 참이면 그것만으로 재시작을 기다린다.
중계하지 않는 원격 플러그인은 뗀 이름을 다시 붙여도 `restart_required` 가 참이다. 정의에 붙이기 표시를 넣을 자리가 없어 옛 연결이 그대로 남을 수 있다.
재시작이 필요한 까닭이 정의나 칸 값 변경, 중계하지 않는 원격 플러그인의 다시 붙이기뿐이면 붙이기는 `cycle_available: true` 도 답한다. `plugin_updated` 가 참이면 거짓이다.
**그 서버만 껐다 켜서 재시작 없이 반영할 수 있다**([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)). `bind.cycle: "off"` 를 받으면 새 정의를 소유 기록에 쓰고, 설정의 그 서버 항목에만 `enabled: false` 를 넣는다. 소유 기록의 정의는 늘 켜진 정의다. 끈 시각은 profile 의 `.fos-connector-cycle.json`(`{"<플러그인 id>": <epoch 초>}`)에 적고 답은 `cycle_off: true`, `reload_pending: false` 다.
끈 지 120초(gateway 맞추기 주기 둘) 전에 온 설치는 꺼진 채 새 정의를 쓰고 `cycle_off: true` 로 답한다. 지난 뒤의 보통 설치는 켜고 끄기 기록에서 지우며, 끈 동안 gateway 가 옛 연결을 끊었으므로 `restart_required: false`, `reload_pending: true` 로 답한다. 떼기는 꺼진 항목도 지우고 끄기 기록에서 뺀다.
설정 항목이 소유 기록과 `enabled` 만 다르고 끄기 기록에 그 플러그인이 있을 때만 이 plugin 이 끈 것으로 본다. 끄기 기록이 없으면 지금처럼 운영자가 바꾼 서버로 보고 409 다.
스킬 파일을 바꾼 붙이기는 `skills.disabled` 에서 `fos-skill-index-` 로 시작하는 항목을 빼고 새 표식 하나를 더한다. gateway 가 그 profile 의 스킬 색인을 새로 만든다. 다른 이름은 그대로 두고, 문자열이면 Hermes 가 읽는 대로 목록으로 바꿔 쓴다. 고칠 수 없는 모양이면 붙이기는 409 이고 떼기는 표식 없이 뗀다.

**연결 값은 Hermes 쪽에 두지 않는다**([사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md)).
요청 본문과 소유 기록의 `vault` 는 연결 id 이고 `^c[1-9][0-9]{0,18}$` 이다. Control Plane 의 연결 번호 앞에 `c` 를 붙인 것이다.
옛 보관 파일 디렉터리(대시보드의 HERMES_HOME 아래 `connector-vault/`)는 읽지도 세지도 지우지도 않는다. 실행 공간의 마운트에 그 디렉터리가 들어가지 않는지만 본다.

**`connector-oauth` 경로의 `outcome` 은 `ok`, `grant_revoked`, `app_rejected`, `scope_denied`, `unavailable`, `missing` 가운데 하나다.**
연결 실패, 10초 시간 초과, 5xx 는 본문과 상관없이 `unavailable` 이다. 그 밖에는 서비스 응답 본문의 `error` 낱말을 제공자 표(`connector_oauth_providers.py`)의 허락 오류와 앱 오류에 대조한다. GitHub 은 오류도 HTTP 200 본문으로 오므로 상태 코드보다 본문을 먼저 본다. 표에 없는 낱말은 `unavailable` 이다.
client secret, refresh token, access token, 서비스 응답 원문은 파일과 로그에 쓰지 않는다. refresh token 은 Control Plane 이 요청 본문으로 넘기고 바뀐 값을 응답으로 받는다.

**로컬 플러그인의 서버는 실행기(`connector_launcher.py`)로 띄운다.** 정의는 값 받기 주소를 둔 중계 정의다(아래 "실행기 정의와 옛 보관 파일").
단추 연결을 선언한 플러그인은 연결 방식과 상관없이 `@oauth=<token_env>` 인자를 두고, 실행기가 값 받기 응답의 토큰 통로 주소를 그 env 에 넣는다. 붙여 넣기 연결이면 빈 값이다.

**플러그인 표식 `.fos-connector-host` 는 사람이 만든 profile 이 바인딩 설치를 받는다는 표시다.**
운영자가 그 profile 에 두고 plugin 은 쓰지 않는다. 표식만 있는 profile 은 바인딩 설치와 떼기, 상태 조회, probe, 바인딩 항목의 실행만 받는다. 소유 기록에 없는 플러그인의 떼기도 바인딩 떼기로 받아 `changed: false` 로 답한다. 플러그인 칸 key 의 `PUT /api/env` 는 다른 profile 과 같이 400 이다. 바인딩의 env 는 설치와 떼기가 쓰고 지운다.

설치와 제거는 Hermes 등록 이름과 원래 도구 이름의 대응을 그 profile 의 `.fos-connector-tools.json` 에 다시 쓴다. 설치는 금융·구매 도구와 `control_plane_only: true` 인 도구를 서버 정의의 `tools.exclude` 에 넣고, profile 의 `fos-ctx` 를 묶음 버전으로 맞춘 뒤 파일이 바뀌었는지를 `plugin_updated` 로 답한다.

최종 구매 승인을 지원하는 플러그인은 `execution_guard.purchase_prepare_tool` 에 Control Plane 전용 읽기 도구를 선언한다. 기존 준비 경로가 상품 탭 시작, 주문서 읽기, 결제 결과 읽기를 구분해서 호출한다. `execution_guard.kinds` 가 `PAYMENT` 인 결제 도구도 Control Plane 전용이다. 준비 경로에서는 실행하지 않고, 승인 ticket 과 같은 실행 원문이 있는 호출만 받는다.

`GET /api/connectors` 는 `policy_hook` 을 함께 낸다. `fos-ctx` 가 켜져 있고 묶음의 판과 같고 대응 파일의 모양(서버 목록, `connector`, `prefix`)이 지금 manifest 로 계산한 것과 맞을 때만 참이다. 계산한 대응에 서버가 없으면(연결이 하나도 없으면) 대응 파일이 없어도 참이다. 설정에 대응에 없는 플러그인 서버가 남아 있으면 대응 파일이 있어도 거짓이다. 서버 정의의 `tools.exclude` 와 대응 파일의 서버별 `tools` 가 어긋나면 그 플러그인 항목만 `configured` 가 거짓이며, 조건은 [플러그인 도구 정책](../../../docs/features/connectors/connector-policy/flow.md) 의 "hook 이 켜져 있는지" 가 갖는다.

**한 배포 동안 옛 소유 기록의 필드 모양·운영자 env 표현을 받는다**([ADR-041](../../../docs/adr/ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md)). 바인딩은 위 재설치 경로로 새 정의를 적용한다.

- 옛 기록은 운영자 env 를 `${이름}` 참조로 갖고 MCP 서버 이름 칸이 없다. 운영자 env 는 그 참조와 지금의 직접 값을 같다고 본다. 다음 설치 요청이 기록을 새 모양으로 다시 쓴다

**토큰으로 부른 `PUT /api/config` 는 본문을 검사한 뒤 Hermes 처리기에 넘긴다.**
최상위에는 `profile` 과 `config` 를 두고, `sandbox_owner` 를 더할 수 있다. 형식은 `^[a-z][a-z0-9-]{0,63}$` 이다.
`terminal`, `file`, `code_execution`, `vision`, `image_gen`, `video_gen` 을 켜면 `sandbox_owner` 가 필수다.
정책이 적용되지 않는 profile 에서 이 도구를 켜는 저장은 local 로 두지 않고 409 `sandbox_unavailable`, `reason: unlisted` 로 거절한다. local 셸은 Hermes 프로세스의 사용자로 돌아 다른 profile 의 `.env`, 플러그인 값 파일, 다른 사용자의 첨부에 닿는다([ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)).
`terminal:` 은 plugin 이 직접 쓰므로 본문의 `config` 에 두지 않는다.
`config` 에는 `platform_toolsets.api_server` 와 `skills.external_dirs` 가운데 하나나 둘을 둔다.

도구 목록은 이렇게 본다.

- `agent` 키는 받지 않는다. `agent.disabled_toolsets` 는 아래 「켠 API 도구는 `disabled_toolsets` 에서 뺀다」 대로 plugin 이 고친다
- 목록의 이름은 Hermes toolset 또는 그 profile 에 등록된 MCP 서버여야 한다
- `api_server` 에는 `memory` 를 넣지 않고 Control Plane MCP `fos-assistant` 를 남긴다
- Control Plane MCP 가 아직 등록되지 않은 profile 은 그 이름과 알려진 내장 toolset 을 함께 넣는다
- Hermes 가 계산한 실제 API 도구에 요청 목록 밖의 이름이 있으면 저장하지 않는다
- 다른 platform 의 계산 결과가 바뀌어도 저장하지 않는다
- 위 두 거절은 요청이 아니라 profile 설정 때문이다. 400 본문에 `code: profile_config_conflict` 를 넣는다. Control Plane 은 이 값을 보면 기다리던 기본 도구를 다시 시도하지 않는다
- 목록에 `terminal`, `file`, `code_execution`, `vision`, `image_gen`, `video_gen` 가운데 하나라도 있으면 `FOS_ASSISTANT_SANDBOX` 를 검사한다. 값이 없거나 틀리면 409 와 본문 `code: sandbox_unavailable` 이다. 정책이 적용되는 profile 만 `terminal:` 전체를 docker 설정으로 다시 쓰고 `approvals.mode` 를 `off` 로, `approvals.unattended_mode` 를 `approve` 로 둔다. 정책이 적용되지 않는 profile 은 409 와 `reason: unlisted` 다

#### 이미지 서비스

`image_gen` toolset 만 켜면 Hermes 가 `image_generate` 를 모델에 보이지 않는다. profile 설정에 이미지 서비스(`image_gen.provider`)가 있어야 한다([`sandbox.md`](../../docs/contract/sandbox.md#image_generate-의-결과와-그림-파일) 의 "`image_generate` 의 결과와 그림 파일").
Control Plane 은 `image_gen` 이 든 도구 저장에 `ensure_image_service: true` 를 넣어 보낸다(fos-assistant [그림 만들기의 정한 규칙](../../../docs/features/chat/generated-image/README.md#정한-규칙)).

- 참이면 `api_server` 목록에 `image_gen` 이 있어야 한다. 없거나 도구 목록 없이 오면 400 이다. 참 거짓 값이 아니어도 400 이다
- 저장된 `image_gen.provider` 가 비었을 때만 `IMAGE_SERVICE_PROVIDER`(`image_service.py`)를 넣는다. 이미 있는 서비스와 `image_gen` 의 다른 키는 덮어쓰지 않는다
- `image_gen` 이 객체가 아니면 덮어쓰지 않고 500 으로 답한다. 도구도 켜지지 않는다
- 실행 공간 판정이 먼저다. 정책이 적용되지 않는 profile 은 409 이고 서비스도 쓰지 않는다
- 서비스는 plugin 이 Hermes 처리기보다 먼저 쓰고, 처리기가 실패하면 원래 바이트로 되돌린다
- 칸이 없는 요청은 지금처럼 toolset 만 쓴다. 이 칸을 모르는 옛 plugin 은 본문을 400 으로 거절하므로 이 plugin 을 Control Plane 보다 먼저 배포한다

올린 스킬 경로는 이렇게 본다. 루트는 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_SKILL_AGENT_ROOT` 다.

- `skills` 에는 `external_dirs` 만 둔다. `create_dir` 같은 다른 키는 모델이 스킬을 쓰는 자리를 바꾸므로 400 이다
- 목록은 경로 0개나 1개다. 0개는 게시를 거둔다
- 경로는 정확히 `<루트>/<profile>/<버전>` 이다. `~`, `$`, 역슬래시, 빈 조각, `.`, `..` 는 400 이다
- 버전 디렉터리가 있어야 한다. Hermes 는 없는 디렉터리를 오류 없이 건너뛰어 올린 스킬이 말없이 사라진다
- 경로와 그 아래 어디에도 심볼릭 링크가 없어야 한다. `skill_view` 가 파일을 그대로 읽어, 링크가 다른 profile 의 `.env` 를 가리키면 그 토큰이 모델에게 간다
- 경로 0개가 아니면 계산한 API 도구에 `skills` 가 있어야 한다. 같은 요청에서 켜도 된다
- 이미 저장된 `external_dirs` 에 그 profile 의 루트 밖 경로가 있으면 409 다. 목록을 통째로 바꾸면 운영자가 넣은 경로가 지워진다

경로 검사는 profile 설정을 읽기 전에 돈다. 운영 검사가 없는 profile 이름으로 거절 분기를 본다.

**켠 API 도구는 `disabled_toolsets` 에서 뺀다.**
Hermes 는 허용 목록을 계산한 뒤 `agent.disabled_toolsets` 를 마지막에 빼므로, 설정 틀이 막아 둔 `code_execution` 을 목록에 넣어도 API 실행에서 빠진다.
그래서 요청 목록에 있는 이름이 `disabled_toolsets` 에 있으면 plugin 이 그 이름을 거기서 뺀다. API 경로의 도구는 `api_server` 목록 하나가 정한다.

- `disabled_toolsets` 는 모든 platform 에 걸린다. 계산 결과가 바뀌는 platform 은 지금 계산 결과를 명시 목록으로 먼저 고정한다. 목록이 없어 기본 toolset 을 쓰는 platform 과, `[hermes-discord]` 처럼 platform 묶음 이름만 적은 platform 이 여기 든다. 묶음은 푼 도구가 바뀌므로 목록이 없는 것과 같게 본다
- 푸는 이름(예: `code_execution`)을 운영자가 목록에 직접 적은 platform 에 그 도구가 열리게 되면 고정하지 않는다. 위의 다른 platform 검사가 거절하고 운영자가 그 목록을 먼저 고친다
- 요청 목록에 없는 이름은 그대로 둔다. 도구를 끌 때 다시 넣지 않는다. API 는 허용 목록이 막는다
- `memory` 는 요청 목록에 들어올 수 없으므로 `disabled_toolsets` 에 남는다

**상품 페이지 toolset(`fos-product-page`)은 웹 검색(`web`)과 함께만 켠다.**
API 목록을 쓸 때마다 `known_plugin_toolsets.api_server` 에 이 이름을 적어, 목록에 없으면 꺼지게 한다. 요청 목록의 이 이름은 `web` 에 맞춰 넣거나 빼고, 그 목록으로 검사한다.
Hermes 처리기는 본문 목록을 그대로 쓰므로, 보정한 목록이 다르면 처리기가 성공한 뒤 경로가 파일의 목록을 보정한 목록으로 바꾼다. 새 이름을 모르는 이전 Control Plane 이 `web` 만 보내도 상품 페이지가 함께 켜진다.
기동 때 `_migrate_product_page_toolset` 이 이미 있는 profile 의 기록을 채우고, 목록의 이 이름을 Hermes 가 최종 계산한 웹 검색 권한(`agent.disabled_toolsets` 포함)에 맞춘다. 까닭은 [Hermes 계약](../../docs/contract/settings-api.md#plugin-toolset-이름)의 "plugin toolset 이름" 이 갖는다.

**대화 뒤의 되돌아보기는 모든 profile 에서 끈다.**
기동 때 `_migrate_background_review` 가 이미 있는 profile 의 `auxiliary.background_review.enabled` 를 `false` 로 적는다. 새 profile 은 틀이 끈다. 까닭은 [Hermes 계약](../../docs/contract/settings-api.md#대화-뒤의-되돌아보기)의 "대화 뒤의 되돌아보기" 가 갖는다.

Hermes 처리기의 병합은 본문의 키만 쓰므로, plugin 이 검사를 마친 설정 전체를 처리기보다 먼저 쓴다.
검사한 뒤 파일이 바뀌었으면 쓰지 않고 409 를 돌려준다. 처리기가 실패하면 파일이 plugin 이 쓴 그대로일 때만 원래 바이트로 되돌린다.
Control Plane 은 사용자 소유권과 도구 등급을 판정한다. plugin 은 도구 등급을 판정하지 않는다.

**`GET /api/skills` 는 query 에 `profile` 하나만 받는다.** 없으면 대시보드 자기 profile 의 스킬이 읽히기 때문이다.
**`PUT /api/skills/toggle` 은 본문 `{profile, name, enabled}` 만 받는다.** 켜고 끄기는 Hermes 의 전역 `skills.disabled` 를 바꾼다.

### 올린 스킬의 이름은 다른 스킬 경로와 겹치지 않아야 한다

Hermes v1.0.8 은 스킬 이름 하나를 아래 경로에서 찾고, 위의 것이 먼저다. 파일은 이미지의 `/opt/hermes` 기준이다.

| 순서 | 경로 | 보는 호출 |
| --- | --- | --- |
| 1 | `skills.trusted_project_dirs` 로 신뢰한 저장소의 `.hermes/skills`, `.agents/skills`. 작업 디렉터리가 그 저장소일 때만 | 모두 |
| 2 | profile 의 `skills/`. bundled 스킬도 동기화로 여기 들어온다 | 모두 |
| 3 | `skills.create_dir` | 모두 |
| 4 | `skills.external_dirs`. 올린 스킬이 여기 있다 | 모두 |

경로 목록은 `agent/skill_utils.py` 의 `get_skill_search_roots` 하나가 만든다.
올린 경로 밖에 같은 이름이 있으면 올린 스킬이 실행되지 않는다. 일회용 컨테이너에서 확인했다.

- 시스템 프롬프트의 스킬 색인, `skills_list`, 슬래시 명령은 위 경로의 스킬을 고른다.
  `agent/prompt_builder.py` `build_skills_system_prompt`, `tools/skills_tool.py` `find_all_skills`, `agent/skill_commands.py` `scan_skill_commands` 다
- `skill_view(이름)` 도 위 순서로 앞의 것을 읽고, 오류 없이 넘어간다. 같은 순서 안에 서로 다른 스킬이 둘 이상일 때만 거절한다. `tools/skills_tool.py` `locate_skill` 이다.
  후보는 디렉터리 이름과 frontmatter `name` 가운데 어느 쪽이 같아도 모인다

plugin 스킬은 `plugin:이름` 으로만 불려 겹치지 않는다.

**새 이미지의 bundled 스킬은 올린 스킬을 가리지 않는다.**
`tools/skills_sync.py` `sync_skills` 는 `external_dirs` 에 같은 이름이 있으면 profile 로 복사하지 않고,
전에 복사한 것이 새 이미지의 원본과 바이트까지 같을 때만 지운다.
가리는 것은 사람이 둔 로컬 스킬, 고쳤거나 이전 판인 bundled 복사본, hub 로 설치한 스킬, `create_dir` 과 신뢰한 저장소다.

운영 저장소의 스킬 이름 충돌 검사 스크립트가 profile 마다 이것을 본다.
판정은 `skill_view` 가 후보를 모으는 `_collect_skill_candidates` 를 부르고, 위 표의 경로를 모두 넘긴다.
올린 스킬이 있는 profile 은 설정의 스킬 경로가 절대 경로이고 실제로 있어야 판정한다. 아니면 판정하지 못함으로 실패한다.
정기 live 검사와 업그레이드 검사가 부르고, 업그레이드 전에는 새 이미지로 부른다.
순서는 운영 저장소의 운영 절차 문서가 소유한다.

**여기 없는 것은 맞는 토큰으로도 열리지 않는다.**
`GET /api/config` 와 이름을 바꾸는 `PATCH`, 스킬을 만들고 고치는 `POST /api/skills`, `PUT /api/skills/content` 가 여기 해당한다.
`DELETE /api/env` 도 열지 않는다. 플러그인 칸 값은 profile `.env` 에 쓰지 않는다.

## 도구 상세 설명과 요약

schema 2 `tools.<이름>.description`과 `tools.<이름>.summary`를 선택 평문으로 받는다. 설명은 `tool_descriptions`, 요약은 `tool_summaries`에 정책 dict와 분리하여 보관하고 카탈로그 응답에만 합친다. 불량 설명의 fallback과 전체 manifest SHA, 옛 엄격 reader와의 호환 순서는 [플러그인 도구 정책](../../../docs/features/connectors/connector-policy/flow.md)의 "표시 메타데이터와 보호 해시"를 따른다. 표시 계약은 [플러그인 연결](../../../docs/features/connectors/connector/flow.md)의 "도구 이름과 요약"이 갖는다.

## 실행기 정의와 옛 보관 파일

로컬 플러그인의 서버는 값 없는 중계 정의로 뜨고, 실행기가 도구 호출의 값 표식으로 Control Plane 에서 값을 받는다.
정의의 모양과 실행기의 동작, 그 까닭은 [사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "실행기", "실행기 정의" 가 갖는다.
이 절은 plugin 이 지키는 계약만 적는다. 보관 파일을 암호화하던 옛 설계는 git 이력의 이 파일(사용자 비밀값 보관 PR3c 전)에 있다.

### 값 받기 요청

중계 동작의 실행기가 `POST <값 받기 주소>` 로 보낸다. 제한 시간 5초, 한 번, redirect 와 프록시를 따르지 않는다.

| 쪽 | 모양 |
| --- | --- |
| 요청 본문 | `{"ticket": <표식>, "connection": "c<연결 번호>", "connector": <플러그인 id>}` |
| 200 응답 | `{"values": {<칸 key>: <문자열>}, "oauth_token_url": <http(s) 주소> \| null}`. 칸 대응에 없는 key 는 버린다 |
| 거절 응답 | `{"error": <까닭 낱말>}`. 낱말이 `[a-z_]` 40자 이하가 아니면 `http_<상태>` 로 읽는다 |

실패하면 그 호출에만 `isError: true` 결과로 `connector-launcher: 연결 값을 받지 못했다(<까닭>).` 와 다음 방법 한 줄을 답한다. 표식이 없으면 `ticket_missing`, 닿지 못하면 `unreachable`, 응답 모양이 틀리면 `invalid_response`, 다시 띄우기 전 진행 중 요청이 30초 안에 끝나지 않으면 `busy` 다.

### 정의 비교

- **실행기 정의를 알아보는 규칙**은 args 가 `-I`, 파일 이름이 `connector_launcher.py` 인 경로, 연결 id, 플러그인 id 로 시작하고 `--` 와 그 뒤의 command 가 있는 것이다(`_launcher_parts`). 정의 env 에 `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이 있으면 중계 정의다
- **`_server_matches` 는 실행기 정의를 옛 모양으로 펼쳐 지금 규칙으로 비교한다.** 펼친 모양(`_launcher_inner`)은 command 가 실제 command, args 가 실제 args, env 가 `FOS_ASSISTANT_CONNECTOR_` 로 시작하는 이름을 뺀 env 에 칸 env 를 `${이름}` 으로 더한 것이다
- 실행기 칸은 따로 본다(`_launcher_current`). 중계 정의이고, python 과 실행기 경로가 지금 대시보드의 값과 같고, 칸 대응이 지금 manifest 의 칸 key 와 env 이름과 같고, 칸 env 와 통로 env 가 빈 값이고, 값 받기 주소 말고 실행기 앞머리의 env 가 없어야 한다. 옛 보관 파일 정의는 맞지 않음으로 본다. 상태 조회가 `configured: false` 로 답하고 Control Plane 의 연결 확인이 다시 설치해 중계 정의를 쓴다
- 옛 정의(`${이름}` 참조)와 사본 정의 원격 바인딩은 지금 규칙 그대로 맞다고 본다
- `_connector_state` 의 모양 검사는 실행기 정의의 연결 id 가 기록의 `vault` 와 같은지도 본다
- `_entry_manifest_mismatches`, `_bind_entry_env`, `_entry_field_env` 는 펼친 모양으로 본다. 그래서 떼기는 실행기 정의를 지우고, `.env` 에 남은 그 칸 줄(옛 사본)도 지운다

### 바인딩 설치와 실행 밖 호출의 값

- 로컬 플러그인은 `bind.values_url` 이 있어야 설치한다. 중계 정의를 쓰고 `.env` 에서 이 플러그인의 칸 줄을 지운다. 값을 바꿔도 정의가 그대로라 재설치와 재시작 대기가 없다
- python 경로(`sys.executable`)가 비었거나 절대 경로가 아니면 설치를 거절한다(503)
- 실행 밖 호출(`call`, `tools`, `events`, `send-file`, `execute`, `prepare`, 스냅샷)의 칸 값은 Control Plane 이 요청 본문 `values` 로 넣는다(`_request_field_env`). 본문에 `values` 가 없으면 정의가 무엇이든 거절한다. profile `.env` 에서 값을 찾지 않는다

| 자리 | 쓰는 곳 | 값을 읽지 못하면 |
| --- | --- | --- |
| 직접 실행 | `connector_run.py` 의 execute 와 prepare | `profile` 단계 실패(`unavailable`) |
| 실행 가드 scope 검사 | `connector_prepare.py`. 본문의 값만 본다 | `scope` 단계 거절 |
| 스냅샷 | `connector_snapshot.py` | 503 |

### `PUT /api/env`

칸 env 이름(카탈로그 플러그인의 `fields[].env`)을 400 으로 거절한다. Control Plane 은 이 경로로 칸 값을 쓰지 않는다. 기본 key 셋만 쓴다(`HermesProfileProvisioner`). 운영자 env 를 포함해 다른 key 도 400 이다. env 줄 하나를 지우는 경로는 없다.

### 기동 때 하는 일

플러그인이 `retired_owner_browser_env` 로 폐기한 중계 변수를 선언하면 기존 중계 바인딩에서 그 키를 뺀다. 설정이 소유 기록과 같고, 그 키를 빼면 지금 실행 정의와 맞는 바인딩만 정리한다. 같은 연결 id 와 값 받기 주소를 쓰고 현재 도구의 이름 대응을 다시 만든다. 기동 로그에는 정리한 건수를 남긴다.

`register` 가 경로를 감싸기 전에 바인딩 정의를 한 번 맞춘다. 예외로 감싸 멈춰도 기동은 이어서 한다.

바인딩 설치(`_connector_bind_config`)를 다시 돌리지 않고 그 서버 정의, 소유 기록의 그 항목, 이름 대응, `.env` 의 그 칸 줄만 바꾼다. 원격 바인딩은 건너뛰고 센다. 지금 경로의 중계 정의는 남은 사본 줄만 지운다. 실행기 경로가 바뀐 중계 정의는 같은 값 받기 주소의 중계 정의로 다시 쓴다. 중계 정의가 아닌 로컬 정의는 고치지 않고 센다. 값이 없어 호출이 실패하므로 다시 연결해야 한다. 끝나면 다시 쓴 중계 정의, 그대로 둔 중계 정의, 맞추지 못한 정의, 원격, 읽지 못한 소유 기록의 수를 한 줄로 남긴다. 다시 쓴 것이 있으면 "gateway 재시작이 필요하다" 를 warning 으로 남긴다
