# 플러그인 버전과 바뀐 점 기술 설계

스펙: [`spec.md`](spec.md)(확인 2026-12-01). 지금 동작은 [플러그인 연결](../connector/flow.md) 과 [`connectors/README.md`](../../../../connectors/README.md) 가 갖고, 이 설계는 바뀌는 곳만 적는다.
PR 은 스펙 DECISION10 대로 하나다. 운영 코드 변경은 대시보드 plugin, Control Plane, 웹, 검사 스크립트를 합쳐 600줄 안팎으로 보고, 상한(`scripts/pr/pr-size.mjs`)을 넘지 않아 나누지 않는다.
경로는 지금 main 기준이다. 플러그인 폴더를 루트 `connectors/` 로 모으는 #1001 이 먼저 머지되면 구현 PR 이 그 PR 의 경로로 맞춘다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 플러그인 다섯의 Claude Code 정의 파일(`.claude-plugin/plugin.json`)에 `version` 을 둔다. Gmail, 토스증권, 네이버 블로그는 `0.1.0` 을 더하고, 네이버 쇼핑은 `1.1.0` 을 `0.1.0` 으로 바꾸고, 커리어는 `0.14.1` 을 둔다. 꼴과 0.x.y 는 「상태 검사」 가 지킨다 |
| REQ2 | 플러그인 폴더마다 `CHANGELOG.md` 를 아래 「변경 기록 파일의 꼴」 로 만든다. 첫 항목은 스펙 DECISION18 의 두 줄이다. 맨 위 항목이 정의 파일의 버전과 같은지는 「상태 검사」 가 본다 |
| REQ3 | 새 검사 스크립트가 PR base 와 비교해 설치되는 파일이 바뀐 플러그인의 버전 올림과 내림 금지를 본다. 올린 버전의 항목이 있는지는 「상태 검사」 가 본다 |
| REQ4 | 대시보드 plugin 이 정의 파일의 `version` 을 카탈로그에 넣고, Control Plane 이 다시 검사해 연결 목록 응답에 넣는다. 웹은 카드 「자세히」 와 연결 화면의 이름 아래에 그린다 |
| REQ5 | 대시보드 plugin 이 `CHANGELOG.md` 의 최근 3개 항목과 `assistant.json` 의 `changelog_url` 을 카탈로그에 넣는다. 웹은 연결 화면에 「바뀐 점」 절을 그린다 |
| REQ6 | 버전, 바뀐 점, 기록 주소는 칸마다 따로 읽고 틀리면 그 칸만 비운다. 지금 아이콘과 링크의 처리(`_appearance_or_none`)와 같다. 플러그인을 카탈로그에서 빼지 않는다 |
| REQ7 | 연결 목록 응답은 역할로 갈리지 않는다. 운영 목록에서 빠진 연결은 지금처럼 `ConnectorAppearance.NONE` 을 받아 버전과 바뀐 점이 비어 있다 |

## 책임과 경계

스펙 DECISION9 대로 원본은 플러그인 폴더의 파일이고 데이터베이스에 두지 않는다.

| 자리 | 맡는 것 |
| --- | --- |
| 플러그인 폴더 | 정의 파일의 `version`, `CHANGELOG.md`, `assistant.json` 의 `changelog_url` |
| 대시보드 plugin(`hermes/plugins/dashboard-profile-api/`) | 운영에 설치된 파일을 읽어 검증하고 카탈로그 응답에 넣는다. 새 모듈 `connector_release.py` 가 버전과 변경 기록을 읽고, `connector_manifest.py` 는 결과를 manifest 에 넣기만 한다 |
| Control Plane(`hermes/infra`, `connector/connection`) | 카탈로그의 새 칸을 같은 규칙으로 다시 검사하고 연결 목록 응답으로 넘긴다. 저장하지 않는다 |
| 웹 | 응답 계약의 칸만 복사하고 서식 없는 글자로 그린다 |
| 검사 스크립트(`scripts/checks/plugins/`)와 Hermes 테스트 | 저장소 플러그인의 버전 올림과 파일 꼴을 PR 에서 막는다 |

Control Plane 은 플러그인 이름이나 서비스를 모른다(`test/repo/connector-neutral.test.ts`). 새 코드도 플러그인 번호와 칸 이름만 다룬다.

## 인터페이스와 데이터

### 정의 파일의 버전

