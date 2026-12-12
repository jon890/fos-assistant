# 결제 넘기기 기술 설계

스펙은 [`spec.md`](spec.md)(사용자 확인 2026-12-12)다. 이 문서는 스펙을 지금 코드와 맞춰 본 구조, 저장 자리, PR 나눔과 검증 전략을 갖는다.

이 설계는 사이트 전용 플러그인 도구에 기대지 않는다. 2026-12-13 사용자 결정으로 사이트 자동화 플러그인과 네이버 쇼핑 전용 에이전트를 없애고 범용 브라우저와 작업 지식(playbook)으로 옮기는 스펙이 진행 중이다(플러그인 제거 스펙, 브랜치 `jon890/shopping-order-by-model-spec`, 아직 push 전).
그래서 결제 단추 누르기와 주문 내역 읽기는 Control Plane 안의 경계 두 개로만 적는다(DECISION4, DECISION5). 플러그인 제거 스펙은 결제 단추의 승인값 봉인, 한 번만 쓰는 claim, 누르기 직전 대조를 범용 브라우저 길에서도 유지한다. 그 스펙이 경계의 구현을 바꿔도 이 설계의 판정 코드는 바뀌지 않는다.

## 요구사항 연결

| ID | PR | 해결 방법 |
| --- | --- | --- |
| REQ1 | PR1 | 웹이 넘겨받은 화면을 열 때 새 열기 API 를 부르고, "인증을 마쳤어요" 와 "결제했어요" 는 지금 닫기 API 를 탄다. 두 자리에서 `PaymentScreens` 가 넘긴 탭을 판단 호출 한 번으로 읽어 만료인지 정한다. 단추 뒤 만료면 `PaymentFlows` 가 내역 읽기만 시키고 결과를 완료나 결과 모름으로 닫는다 |
| REQ2 | PR1 | 열 때 만료면 비서가 범용 브라우저로 두 내역을 읽어 `payment_orders_report` 로 후보를 보고하고, `PaymentOrderMatch` 가 결제 묶음의 모든 승인값과 대조해 있음, 없음, 애매를 정한다. 없음이고 넘긴 지 30분 안이며 그 승인으로 다시 누른 적이 없을 때만 결제 누르기 경계로 한 번 더 누른다. 30분이 지났으면 새 승인 카드부터 다시 한다 |
| REQ3 | PR1 | 같은 판정에서 승인값 대신 주문서 요약(상품)으로 대조한다. 없음이고 다시 연 적이 없으면 비서에게 주문서를 다시 맞춰 넘기게 한다. 다시 연 화면도 만료면 할 일로 내리는 요청을 묶음에 적는다(실제 할 일은 PR2) |
| REQ4 | PR1 | 결제 넘기기가 열린 동안 그 실행 트리의 화면 조작을 Control Plane 이 거절한다. 읽기 식이 숫자 키패드 덩어리를 사람 몫 요소로 표시한다 |
| REQ5 | PR1 | 인증 뒤 화면을 판단 호출로 읽어 확정 단추와 보이는 값을 받고, 승인값과 같을 때만 확정 누르기 경계로 한 번 누른다 |
| REQ6 | PR1 | 비서가 화면을 보고 거절 쪽 단추를 고르고, 지금 사람 몫 요소 규칙이 가입, 결제, 동의 단추를 막는다. 사이트 요령은 작업 지식에 둔다 |
| REQ7 | PR2 | 결제 묶음의 시계 칸을 열기와 접기 API 가 멈추고 다시 시작한다. 1분마다 도는 `PaymentHandoffReminders` 가 3분, 10분, 25분에 지금 알림 경로로 알린다 |
| REQ8 | PR2, PR3 | 같은 일정이 30분에 넘기기를 닫고 `follow_up` 에 결제 할 일을 만들며 맡긴 일 카드를 "나중에 하기로 했어요" 로 둔다. "지금 하기" API 가 같은 일을 이어 간다. 화면의 단추와 한 줄은 PR3 이다 |

## 책임과 경계

| 모듈 | 갖는 것 |
| --- | --- |
| `connector.payment`(새 하위 기능) | 결제 묶음의 상태와 전이(`PaymentFlows`), 만료와 확정 화면 판단(`PaymentScreens`), 주문 대조(`PaymentOrderMatch`, 순수 함수), 두 경계의 포트(`PaymentSubmission`, `PaymentOrderLookup`)와 지금 구현, 다시 알림과 할 일 내리기 일정(`PaymentHandoffReminders`, PR2), "지금 하기"(`PaymentResume`, PR2) |
| `connector.handoff` | 넘기기 줄과 카드, 닫기 단추. 결제 넘기기면 닫기 전에 `PaymentFlows` 를 부른다. 맡긴 일 카드 상태 계산에 미룬 상태를 더한다(PR2) |
| `connector.approval` | 승인 줄과 봉인한 승인값(`connector_action_execution`), 지금 결제 실행(`PurchasePaymentExecutions`). 결제 누르기 경계의 지금 구현이 이것을 부른다 |
| `mcp` | 비서가 부르는 Control Plane 도구 둘(`payment_handoff`, `payment_orders_report`)의 정의와 인자 검사. 포트로 `connector` 를 부른다 |
| `browser` | 읽기 식의 키패드 표시(`page-read.js`), 화면 조작 실행기(`BrowserPageActs`). 확정 단추 누르기가 이 실행기를 쓴다 |
| `followup` | 결제 할 일 줄과 끝냄, 그만둠. 결제 묶음을 모른다. 닫힘 사건만 낸다(PR2) |
| `notification` | 다시 알림. 지금 조용한 시간, 묶음 끄기, 알림 목록 규칙 그대로다 |
| 웹 | PR1 은 넘겨받은 화면의 열기와 접기 호출 하나. PR3 은 한 줄 글, 결제 할 일의 "지금 하기" |

