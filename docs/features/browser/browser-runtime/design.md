# 브라우저를 다른 곳에서 띄우기 기술 설계

[스펙](spec.md)의 해결 방법이다. 코드 근거는 main `f9fe390cf`(2026-12-27)이다. 구현의 시작 조건이던 [#2799](https://github.com/jon890/fos-assistant/pull/2799) 가 머지돼 클래스와 호출 자리를 그 main 에 다시 맞췄다. 파일의 자리는 [합칠 클래스의 지금 자리](#합칠-클래스의-지금-자리) 가 갖는다. [PR 나눔](#pr-나눔) 3번까지 코드에 있다. `BrowserRef`, `BrowserServiceRoutes`, `ServiceRoute` 와 `locate` 가 그것이고, `locate` 는 4번까지 `BrowserRuntime` 에 있다. `BrowserHost` 와 `BrowserHealth` 등 나머지 새 이름은 아직 없다.

**이음매는 둘이다.** 하나는 Control Plane 안에서 "브라우저를 갖고 있는 곳" 을 가르는 계약 `BrowserHost` 이고, 다른 하나는 우리 브라우저 서비스가 Chromium 에 붙는 CDP 연결이다. 화면을 다루는 포트는 지금 있는 것을 그대로 쓰고 받는 값만 번호로 바꾼다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `BrowserScreenLink.Target` 과 `BrowserEndpoint` 의 컨테이너 번호와 주소를 `BrowserRef` 로 바꾼다. 번호를 주소와 열쇠로 바꾸는 일은 구현만 보는 `BrowserServiceRoutes` 가 한다. 구조 검사는 [구조 규칙](#구조-규칙) |
| REQ2 | [계약의 층과 책임](#계약의-층과-책임) |
| REQ3 | [못 하는 일을 값으로 답하기](#못-하는-일을-값으로-답하기) |
| REQ4 | `BrowserHost` 는 곳에 닿지 못하면 던지고, 없는 브라우저에는 `GONE` 으로 답한다. [상태](#상태) |
| REQ5 | [세 배치를 대입한 표](#세-배치를-대입한-표) |
| REQ6 | [보안 경계](#보안-경계) |
| REQ7 | [계약 테스트](#계약-테스트) |
| REQ8 | [PR 나눔](#pr-나눔) |
| REQ9 | 계약은 사용자 번호를 받지 않고 프로필 식별자와 번호만 받는다. [일마다 브라우저와 맞추기](#일마다-브라우저와-맞추기) |

## 계약의 층과 책임

| 층 | 맡는 것 | 모르는 것 | 갈리는 때 |
| --- | --- | --- | --- |
| 부르는 쪽(`browser`, `browser.login`, `mcp`, `connector`, `quality`) | 누가 써도 되는지, 승인과 결제 판정, 언제 켜고 끌지, 되살리기 횟수, 데이터베이스 줄 | 컨테이너, 주소, 열쇠, 이미지, 업체 | 갈리지 않는다 |
| 갖고 있는 곳 `BrowserHost` | 켜기, 닫기, 목록, 상태, 버전, 로그인 상태의 보관과 지우기, 기록 정리. 열쇠를 만들어 넘기는 일은 켜기 안에 숨긴다 | 사용자, 승인, 도구 | 브라우저를 두는 곳이 바뀔 때 |
| 화면을 다루는 곳(지금의 화면 포트) | 읽기, 조작, 로그인 칸, 창, 원격 화면. 구현은 우리 브라우저 서비스를 부르는 지금 클래스들이다 | 브라우저를 어디에 띄웠는지 | 갈리지 않는다. 어느 배치든 우리 서비스가 화면을 다룬다 |
| 우리 브라우저 서비스(`browser/service`) | 결제 단추 막기, 비밀 칸 가리기, 대상 확인, Playwright 조작 | 승인, 사용자 | Chromium 에 붙는 방법만 갈린다(CDP 주소) |

두 층으로 가른 까닭은 바뀌는 속도와 까닭이 다르기 때문이다. 브라우저를 두는 곳이 바뀌면 앞 층만 바뀌고, 비서의 동작이 바뀌면 뒤 층만 바뀐다. 지금은 `BrowserServiceLink` 하나에 열쇠 넘기기와 준비 확인, 복원된 탭 닫기가 섞여 있어 둘이 갈리지 않는다.

외부 업체를 쓰더라도 화면 층을 업체의 조작 API 로 바꾸지 않는다. 승인 확인과 결제 단추 막기를 잃는다는 [ADR-20261209 / browser-service](../../../../browser/docs/adr/ADR-20261209-browser-service.md) 의 기각이 그대로 선다.

### 번호

```java
/** 켠 브라우저 하나를 가리킨다. 뜻은 그것을 만든 BrowserHost 만 안다. */
record BrowserRef(String value) { }
```

- 부르는 쪽이 할 수 있는 일은 저장, 같은지 비교, 되돌려 주기 셋이다. 잘라 읽거나 로그에 풀어 적지 않는다. `toString` 은 값을 가린다.
- 켤 때마다 새 값이다. 같은 프로필로 다시 켜도 다르다. 지금 코드가 "그사이 다른 요청이 새로 켰는가" 를 번호 비교로 알기 때문에 이 성질이 꼭 있어야 한다.
- 주소, 열쇠, 토큰을 담지 않는다. 데이터베이스에 원문으로 저장되기 때문이다.
- 80자를 넘지 않는다. 지금 `user_browser` 의 두 칸(`container_id`, `service_container_id`)에 그대로 저장하고 마이그레이션을 만들지 않는다. 엔티티의 필드 이름만 바꾼다.

### 갖고 있는 곳의 계약

```java
public interface BrowserHost {

    /** 그 프로필로 새 브라우저를 켜고, 화면 동작을 바로 받을 수 있을 때 돌아온다. 못 켜면 남긴 것 없이 까닭을 답한다. */
    Opening open(String profileKey, Duration limit);

    /** 정상으로 닫고, 그 프로필에 넘기려고 남긴 열쇠도 지운다. 로그인 상태를 저장할 시간을 준다. 이미 없어도 성공이다. */
    void close(String profileKey, @Nullable BrowserRef browser);

    /** 저장을 기다리지 않고 그 브라우저만 버린다. 프로필에 남긴 열쇠는 건드리지 않는다. 이미 없어도 성공이다. */
    void discard(BrowserRef browser);

    /** 이 설치가 켠 브라우저를 끝난 것까지 모두 돌려준다. */
    List<HostedBrowser> list();

    /** 부를 길을 곳에 새로 물어 찾아 둔다. 찾았으면 참이다. 서비스에는 묻지 않는다. */
    boolean locate(BrowserRef browser);

    /** 지금 쓸 수 있는가. waitForRecovery 가 참이면 서비스가 다시 뜨는 것을 기다려 본다. */
    BrowserHealth health(BrowserRef browser, BrowserUse use, boolean waitForRecovery);

    /** 운영 배포 검사가 읽는 버전이다. 모르는 칸은 비운다. */
    HostedVersion version(BrowserRef browser);

    /** 그 프로필에 보관한 로그인 상태를 되돌릴 수 없게 지운다. 보관한 것이 없어도 성공이다. */
    void wipe(String profileKey);

    /** 보존 기간이 지난 동작 기록을 지운다. */
    void pruneLogs(String profileKey, LocalDate todayUtc);

    /** 앞 기동이 켠 브라우저를 이번 기동이 다룰 수 있는가. */
    boolean controlsEarlierBrowsers();
}

sealed interface Opening {
    record Opened(BrowserRef browser) implements Opening { }
    record NotOpened(Reason reason) implements Opening { }
    enum Reason { FAILED, EXITED, SERVICE_NOT_READY, TIMED_OUT }
}
record HostedBrowser(BrowserRef browser, String profileKey, boolean running) { }
record HostedVersion(String release, String commit, boolean reachable) { }
```

자리는 `browser.domain` 이다. 지금 브라우저 포트가 모두 거기 있다.

- **켜기 하나에 넣는 것**: 프로필 폴더 준비, 같은 프로필로 남은 브라우저 치우기, 컨테이너 만들기, 열쇠 쓰기, 켜기, 서비스 준비 기다리기, 복원된 탭 닫기, 서비스가 붙기 기다리기, 열쇠 파일 지우기다. 지금 `UserBrowserService` 의 `launch` 와 `awaitReady` 가 이 순서로 부르는 것을 그대로 옮긴다. 대기 중인 쿠키 지우기와 줄을 `RUNNING` 으로 바꾸는 일은 부르는 쪽에 남고, 켜기가 돌아온 뒤 지금처럼 사용자 잠금 안에서 한다. 거기서 실패하면 부르는 쪽이 `discard` 한다.
- **켜기 전에 프로필 식별자가 데이터베이스에 있어야 한다**: 켜는 도중 Control Plane 이 죽으면 번호를 저장하지 못한다. `list` 가 프로필 식별자를 함께 주므로 상태 맞추기가 주인을 찾아 치운다. 지금 라벨로 찾는 방식과 같다.
- **닫기와 버리기를 나누는 까닭**: 지금 사용자가 끄면 10초까지 기다려 닫은 뒤 지우고, 남은 컨테이너를 치울 때는 바로 강제로 지운다. 하나로 합치면 어느 한쪽의 동작이 바뀐다. 열쇠를 지우는 범위도 다르다.
- **`close` 가 프로필 식별자를 받는 까닭**: 지금 끄기(`halt`)는 컨테이너를 지운 뒤 프로필 식별자로 열쇠 파일도 지운다. 켤 때의 삭제가 실패해 남은 파일을 여기서 치운다. 번호만 받으면 구현이 그 파일을 찾지 못한다. 순서는 지금과 같이 멈추기, 지우기, 열쇠 파일 지우기이고, 앞의 둘이 실패하면 던지고 열쇠 파일은 다음 닫기에 맡긴다. 줄에 번호가 없으면(`null`) 열쇠 파일만 지운다. 부르는 쪽은 줄을 `STOPPING` 으로 바꾼 뒤에만 부르므로, 같은 프로필의 새 켜기와 겹치지 않는다.
- **`discard` 는 새 브라우저의 열쇠를 지우지 않는다**: 열쇠 파일의 자리는 프로필마다 하나다. 서비스가 거듭 죽은 브라우저(`serviceFailed`)나 고아를 치우는 사이에 다른 요청이 같은 프로필로 새 브라우저를 켜고 있으면, 그 자리의 파일은 새 브라우저의 것이다. 그래서 `discard` 는 프로필 식별자를 받지 않고, 구현도 번호에서 프로필을 알아내 열쇠를 지우지 않는다. 남은 파일은 다음 켜기가 바꿔 쓰거나 `close` 와 `wipe` 가 지운다. 켜기 안에서 실패한 브라우저의 열쇠 파일은 `open` 이 스스로 지운다.
- **`release` 는 보여 주기만 한다**: Docker 에서는 이미지 태그다. 운영 조회의 응답에 그대로 싣고, 부르는 쪽은 비교하거나 뜻을 읽지 않는다. 버전이 다른지는 `health` 의 `OUTDATED` 로만 안다.
- **`controlsEarlierBrowsers`**: 지금 `keysPersist` 와 같다. 열쇠를 저장하지 못하는 설치는 Control Plane 이 다시 뜨면 켜져 있던 브라우저를 다루지 못한다. 거짓이면 뜰 때 "다룰 수 있는 번호" 칸을 비우고, 다음에 쓸 때 한 번 껐다 켠다. 부르는 쪽은 까닭이 열쇠인지 모른다.
- **실패**: 곳에 닿지 못하거나 답을 읽지 못하면 던진다. 켜기만 예외로, 던지지 않고 `FAILED` 로 답한다. 요청이 이미 처리됐을 수 있으므로 다시 보내지 않고 남은 것은 `list` 로 치운다. 메시지에 응답 본문과 주소를 싣지 않는다. 지금 `BrowserRuntime` 의 규칙이다.
- **운영 조회의 기대 commit**: `GET /internal/ops/browser-images` 가 답하는 `expectedCommit` 은 배포 설정이라 계약에 넣지 않는다. 조회가 설정에서 바로 읽고, 브라우저마다의 값만 `version` 에서 받는다.

### 상태

`BrowserHealth` 는 지금 네 곳에 흩어진 판정(주소 유무, 종료 코드, 서비스 준비 답, 이미지 비교)을 일곱 값 가운데 하나로 모은다. 부르는 쪽은 값마다 지금 하던 일을 그대로 한다.

| 값 | 지금의 무엇인가 | 부르는 쪽이 하는 일(지금과 같다) |
| --- | --- | --- |
| `USABLE` | `READY`. 켤 때부터 commit 이 달랐던 `STALE` 도 포함한다 | 그대로 쓴다 |
| `OUTDATED` | `MISMATCH`, 이미지 태그 다름, 켠 뒤에 달라진 `STALE` | 미룰 까닭이 없으면 껐다 켠다. 되살리기 횟수에 세지 않는다 |
| `NOT_ANSWERING` | `CHROMIUM_DOWN` | 0.5초 뒤 다시 보고 껐다 켠다. 되살리기 한 번으로 센다 |
| `UNROUTABLE` | 컨테이너는 도는데 브라우저 망의 주소가 없음(`no_cdp_address`) | 비서 도구는 `NOT_ANSWERING` 과 같이 0.5초 뒤 다시 보고 껐다 켠다. 점검은 돌고 있으므로 줄을 그대로 둔다 |
| `UNREACHABLE` | 컨테이너가 돌고 주소도 있는데 서비스가 답하지 않음 | 끄지 않는다 |
| `BROKEN_DOWN` | 종료 코드 76. 서비스가 거듭 죽어 끝남 | 줄을 `FAILED` 로 두고 되살리기 한 번으로 센다 |
| `GONE` | 컨테이너가 없거나 다른 까닭으로 끝남 | 점검은 줄을 `STOPPED` 로 맞춘다. 비서 도구는 0.5초 뒤 다시 보고 다시 켠다. 되살리기 한 번으로 센다 |

- **`UNROUTABLE` 과 `UNREACHABLE` 을 합치지 않는다.** 주소가 있으면 서비스가 다시 뜰 수 있어 기다리고, 주소가 없으면 기다려도 부를 길이 생기지 않아 껐다 켠다. 합치면 주소 없는 브라우저가 복구되지 않는다.
- **0.5초 뒤에 다시 볼 때**는 `locate` 로 길을 새로 찾고 `health` 를 묻는다. `NOT_ANSWERING`, `UNROUTABLE`, `GONE` 이면 껐다 켠다. 그사이 주소가 생겨 Chromium 이 답하거나 `UNREACHABLE` 이면 지금처럼 그대로 쓴다.
- 사람이 쥐었거나 로그인 칸을 채우는 중이면 지금처럼 되살리지 않는다. 되살리기 상한도 그대로다.
- 켤 때부터 commit 이 달랐던 컨테이너를 기억하는 일(`BrowserImageVersions` 의 `staleAtStart`)은 구현 안으로 들어간다. 부르는 쪽은 `OUTDATED` 하나만 본다.
- 비서 도구가 아닌 진입점(`ensureUsable`)은 `locate` 가 거짓이면(`UNROUTABLE`, `GONE`, `BROKEN_DOWN`) 지금처럼 `BROWSER_START_FAILED` 로 끝낸다. 주소가 없을 때의 답과 같다.
- 외부 업체가 시간 상한으로 세션을 끝내면 `GONE` 이다. 새 값을 만들지 않는다.
- 끝난 브라우저를 더 볼 수 없는 곳은 `GONE` 으로 답한다. 곳 자체가 답하지 않으면 `GONE` 이 아니라 예외다. 브라우저 관리 프록시가 답하지 않으면 지금도 `DockerProxyBrowserRuntime` 이 `BROWSER_UNAVAILABLE` 을 던진다([#2841](https://github.com/jon890/fos-assistant/pull/2841)). 이 예외가 그 코드를 그대로 쓴다.

### 화면을 다루는 포트

`BrowserScreenLink`, `BrowserLoginLink`, `BrowserWindowLink`, `BrowserRemoteScreen`, `BrowserFileLink` 는 이름과 메서드를 그대로 두고 `Target` 이 갖던 컨테이너 번호와 주소를 `BrowserRef` 하나로 바꿨다. `Target` 자체는 남겼다. 어느 대화의 일인지도 갖고 있어 받은 파일과 구매 탭을 그 대화에 묶기 때문이다. 평가용 주문(`SyntheticOrders`)은 번호를 받는 작은 포트 `BrowserEvaluationLink` 를 지난다.

원격 화면의 `connect` 는 던지지 않고 연결됨, 지원하지 않음, 닿지 못함 가운데 하나로 답한다. 닿지 못함은 원인의 종류 이름을 담고, 부르는 쪽이 그 이름만 경고에 남긴다. 파일 포트의 답에도 "지원하지 않음" 이 있다. 부르는 쪽은 지원하지 않음과 닿지 못함을 같은 실패로 옮기므로 사용자와 비서가 받는 답은 앞과 같다. 지금 이미지는 스트림 연결을 거절할 때 소켓을 끊기만 해, 스트림이 없는 옛 이미지도 닿지 못함으로 보인다.

구현 클래스는 그대로고, 주소와 열쇠를 얻는 길만 달라졌다.

```java
/** browser.service.application.port. 화면 구현과 BrowserHost 구현만 본다. 번호가 가리키는 우리 서비스의 자리다. */
interface BrowserServiceRoutes {
    Optional<ServiceRoute> route(BrowserRef browser);
}
/** 열쇠를 품는다. toString 은 가린다. 저장하거나 로그에 남기지 않는다. */
record ServiceRoute(URI http, URI stream, byte[] key) { }
```

`BrowserServiceClient` 가 고정으로 갖던 `http`, `ws`, 포트 계산, 컨테이너 번호로 열쇠 만들기가 이 뒤에 있다. Docker 구현은 `DockerServiceRoutes` 이고 계산식은 앞과 같다. `docker.infra` 는 `service.application` 의 빈을 쓰지 못하므로([rule-5](../../../code-rules/rule-5.md)) 열쇠는 `BrowserServiceSecret` 이 구현하는 포트 `BrowserServiceKeys` 로 얻는다.

### 길을 찾는 때와 보관하는 규칙

앞에서는 부르는 쪽이 진입점에서 `cdpAddress` 로 주소를 한 번 얻어 `Target` 에 담고, 그 일이 끝날 때까지 여러 동작에 썼다. 번호만 넘겨도 조회가 늘지 않도록 **찾기는 `locate`, 쓰기는 `route`** 로 나눴다.

- **찾는 때**: `open` 과 `locate` 는 늘 곳에 새로 묻고, 찾은 주소를 번호마다 보관한다. `health` 는 보관한 길로 서비스를 부르고, 태그를 비교하는 설정이거나 보관한 길이 없거나 서비스가 답하지 않을 때만 곳에 한 번 묻는다.
- **`route` 는 곳에 묻지 않는다**: 보관한 주소만 돌려준다. 없으면 빈 값이고 화면 동작은 "닿지 못함" 이다. 그래서 일을 하는 도중 프록시가 잠깐 답하지 않아도 이미 찾은 길로 끝까지 간다.
- **보관하는 것**: 주소뿐이고 프로세스 메모리에만 둔다. 열쇠는 지금처럼 부를 때마다 다시 만든다. Control Plane 이 다시 뜨면 비어 있고, 다음 진입점의 `locate` 가 채운다.
- **지우는 때**: `close` 와 `discard`, 곳이 "없다" 거나 "주소가 없다" 고 답한 때, 같은 프로필로 새로 켠 때다. 곳에 닿지 못해 던진 조회와 서비스의 "닿지 못함" 은 보관한 길을 지우지 않는다.
- **낡은 길로 다른 브라우저를 다루지 않는다**: 주소와 열쇠를 늘 같은 번호로 구한다. 그 주소를 새 컨테이너가 물려받았어도 열쇠가 달라 요청이 거절되고, 서명이 맞지 않는 답은 지금처럼 닿지 못한 것으로 본다.
- 이미 연 원격 화면과 로그인 감시는 자기 연결을 계속 쓴다. 다시 연결할 때는 진입점부터 지난다.

주소가 있는지 보던 확인은 모두 `locate` 가 대신한다. `locate` 가 곳에 묻는 횟수는 자리마다 앞과 같다. 마지막 두 줄의 `health` 와 `open`, `version` 은 4번이 들이고, 그때까지는 그 자리도 `locate` 다음 `BrowserServiceLink` 를 부른다.

| `cdpAddress` 를 보던 자리 | 바꾼 뒤 |
| --- | --- |
| `UserBrowserService.awaitEndpoint` 의 첫 조회와, 줄이 바뀌었을 때의 두 번째 조회 | `locate`. 거짓이면 지금처럼 줄을 다시 읽고, 그래도 거짓이면 `BROWSER_START_FAILED` |
| `UserBrowserService.openScreen` 의 다시 확인 | 번호가 같은지 보고 `locate`. 거짓이면 `BROWSER_START_FAILED` |
| `BrowserTabControl.running` | 사용자 잠금 안에서 `locate`. 거짓이면 켜져 있지 않은 것으로 본다 |
| `BrowserLeftTabs`, `BrowserScreenLifecycle.trim` | `locate`. 거짓이면 아무것도 하지 않는다 |
| `BrowserSiteCookies.clearRunning` | `locate`. 거짓이면 지금처럼 던진다 |
| `UserBrowserRevival.ensureReachable` 의 0.5초 뒤 다시 보기 | `locate` 다음 `health` |
| `UserBrowserService.awaitReady`, `BrowserImageVersions.snapshot` 의 버전 조회 | 구현 안으로 들어간다(`open`, `version`) |

종료 코드(`exitCode`)는 `UserBrowserService.awaitReady` 와 `UserBrowserRevival.serviceFailed` 가, 이미지 태그(`image`)는 `BrowserImageVersions` 의 `tagDiffers` 와 `snapshot` 이 묻는다. 셋 다 같은 조회 요청이라 프록시가 받는 횟수에 함께 든다.

CDP 이름이 붙어 있던 두 값은 부르는 쪽이 보는 이름만 바꿨다. 창 하나는 `BrowserWindow`(옛 `CdpTarget`), 화면 연결 실패의 종류는 `ScreenFailure`(옛 `CdpFailure`)다. 둘 다 CDP 주소를 담지 않는다. 실패 로그의 `cdp=` 글자는 그대로다.

## 못 하는 일을 값으로 답하기

`AgentRuntime` 처럼 차이는 예외나 부르는 쪽의 분기가 아니라 답의 값으로 드러낸다. 네 가지로 정한다.

| 경우 | 답 | 지금 있는 예 |
| --- | --- | --- |
| 하지 않아도 부르는 쪽의 결과가 같다 | 아무것도 하지 않고 성공 | 없는 컨테이너 지우기 |
| 모르는 정보다 | 빈 값 | 로그인 화면 표시를 지원하지 않는 이미지에 빈 객체를 답하는 `BrowserServiceLogins` |
| 시킨 일을 하지 못했다 | `Refused` 의 code `unsupported`. 동작을 시작하지 않았다는 뜻이다. `Refused` 가 없는 원격 화면과 파일 포트는 "지원하지 않음" 값이다 | `Refused` 의 다른 거절 code. 받은 파일 동작이 없는 옛 이미지는 그 도구만 실패하고 나머지는 그대로 쓴다 |
| 부르기 전에 알아야 흐름이 갈린다 | 계약의 물음 하나 | `controlsEarlierBrowsers` |

- **성공으로 꾸미지 않는다.** 확인 창에 답하지 못했는데 답했다고 하거나, 끝까지 하지 못한 조작을 끝났다고 하지 않는다.
- **구현의 종류를 묻는 메서드를 두지 않는다.** 부르는 쪽에 "Docker 이면" 이 필요해지면 계약에 값이 빠진 것이다. 값을 더한다.
- **능력 목록을 두지 않는다.** 지금 미리 물어 갈라지는 자리가 `controlsEarlierBrowsers` 하나다. 우리 서비스의 동작 목록(`operations`)은 버전을 맞추는 구현 안의 값으로 남는다.

배치마다 달라질 수 있는 네 능력은 이렇게 답한다.

| 능력 | 지원하지 않으면 | 부르는 쪽의 대체 흐름 | 운영 구현에 꼭 있어야 하나 |
| --- | --- | --- | --- |
| 사람이 보는 화면 스트림 | `connect` 가 "지원하지 않음" 으로 답한다 | 지금의 화면 열기 실패(`BROWSER_START_FAILED`)와 카드의 실패 안내 | 그렇다. 없으면 로그인과 결제를 사람에게 넘길 수 없다 |
| 열린 탭 되살리기 | 답할 것이 없다. 계약은 "새로 켠 브라우저는 빈 화면 하나" 다 | 지금도 켠 직후 복원된 탭을 닫고, 부르는 쪽은 "다시 켰다" 를 받아 주소를 다시 연다 | 아니다. 되살려도 닫아야 한다 |
| 프로필 보관 | 켜기는 빈 로그인 상태로 성공하고 `wipe` 는 아무것도 하지 않고 성공한다 | 비서가 화면을 읽어 로그인이 풀린 것을 알고 저장한 로그인이나 로그인 카드로 간다 | 아니다. 일마다 브라우저 설계는 오히려 이어받지 않는다 |
| 확인 창 답하기 | 떠 있는 창은 지금처럼 답에 담아 알리고, 답하는 단계는 `unsupported` 로 거절한다 | 사람에게 넘긴다 | 그렇다. 사람이 원격 화면에서도 답하지 못하면 화면이 멈춘다 |

"꼭 있어야 한다" 는 두 줄은 계약 테스트가 운영 구현에 요구한다. 테스트용 구현은 없어도 된다.

## 세 배치를 대입한 표

- **(가)** 지금처럼 같은 서버의 Docker.
- **(나)** 우리 이미지를 다른 서버에서 띄운다. 그 서버에 켜고 끄고 폴더를 다루는 작은 관리 서비스를 하나 둔다. Docker 의 관리 창구를 네트워크로 그대로 열지 않는다.
- **(다)** 외부 업체의 브라우저에 CDP 로 붙는다. 우리 브라우저 서비스는 Chromium 없이 우리 쪽에서 돌고, 업체가 준 CDP 주소에 붙는다.

"구현만" 은 계약과 부르는 쪽을 고치지 않는다는 뜻이다.

| 계약의 메서드 | (가) 같은 서버 | (나) 다른 서버 | (다) 외부 업체 | 구현만 더하면 되나 |
| --- | --- | --- | --- | --- |
| `open` | 지금 순서를 그대로 옮긴다 | 관리 서비스가 그 서버의 폴더와 열쇠 파일을 다룬다 | 세션을 만들고, 우리 서비스를 띄워 CDP 주소를 비밀값으로 넘긴다. 녹화와 기록을 끈다 | 그렇다 |
| `close` | 멈추고 지운 뒤 프로필 폴더의 열쇠 파일을 지운다 | 같다. 열쇠 파일은 관리 서비스가 지운다 | 로그인 상태 저장을 켰으면 저장이 끝난 뒤 세션을 끝내고 우리 서비스를 끈다 | 그렇다 |
| `discard` | 강제로 지운다 | 같다 | 세션을 끝낸다. 저장하지 않는다 | 그렇다 |
| `list` | 라벨이 붙은 컨테이너 | 관리 서비스의 목록 | 업체의 세션 목록. 프로필 식별자는 세션에 붙이는 이름이나 메타데이터로 단다 | 그렇다. 업체가 이름이나 메타데이터를 받지 않으면 그 업체는 쓰지 않는다 |
| `locate` | 컨테이너의 망 주소를 읽는다 | 관리 서비스가 답한 주소 | 세션이 도는지 묻고 우리 서비스의 주소를 찾는다. 세션은 도는데 붙을 주소가 없으면 거짓이다 | 그렇다 |
| `health` | 준비 답, 종료 코드, 주소 유무, 태그 비교 | 같다. 서버 사이 연결이 끊기면 예외 | 세션 상태와 우리 서비스의 준비 답을 합친다. `OUTDATED` 는 우리 서비스의 버전만 본다 | 그렇다 |
| `version` | 이미지 태그와 commit | 같다 | `release` 는 비우고 우리 서비스의 commit 을 답한다 | 그렇다. 운영 조회 응답의 `image` 는 지금도 비울 수 있다 |
| `wipe` | 프로필 폴더를 지운다 | 관리 서비스가 지운다 | 업체에 보관한 로그인 상태를 지운다. 보관하지 않으면 할 일이 없다 | 그렇다 |
| `pruneLogs` | 프로필 폴더의 기록을 지운다 | 관리 서비스가 지운다 | 기록은 우리 서비스가 우리 쪽에 남긴다 | 그렇다 |
| `controlsEarlierBrowsers` | 열쇠를 저장하는 설치면 참 | 같다 | 업체 key 를 저장하면 참 | 그렇다 |
| 화면 읽기, 조작, 창, 로그인 칸 | 지금 구현 | 지금 구현. 길만 암호화한 주소로 바뀐다 | 지금 구현. 우리 서비스가 CDP 에 붙는 부분을 넓힌다 | 계약은 그렇다. 우리 서비스의 코드는 고쳐야 한다(아래) |
| 원격 화면과 로그인 감시 | 지금 구현 | 같다 | 지금 구현. 업체의 라이브 화면을 쓰지 않고 우리 서비스가 CDP 로 화면을 받는다 | 위와 같다 |
| 파일 내려받기, 평가용 주문 | 지금 구현 | 같다 | 받은 파일이 업체 서버에 생긴다. 우리 쪽으로 옮기는 길이 업체마다 다르다. 인쇄한 PDF 는 Chromium 실행 인자가 필요해 되지 않을 수 있다 | 계약은 그렇다. 되지 않으면 `unsupported` 다 |

계약을 고쳐야 하는 줄은 없다. 대신 (나)와 (다)에는 구현 하나로 끝나지 않는 일이 남는다. 지금 하지 않고, 그 배치를 정할 때 한다.

| 배치 | 남는 일 | 까닭 |
| --- | --- | --- |
| (나) | Control Plane 과 서비스 사이 전체를 암호화한다 | 지금 로그인 값과 원격 화면만 봉인하고 읽은 글과 사진, 받은 파일은 같은 서버의 망에서 평문으로 다닌다. 받는 출발 주소도 고정 주소 하나로 막는다 |
| (나) | 다른 서버의 관리 서비스를 만든다 | 지금 프로필 폴더와 열쇠 파일은 같은 서버의 파일 쓰기다 |
| (다) | 우리 서비스가 loopback 밖의 CDP 주소에 붙게 한다 | `browser/service/server/connection.ts` 는 같은 기계의 포트만 받고, 버전 주소와 탭마다 다른 연결을 쓴다. 업체가 브라우저 단위 연결 하나만 주면 그 안에서 탭을 나눠야 한다 |
| (다) | 확인 창 감시를 시작 스크립트 밖으로 옮긴다 | 지금 확인 창은 `browser/entrypoint.ts` 의 시작 프로세스가 따로 붙어 본다. 업체가 연결 둘을 함께 받는지 확인해야 한다 |
| (다) | 언어, 시간대, 창 크기, 비밀번호 관리자 끄기를 업체 설정으로 맞춘다 | 지금은 이미지와 실행 인자가 정한다 |

### 외부 업체 확인

2026-12-26 에 확인했다. **업체 문서 사이트의 본문은 읽지 못했다.** 이 세션의 네트워크가 막아서다. 대신 업체가 npm 에 직접 올린 공식 SDK 를 내려받아 타입과 설명 글을 읽었고, 표에 「검색」 이라고 적은 칸은 공식 문서 사이트를 대상으로 한 검색의 요약만 본 것이다. 붙일 업체를 정할 때 문서 본문과 실제 계정으로 다시 확인한다.

| 확인한 것 | Browserbase | Kernel | AWS Bedrock AgentCore Browser |
| --- | --- | --- | --- |
| 읽은 것 | [`@browserbasehq/sdk`](https://www.npmjs.com/package/@browserbasehq/sdk) 2.31.0 | [`@onkernel/sdk`](https://www.npmjs.com/package/@onkernel/sdk) 0.166.0 | [`@aws-sdk/client-bedrock-agentcore`](https://www.npmjs.com/package/@aws-sdk/client-bedrock-agentcore) 3.1197.0 |
| 붙는 주소 | `connectUrl`(WebSocket). [Playwright 의 CDP 연결](https://docs.browserbase.com/platform/browser/getting-started/using-browser-session)로 쓴다(검색) | `cdp_ws_url`, 그리고 BiDi 용 `webdriver_ws_url` | `automationStream.streamEndpoint`(WebSocket). [Playwright 로 붙는다](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/browser-building-agents.html)(검색) |
| 켜기, 끝내기, 목록, 상태 | 만들기, 바꾸기, 목록, 상태 다섯 값 | 만들기, 지우기, 상태로 거르는 목록 | 시작, 멈춤, 목록, 상태 셋(`ACTIVE`, `STOPPING`, `STOPPED`) |
| 우리 식별자 달기 | `userMetadata` | 세션 이름 | 세션 이름 |
| 시간 상한 | 최대 6시간 | 쓰지 않은 시간으로 끝난다. 기본 60초, 최대 72시간이고 CDP 연결은 쓰는 것으로 친다 | [기본 15분, 최대 8시간](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/browser-resource-session-management.html)(검색) |
| 로그인 상태 보관 | Context. 저장은 켜야 하고 기본은 꺼짐. 지울 수 있다. [보관할 때 암호화한다](https://docs.browserbase.com/platform/browser/core-features/contexts)(검색) | Profile. 만들고 지우고 내려받는다. 도는 중에 저장하면 브라우저가 다시 뜨고 연결이 끊긴다 | 프로필 저장 요청이 따로 있다. 세션이 살아 있을 때만 된다 |
| 사람이 보는 화면 | 라이브 주소 | 라이브 주소. 보기 전용과 조작을 나눠 만들고, "주소를 자격 증명처럼 다루라" 고 적혀 있다 | 라이브 연결 |
| 녹화와 기록 | **녹화와 기록이 기본으로 켜져 있다**(`recordSession`, `logSession`). 사람 확인 자동 풀기(`solveCaptchas`)도 기본 켜짐이다 | 다시보기 녹화는 따로 시작한다. 동작 기록(`telemetry`)은 설정을 빼면 시작하지 않는다 | [브라우저 도구를 만들 때 켜는 설정](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/browser-session-recording.html)이다(검색) |
| 지역 | 미국 둘, 독일, 싱가포르(`ap-southeast-1`). 한국은 없다 | 미국 둘, 유럽, 동남아. 한국은 없다 | [서울이 VPC 안내의 목록에 있다](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/agentcore-vpc.html)(검색). 브라우저가 서울에서 도는지는 확인 못 함 |
| 우리 이미지 올리기 | 찾지 못했다 | 이미지를 올리는 방법은 찾지 못했다. 브라우저가 있는 기계에서 프로세스를 띄우는 API 가 있다 | 찾지 못했다 |

표에서 계약에 닿는 것은 셋이다.

1. 셋 모두 켜기, 끝내기, 목록, 상태와 이름이나 메타데이터를 준다. `BrowserHost` 의 모양으로 옮길 수 있다.
2. 셋 모두 시간 상한이나 쓰지 않은 시간으로 세션을 끝낸다. 로그인 카드에서 사람을 기다리는 동안 끝날 수 있고, 계약에서는 `GONE` 이다.
3. 기본값이 우리 규칙과 반대인 업체가 있다. 켜기가 끄는 설정을 넣지 않으면 로그인과 결제 화면이 녹화된다. 그래서 끄기를 [보안 경계](#계약이-요구하는-것)의 필수 조건으로 둔다.

### ACP 처럼 쓸 표준이 있는가

ACP 자리에 맞는 표준은 브라우저 쪽에서 둘로 나뉜다. 화면을 다루는 연결에는 후보가 있고, 브라우저를 갖고 있는 곳에는 없다.

| 무엇 | CDP | WebDriver BiDi |
| --- | --- | --- |
| 원격에서 브라우저 켜기, 나열하기, 로그인 상태 보관하기 | 우리가 쓰는 범위에 없다. 켜 둔 브라우저에 붙는 규약이다 | 없다. 명령 목록에는 `session.new`, `browser.close`, 사용자 문맥 만들기까지만 있다 |
| 지금 우리 코드 | Playwright 의 `connectOverCDP` 와 원격 화면이 쓴다 | 쓰지 않는다 |
| 외부 업체 | 확인한 셋 모두 준다 | 확인한 셋 가운데 Kernel 이 준다 |
| Playwright | 지원한다. "Chromium 계열만", "Playwright 자체 연결보다 충실도가 많이 낮다" 고 적혀 있다([`playwright-core`](https://www.npmjs.com/package/playwright-core) 1.66.1 의 타입 설명) | [도입을 막는 문제를 모은 이슈](https://github.com/microsoft/playwright/issues/32577)가 열려 있다(본문을 읽음) |
| 화면 스트림 | `Page.startScreencast` 가 프레임을 사건으로 보낸다. 실험 표시가 붙어 있다([`devtools-protocol`](https://www.npmjs.com/package/devtools-protocol)) | `browsingContext.startScreencast` 의 답은 파일 경로다. 사람이 바로 보는 화면에는 맞지 않는다([`webdriver-bidi-protocol`](https://www.npmjs.com/package/webdriver-bidi-protocol) 1.0.2) |
| 확인 창 | 열림 사건과 답하기 명령이 있다 | 열림 사건과 답하기 명령이 있다 |
| 브라우저 종류 | Chromium 계열 | 여러 브라우저를 겨냥한 W3C 표준 초안이다 |

정한 것은 이렇다(작성자).

- 우리 서비스와 Chromium 사이의 이음매로 **CDP** 를 쓴다. 지금 쓰고 있고, 확인한 업체 셋이 모두 주며, 원격 화면에 필요한 프레임 사건이 있다.
- **CDP 를 Control Plane 의 계약으로 올리지 않는다.** CDP 주소를 쥔 쪽은 결제 단추를 포함해 무엇이든 누를 수 있어 승인 경계가 사라진다. 켜기와 보관도 표현하지 못한다.
- 갖고 있는 곳의 계약은 `BrowserHost` 로 우리가 정한다. ACP 와 달리 업체 하나를 더할 때마다 구현 하나가 든다. 업체마다 만들기 요청과 녹화 설정이 달라서다.
- BiDi 로 옮기는 일은 Playwright 가 정식으로 지원하고 실시간 화면을 받을 길이 생겼을 때 다시 본다. 그때도 바뀌는 것은 우리 서비스 안이다.

## 보안 경계

### 외부 업체를 지나는 것

(다)에서는 브라우저의 메모리와 화면이 업체의 기계에 있다. 우리가 보내는 길을 암호화해도 브라우저 안에서는 평문이어야 동작하므로, 아래를 업체가 볼 수 있다. 계약으로 가릴 수 없다.

| 지나는 것 | (가) 지금 | (나) 우리의 다른 서버 | (다) 외부 업체 |
| --- | --- | --- | --- |
| 저장한 로그인의 비밀번호를 칸에 넣는 순간 | 우리 서버 안 | 우리 서버 사이. 봉인돼 있다 | 업체의 브라우저와 CDP 연결에 평문으로 있다 |
| 쿠키와 로그인 상태 | 사용자 프로필 폴더 | 다른 서버의 폴더 | 업체의 세션 메모리. 보관을 켜면 업체의 저장소 |
| 주문서와 결제 화면, 주소와 전화번호 | 우리 서버 안 | 우리 서버 사이 | 업체의 화면. 녹화를 끄지 않으면 녹화에도 |
| 사이트가 보는 접속 주소 | 지금 서버의 회선 | 그 서버의 회선 | 업체 데이터센터 |

**확인하지 않은 추정**: 국내 사이트가 데이터센터에서 온 접속을 막을 수 있다. 재 본 적이 없다. 로그인과 결제 사이트에서 막히면 (나)와 (다) 모두 쓸모가 줄어든다. 붙이기를 정하기 전에 로그인하지 않는 화면으로 먼저 잰다. 막혔을 때 우회하는 프록시나 사람 확인 자동 풀기는 계약에 넣지 않는다.

### 계약이 요구하는 것

운영에 쓰는 `BrowserHost` 구현은 모두 지킨다.

1. **녹화와 내용 기록을 끈다.** 켤 때 끄는 설정을 보낸다. 끌 수 없거나 꺼졌는지 확인할 수 없으면 켜지 않고 `NotOpened` 로 답한다. Browserbase 의 세션 답 타입에는 녹화가 꺼졌는지 알리는 칸이 없었으므로 다른 확인 방법을 찾아야 한다.
2. **연결 주소와 라이브 화면 주소를 비밀값으로 다룬다.** 번호, 데이터베이스, 로그, 예외, 웹 응답에 넣지 않는다. 사람에게는 업체의 라이브 주소를 주지 않고 지금의 원격 화면만 준다. 그래야 카드 확인과 사람 차지 판정이 그대로 걸린다.
3. **길 전체를 암호화한다.** 같은 서버를 벗어나는 모든 연결은 상대를 확인하는 TLS 를 쓴다. 지금의 서명과 봉인은 그 위에 그대로 둔다.
4. **브라우저 하나를 두 사용자가 나눠 쓰지 않는다.** 문맥만 나누지 않는다. 프로필 식별자마다 세션 하나다.
5. **지우기는 진짜 지우기다.** `wipe` 는 업체에 남은 로그인 상태, 녹화, 내려받은 파일까지 지운다. 지우지 못하면 던진다. 성공으로 답하지 않는다.
6. **자동으로 풀거나 대신 판단하는 업체 기능을 끈다.** 사람 확인 자동 풀기, 업체의 AI 조작, 업체가 맡는 로그인이 해당한다. 사람 확인은 사람에게 넘기는 지금 규칙을 지킨다.
7. **업체 key 는 서버 비밀값으로 둔다.** KEK 로 감싸 `server_secret` 에 두는 [ADR-20261120 / server-secret](../../../adr/ADR-20261120-server-secret.md) 를 따른다.

### 먼저 물을 것

(나)와 (다)를 붙이기 전에 사용자가 정한다. 계약을 정리하는 PR 은 답을 기다리지 않는다.

| 물음 | 작성자의 제안 |
| --- | --- |
| 외부 업체의 브라우저에 가족의 로그인을 맡겨도 되는가 | 맡기지 않는다. 로그인이 필요 없는 조회에만 쓴다 |
| 주문서와 결제 화면을 외부 업체에서 열어도 되는가 | 열지 않는다 |
| 업체에 로그인 상태를 보관해도 되는가 | 보관하지 않는다. 매번 빈 상태로 켠다 |
| 브라우저가 한국 밖에서 돌아도 되는가 | 로그인 없는 조회만 허락한다 |

제안대로면 "어떤 일을 어느 곳에 맡기는가" 를 고르는 층이 필요하다. 구현이 둘이 되는 그때 만든다. 부르는 쪽이 아니라 켜기를 정하는 `UserBrowserService` 한 곳에서 고르고, 번호로 구현을 찾게 한다.

## 실패와 일관성

- **켜기가 중간에 실패하면** 구현이 자기가 만든 것을 치우고 까닭을 답한다. 치우지 못한 것은 `list` 에 남아 점검이 치운다.
- **켜기는 끝났는데 저장하지 못하면** 부르는 쪽이 `discard` 한다. 그 전에 죽으면 `list` 의 프로필 식별자로 찾는다.
- **같은 프로필로 둘이 켜지지 않는다.** `open` 이 앞의 것을 끝냈다는 확인을 받은 뒤에 켠다. 끝내지 못하면 켜지 않는다.
- **번호가 바뀐 브라우저를 건드리지 않는다.** 늦은 요청은 옛 번호를 들고 오므로 새 브라우저에 닿지 못하고 "닿지 못함" 을 받는다. 지금 컨테이너 번호 비교가 하는 일이다.
- **돈이 드는 곳에서는 남은 브라우저가 요금이 된다.** (다)의 점검은 지금 상태 맞추기 그대로 `list` 에서 주인 없는 것을 `discard` 한다. 켤 때 업체의 시간 상한도 함께 건다.
- **바꾸는 동작은 다시 보내지 않는다.** 배치가 달라져도 [브라우저 서비스 설계](../browser-service/design.md#서비스가-죽었을-때의-control-plane) 의 규칙 그대로다.

## 일마다 브라우저와 맞추기

[일마다 브라우저 설계](../browser-per-subtask/design.md) 는 배정마다 새 브라우저와 새 프로필을 만들고, 프로필 식별자가 배정 식별자를 겸한다.

| 그 설계가 필요한 것 | 이 계약 |
| --- | --- |
| 한 사용자가 여럿을 켠다 | 계약은 사용자를 모른다. 프로필 식별자마다 하나다 |
| 일을 가리키는 값 `BrowserKey`(사용자, 일의 키) | 층이 다르다. `BrowserKey` 는 어느 일의 자리인지, `BrowserRef` 는 지금 그 자리에 켜진 브라우저다. 부르는 쪽이 앞의 값으로 줄을 찾고 뒤의 값으로 화면을 다룬다 |
| 앞 일의 로그인 상태를 잇지 않는다 | 새 프로필 식별자로 켜고 끝나면 `wipe` 한다. 오래 보관하는 곳이 없어도 되므로 외부 업체의 보관 기능이 필요 없다 |
| 멈춘 뒤 동작 기록만 프로필 밖으로 옮긴다 | Docker 구현의 `close` 와 `wipe` 안에 둔다. 계약에 메서드를 더하지 않는다 |

둘은 같은 파일을 고친다. 먼저 머지되는 쪽에 뒤쪽이 맞춘다. 작성자는 이 계약의 2번과 3번 PR 을 일마다 브라우저의 자리 배정 PR 보다 먼저 내기를 권한다. 자리가 넷으로 늘기 전에 옮길 자리가 적다.

## 계약 테스트

`BrowserHostContractTest` 를 추상 클래스로 두고 구현마다 상속한다. `AgentRuntimeContractTest` 와 같은 방식이다. 구현마다 브라우저를 죽이거나 곳을 끊는 방법이 다르므로 하위 테스트가 그 준비를 내준다. 길을 없애는 방법, 곳에 물은 횟수, 열쇠 삭제를 한 번 실패시키는 방법도 준비에 든다. 열쇠를 파일로 넘기지 않는 구현은 17번에서 남긴 열쇠가 늘 없다고 답한다.

| 번호 | 확인하는 것 |
| --- | --- |
| 1 | 켜면 화면 포트로 읽을 수 있고 창은 빈 화면 하나다 |
| 2 | 같은 프로필로 다시 켜면 번호가 다르고, 앞의 브라우저는 끝나 있다 |
| 3 | 켜기에 실패하면 까닭을 답하고 `list` 에 남긴 것이 없다 |
| 4 | 없는 번호를 닫거나 버려도 성공한다. 두 번 닫아도 같다 |
| 5 | 닫은 번호의 상태는 `GONE` 이고, 그 번호로 부른 화면 동작은 닿지 못함이다 |
| 6 | `list` 가 프로필 식별자를 준다. 번호를 잃은 뒤에도 주인을 찾을 수 있다 |
| 7 | 곳에 닿지 못하면 `health` 와 `list` 가 던진다. `GONE` 이나 빈 목록으로 답하지 않는다 |
| 8 | Chromium 이 죽으면 `NOT_ANSWERING` 이나 `GONE`, 서비스가 거듭 죽어 끝나면 `BROKEN_DOWN` 이다. `USABLE` 이 아니다 |
| 9 | `wipe` 한 뒤 켜면 앞의 쿠키가 없다. 보관한 것이 없어도 성공한다 |
| 10 | 로그인 상태를 보관하는 구현은 닫고 다시 켰을 때 쿠키가 남는다. 보관하지 않는 구현은 건너뛴다 |
| 11 | 한 브라우저의 번호로 다른 브라우저의 화면을 읽지 못한다 |
| 12 | 지원하지 않는 화면 동작은 정한 값으로 답한다. 던지거나 성공으로 답하지 않는다 |
| 13 | 번호와 예외 메시지, 로그에 주소와 열쇠가 없다. 번호는 80자를 넘지 않는다 |
| 14 | 구현을 새로 만들었을 때 앞의 브라우저를 다룰 수 있는지가 `controlsEarlierBrowsers` 의 답과 같다. 다룰 수 있으면 `locate` 한 뒤에 화면을 읽는다 |
| 15 | 돌고 있지만 부를 길이 없으면 `locate` 는 거짓이고 상태는 `UNROUTABLE` 이다. `UNREACHABLE` 이나 `GONE` 이 아니다. 길이 다시 생기면 `locate` 가 참이고 화면을 읽을 수 있다 |
| 16 | `locate` 를 한 번 부른 뒤 화면 동작을 여러 번 해도 곳에 다시 묻지 않는다. 그사이 곳이 답하지 않아도 동작이 끝난다 |
| 17 | 닫으면 그 프로필에 남긴 열쇠가 없다. 번호 없이 닫아도 같고, 켤 때의 열쇠 삭제가 실패했어도 같다 |
| 18 | 같은 프로필로 새 브라우저를 켜는 사이 앞의 번호를 버려도 새 브라우저의 열쇠가 남아 켜기가 끝난다 |

### 둘째 구현

**테스트 프로세스가 직접 띄우는 Chromium 으로 충분하다. 단 확인하는 범위는 계약의 수명과 번호까지다.**

테스트 코드에만 두는 `ProcessBrowserHost` 가 Chromium 과 `browser/service/server/server.ts` 를 자식 프로세스로 띄운다. `browser/tests/support/live-browser.ts` 가 이미 같은 구조로 띄우므로 방법은 검증돼 있다. 번호는 컨테이너 번호와 다른 모양(임의의 글)으로 만든다. 부르는 쪽이나 화면 구현이 번호를 컨테이너 번호로 읽고 있으면 여기서 깨진다.

| 둘째 구현이 드러내는 것 | 드러내지 못하는 것 |
| --- | --- |
| 번호를 컨테이너 번호로 쓰는 코드 | 서버 사이의 암호화와 끊김((나)) |
| 종료 코드, 이미지 태그, 열쇠 파일에 기대는 코드 | 업체의 연결 하나짜리 CDP, 시간 상한, 녹화 설정((다)) |
| 다시 뜬 뒤 다루지 못하는 구현의 처리 | 국내 사이트가 접속을 받는지 |

오른쪽은 업체를 정한 뒤 시험 계정으로 확인할 조건이다. 가짜 업체를 미리 만들지 않는다. 우리가 추측한 업체를 통과할 뿐이다.

- **Docker 구현**은 지금 있는 가짜 프록시와 가짜 서비스(`DockerProxyBrowserRuntimeHttpTest`, `FakeBrowserService` 의 방식)로 계약 테스트를 돈다. 쿠키와 화면을 실제로 보는 1, 9, 10, 11번은 가짜로는 증명되지 않는다. 실제 이미지는 `.github/workflows/browser-image.yml` 이 띄우는 검사에 그 네 가지를 더해 확인한다.
- **`ProcessBrowserHost`** 는 실제 Chromium 으로 모두 돈다. Java 와 Node, Chromium 이 함께 있어야 하므로 `.github/workflows/browser-image.yml` 에 job 하나를 더하고, 계약과 구현의 경로를 바꾼 PR 에서도 돌게 한다. 거기서는 `TEST_CHROMIUM` 이 없으면 건너뛰지 않고 실패하게 한다. 로컬에서만 건너뛴다. 이 workflow 는 필수 검사가 아니므로 계약을 고치는 PR 은 결과를 본문에 적는다.
- 화면 동작 자체의 테스트는 지금 `browser/tests/` 가 갖는다. 계약 테스트로 옮기거나 되풀이하지 않는다.

### 구조 규칙

새 번호를 만들지 않고 [rule-11](../../../code-rules/rule-11.md) 에 검사 둘을 더한다. 실행 런타임의 구현을 직접 부르지 못하게 하는 규칙과 까닭이 같다.

- Docker 구현의 패키지(`browser.docker`)는 그 패키지 밖에서 쓰지 못한다. 클래스는 역할 패키지 `browser.docker.infra` 에 둔다. `browser.docker` 바로 아래에 두면 층 방향 검사([rule-5](../../../code-rules/rule-5.md))가 보지 않는다.
- `BrowserServiceRoutes` 와 `ServiceRoute`, `BrowserServiceClient` 는 `browser.service` 와 `BrowserHost` 구현의 패키지만 쓴다.

`BrowserRef.value` 는 엔티티에 저장하는 자리와 구현만 부르는지 리뷰가 본다.

## 합칠 클래스의 지금 자리

`backend/core` 의 `com.bifos.assistant.browser` 아래 자리다. 평가용 주문만 `backend/quality` 에 있다.

| 하는 일 | 클래스 | 패키지 |
| --- | --- | --- |
| 포트 | `BrowserRuntime`, `BrowserServiceLink`, `BrowserProfileStore`, 화면을 다루는 다섯 포트, `BrowserEvaluationLink` | `domain` |
| 포트의 구현 | `DockerProxyBrowserRuntime`, `DockerServiceRoutes`(찾은 주소를 보관), `FileBrowserProfileStore` | `docker.infra` |
| 우리 서비스를 부르는 쪽 | `BrowserServiceGate`(`BrowserServiceLink` 구현), `BrowserServiceClient`, `BrowserImageVersions`, `BrowserServiceScreens`, `BrowserServiceWindows`, `BrowserServiceLogins`, `BrowserServiceFiles` | `service.application` |
| 평가용 주문의 포트 구현 | `BrowserServiceEvaluations`(`BrowserEvaluationLink` 구현) | `service.application.service` |
| 켜고 끄고 되살리고 점검하는 쪽 | `UserBrowserService`, `UserBrowserRevival`, `UserBrowserSweeper` | `application` |
| 길을 찾는 다른 자리 | `BrowserTabControl`, `BrowserLeftTabs` | `application` |
| 길을 찾는 다른 자리 | `BrowserScreenLifecycle` | `lock.application` |
| 길을 찾는 다른 자리 | `BrowserSiteCookies` | `login.infra` |
| 평가용 주문 | `SyntheticOrders` | `com.bifos.assistant.quality.synthetic.application` |

## PR 나눔

순서대로 낸다. 사용자에게 보이는 변화는 어느 PR 에도 없다.

1번의 테스트는 `backend/app` 의 `BrowserLifecycleOrderTest`(켜기, 끄기, 되살리기, 점검), `BrowserScreenRequestCountTest`(화면 동작), `LoginFillRequestCountTest`(저장한 로그인 넣기)다. 가짜 HTTP 서버가 받은 요청만 견주므로, 2번부터 4번까지는 운영 클래스를 조립하는 `BrowserHostAssembly` 만 고치고 기대값은 두며, 아래에 적은 일부러 달라지는 것만 고친다.

| 번호 | 종류 | 하는 일 | 동작이 바뀌지 않음을 확인하는 방법 |
| --- | --- | --- | --- |
| 1 | 테스트만 | 켜기, 끄기, 켜다 실패, 버전 때문에 껐다 켜기, 되살리기(Chromium 이 답하지 않음, **도는데 주소가 없음**, 컨테이너가 없음), 서비스가 거듭 죽음, 점검이 Docker 프록시와 서비스, 프로필 폴더에 보내는 요청의 순서를 고정하는 테스트를 더한다. **화면 동작도 고정한다**: 도구 호출 하나가 읽기와 조작을 여러 번 할 때, 원격 화면 열기, 저장한 로그인 넣기, 남은 탭 닫기, 창 수 맞추기, 쿠키 지우기, 파일 받기가 Docker 프록시에 묻는 횟수와 자리다. 프록시가 일하는 도중 답하지 않는 경우와, 열쇠 파일이 남은 브라우저를 끄는 경우도 넣는다 | 운영 코드의 diff 가 없다. 지금 코드에서 통과한다 |
| 2 | 이동만 | `DockerProxyBrowserRuntime` 과 `FileBrowserProfileStore` 를 `browser.docker` 로 옮기고, `CdpTarget` 은 `BrowserWindow`, `CdpFailure` 는 `ScreenFailure` 로 이름을 바꾼다 | 바뀐 줄이 패키지, import, 이름뿐이다. 테스트의 기대값을 고치지 않는다 |
| 3 | 모양 | `BrowserRef` 와 `BrowserServiceRoutes` 를 들이고 화면 포트의 `Target` 을 바꾼다. `BrowserRuntime.cdpAddress` 는 `locate` 로 바꾸고 주소를 구현 안에 보관한다. `SyntheticOrders` 도 포트를 지난다. 원격 화면 연결과 파일 포트에 "지원하지 않음" 을 더한다 | 1번 테스트가 그대로 통과한다. 화면 동작이 프록시에 묻는 횟수가 같다. 서명 견본(`browser/tests/fixtures/service/`)과 요청 본문 테스트의 기대값이 같다 |
| 4 | 모양 | `BrowserHost` 를 들이고 `BrowserRuntime`, `BrowserServiceLink`, `BrowserProfileStore`, `BrowserImageVersions` 를 그 뒤로 합친다. 옛 포트는 같은 PR 에서 지운다. Docker 구현의 계약 테스트를 함께 넣는다 | 1번 테스트의 순서가 같다. 달라지는 요청은 아래에 적은 것뿐이다. 운영 조회(`/internal/ops/browser-images`)의 응답 테스트를 고치지 않는다 |
| 5 | 테스트와 규칙 | `ProcessBrowserHost` 와 CI 실행, 구조 규칙, README 의 "새 구현을 더하는 법" 을 넣는다. 상태를 `구현됨` 으로 바꾼다 | 운영 코드의 diff 가 없다. 일부러 규칙을 어긴 코드가 잡히는지 본다 |

일부러 달라지는 것은 넷이고 그 PR 본문에 적는다. 첫째는 3번, 나머지는 4번이다.

- 원격 화면을 여는 사이 같은 컨테이너의 주소만 바뀌었으면 지금은 거절하지만, 바꾼 뒤에는 새로 찾은 주소로 연다. 번호와 열쇠가 같아 같은 브라우저다.

- 사용자의 브라우저 줄을 처음 만들 때 프로필 폴더를 미리 만들지 않고 켤 때 만든다. 폴더를 쓸 수 없는 설치의 실패가 만들기에서 켜기로 옮겨 간다.
- 서비스에 닿지 못했을 때 컨테이너가 끝났는지 한 번 더 묻는다. 비서 도구의 진입점은 지금도 묻고, 다른 진입점에 요청 하나가 는다. 태그를 비교하는 설정에서는 0.5초 뒤 다시 볼 때도 하나가 는다.
- 켜기가 돌아온 뒤 줄을 저장하지 못해 버릴 때 열쇠 파일을 다시 지우지 않는다. `open` 이 이미 한 번 지웠고, 그사이 다른 요청이 새로 켜고 있으면 그 파일은 새 브라우저의 것이기 때문이다. 남았더라도 버린 컨테이너의 열쇠라 쓸 곳이 없다.

1번부터 5번까지 독립 verify 와 라벨은 그때의 경로 규칙을 따른다. 3번과 4번은 로그인 비밀번호와 결제 화면이 지나는 길을 고친다. 동작을 바꾸지 않더라도 머지 전에 실제 Chromium 과 실제 사이트로 켜기, 저장한 로그인 넣기, 로그인 카드의 원격 화면, 결제 확인 화면 읽기, 버전이 달라 껐다 켜기, Control Plane 재기동 뒤 이어 쓰기를 확인한다. 순서 규칙은 루트 `AGENTS.md` 의 "동작을 바꾸는 개발의 순서" 가 갖는다.

## 지금 만들지 않는 것

| 무엇 | 언제 정하나 |
| --- | --- |
| 구현을 고르는 설정과 층, 줄에 남기는 구현 종류 | 운영 구현이 둘이 될 때 |
| Docker 전용 설정(`assistant.browser` 의 이미지, 망, 포트, 폴더, 자원 값)을 다른 이름으로 떼기 | 운영 구현이 둘이 될 때. 지금 떼면 운영 설정만 바뀐다 |
| 능력 목록 | 부르기 전에 알아야 갈라지는 자리가 둘 이상이 될 때 |
| 업체의 동시 상한에 걸렸다는 켜기 실패 값 | 업체를 붙일 때. 그 전에는 `FAILED` 다 |
| 우리 서비스가 멀리 있는 CDP 에 붙는 코드 | (다)를 정할 때 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 켜기의 단위 | 준비가 끝날 때까지를 메서드 하나로 묶는다 | 작성자 | 열쇠를 넘기는 자리가 만들기와 켜기 사이라는 것은 Docker 의 사정이다 |
| DECISION2 | 상태의 값 | 일곱 값이고 부르는 쪽의 할 일이 다르면 나눈다 | 작성자 | 더 적으면 지금 되살리기의 갈래가 합쳐져 동작이 바뀐다 |
| DECISION3 | 닫기와 버리기 | 나눈다 | 작성자 | 지금 두 길의 기다림이 다르다 |
| DECISION4 | 저장 칸 | 지금 두 칸에 번호를 넣고 마이그레이션을 만들지 않는다 | 작성자 | 칸 이름만 바꾸는 마이그레이션은 얻는 것이 없다 |
| DECISION5 | 외부 업체의 라이브 화면 | 쓰지 않는다. 우리 원격 화면만 쓴다 | 작성자 | 카드 확인과 사람 차지, 입력 막기가 우리 길에만 있다 |
| DECISION6 | 구조 규칙의 자리 | rule-11 에 더한다 | 작성자 | 새 조건은 먼저 있는 규칙에 합친다는 [코드 규칙 목록](../../../code-rules/INDEX.md) 의 기준 |
| DECISION7 | 외부 업체에 맡길 일 | 정하지 않았다 | 사용자에게 물을 것 | [먼저 물을 것](#먼저-물을-것) |
| DECISION8 | 길을 찾는 때 | 진입점의 `locate` 가 찾아 보관하고 화면 동작은 보관한 길만 쓴다 | 작성자 | 동작마다 찾으면 프록시 조회가 늘고, 프록시가 잠깐 답하지 않을 때 일하던 동작이 끊긴다 |
| DECISION9 | 열쇠를 지우는 범위 | `close` 만 프로필 식별자를 받아 지우고 `discard` 는 지우지 않는다 | 작성자 | 열쇠 파일의 자리가 프로필마다 하나라, 버리는 쪽이 지우면 새 브라우저의 것을 지울 수 있다 |

## 결정 기록 연결

- [ADR-20261226 / browser-host-contract](../../../../browser/docs/adr/ADR-20261226-browser-host-contract.md): 이 설계의 되돌리기 어려운 결정과 버린 대안.
- [ADR-20261209 / browser-service](../../../../browser/docs/adr/ADR-20261209-browser-service.md): 판정은 Control Plane, 실행은 우리 서비스. 바뀌지 않는다.
- [ADR-20261007 / user-browser](../../../../browser/docs/adr/ADR-20261007-user-browser.md): 사용자마다 따로 두는 브라우저. 바뀌지 않는다.
- [ADR-20261121 / acp-runtime](../../../adr/ADR-20261121-acp-runtime.md): 본보기. 구현의 이름이 없는 포트, 못 하는 일을 값으로 답하기, 쓰지 않을 추상화를 만들지 않기.
