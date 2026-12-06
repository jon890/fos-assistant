# Phase 05. fos-ctx 가 바깥에 닿는 안전 목록 도구를 session 마다 한 번 묻는다

**Execution profile**: standard

## 목표

fos-ctx 가 `web_search`, `web_extract`, 원격 이미지의 `vision_analyze` 를 session 마다 처음 한 번 Control Plane 의 `tool-guard` 에 묻고 허용 답을 그 session 동안 기억한다.

**범위 외**: Control Plane 의 판정(phase 02 가 이미 둔다).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "하루 정리 실행" 의 도구 허용 목록 표, `hermes/plugins/fos-ctx/README.md` 의 "도구 판정"

- 지금 `hermes/plugins/fos-ctx/tool_guard.py` 의 `is_safe` 가 안전 목록이면 묻지 않고 통과시킨다
- `hooks.py` 가 `tool_guard(...)` 를 부른다

## 의도 메모

- 허용 기억은 프로세스 안의 사전(session id 의 집합)이다. 크기 상한을 두고 넘치면 비운다. 막은 답은 기억하지 않는다
- 404(이 경로가 없는 옛 Control Plane)만 지금 안전 목록 규칙대로 통과시킨다. 오류, 시간 초과, 토큰과 주소 없음은 막는다. 하루 정리 실행이 다른 에이전트 전용 기억을 읽으므로 장애 때 바깥으로 나가는 길을 열지 않는다
- 로컬 경로의 `vision_analyze` 는 지금처럼 늘 묻는다

## 작업 항목

### 1. `hermes/plugins/fos-ctx/tool_guard.py`

- `OUTWARD_TOOLS = frozenset({"web_search", "web_extract", "vision_analyze"})`
- `tool_guard` 가 안전 목록이고 바깥 도구면 session 의 허용 기억을 보고, 없으면 묻는다. 허용이면 기억한다. 막음이면 막는다. 404 만 통과시키고 오류, 토큰과 주소 없음은 막는다

### 2. 버전과 README

- `plugin.yaml` 의 `version` 을 올리고 설명에 한 구절을 더한다
- `hermes/plugins/fos-ctx/README.md` 와 `__init__.py` 머리말의 "도구 판정" 에 바깥 도구 질의를 적는다

### 3. 이 phase 를 검증하는 `hermes/tests/test_fos_ctx_outward_guard.py`

- 같은 session 의 `web_search` 두 번에 질의 한 번, 다른 session 은 다시 묻기
- 막는 답이면 막고 기억하지 않음
- 404 면 통과, 연결 오류와 토큰 없음이면 막음
- `skills_list` 는 묻지 않음

## 검증

```bash
cd hermes && python3 -m pytest tests/test_fos_ctx_outward_guard.py tests/test_fos_ctx.py tests/test_tool_guard_contract.py -q
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/fos-ctx/tool_guard.py` | 수정 |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/__init__.py` | 수정 |
| `hermes/tests/test_fos_ctx_outward_guard.py` | 신규 |