의존 방향은 층 순서(`TopLevelPackageOrder`)를 따른다. `connector` 는 `followup`, `notification`, `browser`, `orchestration` 보다 위라 직접 부른다. `followup` 은 `connector` 를 부르지 못하므로 할 일이 닫히면 사건(`FollowUpClosed`)만 내고 `connector.payment` 가 받는다. `mcp` 는 지금 `BrowserTabRequests` 처럼 포트로만 `connector` 를 부른다.

**사이트별 분기 코드를 만들지 않는다.** 코드가 정하는 것은 대조, 횟수, 시간, 결제 넘기기가 열린 동안의 조작 거절뿐이다. 만료 화면인지, 키패드가 본인 확인인지, 팝업의 어느 단추가 거절 쪽인지, 내역에서 어느 줄이 주문인지는 모델이 화면을 읽고 정한다. 사이트마다의 순서와 요령은 작업 지식에 둔다(스펙 DECISION24).

## 인터페이스와 데이터

### 결제 묶음과 승인값의 보관

**결제 묶음**은 한 결제가 처음 넘겨진 뒤 다시 누르기, 다시 열기, 새 승인 카드, "다시 찾기", "지금 하기" 로 생긴 넘기기를 하나로 묶은 것이다. 묶음은 새 테이블이 아니라 넘기기 줄(`connector_action`)의 칸이다(DECISION1). 결제 넘기기는 모두 이미 `connector_action` 줄이다. 인증 넘기기는 승인 줄의 `PAYMENT_AUTH`, 주문서 넘기기는 승인 카드의 직접 결제(`PAYMENT`)나 화면 조작의 사람 몫 멈춤(`HUMAN_STEP`), 그리고 아래 `payment_handoff` 가 적는 `PAYMENT` 줄이다.

| 칸(`connector_action`) | 뜻 |
| --- | --- |
| `payment_root_id` | BIGINT NULL. 묶음의 첫 줄 `id`. 첫 줄은 자기 `id` 를 적는다. 결제 넘기기가 아닌 줄은 비어 있다. 색인을 둔다 |
| `payment_flow`, `payment_flow_key_id` | 첫 줄에만 있는 묶음 상태 JSON 의 암호문과 사용자 데이터 key. AAD 는 지금 규칙 `connector_action:<id>:column:payment_flow:user:<user_id>` 다 |
| `payment_clock_from` | DATETIME(6) NULL. 첫 줄에만 있다. 다시 알림 시계가 센 시작 시각. 사람이 화면을 연 동안은 비어 있다(PR2) |
| `payment_reminded` | TINYINT NOT NULL DEFAULT 0. 첫 줄에만 있다. 지금 시계로 보낸 다시 알림 수(PR2) |

`payment_flow` 의 칸은 아래와 같다. 1:1 값이고 SQL 로 안을 찾지 않아 JSON 하나로 둔다. 일정이 찾는 시각만 따로 컬럼이다.

| 칸 | 뜻 |
| --- | --- |
| `kind` | `AUTH`(인증 넘기기) 또는 `ORDER_SHEET`(주문서 넘기기). 승인 카드가 있으면 `AUTH` 다 |
| `firstHandedAt` | 처음 넘긴 때. 주문을 찾는 기준 시각이고 묶음이 끝날 때까지 바꾸지 않는다(스펙 REQ2, REQ3) |
| `orderSheet` | 주문서 넘기기에서 비서가 보고한 주문서 요약(사이트 이름, 상품, 옵션, 수량, 금액). 다시 연 주문서와 비교하고 내역 대조에 쓴다 |
| `attemptFrom` | 지금 시도(처음, "지금 하기", 새 승인 카드)를 시작한 때. 다시 누르기나 다시 열기 한 번을 시도마다 센다 |
| `retried` | 지금 시도에서 다시 누르기나 다시 열기를 했는가 |
| `phase` | 아래 상태 전이의 지금 상태 |
| `followUpId` | 할 일로 내렸으면 그 `follow_up.id`(PR2) |

**승인값은 새로 복사하지 않는다(DECISION2).** 승인한 값은 지금처럼 승인 줄마다 `connector_action_execution` 의 봉인 원문(`PurchasePaymentEvidence`)으로 남는다. 이 칸은 승인 카드의 수명(30분)과 상관없이 남고 대화 정리(purge)만 지운다. 묶음의 승인값 전체는 `payment_root_id` 가 같은 승인 줄들의 봉인 원문을 모은 것이다.

- 사람이 승인한 값만 든다. 봉인 원문은 승인 API 의 `APPROVE` 만 만든다(`PurchasePaymentExecutions.approved`). 띄웠지만 승인하지 않은 카드, 직접 결제(`MANUAL`), 그만두기(`STOP`)는 원문이 없어 대조에 들지 않는다
- 새 승인 카드가 묶음에 드는 길은 하나다. `PaymentFlows` 가 새 승인 카드를 띄울 때 지금 "다시 찾기"(구매 흐름 설계의 PR6b)로 새 상품 카드를 만들고, 그 카드의 봉인한 준비값(`product_offer.checkout_draft`)에 `paymentRootId` 를 적는다. 승인 API 가 승인 줄을 만들 때 그 값을 `payment_root_id` 로 옮긴다. 같은 대화에서 비서가 따로 연 구매는 묶음에 들지 않는다
- 대화가 정리되어 원문이 없어졌으면 승인값을 읽지 못한 것으로 보고 애매와 같게 다룬다. 다시 누르지 않고 새 승인 카드도 띄우지 않는다

### 두 경계

