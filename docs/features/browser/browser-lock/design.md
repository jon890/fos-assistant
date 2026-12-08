# 브라우저 잠금 기술 설계

스펙은 [spec.md](spec.md)(사용자 확인 2026-12-08)다. 이 문서는 PR1(backend 와 Hermes 도구 안내)과 PR2(web 과 그 API)의 경계와 상세를 갖는다.
지금 코드에는 탭마다 판정하는 "에이전트가 쥔 탭"과 비서끼리의 차례 줄이 따로 있다. 앞의 것은 [browser-cowork 설계](../browser-cowork/design.md) 의 "PR2 에이전트가 쥔 탭" 이, 뒤의 것은 [큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 "브라우저 차례" 절이 갖는다.
이 설계는 그 둘 위에 "브라우저의 주인" 판정 하나를 두고, 비서 일마다 탭 하나를 쓰고 닫게 한다.
결정의 이유와 기각한 대안은 [ADR-20261208 / browser-owner](../../../adr/ADR-20261208-browser-owner.md)(주인 판정)와 [ADR-20261208 / browser-work-tabs](../../../adr/ADR-20261208-browser-work-tabs.md)(비서 일의 탭 수명)가 갖는다.
코드 근거는 이 설계를 쓸 때의 main(브라우저 되살리기 상한 [#1513](https://github.com/jon890/fos-assistant/pull/1513) 이 머지된 뒤)이다. 계획 단계는 그때의 최신 main 으로 이 문서의 클래스와 호출 자리를 다시 맞춘다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 새 부품 `BrowserOwnership` 이 사용자마다 주인(비서, 승인한 실행, 사람, 없음)을 답한다. 원격 화면의 입력은 탭마다가 아니라 주인으로 막는다. PR1 은 주인이 비서나 승인한 실행일 때, PR2 는 사람이 아닐 때 막는다. 아래 "주인 판정", "원격 화면의 입력" |
| REQ2 | PR2. 화면 사건 `owner` 와 `GET /api/v1/browser` 의 `owner` 로 띠를 그린다. PR1 동안은 지금 띠가 새 주인 판정으로 뜬다. 아래 "PR1 의 화면 호환", "PR2 화면과 API" |
| REQ3 | 새 부품 `BrowserWorkTabs` 가 비서 일마다 지금 탭 하나를 기억하고, `browser_tab_open` 이 그 일의 탭에서 주소를 바꾼다. 아래 "비서 일의 탭" |
| REQ4 | `BrowserWorkTabs` 가 차례를 쥔 동안 생긴 탭을 그 일에 붙여 두고, 일이 끝나면 지킬 탭과 맡아 둔 자리의 탭을 빼고 닫는다. 아래 "탭을 닫는 때" |
| REQ5 | 열린 브라우저 넘기기 카드가 사람 차지를 만든다. 카드를 띄운 일은 줄의 맡아 둔 자리에 있다가 카드를 마치면 먼저 쥔다. 아래 "주인 판정", "차례 줄의 바뀜" |
| REQ6 | 가져오기가 줄의 쥔 쪽을 맡아 둔 자리로 옮긴다. 그 일의 다음 브라우저 호출은 차례 청하기에서 `TAKEN` 으로 멈추고 Control Plane 이 그 실행의 `HUMAN_BROWSER` 넘기기를 적는다. 아래 "가져오기와 멈춤" |
| REQ7 | 돌려주기가 이번 사람 차지의 카드를 마치고, 대화의 답은 서버가 정해 둔 글로 이어 가며, 하위 작업은 지금처럼 메시지 없이 이어 간다. 아래 "돌려주기와 이어 가기" |
| REQ8 | 사람 차지 동안 줄은 차례를 주지 않고, 청한 일은 사유 `HUMAN` 으로 줄에 선다. 아래 "차례 줄의 바뀜" |
| REQ9 | 지금 차례 줄 그대로이고 기다림 글만 `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건` 으로 바꾼다 |
| REQ10 | 기다림 상한 10분(`assistant.browser-turn.give-up-after`). 답 안에서 기다리는 실행은 실행의 남은 시간이 1분 아래로 떨어지면 먼저 포기한다. 아래 "기다림과 포기" |
| REQ11 | 승인한 실행이 브라우저를 쓰는 모든 호출이 그 전에 승인 열쇠(`action:<공개 번호>`, 상품 카드 결제는 `offer:<공개 번호>`)로 차례를 받는다. 아래 "승인한 실행의 줄 서기" |

## 책임과 경계

| 모듈 | 갖는 것 |
| --- | --- |
| `browser` | 주인 판정(`BrowserOwnership`), 차례 줄(`BrowserTurns`), 사람 잠금 칸(`BrowserHumanHold`), 로그인 잠금(`BrowserLoginHold`), 비서 일의 탭(`BrowserWorkTabs`), 화면의 입력 막기, 중계의 거절. 사건 `BrowserOwnerChanged`, `BrowserGivenBack` |
| `connector` | 넘기기 카드와 승인 줄. 열린 브라우저 넘기기 카드를 `browser` 의 포트로 답한다. 돌려주기 사건을 듣고 이어 간다(`BrowserGiveBackResumer`). 승인한 실행의 줄 서기(`BrowserQueuedApprovals`). 가져간 일의 `HUMAN_BROWSER` 넘기기 적기 |
| `mcp` | 비서 도구의 차례 청하기(`BrowserTurnRequests`, `BrowserToolAccess`), `browser_turn_wait` 의 포기, 탭 하나 규칙과 `browser_tab_keep`. `HUMAN_BROWSER` 를 적을 때는 `mcp` 의 새 포트 `BrowserTakenNotices` 를 부르고 `connector` 가 구현한다(지금 `EarlierLoginCards` 와 같은 방향) |
| `orchestration` | 하위 작업의 브라우저 대기와 이어 가기. 포기한 브라우저 대기는 다시 세우지 않는다 |
| `chat` | 돌려주기의 글을 대기 메시지(`PendingMessageService.enqueue`, `NextTurnDispatcher.tryNext`)나 읽기 전용 대화의 이어 가는 turn(`ChatService.runContinuation`)으로 받는다 |
| web | PR2. 띠, 보기 전용, 돌려주기 단추, 기다림 글, 열어 둔 탭 카드. PR1 은 한 곳(대화 패널의 돌려주기 글 보내기 지우기)만 |

의존 방향은 지금 그대로다(`TopLevelPackageOrder`). `browser` 와 `mcp` 는 `connector`, `orchestration`, `chat` 을 모르고 포트와 사건으로만 닿는다.
새 서비스나 새 테이블은 없다. 비서의 주인 표시와 탭은 메모리, 사람 차지는 지금 저장하는 자리 그대로다(스펙 DECISION21).

## 인터페이스와 데이터

### 주인 판정

```text
BrowserOwnership.owner(userId) =
  사람 차지(아래 둘 가운데 하나)                          → HUMAN
  가져오기를 막는 승인 실행이 돈다(차례 줄의 승인 열쇠,
    또는 BrowserApprovedRuns.running)                     → APPROVED
  차례 줄의 쥔 쪽이 있다(비서 일, 가져올 수 있는 승인)     → AGENT
  그 밖                                                   → NONE
```

| 사람 차지가 생기는 곳 | 읽는 곳 | 풀리는 때 |
| --- | --- | --- |
| 가져오기 | `user_browser.human_held_at`(지금 칸) | 돌려주기, 브라우저 끄기와 상태 맞추기. 10분 풀림은 없앤다(스펙 DECISION30) |
| 열린 브라우저 넘기기 카드 | 새 포트 `browser.application.port.BrowserHumanCards`. `connector` 의 `ConnectorBrowserHumanCards` 가 구현한다 | 카드가 닫힐 때, 로그인 카드는 아래 10분이 지날 때 |

- **브라우저 넘기기 카드**: 대화가 있고 이번 켜기(`started_at`) 뒤에 생긴 열린 넘기기 가운데 단계가 `HUMAN_BROWSER`, `CONNECTION` 이 아닌 것이다. `HUMAN_BROWSER` 는 가져오기의 결과라 가져오기 칸이 갖고, `CONNECTION` 은 브라우저를 넘기지 않는다. 범위는 지금 `BrowserWaitDemand` 의 "이번 켜기 뒤의 열린 화면 넘기기" 와 같다.
- **로그인 카드의 10분**(스펙 DECISION16): `LOGIN` 카드는 카드를 띄운 때나 사람이 카드에서 마지막으로 요청을 보낸 때부터 10분 안이면 사람 차지다. 지금 로그인 탭과 잠금을 닫는 기준(`BrowserLogins` 의 10분, 큰 작업 카드 스펙 DECISION36)과 같다. 마지막 요청 시각은 카드 로그인 진행 기록(`BrowserLogins`)의 마지막 요청 시각이고, 기록이 없으면(아직 손대지 않았거나 서버가 다시 뜬 뒤) 카드를 띄운 때다. 지금 그 시각은 제출, 승인 화면, 간편 로그인만 갱신하므로, 카드에서 원격 화면을 여는 요청과 그 화면이 열린 동안의 사람 입력도 갱신하게 한다. 원격 화면으로 직접 로그인하는 사람이 10분을 넘겨 차지를 잃지 않게 하려는 것이다. 로그인 잠금(`BrowserLoginHold`) 자체는 사람 차지를 만들지 않는다. Control Plane 이 저장한 로그인으로 스스로 다시 로그인할 때도 잡히기 때문이다.
- **승인한 실행의 두 모양**(스펙 DECISION36): 가져오기를 막는 실행은 지금 `BrowserApprovedRuns` 의 범위(브라우저를 쓰는 `FINANCIAL`, `PURCHASE` 줄의 `EXECUTING`) 그대로다. 그 밖의 승인 실행(글 저장 같은 플러그인 승인, 화면 조작 카드)은 차례 줄에서 승인 열쇠로 쥐어도 주인을 `AGENT` 로 답한다. 띠가 "에이전트가 쓰는 중이에요" 이고 가져올 수 있다.
- **빠른 판정**: 원격 화면의 입력은 입력마다 판정한다. 비서와 승인 실행은 차례 줄의 메모리라 바로 읽는다. 사람 차지는 DB 를 읽으므로 `BrowserOwnership` 이 사용자마다 마지막 판정을 메모리에 둔다. 다시 읽는 때는 셋이다. 주인이 바뀌는 자리가 내는 `BrowserOwnerChanged`, 열린 화면의 탭 확인(2초), 차례 줄 훑기(15초)다. 넘기기 쪽 사건은 넘기기가 바뀔 때 지금 내는 변경 사건 하나를 `connector` 가 듣고 낸다. 열고 닫는 길이 많아 길마다 내지 않는다. 메모리에 판정이 없으면 그 자리에서 읽는다.

### 원격 화면의 입력

`BrowserScreenSession.input` 의 막기를 바꾼다. 탭 고르기(`tab`)와 크기(`resize`), 두 손가락 확대(웹 안의 일)는 늘 된다.

| 주인 | PR1 | PR2 |
| --- | --- | --- |
| `AGENT`, `APPROVED` | 버린다 | 버린다 |
| `HUMAN` | 보낸다 | 보낸다 |
| `NONE` | 보낸다(지금처럼) | 버린다(스펙 DECISION27) |

- **Control Plane 이 로그인 칸을 채우는 탭**: 위 표와 함께 지금처럼 `BrowserAgentTabs.held` 인 탭의 입력도 버린다. 카드 로그인(사람 차지 동안)에서 Control Plane 이 값을 넣는 그 순간에 사람 입력이 끼지 않게 하는 지금 보호(`BrowserLoginDriver.agentHold`)를 남긴다. 그 밖의 `BrowserAgentTabs` 몫(비서가 붙은 탭의 FHD 크기 덮어쓰기, 화면이 따라가는 탭)도 그대로다.
- **시작 주소**(`/browser?url=`): 화면을 열 때 주는 주소도 같은 표를 따른다. 막히면 주소로 가지 않고 첫 탭에 붙기만 한다. 지금의 "첫 탭이 쥔 탭이면 새 탭에서 연다" 는 없앤다. 잠금이 브라우저 전체라 새 탭도 입력과 같다.

**PR1 의 화면 호환**(스펙 DECISION20). 웹을 바꾸지 않고 지금 띠가 새 판정을 따르게 한다.

- `tabs` 사건의 `agent` 는 PR1 부터 "주인이 `AGENT` 나 `APPROVED` 다" 로 모든 탭에 같은 값이다. 지금 웹은 지금 탭의 `agent` 로 "에이전트가 쓰는 중이에요" 띠와 "직접 할게요" 를 보이므로, 사람이 다른 탭으로 옮겨도 띠가 남는다. 웹의 "에이전트 탭 따라가기"(`use-screen-stream.ts`)는 목록의 첫 쥔 탭으로 옮기는데, `/json/list` 가 마지막으로 활동한 탭부터 주므로 비서가 일하는 탭이 첫 탭이다.
- `hold` 사건의 `human` 은 주인이 `HUMAN` 이다(가져오기와 넘기기 카드 모두). 그래서 로그인 카드가 열린 동안에도 "직접 하는 중이에요" 와 "돌려주기" 가 보인다. `approved` 는 주인이 `APPROVED` 다.

### 중계와 비서 도구의 거절

- **중계**(`BrowserGateway.open`, `watchHuman`, `created`): Control Plane 이 로그인 칸을 채우는 중이면 지금처럼 409 `BROWSER_LOGIN_BUSY` 가 먼저다(대화 안 로그인 설계 DECISION5 그대로). 그 밖에 사람 차지면 지금 가져오기처럼 423 과 4423 이다. 사람 차지가 시작되는 순간(넘기기 카드가 열린 때 포함) 열린 중계 연결을 닫는다(`BrowserHumanHold.kick` 을 `BrowserOwnerChanged` 에서 부른다).
- **Control Plane 브라우저 도구**(`BrowserTabControl`, `BrowserPageActs`, `BrowserHtmlRead`): 지금 `holds.held` 를 `BrowserOwnership.human` 으로 바꾼다.
- **카드에서 사람이 하는 로그인**(스펙 DECISION19): 로그인 카드의 요청(아이디와 비밀번호 넣기, 화면 조작, 다시 시도, 방법 고르기)이 부르는 `LoginFill`, `LoginElements`, `BrowserLoginDriver` 의 사람 잠금 확인을 뺀다. 사람이 누른 것이다. 비서의 저장 로그인 다시 로그인(`BrowserRelogin`, `ProviderRelogin`)은 비서 일이 차례를 쥔 채 부르므로 사람 차지면 지금처럼 건너뛴다.
- **되살리기**(`UserBrowserRevival`): 지금 "사람이 쥐고 있다" 면 다시 켜지 않는 자리를 사람 차지 판정으로 넓힌다. 되살리기는 비서 도구가 부르므로 사람 차지 동안은 부를 일이 없고, 이 확인은 방어다.

### 차례 줄의 바뀜

`BrowserTurns` 는 사용자마다 쥔 쪽 하나와 기다리는 줄을 메모리에 두는 지금 구조를 그대로 쓴다. 청하기(`request`, `await`)는 대화 번호를 함께 받는다(`AgentExecution` 의 대화). 칸 셋을 더한다.

| 칸 | 뜻 |
| --- | --- |
| `reserved` | 맡아 둔 자리. 사람 차지 때문에 브라우저를 놓은 일이다. 항목은 열쇠, 대화 번호, 까닭(`TAKEN` 가져간 일, `HANDED` 넘기기 카드를 띄운 일), 그 일의 탭, 풀린 시각이다 |
| `approvals` | 기다리는 승인한 실행. 맡아 둔 자리 다음, 기다리는 비서 일보다 앞이다(스펙 DECISION28) |
| `since` | 열쇠마다 처음 기다리기 시작한 시각. 상한을 센다 |

**사람 차지 동안**(`BrowserOwnership.human` 이 참):

- 줄은 차례를 주지 않는다. 쥔 쪽이 있었으면 맡아 둔 자리로 옮기고 쥔 쪽을 비운다. 가져오기면 까닭 `TAKEN`, 넘기기 카드면 `HANDED` 다.
- 청한 열쇠는 답 `HUMAN` 으로 기다리는 줄에 선다. 앞에 선 수는 세지 않는다.
- `TAKEN` 으로 맡은 열쇠가 청하면 답 `TAKEN`(아래 "가져오기와 멈춤"), `HANDED` 로 맡은 열쇠가 청하면 답 `HANDED` 다. `HANDED` 는 "사람에게 넘긴 카드가 열려 있다. 브라우저를 다시 부르지 않고 짧게 끝낸다" 이고 넘기기를 새로 적지 않는다.

**맡아 둔 자리를 받는 열쇠**: 하위 작업은 같은 열쇠가 다시 청할 때 받는다. 대화의 답은 이어 가는 답이 새 루트 실행이라 열쇠가 바뀌므로 둘 가운데 먼저 오는 쪽이 받는다.

- 지금 로그인 이어 가기의 `handOver(옛 열쇠, 새 열쇠)`. 지금 쥔 쪽, 기다리는 줄, `lapsed` 를 보는 것에 맡아 둔 자리를 더한다. `holdForHandOver` 도 그대로 쓴다.
- 같은 대화 번호로 청한 새 turn 열쇠. 돌려주기의 글로 열린 turn 이든, 그사이 사람이 보낸 새 글의 turn 이든 같다(스펙 DECISION32).

**사람 차지가 끝나면**: 줄은 `BrowserOwnerChanged` 나 훑기에서 사람 차지가 끝난 것을 보고, 맡아 둔 자리, 승인, 기다리는 비서 일 차례로 쥔 쪽을 고른다. 받을 열쇠가 아직 없는 맡아 둔 자리(이어 가는 turn 이 아직 열리지 않은 대화의 답)는 그 자리 자체가 쥔 쪽이 되어 다른 일은 `OTHER` 로 기다린다. 그 자리는 새 설정 `resume-hold`(3분) 안에 받는 열쇠가 없으면 놓인다. `resume-hold` 를 받는 자리는 이어 가는 길로 카드가 닫힌 일뿐이다(돌려주기, 카드의 "다 했어요", 로그인 끝이 `BrowserTurns.resuming` 으로 알린다). 그 밖에 끝난 일의 자리(가져간 뒤 브라우저 없이 끝난 답, "닫기" 로 끝난 카드)는 사람 차지가 끝날 때 빼고 그 탭을 닫는다. 이어 가는 turn 이 대화가 바쁘거나 배포 중 받지 않기로 늦게 열려도 줄을 오래 막지 않는다. 아직 카드가 열린 `HANDED` 자리는 사람 차지가 끝나야 올라가므로, 카드가 열린 채 올라갔다 내려가기를 되풀이하지 않는다.

**답의 사유**(`BrowserTurnAnswer`): 지금 `granted`, `ahead` 에 `reason` 을 더한다.

| 사유 | 하위 작업 | 그 밖의 실행 | 작업 과정과 줄의 글 |
| --- | --- | --- | --- |
| `OTHER` | 지금처럼 멈췄다가 브라우저 대기 | 지금처럼 `browser_turn_wait` | `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건`(스펙 DECISION12) |
| `HUMAN` | 같다 | 같다 | "브라우저를 돌려주시면 이어 할게요" |
| `TAKEN`, `HANDED` | 그 실행을 짧게 끝낸다 | 같다 | 아래 "가져오기와 멈춤" |
| `GAVE_UP` | 아래 "기다림과 포기" | 같다 | 같다 |

**없애는 것**: 로그인 카드가 차례를 5분 쥐는 `login-hold` 와 그 뒤 순서를 바꾸는 `lapsed` 의 시간 규칙, 로그인 잠금이 쥔 쪽을 막는 `lockedByOtherLogin` 을 없앤다. 로그인 카드가 열린 동안은 사람 차지라 줄 전체가 멈추고, 카드를 띄운 일은 맡아 둔 자리에 있다가 로그인을 마치면 먼저 쥔다(스펙 REQ5, DECISION16). 받은 차례를 하위 작업이 쓰기까지 기다리는 시간은 지금 `login-hold` 값(5분)을 새 이름 `subtask-start-hold` 로 남긴다. `grant-hold`(1분)는 그대로다.

**열쇠의 상태**(포트 `BrowserTurnHolders.HolderState`): 지금 `LOGIN` 을 `HANDED` 로 넓히고 `IDLE` 을 더한다.

| 상태 | 뜻 | 줄이 하는 일 |
| --- | --- | --- |
| `ACTIVE` | 실행 중이거나 곧 실행한다 | 자리를 지킨다 |
| `HANDED` | 그 일이 띄운 브라우저 넘기기 카드나 `HUMAN_BROWSER` 넘기기가 열려 있다. 카드의 범위는 위 "브라우저 넘기기 카드" 와 같다(이번 켜기 뒤, 로그인은 10분) | 쥔 쪽이면 맡아 둔 자리로 옮긴다. 맡아 둔 자리를 지킨다 |
| `IDLE` | 하위 작업이 질문이나 승인을 기다리며 `PAUSED` 다 | 쥔 쪽이면 놓는다. 그 일의 탭은 닫지 않는다 |
| `GONE` | 끝났다(답이 끝남, 실패, 중지, 하위 작업의 끝 상태, 승인 실행의 끝, 포기한 브라우저 대기) | 놓고 줄에서 뺀다. 이어 가는 길로 알린 맡아 둔 자리면 `resume-hold` 동안 남고, 그 밖에는 `BrowserWorkTabs.ended` 를 부른다 |

`ConnectorBrowserTurnHolders` 가 지금처럼 저장소만 읽어 답한다. 승인 열쇠는 그 줄이 `EXECUTING` 이거나, `PENDING`, `WAITING` 이면서 `BrowserQueuedApprovals` 에 차례를 받았거나 기다리는 기록이 있으면 `ACTIVE` 다. 차례를 받은 뒤 브라우저를 켜고 줄을 실행으로 바꾸기까지의 틈에 훑기가 그 열쇠를 놓지 않게 한다. 기다리는 승인은 이 판정으로 빼지 않고 수명과 상한으로만 뺀다. 상품 카드 열쇠(`offer:`)는 그 기록이 있는 동안 `ACTIVE` 이고 결정 뒤에는 만들어진 승인 줄의 상태를 따른다.

### 가져오기와 멈춤

```text
POST /api/v1/browser/takeover
  BrowserHumanHold.takeOver: 지금 판정(승인 실행이면 BROWSER_APPROVAL_RUNNING) 뒤 human_held_at 을 적는다
  BrowserTurns.takenOver(userId): 쥔 쪽이 있으면 맡아 둔 자리에 까닭 TAKEN 으로 둔다
  BrowserWorkTabs.humanStarted(browser): 탭 목록을 한 번 읽어 둔다(아래 "비서 일의 탭")
  BrowserOwnerChanged → 열린 중계 연결을 4423 으로 닫는다(지금)
가져간 일의 다음 브라우저 호출
  Control Plane 도구(BrowserToolAccess.turn)와 플러그인 판정(BrowserTurnRequests) → 답 TAKEN
    BrowserTakenNotices.record(실행, 그 일의 지금 탭) → connector 가 HUMAN_BROWSER 넘기기를 적는다
    도구의 답: 사용자가 브라우저를 가져갔다. 돌려줄 때까지 다시 부르지 않고 지금 단계에서 짧게 끝낸다
  이미 도는 플러그인 연결: 지금처럼 4423 → 플러그인이 human_browser 넘기기를 낸다
```

- **넘기기를 적는 방법**: `ConnectorHandoffs.record` 는 같은 호출의 판정 줄이 통과했어야 해서 쓸 수 없다. 지금 `BrowserLoginRequester` 처럼 Control Plane 이 넘기기 줄을 직접 만든다. 한 실행 트리에 열린 `HUMAN_BROWSER` 는 하나만 둔다. 먼저 살펴보기 트리에서는 지금 규칙대로 넘기기를 만들지 않고 도구의 답만 준다. 알림은 지금 규칙(회수한 대화가 아니면 알림, 스펙 DECISION26) 그대로다.
- **브라우저 호출이 없을 때 가져가면**(스펙 DECISION23): 서버는 답을 끊지 않는다. 그 일이 브라우저를 다시 부르지 않고 끝나면 맡아 둔 자리는 `GONE` 으로 빠지고, 돌려주기는 주인만 없음으로 바꾼다.
- **하위 작업**: 그 실행이 끝나면 열린 `HUMAN_BROWSER` 넘기기 때문에 지금처럼 `PAUSED`(확인 필요)다. 상태는 `HANDED` 라 맡아 둔 자리를 지킨다.
- **가져올 수 있는 승인 실행**(스펙 DECISION36): 화면 조작 카드는 지금처럼 `taken_over` 로, 플러그인 승인은 4423 으로 남은 단계가 멈춘다. 결과는 지금처럼 알림 줄로만 남고 이어 갈 일이 아니다. 맡아 둔 자리에 두지 않는다.

### 돌려주기와 이어 가기

```text
POST /api/v1/browser/give-back {handoffId?}      (대화 패널, /browser, 멈춘 일의 카드)
  BrowserHumanHold.giveBack: human_held_at 을 비우기 전에 그 값(쥔 시각)을 읽고 비운다
  사건 BrowserGivenBack(userId, 쥔 시각, handoffId) 를 커밋 뒤에 낸다
connector 의 BrowserGiveBackResumer 가 듣는다. 고르는 카드는
  handoffId 의 카드(멈춘 일의 카드에서 눌렀을 때. 오래된 카드도 된다)
  쥔 시각 뒤에 생긴 열린 HUMAN_BROWSER 넘기기
  사람 차지를 만드는 열린 브라우저 넘기기 카드(스펙 DECISION31)
카드마다
  1. 그 카드 뒤에 사람이 그 대화에 글을 보냈으면: 이어 가지 않고 MOVED_ON 으로 닫는다(스펙 DECISION32, 지금 HandoffButtons.movedOn 과 같은 판정)
  2. 아니면 그 카드의 "다 했어요" 와 같은 길(HandoffButtons)로 닫는다
     답이 RESUMED(하위 작업, 대화 답의 로그인과 연결 넘기기): 이미 서버가 이어 간다
     답이 CONTINUE(대화 답의 그 밖의 카드, HUMAN_BROWSER): 그 카드의 "다 했어요" 글을 서버가 넣는다
       쓸 수 있는 대화: 대기 메시지(PendingMessageService.enqueue, NextTurnDispatcher.tryNext)
       읽기 전용 대화(예약 작업, 먼저 살펴보기, 보관함): 이어 가는 turn(ChatService.runContinuation, 큰 작업 카드 PR4 의 길)
  3. 이어 가는 카드의 일을 맡아 둔 자리에 둔다(서버가 다시 떠 자리가 없었으면 이때 다시 만든다)
BrowserOwnerChanged → 줄이 맡아 둔 자리부터 차례를 준다
```

- **정해 둔 글**: `HUMAN_BROWSER` 의 "다 했어요" 글은 "내 브라우저를 돌려줬어요. 멈춘 단계부터 이어서 해 주세요."(스펙 REQ7)다. 그 밖의 카드는 지금 웹의 `handoffDoneText` 와 같은 글을 서버가 갖는다. PR1 은 대화 패널의 웹 쪽 글 보내기를 지운다. 두 쪽이 함께 보내면 글이 두 번 간다.
- **결제 카드**(스펙 DECISION31, 아래 DECISION19): "결제했어요" 와 같은 길로 닫고, 비서는 주문 내역을 읽어 결제가 실제로 됐는지 확인한다. 결제가 없으면 "확인되지 않았어요" 라고 알린다. 돈이 오가는 동작은 없다. 결제 카드만 남았을 때 돌려주기가 글을 보내지 않던 [함께 보기 스펙](../browser-cowork/spec.md) 의 DECISION22(사용자 2026-11-16)를 이 결정이 바꾼다
- **카드의 "다 했어요" 가 곧 돌려주기다**: PR1 부터 `HUMAN_BROWSER` 카드의 "다 했어요"(`HandoffButtons`)는 서버에서 그 카드로 돌려주기를 하고 `RESUMED` 를 답한다. 웹이 아직 "돌려주기" 단추가 아니어도 잠금이 풀리고 글이 한 번만 간다.
- **오래된 `HUMAN_BROWSER` 카드**: 이 카드는 같은 플러그인의 다음 성공 호출로만 닫혀 며칠씩 남는다. 화면에서 누른 돌려주기는 이번 가져오기 뒤의 카드만 고르므로 옛 카드의 일을 되살리지 않는다. 옛 카드는 그 카드의 단추를 눌렀을 때만 이어 간다.
- **브라우저가 꺼진 뒤의 돌려주기**(스펙 DECISION30, DECISION34): 끄기가 `human_held_at` 을 비우므로 화면의 돌려주기에는 고를 카드가 없다. 멈춘 일의 카드에 남은 단추로 이어 간다.
- **탭이 사라졌으면**(스펙 DECISION34): 이어 가는 일이 `unknown_tab` 이나 `browser_restarted` 를 받고 새 탭을 연다. 도구 안내가 "새 탭으로 할 수 있는 데부터 다시 하고 처음부터 다시 했다고 알린다" 를 갖는다.

### 비서 일의 탭

새 부품 `browser.application.BrowserWorkTabs`(메모리, 브라우저마다):

| 칸 | 뜻 |
| --- | --- |
| 탭의 주인 열쇠 | 비서 일이 그 일이 차례를 쥔 동안 만든 탭이 어느 열쇠의 것인가. 사람이 만든 탭은 없다 |
| 열쇠의 지금 탭 | 그 일이 지금 쓰는 탭 하나 |
| 닫을 탭 | 끝난 일의 탭 가운데 지킴 때문에 아직 닫지 못한 것 |
| 남긴 탭 | 보여 주려고 남긴 탭. 어느 일의 것도 아니다 |
| 본 탭 | 주인이 바뀔 때 읽은 탭 목록. 새로 생긴 탭이 그 사이 누구의 차례였는지 정한다 |

- **탭을 붙이는 때**: 중계의 `/json/new`(`BrowserGateway.created`)와 Control Plane 도구의 탭 열기는 그 순간 차례를 쥔 열쇠에 붙인다. 차례 줄이 한 번에 한 일만 쥐므로 중계가 호출한 실행을 몰라도 맞다. 쥔 쪽이 없으면 붙이지 않는다.
- **새 창**: 페이지가 연 새 창은 연 탭이 화면이나 도구가 읽을 때 늦게 알려진다. 그래서 주인이 바뀔 때(차례를 주고 놓을 때, 사람 차지가 시작되고 끝날 때) 탭 목록과 연 탭(`CdpConnector.openers`)을 한 번 읽는다. 읽기는 차례 줄의 잠금 밖, 작업 스레드에서 한다. 차례를 주고 놓는 일은 도구 판정의 제한 시간 안에서 일어나기 때문이다. 앞의 읽기 뒤에 새로 보인 탭은 그 사이의 주인 것이다. 그 사이 주인이 비서 일이고 연 탭이 그 일의 탭이면 그 일에 붙이고, 사람 차지였으면 사람 탭이다. 사람이 가져간 동안 비서 탭에서 연 팝업이 비서 일로 잘못 붙어 닫히지 않는다.
- **넘겨받는 때**: 비서 일이 다른 일이 만든 탭을 Control Plane 도구나 중계 연결로 쓰면 그 일의 탭이 된다. 승인한 주문서 채우기가 넘긴 상품 탭(스펙 DECISION35)과 이어 가는 일이 받는 멈춘 일의 탭(스펙 DECISION24)이 이 길이다. 맡아 둔 자리를 받는 열쇠는 그 자리의 탭을 함께 받는다. 사람 탭은 써도 그 일의 탭이 되지 않는다(스펙 DECISION14).
- **지금 탭**: 탭 열기와 읽기, 조작이 그 탭을 지금 탭으로 둔다. 그 일의 탭에서 새 창이 열리면 새 창이 지금 탭이고, 새 창이 닫히면 연 탭으로 돌아온다(스펙 DECISION17). 사람 탭에 관한 요청이면 그 사람 탭이 지금 탭이다.
- **브라우저가 다시 켜지면** 그 브라우저의 기록을 모두 지운다. 켠 직후 탭 정리(`RestoredTabCleanup`)가 복원된 탭을 닫고, CDP 탭 번호는 Chrome 프로세스마다 새로 매겨지므로 옛 기록이 새 탭을 가리키지 않게 한다. 끄기도 같다.

**탭 하나 규칙**(REQ3, 스펙 DECISION2):

| 도구 | 지금 | 바꾼 뒤 |
| --- | --- | --- |
| `browser_tab_open` | 늘 새 탭 | 그 일의 지금 탭이 그 일의 탭이고 지킬 탭이 아니면 그 탭에서 주소를 바꾸고 같은 `tab_id` 와 `reused: true` 를 준다. 지금 탭이 없거나, 사람 탭이거나, 남긴 탭이거나, 지킬 탭(`BrowserKeptTabs`, 로그인 탭)이면 새 탭을 연다(스펙 DECISION14, DECISION35) |
| `browser_tab_keep`(새 도구) | 없음 | 그 일의 탭 하나를 보여 주려고 남긴 탭으로 표시한다. 일이 끝나도 닫지 않고, 그 일의 다음 탭 열기는 새 탭이다 |
| 플러그인 | 호출마다 자기 탭 하나 | 그대로. 호출이 끝나며 지금처럼 그 탭을 닫고, 남긴 탭은 일이 끝날 때 아래 규칙으로 닫는다 |
| `browser_tabs` | 다른 작업이 쓰는 탭을 뺀다 | 다른 열쇠의 탭과 닫을 탭을 뺀다. 남긴 탭과 사람 탭은 보인다 |

`browser_tab_close` 로 사람이 시킨 탭 닫기는 지금처럼 된다.
`browser_tab_keep` 은 브라우저 도구라 지금 `WithheldToolContent` 의 규칙대로 결과를 실행 기록에 남기지 않는다. 대신 탭 번호와 사이트 이름만 남긴다. 탭 번호는 Chrome 이 매긴 뜻 없는 값이라 사용자 정보가 아니다. 이 두 값이 "열어 둔 탭" 카드의 자료다.

### 탭을 닫는 때

`BrowserWorkTabs.ended(열쇠)` 는 줄이 그 열쇠를 `GONE` 으로 보고 맡아 둔 자리에도 없을 때, 그리고 맡아 둔 자리가 수명을 다할 때 부른다. `IDLE` 과 `HANDED` 는 끝이 아니다.

```text
ended(열쇠)
  탭 목록과 연 탭을 한 번 읽어 그 열쇠의 새 창을 붙인다
  그 열쇠의 탭마다
    남긴 탭이거나 다른 열쇠가 넘겨받았다 → 건너뛴다
    지킬 탭이다(BrowserKeptTabs, 로그인 탭) → 닫을 탭에 둔다
    그 밖 → 닫는다
닫을 탭은 줄 훑기(15초)마다 다시 본다. 지킴이 풀렸고 아무도 넘겨받지 않았으면 닫는다
사람 차지 동안은 어떤 탭도 닫지 않는다. 사람이 그 탭에서 일하는 중일 수 있다
```

- **지킬 탭**: 지금 `BrowserKeptTabs`(열린 넘기기가 가리키는 탭, 살아 있는 `WAITING` 승인 줄의 탭)에 탭을 가리키는 기다리는 승인 줄(화면 조작 카드, 탭을 가리키는 플러그인 승인 카드)을 더한다(스펙 DECISION22). 로그인 탭은 지금 `BrowserLoginHold.guarded` 다. 판정하지 못하면 닫지 않는다.
- **이어 가는 일의 탭**: 돌려주기나 카드를 마쳐 맡아 둔 자리로 간 일의 탭은 옛 열쇠가 `GONE` 이 돼도 그 자리에 붙어 있어 닫히지 않는다. 받는 열쇠가 오면 넘어가고, `resume-hold` 가 지나 자리가 놓이면 그때 위 규칙으로 닫는다(스펙 DECISION24).
- **승인 열쇠의 탭**(스펙 DECISION35): 승인한 실행이 끝나 `GONE` 이 돼도 그 탭을 가리키는 `WAITING` 줄이 지켜 닫을 탭에 남는다. 이어 가는 비서 일이 그 탭을 쓰면 넘겨받고, 그 일이 끝날 때 닫는다.
- **실패**: 닫기 실패는 경고 로그만 남긴다. 남은 탭은 브라우저가 꺼질 때 사라진다.

### 기다림과 포기

| 기다리는 쪽 | 상한 | 넘으면 |
| --- | --- | --- |
| 대화의 답, 예약 작업, 먼저 살펴보기(`browser_turn_wait`) | 처음 막힌 때부터 10분. 그 실행의 남은 시간이 1분 아래로 떨어지면 그때 | `browser_turn_wait` 가 `gave_up` 을 답하고 줄에서 뺀다. 그 실행의 뒤 브라우저 호출도 `GAVE_UP` 이다. 모델은 "브라우저를 오래 쓸 수 없어 멈췄어요. 다시 말씀해 주시면 이어 할게요" 처럼 까닭을 알리고 끝낸다 |
| 하위 작업(`BROWSER_WAIT`) | 브라우저 대기가 된 때(`paused_at`)부터 10분 | 1분 훑기(`SubtaskScheduler`)가 줄에서 뺀다. 저장 상태는 `BROWSER_WAIT` 그대로이고 카드 응답이 시간 지남으로 계산한다 |
| 승인한 실행 | 차례를 청한 때부터 10분 | 아래 "승인한 실행의 줄 서기" |

- **값**: 설정 `assistant.browser-turn.give-up-after`(기본 10분)이다. 로그인 카드의 10분과 앞 일의 브라우저 작업 몇 건을 기다릴 수 있고, 오래된 일이 뒤늦게 돌지 않게 하는 길이다. 대화의 답은 Hermes 실행 한도(지금 5분)가 먼저 오므로 남은 시간 기준이 실제 상한이다. 남은 시간은 그 실행의 시작 시각과 그 실행 종류의 한도(`hermes.run-timeout`, `hermes.background-run-timeout`, 살펴보기의 `max-duration`)로 계산한다. 실행 줄에 한도가 저장돼 있으면 그 값을 쓴다. 계획 단계에서 어느 쪽인지 확인한다.
- **기다림 시계**: 줄이 열쇠마다 처음 기다리기 시작한 시각을 둔다. 사람 차지 동안에도 멈추지 않는다(스펙 DECISION33). 하위 작업은 저장된 `paused_at` 을 쓰므로 서버가 다시 떠도 같다.
- **하위 작업의 시간 지남**(스펙 DECISION13): `SubtaskWaitState` 에 브라우저 포기를 더해, 상한이 지난 `BROWSER_WAIT` 를 줄 상태 `TIMED_OUT` 으로 계산한다. 다시 시도하지 않는다. 기동 뒤 줄 다시 세우기가 건너뛰고, 차례 줄 상태는 `GONE` 이다. 카드 응답의 줄에 `timedOut: "BROWSER"` 를 더한다. 시간 지남을 그리는 웹(구매 PR7, 이 기능 PR2)은 이 값이면 "다시 찾기" 대신 그만두기만 보인다. 지금 main 의 웹은 `TIMED_OUT` 을 그리지 않는다.

### 승인한 실행의 줄 서기

기준은 브라우저를 실제로 쓰는 호출이다. 승인한 플러그인 실행을 보내는 호출(`hermes.executeApproved`, 브라우저 플러그인일 때의 `ConnectorActionApproval` 의 `connector.execute`)과 Control Plane 이 스스로 브라우저를 조작하는 실행(`BrowserPageActRunner`, 결제 확인의 읽기)이 그 전에 차례를 받는다. 줄의 상태 전이를 기준으로 하지 않는다. 브라우저를 쓰지 않는 전이(결제 인증 끝내기, 결제하지 않고 끝난 줄 기록)가 있고, 결과를 읽은 뒤에 전이하는 길도 있기 때문이다. 기다림은 그 길의 결정과 전이보다 앞에서 해, 기다리는 동안 줄의 상태가 바뀌지 않게 한다.

| 길 | 열쇠 |
| --- | --- |
| 승인 단추: `ConnectorActionService.approve`(일반, 금융, 구매), `ContentDraftSaveApproval.approve`, 화면 조작 카드(`ControlPlaneApprovals`, `BrowserPageActRunner`) | `action:<공개 번호>` |
| 상품 카드의 결제 결정(`ProductOffers` 에서 `PurchasePaymentExecutions` 로). 이 길은 결정하는 트랜잭션 안에서 승인 줄을 만들고 바로 실행으로 바꾸므로, 결정 전에 줄에 서고 차례가 오면 결정과 실행을 한다 | `offer:<상품 카드 공개 번호>` |
| 저장한 로그인으로 다시 로그인한 뒤 주문서 채우기 이어 가기(`CheckoutRelogins.resumeRelogged`) | 같다 |
| 결제 인증 카드를 닫은 뒤 결과 읽기(`ConnectorHandoffs` 의 결제 확인) | 같다 |
| `approval_resume`(`McpApprovalResumeTool`) | 부른 비서 일의 열쇠. 도구가 먼저 그 일의 차례를 청한다(`BrowserToolAccess.turn` 과 같은 자리). 그 일이 쥔 채로 실행해 자기 열쇠 뒤에 서서 기다리지 않는다 |

계획은 위 호출 자리를 모두 찾아 이 표와 맞추고, 호출 자리가 표 밖에 생기면 실패하는 테스트를 둔다. 상품 카드를 붙이며 줄을 실행 상태로 만드는 자리(`ConnectorFinancialProducer`)처럼 브라우저를 부르지 않는 전이는 표에 넣지 않는다.

```text
차례 청하기(승인 열쇠)
  사람 차지 → 승인 단추는 CONNECTOR_BROWSER_HELD(지금 그대로, 스펙 REQ11). 다른 길은 그 길의 지금 "사람이 쥔" 처리
  차례 → 지금 길을 그대로 돈다
  차례가 아님 → BrowserQueuedApprovals 에 (사용자, 줄 번호, 길, 그 길의 인자)를 두고
               승인 단추의 응답은 줄 그대로에 browserQueue {state: QUEUED, ahead}
BrowserTurnGranted("action:..", "offer:..") 를 BrowserQueuedApprovals 가 듣는다
  그 길이 아직 시작할 수 있으면(승인 줄은 PENDING, WAITING, 상품 카드는 결정 전) 수명 안에서 그 사용자의 이름으로 같은 길을 부른다
  상한이 지났으면 그 길을 부르지 않는다. 승인 단추는 browserQueue {state: GAVE_UP}, 다른 길은 그 길의 지금 실패 처리(브라우저를 쓸 수 없음)
```

- **기다리는 동안 줄의 상태**: 바꾸지 않는다(`PENDING`, `WAITING`). 새 상태를 저장하지 않는다(스펙 DECISION21). 서버가 다시 뜨면 기다리던 승인을 잃고 카드는 평범한 승인 대기로 돌아간다. 사람이 다시 누르면 된다.
- **두 번 돌지 않는다**: 같은 줄을 실행으로 바꾸는 전이는 지금처럼 행 잠금 아래에서 한 번만 일어난다.
- **사람이 그사이 가져가면**(스펙 DECISION33): 승인 열쇠는 `approvals` 에 남고 시계는 간다. 돌려주면 맡아 둔 자리 다음에 실행한다.

### Hermes 도구 안내(PR1)

모델이 받는 글만 바꾼다. Hermes core 와 toolset 목록은 바꾸지 않는다. `browser_tab_keep` 은 Control Plane MCP 의 브라우저 도구 묶음(`McpBrowserTabDefinitions`)에 더하므로 지금 브라우저 도구를 받는 에이전트가 함께 받는다.

| 자리 | 글 |
| --- | --- |
| `browser_tab_open` 설명 | 일 하나에 탭 하나다. 다른 주소로 가면 같은 탭에서 주소가 바뀐다. 사람이 연 탭은 주소를 바꾸지 않는다 |
| 읽기와 조작 도구의 설명(`browser_page_read`, `browser_page_act`, `browser_page_click`) | 누른 뒤 사이트가 새 창을 띄우면 `browser_tabs` 로 그 창을 찾아 이어 일한다. 새 창이 닫히면 앞 탭으로 돌아온다 |
| `browser_tab_keep` 설명 | 사용자가 보려고 시킨 화면이면 일을 마치기 전에 그 탭을 남긴다. 작업 중에 지나간 탭은 남기지 않는다 |
| `browser_tab_close` 설명 | 이 작업의 탭은 일이 끝나면 저절로 닫힌다. 사용자가 닫으라고 한 탭만 닫는다 |
| 차례 청하기의 막는 글(`BrowserTurnRequests`) | 사유마다 하나. `HUMAN` 은 "사용자가 브라우저를 쓰는 중이다. browser_turn_wait 로 기다린다", `TAKEN` 은 "사용자가 브라우저를 가져갔다. 돌려줄 때까지 브라우저를 다시 부르지 않고 지금 단계에서 짧게 끝낸다", `HANDED` 는 위 "차례 줄의 바뀜" 의 글, `GAVE_UP` 은 위 포기 글 |
| `browser_turn_wait` 설명과 답 | `gave_up` 을 더한다. 이어 갈 때 탭이 사라졌으면 새 탭으로 할 수 있는 데부터 하고 그렇게 알린다 |
| 플러그인의 `human_browser` 안내(쇼핑, 블로그) | 지금 글 그대로다 |

### PR2 화면과 API

| API | 바뀌는 것 |
| --- | --- |
| 화면 사건(`GET /api/v1/browser/screen`) | 새 사건 `owner`: `{owner: "AGENT" \| "APPROVED" \| "HUMAN" \| "NONE"}`. 처음 붙을 때, 탭 확인마다 바뀌었으면, `BrowserOwnerChanged` 를 받으면 보낸다. 옛 `hold` 사건과 `tabs` 의 `agent` 는 한 배포 동안 남겨 오래 열린 옛 웹이 띠를 잃지 않게 하고, 그다음 브라우저 PR 이 지운다 |
| `GET /api/v1/browser` | `owner` 를 더한다 |
| 실행의 도구 줄 | `browser_turn_wait` 의 줄에 `detailKind`(`browser_human`, `browser_other`, `browser_gave_up`)를 더한다. `BrowserToolSites.record` 가 사유와 함께 적는다. `browser_tab_keep` 의 줄은 탭 번호를 보낸다 |
| 맡긴 일 카드의 줄 | `progress.browserWait: {reason: "HUMAN" \| "OTHER", ahead}`, 시간 지남 줄의 `timedOut: "BROWSER"` |
| 승인 줄 응답 | `browserQueue: {state: "QUEUED" \| "GAVE_UP", ahead}` |
| `POST /give-back` | `handoffId` 를 받는다(PR1 에서 서버가 받고, PR2 웹이 카드에서 보낸다) |

| 화면 | 그리는 것 |
| --- | --- |
| 띠(`screen-hold-band.tsx`, `/browser` 와 대화 패널이 같은 부품) | 스펙 REQ2 의 네 띠. `NONE` 은 "보기 전용이에요" 와 "직접 할게요". 막힌 입력의 확인 띠는 `AGENT` 와 `NONE` 에서 뜨고 `APPROVED` 에서는 뜨지 않는다 |
| `/browser` 의 로그인과 주소 열기 | 사람 차지가 아니면 주소 칸과 시작 주소를 막는다. "직접 할게요" 를 누른 뒤에 쓴다(스펙 DECISION27) |
| 기다리는 답과 하위 작업 줄 | `browser_human` 이나 `HUMAN` 이면 "브라우저를 돌려주시면 이어 할게요" 와 "돌려주기". 그 밖은 서버 글 그대로 |
| 멈춘 일의 카드 | `HUMAN_BROWSER` 카드의 단추를 "다 했어요" 에서 "돌려주기" 로 바꾼다. 누르면 `POST /give-back {handoffId}` 다 |
| 승인 카드 | `QUEUED` 면 "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요", `GAVE_UP` 이면 "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요" |
| 열어 둔 탭 카드 | 답의 작업 과정에 `browser_tab_keep` 줄이 있으면 답 아래에 카드를 두고, 누르면 옆 패널 화면을 그 탭으로 연다(지금 화면의 `startTab`). 탭이 없으면 "탭이 닫혔어요" |
| 답의 브라우저 카드 | 탭이 없으면 "탭이 닫혔어요"(스펙 REQ4) |

## 실패와 일관성

- **가져오기와 차례 주기의 경합**: 가져오기는 `human_held_at` 을 커밋한 뒤 `BrowserTurns.takenOver` 를 부르고, 줄은 차례를 주기 직전에 사람 차지를 다시 본다. 사이에 차례를 받은 일은 다음 브라우저 호출에서 `TAKEN` 이고, 이미 연 중계 연결은 4423 으로 닫힌다. 지금 회수와 같은 방식이다.
- **승인 실행의 차례와 실행 사이**: 차례를 받은 승인 열쇠는 브라우저를 켜고 줄을 실행으로 바꾸기까지 시간이 걸린다. 그동안 `BrowserQueuedApprovals` 의 기록이 열쇠를 `ACTIVE` 로 지켜 다음 일이 차례를 받지 않는다. 길이 실패로 끝나면 기록을 지워 놓는다.
- **주인 판정의 메모리 값이 낡았을 때**: 사건, 화면의 탭 확인(2초), 줄 훑기(15초)가 다시 읽는다. 사건을 놓쳐도 15초 안에 맞는다. 판정을 읽지 못하면 PR2 는 입력을 버리는 쪽이고, PR1 은 차례 줄(메모리)만 보므로 놓칠 것이 없다. 줄은 판정을 읽지 못하면 사람 차지로 보고 차례를 주지 않는다. 다음 훑기에서 다시 본다.
- **서버가 다시 뜨면**: 차례 줄, 맡아 둔 자리, 기다리는 승인, 비서 일의 탭이 사라진다. 가져오기(`human_held_at`)와 넘기기 카드는 남아 사람 차지는 그대로다. 도는 비서 일은 끝나고(지금 기동 정리), 하위 작업의 브라우저 대기는 지금처럼 다시 선다. 돌려주기는 DB 의 카드로 이어 갈 일을 고르고 맡아 둔 자리를 다시 만든다. 끝난 일의 탭은 닫지 못하고 브라우저가 꺼질 때 사라진다.
- **브라우저가 꺼지거나 다시 켜지면**: 끄기가 `human_held_at` 을 비우고(지금) 줄은 사람 차지가 끝난 것을 본다. 멈춘 일은 돌려주기 없이 이어 가지 않는다(스펙 DECISION30). `HUMAN_BROWSER` 넘기기는 이번 켜기와 상관없이 `HANDED` 라 맡아 둔 자리에 남는다. 그 자리는 사람 차지가 아니므로 올라가 `resume-hold` 뒤 놓이고, 카드의 단추로 이어 가면 다시 맡는다.
- **돌려주기의 부분 실패**: 카드마다 따로 닫고 글을 넣는다. 하나가 실패하면 그 카드는 열린 채 남고 그 카드의 단추로 다시 할 수 있다. 사람 차지는 이미 풀려 있다.
- **배포 순서**: PR1 은 Control Plane 과 웹 한 곳(대화 패널의 돌려주기 글 지우기)이 같은 배포로 나간다. 웹이 먼저 나가면 그사이 대화 패널의 돌려주기가 글을 보내지 않고, Control Plane 이 먼저 나가면 글이 두 번 간다. 플러그인과 fos-ctx 는 바뀌지 않는다. PR2 는 웹과 API 가 함께 나가고 옛 사건 칸을 한 배포 동안 남긴다.
- **rule-68**: `human_held_at` 은 지금처럼 조건부 갱신으로만 쓴다. 새 칸은 없다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | `BrowserScreenSession` 단위 테스트: 주인마다 입력 종류별로 보내는지, 로그인 채우기 탭, 시작 주소. PR2 브라우저 테스트(데스크톱, 모바일): `NONE` 의 보기 전용 |
| REQ2 | PR1 은 `tabs` 의 `agent` 와 `hold` 의 `human` 단위 테스트. PR2 브라우저 테스트: 네 띠와 2초 안의 바뀜 |
| REQ3 | `BrowserWorkTabs` 와 `browser_tab_open` 의 단위 테스트(주소 바꾸기, 사람 탭, 지킬 탭, 새 창 옮기기와 되돌아오기, 사람 차지 동안 생긴 팝업). 품질 묶음 `browser-lock` 에 "여러 사이트를 차례로 보기" 문항 |
| REQ4 | `BrowserWorkTabs.ended` 단위 테스트(지킬 탭, 넘겨받은 탭, 남긴 탭, 맡아 둔 자리, 사람 차지 동안). 차례 줄과 함께 도는 통합 테스트에서 일이 끝나면 탭이 닫힌다. 품질 묶음에 "지도에서 강남역 열어 줘" 문항(남긴 탭) |
| REQ5 | 넘기기 기록과 닫힘, 로그인 카드의 10분에 주인이 바뀌는 통합 테스트(`BrowserOwnership`, `ConnectorBrowserHumanCards`). 저장 로그인 다시 로그인이 주인을 바꾸지 않는 테스트 |
| REQ6 | 가져간 뒤 다음 Control Plane 도구와 플러그인 판정이 `TAKEN` 으로 끝나고 `HUMAN_BROWSER` 넘기기가 하나 생기는 통합 테스트. 하위 작업은 `PAUSED`. 먼저 살펴보기 트리는 넘기기 없음 |
| REQ7 | 돌려주기 통합 테스트: 하위 작업은 메시지 없이 다시 진행, 대화의 답은 대기 메시지 하나, 새 글이 먼저 온 대화는 `MOVED_ON` 이고 글 없음, `CONTINUE` 카드는 서버가 글을 넣음, 읽기 전용 대화는 이어 가는 turn, 옛 `HUMAN_BROWSER` 카드는 화면의 돌려주기가 건드리지 않음, 이어 가는 답이 멈춘 탭을 받음. 사람 계정 왕복 한 번(가져오기는 품질 묶음의 평가 사용자가 할 수 없다) |
| REQ8 | `BrowserTurnsTest`: 사람 차지 동안 차례를 주지 않고 맡아 둔 자리, 승인, 기다리는 일 순서로 준다. 대화 번호로 받기와 `handOver` 로 받기, `resume-hold` |
| REQ9 | 지금 `BrowserTurnsTest` 와 글 바뀜 |
| REQ10 | 상한과 남은 시간 포기의 단위 테스트(`McpBrowserTurnWaitToolTest`), 하위 작업 시간 지남의 카드 응답 테스트 |
| REQ11 | 승인 줄 서기 통합 테스트: 차례가 오면 실행, 차례와 실행 사이에 훑기가 놓지 않음, 상한이 지나면 줄 그대로 `GAVE_UP`, 사람이 쥔 동안 `CONNECTOR_BROWSER_HELD`. 두 전이의 호출 자리가 표와 같은지 보는 테스트 |

실제 브라우저 탭 닫기와 중계 4423 은 지금 `browser-image` 검사와 fake CDP 로 본다. 사람의 가져오기와 돌려주기는 묶음 문항이 할 수 없어 PR 마다 사람 계정 왕복 한 번으로 확인하고 까닭을 PR 본문에 적는다.

## PR 나눔

스펙 DECISION20 의 두 PR 이다.

| PR | 담는 것 | 요구사항 |
| --- | --- | --- |
| PR1 | `BrowserOwnership` 과 사람 차지가 생기는 두 곳, 화면 입력 막기(비서와 승인 실행), 중계와 도구의 거절 판정, 차례 줄의 맡아 둔 자리와 승인 순서와 사유, 로그인 5분 쥐기 없애기, 가져간 일의 멈춤과 `HUMAN_BROWSER` 적기, 돌려주기 이어 가기와 `handoffId`, `BrowserWorkTabs` 와 탭 하나 규칙과 `browser_tab_keep`, 일 끝의 탭 닫기, 기다림 상한과 포기, 승인 줄 서기, 10분 풀림 없애기, 도구 안내 글. 웹은 대화 패널의 돌려주기 글 보내기를 지우는 한 곳뿐이다 | REQ1, REQ3~REQ11 |
| PR2 | 화면 사건 `owner` 와 `GET /browser` 의 `owner`, `NONE` 의 보기 전용과 띠, 시작 주소 막기, 기다리는 답과 하위 작업 줄과 승인 카드의 글과 단추, 멈춘 일 카드의 "돌려주기", 열어 둔 탭 카드, 닫힌 탭 표시 | REQ2, REQ7, REQ8, REQ9, REQ11 의 화면 |

PR1 은 크다. 계획은 PR1 안을 "주인 판정과 입력 막기", "차례 줄과 멈춤, 이어 가기", "승인 줄 서기와 포기", "비서 일의 탭" 단계로 나눠 커밋한다. 같은 층이라 PR 을 더 나누지 않는다(층으로 나누는 규칙).

## 함께 고치는 문서

이 PR 은 이 설계와 ADR, 스펙의 고침 줄만 고친다. 지금 동작을 적는 README 와 `flow.md` 는 그 동작을 바꾸는 PR 이 고친다.

| 고칠 문서 | 무엇을 | PR |
| --- | --- | --- |
| [함께 보기 스펙](../browser-cowork/spec.md) | 맨 위 고침 줄. REQ4, DECISION5(쥔 탭), DECISION3(사람이 쥔 동안 기다리지 않음), DECISION7(10분 풀림), DECISION12, DECISION24(돌려주기 글), DECISION22(결제 카드만 남았을 때 돌려주기가 글을 보내지 않음) | 이 PR |
| [사용자 브라우저 스펙](../user-browser/spec.md) | 맨 위 고침 줄. 아무도 쓰지 않을 때 바로 조작하던 것 | 이 PR |
| [에이전트의 내 브라우저 조작 스펙](../agent-browser/spec.md) | 맨 위 고침 줄. 탭 열기를 일마다 여러 번 하던 것 | 이 PR |
| [큰 작업 카드 스펙](../../agent/multi-task-card/spec.md) | 맨 위 고침 줄. REQ8 의 기다림 글과 5분, DECISION22, DECISION28(사람의 원격 화면은 줄 밖), DECISION36, 승인한 실행이 줄에 서지 않던 것 | 이 PR |
| [함께 보기 설계](../browser-cowork/design.md) 의 "PR2 에이전트가 쥔 탭", "PR3 사람 잠금" | 개정 줄로 이 설계를 가리킨다 | PR1 |
| [함께 보기](../browser-cowork/README.md) 와 [흐름](../browser-cowork/flow.md) | 주인 판정, 가져간 일의 멈춤, 돌려주기 이어 가기, 10분 풀림 없앰 | PR1 |
| [사용자 브라우저 흐름](../user-browser/flow.md) 의 "상태 전이" 사람 잠금 줄과 "대화 위 화면" | 풀리는 때. PR2 는 보기 전용과 띠 | PR1, PR2 |
| [에이전트 브라우저 흐름](../agent-browser/flow.md) 의 도구 | 탭 하나, `browser_tab_keep`, 기다림 글과 포기 | PR1 |
| [큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 "브라우저 차례(PR3)" 와 [흐름](../../agent/multi-task-card/flow.md) 의 "브라우저 차례" | 개정 줄, 사람 차지와 맡아 둔 자리, 5분 없앰, 승인 줄 서기, 포기 | PR1 |
| [대화 안 로그인 설계](../in-chat-login/design.md) 의 "PR1 로그인 탭과 잠금" 과 [흐름](../in-chat-login/flow.md) | 로그인 카드가 사람 차지이고 차례 5분이 없어짐, 카드 로그인은 사람의 조작. 중계의 409 는 그대로 | PR1 |
| [플러그인 도구 정책](../../connectors/connector-policy/README.md) 의 "도구 호출 판정" | 차례 청하기의 사유 | PR1 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `user_browser` | `human_held_at` 이 풀리는 때 | PR1 |
| [`contracts/control-plane/browser.yaml`](../../../../contracts/control-plane/browser.yaml) | 돌려주기의 `handoffId` | PR1 |
| 같은 계약과 승인, 카드 계약 | `owner`, `browserQueue`, `browserWait`, `timedOut` | PR2 |
| 이 기능의 README 와 `flow.md` | 지금 동작 | PR1, PR2 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 이 설계의 DECISION1~DECISION4, DECISION7, DECISION13 | architecture | [ADR-20261208 / browser-owner](../../../adr/ADR-20261208-browser-owner.md). [ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md) 의 쥔 탭, 사람이 쥔 동안의 거절, 10분 풀림과 [ADR-20261205 / browser-turn](../../../../backend/docs/adr/ADR-20261205-browser-turn.md) 의 로그인 5분, "사람은 줄 밖", 승인 실행이 차례를 청하지 않는 것을 개정한다 | 이 문서의 "주인 판정", "차례 줄의 바뀜", "승인한 실행의 줄 서기" |
| 이 설계의 DECISION9~DECISION12 | architecture | [ADR-20261208 / browser-work-tabs](../../../adr/ADR-20261208-browser-work-tabs.md) | 이 문서의 "비서 일의 탭", "탭을 닫는 때" |
| 이 설계의 DECISION5, DECISION6, DECISION8, DECISION14~DECISION18 | architecture | 필요 없음. 위 ADR 안의 부품 자리, 값, 화면 호환의 선택이다 | 이 문서 |
| 이 설계의 DECISION19 | domain-policy | 필요 없음. 스펙 DECISION31 을 결제 카드에 적용한 사용자 결정이고 되돌릴 때 코드 한 곳만 바뀐다 | 이 문서의 "돌려주기와 이어 가기", [함께 보기 스펙](../browser-cowork/spec.md) 의 고침 줄 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 주인을 판정하는 자리 | `browser` 의 새 부품 `BrowserOwnership`. 사람 차지 둘을 합치고, 비서와 승인 실행은 차례 줄의 쥔 쪽으로 정한다 | 작성자 | 차례 줄이 이미 "지금 브라우저를 쓰는 일" 하나를 안다(스펙 DECISION9). 탭마다 판정하면 도구 호출 사이가 빈다 |
| DECISION2 | 사람 차지를 저장하는 방식 | 가져오기만 `human_held_at` 에 적고, 넘기기 카드는 지금 자리에서 읽어 합친다 | 작성자 | 카드는 이미 DB 에 있다. 같은 칸에 적으면 풀리는 조건(돌려주기, 카드 닫힘, 10분)을 칸 하나가 구분해야 하고 카드가 닫히는 길마다 칸을 맞춰야 한다 |
| DECISION3 | 로그인 카드의 사람 차지 범위 | 열린 로그인 카드이고, 카드를 띄운 때나 마지막 카드 요청부터 10분 안. 로그인 잠금은 사람 차지를 만들지 않는다 | 작성자 | 로그인 잠금은 카드에서 처음 제출할 때 늦게 생기고 저장 로그인 다시 로그인에도 잡힌다. 10분은 지금 로그인 탭을 닫는 기준이다(큰 작업 카드 스펙 DECISION36) |
| DECISION4 | 사람 차지 동안의 차례 줄 | 차례를 주지 않고, 쥔 쪽과 카드를 띄운 일을 맡아 둔 자리로 옮긴다. 끝나면 맡아 둔 자리, 승인, 기다리는 일 순서 | 작성자 | 스펙 DECISION25, DECISION28 의 순서를 줄 하나가 지킨다. 줄 밖에 사람을 두면 두 장치가 서로를 기다린다 |
| DECISION5 | 로그인 카드가 차례를 5분 쥐는 규칙 | 없앤다. 받은 차례를 하위 작업이 쓰기까지 기다리는 값만 `subtask-start-hold` 로 남긴다 | 작성자 | 스펙 DECISION16 이 카드가 열린 동안 사람 차지로 정했다. 사람 차지 동안 줄이 멈추므로 5분에 순서를 넘기는 규칙이 뜻이 없다 |
| DECISION6 | 대화의 답이 맡은 자리를 받는 방법과 수명 | 지금 `handOver` 나 같은 대화 번호로 청한 새 turn. 사람 차지가 끝난 뒤 3분(`resume-hold`) 안에 받지 않으면 놓는다 | 작성자 | 이어 가는 답은 새 루트 실행이라 열쇠가 바뀐다. 대화 번호로 받으면 돌려주기의 글이든 새 글이든 같은 대화의 다음 답이 받아 스펙 DECISION32 를 지킨다. 늦게 열리는 turn 을 기다리되 줄을 오래 막지 않는다 |
| DECISION7 | 가져간 일의 멈춤을 알리는 자리 | 차례 청하기가 `TAKEN` 을 답하고, `mcp` 의 포트로 `connector` 가 `HUMAN_BROWSER` 넘기기를 직접 만든다 | 작성자 | 도구 호출 사이에 가져가면 중계 연결이 없어 4423 이 나지 않는다. 플러그인 판정에서 멈추면 플러그인이 넘기기를 낼 수 없고, `ConnectorHandoffs.record` 는 통과한 판정 줄을 요구한다. `mcp` 는 `connector` 보다 아래 층이라 포트로 닿는다 |
| DECISION8 | 돌려준 뒤 대화의 답을 이어 가는 길 | 카드를 그 카드의 "다 했어요" 길로 닫고, 답이 `CONTINUE` 면 서버가 그 카드의 글을 대기 메시지(읽기 전용 대화는 이어 가는 turn)로 넣는다. 카드 뒤에 사람 글이 있으면 `MOVED_ON` | 작성자 | 지금 `CONTINUE` 의 글은 웹이 보낸다. 돌려주기는 어디서 누르든 서버가 처리해야 하므로(스펙 DECISION18) 서버가 같은 글을 넣는다. 사람 글이 있는 카드를 이으면 답이 둘이 된다 |
| DECISION9 | 비서 일의 탭을 아는 방법 | 탭이 생길 때 차례를 쥔 열쇠에 붙이고, 새 창은 주인이 바뀔 때 읽는 탭 목록과 연 탭으로 정한다. 쓰면 넘겨받는다 | 작성자 | 중계는 어느 실행이 불렀는지 모른다. 차례 줄이 한 번에 한 일만 쥐므로 쥔 쪽이 곧 만든 일이다. 연 탭만 보면 사람이 가져간 동안 생긴 팝업을 비서 것으로 닫는다. 플러그인과 fos-ctx 를 바꾸지 않는다 |
| DECISION10 | 탭을 닫는 때 | 줄이 그 일을 끝났다(`GONE`)고 보고 맡아 둔 자리에도 없을 때. 지킬 탭은 지킴이 풀릴 때. 사람 차지 동안은 닫지 않는다 | 작성자 | 질문이나 승인을 기다리는 하위 작업은 끝나지 않았다. 이어 갈 일의 탭을 닫으면 멈춘 단계부터 하지 못한다. 사람이 쓰는 탭을 닫으면 사람 작업을 잃는다 |
| DECISION11 | 탭 하나 규칙을 지키는 자리 | `browser_tab_open` 이 그 일의 탭에서 주소를 바꾼다. 지킬 탭과 사람 탭은 바꾸지 않는다. 플러그인은 그대로 | 작성자 | 모델의 판단에 맡기면 탭이 다시 쌓인다. 지킬 탭의 주소를 바꾸면 이어 갈 구매나 로그인이 깨진다. 플러그인은 스펙 REQ3 이 지금처럼 둔다 |
| DECISION12 | 보여 주려고 남기는 표시 | 새 MCP 도구 `browser_tab_keep`. 실행 기록에는 탭 번호와 사이트 이름만 남긴다 | 작성자 | 링크를 눌러 간 화면도 남길 수 있다. 브라우저 도구 결과를 남기지 않는 지금 규칙을 지키면서 웹이 "열어 둔 탭" 카드를 그릴 자료가 생긴다 |
| DECISION13 | 기다림 상한 | 10분. 답 안에서 기다리면 실행의 남은 시간이 1분 아래로 떨어질 때 먼저 포기 | 작성자 | 스펙이 설계에 맡긴 값이다. 로그인 카드의 10분과 앞 일 몇 건을 기다릴 수 있고 오래된 승인이 뒤늦게 돌지 않는다. 답은 Hermes 실행 한도에 먼저 닿으므로 그 전에 까닭을 알리고 끝나게 한다 |
| DECISION14 | 하위 작업 포기를 저장하는 방식 | 저장하지 않는다. `BROWSER_WAIT` 와 `paused_at` 으로 계산 | 작성자 | 지금 시간 지남도 읽을 때 계산한다(큰 작업 카드 설계의 "시간 지남"). 상태를 늘리지 않는다 |
| DECISION15 | 승인 실행을 줄에 세우는 자리 | 승인한 플러그인 실행을 보내는 호출과 Control Plane 의 화면 조작, 결제 확인 읽기 직전. 기다림은 그 길의 결정과 전이 앞. 기다리는 승인은 메모리, 줄은 그대로 | 작성자 | 승인 단추 밖에도 실행 밖에서 브라우저 플러그인을 부르는 길(결제 결정, 다시 로그인 뒤 이어 가기, 결제 확인)이 있다. 줄의 상태 전이는 브라우저 사용과 1:1 이 아니어서 실제 호출을 기준으로 한다. 스펙 DECISION21 |
| DECISION16 | PR1 의 띠 호환 | 주인이 비서면 `tabs` 의 모든 탭에 `agent` 참, `hold.human` 은 주인이 사람 | 작성자 | 스펙 DECISION20 의 "PR1 만으로 사고를 막는다" 를 웹 변경 없이 지킨다 |
| DECISION17 | PR1 의 웹 변경과 카드의 "다 했어요" | 대화 패널의 돌려주기 글 보내기를 지운다. `HUMAN_BROWSER` 카드의 "다 했어요" 는 서버가 그 카드로 돌려주기를 하고 `RESUMED` 를 답한다 | 작성자 | 서버가 글을 넣으므로 웹이 보내면 두 번 간다. 웹 한 곳이라 층 섞임의 작은 연결 예외다. 카드의 단추는 PR2 까지 "다 했어요" 라도 잠금을 풀어야 이어 가는 답이 사람 차지에 막히지 않는다 |
| DECISION18 | 사람 차지 중 카드 로그인 | 카드 요청의 로그인 채우기는 사람 차지 확인을 빼고, 채우는 탭의 입력은 지금처럼 막는다. 저장 로그인 다시 로그인은 비서 일일 때만 | 작성자 | 스펙 DECISION19. 카드는 사람이 누른 것이고, 다시 로그인은 비서가 부른다 |
| DECISION19 | 결제 카드가 열린 동안 누른 돌려주기 | "결제했어요" 와 같은 길로 닫는다. 비서가 주문 내역으로 결제 여부를 확인하고, 없으면 "확인되지 않았어요" 라고 알린다. [함께 보기 스펙](../browser-cowork/spec.md) 의 DECISION22(사용자 2026-11-16)를 바꾼다 | 사용자 2026-12-08 | 돌려주기는 비서에게 브라우저를 돌려주는 사람의 명시 동작이다(스펙 DECISION18, DECISION31). 비서가 결과를 주문 내역으로 확인하므로 잘못 눌러도 결제를 했다고 기록되지 않는다. 카드를 남기면 브라우저가 사람 것으로 남아 다른 일이 모두 기다리다 포기한다 |
