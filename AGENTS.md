# AGENTS.md

가족용 AI 비서다.
Hermes Agent 를 Agent Runtime 으로 두고 이 저장소는 Control Plane 과 웹, Hermes 에 설치하는 plugin 과 profile 틀을 맡는다.

## 읽기 순서

| 문서 | 언제 보는지 |
| --- | --- |
| [`docs/prd.md`](docs/prd.md) | 제품의 목적과 범위, 범위 밖, 아직 만들지 않은 것 |
| [`docs/code-architecture.md`](docs/code-architecture.md) | 모듈의 경계, 사용자와 profile, 에이전트, 대화의 층, 비밀값을 두는 곳 |
| [`docs/features/`](docs/features/README.md) | 영역별 기능 목록과 진행 상태, 기능마다 요구와 화면, Control Plane, Hermes 를 가로지르는 흐름 |
| [`contracts/README.md`](contracts/README.md) | Control Plane API 의 계약. API 의 경로와 요청, 응답을 바꿀 때 코드보다 먼저 고친다 |
| [`docs/adr/INDEX.md`](docs/adr/INDEX.md) | 되돌리기 어려운 결정과 그 근거 |
| [`docs/code-rules/INDEX.md`](docs/code-rules/INDEX.md) | 코드 규칙의 고정 번호, 까닭과 예외, 연결한 검사 |
| [`backend/AGENTS.md`](backend/AGENTS.md) | Control Plane 을 고칠 때 |
| [`web/AGENTS.md`](web/AGENTS.md) | 화면을 고칠 때 |
| [`hermes/AGENTS.md`](hermes/AGENTS.md) | Hermes 에 설치하는 plugin 과 profile 틀을 고칠 때 |
| [Hermes 계약 목록](hermes/docs/contract/INDEX.md) | Hermes API, profile, 도구의 실제 동작을 확인할 때 |
| [`connectors/AGENTS.md`](connectors/AGENTS.md) | 플러그인과 그 선언 `assistant.json`, 배포 묶음을 고칠 때 |

새 주제는 새 파일 대신 기능 README 의 절로 더한다. 기능 하나는 영역 폴더 아래 기능 폴더 `docs/features/<영역>/<id>/` 하나이고, 지금 동작은 `README.md`, 스펙은 `spec.md`, 설계는 `design.md`, 계획은 `tasks/<계획>/` 에 둔다. README 맨 위 `상태:` 줄이 진행 상태이고 영역 목록은 `node scripts/docs/move-features.ts` 가 만든다.
기능 README, 스펙, 설계가 각각 무엇을 갖는지는 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md)가, 영역과 기능 폴더의 자리는 [ADR-20261201 / feature-areas](docs/adr/ADR-20261201-feature-areas.md)가, 그 밖의 문서 자리와 예외는 [ADR-20261009 / feature-docs](docs/adr/ADR-20261009-feature-docs.md)와 [ADR-20261009 / docs-per-module](docs/adr/ADR-20261009-docs-per-module.md)가 갖는다. `test/repo/doc-files.test.ts`가 지킨다.

## 용어

**한 낱말이 한 가지만 가리키게 한다.**

