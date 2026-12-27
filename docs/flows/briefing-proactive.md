# 아침 브리핑과 먼저 살펴보기가 사람에게 닿기까지

정해진 시각이나 새 항목에 비서가 스스로 깨어나 연결한 서비스를 살펴보고, 브리핑 답과 결과 메시지, 제안 카드, 알림으로 사람에게 닿아 사람이 이어 할 때까지의 여정이다.

대조: 2026-12-08 (main 01211c101)

이 그림은 지금 구현된 여정이다. [중요한 메일 흐름](../features/proactive/mail-watch/flow.md#바꿀-흐름)을 적용하면 메일은 하루 3번 알림 제한에서 빠진다. 조용한 시간이 끝나면 중요한 메일을 따로 모아 알리고, 급하지 않은 메일은 브리핑에서 받는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  set[1 설정에서 브리핑 시각과 서비스별 켜기를 고른다]:::web
  fire[2 정한 시각에 예약 발화가 생긴다]:::cp
  target{3 기본 비서, 판정 plugin, 맡길 곳, 기본 비서의 연결, 줄, 멈춘 일, 웹 서비스를 본다}:::cp
  skip[대화와 알림 없이 건너뛴다]:::cp
  busy[바쁘면 발화를 대기로 두고 다음 차례에 다시 본다]:::cp
  gather[4 서비스 줄과 어제 멈춘 일을 모아 입력에 넣는다]:::cp
  lines[플러그인의 브리핑 줄 도구]:::plugin
  run[5 기본 대화에서 기본 비서가 브리핑 turn 을 돈다]:::hermes
  tools[비서가 직접 읽는 연결 도구와 맡긴 전문 에이전트, 읽기만 한다]:::plugin
  ask[6 맡긴 에이전트의 질문은 별도 일의 질문 카드로 남는다]:::web
  check{7 답과 결과 블록을 검사한다}:::cp
  quiet[답할 것이 없으면 조용히 끝난다]:::cp
  answer[8 기본 대화에 브리핑 답과 제안 카드가 보인다]:::web
  push[9 알림과 웹 푸시가 간다. 조용한 시간이면 끝난 뒤에 간다]:::cp
  act[10 사람이 제안을 받아들이거나 멈춘 일을 이어 한다]:::web
  wake[매일 깨우기와 사건 감지가 점검 자리에서 살펴본다]:::cp
  when{지금 알려도 되나}:::cp
  held[알리지 않고 다음 브리핑의 입력으로 넘긴다]:::cp
  result[기본 대화에 결과 메시지와 제안 카드, 사건 알림]:::web

  set --> fire --> target
  target -- 없음, 막힘 --> skip
  target -- 바쁨 --> busy --> target
  target -- 통과 --> gather
  gather <--> lines
  gather --> run
  run <--> tools
  tools -.-> ask
  run --> check
  check -- 빈 답 --> quiet
  check -- 답 있음 --> answer --> push --> act
  wake --> when
  when -- 알린다 --> result --> act
  when -- 조용한 시간, 하루 3번 --> held --> gather

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 브리핑 일정과 서비스 고르기 | 화면, Control Plane | [먼저 살펴보기 흐름의 아침 브리핑](../features/proactive/proactive/flow.md#아침-브리핑), [브리핑 줄](../features/proactive/briefing-lines/README.md) |
| 2 예약 발화 | Control Plane | [예약 작업 흐름의 발화](../features/proactive/schedule/flow.md#발화) |
| 3 시작 판정 | Control Plane | [먼저 살펴보기 흐름의 아침 브리핑](../features/proactive/proactive/flow.md#아침-브리핑), [예약 작업 흐름의 시작](../features/proactive/schedule/flow.md#시작) |
| 4 서비스 줄과 멈춘 일 모으기 | Control Plane, 플러그인 | [브리핑 줄](../features/proactive/briefing-lines/README.md), [어제 멈춘 일 짚기 흐름의 브리핑에 넣기](../features/proactive/resume-yesterday/flow.md#브리핑에-넣기), 절감 목표 비교는 [월말 지출 리뷰 흐름](../features/proactive/spending-review/flow.md) |
| 5 브리핑 turn 과 읽기 경계 | Hermes, 플러그인 | [먼저 살펴보기 흐름의 읽기 경계](../features/proactive/proactive/flow.md#읽기-경계), [먼저 살펴보기 흐름의 아침 브리핑](../features/proactive/proactive/flow.md#아침-브리핑) |
| 6 맡긴 에이전트의 질문 | 화면, Control Plane | [질문 카드 흐름의 묻기와 기다림](../features/agent/delegated-ask/flow.md#묻기와-기다림) |
| 7 답 검사와 제안 저장 | Control Plane | [먼저 살펴보기 흐름의 결과 계약](../features/proactive/proactive/flow.md#결과-계약), [어제 멈춘 일 짚기 흐름의 브리핑에 넣기](../features/proactive/resume-yesterday/flow.md#브리핑에-넣기), [지금 화면과 알림 흐름의 제안 도구](../features/proactive/attention/flow.md#제안-도구) |
| 8 기본 대화의 브리핑 답 | 화면, Control Plane | [먼저 살펴보기 흐름의 아침 브리핑](../features/proactive/proactive/flow.md#아침-브리핑), [기본 대화](../features/chat/single-chat-ui/README.md) |
| 9 알림과 웹 푸시 | Control Plane, 화면 | [지금 화면과 알림 흐름의 알림 종류](../features/proactive/attention/flow.md#알림-종류), [웹 푸시](../features/proactive/attention/flow.md#웹-푸시) |
| 10 제안 바로 진행하기와 이어 하기 | 화면, Control Plane | [지금 화면과 알림 흐름의 제안 카드](../features/proactive/attention/flow.md#제안-카드), [어제 멈춘 일 짚기 흐름의 이어 하기](../features/proactive/resume-yesterday/flow.md#이어-하기) |
| 매일 깨우기와 사건 감지 | Control Plane, Hermes, 플러그인 | [먼저 살펴보기 흐름의 매일 깨우기](../features/proactive/proactive/flow.md#매일-깨우기), [사건 감지](../features/proactive/proactive/flow.md#사건-감지), [살펴보기 결과 메시지 흐름](../features/proactive/check-result-message/flow.md) |

## 브리핑과 다른 깨우기

아침 브리핑은 기본 대화에서 기본 비서의 turn 하나로 돌고, 그 답이 곧 사람에게 보이는 결과다.
매일 깨우기와 사건 감지는 사용자에게 보이지 않는 점검 자리에서 살펴보고, 기본 대화에는 결과 메시지 하나와 제안 카드만 남긴다. 사건 감지는 알릴 항목이 있으면 알림을 하나 더 만든다. 둘을 합쳐 하루 3번까지 알리고, 조용한 시간의 결과는 다음 브리핑이 받으며, 사용자의 대화가 도는 동안에는 시작하지 않는다([먼저 알리는 횟수와 때](../features/proactive/proactive/flow.md#먼저-알리는-횟수와-때)).
세 계기 모두 제안은 같은 할 일 제안 줄로 저장되어 10단계부터 같은 길을 탄다. 계기마다 허용하는 쓰기는 [먼저 살펴보기 흐름의 새 설계](../features/proactive/proactive/flow.md#새-설계) 가 갖는다.

## 멈춤과 이어 가기

- 사용자에게 도는 turn 이 있어 바쁘면 브리핑은 시작하지 않고 발화를 대기로 남겨, 다음 차례에 다시 본다. 시작 시간 한도를 넘으면 그 발화를 닫는다. 규칙은 [예약 작업 흐름의 시작](../features/proactive/schedule/flow.md#시작) 이 갖는다.
- 맡긴 에이전트가 질문으로 멈추면 브리핑은 기다리지 않고 나머지 내용으로 마친다. 질문 카드에 답하면 그 일이 따로 이어 간다.
- 어제 멈춘 일은 브리핑에서 해당 일에 붙은 [이어 하기] 로 다시 시작한다. 서버가 그 일의 멈춤을 지금 상태로 다시 본 뒤 살아 있는 카드로 보내거나 다시 시킨다.

## 실패와 건너뛰기

- 기본 비서가 없거나 판정 plugin 이 없거나, 맡길 곳, 기본 비서에 붙은 켜진 연결, 서비스 줄, 멈춘 일, 미뤄 둔 살펴보기, 켜진 웹 서비스가 모두 없으면 대화와 알림 없이 건너뛴다.
- 답이 비고 남길 줄도 없으면 조용히 끝난다. 브리핑이 실패하거나 멈추면 기본 대화에 알림 줄 하나만 남는다.
- 조용한 시간에 끝난 브리핑은 답을 기본 대화에 바로 남기고, 알림과 웹 푸시는 그 사람이 정한 끝 시각에 보낸다. 브리핑이 만든 승인 요청은 목록에 바로 남기고 웹 푸시는 보내지 않는다.
- 서버가 다시 뜨면 돌던 살펴보기와 발화를 실패로 닫고 다시 돌리지 않는다. 규칙은 [먼저 살펴보기 흐름의 끝날 때](../features/proactive/proactive/flow.md#끝날-때) 와 [예약 작업 흐름의 기동할 때](../features/proactive/schedule/flow.md#기동할-때) 가 갖는다.
