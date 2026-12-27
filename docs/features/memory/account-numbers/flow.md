# 저장한 계좌 흐름

계좌번호를 말한 때부터 저장하고, 다음 일에서 그 계좌를 골라 화면의 칸에 넣을 때까지의 흐름이다.

대조: 2026-12-26 (main d82c58047)

요구와 결정은 [스펙](spec.md) 이 갖는다. 앞 그림이 지금 동작이고, 뒤의 두 그림은 사용자가 2026-12-27 에 정한 대로 바꿀 흐름이다. 저장과 API(설계의 PR1), 설정의 「내 프로필」 에서 계좌를 보고 더하고 고치고 지우는 카드(PR2), 바로 저장과 이름표 고치기 도구(PR3a-1), 번호 넣기, 바꾸기, 지우기, 보기 카드의 도구와 서버 쪽(PR3a-2), 그 카드와 저장한 줄의 화면(PR3b-1), 말만 한 번호를 저장할지 묻는 카드의 서버 쪽(PR3a-3)을 구현했다. 저장할지 묻는 카드의 화면은 PR3b-2 가 만든다. 그림은 대화에서 시작하는 흐름이다. 도구를 아직 비서에게 주지 않아 대화의 지금 동작은 앞 그림 그대로다.

마름모는 판단하는 쪽이다. 파랑 마름모는 서버 규칙, 주황 마름모는 모델, 회색 마름모는 사람이다.
네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 비서다. 점선 네모는 새로 만들 자리다.
빨간 선은 서버 규칙이 모델 판단을 덮어쓰는 자리다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  say[사용자가 계좌번호를 말하고 기억해 달라고 한다]:::web
  want{기억할 것인가}:::llm
  refuse[기억하지 않는다고 답한다]:::hermes
  shape{계좌번호 모양이 들어 있는가}:::rule
  reject[저장을 거절한다]:::cp
  save[기억에 저장한다]:::cp
  next[다음에 계좌가 필요한 일을 부탁한다]:::web
  again{사람이 번호를 다시 말한다}:::human
  type[비서가 받은 번호를 화면의 칸에 적는다]:::hermes

  say --> want
  want -- "{계좌번호라 남기지 않음}" --> refuse
  want -- "{제목, 본문, 요약}" --> shape
  shape -- 예 --> reject --> refuse
  shape -- "아니오(모양을 놓침)" --> save
  refuse --> next --> again
  again -- "메시지에 적은 번호 전체" --> type

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 3 stroke:#dc2626,stroke-width:3px
```

| 단계 | 맡는 층 | 지금 코드 |
| --- | --- | --- |
| 기억할지 정하기 | 비서 | `InstructionCatalog.MEMORY` 의 글과 `memory_remember` 의 설명이 계좌번호를 남기지 말라고 한다 |
| 번호 모양 보기 | Control Plane | `MemorySecrets.present`. 거절 글은 `McpToolService.SECRET_REFUSED` 다 |
| 칸에 적기 | 비서, 브라우저 서비스 | `browser_page_act` 의 `type`. 번호가 도구 인자에 들어간다 |

## 바꿀 흐름

### 저장하고 고치기

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  say[사용자가 계좌 이야기를 한다]:::web
  what{사용자가 무엇을 부탁했는가}:::llm
  tail{이번 메시지에서 그 네 자리로 끝나는 번호를 하나로 정했는가}:::rule
  said{말만 한 번호를 하나로 정했는가}:::rule
  known{이미 저장했거나 저장하지 않기로 한 번호인가}:::rule
  blank[번호를 넣는 카드를 띄운다]:::future
  offer[부탁한 일이 끝나면 저장할지 묻는 카드를 보인다]:::future
  input{사람이 카드에 번호를 넣는다}:::human
  yes{사람이 저장을 고른다}:::human
  store[번호를 암호화해 저장한다]:::future
  line[저장한 줄을 보인다: 번호 보기, 고치기, 지우기]:::future
  edit[이름표를 바로 고친다]:::future
  confirm{사람이 번호 바꾸기나 지우기를 확인한다}:::human
  apply[번호를 바꾸거나 계좌를 지운다]:::future
  keep[저장한 계좌를 그대로 둔다]:::cp

  say --> what
  what -- "{저장, 뒤 네 자리, 은행, 예금주, 주인, 별명}" --> tail
  what -- "{저장, 은행, 예금주, 주인, 별명}, 번호 없음" --> blank
  what -- "{물어보기, 뒤 네 자리, 은행}, 말만 한 번호" --> said
  what -- "{계좌, 바꿀 이름표}" --> edit --> line
  what -- "{계좌, 지우기 또는 새 번호의 뒤 네 자리}" --> confirm
  tail -- 예 --> store --> line
  tail -- 아니오 --> blank --> input
  input -- 저장 --> store
  input -- 닫기 --> keep
  known -- 예 --> keep
  known -- 아니오 --> offer --> yes
  yes -- 예 --> store
  yes -- 아니오 --> keep
  confirm -- 확인 --> apply --> line
  confirm -- 취소 --> keep
  said -- 예 --> known
  said -- 아니오 --> keep

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 9,13 stroke:#dc2626,stroke-width:3px
```

