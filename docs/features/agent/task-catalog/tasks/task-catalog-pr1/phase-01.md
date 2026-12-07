# Phase 01. Hermes 선언 검사가 사용 사례의 steps 칸을 받는다

**Execution profile**: standard

## 목표

대시보드 plugin 이 `use_cases[].steps` 를 검사해 카탈로그에 낸다. 플러그인 선언보다 먼저 배포돼야 하는 부분이다.

**범위 외**: Java 읽기(phase 2), 선언 파일의 글(phase 3).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/agent/task-catalog/spec.md`, `docs/features/agent/task-catalog/design.md` 의 "템플릿 선언의 단계(PR1)"

- 검사 코드는 `hermes/plugins/dashboard-profile-api/connector_use_cases.py` 의 `_use_case` 다. 틀린 사례는 그 사례만 빼고 경고를 남긴다(지금 규칙).
- `steps` 규칙: 문자열 배열. 없으면 칸을 내지 않는다(Control Plane 이 빈 목록으로 읽는다). 있으면 2개에서 4개, 하나에 앞뒤 빈칸을 뺀 1자에서 40자. 번호는 붙이지 않는다.
- 테스트 패턴은 `hermes/tests/test_connector_use_cases.py`.

## 작업 항목

### 1. `connector_use_cases.py`

`USE_CASE_KEYS` 에 `steps` 를 더하고, `_steps(item)` 가 위 규칙으로 검사해 앞뒤 빈칸을 뺀 목록을 돌려준다. 선언했을 때만 결과에 `steps` 칸을 둔다.

### 2. `hermes/tests/test_connector_use_cases.py`

맞는 단계(2개, 4개, 40자, 앞뒤 빈칸)는 그대로 나오고, 없음은 칸이 없다. 1개, 5개, 빈 글, 41자, 문자열 아님, 배열 아님은 그 사례만 빠진다.

### 3. 문서

`connectors/README.md` 의 "사용 사례 선언" 표에 `steps` 줄, `hermes/plugins/dashboard-profile-api/README.md` 의 카탈로그 응답 `use_cases` 칸 목록에 `steps?`.

## 검증

```bash
cd hermes && python3 -m pytest tests/test_connector_use_cases.py tests/test_connectors_contract.py -q
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_use_cases.py` | 수정 |
| `hermes/tests/test_connector_use_cases.py` | 수정 |
| `connectors/README.md` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
