# 투자 가설 실험의 흐름

사용자가 가설을 말한 때부터 가상으로 사 두고, 정한 날에 판정하고, 사자고 하면 주문한 뒤 배운 점이 다음 가설로 갈 때까지의 흐름이다. 1 부터 9 까지 구현했고 10 부터는 아직 없다. 닫은 가설에 배운 점을 적는 것은 되고, 배운 점을 다음 가설에서 먼저 보이는 것은 아직 없다.

대조: 2026-12-24 (main ebe0928f5)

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
  close[까닭과 배운 점을 적고 닫자고 한다]:::hermes
  rise{시장보다 더 올랐나}:::llm
  value[적정 가치를 다시 계산할지 묻는다]:::hermes
  tell[7 알리고 기다린다]:::hermes
  buy{사용자가 사자고 하나}:::human
  offer[8 근거를 담은 주문 제안을 보인다]:::hermes
  run{수량과 조건을 정해 실행을 요청하나}:::human
  card{9 승인 카드에서 승인하나}:::human
  order[주문이 한 번 나간다]:::cp
  fill[10 끝난 체결을 기록하고 가설에 연결한다]:::plugin
  review[11 되돌아보고 배운 점을 남긴다]:::hermes

  idea --> full
  full -- 아니오 --> ask --> full
  full -- 예 --> price --> ok
  ok -- 고친다 --> ask
  ok -- 예, 제안 --> save
  save -- 예 --> watch --> due
  due -- 아니오 --> quiet -. 다음 평일 .-> due
  due -- 예 --> read --> judge
  judge -- 아직 모름 --> later -.-> due
  judge -- 틀림 --> close --> review
  judge -- 맞음 --> rise
  rise -- 아니오 --> tell
  rise -- 예 --> value --> tell
  tell --> buy
  buy -- 아니오 --> later
  buy -- 예 --> offer --> run
  run -- 아니오 --> later
  run -- 예 --> card
  card -- 아니오 --> later
  card -- 예 --> order --> fill --> review
  review -. 배운 점 .-> idea

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1, 3, 9 말하기와 승인 | 사람 | [스펙](spec.md) |
| 2, 10 시세 읽기, 체결 기록과 연결 | 플러그인 | [토스증권 플러그인](../tossinvest-connector/README.md), [금융 워크벤치](../financial-workbench/flow.md#도구와-정책) |
| 4 정한 날에 돌기 | Control Plane, 모델 | [예약 작업](../../proactive/schedule/flow.md), [설계](design.md#지켜보기) |
| 5, 6, 7, 11 확인과 판정, 되돌아보기 | 모델 | [스펙의 판정표](spec.md#판정과-다음-일) |
| 8 주문 제안 | 모델 | [주문 제안 스펙](../financial-evidence-order-proposal/spec.md) |

- 알린 뒤에는 사용자의 답을 기다리고 같은 판정을 되풀이하지 않는다. 판정마다 확인 목록을 바꾸는 방법은 [설계](design.md#지켜보기)가 갖는다.
- 정한 날에 도는 5 부터 7 까지는 읽기만 한다. 판정을 온톨로지에 적는 제안은 사용자가 대화에서 답한 뒤에 올린다.
- 시장과 비교한 결과는 이유의 판정과 관계없이 늘 함께 보인다. 그림은 다음 일이 갈라지는 "맞음" 에만 그렸다.
- 보고서나 항목이 아직 없으면 새 확인일을 알리고 그 날짜를 워크벤치에 기록할지 묻는다.
- 공시를 읽지 못하면 판정은 "아직 모름" 이고 다음 평일에 다시 본다. 세 번 이어서 실패하면 알리고 답을 기다린다. 시세를 읽지 못하면 시장과 비교한 결과가 "아직 모름" 이다.
- 적정 가치는 사용자가 답한 뒤 대화에서 계산한다. 제안을 올린 결과를 받지 못하면 [워크벤치의 결과 모름 규칙](../financial-workbench/flow.md#오류)을 따른다.
- 판정이 "맞음" 이 아니거나 내 가설을 찾지 못하면 8 의 제안을 보류하고 까닭을 알린다. 그 뒤 사용자가 수량과 주문 방식을 말해 다시 부탁하면 보통 주문으로 9 의 승인 카드를 띄운다. 처음부터 판정과 상관없이 사 달라고 했으면 보류하지 않고 판정을 알린 뒤 바로 9 로 간다.
- 주문 결과를 알 수 없으면 다시 보내지 않고, 체결로도 기록하지 않는다.
