# 공개 글 올리기 흐름

사용자가 링크드인이나 네이버 블로그에 올려 달라고 한 때부터, 공개된 결과를 알리거나 멈춘 까닭을 알릴 때까지의 흐름이다.

대조: 2026-12-26 (main 7e76303bc)

요구와 결정은 [스펙](spec.md), 바꿀 자리는 [설계](design.md) 가 갖는다. 뒤의 "바꿀 흐름" 가운데 링크드인은 구현했고 네이버 블로그는 **아직 구현하지 않았다.**

마름모는 판단하는 쪽이다. 주황은 비서(모델), 회색은 사람이다. 네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 비서, 점선은 새로 만들 자리다. 서버가 내용을 보고 판단하는 칸은 없다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 올려 달라고 한다]:::web
  site{어느 사이트인가}:::llm
  ltable[바꿀 모든 칸의 전과 뒤를 표로 보인다]:::web
  lok{모두 저장할까}:::human
  lsave[절마다 화면을 대조하고 저장한 뒤 다시 읽는다]:::cp
  lstate{화면이 어떤가}:::llm
  ldone[넣은 절을 알린다]:::web
  lhuman{사람이 로그인이나 본인 확인을 마친다}:::human
  lresume{표와 사이트의 값이 그대로인가}:::llm
  lstop[넣은 절과 남은 절을 알리고 멈춘다]:::web
  bopen[초안을 묻지 않고 편집기에 넣는다]:::cp
  bstate{화면이 어떤가}:::llm
  bhuman{사람이 로그인이나 본인 확인을 마친다}:::human
  bsave[임시저장을 누르고 목록을 확인한다]:::cp
  bdone[임시저장했다고 알린다]:::web
  bstop[까닭을 알리고 멈춘다]:::web
  bpub{사람이 네이버에서 직접 발행한다}:::human

  ask --> site
  site -- "{사이트: 링크드인}" --> ltable --> lok
  lok -- 모두 저장 --> lsave --> lstate
  lok -- 그만 --> lstop
  lstate -- "{저장됨, 남은 절 있음}" --> lsave
  lstate -- "{저장됨, 남은 절 없음}" --> ldone
  lstate -- "{로그인, 본인 확인}" --> lhuman -- 다시 읽는다 --> lsave
  lstate -- "{차단, 불일치, 모르는 화면}" --> lstop
  lstop -- 이어 달라고 하면 --> lresume
  lresume -- "{그대로}" --> lsave
  lresume -- "{달라짐}" --> ltable
  site -- "{사이트: 네이버 블로그}" --> bopen --> bstate
  bstate -- "{로그인, 본인 확인}" --> bhuman -- 다시 읽는다 --> bopen
  bstate -- "{초안과 같음}" --> bsave --> bdone --> bpub
  bstate -- "{차단, 불일치}" --> bstop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 사이트 | 어디까지 하나 | 몇 번 묻나 | 근거 |
