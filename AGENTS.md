# AGENTS.md

가족용 AI 비서다.
Hermes Agent 를 Agent Runtime 으로 두고 이 저장소는 Control Plane 과 웹, Hermes 에 설치하는 plugin 과 profile 틀을 맡는다.

## 읽기 순서

| 문서 | 언제 보는지 |
| --- | --- |
| [`docs/prd.md`](docs/prd.md) | 제품의 목적과 범위, 범위 밖, 아직 만들지 않은 것 |
| [`docs/code-architecture.md`](docs/code-architecture.md) | 폴더마다 넣는 것과 새 파일의 자리, 모듈의 경계, 사용자와 profile, 에이전트, 대화의 층, 비밀값을 두는 곳 |
| [`docs/features/`](docs/features/README.md) | 영역별 기능 목록과 진행 상태, 기능마다 요구와 화면, Control Plane, Hermes 를 가로지르는 흐름 |
| [`docs/flows/INDEX.md`](docs/flows/INDEX.md) | 여러 기능을 거치는 사용자 여정을 그림 한 장으로 볼 때. 단계마다 기능 문서로 링크한다 |
| [`contracts/README.md`](contracts/README.md) | Control Plane API 의 계약. API 의 경로와 요청, 응답을 바꿀 때 코드보다 먼저 고친다 |
| [`docs/adr/INDEX.md`](docs/adr/INDEX.md) | 되돌리기 어려운 기술 결정의 까닭 |
| [`docs/code-rules/INDEX.md`](docs/code-rules/INDEX.md) | 코드 규칙의 고정 번호, 까닭과 예외, 연결한 검사 |
| [`docs/code-review.md`](docs/code-review.md) | PR 을 리뷰하거나 리뷰 지적의 등급을 정할 때 |
| [`docs/glossary.md`](docs/glossary.md) | 쓰는 말과 쓰지 않는 말을 고를 때 |
| [`backend/AGENTS.md`](backend/AGENTS.md) | Control Plane 을 고칠 때 |
| [`web/AGENTS.md`](web/AGENTS.md) | 화면을 고칠 때 |
| [`hermes/AGENTS.md`](hermes/AGENTS.md) | Hermes 에 설치하는 plugin 과 profile 틀을 고칠 때 |
| [Hermes 계약 목록](hermes/docs/contract/INDEX.md) | Hermes API, profile, 도구의 실제 동작을 확인할 때 |
| [`connectors/AGENTS.md`](connectors/AGENTS.md) | 플러그인과 그 선언 `assistant.json`, 배포 묶음을 고칠 때 |

