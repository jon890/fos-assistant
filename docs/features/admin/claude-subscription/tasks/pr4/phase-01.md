# Phase 01. 대시보드 plugin 의 토큰 쓰기와 지우기 경로

**Execution profile**: standard

## 목표

Control Plane 이 profile 에 개인 구독 토큰과 provider 플러그인, 그 설정을 한 번에 쓰고 지울 수 있게 대시보드 plugin 에 `PUT`, `DELETE /api/model-provider-credentials` 를 연다.

**범위 외**: `POST /api/model-provider-credentials/image-check` 와 그것을 부르는 실행 전 확인(뒤 PR), 실측 검사.

## 컨텍스트

**요구사항**: REQ4, REQ11, REQ19

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "provider 선언", "토큰 반영", "보조 호출과 하위 에이전트" 의 사진 입력과 토큰 쓰기 줄.

- 선언은 `hermes/model-providers/claude-subscription/provider.json` 이고 `model_providers.py` 의 `_load_declarations` 가 읽는다.
- 고정 provider 플러그인은 NousResearch/hermes-official-plugins 의 `claude-subscription-directsdk` 다. 그 `plugin.yaml` 의 이름(Hermes provider 이름)은 `claude-subscription-directsdk-experimental` 이고, 설정은 profile `config.yaml` 의 `plugins.entries.<provider 이름>.settings.<key>` 에서 매 호출 읽는다. 쓰는 key 는 `extra_usage`(`stop`), `extra_usage_reserve_percent`(문자열 `95`), `claude_config_dir`(profile 아래 로그인 폴더)다. 토큰 env 는 `CLAUDE_CODE_OAUTH_TOKEN` 하나만 받는다.
- Hermes v0.23.5 는 `$HERMES_HOME/plugins/model-providers/<이름>/` 을 짧은 주기로 다시 훑어 provider 플러그인을 적재한다(`providers/__init__.py` 의 `_scan_home_layer`). gateway 를 다시 띄우지 않는다.
- 사진 판정 함수는 `agent/image_routing.py` 의 `decide_image_input_mode(provider, model, cfg)` 와 `_lookup_supports_vision(provider, model, cfg)` 다. 쓸 설정 dict 를 넘겨 판정한다.
- 경로 등록과 토큰 검사는 `routes.py` 의 `token_auth_middleware` 패턴(`VAULT_ROUTES` 처럼 `_service_token` 확인 뒤 `PROFILE_WRITE_LOCK` 안에서 처리)을 따른다. env 줄은 `common.py` 의 `_env_line`, `_env_line_key`, `_env_value`, `_atomic_private_write` 를 쓴다. 설정 쓰기는 `toolconfig.py` 의 yaml 읽기와 쓰기를 따른다.

## 의도 메모

- `PUT /api/env` 의 허용 key 는 넓히지 않는다(설계 DECISION3).
- `claude_config_dir` 의 값은 선언에 `{profileHome}` 자리로 두고 plugin 이 그 profile 디렉터리로 바꾼다. profile 마다 다른 값이라 선언에 고정할 수 없다.
- 값은 로그, 답, 예외 메시지에 남기지 않는다. `revision` 표식은 비밀이 아닌 번호만 profile 의 `.fos-model-provider-<선언 id>.revision` 파일에 둔다.

## 작업 항목

### 1. `hermes/model-providers/claude-subscription/provider.json`

`hermesProvider` 를 `claude-subscription-directsdk-experimental`, `plugin` 을 `claude-subscription-directsdk` 로 고치고 `pluginSettings` 에 위 세 key 를 넣는다.

### 2. `hermes/plugins/dashboard-profile-api/model_provider_credentials.py` (신규)

- `PUT` 본문 `{profile, provider, value, revision}` 만 받는다. provider 는 선언 id, value 는 선언 정규식에 맞는 한 줄, revision 은 `^[A-Za-z0-9-]{1,64}$`.
- 관리 표식이 없는 profile 은 401, 없는 profile 은 404, provider 플러그인 원본(`FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT/<plugin>`)이 없으면 409.
- profile `config.yaml` 의 `model.provider` 가 선언 `tokenReaders` 에 있으면 `{changed:false, refused:true, reason:"PROVIDER_READS_TOKEN"}`.
- 쓸 설정(플러그인 설정, 선언 모델마다 `providers.<hermesProvider>.models.<모델>.supports_vision: true`)으로 두 사진 판정을 불러, 어느 모델이든 `native` 와 참이 아니면 `IMAGE_NOT_NATIVE` 로 거절한다. 판정 함수를 import 하지 못하면 거절한다.
- 거절이 아니면 플러그인 폴더 복사, 설정, env 줄, revision 표식을 쓴다. 넷이 모두 이미 같으면 쓰지 않고 `changed:false`.
- `DELETE` 본문 `{profile, provider}`. env 줄, 플러그인 설정과 모델별 `supports_vision`, 플러그인 폴더, 표식을 지운다. 없는 것은 건너뛰고 없는 profile 도 성공이다.

### 3. `routes.py`, `README.md`, `hermes/tests/hermes_contract.py`

경로 등록, README 의 "dashboard-profile-api 가 여는 것" 표, 계약 표에 `agent` 패키지와 두 판정 함수를 더한다.

### 4. `hermes/tests/test_dashboard_profile_api_model_provider_credentials.py` (신규)

토큰 없음 401, 관리 표식 없음 401, 형식 거절, 쓰기 뒤 env, 설정, 폴더, 표식이 생김, 같은 값이면 `changed:false`, revision 이 바뀌면 다시 씀, `PROVIDER_READS_TOKEN`, `IMAGE_NOT_NATIVE`(보조 vision 지정, `image_input_mode: text`), 지우기 뒤 모두 사라지고 다른 env 줄과 설정은 남음, 답과 로그에 값이 없음.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_dashboard_profile_api_model_provider*.py'
python3 -m unittest discover -s hermes/tests -p 'test_hermes_contract*.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/model-providers/claude-subscription/provider.json` | 수정 |
| `hermes/plugins/dashboard-profile-api/model_provider_credentials.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/routes.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/tests/hermes_contract.py` | 수정 |
| `hermes/tests/test_dashboard_profile_api_model_provider_credentials.py` | 신규 |
