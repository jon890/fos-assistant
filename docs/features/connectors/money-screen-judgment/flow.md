# 결제 화면 흐름

비서가 화면의 단추를 누르려 할 때부터 돈이 나가거나 다음 화면으로 넘어갈 때까지의 흐름이다.

대조: 2026-12-25 (main 139c2291)

요구와 결정은 [스펙](spec.md)이 갖는다. 앞 그림이 지금 동작이고, 뒤의 그림은 [스펙의 PR 나눔](spec.md#pr-나눔) 가운데 **2-1 과 3번을 구현했고, 1번의 금액 인상 대조와 4번의 필수 약관 동의도 들어갔다.** 1번에는 포인트 대조와 `humanConfirms` 삭제가 남았다.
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
  person{비밀번호, 인증번호, 앱 승인이 필요한 화면인가}:::llm
  names{결제나 송금으로 보이는 이름과 화면인가}:::rule
  blocked[화면의 조작을 모두 거절한다]:::cp
  give[탭을 사람에게 넘긴다]:::web
  self{사람이 직접 결제하거나 송금한다}:::human
  entrusted{마지막 선택으로 맡긴 주문의 결제인가}:::rule
  press[비서가 고른 단추를 누른다]:::hermes
  raise{주문 합계나 청구액이 승인보다 올랐는가}:::rule
  ask{사람이 오른 금액을 확인한다}:::human
  pay[비서가 결제 단추를 누른다]:::hermes
  stop[결제하지 않는다]:::web

  want -- "{단추 번호, 목적}" --> person
  person -- "사람이 할 화면 {종류, 안내}" --> give
  person -- "비서가 이어 갈 화면" --> entrusted
  entrusted -- 예 --> raise
  entrusted -- 아니오 --> names
  names -- 예 --> blocked
  names -- 아니오 --> press
  blocked --> give --> self
  raise -- "{주문 합계, 청구액}, 1원이라도 오름" --> ask
  raise -- "같거나 내림" --> pay
  ask -- 확인 --> pay
  ask -- 거절 --> stop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  linkStyle 5 stroke:#dc2626,stroke-width:3px
```

| 단계 | 맡는 층 | 지금 코드 |
| --- | --- | --- |
| 사람이 할 화면인지 판단 | 비서 | 화면을 읽고 정한다. 결제를 누른 뒤면 `browser_handoff` 의 `type payment`, `stage VERIFY` 로, 그 밖의 본인 인증이면 `type identity` 로 넘긴다. 비밀번호와 인증번호 칸에 글자를 넣는 것은 `browser/service/page/page-secret.ts` 가 고른 칸이라 서버가 거절한다 |
| 결제와 송금 화면 찾기 | 브라우저 서비스 | `browser/service/page/page-payment.ts` 의 `submitLike`, `paymentRule`, `browser/service/page/page-heading.ts` 의 `confirmsTransfer`. 결과는 `payment_screen` 이다. 맡긴 구매의 탭에서는 결제 이름 규칙은 빼고 송금 이름 규칙은 그대로 본다 |
| 조작 거절과 넘기기 | Control Plane | `McpBrowserTabTools.actPage`, `McpBrowserClicks.click` |
| 금액 대조 | Control Plane | `LastChoice.compare`. 주문 합계와 청구액만 보고 포인트는 보지 않는다. 하나라도 오르면 사람에게 묻는다 |

## 바꿀 흐름

### 단추를 누르기 전의 판단

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  look[비서가 지금 화면을 읽는다]:::hermes
  remit{송금을 확정하는 화면인가}:::rule
  person{비밀번호, 인증번호, 앱 승인이 필요한 화면인가}:::llm
  bought{승인한 구매의 탭인가}:::rule
  buy{구매를 시작하는 단추인가}:::llm
  order{빠른 모델도 누르는 순간 주문되지 않는다고 보는가}:::llm
  commit{이 누르기로 결제가 확정되는가}:::llm
  money{돈과 관계있는 화면인가}:::llm
  want{누르면 돈이 나가는가}:::llm
  second{빠른 모델도 돈이 나가지 않는다고 보는가}:::llm
  press[비서가 고른 단추를 누른다]:::hermes
  back[누르지 않고 까닭을 비서에게 돌려준다]:::future
  again{같은 단추가 두 번째로 막혔는가}:::rule
  kind{무엇에 쓰는 돈인가}:::llm
  compare{승인한 금액과 포인트 그대로인가}:::rule
  ask{사람이 바뀐 금액과 포인트를 확인한다}:::human
  pay[비서가 결제 단추를 한 번 누른다]:::hermes
  give[그 탭을 사람에게 넘긴다]:::web
  choose[마지막 선택 카드로 승인을 받는다]:::web
  stop[결제하지 않는다]:::web

  look --> remit
  remit -- 예 --> give
  remit -- 아니오 --> person
  person -- "사람이 할 화면 {종류, 안내}" --> give
  person -- "비서가 이어 갈 화면" --> bought
  bought -- 예 --> commit
  bought -- 아니오 --> buy
  buy -- "{구매 단추, 누르면 생길 일}" --> order
  buy -- "{구매 단추 아님}" --> money
  order -- "{주문되지 않음}" --> press
  order -- "{주문될 수 있음 또는 모름, 까닭}" --> choose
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
  kind -- "{송금}" --> give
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
  linkStyle 1 stroke:#dc2626,stroke-width:3px
```

서버 규칙은 송금을 확정하는 화면인지, 승인한 구매의 탭인지, 승인한 값과 제출할 값의 대조, 같은 단추가 막힌 횟수만 남는다. 화면을 보고 막는 서버 규칙은 지금 있는 송금 화면 잠금뿐이다. 이 그림은 [PR 나눔](spec.md#pr-나눔)의 5번까지 끝난 모습이다.

빠른 모델은 비서가 돈과 관계있다고 본 화면과, 승인 전에 누르려는 구매 단추에서만 다시 본다. 그래서 비서가 화면을 잘못 보면 다시 보기도 빠진다. 승인한 구매의 탭에서는 화면을 어떻게 봤든 결제를 확정하는 누르기인지 먼저 적으므로, 이 확인은 줄지 않는다.

승인 전 주문서에서 결제수단만 바꿔 보는 누르기는 "결제 아님" 이다. 빠른 모델도 그렇게 보면 누르고 카드별 할인을 읽는다. 결제 단추는 마지막 선택 카드로 승인을 받기 전에는 누르지 않는다.

송금은 지금과 같다. 비서는 송금 단추를 누르지 않고 탭을 넘기며, 사람이 직접 누른다. 서버가 송금 화면으로 알아보지 못했어도 비서가 송금이라고 판단하면 넘긴다.

| 단계 | 맡는 층 | 요구 |
| --- | --- | --- |
| 승인 전의 구매 단추 판단과 다시 보기 | 비서, Control Plane 이 부르는 빠른 모델 | [REQ18](spec.md#요구사항과-인수-조건) |
| 돈과 관계있는 화면인지, 돈이 나가는지 판단과 다시 보기 | 비서, Control Plane 이 부르는 빠른 모델 | [REQ5, REQ6](spec.md#요구사항과-인수-조건) |
| 사람이 할 화면 판단 | 비서 | [REQ7](spec.md#요구사항과-인수-조건) |
| 송금 화면 넘기기 | 브라우저 서비스, 비서, 화면 | [REQ5, REQ10](spec.md#요구사항과-인수-조건) |
| 금액과 포인트 대조 | Control Plane, 화면 | [REQ8](spec.md#요구사항과-인수-조건) |
| 약관 동의와 쿠폰을 받는 소식 받기 | 비서 | [REQ9, REQ12](spec.md#요구사항과-인수-조건) |
| 승인 전에 결제수단 바꿔 보기 | 비서 | [REQ13](spec.md#요구사항과-인수-조건) |

### 승인 전의 구매 단추

승인한 구매가 없는데 비서가 상품 화면이나 장바구니에서 "구매하기" 를 누르려는 때다. 위 그림의 "구매를 시작하는 단추인가" 부터를 자세히 그렸다. 이 흐름은 사용자가 보고 승인했고(2026-12-25), 모르는 단추를 다시 읽지 않고 바로 카드로 묻는 것은 2026-12-28 에 정했다.

지금은 이렇다. 결제나 송금 화면으로 잠기지 않은 상품 화면에서는 모델의 판단만 막는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  see[비서가 상품 화면을 읽는다]:::hermes
  judge{누르면 돈이 나가는 단추인가}:::llm
  press[비서가 구매 단추를 누른다]:::hermes
  sheet[주문서가 열린다]:::web
  give[탭을 사람에게 넘긴다]:::web

  see --> judge
  judge -- "{누를 단추}" --> press --> sheet
  judge -- "{넘길 단추, 까닭}" --> give

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef llm fill:#ffedd5,stroke:#c2410c
```

앞으로는 이렇다. 한 모델이 잘못 봐도 다른 모델이 한 번 더 본다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  see[비서가 상품 화면을 읽는다]:::hermes
  button{구매를 시작하는 단추인가}:::llm
  approved{승인한 구매의 탭인가}:::rule
  normal[다른 누르기와 같은 판단으로 간다]:::hermes
  submit[시도를 기록하고 승인한 금액과 비교한 뒤 누른다]:::cp
  opened{서버가 읽은 화면에 주문서나 옵션 창만 열렸는가}:::llm
  orders[주문 내역을 확인한다]:::hermes
  fast{빠른 모델이 보기에 누르는 순간 주문되는가}:::llm
  same{판단하는 동안 화면이 그대로인가}:::rule
  press[비서가 구매 단추를 누른다]:::hermes
  sheet[주문서가 열린다]:::web
  moved{이 단추를 판단하는 동안 세 번째 바뀌었는가}:::rule
  hold[누르지 않고 까닭과 다음 할 일을 비서에게 준다]:::future
  card{사람이 구매 승인 카드에서 고른다}:::human
  stop[주문하지 않는다]:::web

  see --> button
  button -- "{구매 단추 아님}" --> normal
  button -- "{구매 단추, 누르면 생길 일}" --> approved
  approved -- 예 --> submit
  approved -- 아니오 --> fast
  fast -- "{주문되지 않음}" --> same
  fast -- "{주문될 수 있음, 까닭}" --> hold
  fast -- "{모름} 또는 시간 초과" --> hold
  same -- 예 --> press --> sheet
  same -- 아니오 --> moved
  moved -- "아니오, 다시 읽는다" --> see
  moved -- 예 --> hold
  hold --> card
  card -- 승인 --> submit
  card -- 그만두기 --> stop
  submit --> opened
  opened -- "{결제되지 않음}, 기록을 푼다" --> submit
  opened -- "{결제됐을 수 있음} 또는 {모름}" --> orders

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

- 구매를 맡아 결제 조건을 미리 읽는 때도 이 흐름을 거친다. 주문서만 열리는 단추면 누르고 조건을 읽는다. 바로 주문될 수 있거나 모르는 단추면 상품 화면에서 읽은 조건으로 승인 카드를 채우고, 승인받으면 누른다.
- 승인받은 뒤에는 바로 결제되는지 몰라도 시도를 기록하고 금액을 비교한 뒤 누른다. 승인한 금액보다 크면 누르지 않고 다시 묻는다.
- 누른 뒤 주문서나 옵션 창만 열렸으면 기록을 풀고 같은 승인으로 이어 간다. 이어 누를 때도 금액을 다시 비교한다.
- 조회 인원처럼 글이 계속 바뀌는 상품 화면이면 세 번째에 승인 카드로 간다. 화면을 사람에게 넘기지 않는다.
- 옵션 고르기, 장바구니 담기, 주문 내역과 배송 조회는 구매 단추가 아니라서 빠른 모델을 부르지 않는다.
- 사람이 화면을 직접 조작하는 동안에는 비서가 누르지 않는다. 사람의 누르기는 판단을 거치지 않는다.
- 조회만 부탁했으면 카드를 띄우지 않고 읽은 가격만 답한다([조회만 부탁했을 때](spec.md#조회만-부탁했을-때)).

## 멈춤, 이어 가기, 실패

- 빠른 모델이 답하지 못하거나 시간이 넘으면 "모름" 으로 본다. 누르지 않는다. 승인 전의 구매 단추는 바로 승인 카드로 간다.
- 판단하는 동안 화면이 바뀌면 답을 버리고 누르지 않는다. 같은 단추에서 세 번째면 승인 전의 구매 단추는 승인 카드로 가고, 돈과 관계있는 화면의 다른 단추는 화면을 사람에게 넘긴다.
- 누른 뒤 화면이 바뀌는 중이면 잠시 뒤 다시 읽는다. 끝까지 읽지 못하면 내역부터 본다.
- 결제 단추를 누른 뒤 응답을 잃으면 다시 누르지 않고 내역부터 본다.
