# 구글 시트를 연결하고 읽고 쓰는 흐름

사용자가 시트에 관한 일을 시킨 때부터 비서가 시트를 바꾸고 무엇을 바꿨는지 답할 때까지의 흐름이다.

대조: 2026-12-28

요구와 결정은 [스펙](spec.md)이 갖는다. 앞 그림이 지금 동작이고, 뒤 그림은 **확인 카드(14~18번)를 아직 구현하지 않았다.** 뒤 그림은 사용자가 2026-12-27 에 보고 승인했다.

마름모는 판단하는 쪽이다. 파랑은 서버 규칙, 주황은 모델, 회색은 사람이다. 네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 Hermes, 분홍은 플러그인과 구글 서버다. 회색 점선은 새로 만들 자리다. 두 그림의 파랑 마름모는 모두 Control Plane 이 정한다.

## 지금 흐름

읽기와 줄 추가만 된다. 카드 없이 넣고, 넣은 자리를 다시 읽어 알린다. 구글은 줄을 끼워 넣으므로 표 아래 값은 밀리고 옆 표는 중간이 벌어진다. 바로 아래에 합계 줄이 붙어 있으면 새 줄이 그 아래에 들어간다. 옆에 값이 있거나, 합계나 메모 줄이 붙어 있거나, 칸이 밀릴 자리면 먼저 묻는다.

사람이 없는 예약 작업은 그 예약에 정해 둔 시트에만 줄을 더한다. 물어야 할 자리이거나 결과를 모르면 묻는 대신 넣지 않고 할 일로 남긴다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 시트에 관한 일을 시킨다]:::web
  tool{시트 도구가 있는가}:::llm
  card[시트 연결 카드를 보인다]:::web
  connect{연결하는가}:::human
  other[다른 방법을 고르고 한계를 알린다]:::hermes
  can{읽기나 줄 추가인가}:::llm
  notyet[아직 할 수 없다고 답하고 링크를 준다]:::web
  address{어느 시트인지 아는가}:::llm
  find[드라이브가 연결됐으면 이름으로 찾는다]:::hermes
  need[주소를 부탁하거나, 여럿이면 어느 것인지 묻는다]:::web
  read[표 머리, 마지막 줄, 바로 아래, 옆 열을 읽는다]:::hermes
  beside{옆과 바로 아래가 비었고 첫 열이 맞는가}:::llm
  talk{어긋날 자리를 보고 대답한다}:::human
  allow{사람이 있거나 예약에 정한 시트이고, 수식이 없는가}:::rule
  refuse[거절하고 까닭을 알린다. 예약이면 할 일로 남기게 한다]:::cp
  google[구글 공식 서버가 줄을 더한다]:::plugin
  known{결과를 받았는가}:::rule
  check[다시 부르지 않고 시트를 읽는다. 없으면 다시 넣을지 묻고, 예약이면 할 일로 남긴다]:::hermes
  answer[다시 읽어 밀리거나 바뀐 칸을 보고, 시트 이름, 범위, 내용, 링크로 답한다]:::web

  ask --> tool
  tool -- "{플러그인 id}" --> card --> connect
  connect -- 예 --> can
  connect -- 아니오 --> other
  tool -- "{시트 도구 이름}" --> can
  can -- "{할 수 없는 일}" --> notyet
  can -- "{할 일}" --> address
  address -- "{찾을 이름}" --> find --> address
  address -- "{물음}" --> need --> address
  address -- "{스프레드시트 ID, 범위}" --> read --> beside
  beside -- "{어긋날 자리와 물음}" --> talk --> allow
  beside -- "{마지막 줄의 범위, 줄마다의 값}" --> allow
  allow -- 아니오 --> refuse
  allow -- 예 --> google --> known
  known -- 예 --> answer
  known -- 아니오 --> check

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

