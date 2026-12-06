# 맡긴 일이 끝나기까지

사용자가 대화에서 일을 부탁한 때부터, 비서가 하위 작업으로 나눠 맡기고 맡은 에이전트가 사람 손과 브라우저 차례를 거쳐 끝낸 뒤 결과 답 하나를 받을 때까지의 여정이다.

대조: 2026-12-06 (main 2abdf7bef)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 대화에서 일을 부탁한다]:::web
  login{2 비서가 사이트를 읽어 로그인 상태를 본다}:::hermes
  logincard[로그인 카드를 마치면 같은 답이 이어진다]:::web
  plan[3 계획 미리보기 자리, 아직 구현 전]:::future
  delegate[4 비서가 하위 작업 목록을 넘겨 일을 맡긴다]:::hermes
  save[5 일과 하위 작업 줄을 저장하고 차례를 정한다]:::cp
  run[6 맡은 에이전트가 플러그인과 브라우저로 일한다]:::hermes
  tools[플러그인 도구와 내 브라우저]:::plugin
  wait{7 사람 손이나 브라우저 차례가 필요한가}:::cp
  human[8 큰 작업 카드에서 승인, 넘기기, 로그인, 질문에 답한다]:::web
  resume[9 같은 session 으로 메시지 없이 이어 간다]:::cp
  report[10 끝내기 직전에 바뀐 것을 보고한다]:::hermes
  finish[11 모든 하위 작업이 끝나면 결과 답 하나를 연다]:::cp
  retry[12 결과 답을 못 열면 결과 다시 전달]:::web

  ask --> login
  login -- 로그인 화면 --> logincard --> delegate
  login -- 로그인됨 --> delegate
  delegate -.-> plan
  delegate --> save --> run
  run <--> tools
  run --> wait
  wait -- 예 --> human --> resume --> run
  wait -- 아니오 --> report --> finish
  finish -- 실패 --> retry

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다. 회색 점선은 아직 구현하지 않은 자리다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 부탁 | 화면 | [대화](../features/chat/chat/README.md) |
| 2 맡기기 전 로그인 확인 | Hermes, 화면 | [큰 작업 카드 흐름의 맡기기 전의 로그인](../features/agent/multi-task-card/flow.md#맡기기-전의-로그인), [대화 안 로그인](../features/browser/in-chat-login/README.md) |
| 3 계획 미리보기 | 화면, Control Plane | 아직 구현 전이다. 아래 "계획 미리보기 자리" 를 본다 |
| 4 맡기기 | Hermes | [큰 작업 카드 흐름의 맡기기](../features/agent/multi-task-card/flow.md#맡기기) |
| 5 저장과 차례 | Control Plane | [큰 작업 카드 흐름의 차례와 실행](../features/agent/multi-task-card/flow.md#차례와-실행) |
| 6 맡은 에이전트의 실행 | Hermes, 플러그인 | [에이전트의 내 브라우저 조작](../features/browser/agent-browser/README.md), [플러그인 도구 정책과 승인](../features/connectors/connector-policy/README.md) |
| 7 기다림 판정 | Control Plane | [큰 작업 카드 흐름의 브라우저 차례](../features/agent/multi-task-card/flow.md#브라우저-차례), [큰 작업 카드 흐름의 맡긴 답의 기다림](../features/agent/multi-task-card/flow.md#맡긴-답의-기다림) |
| 8 사람 손 | 화면 | 승인은 [플러그인 도구 정책과 승인](../features/connectors/connector-policy/README.md), 넘기기는 [실행 중 브라우저 함께 보기](../features/browser/browser-cowork/README.md), 로그인은 [대화 안 로그인](../features/browser/in-chat-login/README.md), 질문은 [질문 카드 흐름](../features/agent/delegated-ask/flow.md) |
| 9 이어 가기 | Control Plane | [큰 작업 카드 흐름의 멈춤과 이어 가기](../features/agent/multi-task-card/flow.md#멈춤과-이어-가기) |
| 10 결과 보고 | Hermes | [큰 작업 카드 흐름의 결과 보고](../features/agent/multi-task-card/flow.md#결과-보고) |
| 11 마무리와 결과 답 | Control Plane, Hermes | [큰 작업 카드 흐름의 일의 마무리와 결과 답](../features/agent/multi-task-card/flow.md#일의-마무리와-결과-답) |
| 12 결과 다시 전달 | 화면, Control Plane | [에이전트와 스킬의 결과 다시 전달](../features/agent/agent-skill/README.md#결과-다시-전달) |

## 멈춤과 이어 가기

하위 작업은 사람 손(승인, 넘기기, 로그인, 질문)이나 브라우저 차례를 기다리면 실행을 끝내고 멈춘다. 멈춘 동안 그 줄은 자리를 비우고, 기다림이 풀리면 Control Plane 이 같은 Hermes session 으로 대화 메시지 없이 다시 실행한다. 맡긴 답은 하위 작업 하나라도 멈추면 기다리지 않고 짧게 끝난다.
멈추는 조건과 다시 실행하는 순서는 [큰 작업 카드 흐름](../features/agent/multi-task-card/flow.md#멈춤과-이어-가기) 과 [질문 카드 흐름](../features/agent/delegated-ask/flow.md#저장과-멈춤-이어-가기) 이 갖는다.

## 실패와 그만두기

- 하위 작업이 실패하면 그 뒤에 이어지는 하위 작업은 하지 않는다. 일의 결과 답은 끝남인 줄이 있을 때만 열린다.
- 사람은 큰 작업 카드에서 줄이나 일을 그만둘 수 있다. 그만두면 남은 승인, 넘기기, 질문이 함께 닫힌다. 규칙은 [큰 작업 카드 흐름의 그만두기](../features/agent/multi-task-card/flow.md#그만두기) 가 갖는다.
- 결과 답 turn 을 열지 못하거나 실패하면 일 카드에 "결과 다시 전달" 이 보인다.

## 계획 미리보기 자리

4단계에서 맡기기 전에 하위 작업 목록을 사람에게 보이고 고치게 하는 계획 미리보기가 들어갈 자리다(피클 조사 후보 #1379). 아직 구현하지 않았고 스펙도 없다. 들어오면 이 단계에 그 기능의 `flow.md` 를 링크한다.