| 무엇 | 쓰는 말 | 쓰지 않는 말 |
| --- | --- | --- |
| 가족 한 사람 | **사용자** | 구성원, member |
| 사용자들이 모인 단위 | **그룹**, 코드는 `group` | 가족, `family` |
| 관리자가 아닌 권한 등급 | **`MEMBER` 역할** | 구성원 |
| Hermes 쪽 격리 단위 | **profile** | |
| 대화를 시작할 때 고르는 것 | **에이전트** | |
| 사용자를 추가할 때 만드는 profile | **기본 profile** | 구성원 profile |
| 역할용으로 따로 만든 profile | **역할 profile** | |
| 에이전트 실행이 부모와 자식으로 이어진 흐름 | **실행 트리**, 줄여서 **트리** | 실행 나무, 나무 |
| 그 트리의 맨 위 실행 | **루트 실행**, 줄여서 **루트** | 뿌리 |
| 사용자가 해야 하거나 끝나기를 기다리는 일 한 줄 | **할 일**, 코드는 `follow_up` | 추적 목표, 챙길 일 |
| #161 의 Living View. 지금 볼 항목을 고르는 판정(`attention`)이고, 그리던 화면(`/now`)은 지웠다 | **지금 화면의 판정** | Living View |
| `notification` 표의 줄. 웹 푸시로 가고, 기본 대화에는 알림 줄로 남는다 | **알림** | 알림 줄 |
| 대화 안에 끼우는 안내 줄(`SYSTEM` 메시지) | **알림 줄** | |
| 에이전트에게 쥐어 주는 도구 묶음. 플러그인 root 의 `assistant.json` 이 assistant 쪽 정보를 선언한다 | **플러그인**, 코드는 `connector` | 커넥터, 커넥터 에이전트 |
| 사용자가 플러그인 하나에 계정을 연결한 것 | **연결**, 코드는 `connector_connection`. 그 화면(`/connections`)의 제목은 「외부 서비스 연결」, 아래 탭 바와 옆 막대의 곳 이름은 「연결」 | 화면 제목으로 「연결」 |
| 에이전트에 연결을 붙인 것 | **바인딩**, 화면에서는 「붙이기」, 코드는 `agent_connector_binding` | |
| 매 실행에 기억마다 요약 한 줄을 넣는 구역. 옛 이름은 개인 사실 구역이다 | **요약 구역**, 코드는 `MEMORY_FACTS` | 프로필 구역, 사용자 프로필 |
| 한 사용자의 목표, 마감, 작업 선호, 작업 사실을 적은 문서와 그 사이 `[[key]]` 링크. 서비스 공용 **작업 지식**(사이트마다의 작업 순서)과는 한 사용자의 것이라는 점으로 구분한다 | **개인 지식 그래프**, 그 문서 하나는 **지식 문서**, 코드는 `knowledge` | needs wiki, needs |

`MEMBER` 는 코드의 값이므로 그대로 쓰되, 사람을 가리킬 때는 쓰지 않는다.

**이미 적용된 마이그레이션 파일은 용어를 바꾸려고 고치지 않는다.** Flyway 가 주석까지 체크섬에 넣어 운영 기동이 멈춘다.

사용자, profile, 에이전트, 대화가 어떻게 이어지는지는 [`docs/code-architecture.md`](docs/code-architecture.md) 의 「사용자와 profile, 에이전트, 대화」 가 갖는다.

## 지켜야 할 것

- **이 저장소는 공개 저장소다. 홈서버의 운영 정보를 적지 않는다.** 아래 「공개 저장소」 를 본다.
- Hermes core 를 고치지 않는다. profile, API server, plugin hook 만 쓴다.
  고쳐야 할 것 같으면 ADR-001 의 검토 순서를 따른다.
- 비밀값을 데이터베이스에 원문으로 넣지 않는다. 서버 비밀값은 KEK 로 감싸 `server_secret` 에 두고, KEK 는 홈서버 파일에 둔다([ADR-20261120 / server-secret](docs/adr/ADR-20261120-server-secret.md)). 값마다 지금 두는 곳은 [`docs/code-architecture.md`](docs/code-architecture.md) 의 「비밀값을 두는 곳」 이 갖는다.
- 실행할 profile 은 요청자의 바인딩에서만 꺼낸다. 요청 본문이 profile 을 정하지 못한다.
- Memory 접근 권한은 Control Plane 이 정한다. Hermes 내장 memory 도구는 주지 않는다.
  제목만 주입한 항목은 Control Plane 이 응답을 고르는 MCP 도구로만 읽는다.
  실행 밖의 서비스에 Memory 문서를 읽는 경로는 두지 않는다.
- 실행 기록은 실패해도 남긴다.

## 공개 저장소

이 저장소는 누구나 읽는다.

**아래를 어느 파일에도 적지 않는다.** 코드, 문서, `tasks/`, 커밋 메시지, PR 본문이 모두 해당한다.

