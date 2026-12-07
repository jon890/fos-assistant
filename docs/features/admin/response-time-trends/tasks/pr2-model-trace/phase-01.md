# Phase 01. fos-ctx 가 모델 왕복을 보낸다

**Execution profile**: standard

## 목표

`post_api_request` 와 `on_session_end` 에서 Control Plane 이 시작한 모든 턴의 왕복과 종료 표식을 비동기로 보낸다.

**범위 외**: 받는 서버(phase 2), 완전성 판정(phase 3).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "PR2에서 모델 왕복을 보낸다", `hermes/plugins/fos-ctx/README.md`

평가 집계(`model_calls.py`)의 계약은 그대로 두고 같은 순번 표를 쓴다. 전송은 `run_trace.py` 의 대기열을 쓴다.

## 작업 항목

### 1. `hermes/plugins/fos-ctx/model_calls.py`

`_session_scope` 로 모든 `fos-` 루트를 받고 `_scope` 는 평가만 고른다. 왕복과 종료 기록을 만들고 hook 안에서 서명해 `run_trace.enqueue` 로 보낸다. 캐시 0 을 믿는 조합은 `ZERO_CACHE_READ_ROUTES` 상수다.

### 2. `hermes/plugins/fos-ctx/run_trace.py`

서명한 기록을 받는 `enqueue` 를 더하고, 도구가 아닌 기록은 다시 서명하지 않는다.

### 3. 테스트와 문서

`test_fos_ctx_model_calls.py`, 소스 계약 테스트, README 의 "모델 왕복을 보낸다", 플러그인 버전, `extension-points.md` 의 `post_api_request` 인자.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_fos_ctx_*.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/fos-ctx/model_calls.py` | 수정 |
| `hermes/plugins/fos-ctx/run_trace.py` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 |
| `hermes/docs/contract/extension-points.md` | 수정 |
| `hermes/tests/test_fos_ctx_model_calls.py` | 수정 |
| `hermes/tests/test_fos_ctx_run_trace.py` | 수정 |
| `hermes/tests/test_hermes_runs_stream_contract.py` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/index.json` | 신규 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/verification-plan.md` | 신규 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/phase-01.md` | 신규 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/phase-02.md` | 신규 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/phase-03.md` | 신규 |
