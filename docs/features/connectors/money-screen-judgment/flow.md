# 송금과 결제 화면 흐름

비서가 화면의 단추를 누르려 할 때부터 돈이 나가거나 다음 화면으로 넘어갈 때까지의 흐름이다.

대조: 2026-12-25 (main 139c2291)

요구와 결정은 [스펙](spec.md)이 갖는다. 앞 그림이 지금 동작이고, 뒤의 두 그림은 **아직 구현하지 않았다.**
구매에서 상품과 결제 조건을 고르는 앞부분은 [구매 흐름](../purchase-flow/flow.md)이, 인증을 넘긴 뒤의 시간 제한과 다시 알림은 [결제 넘기기](../payment-handoff/spec.md)가 갖는다.

색은 이렇다. 마름모는 판단하는 쪽이다. 파랑 마름모는 서버 규칙, 주황 마름모는 모델, 회색 마름모는 사람이다. 네모는 맡는 층이다. 하늘색은 화면, 초록은 Control Plane, 노랑은 비서다. 점선 네모는 새로 만들 자리다. 빨간 선은 서버 규칙이 모델 판단을 덮어쓰는 자리다.

## 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  want{비서가 무엇을 누를지 고른다}:::llm
  keypad{달력이 아닌 숫자 단추가 10개 이상 모였거나 인증 안내가 보이는가}:::rule
  names{결제나 송금으로 보이는 이름과 화면인가}:::rule
  blocked[화면의 조작을 모두 거절한다]:::cp
  give[탭을 사람에게 넘긴다]:::web
  self{사람이 직접 결제하거나 송금한다}:::human
  entrusted{마지막 선택으로 맡긴 주문의 결제인가}:::rule
  press[비서가 고른 단추를 누른다]:::hermes
  raise{인증 없이 바로 결제되고 금액이 올랐다고 비서가 알렸는가}:::llm
  ask{사람이 오른 금액을 확인한다}:::human
  pay[비서가 결제 단추를 누른다]:::hermes
  stop[결제하지 않는다]:::web

  want -- "{단추 번호, 목적}" --> keypad
  keypad -- 예 --> blocked
  keypad -- 아니오 --> entrusted
  entrusted -- 예 --> raise
  entrusted -- 아니오 --> names
  names -- 예 --> blocked
  names -- 아니오 --> press
  blocked --> give --> self
  raise -- "{주문 합계, 청구액, 사람이 확정하는지 false}" --> ask
  raise -- "인증이 있거나 모름, 금액이 같거나 내림" --> pay
  ask -- 확인 --> pay
  ask -- 거절 --> stop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 1,5 stroke:#dc2626,stroke-width:3px
