# 끝났다고 말하기 전에 확인하기의 흐름

사이트에서 신청이나 등록을 부탁받은 때부터 결과를 답할 때까지다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask["사용자: 이 이벤트에 응모해 줘"]:::human
  press[화면에서 응모 단추를 누른다]:::hermes
  look{"결과를 다시 볼까"}:::llm
  read[화면을 다시 읽는다]:::hermes
  done["됐어요 라고 답한다"]:::web
  wrong[실제로는 접수되지 않은 일도 됐다고 들을 수 있다]:::human

  ask --> press --> look
  look -- "{본다}" --> read --> done
  look -- "{완료 문구를 믿는다}" --> done --> wrong

  classDef web fill:#dbeafe,stroke:#1d4ed8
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
  ask["사용자: 이 이벤트에 응모해 줘"]:::human
  press[화면에서 응모 단추를 한 번 누른다]:::hermes
  first[결과 화면을 읽는다]:::hermes
  enough{"이번 응모가 된 것이 보이나"}:::llm
  second[내 응모 목록을 한 번 더 읽는다]:::hermes
  found{"목록에 이번 응모가 있나"}:::llm
  done["됐어요. 내 응모 목록에서 접수됨을 확인했어요"]:::web
  failed["마감돼서 응모하지 못했어요"]:::web
  nolist["됐어요. 완료 문구를 봤어요. 따로 볼 내역이 없어 내역에서 확인한 것은 아니에요"]:::web
  missing["목록에는 이번 응모가 없어요. 여기서 볼 수 있어요"]:::web
  unknown["단추는 눌렀지만 확인하지 못했어요. 여기서 볼 수 있어요"]:::web
  check[사용자가 링크에서 직접 본다]:::human

  ask --> press --> first --> enough
  enough -- "{됨, 본 근거}" --> done
  enough -- "{실패가 보임}" --> failed
  enough -- "{완료 문구뿐, 볼 내역 없음}" --> nolist
  enough -- "{모름}" --> second --> found
  found -- "{있음, 본 근거}" --> done
  found -- "{없음}" --> missing --> check
  found -- "{읽지 못함}" --> unknown --> check

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#dcfce7,stroke:#15803d
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

완료 문구가 떴는데 목록에 없으면 완료 문구가 떴다는 것도 함께 알린다.

다른 에이전트가 맡아서 했으면 그 에이전트가 같은 순서로 확인하고, 본 근거나 확인하지 못했다는 것을 비서에게 함께 보고한다.
