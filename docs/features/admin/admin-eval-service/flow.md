# 평가 한 번이 지나는 길과 단계마다 바뀌는 자리

관리자가 막힌 곳을 보고, 문항을 고치고, 평가를 돌려 결과를 읽기까지의 길이다. 지금 흐름과 바꿀 흐름을 함께 둔다.

대조: 2026-12-27 (main abbe609d4)

1단계와, 2단계 가운데 평가 결과를 평가 DB 에 저장하는 것과 문항을 평가 DB 에서 읽는 것까지 구현했다. 로컬 결과를 받아 화면에 "로컬" 로 표시하고, 막힌 곳의 합계에 함께 셀지 고르는 것까지 있다. 로컬 결과를 보내는 스크립트는 다음 PR 이 만든다. 문항을 고치는 API 가 있고, 그 화면은 아직 구현하지 않았다. 3단계에서는 비서가 다시 떠도 고정한 모델과 비울 것을 잃지 않게 하는 것까지 구현했다. 요구는 [스펙](spec.md), 계약과 PR 나눔은 [설계](design.md) 가 갖는다.

색은 층이다. 파랑은 화면, 초록은 비서 서버, 노랑은 Hermes 와 그 안의 모델, 회색 점선은 아직 만들지 않은 것이다. 마름모는 판단하는 자리이고 보라는 서버 규칙, 주황은 모델, 회색 실선은 사람이다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  start[1 관리자가 묶음과 모델을 골라 시작한다]:::web
  slot{2 실행 슬롯이 비었는가}:::rule
  open[3 평가 사용자의 새 대화를 연다]:::cp
  turn[4 차례를 보내고 카드를 누른다]:::cp
  answer[5 비서가 답하고 도구를 쓴다]:::hermes
  rules{6 답과 도구가 기대에 맞는가}:::rule
  meaning{7 답의 뜻이 기대와 같은가}:::llm
  clean[8 만든 것을 지운다]:::cp
  save[9 문항 결과를 적는다]:::cp
  list[10 실행마다 통과 수를 본다]:::web
  dig{11 어디가 계속 막히는가}:::human

  start --> slot
  slot -- "다른 실행이 쥠" --> start
  slot -- 비었음 --> open --> turn <--> answer
  turn -- "모든 차례를 마침" --> rules
  turn -- "시간 초과, 실행 실패" --> clean
  rules -- 미달 --> clean
  rules -- "맞음 {답, 기대한 뜻}" --> meaning
  meaning -- "{조건마다 근거, 맞음 여부}" --> clean
  clean --> save --> list --> dig
  dig -- "실행을 하나씩 열어 비교한다" --> list

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1~2 시작과 슬롯 | 화면, Control Plane | [시나리오 검증](../scenario-checks/README.md), [에이전트 품질](../agent-quality/README.md) |
| 3~5 문항 한 번 | Control Plane, Hermes | [에이전트 품질](../agent-quality/flow.md), [평가 문항이 화면 단추를 누르기](../eval-screen-actions/README.md) |
| 6~7 판정 | Control Plane, 모델 | [에이전트 품질](../agent-quality/flow.md) |
| 8~9 비우기와 저장 | Control Plane | [에이전트 품질](../agent-quality/flow.md) |
| 10~11 읽기 | 화면, 사람 | [에이전트 품질](../agent-quality/README.md) |

## 1단계 뒤 막힌 곳을 보는 흐름

