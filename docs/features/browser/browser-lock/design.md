# 브라우저 잠금 기술 설계

스펙은 [spec.md](spec.md)(사용자 확인 2026-12-08)다. 이 문서는 PR1(backend 와 Hermes 도구 안내)과 PR2(web 과 그 API)의 경계와 상세를 갖는다.
지금 코드에는 탭마다 판정하는 "에이전트가 쥔 탭"과 비서끼리의 차례 줄이 따로 있다. 앞의 것은 [browser-cowork 설계](../browser-cowork/design.md) 의 "PR2 에이전트가 쥔 탭" 이, 뒤의 것은 [큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 "브라우저 차례" 절이 갖는다.
이 설계는 그 둘 위에 "브라우저의 주인" 판정 하나를 둔다.
결정의 이유와 기각한 대안은 [ADR-20261208 / browser-owner](../../../adr/ADR-20261208-browser-owner.md) 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 새 부품 `BrowserOwnership` 이 사용자마다 주인(비서, 승인한 실행, 사람, 없음)을 답한다. 원격 화면의 입력은 탭마다가 아니라 주인으로 막는다. PR1 은 주인이 비서나 승인한 실행일 때, PR2 는 사람이 아닐 때 막는다. 아래 "주인 판정", "원격 화면의 입력" |
| REQ2 | PR2. 화면 사건 `owner` 와 `GET /api/v1/browser` 의 `owner` 로 띠를 그린다. PR1 동안은 주인이 비서면 `tabs` 사건의 모든 탭에 `agent` 를 참으로 보내 지금 띠가 그대로 뜬다. 아래 "PR2 화면과 API" |
| REQ3 | 새 부품 `BrowserWorkTabs` 가 비서 일마다 지금 탭 하나를 기억하고, `browser_tab_open` 이 그 일의 탭이 있으면 새 탭 대신 주소를 바꾼다. 새 창과 사람 탭은 그 지금 탭을 옮긴다. 아래 "비서 일의 탭" |
| REQ4 | `BrowserWorkTabs` 가 차례를 쥔 일이 만든 탭을 그 일에 붙여 두고, 일이 끝나면 지킬 탭(넘기기, 승인 카드, 보여 주려고 남긴 탭)을 빼고 닫는다. 지킬 탭은 지킴이 풀릴 때 닫는다. 아래 "탭을 닫는 때" |
| REQ5 | 넘기기 카드가 열리면 사람 차지다. 주인 판정이 열린 카드를 읽고, 카드를 띄운 일은 줄의 "맡아 둔 자리" 로 옮겨 카드를 마치면 먼저 다시 쥔다. 아래 "사람 차지의 원천", "맡아 둔 자리" |
| REQ6 | 가져오기가 줄의 쥔 쪽을 "가져간 일" 로 표시한다. 그 일의 다음 브라우저 호출은 차례 청하기에서 멈추고 Control Plane 이 그 실행의 `HUMAN_BROWSER` 넘기기를 적는다. 도는 플러그인 연결은 지금처럼 4423 으로 닫힌다. 아래 "가져오기와 멈춤" |
| REQ7 | 돌려주기가 사건을 내고 `connector` 가 열린 `HUMAN_BROWSER` 넘기기와 열린 넘기기 카드를 마친다. 대화의 답은 정해 둔 글을 그 대화의 대기 메시지로 넣고, 하위 작업은 넘기기를 닫아 지금처럼 이어 간다. 아래 "돌려주기와 이어 가기" |
| REQ8 | 사람 차지 동안 줄은 차례를 주지 않고, 청한 일은 사유 "사람" 으로 줄에 선다. 하위 작업은 브라우저 대기로, 그 밖의 실행은 `browser_turn_wait` 로 기다린다. 아래 "차례 줄의 바뀜" |
| REQ9 | 지금 차례 줄 그대로이고 기다림 글만 `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건` 으로 바꾼다 |
| REQ10 | 기다림 상한 10분(`assistant.browser-turn.give-up-after`). 답 안에서 기다리는 실행은 실행의 남은 시간이 1분 아래로 떨어지면 먼저 포기한다. 아래 "기다림과 포기" |
| REQ11 | 브라우저를 쓰는 승인을 누르면 승인 실행이 열쇠 `action:<공개 번호>` 로 줄에 선다. 차례가 오면 그때 지금 승인 경로를 돈다. 아래 "승인한 실행의 줄 서기" |

## 책임과 경계

| 모듈 | 갖는 것 |
| --- | --- |
| `browser` | 주인 판정(`BrowserOwnership`), 차례 줄(`BrowserTurns`), 사람 잠금 칸(`BrowserHumanHold`), 로그인 잠금(`BrowserLoginHold`), 비서 일의 탭(`BrowserWorkTabs`), 화면의 입력 막기, 중계의 거절. 주인이 바뀐 사건 `BrowserOwnerChanged`, 가져오기와 돌려주기 사건 |
| `connector` | 넘기기 카드와 승인 줄. 열린 넘기기 카드가 브라우저를 사람에게 넘겼는지를 `browser` 의 포트로 답한다. 돌려주기 사건을 듣고 멈춘 일을 이어 간다. 승인한 실행의 줄 서기(`BrowserQueuedApprovals`) |
| `mcp` | 비서 도구의 차례 청하기(`BrowserTurnRequests`), 가져간 일의 멈춤 결과, `browser_turn_wait` 의 포기, 탭 하나 규칙과 `browser_tab_keep` |
| `orchestration` | 하위 작업의 브라우저 대기와 이어 가기. 포기한 브라우저 대기는 다시 세우지 않는다 |
| `chat` | 돌려주기의 정해 둔 글을 대기 메시지로 받아 다음 turn 을 연다(지금 `PendingMessageService` 와 `NextTurnDispatcher`) |
| web | PR2. 띠, 보기 전용, 돌려주기 단추, 기다림 글, 열어 둔 탭 카드 |

의존 방향은 지금 그대로다. `browser` 는 `connector`, `orchestration`, `chat` 을 모르고 포트와 사건으로만 닿는다.
새 서비스나 새 테이블은 없다. 비서의 주인 표시와 탭은 메모리, 사람 차지는 지금 저장하는 자리 그대로다(스펙 DECISION21).

## 인터페이스와 데이터

### 주인 판정

```text
BrowserOwnership.owner(userId) =
  사람 차지(아래 셋 가운데 하나)                         → HUMAN
  차례 줄의 쥔 쪽이 승인 열쇠이고 가져오기를 막는 실행이다
    또는 BrowserApprovedRuns.running(userId)             → APPROVED
  차례 줄의 쥔 쪽이 있다(비서 일, 가져올 수 있는 승인)     → AGENT
  그 밖                                                  → NONE
```

| 사람 차지의 원천 | 읽는 곳 | 풀리는 때 |
| --- | --- | --- |
| 가져오기 | `user_browser.human_held_at`(지금 칸) | 돌려주기, 브라우저 끄기와 상태 맞추기. 10분 풀림은 없앤다(스펙 DECISION30) |
| 로그인 카드 | `BrowserLoginHold.held(userId)`(지금 메모리의 로그인 잠금) | 로그인 끝, 카드 닫기, 지금의 10분 |
| 그 밖의 넘기기 카드 | 새 포트 `BrowserHumanCards.open(userId, since)`. `connector` 의 `ConnectorBrowserHumanCards` 가 구현한다 | 카드가 닫힐 때(다 했어요, 닫기, 결제 두 단추, 새 메시지, 승인 줄의 끝) |

- **넘기기 카드의 범위**: 이번 켜기(`started_at`) 뒤에 생긴, 대화가 있는 열린 넘기기 가운데 단계가 `LOGIN`, `HUMAN_BROWSER`, `CONNECTION` 이 아닌 것이다. `LOGIN` 은 로그인 잠금이 같은 뜻을 더 정확히 갖는다(카드가 열려 있어도 10분이 지나면 다음 일이 쓴다는 지금 경계). `HUMAN_BROWSER` 는 가져오기의 결과라 가져오기 칸이 갖고, `CONNECTION` 은 브라우저를 넘기지 않는다. 범위는 지금 `BrowserWaitDemand` 의 "이번 켜기 뒤의 열린 화면 넘기기" 와 같다.
- **승인한 실행의 두 모양**(스펙 DECISION36): 가져오기를 막는 실행은 지금 `BrowserApprovedRuns` 의 범위(브라우저를 쓰는 `FINANCIAL`, `PURCHASE` 줄의 `EXECUTING`) 그대로다. 그 밖의 승인 실행(글 저장 같은 플러그인 승인, 화면 조작 카드)은 줄에서 승인 열쇠로 쥐어도 주인을 `AGENT` 로 답한다. 띠가 "에이전트가 쓰는 중이에요" 이고 가져올 수 있다. 비서 일이 `approval_resume` 으로 구매를 이어 가는 동안은 쥔 쪽이 비서 일이지만 DB 의 `EXECUTING` 줄이 있어 `APPROVED` 다.
- **빠른 판정**: 원격 화면의 입력은 입력마다 판정한다. 비서와 승인 실행은 차례 줄의 메모리라 바로 읽는다. 사람 차지는 DB 를 읽으므로 `BrowserOwnership` 이 사용자마다 마지막 판정을 메모리에 두고, 주인이 바뀌는 자리(가져오기, 돌려주기, 넘기기 기록과 닫힘, 로그인 잠금, 끄기)가 `BrowserOwnerChanged` 사건으로 다시 읽게 한다. 화면의 탭 확인(2초)도 다시 읽는다. 메모리에 판정이 없으면 그 자리에서 읽는다.
- **사건** `BrowserOwnerChanged(userId)`: 커밋 뒤에 낸다. 열린 화면이 띠 값을 바로 보내고, 차례 줄이 쥔 쪽을 맡아 둔 자리로 옮기거나 줄을 다시 움직인다.

### 원격 화면의 입력

`BrowserScreenSession.input` 의 막기를 탭마다의 `BrowserAgentTabs.held` 에서 주인으로 바꾼다. 탭 고르기(`tab`)와 크기(`resize`), 두 손가락 확대(웹 안의 일)는 늘 된다.

| 주인 | PR1 | PR2 |
| --- | --- | --- |
| `AGENT`, `APPROVED` | 버린다 | 버린다 |
| `HUMAN` | 보낸다 | 보낸다 |
| `NONE` | 보낸다(지금처럼) | 버린다(스펙 DECISION27) |

- **시작 주소**(`/browser?url=`): 화면을 열 때 주는 주소도 같은 표를 따른다. 막히면 주소로 가지 않고 첫 탭에 붙기만 한다. 지금의 "첫 탭이 쥔 탭이면 새 탭에서 연다" 는 없앤다. 잠금이 브라우저 전체라 새 탭도 입력과 같다.
- **`BrowserAgentTabs` 의 남는 몫**: 입력 막기에서는 빠지지만 비서가 지금 붙은 탭을 아는 데 계속 쓴다. 그 탭의 FHD 크기 덮어쓰기, 화면이 따라가는 탭, 회수가 지우는 기록은 그대로다.
- **PR1 의 띠 호환**(스펙 DECISION20): `tabs` 사건의 `agent` 는 PR1 부터 "주인이 `AGENT` 나 `APPROVED` 다" 로 모든 탭에 같은 값이다. 지금 웹은 지금 탭의 `agent` 로 "에이전트가 쓰는 중이에요" 띠와 "직접 할게요" 를 보이므로, 사람이 다른 탭으로 옮겨도 띠가 남는다. `hold` 사건의 `approved` 는 주인이 `APPROVED` 일 때 참이다.

### 중계와 비서 도구의 거절

- **중계**(`BrowserGateway.open`, `watchHuman`, `created`): 지금 `BrowserHumanHold.held` 로 거절하던 자리를 `BrowserOwnership.human(userId)` 로 바꾼다. 넘기기 카드가 열린 동안에도 423 과 4423 이다. 넘기기 카드가 열리는 순간에도 가져오기처럼 열린 중계 연결을 닫는다(`BrowserHumanHold.kick` 을 사건에서 부른다).
- **Control Plane 브라우저 도구**(`BrowserTabControl`, `BrowserPageActs`, `BrowserHtmlRead`): `holds.held` 를 같은 판정으로 바꾼다.
- **카드에서 사람이 하는 로그인**(스펙 DECISION19): 로그인 카드의 요청(아이디와 비밀번호 넣기, 화면 조작, 다시 시도, 방법 고르기)이 부르는 `LoginFill`, `LoginElements`, `BrowserLoginDriver` 의 사람 잠금 확인을 뺀다. 카드는 사람 차지 동안에만 열리고, 사람이 누른 것이다. 비서의 저장 로그인 다시 로그인(`BrowserRelogin`)은 비서 일이 부르므로 사람 차지면 지금처럼 건너뛴다.
- **되살리기**(진행 중인 버그 수정 [#1513](https://github.com/jon890/fos-assistant/pull/1513) 의 `UserBrowserRevival`): 지금 "사람이 쥐고 있다" 면 다시 켜지 않는 자리를 사람 차지 판정으로 넓힌다. 되살리기는 비서 도구가 부르므로 사람 차지 동안은 부를 일이 없고, 이 확인은 방어다.

### 차례 줄의 바뀜

`BrowserTurns` 는 사용자마다 쥔 쪽 하나와 기다리는 줄을 메모리에 두는 지금 구조를 그대로 쓰고, 칸 셋을 더한다.

| 칸 | 뜻 |
| --- | --- |
| `reserved` | 맡아 둔 자리. 사람 차지 때문에 브라우저를 놓은 일이다(가져간 일, 넘기기 카드를 띄운 일). 사람 차지가 끝나면 기다리는 줄보다 먼저 쥔다(스펙 DECISION25). 하위 작업은 열쇠로, 대화의 답은 대화 번호로 맡는다 |
| `approvals` | 기다리는 승인한 실행. 맡아 둔 자리 다음, 기다리는 비서 일보다 앞이다(스펙 DECISION28) |
| `since` | 열쇠마다 처음 기다리기 시작한 시각. 상한을 센다 |

**사람 차지 동안**(`BrowserOwnership.human` 이 참):

- 줄은 쥔 쪽에 차례를 주지 않는다(`promote` 를 하지 않는다). 쥔 쪽이 있었으면 그 열쇠를 맡아 둔 자리로 옮기고 쥔 쪽을 비운다.
- 청한 열쇠는 답 `HUMAN` 으로 기다리는 줄에 선다. 앞에 선 수는 세지 않는다.
- 가져간 일로 맡은 열쇠가 청하면 아래 "가져오기와 멈춤" 의 `TAKEN` 이다. 넘기기 카드를 띄워 맡은 열쇠가 청하면 `HUMAN` 으로 기다린다. 카드를 띄운 실행은 부탁한 뒤 짧게 끝나므로 보통 부를 일이 없다.

**사람 차지가 끝나면**(`BrowserOwnerChanged` 를 받은 줄이 `human` 이 거짓임을 본다): 맡아 둔 자리, 승인, 기다리는 비서 일의 차례로 쥔 쪽을 고르고 `BrowserTurnGranted` 를 낸다. 지금 `promote` 와 같다.

**답의 사유**(`BrowserTurnAnswer`): 지금 `granted`, `ahead` 에 `reason`(`OTHER`, `HUMAN`, `TAKEN`, `GAVE_UP`)을 더한다.

| 사유 | 하위 작업 | 그 밖의 실행 | 작업 과정과 줄의 글 |
| --- | --- | --- | --- |
| `OTHER` | 지금처럼 멈췄다가 브라우저 대기 | 지금처럼 `browser_turn_wait` | `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건`(스펙 DECISION12). 로그인 잠금은 사람 차지라 이 사유가 아니다 |
| `HUMAN` | 같다 | 같다 | "브라우저를 돌려주시면 이어 할게요" |
| `TAKEN` | 그 실행을 멈춘다 | 같다 | 아래 "가져오기와 멈춤" |
| `GAVE_UP` | 아래 "기다림과 포기" | 같다 | 같다 |

**없애는 것**: 로그인 카드가 차례를 5분 쥐는 `login-hold` 와 그 뒤 순서를 바꾸는 `lapsed`, 로그인 잠금이 쥔 쪽을 막는 `lockedByOtherLogin` 을 없앤다. 로그인 카드가 열린 동안은 로그인 잠금이 사람 차지라 줄 전체가 멈추고, 카드를 띄운 일은 맡아 둔 자리에 있다가 로그인을 마치면 먼저 쥔다(스펙 REQ5, DECISION16). 받은 차례를 쓰기까지 하위 작업이 기다리는 시간은 지금 `login-hold` 값(5분)을 새 이름 `subtask-start-hold` 로 남긴다. `grant-hold`(1분)는 그대로다.

**열쇠의 상태**(포트 `BrowserTurnHolders.HolderState`): 지금 `LOGIN` 을 `HANDED` 로 넓히고 `IDLE` 을 더한다.

| 상태 | 뜻 | 줄이 하는 일 |
| --- | --- | --- |
| `ACTIVE` | 실행 중이거나 곧 실행한다 | 자리를 지킨다 |
| `HANDED` | 그 일이 띄운 브라우저 넘기기 카드(`HUMAN_BROWSER` 포함)가 열려 있다 | 쥔 쪽이면 맡아 둔 자리로 옮긴다. 맡아 둔 자리를 지킨다 |
| `IDLE` | 하위 작업이 질문이나 승인을 기다리며 `PAUSED` 다 | 쥔 쪽이면 놓는다. 그 일의 탭은 닫지 않는다 |
| `GONE` | 끝났다(답이 끝남, 실패, 중지, 하위 작업의 끝 상태, 승인 실행의 끝) | 놓고 줄과 맡아 둔 자리에서 뺀다. `BrowserWorkTabs.ended` 를 부른다 |

`ConnectorBrowserTurnHolders` 가 지금처럼 저장소만 읽어 답한다. 하위 작업 `PAUSED` 는 열린 브라우저 넘기기가 있으면 `HANDED`, 아니면 `IDLE` 이다. 대화의 답은 트리가 돌면 `ACTIVE`, 끝났는데 트리의 열린 브라우저 넘기기가 있으면 `HANDED`, 아니면 `GONE` 이다. 승인 열쇠는 그 줄이 `EXECUTING` 이면 `ACTIVE`, 아니면 `GONE` 이다. 포기 상한이 지난 `BROWSER_WAIT` 하위 작업은 `GONE` 이다.

### 가져오기와 멈춤

```text
POST /api/v1/browser/takeover
  BrowserHumanHold.takeOver: 지금 판정(승인한 실행이면 BROWSER_APPROVAL_RUNNING) 뒤 human_held_at 을 적는다
  BrowserTurns.takenOver(userId): 쥔 쪽이 있으면 그 열쇠를 맡아 둔 자리에 "가져간 일" 로 둔다
  열린 중계 연결을 4423 으로 닫는다(지금). BrowserOwnerChanged
가져간 일의 다음 브라우저 호출
  Control Plane 도구(BrowserToolAccess.turn)와 플러그인 판정(BrowserTurnRequests) → 답 TAKEN
    Control Plane 이 그 실행의 HUMAN_BROWSER 넘기기를 적는다(탭은 그 일의 지금 탭, 없으면 탭 없이)
    도구의 답: 사람이 브라우저를 쓰는 중이라 멈춘다. 돌려줄 때까지 브라우저를 다시 부르지 않고 짧게 끝낸다
  이미 도는 플러그인 연결: 지금처럼 4423 → 플러그인이 human_browser 넘기기를 낸다
```

- **브라우저 호출이 없을 때 가져가면**(스펙 DECISION23): 서버는 답을 끊지 않는다. 그 일이 브라우저를 다시 부르지 않고 끝나면 맡아 둔 자리는 `GONE` 으로 빠지고, 돌려주기는 주인만 없음으로 바꾼다.
- **넘기기를 적는 자리**: 플러그인 판정에서 멈추면 플러그인이 넘기기를 내지 못하므로 Control Plane 이 `ConnectorHandoffs.record` 로 적는다. 한 실행 트리에 열린 `HUMAN_BROWSER` 넘기기는 하나만 둔다. 플러그인이 같은 실행에서 이미 냈으면 다시 적지 않는다. 알림은 지금 규칙(회수한 대화가 아니면 알림, 스펙 DECISION26) 그대로다.
- **하위 작업**: 그 실행이 끝나면 열린 `HUMAN_BROWSER` 넘기기 때문에 지금처럼 `PAUSED`(확인 필요)다. 상태는 `HANDED` 라 맡아 둔 자리를 지킨다.
- **가져올 수 있는 승인 실행**(스펙 DECISION36): 화면 조작 카드는 지금처럼 `taken_over` 로, 플러그인 승인은 4423 으로 남은 단계가 멈춘다. 결과는 지금처럼 알림 줄로만 남고 이어 갈 일이 아니라 맡아 둔 자리에 두지 않는다.

### 돌려주기와 이어 가기

```text
POST /api/v1/browser/give-back            (대화 패널, /browser, 멈춘 일의 카드가 모두 이것을 부른다)
  BrowserHumanHold.giveBack: human_held_at 을 비운다(지금)
  사건 BrowserGivenBack(userId)를 커밋 뒤에 낸다
connector 의 BrowserGiveBackResumer 가 듣는다
  1. 열린 HUMAN_BROWSER 넘기기(브라우저 켜기와 상관없이)마다
     하위 작업: 넘기기를 DONE 으로 닫는다 → 지금 ConnectorSubtaskResumeListener 가 메시지 없이 이어 간다
     대화의 답: 넘기기를 DONE 으로 닫고, 정해 둔 글을 그 대화의 대기 메시지로 넣는다(PendingMessageService.enqueue, tryNext)
  2. 이번 켜기 뒤의 열린 브라우저 넘기기 카드마다(스펙 DECISION31)
     그 카드의 "다 했어요" 와 같은 길로 닫는다(HandoffButtons). 결제 카드는 "결제했어요" 의 길이다
     로그인 카드는 로그인 기록을 끝내고 "다 했어요" 처럼 이어 간다
  3. BrowserOwnerChanged → 줄이 맡아 둔 자리부터 차례를 준다
```

- **정해 둔 글**: "내 브라우저를 돌려줬어요. 멈춘 단계부터 이어서 해 주세요."(스펙 REQ7). 지금 웹이 보내던 글을 서버가 넣는다. PR1 이 대화 패널의 웹 쪽 글 보내기를 지운다. 두 쪽이 함께 보내면 글이 두 번 간다.
- **대화의 답이 맡은 자리를 물려받는 방법**: 맡아 둔 자리는 대화의 답을 대화 번호로 맡는다. 그 대화의 새 turn 열쇠가 처음 청하면 그 자리를 받는다. 돌려주기의 글로 열린 turn 이든 사람이 그사이 보낸 새 글의 turn 이든 같다(스펙 DECISION32). 지금 로그인 이어 가기가 쓰는 `handOver` 와 같은 결과이고, 대화 번호로 맡으므로 서버가 다시 뜬 뒤 1번이 맡아 둔 자리를 다시 만들 때도 쓴다.
- **멈춘 답 뒤에 새 글이 왔을 때**(스펙 DECISION32): 지금 규칙대로 사람이 그 대화에 글을 보내면 열린 넘기기가 닫힌다. 그래서 1번에 그 카드가 없고 글을 넣지 않는다. 새 글의 turn 이 사람 차지 동안 `HUMAN` 으로 기다리다 맡아 둔 자리를 받는다.
- **맡아 둔 자리의 수명**: 사람 차지가 끝난 뒤 그 자리가 쥔 쪽이 되고 지금 `grant-hold`(하위 작업은 `subtask-start-hold`) 안에 청하지 않으면 놓는다. 이어 가는 turn 이 대화 잠금이나 배포 중 받지 않기로 늦게 열려도 자리를 오래 쥐지 않는다.
- **서버가 다시 뜬 뒤**: 맡아 둔 자리는 메모리라 사라진다. 돌려주기는 1번과 2번을 DB 의 넘기기로 고르므로 이어 가기는 그대로 되고, 순서만 기다리던 일과 같은 줄 끝이 된다.
- **탭이 사라졌으면**(스펙 DECISION34): 이어 가는 일이 `unknown_tab` 이나 `browser_restarted` 를 받고 새 탭을 연다. "탭이 사라졌으면 새 탭으로 할 수 있는 데부터 다시 하고 처음부터 다시 했다고 알린다" 를 도구 안내에 둔다.

### 비서 일의 탭

새 부품 `browser.application.BrowserWorkTabs`(메모리, 브라우저마다):

| 칸 | 뜻 |
| --- | --- |
| 탭의 주인 열쇠 | 비서 일이 만든 탭이 어느 차례 열쇠의 것인가. 사람이 만든 탭은 없다 |
| 열쇠의 지금 탭 | 그 일이 지금 쓰는 탭 하나 |
| 닫을 탭 | 끝난 일의 탭 가운데 지킴 때문에 아직 닫지 못한 것 |
| 남긴 탭 | 보여 주려고 남긴 탭. 어느 일의 것도 아니다 |

- **탭을 붙이는 때**: 중계의 `/json/new`(`BrowserGateway.created`), Control Plane 도구의 탭 열기, 그 탭이 연 새 탭(지금 `BrowserAgentTabs` 의 연 탭 판정). 붙이는 열쇠는 그 순간 줄의 쥔 쪽이다. 차례 줄이 한 번에 한 일만 쥐므로 중계가 호출한 실행을 몰라도 맞다. 쥔 쪽이 없으면(사람 차지, 로그인 탭) 붙이지 않는다.
- **넘겨받는 때**: 비서 일이 다른 일이 만든 탭을 Control Plane 도구나 중계 연결로 쓰면 그 일의 탭이 된다. 승인한 주문서 채우기가 넘긴 상품 탭(스펙 DECISION35)과 이어 가는 일이 받는 멈춘 일의 탭(스펙 DECISION24)이 이 길이다. 사람 탭은 써도 그 일의 탭이 되지 않는다(스펙 DECISION14).
- **지금 탭**: 탭 열기와 읽기, 조작이 그 탭을 지금 탭으로 둔다. 새 창이 그 탭에서 열리면 새 창이 지금 탭이고, 새 창이 닫히면 연 탭으로 돌아온다(스펙 DECISION17). 사람 탭에 관한 요청이면 그 사람 탭이 지금 탭이다.
- **브라우저가 다시 켜지면** 그 브라우저의 기록을 모두 지운다. 진행 중인 버그 수정의 켠 직후 탭 정리(`RestoredTabCleanup`)가 남은 탭을 닫고, CDP 탭 번호는 Chrome 프로세스마다 새로 매겨지므로 옛 기록이 새 탭을 가리키지 않게 한다. 끄기도 같다.

**탭 하나 규칙**(REQ3, 스펙 DECISION2):

| 도구 | 지금 | 바꾼 뒤 |
| --- | --- | --- |
| `browser_tab_open` | 늘 새 탭 | 그 일의 지금 탭이 그 일의 탭이면 그 탭에서 주소를 바꾸고 같은 `tab_id` 와 `reused: true` 를 준다. 지금 탭이 사람 탭이거나 남긴 탭이거나 없으면 새 탭을 연다(스펙 DECISION14) |
| `browser_tab_keep`(새 도구) | 없음 | 그 일의 탭 하나를 보여 주려고 남긴 탭으로 표시한다. 일이 끝나도 닫지 않고, 그 일의 다음 탭 열기는 새 탭이다. 결과는 `tab_id` 와 그 탭의 제목이다 |
| 플러그인 | 호출마다 자기 탭 하나 | 그대로. 호출이 끝나며 지금처럼 그 탭을 닫고, 남긴 탭은 일이 끝날 때 아래 규칙으로 닫는다 |
| `browser_tabs` | 다른 작업이 쓰는 탭을 뺀다 | 다른 열쇠의 탭과 닫을 탭을 뺀다. 남긴 탭과 사람 탭은 보인다 |

`browser_tab_close` 로 사람이 시킨 탭 닫기는 지금처럼 된다.

### 탭을 닫는 때

`BrowserWorkTabs.ended(열쇠)` 는 줄이 그 열쇠를 `GONE` 으로 볼 때 부른다. `IDLE` 과 `HANDED` 는 끝이 아니라 부르지 않는다.

```text
ended(열쇠)
  그 열쇠의 탭마다
    남긴 탭이거나 다른 열쇠가 넘겨받았다 → 건너뛴다
    지킬 탭이다(BrowserKeptTabs, 로그인 탭) → 닫을 탭에 둔다
    그 밖 → 닫는다(CDP /json/close 와 같은 Target 닫기)
닫을 탭은 줄 훑기(15초)마다 다시 본다
  지킴이 풀렸고 아무도 넘겨받지 않았으면 닫는다
사람 차지 동안은 어떤 탭도 닫지 않는다. 사람이 그 탭에서 일하는 중일 수 있다
```

- **지킬 탭**: 지금 `BrowserKeptTabs`(열린 넘기기가 가리키는 탭, 살아 있는 `WAITING` 승인 줄의 탭)에 "탭을 가리키는 기다리는 승인 줄"(화면 조작 카드, 탭을 가리키는 플러그인 승인 카드)을 더한다(스펙 DECISION22). 로그인 탭은 지금 `BrowserLoginHold.guarded` 다. 판정하지 못하면 닫지 않는다.
- **승인 열쇠의 탭**(스펙 DECISION35): 승인한 실행이 끝나 `GONE` 이 돼도 그 탭을 가리키는 `WAITING` 줄이 지켜 닫을 탭에 남는다. 이어 가는 비서 일이 그 탭을 쓰면 넘겨받고, 그 일이 끝날 때 닫는다.
- **실패**: 닫기 실패는 경고 로그만 남긴다. 남은 탭은 브라우저가 꺼질 때 사라진다.

### 기다림과 포기

| 기다리는 쪽 | 상한 | 넘으면 |
| --- | --- | --- |
| 대화의 답, 예약 작업, 먼저 살펴보기(`browser_turn_wait`) | 처음 막힌 때부터 10분. 그 실행의 남은 시간이 1분 아래로 떨어지면 그때 | `browser_turn_wait` 가 `gave_up` 을 답하고 줄에서 뺀다. 그 실행의 뒤 브라우저 호출도 `GAVE_UP` 이다. 모델은 "브라우저를 오래 쓸 수 없어 멈췄어요. 다시 말씀해 주시면 이어 할게요" 처럼 까닭을 알리고 끝낸다 |
| 하위 작업(`BROWSER_WAIT`) | 브라우저 대기가 된 때(`paused_at`)부터 10분 | 1분 훑기(`SubtaskScheduler`)가 줄에서 뺀다. 저장 상태는 `BROWSER_WAIT` 그대로이고 카드 응답이 시간 지남으로 계산한다 |
| 승인한 실행 | 승인을 누른 때부터 10분 | 승인을 쓰지 않는다. 줄은 `PENDING` 그대로이고 카드에 "다시 승인해 주세요" 를 보인다. 아래 "승인한 실행의 줄 서기" |

- **값**: 설정 `assistant.browser-turn.give-up-after`(기본 10분)이다. 사람 차지(로그인 카드는 10분이 상한)와 앞 일의 브라우저 작업 몇 건을 기다릴 수 있고, 오래된 일이 뒤늦게 돌지 않게 하는 길이다. 대화의 답은 Hermes 실행 한도(지금 5분)가 먼저 오므로 남은 시간 기준이 실제 상한이다. 남은 시간은 실행 줄이 처음 쓴 한도에서 계산한다(지금 `remote-end-max-wait` 가 쓰는 값).
- **기다림 시계**: 줄이 열쇠마다 처음 기다리기 시작한 시각을 둔다. 사람 차지 동안에도 멈추지 않는다(스펙 DECISION33). 하위 작업은 저장된 `paused_at` 을 쓰므로 서버가 다시 떠도 같다.
- **하위 작업의 시간 지남**(스펙 DECISION13): `SubtaskWaitState` 에 브라우저 포기를 더해, 상한이 지난 `BROWSER_WAIT` 를 줄 상태 `TIMED_OUT` 으로 계산한다. 다시 시도하지 않는다. 기동 뒤 줄 다시 세우기가 건너뛰고, 차례 줄 상태는 `GONE` 이다. 카드 응답의 줄에 `timedOut: "BROWSER"` 를 더해 웹이 "다시 찾기" 대신 그만두기만 보인다(PR2).

### 승인한 실행의 줄 서기

```text
승인(ConnectorActionService.approve, ContentDraftSaveApproval.approve, 화면 조작 카드의 승인)
  ConnectorApprovalBrowser.require
    사람 차지 → CONNECTOR_BROWSER_HELD(지금 그대로)
    BrowserTurns.request(userId, "action:<공개 번호>", 승인) → 차례이면 지금처럼 켜고 승인을 이어 간다
    차례가 아니면 BrowserQueuedApprovals 에 (사용자, 줄 번호, 허락 인자)를 두고 카드 응답에 browserQueue {state: QUEUED, ahead}
BrowserTurnGranted("action:..") 를 BrowserQueuedApprovals 가 듣는다
  줄이 아직 PENDING 이고 수명 안이면 그 사용자의 이름으로 같은 승인을 부른다
  상한이 지났으면 승인을 쓰지 않고 browserQueue {state: GAVE_UP}
```

- **기다리는 동안 줄의 상태**: `PENDING` 그대로다. 새 상태를 저장하지 않는다(스펙 DECISION21). 서버가 다시 뜨면 기다리던 승인을 잃고 카드는 평범한 승인 대기로 돌아간다. 사람이 다시 누르면 된다.
- **쥐는 동안**: 승인 열쇠의 상태는 그 줄이 `EXECUTING` 인 동안 `ACTIVE` 이다. 금융, 구매 실행은 지금 비동기 실행이 `EXECUTING` 으로 둔 줄이 끝날 때 놓인다.
- **사람이 그사이 가져가면**(스펙 DECISION33): 승인 열쇠는 `approvals` 에 남고 시계는 간다. 돌려주면 맡아 둔 자리 다음에 실행한다.
- **사람이 쥔 동안 누른 승인**: 지금처럼 `CONNECTOR_BROWSER_HELD` 다(스펙 REQ11).
- **`approval_resume`**: 비서 일이 부르는 Control Plane 도구라 그 일이 이미 차례를 쥐고 있다. 따로 줄에 서지 않는다.

### Hermes 도구 안내(PR1)

모델이 받는 글만 바꾼다. Hermes core 와 toolset 목록은 바꾸지 않는다. `browser_tab_keep` 은 Control Plane MCP 의 브라우저 도구 묶음(`McpBrowserTabDefinitions`)에 더하므로 지금 브라우저 도구를 받는 에이전트가 함께 받는다.

| 자리 | 글 |
| --- | --- |
| `browser_tab_open` 설명 | 일 하나에 탭 하나다. 다른 주소로 가면 같은 탭에서 주소가 바뀐다. 사람이 연 탭은 주소를 바꾸지 않는다 |
| `browser_tab_keep` 설명 | 사용자가 보려고 시킨 화면이면 일을 마치기 전에 그 탭을 남긴다. 작업 중에 지나간 탭은 남기지 않는다 |
| `browser_tab_close` 설명 | 이 작업의 탭은 일이 끝나면 저절로 닫힌다. 사용자가 닫으라고 한 탭만 닫는다 |
| 차례 청하기의 막는 글(`BrowserTurnRequests`) | 사유마다 하나. `HUMAN` 은 "사용자가 브라우저를 쓰는 중이다. browser_turn_wait 로 기다린다", `TAKEN` 은 "사용자가 브라우저를 가져갔다. 돌려줄 때까지 브라우저를 다시 부르지 않고 지금 단계에서 짧게 끝낸다", `GAVE_UP` 은 위 포기 글 |
| `browser_turn_wait` 설명과 답 | `gave_up` 을 더한다. 이어 갈 때 탭이 사라졌으면 새 탭으로 할 수 있는 데부터 하고 그렇게 알린다 |
| 플러그인의 `human_browser` 안내(쇼핑, 블로그) | 지금 글 그대로다 |

### PR2 화면과 API

| API | 바뀌는 것 |
| --- | --- |
| 화면 사건(`GET /api/v1/browser/screen`) | 새 사건 `owner`: `{owner: "AGENT" \| "APPROVED" \| "HUMAN" \| "NONE"}`. 처음 붙을 때, 탭 확인마다 바뀌었으면, `BrowserOwnerChanged` 를 받으면 보낸다. `hold` 사건과 `tabs` 의 `agent` 는 웹이 더 읽지 않아 지운다 |
| `GET /api/v1/browser` | `owner` 를 더한다 |
| 화면 열기 | 탭 번호(`tab`)를 받는다. 그 탭이 없으면 `tab_gone` 사건 뒤 첫 탭에 붙는다. "열어 둔 탭" 카드와 답의 브라우저 카드가 쓴다 |
| 실행의 도구 줄 | `browser_turn_wait` 의 줄에 `detailKind`(`browser_human`, `browser_other`, `browser_gave_up`)를 더한다. `BrowserToolSites.record` 가 사유와 함께 적는다 |
| 맡긴 일 카드의 줄 | `progress.browserWait: {reason: "HUMAN" \| "OTHER", ahead}`, 시간 지남 줄의 `timedOut: "BROWSER"` |
| 승인 줄 응답 | `browserQueue: {state: "QUEUED" \| "GAVE_UP", ahead}` |

| 화면 | 그리는 것 |
| --- | --- |
| 띠(`screen-hold-band.tsx`, `/browser` 와 대화 패널이 같은 부품) | 스펙 REQ2 의 네 띠. `NONE` 은 "보기 전용이에요" 와 "직접 할게요". 막힌 입력의 확인 띠는 `AGENT` 와 `NONE` 에서 뜨고 `APPROVED` 에서는 뜨지 않는다 |
| `/browser` 의 로그인과 주소 열기 | 사람 차지가 아니면 주소 칸과 시작 주소를 막는다. "직접 할게요" 를 누른 뒤에 쓴다(스펙 DECISION27) |
| 기다리는 답과 하위 작업 줄 | `browser_human` 이나 `HUMAN` 이면 "브라우저를 돌려주시면 이어 할게요" 와 "돌려주기". 그 밖은 서버 글 그대로 |
| 멈춘 일의 카드 | `HUMAN_BROWSER` 카드의 단추를 "다 했어요" 에서 "돌려주기" 로 바꾼다. 누르면 `POST /give-back` 이다 |
| 승인 카드 | `QUEUED` 면 "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요", `GAVE_UP` 이면 "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요" |
| 열어 둔 탭 카드 | 답의 작업 과정에 `browser_tab_keep` 줄이 있으면 답 아래에 카드를 두고, 누르면 옆 패널 화면을 그 탭으로 연다. 탭이 없으면 "탭이 닫혔어요" |
| 답의 브라우저 카드 | 탭이 없으면 "탭이 닫혔어요"(스펙 REQ4) |

열어 둔 탭 카드는 저장된 실행 사건의 도구 줄에서 그리므로 새로 저장하는 것이 없다.

## 실패와 일관성

- **가져오기와 차례 주기의 경합**: 가져오기는 `human_held_at` 을 커밋한 뒤 `BrowserTurns.takenOver` 를 부르고, 줄은 차례를 주기 직전에 사람 차지를 다시 본다. 사이에 차례를 받은 일은 다음 브라우저 호출에서 `TAKEN` 이고, 이미 연 중계 연결은 4423 으로 닫힌다. 지금 회수와 같은 방식이다.
- **넘기기 카드와 쥔 쪽**: 카드를 띄운 실행이 아직 도는 동안 카드가 열리면 그 순간 사람 차지라 줄이 그 열쇠를 맡아 둔 자리로 옮긴다. 그 실행이 브라우저를 다시 부르면 `HUMAN` 으로 기다리고 `HUMAN_BROWSER` 넘기기는 적지 않는다. 카드가 끝나면 맡아 둔 자리라 먼저 쥔다.
- **주인 판정의 메모리 값이 낡았을 때**: 사람 차지의 메모리 값은 사건과 탭 확인(2초)마다 다시 읽는다. 사건을 놓쳐도 2초 안에 맞는다. 판정을 읽지 못하면 PR2 는 입력을 버리는 쪽, PR1 은 차례 줄(메모리)만 보므로 놓칠 것이 없다.
- **서버가 다시 뜨면**: 차례 줄, 맡아 둔 자리, 기다리는 승인, 비서 일의 탭이 사라진다. 가져오기(`human_held_at`)와 넘기기 카드는 남아 사람 차지는 그대로다. 도는 비서 일은 끝나고(지금 기동 정리), 하위 작업의 브라우저 대기는 지금처럼 다시 선다. 끝난 일의 탭은 닫지 못하고 브라우저가 꺼질 때 사라진다.
- **브라우저가 꺼지거나 다시 켜지면**: 끄기가 `human_held_at` 을 비우고(지금) 줄은 `BrowserOwnerChanged` 로 사람 차지가 끝난 것을 본다. 멈춘 일은 돌려주기 없이 이어 가지 않는다(스펙 DECISION30). 맡아 둔 자리는 놓이고, 돌려주기를 누르면 DB 의 넘기기로 다시 고른다.
- **돌려주기의 부분 실패**: 넘기기 닫기와 대기 메시지 넣기는 넘기기마다 따로 한다. 하나가 실패하면 그 넘기기는 열린 채 남고 카드의 "돌려주기" 를 다시 누를 수 있다. 사람 차지는 이미 풀려 있다.
- **배포 순서**: PR1 은 Control Plane 과 웹 한 줄(돌려주기 글 지우기)이 함께 나간다. 웹이 먼저 나가면 그사이 돌려주기가 글을 보내지 않고, Control Plane 이 먼저 나가면 글이 두 번 간다. 같은 배포로 내보낸다. 플러그인은 바뀌지 않는다. PR2 는 웹과 API 가 함께 나간다. 옛 웹이 새 서버를 보는 동안 띠가 늦게 바뀔 수 있지만 입력 막기는 서버가 한다.
- **rule-68**: `human_held_at` 은 지금처럼 조건부 갱신으로만 쓴다. 새 칸은 없다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | `BrowserScreenSession` 단위 테스트: 주인마다 입력 종류별로 보내는지와 시작 주소. PR2 브라우저 테스트(데스크톱, 모바일): `NONE` 의 보기 전용 |
| REQ2 | PR2 브라우저 테스트: 네 띠와 2초 안의 바뀜. PR1 은 `tabs` 의 `agent` 단위 테스트 |
| REQ3 | `BrowserWorkTabs` 와 `browser_tab_open` 의 단위 테스트(주소 바꾸기, 사람 탭, 새 창 옮기기와 되돌아오기). 품질 묶음 `browser-lock` 에 "여러 사이트를 차례로 보기" 문항 |
| REQ4 | `BrowserWorkTabs.ended` 단위 테스트(지킬 탭, 넘겨받은 탭, 남긴 탭, 사람 차지 동안). 차례 줄과 함께 도는 통합 테스트에서 일이 끝나면 탭이 닫힌다. 품질 묶음에 "지도에서 강남역 열어 줘" 문항(남긴 탭 카드) |
| REQ5 | 넘기기 기록과 닫힘에 주인이 바뀌는 통합 테스트(`BrowserOwnership` 과 `ConnectorBrowserHumanCards`) |
| REQ6 | 가져간 뒤 다음 Control Plane 도구와 플러그인 판정이 `TAKEN` 으로 끝나고 `HUMAN_BROWSER` 넘기기가 하나 생기는 통합 테스트. 하위 작업은 `PAUSED` |
| REQ7 | 돌려주기 통합 테스트: 하위 작업은 메시지 없이 다시 진행, 대화의 답은 대기 메시지 하나, 새 글이 먼저 온 대화는 글 없음. 사람 계정 왕복 한 번(가져오기는 품질 묶음의 평가 사용자가 할 수 없다) |
| REQ8 | `BrowserTurnsTest`: 사람 차지 동안 차례를 주지 않고 맡아 둔 자리, 승인, 기다리는 일 순서로 준다 |
| REQ9 | 지금 `BrowserTurnsTest` 와 글 바뀜 |
| REQ10 | 상한과 남은 시간 포기의 단위 테스트(`McpBrowserTurnWaitToolTest`), 하위 작업 시간 지남의 카드 응답 테스트 |
| REQ11 | 승인 줄 서기 통합 테스트: 차례가 오면 실행, 상한이 지나면 `PENDING` 그대로 `GAVE_UP`, 사람이 쥔 동안 `CONNECTOR_BROWSER_HELD` |

실제 브라우저 탭 닫기와 중계 4423 은 지금 `browser-image` 검사와 fake CDP 로 본다. 사람의 가져오기와 돌려주기는 묶음 문항이 할 수 없어 PR 마다 사람 계정 왕복 한 번으로 확인하고 까닭을 PR 본문에 적는다.

## PR 나눔

스펙 DECISION20 의 두 PR 이다.

| PR | 담는 것 | 요구사항 |
| --- | --- | --- |
| PR1 | `BrowserOwnership` 과 사람 차지의 세 원천, 화면 입력 막기(비서와 승인 실행), 중계와 도구의 거절 판정 바꾸기, 차례 줄의 맡아 둔 자리와 승인 순서와 사유, 로그인 5분 쥐기 없애기, 가져간 일의 멈춤과 `HUMAN_BROWSER` 적기, 돌려주기 이어 가기, `BrowserWorkTabs` 와 탭 하나 규칙과 `browser_tab_keep`, 일 끝의 탭 닫기, 기다림 상한과 포기, 승인 줄 서기, 10분 풀림 없애기, 도구 안내 글. 웹은 대화 패널의 돌려주기 글 보내기를 지우는 한 곳뿐이다 | REQ1, REQ3~REQ11 |
| PR2 | 화면 사건 `owner` 와 `GET /browser` 의 `owner`, `NONE` 의 보기 전용과 띠, 시작 주소 막기, 기다리는 답과 하위 작업 줄과 승인 카드의 글과 단추, 멈춘 일 카드의 "돌려주기", 열어 둔 탭 카드, 닫힌 탭 표시, 화면 열기의 탭 번호 | REQ2, REQ7, REQ8, REQ9, REQ11 의 화면 |

PR1 은 크다. 계획은 PR1 안을 "주인 판정과 입력 막기", "차례 줄과 멈춤, 이어 가기", "승인 줄 서기와 포기", "비서 일의 탭" 단계로 나눠 커밋한다. 같은 층이라 PR 을 더 나누지 않는다(층으로 나누는 규칙).

## 함께 고치는 문서

이 PR 은 이 설계와 ADR, 스펙의 고침 줄만 고친다. 지금 동작을 적는 README 와 `flow.md` 는 그 동작을 바꾸는 PR 이 고친다.

| 고칠 문서 | 무엇을 | PR |
| --- | --- | --- |
| [함께 보기 스펙](../browser-cowork/spec.md) | 맨 위 고침 줄. REQ4, DECISION5(쥔 탭), DECISION3(사람이 쥔 동안 기다리지 않음), DECISION7(10분 풀림), DECISION12, DECISION24(돌려주기 글) | 이 PR |
| [사용자 브라우저 스펙](../user-browser/spec.md) | 맨 위 고침 줄. 아무도 쓰지 않을 때 바로 조작하던 것 | 이 PR |
| [에이전트의 내 브라우저 조작 스펙](../agent-browser/spec.md) | 맨 위 고침 줄. 탭 열기를 일마다 여러 번 하던 것 | 이 PR |
| [큰 작업 카드 스펙](../../agent/multi-task-card/spec.md) | 맨 위 고침 줄. REQ8 의 기다림 글과 5분, DECISION22, DECISION28(사람의 원격 화면은 줄 밖), DECISION36, 승인한 실행이 줄에 서지 않던 것 | 이 PR |
| [함께 보기 설계](../browser-cowork/design.md) 의 "PR2 에이전트가 쥔 탭", "PR3 사람 잠금" | 개정 줄로 이 설계를 가리킨다 | PR1 |
| [함께 보기](../browser-cowork/README.md) 와 [흐름](../browser-cowork/flow.md) | 주인 판정, 가져간 일의 멈춤, 돌려주기 이어 가기, 10분 풀림 없앰 | PR1 |
| [사용자 브라우저 흐름](../user-browser/flow.md) 의 "상태 전이" 사람 잠금 줄과 "대화 위 화면" | 풀리는 때. PR2 는 보기 전용과 띠 | PR1, PR2 |
| [에이전트 브라우저 흐름](../agent-browser/flow.md) 의 도구 | 탭 하나, `browser_tab_keep`, 기다림 글과 포기 | PR1 |
| [큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 "브라우저 차례(PR3)" 와 [흐름](../../agent/multi-task-card/flow.md) 의 "브라우저 차례" | 개정 줄, 사람 차지와 맡아 둔 자리, 5분 없앰, 승인 줄 서기, 포기 | PR1 |
| [대화 안 로그인 설계](../in-chat-login/design.md) 의 "PR1 로그인 탭과 잠금" 과 [흐름](../in-chat-login/flow.md) | 로그인 잠금이 사람 차지이고 차례 5분이 없어짐, 카드 로그인은 사람의 조작 | PR1 |
| [플러그인 도구 정책](../../connectors/connector-policy/README.md) 의 "도구 호출 판정" | 차례 청하기의 사유 | PR1 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `user_browser` | `human_held_at` 이 풀리는 때 | PR1 |
| [`contracts/control-plane/browser.yaml`](../../../../contracts/control-plane/browser.yaml), 승인과 카드 계약 | `owner`, 화면 열기의 `tab`, `browserQueue`, `browserWait`, `timedOut` | PR2 |
| 이 기능의 README 와 `flow.md` | 지금 동작 | PR1, PR2 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 이 설계의 DECISION1~DECISION4, DECISION9, DECISION10, DECISION13 | architecture | [ADR-20261208 / browser-owner](../../../adr/ADR-20261208-browser-owner.md). [ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md) 의 쥔 탭과 풀리는 때, [ADR-20261205 / browser-turn](../../../../backend/docs/adr/ADR-20261205-browser-turn.md) 의 "사람 잠금은 줄 밖" 과 로그인 5분, 승인 실행이 차례를 청하지 않는 것을 개정한다 | 이 문서의 "주인 판정", "차례 줄의 바뀜" |
| 이 설계의 DECISION5~DECISION8, DECISION11, DECISION12, DECISION14~DECISION18 | architecture | 필요 없음. 위 ADR 안의 부품 자리, 값, 화면 호환의 선택이다 | 이 문서 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 주인을 판정하는 자리 | `browser` 의 새 부품 `BrowserOwnership`. 사람 차지 셋을 합치고, 비서와 승인 실행은 차례 줄의 쥔 쪽으로 정한다 | 작성자 | 차례 줄이 이미 "지금 브라우저를 쓰는 일" 하나를 안다(스펙 DECISION9). 탭마다 판정하면 도구 호출 사이가 빈다 |
| DECISION2 | 사람 차지를 저장하는 방식 | 가져오기만 `human_held_at` 에 적고, 넘기기 카드와 로그인 잠금은 지금 자리에서 읽어 합친다 | 작성자 | 카드는 이미 DB 에, 로그인 잠금은 이미 메모리에 있다. 같은 칸에 적으면 풀리는 조건(돌려주기, 카드 닫힘, 10분)을 칸 하나가 구분해야 하고 카드가 닫힐 때마다 칸을 맞춰야 한다 |
| DECISION3 | 로그인 카드의 사람 차지 범위 | 카드가 아니라 로그인 잠금이 살아 있는 동안 | 작성자 | 지금도 로그인 탭이 열린 동안(최대 10분)만 다른 일이 기다린다. 열린 로그인 카드를 그대로 세면 사람이 카드를 하루 두는 동안 모든 일이 포기한다 |
| DECISION4 | 사람 차지 동안의 차례 줄 | 차례를 주지 않고, 쥔 쪽과 카드를 띄운 일을 맡아 둔 자리로 옮긴다. 끝나면 맡아 둔 자리, 승인, 기다리는 일 순서 | 작성자 | 스펙 DECISION25, DECISION28 의 순서를 줄 하나가 지킨다. 줄 밖에 사람을 두면 두 장치가 서로를 기다린다 |
| DECISION5 | 로그인 카드가 차례를 5분 쥐는 규칙 | 없앤다. 받은 차례를 하위 작업이 쓰기까지 기다리는 값만 `subtask-start-hold` 로 남긴다 | 작성자 | 스펙 DECISION16 이 카드가 열린 동안 사람 차지로 정했다. 사람 차지 동안 줄이 멈추므로 5분에 순서를 넘기는 규칙이 뜻이 없다 |
| DECISION6 | 대화의 답이 맡은 자리를 물려받는 단위 | 대화 번호 | 작성자 | 이어 가는 답은 새 루트 실행이라 열쇠가 바뀐다. 돌려주기의 글이든 사람의 새 글이든 같은 대화의 다음 답이 받으면 스펙 DECISION32 가 따로 갈래 없이 지켜진다 |
| DECISION7 | 가져간 일의 멈춤을 알리는 자리 | 차례 청하기가 `TAKEN` 을 답하고 Control Plane 이 `HUMAN_BROWSER` 넘기기를 적는다 | 작성자 | 도구 호출 사이에 가져가면 중계 연결이 없어 4423 이 나지 않는다. 플러그인 판정에서 멈추면 플러그인이 넘기기를 낼 수 없다. 카드와 알림, 하위 작업의 확인 필요는 지금 넘기기 길이 그대로 만든다 |
| DECISION8 | 돌려준 뒤 대화의 답을 이어 가는 길 | 정해 둔 글을 서버가 그 대화의 대기 메시지로 넣는다 | 작성자 | 스펙 REQ7 이 글을 대화의 다음 메시지로 정했다. 대기 메시지는 대화가 바쁘면 기다렸다 여는 지금 길이라 돌려주는 자리와 상관없이 같다 |
| DECISION9 | 비서 일의 탭을 아는 방법 | 탭이 생길 때 차례 줄의 쥔 쪽에 붙인다. 쓰면 넘겨받는다 | 작성자 | 중계는 어느 실행이 불렀는지 모른다. 차례 줄이 한 번에 한 일만 쥐므로 쥔 쪽이 곧 만든 일이다. 플러그인과 fos-ctx 를 바꾸지 않는다 |
| DECISION10 | 탭을 닫는 때 | 줄이 그 일을 끝났다(`GONE`)고 볼 때. 지킬 탭은 지킴이 풀릴 때. 사람 차지 동안은 닫지 않는다 | 작성자 | 질문이나 승인을 기다리는 하위 작업은 끝나지 않았다. 사람이 쓰는 탭을 닫으면 사람 작업을 잃는다 |
| DECISION11 | 탭 하나 규칙을 지키는 자리 | `browser_tab_open` 이 그 일의 탭에서 주소를 바꾼다. 플러그인은 그대로 | 작성자 | 모델의 판단에 맡기면 탭이 다시 쌓인다. 플러그인은 스펙 REQ3 이 지금처럼 둔다 |
| DECISION12 | 보여 주려고 남기는 표시 | 새 MCP 도구 `browser_tab_keep` | 작성자 | 링크를 눌러 간 화면도 남길 수 있다. 저장된 도구 줄로 웹이 "열어 둔 탭" 카드를 그려 새로 저장하지 않는다 |
| DECISION13 | 기다림 상한 | 10분. 답 안에서 기다리면 실행의 남은 시간이 1분 아래로 떨어질 때 먼저 포기 | 작성자 | 스펙이 설계에 맡긴 값이다. 로그인 카드의 10분과 앞 일 몇 건을 기다릴 수 있고 오래된 승인이 뒤늦게 돌지 않는다. 답은 Hermes 실행 한도에 먼저 닿으므로 그 전에 까닭을 알리고 끝나게 한다 |
| DECISION14 | 하위 작업 포기를 저장하는 방식 | 저장하지 않는다. `BROWSER_WAIT` 와 `paused_at` 으로 계산 | 작성자 | 지금 시간 지남도 읽을 때 계산한다(큰 작업 카드 설계의 "시간 지남"). 상태를 늘리지 않는다 |
| DECISION15 | 기다리는 승인을 두는 곳 | 메모리. 줄은 `PENDING` 그대로 | 작성자 | 스펙 DECISION21. 서버가 다시 뜨면 카드가 평범한 승인 대기로 돌아가 다시 누르면 된다 |
| DECISION16 | PR1 의 띠 호환 | 주인이 비서면 `tabs` 의 모든 탭에 `agent` 참 | 작성자 | 스펙 DECISION20 의 "PR1 만으로 사고를 막는다" 를 웹 변경 없이 지킨다 |
| DECISION17 | PR1 의 웹 변경 | 대화 패널의 돌려주기 글 보내기를 지운다 | 작성자 | 서버가 글을 넣으므로 남기면 두 번 간다. 웹 한 곳이라 층 섞임의 작은 연결 예외다 |
| DECISION18 | 사람 차지 중 카드 로그인 | 카드 요청의 로그인 채우기는 사람 차지 확인을 뺀다. 저장 로그인 다시 로그인은 비서 일일 때만 | 작성자 | 스펙 DECISION19. 카드는 사람이 누른 것이고, 다시 로그인은 비서가 부른다 |
