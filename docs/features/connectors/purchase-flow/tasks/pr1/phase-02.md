# Phase 02. 대시보드 plugin 이 탭 없는 이어 가기와 navigation 선언을 받는다

**Execution profile**: standard

## 목표

대시보드 plugin 이 `resume: {step}`(탭 없음)과 `execution_guard.navigation` 을 받아 다른 둘보다 먼저 배포될 수 있게 한다.

**범위 외**: Control Plane 과 플러그인의 동작.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "선언", "배포 순서와 호환"

- `hermes/plugins/dashboard-profile-api/connector_guard_validation.py` 의 `_resume_env` 가 `{tab, step}` 만 받는다.
- `hermes/plugins/dashboard-profile-api/connector_guard.py` 의 `_guard_manifest` 가 선언 칸을 정확히 본다.
- Java `ConnectorExecutionGuard` 도 같은 칸을 본다. `navigation` 을 허용하되 계약 record 에는 넣지 않는다. 승인 줄 snapshot 비교를 바꾸지 않으려는 것이다.

## 작업 항목

### 1. `_resume_env` 는 `{step}` 또는 `{tab, step}` 을 받는다

### 2. `_guard_manifest` 는 `navigation: {checkout_pages, avoid_labels}` 모양만 본다

### 3. Java `ConnectorExecutionGuard` 가 `navigation` 을 허용한다

### 4. 테스트

`hermes/tests/test_connector_guard_transport.py` 에 두 사례를 더한다.

## 검증

```bash
cd hermes && uv run pytest tests/test_connector_guard_transport.py -q
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_guard_validation.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_guard.py` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionGuard.java` | 수정 |
| `hermes/tests/test_connector_guard_transport.py` | 수정 |