- 홈서버의 주소와 계정
- 우리가 정한 포트 번호
- 우리가 이름을 정한 컨테이너와 Docker 네트워크
- 컨테이너 안의 마운트 경로와 홈서버의 디렉터리 경로
- 애플리케이션 데이터베이스 이름과 접속 방법
- key 나 토큰을 꺼내는 명령
- 그것들을 조합해 홈서버에서 무언가를 돌리는 명령

key 값 자체를 적지 않는 것은 당연하고, **그것이 어디 있고 어떻게 꺼내는지도 적지 않는다.**

**이 목록에 값을 예시로 적지 않는다.**
무엇을 감추는지 설명하려고 그 값을 적으면 감추려던 것이 공개된다.
종류만 적고 실제 값은 `fos-home-infra` 의 목록이 갖는다.

대신 이렇게 쓴다.

- 무엇을 확인해야 하는지만 적고, 실행 방법은 `fos-home-infra` 를 가리킨다
- 측정한 **결과 수치**는 적어도 된다. 그것을 얻은 명령을 적지 않는 것이다
- 조사 기록은 저장소 밖 세션 임시 폴더에 둔다

### 주제가 아니라 내용으로 나눈다

**Hermes 가 어떻게 동작하는지는 이 저장소가 소유한다.**
[`hermes/docs/contract/INDEX.md`](hermes/docs/contract/INDEX.md) 가 그 자리다.
우리 환경의 값만 비공개 저장소로 간다.

| 성격 | 어디 | 예 |
| --- | --- | --- |
| Hermes 의 동작 계약 | 이 저장소 | 어느 응답의 어느 칸이 무엇을 뜻하는가 |
| 우리 환경의 값 | `fos-home-infra` | 포트, 컨테이너 이름, 경로, 계정 상태 |

`/v1/runs` 가 무엇을 받는지에는 비밀이 없다.
그것을 비공개에 두면 이 저장소를 고치는 사람이 근거를 보지 못한다.

## 작업 단위

**작업 하나는 계획, 구현, 정리를 모두 마쳐야 끝난다.** 정리까지 하지 않은 작업은 끝난 것이 아니다.
남은 워크트리와 브랜치, 세션, 컨테이너는 다음 작업자가 끝난 것과 진행 중인 것을 가리지 못하게 하고 머신의 디스크와 메모리를 붙잡는다.

| 단계 | 하는 일 | 끝난 조건 |
| --- | --- | --- |
| 계획 | 범위와 검증 기준을 정해 `docs/` 와 계획서 자리(`tasks/` 나 `docs/features/<영역>/<id>/tasks/`)에 남긴다 | 구현자가 이 대화 없이 읽고 실행할 수 있다 |
| 구현 | 워크트리 하나에서 브랜치 하나로 만들고 PR 로 머지한다 | 「머지는 PR 로 한다」 의 순서로 PR 이 머지됐다 |
| 정리 | 그 작업이 만든 것을 모두 지운다 | 저장소 밖 도구 `orch`(fos-skills 플러그인의 orch 스킬)의 정리가 끝났고, 위임한 세션을 끝냈다 |

- 한 작업은 PR 하나로 끝나는 크기로 자른다. 구현이 여러 PR 로 나뉘면 PR 마다 작업 하나로 보고 각각 정리한다.
- 정리는 머지 직후에 한다. 다음 작업을 시작하기 전에 끝낸다.
- 머지와 그 뒤 정리는 orch 가 한다. 머지 큐 `orch queue merge` 가 머지하고, `orch queue finish <PR>` 이 그 PR 을 마무리하며, `orch cleanup sweep --apply` 가 머지된 워크트리와 브랜치, 멈춘 임시 컨테이너를 지운다. 무엇을 어떤 순서로 지우는지는 orch 스킬이 갖는다.
- 정리는 워크트리의 `.omc/` 도 함께 지우고 멈추지 않는다. 남길 조사 기록은 머지 전에 `docs/` 나 저장소 밖 세션 임시 폴더로 옮긴다.
- 위임한 에이전트 세션은 띄운 쪽이 회신을 받은 뒤 끝낸다.
- 머지하지 않고 접는 작업은 PR 을 닫고 까닭을 남긴 뒤 워크트리와 브랜치를 직접 지운다.

