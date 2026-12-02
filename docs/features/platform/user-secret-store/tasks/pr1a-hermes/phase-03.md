# Phase 03. fos-ctx 의 값 표식 넣기와 Hermes 계약 검사

**Execution profile**: standard

## 목표

fos-ctx 가 판정 허용 답의 `credential` 을 이름 대응에 `credential: true` 인 서버의 호출 인자 `_fos_credential` 로 넣고, 그 밖에는 모델이 보낸 같은 인자를 `null` 로 덮는다. 이 길이 기대는 Hermes 동작을 계약 검사로 지킨다.

**범위 외**: Control Plane 이 `credential` 을 발급하는 것(PR1b).

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/platform/user-secret-store/design.md` 의 "값 표식", "Hermes 에 기대는 것"

- 판정 호출은 `hermes/plugins/fos-ctx/connector_policy.py` 의 `connector_policy` 다. 허용이면 `_payment_args(args, answer.get("payment_context"))` 로 결제 맥락 `_fos_payment` 를 넣는다. 같은 자리에서 `_fos_credential` 을 더한다.
- 이름 대응 서버는 `_connector_server(tool_name, servers)` 가 고른다. `read_tool_map` 은 서버의 다른 키를 막지 않는다. `credential` 은 `True` 일 때만 참으로 읽는다.
- Hermes v0.23.5 에서 확인한 동작: `pre_tool_call` 의 `modify` 는 `hermes_cli/plugins.py` 에서 `{**args, **partial}` 로 합쳐진다(`PRE_TOOL_CALL_MODIFY`). `model_tools.py` 의 `handle_function_call` 은 `_pre_dispatch_guards`(hook)를 `_execute_tool` 보다 먼저 부르고, `tool_call` 중계는 실제 도구로 `skip_pre_tool_call_hook=False` 로 다시 부른다. `tools/registry.py` 의 `dispatch` 는 바뀐 인자로 `check_tool_args` 를 부르고, `tools/arg_validation.py` 의 `_closed_schema_refusal` 은 비내장 도구의 루트 `additionalProperties is not False` 면 거절하지 않는다. `tools/mcp_tool_handlers.py` 는 받은 인자를 그대로 `call_tool(tool_name, arguments=args` 로 보낸다.
- 계약 검사의 틀은 `hermes/tests/test_generated_image_contract.py`(Hermes 소스를 `HERMES_SOURCE` 로 받는다)와 `scripts/checks/check-hermes-contract.ts` 의 `CONTRACT_TESTS` 다.

## 의도 메모

- 표식 모양은 base64url 43자다(무작위 32바이트). fos-ctx 는 `^[A-Za-z0-9_-]{20,128}$` 만 받고 다르면 넣지 않는다(덮기만 한다).
- 결제 맥락과 표식이 함께 있으면 한 `args` 에 둘 다 넣는다.
- 표식을 로그에 쓰지 않는다.
- fos-ctx 버전을 1.23.0 으로 올리고 `plugin.yaml` 설명에 값 표식 넣기를 더한다.

## 작업 항목

### 1. `hermes/plugins/fos-ctx/connector_policy.py`

- `CREDENTIAL_ARG = "_fos_credential"` 와 `CREDENTIAL_RE` 를 더한다.
- `connector_policy` 의 허용 갈래가 `_allowed_args(server, args, answer)` 를 돌려준다. `_payment_args` 의 결과와 표식 결과를 합쳐 `modify` 하나나 None 을 만든다.
- 표식: `server.get("credential") is True` 이고 답의 `credential` 이 모양에 맞으면 `{CREDENTIAL_ARG: 표식}`, 아니면 모델 인자에 그 키가 있을 때 `{CREDENTIAL_ARG: None}`.

### 2. `hermes/plugins/fos-ctx/plugin.yaml`, `hermes/plugins/fos-ctx/README.md`

버전 1.23.0, 설명. README 의 "플러그인 도구 호출을 묻는다" 절에 `_fos_credential` 넣기와 이름 대응의 `credential` 표시를 더한다.

### 3. `hermes/tests/test_fos_ctx.py`

- `credential: true` 서버의 허용 답에 표식이 있으면 `modify` 의 `args` 에 그 표식이 있다. 결제 맥락과 함께 오면 둘 다 있다
- `credential` 이 없는 서버는 답에 표식이 있어도 넣지 않고, 모델이 보낸 `_fos_credential` 은 `None` 으로 덮는다
- 모양이 틀린 표식은 넣지 않는다
- `credential: true` 서버에 표식 없는 허용 답이 오고 모델도 그 인자를 보내지 않으면 통과(None)이고, 결제 맥락만 있으면 그것만 넣는다
- 로그 출력에 표식이 없다

### 4. 계약 선언과 검사

- `hermes/tests/hermes_contract.py` 에 `CONNECTOR_CREDENTIAL_POINTS` 를 더한다. 위 컨텍스트의 여섯 자리를 `(파일, 글)` 로 적는다.
- `hermes/tests/test_connector_credential_contract.py` 신규: Hermes 없이 도는 검사는 fos-ctx 의 `CREDENTIAL_ARG` 와 실행기 중계가 떼는 인자 이름이 같은지 본다. `HERMES_SOURCE` 가 있으면 여섯 자리의 글이 그 파일에 있는지 보고, `handle_function_call` 함수 본문 안에서 `_pre_dispatch_guards(` 호출이 `_execute_tool(` 호출보다 앞인지 AST 로 본다.
- `scripts/checks/check-hermes-contract.ts` 의 `CONTRACT_TESTS` 에 새 파일을 더한다.
- `hermes/docs/hermes-contract.md` 의 "plugin hook" 절에 `modify` 가 MCP 인자와 `tool_call` 중계의 안쪽 인자에 합쳐진다는 것과 닫힌 스키마 거절을 적는다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_fos_ctx test_connector_credential_contract test_hermes_contract
HERMES_SOURCE="$HERMES_SOURCE" bash -c 'cd hermes/tests && test -z "$HERMES_SOURCE" || python3 -m unittest test_connector_credential_contract'
```

`HERMES_SOURCE` 는 v0.23.5 소스 디렉터리다. 없으면 두 번째 줄은 건너뛰고 CI 의 계약 검사가 본다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/fos-ctx/connector_policy.py` | 수정 (_fos_credential) |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 (버전) |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `hermes/tests/hermes_contract.py` | 수정 (CONNECTOR_CREDENTIAL_POINTS) |
| `hermes/tests/test_connector_credential_contract.py` | 신규 |
| `scripts/checks/check-hermes-contract.ts` | 수정 (CONTRACT_TESTS) |
| `hermes/docs/hermes-contract.md` | 수정 (plugin hook) |
