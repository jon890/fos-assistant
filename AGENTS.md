# AGENTS.md

가족용 AI 비서다.
Hermes Agent 를 Agent Runtime 으로 두고 이 저장소는 Control Plane 과 웹, Hermes 에 설치하는 plugin 과 profile 틀을 맡는다.

## 읽기 순서

| 문서 | 언제 보는지 |
| --- | --- |
| [`docs/prd.md`](docs/prd.md) | 제품의 목적과 범위, 범위 밖, 아직 만들지 않은 것 |
| [`docs/code-architecture.md`](docs/code-architecture.md) | 모듈의 경계, 사용자와 profile, 에이전트, 대화의 층, 비밀값을 두는 곳 |
| [`docs/features/`](docs/features/README.md) | 영역별 기능 목록과 진행 상태, 기능마다 요구와 화면, Control Plane, Hermes 를 가로지르는 흐름 |
| [`docs/flows/INDEX.md`](docs/flows/INDEX.md) | 여러 기능을 거치는 사용자 여정을 그림 한 장으로 볼 때. 단계마다 기능 문서로 링크한다 |
| [`contracts/README.md`](contracts/README.md) | Control Plane API 의 계약. API 의 경로와 요청, 응답을 바꿀 때 코드보다 먼저 고친다 |
| [`docs/adr/INDEX.md`](docs/adr/INDEX.md) | 되돌리기 어려운 결정과 그 근거 |
| [`docs/code-rules/INDEX.md`](docs/code-rules/INDEX.md) | 코드 규칙의 고정 번호, 까닭과 예외, 연결한 검사 |
| [`docs/glossary.md`](docs/glossary.md) | 쓰는 말과 쓰지 않는 말을 고를 때 |
| [`backend/AGENTS.md`](backend/AGENTS.md) | Control Plane 을 고칠 때 |
| [`web/AGENTS.md`](web/AGENTS.md) | 화면을 고칠 때 |
| [`hermes/AGENTS.md`](hermes/AGENTS.md) | Hermes 에 설치하는 plugin 과 profile 틀을 고칠 때 |
| [Hermes 계약 목록](hermes/docs/contract/INDEX.md) | Hermes API, profile, 도구의 실제 동작을 확인할 때 |
| [`connectors/AGENTS.md`](connectors/AGENTS.md) | 플러그인과 그 선언 `assistant.json`, 배포 묶음을 고칠 때 |

문서 자리는 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md), [ADR-20261201 / feature-areas](docs/adr/ADR-20261201-feature-areas.md), [ADR-20261206 / flow-docs](docs/adr/ADR-20261206-flow-docs.md) 가 정하고 [문서 배치 검사](test/repo/doc-files.test.ts) 가 지킨다. 영역 목록은 `node scripts/docs/area-index.ts` 가 만든다.

## 용어

**한 낱말이 한 가지만 가리키게 한다.**

쓰는 말과 쓰지 않는 말의 표는 [`docs/glossary.md`](docs/glossary.md) 가 갖는다.

## 지켜야 할 것

- **이 저장소는 공개 저장소다. 운영 정보를 적지 않는다.** 아래 「공개 저장소」 를 본다.
- Hermes core 를 고치지 않는다. profile, API server, plugin hook 만 쓴다.
  고쳐야 할 것 같으면 ADR-001 의 검토 순서를 따른다.
- 비밀값을 데이터베이스에 원문으로 넣지 않는다. 서버 비밀값은 KEK 로 감싸 `server_secret` 에 두고, KEK 는 운영 서버의 파일에 둔다([ADR-20261120 / server-secret](docs/adr/ADR-20261120-server-secret.md)). 값마다 지금 두는 곳은 [`docs/code-architecture.md`](docs/code-architecture.md) 의 「비밀값을 두는 곳」 이 갖는다.
- 실행할 profile 은 요청자의 바인딩에서만 꺼낸다. 요청 본문이 profile 을 정하지 못한다.
- Memory 접근 권한은 Control Plane 이 정한다. Hermes 내장 memory 도구는 주지 않는다.
  제목만 주입한 항목은 Control Plane 이 응답을 고르는 MCP 도구로만 읽는다.
  실행 밖의 서비스에 Memory 문서를 읽는 경로는 두지 않는다.
