# Phase 03. 설치되는 파일을 바꾼 PR 이 버전을 올렸는지 검사한다

**Execution profile**: standard

## 목표

base 와 비교해 설치되는 파일이 바뀐 저장소 플러그인의 버전 올림과 내림 금지를 PR CI 와 로컬 빠른 검사에서 본다.

**범위 외**: 변경 기록 꼴(phase 2 의 상태 검사가 본다).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/plugin-version/design.md` 의 "버전 올림 검사", DECISION6, DECISION8

- 본보기: `scripts/checks/check-migration-versions.mjs` 가 base 를 인자로 받고 `git ls-tree` 로 base 를 읽는다. CI 는 `.github/workflows/ci.yml` 의 `unit` job(fetch-depth 0)에서 돈다.
- `scripts/dev/check-local.ts` 의 `--fast` 분기가 `step(...)` 으로 단계를 차례로 부르고, 저장소 TS 스크립트는 `script(path, ...args)` 로 부른다.

## 작업 항목

### 1. 새 `scripts/checks/check-plugin-versions.ts`

- 인자: base(기본 `origin/main`). `git merge-base <base> HEAD` 를 비교 기준으로 삼는다.
- 바뀐 파일: `git diff --name-only -z <기준>`(작업 트리 포함)와 `git ls-files --others --exclude-standard -z`.
- 대상: `hermes/connectors/<id>/` 아래에 `.claude-plugin/plugin.json` 이 있는 폴더, 그리고 커리어(root `connectors/career/plugin/`, 더하는 범위 `connectors/career/` 아래 `plugin/` 밖).
- 설치되는 파일: 플러그인 root 의 파일 가운데 `tests/` 아래, `*.test.ts`, root 의 `README.md`, `CHANGELOG.md`, `ICON-SOURCE.md`, `.gitignore` 가 아닌 것. 커리어의 `plugin/` 밖 파일은 `*.test.ts`, `tests/` 아래, `.md` 만 뺀다.
- base 의 정의(`git show <기준>:<root>/.claude-plugin/plugin.json`)나 그 `version`, base 의 `<root>/CHANGELOG.md` 가 없으면 비교하지 않는다(첫 기록 예외).
- 버전은 세 자리 숫자로 비교한다. base 에 버전이 있는데 지금 정의 파일에 version 이 없거나 꼴이 틀리면 실패한다.
- 지금 버전이 base 보다 낮으면 실패, 설치되는 파일이 바뀌었는데 같으면 실패. 문구: "`<플러그인 이름>` 의 설치되는 파일이 바뀌었는데 버전이 그대로다. `.claude-plugin/plugin.json` 의 version 을 올리고 `CHANGELOG.md` 에 그 버전의 항목을 쓴다" 와 바뀐 파일 몇 개.
- 판정은 export 한 순수 함수(`checkPluginVersions({ changed, readBase, readCurrent })` 처럼 git 없이 부를 수 있는 꼴)에 두고, 파일 끝에서 git 을 읽어 부른다.

### 2. 새 테스트 `scripts/checks/plugin-versions.test.ts`

임시 git 저장소(`git init`, 커밋 두 개)로 설계 "검증 전략" REQ3 의 경우를 하나씩 본다: 서버 코드만 바꿈(실패, 문구에 플러그인 이름), 버전도 올림(통과), 테스트와 README 와 `CHANGELOG.md` 만 바꿈(통과), 커리어 `scripts/`, `config/`, `public/` 의 파일 하나씩만 바꿈(각각 실패), 버전 내림(실패), base 에 `CHANGELOG.md` 가 없던 플러그인의 첫 기록(파일 바꾸고 버전 그대로, 버전 내림 모두 통과), 새 플러그인(통과). 스크립트를 자식 프로세스로 돌려 종료 코드를 본다.

### 3. CI 와 로컬 검사

- `.github/workflows/ci.yml` 의 `unit` job 에 `if: github.event_name == 'pull_request'` 단계 "플러그인 버전 올림 검사", env `PLUGIN_BASE: ${{ github.event.pull_request.base.sha }}`, `node scripts/checks/check-plugin-versions.ts "$PLUGIN_BASE"`.
- `test/e2e/financial/test_local_check.ts` 의 가짜 스크립트 목록에 `check-plugin-versions` 를 더한다. 임시 checkout 에 없는 스크립트를 실행하면 그 회귀 테스트가 깨진다.
- `scripts/dev/check-local.ts` 의 `--fast` 에 `step("plugin-versions", script("scripts/checks/check-plugin-versions.ts", "origin/main"))`.

## 검증

```bash
node --test scripts/checks/plugin-versions.test.ts
node scripts/checks/check-plugin-versions.ts origin/main
node --test test/e2e/financial/test_local_check.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `scripts/checks/check-plugin-versions.ts` | 신규 |
| `scripts/checks/plugin-versions.test.ts` | 신규 |
| `.github/workflows/ci.yml` | 수정 |
| `scripts/dev/check-local.ts` | 수정 |
| `test/e2e/financial/test_local_check.ts` | 수정 |