대시보드 plugin 은 정의 파일을 지금 순서(`.claude-plugin/plugin.json`, `plugin.json`, `.codex-plugin/plugin.json`)로 모두 읽고, `version` 칸이 있는 첫 정의의 값을 쓴다(스펙 DECISION16).
지금 `_read_plugin_manifest` 는 첫 정의만 돌려주므로, `connector_manifest_io.py` 가 있는 정의를 모두 돌려주는 함수를 내고 기존 함수는 그 첫 것을 쓴다. 이름 대조와 스킬 목록 규칙은 바꾸지 않는다.
값은 `^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$` 이어야 한다. 그 칸이 꼴에 맞지 않으면 뒤 정의로 넘어가지 않고 버전을 비운다. 작성자가 적은 값을 다른 파일 값으로 바꿔 보이지 않기 위해서다.

### 변경 기록 파일의 꼴

플러그인 root 의 `CHANGELOG.md` 다. 형식의 원본은 구현 PR 이 `connectors/README.md` 에 새로 쓰는 「버전과 바뀐 점」 절이다.

```markdown
# 바뀐 점

## 0.2.0 - 2026-12-02

- 받은편지함 검색에서 보낸 사람으로 찾을 수 있어요
- 안정성을 고쳤어요

## 0.1.0 - 2026-12-01

- 버전 기록을 시작했어요
- 메일을 찾아 읽고 답장 초안을 만들 수 있어요
```

| 규칙 | 값 |
| --- | --- |
| 파일 | 링크가 아닌 UTF-8 파일, 64 KiB 이하. 경로 검사는 아이콘과 같다 |
| 머리 | 첫 항목 앞에는 `# ` 제목 한 줄과 빈 줄만 둔다 |
| 항목 제목 | `## <버전> - <YYYY-MM-DD>`. keep a changelog 꼴인 `## [<버전>] - <YYYY-MM-DD>` 도 받는다. 날짜는 실제 날짜여야 한다 |
| 항목 본문 | `- ` 로 시작하는 줄과 빈 줄만 둔다. 줄은 1개 이상 10개 이하, 한 줄은 300자 이하이고 제어 문자가 없다. 줄 바꿈으로 이어 쓴 줄과 `###` 소제목은 꼴에 맞지 않는다 |
| 순서 | 버전이 새것부터 줄어든다. 첫 항목의 버전이 그 플러그인의 버전과 같다 |
| 읽는 범위 | 앞에서부터 3개 항목까지만 읽고 그 뒤는 보지 않는다. 오래된 기록의 꼴이 달라도 최근 3개는 보인다 |

읽은 범위에서 하나라도 어기면 바뀐 점 전체를 비운다(스펙 DECISION16). 버전이 없으면 변경 기록도 읽지 않는다. 첫 항목을 버전과 맞춰 볼 수 없기 때문이다.
항목 본문의 글자는 고치지 않고 그대로 넘긴다. 서식을 풀지 않으므로 `**` 같은 표시도 글자로 보인다(스펙 DECISION19).

### `assistant.json` 의 `changelog_url`

선택 칸이다. `readme_url` 과 같은 링크 검사(`_connector_link`, Control Plane 의 `link`)를 쓰고, 틀리면 그 칸만 비운다.
저장소 플러그인 다섯은 GitHub 의 main 브랜치 `CHANGELOG.md` 주소를 적는다(`readme_url` 과 같은 꼴). `assistant.json` 이 없는 표준 플러그인은 이 칸이 없어 「전체 기록」 링크가 없다.

### 카탈로그 응답(대시보드 → Control Plane)

`_connector_catalog_response` 의 항목에 세 칸을 더한다. 값이 있을 때만 넣어 옛 Control Plane 이 모르는 칸을 받지 않게 한다(rule-66). 원본 문서는 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 카탈로그 절이다.

| 칸 | 모양 |
| --- | --- |
| `version` | `"0.2.0"` |
| `changes` | `[{"version": "0.2.0", "date": "2026-12-02", "items": ["…", "…"]}]`, 1개 이상 3개 이하 |
| `changelog_url` | `"https://…"` |

`include_standard` 로 응답에 넣는 표준 플러그인도 같은 칸을 갖는다.

### Control Plane

