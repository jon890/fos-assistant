# 중요한 메일을 바로 알리고 이어서 하기의 흐름

새 메일이 온 때부터 알림을 눌러 일이 끝날 때까지다.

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
  tick[15분마다 새 메일을 본다]:::server
  pick{"답장, 일정, 돈, 마감에 걸리나"}:::llm
  three{"오늘 먼저 알린 횟수"}:::server
  notice[알린다]:::web
  late[다음 날 첫 확인 때 본다]:::server

  ask --> cannot --> setting --> tick --> three
  three -- "{세 번이 찼다}" --> late
  three -- "{남았다}" --> pick
  pick -- "{걸린다}" --> notice

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef server fill:#fef9c3,stroke:#a16207
  classDef hermes fill:#dcfce7,stroke:#15803d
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
  tick[15분마다 새 메일이 있는지 본다]:::server
  judge{"부탁한 메일이거나, 기다리면 늦나"}:::llm
  quiet{"조용한 시간인가"}:::server
  morning[조용한 시간이 끝나면 한 번에 모아 알린다]:::server
  brief["급하지 않은 메일은 아침 브리핑에 나온다"]:::web
  notice["면접 안내 메일이 왔어요. 이어서 하기"]:::web
  press[이어서 하기를 누른다]:::human
  work[메일을 읽고 부탁대로 일정을 넣는다]:::hermes
  done["일정에 넣었어요"]:::web
  broken["Gmail 연결이 끊겼어요. 다시 연결해 주세요"]:::web

  link --> tick
  ask --> tick
  tick -- "{새 메일}" --> judge
  tick -- "{연결이 끊김, 한 번만}" --> broken --> link
  judge -- "{아니다}" --> brief
  judge -- "{그렇다, 까닭}" --> quiet
  quiet -- "{아니다}" --> notice
  quiet -- "{그렇다}" --> morning --> notice
  notice --> press --> work --> done

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef server fill:#fef9c3,stroke:#a16207
  classDef hermes fill:#dcfce7,stroke:#15803d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

메일 속 글은 비서가 읽는 자료일 뿐이다. 이어서 하기는 사용자가 쓴 부탁과 알림에서 고른 일만 따른다. 누르기 전에는 답장도 일정도 만들지 않는다.
