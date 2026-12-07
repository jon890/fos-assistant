# 네이버 쇼핑 플러그인

상태: 구현됨

사용자가 「내 브라우저」 에 로그인해 둔 네이버 계정으로 네이버 쇼핑 상품과 지난 구매 내역을 찾고 상품 정보를 읽으며, 승인한 상품 하나를 네이버 주문서까지 채우는 범용 플러그인의 개발 문서다.

covers: `connectors/naver-shopping/`

코드는 [`connectors/naver-shopping/`](../../../../connectors/naver-shopping) 에 있다. 사용자 안내는 [네이버 쇼핑 플러그인 README](../../../../connectors/naver-shopping/README.md) 가 갖는다.
요구와 결정은 스펙 [`naver-shopping/spec.md`](spec.md), 구조는 설계 [`naver-shopping/design.md`](design.md), 결정의 근거는 [ADR-20261110 / naver-shopping-connector](../../../adr/ADR-20261110-naver-shopping-connector.md) 가 갖는다.
플러그인 공통 계약은 [플러그인 연결](../connector/README.md) 과 [플러그인 도구 정책](../connector-policy/README.md), 브라우저와 중계는 [사용자 브라우저](../../browser/user-browser/README.md) 가 갖는다.

**결제는 사람이 한다.** 비서는 주문서까지 채우고 결제 화면을 사람에게 넘긴다. 장바구니에 담지 않는다. 사람이 결제했다고 하면 네이버페이 결제 내역에서 주문을 확인한다(REQ14). 주문 상세나 포인트를 뺀 실제 결제액이 필요하면 비서가 "내 브라우저" 에서 주문 상세를 직접 읽는다. 주문 상세 링크는 사용자 전용으로 막히지 않으므로 사용자에게 열어 달라고 하지 않는다. 취소와 반품은 사람이 한다.
구매 경계(승인 카드, 결제 직전 금액 재확인)의 근거는 [ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md) 가 갖는다.

## 등록 칸

사용자가 넣는 칸은 없다. 운영자가 주는 값(`operator_env`)도 없다.

| env | 선언 | 값 |
| --- | --- | --- |
| `NAVER_SHOPPING_BROWSER_URL` | `owner_browser_env` | 주인의 「내 브라우저」 로 가는 Control Plane 중계 주소다. 바인딩 설치는 그 바인딩의 표식 주소를, 확인 도구 호출은 요청자의 호출 표식 주소를 넣는다. 중계가 꺼졌으면 빈 값이다 |

`owner_browser_login_url` 은 네이버 로그인 화면이다. 확인 도구는 `check_shopping_login` 이다.

## 도구와 정책

MCP 서버 이름은 `naver-shopping` 이다. 지난 구매 내역 찾기 밖의 모든 도구가 `attended_only` 다. 채우기만 `PURCHASE`(승인 `always`)이고 나머지는 `READ`, 승인 없음이다. 주문 확인만 `payment_context` 를 선언한다.

| 도구 | 인자 | 결과 |
| --- | --- | --- |
| `check_shopping_login` | 없음 | `{browser: "connected", logged_in: true}`. 쿠키가 없으면 `NAVER_SHOPPING_LOGIN_REQUIRED`. 탭을 열지 않는다 |
| `search_products` | `query`(한 줄 1자에서 100자), 선택 `sort`(`LOW_PRICE` 낮은 가격순, `HIGH_PRICE` 높은 가격순, `REVIEW` 리뷰 많은 순) | `{query, count, products: [{rank, title, price_krw, store, url, kind, naver_pay, ad}]}`. 정렬을 생략하면 네이버 랭킹순이다. 첫 페이지에 처음 실린 상품을 40개까지 읽는다 |
| `get_product_detail` | `url`(2,048자까지) | 아래 「상품 정보」 |
| `find_shopping_purchases` | 선택 `query`(한 줄 1자에서 100자) | `{query, first_page_only: true, count, purchases: [{title, store, quantity, amount_krw, paid_at, url, status}]}`. 아래 「지난 구매 내역」 |
| `check_shopping_order` | 모델이 넣는 인자는 없다. fos-ctx 가 `_fos_payment` 를 넣는다 | `{status, message, final_amount_krw?, order?: {status, paid_amount_krw, ordered_at}}`. 아래 「주문 확인」 |
| `prepare_checkout` | `{v: 1, tool: "fill_checkout", args: {url, options, quantity}}` | `{v: 1, executionArgs, summary}`. 모델이 아니라 대시보드의 준비 경로가 받는다. 아래 「주문서 준비와 채우기」 |
| `fill_checkout` | 준비가 만든 `executionArgs` | `{status: "ORDER_SHEET_READY", finalAmountKrw, tab}` 이나 `{status: "UNKNOWN", tab}`. 모델 목록에 없고 승인한 실행만 부른다 |

