# Phase 04. Control Plane 이 카탈로그의 새 칸을 다시 검사해 연결 목록 응답에 넣는다

**Execution profile**: standard

## 목표

카탈로그의 `version`, `changes`, `changelog_url` 을 같은 규칙으로 다시 검사하고 `/api/v1/connectors` 응답의 `version`, `changes`, `changelogUrl` 로 낸다.

**범위 외**: 웹(phase 5).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/connectors/plugin-version/design.md` 의 "Control Plane", DECISION1

- `hermes/application/dto/ConnectorAppearance` 는 `(icon, link, readmeUrl, linkKind)` record 이고 `NONE`, 두 인자 생성자가 있다. `hermes/infra/ConnectorAppearances.read(item)` 이 칸마다 `field(item, name, node)` 로 읽고 틀리면 경고(`connector`, `field` 만)와 null 이다.
- 값은 `ConnectorCatalogDecoder` → `ConnectorManifest.appearance` → `ConnectorConnectionService` 가 `ConnectorSummary.appearance` 로 옮기고, 운영 목록에서 빠진 연결은 `ConnectorAppearance.NONE` 이다.
- 응답은 `connector/connection/presentation/ConnectionDtos.ConnectorView.from(ConnectorSummary)` 다. 응답은 null 칸을 빼지 않는다.
- 플러그인 이름을 코드에 쓰지 않는다(`test/repo/connector-neutral.test.ts`).

## 작업 항목

### 1. 새 DTO

`hermes/application/dto/ConnectorRelease(String version, List<ConnectorChange> changes, String changelogUrl)` 와 `NONE`(모두 null), `hermes/application/dto/ConnectorChange(String version, String date, List<String> items)`. 목록은 `List.copyOf`.

### 2. `ConnectorAppearance` 에 `ConnectorRelease release`

null 이면 `NONE`. 기존 네 인자, 두 인자 생성자는 `NONE` 으로 위임한다. `NONE` 상수도 그대로 둔다.

### 3. 새 `hermes/infra/ConnectorReleases.read(JsonNode item)`

- `version`: 문자열이고 대시보드와 같은 정규식이면 값, 아니면 null(칸이 있었으면 경고).
- `changes`: 버전이 있을 때만. 배열 1\~3개, 항목마다 `version`(같은 정규식), `date`(`\d{4}-\d{2}-\d{2}` 이고 `LocalDate.parse` 성공), `items`(문자열 배열 1\~10개, 각 빈 글자 아님, 코드 포인트 300 이하, 제어 문자 `[\x00-\x1f\x7f-\x9f  ]` 없음). 버전이 엄격히 줄고 첫 항목이 `version` 과 같아야 한다. 하나라도 틀리면 null 과 경고.
- `changelog_url`: `ConnectorAppearances` 의 링크 검사를 쓴다(`field` 를 package-private 으로).
- 어떤 입력에도 예외를 밖으로 던지지 않는다.
- `ConnectorAppearances.read` 가 `ConnectorReleases.read(item)` 을 넣어 만든다.

### 4. `ConnectionDtos.ConnectorView`

`version`, `changes`(`List<ConnectorChange>`), `changelogUrl` 칸을 끝에 더하고 `appearance().release()` 에서 채운다.

### 5. 테스트

- 새 `backend/src/test/java/com/bifos/assistant/hermes/infra/ConnectorReleasesTest.java`: 정상 세 칸, 버전 꼴 위반(`01.0.0`, `1.0`, 숫자), 칸마다 비우기(버전 없으면 changes 도 null, changes 4개, 날짜 `2026-02-30`, 301자, 11줄, 제어 문자, 순서 뒤집힘, 첫 항목 불일치, http 기록 주소), 300자와 10줄 경계 통과, 이상한 모양(객체 대신 문자열)에도 예외 없음.
- `ConnectorAppearancesTest` 의 기존 동등 단언이 그대로 통과하는지(두 인자 생성자의 `release` 가 `NONE`).
- `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java`: 릴리스가 있는 요약이 `$[0].version`, `$[0].changes[0].items[0]`, `$[0].changelogUrl` 로 나가고, `ConnectorAppearance.NONE`(카탈로그에서 빠진 연결) 응답에 `"version":null`, `"changes":null`, `"changelogUrl":null` 이 있다(REQ7).

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.hermes.infra.ConnectorReleasesTest' --tests 'com.bifos.assistant.hermes.infra.ConnectorAppearancesTest' --tests 'com.bifos.assistant.connector.ConnectorConnectionControllerTest' --tests 'com.bifos.assistant.hermes.HttpHermesConnectorClientTest' --tests 'com.bifos.assistant.connector.ConnectorConnectionServiceTest'
node --test test/repo/connector-neutral.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorRelease.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorChange.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorAppearance.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorReleases.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorAppearances.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectionDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/ConnectorReleasesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 |
