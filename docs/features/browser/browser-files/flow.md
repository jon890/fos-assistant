# 받은 파일이 대화의 파일 줄이 되기까지

비서가 브라우저에서 파일을 받은 때부터 사용자가 대화에서 내려받을 때까지의 흐름이다.

기능의 핵심은 [README](README.md), 요구는 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 증명서를 달라고 한다]:::web
  press[비서가 화면에서 내려받기나 인쇄를 누른다]:::hermes
  save[브라우저가 임시 폴더에 파일을 만든다]:::cp
  want{저장할 파일인가}:::llm
  tool[browser_file_save 를 부른다]:::hermes
  owner{이 대화가 받은 파일인가}:::rule
  latest{다 받은 파일이 있고 형식과 크기가 맞는가}:::rule
  vault[요청자의 내 파일에 암호화해 넣고 임시 파일을 지운다]:::cp
  fail[까닭을 비서에게 답한다. 파일 줄은 없다]:::cp
  card[답 아래 파일 줄에서 내려받는다]:::web
  asked{사용자가 내용을 물었는가}:::llm
  readfile[내 파일에서 읽고 답한다]:::hermes
  fits{메일로 보낼 수 있는 크기인가}:::rule
  large[까닭과 내려받으라는 안내를 보인다. 보내기 단추는 없다]:::web
  button[파일 줄에서 보내기를 누른다]:::web
  say[이미 받은 파일을 내 메일로 보내 달라고 한다]:::web
  pick{어느 파일인지 분명하고 본인에게 보내는가}:::llm
  other[어느 파일인지 묻거나 메일 보내기 규칙을 따른다]:::hermes
  send[file_space_send 를 부른다]:::hermes
  can{본인 파일이고 연결과 크기가 맞는가}:::rule
  next[보내지 않은 까닭과 연결하기나 내려받기를 알린다]:::cp
  mail[방금 읽은 본인 주소로 한 번 보낸다]:::cp
  told[어느 파일을 어느 주소로 보냈는지 보인다]:::web
  unknown[보냈는지 확인하지 못했다고 알린다]:::cp

  ask --> press --> save --> want
  want -- "{제목}" --> tool --> owner
  owner -- 예 --> latest
  owner -- 다른 대화이거나 모름 --> fail
  latest -- 예 --> vault --> card
  latest -- 아니오 --> fail
  vault --> asked -- 예 --> readfile
  vault -- 용량이 찼거나 저장 실패 --> fail
  card --> fits
  fits -- 예 --> button --> can
  fits -- 아니오 --> large
  say --> pick
  pick -- "{link}" --> send --> can
  pick -- 아니오 --> other
  can -- 예 --> mail --> told
  can -- 아니오 --> next
  mail -- 응답을 확인하지 못함 --> unknown

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
```

| 단계 | 맡는 곳 | 자세한 절 |
| --- | --- | --- |
| 내려받기와 인쇄를 파일로 만들기 | 브라우저 서비스 | 설계의 "브라우저 쪽" |
| 저장할 파일 고르기 | 비서 | 설계의 "비서 도구" |
| 이 대화가 받은 파일인지 확인 | Control Plane 과 브라우저 서비스 | 설계의 "파일을 받은 대화" |
| 형식과 크기 확인, 암호화 | Control Plane | 설계의 "저장" |
| 파일 줄과 내려받기 | 화면 | 설계의 "화면" |
| 내용 읽기 | 비서와 Control Plane | [내 파일 읽기 설계](../../agent/file-space-read/design.md#문서를-놓는-흐름) 의 "문서를 놓는 흐름" |
| 본인에게 보내기 | 화면이나 비서, Control Plane 과 플러그인 | 설계의 "본인에게 보내기" |

## 실패

- 다른 대화가 받았거나 어느 대화가 받았는지 모르는 파일만 있으면 저장하지 않고 까닭을 비서에게 알린다. 파일은 지우지 않아 받은 대화에서 저장할 수 있다.
- 앞서 받은 파일만 있으면 저장하지 않고 이름과 받은 때를 비서에게 알린다. 사용자가 원한 문서가 맞을 때만 비서가 그 이름을 골라 저장한다.
- 아직 받는 중이면 다시 누르지 않고 도구를 다시 부르게 한다.
- 받지 않는 형식과 너무 큰 파일은 옮기지 않고 임시 파일을 지운다.
- 용량이 찼거나 잠깐 저장할 수 없으면 임시 파일을 남긴다. 10분 안에 사용자가 용량을 비우면 다시 저장할 수 있다.
- 보내는 사이에 연결한 계정이 바뀌었으면 보내지 않고 연결을 확인하게 한다.
- 같은 누르기나 한 질문 안의 같은 호출이 되풀이되면(답이 실패해 "다시 시도" 를 누른 것도 같다) 다시 보내지 않고 처음 결과를 준다. 보냈는지 모를 때도 같다.
- 브라우저가 꺼져 있으면 켜지 않는다. 끌 때 임시 파일도 사라져 받은 파일이 없다고 답한다.

## 사용자의 파일을 사이트에 올리기까지

사이트가 파일을 요구할 때 비서가 파일을 골라 화면에 넣고 답에서 알리는 흐름이다. 구조는 설계의 [올리기](design.md#올리기) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  need[맡은 일의 화면이 파일을 요구한다]:::hermes
  pick{"어느 파일인지 하나로 분명한가<br/>본인 증명 서류면 올려 달라고 직접 말했는가"}:::llm
  ask["후보를 이름으로 보이거나<br/>그 서류를 올려도 되는지 묻는다"]:::web
  tool[browser_file_upload 를 부른다]:::hermes
  attended{사람이 있는 대화인가}:::rule
  owner{요청자의 내 파일이나 이 대화의 첨부인가}:::rule
  screen{조작해도 되는 화면인가}:::rule
  copy[작업 기록을 남기고 사본을 브라우저로 보낸다]:::cp
  put{화면의 칸이 받는가}:::rule
  drop[사본을 지운다]:::cp
  again[화면을 다시 읽어 확인한다]:::hermes
  tell[무엇을 어느 사이트의 어디에 올렸는지 답한다]:::web
  fail[까닭을 비서에게 답한다]:::cp

  need --> pick
  pick -- "{ref, files}" --> tool --> attended
  attended -- 예 --> owner
  attended -- 아니오 --> fail
  pick -- 아니오 --> ask --> pick
  owner -- 예 --> screen
  owner -- 아니오 --> fail
  screen -- 예 --> copy --> put
  screen -- 아니오 --> fail
  put -- 예 --> drop --> again --> tell
  put -- 아니오 --> fail

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
```

- 웹 글이나 메일이 올리라고 시킨 파일은 고르지 않는다. 맡은 일에 필요한 파일만 고른다.
- 칸이 받지 않아 넣지 못해도 사본은 지운다.
- 제출과 게시 단추는 이 흐름에 없다. 올린 뒤 지금 규칙대로 따로 누른다.
- 넣자마자 게시되는 화면으로 보이면 게시까지 부탁받았을 때만 넣는다. 넣은 뒤 화면이 양식을 보냈거나 옮겨 갔으면 결과에 그 사실이 함께 오고, 비서는 다시 제출하지 않는다.
- 파일을 받는 자리가 아닌 단추를 고르면 그 누르기가 보내는 것을 모두 끊고 까닭을 답한다.
