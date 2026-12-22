## ADR-138: plugin 로컬 실행기는 scripts 원본을 번들해 부르고 작업본 위치는 설정으로 받는다

> fos-agents 저장소 career-os 의 ADR-138 에서 2026-12-01 에 옮겼다(원본 저장소는 삭제됨). 본문은 옮기기 전 그대로이고, 본문의 ADR 번호는 career-os 의 번호다. 함께 옮긴 ADR 만 링크로 남기고 나머지 링크는 글로 바꿨다.

> **대체(2026-11-21, 사용자 결정, [ADR-146](../ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md))**: 공고 추천과 공부 추천 실행기는 `CAREER_WORKSPACE_ROOT`(없으면 `/workspace/career`) 아래의 SQLite 와 `runs/` 를 쓴다. 작업본 위치와 동기화 조항은 그 스킬을 지우는 단계에서 대체된다.

> **대체(2026-12-02, 사용자 결정, [커리어 근거 설계](../../../../../docs/features/connectors/career-evidence/design.md))**: 프로젝트 근거 위치 `CAREER_EVIDENCE_DIR` 조항은 쓰지 않는다. 근거는 사용자가 대화로 준 문서를 `career-evidence` 스킬이 `<작업 폴더>/evidence` 에 두고, 실행기는 그 자리만 낸다.

- **status**: `superseded`

**전체 대체** (2026-12-04). 현행 결정은 아래에서 확인한다.

- [ADR-20261204 / career-local-runner](../ADR-20261204-career-local-runner.md) — 실행기 묶음과 셸 설정 파일을 읽지 않는 것
- [ADR-146](../ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md) — 작업 폴더의 자리
- [ADR-148](../ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) — 작업본 동기화를 두지 않는 것

이하 본문은 당시 결정과 그 근거를 보존한 기록이다.

- **대체된 부분**: 연결값(`CAREER_BACKEND_URL`, `CAREER_BACKEND_TOKEN`)은 [ADR-146](../ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md) 이 커리어 Backend 를 없애며, 작업본 위치의 기본값과 운영 환경과의 동기화 조항은 [ADR-148](../ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) 이 작업본 동기화를 없애며 대체했다. 실행기가 `scripts/` 원본을 번들해 부르고 `.env` 를 읽지 않는 결정은 그대로다.
- **결정**:
  - **로컬 실행기의 원본은 `career-os/scripts/` 에 그대로 둔다.**
    plugin 빌드가 의존성을 포함하고 하위 명령으로 실행기를 고르는 실행 파일 하나(`plugin/dist/career-local.js`)를 만들고, 소스를 고친 사람이 함께 커밋한다.
    plugin 스킬은 `bun --no-env-file "${CLAUDE_PLUGIN_ROOT}/dist/career-local.js" <실행기> ...` 로 부른다.
  - 실행기는 실행 파일 옆의 파일을 런타임에 찾지 않는다. HTML 과 CSS 템플릿은 텍스트 import 로 번들에 넣는다.
  - **연결값은 셸 환경 변수로만 받는다.** 실행기는 MCP 서버와 같은 `CAREER_BACKEND_URL`, `CAREER_BACKEND_TOKEN` 을 읽고 `.env` 를 탐색하지 않는다.
    `bun` 은 cwd 의 `.env` 를 자동으로 읽으므로 `--no-env-file` 로 끈다. 사용자가 연 디렉터리의 `.env` 가 작업본 위치나 동기화 대상을 바꾸지 않게 하려는 것이다.
  - **비공개 작업본(`applications/`, `library/`, `state/`)의 위치는 `CAREER_WORKSPACE_ROOT` 로 받는다.** 없으면 `~/.fos-career/workspace` 다.
  - 스킬이 읽는 프로젝트 근거(회사와 프로젝트별로 실제 한 일)의 위치는 `CAREER_EVIDENCE_DIR` 로 받는다. 없으면 작업본 아래 `evidence/` 다. 저장소에서는 `sources/fos-study/task/` 를 가리키게 설정한다.
  - **운영 환경과의 동기화는 설정이 있을 때만 켜진다.** `CAREER_WORKSPACE_SSH_TARGET` 이 있으면 release 동기화를 거치고, 없으면 작업본 디렉터리만 쓴다.
  - 개인 식별 정보가 담긴 자산(이력서의 회사와 학교 로고)은 번들에 넣지 않고 작업본 `library/` 에서 읽는다.
- **맥락**:
  - ADR-137 의 2단계는 외부 자료 수집기, PDF 출력, 브라우저 조작을 plugin 에 넣고 Claude Code 에서만 돌게 한다.
  - plugin 을 설치한 곳에는 저장소가 없다. 실행기가 저장소 루트를 cwd 로 가정하거나 `import.meta.dir` 기준으로 템플릿과 작업본을 찾으면 설치한 곳에서 실패한다.
  - Claude Code 는 `${CLAUDE_PLUGIN_ROOT}` 를 `SKILL.md` 본문에서만 치환한다. Bash 로 띄운 프로세스에는 그 값도, MCP 서버에 넘긴 env 도 전달되지 않는다.
  - 공고 수집은 공고 수백 건을 Backend 에 올린다. 이 쓰기를 MCP 도구 인자로 넘기면 모델 맥락을 그만큼 쓴다. 그래서 실행기가 Backend 를 직접 부른다.
  - 3단계에서 career-os 가 별도 공개 저장소가 된다. 사용자마다 운영 환경이 다르므로 개인 인프라는 설정으로만 들어가야 한다.
- **대안 기각**:
  - 실행기마다 실행 파일을 따로 만든다: 실행기 하나만 고쳐도 다른 파일은 그대로다. 그러나 `zod` 와 Backend client 가 파일마다 한 벌씩 들어가 커밋하는 번들이 실행기 수만큼 커진다.
  - 실행기 소스를 `plugin/` 아래로 옮긴다: 번들 없이 소스로 실행할 수 있다. 그러나 저장소의 테스트와 Backend 대조 테스트가 같은 코드를 두 경로에서 import 하게 되고, `plugin/` 에 루트 의존성을 다시 설치해야 한다.
  - 실행기를 `plugin/bin/` 에 두어 PATH 로 부른다: 명령이 짧아진다. 그러나 claude.ai 와 Cowork 는 `bin/` 이 있는 plugin 을 설치하지 않는다.
  - 작업본 기본 위치를 `${CLAUDE_PLUGIN_DATA}` 로 둔다: 설정 없이 plugin 전용 경로가 생긴다. 그러나 plugin 을 지우면 그 디렉터리도 지워져 지원 문서가 함께 사라진다.
  - plugin `userConfig` 로 token 을 받는다: 설정 화면이 생긴다. 그러나 민감 값은 스킬 본문과 Bash 에 전달되지 않아 실행기가 읽을 수 없다.
- **결과**:
  - 얻는 것: 저장소 노트북과 plugin 이 같은 실행기 코드를 쓴다. 설치한 곳에 저장소와 `bun install` 이 없어도 실행기가 돈다. 로컬에서도 같은 스킬을 쓴다.
  - 감당할 것: `scripts/` 의 실행기 코드를 고치면 plugin 빌드를 다시 돌려 번들을 함께 커밋한다. 번들은 루트 `bun.lock` 이 고정한 의존성으로 만든다. 설치한 사람은 셸 환경 변수에 연결값을 둔다.
