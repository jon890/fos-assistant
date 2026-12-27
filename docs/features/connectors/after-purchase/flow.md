# 산 뒤까지 챙기기의 흐름

일주일에 한 번 할 일이 온 때부터 구매확정이나 반품 신청이 끝날 때까지다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  bought[비서로 물건을 산다]:::human
  checked["주문이 들어갔어요"]:::web
  forget[배송과 포인트, 반품 기한은 사용자가 기억한다]:::human
  ask["사용자: 물건 받았어, 구매확정해 줘"]:::human
  press[구매확정 단추를 누르려 한다]:::hermes
  gate{"돈이 나가는 단추인가"}:::server
  blocked["누를 수 없어요. 직접 해 주세요"]:::web

  bought --> checked --> forget --> ask --> press --> gate
  gate -- "{구매 단추로 본다}" --> blocked

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef server fill:#fef9c3,stroke:#a16207
  classDef hermes fill:#dcfce7,stroke:#15803d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  week["할 일: 산 물건을 살펴볼까요"]:::web
  tap[할 일을 누른다]:::human
  login[로그인이 풀렸으면 로그인 카드로 들어간다]:::human
  read[산 곳과 알려 준 곳의 주문 내역을 읽는다]:::hermes
  due{"챙길 것이 있나"}:::llm
  none["지금 챙길 것은 없어요"]:::web
  tell["못 받은 포인트, 배송, 반품 마지막 날을 알린다"]:::web
  want[구매확정이나 반품을 고른다]:::human
  direct["사용자: 물건 받았어, 구매확정해 줘"]:::human
  which{"맞는 주문이 몇 건인가"}:::llm
  pick["어느 주문인지 골라 주세요"]:::web
  kind{"무엇을 하나"}:::llm
  askback["반품 사유와 회수 방법을 알려 주세요"]:::web
  answer[사유와 회수 방법을 답한다]:::human
  card["확인 카드: 상품, 받을 포인트나 반품비, 돌려받을 금액"]:::web
  ok[카드를 확인한다]:::human
  same{"누르기 직전 화면이 카드와 같은가"}:::llm
  press[단추를 한 번 누른다]:::hermes
  seen{"주문 상태가 바뀌었나"}:::llm
  done["됐어요. 주문 상태가 바뀐 것을 봤어요"]:::web
  unsure["눌렀지만 확인하지 못했어요. 여기서 볼 수 있어요"]:::web

  week --> tap --> login --> read --> due
  due -- "{없다}" --> none
  due -- "{있다, 주문과 기한}" --> tell --> want --> kind
  direct --> which
  which -- "{둘 이상}" --> pick --> kind
  which -- "{하나}" --> kind
  kind -- "{구매확정, 주문}" --> card
  kind -- "{반품, 주문}" --> askback --> answer --> card
  card --> ok --> same
  same -- "{불리해졌다, 새 값}" --> card
  same -- "{그대로다}" --> press --> seen
  seen -- "{바뀌었다, 본 상태}" --> done
  seen -- "{모른다}" --> unsure

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef server fill:#fef9c3,stroke:#a16207
  classDef hermes fill:#dcfce7,stroke:#15803d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

카드를 닫으면 아무것도 누르지 않고 끝낸다. 접속을 막은 쇼핑몰은 건너뛰고 이름과 링크를 알린다.