`ConnectorAppearance` 에 `ConnectorRelease release` 를 더한다. `ConnectorRelease(String version, List<ConnectorChange> changes, String changelogUrl)` 이고 `ConnectorChange(String version, String date, List<String> items)` 다. 둘 다 `hermes/domain` 에 둔다.
버전과 바뀐 점은 카드에 보이는 겉모습이라 아이콘, 링크와 같은 길(`ConnectorManifest` → `ConnectorSummary` → `ConnectorView`)을 탄다. 운영 목록에서 빠진 연결이 받는 `NONE` 도 그대로 비어 있게 된다(REQ7).
`hermes/infra` 의 새 `ConnectorReleases.read(item)` 이 위 표의 규칙을 다시 검사한다. 칸마다 틀리면 그 칸만 null 이고, 경고 로그에는 플러그인 번호와 칸 이름만 남긴다(`ConnectorAppearances.field` 와 같다). 날짜는 `LocalDate` 로 읽혀야 하고, 3개를 넘으면 틀린 것으로 본다.
연결 목록 응답 `ConnectorView` 에 `version`, `changes`, `changelogUrl` 칸을 더한다. 없으면 null 이다.

### 웹

| 자리 | 바뀌는 것 |
| --- | --- |
| `web/src/lib/connection-route.ts` 의 `safeSummary` | 세 칸을 타입과 개수를 확인해 복사한다. `changelogUrl` 은 `connectorAppearanceLinkHref` 를 거친다 |
| `web/packages/shared/src/lib/connection.ts` | `ConnectorSummary` 에 세 칸 |
| `web/src/components/connector/connector-catalog.tsx` | 「자세히」 안에 「버전 0.2.0」 줄. `hasCardContent` 가 버전도 본다(REQ4 의 「자세히」 가 생기는 카드) |
| `web/packages/shared/src/components/connector/connector-identity.tsx` 의 `ConnectorHeading` | 이름 아래에 펼치지 않은 "버전 0.2.0" 줄 |
| 새 `web/src/components/connector/connector-changes.tsx` | 「바뀐 점」 절. 항목마다 버전, 날짜, 줄 목록. 기록 주소가 있으면 절 아래 「전체 기록」 링크를 `ConnectorLink` 처럼 새 탭과 `rel="noopener noreferrer"` 로 연다 |
| `web/src/app/connections/[id]/page.tsx` | 바뀐 점이 있을 때만 그 절을 그린다 |

글자는 React 글자 노드로만 넣는다. 날짜 표기는 화면의 기존 날짜 꼴을 따르고, 절의 위치는 화면의 다른 절과 맞춘다(구현 계획에서 정함).

### 버전 올림 검사

새 스크립트 `scripts/checks/plugins/check-plugin-versions.ts` 다. `check-migration-versions.mjs` 처럼 base 를 인자로 받고, base 와 HEAD 의 공통 조상에서 작업 트리까지 비교한다.
CI 의 `quality` job 에서 PR 일 때 체크아웃한 merge 커밋의 첫째 부모(`HEAD^1`, CI 가 합친 main)로 돌리고, `scripts/dev/check-local.ts --fast` 도 `origin/main` 으로 돌린다.
이벤트의 `pull_request.base.sha` 는 그 뒤 main 에 들어온 버전 PR 을 빠뜨려, 그 변경을 이 PR 의 변경으로 잡을 수 있어 쓰지 않는다.

| 대상 플러그인 | 버전을 올려야 하는 파일 |
| --- | --- |
| `connectors/<id>/` | 그 폴더의 파일 가운데 아래 제외 목록이 아닌 것 |
| 커리어 `connectors/career/plugin/` | 같은 규칙. 여기에 `connectors/career/` 아래 `plugin/` 밖의 파일(`scripts/`, `config/`, `public/`)도 더한다. 로컬 실행기 번들(`career-local.js`)이 `scripts/plugin-local/main.ts` 에서 `config/` 의 출처 설정과 `public/` 의 질문 JSON 까지 가져와 묶기 때문이다. 이 파일들은 테스트 파일과 `.md` 만 뺀다 |

제외 목록은 `tests/` 아래, `*.test.ts`, 플러그인 root 의 `README.md`, `CHANGELOG.md`, `ICON-SOURCE.md`, `.gitignore` 다. 스킬의 `.md` 는 설치본에서 동작을 바꾸므로 들어간다(스펙 DECISION14).
목록에 없는 파일은 올림을 요구하는 쪽이 기본이다. 빌드 스크립트와 `tsconfig.json` 처럼 묶음 결과를 바꿀 수 있는 파일을 빠뜨리지 않기 위해서다. 커리어의 `plugin/` 밖을 폴더째 넣는 것은 번들에 들지 않는 파일까지 덮는 넓은 선택이다. 묶음의 Docker context(`Dockerfile.dockerignore`)도 `connectors/career` 전체다. 대가는 가끔 필요 없는 올림이고, 빠뜨려 화면 버전이 코드와 어긋나는 것보다 낫다.
여러 플러그인이 함께 쓰는 `connectors/package.ts`, `Dockerfile` 같은 묶음 도구는 플러그인 폴더 밖이라 대상이 아니다.

