# Phase 01. 플러그인이 맡는 사이트 선언과 카탈로그

**Execution profile**: standard

## 목표

`assistant.json` 의 새 칸 `owned_sites` 를 대시보드 plugin 이 검사해 카탈로그에 내고, Control Plane 의 `ConnectorManifest.ownedSites` 로 읽는다. 연결 주소 판정(phase 3)의 바탕이다.

**범위 외**: 브라우저 도구의 거절과 탭 목록의 `plugin` 칸(PR2 후반), 판정 포트(phase 3).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 "PR2 맡는 사이트", 스펙 DECISION10, DECISION11

- 대시보드 plugin 의 manifest 해석은 `hermes/plugins/dashboard-profile-api/connector_manifest.py` 의 `_load_connector`(반환 dict)와 `_connector_catalog_response` 다. 이 파일은 Python 길이 상한(400줄)에 닿아 있으므로 새 모듈 `connector_owned_sites.py` 에 검사와 겹침 제거를 두고, 기존 파일은 import 와 호출만 줄을 늘리지 않게 바꾼다(`node scripts/checks/check-file-length.mjs` 가 본다).
- 호스트 모양 검사는 `backend/.../browser/domain/BlockedSites.java` 의 `SITE` 정규식과 같은 식(소문자 호스트, 점으로 나뉜 라벨)을 Python 으로 둔다.
- Control Plane 해석은 `backend/.../hermes/infra/ConnectorCatalogDecoder.java`, 레코드는 `hermes/application/dto/ConnectorManifest.java` 다. 레코드 생성자를 부르는 곳이 90곳이라 마지막 칸 `List<String> ownedSites` 를 더하고 기존 25칸 생성자를 빈 목록으로 위임하는 보조 생성자로 남긴다.
- 옛 대시보드 plugin 은 칸을 내지 않아 빈 목록이다(rule-66).

## 의도 메모

- 겹치는 호스트는 카탈로그 응답을 만들 때 모든 manifest 를 보고 둘 다 버린다. manifest 하나만 보는 `_load_connector` 에서는 알 수 없다.
- `owner_browser_env` 를 선언한 플러그인의 `owned_sites` 는 칸째 버리고 경고 한 줄을 남긴다(플러그인 전체를 버리지 않는다).
- 플러그인 선언을 바꾸면 `scripts/checks/check-plugin-versions.ts` 가 버전과 CHANGELOG 를 요구할 수 있다. 요구하면 그대로 올린다.

## 작업 항목

### 1. `connector_owned_sites.py` 신규

- `_owned_sites(connector_id, declared, owner_browser_env) -> tuple[str, ...]`: 없으면 빈 튜플. 목록이 아니거나 항목 하나라도 호스트 모양이 아니면(대문자, 스킴, 경로, 포트, 와일드카드, 라벨 하나) 경고 로그 후 빈 튜플. `owner_browser_env` 가 있으면 경고 후 빈 튜플. 중복 항목은 하나로.
- `_catalog_owned_sites(manifests) -> dict[str, list[str]]`: 플러그인마다 다른 플러그인과 같은 호스트를 뺀 목록. 뺀 호스트는 경고 로그.

### 2. `connector_manifest.py`

`_load_connector` 반환 dict 에 `"owned_sites"`, `_connector_catalog_response` 의 항목에 비어 있지 않을 때만 `"owned_sites"` 를 넣는다.

### 3. 선언

`connectors/gmail/assistant.json` 에 `"owned_sites": ["mail.google.com"]`, `connectors/tossinvest/assistant.json` 에 `"owned_sites": ["tossinvest.com"]`.

### 4. Control Plane

`ConnectorManifest` 에 `ownedSites` 칸(정규화: null 이면 빈 목록, 복사), 보조 생성자. `ConnectorCatalogDecoder` 가 `owned_sites` 를 읽는다. 문자열 아닌 항목은 버리고 소문자로 맞춘다.

### 5. 테스트

- `hermes/tests/test_connector_owned_sites.py` 신규: 정상 선언, 틀린 호스트면 칸만 비움, `owner_browser_env` 와 함께면 비움, 두 플러그인 겹침이면 그 호스트만 둘 다 뺌, 카탈로그 응답에 빈 칸은 없음.
- `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` 에 `owned_sites` 를 읽고 없으면 빈 목록인 사례.

## 검증

```bash
node scripts/checks/run-hermes-python-tests.ts test_connector_owned_sites.py test_connector_manifest.py
cd backend && ./gradlew test --tests '*HttpHermesConnectorClientTest'
node scripts/checks/check-file-length.mjs
node scripts/checks/check-plugin-versions.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_owned_sites.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `hermes/tests/test_connector_owned_sites.py` | 신규 |
| `connectors/gmail/assistant.json` | 수정 |
| `connectors/tossinvest/assistant.json` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `connectors/gmail/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/gmail/CHANGELOG.md` | 수정 |
| `connectors/tossinvest/.claude-plugin/plugin.json` | 수정 (버전) |
| `connectors/tossinvest/CHANGELOG.md` | 수정 |