단추로 연결하는 과정과 토큰이 만료됐을 때의 과정은 [드라이브 흐름](../google-drive/flow.md#바꿀-흐름)의 1~5번, 9~13번과 같아 여기서는 한 칸으로 줄였다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 시트에 관한 일을 시킨다]:::web
  tool{2 시트 도구가 있는가}:::llm
  card[3 시트 연결 카드를 보인다]:::web
  connect{4 연결하는가}:::human
  other[5 다른 방법을 고르고 한계를 알린다]:::hermes
  which{6 어느 시트인지 아는가}:::llm
  drive[7 드라이브에서 찾거나 주소를 부탁한다]:::hermes
  read[8 구조와 바꿀 자리의 값을 읽는다]:::hermes
  scope{9 시킨 자리만 바꾸는가}:::llm
  talk{10 덮을 값을 보고 대답한다}:::human
  choose{11 부를 도구와 요청을 고른다}:::llm
  person{12 사람이 있거나 예약에 정한 시트의 줄 추가인가}:::rule
  todo[13 거절하고 할 일로 남기게 한다]:::cp
  kind{14 요청이 모두 묻지 않는 종류인가}:::future
  preview[15 바뀔 자리의 지금 값을 읽어 카드로 보인다]:::future
  approve{16 승인하는가}:::human
  same{17 카드에 보인 값이 그대로인가}:::future
  stop[18 바꾸지 않았다고 알린다]:::cp
  google[19 구글 공식 서버가 실행한다]:::plugin
  known{20 결과를 받았는가}:::rule
  check[21 다시 부르지 않고 시트를 읽어 확인한다]:::hermes
  answer[22 바꾼 범위, 앞 값과 새 값, 링크로 답한다]:::web

  ask --> tool
  tool -- "{플러그인 id}" --> card --> connect
  connect -- 예 --> which
  connect -- 아니오 --> other
  tool -- "{시트 도구 이름}" --> which
  which -- "{찾을 이름}" --> drive --> which
  which -- "{스프레드시트 ID, 범위}" --> read --> scope
  scope -- "{덮게 될 칸과 물음}" --> talk --> choose
  scope -- "{바꿀 범위와 값}" --> choose
  choose -- "{도구 이름, 인자}" --> person
  person -- 아니오 --> todo
  person -- 예 --> kind
  kind -- 예 --> google
  kind -- "지우기, 모르는 종류, 바깥에 닿는 종류" --> preview --> approve
  approve -- 거절, 만료 --> stop
  approve -- 승인 --> same
  same -- 아니오 --> stop
  same -- 예 --> google
  google --> known
  known -- 예 --> answer
  known -- 아니오 --> check --> answer

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 2~5 도구 고르기와 연결 | 모델, 화면 | [브라우저 대신 고르게 하기](design.md#브라우저-대신-고르게-하기) |
| 6, 7 시트 찾기 | 모델 | [시트를 찾는 길](design.md#시트를-찾는-길) |
| 8~10 먼저 읽기 | 모델, 사람 | [덮어쓰기](design.md#덮어쓰기) |
| 12, 13 사람이 없는 실행 | Control Plane | [보안](design.md#보안) |
| 14 요청 종류 판정 | Control Plane | [지우기를 알아보는 방법](design.md#지우기를-알아보는-방법) |
| 15~18 확인 카드 | Control Plane, 화면, 사람 | [확인 카드](design.md#확인-카드) |
| 20, 21 결과를 모를 때 | Control Plane, 모델 | [같은 줄을 두 번 넣지 않기](design.md#같은-줄을-두-번-넣지-않기) |

## 멈춤과 실패

- 카드를 기다리는 동안 시트는 바뀌지 않는다. 거절하거나 시간이 지나면 아무것도 지우지 않는다.
- 카드에 보일 값을 읽지 못하면 카드를 만들지 않고 실패로 끝낸다. 무엇을 지우는지 모르는 카드를 승인하게 하지 않는다.
- 정렬, 셀 합치기, 찾아 바꾸기, 잘라 붙이기는 카드 없이 한다. 비서가 먼저 읽어 둔 앞 값을 답에 적는다.
- 승인할 때 지울 자리의 값이나 시트 구조가 바뀌었으면 지우지 않는다. 비서가 다시 읽고 새 카드를 만든다.
- 승인한 지우기의 결과를 받지 못하면 "실행했는지 모름" 으로 남기고 서버가 다시 실행하지 않는다.
- 여러 요청을 담은 호출은 구글이 전부 하거나 전부 하지 않는다. 일부만 바뀐 상태로 남지 않는다.
- 구글이 되묻기를 보내면 지금 중계는 받지 못한다. 그 호출은 실패로 끝난다([되묻기](design.md#구글의-되묻기)).