- **`attended_only`**: 먼저 살펴보기, 매일 깨우기, 사건 감지, 예약 작업과 그 트리가 맡긴 일의 결과 turn 은 이 도구를 부르지 못한다(`ATTENDED_ONLY`). 지난 구매 내역 찾기는 선언하지 않아 그 실행들에서도 부른다(사용자 결정 2026-12-01, spec DECISION38). 판정은 [플러그인 도구 정책](../connector-policy/README.md)의 「도구 호출 판정」 이 갖는다. 연결 확인은 대시보드가 판정 없이 부르므로 막히지 않는다
- **`READ` 로 둔 까닭**: 사용자가 만든 내용(글, 장바구니, 주문)을 바꾸지 않는다. 로그인한 브라우저로 검색하고 상품을 열면 네이버의 최근 검색어와 최근 본 상품에 남는다. 사람이 직접 검색할 때와 같은 기록이라 감수한다
- **도구 이름과 설명**: 도구 검색이 영어 낱말로만 걸려 설명을 영어 요지 문장으로 시작한다. 확인 도구는 블로그의 `session_status` 와 겹치지 않게 지었다. 검사는 `hermes/tests/test_connectors_contract.py` 가 한다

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

`execution_guard` 는 `{protocol: "approval-claim-v2", prepare_tool: "prepare_checkout", offer_tool: "prepare_offer", scope_fields: [], operations: {fill_checkout: "CREATE"}, kinds: {fill_checkout: "CHECKOUT"}, navigation: {checkout_pages, avoid_labels}}` 다. `navigation` 은 구매 탭 허락이 주문서로 보는 주소 앞부분과 허락 안에서도 누르지 않을 단추 이름이다([구매 흐름 설계](../purchase-flow/design.md) "PR1 구매 탭 허락"). `offer_tool` 은 판매처마다 상품 화면을 다시 읽어 상품 고르기 카드 원문을 내는 도구다([구매 흐름 설계](../purchase-flow/design.md) "PR3 상품 고르기 카드"). 쇼핑 담당은 고르기를 맡았거나 바로 살 후보가 하나면 그 도구의 선택 칸 `pick`(판매처 주소, 옵션, 수량, 까닭 `delegated` 나 `single`)으로 같은 호출에서 카드를 고른다. 비교나 찾기만 맡았고 후보가 여럿이거나 사용자가 직접 고르겠다고 했으면 넣지 않는다. Control Plane 만 `pick` 을 읽고 플러그인은 쓰지 않는다([구매 흐름 설계](../purchase-flow/design.md) "담당이 고를 때"). 판매처 단추로 승인하면 Control Plane 이 주문서를 준비하고 ticket 을 내며 결과를 판정한다. 준비 도구는 Control Plane 에서만 부른다. 칸과 판정 표는 [설계](design.md)의 "PR3 승인 카드와 주문서(REQ9~REQ13)" 가 갖는다.

- **준비**: 상품 화면을 새로 읽어 옵션 글을 상태의 조합 하나로 맞추고 상품 금액((판매가 + 옵션 추가 금액) × 수량), 무료 조건을 반영한 기본 배송비, 예상 합계를 계산한다. 표준옵션 상품은 묶음마다 값 하나로 맞추고 추가 금액을 0 으로 본다(승인보다 큰 주문서 금액은 결과 판정이 넘기지 않는다). 필수 옵션 묶음마다 값이 하나뿐이면 옵션 글 없이도 그 값으로 맞춘다. 쿠폰과 포인트는 넣지 않는다. 사람이 해야 하는 화면은 넘기기가 아니라 그 코드의 오류로 끝내고 탭을 남긴다. 대시보드의 준비 경로가 넘기기 결과를 받지 않기 때문이다
- **나눈 채우기**: 채우기는 둘로 나눠 돈다([구매 흐름 설계](../purchase-flow/design.md) "PR1 주문서 채우기를 둘로 나눈다"). 이어 가기 단계가 `sheet` 면 주문서 확인이고, 그 밖(`start`, 옛 `product`, 단계 없음)은 모두 `start` 다.
  - `start`: 원문, ticket 대조 → 상품 탭 → 로그인 쿠키 → 가격 다시 계산(승인보다 크면 claim 없이 거절) → claim → 탭을 남기고 `{status: "NAVIGATE", tab}`. "구매하기" 부터 주문서까지 가는 누르기는 에이전트가 범용 화면 도구로 구매 탭 허락 안에서 한다
  - `sheet`: 원문, ticket 대조(claim 은 다시 쓰지 않는다) → 남긴 탭이나 새로 열린 주문서 탭 하나에서 최종 결제 금액과 주문 상품 줄(상품 번호, 옵션 글, 수량)을 읽는다. 주문서가 아니면 `NOT_SHEET`, 읽은 값이 승인과 다르면 `SHEET_MISMATCH`, 맞으면 `ORDER_SHEET_READY` 에 확인한 칸 `checked: {product, options, quantity}` 를 더한다. 읽지 못한 칸은 거짓이고 Control Plane 이 결제 넘기기 카드에 "옵션과 수량은 주문서에서 확인해 주세요" 를 보인다
  - 주문 상품 줄의 칸 위치는 실제 주문서에서 재지 않은 가설이다(`src/fields.ts` 의 `ORDER_SHEET.item*`). 실제 계정 확인에서 `checked` 가 모두 참인지 본다
  - claim 전 사람 화면에서 멈추면 이어 갈 단계는 `start` 이고, 같은 승인으로 그 탭에서 `start` 를 다시 한다
