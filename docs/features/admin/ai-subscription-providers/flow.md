# ChatGPT 와 Grok 구독 연결의 흐름

사용자가 "AI 구독" 을 연 때부터 구독을 연결하고, 그 구독으로 답을 받고, 토큰을 갱신하거나 다시 연결할 때까지다.

대조: 2026-12-28 (main baf14cd1cc). "바꿀 흐름" 은 아직 구현하지 않았다.

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 대시보드 plugin, 회색은 사람이 하는 일이다. 보라 마름모는 서버 규칙이다. LLM 이 판단하는 칸은 없다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[AI 구독 화면을 연다]:::web
  only{관리자가 켠 구독이 있나}:::rule
  none[넣을 수 있는 구독이 없다고 알린다]:::web
  make[내 컴퓨터에서 Claude 토큰을 만든다]:::human
  paste[토큰을 붙여 넣는다]:::web
  store[주인의 key 로 암호화해 저장한다]:::cp
  write[주인의 비공개 에이전트마다 토큰을 쓴다]:::hermes
  run[Claude 를 고른 대화가 그 구독으로 답한다]:::hermes
  gone[ChatGPT 와 Grok 은 연결할 방법이 없다]:::human

  open --> only
  only -- 없다 --> none
  only -- 있다 --> make --> paste --> store --> write --> run
  open -.-> gone

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[AI 구독 화면을 연다]:::web
  kind{단추로 연결하는 회사인가}:::rule
  claude[Claude 는 지금처럼 토큰을 붙여 넣는다]:::web
  press[연결을 누른다]:::web
  waiting{이미 기다리는 연결이 있나}:::rule
  ask[회사에 코드를 달라고 한다]:::hermes
  code[코드와 회사 화면을 여는 단추를 보인다]:::web
  approve[회사 화면에서 코드를 넣고 승인한다]:::human
  poll{회사의 답}:::rule
  ended[취소, 만료, 거절을 카드에 보인다]:::web
  try[그 구독으로 짧은 요청을 한 번 보낸다]:::hermes
  usable{확인의 답}:::rule
  refused[이 계정의 구독으로는 쓸 수 없어요]:::web
  again[몇 초 뒤 같은 토큰으로 한 번 더 확인한다]:::hermes
  accepted{둘째 확인의 답}:::rule
  failed[연결하지 못했어요. 받은 토큰은 버린다]:::web
  store[갱신 토큰까지 암호화해 저장한다]:::cp
  write[비공개 에이전트마다 접근 토큰만 쓴다]:::hermes
  pick[대화에서 그 구독을 고른다]:::web
  fresh{접근 토큰이 곧 끝나나}:::rule
  renew[Control Plane 이 한 곳에서 갱신한다]:::cp
  run[그 구독으로만 답한다]:::hermes
  dead[알림 하나를 보내고 다시 연결을 보인다]:::web

  open --> kind
  kind -- 아니오 --> claude
  kind -- 예 --> press --> waiting
  waiting -- 있다 --> code
  waiting -- 없다 --> ask --> code --> approve --> poll
  poll -- 아직 --> poll
  poll -- 취소, 만료, 거절 --> ended -- 다시 연결 --> press
  poll -- 승인 --> try --> usable
  usable -- 구독이 거절됐다 --> refused -- 다시 연결 --> press
  usable -- 토큰이 거절됐다 --> again --> accepted
  accepted -- 토큰 거절, 회사 장애, 연결 실패 --> failed -- 다시 연결 --> press
  accepted -- 구독이 거절됐다 --> refused
  accepted -- 성공, 한도 소진, 모델 이름 거절 --> store
  usable -- 그 밖 --> store --> write --> pick --> fresh
  fresh -- 아니오 --> run
  fresh -- 예 --> renew
  renew -- 성공 --> run
  renew -- 회사가 거절 --> dead -- 다시 연결 --> press

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 코드 받기, 기다리기, 취소 | 화면, Control Plane, Hermes 대시보드 plugin | [로그인의 흐름](design.md#로그인의-흐름) |
| 연결 직후 확인 | Control Plane, Hermes 대시보드 plugin | [연결 직후 확인](design.md#연결-직후-확인) |
| 저장과 에이전트에 쓰기 | Control Plane, Hermes 대시보드 plugin | [저장](design.md#저장) |
| 구독 고르기 | 화면, Control Plane | [Claude 구독의 스펙](../claude-subscription/spec.md) |
| 갱신 | Control Plane, Hermes 대시보드 plugin | [토큰의 갱신](design.md#토큰의-갱신) |
| 그 구독으로만 답하기 | Hermes | [공용 계정과의 구분](design.md#공용-계정과의-구분) |

## 멈춤과 실패

- 화면을 닫아도 Control Plane 이 회사의 답을 계속 묻는다. Control Plane 이 다시 떠도 저장한 상태로 이어서 묻는다.
- 취소한 뒤에 온 승인은 저장하지 않는다.
- 이미 연결한 구독을 다시 연결하는 동안에는 앞 연결을 그대로 쓴다. 새 연결이 끝나면 바꾸고, 새 연결이 거절되면 앞 연결이 남는다.
- 갱신이 네트워크 문제로 실패하면 연결을 끊지 않고 1분 뒤에 다시 한다.
- 답을 만들다 구독이 실패하면 다른 구독이나 공용 계정으로 넘어가지 않고 까닭을 보인다.