| 포트 | 하는 일 | 지금 구현 |
| --- | --- | --- |
| `PaymentSubmission.submit(rootId, approvalActionId)` | 봉인한 승인값으로 결제 단추를 한 번 누른다. 누르기 직전 대조와 claim 은 구현이 지킨다 | 지금 결제 실행(`PurchasePaymentExecutions.execute`)에 같은 승인의 두 번째 claim 을 허락하는 길. 아래 "다시 누르기" |
| `PaymentSubmission.confirm(rootId, approvalActionId, target)` | 인증 뒤 남은 확정 단추를 한 번 누른다 | Control Plane 화면 조작 실행기(`BrowserPageActs`)로 판단이 고른 요소 하나를 누른다. 아래 "확정 단추" |
| `PaymentOrderLookup.request(rootId, sources)` | 그 사이트의 주문 후보를 읽어 오게 한다. `sources` 는 인증 넘기기면 결제 내역과 주문 내역, 주문서 넘기기면 주문 내역이다 | 그 묶음의 일(맡긴 일이나 기본 비서)을 사용자 메시지 없이 이어 가, 비서가 범용 브라우저 도구와 작업 지식으로 내역을 읽고 `payment_orders_report` 로 보고하게 한다 |

플러그인 제거 스펙은 `submit` 의 구현을 범용 브라우저 길로 바꾼다. 포트의 계약(승인값 봉인, 한 번만 쓰는 claim, 누르기 직전 대조)은 그대로다.

### 비서가 부르는 도구

| 도구 | 인자 | 서버가 하는 일 |
| --- | --- | --- |
| `payment_handoff` | `tab`, `stage`(`ORDER_SHEET` 결제 단추 앞, `VERIFY` 본인 확인 화면), `order`(`siteName`, `product`, `options`, `quantity`, `amountKrw`. 보이는 것만) | 그 탭으로 `PAYMENT` 넘기기를 열고 묶음을 만들거나 이어 붙인다. `VERIFY` 는 승인 카드가 없는 결제에서 사람이 본인 확인을 마칠 때까지 넘긴다. 승인 결제의 본인 확인은 결제 누르기 결과(`AUTH_REQUIRED`)가 지금처럼 `PAYMENT_AUTH` 로 연다 |
| `payment_orders_report` | `lookupId`, `readable`(참/거짓), `orders` 배열. 각 줄은 `product`, `amountKrw`, `quantity`, `orderedAt`(시각) 또는 `orderedOn`(날짜), `source`(`PAYMENTS` 또는 `ORDERS`), `status` 의 보이는 글 | 묶음이 그 `lookupId` 로 내역을 기다릴 때만 받는다. `PaymentOrderMatch` 로 정하고 다음 할 일을 도구 결과로 돌려준다(아래 표) |

두 도구는 사람이 있는 실행에서만 받는다. 인자의 글은 모델이 화면에서 읽은 값이라 길이와 모양만 검사하고 봉인해 둔다. `payment_orders_report` 의 결과 글은 "결제 완료로 닫았어요", "주문서를 다시 맞춰 넘겨 주세요", "다시 누르지 말고 주문 내역 확인을 안내하세요" 처럼 비서가 할 일 하나만 말한다. 결제 단추를 다시 누르는 일은 비서가 아니라 `PaymentFlows` 가 경계로 한다.

`HUMAN_STEP` 멈춤(화면 조작이 결제 단추 앞에서 멈춤)은 사람 몫 요소의 까닭이 `payment` 일 때 결제 넘기기로 본다. 이때 주문서 요약이 없으므로 도구 설명이 "결제 단추 앞에서는 `payment_handoff` 로 넘긴다" 를 지시하고, 요약 없이 생긴 `HUMAN_STEP` 묶음의 대조는 내역의 상품을 읽지 못한 것과 같게 애매로 둔다.

### 상태 전이

```mermaid
---
config:
  look: handDrawn
---
stateDiagram-v2
    classDef wait fill:#fff4d6,stroke:#c79a1e
    classDef work fill:#dceeff,stroke:#3b7dd8
    classDef end fill:#e3f5e1,stroke:#3c9a3c
    [*] --> HANDED
    HANDED --> CHECKING: 열기 또는 마침 단추
    CHECKING --> HANDED: 만료 아님(열기)
    CHECKING --> LOOKUP: 만료
    LOOKUP --> RESUBMITTED: 없음, 다시 누를 수 있음
    LOOKUP --> REOPENING: 없음, 다시 열 수 있음
    LOOKUP --> REAPPROVING: 없음, 30분 지남
    LOOKUP --> DONE: 있음
    LOOKUP --> UNKNOWN: 애매, 읽지 못함, 마침 단추 뒤
    LOOKUP --> DEFERRED: 다시 연 화면도 만료
    RESUBMITTED --> HANDED
    REOPENING --> HANDED
    REAPPROVING --> HANDED: 새 승인
    HANDED --> DEFERRED: 30분(PR2)
    DEFERRED --> LOOKUP: 지금 하기(PR2)
    class HANDED wait
    class CHECKING,LOOKUP,RESUBMITTED,REOPENING,REAPPROVING work
    class DONE,UNKNOWN,DEFERRED end
```

전이는 첫 줄을 잠그고 `phase` 를 조건으로 바꾼다(rule-68). 같은 묶음에 열기와 단추가 겹쳐도 판단 호출은 한 번이고, 늦게 온 요청은 지금 상태를 읽어 돌려준다.

### 만료 판단(REQ1)

