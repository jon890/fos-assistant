# 브라우저를 다른 곳에서 띄우기 흐름

비서의 코드가 브라우저를 켜고 화면을 다룰 때 거치는 자리를, 지금 구조와 바꿀 구조로 나란히 보인다.

대조: 2026-12-27 ([PR 나눔](design.md#pr-나눔) 3번)

요구는 [스펙](spec.md), 계약의 메서드와 PR 순서는 [설계](design.md) 가 갖는다. 번호 하나로 가리키는 것까지 구현했고, 켜는 곳을 `BrowserHost` 계약 하나로 합치는 일이 남았다.

## 지금 구조

부르는 쪽은 번호 하나만 들고 다니고, 주소와 열쇠는 화면 구현이 번호로 찾는다. 켜는 순서는 아직 부르는 쪽이 안다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  tool[비서 도구, 로그인, 원격 화면, 승인한 실행]:::cp
  life[켜기, 되살리기, 점검]:::cp
  runtime[BrowserRuntime. 만들기, 켜기, 길 찾기, 종료 코드, 이미지 태그]:::cp
  link[BrowserServiceLink. 열쇠 넘기기, 준비 확인, 버전]:::cp
  store[BrowserProfileStore. 같은 서버의 폴더와 열쇠 파일]:::cp
  screen[화면 포트. 읽기, 조작, 로그인, 원격 화면]:::cp
  routes[번호를 서비스 주소와 열쇠로 바꾸기. 구현만 본다]:::cp
  docker[브라우저 관리 프록시와 Docker]:::image
  service[컨테이너 안의 브라우저 서비스]:::image
  chromium[컨테이너 안의 Chromium]:::image

  tool -- 켜 달라고 한다 --> life
  life -- 번호 하나 --> tool
  life --> runtime --> docker
  life --> link --> service
  life --> store
  link --> store
  link --> routes
  runtime -- 찾은 주소를 둔다 --> routes
  tool -- 번호 하나 --> screen --> service
  screen --> routes
  service -- 컨테이너 안 CDP --> chromium

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef image fill:#e3f2fd,stroke:#1565c0
```

## 바꿀 구조

부르는 쪽은 번호 하나만 안다. 점선 상자는 만들지 않는 자리다. 어느 배치든 화면은 우리 서비스가 다룬다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  tool[비서 도구, 로그인, 원격 화면, 승인한 실행]:::cp
  life[켜기, 되살리기, 점검]:::cp
  host{{BrowserHost 계약. 켜기, 닫기, 목록, 상태, 보관}}:::rule
  screen{{화면 포트. 읽기, 조작, 로그인, 원격 화면}}:::rule
  client[화면 구현. 우리 서비스를 부르는 지금 클래스]:::cp
  routes[번호를 서비스 주소와 열쇠로 바꾸기. 구현만 본다]:::cp
  same[같은 서버의 Docker 구현]:::cp
  test[테스트가 직접 띄우는 Chromium 구현. 테스트에만 있다]:::cp
  other[다른 서버 구현]:::future
  vendor[외부 업체 구현]:::future
  service[우리 브라우저 서비스. 결제 단추 막기와 비밀 칸 가리기]:::image
  chromium[Chromium. 우리 컨테이너, 다른 서버, 외부 업체]:::image

  tool -- 켜 달라고 한다 --> life
  life -- 번호 하나 --> tool
  life --> host
  host --> same
  host --> test
  host -.-> other
  host -.-> vendor
  tool -- 번호 하나 --> screen --> client
  client --> routes
  same --> routes
  test --> routes
  client -- 서명한 요청 --> service
  service -- CDP --> chromium

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef image fill:#e3f2fd,stroke:#1565c0
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
```

초록은 Control Plane, 파랑은 브라우저 이미지와 그 안의 프로그램, 보라는 계약, 회색 점선은 만들지 않는 구현이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 브라우저를 켜고 번호를 받는다 | `BrowserHost` 구현 | [갖고 있는 곳의 계약](design.md#갖고-있는-곳의-계약) |
| 쓰기 전에 상태를 묻는다 | 되살리기가 묻고 구현이 일곱 값 가운데 하나로 답한다 | [상태](design.md#상태) |
| 부를 길을 한 번 찾아 둔다 | 진입점이 `locate` 를 부르고 구현이 보관한다 | [길을 찾는 때와 보관하는 규칙](design.md#길을-찾는-때와-보관하는-규칙) |
| 번호로 화면을 읽고 조작한다 | 화면 포트와 우리 서비스 | [화면을 다루는 포트](design.md#화면을-다루는-포트) |
| 번호를 주소와 열쇠로 바꾼다 | 화면 구현과 `BrowserHost` 구현만 | [화면을 다루는 포트](design.md#화면을-다루는-포트) |
| 닫고, 주인 없는 것을 치운다 | 켜기와 점검이 정하고 구현이 한다 | [실패와 일관성](design.md#실패와-일관성) |

## 멈춤과 실패

- 구현이 하지 못하는 일은 예외가 아니라 정한 값으로 온다. 부르는 쪽은 지금 있는 대체 흐름으로 간다([못 하는 일을 값으로 답하기](design.md#못-하는-일을-값으로-답하기)).
- 브라우저를 갖고 있는 곳이 답하지 않으면 예외다. 켜진 브라우저를 꺼진 것으로 적지 않는다.
- 켜는 도중 Control Plane 이 죽으면 번호가 저장되지 않는다. 점검이 목록의 프로필 식별자로 주인을 찾아 치운다.
- 도는데 부를 길이 없는 브라우저는 비서 도구가 한 번 더 확인하고 껐다 켠다. 길은 있는데 답이 없으면 끄지 않는다.
- 닫을 때는 그 프로필에 남긴 열쇠도 지운다. 고아를 버릴 때는 새 브라우저의 열쇠일 수 있어 지우지 않는다.
- 옛 번호로 온 늦은 요청은 새로 켠 브라우저에 닿지 않는다.
