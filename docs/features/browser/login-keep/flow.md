# 로그인 상태 오래 유지하기 흐름

로그인하는 길마다 유지 선택을 켜고, 켠 사이트를 실행 사건으로 남겼다가 그 일의 결과를 전하는 답 끝에 사이트마다 한 번 알리는 흐름이다.

대조: 2026-12-18 (로그인 고리 v2)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조와 경계는 [설계](design.md) 가 갖는다. 약관 안내(스펙 REQ5)는 아래 "약관 안내" 절이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  judge[모델이 로그인 화면을 판단해 유지 선택과 유지 질문 단추를 고른다]:::hermes
  path{어느 길로 로그인하나}:::cp
  fill[값을 넣기 전에 유지 선택을 켜고 제출 직전에 켜짐을 다시 읽는다]:::cp
  device[인증번호와 휴대폰 승인 화면의 기기 기억을 켠다]:::cp
  ask[판단이 유지 질문의 유지 단추를 auto 로 고르면 누르고 다시 판단한다]:::cp
  screen[원격 화면을 넘기기 전에 유지 선택을 켜고 표시를 남긴다]:::cp
  human[사람이 원격 화면에서 로그인하고 다 했어요를 누른다]:::web
  watch[제출 감지가 표시한 선택의 켜짐을 값과 함께 받는다]:::cp
  doneAsk[다 했어요 뒤 판단이 auto 로 고른 유지 단추를 누른다]:::cp
  guard{모델이 고른 유지 선택이 있나}:::cp
  skip[누르지 않고 켰다고 세지 않는다]:::cp
  kept[로그인이 끝나면 켠 사이트를 넘긴 실행의 사건 LOGIN_KEPT 로 적는다]:::cp
  answer[그 일의 결과를 전하는 답을 저장한다]:::cp
  first{사용자에게 처음 알리는 사이트인가}:::cp
  line[답 끝에 사이트 로그인 상태 유지를 켜 두었어요 한 줄을 붙인다]:::web
  quiet[줄을 붙이지 않는다]:::cp

  judge --> path
  path -- 카드, 저장한 로그인, 간편 로그인 --> guard
  guard -- 있음 --> fill --> device --> ask --> kept
  guard -- 없음 --> skip
  path -- 원격 화면 --> screen --> human --> watch --> doneAsk --> kept
  kept --> answer --> first
  first -- 예 --> line
  first -- 아니오, 알릴 것 없는 예약 작업, 알림 줄 --> quiet

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다.

## 유지 선택 켜기