- **열기 신호.** 새 API `POST /api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/view` 를 둔다. 요청 본문은 `{ "state": "OPENED" | "FOLDED" }` 다. 웹의 넘겨받은 화면(`handoff-screen.tsx`)이 펼칠 때와 접을 때 부른다. 결제 넘기기가 아니면 PR2 전에는 아무것도 하지 않는다. 계약은 `contracts/control-plane/chat.yaml` 에 먼저 더한다
- **판단.** `PaymentScreens.expired` 가 넘긴 탭의 주소, 제목, 보이는 글을 `PurchaseOrderScreens` 와 같은 방법(로그인 판단 실행, 8KB, 도구 없음)으로 한 번 보낸다. 답은 `ACTIVE`, `EXPIRED`, `UNREADABLE` 하나다. 넘긴 탭이 없어졌으면 판단 없이 `EXPIRED` 로 본다. 스펙의 만료 뜻(화면이 닫힘)과 같다. `UNREADABLE` 은 만료가 아닌 것으로 보고 지금처럼 이어 간다
- **열 때.** `OPENED` 가 오면 `HANDED` 에서만 판단한다. 판단은 요청 밖 일정에서 돌고, 결과는 넘기기 변경 사건으로 웹에 간다. 만료면 아래 내역 읽기로 간다
- **단추.** 결제 넘기기의 "인증을 마쳤어요" 와 "결제했어요" 는 `HandoffButtons.close` 가 카드를 닫은 뒤 같은 판단을 한 번 한다. 만료면 정해 둔 글을 보내지 않고(`CONTINUE` 대신 새 결과 `CHECKING`) 내역 읽기만 시킨다. 단추 뒤 내역 읽기의 결과는 있음이면 완료, 그 밖은 결과 모름이다(스펙 DECISION4). 지금 `PAYMENT_AUTH` 의 인증 뒤 주문 확인(`PurchasePaymentExecutions.confirm`)은 만료가 아닐 때 그대로 돈다

### 내역 대조와 날짜만 보이는 주문

`PaymentOrderMatch.decide(flow, approvals, report)` 는 순수 함수다.

| 결과 | 조건 |
| --- | --- |
| `UNREADABLE` | `readable` 이 거짓, 인증 넘기기에서 결제 내역과 주문 내역 가운데 하나라도 읽지 못함, 승인값을 하나도 열지 못함 |
| `FOUND` | 처음 넘긴 때 뒤의 주문 가운데, 인증 넘기기는 어느 승인값과 상품과 금액(청구액이나 주문 금액)이 같고 수량이 보이면 수량도 같은 줄. 주문서 넘기기는 주문서 요약과 상품이 같은 줄 |
| `AMBIGUOUS` | 처음 넘긴 때 뒤에 같은 상품의 주문이 있는데 인증 넘기기에서 어느 승인값과도 금액이 맞지 않음. 처음 넘긴 때 뒤인지 정할 수 없는 같은 상품의 주문이 있음 |
| `NONE` | 위 어느 것도 아님 |

상품이 같은지는 모델이 읽은 이름을 그대로 비교하지 않는다. 비교 전에 빈칸과 기호를 정규화하고, 한쪽이 다른 쪽을 포함하면 같은 상품 후보로 본다. 정규화 뒤에도 판단이 갈리면 같은 상품으로 보아 애매 쪽으로 간다. 두 번 결제를 막는 쪽이다.

**날짜만 보이는 주문은 날짜로만 비교한다(DECISION3).** 처음 넘긴 때를 한국 시각 날짜로 바꿔, 주문 날짜가 그 뒤면 처음 넘긴 때 뒤의 주문, 앞이면 뺀다. 같은 날이면 뒤인지 정할 수 없으므로 같은 상품이면 애매다. 같은 날 앞서 같은 상품을 산 사람은 이 결제에서 다시 누르기를 받지 못하고 주문 내역 확인 안내를 받는다. 두 번 결제보다 이쪽이 낫다는 스펙 DECISION13 의 방향과 같다.

결과에 따른 다음 일은 아래와 같다. 30분은 넘긴 때(인증 넘기기 줄의 `handoff_at`)부터 센다(스펙 DECISION20).

| 들어온 길 | `FOUND` | `NONE` | `AMBIGUOUS`, `UNREADABLE` |
| --- | --- | --- | --- |
| 마침 단추 뒤 만료 | 완료로 닫음 | 결과 모름, 주문 내역 확인 안내 | 결과 모름, 주문 내역 확인 안내 |
| 인증 넘기기를 열 때 만료, 30분 안 | 완료로 닫음 | 지금 시도에서 다시 누른 적이 없고 주문서 대조가 맞으면 `submit` 한 번, 아니면 결과 모름 | 결과 모름 |
| 인증 넘기기를 열 때 만료, 30분 뒤 | 완료로 닫음 | 새 승인 카드 | 결과 모름 |
| 주문서 넘기기를 열 때 만료 | 완료로 닫음 | 다시 연 적이 없으면 다시 열기, 있으면 "결제 화면이 다시 만료됐어요" 알림 뒤 할 일로 내림 | 다시 열지 않고 "주문 내역을 먼저 확인해 주세요" 와 함께 지금 화면을 넘김 |
| "다시 찾기", "지금 하기" | 완료로 닫음, 할 일은 끝냄 | 인증 넘기기는 새 승인 카드, 주문서 넘기기는 주문서를 다시 맞춰 넘김. 새 시도라 `retried` 를 비움 | 새 승인 카드를 띄우지 않고 안내. 할 일은 열린 채 남김 |

결과 모름은 지금 규칙대로 승인 줄의 `UNKNOWN` 과 탭 확인(`TAB_CHECK`) 넘기기다. 주문서 넘기기의 결과 모름은 그 넘기기를 닫고 대화에 안내 한 줄을 남긴다.

### 다시 누르기와 다시 열기(REQ2, REQ3)

