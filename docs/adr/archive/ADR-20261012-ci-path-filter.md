## ADR-20261012 / ci-path-filter: PR CI 는 바뀐 파일이 입력인 job 만 돌리고, 필수 검사는 건너뛴 까닭까지 판정한다

- **status**: `superseded`
- **대체된 부분**: 결정 전체를 [ADR-20261202 / ci-job-selection](../ADR-20261202-ci-job-selection.md) 가 대체했다(2026-12-02 ADR 정리). 오래 남길 결정과 기각한 대안만 그 ADR 로 옮겼다. 원본의 나머지 내용은 당시의 맥락과 작업 기록이다.
- Date: 2026-10-12

### 맥락

PR 마다 CI 전체가 돈다. backend 두 suite, web, E2E, hermes, quality 와 브라우저 shard 여덟 개다.
문서만 바꾼 PR 도 같다. GitHub Free 의 동시 job 은 20개라 PR 두세 개가 함께 돌면 서로 기다린다.
main 이 움직일 때마다 다시 돌리는 일까지 겹쳐 머지가 밀린다.

GitHub merge queue 로 다시 돌리는 횟수를 줄이는 방법도 봤다.
GitHub 문서는 merge queue 를 organization 이 소유한 공개 저장소와 GitHub Enterprise Cloud 의 organization 비공개 저장소에만 연다.
이 저장소는 개인 계정이 소유한 공개 저장소라 쓸 수 없다.

### 결정

1. CI 의 `changes` job 이 PR 의 바뀐 파일로 job 마다 돌릴지를 정한다.
   이 job은 공개 정보 검사와 checkout을 공유하고 필수 검사 이름 `public-safe`로 보고한다.
   규칙은 `scripts/ci/select/ci-paths.mjs` 의 `RULES` 가 갖는다. 위에서부터 처음 맞는 규칙 하나만 쓴다.
   바뀐 파일은 PR merge 커밋과 그 첫 부모(base)의 차이다. 이름을 바꾼 파일은 옛 경로와 새 경로를 모두 본다.
2. 대상은 `backend`, `web`, `browser`, `e2e`, `hermes` 와 quality 의 무거운 단계다.
   `unit`, `public-safe` 와 quality 의 파일 길이 검사는 언제나 돈다. 문서를 읽는 테스트가 unit 에 있어서다.
3. 규칙은 보수적으로 둔다.
   - 어느 규칙에도 맞지 않는 파일은 모든 job 을 돌린다. 새 디렉터리와 루트 설정 파일이 여기 든다.
     알 수 없는 새 스크립트도 전체 검사를 돌린다. 간접 호출 여부를 모르는 상태에서 브라우저를 생략하지 않는다.
   - `ci.yml` 과 `ci-paths.mjs` 를 바꾸면 모든 job 을 돌린다.
   - 모듈 디렉터리 안의 파일은 설정과 의존 목록, Dockerfile 까지 그 모듈 코드로 본다.
     문서 디렉터리와 README·AGENTS 등 정해진 설명 문서만 건너뛴다. 낯선 Markdown 입력도 전체 검사를 돌린다.
     Hermes 계약 문서와 커넥터 README 존재 여부는 hermes 검사를, 실행에 주입하는 스킬 본문은 관련 검사를 돌린다.
   - 여러 job 이 함께 읽는 `test/support`, `test/fixtures`, `test/resources` 는 모든 job 을 돌린다.
     예외로 커넥터 인자 catalog 는 backend 와 hermes 계약 검사의 입력이므로 그 두 검사만 돌린다.
   - 바뀐 파일을 하나도 찾지 못하면 모든 job 을 돌린다.
   - 브라우저 shard 는 웹 코드와 설정, `web/test/browser`, Control Plane 코드와 빌드 설정, 공유 E2E 대역, 브라우저 실행 스크립트를 바꾸면 돌린다.
     backend 테스트 소스만 바꾸면 건너뛰되, 브라우저가 쓰는 `testsupport` 와 테스트 리소스는 브라우저도 돌린다.
     Hermes 코드만 바꾸면 브라우저는 건너뛰되, 커넥터 카드 검사가 읽는 manifest 와 아이콘은 브라우저도 돌린다.
     workflow 와 경로 판정 자체를 바꾸면 전체 검사를 돌린다.
4. 정기 실행과 수동 실행(`workflow_dispatch`)은 언제나 모든 job 을 돌린다. 규칙이 놓친 의존은 정기 실행에서 드러난다.
   main push 는 가벼운 검사만 돈다(아래 「main push 는 가벼운 검사만 돈다」).
