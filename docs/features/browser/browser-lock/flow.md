# 브라우저 잠금의 흐름

비서 일이 "내 브라우저" 를 쓰려고 차례를 청한 때부터, 사람이 가져가고 돌려준 뒤 멈춘 일이 이어 갈 때까지의 흐름이다.
PR1(서버와 도구 안내)과 PR2(화면과 그 API)의 동작이다. 스펙의 탭 부분(일 하나에 탭 하나, 일이 끝나면 탭 닫기, 열어 둔 탭 카드)은 빠졌고 브라우저 화면 하나 스펙이 대신한다.

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md), 결정의 근거는 [ADR-20261208 / browser-owner](../../../adr/ADR-20261208-browser-owner.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[비서 일이나 승인한 실행이 브라우저를 쓰려고 차례를 청한다]:::hermes
  human{사람 차지인가. 가져오기나 열린 넘기기 카드}:::cp
  seat[쥐던 일은 맡아 둔 자리로 옮기고 새 일은 줄에서 기다린다]:::cp
  taken[가져간 일은 TAKEN 으로 멈추고 HUMAN_BROWSER 카드를 적는다]:::web
  order{줄의 차례인가. 맡아 둔 자리, 승인, 기다리는 일 순서}:::cp
  wait[browser_turn_wait 로 기다리고 하위 작업은 브라우저 대기로 멈춘다]:::hermes
  giveup[10분이 지나거나 실행 한도가 1분 남으면 포기한다]:::hermes
  use[차례를 쥔 동안 브라우저를 쓰고 일이 끝나면 놓는다]:::cp
  back[사람이 돌려주면 카드를 닫고 멈춘 일이 이어 간다]:::cp

  ask --> human
  human -- 예 --> seat
  seat --> taken
  seat --> back --> order
  human -- 아니오 --> order
  order -- 아니오 --> wait --> order
  wait --> giveup
  order -- 예 --> use

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

색은 층이다. 파랑은 화면과 카드, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 주인 판정과 사람 차지 | Control Plane | 설계의 "주인 판정" |
| 차례 줄과 맡아 둔 자리 | Control Plane | 설계의 "차례 줄의 바뀜" |
| 가져오기와 돌려주기 | Control Plane, 카드 | 설계의 "가져오기와 멈춤", "돌려주기와 이어 가기" |
| 승인한 실행의 줄 서기 | Control Plane | 설계의 "승인한 실행의 줄 서기" |
| 기다림과 포기 | Control Plane, Hermes | 설계의 "기다림과 포기" |
| 띠와 보기 전용, 기다림 글과 단추 | 화면 | 설계의 "PR2 화면과 API" |

## 주인과 입력

- 주인은 비서, 승인한 실행, 사람, 없음 가운데 하나다(`BrowserOwnership`). 사람 차지는 "직접 할게요" 의 가져오기와, 이번 켜기 뒤에 열린 브라우저 넘기기 카드다. 로그인 카드는 카드를 띄운 때나 마지막 카드 요청부터 10분 안만 사람 차지다.
- 사람이 쥐지 않으면(비서, 승인한 실행, 아무도 쓰지 않음) 사람의 원격 입력과 시작 주소는 브라우저에 들어가지 않는다. 사람이 쥔 동안 비서의 중계와 도구는 거절된다.
- 화면 위 띠가 주인과 그 일의 이름을 보인다(화면 사건 `owner`, `GET /api/v1/browser` 의 `owner`). 부탁받은 차례와 가져온 차례를 나눠 보이고, 부탁받은 차례의 "다 했어요" 는 `POST /api/v1/handoffs/{handoffId}/finish` 로 띠에 보이는 카드 하나만 마친다. 띠의 글과 단추는 [사용자 브라우저 흐름](../user-browser/flow.md) 의 "로그인 화면" 이 갖는다. 대화의 넘기기 화면과 답 안 브라우저 카드의 보기 화면에는 화면 위 띠가 없고, 같은 글과 단추를 아래 얇은 줄에 보인다(같은 문서의 "대화 위 화면").
- 가져오기는 화면을 닫아도 풀리지 않는다. 10분 풀림은 없어졌고 돌려주기나 브라우저 끄기로만 풀린다.

## 차례 줄

- 사람 차지 동안 줄은 차례를 주지 않는다. 쥐던 일은 맡아 둔 자리로 가고, 사람 차지가 끝나면 맡아 둔 자리, 기다리는 승인, 기다리는 비서 일 순서로 받는다.
- 맡아 둔 자리는 같은 하위 작업이나 같은 대화의 새 turn 이 받는다. 사람 차지가 끝난 뒤 3분(`resume-hold`) 안에 받지 않으면 놓는다.
- 차례 청하기의 거절 사유는 `HUMAN`(사람이 쓰는 중, 기다린다), `TAKEN`(가져갔다, 짧게 끝낸다), `HANDED`(넘긴 카드가 열려 있다), `OTHER`(다른 일이 쓴다), `GAVE_UP`(포기했다) 이다.

## 돌려주기와 이어 가기

- "돌려주기" 는 서버가 이어 갈 일을 고른다. 맡아 둔 자리를 "돌려주는 중" 으로 표시한 뒤 그 일의 카드를 닫는다.
- 카드의 답이 이어 가기면 서버가 카드의 글을 그 대화의 대기 메시지로 넣는다. 읽기 전용 대화는 이어 가는 turn 으로 넣는다. 웹은 돌려준 뒤 글을 보내지 않는다.
- 돌려주기 단추는 화면 위 띠(대화의 넘기기 화면과 보기 화면은 아래 얇은 줄), 사람이 쥔 동안 기다리는 답의 작업 과정(`browser_turn_wait` 줄의 `detailKind` 가 `browser_human`), 하위 작업 줄(`progress.browserWait.reason` 이 `HUMAN`), 멈춘 일의 카드("다 했어요" 대신 "돌려주기")에 있다.

## 승인한 실행과 포기

- 승인 단추, 원고 저장, 화면 조작 카드, 상품 카드의 결제, 다시 로그인 뒤 주문서 채우기, 결제 확인 읽기는 브라우저를 쓰기 전에 승인 열쇠로 줄에 선다. 차례가 아니면 줄 그대로 기다리고 승인 단추의 응답과 승인 줄 목록에 `browserQueue: {state: QUEUED, ahead}` 가 붙는다. 카드는 "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요" 를 보이고, 포기하면(`GAVE_UP`) "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요" 와 승인 단추를 보인다. 차례가 오면 새 스레드에서 한 번 실행한다. 원고 저장은 승인 없이 시작하고, 저장 worker 가 저장을 마칠 때까지(최대 15분) 차례를 쥔다.
- 기다림 상한은 10분(`give-up-after`)이다. 대화의 답은 실행 한도가 1분 아래로 남으면 먼저 포기한다. 하위 작업은 브라우저 대기가 된 때부터 세고, 포기한 줄은 카드에서 시간 지남(`timedOut: "BROWSER"`)이다.

브라우저를 썼던 일이 승인이나 질문에서 멈추면 화면을 붙잡는다. 뒤에 선 일은 확인을 5분까지 기다린다. 붙잡힌 지 30분이 지나고 기다리는 일이 있으며 사람이 원격 화면을 보고 있지 않으면 화면을 넘긴다. [브라우저 화면 하나 흐름](../browser-single-screen/flow.md)

## 쥔 일을 알리고 오래 기다리는 일은 놓기(아직 구현하지 않음)

대조: 2026-12-26 (main 7e76303bc)

사용자 요청(2026-12-26)으로 바꿀 흐름이다. 요구는 [스펙](spec.md) 의 "고침 2026-12-26", 구조는 [설계](design.md) 의 "쥔 일을 알리고 오래 기다리는 일은 놓기" 가 갖는다.

### 지금 흐름

막힌 비서는 누가 쥐었는지 듣지 못한다. 사람을 기다리는 자리는 30분을 붙잡는데 대화의 답은 실행 한도 때문에 몇 분 만에 포기하므로, 기다려도 차례가 오지 않는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[대화의 비서가 화면을 읽으려고 차례를 청한다]:::hermes
  free{차례인가}:::rule
  use[화면을 쓰고 일이 끝나면 놓는다]:::hermes
  refuse["거절한다. {not_your_turn, 안내 글} 뿐이고 쥔 일의 이름과 링크가 없다"]:::cp
  judge{더 기다릴까}:::llm
  wait[browser_turn_wait 로 20초까지 기다린다]:::cp
  row[작업 과정에 기다린다는 글을 보인다. 붙잡은 카드가 있을 때만 대화 링크가 붙는다]:::web
  seat{붙잡은 자리가 30분을 넘겼나}:::rule
  pass[자리를 놓고 화면을 다음 일에 준다]:::cp
  giveup[답은 실행 한도가 1분 남으면 포기한다]:::hermes
  find[사용자가 어느 카드인지 스스로 찾는다]:::human
  back[그 카드를 마치거나 그만두면 다음 차례에 이어 간다]:::cp

  ask --> free
  free -- 예 --> use
  free -- 아니오 --> refuse --> judge
  judge -- "{도구 다시 부르기}" --> wait --> row --> seat
  seat -- 예 --> pass --> free
  seat -- 아니오 --> judge
  judge -- "{멈춘 까닭 글}" --> giveup --> find --> back --> free

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

### 바꿀 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[대화의 비서가 차례를 청한다]:::hermes
  free{차례인가}:::rule
  use[화면을 쓰고 일이 끝나면 놓는다]:::hermes
  refuse["거절에 쥔 일을 담는다. {이름, 링크, 상태, 할 수 있는 단추}"]:::cp
  judge{기다릴까, 다른 길로 할까, 알리고 끝낼까}:::llm
  other[브라우저 없이 할 수 있는 일을 한다]:::hermes
  tell[어느 일 때문인지 알리고 답을 끝낸다]:::hermes
  row[기다리는 줄에 쥔 일의 이름, 그 대화 열기, 단추를 보인다]:::web
  press{사용자가 고른다}:::human
  pay{결제를 확인하는 중인가}:::rule
  keep[거절하고 결제를 확인하는 중이라고 보인다]:::cp
  stop[그 일을 지금의 그만두기 길로 끝낸다]:::cp
  idle{놓는 시간이 지났고 열어 둔 화면도 결제 확인도 없나}:::rule
  yield[자리만 놓는다. 카드는 열어 두고 화면이 넘어갔다고 적는다]:::cp
  card[놓은 카드에 화면이 다른 일로 넘어간 까닭과 다시 준비하기를 보인다]:::web
  again[사용자가 돌아와 다시 준비하기를 누른다]:::human
  front[놓았던 일이 기다리는 일 가운데 맨 앞에 선다]:::cp
  redo{지금 화면을 읽고 어디부터 이어 갈까}:::llm
  hand[화면을 새로 준비해 새 카드로 넘기고 사람이 마치면 원래 일로 돌아온다]:::hermes

  ask --> free
  free -- 예 --> use
  free -- 아니오 --> refuse --> judge
  judge -- "{browser_turn_wait}" --> row
  judge -- "{다른 도구}" --> other
  judge -- "{이름, 까닭 글}" --> tell --> row
  row --> press
  press -- 그 일 그만두기 --> pay
  press -- 여기서 먼저 쓰기 --> pay
  press -- 그대로 기다리기 --> idle
  pay -- 예 --> keep --> row
  pay -- 아니오, 그만두기 --> stop --> free
  pay -- 아니오, 먼저 쓰기 --> yield
  idle -- 아니오 --> row
  idle -- 예 --> yield
  yield --> free
  yield --> card --> again --> front --> redo
  redo -- "{다음 화면 도구}" --> use
  redo -- "{browser_handoff 이나 로그인 요청}" --> hand --> use

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 갈래 | 그림에서 가는 길 |
| --- | --- |
| 성공 | 자리가 놓이면 기다리던 답이 같은 답 안에서 화면을 쓴다 |
| 실패 | 답이 끝날 때까지 차례가 오지 않으면 비서가 어느 일 때문인지 알리고 끝낸다. 단추는 남아 있어 누르면 이어 간다 |
| 사람에게 넘기기 | 쥔 일의 대화로 가거나, 그 일을 그만두거나, 여기서 먼저 쓰기를 고른다 |
| 원래 일로 돌아오기 | 놓은 카드에서 "다시 준비하기" 를 누르면 그 일이 화면을 새로 준비해 이어 간다 |

서버 마름모 셋은 차례와 시간 상한, 결제 경계만 본다. 기다릴지, 다른 길로 할지, 돌아와서 어디부터 할지는 비서가 정한다. 서버가 비서의 판단을 덮어쓰는 자리는 없다.