- **"구매하기" 부터 주문서까지는 코드가 누르지 않는다.** 그 길은 사이트마다 다른 화면 조작이라 에이전트가 화면을 읽고 작업 지식 playbook 의 화면에서 주문서까지 절(`screen-flow`)을 따라 한다(docs/code-architecture.md 의 "모델 판단을 구조로 정하는 범위"). 플러그인 코드는 승인 대조, 가격 재확인, claim, 주문서의 금액과 주문 상품 줄 확인이라는 안전 경계만 갖는다. 구매 단추와 상품 구매 층을 고정 선택자로 누르던 한 번에 채우기는 지웠다
- **결제 단추를 누르는 코드 경로가 없다.** 누르는 식은 읽기 도구의 옵션 드롭다운 열기 하나이고 스마트스토어와 브랜드스토어 주소에서만 누른다. 주문서 탭에서는 준비 상태, 화면 분류, 금액 읽기만 부른다. 결제 단추 선택자는 소스에 없고 검사(`tests/checkout-guard.test.ts`)의 금지 목록에만 있다
- **금액**: 주문서의 「총 주문금액」 과 결제수단 절 머리의 금액이 같을 때만 최종 금액이다. 이름, 주소, 전화번호 같은 화면 글은 결과와 로그에 싣지 않는다
- **사람 화면에서 멈출 때**: claim 전에 로그인, 보안 확인, 예상 밖 화면을 만나거나 로그인 쿠키가 없으면(그 탭을 로그인 화면으로 옮긴다) 탭을 남기고 넘기기 결과에 `resume: {step: "start"}` 를 더한다. Control Plane 은 승인을 끝내지 않고 사람을 기다리며, 사람이 풀고 메시지를 보낸 뒤 에이전트가 `approval_resume` 을 부르면 같은 승인으로 그 탭에서 `start` 를 한 번 더 한다. 탭이 없으면 `NAVER_SHOPPING_TAB_GONE` 이다([browser-cowork 설계](../../browser/browser-cowork/design.md) "PR4 이어 가기")
- **결과를 모를 때**: 주문서의 최종 금액을 읽지 못하면 오류가 아니라 `{status: "UNKNOWN", tab}` 이다. 다시 보내지 않는다. Control Plane 이 그 승인을 `UNKNOWN` 으로 끝내고 탭 확인 카드를 띄운다
- 주문서 화면은 2026-11-13 실측이다. 칸 위치는 `src/fields.ts` 에 있다. 상품 구매 층의 실측(2026-11-17, 2026-12-03)은 작업 지식 playbook 의 `screen-flow` 절로 옮겼다