- 실행 기록은 실패해도 남긴다.
- 공용 playbook 은 [작업 지식 관리자 기능](docs/features/memory/task-knowledge/README.md#공용-playbook-추가와-수정)으로만 만들고 고친다. 실측한 요령은 코디네이터가 보드에서 사용자 승인을 받은 뒤 반영한다. 실행은 DB 원문을 읽고, `playbook-history/` 사본은 Git 이력에 쓴다.

## 공개 저장소

이 저장소는 누구나 읽는다.

**아래를 어느 파일에도 적지 않는다.** 코드, 문서, `tasks/`, 커밋 메시지, PR 본문이 모두 해당한다.

- 운영 서버의 주소와 계정
- 우리가 정한 포트 번호
- 우리가 이름을 정한 컨테이너와 Docker 네트워크
- 컨테이너 안의 마운트 경로와 운영 서버의 디렉터리 경로
- 애플리케이션 데이터베이스 이름과 접속 방법
- key 나 토큰을 꺼내는 명령
- 그것들을 조합해 운영 서버에서 명령을 실행하는 방법

**key 와 토큰의 값, 위치, 꺼내는 방법을 적지 않는다.**

**이 목록에 값을 예시로 적지 않는다.**
무엇을 감추는지 설명하려고 그 값을 적으면 감추려던 것이 공개된다.
종류만 적고 실제 값은 `fos-home-infra` 의 목록이 갖는다.

대신 이렇게 쓴다.

- 무엇을 확인해야 하는지만 적고, 실행 방법은 `fos-home-infra` 를 가리킨다
- 측정한 **결과 수치**는 적어도 된다. 그것을 얻은 명령을 적지 않는 것이다
- 조사 기록은 저장소 밖 세션 임시 폴더에 둔다

### 주제가 아니라 내용으로 나눈다

Hermes 의 동작 계약은 [Hermes 계약 목록](hermes/docs/contract/INDEX.md) 이 갖고, 우리 환경의 값만 비공개 운영 저장소로 보낸다.

## 확인

### 마이그레이션 버전과 ADR 식별자

새 ADR 을 둘 모듈과 이름, 제목, 링크, 목록 정렬은 [`docs/adr/INDEX.md`](docs/adr/INDEX.md) 의 규칙을 따른다.

### 로컬 검사와 PR

JavaScript 와 TypeScript 의 lint 와 포맷 범위, 고치는 명령은 [`web/AGENTS.md`](web/AGENTS.md) 가 갖는다.

push 전에 `node scripts/dev/check-local.ts --fast` 를 돌린다. 동작을 바꾸면 PR 을 열기 전에 아래 "동작을 바꾸는 개발의 순서" 에 따라 로컬 실제 검증도 마친다.
화면 PR 의 브라우저 테스트는 아래 규칙대로 로컬에서 돌린다. 그 밖의 무거운 검사는 CI 가 돌린다.
공개 정보 검사는 추적 파일의 지금 내용만 보므로, 커밋 메시지와 앞 커밋에 넣었다 지운 값은 push 전에 직접 확인한다.
어느 단계를 돌리고 무엇을 CI 에 넘기는지는 그 스크립트의 머리말이 갖는다.

```bash
# cwd: 저장소 root
node scripts/dev/check-local.ts --fast
```

**무거운 검사(브라우저 shard 와 E2E)는 PR 과 main push 에서 돌지 않는다.**

1. main 정기 실행이 돌린다. 경로를 지우거나 화면 흐름, 모델 지시문, Hermes toolset 목록을 바꾸는 등 위험한 PR 은 작성자나 코디네이터가 `검사:전체` 라벨을 붙여 머지 전에 돌린다. 라벨을 붙이면 현재 커밋에서 CI 가 다시 시작되고 브라우저 shard 와 E2E 는 경로 판정대로 돈다.
2. 화면(`web/`)이나 화면이 부르는 API 를 바꾼 PR 은 PR 을 열기 전에 관련 브라우저 테스트 파일을 로컬에서 데스크톱과 모바일로 돌리고, 돌린 파일과 결과를 PR 본문에 적는다. 두 폭에서 돌리는 테스트의 구분은 [`web/AGENTS.md`](web/AGENTS.md#검사) 의 "검사" 가 갖는다.
3. 정기 실행의 실패는 `브라우저 실패`, `E2E 실패` 라벨의 이슈로 남는다. 보이는 대로 바로 고친다. 그 사이 열린 PR 이 같은 실패를 이어받기 때문이다.

```bash
# cwd: 저장소 root. 바꾼 화면의 spec 파일 이름을 준다
pnpm --dir web test:browser chat.spec.ts
```

규칙과 까닭은 [ADR-20261202 / ci-job-selection](docs/adr/ADR-20261202-ci-job-selection.md) 가 갖는다.

공개 정보 검사의 값 목록은 repository secret `PUBLIC_REPO_DENYLIST` 다. `fos-home-infra` 의 목록이 바뀌면 secret 도 다시 넣는다.

## 동작을 바꾸는 개발의 순서

**흐름을 먼저 승인받고, PR 을 열기 전에 변경 브랜치로 띄운 로컬 스택에서 실제 사이트와 실제 LLM 으로 흐름의 칸마다 검증한다.**
변경 브랜치마다 로컬 슬롯을 띄운다. 사람이 화면에서 로그인하거나 카드를 눌러야 하는 칸은 Google 로그인이 되는 기본 슬롯을 그 브랜치로 띄워 돈다.
문서와 저장소 규칙만 바꾸는 PR 은 이 절을 따르지 않는다.

1. **흐름 승인.** 사용자에게 보이는 흐름이나 모델 판단이 들어가는 흐름을 바꾸면 구현 전에 지금 흐름과 바꿀 흐름의 그림을 사용자에게 보이고 승인받는다. 그림은 [`docs/flows/INDEX.md`](docs/flows/INDEX.md) 의 "흐름 문서의 꼴" 을 따른다.
2. **판단은 LLM 이 하고, 서버는 경로만 설계한다.** 모든 흐름에 적용한다. 서버에 남길 것과 안전 경계, 사용자에게 물을 때, 반례는 [`docs/code-architecture.md`](docs/code-architecture.md#모델-판단을-구조로-정하는-범위) 의 "모델 판단을 구조로 정하는 범위" 가 갖는다.
3. **로컬 실제 검증.** 실제 Control Plane 과 실제 LLM 으로 승인한 흐름의 칸마다(성공, 실패, 사람에게 넘기기, 원래 일로 돌아오기) 돌린다. 브라우저 경로는 실제 Chromium(`browser-image`)과 실제 사이트로 검증한다. 토큰을 써도 된다. 사이트가 막거나 비정상 접근을 알리면 같은 계정으로 다시 시도하지 않고 멈춘다. 띄우는 법과 시나리오는 [`infra/local/README.md`](infra/local/README.md) 가 갖는다.
   - 모델은 같은 입력에도 답이 달라진다. LLM 판단이 들어가는 칸은 최소 3번 반복해 모두 통과해야 한다. 한 번이라도 틀리면 지시문이나 구조를 고쳐 다시 돈다.
   - PR 을 열기 전에 본문의 `로컬 실제 검증` 절에 돌린 칸, 쓴 모델, 칸마다 반복 횟수와 통과 횟수, 틀린 답의 내용을 채운다.
4. **독립 verify** 대상이면 검증자에게 PR 본문 초안의 `로컬 실제 검증` 절도 건넨다. 검증자는 승인한 흐름의 칸마다 통과 근거를 확인한다.

## 머지는 PR 로 한다

PR 은 관심사 하나만 담고 층(backend 다음 web 연동)으로 나눈다. 리팩터링은 이동만 하는 커밋과 동작을 바꾸는 커밋을 나눈다. Ready 로 여는 순서, 독립 verify 대상, 리뷰 반영은 [ADR-20261102 / feature-loop](docs/adr/ADR-20261102-feature-loop.md#결정) 4~6절이 갖는다.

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

- 공개 저장소에 들어간 비공개 운영 정보(위 등급 표의 P1)는 파일과 줄, 정보 종류만 적어 보고한다. 리뷰 본문과 댓글에 그 값을 옮기지 않는다. 리뷰도 공개된다.
- 자동 검사(ArchUnit, Checkstyle, oxlint, 테스트, 스크립트)가 이미 막는 규칙은 다시 지적하지 않는다. 규칙 문서의 `## 리뷰가 보는 것` 절이 도구가 보지 못하는 부분을 가리킨다. 지적에 걸린 규칙이 있으면 문제 설명 앞에 `[rule-N]` 을 단다.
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
- 새 사이트별 분기 코드(도메인 목록, 사이트별 셀렉터, 사이트 이름 조건)는 플러그인 안이라도 지적한다. 화면이나 응답을 모델에 주어 판단하게 하고 사이트 요령은 작업 지식 playbook 에 적어야 한다. 안전 경계에 쓰는 목록은 예외다. 안전 경계와 기준은 같은 절이 갖는다.
- 서버가 모델 판단을 대신하거나 덮어쓰는 새 코드와, 모델이 읽은 글을 화면이 고정 문구로 가리는 새 코드를 지적한다. 기준과 예외는 같은 절이 갖는다.
- 테이블과 판단 구조, 사이트별 분기, 모델 판단 대신하기와 고정 문구의 지침 위반은 P3 을 기본으로 하고, 실제 결함의 영향이 있으면 등급 표에 따라 올린다.
- 지적하지 않는 것: 이번 diff 가 만들지 않은 가정 위의 결함(앞으로 그런 코드가 생기면 문제가 된다는 지적), 동작에 영향이 없는 표기 정렬, `docs/` 의 측정 기록에 적힌 실제 모델 이름.

## 커밋

한국어로 쓴다.
제목은 `<type>(<범위>): <메시지>` 형식을 쓰고 범위는 `backend`, `web`, `hermes`, `docs`, `infra` 중 하나다.
변경 대상과 달라진 동작을 함께 적는다.

## 코드 주석은 한국어로 쓴다

주석, Javadoc, 문서는 한국어로 쓰고 식별자, 명령, 경로는 원문 그대로 둔다. `README.md` 를 고치면 `README.en.md` 도 같은 내용으로 고친다([rule-52](docs/code-rules/rule-52.md)).

## 운영

운영 절차는 이 저장소가 갖지 않는다. 비공개 저장소 `fos-home-infra` 가 소유한다.
배포와 확인, Hermes profile 과 스킬 연결이 모두 그쪽에 있다.

그 저장소의 디렉터리 구조도 「공개 저장소」 절에 따라 적지 않는다. 어디를 볼지는 워커에게 지시문으로 준다.
