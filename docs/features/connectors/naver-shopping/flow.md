# 네이버 쇼핑 플러그인의 흐름

상태: 종료. 이 문서의 플러그인과 그 도구는 모두 없어졌고, 아래는 제거 전 동작의 기록이다. 지금은 [기본 비서의 브라우저 쇼핑](../shopping-order-by-model/README.md)이 맡고, 사람이 마지막 선택으로 맡긴 주문의 결제 단추는 비서가 `browser_page_act` 의 제출로 누른다.

2026-12-14 개정(스펙까지 정함, 구현 전). 사람이 구매를 맡긴 탭에서는 [ADR-20261214 / purchase-last-choice](../../../adr/ADR-20261214-purchase-last-choice.md)에 따라 비서가 최종 결제 단추까지 누른다. 아래 승인 카드와 결제 넘기기는 이전 플러그인의 동작이다.

에이전트가 네이버 쇼핑에서 상품과 지난 구매를 찾고, 상품 고르기 카드로 판매처를 고른 뒤 주문서까지 채워 결제를 사람에게 넘기고, 결제한 주문을 확인할 때까지의 흐름이다.

대조: 2026-12-08 (main d0c3a1657)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 대화에서 상품을 찾거나 사 달라고 한다]:::web
  past[find_shopping_purchases 로 지난 구매를 찾는다]:::plugin
  search[search_products 와 get_product_detail 로 찾고 읽는다]:::plugin
  human{로그인, 보안 확인, 예상 밖 화면인가}:::plugin
  handoff[탭을 남기고 넘기기 카드를 띄운다]:::cp
  compare[쇼핑 담당이 판매처를 비교해 글로 알린다]:::hermes
  offer[prepare_offer 로 상품 고르기 카드를 띄운다]:::plugin
  pick[사용자가 판매처 단추를 누른다]:::web
  prepare[Control Plane 이 prepare_checkout 으로 주문서를 준비한다]:::cp
  start[fill_checkout start 가 가격을 다시 보고 claim 한 뒤 탭을 넘긴다]:::plugin
  navigate[에이전트가 구매 탭 허락 안에서 주문서까지 누른다]:::hermes
  sheet[fill_checkout sheet 가 주문서의 금액과 상품 줄을 승인과 맞춘다]:::plugin
  autopay{자동 결제가 열려 있는가}:::cp
  payhand[결제 넘기기 카드에서 사람이 결제한다]:::web
  final[최종 구매 승인 카드에서 승인하면 플러그인의 결제 실행기가 결제한다]:::plugin
  check[check_shopping_order 가 결제 내역에서 주문을 확인한다]:::plugin

  ask --> past --> search
  ask --> search
  search --> human
  human -- 예 --> handoff --> search
  human -- 아니오 --> compare --> offer --> pick --> prepare --> start --> navigate --> sheet --> autopay
  autopay -- 아니오 --> payhand --> check
  autopay -- 예 --> final --> check

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 연결 | 플러그인 | [등록 칸](#등록-칸) |
| 찾기와 상품 정보 | 플러그인, Hermes | [도구와 정책](#도구와-정책), [쇼핑 담당의 탐색](#쇼핑-담당의-탐색), [상품 정보](#상품-정보), [지난 구매 내역](#지난-구매-내역), [주소 분류](README.md#주소-분류) |
| 화면을 읽는 방법 | 플러그인 | [화면 읽기](README.md#화면-읽기) |
| 주문서 준비와 채우기 | Control Plane, 플러그인, Hermes | [주문서 준비와 채우기](#주문서-준비와-채우기) |
| 최종 구매 승인 | Control Plane, 플러그인 | [최종 구매 승인](#최종-구매-승인) |
| 결제 뒤 주문 확인 | 플러그인 | [주문 확인](#주문-확인) |
| 사람에게 넘기기 | 플러그인, Control Plane, 화면 | [화면 넘기기](#화면-넘기기) |
| 오류와 지키는 것 | 플러그인 | [오류](#오류), [보안](#보안) |

상품 고르기 카드와 대화 쪽 승인, 맡긴 일 카드의 흐름은 [대화로 하는 쇼핑 구매 흐름](../purchase-flow/flow.md) 이 갖는다.

## 멈춤과 실패

- 로그인, 보안 확인, 예상 밖 화면은 오류가 아니라 넘기기 결과로 끝나고 탭을 남긴다. 사람이 풀고 "다 했어요" 를 누르면 에이전트가 멈춘 도구를 다시 부른다. 자세한 규칙은 [화면 넘기기](#화면-넘기기) 가 갖는다.
- 채우기에서 다시 계산한 예상 합계가 승인보다 크면 claim 없이 거절하고, 주문서 금액이나 상품 줄이 승인과 다르면 결제로 넘기지 않는다.
- 주문서의 최종 금액을 읽지 못하면 결과 모름(`UNKNOWN`)이고 다시 보내지 않는다.
- 사람이 없는 실행은 지난 구매 내역 찾기 밖의 도구를 부르지 못한다(`ATTENDED_ONLY`).

## 등록 칸

사용자가 넣는 칸은 없다. 운영자가 주는 값(`operator_env`)도 없다.

| env | 선언 | 값 |
| --- | --- | --- |
| `NAVER_SHOPPING_BROWSER_URL` | `owner_browser_env` | 주인의 「내 브라우저」 로 가는 Control Plane 중계 주소다. 바인딩 설치는 그 바인딩의 표식 주소를, 확인 도구 호출은 요청자의 호출 표식 주소를 넣는다. 중계가 꺼졌으면 빈 값이다 |

`owner_browser_login_url` 은 네이버 로그인 화면이다. 확인 도구는 `check_shopping_login` 이다.

## 도구와 정책

MCP 서버 이름은 `naver-shopping` 이다. 지난 구매 내역 찾기 밖의 모든 도구가 `attended_only` 다. 채우기와 결제 실행만 `PURCHASE`(승인 `always`)이고 나머지는 `READ`, 승인 없음이다. 주문 확인만 `payment_context` 를 선언한다.

| 도구 | 인자 | 결과 |
| --- | --- | --- |
| `check_shopping_login` | 없음 | `{browser: "connected", logged_in: true}`. 쿠키가 없으면 `NAVER_SHOPPING_LOGIN_REQUIRED`. 탭을 열지 않는다 |
| `search_products` | `query`(한 줄 1자에서 100자), 선택 `sort`(`LOW_PRICE` 낮은 가격순, `HIGH_PRICE` 높은 가격순, `REVIEW` 리뷰 많은 순) | `{query, count, products: [{rank, title, price_krw, store, url, kind, naver_pay, ad}]}`. 정렬을 생략하면 네이버 랭킹순이다. 첫 페이지에 처음 실린 상품을 40개까지 읽는다 |
| `get_product_detail` | `url`(2,048자까지) | 아래 「상품 정보」 |
| `find_shopping_purchases` | 선택 `query`(한 줄 1자에서 100자) | `{query, first_page_only: true, count, purchases: [{title, store, quantity, amount_krw, paid_at, url, status}]}`. 아래 「지난 구매 내역」 |
| `check_shopping_order` | 모델이 넣는 인자는 없다. fos-ctx 가 `_fos_payment` 를 넣는다 | `{status, message, final_amount_krw?, order?: {status, paid_amount_krw, ordered_at}}`. 아래 「주문 확인」 |
| `prepare_checkout` | `{v: 1, tool: "fill_checkout", args: {url, options, quantity}}` | `{v: 1, executionArgs, summary}`. 모델이 아니라 대시보드의 준비 경로가 받는다. 아래 「주문서 준비와 채우기」 |
| `fill_checkout` | 준비가 만든 `executionArgs` | `{status: "ORDER_SHEET_READY", finalAmountKrw, tab}` 이나 `{status: "UNKNOWN", tab}`. 모델 목록에 없고 승인한 실행만 부른다 |
| `prepare_offer` | 상품 고르기 카드에 담을 판매처와 선택 칸 `pick` | 판매처마다 상품 화면을 다시 읽은 카드 원문. Control Plane 이 카드 도구(`offer_tool`)로 받는다. 아래 "주문서 준비와 채우기" |
| `prepare_purchase` | Control Plane 이 넣는 인자 | 상품 탭을 열고 주문서와 결제 결과를 읽는다. Control Plane 전용(`control_plane_only`)이다. 아래 "최종 구매 승인" |
| 결제 실행기(제거됨) | Control Plane 이 넣는 승인한 결제 조건 | 결제 직전에 상품, 옵션, 수량, 포인트, 카드, 금액을 대조하고 결제를 한 번 제출했다. Control Plane 전용이고 승인한 실행만 불렀다 |

- **`attended_only`**: 먼저 살펴보기, 매일 깨우기, 사건 감지, 예약 작업과 그 트리가 맡긴 일의 결과 turn 은 이 도구를 부르지 못한다(`ATTENDED_ONLY`). 지난 구매 내역 찾기는 선언하지 않아 그 실행들에서도 부른다(사용자 결정 2026-12-01, spec DECISION38). 판정은 [플러그인 도구 정책](../connector-policy/flow.md)의 "도구 호출 판정" 이 갖는다. 연결 확인은 대시보드가 판정 없이 부르므로 막히지 않는다
- **`READ` 로 둔 까닭**: 사용자가 만든 내용(글, 장바구니, 주문)을 바꾸지 않는다. 로그인한 브라우저로 검색하고 상품을 열면 네이버의 최근 검색어와 최근 본 상품에 남는다. 사람이 직접 검색할 때와 같은 기록이라 감수한다
- **도구 이름과 설명**: 도구 검색이 영어 낱말로만 걸려 설명을 영어 요지 문장으로 시작한다. 확인 도구는 블로그의 `session_status` 와 겹치지 않게 지었다. 검사는 `hermes/tests/connectors/test_connectors_contract.py` 가 한다

### 쇼핑 담당의 탐색

쇼핑 담당이 검색과 상세 읽기를 몇 번 할지는 정해 두지 않고 담당이 정한다([구매 흐름 스펙](../purchase-flow/spec.md) DECISION13). 요청한 옵션, 사이즈의 재고와 배송비 포함 금액을 확인하거나 더 찾아도 나아지지 않는다고 판단하면 조사를 마치고, 어디까지 찾았는지와 그만 찾은 까닭, 확인하지 못한 항목을 답변에 쓴다. 도구가 한 번에 읽는 양(검색 첫 페이지, 지난 구매 첫 페이지)은 그대로다. "자주 산 ○○" 은 지난 구매 내역 찾기를 먼저 부르고, 담당이 찾은 주문에서 상품을 직접 골라 이름, 최근 구매가, 구매 날짜를 답에 쓴다. 찾지 못하면 그렇다고 알리고 상품 찾기로 이어 간다. 가격비교 상품은 판매처 목록으로 전체 최저가, 바로 결제 최저가, 배송 표시별 최저가 같은 기준별 최저가를 글로 요약한다. 무엇을 어디까지 비교할지는 스킬의 "판매처 비교" 가 갖고 담당이 정한다. 정품과 판매처 신뢰는 웹 검색으로 공식 판매처나 유통 근거를 조사하고, 답변의 첫 판단 뒤에 "항목 | 확인 내용 | 평가" 표로 근거를 보인다.

이미 만든 담당과 새 담당 모두 에이전트 상세의 "도구" 에서 "웹 검색" 을 켠다. 스위치를 바꾸면 자동으로 저장되고 다음 실행부터 적용된다. 운영 담당의 스위치는 배포 뒤 코디네이터가 켠다. [에이전트 도구](../../agent/agent-skill/flow.md#에이전트-도구)

### 상품 정보

| `kind` | 결과 |
| --- | --- |
| `store` | `{kind, url, title, store, image_url, price_krw, options: [{name, values: [{label, extra_krw, sold_out}]}], shipping: {fee_krw, free_over_krw, regional_extra}, naver_pay_buy, benefits, effective_price_krw}`. 적립과 체감가는 아래 "적립과 체감가". 옵션이 넘치면 `options_truncated: true`. 옵션이 있는데 목록을 읽지 못하면 `options_unknown: true`. 화면 드롭다운에서 추가 옵션을 읽으면 `supplements: [{name, values}]` 를 따로 넣는다(주문서 준비는 고르지 않는다). `extra_krw`, `sold_out`, `fee_krw` 가 `null` 이면 해당 값을 읽지 못한 것이다 |
| `catalog` | `{kind, url, title, image_url, lowest_price_krw, delivery_fee_krw, lowest_price_with_fee_krw, regional_extra, sellers: [{store, price_krw, shipping_fee_krw, naver_pay_buy, delivery_badge, url}]}`. 묶음 이름, 최저가, 배송비, 사진은 화면 조각에서, 판매처 목록은 화면이 받은 판매처 응답에서 읽는다. 판매처를 한 곳도 읽지 못하면 `sellers` 가 빈 목록이고 `offers_unknown: true` 가 붙는다. 배송비 칸이 비면 `delivery_fee_krw` 와 `lowest_price_with_fee_krw` 는 `null` 이다 |
| `external` | `{kind, url, buyable: false}`. 탭을 열지 않는다 |

- `price_krw` 는 즉시할인을 반영한 판매가다. 쿠폰, 포인트, 지역 추가 배송비는 넣지 않는다
- `catalog` 의 `lowest_price_krw` 는 묶음의 최저가이고 `lowest_price_with_fee_krw` 는 배송비를 포함한 최저가다. `regional_extra` 는 지역 추가 배송비 안내 글이 있으면 참이다
- `sellers` 는 판매처마다 판매처 이름, 가격, 배송비(읽지 못하면 `null`), 네이버페이로 바로 사는지, 배송 표시(예: 오늘 도착, 없거나 읽지 못하면 `null`), 상품 주소다. 판매처 이름, 가격, 주소 가운데 하나라도 읽지 못한 항목은 빼고 40곳까지 낸다. 칸이 아직 가설이라, 묶음 최저가보다 싼 판매처가 하나라도 있으면 다른 응답을 읽은 것으로 보고 판매처를 모두 버린다(진단 줄 `parse.sellers` 의 `sellers_below_lowest`). `naver_pay_buy` 는 주소가 스마트스토어, 브랜드스토어 상품(아래 "주소 분류" 의 `store`)일 때만 참이고, 그 밖의 판매처는 가격과 링크만 보인다
- `offers_unknown` 이 오면 담당은 판매처와 가격을 지어내지 않고, 화면 읽기 도구(`browser_page_read`)가 있으면 그 가격비교 화면을 읽는다. 없으면 최저가와 배송비만 읽었다고 알리고 판매처별 가격은 "내 브라우저" 에서 확인해 달라고 안내한다(`get_product_detail` 의 도구 설명이 지시한다)
- `image_url` 은 상태의 대표 사진 칸이 `https` 주소일 때만 있다
- 옵션은 20 묶음, 묶음마다 값 100개까지다. 조합형 옵션은 첫 묶음 값만 추가 금액(그 값 조합의 가장 작은 추가 금액)과 품절(모든 조합의 재고가 0)을 싣고, 둘째 묶음부터는 이름만 싣는다
- 표준옵션(색상·사이즈) 상품은 `optionStandards` 를 그룹 이름별 값 목록으로 읽는다. 항목에 가격·재고 칸이 없어 모든 값의 추가 금액과 품절이 `null` 이다(2026-11-16 실측)
- `naver_pay_buy` 는 상품 상태가 판매 중일 때 참이다
- 옵션이 있는데(`optionUsable`) 처음 상태에 옵션이 없으면 먼저 상품 화면이 따로 받은 상품 요청의 응답에서 조합, 추가 금액, 재고를 읽는다(2026-12-01 실측, 아래 「상품 화면이 따로 부르는 요청」). 그래도 없으면 화면에 그려진 드롭다운의 필수 옵션과 추가 옵션을 누르지 않고 읽는다(2026-11-29 브랜드스토어 실측, 설계 「화면 드롭다운 옵션」). 그래도 없으면 옵션 드롭다운 단추 하나만 한 번 누르고(`OPEN_OPTION_LISTS`) 상태를 다시 묻는다. 값을 고르거나 다른 단추를 누르지 않는다(사용자 결정 2026-11-13). 그래도 없으면 `options_unknown` 이다
- `options_unknown` 이면 쇼핑 담당은 재고 탓으로 말하지 않고, 화면 읽기 도구(`browser_page_read`)가 있으면 그 도구로 상품 화면을 읽는다. 없으면 원하는 옵션을 사용자에게 묻는다(사용자 결정 2026-12-01). 차례는 스킬의 「옵션을 읽지 못했을 때」 가 갖는다
- 옵션을 읽지 못하면 진단 줄 `parse.options` 의 `missing` 에 까닭과 함께 화면 모양(`layout_wide`, `layout_narrow`, `layout_unknown`)과 화면 크기(`viewport_<폭>x<높이>`)를 넣는다

#### 적립과 체감가

사용자 결정(2026-12-01)이다. 상품 화면이 따로 받은 혜택 요청의 응답에서 읽고, 받지 못하면 `benefits` 와 `effective_price_krw` 가 `null` 이며 진단 줄 `parse.benefits` 를 남긴다. 주문서 준비와 채우기의 금액에는 적립을 넣지 않는다.

| 칸 | 뜻 |
| --- | --- |
| `benefits.sure_points_krw`, `benefits.sure` | 꼭 받는 적립. 네이버페이 구매 기본 적립과 판매자 구매 적립, 로그인한 사용자가 멤버십 회원이면 멤버십 적립 |
| `benefits.conditional` | 조건부 적립과 그 조건(`condition`). 리뷰, 카드, 바우처, 페이머니·통장 적립과 회원이 아니거나 회원인지 모를 때의 멤버십 적립 |
| `benefits.max_points_krw` | 화면의 「최대 적립 포인트」 와 같은 값. 조건부 적립까지 더한 값이다 |
| `benefits.membership` | 로그인한 사용자가 멤버십 회원인지. 읽지 못하면 `null` |
| `effective_price_krw` | 실제 구매 체감가. `price_krw − sure_points_krw` 이고 옵션 추가금, 배송비, 쿠폰은 넣지 않는다. 쇼핑 담당은 「가장 싸게」 를 이 값으로 비교한다 |

## 주문서 준비와 채우기

제거 전 `execution_guard` 는 `{protocol: "approval-claim-v2", prepare_tool: "prepare_checkout", offer_tool: "prepare_offer", purchase_prepare_tool: "prepare_purchase", scope_fields: [], operations: {fill_checkout: "CREATE"}, kinds: {fill_checkout: "CHECKOUT"}, navigation: {checkout_pages, avoid_labels}}` 였고, `operations` 와 `kinds` 에 결제 실행기도 `CREATE` 와 `PAYMENT` 로 함께 선언했다. `navigation` 은 구매 탭 허락이 주문서로 보는 주소 앞부분과 허락 안에서도 누르지 않을 단추 이름이다([구매 흐름 설계](../purchase-flow/design.md) "PR1 구매 탭 허락"). `offer_tool` 은 판매처마다 상품 화면을 다시 읽어 상품 고르기 카드 원문을 내는 도구다([구매 흐름 설계](../purchase-flow/design.md) "PR3 상품 고르기 카드"). 쇼핑 담당은 고르기를 맡았거나 바로 살 후보가 하나면 그 도구의 선택 칸 `pick`(판매처 주소, 옵션, 수량, 까닭 `delegated` 나 `single`)으로 같은 호출에서 카드를 고른다. 비교나 찾기만 맡았고 후보가 여럿이거나 사용자가 직접 고르겠다고 했으면 넣지 않는다. Control Plane 만 `pick` 을 읽고 플러그인은 쓰지 않는다([구매 흐름 설계](../purchase-flow/design.md) "담당이 고를 때"). 판매처 단추로 승인하면 Control Plane 이 주문서를 준비하고 ticket 을 내며 결과를 판정한다. 준비 도구는 Control Plane 에서만 부른다. 칸과 판정 표는 [설계](design.md)의 "PR3 승인 카드와 주문서(REQ9~REQ13)" 가 갖는다.

- **준비**: 상품 화면을 새로 읽어 옵션 글을 상태의 조합 하나로 맞추고 상품 금액((판매가 + 옵션 추가 금액) × 수량), 무료 조건을 반영한 기본 배송비, 예상 합계를 계산한다. 표준옵션 상품은 묶음마다 값 하나로 맞추고 추가 금액을 0 으로 본다(승인보다 큰 주문서 금액은 결과 판정이 넘기지 않는다). 필수 옵션 묶음마다 값이 하나뿐이면 옵션 글 없이도 그 값으로 맞춘다. 쿠폰과 포인트는 넣지 않는다. 사람이 해야 하는 화면은 넘기기가 아니라 그 코드의 오류로 끝내고 탭을 남긴다. 대시보드의 준비 경로가 넘기기 결과를 받지 않기 때문이다
- **나눈 채우기**: 채우기는 둘로 나눠 돈다([구매 흐름 설계](../purchase-flow/design.md) "PR1 주문서 채우기를 둘로 나눈다"). 이어 가기 단계가 `sheet` 면 주문서 확인이고, 그 밖(`start`, 옛 `product`, 단계 없음)은 모두 `start` 다.
  - `start`: 원문, ticket 대조 → 상품 탭 → 로그인 쿠키 → 가격 다시 계산(승인보다 크면 claim 없이 거절) → claim → 탭을 남기고 `{status: "NAVIGATE", tab}`. "구매하기" 부터 주문서까지 가는 누르기는 에이전트가 범용 화면 도구로 구매 탭 허락 안에서 한다
  - `sheet`: 원문, ticket 대조(claim 은 다시 쓰지 않는다) → 남긴 탭이나 새로 열린 주문서 탭 하나에서 최종 결제 금액과 주문 상품 줄(상품 번호, 옵션 글, 수량)을 읽는다. 주문서가 아니면 `NOT_SHEET`, 읽은 값이 승인과 다르면 `SHEET_MISMATCH`, 맞으면 `ORDER_SHEET_READY` 에 확인한 칸 `checked: {product, options, quantity}` 를 더한다. 읽지 못한 칸은 거짓이고 Control Plane 이 결제 넘기기 카드에 "옵션과 수량은 주문서에서 확인해 주세요" 를 보인다
  - 주문 상품 줄의 칸 위치(`src/fields.ts` 의 `ORDER_SHEET.item*`)는 2026-12-09 실측으로 고쳤다. 상품 번호는 상품 링크가 아니라 줄 요소의 `data-nlog-params` 에서 읽는다([설계](design.md) "주문 상품 줄과 결제 칸")
  - claim 전 사람 화면에서 멈추면 이어 갈 단계는 `start` 이고, 같은 승인으로 그 탭에서 `start` 를 다시 한다
- **"구매하기" 부터 주문서까지는 코드가 누르지 않는다.** 그 길은 사이트마다 다른 화면 조작이라 에이전트가 화면을 읽고 작업 지식 playbook 의 화면에서 주문서까지 절(`screen-flow`)을 따라 한다(docs/code-architecture.md 의 "모델 판단을 구조로 정하는 범위"). 플러그인 코드는 승인 대조, 가격 재확인, claim, 주문서의 금액과 주문 상품 줄 확인이라는 안전 경계만 갖는다. 구매 단추와 상품 구매 층을 고정 선택자로 누르던 한 번에 채우기는 지웠다
- **읽기와 채우기는 결제 단추를 누르지 않는다.** 읽기 도구가 누르는 식은 옵션 드롭다운 열기 하나이고 스마트스토어와 브랜드스토어 주소에서만 누른다. 주문서 탭에서 채우기는 준비 상태, 화면 분류, 금액 읽기만 부른다. 결제 단추 선택자는 결제 레이아웃 파일(`src/payment-layout.ts`) 하나에만 두고 그 파일은 누르지 않는다. 검사(`tests/checkout-guard.test.ts`)가 다른 파일의 결제 단추 선택자와 그 파일의 누르기를 막는다. 결제 단추를 누르는 길은 아래 "최종 구매 승인" 의 결제 실행기 하나였고, 승인한 증거와 같은 주문서에서 찾은 단추만 그 자리에서 대조해 눌렀다(`src/payment-click.ts`)
- **금액**: 주문서의 「총 주문금액」 과 결제수단 절 머리의 금액이 같을 때만 최종 금액이다. 이름, 주소, 전화번호 같은 화면 글은 결과와 로그에 싣지 않는다
- **사람 화면에서 멈출 때**: claim 전에 로그인, 보안 확인, 예상 밖 화면을 만나거나 로그인 쿠키가 없으면(그 탭을 로그인 화면으로 옮긴다) 탭을 남기고 넘기기 결과에 `resume: {step: "start"}` 를 더한다. Control Plane 은 승인을 끝내지 않고 사람을 기다리며, 사람이 풀고 메시지를 보낸 뒤 에이전트가 `approval_resume` 을 부르면 같은 승인으로 그 탭에서 `start` 를 한 번 더 한다. 탭이 없으면 `NAVER_SHOPPING_TAB_GONE` 이다([browser-cowork 설계](../../browser/browser-cowork/design.md) "PR4 이어 가기")
- **결과를 모를 때**: 주문서의 최종 금액을 읽지 못하면 오류가 아니라 `{status: "UNKNOWN", tab}` 이다. 다시 보내지 않는다. Control Plane 이 그 승인을 `UNKNOWN` 으로 끝내고 탭 확인 카드를 띄운다
- 주문서 화면은 2026-11-13 실측이다. 칸 위치는 `src/fields.ts` 에 있다. 상품 구매 층의 실측(2026-11-17, 2026-12-03)은 작업 지식 playbook 의 `screen-flow` 절로 옮겼다

판매처 단추 한 번으로 구매를 승인하고 최종 구매 승인 카드에서 포인트와 결제수단을 고르면 결제 단추까지 누르는 길은 아래 "최종 구매 승인" 이 갖는다. 판매처 단추 화면이 최종 승인 카드를 그리지 않으면 결제 넘기기로 간다. 최종 결제 승인은 2026-12-10 부터 끄는 설정 없이 늘 켜져 있다. [쇼핑 구매 설계](../purchase-flow/design.md#pr4-단추-한-번)

### 최종 구매 승인

Control Plane 전용 `prepare_purchase` 가 상품 탭을 열고 그 탭의 주문서를 읽는다. 읽은 결과에는 주소록의 배송지 이름 한 줄(`shipping`, 예: "집 (기본 배송지)")을 넣을 수 있다. 받는 사람, 주소, 연락처는 읽지 않고, Control Plane 은 숫자나 `@` 가 있거나 30자를 넘는 글을 버린다. 승인 카드의 확인 줄(`facts` 의 `shipping`)로만 보이고 결제 직전 대조에는 쓰지 않는다([구매 흐름 설계](../purchase-flow/design.md) "승인 카드의 칸 계약"). 사용자가 최종 승인 카드에서 고른 카드와 포인트는 플러그인의 결제 실행기가 적용했고, 금액과 주문서가 승인값과 일치해야 일회성 결제 권한을 얻었다. 인증이 나타나면 사용자에게 열린 화면을 넘기고, 그 주문의 확인 결과만 읽는다.

가짜 주문서로 금액 대조와 결제 단추의 직전 확인을 검증한다. 결제 레이아웃(`src/payment-layout.ts`)은 2026-12-09 와 2026-12-10 읽기 전용 실측으로 만들었다. 주문서의 상품 번호, 옵션, 수량, 최종 금액, 포인트, 등록 카드와 고른 카드, 결제 단추를 읽고, 하나라도 읽지 못하면 결제 단추 없이 열린 탭을 넘긴다. 실측하지 못한 것은 막아 두었다.

- 포인트 잔액이 0 이 아닌 주문서는 읽지 않고 넘긴다. 포인트 사용 칸을 재지 못했기 때문이다
- 카드는 등록 카드 전부를 승인 카드에 내고, 주문서가 미리 고른 카드를 기본값으로 둔다. 다른 카드를 승인하면 적용 단계가 그 카드 칸을 한 번 누르고, 다시 읽어 그 카드가 일시불로 골라졌을 때만 이어 간다. 골라지지 않거나 대화상자가 뜨면 결제 단추 없이 넘기고, 금액이 바뀌면 바뀐 금액으로 다시 묻는다. 고른 뒤의 화면은 실측에서 카드를 바꾸지 않아 재지 못했다
- 고른 카드가 일시불이 아니면 읽지 않는다
- 결제 단추를 누른 뒤에는 늘 결제 인증(`AUTH_REQUIRED`)으로 사람에게 열린 화면을 넘긴다. 인증 뒤 주문 확인 단계(`CONFIRM`)는 주문서 탭이 아니라 결제 내역을 읽어, 결제 권한을 쓴 시각 뒤의 같은 상품 번호, 같은 청구액 주문이 있으면 확인이고 아니면 결과를 모르는 것(`UNKNOWN`)이다. Control Plane 은 돌려받은 탭 화면으로 완료를 확인하지 못했을 때만 이 단계를 부른다([구매 흐름 설계](../purchase-flow/design.md) "인증 뒤 주문 확인")
- 상품 줄과 옵션 줄이 둘 이상이거나, 나중결제나 간편 카드 밖의 결제수단이거나, 대화상자나 비밀번호 칸이 보이면 읽지 않는다

남은 일은 사람 계정으로 다른 카드 고르기와 결제, 인증을 한 번 왕복하는 것이다. 결제 실행에는 금융 실행의 해시 key 설정이 필요하다. 설정과 배포 절차는 `fos-home-infra` 가 갖는다.

## 주문 확인

결제 넘기기 카드의 「결제했어요」 뒤에 에이전트가 `check_shopping_order` 를 부른다. 「사지 않을래요」 면 부르지 않는다. 규칙과 가설은 [설계](design.md)의 「PR4 주문 확인(REQ14)」 이 갖는다.

- **넘긴 시각과 금액은 모델이 주지 않는다**: 선언 `payment_context` 를 보고 Control Plane 이 판정 응답에 그 대화의 마지막 결제 넘기기 맥락(넘긴 시각, 최종 결제 금액, 승인한 예상 합계, 상품 주소)을 싣고, fos-ctx 가 인자 `_fos_payment` 로 넣는다. 모델이 같은 인자를 보내면 지운다. 맥락이 없으면 화면을 열지 않고 `NO_PAYMENT_HANDOFF` 다
- **여는 주소**: 상수 `https://pay.naver.com/pc/history` 하나의 첫 페이지다. 상태 JSON(`__NEXT_DATA__` 의 `PAYMENT_LIST`)에서 고정 식이 종류, 상품 번호, 시각, 상태 낱말, 금액 칸만 꺼낸다
- **맞추기**: `ORDER` 항목 가운데 상품 번호가 같고 넘긴 시각 이후인 주문에서 금액 후보 하나가 최종 결제 금액과 같으면 `CONFIRMED`, 상품과 시각만 맞으면 `AMOUNT_MISMATCH`, 없으면 `NOT_FOUND` 다. 금액 칸과 시각 칸의 뜻은 실제 결제 전이라 가설이다
- **결과에 싣는 것**: 상태 낱말, 금액 정수, 주문 시각, 고정 안내 글뿐이다. 이름, 주소, 상품명, 판매처, 주문 번호는 탭 밖으로 꺼내지 않는다

## 지난 구매 내역

「전에 산 ○○ 다시 사 줘」 에서 에이전트가 `find_shopping_purchases` 로 네이버페이 결제 내역의 지난 주문을 찾고, 그 상품 주소로 상품 정보 보기와 주문서 준비를 잇는다. 규칙과 실측은 [설계](design.md)의 「PR5 지난 구매 내역(REQ15)」 이 갖는다.

- **여는 주소**: 검색어가 있으면 `https://pay.naver.com/pc/history?keyword=<검색어>&page=1`, 없으면 결제 내역 주소다. 한 페이지(결제 15건까지)만 읽고 다음 페이지는 읽지 않는다. 화면 검색은 상품명과 판매처로 찾고 플러그인은 그 결과를 그대로 쓴다
- **돌려주는 것**: 스마트스토어와 브랜드스토어 주문(`ORDER`)을 최신순으로 돌려준다. 항목에는 상품명, 판매처, 수량, 금액, 결제일, 상품 주소, 상태 코드가 있다. 결제 내역에 옵션 칸이 없어 대화와 지난 상품명, 읽을 수 있는 주문 상세에서 먼저 찾고, 그래도 알 수 없으면 사용자에게 묻는다. 주문번호, 받는 사람, 배송지, 결제 수단은 도구가 반환하지 않는다.
- **비거나 모를 때**: 상품 주소가 스토어 주소가 아니면 `url` 이 `null` 이고, 수량과 금액을 읽지 못하면 `null` 이다. 금액은 주문 금액 칸, 없으면 상품 금액 칸이고 배송비가 드는지, `paid_at` 이 결제 시각인지는 가설이다. 0건이면 에이전트가 「첫 페이지에서 찾지 못했다」 고 말한다
- **사람이 없는 실행**: 예약 작업과 먼저 살펴보기에서도 부른다. 그때 에이전트는 찾은 목록만 알리고 상세 읽기와 주문서 준비는 부르지 않으며, 상품명을 알림 제목에 옮기지 않는다. 로그인 풀림 같은 사람 화면은 그 실행의 대화에 넘기기 카드와 알림이 생기고, 사람이 「직접 할게요」 로 브라우저를 쥐었으면 탭을 열지 않고 `human_browser` 넘기기로 끝난다. 쥐지 않고 쓰는 중이면 새 탭이 잠깐 열렸다 닫힌다

## 오류

| 서버 코드 | 공통 어휘 | 복구 | 언제 |
| --- | --- | --- | --- |
| `NAVER_SHOPPING_INVALID_INPUT` | `invalid_input` | | 인자 모양이 틀리거나 주소가 거절이다 |
| `NAVER_SHOPPING_BROWSER_UNREACHABLE` | `unavailable` | `retry_later` | 중계에 닿지 않거나 비었다 |
| `NAVER_SHOPPING_LOGIN_REQUIRED` | `credential_rejected` | `reconnect` | 로그인 쿠키가 없거나(`check_shopping_login`, 오류) 로그인 화면으로 넘어갔다(읽기 도구, 넘기기 결과) |
| `NAVER_SHOPPING_CAPTCHA` | `unavailable` | | 보안 확인 화면이다(넘기기 결과) |
| `NAVER_SHOPPING_NOT_FOUND` | `invalid_input` | | 상품 화면에 상태는 있는데 상품이 없고, 화면이 받은 상품 요청의 응답도 없다 |
| `NAVER_SHOPPING_PAGE_CHANGED` | `unavailable` | | 상태 JSON 이 기대한 모양이 아니거나 최종 주소가 네이버가 아니다(넘기기 결과) |
| `NAVER_SHOPPING_UNAVAILABLE` | `unavailable` | `retry_later` | 시간 초과와 그 밖의 실패 |
| `NAVER_SHOPPING_OPTION_MISMATCH` | `invalid_input` | `fix_input` | 준비의 옵션 글이 조합 하나로 맞지 않는다 |
| `NAVER_SHOPPING_OPTIONS_UNKNOWN` | `unavailable` | | 옵션이 있는데 드롭다운을 열어도 조합 목록을 읽지 못했다 |
| `NAVER_SHOPPING_SOLD_OUT` | `invalid_input` | `recheck` | 고른 조합이 품절이다 |
| `NAVER_SHOPPING_NOT_BUYABLE` | `invalid_input` | | 판매 중이 아니다 |
| `NAVER_SHOPPING_PRICE_CHANGED` | `invalid_input` | `recheck` | 채우기에서 다시 계산한 예상 합계가 승인보다 크다 |
| `NAVER_SHOPPING_CLAIM_REJECTED` | `forbidden` | | 실행 원문·ticket 대조나 claim 이 거절됐다 |
| `NAVER_SHOPPING_TAB_GONE` | `unavailable` | | 이어 가는 채우기의 남긴 탭이 없다 |
| `NAVER_SHOPPING_BROWSER_IN_USE` | `unavailable` | | 사람이 「직접 할게요」 로 브라우저를 쥔 동안이다(넘기기 결과 `human_browser`) |

오류 글에 중계 주소, 검색어, 화면 글, 브라우저가 준 원문을 싣지 않는다.

## 화면 넘기기

로그인, 캡차, 예상 밖 화면은 오류가 아닌 결과 `{"status": "HUMAN_ACTION_REQUIRED", "message", "handoff": {"code", "need", "tab"}}` 로 끝난다. Hermes 가 같은 서버의 `isError` 결과를 연속 3회 세면 60초 동안 서버를 막아, 사람이 보안 확인을 풀고 돌아와도 다음 호출이 거절되기 때문이다. `code` 는 위 오류 표의 서버 코드이고 `need` 는 `login`, `captcha`, `unexpected_page`, `human_browser` 가운데 하나이고 `tab` 은 남긴 탭의 id 다. `human_browser` 는 탭을 비울 수 있다([ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md)).
fos-ctx 가 이 칸을 Control Plane 에 알리면 그 대화에 화면 넘기기 카드와 알림이 생긴다. 카드의 "화면 열기" 가 그 탭을 대화 위 옆 패널에 띄우고([사용자 브라우저](../../browser/user-browser/flow.md) 의 "대화 위 화면"), "다 했어요" 가 그 카드를 닫고 다음 메시지를 보내 에이전트가 멈춘 도구를 다시 부른다. "그만할래요" 는 그 카드를 닫고 그만둔다는 글을 보낸다. 같은 대화에서 다른 질문을 보내도 카드는 남는다. 입력창으로 답했으면 쇼핑 도구의 다음 호출이 넘기기 없이 끝날 때 닫힌다. 규칙은 [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 "넘기기의 상태" 가 갖는다.
남긴 탭의 id 는 MCP 서버 프로세스 메모리에만 있고 다음 탭 열기가 닫는다. 카드가 열려 있거나 그 탭에서 이어 가기를 기다리는 동안은 중계가 닫기를 거절하고, 플러그인은 그 실패를 무시한다. 결과 모양과 흐름은 [설계](design.md)의 「PR2 화면 넘기기(REQ7, REQ8)」, 예상 밖 화면은 [사람이 도와야 하는 지점 설계](../../browser/user-browser/design.md)의 「PR2 넘기기 어휘 확장과 블로그 넘기기」 가 갖는다.

## 보안

- 모델이 준 주소로 탭을 여는 것은 `store` 와 `catalog` 갈래뿐이다
- 캡차 그림을 읽거나 답을 넣는 코드, 누르기와 입력 CDP 명령(`Input.*`)이 없다. 누르기는 요소의 `click()` 이고 그 식은 `src/expressions.ts` 의 `CLICKING` 에 모여 있다. 읽기 도구는 그 가운데 옵션 드롭다운 열기만 부른다. 테스트가 가짜 브라우저의 명령 기록으로 본다
- 검색 결과와 상품 정보는 대화에만 남고 플러그인은 아무것도 저장하지 않는다
- 상품 이름과 판매처 글은 외부 데이터다. 스킬이 지시로 따르지 않게 한다