- **다시 누르기.** `connector_action_execution` 에 `resubmitted_at` 칸(`DATETIME(6) NULL`)을 더한다. `submit` 은 이 칸이 빈 줄만 조건부 갱신으로 적고 새 ticket 을 발급한다. 실행기는 지금처럼 주문서의 상품, 옵션, 수량, 금액, 포인트, 카드를 승인값과 다시 대조하고 직전에 지문을 본 뒤 누른다. 맞지 않으면 누르지 않고 결과 모름으로 둔다. 같은 승인의 세 번째 claim 은 없다(스펙 DECISION13)
- **다시 열기.** 주문서 넘기기는 비서가 결제하지 않으므로 경계가 없다. `PaymentFlows` 가 같은 일을 이어 가 "주문서를 다시 열고 배송지, 쿠폰, 결제 수단을 처음과 같게 맞춘 뒤 결제 단추 앞에서 `payment_handoff` 로 넘기라" 고 지시한다. 새 `payment_handoff` 가 오면 `orderSheet` 와 비교해 상품, 수량, 금액이 다르면 다른 점을 도구 결과로 돌려주어 비서가 대화에 알리게 한다
- 새 넘기기 줄은 앞 줄을 `SUPERSEDED` 로 닫고 같은 `payment_root_id` 를 적는다. 넘겨받은 화면의 한 줄은 새 줄의 `handoff_note` 에 "결제 화면이 만료돼 새로 띄웠어요" 를 적어 보낸다. 우선순위는 PR3 의 웹이 정한다

### 본인 확인 화면의 클릭 막기(REQ4, 스펙 DECISION24)

검토한 방어는 셋이고 둘을 넣는다(DECISION8).

| 방어 | 넣는가 | 까닭 |
| --- | --- | --- |
| 결제 넘기기(`PAYMENT`, `PAYMENT_AUTH`, 까닭이 `payment` 인 `HUMAN_STEP`)가 열린 동안, 그 묶음을 연 실행 트리의 화면 조작 도구(`browser_act` 계열)를 탭과 상관없이 거절한다 | 넣는다 | 사이트를 구분하지 않는다. 모델이 본인 확인으로 판단해 넘긴 뒤에는 사람의 마침 신호(넘기기 닫힘)까지 클릭이 생기지 않는다. 인증 창이 새 탭으로 떠도 막힌다. 읽기 도구는 막지 않는다 |
| 읽기 식(`page-read.js`)이 한 덩어리 안에서 이름이 숫자 한 글자이거나 빈 단추가 10개 이상 모인 것을 키패드로 보고, 그 단추에 `human_only`(`reason: secret`)를 붙인다 | 넣는다 | 모델이 넘기기 전에 누르려 해도 지금 사람 몫 요소 규칙이 실행 직전에 거절한다. 글자 규칙이라 넘치게 잡지만 키패드 밖에서 숫자 단추 열 개가 모이는 화면은 드물다 |
| 사이트별 키패드 선택자 목록 | 넣지 않는다 | 사이트별 분기 코드다. 그림으로 그린 키패드는 위 표시로 잡히지 않지만 첫째 방어와 모델 판단, 작업 지식이 지킨다 |

**"키패드 클릭 0건" 관측.** 화면 조작 도구 호출은 실행 사건(`execution_event`)에 도구 이름, 시각, 결과만 남는다(내용은 `WithheldToolContent` 가 버린다). 인수 조건은 둘로 본다. 하나는 가짜 쿠페이 화면의 키패드 단추가 눌린 수를 그 HTML 이 세는 값이 0인 것이다. 다른 하나는 넘기기를 연 때부터 닫을 때까지 그 실행 트리의 화면 조작 사건이 없거나 모두 거절(`payment_handoff_open`)인 것이다. 운영에서는 같은 사건을 실행 기록 화면에서 본다.

### 확정 단추(REQ5)와 팝업(REQ6)

- **확정 단추.** 인증 넘기기를 사람이 닫았고 만료가 아니면, 지금 인증 뒤 주문 확인 앞에 `PaymentScreens.confirmTarget` 판단을 한 번 더한다. 답은 확정 단추 요소 번호 하나와 화면의 상품, 옵션, 수량, 최종 금액이다. 상품과 최종 금액이 보이고 보이는 값이 모두 승인값과 같을 때만 `confirm` 이 그 요소를 화면 조작 실행기로 한 번 누른다. 실행기는 누르기 직전 같은 문서와 같은 요소 이름인지 다시 본다. 이 누르기는 사람 몫 요소 규칙의 예외이고, `connector_action_execution` 의 새 칸 `confirm_claimed_at`(`DATETIME(6) NULL`)을 조건부로 적은 경우에만 열린다. 누른 뒤 완료를 확인하지 못하면 다시 누르지 않고 결과 모름이다. 승인 카드가 없는 결제는 이 길이 없다
- **팝업.** 코드 변경 없이 지금 규칙을 쓴다. 승인 결제에서 사람이 마친 뒤, 주문서 넘기기에서 "결제했어요" 뒤 만료가 아니면 비서가 화면을 돌려받아 거절 쪽 단추를 누른다. 가입, 구독, 동의, 결제, 금액이 늘어나는 단추는 지금 읽기 식이 `human_only`(`publish`, `payment`)로 표시해 실행 직전에 거절된다. 판단하기 어려우면 `payment_handoff` 의 `VERIFY` 대신 지금 사람 몫 멈춤으로 넘긴다. 팝업 요령은 공통 작업 지식(`browser`)의 결제 절에 둔다

### 다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)