```bash
# cwd: 저장소 root
orch cleanup sweep --repo "$(pwd)" --apply
```

## tasks 는 구현 문서만 담는다

`tasks/` 는 이 대화를 보지 못한 구현자가 읽고 실행하는 곳이다.
**구현이 끝난 계획서는 그 구현 PR 에서 지운다.**
남겨 두면 다음에 읽는 사람이 끝난 것과 앞으로 할 것을 구분하지 못하고,
이미 바뀐 설계를 그대로 읽는다.
오래 남을 것은 지우기 전에 `docs/` 나 ADR 로 옮긴다.

새 기능의 계획서는 그 기능 폴더 `docs/features/<영역>/<id>/tasks/<계획>/` 에 둔다.
기능에 속하지 않는 정리 작업과 이미 있는 계획은 최상위 `tasks/` 를 쓴다.
두 자리는 구현 문서만 담고 지우는 규칙도 같다. 기능 아래 계획은 `tasks/<계획>/` 폴더만 지우고 `README.md`, `spec.md`, `design.md` 는 남긴다.

조사를 phase 로 만들지 않는다.
조사 절차를 phase 에 적으면 구현 문서에 홈서버 접근 명령이 섞이고,
그 phase 가 끝나도 결론이 어디에 남는지 정해지지 않는다.

조사 결과는 ADR 이나 `docs/` 에 남긴다.
그 결론이 나온 뒤에 구현 계획을 세운다.

`docs/` 와 코드는 계획서를 번호로 가리키지 않는다. 계획서는 지워지고 지난 계획은 git 이력에서 찾는다.

## 확인

### 마이그레이션 버전과 ADR 식별자

새 마이그레이션의 버전 형식과 합칠 때의 규칙은 [`backend/docs/data-schema.md`](backend/docs/data-schema.md) 의 「마이그레이션 작성 규칙」 이 갖는다.

새 ADR 은 그 결정을 지키는 코드가 있는 모듈의 `docs/adr/` 에 만든다(여러 모듈에 걸치면 루트).
둘 곳과 이름, 제목, 링크, 목록 정렬은 [`docs/adr/INDEX.md`](docs/adr/INDEX.md) 의 규칙을 따른다.

### 로컬 검사와 PR

push 전에 `node scripts/dev/check-local.ts --fast` 로 빠른 검사만 돌리고 PR 을 연다.
그 밖의 무거운 검사는 CI 가 돌리므로 로컬에서 기다리지 않는다. 화면 PR 의 브라우저 테스트는 아래 규칙대로 로컬에서 돌린다.
`--fast` 는 바뀐 경로를 CI 와 같은 규칙으로 판정해 CI 가 돌리지 않을 웹 단계와 Gradle 품질 검사를 건너뛰고, 건너뛴 단계를 출력한다. 경로와 상관없이 모두 돌리려면 `--fast --all` 을 쓴다.
공개 정보 검사는 추적 파일의 지금 내용만 보므로, 커밋 메시지와 앞 커밋에 넣었다 지운 값은 push 전에 직접 확인한다.
어느 단계를 돌리고 무엇을 CI 에 넘기는지는 그 스크립트의 머리말이 갖는다.

```bash
# cwd: 저장소 root
node scripts/dev/check-local.ts --fast
```

**무거운 검사(브라우저 shard 와 E2E)는 PR 과 main push 에서 돌지 않는다**(사용자 결정 2026-12-04).

