# 살펴보기 결과 메시지 흐름

먼저 살펴보기가 끝난 때부터, Control Plane 이 기록한 사실로 줄을 만들어 기본 대화에 결과 메시지 하나를 남기고 화면이 그릴 때까지의 흐름이다.

대조: 2026-12-07 (main b4065e16b)

기능의 핵심과 문서 자리는 [README](README.md) 가, 범위와 인수 조건은 [스펙](spec.md), 저장 모양과 줄 규칙은 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ended[단추, 매일 깨우기, 사건 감지 살펴보기가 끝나 잠금을 푼다]:::cp
  spot[승인 뒤 점검 자리에서 이어진 답이 끝난다]:::cp
  pass[이어진 답을 port 로 넘긴다]:::cp
  block{결과 블록이 있나}:::cp
  lines[도구 사건, 사건 묶음, 검사한 블록 칸으로 줄을 만든다]:::cp
  answer[블록 앞 답 글을 자세히 보기에 둔 CHECK_ANSWER 를 만든다]:::cp
  empty{다섯 칸이 모두 비었나}:::cp
  summary{이어진 답의 블록에 요약이 있나}:::cp
  only[요약을 자세히 보기에 둔 CHECK_ANSWER 를 만든다]:::cp
  none[남기지 않는다]:::cp
  save[기본 대화에 결과 메시지 머리를 단 SYSTEM 줄 하나를 적는다]:::cp
  icons[플러그인 아이콘을 카탈로그 캐시에서 준다]:::cp
  draw[에이전트 이름표를 단 답 줄로 그린다]:::web
  reply[답장으로 집으면 읽을 수 있는 글로 들어간다]:::web

  ended --> lines
  spot --> pass --> block
  block -- 있음 --> lines
  block -- 없음 --> answer --> save
  lines --> empty
  empty -- 예 --> summary
  summary -- 있음 --> only --> save
  summary -- 없음 --> none
  empty -- 아니오 --> save --> draw
  icons --> draw
  draw --> reply

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 남기는 때와 줄 만들기 | Control Plane | [지금 동작](#지금-동작), [먼저 살펴보기 흐름의 대화에 남는 것](../proactive/flow.md#대화에-남는-것) |
| 그리기와 답장 | 화면 | [지금 동작](#지금-동작) |
| 승인 뒤 이어진 답 | Control Plane | [지금 동작](#지금-동작) |

## 멈춤과 실패

- 블록을 읽지 못했거나 멈춘 살펴보기, 아침 브리핑, 처음 채우기는 결과 메시지를 남기지 않는다.
- 사실 하나를 읽지 못하면 그 사실 없이 만들고, 쓰지 못하거나 만들다 실패하면 로그만 남긴다.
- 결과 메시지는 Hermes session 에 들어가지 않는다. 이어 물으려면 사람이 그 줄을 답장으로 집는다.

## 지금 동작

- 기본 대화의 `SYSTEM` 줄 가운데 머리가 `[결과 메시지] ` 인 줄을 결과 메시지로 읽는다. Control Plane 은 `RoomLines` 와 `RoomResults` 가, 화면은 `web/src/lib/room.ts` 가 같은 머리와 같은 규칙으로 읽는다.
- 결과 메시지는 옮긴 줄과 같은 규칙을 받는다. 다시 시도와 질문 묶음에서 빠지고, 답장으로 집으면 JSON 대신 "이름의 결과" 로 시작하는 읽을 수 있는 글이 바깥 글로 감싸여 들어간다.
- 화면은 결과 메시지를 저장된 에이전트 이름표를 단 답 줄로 그린다. 줄마다 출처 아이콘과 평문, 원문과 연결 화면과 승인 자리 링크, 답장하기와 자세히 보기 단추, 그 결과의 할 일 제안 카드를 둔다. 플러그인 아이콘은 `GET /api/v1/connectors/icons`(카탈로그 캐시만 읽는다)로 받는다.
- 단추, 매일 깨우기, 사건 감지 살펴보기가 끝나면 회색 요약 줄 대신 결과 메시지를 남긴다. 확인 줄은 그 실행 트리의 도구 사건(성공한 플러그인, 웹 읽기)과 사건 묶음으로, 실패 줄은 실패만 한 플러그인 호출과 블록의 확인하지 못한 출처(모델이 적은 플러그인 id 와 까닭 글)로 만든다. 제안 수와 기다리는 승인 수는 끝날 때 센다.
- 결과 메시지에 셸 호출 횟수를 쓰지 않는다. 셸 사용은 실행 기록에만 남는다([알림 스펙](../attention/spec.md) DECISION25). 2026-12-11 전에 저장된 결과 메시지의 셸 줄(`SHELL`)은 그대로 그린다.
- 새 발견, 질문, 확인하지 못한 출처, 제안, 승인 다섯 칸이 모두 비면 남기지 않는다. 남기는 때와 줄 규칙은 [설계](design.md) 의 "결과 메시지를 남기는 때(PR1)" 와 "줄을 만드는 규칙" 이 갖는다.
- 승인 뒤 점검 자리에서 이어진 살펴보기 답도 결과 메시지로 남고 옮긴 줄은 없다. `DelegationWakeService` 가 점검 자리의 답을 port `CheckSpotAnswers` 로 넘기면 `CheckSpotAnswerResults` 가 만든다. 결과 블록이 있으면 처음 살펴보기와 같이 원문 주소를 검사하고(무엇을 새로 알릴지는 모델이 고른 대로다) 블록 제안을 같은 길로 저장한 뒤 같은 줄 규칙의 `CHECK` 로 만든다. 승인한 동작이나 맡긴 일의 결과를 적은 요약은 새 발견이 없어도 자세히 보기 맨 앞에 둔다. 다섯 칸이 모두 비면 요약만 `CHECK_ANSWER` 로 남기고, 요약도 없으면 남기지 않는다. 블록이 없으면 블록 앞 답 글을 자세히 보기에 둔 `CHECK_ANSWER` 이고, 화면은 그 글의 첫 선택 카드나 결과 카드 앞까지를 세 줄 높이로 보인다. 만들다 실패하면 로그만 남긴다.

살펴보기가 기본 대화에 남기는 것 전체는 [먼저 살펴보기 흐름](../proactive/flow.md) 의 "대화에 남는 것" 절이 갖는다.