### 골라서 쓰기

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  task[사용자가 계좌가 필요한 일을 부탁한다]:::web
  list[저장한 계좌를 뒤 네 자리까지 읽는다]:::future
  which{어느 계좌인가}:::llm
  pick{사람이 계좌를 고른다}:::human
  use{번호를 어디에 쓰는가}:::llm
  show[번호 보기 카드를 띄운다]:::future
  look{사람이 번호 보기를 누른다}:::human
  reveal[화면이 서버에서 번호를 받아 보인다]:::future
  first{이 계좌를 이 사이트에 넣기로 허락한 적이 있는가}:::rule
  allow{사람이 이 사이트에 넣기를 허락한다}:::human
  fill[서버가 번호를 칸에 넣고 한 줄로 알린다]:::future
  resume[비서가 번호를 가린 화면을 읽고 하던 일을 잇는다]:::hermes
  hand[번호 없이 이어 가거나 화면을 사람에게 넘긴다]:::hermes
  remit[송금 화면을 사람에게 넘긴다]:::web

  task --> list --> which
  which -- "{계좌}" --> use
  which -- "{후보의 별명과 뒤 네 자리}" --> pick --> use
  which -- "{맞는 계좌 없음}" --> hand
  use -- "{계좌}, 사용자에게 보이기" --> show --> look --> reveal
  use -- "{계좌, 칸 번호}" --> first
  use -- "{송금, 안내}" --> remit
  first -- 예 --> fill
  first -- "아니오 {사이트, 계좌, 뒤 네 자리}" --> allow
  allow -- 허락 --> fill
  allow -- 거절 --> hand
  fill --> resume

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 12 stroke:#dc2626,stroke-width:3px
```

| 단계 | 맡는 층 | 요구 |
| --- | --- | --- |
| 저장, 고치기, 지우기 가운데 고르기 | 비서 | [REQ3](spec.md#요구사항과-인수-조건), REQ5, REQ6 |
| 이번 메시지에서 번호 꺼내기 | Control Plane | REQ3, REQ4, REQ11 |
| 카드에 번호 넣기, 저장과 지우기 확인 | 화면, 사람 | REQ4, REQ5, REQ6 |
| 암호화해 저장하기 | Control Plane | REQ1, REQ2 |
| 저장한 계좌 고르기 | 비서, 사람 | REQ7, REQ10 |
| 번호 다시 보기 | 화면, Control Plane | REQ8 |
| 처음 쓰는 사이트의 허락 | Control Plane, 사람 | REQ9, REQ11 |
| 칸에 넣고 가리기 | Control Plane, 브라우저 서비스 | REQ9, REQ12 |
| 송금 화면 넘기기 | 지금 규칙 그대로 | REQ14 |

## 멈춤과 실패

- 카드를 닫거나 답하지 않으면 저장도, 고치기도, 지우기도, 넣기도 하지 않는다. 저장할지 묻는 카드는 새 대화에서도 그 번호로 다시 띄우지 않는다. 부탁한 일이 실패하거나 사용자가 멈춰도, 서버가 다시 떠도 일이 끝난 뒤 카드를 보인다.
- 허락 카드를 기다리는 동안 일은 멈추고, 허락하면 비서가 화면을 다시 읽고 이어 간다. 그 사이 계좌를 지웠으면 넣지 않는다.
- 암호화를 쓸 수 없거나 저장한 값을 풀지 못하면 저장하지 못했거나 꺼내지 못했다고 알린다. 저장했다고 말하지 않는다.
- 번호 칸이 여럿으로 나뉘었거나 넣을 수 없는 화면이면 넣지 않고 사람에게 넘긴다. 사람은 "번호 보기" 카드로 번호를 볼 수 있다.
- 사람이 없는 실행은 저장한 계좌를 읽지도 넣지도 않고, 계좌가 필요했다는 것을 할 일로 남긴다.
