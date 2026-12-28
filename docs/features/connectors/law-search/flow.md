# 법령을 찾아 출처를 붙여 답하는 흐름

사용자가 법이 걸린 일을 물은 때부터 출처가 붙은 답을 받을 때까지의 흐름이다.

대조: 2026-12-28

요구는 [스펙](spec.md)이 갖는다. 마름모는 판단하는 쪽이다. 파랑은 서버 규칙, 주황은 모델, 회색은 사람이다. 네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 Hermes, 분홍은 법제처 서버다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 법이 걸린 일을 묻는다]:::web
  tool{법령 도구가 있는가}:::llm
  card[연결 카드나 연결 화면에 연결하기를 보인다]:::web
  connect{누르는가}:::human
  other[연결하지 않고 답하고 한계를 알린다]:::hermes
  list{서버가 도구 목록을 주는가}:::rule
  fail[연결 실패로 보이고 다시 누르게 한다]:::web
  search[사람을 알 수 있는 말을 빼고 법령을 찾는다]:::hermes
  open{선언한 읽기 도구인가}:::rule
  refuse[거절하고 까닭을 알린다]:::cp
  law[법제처가 조문, 별표, 판례를 준다]:::plugin
  enough{답할 만큼 읽었는가}:::llm
  verify[인용을 대조한다]:::hermes
  answer[조문마다 시행일과 링크를 붙여 답한다]:::web

  ask --> tool
  tool -- "{플러그인 id}" --> card --> connect
  connect -- 아니오 --> other
  connect -- 예 --> list
  list -- 아니오 --> fail --> connect
  list -- 예 --> search
  tool -- "{법령 도구 이름}" --> search
  search --> open
  open -- 아니오 --> refuse
  open -- 예 --> law --> enough
  enough -- "{더 볼 법령, 조문, 별표, 판례}" --> search
  enough -- "{인용할 조문과 판례}" --> verify --> answer

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

- 인용 대조도 `verify_citations` 도구 호출이라 같은 서버 규칙을 거친다.
- 서버가 답하지 않으면 비서는 찾지 못했다고 알리고 조문을 지어내지 않는다. 연결된 뒤에 "연결 다시 확인" 이 실패하면 연결이 확인 대기로 바뀐다.