5. 필수 검사 이름 `backend`, `web`, `e2e`, `hermes`, `browser-mobile`, `browser-desktop` 은 `required` job 의 matrix 가 이름마다 job 하나로 판정한다. job 결과가 그 이름의 check run 이다(2026-12-02 개정, 아래 "판정 job 을 한 정의로 모으고, 캐시를 main 에서만 저장한다").
   `web`은 quality에 합친 웹 단계의 결과를 받고, quality job 자체도 성공했는지 확인한다.
   규칙은 `ci-paths.mjs` 의 `gate` 함수가, 이름과 묶는 job 은 `scripts/ci/run/ci-required.ts` 가 갖는다.
   `required` job 은 `if: always()` 를 유지한다. 취소 때문에 판정까지 생략해 통과로 보고하지 않기 위해서다.
   - `changes` job 이 성공하지 않았으면 실패다. 판정 job 이 실패하면 뒤 job 이 생략되는데, 그것을 건너뛴 것으로 읽지 않으려는 것이다.
   - 돌려야 했던 job 은 `success` 만 통과다.
   - 건너뛰기로 한 job 은 `skipped` 만 통과다.
   필수 검사의 이름은 그대로라 브랜치 보호를 바꾸지 않는다.
6. merge queue 는 쓰지 않는다. main 이 움직였을 때는 `scripts/pr/merge-ready.mjs` 가 판정하는 규칙(AGENTS.md 「머지는 PR 로 한다」)을 쓴다. 처음에는 `pr-merge` 스킬(2026-10-12 삭제)에 있던 규칙이다.
   뒤에 들어온 main 커밋이 PR 과 겹치지 않고, 빌드 설정·공유 계약·마이그레이션·저장소 전체 검사도 바꾸지 않았을 때만 직전 CI 를 쓴다.

`scripts/ci/select/ci-paths.test.ts` 가 규칙의 대표 경우와 판정의 모든 조합을 확인한다.
`ci.yml` 의 job 이 부르는 스크립트가 그 job 을 돌리는 규칙에 있는지도 같은 파일이 확인한다.
실제 Git merge 를 만든 테스트로 첫 부모 기준 비교와 이름 변경을 확인하고, PR 밖 실행이 모든 검사를 고르는지도 확인한다.

### 대안 기각

- **workflow 의 `on.pull_request.paths`**: workflow 가 아예 돌지 않으면 필수 검사가 보고되지 않아 PR 이 머지되지 못한다.
- **job 의 `if` 만 두고 판정 job 없이 건너뛰기**: GitHub 은 건너뛴 job 을 통과로 본다.
  판정 job 이 실패해서 생략된 것과 규칙대로 건너뛴 것을 가리지 못한다. `matrix` job 은 건너뛰면 이름도 펼쳐지지 않는다.
- **`dorny/paths-filter` 같은 외부 action**: 규칙은 glob 으로 줄어들지만 「규칙에 없는 파일은 모두 돌린다」 를 표현하기 어렵다.
  테스트로 규칙을 확인하기도 어렵다. 외부 action 하나를 더 고정해 관리해야 한다.
- **merge queue**: 위 「맥락」 대로 개인 계정의 저장소에는 열리지 않는다.
  organization 으로 옮기면 쓸 수 있지만 저장소 주소와 secret, 연동이 모두 바뀐다.
- **auto-merge(`gh pr merge --auto`)**: 개인 계정의 공개 저장소에서도 쓸 수 있다.
  다만 브랜치 보호의 `strict` 를 끈 상태라 main 이 움직였는지 보지 않고 머지한다.
  5단계의 「뒤 커밋이 PR 파일을 건드렸는가」 판단을 대신하지 못해 지금은 켜지 않는다.

### 감수할 것

- 규칙이 실제 의존보다 좁으면 PR 에서 깨진 것을 다음 정기 실행에서야 본다. 새 job 입력을 만들면 `RULES` 를 함께 고친다.
- 브라우저 서버는 `smokeRun` 의 테스트 classpath 로 기동한다. 테스트 지원 API 와 리소스도 브라우저 입력으로 관리한다.
- 커넥터 카드 검사가 읽는 manifest 와 아이콘은 Hermes 안에 있어도 브라우저 입력으로 관리한다.
- PR CI 가 판정한 바뀐 파일은 그 CI 를 돌린 시점의 main 기준이다. 뒤에 main 이 움직여도 PR 이 바꾼 파일은 같으므로 판정은 그대로 쓴다.

### 경로 필터 적용 뒤 측정

2026-10-12의 성공한 PR CI 8개를 비교했다.
전체 시간은 run 생성부터 마지막 실제 job 종료까지다.
생략된 job은 개수에서 뺐고, 실행 시간은 job 시작부터 종료까지다.
대기 시간은 GitHub jobs API의 `created_at`부터 `started_at`까지다.
dependency가 끝날 때 job이 생성되는지에 따라 대기값에 dependency 대기가 섞일 수 있어, 동시 실행 제한만의 효과로 해석하지 않는다.
서로 다른 코드와 캐시, 동시 PR 수를 가진 표본이므로 인과 비교나 속도 보장은 아니다.