1. main 에서 하루 4번(6시간마다) 도는 정기 실행이 돌린다. 경로를 지우거나 화면 흐름, 모델 지시문, Hermes toolset 목록을 바꾸는 등 위험한 PR 은 작성자나 코디네이터가 `검사:전체` 라벨을 붙여 머지 전에 돌린다. 라벨은 붙인 뒤의 다음 push 부터 적용된다.
2. 화면(`web/`)이나 화면이 부르는 API 를 바꾼 PR 은 PR 을 열기 전에 관련 브라우저 테스트 파일을 로컬에서 데스크톱과 모바일로 돌리고, 돌린 파일과 결과를 PR 본문에 적는다. `--project` 를 주지 않으면 두 폭을 모두 돈다.
3. 정기 실행의 실패는 `브라우저 실패`, `E2E 실패` 라벨의 이슈로 남는다. 보이는 대로 바로 고친다. 그 사이 열린 PR 이 같은 실패를 이어받기 때문이다.

```bash
# cwd: 저장소 root. 바꾼 화면의 spec 파일 이름을 준다
pnpm --dir web test:browser chat.spec.ts
```

규칙과 까닭은 [ADR-20261202 / ci-job-selection](docs/adr/ADR-20261202-ci-job-selection.md) 가 갖는다.

공개 정보 검사의 값 목록은 repository secret `PUBLIC_REPO_DENYLIST` 다. `fos-home-infra` 의 목록이 바뀌면 secret 도 다시 넣는다.

## 머지는 PR 로 한다

한 PR은 관심사 하나만 담는다. 리팩터링은 이동만 하는 커밋과 동작을 바꾸는 커밋을 나눈다.
운영 코드의 변경 줄 상한과 계산은 `scripts/pr/pr-size.mjs` 가 갖는다. 넘으면 설계와 구현을 함께 담은 단계별 PR로 나눈다. 스크립트가 경계 후보를 보이고, `check-local.ts --fast` 도 크기를 잰다.
구현 중에는 Claude Code hook(`.claude/settings.json`)이 commit 마다 크기를 재서 상한의 80% 이상이면 에이전트에게 알린다. 그 안내를 받으면 남은 phase 를 이 PR 에 넣지 않고 계획서 deferred 와 PR 본문 「남은 범위」 로 미룬다. 판정과 안내 문구는 `scripts/pr/pr-size-hook.mjs` 가 갖는다.
`규모:예외` 라벨은 사람이나 코디네이터만 붙인다. 구현 워커는 스스로 붙이지 않는다.

PR 은 처음부터 Ready 로 연다(`--draft` 를 쓰지 않는다). main 에 로컬에서 바로 머지하지 않는다.
기능 루프의 spec 과 technical-design PR(`docs/features/<영역>/<id>/spec.md`, `design.md`)은 결정을 다 닫았으면 아래 독립 verify 순서대로 통과한 뒤 PR 을 열고, 사용자의 재승인을 기다리지 않고 구현 없이 머지한다(사용자 결정 2026-11-26). 근거는 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md) 의 개정 줄이 갖는다.
**그 밖에는 계획서만으로 PR 을 열지 않는다.** 계획서(`tasks/`, `docs/features/<영역>/<id>/tasks/`)와 그 밖의 ADR, 설계 문서는 구현과 한 브랜치에서 끝낸 뒤 한 PR 로 올린다.
한 PR 이 너무 커지면 구현을 단계별 PR 로 나누되, 각 PR 이 그 단계의 계획과 구현을 함께 담는다.

