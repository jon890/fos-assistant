# 투자 가설 실험의 흐름

사용자가 가설을 말한 때부터 가상으로 사 두고, 정한 날에 판정하고, 사자고 하면 주문한 뒤 배운 점이 다음 가설로 갈 때까지의 흐름이다. "지금 흐름" 은 구현했다. "산 뒤의 바꿀 흐름" 은 1 부터 10 까지 구현했고, 11 부터 16 까지(되돌아보고 닫기, 배운 점 먼저 보이기)는 아직 구현하지 않았다.

대조: 2026-12-26 (main 7e76303bc)

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  idea[1 사용자가 살 이유를 말한다]:::human
  full{이유, 조건, 확인일이 다 있나}:::llm
  ask[빠진 것을 묻고 고칠 안을 보인다]:::hermes
  price[2 시세 도구로 종가와 비교 지수를 읽는다]:::plugin
  ok{이 내용으로 등록할까}:::human
  save{3 워크벤치에서 승인하나}:::human
  watch[온톨로지에 가설과 가상 매수가 저장된다]:::plugin
  due{4 확인일이 된 가설이 있나}:::llm
  quiet[조용히 끝난다]:::cp
  read[5 공시와 시세를 읽는다]:::hermes
  judge{6 처음 적은 조건대로인가}:::llm
  later[까닭과 다음 확인일을 알린다]:::hermes
  close[까닭과 배운 점을 보이고 닫자고 한다]:::hermes
  shut{닫을까}:::human
  rise{시장보다 더 올랐나}:::llm
  value[적정 가치를 다시 계산할지 묻는다]:::hermes
  tell[7 알리고 기다린다]:::hermes
  buy{사용자가 사자고 하나}:::human
  offer[8 근거를 담은 주문 제안을 보인다]:::hermes
  run{수량과 조건을 정해 실행을 요청하나}:::human
  card{9 승인 카드에서 승인하나}:::human
  order[주문이 한 번 나간다]:::cp
  ended[주문 결과를 알린다. 산 뒤의 바꿀 흐름 1 로 간다]:::hermes
  closed[배운 점을 적은 닫기 제안을 올리고 끝난다]:::plugin

  idea --> full
  full -- 아니오 --> ask --> full
  full -- 예 --> price --> ok
  ok -- 고친다 --> ask
  ok -- 예, 제안 --> save
  save -- 예 --> watch --> due
  due -- 아니오 --> quiet -. 다음 평일 .-> due
  due -- 예 --> read --> judge
  judge -- 아직 모름 --> later -.-> due
  judge -- 틀림 --> close --> shut
  shut -- 예 --> closed
  shut -- 더 지켜본다 --> later
  judge -- 맞음 --> rise
  rise -- 아니오 --> tell
  rise -- 예 --> value --> tell
  tell --> buy
  buy -- 아니오 --> later
  buy -- 예 --> offer --> run
  run -- 아니오 --> later
  run -- 예 --> card
  card -- 아니오 --> later
  card -- 예 --> order --> ended

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1, 3, 9 말하기와 승인 | 사람 | [스펙](spec.md) |
| 2 시세 읽기 | 플러그인 | [토스증권 플러그인](../tossinvest-connector/README.md) |
| 4 정한 날에 돌기 | Control Plane, 모델 | [예약 작업](../../proactive/schedule/flow.md), [설계](design.md#지켜보기) |
| 5, 6, 7 확인과 판정 | 모델 | [스펙의 판정표](spec.md#판정과-다음-일) |
| 8 주문 제안 | 모델 | [주문 제안 스펙](../financial-evidence-order-proposal/spec.md) |

- 알린 뒤에는 사용자의 답을 기다리고 같은 판정을 되풀이하지 않는다. 판정마다 확인 목록을 바꾸는 방법은 [설계](design.md#지켜보기)가 갖는다.
- 정한 날에 도는 5 부터 7 까지는 읽기만 한다. 판정을 온톨로지에 적는 제안은 사용자가 대화에서 답한 뒤에 올린다.
- 시장과 비교한 결과는 이유의 판정과 관계없이 늘 함께 보인다. 그림은 다음 일이 갈라지는 "맞음" 에만 그렸다.
- 보고서나 항목이 아직 없으면 새 확인일을 알리고 그 날짜를 워크벤치에 기록할지 묻는다.
- 공시를 읽지 못하면 판정은 "아직 모름" 이고 다음 평일에 다시 본다. 세 번 이어서 실패하면 알리고 답을 기다린다. 시세를 읽지 못하면 시장과 비교한 결과가 "아직 모름" 이다.
- 적정 가치는 사용자가 답한 뒤 대화에서 계산한다. 제안을 올린 결과를 받지 못하면 [워크벤치의 결과 모름 규칙](../financial-workbench/flow.md#오류)을 따른다.
- 판정이 "맞음" 이 아니거나 내 가설을 찾지 못하면 8 의 제안을 보류하고 까닭을 알린다. 그 뒤 사용자가 수량과 주문 방식을 말해 다시 부탁하면 보통 주문으로 9 의 승인 카드를 띄운다. 처음부터 판정과 상관없이 사 달라고 했으면 보류하지 않고 판정을 알린 뒤 바로 9 로 간다.
- 주문 결과를 알 수 없으면 다시 보내지 않는다.
- 주문이 나간 뒤는 아래 그림의 1 부터 10 이 잇는다. 아직 끊긴 곳은 하나다. 닫을 때 적은 배운 점을 다음 가설을 세울 때 읽지 않는다.

## 산 뒤의 바꿀 흐름

사용자가 2026-12-26 에 승인했다. 1 부터 10 까지 구현했다. 서버는 승인한 주문의 결과를 대화로 돌려주고, 권한과 사람 없는 실행의 쓰기를 막는 일만 맡는다. 어느 체결이 어느 가설의 것인지, 어느 배운 점이 비슷한지는 비서가 판단하고 사용자가 확인한다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  result{1 승인한 주문의 실행 결과는}:::rule
  unknown[다시 보내지 않고 토스증권 앱에서 확인해 달라고 한다]:::hermes
  said[1 사용자가 샀다, 팔았다고 말한다]:::human
  morning[1 평일 아침 확인에 체결 확인 표시가 있다]:::cp
  mine{2 어느 내 가설의 종목인가}:::llm
  plain[결과만 알린다. 가설을 거꾸로 만들지 않는다]:::hermes
  read[3 주문과 이미 기록한 체결을 읽는다]:::plugin
  state{4 주문이 끝났고 체결이 있나}:::llm
  mark[5 확인 목록에 체결 확인을 적는다]:::hermes
  giveup[읽지 못했거나 끝나지 않았다고 한 번 알리고 표시를 지운다]:::hermes
  nofill[체결 없이 끝났다고 알린다]:::hermes
  compare[6 체결마다 보이고 가상 매수가와 비교한다]:::hermes
  link{7 이 체결을 이 가설에 연결할까}:::human
  skip[기록하지 않고 먼저 다시 묻지 않는다]:::hermes
  save[8 체결을 기록하고 연결 제안을 올린다]:::plugin
  fail[저장된 것과 안 된 것을 나눠 알린다]:::hermes
  accept{9 워크벤치에서 연결을 승인하나}:::human
  alone[체결은 가설 없이 내 기록에만 남는다]:::plugin
  watch[가설을 계속 지켜본다]:::hermes
  sold{10 판 뒤에 계속 지켜볼까}:::human
  judged[확인일에 맞음이나 틀림으로 판정했다]:::hermes
  review[11 처음 이유, 조건 결과, 시장 비교, 배운 점을 보인다]:::hermes
  close{12 이대로 닫을까}:::human
  lesson[13 배운 점을 적은 닫기 제안을 올린다]:::plugin
  approve{워크벤치에서 닫기를 승인하나}:::human
  idea[14 다음에 살 이유를 말한다]:::human
  similar{15 비슷한 닫힌 가설이 있나}:::llm
  first[16 배운 점을 먼저 보인다]:::hermes
  form[빠진 조건을 묻고 새 가설을 세운다]:::hermes

  result -- 결과 모름 --> unknown
  unknown -. 확인한 뒤 말한다 .-> said
  result -- 실패 --> plain
  result -- 성공 --> mine
  said --> mine
  morning --> read
  mine -- "{가설 없음}" --> plain
  mine -- "{결정 id, 종목 코드}" --> read
  read --> state
  state -- "{하나라도 안 끝남, 읽지 못함}" --> mark
  mark -. 다음 평일 .-> morning
  state -- "{세 번째도 안 끝남, 읽지 못함}" --> giveup
  giveup -. 나중에 말한다 .-> said
  state -- "{끝남, 체결 0}" --> nofill --> watch
  state -- "{끝난 주문마다 매수나 매도, 체결 수량과 평균가}" --> compare --> link
  link -- 아니오 --> skip --> watch
  link -- "예, 고른 체결만" --> save
  save -- 실패 --> fail
  fail -. 다시 부탁한다 .-> said
  save -- 산 체결 성공 --> accept
  save -- 판 체결 성공 --> sold
  accept -- 거절 --> alone --> watch
  accept -- 승인 --> watch
  sold -- 예 --> watch
  sold -- 닫는다 --> review
  watch -.-> judged --> review --> close
  close -- 더 지켜본다 --> watch
  close -- 예 --> lesson --> approve
  approve -- 거절 --> watch
  approve -. 승인 .-> idea
  idea --> similar
  similar -- "{닫힌 가설의 결정 id 목록}" --> first --> form
  similar -- "{없음, 읽지 못함}" --> form

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1 결과가 돌아오기 | Control Plane, 사람 | [플러그인 도구 정책과 승인](../connector-policy/flow.md) |
| 2 부터 6 체결 찾기와 비교 | 모델, 플러그인 | [설계의 "산 뒤"](design.md#산-뒤) |
| 7 부터 9 확인과 연결 | 사람, 플러그인 | [산 뒤의 규칙](spec.md#산-뒤의-규칙), [금융 워크벤치](../financial-workbench/flow.md#도구와-정책) |
| 10 부터 13 판 뒤와 닫기 | 사람, 모델, 플러그인 | [산 뒤의 규칙](spec.md#산-뒤의-규칙) |
| 14 부터 16 배운 점 먼저 보이기 | 사람, 모델 | [설계의 "배운 점"](design.md#배운-점) |

경우마다 이렇게 지난다. 회사와 숫자는 지어낸 것이다.

| 경우 | 지나는 길 |
| --- | --- |
| 다 체결됐다. 가온전기 10주를 평균 12,300원에 샀다 | 4에서 끝난 체결 하나. 6에서 가상 매수가 12,000원보다 2.5% 비싸게 샀다고 보이고 7에서 묻는다 |
| 10주 가운데 4주만 체결되고 남은 주문이 살아 있다 | 4에서 "아직 안 끝남". 기록하지 않고 다음 평일에 다시 본다 |
| 4주만 체결되고 남은 6주는 취소됐다 | 주문이 끝났으므로 4주를 체결 하나로 다룬다 |
| 세 번에 나눠 샀다 | 끝난 주문 셋을 한 번에 보이고 한 번 묻는다. 비교는 셋을 합친 평균가로 한다. 사용자가 일부만 고르면 그것만 연결한다 |
| 두 번에 나눠 샀는데 하나만 끝났다 | 4에서 "하나라도 안 끝남". 끝난 체결은 6과 7로 바로 묻고, 남은 주문은 5로 표시해 다시 본다. 물은 주문 번호를 함께 적어 끝난 체결을 다시 묻지 않는다 |
| 앞서 산 체결의 연결이 승인을 기다리는데 더 샀다 | 앞 체결은 승인해 달라고만 알리고 새 체결만 7에서 묻는다 |
| 가설 없이 샀다 | 2에서 "가설 없음". 산 뒤에 가설을 만들어 그 체결에 붙이지 않는다. 지금부터 지켜볼 이유가 있으면 새 가설로 세울 수 있다고만 알린다 |
| 가설을 닫은 뒤에 팔았다 | 2에서 닫은 내 가설을 찾는다. 7에서 판 체결을 연결할지 묻고, 이미 닫았으므로 10 은 묻지 않는다 |
| 산 것을 팔았다 | 7에서 판 체결을 연결할지 묻고, 10에서 가설을 계속 지켜볼지 묻는다. 팔았다고 가설을 저절로 닫지 않는다 |

- 확인할 예약 작업이 없거나 멈춰 있으면 5 에서 표시를 적지 않고, 체결되면 말해 달라고 한다.
- 8 의 쓰기는 사용자가 7 에서 답한 대화에서만 한다. 아침 확인은 읽고 묻는 데까지만 한다.
- 판 체결의 연결도 워크벤치에서 승인해야 이어진다. 비서는 승인한 때를 알 수 없으므로 기다리지 않고 제안을 올린 답에서 10 을 묻는다.
- 실제로 산 값, 수량, 팔았다는 사실은 대화와 주인만 보는 체결 기록에만 있다. 13 의 배운 점은 함께 쓰는 사람도 보므로 매매 이야기를 빼고 이유와 조건에서 배운 것만 적는다.
