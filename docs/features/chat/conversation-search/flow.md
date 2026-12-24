# 지난 대화 찾기 흐름

사용자가 앞에서 나눈 이야기를 가리킨 때부터 비서가 자기 자료로 답할 수 있는지 보고, 지난 대화를 찾아 읽고, 날짜와 링크를 붙여 답할 때까지의 흐름이다.

대조: 2026-12-24 (main 80eecbf5)

아직 구현하지 않았다. 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md)가 갖는다.

## 지금

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 지난번에 얘기한 그 식당 어디였지]:::human
  input[2 지금 session 과 어제까지의 요약, 기억을 넣는다]:::cp
  know{3 가진 것으로 답할 수 있나}:::llm
  answer[4 답한다]:::web
  lost[5 모른다고 하거나 다시 설명해 달라고 한다]:::web
  scroll[6 사용자가 화면을 위로 올려 직접 찾는다]:::human

  ask --> input --> know
  know -- "있음: {답}" --> answer
  know -- "없음: {되묻는 글}" --> lost --> scroll

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

회색 점선이 새로 만드는 칸이다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 지난번에 얘기한 그 식당 어디였지]:::human
  input[2 지금 session 과 어제까지의 요약, 기억을 넣는다]:::cp
  know{3 가진 것으로 답할 수 있나}:::llm
  answer[4 답한다]:::web
  gate{5 요청자의 비서 대화나 예약 작업인가}:::rule
  refuse[거절한다. 대화를 읽지 않는다]:::future
  search[6 요청자의 대화만 최근 것부터 풀어 가며 찾는다]:::future
  pick{7 맞는 이야기가 있나}:::llm
  own{8 지금도 요청자의 지우지 않은 메시지인가}:::rule
  none[없는 번호와 같은 응답을 준다]:::future
  read[9 그 자리 앞뒤의 글을 자료로 돌려준다]:::future
  enough{10 하나로 정할 수 있나}:::llm
  cited[11 날짜와 링크를 붙여 답한다]:::future
  choose[12 후보를 셋까지 날짜와 함께 보이고 묻는다]:::future
  missing[13 어디까지 찾았는지 말하고 단서를 묻는다]:::future
  jump[14 링크를 누르면 그 메시지 자리로 간다]:::future

  ask --> input --> know
  know -- "있음: {답}" --> answer
  know -- "없음: {찾을 낱말, 기간}" --> gate
  gate -- 아니오 --> refuse
  gate -- 예 --> search --> pick
  pick -- "있음: {메시지 번호}" --> own
  pick -- "더 찾기: {바꾼 낱말, 기간, 이어 볼 자리}" --> gate
  pick -- "없음: {찾은 기간}" --> missing
  own -- 아니오 --> none --> pick
  own -- 예 --> read --> enough
  enough -- "하나: {답, 날짜, 링크}" --> cited --> jump
  enough -- "여럿: {후보, 날짜, 링크}" --> choose
  choose -- 고른다 --> cited
  missing -- 단서를 준다 --> know

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

파랑은 화면, 초록은 지금의 Control Plane, 남색은 서버 규칙, 주황은 모델의 판단, 회색 실선은 사람이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 1~4 가진 것으로 답하기 | Control Plane, Hermes | [기억 흐름의 범위와 조립](../../memory/memory/flow.md#범위와-조립) |
| 5 부를 수 있는 실행 | Control Plane | [설계의 권한 경계](design.md#권한-경계) |
| 6 찾기 | Control Plane | [설계의 찾기 도구](design.md#찾기-도구) |
| 8, 9 읽기 | Control Plane | [설계의 읽기 도구](design.md#읽기-도구) |
| 3, 7, 10 판단 | Hermes | [설계의 모델에 주는 안내](design.md#모델에-주는-안내) |
| 11, 14 링크 | Hermes, 화면 | [설계의 대화로 가는 링크](design.md#대화로-가는-링크) |

## 원래 일로 돌아오기

"지난번 그 식당 토요일로 예약해 줘" 처럼 찾기가 다른 일의 앞 단계이면, 11 에서 멈추지 않고 찾은 식당으로 예약을 이어 간다. 답에는 어느 대화의 식당인지 날짜와 링크를 함께 적는다.
옛 대화에서 승인한 적이 있어도 이번 예약과 결제의 승인은 새로 받는다. 후보가 여럿이면 예약을 시작하기 전에 12 에서 묻는다.

## 멈춤과 실패

- 남의 메시지, 없는 메시지, 지운 대화의 메시지는 같은 응답이다. 비서는 그런 글이 있다고 말하지 않는다.
- 새 구간을 보다가 시간 상한에 닿으면 실패로 끝내지 않고 그때까지 찾은 것과 이어 볼 자리를 준다. 비서는 "여기까지 찾아봤다" 고 말할 수 있다.
- 데이터베이스 오류가 나거나 요청 전체의 시한에 걸리면 없음이 아니라 다시 시도할 수 있는 실패로 돌려준다. 비서는 없다고 단정하지 않고, 같은 자리에서 다시 이어 볼 수 있다.
- 열쇠로 풀지 못한 메시지는 결과에서 빼고 그 수를 알려 준다.
- 찾기 횟수의 상한에 닿으면 그때까지 찾은 것으로 답하거나 단서를 묻는다.
