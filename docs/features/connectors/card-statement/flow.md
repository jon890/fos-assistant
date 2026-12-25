# 카드 이용 내역을 읽어 가계부에 넣는 흐름

매주 온 할 일을 누른 때부터 카드사에 로그인해 내역을 읽고, 새 거래를 가계부에 넣고 결과를 답할 때까지의 흐름이다.

대조: 2026-12-25 (main 1355e3af)

"바꿀 흐름" 가운데 할 일의 시작 글과 시작 요청, "지금 하기" 단추만 구현했다. 나머지는 아직이다. 요구와 결정은 [스펙](spec.md), 경계와 데이터는 [설계](design.md)가 갖는다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  sched[예약 작업이 할 일을 남긴다]:::cp
  todo[할 일 카드: 받아들이기, 끝냄, 고치기]:::web
  ask{사람: 대화에 직접 부탁한다}:::human
  open[비서: 내 브라우저로 카드사를 연다]:::hermes
  login[로그인 카드나 화면 열기]:::web
  person{사람: 로그인한다}:::human
  store{서버 규칙: 사이트별 저장 스위치가 켜져 있는가}:::rule
  save[넣은 값을 묻지 않고 저장한다]:::cp
  read[비서: 화면 글을 읽는다]:::hermes
  same{LLM: 같은 날짜와 금액의 지출이 있는가}:::llm
  add[가계부: 지출을 한 건씩 넣는다]:::plugin
  dup[가계부: 같은 거래를 다시 넣으면 두 건이 된다]:::plugin

  sched --> todo
  todo -- 시작 단추가 없다 --> ask
  ask --> open --> login --> person --> store
  store -- "켜짐. 처음 쓰는 사이트도 켜짐" --> save --> read
  store -- 꺼짐 --> read
  read --> same
  same -- "{날짜, 금액, 가맹점}" --> add
  add -- 다음 주에 겹쳐 읽음 --> dup

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 바꿀 흐름

마름모의 색은 판단하는 쪽이다. 남색은 서버 규칙, 주황은 LLM, 회색은 사람이다. 점선 칸은 새로 만들 자리다. 빨간 화살표는 서버 규칙이 LLM 판단을 덮어쓰는 길이다. 가계부의 분류도 가계부 서버의 규칙이라 남색이다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  sched[주 1회 예약 작업: 할 일만 남기고 끝난다]:::cp
  todo[할 일 카드: 예약 작업에 저장해 둔 시작 글과 지금 하기]:::future
  press{사람: 지금 하기를 누른다}:::human
  fresh[기본 대화의 새 사용자 메시지로 시작한다]:::future
  way{LLM: 작업 지식과 읽은 기록을 보고 카드사마다 방법과 기간을 고른다}:::llm
  mail[Gmail 플러그인: 내역 메일 본문을 읽는다]:::plugin
  site[비서: 내 브라우저로 카드사를 연다]:::hermes
  mark{서버 규칙: 승인된 작업 지식에 저장 안 함 표시가 있는가}:::rule
  fin{LLM: 로그인 화면이 금융 사이트인가}:::llm
  login[로그인 카드: 앱 QR, 짧은 코드, 화면 열기]:::web
  person{사람: 앱에서 승인하거나 직접 넣는다}:::human
  wipe[값을 저장하지 않고, 다시 묻지도 않는다]:::future
  page{LLM: 이 화면은 읽어도 되는 조회 화면인가}:::llm
  back[열지 않고 조회 화면으로 돌아간다]:::hermes
  blocked[그 카드사를 멈추고 날짜와 까닭을 기억에 남긴다]:::future
  guard{서버 규칙: 결제와 이체 확정, 비밀번호와 인증번호 칸인가}:::rule
  refuse[서버가 막는다. 이번에는 그 카드사를 그만 읽는다]:::cp
  rows[비서: 구매는 정한 기간, 취소는 적어도 최근 30일을 읽는다]:::hermes
  submit[가계부: 날짜 단위로 나눠 등록 도구에 보낸다]:::future
  sort{서버 규칙: 가계부가 거래마다 분류한다}:::rule
  add[새 거래: 지출이나 할부로 넣는다]:::future
  skip[이미 있음: 새로 넣지 않는다]:::future
  askuser[애매한 거래만 카드 하나로 묻는다]:::web
  choose{사람: 같은 구매, 다른 구매}:::human
  resend[가계부: 답을 담아 같은 거래를 다시 보낸다]:::future
  own{LLM: 딸린 기록 맞추기가 이미 물은 취소인가}:::llm
  made{LLM: 카드 내역으로 넣은 지출인가}:::llm
  askcancel{사람: 카드 하나에 모인 취소에 답한다}:::human
  fix[가계부: 지출을 지우거나 돌려받은 금액을 적는다]:::future
  close[가계부: 끝난 취소를 끝냄으로 알린다]:::future
  keep[읽은 날과 다시 읽을 날을 기억에 남긴다]:::future
  done[카드마다 읽은 기간과 결과를 답한다]:::hermes

  sched --> todo --> press --> fresh --> way
  way -- "{카드사, 방법: 메일, 기간}" --> mail --> submit
  way -- "{카드사, 방법: 브라우저, 기간}" --> site --> mark
  way -- "{카드사, 방법: 없음, 까닭}. 멈춘 카드사도 같다" --> done
  mark -- "표시 있음: 저장 안 함" --> login
  mark -- 표시 없음 --> fin
  fin -- "{value_saving: never}. 답이 없어도 같다" --> login
  login --> person --> wipe --> page
  page -- "{조회 화면, 거래}" --> rows
  page -- "{금지 화면}" --> back --> page
  page -- "{차단 안내}" --> blocked --> done
  page -- 누르기나 넣기 --> guard
  guard -- 그렇다 --> refuse --> keep
  guard -- 아니다 --> page
  rows --> submit --> sort
  sort -- 새 거래 --> add --> keep
  sort -- 이미 있음, 끝난 취소 --> skip --> keep
  sort -- 같은 구매인지 정할 수 없음 --> askuser --> choose
  choose -- 답함 --> resend --> keep
  choose -- 답하지 않음 --> keep
  sort -- "취소, 원래 거래를 찾음" --> own
  sort -- "취소, 원래 거래를 못 찾음. 넣지 못한 구매도 없음. 답에 알린다" --> close
  sort -- "취소, 원래 거래를 못 찾음. 넣지 못한 구매가 있음. 다음에 다시 본다" --> keep
  sort -- "제외: 원화 미정, 읽기 불확실" --> keep
  own -- "{묻지 않음}" --> made
  made -- 그렇다 --> fix
  made -- 아니다. 모를 때도 같다 --> askcancel
  own -- "{이미 답함}" --> close
  own -- "{답을 기다리는 중}" --> keep
  askcancel -- 맞추기 --> fix --> close
  askcancel -- 그대로 두기 --> close
  askcancel -- 답하지 않음 --> keep
  close --> keep
  keep --> done

  linkStyle 9,21 stroke:#dc2626,stroke-width:2px

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