Ready 로 열면 PR CI 와 Codex 리뷰가 함께 시작된다. 독립 verify 를 받는 PR 은 아래 순서대로 PR 을 열기 전에 검증을 받고, 그 밖의 PR 은 CI 가 통과하면 검증을 받는다. main 은 충돌이 났거나 머지 큐·코디네이터가 요청할 때만 합친다. 머지 직전 최신화는 큐가 한다. 별도 리뷰 에이전트는 띄우지 않는다.
독립 verify(대화를 모르는 하위 에이전트)는 기능 루프를 쓴 PR(확인받은 스펙이 있는 PR)과 위험 라벨이 하나라도 붙은 PR 만 받는다. 작성자는 PR 을 열기 전에 변경 파일을 `node scripts/pr/pr-risk-labels.ts` 에 인자나 표준 입력으로 넘겨 나온 위험 라벨을 붙인다. 라벨은 그 영역을 건드렸다는 표시가 아니라 계약이나 권한처럼 되돌리기 어려운 것이 바뀔 수 있다는 표시라서, 경로 규칙은 그런 파일만 잡는다(예: `위험:Hermes연동` 은 Control Plane 과 Hermes 사이의 계약 파일만 본다). 위험 라벨은 머지 규칙을 바꾸지 않는다. 근거와 버린 대안은 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md) 의 4절이 갖는다(사용자 결정 2026-11-02, 2026-11-03, 2026-11-30, 2026-12-02). 독립 verify 를 받는 PR 은 verify 를 통과한 뒤에 연다(사용자 결정 2026-12-02).
1. 작성자는 구현과 개발 테스트, `check-local.ts --fast` 를 마치고 브랜치를 push 한다. PR 은 아직 열지 않는다.
2. 코디네이터가 그 브랜치 head 에 독립 verify 를 띄운다. PR 이 없으므로 verify 는 결과를 댓글 대신 코디네이터에게 보고한다.
3. 막는 지적이 있으면 작성자가 고쳐 push 하고, 바뀐 범위만 다시 verify 한다.
4. 통과하면 작성자가 PR 을 Ready 로 열고 본문에 verify 결과 요약을 넣는다. 머지 보류 줄은 넣지 않는다.

그 밖의 PR 은 구현한 세션이 verify 절차(인수 조건 대조, 검사 재실행, diff 읽기)를 스스로 하고 PR 본문에 「같은 세션 검증」 이라고 적는다.
인수 조건이 없는 PR(저장소 규칙만 바꾸는 PR 등)은 사람이나 코디네이터가 머지 전에 diff 를 읽는다.
`머지 보류:` 줄은 verify 가 아닌 다른 까닭으로 머지를 붙잡을 때 쓴다(예: `머지 보류: PR2 배포 대기`, 운영 복구 대기). 머지 큐와 자동 머지는 이 줄이 있으면 머지하지 않는다. 이 줄이 있으면 워크플로가 필수 검사 `merge-hold`를 보고하지 않아 GitHub에서 대기로 표시되고 머지 버튼이 잠긴다. 까닭이 풀리면 줄을 넣은 사람이 지운다.
Codex 는 스스로 리뷰를 시작하지 않는다. Ready 로 열면 상주 루프가 곧 `@codex review` 를 요청하고 Codex 가 CI 와 함께 리뷰한다. 루프 밖에서 연 PR 은 작성자가 그 댓글을 한 번 단다. 리뷰 반영 뒤에는 다시 부르지 않는다. 순서와 근거는 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md) 가 갖는다.
**리뷰는 등급과 상관없이 모든 지적에 답하고 한 번 반영한다.** 고친 뒤 `/review` 로 리뷰를 다시 돌리지 않는다.
PR 을 연 뒤 리뷰 반영이나 main 합치기로 코드가 바뀌면 verify 전체를 다시 돌리지 않는다. 바뀐 범위의 개발 테스트와 CI 만 다시 통과시킨다.
등급별 처리는 이렇다. P0, P1, P2 는 머지 전에 고친다. P3 은 고치거나, 고치지 않는 까닭을 스레드에 회신한다. 답한 스레드는 resolve 한다.
리뷰 기준은 아래 「Code Review Rules」를 따른다.

머지 직전에 필수 검사가 통과해야 한다. 최신 main 을 포함한 head 의 통과가 기본이고, 아래 조건이면 직전 CI 결과를 쓴다. 브랜치 보호의 `strict` 는 켜지 않았으므로 확인은 `node scripts/pr/merge-ready.mjs <PR>` 가 한다.
CI 뒤 main 에 들어온 커밋이 이 PR 과 같은 파일을 고치지 않았고, 빌드와 의존성 파일, CI 판정 파일(그 옆 테스트 파일은 빼고)을 건드리지 않았고, 마이그레이션 같은 한 묶음의 파일을 PR 과 main 이 둘 다 바꾸지 않았으면 다시 합치지 않는다. 판정과 경로 목록은 그 스크립트가 갖는다.
필수가 아닌 `claude-review` 만 실패한 `UNSTABLE` 은 머지할 수 있다. 스크립트가 출력한 `head:` 의 해시로 고정해 `--match-head-commit` 으로 머지하고, 이력을 한 줄로 합치지 않는다.
머지한 뒤에는 위 「작업 단위」 의 정리를 한다.
GitHub Actions 장애로 CI 가 돌지 못하면 머지 전에 인자 없이 `node scripts/dev/check-local.ts` 를 돌려 전체 통과를 확인한다.

