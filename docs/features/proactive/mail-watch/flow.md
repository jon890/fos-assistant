# 중요한 메일을 바로 알리고 이어서 하기의 흐름

새 메일이 온 때부터 알림을 눌러 일이 끝날 때까지다.

대조: 2026-12-27 (main 9167d0bce6). "바꿀 흐름" 은 아직 구현하지 않았다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask["사용자: 면접 안내 메일이 오면 알려 줘"]:::human
  cannot[이 부탁으로 메일을 지켜보는 길이 없다]:::hermes
  setting[설정에서 새 메일 살펴보기를 켠다]:::human
  tick[15분마다 새 메일을 본다]:::cp
  pick{"답장, 일정, 돈, 마감에 걸리나"}:::llm
  three{"오늘 먼저 알린 횟수"}:::rule
  notice[알린다]:::web
  late[다음 날 첫 확인 때 본다]:::cp

  ask --> cannot --> setting --> tick --> three
  three -- "{세 번이 찼다}" --> late
  three -- "{남았다}" --> pick
  pick -- "{걸린다}" --> notice

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  link[Gmail 을 연결한다]:::human
  ask["사용자: 면접 안내 메일이 오면 일정에 넣어 줘"]:::human
  linked{"Gmail 이 연결됐나"}:::rule
  linkcard["Gmail 을 먼저 연결해 주세요"]:::web
  made["면접 안내 메일을 지켜볼게요. 멈추려면 그만 봐 달라고 하세요"]:::web
  tick[15분마다 새 메일이 있는지 본다]:::cp
  judge{"부탁한 메일이거나, 기다리면 늦나"}:::llm
  quiet{"조용한 시간인가"}:::rule
  morning[조용한 시간이 끝나면 한 번에 모아 알린다]:::cp
  brief["급하지 않은 메일은 아침 브리핑에 나온다"]:::web
  notice["보낸 사람과 용건 한 줄. 이어서 하기"]:::web
  press[이어서 하기를 누른다]:::human
  asked{"부탁한 메일인가"}:::rule
  show["메일의 요점과 할 수 있는 일을 보인다"]:::web
  choose[할 일을 고르거나 말한다]:::human
  chosen[고른 일만 한다]:::hermes
  stop["사용자: 면접 메일 그만 봐 줘"]:::human
  stopped["그만 볼게요"]:::web
  work[메일을 읽고 부탁대로 일정을 넣는다]:::hermes
  done["한 일을 알린다"]:::web
  broken["Gmail 연결이 끊겼어요. 다시 연결해 주세요"]:::web

  link --> tick
  ask --> linked
  linked -- "아니다" --> linkcard --> link
  linked -- "그렇다" --> made --> tick
  link -- "기다리던 부탁이 있으면" --> made
  tick -- "{새 메일}" --> judge
  tick -- "{연결이 끊김, 한 번만}" --> broken --> link
  judge -- "{아니다}" --> brief
  judge -- "{그렇다, 까닭}" --> quiet
  quiet -- "{아니다}" --> notice
  quiet -- "{그렇다}" --> morning --> notice
  notice --> press --> asked
  asked -- "그렇다" --> work --> done
  asked -- "아니다, 비서가 고른 급한 메일" --> show --> choose --> chosen --> done
  notice --> stop
  made --> stop
  stop --> stopped

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

메일 속 글은 비서가 읽는 자료일 뿐이다. 이어서 하기는 사용자가 쓴 부탁이나, 누른 뒤 사용자가 고르거나 말한 일만 따른다. 누르기 전에는 답장도 일정도 만들지 않는다.