금융 사이트가 아니라는 답(`allowed`)이면 지금처럼 저장한다. 카드사에서는 나오지 않아야 하는 답이라 그림에서 뺐다.

저장한 로그인이 없으면 화면을 판단하기 전에 아이디와 비밀번호 칸 카드가 먼저 뜰 수 있다. 이 카드는 저장 여부를 단정하지 않고, 값은 화면을 판단한 뒤에 저장하거나 지운다.

| 단계 | 맡는 층 | 소유 문서 |
| --- | --- | --- |
| 매주 알리기 | Control Plane | [예약 작업](../../proactive/schedule/flow.md) |
| 할 일에서 시작하기 | 화면, Control Plane | [할 일](../../proactive/attention/flow.md), [설계](design.md)의 "할 일에서 시작하기" |
| 카드사마다 방법과 기간 고르기 | Hermes | [작업 지식](../../memory/task-knowledge/flow.md), [설계](design.md)의 "읽는 기간과 읽은 기록" |
| 로그인하고 하던 일로 돌아오기 | 화면, Control Plane | [대화 안 로그인](../../browser/in-chat-login/flow.md) |
| 넣은 값을 저장하지 않기 | 화면, Control Plane | [설계](design.md)의 "금융 사이트의 로그인 값" |
| 조회 화면만 읽기 | Hermes, 브라우저 서비스 | [내 브라우저 조작](../../browser/agent-browser/flow.md), [설계](design.md)의 "금지 화면" |
| 메일로 읽기 | 플러그인 | [Gmail 플러그인](../gmail-connector/README.md) |
| 거래 넣기, 묻기, 취소 맞추기 | 가계부 플러그인, Hermes | [설계](design.md)의 "거래를 가계부에 넣기" |

## 멈춤과 실패

- **다른 답이 도는 중에 지금 하기를 누름**: 시작 글이 대기 말풍선 하나로 기다렸다가 그 답이 끝난 뒤 새 메시지로 시작한다.
- **로그아웃됨**: 카드사는 10분쯤이면 로그아웃한다. 하루를 다 읽은 날의 거래까지 먼저 가계부에 넣고 로그인 카드를 다시 띄운다. 거래 번호가 있어 다시 읽어도 두 번 들어가지 않는다.
- **로그인하지 않음**: 로그인 카드를 그만두면 그 카드사만 건너뛰고 읽지 못한 날로 남긴다. 할 일은 열린 채 남는다.
- **차단이나 비정상 접근 안내**: 그 카드사를 멈춘다. 사용자가 다시 하라고 말할 때까지 다음 주에도 열지 않는다.
- **보안 프로그램 요구**: 우회하지 않고 그 카드사를 이번에 읽지 못했다고 답한다.
- **끝까지 읽지 못함**: 하루를 다 읽은 날의 거래만 넣고 읽은 날짜까지만 말한다. 나머지 기간에 거래가 없다고 하지 않는다.
- **가계부가 답하지 않음**: 넣었는지 모르면 같은 거래를 그대로 다시 보낸다. 이미 저장된 거래는 "이미 있음" 으로 돌아온다. 카드 거래를 받는 도구가 없어 지금 있는 지출 도구로 넣을 때는 가계부를 다시 읽어 없을 때만 넣는다.
- **물음에 답하지 않음**: 새 거래는 이미 들어가 있다. 묻던 거래는 넣지 않고, 다음에 그날부터 다시 읽어 다시 묻는다. 묻던 취소도 끝냄으로 알리지 않고 그 날짜를 남겨 다음에 다시 묻는다.