## Code Review Rules

<!-- orch-fragment: code-review begin -->
변경 사항을 검토하고 Codex 배지 P0~P3 에 해당하는 지적을 모두 보고한다. P0·P1·P2 는 머지를 막고 P3 은 개선을 권장한다.

| 등급 | 뜻 |
| --- | --- |
| P0 | 비밀값이 이미 노출되거나 운영 데이터가 넓게 손실되는 등 즉시 조치해야 할 결함 |
| P1 | 주요 흐름이 실패하거나 권한 경계가 깨지거나, 운영 서비스가 중단되거나 되돌릴 수 없는 운영 쓰기가 일어나거나, 공개 저장소에 비공개 운영 정보(호스트, 내부 경로, 계정 이름)가 들어가는 등 영향이 큰 결함 |
| P2 | 특정 조건에서 잘못된 결과가 나오거나 중요한 회귀를 검사가 잡지 못하는 등 머지 전에 고쳐야 할 결함 |
| P3 | 가독성, 유지보수 편의, 선택할 수 있는 개선 제안 |

각 지적에는 파일과 줄 번호, 실패하는 상황, 고칠 방향을 한국어로 쓴다. 개선 제안은 실패 상황 대신 무엇이 나아지는지 적는다.

Codex 배지를 달지 못하는 리뷰어는 지적 첫 줄을 등급 표시로 시작한다. 표시는 `🔴 **P0**`, `🟠 **P1**`, `🟡 **P2**`, `🔵 **P3**` 이다.
<!-- orch-fragment: code-review end -->

### 특히 볼 것

- 공개 저장소에 들어간 홈서버 운영 정보(위 등급 표의 P1)는 파일과 줄, 정보 종류만 적어 보고한다. 리뷰 본문과 댓글에 그 값을 옮기지 않는다. 리뷰도 공개된다.
- 자동 검사(ArchUnit, Checkstyle, ESLint, 테스트, 스크립트)가 이미 막는 규칙은 다시 지적하지 않는다. 규칙 문서의 `## 리뷰가 보는 것` 절이 도구가 보지 못하는 부분을 가리킨다. 지적에 걸린 규칙이 있으면 문제 설명 앞에 `[rule-N]` 을 단다.
- 규칙의 까닭과 예외는 [`docs/code-rules/INDEX.md`](docs/code-rules/INDEX.md) 에서 찾는다. 리뷰에서 특히 볼 규칙은 아래와 같다.

| 검토 대상 | 규칙 |
| --- | --- |
| 기존 위반과 기준 갱신 | rule-34, rule-45 |
| 공개 정보와 권한 | rule-46, rule-47, rule-48, rule-49 |
| 스키마와 MySQL 쿼리 | rule-50, rule-51 |
| 용어·주석·문서 수명과 버전 표기 | rule-52, rule-53, rule-91 |
| 서버 HTTP와 테스트 설정 | rule-54 |
| 브라우저 API 경계 | rule-55 |
| 테마·외부 본문·화면 문구 | rule-56, rule-57, rule-58 |
| Node import와 브라우저 테스트 | rule-59, rule-60, rule-61, rule-62 |
| Hermes 변경과 호환성 | rule-63, rule-64, rule-65, rule-66, rule-67 |
| 동시 갱신과 입력 수명 | rule-68, rule-69 |
| 하위 기능과 admin의 경계, dto와 도우미의 소속 | rule-84 |

