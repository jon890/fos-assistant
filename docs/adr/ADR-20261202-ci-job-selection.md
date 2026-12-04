## ADR-20261202 / ci-job-selection: PR CI 는 바뀐 경로로 돌릴 job 을 고르고, 필수 검사는 이름을 그대로 둔 채 판정 job 이 건너뛴 까닭까지 본다

- **status**: `accepted`
- **decision-type**: `engineering-process`
- Date: 2026-12-02
- 개정 2026-12-04: 브라우저 검사의 입력을 바꾼 main push 는 브라우저 검사도 돌린다. 배포가 기다리는 push 실행에는 넣지 않고, `main-browser.yml` 이 ci.yml 을 브라우저 범위 수동 실행으로 따로 부른다. "실행 종류" 와 실행 표가 바뀐다(사용자 결정 2026-12-04).
- **현재 규칙의 원본**: 경로 규칙과 판정은 `scripts/ci/ci-paths.mjs`, 필수 검사별 입력과 판정은 `scripts/ci/ci-required.ts`, job 구성은 `.github/workflows/ci.yml`, main push 의 브라우저 검사 호출은 `.github/workflows/main-browser.yml`, 머지 직전 판정은 `scripts/pr/merge-ready.mjs` 가 갖는다. 규칙의 대표 경우는 `scripts/ci/ci-paths.test.ts` 가 확인한다
- **결정**: PR 의 바뀐 경로로 job 마다 돌릴지를 고른다. 필수 검사의 이름은 그대로 두고, 판정 job 이 돌려야 했던 job 은 `success` 만, 건너뛰기로 한 job 은 `skipped` 만 통과로 본다. 규칙은 보수적으로 두어 모르면 전체를 돌린다. 정기 실행과 수동 실행은 전체를, main push 는 가벼운 검사만 돌린다. PR 은 브라우저와 E2E 를 기본으로 건너뛴다. merge queue 와 auto-merge 대신 `merge-ready.mjs` 의 판정으로 머지한다
- **옮겨 온 곳**: [ADR-20261012 / ci-path-filter](archive/ADR-20261012-ci-path-filter.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록, 측정은 원본에 남는다

### 맥락

PR 마다 CI 전체가 돌았고 문서만 바꾼 PR 도 같았다.
GitHub Free 의 동시 job 한도를 PR 몇 개가 함께 채워 서로 기다렸고, main 이 움직일 때마다 다시 돌리는 일까지 겹쳐 머지가 밀렸다.
GitHub 은 merge queue 를 organization 이 소유한 저장소에만 연다.
이 저장소는 개인 계정이 소유한 공개 저장소라 쓸 수 없다.

### 결정의 세부

- **보수적인 규칙**: 어느 규칙에도 맞지 않는 파일, CI 설정과 경로 판정 자체, 여러 job 이 함께 읽는 공유 테스트 지원 파일을 바꾸면 모든 job 을 돌린다. 바뀐 파일을 하나도 찾지 못해도 모든 job 을 돌린다. 간접 의존을 모르는 상태에서 검사를 생략하지 않으려는 것이다.
- **판정 job**: `required` matrix 는 필수 검사 이름마다 job 을 하나씩 실행한다. 각 결과는 자기 CI 실행에 보고된다. 경로 판정 job 이 성공하지 않았으면 판정은 실패다. 판정 job 이 실패해 뒤 job 이 생략된 것을 규칙대로 건너뛴 것으로 읽지 않는다. 취소 때문에 판정까지 생략되어 통과로 보고되지 않게 판정 job 은 언제나 돈다.
- **실행 종류**: 정기 실행과 수동 실행은 모든 job 을 돌려, 규칙이 놓친 의존을 드러낸다. main 에 들어오는 커밋은 이미 PR CI 나 `merge-ready.mjs` 의 예외 조건을 지났으므로, main push 는 가벼운 검사만 돌린다.
- **main push 의 브라우저 검사**: 브라우저 검사의 입력(웹, Control Plane 등 `ci-paths.mjs` 규칙이 browser 를 고르는 파일)을 바꾼 main push 는 브라우저 shard 를 따로 돌린다. 머지된 PR 이 깨뜨린 화면 회귀가 정기 실행 전까지 드러나지 않고 뒤에 열린 PR 마다 하나씩 실패한 일이 있었다(#1206, #1190). 이미지 게시와 운영 배포가 ci.yml push 실행 전체의 결론을 기다리므로 그 실행에 넣지 않는다. 넣으면 배포가 브라우저 시간만큼 늦고 화면 실패가 배포를 막는다. `main-browser.yml` 이 바뀐 파일을 판정해 ci.yml 을 `scope=browser` 수동 실행으로 부르고, 그 실행은 브라우저 검사만 돌린다. 범위마다 동시 실행 묶음을 두어 연달은 머지는 도는 실행 하나와 기다리는 실행 하나로 합친다. 실패는 정기 실행과 같은 이슈로 모은다.
- **라벨 이벤트**: `labeled` 이벤트로는 CI 를 돌리지 않는다. `pr-size` workflow 가 PR 마다 규모 라벨을 붙여서, 받으면 진행 중인 CI 가 취소되고 처음부터 다시 돈다. 라벨만 붙이고 바로 돌려야 하면 빈 커밋을 push 한다.

### 브라우저와 E2E 를 언제 돌리는지

브라우저 shard 와 E2E 가 PR CI 에서 가장 길어, 여러 PR 이 열리면 동시 job 한도를 먼저 채웠다.
구현, 확인, 머지, 배포를 빨리 돌리려고 PR 에는 빠른 검사만 남긴다(2026-10-12 사용자 결정).

| 실행 | 브라우저 shard, E2E |
| --- | --- |
| PR | 기본으로 건너뛴다. 판정 job 은 대상 아님으로 통과한다 |
| PR 에 `검사:전체` 라벨 | 라벨을 붙인 뒤의 다음 push 부터 경로 판정대로 돈다 |
| PR 이 경로 규칙에 든 파일을 바꿈 | 라벨 없이 돈다 |
| 정기 실행(하루 한 번), 수동 실행 | 모두 돈다 |
| main push 가 브라우저 검사의 입력을 바꿈 | 브라우저 shard 만 별도 수동 실행으로 돈다. E2E 는 정기 실행이 돈다 |

- 경로 규칙은 단위 검사로는 드러나지 않고 브라우저나 E2E 에서만 드러나는 어긋남이 main 에 들어온 뒤 더했다. 지운 화면이나 API 경로, 모델 지시문, Hermes toolset 목록처럼 Control Plane 과 가짜 Hermes, 화면이 맞물려야 하는 파일이다. 목록은 `ci-paths.mjs` 가 갖는다.
- 경로 규칙이 잡지 못하는 변경(파일은 두고 안의 경로 매핑만 지운 경우, 규칙 밖 파일에서 지시문이나 목록을 만드는 경우)이나 화면 흐름을 크게 바꾸는 PR 은 작성자나 코디네이터가 `검사:전체` 라벨을 붙인다.
- 웹 빌드와 Control Plane 이 필요 없는 브라우저 spec(`page.setContent` 만 쓰는 것)은 PR 에서도 라벨 없이 따로 돈다(2026-12-01). 몇 초면 끝나고, 그 spec 을 고친 PR 에서도 돌지 않던 빈틈을 막는다. 목록은 `web/test/browser/playwright.pure.config.ts` 의 `PURE_SPECS` 가 갖는다. 필수 검사로 더하지 않았고, 실패하면 `merge-ready.mjs` 가 머지를 막는다.
- 정기 실행과 main push 의 브라우저 범위 실행에서 브라우저나 E2E 가 실패하면 이슈로 남긴다. 같은 실패의 반복은 열린 이슈에 재발 댓글로 모은다. 이슈는 공개되므로 주소, 경로, 인증값을 지운 뒤 남긴다.

### 대안 기각

- **workflow 의 `on.pull_request.paths`**: workflow 가 아예 돌지 않으면 필수 검사가 보고되지 않아 PR 이 머지되지 못한다.
- **job 의 `if` 만 두고 판정 job 없이 건너뛰기**: GitHub 은 건너뛴 job 을 통과로 본다. 판정 job 이 실패해서 생략된 것과 규칙대로 건너뛴 것을 구분하지 못한다. `matrix` job 은 건너뛰면 이름도 펼쳐지지 않는다.
- **`dorny/paths-filter` 같은 외부 action**: "규칙에 없는 파일은 모두 돌린다" 를 표현하기 어렵고, 테스트로 규칙을 확인하기도 어렵다. 외부 action 하나를 더 고정해 관리해야 한다.
- **merge queue**: 개인 계정의 저장소에는 열리지 않는다. organization 으로 옮기면 쓸 수 있지만 저장소 주소와 secret, 연동이 모두 바뀐다.
- **main push 실행에 브라우저 job 을 넣기**: 배포가 그 실행 전체를 기다려 브라우저 시간만큼 늦고, 화면 실패가 배포를 막는다. `continue-on-error` 로 막는 것만 피해도 늦는 것은 남는다.
- **브라우저 job 을 재사용 workflow 로 빼 두 곳에서 부르기**: check 이름에 호출 job 이름이 붙어, `browser-mobile-shard-N` 이름으로 결과를 찾는 `ci-required.ts` 와 `browser-ci.mjs` 가 깨진다.
- **auto-merge(`gh pr merge --auto`)**: 브랜치 보호의 `strict` 를 끈 상태라 main 이 움직였는지 보지 않고 머지한다. 뒤에 들어온 main 커밋이 PR 과 겹치는지 보는 `merge-ready.mjs` 의 판정을 대신하지 못한다.

### 결과

- 얻는 것: 문서나 한 모듈만 바꾼 PR 은 필요한 job 만 돌아 동시 job 한도를 덜 쓴다. 필수 검사 이름이 그대로라 브랜치 보호를 바꾸지 않는다.
- 감당할 것: 규칙이 실제 의존보다 좁으면 PR 에서 깨진 것을 다음 정기 실행에서야 본다. 새 job 입력을 만들면 경로 규칙을 함께 고친다. 화면과 E2E 회귀는 경로 규칙이나 라벨이 없으면 PR 에서 바로 드러나지 않고 늦어도 다음 정기 실행에서 드러난다.
