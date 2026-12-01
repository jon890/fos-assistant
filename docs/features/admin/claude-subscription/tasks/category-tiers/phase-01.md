# Phase 01. provider 선언 파일과 대시보드 plugin 의 선언 조회 경로

**Execution profile**: standard

## 목표

이 저장소에 provider 선언 `claude-subscription` 을 두고, 대시보드 plugin 이 `GET /api/model-providers` 로 선언 목록과 `installable` 을 낸다. Control Plane 이 개인 구독 범주를 켤 수 있는지 판단할 근거다.

**범위 외**: 토큰 쓰기, 지우기, `image-check` 경로(PR4). 선언의 `pluginSettings` 와 `failures` 의 실제 값(PR4, PR5 가 고정 플러그인과 실측으로 채운다).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 「provider 선언」, `hermes/plugins/dashboard-profile-api/README.md` 의 「dashboard-profile-api 가 여는 것」

- 토큰 경로의 모양은 `routes.py` 의 `MODEL_DEFAULTS_RE` 분기(`token_auth_middleware` 안)를 따른다. 토큰 주체 확인 → `asyncio.to_thread` 로 응답 함수 호출.
- 묶음은 `hermes/bundle.sh` 가 만든다. 선언 폴더를 묶음의 `model-providers/` 로 복사해야 plugin 이 읽는다.
- 플러그인 폴더의 고정 원본은 운영이 둔다. plugin 은 env `FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT`(절대 경로) 아래 `<plugin>/` 디렉터리가 있으면 `installable: true` 로 본다. env 가 없거나 절대 경로가 아니면 모두 거짓이다. 운영 경로 값은 이 저장소에 적지 않는다.
- 테스트는 `hermes/tests/dashboard_profile_api_support.py` 의 `ProfileApiRouteTest` 와 `self.request(path, method, token=...)` 를 쓴다.

## 의도 메모

- 선언을 plugin 폴더가 아니라 `hermes/model-providers/` 에 두는 것은 설계 DECISION1 이다. 사용자 플러그인 카탈로그(`assistant.json`)와 섞지 않는다.
- 잘못된 선언 파일 하나는 경고만 남기고 목록에서 뺀다. 목록 전체를 실패시키면 다른 선언까지 못 쓴다.
- `hermesProvider`, `plugin`, 모델 id, `credential.env` 값은 이번 PR 에서 정한 값이고 PR4 가 고정 provider 플러그인 버전으로 확인해 고친다. 그때 Control Plane 은 선언만 읽으므로 코드가 바뀌지 않는다.

## 작업 항목

### 1. `hermes/model-providers/claude-subscription/provider.json` 신규

설계 「provider 선언」 표의 칸을 모두 둔다.

- `id: "claude-subscription"`, `version: 1`, `categoryName: "Claude"`, `providerLabel: "Claude 구독"`
- `hermesProvider: "claude-subscription"`, `plugin: "claude-subscription"`
- `credential: {env: "CLAUDE_CODE_OAUTH_TOKEN", pattern: "^sk-ant-oat01-[A-Za-z0-9_-]{20,}$", lifetimeDays: 365, noticeBeforeDays: 30}`
- `pluginSettings: {}`, `failures: []`(뒤 PR 이 채운다)
- `models`: `[{id: "haiku", label: "Haiku", efforts: ["low","medium","high"]}, {id: "sonnet", label: "Sonnet", efforts: ["low","medium","high","max"]}, {id: "opus", label: "Opus", efforts: ["low","medium","high","max"]}]`. 강도는 `ModelChoice.REASONING_EFFORTS` 의 부분집합이어야 한다
- `pricing: {provider: "anthropic", stripSuffixes: ["[1m]"]}`, `tokenReaders: ["anthropic"]`

### 2. `hermes/plugins/dashboard-profile-api/model_providers.py` 신규

