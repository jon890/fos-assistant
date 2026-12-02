# Phase 01. 대시보드 plugin 이 버전과 바뀐 점, 기록 주소를 카탈로그에 넣는다

**Execution profile**: standard

## 목표

운영에 설치된 플러그인 파일에서 버전, 최근 바뀐 점, 변경 기록 주소를 읽어 카탈로그 응답에 넣는다.

**범위 외**: 저장소 플러그인 파일(phase 2), Control Plane(phase 4), 웹(phase 5).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6

**근거 문서**: `docs/features/connectors/plugin-version/spec.md`, `docs/features/connectors/plugin-version/design.md` 의 "정의 파일의 버전", "변경 기록 파일의 꼴", "카탈로그 응답"

- `hermes/plugins/dashboard-profile-api/connector_manifest_io.py` 의 `_read_plugin_manifest(root)` 는 정의 파일 세 개(`.claude-plugin/plugin.json`, `plugin.json`, `.codex-plugin/plugin.json`)를 읽고 첫 것만 돌려준다.
- `connector_manifest.py` 의 `_load_connector` 는 카드 칸을 `_appearance_or_none(connector_id, name, read)` 로 읽어 틀리면 그 칸만 None 으로 둔다. `_connector_catalog_response` 는 선택 칸을 `**({...} if ... else {})` 로 값이 있을 때만 넣는다(rule-66).
- 아이콘 파일 읽기(`connector_appearance.py` 의 `_connector_icon`)가 링크 거절, `O_NOFOLLOW`, 일반 파일 확인, 상한+1 바이트 읽기를 한다. 변경 기록 파일도 같은 방식으로 읽는다.
- 테스트 플러그인 `hermes/tests/fixtures/demo-connector` 는 `version` 이 없다. 기존 카탈로그 칸 집합 단언(`test_connector_manifest.py` 의 `test_catalog_lists_the_validated_connector_without_operator_values`)은 값이 있을 때만 넣으므로 바뀌지 않는다.

## 의도 메모

- 변경 기록 해석은 대시보드 plugin 한 곳에 둔다(설계 DECISION2, DECISION7). phase 2 의 상태 검사가 같은 함수를 부른다.
- 버전 칸이 꼴에 맞지 않으면 뒤 정의로 넘어가지 않는다. 작성자가 적은 값을 다른 파일 값으로 바꿔 보이지 않기 위해서다.
- 변경 기록이 없으면 경고 없이 None, 꼴이 틀리면 `_appearance_or_none` 의 경고와 함께 None 이다.

## 작업 항목

### 1. `connector_manifest_io.py` 에 `_read_plugin_manifests(root) -> list[dict]`

있는 정의를 순서대로 모두 읽어 돌려준다. 이름 대조와 "없으면 예외" 는 지금 `_read_plugin_manifest` 와 같다. `_read_plugin_manifest` 는 `_read_plugin_manifests(root)[0]` 을 돌려주게 바꾼다.

### 2. 새 `connector_release.py`

- `VERSION_RE = ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$`
- `_plugin_version(manifests) -> str | None`: `version` 칸이 있는 첫 정의의 값. 꼴이 틀리면 `ValueError`. 어느 정의에도 없으면 None.
- `_read_changes(root, version) -> list[dict] | None`: `version` 이 None 이면 None. `CHANGELOG.md` 가 없으면 None. 있으면 64 KiB 이하의 링크 아닌 UTF-8 일반 파일로 읽고 설계 표의 꼴을 검사한다. 어기면 `ValueError`(경로와 내용은 글에 넣지 않는다). 돌려주는 값은 `[{"version", "date", "items"}]` 1\~3개다.
  - 머리: 첫 `## ` 앞에는 빈 줄과 `# ` 제목 줄 하나까지만.
  - 항목 제목: `## <버전> - <YYYY-MM-DD>` 또는 `## [<버전>] - <YYYY-MM-DD>`. 날짜는 `datetime.date.fromisoformat` 로 실제 날짜여야 한다.
  - 본문: `- ` 로 시작하는 줄과 빈 줄만. 항목마다 1\~10줄, 한 줄 300자 이하(코드 포인트), 빈 글자 아님, 제어 문자(`[\x00-\x1f\x7f-\x9f  ]`) 없음. 줄 끝의 `\r` 하나는 지운다.
  - 넷째 `## ` 를 만나면 읽기를 멈춘다. 버전은 새것부터 엄격히 줄고, 첫 항목 버전이 `version` 과 같다.
