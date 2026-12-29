# 구글 드라이브 연결과 읽기의 흐름

사용자가 드라이브를 연결한 때부터 비서가 파일을 찾아 읽거나 내려받아 답할 때까지의 흐름이다.

대조: 2026-12-28

요구와 결정은 [스펙](spec.md)이 갖는다. 뒤 그림이 지금 동작이다. **내려받기(14, 15번)만 아직 구현하지 않았다.** 앞 그림은 드라이브를 연결하지 않았을 때의 동작이다. 뒤 그림은 사용자가 2026-12-26 에 보고 승인했다.

색은 이렇다. 마름모는 판단하는 쪽이다. 파랑 마름모는 서버 규칙, 주황 마름모는 모델, 회색 마름모는 사람이다. 네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 Hermes, 분홍은 플러그인과 구글 서버다. 회색 점선 네모는 새로 만들 자리다.

## 연결하지 않았을 때의 흐름

비서는 드라이브 파일이 필요하면 사용자에게 첨부를 부탁하거나 "내 브라우저" 로 연다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 드라이브 파일에 관해 묻는다]:::web
  way{첨부를 부탁할지 브라우저로 열지 고른다}:::llm
  attach{사용자가 파일을 내려받아 첨부한다}:::human
  browser[내 브라우저로 드라이브 화면을 연다]:::hermes
  login{로그인이 필요하면 사용자가 한다}:::human
  answer[비서가 읽은 내용으로 답한다]:::hermes

  ask --> way
  way -- "{부탁하는 글}" --> attach --> answer
  way -- "{열 주소}" --> browser --> login --> answer

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

내려받기를 뺀 칸은 구현했다. 지금은 7번에서 내려받기를 고를 수 없고, 비서가 드라이브 링크를 준다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  button[1 외부 서비스 연결에서 Google 로 연결을 누른다]:::web
  consent{2 구글 화면에서 드라이브 읽기를 허락하는가}:::human
  notsaved[저장하지 않고 까닭과 다시 시도를 보인다]:::web
  save[3 토큰을 그 사용자의 연결에 암호화해 둔다]:::cp
  snapshot[4 도구 목록을 줄여 저장하고 선언한 읽기 도구만 보인다]:::cp
  bind[5 연결을 에이전트에 붙인다]:::cp

  ask[6 사용자가 대화에서 파일을 묻는다]:::web
  pick{7 찾기, 읽기, 내려받기 가운데 고른다}:::llm
  allowed{8 선언한 도구이고 연결이 쓸 수 있는 상태인가}:::rule
  refused[거절하고 까닭을 돌려준다]:::cp
  relay[9 중계가 주인의 access token 을 헤더에 넣는다]:::cp
  google[10 구글 공식 서버가 도구를 실행한다]:::plugin
  status{11 구글이 토큰을 거절했는가}:::rule
  refresh{12 토큰을 새로 받아 한 번 다시 부를 수 있는가}:::rule
  reconnect[13 다시 연결 필요로 바꾸고 한 번 알린다]:::cp
  file{14 내려받기 결과인가}:::future
  keep[15 내 파일에 저장하고 이름과 링크만 남긴다]:::future
  wrap[16 외부 데이터 표시로 감싼다]:::hermes
  enough{17 답할 만큼 읽었는가}:::llm
  answer[18 파일 링크와 함께 답한다]:::web

  button --> consent
  consent -- 아니오 --> notsaved
  consent -- 예 --> save --> snapshot --> bind --> ask
  ask --> pick
  pick -- "{도구 이름, 검색식이나 파일 ID}" --> allowed
  allowed -- 아니오 --> refused --> enough
  allowed -- 예 --> relay --> google --> status
  status -- 예 --> refresh
  refresh -- 예 --> relay
  refresh -- 허락이 끊김 --> reconnect --> enough
  refresh -- 잠시 안 됨 --> refused
  status -- 아니오 --> file
  file -- 예 --> keep --> wrap
  file -- 아니오 --> wrap
  wrap --> enough
  enough -- "{다음에 부를 도구와 인자}" --> pick
  enough -- "{답, 파일 링크}" --> answer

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
| 1~3 연결 | 화면, 구글 화면, Control Plane | [연결 단추 설계](../connector-oauth/design.md) |
| 4 도구 목록 거르기 | Control Plane | [도구 목록 거르기](design.md#도구-목록-거르기) |
| 5 붙이기 | Control Plane | [플러그인 연결](../connector/flow.md) |
| 7, 17 고르기 | 모델 | [선언과 스킬](design.md#선언과-스킬) |
| 8 호출 판정 | Control Plane | [플러그인 도구 정책과 승인](../connector-policy/flow.md) |
| 9~13 토큰 | Control Plane | [토큰 넣기와 갱신](design.md#토큰-넣기와-갱신) |
| 14, 15 내려받기 | Control Plane | [내려받은 파일](design.md#내려받은-파일) |
| 16 감싸기 | Hermes plugin | [보안](design.md#보안) |

## 멈춤과 실패

- 구글 화면에서 허락하지 않거나 관리자가 Google 앱을 등록하지 않았으면 연결이 생기지 않는다.
- 토큰이 만료됐으면 한 번만 새로 받아 다시 부른다. 읽기 도구만 열려 있어 다시 불러도 바뀌는 것이 없다.
- 구글이 갱신을 거절했을 때만 다시 연결하라고 한다. 한도 초과, API 를 켜지 않은 프로젝트, 구글 장애는 연결을 그대로 두고 그 호출만 실패한다.
- 구글이 목록에서 도구를 빼거나 읽기 전용 표시를 바꾸면 그 도구만 닫힌다.
- 큰 파일은 내용이 일부만 올 수 있다. 비서는 일부라고 밝히고 드라이브 링크를 준다.
