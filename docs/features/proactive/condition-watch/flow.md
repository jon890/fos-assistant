# 조건 지켜보기 흐름

사용자가 "표가 나오면 알려 줘" 라고 부탁한 때부터, 비서가 정한 간격으로 확인하고, 조건이 맞아 알리고, 사용자가 이어서 하거나 멈출 때까지의 흐름이다.

대조: 2026-12-24 (main 80eecbf5)

요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

## 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 표가 나오면 알려 줘 라고 부탁한다]:::human
  make{2 무엇을 얼마 간격으로 볼까}:::llm
  quoted{3 이번 글이나 인용한 앞선 글이 사용자가 직접 쓴 글인가}:::rule
  unquoted[까닭을 돌려주고 만들지 않는다]:::cp
  room{4 켜진 작업을 합쳐 하루 48번 안인가}:::rule
  full[남은 횟수와 오래 지켜본 일을 돌려준다]:::cp
  saved[5 지켜보는 일로 저장하고 하루 몇 번 보는지 답한다]:::cp
  fire[6 시각이 되면 발화한다]:::cp
  limit{7 24시간 안의 발화가 48번인가}:::rule
  skip[건너뛴다. 처음 한 번만 알린다]:::cp
  check[8 기본 대화 밖의 점검 자리에서 지난 결과와 함께 확인한다]:::hermes
  judge{9 지금 상태를 새로 알릴까. 더 볼 수 있나}:::llm
  quiet[상태만 남기고 조용히 끝낸다]:::cp
  tell[10 결과 메시지와 알림을 보낸다]:::web
  halt[11 이 일을 멈추고 까닭을 한 번 알린다]:::cp
  press{12 무엇을 하나}:::human
  go[13 지금도 맞는지 보고 이어서 한다. 구매와 예매는 맡은 에이전트가 본다]:::hermes
  pay{14 예매와 결제를 승인하나}:::human
  buy[지금의 구매 흐름으로 끝낸다]:::web
  nobuy[예매와 결제를 하지 않는다]:::web
  stop[15 지켜보기를 멈춘다]:::cp
  list[예약 작업 화면의 지켜보는 일 목록]:::web

  ask --> make
  make -- "{조건, 간격, 이어서 할 일, 부탁이 앞선 글에 있으면 그 인용}" --> quoted
  quoted -- 아니오 --> unquoted --> make
  quoted -- 예 --> room
  room -- 아니오 --> full --> make
  room -- 예 --> saved --> fire --> limit
  limit -- 예 --> skip --> fire
  limit -- 아니오 --> check --> judge
  judge -- "그대로: {상태}" --> quiet --> fire
  judge -- "새로 알림: {상태, 알림 글, 출처}" --> tell --> fire
  judge -- "막힘: {상태, 멈춘 까닭}" --> halt
  tell --> press
  press -- 이어서 하기 --> go --> pay
  pay -- 예 --> buy
  pay -- 아니오 --> nobuy
  press -- 그만 지켜보기 --> stop
  press -- 그냥 둔다 --> fire
  saved --> list
  list -- 멈추기 --> stop
  halt -. 사용자가 다시 켠다 .-> fire
  stop -. 사용자가 다시 켠다 .-> fire

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

알린 뒤에도 6으로 돌아가 계속 본다. 이어서 하기를 눌러도 지켜보기는 멈추지 않는다. 멈추는 것은 사용자가 멈췄을 때와 사이트가 막았을 때뿐이다.
서버 규칙은 처음 부탁이 사용자가 직접 쓴 메시지인지와 하루 횟수만 본다. 조건이 맞는지, 앞에 알린 것과 같은지, 사이트가 막았는지는 모델이 정하고 서버는 받은 값으로 다음 칸을 고른다.

## 단계

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1~5 만들기 | 모델, Control Plane | [설계의 만들기](design.md#만들기), [하루 한도](design.md#하루-한도) |
| 6, 7 발화 | Control Plane | [예약 작업 흐름의 발화](../schedule/flow.md#발화) |
| 8, 9 확인 | 모델 | [설계의 확인 실행](design.md#확인-실행) |
| 10 알리기 | Control Plane, 화면 | [설계의 알리기](design.md#알리기), [살펴보기 결과 메시지](../check-result-message/README.md) |
| 11 사이트가 막음 | Control Plane | [설계의 사이트가 막을 때](design.md#사이트가-막을-때) |
| 12, 13 이어서 하기 | 화면, 모델 | [설계의 이어서 하기](design.md#이어서-하기) |
| 14 예매와 결제 | 사람 | [대화로 하는 쇼핑 구매와 영화 예매](../../connectors/purchase-flow/README.md) |
| 15 멈추기와 목록 | 화면, Control Plane | [설계의 목록과 멈추기](design.md#목록과-멈추기) |

## 멈춤, 이어 가기, 실패

- 확인이 실패하면 다음 시각에 다시 본다. 이어진 실패는 처음 한 번만 알린다.
- 사람이 로그인해야 볼 수 있으면 한 번 알리고 계속 본다. 사용자가 로그인해 두면 다음 확인부터 읽는다.
- 처음 부탁한 메시지가 지워졌으면 이어서 하지 않고 무엇을 할지 다시 말해 달라고 한다.
- 다른 답이 도는 중이거나 자리가 없어 못 본 회차는 알리지 않고 넘긴다.
- 조용한 시간에는 결과 메시지만 남고 휴대폰 알림은 지금 규칙대로 가지 않는다.
