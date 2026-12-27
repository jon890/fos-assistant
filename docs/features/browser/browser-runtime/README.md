# 브라우저 갈아끼우기

상태: 일부 구현

covers: `docs/features/browser/browser-runtime/spec.md`

브라우저를 다른 것으로 바꿔도 비서의 코드와 우리 규칙을 고치지 않게 하는 계약이다. 두 가지를 바꿀 수 있다. 하나는 브라우저를 **띄우는 곳**이고, 다른 하나는 화면을 읽고 누르는 **도구**다.

브라우저는 열기, 읽기, 누르기, 입력, 사진, 원격 화면, 파일만 한다. 무엇을 막고 가릴지는 Control Plane 이 정한다.

띄우는 곳의 계약 `BrowserHost` 는 코드에 있고, 운영의 Docker 구현과 테스트에만 두는 둘째 구현이 함께 지킨다. 도구의 계약 `BrowserDriver` 와 [판단을 걷어 내는 PR](design.md#판단을-걷어-내는-pr) 은 아직 만들지 않았다. 외부 업체의 브라우저도 붙이지 않았다.

| 볼 것 | 문서 |
| --- | --- |
| 무엇을 지켜야 하는지, 누가 정했는지 | [스펙](spec.md) |
| 비서, 우리 규칙, 계약, 갈아끼우는 브라우저의 그림 | [흐름](flow.md) |
| 지금 코드를 셋으로 나눈 표, 계약, 안전, 세 브라우저 대입, PR 나눔 | [기술 설계](design.md) |
| 왜 이렇게 나눴고 무엇을 버렸는지 | [ADR-20261226 / browser-host-contract](../../../../browser/docs/adr/ADR-20261226-browser-host-contract.md) |

## 새 구현을 더하는 법

브라우저를 다른 방법으로 띄울 때의 순서다. 부르는 쪽(켜기와 되살리기, 비서 도구, 원격 화면, 저장한 로그인 넣기)은 고치지 않는다. 고쳐야 한다면 계약에서 빠진 것이 있다는 뜻이므로 [설계](design.md#계약의-층과-책임) 를 먼저 고친다.

1. `browser.docker` 옆에 새 하위 기능 패키지를 만들고 `infra` 에 `BrowserHost` 구현을 둔다. 번호의 모양은 구현이 정한다. 80자를 넘지 않고 주소와 열쇠를 담지 않는다.
2. 우리 브라우저 서비스를 함께 띄우면 같은 패키지에 `BrowserServiceRoutes` 를 구현한다. 화면, 창, 로그인, 파일 동작은 `browser.service` 의 것을 그대로 쓴다. 서비스의 열쇠는 `BrowserServiceKeys` 에서 받고, 준비 확인은 `BrowserServiceChecks` 에 맡긴다.
3. `BrowserHostContractTest` 를 상속한 테스트를 통과시킨다. 실제 Chromium 으로 도는 본보기는 `ProcessBrowserHostContractTest` 다.
4. [rule-11](../../../code-rules/rule-11.md) 의 검사에 새 패키지를 더한다. 그 패키지 밖이 구현을 쓰지 못하게 하고, 주소와 열쇠를 다루는 타입의 허용 목록에 넣는다.
5. 운영에는 `BrowserHost` 빈을 하나만 둔다. 구현을 설정으로 고르는 층은 두지 않는다.

우리 서비스를 띄울 수 없는 외부 업체의 브라우저는 화면 도구도 바꿔야 한다. 그 계약(`BrowserDriver`)이 들어온 뒤에 더한다. 로그인과 결제를 업체에 맡길지는 사용자가 먼저 정한다.

둘째 구현의 테스트는 저장소 root 에서 `npm ci --prefix browser --omit=dev --ignore-scripts` 를 한 번 하고, Chromium 실행 파일의 경로를 `TEST_CHROMIUM` 에 넣어 돌린다. 그 변수가 없으면 건너뛴다. CI 에서는 `browser-image.yml` 의 `second-host` 가 돌리고 Chromium 이 없으면 실패한다.

```bash
# cwd: backend/
./gradlew :app:test --rerun --tests '*ProcessBrowserHostContractTest'
```

Gradle 은 `TEST_CHROMIUM` 과 `browser/` 가 바뀐 것을 모른다. `--rerun` 이 없으면 앞에서 건너뛴 결과를 그대로 성공으로 볼 수 있다.

지금 브라우저가 켜지고 꺼지는 동작은 [사용자 브라우저](../user-browser/README.md) 가, 화면을 다루는 서비스는 [브라우저 서비스](../browser-service/README.md) 가 갖는다.
