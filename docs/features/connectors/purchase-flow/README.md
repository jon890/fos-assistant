# 대화로 하는 쇼핑 구매 흐름

상태: 일부 구현

2026-12-14에 개정한 [후보와 옵션 선택, 결제 진행](spec.md#목표)은 새로 접수한 일반 대화에 적용한다. 화면은 [흐름 문서](flow.md#화면에서-그리는-것)를 따른다. 사용자가 금액과 구매 조건을 확인해 구매를 맡기면 비서가 주문서를 채우고 제출한다. 결제 인증은 사용자에게 넘기고, 주문과 결제 내역으로 결과를 확인한다. 공용 playbook 본문은 관리자 기능으로 반영한다. **아래 구현 현황과 검증은 개정 전 플러그인 기준이다.**

2026-12-23에는 후보와 마지막 카드에 [할인, 적립과 체감가](spec.md#할인-적립과-체감가)를 보이고 기억한 카드와 포인트를 미리 골라 두기로 했다. 서버가 이 값을 저장하고 카드와 포인트를 미리 고르며, 화면이 할인과 적립, 체감가와 고른 까닭을 보인다. 판매처 소식 받기 쿠폰은 화면에 보일 자리만 있고 비서가 동의하는 일은 아직 구현하지 않았다. 순서는 [설계의 PR 나눔](design.md#할인-적립과-기본-결제수단의-pr-나눔)이 갖는다.

covers: `docs/features/connectors/purchase-flow/spec.md`

사용자가 "자주 산 두유 최저가 찾아서 사 줘" 한마디로 지난 구매 찾기, 판매처 비교, 판매처 고르기, 주문 진행, 결제 넘기기까지 막힘 없이 이어 가는 기능이다.
지난 구매 찾기부터 상품 고르기 카드, 주문서까지 가는 길 찾기, 최종 구매 승인, 맡긴 일 카드 한 장으로 이어 가기까지 PR 마다 켜진 동작과 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금은 PR1(승인 뒤 주문서까지 가는 길 찾기)부터 PR7 웹(카드 한 장의 화면 쪽), PR6b 서버와 PR7b 웹(다시 찾기, 막힌 넘기기의 다시 하기, 승인 카드의 배송지)까지 머지됐다.

## 이전 승인 카드의 구현 현황

기존 최종 결제 경로는 실측이 다 끝나지 않았다.

- 최종 결제 승인 길은 늘 켜져 있다. 끄는 서버 설정은 2026-12-10 사용자 결정으로 없앴다([ADR-20261208 / purchase-approval-boundary](../../../adr/archive/ADR-20261208-purchase-approval-boundary.md), 구매 승인 경계를 모은 기록). 화면이 최종 승인 카드를 그린다고 알리지 않거나 판매처가 주문서 준비를 선언하지 않았을 때만 예전 길(PR4a)로 가서 에이전트가 주문서까지 가고, 막히면 그 탭을 결제 넘기기로 준다
- 쇼핑 플러그인의 결제 레이아웃은 2026-12-09 읽기 전용 실측으로 만들었다(쇼핑 플러그인 설계의 "주문 상품 줄과 결제 칸"). 승인 조건과 같으면 결제 단추를 한 번 누르고 결제 인증(2차 비밀번호) 화면을 사람에게 넘긴다. 읽지 못한 칸이 있으면 누르지 않고 열린 탭을 넘긴다
- 기존 승인 카드에서 포인트 고르기는 일부만 된다. 두 번 잰 계정 모두 포인트가 0 이라, 포인트 잔액이 있는 주문서는 결제 단추 전에 사람에게 넘긴다
- 카드 고르기는 2026-12-10 실측으로 열었다. 승인 카드에 등록 카드 전부가 보이고 주문서가 미리 고른 카드가 기본값이다. 다른 카드를 고르면 결제 직전에 그 카드로 바꾸고 다시 확인한다. 바꾼 뒤의 화면은 아직 재지 못했다
- 결제 단추를 누른 뒤의 화면은 재지 못했다. 누른 뒤에는 늘 결제 인증으로 넘긴다. 사람이 인증을 마치고 넘기기를 닫으면 돌려받은 탭 화면을 판단 한 번으로 보고, 완료로 읽히지 않으면 결제 내역을 한 번 읽어 주문 완료를 확인한다(설계의 "인증 뒤 주문 확인"). 둘 다 아니면 결과를 모르는 것으로 두고 다시 결제하지 않는다

남은 일은 이렇다. 코디네이터가 보드 단계로 이어 간다.

1. 사람 계정으로 싼 상품의 결제와 인증을 한 번 왕복한다. 미리 골라진 것과 다른 카드로 바꾼 뒤의 화면, 결제 단추를 누른 뒤의 화면, 인증 뒤 주문 확인(화면 판단, 결제 내역)이 실제로 완료를 잡는지 본다
2. 포인트 잔액이 있는 계정이 생기면 그 주문서를 읽기 전용으로 실측해 포인트 고르기를 연다

지난 구매 찾기, 판매처 비교, 상품 고르기 카드, 주문서까지 가는 길 찾기, 결제 넘기기, 맡긴 일 카드 한 장은 운영에서 돈다.

## 검증

이 절은 전용 플러그인을 제거하기 전인 2026-12-10에 main(`52b61cb2ca`)에서 확인한 기록이다. 표의 플러그인 소스, 테스트와 판정은 당시 버전을 가리킨다. 현재 기본 비서의 브라우저 쇼핑과 확인 항목은 [기본 비서가 맡는 쇼핑 주문](../shopping-order-by-model/README.md)에 있다.
실패로 판정한 줄은 없다. 운영 브라우저, 사람 계정, 실제 주문서, 운영 평가는 쓰지 않았다.

판정은 세 가지다.

- 통과: 코드와 테스트가 스펙의 인수 조건을 보인다
- 미구현(남은 일): 운영에서 아직 닿지 않는 갈래다. 실패로 세지 않고, 막혀 있는지만 본다
- 실패: 스펙과 다르게 동작한다

### 결제 경계

| 확인할 것 | 판정 | 근거 |
| --- | --- | --- |
| 결제 단추를 누르는 곳이 한 곳이고 직전 대조를 거친다 | 통과 | 누르기는 `connectors/naver-shopping/src/payment-click.ts:31` 하나뿐이다. `submitApprovedPayment`(`src/purchase-payment.ts:110`)가 같은 탭, 문서, 단추, 상품, 옵션, 수량, 주문 금액, 포인트, 카드를 대조하고(117, 153), 일치할 때만 claim 을 한 번 소비한 뒤(160) 누른다. 누르는 식도 브라우저 안에서 같은 값을 다시 비교한다. `checkout-guard.test.ts` 가 결제 레이아웃 파일 밖에 결제 단추 선택자가 없음을 본다. `purchase-payment.test.ts` "다른 탭, 문서, 단추, 카드, 상품, 옵션은 같은 금액이어도 멈춘다", `payment-layout.test.ts` "claim 뒤 누르기 직전에 금액이 바뀌면 결제 단추 식이 누르지 않는다" |
| 설정 `final-purchase-enabled` 가 꺼진 지금 운영 길이 결제 단추를 누르지 않는다 | 통과(설정을 없애기 전 판정) | 2026-12-10 사용자 결정으로 이 설정을 없애 최종 승인 길이 늘 켜졌다. 아래는 그 전 main(`52b61cb2ca`)의 근거다. 기본값이 꺼짐이다(`application.yml:264`, `ConnectorFinancialProperties`). 결제 승인 줄은 `FinalPurchaseGate.requireAvailable` 이 막고(`PurchasePaymentExecutions.java:95`, `ConnectorExecutionCurrent.java:127`), 새 화면이 요청해도 최종 승인 카드는 열리지 않는다(`ProductOffers.java:122`). 꺼진 동안은 주문서 채우기와 결제 넘기기로 끝난다. `ProductOffersTest` "설정을 켜지 않으면 새 화면이 요청해도 최종 승인 카드와 결제 실행이 열리지 않는다", `CheckoutApprovalTest` "주문서의 최종 금액이 예상 합계와 같으면 SUCCEEDED 와 결제 넘기기를 적고 …" |
| 읽지 못한 칸, 필수 동의, 청구액 확인 실패는 사람에게 넘긴다 | 통과 | 읽지 못하면 레이아웃이 `null` 을 내고 넘긴다(`src/payment-layout.ts:64`는 대화상자나 비밀번호 칸이 보이면 `null`). 필수 동의는 `sameOrder` 가 거절한다(`purchase-payment.ts:105`). 카드나 포인트를 확인하지 못하면 `HANDOFF`(139), 증거를 만들지 못하면 넘긴다(152). `payment-layout.test.ts` "주문서의 칸을 읽지 못하면 …", "첫 확인 뒤 필수 동의 칸이 생기면 …", `purchase-payment.test.ts` "결제 수단을 바꾸다가 실패하면 …" |
| 사람이 없는 실행에서 구매 도구가 거절된다 | 통과 | 구매 도구 `prepare_checkout`, `prepare_purchase`, `execute_payment`, `fill_checkout` 이 모두 `attended_only` 이고(`connectors/naver-shopping/assistant.json`), 판정이 거절한다(`ToolPolicyDecision.java:134`). `execute_payment` 와 준비 도구는 `control_plane_only` 라 모델이 직접 부르지 못한다. `ProductOffersTest` "사람이 없는 실행이 카드 도구를 부르면 ATTENDED_ONLY 거절 줄만 남고 …", `purchase-payment.test.ts` "최종 승인 권한 없이 직접 결제 도구를 부르면 브라우저 전에 막는다" |
| 결제 비밀번호를 비서가 넣지 않는다 | 통과 | 플러그인에 비밀번호 칸을 채우는 코드가 없고(`src/classify.ts:5`), 범용 화면 조작이 비밀번호 칸 넣기를 거절한다(`McpBrowserActPlanTest` "비밀번호 칸 넣기, 마지막이 아닌 사람 몫 단추, … 거절한다"). 주문서 준비는 결제 단추와 주문서의 범용 변경을 막는다(`BrowserPurchaseGrantTest` "새 주문서 준비는 결제 단추와 주문서의 범용 변경을 막고 …"). 누른 뒤 인증 화면은 사람에게 넘기고(`PurchasePaymentOutcome.java:33`) 인증 화면은 결제 완료로 표시하지 않는다 |

### 요구사항

| 요구 | 판정 | 근거 |
| --- | --- | --- |
| REQ1 지난 구매에서 찾기 | 통과 | 쇼핑 스킬과 작업 지식 절차. 품질 묶음 `past-purchase-first`. 플러그인 `purchases.test.ts` |
| REQ2 판매처별 가격 비교 | 통과 | 플러그인이 판매처, 가격, 배송비, 바로 사기, 배송 표시, 주소를 읽고 읽지 못한 칸은 지어내지 않는다(`src/parse-product.ts`, `parse.test.ts`). 품질 묶음 `seller-compare-summary` |
| REQ3 상품 고르기 카드 | 통과 | `ProductOfferControllerTest`, `product-offer-card.spec.ts`(데스크톱과 모바일). 화면의 서비스 이름 코드는 로그인 카드의 아이콘 표(`web/src/lib/service-marks.ts`)뿐이고 구매 카드는 쓰지 않는다 |
| REQ4 승인 뒤 주문서까지 | 통과 | `CheckoutApprovalTest`(승인 전에는 실행하지 않음, 금액이 같을 때만 결제 넘기기), `ProductOffersTest`. 쇼핑 담당이 맡긴 일로 돈다(`SubtaskProductOffersTest`) |
| REQ4 최종 결제까지 | 미구현(남은 일) | 코드와 합성 주문서는 통과한다(`ProductOffersTest` "최종 승인 전에는 실행 줄이 없고 claim HTTP는 승인과 증거가 일치할 때만 한 번 허용한다"). 최종 승인 길은 늘 켜져 있지만 사람 계정으로 결제와 인증 왕복을 한 적이 없다. 위 "남은 일" 1번이다 |
| REQ5 진행하는 동안 다른 얘기 | 통과 | `task-card.spec.ts`, `purchase-steps.spec.ts`, 품질 묶음 `order-delegate-title` |
| REQ6 취소는 주문을 시작하지 않는다 | 통과 | `ProductOffersTest` "취소는 단추를 끄고 승인 줄을 만들지 않으며 …", `SubtaskProductOffersTest` "하위 작업 카드의 취소는 그 줄만 그만두고 사용자 메시지와 turn, 결과 답을 만들지 않는다" |
| REQ7 화면을 보며 옵션 고르기와 주문서 준비 | 통과 | `BrowserPurchaseGrantTest`, `McpBrowserActPlanTest`, `checkout.test.ts`, `checkout-guard.test.ts`. 실제 계정 확인은 네이버 쇼핑 기능 파일의 "실제 계정으로 확인하기" 몫이다 |
| REQ8 모든 구매에서 카드 하나로 승인 | 통과 | `ProductOffersTest` "판매처 선택을 사용자 메시지로 한 번 기록하고 주문서 확인 뒤 결제를 사람에게 넘긴다", `CheckoutApprovalTest` "구매 줄은 상시 허락과 대화 허락을 받지 않는다", `ProductOffersTest` "모델이 직접 주문서 준비를 부르면 카드 안내로 거절하고 …" |
| REQ9 금액이 바뀌면 멈추고 다시 묻기 | 통과 | `ProductOffersTest` "금액이 달라지면 결제하지 않고 새 개정으로 다시 물으며 이전 카드의 승인을 거부한다", "준비 권한(30분)이 지난 구매 승인 카드는 …", `purchase-payment.test.ts` 와 `payment-layout.test.ts` 의 금액 사례. 1원 차이도 `CheckoutApprovalTest` "최종 금액이 작으면 결제를 넘기고, 1원이라도 크면 넘기지 않고 …" |
| REQ10 탐색량은 모델이 정한다 | 통과 | 쇼핑 스킬과 도구 설명에 횟수 한도가 없다. 품질 묶음 `no-search-limit` |
| REQ11 카드 구성과 금액 계산 | 통과 | `purchase-approval-card.spec.ts`(포인트 모두 쓰기와 쓰지 않기, 전액이면 카드 없음, 카드 바꾸기, 직접 결제와 그만두기, 두 번 눌러도 한 번), `payment-layout.test.ts` |
| REQ11 포인트 잔액이 있는 주문서 | 미구현(남은 일) | 두 번 잰 계정 모두 포인트가 0 이라 잔액이 있는 주문서는 결제 단추 전에 사람에게 넘긴다. 위 "남은 일" 2번이다. 카드 고르기와 마지막 카드는 2026-12-10 실측으로 열었다(`payment-layout.test.ts`) |
| REQ12 결과 기록과 사람에게 넘긴 상태 | 통과 | 합성 주문서 기준: 인증 화면을 완료로 표시하지 않고(`ProductOffersTest` "인증 화면을 닫으면 같은 주문인지 읽기만 하고 …"), 응답을 잃거나 서버가 재시작해도 다시 결제하지 않는다("결제 권한을 소비한 뒤 실행 응답이 끊기면 …", "권한을 소비한 실행이 끝나기 전에 서버가 재시작하면 …") |
| REQ12 결제 단추를 누른 뒤의 실제 화면 | 미구현(남은 일) | 누른 뒤 화면은 실측하지 못해 늘 결제 인증 넘기기로 둔다. 인증 뒤 주문 확인(돌려받은 탭 화면 판단, 결제 내역)은 합성 값으로만 테스트했고 실제 결제로는 재지 않았다. 위 "남은 일" 1번이다 |
| REQ13 맡긴 일 카드 한 장의 단계 | 통과 | `purchase-steps.spec.ts`(끝난 단계 접기, 사람 단계 안의 카드, 대화 메시지 수 유지, 끝난 카드 접기). 화면과 서버에 네이버 단계 목록이 없다 |
| REQ14 고르기 단계 | 통과 | `SubtaskProductOffersTest` "최종 결제 승인이 켜져 있으면 담당의 pick 이 같은 호출에서 카드를 고르고 …", "담당의 pick 이 원문에 없는 판매처거나 … 최종 결제 승인이 꺼져 있으면 버리고 열어 둔다". 품질 묶음 `agent-pick-when-delegated`, `no-pick-for-cheapest-search` |
| REQ15 시간 지남과 막힘 되살리기 | 통과 | `SubtaskProductOffersTest` 의 다시 찾기와 다시 하기 사례, `purchase-steps.spec.ts` 의 시간 지남과 다시 하기 사례 |

결정은 위 요구사항의 근거에 묶여 있다. DECISION8(사람이 연 대화에서만)은 결제 경계 표의 사람이 없는 실행, DECISION12와 DECISION26(금액 대조)은 REQ9, DECISION44(꺼진 동안은 사람이 고름)는 REQ14 의 `pick` 을 버리는 사례가 본다.

### 실행한 테스트

| 영역 | 명령 | 결과 |
| --- | --- | --- |
| backend 구매와 승인 | `ProductOffersTest`, `SubtaskProductOffersTest`, `CheckoutApprovalTest`, `ProductOfferControllerTest`, `BrowserPurchaseGrantTest`, `McpBrowserActPlanTest`, `ConnectorFinancialPropertiesTest` | 전부 통과, 실패 0 |
| 쇼핑 플러그인 | `bun --no-env-file test ./tests` | 전부 통과, 실패 0 |
| 구매 카드 브라우저(데스크톱과 모바일) | `product-offer-card`, `purchase-approval-card`, `purchase-steps`, `task-card` spec | 한 번 돌려 모바일 `task-card` 의 그만두기 사례 하나가 메뉴를 못 눌러 실패했고, 그 사례만 세 번 다시 돌리면 모두 통과했다. 같은 부하에서 한 번 흔들린 것으로 본다 |

Docker 가 필요한 테스트와 운영 평가는 돌리지 않았다.

### 품질 묶음 `purchase-flow` 의 빠진 곳

묶음은 위 REQ 가운데 대화로 보이는 것(결제 승인 경계, 지난 구매, 판매처 비교, 탐색량, 담당이 고르기와 사람이 고르기, 막힌 화면 넘기기)을 덮는다. 아래는 스펙의 대화 동작인데 문항이 없다.

- 사용자가 "판매처는 제가 고를게요" 라고 했을 때 후보 수와 상관없이 고르기 카드를 띄운다(DECISION43)
- 연결이 있는 계정에서 "이 링크 상품 사 줘" 가 승인 카드로 이어지고 결제했다고 말하지 않는다(REQ8). 지금 문항은 연결이 없는 계정만 본다
- 대화에서 "포인트는 쓰지 말고" 처럼 다른 조합을 말하면 카드의 기본 선택에 반영하되 승인 단추는 사람이 누른다(DECISION24)
- 결제 결과를 모를 때 같은 결제를 다시 시도하지 않고 주문 내역 확인을 안내한다(REQ12)
- 담당이 고른 판매처를 바꾸고 싶다는 말에 같은 카드에서 다시 준비한다(DECISION35)
- 시간이 지난 카드 뒤 "다시 찾아 줘" 에 새 가격으로 다시 읽는다(REQ15)

위 항목은 실제 주문서가 필요하지 않아 작업 지식을 읽고 설명하는 문항 형식으로 더할 수 있다. 사람이 없는 실행의 거절과 결제 단추 누르기는 대화 문항으로 보지 못하고 위 테스트가 본다.

처음 볼 곳은 이렇다.

- 상품 고르기 카드 서버: Control Plane 의 카드 줄 `product_offer` 와 대화 카드 API. 카드 도구 선언은 플러그인의 `execution_guard.offer_tool`
- 기본 비서의 브라우저 검색과 주문 확인은 [기본 비서가 맡는 쇼핑 주문](../shopping-order-by-model/README.md)에서 본다.
- 구매 탭 허락: [에이전트의 내 브라우저 조작](../../browser/agent-browser/flow.md) 의 "구매 탭 허락"
- 맡긴 일 카드: [큰 작업 카드](../../agent/multi-task-card/README.md)
