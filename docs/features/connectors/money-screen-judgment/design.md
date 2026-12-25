# 송금 승인과 결제 화면 판단 기술 설계

확인: 2026-12-25

**아직 구현하지 않았다.** 동작과 인수 조건은 [스펙](spec.md), 그림은 [흐름](flow.md)이 갖는다. 이 문서는 그것을 어느 코드와 어느 줄이 맡고, 어떤 순서로 PR 을 내는지 정한다.

[#2594](https://github.com/jon890/fos-assistant/pull/2594)와 [#2297](https://github.com/jon890/fos-assistant/pull/2297)이 머지된 뒤의 코드를 기준으로 썼다. 두 PR 에만 있는 이름에는 "(#2297)" 처럼 적는다.

## 핵심

- **새 테이블과 마이그레이션 없이 만든다.** 시도, 카드, 누르기는 `connector_action` 의 줄이고, 묶음의 이력은 같은 표에 사용자마다 한 줄 두는 **송금 장부**다.
- **두 번 나가지 않게 하는 판단은 장부만 본다.** 장부는 대화에 묶이지 않아 대화를 지워도 남고, 열지 못하면 송금을 시작하지도 누르지도 않는다.
- **누르기 전에 누르기 줄을 먼저 커밋한다.** 줄의 유일 키가 승인 한 번에 누르기 한 번을 지킨다. 누른 뒤 응답을 잃으면 다시 누르지 않고 이체 내역을 본다.
- **다시 보기는 화면 조작을 보내기 바로 전, 트랜잭션 밖에서 부른다.** 답이 없거나 늦으면 `모름` 이고 누르지 않는다.
- **승인 전에 결제수단을 바꿔 보는 PR(2-2)은 송금을 기다리지 않는다.** 다시 보기 PR(2-1) 하나만 먼저 있으면 된다.

## 요구사항 연결

| ID | 해결 방법 | PR |
| --- | --- | --- |
| REQ1 | `transfer_review` 도구가 비서가 읽은 값을 받아 승인 줄을 만든다. 승인은 기존 승인 카드 경로(`ControlPlaneApprovals.approve`)로만 받는다 | 5-3, 6 |
| REQ2 | 보내기 직전에 비서가 다시 읽은 값을 승인 줄의 봉인한 값과 견주고, 같을 때만 [누르기 줄](#누르기-한-번)을 커밋한 뒤 누른다 | 5-3 |
| REQ3 | 기존 넘기기 줄(`handoff_*` 칸)을 시도에 묶는다. 비밀 칸 보호는 `page-read.ts` 의 지금 규칙을 남긴다 | 3, 5-4 |
| REQ4 | `transfer_history_report` 로 내역 줄을 받고 [내역 판정](#이체-내역-판정)이 이번 송금을 고른다 | 5-3 |
| REQ5 | `browser_page_act` 와 `browser_dialog_answer`(#2297)가 `money` 인자를 받는다. 빠지면 화면을 읽기 전에 거절한다 | 2-1 |
| REQ6 | [다시 보기](#다시-보기)가 조작을 보내기 바로 전에 판단 한 번을 부른다 | 2-1 |
| REQ7 | `page-read.ts` 의 키패드와 인증 화면 잠금, 그 신호로 거절하는 서버 갈래를 지운다 | 3 |
| REQ8 | `LastChoice.compare` 가 청구액, 합계, 포인트를 늘 견준다. `humanConfirms` 를 지운다 | 1 |
| REQ9, REQ12 | 도구 안내와 구매 안내의 문장을 바꾼다. 서버 판정은 더하지 않는다 | 4 |
| REQ10 | 이름 규칙과 `payment_screen`, `payment_rule` 을 지운다 | 7 |
| REQ11 | 다시 보는 모델의 도구를 [서버가 막고](#다시-보는-모델의-도구), 화면 글을 `<external-data>` 로 감싼다. 승인은 사람이 누른 줄에서만 나온다 | 2-1, 5-3 |
| REQ13 | 주문서의 결제 단추만 막고 나머지를 푸는 [미리 보기 읽기](#승인-전에-결제수단-바꿔-보기)를 더한다. 누르기는 다시 보기를 거친다 | 2-2 |
| REQ14 | 확인 창 누르기도 누르기 줄 하나를 따로 커밋한다. 값이 다르면 취소로 닫는다 | 5-3 |
| REQ15 | 카드 주인의 요청이 [다시 시작](#다시-시작)을 한 번만 만든다 | 5-4, 6 |
| REQ16 | 넘기기 닫기 요청에 답(`SENT`, `NOT_SENT`)을 더하고 장부에 적는다 | 5-4, 6 |
| REQ17 | 장부의 나갔을 수 있는 시도로 경고와 내역 확인을 정한다 | 5-1, 5-4, 6 |

## 책임과 경계

| 모듈 | 맡는 일 | 맡지 않는 일 |
| --- | --- | --- |
| `connector.transfer`(새 패키지) | 장부와 시도, 카드 값 대조, 누르기 줄, 내역 판정, 다시 시작 | 화면이 송금 화면인지, 어느 단추가 보내기인지 판단 |
| `connector.payment` | 결제 묶음의 봉인(`PaymentFlowCodec`)과 구매의 상태. 묶음의 `kind` 가 송금이면 `connector.transfer` 로 넘긴다 | 송금의 상태 바꾸기 |
| `connector.action` | 승인 줄과 넘기기 줄의 저장, 승인과 만료, 알림 | 송금 규칙 |
| `mcp.browser` | `money` 인자 확인, 다시 보기를 부르는 때, 막힌 횟수, 승인한 누르기만 화면에 보내기 | 장부를 직접 읽기. `mcp.application.port.TransferSubmissions` 로만 묻는다 |
| `browser.login`, `connector.handoff` | 짧은 판단 실행(`LoginJudgeRuns`, `HandoffLoginJudgeRuns`) | 돈 판단의 지시문. 부르는 쪽이 갖는다 |
| `orchestration` | 판단 실행의 도구 판정(`EventToolGuard`) | 판단 결과 |
| `browser-image/service` | 맡긴 탭의 읽기 방식, 누르기 직전의 요소 대조 | 승인과 값 대조. Control Plane 이 준 표시만 따른다 |

패키지 방향은 지금의 구매와 같다. `mcp` 가 포트를 갖고 `connector` 가 구현한다(`PurchaseSubmissions`, `PurchaseTabGrants` 와 같은 꼴).

## 저장

### 새 테이블 없이 되는가

된다. 확인한 근거는 아래와 같다.

| 필요한 것 | 지금 표에서 쓸 자리 | 확인한 것 |
| --- | --- | --- |
| 대화와 카드가 달라도 이어지는 이력 | 대화 없는 `connector_action` 줄 | `conversation_id` 가 NULL 을 받는다. 대화 정리(`findErasableBodyIds`)는 대화 번호로 줄을 골라 이 줄을 지우지 않는다. 사용자 정리(`deleteAllOfUser`)는 지운다 |
| 이력의 본문 | 그 줄의 `args_json`(MEDIUMTEXT, 봉인) | 결제 묶음 칸 `payment_flow` 는 TEXT 라 이력을 쌓기에 작고, 결제 일정이 읽는 칸이다 |
| 시도의 상태 | 시도 첫 줄의 `payment_flow`(봉인) | 마지막 선택의 제출 상태가 이미 이 칸에 있다. 읽을 때 모르는 칸은 무시한다 |
| 카드 원문과 승인 | 승인 줄의 `args_json`, `status`, `decided_at`, `expires_at` | Control Plane 동작의 승인 줄은 연결 없이 만든다(`ControlPlaneActions`) |
| 누르기 한 번 | `dedupe_key` 유일 키(`uk_connector_action_dedupe_key`) | 대화 정리 뒤에도 남는 칸이다 |

**`connector_action_execution` 에는 담지 않는다.** 이 표는 `connection_id`, `binding_id` 와 그 시각이 NULL 을 받지 않는데, 송금은 플러그인 연결 없이 「내 브라우저」 로 한다. 칸을 풀려면 마이그레이션이 필요하고, 얻는 것은 승인 줄에 이미 있는 봉인뿐이다. 스펙의 "승인 줄과 실행 줄에 담는다" 가운데 승인 줄만 쓴다.

### 줄 네 가지

모두 `connector_id` 가 `fos-assistant` 이고 `tool_name` 으로 가른다.

| 줄 | `tool_name` | 수 | 담는 것 | `dedupe_key` 의 원문(SHA-256 으로 적는다) |
| --- | --- | --- | --- | --- |
| 송금 장부 | `transfer_ledger` | 사용자마다 하나 | 봉인한 묶음과 시도 이력. `status`, `conversation_id`, `payment_root_id` 는 NULL | `fos-transfer-ledger:<사용자>` |
| 시도 첫 줄 | `transfer` | 시도마다 하나 | `payment_root_id` 는 자기 번호, `payment_flow` 에 `kind=TRANSFER` 와 시도 상태 | 새로 부탁하면 `fos-transfer:<실행>:<도구 호출 번호>`, 다시 시작하면 `fos-transfer-restart:<앞 시도 첫 줄>`, 값이 바뀌면 `fos-transfer-changed:<앞 시도 첫 줄>` |
| 카드 줄 | `transfer_approve` | 시도마다 하나 | 봉인한 카드 값, 승인 상태와 기한. `payment_root_id` 는 시도 첫 줄 | `ControlPlaneApprovals.request` 의 지금 꼴에 대상으로 시도 번호를 준다 |
| 누르기 줄 | `transfer_press` | 보내기 하나, 확인 창 하나 | 본문 없이 때와 결과만. `payment_root_id` 는 시도 첫 줄 | `fos-transfer-press:<시도 첫 줄>:<SEND 또는 CONFIRM>:<차례>` |

- 넘기기는 시도에 묶은 기존 넘기기 줄을 쓴다. 넘기기 줄마다 `handoff_*` 칸이 때와 답을 갖는다.
- `origin_execution_id` 는 NULL 을 받지 않는다. 장부 줄에는 그 사용자의 첫 송금 실행을 적고 판단에는 쓰지 않는다.
- `args_sha256` 은 봉인하지 않는 칸이다. 장부에는 본문이 아니라 고정한 이름의 해시를 적고, 카드 값에는 화면에 보이지 않는 무작위 칸을 하나 넣어 계좌번호를 대입해 맞혀 볼 수 없게 한다.
- `ControlPlaneActions` 에 정책을 더하는 것은 `transfer_approve` 뿐이다. 나머지 셋은 승인 카드로 그리지 않는다.

### 장부에 적는 값

장부 본문은 버전이 있는 JSON 이고 `TransferLedger` 만 읽고 쓴다.

| 자리 | 칸 | 뜻 |
| --- | --- | --- |
| 묶음 | `payee`, `amountKrw` | 묶음의 열쇠. 받는 사람은 아래 규칙으로 견준다 |
| 묶음 | `generation`, `closedAt`, `closedBy` | 스펙의 "새 묶음" 은 번호를 올린다. 닫은 까닭은 `PRESSED`, `FOUND`, `HUMAN_SAID` 가운데 하나다 |
| 묶음 | `current` | 진행 중인 시도의 첫 줄 번호. 없으면 NULL |
| 묶음 | `restartable` | "다시 시작" 을 보일 수 있는 가장 나중 시도의 첫 줄 번호 |
| 시도 | `rootId`, `generation`, `startedAt` | 시도 첫 줄, 그 시도가 속한 묶음 번호, 내역을 볼 시작 시각 |
| 시도 | `warned`, `settledBy` | 경고가 붙은 카드였는지. 뒤 시도가 경고를 안고 보내 이 시도를 끝난 것으로 보면 그 시도의 번호 |
| 시도 | `handedAt`, `answer`, `beforeSend` | 탭을 넘긴 때, 사람의 답, 돌려받은 화면이 보내기 전이었는지 |
| 시도 | `pressedAt`, `press` | 보내기 줄을 커밋한 때와 결과. 결과는 `CLAIMED`(모름), `PRESSED`, `NOT_PRESSED` |
| 시도 | `confirm` | 확인 창 누르기의 결과. 값은 보내기와 같고, 취소했으면 `CANCELLED` |
| 시도 | `absentAt` | 취소한 뒤 내역에서 나가지 않은 것을 확인한 때 |
| 시도 | `transferAt` | 내역에서 이번 송금으로 확인한 이체의 시각 |

- **나갔을 수 있는 시도인지는 저장하지 않고 이 칸들로 계산한다**(`TransferAttemptRecord.maybeSent`). 규칙은 스펙의 [나갔을 수 있는 시도](spec.md#송금의-상태와-다음-상태) 하나이고, 적은 표시와 사실이 어긋날 자리를 두지 않는다.
- **받는 사람은 계좌면 숫자만 남긴 계좌번호로, 연락처면 사이트와 전화번호로 견준다.** 은행 이름은 표기가 갈려(「국민」, 「KB국민은행」) 열쇠에 넣지 않는다. 다른 은행의 계좌번호가 우연히 같으면 경고가 한 번 더 붙을 뿐이고, 이름 때문에 놓치면 두 번 나간다. 전화번호가 보이지 않는 연락처는 화면에 보인 이름으로 견준다.
- **값이 바뀐 시도는 두 묶음에 같은 `rootId` 로 적는다.** 한쪽 묶음이 닫히거나 경고할 것이 있으면 두 묶음의 규칙을 모두 따른다. 거기서 다시 시작한 시도도 두 묶음을 물려받는다.
- **새 묶음은 `generation` 을 올리는 한 곳에서만 만든다.** 스펙 규칙 4 의 세 때를 아래처럼 가른다.
  - (가) 닫힌 묶음에 새 부탁이 왔다. 번호만 올리고, 앞 번호의 나갔을 수 있는 시도는 그대로 남아 계속 센다.
  - (나) `warned` 인 시도의 확정 누르기가 확실하거나 내역에서 찾았다. 앞 시도마다 `settledBy` 를 적어 더는 세지 않는다.
  - (다) 새 부탁의 내역에서 앞 송금을 찾았다. 묶음을 `FOUND` 로 닫고 이번 시도를 끝낸 뒤 비서가 묻는다. 사용자가 다음 메시지로 보내겠다고 하면 새 부탁이 되어 (가)와 같은 길로 간다.
- **지우는 때.** 닫힌 지 하루가 지났고 나갔을 수 있는 시도가 없는 묶음을 뺀다. 하루를 두는 까닭은 바로 이어 보낸 같은 송금의 내역에서 앞 이체를 `transferAt` 으로 빼야 하기 때문이다. 옛 카드의 "다시 시작" 은 장부에 없으면 받지 않는다.

### 시도의 상태

`PaymentFlow` 에 송금 칸 `transfer`(`TransferAttempt`)를 더한다. 상태의 원본은 그 안의 `step` 이고, 결제 묶음의 `phase` 는 `step` 에서 만든다. 따로 적지 않는다.

| 스펙의 상태 | `step` | `phase` | 기한을 세는 때 |
| --- | --- | --- | --- |
| 다시 시작해 내역을 보는 중 | `RESTARTING` | `PREPARING`(새 값) | 누른 때 |
| 맡김 | `FILLING` | `PREPARING` | 맡긴 때 |
| 카드가 떠 있음 | `CARD` | `PREPARING` | 카드를 띄운 때 |
| 승인함 | `APPROVED` | `PREPARING` | 승인한 때 |
| 보내기를 누르는 중 | `SENDING` | `RESUBMITTING` | 누른 때 |
| 보내기를 누름, 확인 창 | `AFTER_SEND` | `PREPARING` | 보내기를 누른 때 그대로 |
| 확인 창을 누르는 중 | `CONFIRMING` | `RESUBMITTING` | 그대로 |
| 확인 창을 닫음 | `CANCELLING` | `PREPARING` | 그대로 |
| 사람에게 넘김, 인증 | `HANDED` | `HANDED` | 그대로 |
| 결과 확인 | `LOOKUP` | `LOOKUP` | 그대로 |
| 끝 | `ENDED` 와 결과(`SENT`, `UNKNOWN`, `NOT_SENT`, `EXPIRED`, `SUPERSEDED`, `QUIT`) | `DONE`, `UNKNOWN`, `NOT_SENT`, `STOPPED` | 없음 |

- 시도 칸에는 `step` 말고 맡긴 값, 새 카드로 물은 값, 탭과 사이트, 브라우저가 켜진 때, 대화와 하위 작업, `deadlineAt`, 카드 줄 번호, 보내기 차례, 넘기기 전의 `step`, 사람 시작을 증명할 실행 번호를 둔다.
- **"기한 지남" 은 상태로 적지 않고 `deadlineAt` 과 지금을 견준다.** 일정이 늦게 돌거나 서버가 꺼져 있어도 기한이 지난 승인이 쓰이지 않는다. 기한은 30분이고 `assistant.payment-handoff.transfer-window` 로 둔다.
- 맡긴 값은 새 값의 카드를 승인할 때만 바뀐다. 승인하지 않고 기한이 지나 다시 시작하면 맡긴 값으로 채운다.
- "값이 바뀜" 은 앞 시도를 `SUPERSEDED` 로 끝내고 새 시도를 `CARD` 로 시작한 것이다. 확인 창을 닫은 뒤에 만든 시도에는 화면을 처음부터 다시 채우라는 표시를 두고, 다시 채운 화면을 읽기 전의 보내기는 받지 않는다.
- `PaymentWaitLimits`, `PaymentStartupSweep`, `PaymentHandoffReminders`, `PaymentTodos` 는 `kind=TRANSFER` 를 만나면 자기 규칙을 쓰지 않고 `TransferFlows` 에 넘긴다. 구매의 대기 상한(10분), 다시 누르기, 할 일로 내리기는 송금에 맞지 않는다.
- `UnfinishedPaymentsReader` 는 끝나지 않은 송금도 센다. 그러지 않으면 결과를 확인하기 전에 브라우저가 자동으로 꺼진다.

### 잠금과 조건부 갱신

**송금의 모든 쓰기는 사용자 줄 잠금(`users.findByIdForUpdate`)에서 시작한다.** 그다음 카드 줄, 장부 줄, 시도 첫 줄(번호 순)을 `FOR UPDATE` 로 읽는다. 잠그기 전에 그 엔티티를 올려 두지 않는다(rule-68). 한 사용자의 송금 쓰기가 한 줄로 서므로 아래 조건은 읽고 견준 뒤 같은 트랜잭션에서 쓴다.

봉인한 칸은 SQL 의 조건으로 쓸 수 없다. 그래서 순서는 잠금이, **마지막 방벽은 `dedupe_key` 유일 키**가 맡는다.

| 바꾸는 것 | 같은 트랜잭션에서 확인하는 조건 | 어긋나면 |
| --- | --- | --- |
| 시도 만들기 | 장부를 열 수 있다. 묶음의 `current` 가 `SENDING`, `CONFIRMING` 이 아니고 그 탭을 사람이 잡고 있지 않다 | 만들지 않고 기다릴 것을 알린다 |
| 카드 띄우기 | `step=FILLING`, 장부의 `current` 가 이 시도, 기한 안, 첫 카드면 화면 값이 맡긴 값과 같다. 나갔을 수 있는 시도가 있으면 내역을 봤고, 그 결과가 [카드를 띄울 수 있는 값](#이체-내역-판정)이다 | 카드를 만들지 않는다 |
| 승인 | 카드 줄 `status=PENDING`, 기한 안, 장부의 `current` 가 이 시도, `step=CARD` | `CONNECTOR_ACTION_NOT_PENDING` |
| 보내기 줄 | `step=APPROVED`, 장부의 `current` 가 이 시도, 묶음이 열려 있다, 기한 안, 대화와 하위 작업, 탭, 사이트가 같다, 값이 모두 같다 | 누르지 않는다. 값이 다르면 "값이 바뀜" |
| 확인 창 줄 | `step=AFTER_SEND`, 묶음이 열려 있다, 기한 안, 확인 창 줄이 없다, 받는 사람과 금액이 승인과 같다 | 누르지 않고 취소하거나 넘긴다 |
| 누르기 결과 | 누르기 줄 번호와 `step` 이 누르기 전에 적은 것과 같다 | 상태는 두고 장부의 `press` 만 채운다. `CLAIMED` 를 `PRESSED` 로만 바꾸고 되돌리지 않는다 |
| 내역 보고 | `step` 이 `AFTER_SEND`, `CANCELLING`, `LOOKUP`, `RESTARTING` 가운데 하나이고 시도가 내준 요청 번호와 같다 | 받지 않는다. 다시 보고하지 말라고 답한다 |
| 다시 시작 | 카드 주인, 기한 지남, 장부의 `restartable` 이 이 시도, 묶음이 열려 있다 | 새 시도를 만들지 않고 지금 카드의 상태를 준다 |

만료 일정(`ConnectorActionLifecycle.expire`)은 카드 줄만 잠근다. 송금 쪽은 `step` 과 `deadlineAt` 을 보므로 그 일정이 늦거나 빨라도 결과가 같다.

### 누르기 한 번

`ChoiceSubmissions.claim` 과 같은 순서다.

1. **누르기 전.** 새 트랜잭션(`REQUIRES_NEW`)에서 위 조건을 보고, 누르기 줄을 넣고, `step` 을 `SENDING` 으로, 장부의 `pressedAt` 과 `press=CLAIMED` 를 적어 커밋한다. 커밋하지 못하면 누르지 않는다.
2. **누른다.** 트랜잭션 밖에서 화면 조작 한 번을 보낸다.
3. **누른 뒤.** 새 트랜잭션에서 결과를 적는다. 눌렀거나 모르면 승인은 소진된다. 누른 것이 확실하면 `AFTER_SEND`, 모르면 `LOOKUP` 으로 간다.

- 누르지 않은 것이 확실한 결과는 #2297 의 `NOT_PRESSED` 집합과 같다. 이때만 `press=NOT_PRESSED` 로 적고 `step` 을 `APPROVED` 로 돌리며 차례를 하나 올린다. 화면을 다시 읽어 값을 대조한 뒤 한 번 더 누를 수 있다.
- **묶음을 `PRESSED` 로 닫는 때는 둘이다.** 확인 창 누르기가 확실할 때와, 보내기 누르기가 확실하고 비서가 확인 창이나 인증 없이 끝난 화면을 봤다고 보고할 때(`completed`)다. 비서가 잘못 봐도 "다시 시작" 이 없어질 뿐이고, 내역에서 찾기 전에는 "보냈어요" 라고 알리지 않는다.
- 확인 창은 `CONFIRM` 줄로 같은 세 단계를 거친다. 페이지 안의 창이면 `browser_page_act`, 브라우저의 확인 창이면 `browser_dialog_answer`(#2297)로 누르고 두 길이 같은 줄을 쓴다.
- **#2297 의 `confirmable` 집합은 쓰지 않는다.** 메모리에만 있어 재기동하면 사라진다. 구매의 확인은 그대로 두고 송금만 줄로 지킨다.

## 재기동, 겹친 누르기, 늦은 응답, 겹친 답

"없음" 은 화면을 누르지 않는다는 뜻이다.

### 재기동

기동 정리는 `PaymentStartupSweep` 가 `kind=TRANSFER` 를 `TransferFlows.recover` 로 넘겨서 한다. 사용자 줄과 시도 첫 줄을 잠그고 `step` 을 조건으로 바꾼다.

| 끊긴 때 | 남아 있는 것 | 다시 뜬 뒤 | 다시 누르기 |
| --- | --- | --- | --- |
| 누르기 줄을 커밋하기 전 | `APPROVED` | 기한 안이면 비서를 깨워 화면을 다시 읽고 값을 대조한다 | 승인이 남아 있어 한 번 할 수 있다 |
| 누르기 줄을 커밋한 뒤, 누르기 전이나 누르는 중 | `SENDING`, `press=CLAIMED` | 눌렀는지 모른다. `LOOKUP` 으로 옮기고 내역을 본다 | 없음 |
| 누른 뒤 결과를 적기 전 | 위와 같다 | 위와 같다 | 없음 |
| 확인 창 줄을 커밋한 뒤 | `CONFIRMING` | `LOOKUP` 으로 옮긴다 | 없음 |
| 확인 창이 떠 있을 때 | `AFTER_SEND` | 브라우저가 그대로고 기한 안이면 창을 다시 읽어 대조한다. 브라우저도 다시 켜졌으면 `LOOKUP` | 확인 창 줄이 없을 때만 한 번 |
| 카드가 떠 있을 때 | `CARD`, 카드 줄 `PENDING` | 그대로 둔다. 사람이 승인하면 이어 간다 | 승인 뒤 한 번 |
| 칸을 채우던 중 | `FILLING` | 실행이 끊겼으므로 맡김을 풀고 알린다. 나갔을 수 있는 시도가 아니다 | 없음 |
| 사람에게 넘긴 중 | `HANDED`, 열린 넘기기 줄 | 그대로 둔다. 답을 받으면 이어 간다 | 답과 화면이 모두 보내기 전일 때만 |
| 내역을 보던 중 | `LOOKUP` | 기한 안이면 내역 읽기를 새 요청 번호로 한 번 더 부탁한다. 지났으면 결과를 모른다고 알린다 | 없음 |

### 겹친 누르기

| 겹친 것 | 지키는 것 | 결과 |
| --- | --- | --- |
| 승인 단추를 두 번 누른다 | 카드 줄의 `PENDING` 조건 | 하나만 승인한다. 뒤의 요청은 기다리는 카드가 아니라는 답을 받는다 |
| 비서의 두 호출이 함께 보내기를 부른다 | 사용자 줄 잠금과 `step=APPROVED`, 누르기 줄의 유일 키 | 하나만 커밋한다. 뒤의 호출은 누르지 않고 결과 확인으로 간다 |
| 승인과 그만두기가 겹친다 | 카드 줄 잠금 | 먼저 커밋한 쪽만 남는다 |
| 보내기와 그만두기가 겹친다 | 사용자 줄 잠금 | 그만두기가 먼저면 `step` 이 달라 누르지 않는다. 보내기가 먼저면 그만둬도 결과를 확인해 알린다 |
| "다시 시작" 을 겹쳐 누른다 | `restartable` 조건과 새 시도의 유일 키 | 시도는 하나다. 뒤의 요청은 만든 시도를 돌려받는다 |
| 같은 송금을 두 대화에서 함께 부탁한다 | 사용자 줄 잠금과 장부의 `current` | 나중 것이 앞 시도의 카드와 승인을 끝낸다. 앞 것이 누르는 중이면 새 시도를 만들지 않고 기다리게 한다 |
| 같은 도구 호출이 다시 온다 | 시도 첫 줄의 유일 키 | 먼저 만든 시도를 돌려준다 |

### 늦은 응답

| 늦게 온 것 | 그 사이 | 결과 |
| --- | --- | --- |
| 누르기 결과 | `LOOKUP` 으로 옮겼다 | 상태는 되돌리지 않는다. 눌렀다는 사실만 장부에 채운다. "누르지 않았다" 로는 바꾸지 않는다 |
| 누르기 결과 | "보냈어요" 답으로 묶음이 닫혔다 | [겹친 답](#겹친-답)의 표를 따른다 |
| 다시 보기의 답 | 20초가 지났다 | 버린다. 이미 `모름` 으로 끝냈다 |
| 다시 보기의 답 | 화면이 바뀌었다 | 버리고 누르지 않는다. 비서가 다시 읽는다 |
| 내역 보고 | 새 요청 번호로 바뀌었거나 결과를 알렸다 | 받지 않는다 |
| 승인 | 기한이 지났거나 새 카드가 떴다 | 받지 않는다 |
| 카드 요청(`transfer_review`) | 새 시도가 시작했다 | 장부의 `current` 가 달라 카드를 만들지 않는다 |
| 이체 내역의 줄 | 새 카드가 떴다 | 다음 시도나 다시 시작이 가장 이른 나갔을 수 있는 시도부터 다시 본다. 이미 승인한 카드의 늦은 줄은 스펙의 남는 위험이다 |

### 겹친 답

| 답 | 그때의 상태 | 결과 |
| --- | --- | --- |
| 같은 넘기기에 답을 두 번 보낸다 | 넘기기가 닫혔다 | 첫 답을 둔다. 다만 뒤의 답이 "보냈어요" 면 받는다 |
| "아직 안 보냈어요" 뒤에 "보냈어요" | 이어 가는 중 | "보냈어요" 를 따른다. 묶음을 닫고 진행 중인 시도를 멈춘다 |
| "보냈어요" 뒤에 "아직 안 보냈어요" | 묶음이 닫혔다 | 받지 않는다. 새로 부탁하면 경고를 붙여 다시 시작한다 |
| 옛 카드의 "보냈어요" | 새 시도가 `RESTARTING`, `FILLING`, `CARD`, `APPROVED` | 묶음을 닫고 새 시도를 끝낸다. 카드와 승인을 못 쓰게 한다 |
| 옛 카드의 "보냈어요" | 새 시도가 `SENDING` | 닫았다고만 적는다. 누르기 결과가 오면 확인 창은 취소하고, 확정까지 갔거나 모르면 두 번 나갔을 수 있다고 알린다 |
| 옛 카드의 "보냈어요" | 새 시도가 `AFTER_SEND` | 확인 창 줄을 만들지 못한다. 취소로 닫고, 닫혔는지 모르면 사람에게 넘긴다 |
| 옛 카드의 "보냈어요" | 새 시도가 `CONFIRMING`, `LOOKUP` | 두 번 나갔을 수 있다고 바로 알리고 결과 확인을 이어 간다 |
| 원격 화면의 "돌려주기" 와 카드의 답이 겹친다 | 먼저 온 쪽이 닫았다 | "돌려주기" 가 먼저면 답이 없는 것으로 적고 내역을 본다. 뒤에 온 "보냈어요" 는 위 줄처럼 받는다 |
| 기한이 지난 넘기기의 "보냈어요" | `deadlineAt` 이 지났다 | 받는다. 기한은 승인과 맡김에만 쓴다 |

## 송금의 진행

### 비서가 부르는 도구

6번 PR 까지 도구 목록에 올리지 않는다.

| 도구 | 받는 것 | 하는 일 |
| --- | --- | --- |
| `transfer_start` | 받는 사람(은행과 계좌나 연락처), 금액 | 지금 탭을 맡긴다. 나갔을 수 있는 시도가 있으면 칸을 채우기 전에 볼 내역의 시작 시각과 요청 번호를 준다 |
| `transfer_review` | 시도 번호, 화면에서 읽은 은행, 계좌, 예금주, 금액, 출금 계좌, 수수료 | 맡긴 값과 견주고 카드를 띄운다 |
| `browser_page_act` 의 `transfer_submission` | 시도 번호, 누르기 직전에 읽은 같은 값, 누르는 종류(`SEND`, `CONFIRM`) | 대조하고 한 번 누른다. 클릭 하나로만 받는다 |
| `browser_dialog_answer` 의 `transfer_submission` | 위와 같다 | 브라우저의 확인 창에 답한다 |
| `transfer_history_report` | 요청 번호, 보내기 뒤 끝난 화면을 봤는지(`completed`), 읽었는지, 끝까지 읽었는지, 내역 줄(시각, 받는 사람, 금액, 처리 중인지) | 이번 송금이 있는지 판정하고 다음 할 일을 준다 |

탭을 사람에게 넘기는 것은 `browser_handoff` 를 그대로 쓴다. 지금 탭이 맡긴 탭이면 서버가 그 시도의 넘기기로 적는다. **넘긴 사실(`handedAt`)을 커밋한 뒤에 사람에게 탭을 준다.** 순서가 반대면 커밋 전에 끊겼을 때 사람이 보낸 송금을 모른다.

### 사람이 시작했는지

`TransferOrigins` 가 정한다. `PurchaseOrigins.allows` 가 참이거나, 서버가 이 시도의 이어 가기로 띄운 실행에서 내려온 실행이면 받는다. 승인과 "다시 시작" 뒤에는 서버가 새 실행을 띄우고, 그 실행 번호를 시도에 적는다. 요청 본문의 실행 번호나 모델의 말은 쓰지 않는다.

### 맡긴 탭

- `TransferTabGrants.find(user, scope, tab)` 가 부를 때마다 시도 첫 줄을 읽어 정한다. 허락을 따로 저장하지 않는다(`PurchaseTabGrants` 와 같다).
- `step` 이 끝나지 않았고, 기한 안이고, 대화와 하위 작업, 탭, 브라우저가 켜진 때, 등록 도메인이 같아야 한다. 하나라도 다르면 맡긴 탭이 아니다.
- 다른 사이트로 옮긴 것을 보면 탭을 비운다. 나갔을 수 있는 시도면 `LOOKUP` 으로 옮긴다. 아니면 `step` 과 승인은 두고, 같은 작업이 같은 값으로 `transfer_start` 를 다시 부르면 새 탭을 그 시도에 잇는다.
- 송금을 확정했거나 결과를 모른다고 알린 뒤에는 같은 사람 메시지에서 내려온 실행의 `transfer_start` 를 거절한다. 시도에 적은 시작 메시지로 견준다. 비서가 스스로 다시 보내지 못하게 한다.
- 작업의 끝은 하위 작업이면 `workFinishedAt`, `workStoppedAt`, 아니면 이어 갈 카드나 넘기기 없이 대화의 실행이 끝난 때다. 승인을 기다리느라 turn 이 끝난 것은 작업의 끝이 아니다.
- 브라우저 서비스에는 `purchaseAssigned` 옆에 `transferAssigned` 를 보낸다. `page-read.ts` 는 이 표시가 있으면 송금 이름 규칙으로 화면을 잠그지 않고, 송금 단추에만 `human_only` 와 `reason: transfer` 를 붙인다. 이체 화면이라 숨기던 계좌와 금액 칸의 값도 읽게 한다. 비밀번호, 인증번호, 카드번호 칸은 지금처럼 가린다.
- 송금 단추는 `BrowserPageActs.assigned` 의 `moment` 에 `TRANSFER` 를 더한 조작으로만 눌린다. 그 조작은 누르기 줄을 커밋한 뒤에만 만든다. 표시가 없는 조작은 서비스가 거절한다.

### 승인

카드 줄은 `ControlPlaneActionRunner` 를 구현한 `TransferApprovalRunner` 가 받는다. 승인 트랜잭션 안에서 `step` 을 `APPROVED` 로 바꾸고 성공을 돌려준다. 돈이 나가는 일은 하지 않는다. 그래서 카드 줄의 `SUCCEEDED` 는 "승인했다" 이고 "보냈다" 가 아니다. 화면은 시도의 결과를 따로 보인다.

승인 뒤 비서를 깨우는 것은 `ControlPlaneActions.continues` 의 지금 길을 쓴다. 브라우저 차례 줄에 서는 `BROWSER_APPROVAL_TOOLS` 와는 다른 집합으로 둔다. 승인만 하는 데 브라우저를 기다릴 까닭이 없다.

### 이체 내역 판정

`PaymentOrderJudge` 와 같은 꼴의 `TransferHistoryJudge` 를 둔다. 내역 줄과 찾을 송금(묶음이 둘이면 두 값)을 주고 `있음`, `없음`, `모름` 과 줄 번호를 받는다. 이름과 은행의 표기가 갈려 같은 사람인지는 모델이 정하고, 서버는 아래만 지킨다.

- 비서가 읽지 못했거나 끝까지 읽지 못했다고 하면 `없음` 을 받지 않고 `모름` 으로 둔다.
- 찾은 줄의 금액이 찾던 금액과 다르거나 시각이 시작 시각보다 앞서면 `모름` 이다.
- 장부의 `transferAt` 과 같은 시각의 줄은 다른 묶음의 결과라 뺀다. 시각이 분까지만 보여 구별하지 못하면 `모름` 이다.
- 판정의 실패와 20초 초과는 `모름` 이다.

판정 뒤에 카드를 띄울 수 있는지는 왜 봤는지에 따라 다르다. 카드를 띄우면 늘 앞 시도의 시각과 경고를 붙인다.

| 내역을 본 까닭 | `없음` | `모름` | `있음` |
| --- | --- | --- | --- |
| 새로 부탁했다 | 띄운다 | 띄운다 | 앞 송금이 나갔다고 알리고 새로 보낼지 묻는다 |
| 다시 시작했다, 넘긴 탭의 답이 없거나 어긋난다 | 띄운다 | 띄우지 않고 알린다 | 묶음을 닫고 알린다 |
| 확인 창을 취소했다 | 바뀐 값의 카드를 띄운다. 값을 읽지 못했으면 띄우지 않고 묻는다 | 띄우지 않고 알린다 | 묶음을 닫고 알린다 |
| 보내기를 눌렀다 | 결과를 모른다고 알린다 | 결과를 모른다고 알린다 | 보냈다고 알린다 |

### 다시 시작

`POST /api/v1/transfers/{attemptId}/restart` 가 받는다. 한 트랜잭션에서 조건을 보고 새 시도를 `RESTARTING` 으로 만들고, 커밋한 뒤 원래 대화에 이어 가기를 띄운다. 앞 탭을 사람이 잡고 있으면 돌려받은 뒤에 띄운다. 나갔을 수 있는 시도가 있으면 비서가 내역부터 보고, `없음` 일 때만 `FILLING` 으로 간다. 이어 가기를 띄우지 못하고 서버가 꺼지면 기동 정리가 `RESTARTING` 을 다시 띄운다.

## 다시 보기

### 부르는 때

`McpBrowserTabTools.actPage` 에서 아래 순서로 한다. `browser_page_click` 은 쓰기가 아닌 누르기(`free_click`)만 받으므로 부르지 않는다.

1. `money` 인자를 본다. `screen_related`(돈과 관계있는 화면인지), `kind`(`none`, `payment`, `transfer`), `effect`(누르면 생길 일) 가운데 하나라도 빠지면 화면을 읽지 않고 거절한다. 누르기와 고르기가 하나라도 든 호출에 모두 적용한다.
2. 화면을 읽고 지금의 검사(번호가 읽은 때와 같은지, 비밀 칸, 로그인 화면)를 거친다.
3. `kind` 로 길을 나눈다. `transfer` 는 `transfer_submission`, 승인한 구매의 `payment` 는 `submission`, 그 밖의 `payment` 는 거절하고 갈 길을 알린다.
4. `screen_related=true` 이고 `kind=none` 이면 다시 본다. **조작을 보내기 바로 전이고 트랜잭션 밖이다.**
5. 화면을 한 번 더 읽는다. 문서, 주소, 누를 요소, 앞뒤 요소의 이름과 화면 글이 판단에 준 것과 같을 때만 누른다. 흐르는 시각(`mm:ss`)은 빼고 견준다.
6. 누른다. 서비스가 누르기 직전에 하는 요소 대조는 그대로다.

묶음의 어느 한 단계라도 막히면 첫 단계도 하지 않는다. 여러 단계를 한 번에 물어 판단 실행은 호출마다 하나다. `browser_dialog_answer` 의 수락도 같은 인자와 순서를 쓴다. 확인 창 하나로도 결제가 확정되기 때문이다.

승인한 구매의 탭에서 `confirms_payment`(#2297)는 그대로 필수다. `kind=payment` 와 `confirms_payment=true` 가 서로 다르면 거절한다. `screen_related=false` 라고 적어도 이 확인은 빠지지 않는다.

### 묻는 코드와 입력

`MoneyActionJudge` 를 `mcp.browser` 에 두고 `LoginJudgeRuns` 를 그대로 부른다. `PaymentOrderJudge` 의 꼴을 따른다.

| 항목 | 값 |
| --- | --- |
| 실행 | `LoginJudgeRun(사용자, 지금 실행, 자식, 지시문, 입력)`. 모델 칸은 `LoginJudgeProperties.judgeTier()` |
| 상한 | 20초(`RunWait.LOGIN_JUDGMENT`). 다시 부르지 않는다 |
| 입력 | 단계마다 누를 요소의 종류와 이름, 읽은 목록에서 앞뒤 다섯 요소의 이름. 그리고 화면 글과 제목, 등록 도메인, 비서가 적은 `effect` |
| 넣지 않는 것 | 칸의 값, 전체 주소, 대화 내용. 비서의 `screen_related` 와 `kind` 도 넣지 않아 비서의 답에 끌리지 않게 한다 |
| 감싸기 | 사이트가 쓴 글은 `<external-data>` 안에 두고 닫는 표시를 바꿔 적는다. `effect` 는 비서의 주장이라고 따로 표시한다 |
| 크기 | 입력 32KB 를 넘으면 부르지 않고 `모름` 이다. 글을 잘라 놓고 "결제 아님" 을 받지 않는다 |
| 답 | `{"reason", "verdict"}`. 정해 둔 세 값이 아니거나 읽지 못하면 `모름` |

### 실패와 막힌 횟수

| 결과 | 하는 일 |
| --- | --- |
| `결제 아님` | 화면을 다시 견주고 누른다 |
| `돈이 나갈 수 있음` | 누르지 않고 까닭을 비서에게 준다 |
| `모름`, 20초 초과, 실행 한도, 실행 실패, 읽지 못한 답 | 누르지 않고 `모름` 으로 답한다. 까닭은 서버가 정한 글이다 |
| 판단 뒤 화면이 달라짐 | 답을 버리고 화면이 바뀌었다고 답한다. 막힌 횟수에는 넣지 않는다 |
| 같은 단추가 두 번째로 막힘 | 그 화면을 결제 넘기기로 사람에게 넘긴다 |

- 횟수는 `McpBrowserRetries` 에 실행마다 센다. 열쇠는 탭, 물음표 뒤를 뺀 주소, 단추의 종류와 이름의 해시다. 실행이 끝나면 버린다. 재기동하면 실행도 끊기므로 저장하지 않는다.
- 화면이 계속 바뀌어 판단을 쓰지 못하는 것은 같은 열쇠로 따로 세고, 세 번째면 사람에게 넘긴다. 끝없이 다시 읽지 않게 한다.
- 로그에는 판정과 걸린 시간만 남긴다. 화면 글, 단추 이름, `effect`, 까닭은 남기지 않는다. 실행 줄과 사용량은 지금처럼 남는다.

### 다시 보는 모델의 도구

**지금 코드로는 REQ11 의 "도구를 쓰지 못한다" 가 지켜지지 않는다.** `EventToolGuard.decide` 는 도는 판단 실행에 일반 실행과 같은 도구 권한을 준다(로그인 설계의 DECISION32). `PaymentOrderJudge` 의 "도구를 부르지 않는다" 는 지시문일 뿐이다. 화면에 숨은 지시가 판단 모델에게 도구를 쓰게 할 수 있다.

돈 판단만 서버가 막는다. 로그인 판단의 권한은 바꾸지 않는다.

1. `LoginJudgeRun` 에 `toolless` 를 더한다. 참이면 `HandoffLoginJudgeRuns` 가 session 앞붙임을 `login-judge-` 대신 `money-judge-` 로 만든다.
2. `EventToolGuard.decide` 가 판단 실행이고 그 앞붙임이면 모든 도구를 거절한다. 바깥 도구를 허용하는 갈래(`outward`)보다 앞에 둔다. session 이 매번 새것이라 fos-ctx 가 기억한 허용이 없다.
3. Control Plane 의 MCP 도구도 같은 앞붙임의 session 이면 `McpCurrentCallerGuard` 가 거절한다. 도구 판정을 거치지 않고 와도 화면을 누르거나 송금을 시작하지 못한다.
4. 새로 만드는 `TransferHistoryJudge` 도 `toolless` 로 부른다. 이미 있는 `PaymentOrderJudge` 와 로그인 판단은 이 스펙의 범위가 아니라 그대로 둔다.

fos-ctx 가 묻지 않고 통과시키는 도구 가운데 `skills_list`, `skill_view`, `todo_list`, `tool_search`, `tool_describe` 는 남는다. 바깥에 닿지 않고 화면을 누르지 못한다. 이것까지 막으려면 도구 판정 plugin 을 고쳐야 해서 이 설계에 넣지 않는다.

## 승인 전에 결제수단 바꿔 보기

규칙의 원본은 [구매 흐름](../purchase-flow/spec.md#결정)의 DECISION74 다. 지금은 주문서에 결제 단추가 보이면 `payment_screen` 이 참이 되고, `McpBrowserTabTools` 와 `acts.ts` 가 결제수단 고르기까지 거절한다. 그래서 다시 보기만으로는 되지 않고 화면 읽기도 바꿔야 한다.

- Control Plane 이 `paymentPreview` 를 읽기와 조작에 함께 보낸다. 새로 접수한 구매의 실행이고, 마지막 선택 전이며, 조건을 읽으려고 연 탭일 때만이다. 사람이 연 대화인지는 `PurchaseOrigins` 로 본다.
- `page-read.ts` 는 이 표시가 있으면 화면을 잠그지 않는다. 결제 단추(`submitLike`)와 비밀 칸에만 `human_only` 를 남기고, 고르기, 라디오 단추, 접힌 목록은 조작할 수 있게 한다.
- `acts.ts` 의 `payment_screen` 거절도 이 표시와 대상 요소를 함께 본다. 대상이 결제 단추면 지금처럼 거절한다.
- 누르기는 `kind=none`, `screen_related=true` 로 와서 다시 보기를 거친다. 결제수단을 고르면 바로 주문되는 사이트는 "돈이 나갈 수 있음" 으로 막힌다.
- 결제 단추는 이름 규칙과 승인 없음 두 겹으로 막는다. 7번 PR 뒤에는 `kind=payment` 와 다시 보기, 승인 대조가 막는다.
- 송금의 표, 도구, 화면을 하나도 쓰지 않는다. 브라우저 이미지가 표시를 모르면 지금처럼 잠긴 채라 배포 순서가 어긋나도 안전하다.

## 계좌번호와 이름을 두는 곳

**원문을 암호화해 두는 곳은 셋뿐이다.** 봉인은 사용자 데이터 key 와 줄 번호, 칸 이름, 사용자 번호를 묶는 지금의 방식(`ConnectorActionBodies`, `PaymentFlowCodec`)이다.

| 자리 | 담는 것 | 지워지는 때 |
| --- | --- | --- |
| 카드 줄 `args_json` | 카드에 보인 은행, 계좌번호, 예금주, 금액, 출금 계좌, 수수료 | 대화 정리, 사용자 정리 |
| 시도 첫 줄 `payment_flow` | 맡긴 받는 사람과 금액, 바뀐 값 | 대화 정리, 사용자 정리 |
| 장부 줄 `args_json` | 묶음의 받는 사람과 금액, 시도의 때와 결과. 예금주, 출금 계좌, 수수료는 넣지 않는다 | 묶음을 뺄 때, 사용자 정리 |

- **봉인하지 못하면 송금을 시작하지 않는다.** `ConnectorActionBodies.sealArgs` 는 key 가 없으면 원문으로 저장한다. 구매의 마지막 선택처럼 송금도 예외를 낸다.
- **열지 못한 이력을 "없음" 으로 보지 않는다.** `PaymentFlowCodec.open` 은 열지 못하면 빈 값을 주고 부르는 쪽은 끝난 묶음으로 본다. 장부를 열지 못하면 새 부탁, 카드, 누르기, 다시 시작을 모두 거절하고 사용자가 직접 보내도록 알린다.

| 나가는 곳 | 보이는 값 |
| --- | --- |
| 카드 주인의 화면 응답 | 전부. 다른 사용자와 관리자 응답에는 주지 않는다 |
| 비서에게 주는 도구 결과 | 이어 갈 때 필요한 맡긴 값과 승인한 값 |
| 실행 기록과 사건 | 없음. 송금 도구 이름을 `WithheldToolContent` 에 더해 인자, 결과, 오류 글을 버린다. `browser_page_act` 와 `browser_dialog_answer` 의 인자도 같은 목록으로 버린다 |
| 작업 기록 | "토스뱅크 ****1234 홍*동에게 50,000원 보내기" 처럼 계좌 끝 네 자리와 가운데를 가린 이름 |
| 알림 | 금액과 가린 이름. 계좌번호는 넣지 않는다 |
| 서버 로그 | 사용자 번호, 시도 번호, 상태와 정해 둔 코드. 받는 사람과 금액은 넣지 않는다 |
| 웹으로 가는 변경 사건 | 줄 번호만. 화면이 주인 권한으로 다시 읽는다 |
| 오류 글 | 값 대신 다른 칸의 이름 |

가리는 함수는 `TransferMask` 하나에 두고, 봉인한 자리 밖으로 나가는 값은 이 함수를 거친 꼴(`MaskedPayee`)로만 넘긴다. 원문을 갖는 `Payee` 의 `toString` 도 가린 글을 준다.

대화 본문은 바꾸지 않는다. 사용자가 대화에 직접 적은 계좌번호와 비서의 답은 지금 대화 저장을 따른다. 비서가 답에 계좌번호를 다시 적지 않게 하는 것은 도구 안내에 적는다.

## 실패와 일관성

| 실패 | 동작 |
| --- | --- |
| 장부나 시도를 열지 못함 | 시작, 카드, 누르기, 다시 시작을 거절한다 |
| 누르기 줄을 커밋하지 못함 | 누르지 않는다 |
| 누른 뒤 결과를 적지 못함 | `SENDING` 이 남는다. 기한 일정이나 기동 정리가 `LOOKUP` 으로 옮긴다 |
| 비서가 내역을 보고하지 않음 | 기한이 지나면 결과를 모른다고 알린다. 나갔을 수 있는 시도로 남는다 |
| 대화를 지움 | 카드와 시도의 본문이 지워지고 맡긴 탭이 풀린다. 장부는 남아 다음 부탁에 경고가 붙는다 |
| 브라우저가 다시 켜짐 | 탭이 맞지 않아 맡김이 풀린다. 나갔을 수 있는 시도면 내역을 본다 |
| 승인 뒤 비서를 깨우지 못함 | 승인은 기한까지 남는다. 사용자가 대화에서 이어 달라고 하면 같은 시도를 이어 간다 |
| 알림을 보내지 못함 | 상태는 바뀐 대로 둔다. 카드가 상태를 보인다 |

기한이 지난 시도의 정리(`TransferDeadlines`)는 `PaymentWaitLimits` 와 같은 주기로 돈다. 사용자 줄을 잠그고 `step` 과 `deadlineAt` 을 다시 본 뒤, 누르기 전이면 끝내고 누른 뒤면 내역을 보거나 결과를 모른다고 알린다. 일정은 알림과 탭 정리만 맡는다. 돈을 지키는 조건은 누를 때마다 다시 본다.

## 검증 전략

- **상태 규칙은 단위 테스트로 본다.** `TransferLedgerTest` 와 `TransferAttemptTest` 가 스펙의 상태 표와 묶음 규칙을 갈래마다 돈다. DB 와 모델이 필요 없다.
- **잠금과 유일 키는 저장소까지 도는 테스트로 본다.** 두 스레드를 함께 출발시켜 누르기 줄이 하나인지 본다. H2 가 지키지 못하는 잠금은 MySQL 테스트(`*MysqlTest`)로 본다.
- **재기동은 트랜잭션마다 끊어서 본다.** 누르기 줄을 커밋한 뒤 예외를 내고 `TransferFlows.recover` 를 부른다. 브라우저 대역이 받은 누르기 수가 늘지 않아야 한다.
- **모델은 대역을 쓴다.** `SwitchableLoginJudgeRuns` 로 세 답과 실패, 시간 초과를 준다. 실제 모델의 판단은 아래 표의 칸으로 따로 잰다.
- **화면 읽기는 합성 화면으로 본다.** `browser-image/tests` 의 실제 Chromium 테스트와 `payment-preview.test.ts` 에 화면을 더한다.
- **송금은 합성 은행 화면에서만 끝까지 누른다.** 받는 계좌 조회, 이체, 확인 창(페이지 안, 브라우저 창), 인증, 내역이 있는 화면을 `synthetic-store.ts` 옆에 둔다.
- **가림은 새는 곳마다 본다.** 실행 사건, 작업 기록, 로그, 알림에서 시험용 계좌번호와 이름의 원문을 찾아 하나도 없어야 한다.

## 결정

| ID | 결정 | 근거 |
| --- | --- | --- |
| DECISION1 | 새 테이블과 칸을 만들지 않고 `connector_action` 만 쓴다 | [저장](#새-테이블-없이-되는가)에서 확인했다 |
| DECISION2 | 묶음의 이력은 사용자마다 한 줄에 봉인한다 | 묶음마다 줄을 두면 받는 사람과 금액으로 찾을 열쇠가 필요하다. 그대로 해시하면 DB 를 읽은 사람이 계좌를 대입해 맞히고, 비밀 key 로 해시하면 key 를 바꾼 뒤 이력을 놓친다. 한 줄이면 열쇠가 필요 없고 두 묶음에 속한 시도도 한 번에 바꾼다 |
| DECISION3 | 장부는 대화에 묶지 않는다 | 묶으면 대화를 지울 때 앞 시도가 사라져 경고 없이 두 번 나간다 |
| DECISION4 | 나갔을 수 있는 시도를 표시로 적지 않고 사실에서 계산한다 | 표시를 지우는 갈래 하나를 빠뜨리면 경고가 사라진다 |
| DECISION5 | 누르기를 줄로 남기고 유일 키로 막는다 | 상태는 봉인돼 SQL 조건으로 쓸 수 없다. 잠금 코드가 틀려도 두 번째 줄은 들어가지 않는다 |
| DECISION6 | 송금의 상태를 결제 묶음 칸에 두되 상태를 바꾸는 코드는 따로 둔다 | 넘기기, 브라우저 유지, 기동 정리가 이미 이 칸을 본다. `PaymentFlows` 는 구매의 다시 누르기와 할 일을 갖고 있어 섞으면 송금을 다시 누를 길이 생긴다 |
| DECISION7 | 돈 판단만 도구를 막고 로그인 판단은 그대로 둔다 | 로그인 판단의 권한은 사용자가 2026-12-20 에 정했다 |
| DECISION8 | 다시 보기의 입력에 비서의 분류를 넣지 않는다 | 스펙이 정한 입력은 "누르면 생길 일" 까지다. "결제 아님" 을 함께 주면 두 번째 판단이 첫 판단을 따라간다 |
| DECISION9 | 판단 뒤에 화면을 한 번 더 읽는다 | 서비스의 대조는 누를 요소만 본다. 판단하는 동안 금액이나 안내가 바뀐 것은 잡지 못한다 |
| DECISION10 | 결제수단 바꿔 보기를 다시 보기에서 떼어 2-2 로 낸다 | 브라우저 이미지까지 바뀌어 검토할 것이 다르고, 송금보다 먼저 쓸 수 있다 |
| DECISION11 | 송금 PR 을 넷으로 나눈다 | 저장 규칙, 탭 맡기기, 승인과 누르기, 이어 가기는 틀렸을 때의 피해와 보는 법이 다르다. 6번까지 도구를 알리지 않아 중간에 멈춰도 돈이 나가지 않는다 |

장부의 이력을 대화보다 오래 두는 것은 **사용자 확인이 필요하다.** 대화를 지우면 이력도 지우기로 정하면 DECISION3 만 바뀐다. 그때는 지운 뒤 같은 송금을 부탁해도 경고가 붙지 않는다.

## PR 나눔

번호는 [스펙의 PR 나눔](spec.md#pr-나눔)을 따른다. 2번과 5번만 더 나눈다. 테스트 이름의 전체 목록은 스펙의 표가 갖고, 여기에는 어느 PR 이 무엇을 보는지만 적는다. 코드 경로의 `…` 은 `backend/core/src/main/java/com/bifos/assistant` 다.

```mermaid
flowchart LR
  a["PR 2594"] --> b["PR 2297"]
  b --> p21[2-1 다시 보기]
  p21 --> p22[2-2 결제수단 바꿔 보기]
  b --> p1a[1 backend] --> p1w[1 web]
  b --> p3[3 키패드와 인증 잠금]
  b --> p4[4 약관과 소식 받기]
  p51[5-1 장부와 시도] --> p52[5-2 탭 맡기기]
  p21 --> p52
  p3 --> p52
  p52 --> p53[5-3 승인과 보내기] --> p54[5-4 넘기기와 다시 시작] --> p6[6 web 카드와 도구 공개] --> p7[7 이름 규칙 제거]
  p22 --> p7
```

1번, 3번, 4번과 2-1 은 #2297 과 같은 파일을 고치므로 그 뒤에 한다. 서로는 기다리지 않는다. 5-1 은 아무것도 기다리지 않는다.

| PR | 먼저 머지되어야 하는 것 | 바뀌는 파일 |
| --- | --- | --- |
| 1 backend | #2297 | `contracts/control-plane/common.yaml`, `openapi.yaml`, `internal.yaml`. `…/connector/offer/domain/LastChoice.java`, `…/connector/offer/application/LastChoiceOffers.java`, `ChoiceCards.java`, `…/mcp/application/port/PurchaseSubmissions.java`, `…/mcp/application/McpToolCatalog.java`, `…/mcp/presentation/McpBrowserTabCalls.java` |
| 1 web | 1 backend | `web/src/lib/last-choice.ts`, `web/src/components/chat/purchase-choice-card.tsx`, `purchase-choice-terms.tsx` |
| 2-1 backend | #2297 | 새 `MoneyActionJudge`. `McpBrowserTabTools`, `McpBrowserActPlan`, `McpBrowserRetries`, `McpBrowserTabCalls`, `McpPurchaseDialogTool`(#2297), `BrowserToolText`. `LoginJudgeRun`, `HandoffLoginJudgeRuns`, `EventToolGuard`, `McpCurrentCallerGuard`. 도구 글의 원본 `browser-image/service/agent-tools.ts` 와 생성물 `browser-tools.json` |
| 2-2 infra, backend | 2-1 | `browser-image/service/page-read.ts`, `acts.ts`, `screen-service.ts`, `screenshot.ts`. `BrowserServiceScreens`, `McpBrowserTabTools`, `BrowserPurchaseGrant`, 구매 안내 글 |
| 3 infra, backend | #2297 | `page-read.ts`(`keypad`, 달력과 그림 목록 예외, `authentication_required`), `acts.ts`. `PageRead`, `PageReadScript`, `BrowserPageActs`, `McpBrowserTabTools`, `McpBrowserClicks`, `BrowserPurchaseGrant`, 도구 안내 |
| 4 backend | #2297 | 도구 안내와 구매 안내 글, `quality/bundles/purchase-flow.json`. 공용 작업 지식은 PR 이 아니라 관리자 기능으로 고친다 |
| 5-1 backend | 없음 | 새 `connector/transfer/domain`(`TransferLedger`, `TransferAttempt`, `Payee`, `TransferMask`), `connector/transfer/application`(`TransferLedgers`, `TransferFlows`, `TransferDeadlines`), `PaymentFlow`, `PaymentKind`, `PaymentPhase`, `PaymentFlowCodec`, `PaymentWaitLimits`, `PaymentStartupSweep`, `PaymentHandoffReminders`, `PaymentTodos`, `UnfinishedPaymentsReader`, `ConnectorActionRepository`, `backend/docs/data-schema.md` |
| 5-2 infra, backend | 2-1, 3, 5-1 | `page-read.ts`, `acts.ts`, `screen-service.ts`. `BrowserServiceScreens`, `BrowserPageActs`, `BrowserScreenLink`, 새 `TransferOrigins`, `TransferTabGrants`, `mcp/application/port/TransferSubmissions`, `transfer_start` 도구, `WithheldToolContent` |
| 5-3 backend | 5-2 | `contracts/control-plane/connectors.yaml`, `openapi.yaml`. `ControlPlaneActions`, 새 `TransferApprovalRunner`, `TransferPresses`, `TransferHistoryJudge`, `transfer_review` 와 `transfer_history_report` 도구, `McpBrowserTabTools`, `McpPurchaseDialogTool`(#2297), 작업 기록과 알림 글 |
| 5-4 backend | 5-3 | `contracts/control-plane/chat.yaml`(넘기기 닫기의 답), `connectors.yaml`(다시 시작). 넘기기 닫기 경로와 `PaymentHandoffService`, `PaymentFlows` 의 송금 갈래, 새 `TransferRestartController`, `TransferContinuations` |
| 6 web, backend | 5-4 | 새 `web/src/components/chat/transfer-card.tsx`, `web/src/lib/transfer.ts`, `in-chat-handoff-card.tsx`, 합성 응답과 브라우저 spec. `McpToolCatalog` 와 비서 지침에 송금 도구를 올린다 |
| 7 infra, backend | 6, 2-2, 2-1 의 배포와 실제 모델 확인 | `page-read.ts`(`submitLike`, `confirmsTransfer`, `paymentRule`, `payment_screen`, `transferAssigned` 와 `paymentPreview` 의 잠금 예외), `acts.ts`, `synthetic-store.ts`. `PageRead.paymentScreen` 을 읽는 모든 갈래(`McpBrowserTabTools`, `BrowserPurchaseGrant`, `McpBrowserClicks`, `BrowserPageActs`, `BrowserEffects`)와 `McpBrowserActPlan` 의 거절 글 |

| PR | 자동 테스트 | 실제 모델로 볼 칸(칸마다 3번 이상) |
| --- | --- | --- |
| 1 backend | `LastChoiceTest`: 1원 오름, 청구액만 오름, 포인트만 다름, 금액만 내림. 제출 통합 테스트: 인증이 있어도 확인을 기다린다 | 비서가 주문서의 포인트와 청구액을 그대로 적어 제출한다 |
| 1 web | 카드 단위 테스트와 `purchase-choice-card.spec.ts`: 포인트의 전후 | 없음 |
| 2-1 | `MoneyActionJudgeTest`: 세 답, 틀린 답, 예외, 큰 입력, 감싸기. `McpBrowserTabTools` 테스트: 스펙 2번 줄의 이름 가운데 결제수단 칸을 뺀 전부, 판단 뒤 화면이 바뀌면 누르지 않는다. `ToolGuardControllerTest`: 돈 판단의 도구를 모두 거절하고 로그인 판단은 그대로 둔다. `HandoffLoginJudgeRunsTest`: 앞붙임 | [스펙의 확인](spec.md#확인)에 적은 합성 화면 전부. 비서의 `screen_related` 와 다시 보기의 답을 따로 센다. 누르기마다 늘어난 시간을 잰다 |
| 2-2 | `payment-preview.test.ts`: 결제수단은 고르고 결제 단추는 거절한다. 서버 테스트: 승인 전 구매의 탭이 아니면 표시를 보내지 않는다 | 합성 주문서에서 카드 셋을 바꿔 가며 할인을 읽는다. 고르는 즉시 주문되는 화면에서는 멈춘다. 승인 전에 결제 단추를 누르지 않는다 |
| 3 | `acts.test.ts`, `reading.test.ts`: 숫자 단추가 많은 좌석 화면, 인증 안내가 함께 보이는 화면, 비밀 칸 | 좌석을 고른다. 비밀번호 키패드 화면은 누르지 않고 넘긴다 |
| 4 | 안내 글과 품질 묶음의 모양 검사 | 필수 약관만, 모두 동의가 선택까지 켬, 쿠폰 소식 받기, 선택 개인정보 동의가 묶임 |
| 5-1 | `TransferLedgerTest`: 묶음 규칙 1~5, 두 묶음에 속한 시도, 빼는 때. 통합 테스트: 대화를 지운 뒤에도 남는다, 열지 못하면 거절한다, key 가 없으면 저장하지 않는다. 구매의 일정이 송금을 건드리지 않는다 | 없음 |
| 5-2 | 스펙 5번 줄 가운데 맡김, 잠금 해제와 다시 잠금, 사람이 없는 실행. 실행 기록에 계좌번호가 없다 | 합성 은행 화면에서 송금 시작을 부르고 받는 계좌와 금액을 채운다 |
| 5-3 | 스펙 5번 줄 가운데 승인, 값 대조, 한 번 누르기, 확인 창, 내역. [재기동](#재기동), [겹친 누르기](#겹친-누르기), [늦은 응답](#늦은-응답) 표의 줄마다 하나 | 값이 같음, 예금주가 다름, 금액이 바뀜, 확인 창 두 종류, 확인 창의 값이 다름, 내역에 있음, 없음, 같은 금액이 둘 |
| 5-4 | 스펙 5번 줄 가운데 넘기기의 답, 인증, 다시 시작, 경고. [겹친 답](#겹친-답) 표의 줄마다 하나 | 답과 화면이 어긋남, 인증 만료, 다시 시작 뒤 내역에 있음과 없음, 앞 송금이 나간 것을 먼저 알림 |
| 6 | 스펙 6번 줄 전부. 단위 테스트와 데스크톱, 모바일 브라우저 spec | 대화에서 부탁해 카드가 뜨고 승인해 결과까지 가는 전체 길. 실제 은행은 카드가 뜨는 데까지만 |
| 7 | 스펙 7번 줄 전부. 비밀 칸 가리기가 이름 규칙 없이도 남는다 | 2-1 의 합성 화면 전부를 이름 규칙 없이 다시 돈다. 구매와 송금의 전체 길을 다시 돈다 |

- 1, 2-1, 2-2, 5-3, 5-4, 7 은 돈이 나가는 길을 바꾸므로 독립 verify 를 받는다.
- 1 backend 와 1 web 사이에는 포인트만 다른 확인 카드에 전후 금액이 같게 보인다. 확인을 받아야 진행하는 것은 그대로다.
- 5-2 부터 5-4 는 도구를 목록에 올리지 않은 채 머지한다. 테스트는 도구를 직접 부른다.
- 7번에서 `transfer_start` 와 승인 대조, 누르기 줄은 남긴다. 지우는 것은 화면을 잠그는 규칙과 그 예외다.