| 경우 | 결과 |
| --- | --- |
| 설치되는 파일이 바뀌고 버전이 base 와 같다 | 실패. 「`<플러그인>` 의 설치되는 파일이 바뀌었는데 버전이 그대로다. `.claude-plugin/plugin.json` 의 version 을 올리고 `CHANGELOG.md` 에 그 버전의 항목을 쓴다」 |
| 버전이 base 보다 낮다 | 실패 |
| base 에 그 플러그인이나 버전, `CHANGELOG.md` 가 없다 | 비교하지 않는다. 새 플러그인과 이 기능의 구현 PR 이 버전 기록을 시작하는 플러그인 다섯이 여기 든다 |

마지막 줄은 첫 기록 예외다. 구현 PR 은 `changelog_url` 을 더하려고 커리어의 `assistant.json` 을 바꾸지만 커리어는 스펙 REQ1 대로 `0.14.1` 을 이어 가므로, 이 예외가 없으면 검사가 그 PR 자신을 실패시킨다. 네이버 쇼핑의 `1.1.0` → `0.1.0` 도 같은 예외로 통과한다.
구현 PR 이 머지되면 저장소 플러그인 모두 base 에 `CHANGELOG.md` 를 가지므로 이 예외를 다시 타는 것은 새 플러그인뿐이다. 그래서 이미 있는 플러그인의 버전 내림이 허용되는 것은 이 PR 의 네이버 쇼핑 한 번뿐이고 스펙 DECISION13 의 「예외는 한 번뿐」 과 맞는다.

### 상태 검사

새 테스트 `hermes/tests/connectors/test_plugin_versions.py` 가 저장소 플러그인 다섯(`connectors/*` 와 `package.ts` 의 `EXTERNAL_SOURCES` 가 가리키는 커리어)을 대시보드 plugin 의 실제 읽기 함수로 읽는다. 변경 기록의 꼴을 검사기와 대시보드가 따로 구현하지 않기 위해서다.

| 보는 것 | 어긋나면 |
| --- | --- |
| 버전이 꼴에 맞고 앞자리가 0 이다 | 1.0.0 을 내는 PR 은 이 테스트의 예외를 함께 고친다(스펙 DECISION12) |
| `CHANGELOG.md` 를 바뀐 점으로 읽을 수 있다(첫 항목이 버전과 같다) | 플러그인 이름과 무엇이 틀렸는지를 알린다. 버전을 올리고 항목을 쓰지 않은 PR 이 여기서 막힌다(REQ3) |
| `assistant.json` 에 `changelog_url` 이 있다 | |

이 테스트는 CI 의 `hermes-python` job 이 돈다. `scripts/ci/select/ci-paths.mjs` 의 `^hermes\/` 와 `^connectors\/career\/` 규칙이 `CHANGELOG.md` 와 정의 파일만 바꾼 PR 도 이미 그 job 으로 보내므로 경로 규칙은 더하지 않는다.

## 실패와 일관성

트랜잭션과 경쟁은 해당 없다. 저장하는 값이 없고 카탈로그를 읽을 때마다 파일에서 만든다.
읽기 실패는 칸마다 닫힌다. 버전, 바뀐 점, 기록 주소 가운데 무엇이 틀려도 그 칸만 비고 연결, 붙이기, 도구 호출은 지금처럼 된다(REQ6). 카탈로그는 도구 정책 판정과 바인딩 설치에도 쓰이므로 이 칸 때문에 플러그인을 빼지 않는다.

배포 순서는 상관없다.

| 배포 상태 | 결과 |
| --- | --- |
| 새 대시보드 plugin, 옛 Control Plane | 새 칸을 읽지 않아 지금 화면 그대로다. 옛 decoder 는 모르는 칸을 무시한다 |
| 옛 대시보드 plugin, 새 Control Plane | 칸이 없어 null 이고 웹은 버전 줄과 절을 그리지 않는다 |
| 새 플러그인 묶음, 옛 대시보드 plugin | 정의 파일의 `version` 과 `CHANGELOG.md` 는 지금도 받는 파일이라 설치와 검증이 그대로 된다 |