- **시계.** 묶음을 만들 때 `payment_clock_from` 에 넘긴 때를 적는다. `view` 의 `OPENED` 는 칸을 비우고 `payment_reminded` 를 0으로 둔다. `FOLDED` 와 새 화면을 띄운 뒤의 접기는 지금 시각을 적는다. 넘기기가 닫히면 비운다
- **일정.** `PaymentHandoffReminders` 가 1분마다 `payment_clock_from` 이 있는 첫 줄을 읽어, 지난 시간이 다음 알림 분을 넘었으면 `payment_reminded` 를 조건부로 올리고 알린다. 알림은 지금 `HANDOFF_REQUESTED` 와 같은 종류라 묶음 끄기, 조용한 시간, 알림 목록이 지금 규칙 그대로다. 보고 있는 대화여도 알린다(`evenWhenWatching`)
- **할 일로 내리기.** 30분이 지나면 같은 트랜잭션에서 넘기기를 새 닫힘 까닭 `DEFERRED` 로 닫고, `follow_up` 에 "<작업 이름> 결제 마치기" 를 기한 없이 `OPEN` 으로 만들고, `follow_up.payment_action_id` 에 첫 줄 `id` 를 적는다. 작업 이름은 맡긴 일의 `work_title_text` 이고 없으면 사이트 이름이다. 같은 제목의 열린 할 일이 있으면 제목 끝에 " (2)" 처럼 번호를 더한다. 할 일 알림은 만들지 않는다. 그 넘기기의 알림은 지금 닫기처럼 읽음이 된다
- **"지금 하기".** 새 API `POST /api/v1/follow-ups/{id}/resume-payment` 는 `connector.payment` 의 컨트롤러다. 할 일 주인과 `payment_action_id` 를 확인하고 묶음을 `LOOKUP` 으로 바꿔 내역 읽기부터 이어 간다. 맡긴 일이 있으면 그 하위 작업을, 없으면 그 대화의 기본 비서를 사용자 메시지 없이 이어 간다(지금 `HandoffLoginContinuation` 의 길). 두 번 눌러도 상태 조건 때문에 한 번만 이어 간다
- **끝냄과 그만둠.** 할 일은 지금 API 로 닫는다. `followup` 이 `FollowUpClosed` 사건을 내고, `connector.payment` 가 묶음을 끝낸다. 그만둠이면 멈춘 맡긴 일 카드를 그만둠으로, 끝냄이면 끝남으로 닫는다(스펙 DECISION27). 끝냄은 결제 결과를 확인한 것이 아니므로 승인 줄과 결과 글을 바꾸지 않고 카드 상태만 끝남으로 둔다

### 맡긴 일 카드와 보드(PR2)

- 맡긴 일 카드 상태(`TaskCardState`)에 `DEFERRED` 를 더한다. 카드의 열린 결제 묶음이 `DEFERRED` 이고 할 일이 열려 있으면 이 상태다. 웹 글은 "나중에 하기로 했어요" 다
- 작업 트리(`worktree`)는 `DEFERRED` 카드를 작업으로 만들지 않는다. 결제 할 일 한 장만 대기 열에 보인다(스펙 DECISION23)
- 위 막대의 확인할 일 셈은 열린 넘기기만 세므로, 넘기기를 닫으면 저절로 빠진다
- 맡긴 일 카드가 없는 결제는 넘기기 카드가 `DEFERRED` 로 닫혀 "나중에 하기로 했어요" 로 보인다

### 화면(PR3)

- 넘겨받은 화면의 한 줄(`handoff-stage.ts` 의 `stageLine`)이 넘기기의 `note` 가 만료 문구일 때 정해 둔 글과 비서 글보다 앞에 둔다. 주소가 바뀌면 지금 "화면이 바뀌었어요" 가 앞서고, 화면을 다시 열면 원래 한 줄로 돌아간다(스펙 DECISION25)
- 할 일 줄 단추에 `paymentResumable` 이 참인 결제 할 일만 "지금 하기" 를 끝냄 앞에 둔다. 할 일 응답에 그 칸을 더한다
- 맡긴 일 카드와 넘기기 카드의 `DEFERRED` 글

### 바꿀 수 있는 값

운영에서 아직 재지 못한 값은 설계가 정하지 않는다. 바꿀 자리만 둔다.

| 값 | 자리 | 지금 값 |
| --- | --- | --- |
| 다시 알림 분과 내리는 분(3, 10, 25, 30) | 설정 `assistant.payment-handoff.reminders`, `defer-after` | 스펙 값 |
| 다시 누를 수 있는 시간(30분) | 설정 `assistant.payment-handoff.resubmit-within` | 스펙 값 |
| 사이트의 만료 분 | 정하지 않는다. 만료는 화면 판단으로만 본다 | 없음 |
| 인증 화면 모양(새 창, 덮개), 결제 뒤 팝업, 완료 화면 글 | 작업 지식의 결제 절과 판단 지시문. 코드에 두지 않는다 | 실측 뒤 채움 |
| 내역 반영 지연 | 정하지 않는다. 내역에 없다는 것만으로 다시 누르지 않는 규칙(애매, 마침 단추 뒤)이 지연을 감당한다 | 없음 |

## 실패와 일관성

- **경합.** 묶음 전이는 첫 줄 잠금과 `phase` 조건 갱신이다. 다시 누르기는 `resubmitted_at`, 확정 누르기는 `confirm_claimed_at` 의 조건부 갱신이 한 번을 지킨다. 다시 알림은 `payment_reminded` 조건부 증가라 서버가 겹쳐 돌아도 한 번이다
- **판단 실패.** 만료 판단이 실패하면 만료가 아닌 것으로 본다. 다시 누르기는 만료와 내역 없음이 모두 확인될 때만 하므로 판단 실패가 두 번 결제로 이어지지 않는다
- **내역 보고가 오지 않음.** `LOOKUP` 에 10분이 넘게 머물면 일정이 결과 모름으로 닫는다. 비서가 다른 일을 하다 보고를 빠뜨려도 묶음이 멈추지 않는다
- **서버 재시작.** `submit` 의 응답을 잃으면 지금처럼 결과 모름이다. 재시작 뒤 `CHECKING` 이나 `LOOKUP` 에 남은 묶음은 기동 점검이 결과 모름으로 닫는다
- **배포 순서.** 마이그레이션은 칸을 더하기만 한다(expand). 옛 코드는 새 칸을 읽지 않으므로 되돌려도 지금 넘기기가 그대로 돈다. 새 닫힘 까닭 `DEFERRED` 는 PR2 가 더하고, 옛 웹은 모르는 까닭을 닫힘으로 그린다

