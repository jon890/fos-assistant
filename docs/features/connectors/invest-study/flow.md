# 투자 자료 찾기와 배움 남기기의 흐름

사용자가 투자에 관해 물은 때부터 새로 배운 것이 온톨로지에 저장되고, 거기서 새 후보를 찾을 때까지의 흐름이다.

대조: 2026-12-24 (main 93d988dbc)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 궁금한 것이나 새 후보를 묻는다]:::human
  door{섹터에서 시작하자고 했나}:::llm
  read[2 워크벤치에서 이미 아는 변화와 병목, 기업을 읽는다]:::plugin
  sector[2-1 많이 빠진 섹터를 시세 도구로 찾는다]:::plugin
  why{빠진 까닭이 일시적인가, 구조가 바뀌었나}:::llm
  gap{3 무엇이 비어 있나}:::llm
  site[4 사이트 요령을 읽고 필요한 화면만 차례로 연다]:::cp
  facts[5 공시, 뉴스, 시세로 사실을 맞춰 본다]:::hermes
  blocked{사이트가 막았나}:::llm
  stop[멈추고 알린다]:::hermes
  find{새 후보를 찾는 일인가}:::llm
  pick[이익이 남는 자리에서 후보를 세 개까지 좁힌다]:::hermes
  priced[5-1 시세 도구로 이미 가격에 반영됐는지 본다]:::plugin
  answer[6 출처와 날짜, 링크를 붙여 답한다]:::hermes
  worth{7 남길 배움이 있나}:::llm
  told{남기는 것에 대해 이미 말했나}:::llm
  confirm{8 사용자가 남기겠다고 하나}:::human
  propose[9 요약과 링크를 제안으로 올린다]:::plugin
  approve{10 워크벤치에서 승인하나}:::human
  saved[온톨로지에 저장된다]:::plugin
  done[끝난다]:::hermes

  ask --> door
  door -- 아니오, 기본 --> read --> gap
  door -- 예 --> sector --> why
  why -- 나눠서 근거를 찾는다 --> read
  gap -- 해설이 비었다 --> site --> blocked
  gap -- 사실만 비었다 --> facts
  blocked -- 예 --> stop
  stop -. 다른 출처로 답할 수 있으면 .-> facts
  blocked -- 아니오 --> facts --> find
  find -- 예 --> pick --> priced --> answer
  find -- 아니오 --> answer
  answer --> worth
  worth -- 없다 --> done
  worth -- 있다 --> told
  told -- 남겨 달라고 했다 --> propose
  told -- 거절했거나 남기지 말라고 했다 --> done
  told -- 말한 적 없다, 질문 한 번 --> confirm
  confirm -- 아니오 --> done
  confirm -- 예 --> propose
  propose --> approve
  approve -- 예 --> saved
  approve -- 아니오 --> done
  saved -. 쌓인 변화와 병목에서 새 후보를 찾는다 .-> ask

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 1, 8, 10 묻기와 승인 | 사람 | [스펙](spec.md) |
| 2, 9 읽기와 제안 | 플러그인 | [금융 워크벤치](../financial-workbench/flow.md#도구와-정책) |
| 2-1, 5-1 섹터와 시세 읽기 | 플러그인 | [토스증권 플러그인](../tossinvest-connector/README.md) |
| 4 사이트 열기 | Control Plane | [작업 지식](../../memory/task-knowledge/README.md) |
| 3, 7 판단 | 모델 | [설계](design.md#규칙을-두는-곳) |

후보마다 병목을 푸는 방식, 반대 근거, 틀렸다고 볼 조건을 적는다. 가격 반영은 "많이 올랐다", "덜 움직였다", "확인하지 못했다" 로 말하고 가치 계산은 그 뒤에 한다.
막힌 사이트는 다시 열지 않는다. 제안을 올린 결과를 받지 못하면 [워크벤치의 결과 모름 규칙](../financial-workbench/flow.md#오류)을 따른다.
