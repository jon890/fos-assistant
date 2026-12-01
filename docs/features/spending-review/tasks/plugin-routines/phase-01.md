# Phase 01. 정기 작업 선언을 검사해 카탈로그로 내고 Control Plane 이 읽는다

**Execution profile**: standard

## 목표

플러그인 `assistant.json` 의 `scheduled_tasks` 를 대시보드 plugin 이 검사해 카탈로그에 내고, backend 가 `ConnectorManifest` 의 새 칸으로 읽는다. 뒤 phase 가 이 칸으로 작업을 만들고 발화한다.

**범위 외**: 작업 만들기(phase 2), `briefing` 선언(F1b), 도구 선언 `pending`(F1c).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/spending-review/design.md` 의 「정기 작업 선언」, `docs/adr/ADR-20261130-plugin-routines.md`

- 사용 사례 선언이 본보기다. 대시보드 쪽은 `hermes/plugins/dashboard-profile-api/connector_use_cases.py` 의 `_use_cases(connector_id, declared)` 가 틀린 항목만 빼고 경고 한 줄을 남긴다. `connector_manifest.py` 의 `_load_connector` 가 결과 dict 에 `use_cases` 를 넣고 `_connector_catalog_response` 가 있을 때만 낸다. 테스트는 `hermes/tests/test_connector_use_cases.py` 의 `ConnectorGateCase` 를 쓴다.
- backend 쪽은 `ConnectorUseCase.read(JsonNode)` 와 `ConnectorCatalogDecoder` 의 마지막 인자, `ConnectorManifest` 레코드의 마지막 칸 `useCases` 와 그 칸을 모르는 기존 생성자가 본보기다.
- 칸 검사: `id`(필수, `^[a-z0-9][a-z0-9-]*$`, 40자까지, 플러그인 안에서 유일), `title`(필수, 앞뒤 공백 뺀 1자부터 40자까지), `instruction`(필수, 1자부터 8000자까지, `Task.INSTRUCTION_MAX`), `cron`(필수, 공백으로 나눈 칸이 다섯), `skill`(필수, 그 플러그인의 설치 스킬 이름 `installed_skills` 에 있다). 모르는 칸이 있으면 그 항목을 뺀다. 한 플러그인에 3개까지이고 넘으면 앞 3개만 쓴다. 표준 플러그인(`schema: 3`)은 빈 목록이다.

## 의도 메모

- cron 의 뜻은 대시보드가 보지 않는다. Control Plane 의 `TaskSchedule.parseCron` 이 만들 때 검사한다(설계). 두 곳의 cron 문법이 어긋나지 않게 하려는 것이다.
- 카탈로그는 선언이 있을 때만 `scheduled_tasks` 를 낸다. 옛 Control Plane 은 모르는 칸을 읽지 않는다(rule-66).

## 작업 항목

### 1. `hermes/plugins/dashboard-profile-api/connector_scheduled_tasks.py` 신규

`_scheduled_tasks(connector_id: str, declared, skills: set[str]) -> list[dict]`. 사용 사례 모듈과 같은 구조로 항목마다 `ValueError` 를 잡아 경고 한 줄(순서와 사유만, 글은 넣지 않음)을 남긴다. 결과 항목은 `{"id","title","instruction","cron","skill"}` 이고 글은 앞뒤 공백을 뺀다.

### 2. `connector_manifest.py` 의 선언 읽기와 카탈로그

`_load_connector` 결과에 `"scheduled_tasks": [] if standard else _scheduled_tasks(connector_id, declared.get("scheduled_tasks"), set(installed_skills))` 를 더하고, `_connector_catalog_response` 가 비어 있지 않을 때만 `scheduled_tasks` 를 낸다.

### 3. `hermes/tests/test_connector_scheduled_tasks.py` 신규

맞는 선언이 선언 순서대로 나온다. 틀린 항목(칸 없음, 모르는 칸, id 형식, 40자 넘는 제목, 다섯 칸이 아닌 cron, 없는 스킬, 겹친 id)만 빠지고 플러그인은 남는다. 4개면 앞 3개만 나온다. 선언이 없으면 카탈로그에 칸이 없다.

### 4. backend `ConnectorScheduledTask` 와 manifest 칸

- `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorScheduledTask.java` 신규: `record ConnectorScheduledTask(String id, String title, String instruction, String cron, String skill)` 와 `read(JsonNode)`. 필수 칸이 빈 항목만 뺀다.
- `ConnectorManifest` 에 마지막 칸 `List<ConnectorScheduledTask> scheduledTasks` 를 더하고 compact 생성자에서 null 을 빈 목록으로 둔다. 지금 `useCases` 까지 받는 생성자는 이 칸을 빈 목록으로 넘기는 생성자로 남긴다.
- `ConnectorCatalogDecoder` 가 `ConnectorScheduledTask.read(item.get("scheduled_tasks"))` 를 넘긴다.

### 5. backend 테스트

`backend/src/test/java/com/bifos/assistant/hermes/ConnectorScheduledTaskTest.java` 신규: 카탈로그 JSON 의 `scheduled_tasks` 를 읽고, 칸이 없으면 빈 목록, 필수 칸이 빈 항목은 뺀다.

### 6. `hermes/connectors/README.md` 의 「정기 작업 선언」 절

「사용 사례 선언」 절 다음에 칸 표와 검사, 상한 3개, 시간대 Asia/Seoul, 연결이 준비되면 사용자 작업이 생기고 발화 때 바인딩의 전문 에이전트에게 선언한 스킬로 맡긴다는 것을 짧게 적고 설계를 가리킨다.

## 검증

```bash
cd hermes/tests && python3 -m unittest test_connector_scheduled_tasks test_connector_use_cases
cd backend && ./gradlew test --tests '*ConnectorScheduledTaskTest' --tests '*HttpHermesConnectorClientTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_scheduled_tasks.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 (선언 읽기와 카탈로그 칸) |
| `hermes/tests/test_connector_scheduled_tasks.py` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorScheduledTask.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` | 수정 (칸 추가) |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 (칸 읽기) |
| `backend/src/test/java/com/bifos/assistant/hermes/ConnectorScheduledTaskTest.java` | 신규 |
| `hermes/connectors/README.md` | 수정 (정기 작업 선언 절) |
