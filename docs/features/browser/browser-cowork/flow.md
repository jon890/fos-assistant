# 실행 중 브라우저 함께 보기와 이어 가기 흐름

에이전트가 "내 브라우저" 로 일하는 동안 사람이 화면을 보고 넘겨받고, 사람이 푼 뒤 에이전트가 이어 갈 때까지의 흐름이다.

넘겨받은 사람이 쓰는 동안 카드가 창을 지킨다. 다른 일에 화면이 넘어간 뒤에는 예전 카드의 조작을 실행하지 않고 다시 준비한다. [브라우저 화면 하나 흐름](../browser-single-screen/flow.md)

대조: 2026-12-07 (main bf1f84315)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  work[에이전트 도구나 플러그인이 내 브라우저로 일한다]:::hermes
  card[답 안의 브라우저 카드]:::web
  screen[카드를 누르면 그 탭을 원격 화면으로 연다]:::web
  takeover[직접 할게요로 사람이 브라우저를 쥔다]:::cp
  refuse[잠긴 동안 비서의 조작과 승인 실행을 거절한다]:::cp
  giveback[돌려주기로 잠금을 풀고 멈춘 단계부터 이어 간다]:::web
  approve[브라우저를 쓰는 플러그인의 승인 줄을 승인한다]:::web
  boot{ConnectorApprovalBrowser 가 브라우저를 켰나}:::cp
  unavailable[409 CONNECTOR_BROWSER_UNAVAILABLE, 줄은 PENDING 그대로]:::web
  run[승인한 실행이 돈다]:::plugin
  login{로그인 화면에서 멈췄나}:::plugin
  relogin[저장한 로그인으로 다시 로그인하고 같은 승인으로 이어 간다]:::cp
  sweep{자동 중지 점검. 사람을 기다리는가}:::cp
  hold[wait-hold-timeout 동안 끄지 않는다]:::cp
  idle[idle-timeout 이 지나면 끈다]:::cp

  work --> card --> screen
  screen --> takeover --> refuse --> giveback --> work
  approve --> boot
  boot -- 아니오 --> unavailable
  boot -- 예 --> run --> login
  login -- 예 --> relogin --> run
  work --> sweep
  sweep -- 예 --> hold
  sweep -- 아니오 --> idle

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 함께 보기 | 화면 | [함께 보기의 입구](#함께-보기의-입구) |
| 넘겨받기와 돌려주기 | Control Plane, 화면 | [사용자 브라우저 흐름](../user-browser/flow.md#사람-잠금) 의 사람 잠금과 에이전트가 쥔 탭 |
| 승인 때 브라우저 켜기 | Control Plane | [승인할 때 브라우저를 켜지 못하면](#승인할-때-브라우저를-켜지-못하면) |
| 로그인에서 멈춘 승인 | Control Plane | [승인한 주문서 채우기의 다시 로그인](#승인한-주문서-채우기의-다시-로그인) |
| 자동 중지 미루기 | Control Plane | [사람을 기다리는 동안 브라우저 유지](#사람을-기다리는-동안-브라우저-유지) |

## 멈춤과 실패

- 승인할 때 브라우저를 켜지 못하면 줄을 그대로 두고 다시 승인하게 한다.
- 사람이 쥔 동안 비서의 화면 조작을 막는다. 브라우저를 쓰는 승인은 `CONNECTOR_BROWSER_HELD`로 거절한다.
- 다시 로그인을 못 하면 로그인 카드로 사람을 기다린다.
- 기다림을 묻다 실패하면 그 점검에서는 브라우저를 끄지 않는다.

## 함께 보기의 입구

함께 보기의 입구는 답 안의 브라우저 카드다. 「내 브라우저」 도구와 브라우저를 쓰는 플러그인 도구에 같다. 카드를 누르면 그 탭을 원격 화면(1024px 이상은 창 오른쪽, 좁으면 전체 화면)으로 연다. 보기 전용과 「직접 할게요」, 「돌려주기」 는 그대로다. 카드의 판정은 [대화로 하는 서비스 연결](../../connectors/chat-service-connection/README.md) 이 갖는다.

주인 판정, 가져간 일의 멈춤, 돌려준 뒤 이어 가기는 [브라우저 잠금 흐름](../browser-lock/flow.md) 이 갖는다. 에이전트가 쥔 탭의 보기 전용과 사람 잠금("직접 할게요", "돌려주기")의 규칙은 [사용자 브라우저 흐름](../user-browser/flow.md) 의 "에이전트가 쥔 탭" 과 "사람 잠금" 이 갖는다. 사람 기다림 승인의 이어 가기(`approval_resume`)와 열린 넘기기의 탭 지키기는 [설계](design.md) 의 "PR4 이어 가기" 와 "PR4 열린 넘기기의 탭 지키기" 가 갖는다.

## 승인한 주문서 채우기의 다시 로그인

승인한 주문서 채우기가 로그인 화면에서 멈추면, 그 사이트의 로그인을 저장해 두었으면 저장한 값으로 다시 로그인하고 같은 승인으로 남은 단계를 이어서 한다. 금액 재확인과 결제 단추는 그대로 사람 몫이다. 저장하지 않았거나 다시 로그인이 실패하면 사람 기다림이 된다. 동작은 [대화 안 로그인 흐름](../in-chat-login/flow.md) 의 "승인한 주문서 채우기의 다시 로그인" 이 갖는다.

## 사람을 기다리는 동안 브라우저 유지

브라우저 자동 중지가 끄기 전에 그 사용자가 사람을 기다리는지 묻는다. 기다리면 유휴 기준을 `assistant.browser.idle-timeout` 대신 `assistant.browser.wait-hold-timeout`(기본 1시간)으로 본다.
규칙의 원본은 [사용자 브라우저 흐름](../user-browser/flow.md) 의 "상태 전이" 다.

| 기다림 | 세는 조건 |
| --- | --- |
| 열린 화면 넘기기 | 대화가 있고, 닫히지 않았고, 그 브라우저가 이번에 켜진 뒤에 생겼다. 결제와 탭 확인 넘기기도 센다 |
| 답하지 않은 질문 | 맡은 일이 그 브라우저가 이번에 켜진 뒤에 올린 질문 카드다. 끝났거나 그만둔 일의 질문과, 고쳐 다시 맡기기 전의 질문은 세지 않는다 |
| 구매 카드 | 고를 상품이나 구매 선택 카드, 금액이 올라 다시 확인받는 카드, 승인할 주문서가 수명 안에 있다 |
| 끝나지 않은 결제 | 그 브라우저가 이번에 켜진 뒤에 화면을 넘겼거나 제출한 결제가 진행 중이거나, 할 일로 내려갔거나, 결과를 모른다. 넘기기 카드가 없거나 닫혀도 센다 |
| 기다리는 승인 | `PENDING` 이고 기다리는 시간이 남았으며, 그 플러그인이 `owner_browser_env` 를 선언했다. 카탈로그를 읽지 못했거나 카탈로그에 없는 플러그인의 줄은 기다림으로 센다 |

기다림은 `browser` 의 포트 `BrowserWaitDemand` 를 `connector` 의 `ConnectorBrowserWaitDemand` 가 구현해 답한다. 묻다 실패하면 그 브라우저는 그 점검에서 끄지 않는다.
`UserBrowserSweeperTest` 와 `ConnectorBrowserWaitDemandTest` 가 확인한다.

## 승인할 때 브라우저를 켜지 못하면

「내 브라우저」 를 쓰는 플러그인의 승인 줄을 승인하면, 승인 트랜잭션보다 먼저 `ConnectorApprovalBrowser` 가 그 사용자의 브라우저를 켠다.
켜지 못하면 줄을 `PENDING` 그대로 두고 409 `CONNECTOR_BROWSER_UNAVAILABLE` 로 거절한다. 승인 카드는 「브라우저를 켤 수 없어요. 잠시 뒤 다시 승인해 주세요.」 를 보이고 다시 승인할 수 있다.
갈리는 지점은 [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "승인이 필요한 호출" 이 갖는다.

| 경우 | 처리 |
| --- | --- |
| 일반 쓰기, 구매, 금융 승인, 원고 저장 시작 | 켜 본다. 못 켜면 위처럼 거절하고 승인 피드백 사건을 남기지 않는다 |
| 상한 변경 승인 | 브라우저를 쓰지 않아 켜지 않는다 |
| 기능이 꺼졌다 | `BROWSER_DISABLED` 를 그대로 낸다 |
| 남의 줄, 끝난 줄, 시간이 지난 줄 | 켜지 않는다. 뒤의 승인 판정이 지금 응답을 그대로 낸다 |

`ConnectorApprovalBrowserTest` 와 `ApprovalBrowserUnavailableTest` 가 확인한다.
