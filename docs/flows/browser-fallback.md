# API 나 플러그인으로 안 되는 일을 내 브라우저로 끝내기까지

사용자가 일을 부탁한 때부터, 비서가 플러그인 도구로 할 수 없는 부분을 사용자도 함께 보는 "내 브라우저" 로 읽고 조작해 결과를 답할 때까지의 여정이다.

대조: 2026-12-07 (main 18c303fe1)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 대화에서 일을 부탁한다]:::web
  pick{2 비서가 플러그인 목록을 보고 그 일을 하는 도구가 있는지 고른다}:::hermes
  plugin[3 플러그인 도구가 서비스 API 로 일한다]:::plugin
  pluginbrowser[플러그인은 안전 경계만 맡고 화면 탐색은 내 브라우저 도구에 넘긴다]:::plugin
  owned{4 그 사이트를 플러그인이 맡는가}:::cp
  conncard[플러그인 연결 칸 카드로 보낸다]:::web
  call[5 비서가 내 브라우저 도구를 부른다]:::hermes
  gate[6 스위치, 브라우저 차례, 브라우저 켜기]:::cp
  act[7 화면을 읽고 누르고 채운다]:::cp
  login{로그인 화면인가}:::cp
  logincard[8 저장한 로그인으로 다시 로그인하거나 대화 안 로그인 카드]:::web
  human{사람 몫 단추나 칸인가}:::cp
  handoff[9 넘기기 카드로 사람에게 넘긴다]:::web
  live[10 답 안 브라우저 카드에서 같은 브라우저를 실시간 화면으로 본다]:::web
  takeover[직접 할게요로 넘겨받고 돌려주기로 돌려준다]:::web
  answer[11 결과를 답 하나로 알린다]:::hermes

  ask --> pick
  pick -- 있다 --> plugin --> answer
  plugin -. 화면을 찾아 다녀야 하면 .-> pluginbrowser --> call
  pick -- 없다, 막혔다 --> owned
  owned -- 예 --> conncard
  owned -- 아니오 --> call --> gate --> act
  act --> login
  login -- 예 --> logincard --> act
  login -- 아니오 --> human
  human -- 예 --> handoff --> act
  human -- 아니오 --> answer
  act -. 같은 브라우저 .- live
  live --> takeover --> act

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.
점선은 같은 브라우저를 사람과 비서가 함께 쓰는 자리다. 비서가 조작하는 브라우저는 서버에 둔 사용자마다 하나인 브라우저이고, 사용자는 그 화면을 답 안 카드에서 실시간으로 본다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 부탁 | 화면 | [대화](../features/chat/chat/README.md) |
| 2 플러그인 먼저 고르기 | Hermes | [대화로 하는 서비스 연결의 대화의 사이트 연결](../features/connectors/chat-service-connection/flow.md#대화의-사이트-연결) |
| 3 플러그인 도구와 화면 탐색 넘기기 | 플러그인 | [플러그인 연결의 플러그인 코드의 범위](../features/connectors/connector/flow.md#플러그인-코드의-범위), [ADR-20261213 / api-plugins-browser-playbooks](../../connectors/docs/adr/ADR-20261213-api-plugins-browser-playbooks.md) |
| 4 플러그인이 맡는 사이트 | Control Plane, 화면 | [대화로 하는 서비스 연결의 플러그인 연결 칸 카드](../features/connectors/chat-service-connection/flow.md#플러그인-연결-칸-카드), [맡는 사이트 규칙](../features/connectors/chat-service-connection/README.md#정한-규칙) |
| 5 내 브라우저 도구 | Hermes, Control Plane | [에이전트의 내 브라우저 조작 흐름의 도구](../features/browser/agent-browser/flow.md#도구), [ADR-20261128 / agent-browser](../../browser-image/docs/adr/ADR-20261128-agent-browser.md) |
| 6 스위치, 차례, 켜기 | Control Plane | [에이전트의 내 브라우저 조작 흐름의 켜기 스위치](../features/browser/agent-browser/flow.md#켜기-스위치), [사용자 브라우저 흐름](../features/browser/user-browser/flow.md), [ADR-20261007 / user-browser](../../browser-image/docs/adr/ADR-20261007-user-browser.md) |
| 7 읽기와 조작 | Control Plane | [에이전트의 내 브라우저 조작 흐름의 도구](../features/browser/agent-browser/flow.md#도구) |
| 8 로그인 | Control Plane, 화면 | [대화 안 로그인 흐름의 에이전트 도구의 로그인 카드](../features/browser/in-chat-login/flow.md#에이전트-도구의-로그인-카드), [저장한 로그인으로 다시 로그인](../features/browser/in-chat-login/flow.md#저장한-로그인으로-다시-로그인) |
| 9 사람 몫에서 멈춤 | Control Plane, 화면 | [에이전트의 내 브라우저 조작 흐름의 사람 몫 자동 멈춤](../features/browser/agent-browser/flow.md#사람-몫-자동-멈춤) |
| 10 함께 보기와 넘겨받기 | 화면, Control Plane | [실행 중 브라우저 함께 보기 흐름의 함께 보기의 입구](../features/browser/browser-cowork/flow.md#함께-보기의-입구), [사용자 브라우저 흐름의 사람 잠금](../features/browser/user-browser/flow.md#사람-잠금), [대화로 하는 서비스 연결의 브라우저 카드](../features/connectors/chat-service-connection/flow.md#브라우저-카드) |
| 11 결과 | Hermes | [에이전트의 내 브라우저 조작 흐름의 도구](../features/browser/agent-browser/flow.md#도구) 의 결과 글 |

2단계에서 플러그인을 먼저 쓸지는 모델이 실행 지시문과 플러그인 목록을 보고 정한다. 코드가 강제하는 것은 4단계 하나다. 플러그인이 맡는 사이트는 브라우저 도구가 열거나 읽지 않고 그 플러그인으로 보낸다.

## 멈춤과 이어 가기

- 다른 일이 브라우저를 쓰는 중이면 차례를 기다린다. 맡긴 하위 작업은 멈췄다가 차례가 오면 이어 간다. 규칙은 [큰 작업 카드 흐름의 브라우저 차례](../features/agent/multi-task-card/flow.md#브라우저-차례) 가 갖는다.
- 로그인 카드와 넘기기 카드는 사람이 마칠 때까지 그 탭을 지키고, 마치면 내 메시지 없이 같은 일을 이어 간다. 규칙은 [대화 안 로그인 흐름](../features/browser/in-chat-login/flow.md) 과 [실행 중 브라우저 함께 보기 흐름](../features/browser/browser-cowork/flow.md) 이 갖는다.
- 사람이 "직접 할게요" 로 넘겨받은 동안 비서의 조작은 거절되고, "돌려주기" 를 누르면 멈춘 단계부터 이어 간다.
- 사람을 기다리는 동안은 브라우저를 일찍 끄지 않는다. 기준은 [실행 중 브라우저 함께 보기 흐름의 사람을 기다리는 동안 브라우저 유지](../features/browser/browser-cowork/flow.md#사람을-기다리는-동안-브라우저-유지) 가 갖는다.

## 실패와 그만두기

- 사용자나 관리자가 비서의 브라우저 사용을 껐으면 도구가 끝나고 알림 줄이 남는다.
- 관리자가 막은 사이트와 내부 주소는 열지 않는다. 오류 코드 목록은 [에이전트의 내 브라우저 조작 흐름의 도구](../features/browser/agent-browser/flow.md#도구) 가 갖는다.
- 화면이 바뀌었거나 탭이 죽었으면 오류 코드로 끝나고, 비서가 그 코드를 보고 다시 읽을지 사용자에게 물을지 정한다.
- 결제와 증권 주문 단추, 비밀번호와 인증번호, 카드 번호 칸은 끝까지 사람 몫이다.

## 코드와 다른 기능 문서

2026-12-07 대조에서 [에이전트의 내 브라우저 조작 흐름의 도구](../features/browser/agent-browser/flow.md#도구) 끝의 "바뀔 예정" 단락은 공식 플러그인이 맡는 사이트로 보내는 일까지 아직 구현하지 않았다고 적었다. 코드(`BrowserOwnedSites`, `McpBrowserTabTools`)와 [대화로 하는 서비스 연결 README](../features/connectors/chat-service-connection/README.md) 는 브라우저 도구의 맡는 사이트 거절(열기, 읽기, 사진, 조작)이 구현됐다고 하므로 이 문서는 코드를 따랐다. 관리자 차단 목록은 그 뒤 없앴다.

## 브라우저를 두는 곳

사용자 기기의 브라우저를 빌려 쓰지 않는다(사용자 결정 2026-12-07). 서버 브라우저를 막는 사이트는 그 사이트만 따로 판단한다.