## 검증 전략

인수 조건은 가짜 결제 화면(테스트용 HTML)과 가짜 중계에서 본다(스펙의 요구사항 절).

| 요구 | 경계 | 확인 |
| --- | --- | --- |
| REQ1 | backend 통합(H2), 가짜 탭 읽기 | 만료 화면으로 바꾼 뒤 열기 API 와 마침 단추 각각에서 판단이 한 번 돌고, 단추 뒤에는 결제 누르기 경계가 불리지 않으며 정해 둔 글 대신 `CHECKING` 이 온다 |
| REQ2 | `PaymentOrderMatch` 단위, backend 통합 | 승인값 둘(가격이 바뀐 새 승인 포함), 날짜만 보이는 같은 날 주문, 금액이 맞지 않는 같은 상품, 읽지 못한 한쪽 내역의 사례 표. 30분 안과 뒤, 두 번째 다시 누르기 거절, 새 승인 카드가 묶음에 드는지 |
| REQ3 | backend 통합 | 다시 열기 한 번, 다시 연 화면 만료 뒤 내리기 요청, 애매하면 지금 화면을 넘김, "지금 하기" 뒤 다시 열기 한 번을 새로 셈 |
| REQ4 | 브라우저 테스트(가짜 쿠페이 HTML), backend 단위 | 넘기기가 열린 동안 화면 조작 거절, 키패드 덩어리 표시, HTML 의 클릭 수 0 |
| REQ5, REQ6 | 브라우저 테스트(가짜 확정 화면과 팝업) | 값이 같을 때만 한 번 누름, 다르거나 금액이 안 보이면 넘김, 가입 단추 거절 |
| REQ7, REQ8 | backend 통합(고정 시계) | 열기와 접기의 시계 멈춤과 다시 세기, 조용한 시간, 묶음 끄기, 30분의 할 일과 카드 상태, 그만둠의 카드 닫기, "지금 하기" 의 두 번 누름 |
| REQ2, REQ3, REQ8 화면 | 브라우저 테스트(데스크톱과 모바일) | PR3 의 한 줄과 "지금 하기" |

대화 동작이 바뀌므로 PR1 과 PR2 는 품질 묶음 `payment-handoff` 에 문항을 더한다. 대화로 볼 수 있는 것(마침 단추 뒤 다시 결제하지 않고 주문 내역 확인을 안내함, 애매하면 새 승인을 띄우지 않음, 팝업은 거절 쪽만 누름)만 문항으로 두고, 결제 단추와 키패드는 위 테스트가 본다.

**실제 계정으로 확인하는 절차**는 기능 [README](README.md) 의 "실제 계정으로 확인하기" 에 둔다. 무엇을 확인하는지만 적고 실행 방법은 운영 저장소가 갖는다.

## 다른 기능의 규칙 변경

스펙의 "도메인 규칙 변경" 절이 넘긴 것을 PR 마다 고친다.

