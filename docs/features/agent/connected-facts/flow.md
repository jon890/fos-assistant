# 선택을 바꿀 사실을 알리는 흐름

사용자가 일을 부탁한 때부터, 비서나 비서가 맡긴 하위 작업이 선택을 바꿀 사실을 스스로 읽고 고르기 전에 알릴 때까지의 흐름이다.

대조: 2026-12-25 (main 3f8e17adc)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  start[1 일을 시작한다]:::hermes
  work[2 하던 일을 이어 간다]:::hermes
  read{3 선택을 바꿀 만한 사실이 있을지 보고 스스로 읽는다}:::llm
  changes{4 읽은 사실로 선택이 정말 달라지는가}:::llm
  tell[5 고르기 전에 읽은 값과 함께 한 문장으로 알린다]:::web
  same[6 그 이야기 없이 그대로 답한다]:::web
  choose[7 사용자가 고른다]:::human

  start --> work
  start --> read
  read -- "{읽기 도구, 인자}" --> changes
  read -- "읽을 것이 없거나 읽지 못함 {호출 없음}" --> same
  changes -- "달라짐 {읽은 값, 한 문장}" --> tell
  changes -- "그대로 {문장 없음}" --> same
  work --> tell
  work --> same
  tell --> choose
  same --> choose

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

노랑은 Hermes 와 그 안의 모델, 파랑은 화면, 회색은 사람이다. 주황 마름모는 모델이 판단하는 자리다. 서버가 판단하는 칸은 없다.

## 단계

| 단계 | 맡는 층 | 소유한 문서 |
| --- | --- | --- |
| 1 시작, 2 하던 일 | Hermes | 대화는 [대화](../../chat/chat/README.md), 맡긴 일은 [큰 작업 카드 흐름](../multi-task-card/flow.md#차례와-실행) |
| 3 읽기, 4 판단 | Hermes | [스펙의 요구사항](spec.md#요구사항) |
| 5 알림, 6 그대로 | 화면 | [스펙의 요구사항](spec.md#요구사항) |
| 7 고르기 | 사람 | 구매는 [대화로 하는 쇼핑 구매 흐름](../../connectors/purchase-flow/flow.md) |

## 멈춤과 실패

- 스스로 한 읽기가 실패하면 까닭을 알리지 않고 6 으로 간다. 부탁받은 일에 필요한 읽기의 실패는 알린다.
- 맡긴 하위 작업이 끊긴 연결을 읽어 연결 카드가 떠도, 맡은 에이전트가 필요 없다고 보고하면 카드를 닫고 멈추지 않는다([스펙](spec.md#결정) DECISION7).
- 사용자가 이런 말을 하지 말라고 했으면 달라지는 사실이 있어도 6 으로 간다.
- 알린 사실은 고르기와 결제를 막지 않는다. 막는 것은 사용자가 말한 구매 예산뿐이다([안전 경계](spec.md#안전-경계)).
