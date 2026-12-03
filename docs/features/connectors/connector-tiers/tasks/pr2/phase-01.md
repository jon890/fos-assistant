# Phase 01. 대시보드 plugin 이 tier 를 정규화해 카탈로그에 낸다

**Execution profile**: standard

## 목표

`assistant.json` 의 선택 칸 `tier` 를 `stable` 이나 `experimental` 로 정규화해 manifest 와 카탈로그 응답에 넣고, 안정 셋 플러그인이 선언한다.

**범위 외**: Control Plane 과 웹(phase 2, 3).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/connectors/connector-tiers/spec.md`, `docs/features/connectors/connector-tiers/design.md` 의 "PR2 등급 선언", "PR2 카탈로그 응답"

`hermes/plugins/dashboard-profile-api/connector_manifest.py` 의 `_load_connector` 가 `link_kind` 를 정규화하는 줄과 `_connector_catalog_response` 의 `link_kind` 칸을 따른다. 경고는 같은 파일의 `logger.warning` 꼴(플러그인 번호와 칸 이름만, 값 없음)로 쓴다.

## 의도 메모

- 모르는 값은 실험으로 읽고 플러그인을 빼지 않는다(설계 DECISION2). 카탈로그가 도구 정책과 바인딩 설치에도 쓰이기 때문이다.
- 실험 플러그인(토스증권, 커리어)은 `"experimental"` 을 적지 않는다(설계 DECISION5). 토스증권의 보호 선언 해시를 바꾸지 않으려는 것이다.

## 작업 항목

### 1. `connector_manifest.py`

`_load_connector` 에서 `tier = "stable" if declared.get("tier") == "stable" else "experimental"`. 선언이 있는데 두 값이 아니면 경고 한 줄. 반환 manifest 에 `"tier"`, 카탈로그 응답 항목에 `"tier"` 를 늘 낸다. 표준 플러그인은 `_standard_declaration` 에 `tier` 가 없어 실험이다.

### 2. 안정 셋 선언과 버전

`connectors/{gmail,naver-blog,naver-shopping}/assistant.json` 에 `"tier": "stable"`. 세 플러그인의 `.claude-plugin/plugin.json` 버전을 올리고 `CHANGELOG.md` 에 사용자 말 항목을 더한다.

### 3. 테스트와 자동 생성 자료

- `hermes/tests/test_connector_manifest.py`: 카탈로그 칸 집합에 `tier`, `stable`, `experimental`, 없음, 틀린 값(경고 확인), 표준 플러그인.
- `hermes/tests/test_connectors_contract.py`: 저장소 플러그인의 `tier` 가 있으면 두 값 가운데 하나.
- `hermes/tests/test_connector_workbench_plugin.py`: 금융 워크벤치 사본이 실험으로 나온다.
- 표준 플러그인이 실험인지 `hermes/tests/test_connector_standard_plugin.py` 가 본다.
- `test/resources/connector-argument-catalog.json`, `connector-argument-masked-catalog.json` 을 다시 만든다. 스크립트는 빌드한 플러그인 `dist/` 가 있어야 돈다.

### 4. 문서

`connectors/README.md` 의 "assistant.json" 표, `docs/adr/ADR-20261008-connector-card.md` 의 칸 표, `hermes/plugins/dashboard-profile-api/README.md` 의 카탈로그 절(서비스 이름을 예로 쓰지 않는다).

## 검증

```bash
cd hermes && python3 tests/fixtures/export_argument_catalog.py --check
cd hermes && python3 -m pytest -q tests/test_connector_manifest.py tests/test_connectors_contract.py tests/test_connector_workbench_plugin.py tests/test_connector_argument_labels.py tests/test_connector_standard_plugin.py
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `connectors/gmail/assistant.json` | 수정 |
| `connectors/gmail/.claude-plugin/plugin.json` | 수정 |
| `connectors/gmail/CHANGELOG.md` | 수정 |
| `connectors/naver-blog/assistant.json` | 수정 |
| `connectors/naver-blog/.claude-plugin/plugin.json` | 수정 |
| `connectors/naver-blog/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `connectors/README.md` | 수정 |
| `docs/adr/ADR-20261008-connector-card.md` | 수정 |
| `hermes/tests/test_connector_manifest.py` | 수정 |
| `hermes/tests/test_connectors_contract.py` | 수정 |
| `hermes/tests/test_connector_workbench_plugin.py` | 수정 |
| `hermes/tests/test_connector_standard_plugin.py` | 수정 |
| `test/resources/connector-argument-catalog.json` | 수정 (다시 만듦) |
| `test/resources/connector-argument-masked-catalog.json` | 수정 (다시 만듦) |
