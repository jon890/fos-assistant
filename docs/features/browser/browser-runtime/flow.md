# 브라우저 갈아끼우기 흐름

비서가 화면을 읽고 누를 때 거치는 자리다. 바꿀 구조이고 아직 구현하지 않았다. 점선 상자는 만들지 않는 자리다.

대조: 2026-12-27 (main 5d619b9a1)

요구는 [스펙](spec.md), 계약과 PR 순서는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  agent[비서. 무엇을 할지 판단한다]:::llm
  human[사람. 원격 화면을 본다]:::human
  rules[우리 규칙. 가리기, 거절, 이동 허락, 사진에서 칠할 자리]:::cp
  driver{{얇은 화면 계약. 읽기, 조작, 사진, 원격 화면, 파일}}:::rule
  host{{띄우는 곳 계약. 켜기, 닫기, 상태, 보관}}:::rule
  ours[우리 브라우저 서비스와 Chromium]:::image
  cdp[외부 브라우저에 CDP 로 붙은 우리 서비스]:::future
  tool[에이전트용 브라우저와 맞춤 코드]:::future

  agent -- 누를 요소의 번호 --> rules
  rules -- 가린 화면, 거절한 까닭 --> agent
  human -- 입력 --> rules
  rules -- 읽을 때와 같으면 하라 --> driver
  driver -- 본 사실, 바뀌었으면 changed --> rules
  rules -- 켜고 끄기 --> host
  driver --> ours
  driver -.-> cdp
  driver -.-> tool
  host --> ours
  host -.-> cdp
  host -.-> tool

  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef image fill:#e3f2fd,stroke:#1565c0
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

주황은 모델, 초록은 Control Plane, 보라는 계약, 파랑은 지금 쓰는 브라우저, 회색 점선은 만들지 않는 구현이다.

| 단계 | 하는 일 | 자세한 절 |
| --- | --- | --- |
| 읽는다 | 브라우저가 본 사실을 그대로 준다. 우리 규칙이 비밀값을 뺀 화면만 비서에게 준다 | [읽은 사실의 모양](design.md#읽은-사실의-모양) |
| 누른다 | 우리 규칙이 먼저 거른다. 안 되는 조작은 브라우저에 보내지 않는다 | [우리 규칙이 밖에서도 안전한가](design.md#우리-규칙이-밖에서도-안전한가) |
| 그 사이 화면이 바뀌었다 | 브라우저가 읽을 때와 같은지만 비교한다. 다르면 하지 않고 `changed` 와 지금 화면을 준다. 우리 규칙이 처음부터 다시 본다 | [같은 화면인지 비교하기](design.md#같은-화면인지-비교하기) |
| 사진을 찍는다 | 우리 규칙이 칠할 자리를 준다. 칠한 그림도 규칙을 한 번 더 지난 뒤에 비서에게 간다 | [우리 규칙이 밖에서도 안전한가](design.md#우리-규칙이-밖에서도-안전한가) |
| 브라우저를 켜고 끈다 | 화면을 다루는 일과 따로 갈린다 | [띄우는 곳의 계약](design.md#갖고-있는-곳의-계약) |

## 멈춤과 실패

- 구현이 하지 못하는 일은 예외가 아니라 `unsupported` 로 온다. 부르는 쪽은 지금 있는 대체 흐름으로 간다([못 하는 일을 값으로 답하기](design.md#못-하는-일을-값으로-답하기)).
- 확인하지 못한 곳은 "확인하지 못한 영역" 이라는 사실로 온다. 가릴 자리를 모르면 사진을 주지 않는다.
- 결제를 보낸 뒤의 인증 화면은 Control Plane 이 탭을 결제 묶음에 잇고, 비서가 화면을 보고 사람에게 넘긴다([결제를 보낸 뒤의 인증 화면](design.md#결제를-보낸-뒤의-인증-화면)).
- 브라우저를 갖고 있는 곳이 답하지 않으면 예외다. 켜진 브라우저를 꺼진 것으로 적지 않는다.
- 옛 번호로 온 늦은 요청은 새로 켠 브라우저에 닿지 않는다.
