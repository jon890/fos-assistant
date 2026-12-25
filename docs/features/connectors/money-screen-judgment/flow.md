# 결제 화면 흐름

비서가 화면의 단추를 누르려 할 때부터 돈이 나가거나 다음 화면으로 넘어갈 때까지의 흐름이다.

대조: 2026-12-25 (main 139c2291)

요구와 결정은 [스펙](spec.md)이 갖는다. 앞 그림이 지금 동작이고, 뒤의 그림은 **아직 구현하지 않았다.**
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
  remit{송금을 확정하는 화면인가}:::rule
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

빠른 모델은 비서가 돈과 관계있다고 본 화면에서만 다시 본다. 그래서 비서가 화면을 잘못 보면 다시 보기도 빠진다. 승인한 구매의 탭에서는 화면을 어떻게 봤든 결제를 확정하는 누르기인지 먼저 적으므로, 이 확인은 줄지 않는다.

승인 전 주문서에서 결제수단만 바꿔 보는 누르기는 "결제 아님" 이다. 빠른 모델도 그렇게 보면 누르고 카드별 할인을 읽는다. 결제 단추는 마지막 선택 카드로 승인을 받기 전에는 누르지 않는다.

송금은 지금과 같다. 비서는 송금 단추를 누르지 않고 탭을 넘기며, 사람이 직접 누른다. 서버가 송금 화면으로 알아보지 못했어도 비서가 송금이라고 판단하면 넘긴다.

| 단계 | 맡는 층 | 요구 |
| --- | --- | --- |
| 돈과 관계있는 화면인지, 돈이 나가는지 판단과 다시 보기 | 비서, Control Plane 이 부르는 빠른 모델 | [REQ5, REQ6](spec.md#요구사항과-인수-조건) |
| 사람이 할 화면 판단 | 비서 | [REQ7](spec.md#요구사항과-인수-조건) |
| 송금 화면 넘기기 | 브라우저 서비스, 비서, 화면 | [REQ5, REQ10](spec.md#요구사항과-인수-조건) |
| 금액과 포인트 대조 | Control Plane, 화면 | [REQ8](spec.md#요구사항과-인수-조건) |
| 약관 동의와 쿠폰을 받는 소식 받기 | 비서 | [REQ9, REQ12](spec.md#요구사항과-인수-조건) |
| 승인 전에 결제수단 바꿔 보기 | 비서 | [REQ13](spec.md#요구사항과-인수-조건) |

## 멈춤, 이어 가기, 실패

- 빠른 모델이 답하지 못하거나 시간이 넘으면 "모름" 으로 본다. 누르지 않는다.
- 결제 단추를 누른 뒤 응답을 잃으면 다시 누르지 않고 내역부터 본다.