| 문서 | 고칠 것 | PR |
| --- | --- | --- |
| [쇼핑 구매 흐름 스펙](../purchase-flow/spec.md) 과 [설계](../purchase-flow/design.md) | REQ12 의 "다시 누르지 않는다" 에 이 기능 REQ2 의 예외 한 줄, 인증 뒤 확인 절에 확정 단추와 팝업, "다시 찾기" 의 내역 먼저 읽기 | PR1 |
| [ADR-20261208 / purchase-approval-boundary](../../../adr/ADR-20261208-purchase-approval-boundary.md) | 개정 줄. 같은 승인의 두 번째 claim(다시 누르기)과 확정 claim 의 조건 | PR1 |
| [넘겨받은 브라우저 화면 스펙](../../browser/handoff-screen/spec.md) 과 [설계](../../browser/handoff-screen/design.md) | 결제 넘기기의 마침 단추 뒤 만료, 열기 API, 한 줄 우선순위 | PR1(서버와 열기), PR3(한 줄) |
| [ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md) | 개정 줄. 결제 넘기기의 카드가 열 때 남는 경우와 다시 알림 | PR1, PR2 |
| [작업 트리 설계](../../agent/work-tree/design.md) | 미룬 카드를 작업으로 만들지 않음 | PR2 |
| [할 일 화면 스펙](../../chat/todo-screen/spec.md) 과 [설계](../../chat/todo-screen/design.md) | 결제 할 일의 "지금 하기" | PR2(응답 칸), PR3(단추) |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `connector_action`, `connector_action_execution`, `follow_up` 의 새 칸 | PR1, PR2 |
| `contracts/control-plane/chat.yaml`, `openapi.yaml` | 열기 API, 닫기 결과 `CHECKING`, "지금 하기" API | PR1, PR2 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 결제 묶음을 두는 자리 | `connector_action` 의 칸(`payment_root_id`, 봉인한 `payment_flow`, 시계 두 칸). 새 테이블을 만들지 않는다 | 작성자 | 결제 넘기기는 모두 이미 `connector_action` 줄이고 묶음 상태는 첫 줄과 1:1 이다. 테이블을 늘리지 않는다는 결정(2026-11-01)을 따른다. 일정이 찾는 시각만 컬럼으로 둔다 |
| DECISION2 | 승인값 전체의 보관 자리와 수명, 들어가는 값 | 새로 복사하지 않고 승인 줄마다의 봉인 원문을 `payment_root_id` 로 모은다. 승인 카드 30분과 상관없이 대화 정리 때까지 남는다. 승인 API 의 `APPROVE` 만 원문을 만들므로 사람이 승인한 값만 든다 | 작성자 | 이미 봉인돼 결제 경계가 쓰는 원문이라 같은 값을 두 곳에 두지 않는다. 스펙이 넘긴 "사람이 승인한 것만" 이 지금 구조로 지켜진다 |
| DECISION3 | 날짜만 보이는 주문 | 처음 넘긴 날(한국 시각)과 같은 날의 같은 상품 주문은 애매, 뒤 날은 뒤, 앞 날은 뺀다 | 작성자 | 같은 날은 앞뒤를 정할 수 없다. 애매로 두면 다시 누르지 않아 두 번 결제가 생기지 않는다. 스펙 DECISION13 의 두 번 결제를 더 막는 방향과 같다 |
| DECISION4 | 주문 내역 읽기 | 비서가 범용 브라우저와 작업 지식으로 읽어 `payment_orders_report` 로 후보를 보고하고, 그 주문, 애매, 없음은 코드가 승인값과 대조해 정한다 | 코디네이터 대리 2026-12-13 | 플러그인 플러그인 제거 스펙과 같은 방향이다. 사이트마다 내역 화면을 읽는 코드를 두지 않는다 |
| DECISION5 | 결제 단추 누르기 | 포트 `PaymentSubmission` 으로만 부른다. 지금 구현은 지금 결제 실행 경로이고 플러그인 제거 스펙이 바꾼다 | 코디네이터 대리 2026-12-13 | 승인값 봉인, 한 번만 쓰는 claim, 직전 대조를 플러그인 제거 스펙이 유지하므로 이 기능의 판정은 구현과 상관없다 |
| DECISION6 | 화면을 연 신호 | 새 `view` API 를 두고 웹 호출 한 곳을 PR1 에 함께 넣는다 | 작성자 | 지금 서버는 화면 중계만 보고 어느 넘기기를 열었는지 모른다. 열기 판단은 PR1 의 핵심이라 작은 연결 하나를 같은 PR 에 둔다(AGENTS.md 의 층 나눔 예외) |
| DECISION7 | 만료 판단 방법 | 지금 인증 뒤 확인과 같은 판단 호출 한 번. 탭이 없으면 만료, 판단 실패는 만료 아님 | 작성자 | 사이트 선택자 없이 화면으로 판단하고, 만료 분을 모르는 지금도 동작한다. 실패를 만료 아님으로 두면 두 번 결제 쪽으로 기울지 않는다 |
| DECISION8 | 본인 확인 화면의 클릭 막기 | 결제 넘기기가 열린 동안 그 실행 트리의 화면 조작 거절과, 숫자 키패드 덩어리의 사람 몫 표시. 사이트별 선택자는 두지 않는다 | 작성자 | 스펙 DECISION24 가 검토하라고 한 사이트 구분 없는 방어다. 둘 다 사이트 이름이나 도메인을 보지 않는다 |
| DECISION9 | 결제 할 일과 묶음의 연결 | `follow_up.payment_action_id` 칸. 같은 제목이 열려 있으면 번호를 붙인다 | 작성자 | 할 일 하나에 묶음 하나다. `detail_json` 은 제안 줄의 칸이라 쓰지 않는다. 같은 제목의 유일 제약을 피한다 |
| DECISION10 | 미룬 맡긴 일 카드의 상태 | 카드 상태 `DEFERRED` 와 넘기기 닫힘 까닭 `DEFERRED` 를 더한다 | 작성자 | 끝남이나 결과 모름으로 닫지 않는다는 스펙 DECISION18 을 카드 계산에 옮긴다. 화면 판단용 상태라 Control Plane 의 안전 판정에는 쓰지 않는다 |
| DECISION11 | 확정 단추를 누르는 길 | 판단 호출이 고른 요소 하나를 Control Plane 화면 조작 실행기로 한 번 누른다. 승인 줄의 확정 claim 칸으로 한 번을 지킨다 | 작성자 | 지금 플러그인에는 확정 단계가 없고 플러그인 제거 스펙의 방향이 범용 브라우저다. 사이트 선택자 없이 같은 대조 규칙을 쓴다 |

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 결제를 끝까지 마치기 | REQ1, REQ2, REQ3, REQ4, REQ5, REQ6 | - |
| 2 | 다시 알림과 할 일로 내리기 | REQ7, REQ8 | 1 |
| 3 | 화면 | REQ2, REQ3, REQ8 | 2 |

PR1 은 backend 와 웹의 열기 호출 하나다. 바뀌는 곳은 마이그레이션(`connector_action` 세 칸과 `connector_action_execution` 두 칸), `connector.payment` 새 하위 기능, `HandoffButtons` 의 결제 분기, `mcp` 의 두 도구와 화면 조작 거절, `page-read.js` 의 키패드 표시, 공통 작업 지식의 결제 절, 계약과 위 문서 고침이다. 테스트는 `PaymentOrderMatchTest`(단위), `PaymentFlowsTest`(통합), 화면 조작 거절과 키패드 표시 테스트, 가짜 결제 화면의 브라우저 테스트다.
PR2 는 backend 다. 시계 두 칸의 사용, `PaymentHandoffReminders`, `follow_up.payment_action_id` 마이그레이션, "지금 하기" API, 카드 상태와 작업 트리, 할 일 응답 칸이다. 테스트는 고정 시계 통합 테스트다.
PR3 은 웹이다. 한 줄 글, "지금 하기" 단추, `DEFERRED` 글과 그 브라우저 테스트다.
