# Phase 01. 대시보드 plugin 의 start_use_case 검사와 커리어 시작 사례

**Execution profile**: standard

## 목표

`assistant.json` 최상위 `start_use_case`(같은 파일 `use_cases` 의 `id` 하나)를 대시보드 plugin 이 검사해 카탈로그에 내고, 커리어 플러그인이 시작 단계 사례 하나를 그 칸으로 고른다.

**범위 외**: Control Plane 의 해석(phase 02), 화면 단추(phase 03).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "시작 단추", 스펙 DECISION34, DECISION38

- 사례 검사는 `hermes/plugins/dashboard-profile-api/connector_use_cases.py` 의 `_use_cases` 가 한다. 틀린 사례는 그 사례만 빼고 경고 한 줄을 남기는 꼴이다.
- manifest 는 `connector_manifest.py` 의 `_load_connector` 가 만들고, 카탈로그 응답은 같은 파일 `_connector_catalog_response` 가 낸다. 새 칸은 값이 있을 때만 낸다(rule-66, 옛 Control Plane 은 읽지 않는다).
- 이 저장소의 플러그인은 사례를 하나 이상 둔다는 규칙을 `hermes/tests/test_connectors_contract.py` 가 본다. 커리어는 지금 사례가 없다.

## 의도 메모

- 카탈로그는 사례의 `id` 만 낸다. 제목과 글은 같은 항목의 `use_cases` 에 이미 있어 두 번 넣지 않는다.
- 없는 `id`, 문자열이 아닌 값, 표준 플러그인은 그 칸만 버리고 경고 로그를 남긴다. 플러그인은 카탈로그에 남는다.

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_use_cases.py`

`_start_use_case(connector_id: str, declared, use_cases: list[dict]) -> str | None` 를 더한다. `declared` 가 None 이면 None, 문자열이 아니거나 검사를 통과한 `use_cases` 의 `id` 가 아니면 경고 한 줄(사유만, 글은 넣지 않는다)과 None 이다.

### 2. `hermes/plugins/dashboard-profile-api/connector_manifest.py`

`_load_connector` 결과에 `"start_use_case"` 를 둔다(표준 플러그인은 None). `_connector_catalog_response` 가 값이 있을 때만 `"start_use_case": <id>` 를 낸다.

### 3. `connectors/career/plugin/assistant.json`

`use_cases` 에 시작 단계 사례 하나(`id` `career-start`, 제목 "커리어 시작하기", 글은 사람이 보내는 말투로 찾는 직무, 보고 싶은 회사, 경력 근거를 함께 정하자는 청)를 두고 `"start_use_case": "career-start"` 를 둔다. 설치되는 파일이 바뀌므로 플러그인 버전을 0.15.0 으로 올리고(`plugin.json`, `package.json`, `src/server.ts`) `CHANGELOG.md` 에 항목을 쓴다(`hermes/connectors/README.md` 의 "버전과 바뀐 점").

### 4. 문서

`hermes/connectors/README.md` 의 `assistant.json` 칸 표에 `start_use_case` 줄을, "사용 사례 선언" 에 연결 완료 안내의 단추로 쓰인다는 줄을 더한다. 같은 README 의 `agent_skills` 설명에 "`sandbox_env` 에 env 를 요구하는 스킬이 있으면 Control Plane 이 전문 에이전트를 셸과 함께 만든다(ADR-20261201 / specialist-sandbox)" 를 더한다.

### 5. 테스트

`hermes/tests/test_connector_use_cases.py` 에 사례가 있는 `start_use_case` 는 카탈로그에 그 `id` 로 나오고, 없는 `id` 와 문자열 아닌 값은 칸만 빠지며 경고가 남고 플러그인은 남는지, 선언하지 않으면 칸이 없는지 더한다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p 'test_connector_use_cases.py' && python3 -m unittest discover -s hermes/tests -p 'test_connector_manifest.py'
cd connectors/career/plugin && bun test scripts/assistant-config.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_use_cases.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `hermes/tests/test_connector_use_cases.py` | 수정 |
| `connectors/career/plugin/assistant.json` | 수정 |
| `hermes/connectors/README.md` | 수정 |
| `hermes/tests/test_connectors_contract.py` | 수정 (고른 시작 사례가 검사를 통과하는지) |
| `connectors/career/plugin/scripts/assistant-config.test.ts` | 수정 (커리어 시작 사례 검사) |
| `connectors/career/plugin/.claude-plugin/plugin.json` | 수정 (버전 0.15.0) |
| `connectors/career/plugin/package.json` | 수정 (버전 0.15.0) |
| `connectors/career/plugin/src/server.ts` | 수정 (서버 버전 0.15.0) |
| `connectors/career/plugin/CHANGELOG.md` | 수정 |
