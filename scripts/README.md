# scripts

스크립트는 부르는 쪽에 따라 폴더를 나눈다. 스크립트마다 하는 일과 사용법은 각 파일의 머리말이 갖는다.

- `dev/`: 사람과 에이전트가 직접 돌리는 입구다. push 전 로컬 검사와 배포 뒤 평가 묶음 돌리기(`run-eval.ts`)를 맡는다. 머지 뒤 작업 정리는 orch 스킬의 "머지와 정리" 절을 따른다. `cloud-session-setup.ts` 만 `.claude/settings.json` 의 `SessionStart` 훅이 부르며, Claude 클라우드 세션에서 `.tool-versions` 의 도구를 설치하고 서버 라이브러리를 받는다.
- `checks/`: 개별 검사와 품질 검사 보조 도구를 둔다. CI 와 사람이 직접 부르거나 `dev/check-local.ts` 가 묶어서 부른다.
- `ci/`: CI job 만 부른다. 브라우저 검사의 shard 와 재시도, PR 에서만 도는 검사처럼 CI 환경을 전제로 한다.
- `pr/`: PR 의 규모를 다룬다. CI 의 `public-safe` job 과 PR 작성자가 부른다. 위험 라벨은 작성자가 `docs/code-review.md` 의 표로 고른다. 머지 보류와 머지 판정은 orch 머지 큐가 한다.
- `docs/`: 기능 문서와 ADR 의 목록 도구다. `area-index.ts` 가 기능 README 에서 기능 목록과 영역 목록을 다시 만든다. 영역은 `feature-areas.json` 이 갖는다. `adr-index.ts` 는 ADR 문서에서 ADR 목록을 다시 만들고, 문서의 모양은 `adr-docs.ts` 가 갖는다.

Claude 클라우드 세션에서는 웹 의존성을 설치하면 `dev/check-local.ts --fast`, 서버 대상 테스트, Hermes Python 테스트, 미리 설치된 Chromium 을 쓰는 브라우저 테스트가 돈다. Python 테스트의 패키지는 직접 설치한다.
Docker daemon 은 떠 있지 않다. MySQL 테스트는 `dockerd` 를 백그라운드로 띄운 뒤 돌린다.
Maven Central 은 클라우드의 요청을 자주 제한하고, 그때 있는 파일에도 404 를 준다. 훅이 Gradle 에 공식 미러를 먼저 쓰게 하므로 `~/.gradle/init.d` 의 스크립트를 지우지 않는다.

로컬 실제 검증 스택과 그 위에서 `dev/local-regress.ts` 로 돌리는 시나리오 회귀는 [로컬 실제 검증 스택 안내](../infra/local/README.md) 를 본다.

## 평가 시작 번호 다시 확인

`dev/run-eval.ts` 는 처음 실행할 때 인증된 관리자와 설치별 비공개 보관함에 시작 번호를 적은 뒤 요청한다. 같은 보관함에서 다음 명령은 기존 번호의 결과만 읽는다. `--resume` 은 보관한 번호로 조회만 하고, 앞 평가가 끝났음을 읽은 뒤 다음 평가를 명시하고 싶으면 `--new` 와 평가 조건을 준다. 조회 404, 응답 오류, 손상된 보관함은 모두 새 시작을 막는다. 접수 여부를 모르는 앞 번호를 지우거나 다른 보관함으로 바꾸어 다시 보내지 않는다. 시작 번호 도입 전에 응답을 잃은 평가는 이 방법으로 다시 확인할 수 없다.

보관함은 사용자 상태 폴더(`XDG_STATE_HOME`, 없으면 홈 아래 상태 폴더)에 두며 다른 설치와 관리자와는 나누어 둔다. 주소나 토큰, 평가 조건 원문은 적지 않는다. 다른 사용자가 옮기거나 지울 수 없고 심볼릭 링크가 아닌 폴더만 쓰며, 새 번호를 보내기 전에 조상 폴더와 기록 파일을 디스크에 남긴다. 같은 파일에서 확인해야 하므로 실행을 옮길 때 보관함도 함께 유지한다. 접수한 실행이 이미 도는 평가를 가리키거나 새로 시작했다는 202 응답 기록이 없으면 결과는 보이되 종료 코드는 2 다. `--new` 는 새 평가를 돌리므로 사용자가 고른 모델과 비용 경계를 그대로 지킨다.

## 새 파일의 자리

누가 부르는지를 보고 위 폴더를 고른 뒤, `ci/`, `checks/`, `dev/` 는 하는 일로 아래 하위 폴더를 고른다.

| 폴더 | 넣는 것 |
| --- | --- |
| `ci/select/` | 무엇을 돌리고 어느 커밋과 비교할지 고르기. 경로 판정, 문서만 바꾼 PR 판정, 관련 브라우저 spec 고르기 |
| `ci/browser/` | 화면과 E2E 의 반복 실행, 실패를 이슈로 남기기 |
| `ci/release/` | 배포 묶음과 이미지 게시, 커넥터 패키지 검사 |
| `ci/run/` | 검사 실행과 결과 모으기. `quality` 와 `required` job, 손으로 시작하는 workflow, 기능 문서 covers 검사 |
| `checks/repo/` | 저장소 전체를 보는 검사. 공개 정보, 품질, 문서 길이 |
| `checks/migrations/` | 마이그레이션 버전과 주석, MySQL 검사 |
| `checks/plugins/` | 플러그인 검사와 버전, 바뀐 점 조각 |
| `checks/hermes/` | Hermes 계약 검사와 Python 테스트 실행 |
| `dev/check-local/` | `dev/check-local.ts` 가 쓰는 부품 |
| `dev/regress/` | `dev/local-regress.ts` 가 쓰는 부품 |

- 사람이 외워 쓰거나 저장소 밖에서 부르는 입구는 `dev/` 바로 아래에 둔다. 옮기면 그쪽의 명령이 깨진다.
- 테스트는 대상과 같은 폴더에 둔다.
- 파일 하나만 들어갈 하위 폴더는 만들지 않는다.
- `ci/` 와 `checks/` 의 파일을 더하거나 옮기면 `ci/select/ci-paths.mjs` 의 경로 규칙도 함께 고친다. 규칙이 없는 스크립트는 모든 job 을 돌린다.
- 저장소 root 를 자기 위치로 구할 때는 하위 폴더에서 세 단계 위(`../../..`), 폴더 바로 아래에서 두 단계 위(`../..`)다.

## 따로 알아 둘 것

`checks/hermes/check-hermes-contract.ts` 는 CI 와 사람이 직접 부르며 로컬 검사에는 들어 있지 않다.
`checks/migrations/migration-test-prune.ts` 도 CI 와 사람이 직접 부르며, 후보를 경고로만 알린다.
`checks/repo/quality.ts` 는 저장소 전체 포맷 검사와 `checks/repo/quality-report.mjs` 를 부른다.
`ci/release/check-connector-package.ts` 는 패키지 검사 중 `checks/plugins/check-connectors.ts` 를 부른다.
