# 살 때 가계부 예산을 함께 알려 주는 흐름

사용자가 구매를 부탁한 때부터 후보를 고를 때까지, 비서가 가계부의 이번 달 예산을 읽어 알려 주는 흐름이다. 바꿀 흐름은 사용자가 2026-12-25 에 권장안에 맡겼다. 비서에게 주는 글과 품질 문항은 고쳤고, 실제 모델로는 아직 돌리지 않았다.

대조: 2026-12-24 (main 80eecbf5)

요구와 결정은 [스펙](spec.md)이 갖는다. 바꿀 흐름의 그림은 [권장안에 맡긴 결정](spec.md#권장안에-맡긴-결정)대로 그렸다. 다르게 정하면 그림을 고친다.

## 지금 흐름

구매가 끝날 때까지 가계부를 읽지 않는다. 새로 연결한 가계부는 그 연결만 맡는 전문 에이전트에 붙어, 구매를 맡은 비서에게는 가계부 도구가 없다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 물건을 사 달라고 한다]:::human
  search[비서가 상품과 판매처를 비교한다]:::hermes
  recommend{무엇을 추천하는가}:::llm
  card[후보 카드에 추천과 이유를 보인다]:::web
  pick{후보를 고르는가}:::human
  rest[결제 조건 확인, 결제, 주문 내역 확인]:::hermes
  stop[사지 않는다]:::web
  habit{구매 뒤 가계부에 넣던 습관이 있는가}:::llm
  add[가계부에 넣을지 카드로 묻는다]:::web
  done[결과만 알린다]:::web

  ask --> search --> recommend
  recommend -- "{추천 후보, 이유}" --> card --> pick
  pick -- 고르기 --> rest --> habit
  pick -- 그만두기 --> stop
  habit -- "있음 {날짜, 금액, 내용, 분류}" --> add
  habit -- 없음 --> done

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

연결한 서비스가 기본 비서에 붙은 뒤의 흐름이다([선행 조건](spec.md#구현의-선행-조건)).

점선 테두리와 "구매를 맡은 에이전트에 가계부 도구가 있는가", "읽은 예산을 이번 구매가 넘기는가" 두 판단이 새로 생긴다. 주황 마름모는 비서의 판단, 회색 실선은 사람이 하는 일이다. 서버가 새로 판단하는 칸은 없다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 물건을 사 달라고 한다]:::human
  search[비서가 상품과 판매처를 비교한다]:::hermes
  linked{구매를 맡은 에이전트에 가계부 도구가 있는가}:::llm
  read[그 도구로 이번 달 예산과 쓴 돈을 한 번 읽는다]:::future
  recommend{무엇을 추천하는가}:::llm
  over{읽은 예산을 이번 구매가 넘기는가}:::llm
  line[추천 이유에 예산 한 줄을 더한다]:::future
  card[후보 카드를 보인다]:::web
  pick{후보를 고르는가}:::human
  rest[지금과 같다. 결제 조건 확인, 결제, 주문 내역 확인, 가계부 등록 제안]:::hermes
  stop[사지 않는다]:::web

  ask --> search --> recommend
  ask --> linked
  linked -- "있음 {이번 달}" --> read
  linked -- 없음 --> card
  read -- "{월 예산과 예산 항목의 한도, 쓴 돈, 있으면 남은 돈}" --> over
  read -- 비교할 한도가 0 이거나 읽지 못함 --> card
  recommend -- "{추천 후보, 이유, 결제 예상액}" --> over
  over -- "넘음 {예산 항목, 남은 돈, 넘는 돈}" --> line --> card
  over -- 넘지 않음 --> card
  card --> pick
  pick -- 고르기 --> rest
  pick -- 그만두기 --> stop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 구매 맡기기와 후보 비교 | Hermes | [구매 흐름](../purchase-flow/flow.md) |
| 이번 달 예산과 쓴 돈 읽기 | 플러그인 | [가계부에서 읽는 값](spec.md#가계부에서-읽는-값) |
| 넘는지 판단하고 한 줄 쓰기 | Hermes | [요구사항](spec.md#요구사항과-인수-조건) |
| 후보 카드 | 화면 | [카드에 보이는 값](../purchase-flow/spec.md#카드에-보이는-값) |
| 산 뒤 가계부 등록 제안 | Hermes, 화면 | [이어서 하던 행동 제안](../../proactive/next-step-habit/spec.md) |

## 멈춤과 실패

- 예산 읽기는 구매를 멈추지 않는다. 연결이 없거나 예산이 없거나 읽지 못했으면 지금 흐름과 똑같이 이어 간다.
- 예산은 구매를 맡은 비서가 상품을 비교하는 도중에 한 번 직접 읽는다. 실패하거나(가족을 고르지 않았거나 가족이 없다는 오류 포함) 도구의 시간 상한을 넘기면 다시 읽지 않고 예산 줄 없이 카드를 띄운다. 다른 에이전트에게 맡기지 않으므로 읽기가 하위 작업을 붙잡지 않는다.
- 가계부 도구가 없는 다른 담당이 구매를 맡으면 묻지 않고 예산 줄 없이 이어 간다. 이 구성에서 예산을 알리는 일은 이번 범위 밖이다.
- 예산을 넘어도 고르기와 결제 단추는 그대로 눌린다.
