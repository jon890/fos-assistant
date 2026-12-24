# 브라우저 테스트

`web/test/browser/` 의 Playwright 테스트를 쓰거나 고칠 때 읽는다.
돌리는 명령과 개발 서버를 띄우는 방법은 [`web/AGENTS.md`](../../AGENTS.md) 의 「검사」 가 갖는다.

## 개발 서버와 빌드한 서버의 미리 읽기 차이

개발 서버는 화면에 보이는 링크를 미리 읽지 않는다.
빌드한 서버는 `prefetch={false}` 가 아닌 링크를 미리 읽고, 그 결과에 `loading.tsx` 화면이 있으면 누르자마자 그 화면으로 옮긴다.
그래서 `useLinkStatus` 의 이동 표시는 목적지를 아직 받지 못했을 때만 켜진다.
이 차이에 걸리는 검사는 빌드한 서버에서 확인한다.

## 독립성과 대기

로컬에서 인자 없이 `pnpm test:browser`를 실행하면 웹과 Control Plane을 한 번씩 빌드하고 모바일과 데스크톱 프로젝트를 나란히 돌린다. 모바일 프로젝트는 아래 "두 폭에서 돌릴 테스트" 의 표시가 있는 테스트만 돈다.
파일이나 옵션, 개발 서버, 고정 포트를 지정하면 한 실행에서 차례로 돌린다.
로컬 병렬 실행은 폭마다, CI는 shard마다 웹 서버, Control Plane, H2 DB와 임시 파일을 따로 만든다.
한 shard 안에서는 `workers: 1`을 유지한다. 서버 상태를 바꾸는 검사를 병렬로 돌리지 않는다.

- 다른 테스트가 만든 대화나 할 일을 다음 테스트의 준비 데이터로 쓰지 않는다.
  사용자 데이터는 `isolatedMember` fixture나 `helpers.ts`의 `isolatedUser`로 나눈다.
  실행, 폭, 테스트와 반복 번호가 주소에 반영된다. 준비한 에이전트는 테스트마다 지운다.
- 공통 fixture는 테스트 전후에 대역의 장애, provider 차단과 보류 설정을 초기화한다.
  profile과 실행 기록은 지우지 않으므로 공유 에이전트의 설정을 고쳤으면 테스트가 원래 값으로 돌린다.
- 문서 이동 뒤에는 스트리밍 HTML 조각의 배치와 `main`의 `aria-busy="false"`를 기다린다.
  SSR에 그려진 단추가 보인다는 사실만으로 이벤트가 붙었다고 판단하지 않는다.
  상태 변경 요청은 `clickAndWaitForResponse`로 응답 본문 수신까지 확인하고, 이어서 바뀐 화면을 단언한다.
  외부 스크립트를 막고 SSR 첫 그림을 확인하는 테스트만 `waitForShellReady: false`를 명시한다.
  그 테스트에서는 아직 준비 중인 `main`과 첫 그림의 색을 확인한다.
- SSE는 끝나지 않을 수 있으므로 전역 `networkidle`을 준비 조건으로 쓰지 않는다.
- 비동기 서버 작업은 해당 API의 완료 상태를 폴링한다. 고정 시간만 기다리지 않는다.
  폴링 간격 자체를 검사할 때는 `page.clock`으로 시간을 진행하고 요청 횟수와 화면 상태를 함께 본다.