- 실제 회귀는 이렇게 확인한다. fake Hermes 의 실제 응답 모양은 rule-64, 요청 경합과 오래된 엔티티 덮어쓰기는 rule-68, 레이아웃 이동과 입력창 재생성은 rule-69, 타이밍에 기대는 테스트는 rule-60 을 본다. 문서와 구현의 차이와 ADR 대체 표시는 rule-53 에 연결한다.
- 새 `CREATE TABLE` 은 본체와 1:N 관계이거나, 바뀌지 않아야 하는 감사 기록이거나, 본체와 수명이 다른지 본다. 단순한 1:1 값이면 본체 컬럼과 전용 `UPDATE` 로 처리해야 한다. 기준은 [`backend/docs/data-schema.md`](backend/docs/data-schema.md) 의 「테이블을 추가하는 기준」 이 갖는다.
- 새 판단용 enum 이나 판단 분류 컬럼은 Control Plane 의 안전 판정에 필요한지 본다. 나머지 판단은 모델 출력의 자유 칸이나 JSON 으로 받는다. 기준은 [`docs/code-architecture.md`](docs/code-architecture.md) 의 「모델 판단을 구조로 정하는 범위」 가 갖는다.
- 테이블과 판단 구조의 지침 위반은 P3 을 기본으로 하고, 실제 결함의 영향이 있으면 등급 표에 따라 올린다.
- 지적하지 않는 것: 이번 diff 가 만들지 않은 가정 위의 결함(앞으로 그런 코드가 생기면 문제가 된다는 지적), 동작에 영향이 없는 표기 정렬, `docs/` 의 측정 기록에 적힌 실제 모델 이름.

## 커밋

한국어로 쓴다.
제목은 `<type>(<범위>): <메시지>` 형식을 쓰고 범위는 `backend`, `web`, `hermes`, `docs`, `infra` 중 하나다.
변경 대상과 달라진 동작을 함께 적는다.

## 코드 주석은 한국어로 쓴다

이 저장소를 읽는 사람이 한국어 사용자다.
주석과 Javadoc 을 한국어로 쓰고, 코드 식별자와 타입과 라이브러리 이름과 명령과 경로는 원문 그대로 둔다.
문서도 한국어로 쓴다. 예외는 하나다. 루트 `README.md` 만 영어로 쓰고 `README.ko.md` 와 같은 내용을 유지한다.

## 운영

운영 절차는 이 저장소가 갖지 않는다. 비공개 저장소 `fos-home-infra` 가 소유한다.
배포와 확인, Hermes profile 과 스킬 연결이 모두 그쪽에 있다.

그 저장소의 디렉터리 구조도 「공개 저장소」 절에 따라 적지 않는다. 어디를 볼지는 워커에게 지시문으로 준다.

### 배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다

배포 확인 항목은 운영 저장소가 갖는다.

**테스트가 모두 통과해도 운영에서 동작하지 않을 수 있다.**
가짜 Hermes 가 실제와 다른 형태를 보내도록 쓰여 있으면 테스트는 통과한다.
그래서 사용자에게 보이는 대화 동작을 바꾼 기능 PR 은 `backend/src/main/resources/quality/bundles/` 의 자기 기능 묶음 파일(묶음 id 는 기능 폴더 id)에 문항을 더한다.
배포한 뒤 코디네이터가 관리자 「품질」 화면의 「지금 돌리기」 나 `scripts/dev/run-eval.ts --bundle <id>` 로 그 묶음을 평가 전용 사용자로 돌려 결과를 기능 완료 증거에 남긴다.
대화 확인을 사람 계정으로 하지 않는다.

묶음 문항으로 할 수 없는 확인만 사람 계정으로 실제 실행을 한 번 왕복시켜 보고, 그 까닭을 PR 본문에 적는다.
사람이 직접 계정을 연결해야 하는 플러그인, 실제 브라우저나 기기에서만 보이는 동작이 여기에 든다. Hermes 와 주고받는 것을 바꿨는데 묶음 문항이 그 길을 타지 않을 때도 같다.
묶음 파일 형식과 판정은 [`docs/features/admin/agent-quality/design.md`](docs/features/admin/agent-quality/design.md) 의 「묶음 파일」 과 「판정」 이 갖는다.