평가를 돌리는 길은 그대로다. 차례를 시작하고 끝낼 때 자리를 적고, 화면이 그 기록을 모아 먼저 보인다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  trace[1 차례마다 시작과 끝, 하던 일을 적는다]:::cp
  sum[2 고른 기간의 결과를 모아 센다]:::cp
  cause{3 까닭 코드는 어느 쪽인가}:::rule
  stuck[4 계속 막히는 문항이 맨 위에 보인다]:::web
  pick{5 관리자가 무엇을 볼지 고른다}:::human
  run[6 실행 하나. 지난번과의 차이]:::web
  question[7 문항 하나. 멈춘 차례와 기대]:::web
  conv[8 남은 실패 대화와 실행 나무]:::web

  trace --> sum --> cause
  cause -- "비서의 답, 평가 환경, 시간 초과, 확인 필요" --> stuck
  stuck --> pick
  pick -- 실행 --> run --> question
  pick -- 문항 --> question
  question -- "대화가 남아 있음" --> conv
  question -- "통과했거나 보관 기간이 지남" --> pick

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 규칙 |
| --- | --- | --- |
| 1 차례 적기 | Control Plane | [새로 저장할 값](design.md#새로-저장할-값) |
| 2~3 모으기와 나누기 | Control Plane | [읽기 API](design.md#읽기-api), [까닭을 나누는 표](design.md#까닭을-나누는-표) |
| 4~8 보기 | 화면 | [1단계 화면과 읽기 API](design.md#1단계-화면과-읽기-api) |

## 2단계 뒤 문항이 바뀌는 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  edit[1 관리자가 화면에서 문항을 고친다]:::future
  pr[2 개발 PR 이 문항과 rev 를 고친다]:::human
  check{3 서버가 아는 문항의 모양인가}:::rule
  same{4 읽은 뒤 다른 사람이 저장했는가}:::rule
  newer{5 파일의 rev 가 반영한 것보다 큰가}:::rule
  touched{6 화면에서 따로 고쳤는가}:::rule
  version[7 새 버전으로 저장한다]:::cp
  wait[8 PR 의 글을 기다리게 둔다]:::cp
  choose{9 어느 글을 쓸지 고른다}:::human
  next[10 다음 평가가 새 버전으로 돈다]:::cp

  edit --> check
  check -- "틀림 {칸, 까닭}" --> edit
  check -- 맞음 --> same
  same -- "예. 차이를 보인다" --> edit
  same -- 아니오 --> version
  pr -- "배포" --> newer
  newer -- "아니오. 앞 이미지도 여기다" --> next
  newer -- 예 --> touched
  touched -- 아니오 --> version
  touched -- 예 --> wait --> choose
  choose -- "PR 의 글" --> version
  choose -- "화면의 글" --> next
  version --> next

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 규칙 |
| --- | --- | --- |
| 1, 3, 4 화면에서 고치기 | 화면, 평가 DB 를 쓰는 서버 | [저장할 때 확인하는 것](design.md#저장할-때-확인하는-것) |
| 2, 5, 6, 8, 9 PR 로 고치기 | CI, 평가 DB 를 쓰는 서버, 사람 | [개발 PR 의 문항이 들어가는 길](design.md#개발-pr-의-문항이-들어가는-길) |
| 7, 10 버전과 다음 평가 | 평가 DB 를 쓰는 서버 | [평가 DB](design.md#평가-db) |

파일의 글이 들어가는 길(2, 5~8, 10)까지 구현했다. 화면에서 고치기(1, 3, 4)와 기다리는 글을 고르기(9)는 API 만 있고 화면은 아직 없다.

## 3단계 뒤 평가 한 번의 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  start[1 관리자나 배포 파이프라인이 시작한다]:::web
  slot{2 실행 슬롯이 비었는가}:::rule
  ask[3 평가 서버가 문항의 자리를 연다]:::future
  guard{4 평가 전용 사용자의 자리인가}:::rule
  turn[5 비서가 차례를 보내고 카드를 누른다]:::cp
  spend{6 구매나 금융 카드인가}:::rule
  answer[7 비서가 답하고 도구를 쓴다]:::hermes
  observe[8 비서가 한 일을 평가 서버에 준다]:::future
  judge{9 기대에 맞는가}:::rule
  meaning{10 답의 뜻이 기대와 같은가}:::llm
  drop[11 자리를 지우고 만든 것을 비운다]:::cp
  save[12 평가 DB 에 결과를 적는다]:::future
  lost[13 5분 동안 부름이 없으면 비서가 스스로 비운다]:::future

  start --> slot
  slot -- "다른 실행이 쥠" --> start
  slot -- 비었음 --> ask
  ask -- "{requestKey, 모델, 준비}" --> guard
  guard -- "아니오. 404" --> save
  guard -- 예 --> turn <--> answer
  turn --> spend
  spend -- "예. 403" --> observe
  spend -- 아니오 --> observe
  observe -- "{답, 도구, 카드, 실행}" --> judge
  judge -- 미달 --> drop
  judge -- "맞음 {답, 기대한 뜻}" --> meaning
  meaning -- "{조건마다 근거, 맞음 여부}" --> drop
  drop --> save
  turn -. "평가 서버가 멈춤" .-> lost
  lost -. "다시 뜨면 끊김으로 적는다" .-> save

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
```

| 단계 | 맡는 층 | 규칙 |
| --- | --- | --- |
| 1~3 시작 | 화면, 평가 서버 | [평가 서버](design.md#평가-서버) |
| 4, 6 막는 자리 | 비서 서버 | [부르는 쪽과 다룰 수 있는 대화](design.md#부르는-쪽과-다룰-수-있는-대화) |
| 5, 7, 8 차례와 관측 | 비서 서버, Hermes | [평가용 주소](design.md#평가용-주소) |
| 9, 10, 12 판정과 저장 | 평가 서버. 뜻 판정의 모델 호출은 비서가 대신 한다 | [평가용 주소](design.md#평가용-주소), [평가 DB](design.md#평가-db) |
| 11, 13 비우기 | 비서 서버 | [자리의 저장과 끊김](design.md#자리의-저장과-끊김) |

이 그림은 묶음 평가다. 시나리오와 배포 뒤 확인은 비서가 끝까지 돌리고 판정하며, 평가 서버는 시작하고 결과를 받아 적는다. 배포 뒤 확인은 슬롯을 쥐지 않는다. 규칙은 [시나리오와 배포 뒤 확인](design.md#시나리오와-배포-뒤-확인) 이 갖는다.

이 맥에서 돌린 평가는 로컬 비서로 같은 길을 지난 뒤, 끝난 결과만 운영의 평가 DB 로 올린다. 규칙은 [로컬 결과 모으기](design.md#로컬-결과-모으기) 가 갖는다.

## 4단계 뒤 어드민의 길

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  login[1 관리자가 어드민에 Google 로 로그인한다]:::future
  role{2 비서에 등록된 관리자인가}:::rule
  deny[3 들어갈 수 없다고 알린다]:::future
  what{4 무엇을 하는가}:::human
  setting[5 비서 서버가 설정을 저장한다]:::cp
  quality[6 평가 서버가 문항과 결과를 읽고 쓴다]:::future

  login --> role
  role -- 아니오 --> deny
  role -- 예 --> what
  what -- "모델, 지침, 사용자" --> setting
  what -- "평가" --> quality

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 규칙 |
| --- | --- | --- |
| 1~3 로그인 | 어드민 웹, 비서 서버 | [4단계 어드민 웹 이동](design.md#4단계-어드민-웹-이동) |
| 5 설정 | 비서 서버 | 설정마다의 기능 문서. [관리자 영역](../admin-area/README.md) 에서 찾는다 |
| 6 평가 | 평가 서버 | [평가 DB](design.md#평가-db) |

## 멈춤과 실패

- 막힌 곳을 세지 못하면 그 칸만 다시 시도를 보인다. 평가 시작과 실행 기록은 그대로 쓴다.
- 평가 DB 에 접속하지 못해도 비서의 대화와 설정은 된다.
- 평가 서버가 도중에 멈추면 비서가 스스로 비우고, 실행은 "중간에 끊김" 으로 남는다. 이어서 돌리지 않는다.
- 자세한 경우는 [설계의 실패와 일관성](design.md#실패와-일관성) 이 갖는다.