- 첫 요청만 실패시키는 route는 카운터로 분기하고 검사 끝까지 유지한다. Chromium 155 미만은 마지막 `times: 1` route를 해제하는 동안 뒤따른 fetch를 유실할 수 있다([Playwright 회귀 검사](https://github.com/microsoft/playwright/pull/42924)). 복구 조회를 하는 검사는 HTTP 오류 수신만이 아니라 실제 이력과 추가 POST 횟수도 확인한다.
- 날짜만 보는 대역 화면은 `fixBrowserTime`으로 시각을 고정한다. 서버와 왕복하는 테스트는 서버 시각을 기준으로 데이터를 만든다.
  월별 집계의 준비 데이터는 러너의 시간대와 관계없이 `Asia/Seoul` 달력으로 만든다.
- 일반 동작 테스트는 움직임 줄이기를 켠다. 움직임 자체를 검사하는 spec은 `reducedMotion: "no-preference"`를 명시한다.
  짧은 움직임은 끝난 뒤 계산값을 읽지 않고 시작 사건을 기록해 검증한다.
  색 전환은 움직임 줄이기에서도 남을 수 있으므로 모드를 바꾼 뒤 최종 CSS 토큰 색까지 기다린다.

## 조건만 다른 테스트 합치기

화면을 여는 시간이 테스트 시간의 대부분이다. 같은 화면에서 입력값이나 상태만 다르면 테스트를 새로 만들지 않고 이어서 확인한다.

- 조건이 다른 카드는 한 대화에 함께 띄우거나, 상태만 바꾸고 다시 읽는다.
- 조건마다 `test.step("조건 이름", ...)` 으로 감싼다. 실패했을 때 어느 조건이 깨졌는지 이름으로 드러난다.
- 앞 조건의 결과가 뒤 조건의 확인을 통과시키지 않게, 바뀐 화면이 나타난 것을 먼저 확인한다.
- 폭에 따라 달라지지 않는 확인은 `@both` 테스트에 합치지 않는다. 합치면 휴대폰 폭에서도 돈다.

## 두 폭에서 돌릴 테스트

테스트는 기본으로 데스크톱 폭에서만 돈다(사용자 결정 2026-12-15). 제목 끝에 `@both` 를 붙인 테스트만 휴대폰 폭(모바일 프로젝트)에서도 돈다. 표시 없이 들어온 새 테스트는 데스크톱에서만 돈다.

- `@both` 를 붙이는 테스트
  - 배치, 위치, 스크롤, 터치를 보는 테스트(`boundingBox`, `toBeInViewport`, 스크롤 위치, 길게 누르기 등)
  - 가로 넘침과 말줄임을 보는 테스트(`scrollWidth` 를 `innerWidth` 나 `clientWidth` 와 비교, 초점 선이 잘리는지). 넓은 폭에서는 거의 늘 통과한다.
  - 휴대폰 폭에만 있는 화면(탭 바, 서랍, 아래에서 올라오는 시트, 전체 화면으로 덮는 원격 화면)을 보는 테스트
  - `testInfo.project.name` 으로 폭에 따라 다르게 단언하거나, 휴대폰 폭에서만 도는 테스트. 폭을 넘겨받아 다른 요소(휴대폰 카드와 데스크톱 표 등)를 고르는 도우미를 부르는 테스트도 여기에 든다
  - 화면 코드가 `useMediaQuery("(min-width: ...)")` 로 폭에 따라 다르게 그리는 컴포넌트를 보는 테스트
  - 안전 경계(권한, 비밀값, 결제 금지, 공개 정보) 테스트. 제목이 아니라 단언으로 고른다. 승인 단추가 없거나 막히는지, 들어온 HTML 이 요소를 만들지 않는지, 비밀 칸이 비는지, 권한 없는 경로가 거절되는지를 보면 붙인다.
- 붙이지 않는 테스트
  - 폭과 상관없는 동작(저장, 재시도, 상태 문구, 요청 횟수)만 보는 테스트
  - `page.setViewportSize` 로 폭을 직접 정하고 폭을 비교하지 않는 테스트. 두 프로젝트에서 같은 폭으로 돈다.
- 데스크톱에서 건너뛰는 테스트(`project.name !== "mobile"`)는 반드시 `@both` 를 붙인다. 붙이지 않으면 어느 폭에서도 돌지 않는다.
- 태그는 `{ tag }` 대신 제목 끝에 쓴다. 두 번째 인자를 더하면 포맷이 테스트 본문 전체를 다시 들여 쓴다.
- CI 의 모바일 shard 는 `@both` 테스트가 있는 파일만 나눈다(`shard-files.ts`).

## 서버 없는 spec

`page.setContent` 나 `about:blank` 위에서만 도는 spec 은 서버가 필요 없다. `pnpm test:browser:pure` 가 웹 빌드와 Control Plane 없이 몇 초에 돌리고, PR CI 의 `browser-pure` job 이 라벨 없이 돌린다. 실패하면 필수 체크 `required` 가 실패한다.

- 목록은 [`playwright.pure.config.ts`](playwright.pure.config.ts) 의 `PURE_SPECS` 가 갖는다. 새 spec 이 기준에 맞으면 그 배열에 파일 이름을 더한다.
- 기준: `fixtures.ts` 와 `helpers.ts` 가 아니라 `@playwright/test` 를 직접 가져오고, 상대 주소 이동, `page.request`, 웹이나 Control Plane 으로 가는 요청이 없다. 그 설정에는 baseURL 이 없어 상대 주소로 이동하면 실패한다.
- 목록의 spec 은 전체 설정의 shard 에서도 함께 돈다.

## 반복 실행

CI 가 어느 spec 을 몇 번 반복하는지는 `scripts/ci/browser-stability.mjs` 가 정한다.
반복 단계는 서버와 DB를 새로 띄우므로 빌드와 기동 시간이 한 번 더 든다. PR에 반복 단계의 실제 소요 시간을 적는다.

로컬에서도 관련 spec에 `--repeat-each=3 --retries=0`을 주어 반복을 확인한다. 모바일 프로젝트는 그 spec 의 `@both` 테스트만 돈다.
인자는 `persona.spec.ts`처럼 확장자까지 쓴다. Playwright는 전체 경로를 정규식으로 비교하므로 `persona`처럼 줄이면 작업 폴더 이름까지 매칭할 수 있다.

## 화면 갱신이 멎을 때

App Router는 Next.js가 묶어 넣은 React를 쓴다. `package.json`의 React만 올렸다고 런타임 결함이 고쳐졌다고 판단하지 않는다.
서버가 답했는데 화면 갱신이 멎으면 빌드한 서버에서 재현하고, 응답 도착과 화면 반영을 나눠 확인한다.
trace의 헤더 수신 시간이나 검사 종료 때의 `ERR_ABORTED`만으로 서버 응답이 끊겼다고 결론 내리지 않는다.
프레임워크를 고쳤으면 기본 화면 전환을 켠 상태에서 반복 검사를 통과시킨다.

## 승인·거절 탐색 QA

승인 대기 중에 새로고침하거나 승인 버튼을 연달아 눌렀을 때 대화와 도구 호출이 어떻게 바뀌는지 확인한다.
저장소 루트에서 의존성과 Chromium 을 준비한다.

```bash
pnpm --dir web install --frozen-lockfile
pnpm --dir web exec playwright install chromium
```

실행마다 새 임시 폴더를 만들어 증거를 모은다.

```bash
qa_dir="$(mktemp -d)"
TMPDIR="$qa_dir" BROWSER_CONNECTOR_CALLS_LOG="$qa_dir/connector-calls.json" \
  ASSISTANT_CONNECTOR_BINDING_APPLY_DELAY=3s \
  ASSISTANT_CONNECTOR_BINDING_APPLY_CRON='* * * * * *' \
  pnpm --dir web test:browser approval-exploration.spec.ts --trace on --output "$qa_dir/playwright"
```

[탐색 시나리오](approval-exploration.spec.ts)가 합성 사용자와 비공개 에이전트를 만들고 가짜 Hermes 의 「검사용 메모」를 붙인다.
반영이 끝나면 [플러그인 도구 검사](../../../test/e2e/fake-hermes/scenario-fixtures.ts) 입력을 대화에서 보내 승인 대기 줄을 만든다.
모바일·데스크톱 폭에서 각각 새 대화를 사용한다.

| 경로                       | 화면과 저장 상태                                                                                                           | 가짜 Hermes 의 도구 호출                |
| -------------------------- | -------------------------------------------------------------------------------------------------------------------------- | --------------------------------------- |
| 새로고침 뒤 승인 연속 클릭 | 같은 승인 카드와 인자가 보인다. 승인 요청은 한 번 나가고 카드는 닫힌다. 저장 상태는 `SUCCEEDED` 이고 완료 알림 줄이 보인다 | 해당 메모 인자로 `via: "execute"` 한 건 |
| 새로고침 뒤 거절           | 같은 승인 카드와 인자가 보인다. 거절 요청은 한 번 나가고 카드는 닫힌다. 저장 상태는 `REJECTED` 이고 거절 알림 줄이 보인다  | 해당 메모 인자로 남은 호출 0건          |

임시 폴더의 `playwright` 아래에서 새로고침 직후의 카드, 처리 뒤의 대화, Playwright trace 를 확인한다.
같은 폴더의 `connector-calls.json` 에서 화면의 합성 메모와 `argsJson` 의 글을 비교해 표의 호출 수를 확인한다.
`hook` 으로 메모 호출이 기록되면 승인 전에 도구가 실행된 것이다.
실패하거나 실행하지 못한 경우에는 실패 단계와 기대·실제 결과를 적고 trace 나 터미널 출력을 함께 보관한다.