| --- | --- | --- | --- |
| 링크드인 | 저장하고 다시 읽어 확인한다 | 처음 한 번. 멈췄다 이어 갈 때 표나 사이트의 값이 달라졌으면 새 표로 또 한 번 | [LinkedIn 흐름](../profile-browser-sync/flow.md#linkedin), `connectors/career/plugin/agent-skills/career-connector/SKILL.md` 의 「한 번 확인받기」 부터 「멈춘 뒤 이어 가기」 까지 |
| 네이버 블로그 | 임시저장까지. 발행은 사용자가 직접 한다 | 묻지 않는다 | `playbook/naver-com/PLAYBOOK.md:13`, `playbook/naver-com/references/handoff.md:3` |

## 바꿀 흐름

두 사이트가 같은 순서를 따른다. 링크드인의 "올리기 한 단위" 는 절 하나이고, 블로그는 글 하나다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 부탁한다]:::web
  want{공개해 달라는 말인가}:::llm
  draftonly[글만 쓰거나 임시저장까지만 한다]:::hermes
  alone[올릴 글을 할 일로 남긴다]:::hermes
  prep[올릴 내용을 모두 정하고 적어 둔다]:::future
  early{사람이 로그인을 마친다}:::human
  same[블로그면 공개 글 목록에서 같은 제목을 찾는다]:::cp
  show[표나 초안 전체와 이미 올린 글의 주소를 한 번에 보인다]:::web
  ok{이대로 올릴까}:::human
  quit[올리지 않았다고 알린다]:::web
  fill[다음 단위를 화면에 넣고 다시 읽는다]:::cp
  look{확인한 내용과 같은가}:::llm
  human{사람이 로그인이나 본인 확인을 마친다}:::human
  resume{내용과 사이트의 값이 그대로인가}:::llm
  mine{찾은 글이 이번에 올린 글인지 답한다}:::human
  press[저장이나 발행을 한 번 누른다]:::cp
  result{올라갔는가}:::llm
  list[누르지 않고 공개된 글이나 저장된 값을 읽는다]:::cp
  done[올린 것과 주소를 알린다]:::web
  stop[바뀐 것과 남은 것, 까닭을 알리고 멈춘다]:::web
  again{사용자가 이어 달라고 한다}:::human

  ask --> want
  want -- "{글쓰기, 임시저장}" --> draftonly
  want -- "{공개, 사람 없는 실행}" --> alone
  want -- "{공개, 올릴 곳, 내용}" --> prep --> same --> show --> ok
  prep -- 로그인이 필요하면 --> early
  same -- 로그인이 필요하면 --> early
  early -- "다 했어요, 멈춘 단계부터" --> prep
  early -- 못 함 --> stop
  ok -- 고쳐 달라 --> prep
  ok -- 그만 --> quit
  ok -- 좋다 --> fill --> look
  look -- "{같음}" --> press --> result
  look -- "{다름, 까닭}" --> stop
  look -- "{사람이 할 화면, 할 일}" --> human
  look -- "{차단, 본 안내}" --> stop
  human -- 다 했어요 --> resume
  human -- 못 함 --> stop
  resume -- "{그대로, 남은 단위}" --> fill
  resume -- "{그대로, 넣어 둔 글이 확인한 글과 같음}" --> look
  resume -- "{넣어 둔 글이 다름, 할 일}" --> human
  resume -- "{달라짐이나 확인받기 전, 달라진 칸}" --> prep
  resume -- "{확인할 때 적지 않은 같은 제목의 글이 있음, 주소}" --> done
  resume -- "{확인 전 목록을 못 읽어 이번 글인지 모름, 주소}" --> mine
  mine -- 이번 글이다 --> done
  mine -- 아니다, 누르지 않은 것이 분명함 --> fill
  mine -- 아니다, 눌렀거나 눌렀는지 모름 --> stop
  result -- "{올라감, 남은 단위 있음}" --> fill
  result -- "{올라감, 남은 단위 없음}" --> done
  result -- "{사람이 할 화면, 할 일}" --> human
  result -- "{올라간 값이 다름, 다른 칸}" --> stop
  result -- "{모름}" --> list
  list -- 찾았다 --> result
  list -- 없거나 모른다 --> stop
  stop --> again --> resume

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| 공개해 달라는 말인지, 화면이 어떤지 판단 | 비서 | [설계의 「한 번의 확인이 통하는 범위」](design.md#한-번의-확인이-통하는-범위) |
| 내용을 적어 두기 | 블로그는 Control Plane 의 원고, 링크드인은 작업 폴더의 파일 | [설계의 「저장할 값」](design.md#저장할-값) |
| 보이고 묻기 | 대화의 선택 카드 | [설계의 「블로그 발행 순서」](design.md#블로그-발행-순서) |
| 화면에 넣기, 누르기, 읽기 | Control Plane 의 범용 브라우저 도구 | [에이전트의 내 브라우저 조작](../agent-browser/flow.md#도구) |
| 사람에게 넘기기 | 넘기기 카드와 로그인 카드 | [넘겨받은 브라우저 화면](../handoff-screen/README.md), [비서가 이어서 하는 로그인](../assistant-login/README.md) |

## 멈춤, 이어 가기, 실패

- **누르기 전에 멈추면** 그 단위는 공개되지 않았다. 링크드인은 앞에 넣은 절이 이미 공개되어 있으므로 그것도 함께 알린다.
- **누른 뒤 결과를 모르면** 다시 누르지 않는다. 공개된 글 목록이나 프로필을 먼저 읽고, 그래도 모르면 모른다고 알린다.
- **사람이 화면을 마치면** 화면을 다시 읽고 남은 단위부터 잇는다. 확인한 내용이 그대로면 다시 묻지 않는다.
- **글을 넣은 뒤 멈췄으면** 편집기나 임시저장에 남은 글을 확인한 글과 견준다. 글자 그대로 같으면 이어 쓰고, 다르면 덮지 않고 넘긴다.
- **같은 제목의 글이 이미 있으면** 확인 질문에 그 주소를 함께 보이고 다시 올릴지 묻는다.
- **확인받기 전에 로그인했으면** 멈춘 단계부터 잇고, 같은 제목 찾기와 확인 질문을 꼭 거친다.
- **앞서 올린 같은 제목의 글은** 이번 글로 세지 않는다. 확인을 물을 때 이미 있던 글의 주소를 답에 적어 두고, 적히지 않은 글만 이번 글로 본다. 그때 목록을 읽지 못했으면 찾은 주소를 보이며 묻는다. 아니라고 해도 발행을 누르지 않은 것이 분명할 때만 다시 올리고, 눌렀거나 모르면 결과를 모른다고 알리고 멈춘다.
- **차단이나 이상 접근 안내가 보이면** 멈추고 본 안내를 알린다. 같은 계정으로 다시 시도하지 않는다. 사용자가 나중에 이어 달라고 할 때까지 그 사이트를 열지 않는다.
- **내용이 달라지면** 앞의 확인은 끝난다. 달라진 내용을 다시 보이고 묻는다.