- 상수 `CHANGELOG_MAX_BYTES = 64 * 1024`, `CHANGES_MAX = 3`, `CHANGE_ITEMS_MAX = 10`, `CHANGE_ITEM_MAX_CHARS = 300` 은 이 모듈에 둔다.

### 3. `connector_manifest.py`

`_load_connector` 가 `_read_plugin_manifests` 로 정의를 모두 읽고 `plugin = manifests[0]` 을 쓴다. `_appearance_or_none` 으로 `version`, `changes`, `changelog_url`(`_connector_link(declared.get("changelog_url"))`)을 읽어 manifest 에 넣는다. `changes` 는 `version` 이 None 이면 읽지 않는다. `_connector_catalog_response` 는 세 칸을 값이 있을 때만 넣는다.

### 4. `hermes/plugins/dashboard-profile-api/README.md` 의 카탈로그 절

응답 칸 목록과 "카탈로그 응답" 에 `version?`, `changes?`, `changelog_url?` 의 모양과 "없으면 칸이 없다" 를 적는다.

### 5. 새 테스트 `hermes/tests/test_connector_release.py`

`ConnectorGateCase`(test_connector_manifest.py)를 이어 테스트 플러그인 사본을 고쳐 카탈로그로 본다.
- 정상: `.claude-plugin/plugin.json` 에 `0.2.0`, 4개 항목의 `CHANGELOG.md`, `changelog_url` → `version`, 앞 3개 `changes`, `changelog_url` 이 나온다. 대괄호 꼴도 받는다. 넷째 항목의 꼴이 틀려도 앞 3개가 나온다.
- 정의 순서: Claude Code 정의에 version 이 없고 이식형 `plugin.json` 에만 있으면 그 값. 이식형 root 정의 하나만 있는 플러그인도 버전이 보인다. 앞 정의의 버전이 틀리면 뒤 값으로 넘어가지 않고 칸이 없다.
- 칸마다 비우기(REQ6): 버전 없음 → 세 칸 중 `version`, `changes` 없음. 변경 기록 없음 → `changes` 만 없음. 표준 플러그인(`assistant.json` 없음)에 버전이 있으면 `version` 은 있고 `changelog_url` 은 없다. 꼴 위반 표(머리에 다른 글, 날짜 `2026-02-30`, `###` 소제목, 이어 쓴 줄, 11줄, 301자, 제어 문자, 버전 순서 뒤집힘, 첫 항목 버전 불일치, 64 KiB 초과, 심볼릭 링크, 잘못된 UTF-8)마다 `changes` 만 빠지고 플러그인과 `version` 은 남는다. `changelog_url` 이 http 면 그 칸만 빠진다.
- `_read_changes` 는 직접 불러 300자와 10줄 경계가 통과하는지 본다.

## 검증

```bash
python3 -m pytest -q hermes/tests/test_connector_release.py hermes/tests/test_connector_manifest.py hermes/tests/test_connector_standard_plugin.py hermes/tests/test_connector_roots.py
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/dashboard-profile-api/connector_manifest_io.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_release.py` | 신규 |
| `hermes/plugins/dashboard-profile-api/connector_manifest.py` | 수정 |
| `hermes/plugins/dashboard-profile-api/README.md` | 수정 |
| `hermes/tests/test_connector_release.py` | 신규 |