| 구분 | PR 작업 | run | 실제 job | 전체(초) | job 대기 중앙값 / 최대(초) |
| --- | --- | --- | ---: | ---: | ---: |
| 필터 전 | 커넥터 문구 | [38216495294](https://github.com/jon890/fos-assistant/actions/runs/38216495294) | 19 | 544 | 3 / 4 |
| 필터 전 | 원고 저장 | [38222761839](https://github.com/jon890/fos-assistant/actions/runs/38222761839) | 19 | 1162 | 341 / 636 |
| 필터 전 | 금융 producer | [38224658297](https://github.com/jon890/fos-assistant/actions/runs/38224658297) | 19 | 1256 | 562 / 1016 |
| 필터 후 | 원고 저장 | [38227751292](https://github.com/jon890/fos-assistant/actions/runs/38227751292) | 14 | 767 | 99 / 214 |
| 필터 후 | 금융 producer | [38228561356](https://github.com/jon890/fos-assistant/actions/runs/38228561356) | 23 | 924 | 103 / 234 |
| 필터 후 | 재시작 회귀 | [38230397120](https://github.com/jon890/fos-assistant/actions/runs/38230397120) | 23 | 1179 | 112 / 307 |
| 필터 후 | Hermes 대역 | [38231630983](https://github.com/jon890/fos-assistant/actions/runs/38231630983) | 22 | 865 | 32 / 445 |
| 필터 후 | PR 절차 문서 | [38231814367](https://github.com/jon890/fos-assistant/actions/runs/38231814367) | 10 | 458 | 295 / 377 |

동일 이름의 job별 중앙값을 비교했다.
browser 행은 shard별 중앙값 중 최솟값과 최댓값이다.
필터 뒤 web, e2e, hermes는 판정 job이고 실제 작업은 `*-build`, `*-tests`로 옮겨졌다.

| job | 필터 전 실행 / 대기(초) | 필터 후 실행 / 대기(초) |
| --- | ---: | ---: |
| changes | 없음 | 12 / 56 |
| public-safe | 8 / 619 | 7 / 80 |
| unit | 44 / 428 | 44 / 30 |
| quality | 160 / 156 | 164 / 70 |
| backend-unit | 414 / 362 | 423.5 / 15 |
| backend-mysql | 467 / 90 | 550.5 / 178.5 |
| backend | 3 / 87 | 11 / 81 |
| web | 58 / 606 | 10 / 233 |
| web-build | 없음 | 51 / 118.5 |
| e2e | 396 / 207 | 12 / 25 |
| e2e-tests | 없음 | 404 / 105 |
| hermes | 490 / 427 | 12 / 93 |
| hermes-tests | 없음 | 478 / 69.5 |
| browser-mobile-shard-* | 337–421 / 279–356 | 315–426 / 32–201 |
| browser-desktop-shard-* | 311–449 / 340–466 | 337–370 / 37–182 |
| browser-mobile | 12 / 3 | 12 / 130 |
| browser-desktop | 12 / 3 | 13 / 109 |

필터는 문서와 원고 저장 PR에서 실제 job을 줄였다.
전체 검사를 고르면 판정 job이 늘어 19개에서 23개가 됐고, 문서 PR조차 짧은 판정 job을 기다려 458초가 걸렸다.

### 짧은 job 통합과 shard 조정

`changes`는 실제 판정이 0초이고 checkout과 Node 준비가 6–7초였다.
`public-safe`는 실제 검사가 약 2초이고 checkout이 2초였다.
두 작업을 `changes` 하나에 합치고 필수 이름 `public-safe`로 보고한다.
공개 정보 검사에 실패하면 경로 판정의 job도 실패하므로 뒤의 필수 판정이 통과하지 않는다.

웹 검사는 테스트 3–5초, typecheck 6–7초, 빌드 18–22초였고 설치가 약 14–16초였다.
웹 전체 작업이 설치보다 길지만 개별 짧은 검사보다 설치가 길고, quality가 같은 pnpm 설치를 반복하고 있어 합친다.
quality만 필요한 경우와 웹만 필요한 경우를 구분해 Java는 quality에만, pnpm은 둘 중 하나가 필요하면 설치한다.
웹 단계가 생략되면 `skipped`, 실행되면 실제 `outcome`을 web 판정에 전달한다.
pnpm 설치가 성공하고 실행이 취소되지 않았으면, 앞의 quality 검사에 실패해도 웹 검사를 실행한다.
quality 실패와 취소도 web 판정의 실패가 된다.

backend 두 suite와 E2E, Hermes는 실제 검사가 수백 초라 독립 병렬 실행을 유지한다.
브라우저 shard는 설치가 약 40–55초, 본 검사가 약 247–438초였다.
폭마다 2개로 줄이면 검사량이 두 배가 되어 전체 시간을 늘릴 가능성이 커, 3개로 줄인다.
분산이 같다면 각 shard 검사량은 약 4/3배가 된다.
본 검사와 안정성 반복, 폭별 결과 판정은 모두 같은 shard 수를 기준으로 한다. 이후 PR 대기 시간을 줄이려고 폭마다 5개로 늘렸다(2026-11-20).
테스트 개수와 재시도, 변경 spec 반복 횟수는 줄이지 않는다.

| 경우 | 통합 전 실제 job | 통합 후 실제 job | 예상 실행 시간 |
| --- | ---: | ---: | --- |
| 문서 PR | 10 | 9 | 초기 공개 정보 검사 약 15초, unit 약 44초, 짧은 판정 각각 약 10–14초 |
| 원고 저장 표본과 같은 경로 | 14 | 13 | backend, E2E, Hermes의 병렬 검사 시간 유지 |
| 전체 검사 PR | 23 | 19 | 웹과 quality 약 170–210초, 브라우저 shard 약 370–640초 |

예상 시간은 설치 공유와 검사량 비례로 계산한 값이며 대기 시간을 제외한다.
실제 전체 시간은 캐시, shard 분배, 안정성 반복과 다른 PR의 실행량에 따라 달라진다.
필수 검사 이름 9개는 바꾸지 않고 브랜치 보호도 바꾸지 않는다.
workflow 회귀 검사는 필수 이름과 job 수, 경로별 설치, 웹 단계의 실패·취소·생략 전파, shard 분모를 확인한다.

### 통합 PR의 실제 CI 결과

[통합 PR CI 38235708766](https://github.com/jon890/fos-assistant/actions/runs/38235708766)은 실제 job 19개와 필수 검사 9개가 모두 통과했다.
생략된 `browser-failures`는 실제 job 수에서 뺐다.
전체 시간은 2030초, job 대기 중앙값은 276초, 최대 대기는 1020초였다.
통합한 quality는 201초였고, 그 안의 웹 테스트와 typecheck, 빌드는 36초였다.

| 폭 | shard 1 실행(초) | shard 2 실행(초) | shard 3 실행(초) |
| --- | ---: | ---: | ---: |
| mobile | 361 | 408 | 444 |
| desktop | 468 | 420 | 368 |

폭마다 3개인 실제 검사는 최장 468초로 끝났다.
job 수가 23개에서 19개로 줄어든 것은 확인했지만, 이 표본의 전체 시간은 앞의 표본보다 길었다.
동시 PR과 main CI의 실행량, 캐시와 코드가 달라 전체 시간 단축이나 대기 감소를 이 결과로 입증할 수 없다.
짧은 최종 판정도 runner를 기다렸으므로, 실행 시간과 대기 시간을 나눠 계속 판단한다.

### main push 는 가벼운 검사만 돈다

GitHub Free 의 동시 job 20개를 PR CI 와 main push CI 가 나눠 쓴다.
머지마다 도는 main push 의 전체 검사가 job 약 20개를 차지해, 이어진 PR CI 가 줄을 섰다. main push run 하나가 34분 대기한 것을 실측했다.

main 에 들어오는 커밋은 최신 main 을 포함한 head 로 PR CI 를 통과했거나 `scripts/pr/merge-ready.mjs` 의 예외 조건을 만족한 것이다.
같은 검사를 push 에서 다시 돌리는 가치가 낮아 다음과 같이 나눈다.

| 실행 | 도는 것 | 실제 job 수 |
| --- | --- | ---: |
| main push | `public-safe`, `unit`, `quality`(웹 테스트, typecheck, 빌드 포함)와 판정 job 6개(`required` 의 matrix) | 9 |
| 정기 실행, 수동 실행 | 모든 검사 | 전체 검사 PR 과 같다 |

- 판정 job 은 `backend`, `e2e`, `hermes`, `browser-*` 가 생략되면 통과로 보고하는 짧은 job 이다. push 의 실제 job 은 전체 검사 때의 19개에서 9개로 줄었다. 그중 오래 도는 것은 quality 하나다.
- 정기 실행은 하루 한 번(한국 시간 04:23)으로 둔다. 전체 검사가 한 번 도는 데 30분 안팎이 걸리고, 이 시간대는 PR 이 거의 없어 PR CI 와 한도를 다투지 않는다.
  push 에서 뺀 검사가 깨지면 늦어도 하루 안에 드러난다. 더 자주 돌릴 이유는 아직 없다.
- 필수 검사 이름 9개는 PR 에서 그대로 결과를 낸다. main push 는 필수 검사 대상이 아니므로 브랜치 보호는 바꾸지 않는다.
- 정기 실행이 실패하면 실패한 run 이 Actions 에 남고, 브라우저 실패는 기존 `browser-failures` job 이 이슈로 모은다.
  백엔드와 Hermes 실패에 이슈를 따로 열지는 않는다. 새 외부 연동을 만들지 않는다는 제약을 지키고, 이슈 자동화는 같은 실패가 반복된 것을 본 뒤에 더한다.
  E2E 는 2026-11-03 에 더했다(아래 「정기 E2E 실패를 이슈로 남기고, 모델 지시문을 바꾸는 PR 에서 E2E 를 돌린다 (2026-11-03)」).
  `browser-failures` 는 정기 실행과 수동 실행의 main 실패만 모은다. push 는 browser 를 돌리지 않으므로 대상에서 뺐다.

되돌릴 때는 `scripts/ci/select/ci-paths.mjs` 의 `PUSH_JOBS` 와 `ci.yml` 의 `browser-failures` 조건을 함께 고친다.

### PR 은 브라우저와 E2E 를 정기 실행으로 미룬다

main push 를 줄인 뒤에도 PR CI 하나가 30분 안팎 걸렸고, 그중 브라우저 shard 6개와 E2E 가 가장 길었다.
PR 이 여러 개 열리면 동시 job 20개를 이 검사들이 먼저 채워 다른 PR 의 CI 가 줄을 섰다.
구현, 확인, 머지, 배포를 빨리 돌리려고 PR 에는 코드 단위의 빠른 검사만 남긴다(2026-10-12 사용자 결정).

| 실행 | 브라우저 shard, E2E |
| --- | --- |
| PR | 기본으로 건너뛴다. 판정 job 은 「대상 아님」 으로 통과한다 |
| PR 에 `검사:전체` 라벨 | 라벨을 붙인 뒤의 다음 push 부터 경로 판정대로 돈다 |
| 정기 실행(하루 한 번), 수동 실행 | 모두 돈다 |

- 필수 검사 이름 9개는 그대로 두고 브랜치 보호는 바꾸지 않는다. 건너뛴 까닭은 changes job 의 요약 표에 남는다.
- 감수할 것: 화면과 E2E 회귀가 PR 에서 바로 드러나지 않고, 늦어도 다음 정기 실행에서 드러난다. 화면 흐름을 크게 바꾸는 PR 은 작성자나 코디네이터가 `검사:전체` 라벨을 붙인다.
- `labeled` 이벤트로는 CI 를 돌리지 않는다. `pr-size` workflow 가 PR 마다 규모 라벨을 붙여서, 받으면 진행 중인 CI 가 취소되고 처음부터 다시 돈다. 라벨만 붙이고 바로 돌려야 하면 빈 커밋을 push 한다. run 을 다시 실행하면 처음 이벤트의 라벨 목록을 써서 새 라벨이 보이지 않는다.
- 라벨이 붙어 있는 동안에는 이후 push 마다 브라우저와 E2E 가 돈다. 확인이 끝나면 라벨을 뗀다.
- 되돌릴 때는 `scripts/ci/select/ci-paths.mjs` 의 `withoutSlow` 호출을 빼고 `ci.yml` 의 `FULL_LABEL` 을 지운다.

### 경로를 지운 PR 은 라벨 없이도 브라우저와 E2E 를 돌린다 (2026-11-01)

PR 에서 브라우저와 E2E 를 건너뛰는 결정 뒤, 같은 날 두 번 main 이 깨진 채 머지됐다.
- #634: 「먼저 다룰 문제」 화면을 제안 카드로 바꿨는데 `now.spec.ts` 가 옛 화면을 기대했다(#637 이 고쳤다).
- #639: `GET /decision-feedback/export` 를 지웠는데 E2E `proactive-check.ts` 가 그 API 를 불렀다(#636 이 고쳤다).

지운 경로를 부르는 쪽은 단위 검사가 아니라 E2E 와 브라우저 검사에만 있다. 라벨을 사람이 붙여야 한다는 규칙으로는 이 실수를 막지 못했다.

| PR 이 지우거나 이름을 바꾼 파일 | 결과 |
| --- | --- |
| backend `src/main` 의 `presentation` 패키지 아래 `*Controller.java` | 라벨 없이 `browser`, `e2e` 도 돈다 |
| web 의 `src/app/api/**`, `src/app/**/page.tsx`, `src/components/**` | 같다 |
| 위 파일을 수정만 한 PR, 그 밖의 파일 | 지금처럼 정기 실행으로 미룬다 |

- 이름을 바꾸면 옛 경로가 지워진 것이므로 같은 규칙이 적용된다. 판정은 `--name-status --no-renames` 의 `D` 줄을 쓴다.
- 규칙은 `ci-paths.mjs` 의 `ROUTE_FILES` 와 `removesRoute` 가 갖고, `withoutSlow` 의 「전체」 인자를 라벨 또는 경로 삭제로 켠다.
- 남은 빈틈: 파일은 두고 안에서 경로 매핑(`@GetMapping` 등)만 지운 경우, 화면에서 컴포넌트 일부만 지운 경우는 잡지 못한다. 줄 단위로 읽으면 판정이 무거워져서 이번에는 넣지 않았다. 이런 PR 은 작성자가 `검사:전체` 라벨을 붙인다.

### hermes-tests 를 두 job 으로 나눈다 (2026-11-03)

`hermes-tests` 는 최근 PR CI 7건에서 480~545초(중앙값 516초)였고, PR 마다 가장 늦게 끝나는 검사 중 하나였다.
안에서 커넥터 배포 묶음 검사가 약 250초, Python unittest 가 약 210초, Hermes 계약 검사가 약 35초를 차지하고 서로 입력을 기다리지 않는다.
runner 를 하나 더 쓰지만 공개 저장소라 비용이 없고 동시 job 한도 안이므로 나누기로 했다(2026-11-03 사용자 결정).

| job | 하는 일 |
| --- | --- |
| `hermes-connectors` | Chrome 설치 확인, 커넥터 배포 묶음과 기존 HTTP 대역 검사 |
| `hermes-python` | 커넥터 의존성과 entry 준비, Python unittest, Hermes 계약 검사 |

- 필수 검사 이름은 `hermes` 그대로다. 판정 job(지금은 `required`)이 두 job 을 `needs` 에 두고, 둘이 모두 `success` 일 때만 통과시킨다. 건너뛰는 경우는 두 job 이 함께 건너뛴다. 브랜치 보호는 바꾸지 않는다.
- 나누면서 드러난 의존: Python 테스트는 커넥터의 `dist` entry 와 `node_modules` 를 읽는다. 전에는 같은 job 에서 앞서 도는 배포 묶음 검사가 그것을 남겼다. 새 checkout 에서 도는 `hermes-python` 은 `bun install --frozen-lockfile` 과 `bun run build` 로 직접 만든다(PR 682 의 CI 에서 1초 안에 끝났다).
- 측정(PR 682 의 CI): `hermes-connectors` 264초, `hermes-python` 257초, 판정 7초. job 하나가 가장 오래 걸리던 시간이 중앙값 516초에서 264초로 줄었다.
- 감수할 것: 전체 검사 job 이 19개에서 20개가 된다. 동시 job 한도를 채우는 PR 이 겹치면 대기가 늘 수 있다.
- 되돌릴 때는 두 job 을 합치고 `ci-required.ts` 의 `REQUIRED` 에서 `hermes` 의 `works` 와 `required` job 의 `needs` 를 함께 고친다.

### 두 job 안의 검사를 병렬로 돌린다 (2026-11-03)

job 을 나눈 뒤에도 두 job 은 PR CI 6건에서 `hermes-connectors` 244~269초(중앙값 253초), `hermes-python` 209~317초(중앙값 268초)였다.
둘 다 CPU 가 아니라 자식 프로세스와 속도 제한 대기를 기다리는 시간이 대부분이라 job 을 더 나누지 않고 job 안에서 줄였다.

- `hermes-python`: `scripts/checks/hermes/run-hermes-python-tests.ts` 가 테스트 모듈마다 프로세스를 나눠 4개씩 동시에 돈다. unittest 단계가 약 205초에서 83초가 됐다. 모듈마다 별도 프로세스라 한 모듈이 다른 모듈이 남긴 `sys.path` 에 기대면 드러난다(`test_image_supervisor.py` 에서 하나 고쳤다).
- `hermes-connectors`: `check-connectors.ts` 가 커넥터마다 타입 검사, 테스트, 묶음 검사를 동시에 돈다. 가장 느린 tossinvest 는 테스트의 속도 제한 대기를 `clock` 이음매로 건너뛰어 테스트 시간이 128초에서 45초(로컬 측정)가 됐다. 운영 코드의 대기 값은 그대로다.
- 측정(PR 686 의 CI): `hermes-connectors` 112초, `hermes-python` 140초(unittest 83초, 계약 검사 38초).
- 하지 않은 것: `ArchitectureRulesTest` 전체가 5초 안쪽이라 fixture 컴파일 묶기는 효과가 없다. naver-blog 의 느린 테스트는 대기가 아니라 실제 Chrome 시작이라 대기 주입 대상이 아니다.

### 정기 E2E 실패를 이슈로 남기고, 모델 지시문을 바꾸는 PR 에서 E2E 를 돌린다 (2026-11-03)

main 의 세 검사가 깨진 것을 고치는 PR(#689)에서 두 빈틈이 드러났다.
- 정기 실행에서 브라우저 실패는 `browser-failures` 가 이슈로 모으지만 E2E 실패는 이슈로 남는 경로가 없어, Actions 의 실패 run 을 보러 가야 알 수 있었다.
- #676 이 모델 지시문(`ContextAssembler` 의 지침 상수)에 절을 더했는데 PR CI 가 E2E 를 건너뛰어 main 에 들어갔고, 가짜 Hermes 의 `MODEL_GUIDE_HEADERS` 가 그 절을 몰라 E2E 가 깨졌다.

**E2E 실패 이슈 (`e2e-failures` job)**

| 항목 | 내용 |
| --- | --- |
| 조건 | main 의 정기 실행과 수동 실행에서 `e2e-tests` 가 `failure` 일 때. 취소는 테스트 실패가 아니라 제외하고, 시간 초과는 `failure` 로 온다 |
| 이슈 | 라벨 `E2E 실패`, 제목 `[E2E 실패] <시나리오 이름>`. 본문의 marker 로 열린 이슈를 찾아 같은 시나리오는 새 이슈 없이 재발 댓글을 단다 |
| 중복 | 실행 marker 로 같은 실행의 재시도가 댓글을 겹쳐 달지 않는다. 이슈가 닫히면 다음 실패가 새 이슈를 연다 |
| 입력 | `e2e-tests` 가 `test/e2e/run.ts` 의 출력을 파일에 남기고, 실패하면 run.ts 가 남기는 `실패: {...}` 한 줄만 artifact 로 올린다. 로그 전체는 올리지 않는다 |
| 공개 | 이슈는 공개된다. 시나리오 이름도 `publicError` 필터를 거쳐 주소, 경로, 인증값, 인용값을 지우고 120자로 줄인다. 줄이 없으면 「시나리오 기록 없음」 으로 연다 |

- 스크립트는 `scripts/ci/browser/e2e-ci.mjs` 이고 browser-ci.mjs 의 `githubApi` 와 `publicError` 를 가져다 쓴다. 이슈를 모으는 방식(marker 와 재발 댓글)은 브라우저 실패와 같다.
- 시나리오를 이름으로 가르는 까닭: 한 시나리오가 깨지면 뒤 시나리오가 이어서 돌지 않는 구조(run.ts 는 첫 실패에서 멈춘다)라 한 실행의 실패는 하나다. 같은 원인의 반복은 한 이슈에 모인다.
- 감수할 것: 기동 전 실패나 시간 초과는 시나리오 이름이 없어 「시나리오 기록 없음」 한 이슈에 모인다. 원인은 이슈의 CI 결과 링크에서 본다.

**모델 지시문을 바꾸는 PR 은 라벨 없이도 E2E 를 돌린다**

| PR 이 바꾼 파일(추가, 수정, 삭제 모두) | 결과 |
| --- | --- |
| `ContextAssembler.java`(지침 상수를 가진 Control Plane 클래스) | 라벨 없이 `e2e` 도 돈다 |
| 같은 패키지의 `*Instructions.java`(절마다 둔 지침 상수 클래스, 2026-11-21 추가) | 같다 |
| `test/e2e/fake-hermes/scenario-fixtures.ts`(가짜 Hermes 의 `MODEL_GUIDE_HEADERS`) | 같다 |

- 브라우저는 그 파일들이 만드는 지시문을 읽지 않으므로 건너뛴다. `withoutSlow` 의 세 번째 인자 `keep` 이 라벨 없이 돌릴 느린 job 을 정하고, 판정은 `GUIDE_FILES` 와 `touchesGuide` 가 갖는다.
- 경로 삭제 규칙(`removesRoute`)과 달리 수정만 해도 돈다. 지침 절을 더하는 것이 곧 #676 의 실수였기 때문이다.
- 남은 빈틈: 지침을 만드는 다른 파일(새 지침 상수를 `context.application` 밖이나 `*Instructions` 가 아닌 이름의 클래스에 두는 경우)은 `GUIDE_FILES` 에 더해야 잡힌다. 지침이 어디서 만들어지는지는 파일 목록으로 고정했고, 위치가 바뀌면 이 표와 상수를 함께 고친다. 이런 PR 은 작성자가 `검사:전체` 라벨을 붙인다.
- 되돌릴 때는 `ci-paths.mjs` 의 `touchesGuide` 호출 인자를 빼고 `GUIDE_FILES` 를 지운다. `e2e-failures` 는 `ci.yml` 에서 job 을 지우고 `e2e-tests` 의 실패 기록 단계를 함께 뺀다.

### Hermes toolset 목록을 바꾸는 PR 은 라벨 없이도 브라우저와 E2E 를 돌린다 (2026-11-23)

PR 874 가 상품 페이지 toolset(`fos-product-page`)을 `web` 과 함께 Hermes 에 쓰도록 바꿨다.
PR CI 는 브라우저와 E2E 를 건너뛰었고, 가짜 Hermes 가 그 이름을 모르는 이름으로 400 을 돌려줘 도구 켜기 검사가 main 에서 깨졌다.
도구 목록의 쓰기는 Control Plane 과 가짜 Hermes 가 맞물려야 하는데, 그 어긋남은 E2E 와 브라우저 검사에서만 드러난다.

| PR 이 바꾼 파일(추가, 수정, 삭제 모두) | 결과 |
| --- | --- |
| `AgentToolPolicy.java`, `AgentToolService.java`, `AgentDefaultToolsets.java`, `HttpHermesToolsetClient.java` | 라벨 없이 `browser`, `e2e` 도 돈다 |
| `test/e2e/fake-hermes/dashboard.ts`, `runtime-fixtures.ts`(가짜 Hermes 의 목록 검사와 toolset 목록) | 같다 |

- 판정은 `ci-paths.mjs` 의 `TOOLSET_FILES` 와 `touchesToolsets` 가 갖고, 지시문 규칙과 합친 `slowJobsToKeep` 이 `withoutSlow` 의 `keep` 을 정한다.
- Hermes 의 대시보드 plugin(`toolconfig.py`)은 넣지 않았다. 브라우저와 E2E 는 실제 plugin 이 아니라 가짜 Hermes 를 쓰고, plugin 의 목록 검사는 hermes 검사가 본다.
- 남은 빈틈: 목록을 만드는 새 클래스를 다른 이름으로 두면 `TOOLSET_FILES` 에 더해야 잡힌다. 그런 PR 은 작성자가 `검사:전체` 라벨을 붙인다.
- 되돌릴 때는 `slowJobsToKeep` 에서 `touchesToolsets` 줄을 빼고 `TOOLSET_FILES` 를 지운다.

### 서버 없는 브라우저 spec 은 PR 에서 라벨 없이 돈다 (2026-12-01)

PR 이 브라우저 shard 를 건너뛰어, `page.setContent` 만 쓰는 spec(`page-read-script.spec.ts`)을 고친 PR 에서도 그 spec 이 돌지 않았다.
그 spec 은 웹 빌드와 Control Plane 이 필요 없어 몇 초면 끝난다.

- `changes` job 이 `browser-pure` 출력을 낸다. PR 은 느린 검사를 빼기 전의 `browser` 판정을, PR 밖은 `browser` 판정을 그대로 쓴다.
- `browser-pure` job 이 `pnpm test:browser:pure` 를 돌린다. 목록은 `web/test/browser/playwright.pure.config.ts` 의 `PURE_SPECS` 가 갖는다.
- 필수 검사로 더하지 않았다. 브랜치 보호를 바꾸지 않고, 실패하면 `merge-ready.mjs` 가 claude-review 밖의 실패로 머지를 막는다.
- 같은 spec 은 전체 설정의 shard 에서도 돈다. 반복 검사(`browser-stability.mjs`)가 바뀐 spec 이름을 전체 설정에 넘기므로 빼지 않았다.
- 되돌릴 때는 `ci.yml` 의 `browser-pure` job 과 출력, `ci-paths.mjs` 의 `PURE_OUTPUT` 줄을 지운다.

### 판정 job 을 한 정의로 모으고, 캐시를 main 에서만 저장한다 (2026-12-02)

2026-12-02 의 CI 실행 86건(`node scripts/ci/ci-timing.ts --since 2026-12-02 --until 2026-12-02`)에서 실행 하나의 벽시계 중앙값은 15.5분이었다.
동시에 돈 job 은 한도 20개를 채웠고, runner 를 기다린 시간이 실행마다 중앙값 6.3분이었다. 판정 job 6개는 마지막 검사 job 뒤 중앙값 0.9분, 최대 16.6분을 더 썼다.
같은 날 PR 의 Gradle job 13개가 Maven Central 에서 429 로 막혔고, 저장소 캐시는 10.71GB 로 한도 10GB 를 넘었다.

- **판정 job 을 한 정의로 모은다.** 이름마다 따로 쓰던 판정 job 6개를 `required` job 의 matrix 하나로 바꿨다. 판정 규칙과 이름 목록은 `scripts/ci/run/ci-required.ts` 가 갖고, job 은 `scripts/ci` 만 받아 준비를 줄였다.
  하나의 job 이 check run 6개를 API 로 만드는 방식은 버렸다. GitHub 문서("Check runs created with GITHUB_TOKEN stay Expected")대로 GITHUB_TOKEN 으로 만든 check run 은 다른 실행의 check suite 에 붙을 수 있어, 같은 commit 에 새 실행이 생기면 필수 검사가 Expected 로 남는다. Dependabot 과 fork PR 의 읽기 전용 토큰으로는 만들 수도 없다. job 결과는 언제나 자기 실행의 check suite 에 붙는다.
- **Chromium 캐시는 PR 에서 읽기만 한다.** PR 마다 같은 키(약 280MB)를 따로 저장해 30개 8.5GB 가 쌓였다. 저장은 main(정기 실행, 수동 실행)에서만 한다.
- **Gradle 을 쓰는 job 이 같은 캐시를 읽는다.** setup-gradle 은 같은 job 이 저장한 것을 먼저 복원한다. main push 에서 Gradle 을 돌리는 job 은 quality 뿐이라 backend 테스트와 브라우저, E2E 는 정기 실행이 저장한 묵은 것을 받았고, 그 뒤 바뀐 의존성을 Maven Central 에서 한꺼번에 받다 막혔다.
  `GRADLE_BUILD_ACTION_CACHE_KEY_JOB` 과 `..._JOB_INSTANCE` 를 모든 job 에 같게 줘 main 이 가장 최근에 저장한 것을 받는다. 저장은 main 의 quality 와 backend unit 만 한다.
- **Gradle 빌드 캐시를 켠다.** 컴파일 같은 태스크의 결과를 다시 쓴다. Test 태스크는 backend 밖의 파일을 입력으로 선언하지 않고 읽으므로 캐시하지 않는다.
- **MySQL 검사 컨테이너는 일회용 설정으로 띄운다.** 데이터 디렉터리를 tmpfs 에 두고 commit 마다 디스크에 동기화하지 않으며 binlog 를 끈다. 정렬 규칙과 SQL 동작은 그대로다. 성능 통계(performance_schema)는 잠금 대기를 확인하는 검사가 읽어 켜 둔다.
- 되돌릴 때는 `ci.yml` 의 `required` matrix 를 이름마다의 job 으로 나누고 `ci-required.ts` 의 규칙을 각 job 에 옮긴다.