`CHANGELOG.md` 와 정의 파일은 지금도 묶음의 git 추적 파일 목록에 들어가므로 묶음 형식(`manifest.json`)은 바뀌지 않는다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | `hermes/tests/connectors/test_plugin_versions.py` 가 다섯 플러그인의 버전 꼴과 0.x 를 본다. 네이버 쇼핑의 `0.1.0` 과 커리어의 `0.14.1` 은 diff 로 확인한다 |
| REQ2 | 같은 테스트가 실제 읽기 함수로 `CHANGELOG.md` 를 읽는다. 첫 항목의 두 줄은 diff 로 확인한다 |
| REQ3 | 검사 스크립트의 테스트(`scripts/checks/plugins/` 의 `*.test.ts`)가 임시 git 저장소로 경우마다 확인한다: 서버 코드만 바꿈(실패, 문구에 플러그인 이름), 버전도 올림(통과), 테스트와 README 와 `CHANGELOG.md` 만 바꿈(통과), 커리어 `scripts/`, `config/`, `public/` 의 파일 하나씩만 바꿈(각각 실패), 버전 내림(실패), base 에 `CHANGELOG.md` 가 없던 플러그인의 첫 기록(설치되는 파일을 바꾸고 버전 그대로, 버전 내림 모두 통과), 새 플러그인(통과). 항목 없는 올림은 REQ2 의 테스트가 실패하는지 본다 |
| REQ4 | 대시보드 plugin 테스트(`hermes/plugins/dashboard-profile-api/tests/test_connector_manifest.py` 쪽)가 정의 파일 순서와 칸 넣기를, Control Plane 의 decoder 테스트가 다시 검사를, 웹 컴포넌트 테스트가 카드의 「자세히」 와 이름 아래 줄을 본다 |
| REQ5 | 대시보드 plugin 테스트가 변경 기록 꼴의 표마다 통과와 실패를, 웹 테스트가 3개 표시, 서식 없는 글자, 「전체 기록」 링크의 새 탭과 `rel` 을 본다 |
| REQ6 | 대시보드와 Control Plane 테스트가 칸마다 틀린 값에서 그 칸만 비는지, 표준 플러그인과 이식형 root 정의 하나만 있는 플러그인의 버전을 본다. 웹 테스트가 칸이 없을 때 줄과 절이 없는지 본다 |
| REQ7 | Control Plane 테스트가 운영 목록에서 빠진 연결의 응답에 버전이 없는지 본다. 연결 목록 응답에 역할 분기가 없다는 것은 diff 로 확인한다 |

배포한 뒤 코디네이터가 「외부 서비스 연결」 화면에서 플러그인 하나의 버전 줄과 「바뀐 점」 절을 한 번 확인한다. 대화 동작을 바꾸지 않으므로 품질 묶음 문항은 더하지 않는다.

## 다른 기능의 규칙 변경

스펙은 다른 기능의 규칙을 바꾸지 않는다. 계약 문서와 지금 동작 문서는 구현 PR 이 같은 커밋에서 고친다.

| 변경 | 고칠 파일 |
| --- | --- |
| 정의 파일의 버전, `CHANGELOG.md` 꼴, `changelog_url`, 버전 올림 규칙 | [`connectors/README.md`](../../../../connectors/README.md) 의 「디렉터리」, 「PR 에 필요한 것」, 「assistant.json」 과 새 「버전과 바뀐 점」 절 |
| 카드 칸 `changelog_url` | [ADR-20261008 / connector-card](../../../../connectors/docs/adr/ADR-20261008-connector-card.md) 의 칸 표에 `readme_url` 과 같은 규칙의 한 줄을 더한다. 새 ADR 은 만들지 않는다 |
| 카탈로그 응답의 세 칸 | [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) |
| 연결 화면에 보이는 것 | 이 기능의 [`README.md`](README.md). [플러그인 연결](../connector/flow.md) 의 화면 설명에는 이 기능을 가리키는 한 줄만 더한다 |

열린 PR 과 겹치는 곳: #1001 이 `hermes/connectors/` 와 `connectors/career/` 를 루트 `connectors/` 로 옮긴다. 먼저 머지되면 검사 스크립트의 대상 경로, `ci-paths.mjs` 규칙, `changelog_url` 주소를 그 경로로 맞춘다.

