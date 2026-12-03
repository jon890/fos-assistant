## ADR-20261204 / career-local-runner: 커리어 실행기는 scripts 원본을 실행 파일 하나로 묶어 부르고 셸 설정 파일을 읽지 않는다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-138](archive/ADR-138-plugin-로컬-실행기는-scripts-원본을-번들해-부르고-작업본-위치는-설정으로-받는다.md)

### 결정

커리어 실행기의 원본은 `connectors/career/scripts/` 에 둔다. 플러그인 빌드가 하위 명령으로 실행기를 고르는 실행 파일 하나(`dist/career-local.js`)로 의존성까지 묶는다. 실행 파일의 빌드와 배포는 [ADR-20261011 / connector-source-build](../../../../hermes/docs/adr/ADR-20261011-connector-source-build.md) 를 따른다.

에이전트용 스킬은 `bun --no-env-file "${CLAUDE_PLUGIN_ROOT}/dist/career-local.js" <실행기> ...` 로 부른다. 실행기는 실행 파일 옆의 파일을 런타임에 찾지 않고, HTML 과 CSS 템플릿은 텍스트 import 로 묶음에 넣는다.

개인 경력이 드러나는 자산(이력서의 회사와 학교 로고)은 묶음에 넣지 않고 작업 폴더 `library/` 에서 읽는다.

`bun` 은 cwd 의 `.env` 를 자동으로 읽는다. `--no-env-file` 로 이것을 끄고, 실행기는 셸 환경 변수만 읽는다. 셸이 연 디렉터리의 `.env` 가 작업 폴더 위치를 바꾸지 못하게 하려는 것이다.

### 이유와 결과

실행기 소스를 플러그인 아래로 옮기면 저장소의 테스트가 같은 코드를 두 경로에서 import 하게 된다. 실행기마다 실행 파일을 따로 만들면 같은 의존성이 파일마다 한 벌씩 들어간다. 그래서 원본은 그대로 두고 실행 파일 하나로 묶었다.

플러그인을 설치한 곳에는 저장소와 `bun install` 이 없다. 묶음 하나와 템플릿 텍스트 import 로 설치본만으로 실행기가 돈다. 실행 공간에서 `CLAUDE_PLUGIN_ROOT` 를 주는 방법은 [ADR-20261201 / plugin-sandbox-mount](../../../../hermes/docs/adr/ADR-20261201-plugin-sandbox-mount.md) 가 갖는다.

작업 폴더의 자리와 그 안의 SQLite 는 [ADR-146](ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md) 이, 작업본 동기화를 두지 않는 것은 [ADR-148](ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) 이 갖는다. 프로젝트 근거는 작업 폴더 아래 `evidence/` 에만 두고 옛 설정 `CAREER_EVIDENCE_DIR` 은 읽지 않는다([커리어 근거 설계](../../../../docs/features/connectors/career-evidence/design.md)).

현재 원본은 [빌드 스크립트](../../plugin/scripts/build.ts), [실행기 진입점](../../scripts/plugin-local/main.ts), [작업 폴더 경로](../../scripts/plugin-local/workspace.ts) 에 있다. `.env` 를 읽지 않는 동작은 [묶음 테스트](../../plugin/scripts/local-bundle.test.ts) 가 확인한다.