```

| 단계 | 맡는 층 | 지금 코드 |
| --- | --- | --- |
| 숫자 단추와 인증 안내 찾기 | 브라우저 서비스 | `browser-image/service/page-read.ts` 의 `keypad`, `authenticationSignal`. 달력과 한 줄짜리 상품 그림 목록은 뺀다. 결과는 `authentication_required` 다 |
| 결제와 송금 화면 찾기 | 브라우저 서비스 | 같은 파일의 `submitLike`, `confirmsTransfer`, `paymentRule`. 결과는 `payment_screen` 이다. 맡긴 구매의 탭에서는 결제 이름 규칙은 빼고 송금 이름 규칙은 그대로 본다 |
| 조작 거절과 넘기기 | Control Plane | `McpBrowserTabTools.actPage`, `McpBrowserClicks.click` |
| 금액 대조 | Control Plane | `LastChoice.compare`. 주문 합계와 청구액만 보고 포인트는 보지 않는다. 비서가 `humanConfirms=false` 를 보냈을 때만 사람에게 묻는다 |

## 바꿀 흐름

### 단추를 누르기 전의 판단

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  look[비서가 지금 화면을 읽는다]:::hermes
  person{비밀번호, 인증번호, 앱 승인이 필요한 화면인가}:::llm
  bought{승인한 구매의 탭인가}:::rule
  commit{이 누르기로 결제가 확정되는가}:::llm
  money{돈과 관계있는 화면인가}:::llm
  want{누르면 돈이 나가는가}:::llm
  second{빠른 모델도 돈이 나가지 않는다고 보는가}:::llm
  press[비서가 고른 단추를 누른다]:::hermes
  back[누르지 않고 까닭을 비서에게 돌려준다]:::future
  again{같은 단추가 두 번째로 막혔는가}:::rule
  kind{무엇에 쓰는 돈인가}:::llm
  transfer[송금 승인으로 간다]:::future
  compare{승인한 금액과 포인트 그대로인가}:::rule
  ask{사람이 바뀐 금액과 포인트를 확인한다}:::human
  pay[비서가 결제 단추를 한 번 누른다]:::hermes
  give[그 탭을 사람에게 넘긴다]:::web
  choose[마지막 선택 카드로 승인을 받는다]:::web
  stop[결제하지 않는다]:::web

  look --> person
  person -- "사람이 할 화면 {종류, 안내}" --> give
  person -- "비서가 이어 갈 화면" --> bought
  bought -- 예 --> commit
  bought -- 아니오 --> money
  commit -- "{확정함, 제출할 금액, 포인트}" --> compare
  commit -- "{확정하지 않음}" --> money
  money -- "{관계없음, 누르면 생길 일}" --> press
  money -- "{관계있음 또는 모름}" --> want
  want -- "{결제 아님, 누르면 생길 일}" --> second
  want -- "{돈이 나감}" --> kind
  second -- "{결제 아님}" --> press
  second -- "{돈이 나갈 수 있음 또는 모름, 까닭}" --> back --> again
  again -- "아니오, 다시 읽는다" --> look
  again -- 예 --> give
  kind -- "{송금}" --> transfer
  kind -- "{승인한 구매, 제출할 금액, 포인트}" --> compare
  kind -- "{승인 전 구매}" --> choose
  kind -- "{그 밖의 결제}" --> give
  compare -- 예 --> pay
  compare -- "1원이라도 오름, 포인트가 다름" --> ask
  ask -- 확인 --> pay
  ask -- 거절 --> stop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

서버 규칙은 세 곳만 남는다. 승인한 구매의 탭인지, 승인한 값과 제출할 값의 대조, 같은 단추가 막힌 횟수다. 화면을 보고 막는 서버 규칙은 없다. 이 그림은 [PR 나눔](spec.md#pr-나눔)의 7번까지 끝난 모습이다.

빠른 모델은 비서가 돈과 관계있다고 본 화면에서만 다시 본다. 그래서 비서가 화면을 잘못 보면 다시 보기도 빠진다. 승인한 구매의 탭에서는 화면을 어떻게 봤든 결제를 확정하는 누르기인지 먼저 적으므로, 이 확인은 줄지 않는다.

승인 전 주문서에서 결제수단만 바꿔 보는 누르기는 "결제 아님" 이다. 빠른 모델도 그렇게 보면 누르고 카드별 할인을 읽는다. 결제 단추는 마지막 선택 카드로 승인을 받기 전에는 누르지 않는다.

### 송금

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사람이 대화에서 송금을 부탁한다]:::web
  who{받는 사람과 금액이 분명한가}:::llm
  answer{받는 사람이나 금액을 고른다}:::human
  start[비서가 받는 사람, 금액, 탭을 보내 송금 시작을 요청한다]:::future
  origin{사람이 연 대화에서 맡긴 일인가}:::rule
  refuse[송금을 시작하지 않고 남았다고 알린다]:::web
  prior{앞 시도를 끝낸다. 묶음에 나갔을 수 있는 시도가 있는가}:::rule
  before{이체 내역에 앞 송금이 있는가}:::llm
  first[앞 송금이 나갔다고 먼저 알린다]:::web
  anew{그래도 새로 보내는가}:::human
  warn[새 카드에 앞 송금의 시각과 두 번 나갈 수 있다는 경고를 붙인다]:::future
  early[탭을 넘기고 보냈는지 고르는 단추를 카드에 보인다]:::future
  reply{보냈는가}:::human
  still{화면도 보내기 전인가}:::llm
  absent{이체 내역에서 없는 것을 확인했는가}:::llm
  fill[비서가 송금 화면을 채우고 예금주와 수수료를 읽는다]:::hermes
  card[승인 카드에 받는 사람, 금액, 출금 계좌, 수수료를 보인다]:::future
  approve{이대로 보내는가}:::human
  same{승인한 값과 보내기 직전의 값이 같은가}:::rule
  send[비서가 보내기 단추를 한 번 누른다]:::future
  again{은행이 한 번 더 확인하는가}:::llm
  match{확인 창의 받는 사람과 금액이 승인과 같은가}:::rule
  confirm[비서가 확인 창을 한 번 누른다]:::future
  changed[앞 승인을 버리고 전후 값을 보이는 새 카드를 띄운다]:::future
  renew{바뀐 값으로 보내는가}:::human
  refill[화면을 처음부터 다시 채운다]:::hermes
  cancel[확인 창을 취소로 닫는다]:::future
  closed{창이 닫혔는가}:::llm
  gone{이체 내역에서 나가지 않은 것을 확인했는가}:::llm
  unread[무엇을 읽지 못했는지 알리고 직접 할지 묻는다]:::web
  give[그 탭을 사람에게 넘긴다]:::web
  maybe{묶음에 나갔을 수 있는 시도가 있는가}:::rule
  left{나갔을 수 있는 다른 시도가 남았는가}:::rule
  past{나갔을 수 있는 가장 이른 시도부터의 이체 내역에 이번 송금이 있는가}:::llm
  tell[새 카드 없이 결과와 확인할 방법을 알린다]:::web
  sure{보낸 것으로 닫힌 송금 묶음인가}:::rule
  late[기한이 지난 카드에 다시 시작 단추를 보인다]:::future
  auth{사람의 인증이 필요한 화면인가}:::llm
  human{비밀번호, 인증번호, 앱 승인을 한다}:::human
  history{이체 내역에 이번 송금이 있는가}:::llm
  done[보냈다고 알린다]:::web
  unknown[결과를 모른다고 알리고 확인할 곳을 안내한다]:::web
  stop[보내지 않는다]:::web

  ask --> who
  who -- "모름 {질문, 후보}" --> answer --> start
  who -- "분명함 {받는 사람, 금액}" --> start
  start -- "{받는 사람, 금액, 탭}" --> origin
  origin -- "예, 탭과 송금 묶음에 연결한다" --> prior
  prior -- 아니오 --> fill
  prior -- 예 --> before
  before -- 있음 --> first --> anew
  before -- "없거나 구별 못 함" --> warn --> fill
  anew -- "예, 새 송금 묶음으로 센다" --> left
  left -- 예 --> warn
  left -- 아니오 --> fill
  anew -- 아니오 --> stop
  origin -- 아니오 --> refuse
  fill -- "{은행, 계좌, 예금주, 금액, 출금 계좌, 수수료}" --> card --> approve
  approve -- 보내기 --> same
  approve -- 그만두기 --> stop
  approve -- 기한이 지남 --> sure
  sure -- 예 --> tell
  sure -- 아니오 --> late
  late -- "다시 시작 {같은 받는 사람, 금액}" --> maybe
  maybe -- 아니오 --> start
  maybe -- 예 --> past
  past -- "없는 것을 확인함, 탭을 다시 맡긴다" --> warn
  past -- "있거나 구별 못 함" --> tell
  same -- "다름 {앞 값, 새 값}" --> changed --> renew
  same -- 기한이 지남 --> sure
  same -- "보내기 전에 인증을 요구함" --> early --> reply
  early -- 돌려받기 전에 기한이 지남 --> sure
  reply -- 아직 안 보냈어요 --> still
  reply -- 보냈어요 --> history
  reply -- 답 없이 돌려받음 --> absent
  still -- 예 --> same
  still -- "아니오 또는 모름" --> absent
  absent -- "예, 앞 승인을 버린다" --> warn
  absent -- "있거나 구별 못 함" --> tell
  renew -- "승인, 보내기를 누르기 전" --> same
  renew -- "승인, 확인 창을 닫은 뒤" --> refill --> same
  renew -- 그만두기 --> stop
  renew -- 기한이 지남 --> sure
  same -- 같음 --> send --> again
  again -- 아니오 --> auth
  again -- "예 {받는 사람, 금액}" --> match
  match -- 같음 --> confirm --> auth
  match -- "다름 또는 읽지 못함" --> cancel --> closed
  closed -- 닫힘 --> gone
  closed -- "닫지 못함 또는 모름" --> give --> history
  gone -- "예, 창의 값을 읽었음 {경고}" --> changed
  gone -- "예, 창의 값을 읽지 못함" --> unread
  gone -- "나갔거나 모름" --> tell
  auth -- "필요 {종류, 안내}" --> human --> again
  auth -- 필요 없음 --> history
  history -- "있음 {시각, 받는 사람, 금액}" --> done
  history -- "없거나 구별 못 함" --> unknown
  unknown -- 기한이 지남 --> sure

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

송금 시작 요청은 승인보다 먼저이고, 칸을 채울 수 있게만 한다. 무엇에 묶이고 언제 풀리는지는 [스펙](spec.md#송금을-맡기는-때와-끝나는-때)이 갖는다.

그림은 주된 갈래만 보인다. 응답을 잃은 때, 확인 창이 또 뜬 때까지 모든 갈래는 [상태 표](spec.md#송금의-상태와-다음-상태)가 갖는다.

단추 이름 규칙을 없애기 전에도 이 흐름이 돌도록, 송금을 맡긴 탭에서는 "이체하기" 가 보여도 화면을 잠그지 않는다. 송금 단추만 막아 두고, 서버가 승인 기록과 값을 대조한 뒤에 누른다. 송금을 맡기지 않은 탭은 그때까지 화면 전체를 잠근다.

인증을 보내기 단추보다 먼저 요구하는 은행도 있다. 그때는 카드를 승인받은 뒤 인증 화면을 넘기고, 사람은 돌려줄 때 카드에서 "보냈어요" 나 "아직 안 보냈어요" 를 고른다. 아직 안 보냈다고 했고 화면도 보내기 전이면 값을 대조하고 누른다. 보냈다고 했거나, 답이 없거나, 답과 화면이 어긋나면 이체 내역을 먼저 확인한다. 내역에 없다는 것만으로는 앞 승인을 다시 쓰지 않고, 경고를 붙인 새 카드로 다시 승인받는다.

| 단계 | 맡는 층 | 요구 |
| --- | --- | --- |
| 돈과 관계있는 화면인지, 돈이 나가는지 판단과 다시 보기 | 비서, Control Plane 이 부르는 빠른 모델 | [REQ5, REQ6](spec.md#요구사항과-인수-조건) |
| 사람이 할 화면 판단 | 비서 | [REQ7](spec.md#요구사항과-인수-조건) |
| 송금 시작 요청과 탭 묶기 | 비서, Control Plane | [송금을 맡기는 때와 끝나는 때](spec.md#송금을-맡기는-때와-끝나는-때) |
| 송금 승인과 보내기 | 화면, Control Plane, 비서 | [REQ1~REQ4, REQ14~REQ17](spec.md#요구사항과-인수-조건) |
| 금액과 포인트 대조 | Control Plane, 화면 | [REQ8](spec.md#요구사항과-인수-조건) |
| 약관 동의와 쿠폰을 받는 소식 받기 | 비서 | [REQ9, REQ12](spec.md#요구사항과-인수-조건) |
| 승인 전에 결제수단 바꿔 보기 | 비서 | [REQ13](spec.md#요구사항과-인수-조건) |

## 멈춤, 이어 가기, 실패

- 빠른 모델이 답하지 못하거나 시간이 넘으면 "모름" 으로 본다. 누르지 않는다.
- 보내기나 결제 단추를 누른 뒤 응답을 잃으면 다시 누르지 않고 내역부터 본다.
- 승인을 기다리는 동안 은행이 로그아웃시키면 다시 로그인해 같은 값으로 채운다. 승인한 값과 같으면 다시 묻지 않는다. 로그인을 사람에게 넘겼으면 이체 내역을 먼저 보고, 내역에 없으면 화면을 채워 경고를 붙인 새 카드로 다시 승인받는다.
- 승인을 기다리는 동안 기한이 지나거나 사용자가 그만두면 보내지 않는다. 탭의 맡김도 함께 풀린다. 기한이 지난 카드에서는 "다시 시작" 으로 새 카드를 받을 수 있다. [나갔을 수 있는 시도](spec.md#송금의-상태와-다음-상태)가 있으면 그 가운데 가장 이른 때부터의 이체 내역에서 없는 것을 확인한 뒤에만 새 카드를 띄우고, 앞 송금의 시각과 두 번 나갈 수 있다는 경고를 붙인다. 새 묶음이 시작하기 전에는 몇 번을 다시 시작해도 같다.
- 받는 사람과 금액이 같은 송금은 묶음 하나로 보고 한 번에 한 시도만 진행한다. 새로 부탁하거나 다시 시작하면 앞 시도의 카드와 승인은 끝난다. 규칙은 [스펙](spec.md#송금의-상태와-다음-상태)이 갖는다.
- 보낸 것이 확실하거나 사람이 "보냈어요" 라고 답하면 묶음을 닫는다. 채우는 중이거나 승인한 시도도 멈추고 "다시 시작" 을 없앤다. 뒤 시도의 보내기를 이미 눌렀으면 스펙의 규칙 3 대로 취소하거나 두 번 나갔을 수 있다고 알린다.
- 은행의 확인 창은 같은 송금의 이어진 누르기다. 누른 뒤 결과를 모르면 다시 누르지 않고 이체 내역을 본다.
- 사람이 없는 실행에서는 송금 시작을 거절해 승인 카드를 만들지 않고, 송금이 남았다고 결과에 적는다.