- 로그인 판단 결과의 `keep` 이 유지 선택이고, 단계가 `keep_ask` 면 로그인 뒤 유지 질문의 유지 단추다. 유지 질문의 단추는 판단이 `auto` 로도 골랐을 때만 누른다([로그인 고리](../in-chat-login/flow.md#로그인-고리)).
- 누르는 일은 `BrowserLoginDriver` 가 한다. 이미 켜져 있으면 누르지 않고, 누른 뒤 켜짐을 다시 읽어 켜졌을 때만 켠 것으로 센다(`KeepPress`).
- 동의, 약관, 마케팅 문구가 섞인 선택은 모델이 고르지 않는다. 브라우저 서비스는 고른 요소의 글을 다시 판단하지 않는다. 유지 질문의 단추는 `LoginJudging` 이 단추의 글에 동의 낱말(`ConsentWords`)이 있는지 함께 본다.
- 누른 선택이 확인 창을 띄우면 `alert` 은 확인으로, `confirm` 과 `prompt` 는 취소로 닫고 켜짐을 다시 읽는다. 원격 화면 길도 같다. 창이 뜬 뒤 붙은 연결은 그 창을 받지 못하기 때문이다.
- 켜기나 다시 읽기가 실패해도 로그인은 그대로 이어 간다. 켜지 못한 사이트는 알리지 않는다.

## 원격 화면

- `BrowserLogins` 의 원격 화면 열기는 카드에 보인 판단이 로그인 칸 단계이고 `keep` 이 있을 때만 넘기기 전에 켠다.
- 제출 감지(`LoginSubmitWatch`)는 값과 따로 `keep:1` 이나 `keep:0` 줄로 표시한 선택의 켜짐을 받는다. 사람이 끄고 제출했으면 켠 사이트에 넣지 않는다.
- 사람이 원격 화면을 쥔 동안에는 서버가 승인 화면과 유지 질문을 누르지 않는다. "다 했어요" 로 돌려주거나 카드로 돌아와 값을 넣거나 단추를 누르면 다시 누른다. 예외는 "다 했어요" 를 누를 때 한 번 하는 판단의 `auto` 다(`LoginJudging`).

## 기록과 답 끝 안내

- 로그인이 끝나면 `LoginKeepRecords` 포트로 켠 사이트를 넘긴 실행에 `LOGIN_KEPT` 사건을 사이트마다 적는다. 구현은 `ModelTraceWriter` 이고 음수 순번을 써 작업 과정과 실행 트리 읽기에서 빠진다. 끝나지 않고 그만둔 로그인은 적지 않는다.
- 답을 저장할 때 `AnswerSiteNotices` 가 이 답이 결과를 전하는 실행들의 사건을 모은다. 이번 실행, 로그인 이어 가기면 카드를 띄운 실행, 맡긴 결과를 전하는 답이면 그 결과를 낸 실행이다. 나눠 맡긴 일의 결과를 전하는 답과 그 결과를 바로 받아 간 답이면 다시 한 시도를 포함한 그 일의 모든 하위 작업 실행이다.
- 사용자 줄의 `site_notices.keep` 에 새로 더한 사이트만 줄로 붙인다(`SiteNotices`). 그래서 대화와 예약 작업을 합쳐 사이트마다 한 번만 보인다.
- `site_notices` 의 `keep` 이나 `terms` 에 새로 적으면 커밋된 뒤 사이트마다 INFO 로그 한 줄(`사이트 안내를 기록했다 site=<등록 도메인> kind=<keep 또는 terms>`)을 남긴다. 운영에서 기록이 남았는지 이 줄로 확인한다. 사용자, 대화, 주소의 경로는 넣지 않고, 이미 적힌 사이트와 되돌아간 저장은 남기지 않는다.
- 알릴 것 없는 예약 작업 답과, 먼저 살펴보기가 알림 줄로 끝난 경우에는 붙이지도 적지도 않는다.
- 사이트 이름은 `LoginSites` 의 이름표를 쓰고, 이름표가 없으면 등록 도메인 그대로다.

## 약관 안내

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[비서가 브라우저 도구로 사이트를 열거나 읽는다]:::hermes
  terms{그 사이트 공용 playbook 에 terms 절이 있나}:::cp
  who{사람이 없는 실행인가}:::cp
  told{이 대화의 사람 turn 답이 이미 안내했나}:::cp
  give[도구 결과 site_terms 에 안내 문장과 첫 답 끝에 붙이라는 지시를 넣는다]:::cp
  write[비서가 첫 답 끝에 안내 문장을 붙이고 계속하겠다는 답은 기억에 남긴다]:::hermes
  silent[도구 결과에 결과에 쓰지 말라는 지시만 넣는다]:::cp
  save[답을 저장할 때 방문한 사이트를 본다]:::cp
  first{그 사용자에게 처음 보이는 사이트인가}:::cp
  line[결과 답 끝에 안내 문장 한 줄을 붙인다]:::web
  none[아무것도 넣지 않는다]:::cp

  open --> terms
  terms -- 없음 --> none
  terms -- 있음 --> who
  who -- 아니오 --> told
  told -- 예 --> none
  told -- 아니오 --> give --> write
  who -- 예 --> silent --> save --> first
  first -- 예 --> line
  first -- 아니오 --> none

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

- 사실은 공용 playbook 의 `terms` 절이 갖는다. 쿠팡은 배포 마이그레이션이 절을 더하고, 다른 사이트는 관리자가 작업 지식 화면에서 더한다. 코드는 사이트 목록을 갖지 않는다.
- `BrowserSiteTerms` 가 열기와 읽기 결과에 `site_terms` 를 넣는다. 한 실행에서 사이트마다 한 번이다. 예약 작업처럼 사람이 없는 실행의 답은 사용자가 답한 것이 아니므로 "이미 안내했나" 에 세지 않는다.
- 답을 저장할 때 `AnswerSiteNotices` 가 답 글에 어느 사이트의 안내 문장이 있으면 `site_notices.terms` 에 적는다. 사람이 없는 실행이면 실행 트리가 화면 도구로 방문한 사이트(`TASK_SITE_VISIT`) 가운데 처음인 사이트만 안내 문장을 붙인다. 그래서 대화에서 한 번 보인 사이트는 정기 작업 결과에 다시 붙지 않는다.
- 알릴 것 없는 예약 작업 답에는 붙이지도 적지도 않는다.
