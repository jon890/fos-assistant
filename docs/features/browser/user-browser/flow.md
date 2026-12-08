# 사용자 브라우저 흐름

사용자마다 하나인 브라우저를 켜고, 로그인 화면으로 사람이 다루고, 플러그인이 중계로 닿고, 쓰지 않으면 끌 때까지의 흐름이다.

대조: 2026-12-07 (main bf1f84315)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md), 결정의 근거는 [ADR-20261007 / user-browser](../../../adr/ADR-20261007-user-browser.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[내 브라우저 화면이나 도구, 중계가 브라우저를 찾는다]:::web
  exists{브라우저 줄이 있고 켜져 있나}:::cp
  boot[같은 프로필의 남은 컨테이너를 지우고 새 컨테이너를 켠다]:::cp
  cdp{CDP 가 답하나}:::cp
  failed[FAILED 와 start 실패 코드]:::cp
  running[RUNNING]:::cp
  screen[로그인 화면 SSE 가 프레임과 탭을 보낸다]:::web
  input[사람의 입력을 정해 둔 CDP 명령으로 보낸다]:::cp
  relay[플러그인이 중계 주소로 CDP 를 부른다]:::plugin
  gate{접근 표식과 주인, 사람 잠금을 판정한다}:::cp
  refused[404, 423, 4423 으로 거절한다]:::plugin
  forward[Chrome 에 넘기고 활동을 기록한다]:::cp
  sweep{점검. 유휴 시간이 지났고 쓰는 핸들이 없나}:::cp
  stop[STOPPED. 프로필 디렉터리는 남는다]:::cp
  reach{에이전트 도구가 쓰기 전에 CDP 가 답하나}:::cp
  tool[도구가 탭을 다룬다]:::cp
  restart[끄고 다시 켠다. 열린 탭은 사라지고 로그인 프로필은 남는다]:::cp

  open --> exists
  exists -- 아니오 --> boot --> cdp
  cdp -- 아니오 --> failed
  cdp -- 예 --> running
  exists -- 예 --> running
  running --> screen --> input --> running
  running --> reach
  reach -- 예 --> tool
  reach -- 아니오 --> restart --> boot
  running --> relay --> gate
  gate -- 틀림, 잠김 --> refused
  gate -- 통과 --> forward --> running
  running --> sweep
  sweep -- 예 --> stop
  sweep -- 아니오 --> running

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 만들기, 켜기, 끄기, 지우기 | Control Plane | [상태 전이](#상태-전이) |
| 자동 중지와 상태 맞추기 | Control Plane | [점검과 재시작](#점검과-재시작) |
| 응답하지 않는 브라우저 다시 켜기 | Control Plane | [응답하지 않는 브라우저 되살리기](#응답하지-않는-브라우저-되살리기) |
| 사람이 화면으로 다루기 | 화면, Control Plane | [로그인 화면](#로그인-화면), [대화 위 화면](#대화-위-화면) |
| 사람이 넘겨받기 | 화면, Control Plane | [사람 잠금](#사람-잠금) |
| 플러그인의 중계 | 플러그인, Control Plane | [중계](#중계), [받는 것](#받는-것) |

## 멈춤과 실패

- 켜기가 실패하면 컨테이너를 지우고 `FAILED` 와 실패 코드를 남긴다. 다른 전이가 도는 줄에 온 요청은 `BROWSER_BUSY` 다.
- `RUNNING` 인데 CDP 에 닿지 못하는 브라우저는 에이전트 도구가 쓰기 전에 한 번 끄고 다시 켠다. 다시 켜도 안 되면 도구는 `unavailable` 로 끝난다. 아래 [응답하지 않는 브라우저 되살리기](#응답하지-않는-브라우저-되살리기) 다.
- 사람이 브라우저를 쥔 동안 중계는 HTTP 423 과 close code 4423 으로 에이전트를 거절한다.
- 화면이 열려 있거나 중계 연결이 열려 있으면 자동 중지하지 않는다. 사람을 기다리는 동안은 더 긴 유휴 기준을 쓴다.
- Control Plane 이 다시 뜨면 화면의 SSE 가 끊기고 웹이 다시 연다. 끊긴 전이는 점검이 정한다.

## 요구

- 사용자는 웹의 「내 브라우저」(`/browser`)에서 자기 브라우저를 만들고 켜고 끄고 지운다. 그 화면에서 서비스에 직접 로그인한다.
- 로그인 세션은 그 사용자의 프로필 디렉터리에만 남는다. 데이터베이스와 응답, 로그에는 남기지 않는다.
- 플러그인은 브라우저 주소를 받지 않는다. 바인딩이 준 중계 주소로만 그 바인딩 주인의 브라우저에 닿는다.
- 관리자는 관리자 영역의 「브라우저」(`/admin/browsers`)에서 모든 사용자 브라우저의 상태와 오류 코드를 보고 끄거나 지운다. `/browser` 는 내 브라우저만 보이고 오류 코드를 그리지 않는다.
- 「에이전트가 이 브라우저를 쓰게 하기」 는 기본으로 켜져 있다. 브라우저가 없어도 바꿀 수 있고, 지운 뒤에도 설정이 남는다. 비서의 브라우저 도구는 필요할 때 만들고 켜며, 화면 쓰기는 승인 카드로 묻는다. 스위치와 도구는 [에이전트의 내 브라우저 조작](../agent-browser/README.md) 이 갖는다.
- 기능이 꺼져 있으면 상태 읽기만 되고 쓰기는 503 이다.

결정과 근거는 [ADR-20261007 / user-browser](../../../adr/ADR-20261007-user-browser.md) 가 갖는다.

바뀔 예정: 「내 브라우저」 는 사용자가 `/browser` 에서 만들지 않아도 필요할 때 저절로 만들어지고 켜진다. 「저장한 로그인」 목록은 이 화면에서 빠져 「외부 서비스 연결」 화면으로 옮긴다([대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) REQ4, REQ6, DECISION5, DECISION17, 사용자 2026-12-01. 구조는 [설계](../../connectors/chat-service-connection/design.md) 의 「PR1 브라우저 준비」, 「PR3 연결 관리 화면」). 아직 구현하지 않았다.

## 사용자 브라우저

표의 칸과 제약은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 가 갖는다.
proxy 의 정책과 이미지 태그, 망, 프로필 디렉터리의 위치는 운영 값이라 `fos-home-infra` 가 갖는다.
이미지의 구성과 Chromium 실행 인자는 이 저장소의 `browser-image/` 가 갖는다. 아래 "브라우저 이미지" 를 본다.

### 브라우저 이미지

이미지를 어떻게 만들고 Chromium 을 어떻게 띄울지는 제품 동작이라 이 저장소가, 우리 환경의 값은 운영 저장소가 갖는다([ADR-20261207 / browser-image-headful](../../../adr/ADR-20261207-browser-image-headful.md)).

| 무엇 | 어디 |
| --- | --- |
| Dockerfile, 시작 스크립트, CDP 중계, 비밀번호 관리자를 끄는 정책, 실행 인자, 글꼴 | `browser-image/` |
| UID/GID, 컨테이너 안의 프로필 경로, CDP 포트, backend 의 고정 IP | 운영 저장소. 빌드 인자로 넘기고 기본값이 없어 빠지면 빌드가 멈춘다 |
| 이미지 태그, 망, 프로필 루트, 자원 값, 동시 수 | 운영 저장소. proxy 정책과 Control Plane 설정 |

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
  entry["시작 스크립트"]:::image --> lock["프로필 잠금을 쥐고 Chrome 잠금 정리"]:::image
  lock --> xvfb["Xvfb 가상 디스플레이 1920x1080"]:::image
  xvfb --> chromium["Chromium. headless 없음, 창 1920x1080"]:::image
  chromium --> relay["CDP 중계. backend 고정 IP 만 받음"]:::image
  backend["Control Plane"]:::cp --> relay
  classDef image fill:#e3f2fd,stroke:#1565c0
  classDef cp fill:#fff3e0,stroke:#ef6c00
```

- Chromium 은 컨테이너 안의 Xvfb 에 headless 없이 뜬다. headless 로 되돌리는 설정은 없다.
- User-Agent 를 덮어쓰지 않는다. Chromium 이 정한 Linux 표기가 그대로 나가고 `navigator.webdriver` 는 `false` 다.
- 창은 1920x1080 이고 페이지 영역은 탭 줄과 주소 창을 뺀 1919x936 이다. headless 때도 1920x937 이었다.
- 그래픽 장치가 없어 WebGL 은 `--enable-unsafe-swiftshader` 로 SwiftShader 가 그린다.
- 세 자식(Xvfb, Chromium, 중계) 가운데 하나가 끝나면 모두 끈다. 끌 때는 Chromium 을 먼저 끄고 기다려 프로필을 정상 종료로 남긴다.
- `.github/workflows/browser-image.yml` 이 합성 값으로 빌드하고 `browser-image/scripts/probe.py` 로 띄워 CDP, 화면 사진, screencast, 다른 주소의 접속 거절을 본다.

### 상태 전이

| 요청 | 시작 상태 | 끝 상태와 갈리는 지점 |
| --- | --- | --- |
| 만들기 | 줄 없음 | `STOPPED`. 지우다 만 프로필 디렉터리가 남아 있으면 비운 뒤 만든다 |
| 켜기 | `STOPPED`, `FAILED` | `RUNNING`. 실패하면 컨테이너를 지우고 `FAILED`. `FAILED` 줄에 번호가 남은 컨테이너를 지우지 못하면 `BROWSER_STOP_FAILED` 로 거절하고 `FAILED` 그대로다 |
| 끄기 | `RUNNING`, `FAILED` | `STOPPED`. proxy 호출이 실패하면 `FAILED` 와 `stop_failed` |
| 지우기 | `STOPPED`, `RUNNING`, `FAILED` | 줄 없음. 끈 줄을 그 버전으로 지운 뒤 프로필을 지운다. 그 사이 다른 전이가 줄을 바꿨으면 `BROWSER_BUSY` 이고 줄과 프로필이 남는다 |
| 자동 중지 | `RUNNING` | `STOPPED`. 유휴 시간이 지났고 쓰는 중인 핸들(`BrowserUsage`)이 없을 때다. 멈추기 직전에 줄을 다시 읽어 아직 유휴인지 본다. 그 사용자가 사람을 기다리면(이번 켜기 뒤에 생긴 대화의 열린 화면 넘기기, 「내 브라우저」 를 쓰는 플러그인의 기다리는 승인) 유휴 시간을 `idle-timeout` 대신 `wait-hold-timeout` 으로 본다. 기다림은 `connector` 가 포트 `BrowserWaitDemand` 로 답하고, 묻다 실패하면 그 줄을 끄지 않는다([browser-cowork 스펙](../browser-cowork/spec.md) 의 REQ1) |
| 사용자 끄기 | `RUNNING`, `FAILED` | `STOPPED`. 관리자가 허용 목록에서 사용자를 끈 것이 커밋된 뒤 돈다. 프로필과 줄은 남긴다 |
| 직접 할게요(사람 잠금) | `RUNNING` | 그대로 `RUNNING` 이고 `human_held_at` 을 적는다. 브라우저를 쓰는 금융·구매 승인 줄이 실행 중이면 `BROWSER_APPROVAL_RUNNING`(409)이다. 「돌려주기」, 끄기, 상태 맞추기, 그 사용자의 화면이 모두 닫힌 뒤 `idle-timeout` 이 지나면 비운다. 잠긴 동안 자동 중지는 사람을 기다리는 것으로 본다. 아래 「사람 잠금」 |

- 동시 수는 `STARTING`, `RUNNING` 과 끄다 실패해 `container_id` 가 남은 `FAILED` 를 센다. 남은 컨테이너도 돌고 있을 수 있기 때문이다. 셀 때 켜기를 한 번에 하나만 하도록 잠근다.
- 이미 `RUNNING` 인 것을 켜거나 `STOPPED` 인 것을 끄면 지금 상태를 그대로 돌려준다.
- `STARTING` 이나 `STOPPING` 인 줄에 온 다른 전이는 `BROWSER_BUSY` 다. 지우기와 사용자 끄기도 같다.
- 사용자 끄기가 `BUSY` 이거나 proxy 호출이 실패하면 로그만 남기고, 다음 점검이 꺼진 사용자의 `RUNNING` 과 `FAILED` 를 다시 끈다.
- 켜기 실패 코드는 `start_failed`, `start_timeout`, `start_exited` 다. `start_exited` 는 CDP 를 기다리는 동안 컨테이너가 끝난 것이다. 끝난 컨테이너는 망 주소가 없어 끝까지 기다려도 답하지 않으므로, 주소가 없으면 컨테이너 상태를 보고 바로 실패로 둔다.
- 종료 코드는 경고 로그에만 남긴다. 화면과 응답에는 싣지 않는다.

#### 응답하지 않는 브라우저 되살리기

줄은 `RUNNING` 이고 컨테이너도 살아 있는데 Chrome 이 CDP 에 답하지 않는 일이 있다(2026-12-07 운영에서 탭 목록과 탭 열기가 수십 ms 만에 `unavailable` 로 되풀이됐다).
상태 맞추기는 컨테이너가 없거나 꺼진 줄만 되돌리고, 실패한 도구 호출은 활동으로 기록되지 않아 자동 중지까지 같은 실패가 이어진다.
그래서 에이전트 탭 도구가 브라우저를 켜 둘 때(`UserBrowserRevival`) 줄이 `RUNNING` 이면 CDP 의 `GET /json/version` 을 부른다.
처음 확인이 실패하면 0.5초 뒤 한 번 더 확인하고, 그때도 닿지 못해야 아래처럼 한다. 잠깐 바빴던 Chrome 을 끄지 않으려는 것이다.

| 본 것 | 원인 종류(로그) | 하는 것 |
| --- | --- | --- |
| 답한다 | 없음 | 그대로 쓴다 |
| 컨테이너의 CDP 주소가 없다 | `no_cdp_address` | 끄고 다시 켠다 |
| 접속이 거절되거나 시간 안에 답하지 않는다 | `cdp_unreachable` | 끄고 다시 켠다 |
| 사람이 쥐고 있다 | 없음 | 다시 켜지 않는다. 쥔 동안 도구는 그 브라우저를 다루지 않는다 |
| Control Plane 이 로그인 칸을 채우는 중이다 | 없음 | 다시 켜지 않는다 |

- 끄기는 지금의 끄기와 같다. 열린 화면을 닫고 사람 잠금을 비우며, 프로필 디렉터리는 남아 로그인이 유지된다. 열려 있던 탭은 사라진다.
- 끄기는 CDP 에 닿지 못한 그 컨테이너의 줄이 아직 `RUNNING` 일 때만 그 줄의 버전으로 한다. 같은 컨테이너를 본 다른 도구 호출이 먼저 끄기 시작했으면 낙관적 잠금이 걸리거나 줄이 이미 바뀌어 있어 끄지 않고, 그 호출이 켠 브라우저를 기다려 쓴다. 호출이 겹쳐도 새 컨테이너는 하나다. 활동 기록이 버전을 올려 끄지 못했으면 줄을 다시 읽어 세 번까지 끈다. 사람 잠금은 버전을 올리지 않으므로, 끄기 직전에 다시 읽은 줄에서 사람 잠금과 로그인 칸 채우기를 한 번 더 보고 그 사이 생겼으면 끄지 않는다. 다시 읽기와 끄기는 넘겨받기가 쓰는 사용자 잠금 하나 안에서 해, 넘겨받기가 그 사이에 끼지 못한다. 넘겨받기는 끄기가 끝날 때까지 기다렸다가 켜져 있지 않다고 거절된다.
- 다시 켠 뒤 탭 목록과 탭 열기는 이어 가고 결과의 `browser_restarted` 칸에 다시 켰다는 안내를 넣는다. 탭 번호를 받는 도구(읽기, 사진, 누르기, 조작, 닫기)는 그 탭이 사라졌으므로 하지 않고 `browser_restarted` 로 끝난다. 모델은 사용자에게 알리고 탭을 다시 연다.
- 다시 켜지 못하면 켜기의 오류(`BROWSER_START_FAILED` 등)로 끝나 도구는 `unavailable` 이다. 원인 종류와 오류 코드를 경고 로그(`user browser restart failed`)에 남긴다.
- 사람의 화면과 중계, 먼저 살펴보기처럼 켜지 않는 트리는 되살리지 않는다.

#### 한 프로필에 한 컨테이너

이미지는 시작할 때 Chrome 의 프로필 잠금(`SingletonLock`, `SingletonSocket`, `SingletonCookie`)을 지운다.
Chrome 은 정상 종료에서도 잠금을 남기고, 잠금에 앞 컨테이너의 호스트 이름이 적혀 있어 지우지 않으면 다음 Chrome 이 종료 코드 21 로 끝나기 때문이다.
그래서 두 컨테이너가 한 프로필을 함께 쓰지 않게 하는 쪽은 Control Plane 이다.
켜기는 컨테이너를 만들기 전에 같은 프로필 키 라벨의 컨테이너를 모두 지운다. 목록을 읽거나 지우지 못하면 새로 만들지 않고 `start_failed` 다.
이미지도 잠금을 지우기 전에 프로필에 파일 잠금을 잡고, 다른 컨테이너가 쥐고 있으면 끝난다. 이때 켜기는 `start_exited` 다.

#### 점검과 재시작

자동 중지, 꺼진 사용자의 브라우저 끄기, 상태 맞추기는 `assistant.browser.sweep-interval` 마다 돌고 기동할 때 한 번 돈다. 기능이 꺼져 있으면 돌지 않는다.
점검은 끄다 실패해 컨테이너가 남은 `FAILED` 를 다시 끈다. DB 예외는 경고 로그만 남기고 기동을 멈추지 않는다.
상태 맞추기는 proxy 의 컨테이너 목록과 표를 견준다.

| 표와 실제 | 맞추는 것 |
| --- | --- |
| `RUNNING` 인데 컨테이너가 없거나 꺼져 있다 | 남은 컨테이너를 지우고 `STOPPED`. 열린 로그인 화면도 `closed`(`stopped`)로 닫는다 |
| `STARTING` 이나 `STOPPING` 이 오래 그대로다 | 그 키의 컨테이너를 지우고 `STOPPED`. 재기동으로 끊긴 전이가 여기서 정해진다 |
| 라벨의 키에 해당하는 줄이 없거나 그 줄이 `STOPPED` 다 | 컨테이너를 지운다 |
| `RUNNING` 이나 `FAILED` 인 줄이 가리키지 않는 같은 키의 컨테이너 | 컨테이너를 지운다 |

### 설정(사용자 브라우저)

키와 env, 기본값은 `application.yml` 의 `assistant.browser` 와 그 주석이 갖는다.
이미지, 망, 자원, 프로필 루트는 proxy 정책이 강제한다. Control Plane 은 같은 값을 운영 설정으로 받아 생성 요청에 싣는다.
켜져 있는데 기본값이 없는 값이 비어 있으면 기동을 멈춘다. 중계는 예외라서, 중계 주소나 서명 비밀이 비면 중계만 꺼지고 기동한다.
중계 주소의 형식 검사는 `BrowserProperties` 가 갖는다.
서명 비밀은 설정이 아니라 서버 비밀값 `browser_gateway` 에 있고 관리자 화면의 「서버 비밀값」 에서 서버가 새로 만든다([ADR-20261120 / server-secret](../../../adr/ADR-20261120-server-secret.md)). 옛 설정 `gateway-secret` 은 그 줄이 없을 때 기동하며 한 번 가져오는 데만 쓴다.

Docker proxy 는 chunked 요청을 거절한다. 그래서 Control Plane 은 작은 제어 요청의 본문을 버퍼링해 실제 바이트 수를 `Content-Length` 로 보낸다.

### API(사용자 브라우저)

모두 웹의 서버 라우트를 거치고 요청자는 토큰의 사용자다.
경로는 `UserBrowserController` 와 `UserBrowserAdminController` 가, 응답 칸은 `UserBrowserDtos` 와 `UserBrowserAdminDtos` 가, 오류 코드는 `ErrorCode` 의 `BROWSER_*` 가 갖는다.
응답에는 컨테이너 번호와 프로필 키를 싣지 않는다.

「직접 할게요」 는 `POST /api/v1/browser/takeover`(본문 `{conversationId?}`, 204), 「돌려주기」 는 `POST /api/v1/browser/give-back`(204)이다. 둘 다 이미 그 상태면 그대로 204 다.

웹에서 브라우저 상태를 바꾸는 라우트(`/api/browser` 아래의 만들기, 지우기, 켜기, 끄기, 화면 열기, 입력, 직접 할게요, 돌려주기와 관리자의 끄기, 지우기)는 Control Plane 을 부르기 전에 출처를 본다.
세션 쿠키의 SameSite 기본값에만 기대지 않으려는 것이고, 판정은 `web/src/lib/same-origin.ts` 가 갖는다.
`Origin` 이 있으면 그 host 가 `x-forwarded-host` 의 첫 값이나 `Host` 중 하나와 같아야 하고(Next.js 의 Server Action 과 같은 비교), 다르면 403 `FORBIDDEN` 이다.
`Origin` 이 없으면 Next.js 의 Server Action 처럼 넘기되, `Sec-Fetch-Site` 가 `cross-site` 나 `same-site` 면 막는다.
화면 열기는 GET 이라 같은 출처에서도 `Origin` 이 없으므로 이 값으로 가린다. `web/test/node/browser-same-origin.test.ts` 가 확인한다.

### 로그인 유지

바뀔 예정: 사람이 대화의 로그인 카드로 로그인하면 묻지 않고 저장하고, 끊긴 로그인은 저장한 값으로 Control Plane 이 다시 한다. 「내 브라우저」 를 지워도 저장한 로그인은 남는다(보관과 목록은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md) 이 구현했다). Control Plane 은 값을 자기가 새로 연 로그인 탭에만 넣고, 넣는 동안 중계는 그 브라우저의 연결을 닫고 새 요청을 기다리게 한다([로그인 정보 보관과 대화 안 로그인 스펙](../in-chat-login/spec.md) REQ3, REQ4, REQ11, REQ13, DECISION10, DECISION34, DECISION38, 사용자 2026-11-30. 구조는 [설계](../in-chat-login/design.md) 의 「PR1 로그인 탭과 잠금」). 아직 구현하지 않았다.

끌 때 컨테이너를 지우므로 로그인은 프로필 디렉터리에 남은 것만 다음 기동으로 이어진다.
프로필을 만들거나 켤 때 `Default/Preferences` 가 없으면 「이전 세션 이어서 열기」 설정을 주인만 읽는 권한으로 써 둔다. 정상 종료한 뒤 다음 기동에서 세션 쿠키도 돌아오게 하려는 것이다. 끄기는 SIGTERM 뒤 기다리므로 정상 종료다.
이미 있는 설정 파일은 Chrome 이 고쳐 쓰는 것이라 건드리지 않고, 그 자리의 링크도 따라가지 않는다.

프로필을 만들거나 켤 때마다 Chrome 이 저장한 비밀번호 파일(`Default/` 의 `Login Data`, `Login Data For Account` 와 그 journal)을 지운다. 로그인 정보는 Control Plane 이 암호문으로만 갖는다([ADR-20261201 / saved-login](../../../adr/ADR-20261201-saved-login.md)). 그 자리가 링크면 링크만 지운다.
Chrome 의 비밀번호 관리자를 끄는 정책은 이미지에 넣은 관리 정책 파일이고 `browser-image/password-policy.json` 이 갖는다.

QR 로그인은 세션 쿠키만 준다(2026-10-08 실측). 그래서 QR 로그인의 유지는 이 설정에 기댄다.
운영에서 QR 로그인, 끄기, 켜기를 한 번 왕복해 로그인이 남는지 확인한다. 남지 않으면 아이디와 비밀번호, 「로그인 상태 유지」 로 안내를 바꾼다.
같은 실측(이미지가 headless 이던 때)에서 QR 로그인 주소로 바로 가면 막히고 일반 로그인 화면에서 QR 로 바꾸면 통과했다. 그래서 화면의 시작 주소는 호출자가 고른다.

### 로그인 화면

`GET /api/v1/browser/screen` 의 `url` 은 `http`, `https` 만 받는다. 켜기 실패, 기능 꺼짐, 틀린 주소는 SSE 를 열기 전에 JSON 오류다. 탭에 붙지 못하면 `BROWSER_START_FAILED` 다.
사건(`frame`, `tabs`, `hold`, `closed`)의 본문은 `BrowserScreenSession` 이, 입력의 칸과 범위, 크기 상한은 `UserBrowserDtos` 가, 입력마다 부르는 CDP 명령은 `BrowserScreenSession` 이 갖는다.
그 밖의 CDP 명령은 어느 경로로도 보낼 수 없다. `scroll` 은 `Runtime.evaluate` 로 고정 식만 실행하고 요청자가 식을 정하지 못한다.
입력 본문(글자, 좌표, 주소)과 시작 주소는 로그와 오류 응답에 싣지 않는다.
화면에 친 글자는 웹의 `/api/browser/screen/input` 이 받은 바이트 그대로 Control Plane 에 넘기고, Control Plane 이 CDP 의 글자 넣기 명령(insertText)으로 브라우저에 보낸다. 이 길에서 글자를 읽는 곳은 입력 검사와 CDP 명령 인자뿐이다.
`UserBrowserScreenControllerTest` 와 `WebSocketCdpConnectorTest` 가 합성 비밀값으로 DEBUG 로그와 응답, 예외 메시지에 글자가 남지 않는 것을 확인한다. 새 로그나 예외 메시지에 입력 값이나 CDP 인자를 넣지 않는다.

| 경우 | 결과 |
| --- | --- |
| 같은 브라우저에 화면을 새로 연다 | 앞의 화면에 `closed`(`replaced`)를 보내고 닫는다. 한 브라우저에 화면은 하나다 |
| 화면이 열려 있다 | 자동 중지하지 않고(`BrowserUsage`), 입력마다 활동을 기록한다 |
| 받는 쪽이 프레임을 읽지 않는다 | SSE 에 쓴 뒤에 ack 하므로 Chrome 이 프레임을 더 보내지 않는다 |
| 새 탭이 생긴다(로그인 팝업), 붙은 탭이 사라진다 | screencast 를 새 탭이나 남은 탭으로 옮기고 마지막 `resize` 값을 다시 보낸다. 다만 사람 탭을 보는 중에 에이전트가 쥔 새 탭이 생기면 옮기지 않고 목록만 알린다 |
| 에이전트가 쥔 탭(아래 "에이전트가 쥔 탭" 절)에 붙어 있다 | `tab` 과 `resize` 밖의 입력을 CDP 로 보내지 않고 버린다. 응답은 같다. `resize` 는 값만 기억하고 그 탭에 보내지 않다가 놓이면 보낸다. 이미 크기를 보낸 탭을 에이전트가 쥐면 플러그인 탭과 같은 FHD(1920x1080, 모바일 아님)로 바꾼다. 지우면 플러그인이 먼저 건 크기까지 지워진다 |
| 주소를 주고 여는데 첫 탭이 에이전트가 쥔 탭이다 | 그 탭을 옮기지 않고 새 탭을 만들어 그 주소로 연다 |
| 붙은 탭의 연결이 끊긴다 | 다시 잇는다. 프레임 없이 연이어 끊기면 `closed`(`stopped`)로 닫는다 |
| SSE 쓰기가 실패하거나 주석 `ping` 을 쓰지 못한다 | `closed` 없이 닫는다. 말없이 끊긴 화면이 `screen-timeout` 까지 자동 중지를 막지 않는다 |
| 끄기, 지우기, 사용자 끄기 | 브라우저를 멈추기 전에 화면을 닫는다. `closed` 는 막힌 쓰기를 잠깐만 기다리고 건너뛰어, 읽지 않는 받는 쪽에 붙잡히지 않는다 |
| 붙은 탭에 확인 창(`alert`, `confirm`, `prompt`, `beforeunload`)이 뜬다 | `dialog` 사건(`{open: true, type, message}`)으로 보인다. 글은 500자에서 자르고 로그와 오류에 싣지 않는다. 사람이 고르면 입력 `dialog`(`action` 이 `accept` 나 `dismiss`)가 CDP 명령 `handleJavaScriptDialog` 를 보낸다. `prompt` 는 기본값으로 수락한다 |
| 확인 창이 닫히거나 다른 탭으로 옮긴다 | `dialog` 사건(`{open: false}`)으로 창을 거둔다. 옮긴 탭에 떠 있던 창은 Chrome 이 CDP 의 Page 도메인을 켤 때 다시 알린다고 기대한다(실제 Chrome 으로 확인하지 않았다) |
| 입력이 왔는데 화면이 없다 | `BROWSER_SCREEN_CLOSED` |
| 프레임이 아직 없다 | 좌표 입력을 버린다. 좌표는 프레임 그림 안의 비율이고 서버가 마지막 프레임 크기로 CSS 픽셀로 바꾼다 |
| Control Plane 이 다시 뜬다 | 화면 등록부는 JVM 메모리에 있어 SSE 도 끊긴다. 웹이 다시 연다 |

`tabs` 사건의 탭마다 `agent` 는 에이전트가 쥔 탭인지다. 탭 확인(2초)마다 쥔 쪽이 바뀌었으면 목록을 다시 보낸다.
`hold` 사건(`{human, approved}`)은 처음 붙을 때와, 탭 확인에서 값이 바뀌었을 때 보낸다. `human` 은 사람이 브라우저를 쥐었는지, `approved` 는 지금 탭들에 쥔 탭이 있고 브라우저를 쓰는 승인한 실행이 도는지다. 쥔 탭이 없으면 승인한 실행을 묻지 않는다.

#### 에이전트가 쥔 탭

중계로 열린 탭 연결(`devtools/page/<탭>`)이 붙은 탭, 중계의 `/json/new` 가 만든 지 30초 안이고 아직 연결이 붙지 않은 탭, 그런 탭이 연 탭(`openerId`), 승인한 화면 조작이 도는 동안의 탭(`BrowserPageActs` 가 `BrowserAgentTabs.hold` 로 쥔다)을 에이전트가 쥔 탭으로 본다. 브라우저 수준 연결(쿠키 읽기)은 탭을 쥐지 않는다. 화면 넘기기로 남긴 탭은 연결이 닫혀 쥐지 않는다.
상태는 `BrowserAgentTabs` 가 JVM 메모리에 둔다. 연 탭은 화면이 처음 보는 탭이 있고 쥔 탭이 있을 때만 브라우저 수준 CDP 의 탭 목록 명령(getTargets)으로 읽는다.
판정과 값의 근거는 [browser-cowork 설계](../browser-cowork/design.md) 의 「PR2 에이전트가 쥔 탭」 이 갖는다. 사람이 브라우저를 넘겨받으면 그 브라우저의 쥔 탭 기록을 지운다.

#### 사람 잠금

사람이 「직접 할게요」 로 브라우저를 쥔 동안 중계는 에이전트의 모든 요청을 거절한다(아래 「받는 것」). 결정은 [ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md), 상세는 [browser-cowork 설계](../browser-cowork/design.md) 의 「PR3 사람 잠금」 이 갖는다.

- 잠금은 `user_browser.human_held_at` 이고 `BrowserHumanHold` 가 조건부 갱신으로만 쓴다. 넘겨받는 순간 열린 중계 연결을 close code 4423 으로 닫는다.
- 잠긴 동안 「내 브라우저」 를 쓰는 플러그인의 승인은 쓰지 않고 `CONNECTOR_BROWSER_HELD`(409)로 거절한다. 줄은 기다림 그대로다.
- 플러그인은 거절을 `<플러그인>_BROWSER_IN_USE` 와 넘기기 `human_browser` 로 바꾼다. 탭을 만들기 전에 거절됐으면 탭 없는 넘기기다. 대화의 카드 자리 화면에서 넘겨받았으면 그 대화의 넘기기는 알림 없이 카드만 낸다.
- 화면이 모두 닫힌 뒤 `idle-timeout` 이 지나면 점검이 푼다. 점검 간격만큼 늦을 수 있다.

화면마다 도는 탭 확인과 시간 초과, `ping` 은 스케줄러 하나로 돈다. 한 브라우저가 느리면 다른 화면이 늦어지지만, 동시에 켜는 브라우저가 몇 개뿐이라 받아들인다.

웹(`web/src/components/browser/`)이 지키는 약속이다. 변환은 `screen-input.ts` 의 순수 함수가 갖는다.

- 좁은 폭에서도 `mobile` false 를 유지한다. 기기 에뮬레이션으로 로그인 사이트의 동작을 바꾸지 않는다.
- 휴대폰의 탭과 끌기는 `mouse` 와 `wheel` 로 바꿔 보낸다. 그래서 서버는 `touch` 를 받지 않는다.
- 두 손가락으로 벌리면 보이는 그림만 1~4배로 키운다(`screen-zoom.ts`). 원격 페이지 크기와 `mobile` 값은 그대로이고, 두 손가락이 닿은 동안 원격에는 아무것도 보내지 않는다. 커진 동안 한 손가락 끌기는 보이는 부분을 옮기고, 누르기는 변환을 푼 자리를 누른다. 에이전트가 쥔 탭에서도 확대는 된다.
- 「휴대폰에서 붙여넣기」 는 클립보드를 읽어 키보드와 같은 `text` 입력으로 보낸다. 읽지 못하면 화면 안에 붙여 넣을 칸을 띄운다. 에이전트가 쥔 탭과 닫힌 화면에서는 꺼진다.
- 한글은 입력기가 조합을 끝낸 글자를 `text` 로 보내고, 입력은 순서가 바뀌지 않게 한 줄로 보낸다.
- 시작 주소(`/browser?url=`)는 그 페이지에서 처음 연 화면에만 쓴다. 「다시 열기」 는 지금 탭을 그대로 본다.
- 넘기기 카드 자리 화면과 그 "새 창으로 열기" 가 여는 `/browser?tab=<id>` 는 처음 연 화면의 첫 `tabs` 사건에 그 탭이 있으면 입력 `tab` 을 한 번 보내 옮긴다. 없으면 지금 탭에 머문다. 카드 자리 화면의 "다시 열기" 는 화면을 새로 만들어 다시 옮긴다(아래 "대화 위 화면")
- 입력의 서버 라우트는 출처와 세션을 먼저 보고, 본문이 상한을 넘으면 더 읽지 않고 400 이다.
- 지금 탭의 `agent` 가 참이면 화면 위에 "에이전트가 쓰는 중이에요" 띠와 "직접 할게요" 를 보이고 주소 칸, 이동, 뒤로, 새로고침, 키보드, 화면 누르기, 처음, 끝 스크롤, 확인 창을 막는다. 탭 고르기는 된다. 화면을 누르거나 Esc 를 누르면 입력은 보내지 않고 "직접 하시겠어요?" 확인 띠를 띄운다. `hold` 의 `approved` 가 참이면 띠는 "승인한 작업을 마무리하는 중이에요" 이고 단추와 확인 띠가 없다. `/browser` 와 대화의 카드 자리 화면이 같은 부품이다
- `hold` 의 `human` 이 참이면 어느 탭을 보든 "직접 하는 중이에요" 띠와 "돌려주기" 를 보이고 모든 탭이 조작된다. 대화의 카드 자리 화면의 "돌려주기" 는 성공한 뒤 그 대화에 결제 밖의 열린 넘기기가 있으면 정해 둔 글(""내 브라우저"를 돌려줬어요. 멈춘 단계부터 이어서 해 주세요.")을 다음 메시지로 보낸다. `/browser` 의 "돌려주기" 는 잠금만 푼다

입력 변환은 `web/test/unit/browser-screen-input.test.ts` 가, 말없이 끊긴 SSE 를 다시 여는 것은 `web/test/browser/user-browser-screen.spec.ts` 가 확인한다.

### 대화 위 화면

로그인 넘기기는 그 답 아래 대화 흐름에 "○○ 로그인이 필요해요" 카드로 뜨고, 사람은 카드에 아이디와 비밀번호를 넣어 대화 안에서 로그인한다. 칸을 알아보지 못하는 화면은 카드의 "화면에서 직접 할게요" 로 그 카드 자리에 원격 화면을 연다. 카드의 단계와 저장은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md) 이 갖는다.

플러그인이 사람이 해야 하는 화면에서 멈춰 대화에 화면 넘기기 카드가 생기면([ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md)), 사람은 대화를 떠나지 않고 그 카드 자리에 펼친 원격 화면에서 그 탭을 다룬다.
대화 옆 할 일 패널은 없다. 묻는 카드, 맡긴 일 카드, 넘기기 카드, 승인 카드는 늘 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 보이고, 카드에 딸린 넘기기와 승인은 그 맡긴 일 카드 안에 보인다. 자리는 [확인할 카드는 대화 흐름에 두기](../../chat/chat-flow-only/README.md) 가 갖는다. 위 막대(넓은 화면은 대화 머리 줄)에는 맡긴 일 한 줄만 있다. 챙기는 할 일과 끝난 일은 메인 내비게이션의 [할 일 화면](../../chat/todo-screen/README.md) 이 보인다.
결정은 [ADR-20261204 / handoff-in-card](../../../../web/docs/adr/ADR-20261204-handoff-in-card.md) 와 [ADR-20261204 / no-side-panel](../../../../web/docs/adr/ADR-20261204-no-side-panel.md), 요구와 결정 표는 [스펙](spec.md) 과 [할 일 화면 스펙](../../chat/todo-screen/spec.md), 구조는 [할 일 화면 설계](../../chat/todo-screen/design.md) 의 "카드 자리의 원격 화면(PR2)" 이 갖는다.

| 경우 | 화면 |
| --- | --- |
| 위 막대 한 줄 | 센 것이 모두 이 대화의 한 맡긴 일 카드면 그 카드 자리로, 아니면 대화 흐름의 맨 위 카드로 간다([기본 대화 하나](../../chat/single-chat-ui/README.md) 의 "위 막대 한 줄"). 한 줄은 맡긴 일 하나를 한 건으로 세고(확인할 일은 큰 작업 카드의 확인 필요 하위 작업마다 한 건), 카드에 딸리지 않은 묻는 카드, 넘기기, 승인을 확인 필요로 한 건씩 더한다(승인은 줄마다 한 건). 고르기 카드나 구매 승인 카드의 시간이 지난 줄과 카드("시간이 지났어요")는 어느 셈에도 들지 않고, 하위 작업이 띄운 상품 카드는 그 줄이 세므로 따로 더하지 않는다([큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 "플러그인 카드 기다림과 단계 보기(2026-12-07)") |
| 대화 흐름의 넘기기 카드에서 "내 브라우저 열기" | 그 카드 바로 아래에 그 탭의 원격 화면을 펼친다. 1024px 이상은 흐름 안 카드 자리라 입력창을 함께 쓰고, 좁으면 전체 화면으로 덮고 휴대폰 탭 바를 숨긴다. 맡긴 일 카드 안의 넘기기는 그 카드 안에서 펼친다. 화면 안의 입력과 도구 줄은 `/browser` 와 같다. 펼친 카드의 단추를 다시 누르면 접는다 |
| 다른 넘기기 카드에서 "내 브라우저 열기" | 넘기기 화면은 한 번에 하나만 펼친다(답 안 브라우저 카드와 로그인 카드의 화면은 따로다). 앞의 화면은 접히고 앞 넘기기의 주소 판정은 넘어오지 않는다 |
| 펼친 동안 새 답이 온다, 다른 곳(탭)에 갔다 돌아온다 | 새 답에는 펼친 채이고 맨 아래 따라가기를 멈춰 화면을 밀어내지 않는다. 다른 곳에 갔다 돌아오면 접혀 있다 |
| 보고 있는 대화에 새 넘기기가 생긴다 | 화면을 저절로 펼치지 않는다. 대화의 카드와 위 막대 한 줄의 셈만 바뀌고, 사람이 카드의 "내 브라우저 열기" 로 연다(스펙 REQ2 개정, 사용자 2026-12-02). 새 로그인 넘기기는 대화 안 그 카드 자리로 간다. 새 넘기기는 처음 성공한 목록 읽기의 번호를 기준으로 판정해 서버와 기기의 시계를 비교하지 않는다 |
| 보고 있는 대화에 새 승인 줄이 생긴다 | 맡긴 일 카드에 딸린 승인은 그 카드 안에, 딸리지 않은 승인은 그 줄을 띄운 답 아래(그 답이 화면에 없으면 대화 맨 아래)에 보이고 위 막대 한 줄의 셈에 더한다. 펼친 원격 화면은 그대로다 |
| 화면 넘기기 알림을 누른다 | `/?handoff=<넘기기가 생긴 대화 번호>` 로 기본 대화에 간다. 그 번호가 기본 대화면(번호가 없는 옛 주소 `?handoff=open` 도 같다) 메시지와 카드를 다 읽은 뒤 가장 최근 넘기기 카드로 스크롤하고 그 자리에 원격 화면을 펼친다. 가장 최근 넘기기가 로그인이나 연결이면 그 카드를 펼친다. 보관함 대화면 대화 맨 아래의 "다른 대화에서 기다리는 것" 줄로 간다. 어느 경우든 주소에서 표시를 지우고, 열 것이 없으면 대화만 연다 |
| 승인 알림을 누른다 | `/?todo=open` 으로 기본 대화에 가서, 그 대화의 승인 줄과 "다른 대화에서 기다리는 것" 을 모두 읽은 뒤 대화 흐름의 맨 위 카드로 가며 주소에서 표시를 지운다 |
| "다 했어요", "그만할래요"(카드와 펼친 화면) | 화면을 접고 그 카드 하나를 닫기 API 로 닫는다. "다 했어요" 는 처음 닫은 요청일 때만 사이트 이름을 붙인 정해 둔 글을 보낸다. "그만할래요" 는 글을 보내지 않고 비서가 대화에서 짧게 마무리 답을 한 번 쓴다. 마무리 답을 쓸 수 없으면 서버가 그만뒀다는 알림 줄을 남긴다. 다른 창이 먼저 닫았거나, "다 했어요" 인데 남긴 탭이나 연결이 없어 이어 갈 수 없으면 보내지 않고, 이어 갈 수 없을 때는 대화에 알림 줄이 남는다. 결제 넘기기는 "결제했어요" 와 "사지 않을래요" 두 단추다([네이버 쇼핑 설계](../../connectors/naver-shopping/design.md)의 "결제 카드의 두 단추", [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 "단추 닫기 API") |
| 넘긴 탭의 주소가 바뀐다(`#` 뒤만 다른 것은 제외), 넘긴 탭이 닫힌다 | 펼친 화면 아래에 "화면이 바뀌었어요. 다 마치셨나요?" 를 보인다. 저절로 보내지 않는다. "아직이에요" 는 그때 주소를 새 기준으로 삼는다. 기준은 화면을 열고 받은 첫 탭 목록의 주소이고, 넘긴 탭이 처음부터 없으면 묻지 않는다. 기준은 넘기기마다 남아 카드가 자리를 옮기거나 화면을 다시 열어도 그대로다 |
| 펼친 넘기기가 닫힌다(카드의 단추, 같은 플러그인의 다음 호출이 넘기기 없이 끝나거나 새 넘기기를 냄). 사람이 다른 질문을 보내거나 "돌려주기" 를 눌러도 닫히지 않는다 | 화면도 접힌다. 작업 과정과 결과물 옆 패널은 건드리지 않는다 |
| 화면의 "닫기", 1024px 미만 전체 화면의 Esc, "새 창으로 열기" | 화면만 접고 넘기기와 카드는 남는다. 닫기와 Esc 는 초점을 그 카드의 "내 브라우저 열기" 로 돌려준다. 전체 화면의 Esc 는 화면이 먼저 받아 도는 답을 멈추지 않는다. 1024px 이상의 카드 자리 화면에서 누른 Esc 는 지금처럼 대화 화면이 받는다. 화면 글자 칸이나 크게 보기에서 누른 Esc 는 원격 페이지나 크게 보기가 받는다. 전체 화면이 펼친 동안 뒤 화면은 누를 수 없다. "새 창으로 열기" 는 `/browser?tab=<id>` 를 새 창으로 연다 |
| 다른 창이 화면을 가져간다 | 한 브라우저에 화면은 하나라 지금처럼 "다른 창에서 화면을 열었어요" 와 "다시 열기" 를 보인다 |

묻는 카드는 답 안에 있다([채팅](../../chat/chat/flow.md) 의 "질문 카드가 갈리는 지점").

`web/test/browser/handoff-card.spec.ts`, `web/test/browser/flow-entry.spec.ts`, `web/test/browser/task-card.spec.ts`, `web/test/unit/handoff.test.ts`, `web/test/unit/todo.test.ts`, `web/test/unit/task-card.test.ts` 가 확인한다.

비서가 일하는 화면은 입력창 위 단추가 아니라 답 안의 브라우저 카드로 본다. 카드와 상태 줄은 [대화로 하는 서비스 연결](../../connectors/chat-service-connection/README.md) 이 갖는다.

### CDP 연결

Control Plane 은 브라우저의 CDP 에 컨테이너 IP 로 닿고 `Origin` 은 보내지 않는다.
탭에 붙을 때 Chrome 이 알려 주는 WebSocket 주소의 host 는 쓰지 않고 CDP 주소의 host 를 쓴다.
명령의 시간과 메시지 상한은 `WebSocketCdpConnector` 가 갖는다. 연결이 끊기면 기다리던 명령을 모두 실패로 끝낸다.

### 중계

결정은 [ADR-20261007 / user-browser](../../../adr/ADR-20261007-user-browser.md) 의 「중계」 와 [ADR-20261008 / browser-gateway-token](../../../../backend/docs/adr/ADR-20261008-browser-gateway-token.md) 이 갖는다.
바인딩 설치와 확인 도구 호출이 `<gateway-base-url>/<접근 표식>` 을 플러그인의 env 에 넣고, 플러그인은 그 주소를 Chrome 의 CDP 주소처럼 부른다.

#### 접근 표식

표식의 모양, 서명할 글, 만료는 [ADR-20261008 / browser-gateway-token](../../../../backend/docs/adr/ADR-20261008-browser-gateway-token.md) 의 「결정」 이, 형식 검사와 비교는 `BrowserGatewayTokens` 가 갖는다.
같은 바인딩은 늘 같은 표식을 받는다. 그래서 다시 설치해도 서버 정의가 바뀌지 않는다.
서명 비밀을 새로 만들면 옛 표식은 바로 무효다. Control Plane 이 브라우저를 쓰는 플러그인의 바인딩을 모두 다시 설치한다([서버 비밀값 스펙](../../platform/secret-store/spec.md) 의 REQ18). 그 바인딩은 대개 그 서버만 껐다 켜서 몇 분 안에 자동 반영된다. 이미 공유 gateway 재시작을 기다리던 바인딩과 플러그인 파일이 바뀐 바인딩은 재시작 대기로 남아 gateway 가 다시 뜬 뒤 스스로 반영된다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)).

#### 받는 것

경로는 `/internal/browser-gateway/<접근 표식>/` 아래다. 웹의 서버 라우트는 이 경로를 넘기지 않는다.
넘기는 경로와 응답을 바꾸는 규칙은 `BrowserGatewayController` 와 `GatewayRewriter` 가 갖는다. 정한 `json/` 경로와 `devtools/` 아래 WebSocket 만 넘기고, 응답 속 WebSocket 주소를 중계 주소로 바꾼다.
플러그인은 중계 주소의 경로만 꺼내 자기가 받은 주소의 호스트에 붙이므로 `gateway-base-url` 과 호스트가 달라도 된다.

요청마다 이 순서로 판정한다.

1. `Origin`, `Sec-Fetch-Site`, `Sec-Fetch-Mode` 가운데 하나라도 있으면 403 이다. 브라우저의 페이지가 보낸 요청이다. 브라우저는 no-cors `GET` 에 `Origin` 을 싣지 않으므로 `Sec-Fetch-*` 로도 막는다. WebSocket handshake 는 `Origin` 만 본다. 주소 검사(400)와 대상 번호 모양(404)은 이 다음에 본다
2. 중계가 꺼졌거나 기능이 꺼졌으면 503 이다
3. 표식의 모양, 서명, 바인딩, 호출 표식의 만료 가운데 하나라도 틀리면 404 다. 어느 까닭인지 응답으로 구분하지 않는다
4. 주인이 허용 목록에서 꺼져 있으면 404 다
5. 사람이 브라우저를 쥐고 있으면 브라우저를 켜지 않고 423 이다(WebSocket 은 아래)
6. 주인의 브라우저가 없으면 만들고 꺼져 있으면 켠다. 다른 전이가 진행 중이면 `start-timeout` 까지 다시 본다
7. 동시 수가 찼으면 503, 켜지 못했으면 502, 기다려도 `RUNNING` 이 되지 않으면 503 이다
8. 활동을 기록하고 Chrome 에 넘긴다. Chrome 이 닿지 않거나 200 이 아닌 답을 주면 502 다. 단 `json/close/<탭>` 은 그 탭을 가리키는 열린 넘기기 카드나 살아 있는 이어 가기 표식이 있으면 넘기지 않고 409 다(판정하지 못해도 409). 사람이 풀고 있는 탭을 다른 호출이 닫지 않게 한다([browser-cowork 설계](../browser-cowork/design.md) 「PR4 열린 넘기기의 탭 지키기」)

오류 응답의 본문은 비운다. 플러그인은 상태 코드만 본다.
Chrome 에는 `BrowserRuntime#cdpAddress` 가 준 IP 주소로 `Origin` 없이 보낸다. `Host` 가 IP 라 Chrome 의 `Host` 검사를 지난다.

#### WebSocket

- 받은 연결 하나에 Chrome 쪽 연결 하나를 열고, 한쪽이 닫히면 다른 쪽도 닫는다
- handshake 는 브라우저를 켜기 전에 형식을 보고, 틀리면 빈 400 이다
- 사람이 브라우저를 쥐고 있으면 연결을 받은 뒤 close code 4423(`human_held`)으로 바로 닫는다. Bun 의 `WebSocket` 은 handshake 실패의 상태 코드를 주지 않기 때문이다. 열린 연결은 사람 잠금에 등록되고, 넘겨받는 순간 같은 code 로 닫힌다
- 연결이 열려 있는 동안 `BrowserUsage` 핸들을 쥐어 자동 중지하지 않는다. 받은 세션은 `idle-timeout` 동안 오가는 것이 없으면 닫혀, 반쯤 끊긴 연결이 핸들을 계속 쥐지 않는다
- 글 메시지는 조각째 그대로 넘긴다. 모으지 않으므로 사진 바이트가 든 큰 CDP 메시지도 세션마다 큰 버퍼를 잡지 않는다. 메시지 크기 상한은 `BrowserGatewaySocket` 이 갖고, 넘거나 바이너리 메시지가 오면 양쪽을 닫는다
- Chrome 쪽 보내기가 시간 안에 끝나지 않으면 양쪽을 닫는다. 멈춘 Chrome 이 요청 스레드를 붙잡지 않게 한다
- 브라우저가 멈추면(끄기, 지우기, 사용자 끄기, 상태 맞추기) Chrome 쪽 연결이 끊기고 받은 연결도 닫힌다
- 표식은 열 때만 확인한다. 열린 뒤 바인딩을 떼도 그 연결은 닫힐 때까지 간다. 떼기는 도구 목록에서 서버를 빼므로 새 호출은 오지 않는다
- `org.springframework.web.socket` 로그를 DEBUG 로 올리지 않는다. 표식이 든 주소가 로그에 남는다

#### 플러그인에 건네기

`assistant.json` 이 `owner_browser_env` 를 선언한 플러그인에만 중계 주소를 싣는다.

| 호출 | 싣는 주소 |
| --- | --- |
| 바인딩 설치(붙이기, 값 교체, 연결 확인, 관리자 「다시 확인」 의 다시 설치) | 그 바인딩의 표식 주소(`BrowserGatewayTokens#bindingAddress`) |
| 확인 도구와 선택지 호출 | 요청자의 호출 표식 주소(`BrowserGatewayTokens#callAddress`) |
| 승인한 실행 | 싣지 않는다. 대시보드가 설치한 서버 정의의 값을 쓴다 |

중계가 꺼졌으면 빈 값을 싣는다. 설치는 막지 않고, 플러그인이 브라우저에 닿지 못한다고 답해 연결 확인이 실패로 보인다.
요청 본문의 칸과 대시보드가 값을 넣는 규칙은 [플러그인 설치](../../connectors/connector/README.md) 의 「바인딩 설치」 와 [`hermes/README.md`](../../../../hermes/README.md) 의 플러그인 경로가 갖는다.