- `DECLARATION_ROOT = Path(__file__).resolve().parent / "model-providers"`, `PLUGIN_ROOT_ENV = "FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT"`
- `_load_declarations(root) -> list[dict]`: `root/*/provider.json` 을 이름 순으로 읽고 `_valid_declaration` 이 참인 것만 낸다. 폴더 이름과 `id` 가 다르면 뺀다. JSON 오류나 형식 오류는 `logger.warning` 하나(파일 이름만)
- `_valid_declaration(value) -> bool`: `id` 는 `^[a-z][a-z0-9-]{0,63}$`, 문자열 칸(`categoryName`, `providerLabel`, `hermesProvider`, `plugin`) 비지 않음, `plugin` 은 `^[a-z0-9][a-z0-9_-]*$`, `credential.env` 는 `^[A-Z][A-Z0-9_]*$`, `credential.pattern` 은 `re.compile` 가능, `models` 는 비지 않은 목록이고 각 항목에 `id`, `label`, 비지 않은 `efforts`(`low`, `medium`, `high`, `xhigh`, `max` 안), `tokenReaders` 는 문자열 목록, `pluginSettings` 는 object, `failures` 는 목록, `pricing.provider` 문자열
- `_model_providers_response()`: `{"providers": [<선언 그대로> + {"installable": bool}]}` 을 200 으로 낸다. `installable` 은 위 env 의 `<root>/<plugin>` 이 디렉터리인가

### 3. `hermes/plugins/dashboard-profile-api/routes.py` 수정

이 파일은 399줄이고 hermes `.py` 상한이 400 이다(`scripts/checks/check-file-length.mjs`). 줄을 늘리지 않게 한다.

- `token_auth_middleware` 안의 「토큰 주체 확인」 세 줄 반복을 도우미 `_service_token(request)` 하나로 묶는다(동작 그대로)
- `READ_ONLY_ROUTES = {GATEWAY_PATH: _gateway_response, "/api/model-providers": _model_providers_response}` 를 두고 지금 `GATEWAY_PATH` 분기를 이 표를 보는 분기 하나로 바꾼다. `GET` 이 아니면 지금처럼 흘려보낸다

### 4. `hermes/plugins/dashboard-profile-api/__init__.py` 수정

기동 로그의 `opened` 에 `/api/model-providers` 를 더한다. 이 파일은 400줄이므로 지금 `model-defaults` 줄과 한 줄(`opened.update({...})`)로 합친다.

### 5. `hermes/bundle.sh` 수정

`hermes/model-providers/` 가 있으면 `$OUT/model-providers/` 로 통째 복사한다(`cp -R`). 머리 주석의 묶음 모양에 `model-providers/<id>/provider.json` 줄을 더한다.

### 6. `hermes/tests/hermes_contract.py` 수정

`OWN_ROUTES` 에 `("GET", "/api/model-providers")` 를 더한다.

### 7. `hermes/plugins/dashboard-profile-api/README.md` 수정

「dashboard-profile-api 가 여는 것」 표에 `GET /api/model-providers` 행(쓰임, 응답 `{providers: [{...선언, installable}]}`, 401)을 더하고, 선언 자리와 `FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT` 의 뜻을 한 문단으로 적는다.

### 7-1. `hermes/README.md` 수정

「운영 값」 표에 `FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT` 행을 더한다(rule-67).

### 8. 이 phase 를 검증하는 `hermes/tests/test_dashboard_profile_api_model_providers.py` 신규

- 토큰 없이(쿠키만, 잘못된 토큰) 401
- 임시 선언 root 에 올바른 선언 하나, `id` 와 폴더 이름이 다른 것 하나, 깨진 JSON 하나를 두면 올바른 것 하나만 나온다(`model_providers.DECLARATION_ROOT` 를 바꿔 끼운다)
- env 의 root 에 그 `plugin` 폴더가 있으면 `installable` 참, 없거나 env 가 없으면 거짓
- 저장소의 `hermes/model-providers/claude-subscription/provider.json` 이 `_valid_declaration` 을 통과한다

### 9. `hermes/tests/test_bundle.py` 수정

묶음에 `model-providers/claude-subscription/provider.json` 이 있는지 `test_bundle_has_plugin_filled_template_and_profile_plugins` 에서 본다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_dashboard_profile_api_model_providers.py'
python3 -m unittest discover -s hermes/tests -p 'test_bundle.py'
python3 -m unittest discover -s hermes/tests -p 'test_dashboard_profile_api_*.py'
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/model-providers/claude-subscription/provider.json` | 신규 |
| `hermes/plugins/dashboard-profile-api/model_providers.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/routes.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/__init__.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/README.md` | 수정 |
| `hermes/bundle.sh` | 수정 |
| `hermes/tests/hermes_contract.py` | 수정 |
| `hermes/tests/test_dashboard_profile_api_model_providers.py` | 신규 |
| `hermes/tests/test_bundle.py` | 수정 |
