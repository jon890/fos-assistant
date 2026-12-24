# 바뀐 예매나 구매에 가계부와 일정을 맞추기까지

비서가 맡은 예매나 구매가 끝나 가계부와 일정에 기록이 생기고, 그 예매를 취소하거나 바꾼 뒤 딸린 기록을 카드로 물어 맞출 때까지의 여정이다.
회색 점선은 [스펙](../features/proactive/linked-change/spec.md)만 있고 아직 구현하지 않았다.

대조: 2026-12-24 (main 75cda889)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  buy[1 사용자가 예매나 구매를 맡긴다]:::web
  done{2 내역에서 끝난 것을 확인했나}:::llm
  unknown[결과를 모른다고 알린다]:::web
  record[3 가계부와 일정에 넣는다. 습관이 있으면 카드로 먼저 묻는다]:::plugin
  bundle[4 예매, 결제, 지출, 일정을 지식 문서 하나로 이어 둔다]:::future
  change[5 사용자가 취소하거나 바꿔 달라고 한다. 밖에서 직접 했으면 했다고 말한다]:::human
  changed{6 내역에서 바뀐 것을 확인했나}:::llm
  compare{7 묶음과 지금 기록을 읽어 안 맞는 것이 있나}:::future
  quiet[결과만 알리고 기록 이야기는 꺼내지 않는다]:::web
  card[8 지금 값과 바꿀 값을 카드로 보인다]:::future
  pick{9 사용자가 고른다}:::human
  keep[그대로 두기로 했다고 묶음에 적는다]:::future
  fix[10 다시 읽고 고른 것만 고친 뒤 확인한다]:::future
  report[11 고친 것과 못 고친 것을 나눠 알린다]:::future

  buy --> done
  done -- "모름: {못 읽은 내역}" --> unknown
  done -- "끝남: {무엇, 언제, 금액}" --> record --> bundle --> change --> changed
  changed -- "모름: {못 읽은 내역}" --> unknown
  changed -- "밖에서 했다는 말과 내역이 다름: {내역에서 본 것}" --> quiet
  changed -- "바뀜: {새 값이나 취소, 환불액, 수수료}" --> compare
  changed -. "밖에서 한 일의 내역을 못 읽음: {사용자가 말한 값}" .-> compare
  compare -- 없음, 이미 거절함 --> quiet
  compare -- "있음: {기록, 지금 값, 바꿀 값}" --> card --> pick
  pick -- 모두 맞추기, 골라서 맞추기 --> fix --> report
  pick -- 그대로 두기 --> keep
  fix -. 그사이 값이 또 바뀜 .-> card
  report -. 다음에 또 바뀌면 .-> change
  keep -. 다음에 또 바뀌면 .-> change

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

파랑은 화면, 분홍은 플러그인, 주황은 모델의 판단, 회색 실선은 사람이 하는 일이다. 아직 없는 7의 판단도 모델이 한다. 서버는 안 맞는지를 견주지 않는다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 예매나 구매 맡기기 | 화면 | [기본 대화](../features/chat/single-chat-ui/README.md), [대화로 하는 쇼핑 구매와 영화 예매](../features/connectors/purchase-flow/README.md) |
| 2 끝난 것 확인하기 | 모델, Control Plane | [결제 넘기기](../features/connectors/payment-handoff/README.md), [기본 비서가 맡는 쇼핑 주문](../features/connectors/shopping-order-by-model/README.md) |
| 3 가계부와 일정에 넣기 | 모델, 플러그인 | [이어서 하던 행동 제안](../features/proactive/next-step-habit/README.md), [두 캘린더를 함께 읽고 쓰기](../features/connectors/calendar-link/README.md)(설계까지) |
| 4 묶음으로 이어 두기 | 모델, Control Plane | [딸린 기록 맞추기](../features/proactive/linked-change/spec.md) REQ1, REQ2. 문서는 [개인 지식 그래프](../features/proactive/personal-knowledge/README.md)에 둔다 |
| 5 취소하거나 바꾸기 | 사람 | [기본 대화](../features/chat/single-chat-ui/README.md). 밖에서 하고 말한 것은 [딸린 기록 맞추기](../features/proactive/linked-change/spec.md) REQ20 |
| 6 바뀐 것 확인하기 | 모델 | [딸린 기록 맞추기](../features/proactive/linked-change/spec.md) REQ3, REQ13, REQ20 |
| 7 안 맞는 것 찾기 | 모델 | 같은 스펙의 REQ3, REQ9, REQ11 |
| 8 카드로 묻기 | 화면 | 같은 스펙의 REQ4, REQ19, REQ21. 카드는 [선택 카드](../features/chat/open-ask-cards/README.md)를 쓴다 |
| 9 고르기 | 사람 | 같은 스펙의 REQ5, REQ6, REQ10 |
| 10 고치고 확인하기 | 모델, 플러그인 | 같은 스펙의 REQ7, REQ16 |
| 11 결과 알리기 | 화면 | 같은 스펙의 REQ8, REQ12 |

## 멈춤, 이어 가기, 실패

- 지금은 4와 7 뒤가 없다. 예매가 바뀌면 사용자가 가계부와 일정을 고쳐 달라고 따로 부탁해야 한다.
- 취소하고 다시 예매하는 일을 한 번에 맡기면 모두 끝난 뒤 7로 간다. 다시 예매한 것이 앞 예매를 대신하면 3의 습관 카드 대신 8의 카드 하나만 나온다.
- 다시 예매하지 않고 취소만 했으면 8의 카드가 환불액에 따라 지출을 지우거나 고치고 일정을 지우자고 묻는다. 환불이 없으면 일정만 묻는다.
- 앞 예매의 취소 수수료를 내고 다시 예매했으면 8의 카드가 지출을 새 금액에 수수료를 더한 값으로 고치자고 묻는다. 수수료를 확인하지 못했으면 모른다고 적고 지출의 금액은 묻지 않는다. 그 상태에서 새 예매까지 취소해 모두 환불받으면 지출을 지우자고 하지 않고 앞 수수료가 얼마였는지 묻는다.
- 사용자가 밖에서 하고 말한 일은 내역을 읽지 못해도 7로 가고, 8의 카드에 사용자의 말을 따른 것이라고 적는다. 이 카드를 누르면 가계부와 일정만 다시 읽는다. 내역이 사용자의 말과 다르면 카드 없이 내역에서 본 것을 알린다. 말하기 전에 주기적으로 읽지 않는다.
- 카드에 답하지 않아도 아무것도 바뀌지 않는다. 늦게 누르면 지금 값을 다시 읽고, 달라졌으면 새로 묻는다.
- 일부만 고쳤으면 고친 것은 두고 못 고친 것과 까닭을 알린다. 결과를 모르는 쓰기는 읽어 보기 전에 다시 하지 않는다.
- 묻지 않고 지나가는 때는 [침묵하는 때](../features/proactive/linked-change/spec.md#침묵하는-때)가 갖는다.