문서 자리는 [`docs/code-architecture.md`](docs/code-architecture.md#문서를-둘-자리) 가 정하고 [문서 배치 검사](test/repo/doc-files.test.ts) 가 지킨다. 목록은 `scripts/docs/area-index.ts`(기능)와 `adr-index.ts`(ADR)가 만든다.

## 용어

**한 낱말이 한 가지만 가리키게 한다.**

쓰는 말과 쓰지 않는 말의 목록은 [`docs/glossary.md`](docs/glossary.md) 가 갖는다.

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
- **하위 호환을 만들지 않는다.** 아직 운영 단계가 아니라 빨리 만드는 것이 먼저다(사용자 결정 2026-12-24). 옛 데이터를 옮기는 코드, 옛 방식과 새 방식을 함께 돌리는 기간, 옛 API 와 칸을 두지 않고 새 구조로 바로 바꾼다. 옛 코드는 같은 PR 에서 지운다.
  이미 적용된 Flyway 파일은 그대로 두고, 저장된 데이터가 지워지면 PR 본문 맨 위에 적는다. 결제 승인, 비밀값과 개인 정보 보호는 줄이지 않는다.
- 공용 playbook 은 [작업 지식 관리자 기능](docs/features/memory/task-knowledge/README.md#공용-playbook-추가와-수정)으로만 만들고 고친다. 실측한 요령은 코디네이터가 보드에서 사용자 승인을 받은 뒤 반영한다. 실행은 DB 원문을 읽고, `playbook/` 사본은 Git 이력에 쓴다.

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

Hermes 의 동작 계약은 여기 두고, 우리 환경의 값만 비공개 운영 저장소로 보낸다.

## 확인

### 마이그레이션 버전과 ADR 식별자

ADR 의 기준과 모양, 자리는 [`docs/adr/INDEX.md`](docs/adr/INDEX.md) 를 따른다.

### 로컬 검사와 PR

JavaScript 와 TypeScript 의 lint 와 포맷 범위, 고치는 명령은 [`web/AGENTS.md`](web/AGENTS.md) 가 갖는다.

가벼운 로컬 검사 뒤 push 하고 처음부터 Ready PR 로 연다. 전체 CI, 자동 리뷰, 필요한 독립 verify 를 함께 돌리고, 모두 통과하면 바로 머지한다(사용자 결정 2026-12-25).

1. 백엔드와 Hermes 테스트는 로컬에서 미리 통과시키지 않고 Ready 뒤의 전체 CI 로 확인한다(사용자 결정 2026-12-25). 바뀐 동작의 테스트는 지금처럼 함께 쓰고, push 전에 테스트 코드까지 컴파일한다. CI 가 실패하면 그 테스트만 로컬에서 돌려 고친다. 동작을 바꾸면 아래 "동작을 바꾸는 개발의 순서" 에 따라 로컬 실제 검증을 머지 전이나 뒤에 한다. 화면 PR 의 관련 브라우저 테스트는 아래 규칙대로 CI 가 돌린다.
2. push 전에 `node scripts/dev/check-local.ts --fast` 를 돌린다. 공개 정보 검사를 포함한 가벼운 단계만 돈다.
3. push 하고 Ready PR 을 연다. 백엔드와 Hermes 를 포함한 전체 CI 가 바뀐 경로대로 돌고 자동 리뷰가 함께 시작된다. 필수 체크 `required` 는 Ready 의 실행에서만 나온다. 스펙과 설계처럼 문서만 바꾼 PR 은 문서 테스트만 돈다.
   - 아래 "동작을 바꾸는 개발의 순서" 에서 머지 전에 검증하는 PR(결제와 주문, 로그인 비밀번호와 그 저장, 삭제, 권한)은 Draft 로 열고 `검사:전체` 라벨을 붙여 전체 CI 를 미리 돌린다. 로컬 실제 검증을 마치면 Ready 로 바꾼다.
   - 라벨이 없는 Draft 의 CI 는 `public-safe`(공개 정보, PR 크기 경고)와 `quality`(저장소 단위 테스트, 코드 규칙, lint, 포맷, 웹 타입과 테스트)만 돈다.
4. 확인받은 스펙이 있거나 [위험 라벨](docs/code-review.md#위험-라벨마다-더-볼-것)이 붙은 PR 은 열자마자 독립 verify 를 받는다. 그 밖은 구현한 세션이 검증하고 본문에 「같은 세션 검증」 이라고 적는다. 지적은 모아 한 번에 고치고, P1, P2 를 고쳤으면 바뀐 범위만 다시 받는다. 피해가 작은 P2 는 [다음 PR 로 넘긴다](docs/code-review.md#다음-pr-로-넘기는-p2).
5. `위험:금융`, `위험:보안` 라벨이 붙은 Ready PR 은 본문의 `로컬 실제 검증` 절에 `3/3 통과` 같은 통과 횟수가 없으면(표의 칸이면 `3/3`) `quality` 가 실패한다. 화면이나 모델이 걸리지 않으면 절의 첫 줄에 "해당 없음" 과 까닭을 적는다. 라벨이나 본문을 고치면 다시 검사한다.
6. 전체 CI 와 자동 리뷰, 필요한 독립 verify 를 모두 통과하면 머지한다. 코디네이터는 검증을 기다리는 PR 을 머지 큐에 넣지 않는다.

공개 정보 검사는 추적 파일의 지금 내용만 보므로, 커밋 메시지와 앞 커밋에 넣었다 지운 값은 push 전에 직접 확인한다.
CI 가 돌지 못할 때는 `--fast` 대신 `--no-ci` 로 CI 가 맡던 빠른 검사까지 로컬에서 돌린다. 가벼운 단계 뒤의 나머지를 스스로 맥 공용 대기열에 넣으므로 `orch slot heavy` 로 감싸지 않는다.
어느 단계를 돌리고 무엇을 CI 에 넘기는지는 그 스크립트의 머리말이 갖는다.

```bash
# cwd: 저장소 root
node scripts/dev/check-local.ts --fast
```

**전체 브라우저 테스트와 E2E 는 PR 과 main push 에서 돌지 않는다. 화면을 바꾼 Ready PR 은 관련 브라우저 테스트만 CI 에서 돈다.**

1. main 의 전체 검사가 돌린다. main push 의 CI 가 끝났을 때 앞 전체 검사가 시작된 지 한 시간이 넘었으면 저절로 시작하고, 매시간의 예약 실행도 둔다. 같은 커밋이 이미 모두 통과했으면 바로 끝난다. 경로를 지우거나 화면 흐름, 모델 지시문, Hermes toolset 목록을 바꾸는 등 위험한 PR 은 작성자나 코디네이터가 `검사:전체` 라벨을 붙여 머지 전에 돌린다. 라벨을 붙이면 현재 커밋에서 CI 가 다시 시작되고 브라우저 shard 와 E2E 는 경로 판정대로 돈다.
2. 화면(`web/`)이나 화면이 부르는 API 를 바꾼 PR 은 Ready 이면 CI 의 `browser-related` 가 관련 spec 을 골라 두 폭으로 돌리고, 결과를 `required` 가 모은다. 로컬에서 미리 돌릴 필요는 없다. 고른 spec 은 `public-safe` 의 실행 요약에 나온다.
   - 관련 spec 을 찾지 못한 화면 파일이 있으면 실패한다. `검사:전체` 라벨로 전체를 돌린다.
   - 상한을 넘어 빠진 spec 이 있으면 경고가 나온다. 공용 컴포넌트를 고쳤거나 빠진 목록에 이번 변경이 걸리면 `검사:전체` 를 붙인다.
   - 컨트롤러 밖의 백엔드만 고친 PR 은 고르지 않는다. 대화의 진행이나 멈춤처럼 화면에 보이는 동작이 바뀌면 `검사:전체` 를 붙인다.
3. main 의 전체 검사(정기 실행과 수동 실행)의 실패는 `브라우저 실패`, `E2E 실패` 라벨의 이슈로 남는다. 보이는 대로 바로 고친다. 그 사이 열린 PR 이 같은 실패를 이어받기 때문이다.

CI 의 실패를 고칠 때는 그 spec 만 로컬에서 돌린다.

```bash
# cwd: 저장소 root. 실패한 spec 파일 이름을 준다
pnpm --dir web test:browser chat.spec.ts
```

맥에서 기다리지 않으려면 고른 테스트를 push 한 브랜치의 코드로 GitHub 에서 여러 번 돌린다. 결과는 머지 조건이 아니다.
`gh workflow run pick-tests.yml --ref <브랜치> -f kind=backend -f module=app -f filters='*ChatServiceTest' -f repeat=10` (`kind` 는 `browser-service`, `web` 도 받고 `filters` 에 테스트 파일 이름을 준다)

까닭은 [ADR-20261202 / ci-job-selection](docs/adr/ADR-20261202-ci-job-selection.md) 가 갖는다.

공개 정보 검사의 값 목록은 repository secret `PUBLIC_REPO_DENYLIST` 다. `fos-home-infra` 의 목록이 바뀌면 secret 도 다시 넣는다.

## 동작을 바꾸는 개발의 순서

**흐름을 먼저 승인받고, 실제 사이트와 실제 LLM 으로 흐름의 칸마다 검증한다.** 검증을 머지 앞에 두는지 뒤에 두는지는 바꾸는 동작이 정한다(사용자 결정 2026-12-25).

- **머지 전에 검증한다**: 결제와 주문, 로그인 비밀번호와 그 저장, 삭제, 권한을 바꾸는 PR.
- **머지 뒤에 검증한다**: 그 밖의 PR. 독립 verify(대상일 때)와 전체 CI, 자동 리뷰를 통과하면 머지하고, main 으로 띄운 슬롯 하나에서 여러 PR 의 칸을 모아 돌린다. PR 본문에는 남은 칸을 적고, 틀린 칸이 나오면 바로 고치는 PR 을 올린다. `위험:금융`, `위험:보안` 라벨이 붙었으면 남은 칸만으로는 머지할 수 없고, 머지 전에 통과 횟수나 "해당 없음" 의 까닭이 있어야 한다.

머지 전에 검증하는 PR 은 변경 브랜치마다 로컬 슬롯을 띄운다. 서로 충돌하지 않는 PR 은 한 슬롯에 합쳐 돌려도 된다. 사람이 화면에서 로그인하거나 카드를 눌러야 하는 칸은 Google 로그인이 되는 기본 슬롯을 그 브랜치로 띄워 돈다.
문서와 저장소 규칙만 바꾸는 PR 은 이 절을 따르지 않는다.

1. **흐름 승인.** 사용자에게 보이는 흐름이나 모델 판단이 들어가는 흐름을 바꾸면 구현 전에 지금 흐름과 바꿀 흐름의 그림을 사용자에게 보이고 승인받는다. 그림은 [`docs/flows/INDEX.md`](docs/flows/INDEX.md) 의 "흐름 문서의 꼴" 을 따른다.
2. **판단은 LLM 이 하고, 서버는 경로만 설계한다.** 모든 흐름에 적용한다. 서버에 남길 것과 안전 경계, 사용자에게 물을 때, 반례는 [`docs/code-architecture.md`](docs/code-architecture.md#모델-판단을-구조로-정하는-범위) 의 "모델 판단을 구조로 정하는 범위" 가 갖는다.
3. **로컬 실제 검증.** 실제 Control Plane 과 실제 LLM 으로 승인한 흐름의 칸마다(성공, 실패, 사람에게 넘기기, 원래 일로 돌아오기) 돌린다. 브라우저 경로는 실제 Chromium(`browser`)과 실제 사이트로 검증한다. 구매는 주문서까지 실제 사이트로 확인하고, 결제 단추부터는 [모의 가게](docs/features/admin/mock-store/README.md)에서 한 확인도 근거로 인정한다(사용자 결정 2026-12-26). 토큰을 써도 된다. 사이트가 막거나 비정상 접근을 알리면 같은 계정으로 다시 시도하지 않고 멈춘다. 띄우는 법과 시나리오는 [`infra/local/README.md`](infra/local/README.md) 가 갖는다.
   - 모델은 같은 입력에도 답이 달라진다. LLM 판단이 들어가는 칸은 최소 3번 반복해 모두 통과해야 한다. 한 번이라도 틀리면 지시문이나 구조를 고쳐 다시 돈다.
   - 머지 전에 검증하는 PR 은 Ready 로 바꾸기 전에 본문의 `로컬 실제 검증` 절에 돌린 칸, 쓴 모델, 칸마다 반복 횟수와 통과 횟수, 틀린 답의 내용을 채운다.
4. **독립 verify** 대상이면 검증자에게 PR 본문의 `로컬 실제 검증` 절도 건넨다. 머지 전에 검증하는 PR 이면 검증자는 승인한 흐름의 칸마다 통과 근거를 확인한다.
5. **운영 비서의 동작 점검은 평가용 계정으로 한다.** 사용자 계정에는 사용자가 맡긴 일(본인 로그인이나 연결이 꼭 필요한 확인)만 보낸다. 시험 글과 시험용 메일, 할 일을 사용자 계정에 만들지 않는다(사용자 결정 2026-12-24).

## 머지는 PR 로 한다

PR 은 관심사 하나만 담고 층(backend 다음 web 연동)으로 나눈다. Hermes 변경은 backend PR 에 붙여도 되고, 타입이나 라우트 하나는 섞어도 된다. 리팩터링은 이동과 동작 변경의 커밋을 나눈다.

- 단계를 커밋할 때마다 `node scripts/pr/pr-size.mjs origin/main HEAD` 로 크기 등급(A 부터 D)을 잰다. 기준값은 그 스크립트가 갖는다. D 면 다음 단계로 가기 전에 나누고, 나누지 않으면 PR 본문에 `크기 예외: <까닭>` 줄을 쓴다. 예외를 적어도 등급과 `size/D` 라벨은 그대로다. CI 는 크기로 실패하지 않는다.
- 다른 PR 의 브랜치 위에 PR 을 쌓지 않고 main 에서만 연다. 앞 PR 이 필요하면 그 PR 이 머지된 뒤 연다(사용자 결정 2026-12-27).
- 서로 다른 기능을 한 PR 로 합치지 않는다. 머지를 기다리는 동안 생긴 후속 고침은 그 PR 이 만든 결함이 아니면 다음 PR 로 보낸다. 그 PR 이 만든 결함이라도 [피해가 작은 P2](docs/code-review.md#다음-pr-로-넘기는-p2) 는 넘길 수 있다.

## Code Review Rules

코드를 리뷰할 때는 먼저 [코드 리뷰 기준](docs/code-review.md) 을 끝까지 읽고 그 등급과 기준을 따른다.

### PR 본문

[`.github/pull_request_template.md`](.github/pull_request_template.md) 의 양식으로 쓴다(사용자 결정 2026-12-28). 명령으로 만들 때도 같다.

- **이유**: 첫 불릿은 왜 바꿔야 했는지, 마지막 불릿은 "그래서" 로 시작해 무엇을 어떻게 했는지 존댓말로 쓴다.
- **작업 내용**: 맨 위 불릿은 바뀐 영역의 이름이고 다섯까지다. 한 일은 그 아래에 한 줄씩 쓴다. 전과 뒤가 셋 넘게 나오면 표 하나로 쓴다.
- **로컬 실제 검증**: 위험 라벨이 있거나 실제 모델로 확인할 때만 둔다. 마지막 결과만 적고, 통과하지 못했거나 돌리지 않은 칸도 한 줄씩 적는다.
- 커밋마다의 기록, 충돌을 푼 과정, 돌린 테스트의 나열, 건너뛴 규칙은 적지 않는다. 고칠 때는 뒤에 덧붙이지 않고 지금 상태로 다시 쓴다.

## 커밋

한국어로 쓴다.
제목은 `<type>(<범위>): <메시지>` 형식을 쓰고 범위는 `backend`, `web`, `hermes`, `docs`, `infra` 중 하나다.
변경 대상과 달라진 동작을 함께 적는다.

## 이슈

[`.github/ISSUE_TEMPLATE/`](.github/ISSUE_TEMPLATE) 의 양식(결함, 기능과 개선, 리뷰에서 넘긴 지적)으로 쓴다. 명령으로 만들 때도 같다.

- 제목과 첫 문장만 읽어도 무엇이 문제이고 무엇이 달라지는지 알게 쓴다. 코드 이름과 파일 줄은 "위치" 와 "까닭" 에만 적는다.
- 확인한 사실과 짐작을 나눠 적는다. 리뷰나 로그를 그대로 붙이지 않는다.

## 코드 주석은 한국어로 쓴다

주석, Javadoc, 문서는 한국어로 쓰고 식별자, 명령, 경로는 원문 그대로 둔다. `README.md` 를 고치면 `README.en.md` 도 같은 내용으로 고친다([rule-52](docs/code-rules/rule-52.md)).

## 운영

운영 절차는 이 저장소가 갖지 않는다. 비공개 저장소 `fos-home-infra` 가 소유한다.
배포와 확인, Hermes profile 과 스킬 연결이 모두 그쪽에 있다.

그 저장소의 디렉터리 구조도 「공개 저장소」 절에 따라 적지 않는다. 어디를 볼지는 워커에게 지시문으로 준다.
