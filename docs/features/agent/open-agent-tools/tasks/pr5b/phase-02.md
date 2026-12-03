# Phase 02. fos-ctx 가 셸 계열 호출의 인자를 새 서명으로 보낸다

**Execution profile**: standard

## 목표

fos-ctx 의 도구 판정 질의가 셸 계열 이름이면 인자를 JSON 글로 더하고 `v: 2` 서명으로 보낸다.

**범위 외**: Control Plane 쪽 수락(phase 01).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 "셸 명령 원문의 전달", `hermes/plugins/fos-ctx/README.md` 의 "도구 판정"

- 플러그인 정책 질의(`connector_policy.py` 의 `args_json`, `sign_policy`)가 인자를 한 번 직렬화한 글자 그대로 보내고 그 글의 SHA-256 을 서명한다. 같은 방식을 쓴다.
- Control Plane 이 먼저 배포된다(설계 "배포 순서"). 옛 Control Plane 은 v2 를 거절하므로 이 plugin 은 그 뒤에 배포한다.

## 작업 항목

### 1. `hermes/plugins/fos-ctx/context.py`, `tool_guard.py`

- `SHELL_TOOLS` 목록, `sign_tool_guard_v2(key, tool, root, session, call, args, total_bytes, total_sha)`.
- 64 KiB 를 넘으면 UTF-8 글자 중간을 자르지 않은 앞 64 KiB 와 `args_bytes`, `args_sha256` 을 보낸다.
- 셸 계열이 아니면 지금 v1 그대로다.

### 2. `hermes/plugins/fos-ctx/README.md`, `plugin.yaml`

도구 판정 표의 본문, 서명할 글, 확인 값을 v2 까지 적고 plugin 버전을 올린다.

### 3. `hermes/tests/test_fos_ctx.py`

셸 계열 질의 본문의 `args` 와 v2 서명, 큰 인자의 자르기, 셸 밖 도구는 v1 그대로를 확인한다. 확인 값은 backend `ToolGuardEndpointTest` 와 같은 값을 쓴다.

## 검증

```bash
cd hermes && python3 -m pytest tests/test_fos_ctx.py -q
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/fos-ctx/context.py` | 수정 |
| `hermes/plugins/fos-ctx/tool_guard.py` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 (버전) |
| `hermes/tests/test_fos_ctx.py` | 수정 |
