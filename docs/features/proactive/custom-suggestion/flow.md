# 맞춤 제안 카드 흐름

하루 한 번 비서가 맡길 만한 일을 골라 "추천" 탭에 카드로 보이고, 사용자가 시작하거나 숨기거나 "이런 건 빼 줘" 라고 말한 것이 다음 날 제안에 닿을 때까지의 흐름이다.

대조: 2026-12-24 (main 80eecbf5)

요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다. 고르는 재료와 지시(PR 1)를 아직 구현하지 않아 지금 흐름과 바꿀 흐름을 나란히 둔다. 그 PR 이 지금 흐름을 지우고 그림 하나로 합친다. 본 기록과 "이런 건 빼 줘" 단추(PR 2, 3)는 구현해 바꿀 흐름의 실선 칸이다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  morning[1 새벽 작업이나 추천 탭이 그날 제안을 연다]:::cp
  count{2 최근 30일 부탁이 3개 이상이고 예약 자리가 있나}:::rule
  with[지난 부탁과 예약 작업을 입력에 넣는다]:::cp
  without[지난 부탁 없이 연다]:::cp
  pick{3 읽은 근거에서 맡길 일이 있나}:::llm
  none[그날은 제안이 없다]:::web
  closed{4 숨기거나 시작한 근거인가}:::rule
  drop[그 카드를 뺀다]:::cp
  cards[5 추천 탭에 카드를 보인다]:::web
  act{6 무엇을 누르나}:::human
  start[기본 대화에서 시작한다]:::web
  hide[그 근거의 카드를 숨긴다]:::cp

  morning --> count
  count -- 예 --> with --> pick
  count -- 아니오 --> without --> pick
  pick -- "없음: {빈 목록}" --> none
  pick -- "있음: {제목, 근거, 할 일, 단계}" --> closed
  closed -- 예 --> drop
  closed -- 아니오 --> cards --> act
  act -- 시작하기 --> start
  act -- 숨기기 --> hide

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 7 stroke:#dc2626,stroke-width:2px
```

지금은 부탁이 적은 사용자의 지난 대화가 통째로 빠지고, 개인 근거가 없는 날은 제안이 없다. 지금 도는 일은 사람을 기다리며 멈춘 것만 알려 준다.
빨간 선은 서버가 사용자의 숨김을 지키려고 모델이 고른 카드를 빼는 자리다.

## 바꿀 흐름

회색 점선이 새로 만들거나 고칠 칸이다. 모델의 판단(주황)은 점선이 아니어도 지시가 바뀐다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  morning[1 새벽 작업이나 추천 탭이 그날 제안을 연다]:::cp
  gather[2 기억, 본인의 지난 대화, 지금 하는 일, 지난 제안과 본 기록을 넣는다]:::future
  enough{3 참고할 개인 내용이 충분한가}:::llm
  personal[4 기억과 대화에서 맡길 일을 찾는다. 하는 일에서는 따로 맡길 다음 일만 찾는다]:::future
  public[5 날짜와 공개 정보에서 일반 제안을 찾는다]:::future
  fit{6 빼 달라고 한 말에 걸리거나 이미 맡긴 일인가}:::llm
  out[내지 않는다]:::future
  closed{7 숨기거나 시작한 근거인가}:::rule
  drop[그 카드를 뺀다]:::cp
  cards[8 추천 탭에 카드를 보인다]:::web
  seen[9 화면에 보인 카드의 번호와 시각을 남긴다]:::cp
  act{10 무엇을 하나}:::human
  start[기본 대화에서 시작한다]:::web
  hide[그 근거의 카드를 숨긴다]:::cp
  say[11 카드를 숨기고 이런 건 빼 줘 를 기본 대화로 보낸다]:::web
  mean{12 무엇을 언제까지 빼 달라는 말인가}:::llm
  keep[13 사용자의 말과 알아들은 뜻을 기억에 남기고 답한다]:::future

  morning --> gather --> enough
  enough -- "충분: {개인 근거}" --> personal --> fit
  enough -- "적음: {날짜, 공개 출처}" --> public --> fit
  fit -- "예: 결과에 넣지 않음" --> out
  fit -- "아니오: {제목, 근거, 할 일, 단계}" --> closed
  closed -- 예 --> drop
  closed -- 아니오 --> cards --> seen
  cards --> act
  act -- 시작하기 --> start
  act -- 숨기기 --> hide
  act -- 이런 건 빼 줘 --> say --> mean
  mean -- "{기억에 남길 글}" --> keep
  seen -. 다음 날 .-> gather
  start -. 다음 날 .-> gather
  keep -. 다음 날 .-> gather

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 8 stroke:#dc2626,stroke-width:2px
```

3과 6은 제안 실행 하나 안에서 모델이 하는 판단이다. 서버는 부탁 수나 기억 수를 세어 3을 정하지 않고, 6의 까닭을 받거나 다시 견주지 않는다.

## 단계

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1 그날 제안 열기 | Control Plane | [맡길 일 목록의 비서의 제안](../../agent/task-catalog/flow.md#비서의-제안) |
| 2 재료 모으기 | Control Plane | [설계의 입력](design.md#입력) |
| 3~6 고르기 | 모델 | [설계의 지시](design.md#지시) |
| 7 숨김 지키기 | Control Plane | [설계의 숨기기와 빼 줘](design.md#숨기기와-빼-줘) |
| 8, 10 카드와 상세 창 | 화면 | [맡길 일 목록의 상세 창](../../agent/task-catalog/flow.md#상세-창) |
| 9 본 기록 | 화면, Control Plane | [설계의 본 기록](design.md#본-기록) |
| 11~13 빼 줘 | 화면, 모델 | [설계의 숨기기와 빼 줘](design.md#숨기기와-빼-줘) |

## 멈춤, 이어 가기, 실패

- 재료 하나를 읽지 못하면 "읽지 못함" 으로 알리고 연다. 빈 것과 구분해야 이미 맡긴 일을 다시 내지 않는다.
- 공개 정보도 읽지 못하면 날짜만으로 고른다. 그래도 낼 것이 없으면 그날은 제안이 없다.
- 본 기록을 남기지 못해도 카드와 단추는 그대로 쓴다.
- 빼 달라는 말은 대화에서 되돌린다. "다시 보여 줘" 라고 하면 비서가 그 기억을 고친다.
