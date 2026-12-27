# 로그인과 인증이 이어지기까지

사용자가 서비스를 연결한 때부터, 비서가 일하다 연결 값이나 로그인이 필요해 멈추면 저장한 로그인으로 다시 로그인하거나 대화의 카드로 사람에게 받아 같은 일을 이어 갈 때까지의 여정이다.

대조: 2026-12-08 (main ccabfb823)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 연결 화면이나 대화에서 서비스를 연결한다]:::web
  owned{2 그 서비스를 플러그인이 맡는가}:::cp
  oauth{3 단추 연결을 쓸 수 있는가}:::cp
  button[4 서비스 화면에서 로그인하고 허락한다]:::web
  fields[4 연결 칸에 값을 넣는다]:::web
  store[5 확인 도구가 통과하면 주인의 데이터 key 로 감싸 저장한다]:::cp
  site[6 비서가 내 브라우저로 그 사이트의 로그인 화면을 연다]:::cp
  run[7 실행 안에서 플러그인 도구나 내 브라우저로 일한다]:::hermes
  tools[플러그인 도구는 실행이 도는 동안만 연결 값을 받는다]:::plugin
  stop{8 무엇에서 멈췄나}:::cp
  conncard[9 대화에 플러그인 연결 카드가 뜬다]:::web
  saved{10 쓸 수 있는 저장한 로그인이 있나}:::cp
  relogin[11 비서가 칸을 고르고 서버가 저장한 값을 넣어 로그인한다]:::hermes
  logincard[12 대화 안 로그인 카드에서 사람이 로그인한다]:::web
  keep[13 마친 로그인을 저장한다]:::cp
  resume[14 내 메시지 없이 같은 일을 이어 간다]:::cp
  refresh[15 단추 연결의 토큰 갱신이 거절되면 다시 연결 필요와 알림]:::cp

  ask --> owned
  owned -- 예 --> oauth
  oauth -- 예 --> button --> store
  oauth -- 아니오 --> fields --> store
  owned -- 아니오 --> site --> saved
  store --> run
  run <--> tools
  run --> stop
  stop -- 연결 값이 없거나 거절됨 --> conncard --> oauth
  stop -- 로그인 화면 --> saved
  saved -- 예 --> relogin
  relogin -- 마침 --> resume
  relogin -- 승인, 인증번호, 틀림 --> logincard
  saved -- 아니오 --> logincard --> keep --> resume
  resume --> run
  store -. 정해진 주기의 토큰 갱신 .-> refresh
  refresh -- 알림에서 다시 연결 --> button

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.
연결은 두 갈래다. 플러그인이 맡는 서비스는 연결 값(칸 값이나 단추 연결의 토큰)으로, 플러그인이 없는 사이트는 내 브라우저의 로그인으로 연결한다. 로그인이 필요한 화면에서 멈추면 어느 갈래든 10단계부터 같은 길을 간다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 연결 시작 | 화면, Hermes | 화면은 [플러그인 연결의 화면](../features/connectors/connector/flow.md#화면), 대화는 [대화로 하는 서비스 연결의 대화의 사이트 연결](../features/connectors/chat-service-connection/flow.md#대화의-사이트-연결) |
| 2 플러그인이 맡는 서비스 | Control Plane | [대화로 하는 서비스 연결의 플러그인 연결 칸 카드](../features/connectors/chat-service-connection/flow.md#플러그인-연결-칸-카드), [맡는 사이트 규칙](../features/connectors/chat-service-connection/README.md#정한-규칙) |
| 3, 4 단추 연결이나 칸 값 | 화면, Control Plane | 단추는 [플러그인 계정 연결 단추](../features/connectors/connector-oauth/README.md) 와 [플러그인 연결의 단추 연결(OAuth)](../features/connectors/connector/flow.md#단추-연결oauth), 칸 값은 [플러그인 연결의 연결의 등록, 확인, 해제](../features/connectors/connector/flow.md#연결의-등록-확인-해제) |
| 5 확인과 저장 | Control Plane | [플러그인 연결의 연결의 등록, 확인, 해제](../features/connectors/connector/flow.md#연결의-등록-확인-해제), [사용자 비밀값 보관 흐름](../features/platform/user-secret-store/flow.md) |
| 6 플러그인이 없는 사이트의 로그인 화면 | Control Plane | [대화로 하는 서비스 연결의 대화의 사이트 연결](../features/connectors/chat-service-connection/flow.md#대화의-사이트-연결) |
| 7 실행 안의 연결 값 | Hermes, Control Plane, 플러그인 | [사용자 비밀값 보관 흐름](../features/platform/user-secret-store/flow.md), [플러그인 도구 정책과 승인](../features/connectors/connector-policy/flow.md) |
| 8 멈춤 알아보기 | Control Plane | 로그인 화면은 [대화 안 로그인 흐름의 에이전트 도구의 로그인 카드](../features/browser/in-chat-login/flow.md#에이전트-도구의-로그인-카드), 연결 값은 [대화 안 로그인 흐름의 플러그인 연결 카드](../features/browser/in-chat-login/flow.md#플러그인-연결-카드) |
| 9 플러그인 연결 카드 | 화면, Control Plane | [대화 안 로그인 흐름의 플러그인 연결 카드](../features/browser/in-chat-login/flow.md#플러그인-연결-카드) |
| 10, 11 저장한 로그인으로 로그인 | Hermes, Control Plane | 내 브라우저는 [대화 안 로그인 흐름의 비서가 저장한 값으로 로그인](../features/browser/in-chat-login/flow.md#비서가-저장한-값으로-로그인), 플러그인 넘기기는 [저장한 로그인으로 다시 로그인](../features/browser/in-chat-login/flow.md#저장한-로그인으로-다시-로그인), 승인한 주문서는 [승인한 주문서 채우기의 다시 로그인](../features/browser/in-chat-login/flow.md#승인한-주문서-채우기의-다시-로그인) |
| 12 대화 안 로그인 카드 | 화면, Hermes, Control Plane | [대화 안 로그인 흐름의 카드로 넣는 로그인](../features/browser/in-chat-login/flow.md#카드로-넣는-로그인), [화면 판단](../features/browser/in-chat-login/flow.md#화면-판단), [휴대폰 앱 승인 카드](../features/browser/in-chat-login/flow.md#휴대폰-앱-승인-카드), [간편 로그인](../features/browser/in-chat-login/flow.md#간편-로그인), [원격 화면으로 하는 로그인](../features/browser/in-chat-login/flow.md#원격-화면으로-하는-로그인) |
| 13 로그인 저장 | Control Plane | [대화 안 로그인 흐름의 저장과 기록](../features/browser/in-chat-login/flow.md#저장과-기록), [대화로 하는 서비스 연결의 저장한 로그인 꺼내기 기록](../features/connectors/chat-service-connection/flow.md#저장한-로그인-꺼내기-기록) |
| 14 이어 가기 | Control Plane | [대화 안 로그인 README](../features/browser/in-chat-login/README.md), 연결만 부탁한 때는 [대화로 하는 서비스 연결의 대화의 사이트 연결](../features/connectors/chat-service-connection/flow.md#대화의-사이트-연결) |
| 15 토큰 갱신과 다시 연결 | Control Plane, 화면 | [플러그인 OAuth 연결 설계의 갱신 주기](../features/connectors/connector-oauth/design.md#갱신-주기), [끊김과 알림](../features/connectors/connector-oauth/design.md#끊김과-알림) |

2단계는 대화에서 모델이 플러그인 목록을 보고 고르지만, 코드가 강제하는 것도 있다. 플러그인이 맡는 사이트는 브라우저로 열지 않고 그 플러그인의 연결 칸 카드로 보낸다.

## 멈춤과 이어 가기

- 플러그인 연결 카드와 로그인 카드는 그 답 아래에 뜨고, 사람이 마치면 Control Plane 이 정해 둔 글로 내 메시지 없이 같은 답을 이어 간다. 큰 작업 카드의 하위 작업이 낸 카드는 같은 session 으로 그 하위 작업을 다시 실행한다([맡긴 일이 끝나기까지](delegated-work.md)).
- 내 브라우저에서 비서가 저장한 값으로 로그인하면 카드 없이 같은 실행이 이어 간다. 플러그인 넘기기의 다시 로그인은 알림 줄만 남기고, 길어지면 카드가 그 진행을 보이고, 뒤에서 마치면 이어 가는 turn 을 연다.
- 연결만 부탁한 연결은 마치면 이어 가지 않고 "연결됐어요" 알림 줄을 남긴다.
- 로그인을 기다리는 동안의 브라우저 차례와 로그인 탭의 수명은 [대화 안 로그인 흐름의 카드로 넣는 로그인](../features/browser/in-chat-login/flow.md#카드로-넣는-로그인) 이 갖는다.
- Control Plane 이 다시 뜨면 진행 중인 로그인과 미룬 알림이 사라지고 기동 뒤 점검이 남은 카드를 다시 알린다. 규칙은 [대화 안 로그인 흐름의 다시 뜬 뒤](../features/browser/in-chat-login/flow.md#다시-뜬-뒤) 가 갖는다.

## 실패와 그만두기

- 확인 도구가 실패하거나 비밀값을 감쌀 key 를 쓸 수 없으면 아무것도 저장하지 않는다. 규칙은 [플러그인 연결의 연결의 등록, 확인, 해제](../features/connectors/connector/flow.md#연결의-등록-확인-해제) 와 [사용자 비밀값 보관 흐름의 멈춤과 실패](../features/platform/user-secret-store/flow.md#멈춤과-실패) 가 갖는다.
- 다시 로그인이 틀렸거나 휴대폰 승인, 인증번호를 기다리면 카드가 그 단계로 뜬다. 판단이 틀렸다는 글을 찾은 사이트는 사람이 다시 로그인할 때까지 저장한 로그인을 자동으로 쓰지 않는다.
- 다른 호스트나 `https` 가 아닌 화면, 로그인을 막는 사이트에는 저장한 값을 넣지 않고 알린다. 규칙은 [대화 안 로그인 흐름의 멈춤과 실패](../features/browser/in-chat-login/flow.md#멈춤과-실패) 가 갖는다.
- 카드가 화면을 알아보지 못하면 사람이 "화면에서 직접 할게요" 로 원격 화면을 열어 로그인한다.
- "그만할래요" 를 누르면 그 카드만 닫히고 비서가 짧은 마무리 답을 쓴다. 하위 작업의 카드면 그 하위 작업만 그만둔다.
- 단추 연결의 서비스가 허락을 거두면 연결은 다시 연결 필요가 되고 사용자에게 알림이 간다. 앱 설정이 거절되면 관리자에게 알린다.
- 저장한 로그인을 끊으면 그 사이트의 브라우저 쿠키도 지운다. 규칙은 [대화로 하는 서비스 연결의 저장한 로그인 끊기](../features/connectors/chat-service-connection/flow.md#저장한-로그인-끊기) 가 갖는다.

## 비밀값을 두는 곳

연결 값과 저장한 로그인은 모두 Control Plane 이 주인의 데이터 key 로 감싸 저장하고, 대화 메시지와 모델, 실행 기록에 남지 않는다. Hermes 쪽에는 값을 푸는 key 가 없다.
지금 값마다 두는 곳은 [`code-architecture.md`](../code-architecture.md) 의 "비밀값을 두는 곳" 이 갖는다.

## 코드와 다른 기능 문서

2026-12-08 대조에서 기능 문서 두 곳이 코드보다 늦었다. 이 문서는 코드를 따랐다.

- [플러그인 연결의 연결의 등록, 확인, 해제](../features/connectors/connector/flow.md#연결의-등록-확인-해제) 에 있는 "바뀔 예정" 단락은 대화의 플러그인 연결 카드를 아직 구현하지 않았다고 적었다. 코드(`ConnectorHandoffController` 의 연결 넘기기 경로, `HandoffConnections`)와 [대화 안 로그인 흐름의 플러그인 연결 카드](../features/browser/in-chat-login/flow.md#플러그인-연결-카드) 는 구현됐다고 한다.
- [대화 안 로그인 README](../features/browser/in-chat-login/README.md) 에 있는 "바뀔 예정" 단락은 저장한 값을 풀 때의 작업 기록과 연결만 부탁한 뒤의 "연결됐어요" 알림 줄을 앞으로 할 일로 적었다. 코드(`SavedLoginWorkLogs`, `ServiceConnects`)에는 둘 다 있다. 로그인 저장에는 사이트별 저장 스위치와 공개 주소 검사를 적용한다.