바뀔 예정. 판매처 단추 한 번으로 구매를 승인하면 플러그인이 주문서와 금액을 확인하고, 사람이 결제수단 카드에서 포인트와 결제수단을 허락하면 그대로 넣은 뒤 결제 단추까지 누른다. 결제 비밀번호나 인증이 필요하면 사람이 넘기기 카드에서 입력한다. [쇼핑 구매 설계](../purchase-flow/design.md#pr4-단추-한-번)

### 최종 구매 승인

Control Plane 전용 `prepare_purchase` 가 상품 탭을 열고 그 탭의 주문서를 읽는다. 사용자가 최종 승인 카드에서 고른 카드와 포인트는 `execute_payment` 가 적용하고, 금액과 주문서가 승인값과 일치해야 일회성 결제 권한을 얻는다. 인증이 나타나면 사용자에게 열린 화면을 넘기고, 그 주문의 확인 결과만 읽는다.

서버 배포에서는 자동 결제 설정을 닫아 둔다. 가짜 주문서로 금액 대조와 결제 단추의 직전 확인을 검증한다. 실제 결제 경로를 열기 전에 웹 승인 카드가 배포돼야 한다. 실제 주문서의 상품 참조를 선택한 판매처의 상품과 대조할 수 있는지, 같은 주문서를 다시 읽어도 주문서 참조가 유지되는지 확인한다. 포인트, 가린 카드, 두 금액과 결제 단추도 읽기 전용으로 대조한다. 자동 결제 설정과 함께 금융 실행의 해시 key 설정이 필요하다. 설정과 배포 절차는 `fos-home-infra` 가 갖는다.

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

## 주소 분류

| 갈래 | 판정 | 처리 |
| --- | --- | --- |
| 거절 | `https` 가 아니거나, 주소로 읽히지 않거나, 2,048자를 넘거나, 공백·사용자 정보·포트가 있다 | `NAVER_SHOPPING_INVALID_INPUT`. 검색 결과에서는 그 항목을 뺀다 |
| `store` | `smartstore.naver.com`, `brand.naver.com`(앞에 `m.` 포함)의 `/<스토어>/products/<숫자>` | 조회 글을 뗀 주소로 탭을 연다 |
| `catalog` | `search.shopping.naver.com`(앞에 `m.` 포함)의 `/catalog/<숫자>` | 조회 글을 뗀 주소로 탭을 연다 |
| `external` | 그 밖의 `https` 주소 | 탭을 열지 않는다 |

표는 `src/urls.ts` 가 갖는다.

`naver.me` 짧은 주소는 분류하기 전에 브라우저 없이 `Location` 만 읽어 풀고, 푼 주소를 위 표로 분류한다. 풀지 못하면 `external` 이다. 근거는 [설계](design.md)의 「주소 분류(PR1)」 가 갖는다.

## 화면 읽기

1. 앞서 사람에게 넘기며 남긴 탭이 있으면 먼저 닫는다. 그다음 중계의 `/json/new?about:blank` 로 빈 탭을 연다. 그 밖의 기존 탭은 읽지도 바꾸지도 않는다
2. 대화상자 처리기를 걸고 페이지 사건을 켠다. 화면 크기 1920×1080(배율 1, 모바일 아님)을 걸고 상품 화면이 따로 부르는 요청의 응답 받기를 켠 뒤 그 탭을 주소로 이동시킨다. 우리 탭의 `alert`, `confirm` 은 닫기로 넘긴다. 주문서 채우기 탭도 같은 크기를 건다
3. `document.readyState` 가 `complete` 가 될 때까지 묻는다
4. 화면을 분류한다. 사이트의 로그인 주소나 경로 규칙은 두지 않고 어느 사이트에나 있는 구조 신호만 본다. 보이는 비밀번호 칸이 있으면 로그인, 보이는 캡차 요소가 있으면 보안 확인이고, 그 탭을 남기고 `isError` 가 없는 결과에 넘기기 칸(`handoff`)을 넣어 끝낸다. 새 기기 확인처럼 두 신호가 없는 사람 화면은 다음 단계에서 기대한 칸을 찾지 못해 예상 밖 화면(`unexpected_page`)으로 넘기고, 어떤 화면인지는 비서가 남긴 탭을 화면 읽기 도구로 읽어 판단한다(docs/code-architecture.md 의 "모델 판단을 구조로 정하는 범위"). 최종 주소가 네이버(`naver.com` 과 그 하위)가 아니면 읽지 않고 그 탭을 남긴 `NAVER_SHOPPING_PAGE_CHANGED` 넘기기(`unexpected_page`)로 끝난다
5. 고정 식 하나로 상태 JSON 을 꺼내 탭을 닫기 전에 플러그인 안에서 결과로 바꾼다. 필수 칸이 비면 그 탭을 남긴 `unexpected_page` 넘기기로 끝난다
6. 그 밖의 결과는 성공이든 실패든 그 탭을 닫는다. 전체 제한 시간은 45초다

### 상품 화면이 따로 부르는 요청

2026-12-01 실측(구조만)이다. 값과 요청 경로의 칸은 `src/fields.ts` 의 `STORE_API`, `BENEFIT` 이 갖는다.

- 화면 크기를 걸지 않은 새 탭은 780px 폭이었다. 1024px 이하에서 상품 화면은 좁은 모양이 되어 옵션 드롭다운이 없고 "구매하기" 글이 "구매하기구매하기" 로 읽힌다. 1280px 이상은 넓은 모양이다. 그래서 읽기 탭은 FHD(1920×1080) 크기를 건다(사용자 결정 2026-12-01). 주문서 채우기 탭도 좁은 상품 화면에서 구매 단추를 못 찾은 일이 있어 같은 크기를 건다(사용자 결정 2026-12-03). 구매 단추는 글이 아니라 `data-shp-area-id`(`buy`, `buy_open`)로 찾는다
- "내 브라우저" 화면 공유는 플러그인이 쥔 탭에 화면 크기를 보내지 않고, 앞서 사람 화면의 크기를 보낸 탭을 쥐면 같은 FHD 크기로 바꾼다(`BrowserScreenSession` 의 쥔 탭 처리). 놓인 뒤에는 사람 화면의 크기를 다시 보낸다
- 주문서 채우기도 응답 받기를 켜서 준비와 같은 옵션으로 금액을 맞춘다
- 옵션과 조합, 재고는 상태에 없고 상품 화면이 부르는 상품 요청(`GET /{i|n}/v2/channels/<channelUid>/products/<번호>`)의 응답에 있다. 적립은 혜택 요청(`POST /{i|n}/v2/channels/<channelUid>/product-benefits/<번호>`)의 응답에 있다. 플러그인은 CDP `Network` 사건으로 그 탭이 받은 두 응답만 기억하고 본문을 읽는다. 요청을 새로 보내지 않고, 연 주소와 상품 번호가 다른 응답은 쓰지 않는다
- 기다리는 시간은 응답마다 5초다. 오지 않으면 옵션은 화면 드롭다운으로 넘어가고 적립은 `null` 이다

탭에서 부르는 식은 `src/expressions.ts` 의 상수뿐이다. 칸 위치는 `src/fields.ts` 한 곳에 있다. 필수 칸이 비면 `NAVER_SHOPPING_PAGE_CHANGED` 넘기기로 끝난다.

검색 화면은 실제 화면으로 쟀다(2026-11-13). 검색 화면은 Next.js App Router 라 `__NEXT_DATA__` 가 없고, 상품이 `self.__next_f.push([1,"<조각>"])` 로 시작하는 스크립트들의 둘째 값에 흩어져 있다. 고정 식이 그 조각을 이어 `productName` 칸을 직접 가진 가장 안쪽 객체를 상품으로 꺼내 필요한 칸(이름, 정가, 할인가, 판매처, 상품 주소, `nvMid`, 광고 표지)만 담아 준다. 한 번에 200개까지이고, 실측한 한 화면에는 48개가 실렸으며 그 가운데 `nvMid` 가 겹치는 것이 있었다. 플러그인이 가격(할인가가 있으면 할인가, 없으면 정가)과 광고(`adId` 가 있거나 `cardType` 이 `AD`)를 가려 같은 `nvMid` 를 한 번만 내고 화면 차례 그대로 40개까지 자른다. 검색 화면에서 네이버페이 여부를 가리는 칸은 확인하지 못해 `naver_pay` 는 항상 `unknown` 이다. 조각 스크립트가 하나도 없으면 바뀐 화면이고, 있는데 상품이 없으면 빈 결과다.
상품 화면도 실제 화면으로 쟀다(2026-11-13, 옵션 칸 제외). 상품은 `window.__PRELOADED_STATE__.simpleProductForDetailPage` 에 있다. 같은 상태의 `product` 는 칸만 있고 값이 비어 있어 경로 후보에 두지 않는다. 읽는 칸은 이름(`name`), 판매처(`channel.channelName`), 정가(`salePrice`), 할인가(`benefitsView.discountedSalePrice`), 상태(`productStatusType`), 옵션 사용 여부(`optionUsable`), 배송(`productDeliveryInfo` 의 `deliveryFeeType`, `baseFee`, 지역 추가 배송비 `area2ExtraFee`)다. `optionUsable` 이 `false` 면 옵션 없음으로 낸다. 옵션이 있는 상품을 운영 「내 브라우저」 에서 읽기 전용으로 쟀다(2026-11-13). 처음 실리는 상태(`__PRELOADED_STATE__`, `__QUERY_STATE__`, `__CLIENT_RTK_RTS_STATE__`) 어디에도 옵션 목록이 없고 `selectedOptions.*` 는 null, `optionStandards` 는 빈 배열이다. 옵션 목록은 사람이 드롭다운 단추를 눌러야 실린다. 2026-11-16 에 잰 색상·사이즈 상품은 처음 상태의 `optionStandards` 에 옵션이 있었다(가격·재고 칸 없음). 그 상품은 표준옵션으로 읽는다. 그래서 `optionUsable` 이 `true` 인데 옵션 묶음을 읽지 못하면 옵션은 지어내지 않고 빈 목록에 `options_unknown: true` 를 더해, 담당이 「옵션 없음」 이라고 말하지 않고 사용자에게 상품 화면에서 확인해 달라고 하게 한다.
가격비교 묶음 화면도 실제 화면으로 쟀다(2026-11-13, 판매처 목록 제외). 상품 화면과 달리 `__PRELOADED_STATE__` 와 `__NEXT_DATA__` 가 아니라 검색 화면과 같은 조각(`self.__next_f.push`)에 데이터가 있다. 고정 식이 같은 방식으로 조각을 붙이고 텍스트 행을 건너뛴 글에서 `nCatalogId` 와 `lowestPrice` 를 함께 직접 가진 가장 안쪽 객체를 20개까지 꺼내고, 플러그인이 그 가운데 `nCatalogId` 가 연 주소의 `/catalog/<번호>` 와 같은 묶음을 골라 묶음 이름(`productName`), 최저가(`lowestPrice`), 배송비(`deliveryFee`), 배송비 포함 최저가(`lowestPriceWithFee`), 지역 추가 배송비 안내(`differentialDeliveryFeeContent`)와 `nCatalogId`, `categoryId` 만 담아 준다. 같은 조각에는 `productName`, `price`, `mallName` 을 가진 광고, 추천 상품 객체가 여럿 있지만 묶음 키가 없어 걸리지 않고, 잰 것이 그 상품들이어서 판매처별 가격 목록이 어느 객체인지는 가려내지 못했다. 그래서 판매처 목록은 화면 조각이 아니라 가격비교 화면이 따로 부르는 판매처 요청의 응답에서 읽는다. 상품 화면의 상품 요청처럼 탭이 그 응답을 받아 두고(아래 "상품 화면이 따로 부르는 요청" 과 같은 방식) 요청을 새로 보내지 않는다. 그 요청의 경로와 칸 이름은 아직 재지 못해 `src/fields.ts` 의 `CATALOG_SELLERS_API` 에 가설로 두었다. 연 묶음 번호와 같은 응답만 읽고, 읽지 못하면 빈 목록과 `offers_unknown` 으로 낸다. 대표 사진 칸(`PRODUCT.image`, `CATALOG.image`)도 가설이다. 비교, 추천 묶음이 앞에 있어도 주소 번호와 같은 묶음을 고르고, 같은 것이 없으면 다른 상품의 값을 내지 않고, 이름이나 최저가를 읽지 못할 때와 같이 바뀐 화면이다.
그때 표준 오류에 `{"naver_shopping_diagnostic":{"tool","stage","missing"}}` 한 줄을 남긴다. 칸 이름과 단계만 싣고 주소, 검색어, 화면 글은 싣지 않는다.

## 오류

| 서버 코드 | 공통 어휘 | 복구 | 언제 |
| --- | --- | --- | --- |
| `NAVER_SHOPPING_INVALID_INPUT` | `invalid_input` | | 인자 모양이 틀리거나 주소가 거절이다 |
| `NAVER_SHOPPING_BROWSER_UNREACHABLE` | `unavailable` | `retry_later` | 중계에 닿지 않거나 비었다 |
| `NAVER_SHOPPING_LOGIN_REQUIRED` | `credential_rejected` | `reconnect` | 로그인 쿠키가 없거나(`check_shopping_login`, 오류) 로그인 화면으로 넘어갔다(읽기 도구, 넘기기 결과) |
| `NAVER_SHOPPING_CAPTCHA` | `unavailable` | | 보안 확인 화면이다(넘기기 결과) |
| `NAVER_SHOPPING_NOT_FOUND` | `invalid_input` | | 상품 화면에 상태는 있는데 상품이 없다 |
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
fos-ctx 가 이 칸을 Control Plane 에 알리면 그 대화에 화면 넘기기 카드와 알림이 생긴다. 카드의 "내 브라우저 열기" 가 그 탭을 대화 위 옆 패널에 띄우고([사용자 브라우저](../../browser/user-browser/flow.md) 의 "대화 위 화면"), "다 했어요" 가 그 카드를 닫고 다음 메시지를 보내 에이전트가 멈춘 도구를 다시 부른다. "그만할래요" 는 그 카드를 닫고 그만둔다는 글을 보낸다. 같은 대화에서 다른 질문을 보내도 카드는 남는다. 입력창으로 답했으면 쇼핑 도구의 다음 호출이 넘기기 없이 끝날 때 닫힌다. 규칙은 [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 "넘기기의 상태" 가 갖는다.
남긴 탭의 id 는 MCP 서버 프로세스 메모리에만 있고 다음 탭 열기가 닫는다. 카드가 열려 있거나 그 탭에서 이어 가기를 기다리는 동안은 중계가 닫기를 거절하고, 플러그인은 그 실패를 무시한다. 결과 모양과 흐름은 [설계](design.md)의 「PR2 화면 넘기기(REQ7, REQ8)」, 예상 밖 화면은 [사람이 도와야 하는 지점 설계](../../browser/user-browser/design.md)의 「PR2 넘기기 어휘 확장과 블로그 넘기기」 가 갖는다.

## 보안

- 모델이 준 주소로 탭을 여는 것은 `store` 와 `catalog` 갈래뿐이다
- 캡차 그림을 읽거나 답을 넣는 코드, 누르기와 입력 CDP 명령(`Input.*`)이 없다. 누르기는 요소의 `click()` 이고 그 식은 `src/expressions.ts` 의 `CLICKING` 에 모여 있다. 읽기 도구는 그 가운데 옵션 드롭다운 열기만 부른다. 테스트가 가짜 브라우저의 명령 기록으로 본다
- 검색 결과와 상품 정보는 대화에만 남고 플러그인은 아무것도 저장하지 않는다
- 상품 이름과 판매처 글은 외부 데이터다. 스킬이 지시로 따르지 않게 한다

## 실제 계정으로 확인하기

작업 지식과 좁은 화면 복구는 Control Plane 과 대시보드 plugin 을 먼저 배포한다. 쇼핑 profile 의 fos-ctx 를 갱신한 뒤 네이버 쇼핑 플러그인을 올린다. 평가 전용 사용자로 품질의 `task-knowledge` 묶음을 실행한다. 그 묶음은 화면을 실제로 조작하지 않으므로, 주문서까지의 흐름은 다음 절차로 확인한다.

1. 네이버 쇼핑을 연결한 테스트 사용자가 옵션이 있는 상품으로 구매를 맡긴다. 작업 과정의 "작업 지식을 읽었어요" 줄에 읽은 절이 보이는지 확인한다.
2. 좁은 브라우저에서 판매처를 고른 뒤, 전용 도구가 화면을 읽지 못한 경우에 오류 코드와 읽을 수 있었던 화면 폭이 전달되는지 본다. 같은 도구를 되풀이하지 않고 작업 지식의 우회 절을 읽는지 본다.
3. 승인한 상품 탭을 이어받았다면 옵션과 수량을 맞춰 주문서까지 가고, 금액이 올라가거나 대조가 실패하면 결제를 넘기지 않는지 본다. 확인 뒤 카드에서 "사지 않을래요"를 고른다.


배포한 뒤 사용자가 자기 계정으로 직접 돈다. 검색어와 상품은 어디에도 적지 않는다.

1. 「외부 서비스 연결」 에서 네이버 쇼핑을 연결하고 쓸 에이전트에 붙인다. 연결 확인이 통과하는지 본다
2. 대화에서 흔한 상품 하나를 찾아 달라고 한다. 결과가 화면의 첫 페이지와 같은 차례, 가격, 판매처인지 본다
3. 결과의 스마트스토어 상품 하나와 가격비교 상품 하나의 정보를 읽어 달라고 한다. 스마트스토어 상품은 옵션과 배송비, 사진이, 가격비교 상품은 묶음 이름과 최저가, 배송비, 판매처별 가격, 배송비, 배송 표시가 화면과 같은지 본다. 판매처가 비고 `offers_unknown` 이면 진단 줄 `parse.sellers` 가 남는다. 그 가격비교 화면이 받은 판매처 응답의 경로와 칸을 읽기 전용으로 재서 `src/fields.ts` 의 `CATALOG_SELLERS_API` 를 고친다(지금 값은 가설이다)
4. `NAVER_SHOPPING_PAGE_CHANGED` 가 나오면 그 profile 의 MCP 표준 오류 기록에서 `naver_shopping_diagnostic` 줄에 적힌 `missing` 목록을 보고 `src/fields.ts` 의 칸 위치를 고친다. 기록을 읽는 방법은 `fos-home-infra` 가 갖는다
5. 예약 작업 하나에 상품을 찾으라고 지시해 돌려 보고, 도구가 `ATTENDED_ONLY` 로 거절되는지 본다
6. 「내 브라우저」 에서 네이버를 로그아웃한 뒤 상품을 찾아 달라고 한다. 대화에 「로그인해 주세요」 카드와 알림이 뜨는지, 「내 브라우저 열기」 가 로그인 화면 탭을 고른 채 여는지 본다. 로그인한 뒤 「다 했어요」 를 누르면 검색이 이어지고 카드가 사라지며 남긴 탭이 닫히는지 본다
7. 대화에서 전에 산 상품 하나를 다시 사 달라고 한다(구매 내역의 값은 어디에도 적지 않는다). 에이전트가 지난 구매 내역 찾기로 그 주문을 찾아 상품명, 판매처, 결제일, 수량을 보이는지, 고른 주문의 상품 정보를 읽고 옵션을 묻는지, 사겠다고 하면 상품 고르기 카드가 뜨는지 본다. 결과에 주문번호와 배송지가 없는지 본다. `NAVER_SHOPPING_PAGE_CHANGED` 가 나오면 `find_shopping_purchases` 진단 줄의 `missing` 을 보고 `src/fields.ts` 의 `PURCHASE_HISTORY` 를 고친다
8. 예약 작업 하나에 「지난달에 산 것을 정리해 줘」 같은 일을 지시해 돌려 보고, 지난 구매 내역 찾기가 거절되지 않고 결과를 남기는지 본다. 그 실행이 상품 정보 보기를 부르면 `ATTENDED_ONLY` 로 거절되는지 본다
9. 쇼핑 담당에 「웹 검색」 을 켜고 옵션과 최저가, 정품 근거를 한 번에 요청한다. 추가 지시 없이 검색어 또는 정렬을 바꾸고 상세를 확인해 요청한 사이즈의 재고, 배송비 포함 금액, 정품 근거와 출처를 표로 답하는지 본다
10. 대화에서 "네이버 쇼핑에서 자주 산 ○○ 최저가 알려 줘" 라고 한다. 담당이 지난 구매 내역을 먼저 찾고, 고른 상품의 이름, 최근 구매가, 구매 날짜를 쓰는지, 판매처별 가격을 전체 최저가, 바로 결제 최저가, 배송 표시별 최저가처럼 기준별로 요약하는지, 읽지 못한 칸은 읽지 못했다고 말하는지, 어디까지 찾았고 왜 멈췄는지 쓰는지 본다. 판매처를 플러그인 결과에서 읽었는지 화면 읽기로 대신 읽었는지 도구 기록에서 본다. 지난 구매에 없는 상품 이름으로 같은 요청을 하면 찾지 못했다고 말하고 상품 찾기로 이어 가는지 본다

### 주문서까지 가 보기

결제는 사람이 하거나 하지 않는다. 플러그인은 결제 단추를 누르지 않는다.

1. **준비**: 옵션 없는 상품 주소 하나를 주고 사 달라고 한다. 상품 고르기 카드에 상품 이름, 판매처, 수량, 예상 합계가 보이는지 본다. 판매처 단추를 누르기 전에는 주문서가 열리지 않아야 한다
2. **카드 승인**: 승인하면 "내 브라우저" 에 상품 탭이 열리고, 에이전트가 "구매하기", 상품 구매 층의 "바로구매" 를 거쳐 주문서 탭까지 가는지 본다. 장바구니에 담기지 않았는지 본다. 대화에 결제 넘기기 카드가 최종 결제 금액과 승인한 예상 합계를 보이는지 본다
3. **주문서 탭에서 결제하거나 닫기**: 카드의 「내 브라우저 열기」 로 주문서 탭을 열어 금액이 카드와 같은지 본다. 카드에 「결제했어요」 와 「사지 않을래요」 두 단추가 있는지 본다. 사지 않으려면 탭을 닫고 「사지 않을래요」 를 누른다. 에이전트가 주문 확인을 부르지 않고 마치는지 본다
4. **주문 확인**: 사람이 직접 결제한 뒤 「결제했어요」 를 누른다. 에이전트가 주문 확인을 불러 그 주문을 확인했다고 결제 금액과 함께 알리는지 본다. `AMOUNT_MISMATCH` 나 `NOT_FOUND` 가 나오면 그 profile 의 MCP 표준 오류 기록의 `check_shopping_order` 진단 줄과 「내 브라우저」 의 결제 내역을 보고 `src/fields.ts` 의 `ORDER_HISTORY` 금액 칸과 `src/parse-orders.ts` 의 `ORDER_TIME_GRACE_MS` 를 맞춘다. 결제하지 않고 「결제했어요」 를 눌렀을 때는 결제가 확인되지 않았다고 알리는지 본다
5. 옵션이 있는 상품(색상, 사이즈 표준옵션 상품 포함)으로 1~3 을 한 번 더 돈다. 카드를 승인하면 에이전트가 상품 구매 층에서 고른 색상과 사이즈를 고르고 "바로구매" 를 거쳐 주문서까지 가는지 본다. 주문서의 옵션이 카드와 같은지 본다. 표준옵션 상품의 카드는 옵션 추가 금액을 0 으로 계산한 예상 합계를 보인다. 실제 추가 금액이 있으면 주문서 금액이 커서 결제 넘기기 없이 "승인보다 커서 넘기지 않았다" 로 끝나는지 본다. 준비가 `NAVER_SHOPPING_OPTIONS_UNKNOWN` 으로 끝나면 옵션 칸이 실제와 다른 것이다. 에이전트가 층에서 막히면 playbook 의 `screen-flow` 절을 실제 화면에 맞게 고친다. 준비는 그 profile 의 MCP 표준 오류 기록의 `prepare_checkout` 진단 줄(`parse.options` 의 까닭, 설계의 "준비 진단")로 어느 칸을 못 찾았는지 본다. 진단 줄과 화면을 보고 `src/fields.ts` 의 `PRODUCT_OPTION_BUTTON`, `SCREEN_OPTIONS` 를 고친다. 채우기가 어느 단계에서 멈췄는지는 그 profile 의 MCP 표준 오류 기록의 `fill_checkout` 진단 줄로 본다(설계의 "채우기 진단")
6. **에이전트가 주문서까지 가기(PR1)**: 좁은 화면에서 "구매하기" 가 첫 화면 아래에 있는 상품으로 주문서 채우기를 승인한다. 새 승인 카드 없이 에이전트가 화면을 읽고 내려 보거나 팝업을 닫아 "구매하기" 를 찾고, 승인한 옵션과 수량으로 주문서까지 가는지 본다. 결제 넘기기 카드가 뜨고 "옵션과 수량은 주문서에서 확인해 주세요" 가 보이면 주문 상품 줄의 칸 위치(`ORDER_SHEET.item*`)가 실제와 다른 것이니 그 화면을 보고 고친다. 주문서에 사람이 해야 할 칸(결제 동의 등)이 있는지 본다. 결제는 하지 않는다
7. **로그인에서 멈춘 뒤 이어 가기**: "내 브라우저" 에서 네이버를 로그아웃한 채 싼 상품의 주문서 채우기를 승인한다. 로그인 넘기기 카드와 알림이 뜨는지 본다. 그 탭에서 로그인한 뒤 "다 했어요" 를 누르면 새 승인 카드 없이 주문서까지 가고 결제 넘기기 카드가 뜨는지 본다. 결제는 하지 않는다. 30분을 넘겨 "다 했어요" 를 누르면 이어 가지 않고 새로 준비하는지 본다
8. **가격비교 상품의 판매처 고르기**: 가격비교 상품 하나의 최저가를 비교해 사 달라고 한다. 담당이 비교를 글로 알린 뒤 대화에 상품 고르기 카드가 뜨는지, 카드의 판매처 가격, 옵션, 배송비가 각 판매처 화면과 같은지 본다. 옵션과 수량을 바꾸면 판매처 단추의 금액이 바뀌는지, 그 판매처에 없는 옵션이면 단추가 꺼지는지 본다. 판매처 단추를 누르면 고른 옵션, 수량, 금액이 사용자 메시지로 남고 주문서 확인 뒤 결제 넘기기가 뜨는지 본다. 주문서에서 비서가 결제 단추를 누르지 않은 것을 확인하고, 결제 넘기기에서 "사지 않을래요" 를 누른다. 다른 카드에서 "취소" 를 누르면 단추가 꺼지고 새 답이 생기지 않는지 본다. 카드가 뜨지 않고 `NAVER_SHOPPING_PAGE_CHANGED` 가 나오면 그 profile 의 MCP 표준 오류 기록의 `prepare_offer` 와 `get_product_detail` 진단 줄을 본다
