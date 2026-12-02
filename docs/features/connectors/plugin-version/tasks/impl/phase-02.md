# Phase 02. 저장소 플러그인 다섯에 버전과 변경 기록을 두고 상태 검사로 지킨다

**Execution profile**: standard

## 목표

Gmail, 토스증권, 네이버 쇼핑, 네이버 블로그, 커리어의 정의 파일에 버전, 폴더에 `CHANGELOG.md`, `assistant.json` 에 `changelog_url` 을 둔다. Hermes 테스트가 phase 1 의 읽기 함수로 꼴을 지킨다.

**범위 외**: base 와 비교하는 버전 올림 검사(phase 3).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/connectors/plugin-version/spec.md` 의 REQ1, REQ2, DECISION11, DECISION13, DECISION17, DECISION18, `docs/features/connectors/plugin-version/design.md` 의 "상태 검사", "다른 기능의 규칙 변경"

- 플러그인 root: `hermes/connectors/{gmail,tossinvest,naver-shopping,naver-blog}/`, `connectors/career/plugin/`. 커리어는 `hermes/connectors/package.ts` 의 `EXTERNAL_SOURCES` 가 가리킨다.
- 네이버 쇼핑 정의는 지금 `1.1.0`, 커리어는 `0.14.1`, 나머지 셋은 `version` 이 없다.
- `readme_url` 은 `https://github.com/jon890/fos-assistant/blob/main/<플러그인 경로>/README.md` 꼴이다. 커리어는 `readme_url` 이 없고 `link` 만 있다.

## 작업 항목

### 1. 정의 파일

`.claude-plugin/plugin.json` 의 `version`: Gmail, 토스증권, 네이버 블로그는 `0.1.0` 을 `name` 다음 줄에 더하고, 네이버 쇼핑은 `1.1.0` 을 `0.1.0` 으로 바꾸고, 커리어는 그대로 `0.14.1`.

### 2. `CHANGELOG.md`

플러그인 root 마다 `# 바뀐 점`, 빈 줄, `## <버전> - 2026-12-02`, 빈 줄, `- 버전 기록을 시작했어요`, `- <지금 할 수 있는 일 한 줄>`. 할 수 있는 일은 그 플러그인 README 나 `assistant.json` 의 `description` 을 사용자가 읽는 말로 줄인다(내부 용어 없이).

### 3. `assistant.json` 의 `changelog_url`

`readme_url` 다음 자리(커리어는 `link_kind` 다음)에 `https://github.com/jon890/fos-assistant/blob/main/<플러그인 root>/CHANGELOG.md`.

### 4. 새 테스트 `hermes/tests/test_plugin_versions.py`

`test_connector_manifest.ConnectorGateCase` 를 이어 그 준비(가짜 `hermes_cli` 모듈을 끼우고 plugin 을 불러오기)를 쓰고 `connector_manifest_io._read_plugin_manifests`, `connector_release._plugin_version`, `_read_changes`, `connector_appearance._connector_link` 를 저장소 플러그인 다섯에 부른다. 플러그인 목록은 `hermes/connectors/*/.claude-plugin/plugin.json` 이 있는 폴더와 `package.ts` 의 `EXTERNAL_SOURCES` 를 정규식으로 읽은 경로다.
- 버전이 꼴에 맞고 앞자리가 `0` 이다(1.0.0 을 낼 때 이 단언을 함께 고친다는 주석, 스펙 DECISION12).
- `_read_changes` 가 None 이 아닌 목록을 돌려준다. 실패하면 플러그인 이름과 예외 글을 메시지에 넣는다.
- `assistant.json` 의 `changelog_url` 이 `_connector_link` 를 통과한다.
- 실패 사례: 임시 사본의 버전만 올리고 항목을 쓰지 않으면 `_read_changes` 가 `ValueError` 를 낸다(REQ3 의 "항목 없는 올림").
- 플러그인이 다섯 이상 찾아졌는지 본다(목록 읽기가 비어 통과하지 않게).

### 5. 인자 카탈로그 계약 자료

`hermes/tests/fixtures/export_argument_catalog.py` 가 실제 gmail, naver-blog 로 만든 `test/resources/connector-argument-catalog.json` 에 새 칸이 생긴다. 두 플러그인을 빌드(`bun install --frozen-lockfile && bun run build`)한 뒤 `python3 hermes/tests/fixtures/export_argument_catalog.py` 로 다시 만든다.

### 6. 문서

- `hermes/connectors/README.md`: "디렉터리" 에 `CHANGELOG.md`, "PR 에 필요한 것" 에 버전 올림 규칙, "assistant.json" 표에 `changelog_url`, 새 "버전과 바뀐 점" 절(버전 꼴과 0.x.y, 올리는 때와 제외 파일, 변경 기록 꼴 표, 커리어의 `plugin/` 밖 파일, 커리어는 `plugin/package.json` 과 `plugin/src/server.ts` 의 버전도 함께 올린다는 것). 변경 기록 꼴의 원본은 이 절이다.
- `docs/adr/ADR-20261008-connector-card.md` 칸 표에 `changelog_url` 한 줄(`readme_url` 과 같은 규칙).

## 검증

```bash
python3 -m pytest -q hermes/tests/test_connector_argument_labels.py hermes/tests/test_plugin_versions.py hermes/tests/test_connector_release.py hermes/tests/test_connectors_contract.py hermes/tests/test_bundle.py
cd hermes/connectors && node --test package.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/connectors/gmail/.claude-plugin/plugin.json` | 수정 |
| `hermes/connectors/tossinvest/.claude-plugin/plugin.json` | 수정 |
| `hermes/connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 |
| `hermes/connectors/naver-blog/.claude-plugin/plugin.json` | 수정 |
| `hermes/connectors/gmail/assistant.json` | 수정 |
| `hermes/connectors/tossinvest/assistant.json` | 수정 |
| `hermes/connectors/naver-shopping/assistant.json` | 수정 |
| `hermes/connectors/naver-blog/assistant.json` | 수정 |
| `connectors/career/plugin/assistant.json` | 수정 |
| `hermes/connectors/gmail/CHANGELOG.md` | 신규 |
| `hermes/connectors/tossinvest/CHANGELOG.md` | 신규 |
| `hermes/connectors/naver-shopping/CHANGELOG.md` | 신규 |
| `hermes/connectors/naver-blog/CHANGELOG.md` | 신규 |
| `connectors/career/plugin/CHANGELOG.md` | 신규 |
| `hermes/tests/test_plugin_versions.py` | 신규 |
| `hermes/connectors/README.md` | 수정 |
| `docs/adr/ADR-20261008-connector-card.md` | 수정 |
| `test/resources/connector-argument-catalog.json` | 수정 |