## 결정 기록

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 버전과 바뀐 점을 플러그인 파일에서 읽어 카탈로그로 전한다 | architecture | 필요 없음. 스펙 DECISION9 와 [ADR-20261008 / connector-card](../../../../connectors/docs/adr/ADR-20261008-connector-card.md) 의 카드 칸 처리 안의 선택이다 | `hermes/connectors/README.md` 의 「버전과 바뀐 점」(구현 PR 이 쓴다) |
| 설치되는 파일이 바뀌면 버전을 올린다 | domain-policy | 필요 없음. 스펙 DECISION3 과 DECISION14 가 정했고 검사 스크립트가 지킨다 | 검사 스크립트와 `connectors/README.md` 의 「PR 에 필요한 것」 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 버전과 바뀐 점이 Control Plane 안에서 타는 길 | `ConnectorAppearance` 에 `ConnectorRelease` 를 더한다 | 작성자 | 아이콘, 링크와 같이 「틀리면 그 칸만 비우는 카드 칸」 이다. 같은 길을 타면 `ConnectorSummary` 생성자를 늘리지 않고, 운영 목록에서 빠진 연결도 `NONE` 으로 저절로 비어 REQ7 을 따로 구현하지 않는다 |
| DECISION2 | 변경 기록을 해석하는 자리 | 대시보드 plugin. Control Plane 은 해석한 칸을 다시 검사만 한다 | 작성자 | 파일을 읽을 수 있는 곳이 대시보드다. 아이콘을 읽어 넣는 지금 방식과 같고, Control Plane 은 플러그인 파일에 닿지 않는다 |
| DECISION3 | 꼴에 맞지 않는 변경 기록의 범위 | 앞 3개 항목까지만 보고, 그 안에서 하나라도 틀리면 바뀐 점 전체를 비운다. 첫 항목은 설치된 버전과 같아야 한다 | 작성자 | 스펙 DECISION16 「짐작해 잘못 보이는 것보다 그리지 않는다」 를 따른다. 첫 항목이 버전과 다르면 화면이 설치되지 않은 바뀐 점을 보일 수 있다. 오래된 기록까지 검사하면 다른 저장소의 긴 이력 하나 때문에 최근 기록도 사라진다 |
| DECISION4 | keep a changelog 의 `## [x.y.z]` 꼴 | 받는다 | 작성자 | 다른 저장소가 흔히 쓰는 꼴이고 대괄호만 다르다. `###` 소제목은 받지 않는다. 받으면 소제목을 어떻게 보일지 정해야 하고 그것은 이 기능의 범위가 아니다 |
| DECISION5 | 줄 수와 길이의 상한 | 항목마다 1~10줄, 한 줄 300자, 파일 64 KiB | 작성자 | 다른 저장소의 글이 카탈로그와 화면을 키우지 않게 한다. 저장소 플러그인은 상태 검사가 미리 막는다 |
| DECISION6 | 버전 올림을 요구하는 파일의 기본값 | 플러그인 폴더의 파일은 제외 목록이 아니면 모두 요구한다. 커리어는 `connectors/career/` 아래 `plugin/` 밖의 파일(`scripts/`, `config/`, `public/`)을 더한다 | 작성자 | 스펙 DECISION14 「동작이나 화면을 바꿀 수 있는 파일 모두」 를 빠짐없이 지키는 쪽이다. 번들 입력을 정확히 계산하는 방법은 빌드 도구에 기대 검사가 무거워진다 |
| DECISION7 | 변경 기록 꼴을 검사하는 자리 | 대시보드 plugin 의 읽기 함수를 Hermes 테스트가 그대로 부른다. 검사 스크립트는 버전 비교만 한다 | 작성자 | 같은 꼴을 TypeScript 와 Python 에 두 번 구현하면 둘이 어긋나 CI 는 통과하는데 화면에 절이 없는 일이 생긴다 |
| DECISION8 | 이 기능의 구현 PR 이 자기 버전 올림 검사를 통과하는 방법 | base 에 `CHANGELOG.md` 가 없던 플러그인은 비교하지 않는 첫 기록 예외를 둔다. 네이버 쇼핑 이름을 적은 예외는 두지 않는다 | 작성자 | 커리어를 올리면 사용자가 확인한 REQ1 「`0.14.1` 을 이어 간다」 를 바꿔야 한다. 이 예외는 구현 PR 이 머지된 뒤 새 플러그인에만 적용되어 DECISION13 의 「한 번뿐」 이 그대로 지켜진다(독립 verify 지적 2026-12-02) |
