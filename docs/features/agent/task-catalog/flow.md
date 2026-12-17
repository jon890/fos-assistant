# 맡길 일 목록의 흐름

"맡길 일" 탭을 열어 하다 만 일과 비서의 제안, 템플릿 카드를 보고, 상세 창에서 이어 하거나 시작하거나 숨길 때까지의 흐름이다.

대조: 2026-12-08 (main d4d538a55)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조와 데이터는 [설계](design.md) 가 갖는다.

## 지금 흐름

지금 코드의 흐름이다. 스펙의 "맡길 일 탭 없애기" 가 바꿀 흐름은 아래 [바꿀 흐름](#바꿀-흐름) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[사용자가 맡길 일 탭을 연다]:::web
  resume[이어서 하기: 사람을 기다리며 멈춘 비서의 일을 읽는다]:::cp
  prepare[비서의 제안: 준비 요청을 한 번 보낸다]:::web
  ready{그날 제안이 있는가}:::cp
  run[제안 실행을 열고 화면은 상태를 다시 읽는다]:::hermes
  morning[04:00 작업이 미리 그날 제안을 만든다]:::cp
  templates[범주 칩과 템플릿 카드]:::web
  detail[카드를 눌러 상세 창을 연다]:::web
  act{무엇을 누르는가}:::web
  again[브리핑의 이어 하기와 같은 판정으로 다시 시킨다]:::cp
  start[목표 글과 단계를 기본 대화에서 보낸다]:::web
  hide[카드를 빼고 되돌리기 안내를 보인다]:::web
  chat[기본 대화로 옮긴다]:::web

  open --> resume --> detail
  open --> prepare --> ready
  morning --> ready
  ready -- 예 --> detail
  ready -- 아직 없다 --> run --> ready
  open --> templates --> detail
  detail --> act
  act -- 이어 하기 --> again --> chat
  act -- 시작하기 --> start --> chat
  act -- 숨기기 --> hide

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

## 단계

| 단계 | 층 | 자세히 |
| --- | --- | --- |
| 탭을 열면 이어서 하기, 비서의 제안, 템플릿을 그린다 | 화면, Control Plane | [탭의 절](#탭의-절) |
| 그날 제안이 없으면 만들고 화면은 상태를 다시 읽는다 | Control Plane, Hermes | [비서의 제안](#비서의-제안) |
| 상세 창에서 이어 하기, 시작하기, 숨기기를 누른다 | 화면, Control Plane | [상세 창](#상세-창) |
| 템플릿 카드의 시작하기 | 화면 | [기본 대화 하나와 아래 탭 바](../../chat/single-chat-ui/README.md) 의 "맡길 일 탭" |
| 이어 하기의 서버 판정 | Control Plane | [어제 멈춘 일 짚기](../../proactive/resume-yesterday/flow.md) |

## 멈춤과 실패

- 이어서 하기나 제안을 읽지 못하면 그 절이 없고, 탭의 나머지(템플릿)는 그대로다.
- 제안을 만들지 못했거나 만들 것이 없으면 "비서의 제안" 절이 없다. 화면은 상태를 5분까지만 다시 읽는다.
- 이어 하기를 눌렀는데 이미 풀린 일이면 상세 창에 "이미 이어 가고 있어요" 같은 문구가 보인다.

## 탭의 절

- "전체" 칩에서는 탭 맨 위에 "이어서 하기", 그 아래 "비서의 제안" 절이 있고, 그 아래 범주 칩과 템플릿이 온다. 절마다 3장을 보이고 나머지는 "더 보기" 로 편다. 카드가 없는 절은 머리도 없다
- "이어서 하기" 는 탭을 열 때 서버가 그 순간 사람을 기다리며 멈춘 비서의 일(7일 안)을 읽어 보인다. 설명은 "네이버 로그인을 기다리다 어제 멈췄어요" 꼴이고, 날 말은 한국 시간 달력으로 오늘, 어제, 그저께, "12월 2일에" 다
- 범주 칩을 고르면 두 절이 사라지고 그 범주의 제안 카드가 템플릿 위에 온다. 템플릿이 없는 범주라도 제안이 있으면 칩이 보인다

## 비서의 제안

- 탭을 열 때 준비 요청을 한 번 보낸다. 그날 제안이 아직 없으면 서버가 배경에서 만들고, 화면은 "비서가 제안을 고르는 중이에요" 를 보이며 상태만 5초마다 다시 읽는다(5분까지). 만들지 못했거나 만들 것이 없으면 절이 없고 탭의 나머지는 그대로다
- 서버는 제안 하루가 시작하는 04:00 부터 세 시간 동안 아침 브리핑 대상과 같은 사용자의 그날 제안을 한 명씩 미리 만든다(`SuggestionMorningRunner`). 그 사이 만들지 못했거나 실패한 사용자는 탭을 열 때 만든다
- 비서의 제안은 운영 profile 에서만 켜져 있다(`assistant.task-catalog.suggestions.enabled`). 로컬과 검사 환경은 꺼진 채라 준비 요청이 "제안 없음" 으로 답한다

## 상세 창

- "이어서 하기" 카드의 상세 창은 "이어 하기" 와 "숨기기" 다. "이어 하기" 는 브리핑의 [이어 하기] 와 같은 서버 판정을 쓴다. 다시 시켰으면 기본 대화로 옮기고 대기 줄의 글이 보이며, 대화에 살아 있는 카드가 있으면 기본 대화가 그 카드로 간다. 이미 풀린 일이면 창에 "이미 이어 가고 있어요" 같은 문구를 보인다
- 제안 카드의 상세 창은 설명, "이렇게 할게요" 단계, "시작하기", "숨기기" 다. "시작하기" 는 시작을 먼저 적고 서버가 돌려준 목표 글과 단계를 템플릿과 같은 꼴로 기본 대화에서 보낸다. 시작한 제안은 탭에서 사라진다
- "숨기기" 는 카드를 바로 빼고, 몇 초 동안 화면 아래 "숨겼어요" 와 "되돌리기" 를 보인다. 되돌리면 카드가 제자리로 돌아온다

## 바꿀 흐름

스펙의 "맡길 일 탭 없애기" 가 바꿀 흐름이다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  old[옛 주소 /use-cases]:::web
  notFound[찾을 수 없는 화면]:::web
  todo[사용자가 할 일 화면을 연다]:::web
  board[진행 상황 탭: 보드의 대기, 진행 중, 완료]:::web
  waiting[대기 열: 사람을 기다리며 멈춘 비서의 일 카드]:::cp
  range[기간과 상관없이 멈춘 비서의 일 카드마다 이어 하기 단추]:::web
  pressResume{이어 하기를 누르는가}:::human
  again{브리핑의 이어 하기와 같은 서버 판정}:::rule
  live[살아 있는 카드로 간다. 기본 대화 밖이면 다른 대화에서 기다리는 것 줄의 그 카드]:::web
  resend[다시 시키는 글을 기본 대화로 보낸다]:::web
  settled[이미 이어 가고 있어요 나 그만둔 일이에요 를 카드에 보인다]:::web
  reload[보드를 다시 읽는다. 다시 시킨 일은 진행 중 열로 옮긴다]:::web
  second[추천 탭: 분류 칩, 비서의 제안, 템플릿]:::web
  prepare[비서의 제안: 준비 요청을 한 번 보낸다]:::web
  ready{그날 제안이 있는가}:::rule
  run[제안 실행을 열고 화면은 상태를 다시 읽는다]:::hermes
  morning[04:00 작업이 미리 그날 제안을 만든다]:::cp
  chip[칩이 제안과 템플릿을 함께 필터링한다]:::web
  conn[사용자가 연결 화면을 연다]:::web
  list[연결 목록: 서비스마다 선언한 템플릿이 함께 온다]:::cp
  example[서비스 카드의 예시를 누른다]:::web
  detail[상세 창을 연다]:::web
  act{무엇을 누르는가}:::human
  start[목표 글과 단계를 기본 대화에서 보낸다]:::web
  connect[대화에서 ○○ 연결해 줘 를 보낸다]:::web
  hide[카드를 빼고 되돌리기 안내를 보인다]:::web
  chat[기본 대화로 옮긴다]:::web

  old --> notFound
  todo --> board --> waiting --> range --> pressResume
  pressResume -- 예 --> again
  again -- 카드가 대화에 살아 있다 --> live
  again -- 다시 시킨다 --> resend --> chat
  again -- 이미 풀렸거나 그만뒀다 --> settled
  resend --> reload
  settled --> reload
  todo --> second
  second --> prepare --> ready
  morning --> ready
  ready -- 아직 없다 --> run --> ready
  ready -- 예 --> chip
  second --> chip --> detail
  conn --> list --> example --> detail
  detail --> act
  act -- 시작하기 --> start --> chat
  act -- 연결하기: 연결하지 않은 서비스의 예시 --> connect --> chat
  act -- 숨기기: 비서의 제안 --> hide

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

판단 칸은 서버 규칙(남색)과 사람(회색)이다. 이 흐름에는 LLM 이 새로 판단하는 칸이 없다. 비서의 제안을 만드는 판단은 [스펙](spec.md) 의 "근거를 보이는 제안" 흐름 그대로다.
"이어서 하기" 의 상세 창은 없어지고, 대기 카드의 "이어 하기" 가 지금과 같은 서버 판정을 쓴다(스펙 REQ33).
