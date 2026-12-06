# 대화로 하는 쇼핑 구매 기술 설계

스펙은 [`spec.md`](spec.md)(사용자 확인 2026-12-04)다. 이 문서는 스펙을 지금 코드와 맞춰 본 구조, 모듈 책임, PR 나눔과 검증 전략을 갖는다.
결정의 근거는 [ADR-20261202 / purchase-one-approval](../../../adr/ADR-20261202-purchase-one-approval.md) 가 갖는다.

## 요구사항 연결

| ID | PR | 해결 방법 |
| --- | --- | --- |
| REQ7 | PR1 | 주문서 채우기는 상품 탭을 열고 가격을 다시 본 뒤 claim 하고 그 탭을 비서에게 넘긴다. 그 승인이 살아 있는 동안 그 탭의 화면 조작은 "구매 탭 허락" 으로 카드 없이 돌고, 허락이 지키는 조건(승인한 상품 주소, 승인한 옵션과 수량, 주문서 화면에서는 어떤 조작도 하지 않음)만 코드가 본다. 비서가 `approval_resume` 을 부르면 플러그인이 주문서를 읽어 상품, 옵션, 수량, 금액을 승인과 맞춰 본다. 못 가면 비서가 멈춘 단계를 적어 넘기기 카드를 연다 |
| REQ1 | PR2 | 스킬이 "자주 산" 요청에서 지난 구매 내역 찾기를 먼저 부르고 고른 상품의 이름, 최근 구매가, 구매 날짜를 답에 쓰게 한다. 코드는 바꾸지 않는다 |
| REQ2 | PR2 | 상품 정보 보기의 가격비교 결과가 판매처 목록(판매처, 가격, 배송비, 네이버페이로 바로 사는지, 배송 표시, 상품 주소)을 낸다. 상품 결과에 사진 주소를 더한다. 비교와 기준별 최저가는 스킬이 정한다 |
| REQ10 | PR2 | 스킬과 기능 파일의 "검색 5번, 상세 5개" 한도를 지운다 |
| REQ3 | PR3 | 플러그인의 새 준비 도구 `prepare_offer` 를 Control Plane 이 대시보드의 준비 경로로 부르고, 결과를 공통 "상품 고르기" 카드(새 테이블 `product_offer`)로 남긴다. 웹이 서비스 이름을 모르는 카드로 그린다 |
| REQ6 | PR3 | "취소" 는 그 카드 줄을 `CANCELLED` 로 바꾸고 turn 을 열지 않는다 |
| REQ4 | PR4a, PR4b | 판매처 단추가 고른 값을 서버가 다시 계산해 사용자 메시지로 남기고 줄을 `CHOSEN` 으로 바꾼다. 맡은 쇼핑 담당이 `approval_resume` 을 부르면 Control Plane 이 준비, 승인, 채우기를 한 번에 연다. 주문서 확인이 통과하면 PR4a 는 지금 결제 넘기기 카드로 사람에게 결제를 넘기고, PR4b 는 결제수단 카드를 띄운다. 사람이 결제수단을 고르면 플러그인이 그 값을 주문서에 넣고 다시 읽어 맞을 때만 결제 단추를 누르고, 결제 비밀번호 화면을 넘기기 카드로 넘긴다 |
| REQ11 | PR4b | 플러그인의 `sheet` 가 주문서의 포인트와 등록된 결제수단을 함께 읽는다. Control Plane 이 승인 줄의 새 컬럼 `payment_plan` 에 결제수단 카드를 봉인하고 단계 `payment` 로 사람을 기다린다. 카드의 고르기 API 가 새 단계 `pay` 로 플러그인을 부른다. 읽지 못하거나 넣지 못하면 지금 결제 넘기기로 사람에게 결제를 넘긴다 |
| REQ8 | PR4a | 스킬과 도구 설명이 네이버 쇼핑의 모든 구매를 `prepare_offer` 로 연다. 모델의 `prepare_checkout` 호출은 카드 대신 "상품 고르기 카드로 연다" 는 거절로 끝난다 |
| REQ9 | PR4a, PR4b | 승인 금액은 단추의 예상 합계다. 채우기의 가격 재확인과 주문서의 포인트를 쓰기 전 주문 금액 비교가 1원이라도 큰 값을 막는다(PR4b 의 `pay` 도 넣은 뒤 다시 본다). 줄 잠금 아래 `OPEN` 에서 `CHOSEN` 으로 한 번만 바뀌고, 30분이 지나면 서버와 화면 모두 단추를 끈다 |
| REQ5 | PR4a, PR5 | 메인 비서가 `agent_delegate` 를 기다리지 않는 맡김(`wait: false`)으로 불러 바로 답을 끝낸다(PR4a). 맡긴 일 카드에 작업 이름과 지난 시간을 더하고, 쇼핑 담당이 단계마다 중간 안내 한 줄을 남기게 한다(PR5) |

## 책임과 경계

| 무엇 | 소유 | 하지 않는 것 |
| --- | --- | --- |
| 화면에서 길 찾기(단추 찾기, 내려 보기, 팝업 닫기, 옵션과 수량 고르기) | 비서 또는 쇼핑 담당. 범용 "내 브라우저" 도구 `browser_page_read`, `browser_page_act` | 플러그인이 정해 둔 순서로 누르지 않는다 |
| 구매 탭 허락의 판정 | Control Plane `mcp` 의 브라우저 도구 앞. 승인 줄은 `connector` 가 갖고, `mcp` 는 포트(`PurchaseTabGrants`)로 묻는다 | 서비스 이름을 모른다. 상품 주소와 주문서 주소의 모양은 플러그인 선언이 준다 |
| 허락한 단계를 카드 없이 누르는 실행, 사람 몫 단추(`human_only`) 누르기 | Control Plane `browser` 의 `BrowserPageActs` 와 판정 식(`page-read.js`). PR1 이 만들고 서비스 연결의 PR7 이 같은 길을 쓴다 | 비밀 칸(`secret`)에는 어떤 표시로도 넣지 않는다 |
| 가격 재확인, claim, 주문서 확인(상품, 옵션, 수량, 금액), 포인트와 결제수단 목록 읽기, 허락한 포인트와 결제수단 넣기와 다시 읽기, 결제 단추 누르기 | 네이버 쇼핑 플러그인의 `fill_checkout` | 주문서까지 가는 누르기를 하지 않는다. 주문서에서 결제수단 절 밖(쿠폰, 배송지)은 누르지 않는다 |
| 결제수단 카드의 저장, 수명, 고르기 | Control Plane `connector.approval`(승인 줄의 `payment_plan`) | 결제수단을 지어내지 않는다. 플러그인이 읽은 목록과 금액만 저장한다 |
| 승인 줄, ticket, 사람과 비서의 기다림, 결과 판정 | Control Plane `connector.approval`(지금 `ConnectorCheckoutOutcome`, `ConnectorApprovalResume`) | |
| 상품 고르기 카드의 저장, 수명, 고르기 | Control Plane `connector.offer`(새 하위 기능) | 판매처 정보를 지어내지 않는다. 플러그인 결과만 저장한다 |
| 카드 그리기와 예상 합계 다시 그리기 | 웹 `chat` 의 카드 | 금액을 서버에 보내지 않는다. 서버가 같은 식으로 다시 계산한다 |
| 비교 범위, "자주 산" 고르기, 지금 단계 한 줄 | 네이버 쇼핑 스킬과 도구 설명 | |

의존 방향은 지금과 같다. `mcp` 는 `connector` 를 포트로만 부르고, `connector.offer` 는 `connector.approval` 의 준비와 승인 경로를 부른다.
`browser` 는 승인 줄을 모른다. 허락을 판정한 `mcp` 가 `BrowserPageActs` 에 "카드 없이 하는 단계" 를 넘긴다(아래 "PR1 허락한 단계의 실행").

## 인터페이스와 데이터

### PR1 주문서 채우기를 둘로 나눈다

지금 `fill_checkout` 은 한 번에 상품 탭, 가격, "구매하기", 층의 옵션과 수량, "바로구매", 주문서 금액까지 간다(`connectors/naver-shopping/src/fill.ts`).
2026-12-02 실제 대화에서 좁은 화면의 "구매하기" 단추를 찾지 못해 이 순서가 멈췄다. 순서를 둘로 나누고 그 사이를 비서가 한다.

| 단계 | 언제 | 플러그인이 하는 일 | 결과 |
| --- | --- | --- | --- |
| `start` | 승인 직후(PR1 은 승인 카드, PR4 는 판매처 단추 뒤 첫 `approval_resume`) | 원문과 ticket 대조, 로그인 쿠키 확인, 상품 탭 열기, 가격 다시 계산(승인보다 크면 claim 없이 `NAVER_SHOPPING_PRICE_CHANGED`), claim | `{status: "NAVIGATE", tab}`. 탭을 남긴다 |
| `sheet` | 비서가 `approval_resume` 을 부를 때 | ticket 대조(claim 은 다시 쓰지 않는다), 그 탭이나 그 탭이 연 새 탭이 주문서인지, 주문서의 상품 번호, 옵션 글, 수량, 최종 결제 금액 읽기 | 맞으면 `{status: "ORDER_SHEET_READY", finalAmountKrw, tab}`, 주문서가 아니면 `{status: "NOT_SHEET", tab}`, 상품이나 옵션, 수량이 다르면 `{status: "SHEET_MISMATCH", tab}` |

- 단계는 지금 이어 가기의 `resume.step` 으로 받는다. `ActionWaiting.step` 에 `agent` 를 두고, 플러그인은 `readResume` 으로 `sheet` 를 받는다. 단계 칸은 문자열이라 단계 때문에 바뀌는 스키마는 없다.
- "구매하기" 와 "바로구매" 를 누르는 식(`PRESS_BUY`, `PRESS_BUY_NOW`, `chooseInLayer`)과 구매 단추 대기는 PR1 에서는 단계 없는 옛 요청을 위해 남기고, 그다음 배포에서 지운다(아래 "배포 순서와 호환"). 2026-12-05 에 지웠고, 단계 없는 요청과 옛 단계 `product` 도 `start` 로 돈다. 로그인 화면에서 멈추는 지금 동작(claim 전, `resume: {step: "product"}`)은 그대로다.
- 주문서의 옵션 글과 수량 칸은 아직 재지 않았다(기능 파일 "주문서 준비와 채우기" 의 실측 줄). 구현 PR 이 실제 주문서를 읽기 전용으로 재서 `src/fields.ts` 에 둔다. 읽지 못하면 `SHEET_MISMATCH` 가 아니라 아래 "읽지 못한 칸" 으로 다룬다.

**읽지 못한 칸.** 금액은 지금처럼 읽지 못하면 결과를 모르는 것(`UNKNOWN`)이다. 옵션 글이나 수량만 읽지 못하면 PR1 은 결제 넘기기 카드에 "옵션과 수량은 주문서에서 확인해 주세요" 를 더해 넘긴다. 결제는 사람이 하므로 사람이 화면에서 본다. PR4a 도 같다. PR4b 는 결제수단 카드를 띄우지 않고 결제 단추도 누르지 않으며 같은 넘기기로 사람에게 결제를 맡긴다. 이 갈래의 값은 플러그인 결과 `checked: {options: false}` 같은 칸으로 받는다. 칸 이름은 구현 계획에서 정한다.

### PR1 구매 탭 허락

승인 줄이 `WAITING` 이고 `ActionWaiting.step` 이 `agent` 이며 수명 안인 동안, 그 줄의 넘기기 탭(`handoff_tab`)에서 그 줄의 대화와 하위 작업이 부르는 화면 조작은 카드를 띄우지 않고 바로 돈다. 그 탭은 그 대화와 하위 작업의 탭 목록, 읽기, 사진에 남는다. 다른 대화와 다른 하위 작업에는 빠지고 닫지도 못한다. 탭이 없거나 번호가 바뀌면 같은 상품 주소로 새 탭을 여는 것은 이 허락 밖이라 승인 카드를 띄운다. 사람에게 넘기지 않으려고 새 탭을 열지 않는다.
판정은 `McpBrowserTabTools.act` 의 앞, 지금 `McpBrowserActPlan.refusal` 을 지난 뒤에 한다.

허락 밖의 조작은 두 갈래다. 주문서 주소(`checkout_pages`)에서의 조작과 승인한 상품 화면에서 아래 표가 막는 단계는 카드 없이 거절하고 모델에게 까닭을 준다. 그 밖의 탭과 화면, 승인 줄이 끝난 뒤의 조작은 지금처럼 승인 카드를 띄운다.

| 단계 | 허락 안에서 | 거절하는 경우와 글 |
| --- | --- | --- |
| 탭 주소 | 승인한 상품 주소(조회 글을 뗀 주소가 같음)일 때만 | 주문서 주소: "주문서에서는 아무것도 누르지 않는다. approval_resume 을 부른다". 그 밖의 주소는 거절하지 않고 지금처럼 카드를 띄운다 |
| 사람 몫이 아닌 누르기 | 그대로 누른다. 팝업 닫기, 옵션 열기, 옵션 칩, 수량 단추가 여기 든다 | 이름이 선언의 `avoid_labels` 와 맞으면 막는다(예: 장바구니) |
| 고르기 칸(`select`) | 고를 이름이 승인한 옵션 글 하나를 품을 때만 | "승인한 옵션이 아니다" |
| 글자 넣기 | 숫자 칸에 승인한 수량과 같은 글일 때만 | "승인한 수량이 아니다" |
| 사람 몫 단추(`human_only`) | 상품 주소에서 까닭이 `payment` 인 단추 하나만, 마지막 단계로. "구매하기", "바로구매" 가 여기 든다 | 그 밖의 사람 몫 요소. 비밀 칸은 지금처럼 카드 없이 거절한다 |

- 옵션 칩처럼 누르기로 고르는 옵션은 코드가 값을 알 수 없다. 그래서 막는 것은 고르기 칸과 글자 넣기뿐이고, 마지막 확인은 플러그인의 주문서 확인(`SHEET_MISMATCH`)이 한다. 웹 글에 속은 비서가 다른 옵션을 눌러도 주문서에서 멈춘다. 주문서의 옵션을 읽지 못하면 PR1 과 PR4a 는 사람에게 확인을 부탁하고 PR4b 는 결제 단추를 누르지 않는다("읽지 못한 칸").
- 결과에는 지금 조작 결과와 같은 칸에 `grant: "purchase"` 를 더해 비서가 카드 없이 돈 것을 안다. 실행 기록과 브라우저 카드는 지금 승인 조작과 같게 남는다.
- 허락은 저장하지 않는다. 판정마다 승인 줄을 읽는다. 승인 줄이 끝나면 다음 조작부터 지금처럼 카드를 띄운다.
- **탭 주소의 출처.** `PageRead` 는 호스트만 담으므로 판정은 그 탭의 CDP 대상 주소(`CdpTarget.url`, 지금 `BrowserPageActs.act` 가 탭을 찾을 때 읽는 값)의 전체 주소를 쓴다. 판정 뒤 실행 직전에 `BrowserPageActs` 가 같은 대상의 주소를 다시 읽어 판정 때와 같고 승인 지문의 문서와 같을 때만 단계를 한다. 그사이 탭이 다른 주소로 가면 하지 않는다.
- **주문서에서는 비서가 누를 것이 없다.** 지금 채우기도 "바로구매" 뒤 주문서에서는 아무것도 누르지 않고 금액만 읽어 사람에게 넘긴다(기능 파일 "주문서 준비와 채우기"). 배송지와 결제 수단은 그 계정의 기본값을 쓴다. 배송지, 결제 수단, 쿠폰, 선물하기를 비서가 바꾸면 주문서 확인(상품, 옵션, 수량, 금액)이 잡지 못하므로 주문서에서는 허락을 두지 않는다. PR4b 부터 결제수단은 사람이 결제수단 카드에서 허락한 값으로 플러그인이 바꾼다. 비서의 범용 조작에는 그 뒤에도 주문서 허락이 없다("PR4b 결제수단 카드"). 주문서에 사람이 해야 할 칸(동의 칸 등)이 있으면 `sheet` 단계가 결제로 가지 않고 넘기기로 사람에게 준다. 그런 칸이 있는지는 PR1 의 주문서 실측이 정한다.

**허락한 단계의 실행.** 지금 `BrowserPageActs.act` 는 승인 카드의 지문(`screen`)으로 돌고, 사람 몫 요소에서 멈춘다(`human_only` 이면 `STOPPED`). 허락 안의 조작은 이렇게 돈다.

1. `McpBrowserTabTools.act` 가 화면을 읽고 `McpBrowserActPlan.refusal` 을 지난 뒤 허락을 판정한다
2. 허락이 있으면 카드 대신 방금 읽은 화면의 지문으로 `BrowserPageActs.act` 를 바로 부른다. 새 인자 `allowHuman` 은 마지막 단계가 허락이 받은 사람 몫 단추일 때만 참이다
3. `BrowserPageActs` 는 `allowHuman` 이 참이면 마지막 단계의 사람 몫 요소를 판정 식 명령 `op: click` 에 `allow_human: true` 를 주어 누른다. 판정 식은 그 표시가 있을 때만 `human_only` 요소를 누르고, `secret` 입력란은 표시가 있어도 넣지 않는다. 직전에 다시 읽어 같은 요소일 때만 누르는 지금 규칙은 그대로다

이 PR1 에서 구매에 허락한 단추를 누르는 `allow_human` 을 도입한다. [서비스 연결 설계](../chat-service-connection/design.md#pr7-화면-조작과-작업-기록)의 범용 조작에서 만난 결제는 사람에게 넘긴다.

**선언.** 플러그인 `assistant.json` 의 `execution_guard` 에 `navigation: {checkout_pages, avoid_labels}` 를 더한다. `checkout_pages` 는 허락을 두지 않을 주문서 주소이고, [서비스 연결 설계](../chat-service-connection/design.md) 의 "PR7 플러그인 결제 화면" 이 정한 `https://` 주소 앞부분 목록과 같은 값이고, PR1 이 먼저 만들면 그 PR7 은 이 칸을 쓴다. `avoid_labels` 는 단추 이름 낱말 목록이다. 대시보드 plugin 은 모양만 검사한다.

**멈출 때.** 비서가 주문서에 닿지 못하면 `approval_resume` 에 `stuck`(비서가 쓴 한 줄, 200자까지)을 넣어 부른다. Control Plane 은 플러그인을 부르지 않고 그 줄에 `UNEXPECTED_PAGE` 넘기기를 연다. 카드에는 `stuck` 이 "비서의 설명" 으로 보이고 탭은 열린 채다. 모델이 쓴 글이라 승인 줄의 새 컬럼 `handoff_note` 에 중간 안내처럼 봉인해 둔다. 넘기기 하나에 한 줄이라 본체 컬럼이다. 줄은 `WAITING`, 단계는 `agent` 그대로다.
사람이 "다 했어요" 를 누르거나 입력창으로 답하면 비서가 `approval_resume` 을 다시 부르고 `sheet` 로 간다. 다른 판매처로 하자면 비서가 이 승인을 끝내고(`approval_resume` 의 `end: true`) 새 카드를 띄운다. 스킬이 "묻기 전에 다른 판매처로 채우지 않는다" 를 갖는다.

**`approval_resume` 이 고르는 줄.** PR4a 에서 선택 인자 `offer`(카드 공개 번호)를 더한다. 맡김의 `task` 에 카드 번호가 들어 쇼핑 담당이 그 번호를 넣는다. `offer` 가 있으면 그 카드의 승인 줄(없으면 새로 연다)만 본다. 없으면 지금처럼 그 대화에서 가장 최근의 `WAITING` 줄을 먼저 보고, 없을 때 승인 줄이 없는 가장 최근의 `CHOSEN` 카드를 본다. 여러 카드가 동시에 `CHOSEN` 이어도 카드마다 승인 줄이 따로라 서로 섞이지 않는다.

**깨우기.** 승인 카드로 시작한 `start` 가 `NAVIGATE` 로 끝나면 지금 범용 승인 카드의 자동 turn([ADR-20261201 / browser-approval-wake](../../../../backend/docs/adr/ADR-20261201-browser-approval-wake.md) 의 `BrowserApprovalWake`)과 같은 길로 그 대화의 turn 을 연다. 입력은 Control Plane 이 정한 글이고 탭 번호와 승인한 상품, 옵션, 수량을 담는다. 사람이 없는 트리에서는 열지 않는다(시작부터 사람이 연 대화뿐이다).

### PR2 판매처 목록과 사진

- 상품 정보 보기의 `catalog` 결과가 `sellers: [{store, price_krw, shipping_fee_krw, naver_pay_buy, delivery_badge, url}]` 를 낸다. 가격비교 화면이 받은 판매처 요청의 응답을 읽는다. 상품 화면의 상품 요청을 읽는 지금 방식(기능 파일 "상품 화면이 따로 부르는 요청")과 같고, 요청을 새로 보내지 않는다. 어느 응답인지와 칸 위치는 구현 PR 이 읽기 전용으로 재서 `src/fields.ts` 에 둔다. 읽지 못하면 지금처럼 `offers_unknown` 이고, 도구 설명이 비서에게 `browser_page_read` 로 가격비교 화면을 읽게 한다.
- `naver_pay_buy` 는 주소가 `store` 갈래(스마트스토어, 브랜드스토어)일 때만 참이다. 그 밖의 판매처는 가격과 링크만 보인다(스펙 범위 밖 줄).
- `store` 와 `catalog` 결과에 `image_url` 을 더한다. 상태 JSON 의 대표 사진 칸이고 `https` 주소일 때만 낸다.
- 이 읽기는 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 의 "화면 탐색" 이 아니라 화면이 받은 데이터 응답을 읽는 지금 읽기 도구의 넓힘이다. 선택자를 더하지 않는다. 카드의 단추 금액은 이 값이 아니라 PR3 의 판매처별 상품 화면 다시 읽기에서 온다.

**지난 구매의 옵션.** 지난 구매 내역 찾기는 옵션을 주지 않는다. 코드로 더하지 않고 스킬이 정한다. 비서는 상품명에서 옵션을 짐작하고, 사이트 기본 목록을 없앤 작업(브랜치 `jon890/unblock-sites`)이 배포된 뒤에는 필요할 때 `browser_page_read` 로 그 주문의 결제 상세를 읽어 옵션 글을 짐작할 수 있다. 어느 쪽이든 그 값은 카드의 미리 고른 값일 뿐이고 사용자가 카드에서 바꾼다(스펙 DECISION20). 결제 상세 화면의 칸을 플러그인 코드로 맞추지 않는다. [플러그인 안전 경계](../../../adr/ADR-20261129-plugin-safety-boundary.md)

### PR3 상품 고르기 카드

**만드는 길.** 플러그인의 새 도구 `prepare_offer`(`READ`, `attended_only`)를 선언의 `execution_guard.offer_tool` 로 둔다. 모델이 부르면 지금 `prepare_checkout` 처럼 hook 이 Control Plane 에 묻고, Control Plane 이 대시보드 준비 경로(`POST /api/connectors/<id>/prepare`)로 그 도구를 한 번 부른다. 결과를 검사해 카드 줄을 만들고 모델에는 "카드를 띄웠다" 는 결과를 준다(`ConnectorFinancialIntake` 의 준비 가로채기와 같은 자리).

**시간 제한(2026-12-03 구현 정정).** 판정 hook(fos-ctx)은 정책 답을 3초만 기다리는데 판매처 여러 곳을 다시 읽으면 넘는다. 그래서 대시보드가 이름 대응에 카드 도구를 `offer_tools` 로 적고, fos-ctx 는 그 호출만 25초(Hermes hook 상한 30초 안)까지 기다린다. Control Plane 의 offer 준비 HTTP 는 22초, 대시보드는 20초로 묶는다. 플러그인은 판매처를 차례로 읽다 14초가 지나면 남은 곳을 읽지 않고 읽은 판매처까지만 카드에 넣는다. 답을 미리 주고 뒤에서 카드를 만드는 비동기 방식은 모델이 실패를 모르고 카드 상태가 늘어 버렸다(코디네이터 대리 결정 2026-12-03).

`prepare_offer` 의 입력과 결과는 아래와 같다. 꼴은 `{v: 1}` 이고 Java 와 Python 이 같은 사례 표로 검사한다(지금 `checkout-snapshot-v1.json` 과 같은 방식).

| 칸 | 입력(모델) | 결과(플러그인) |
| --- | --- | --- |
| 상품 | `title` 짐작, 선택 `last_purchase: {amount_krw, paid_at}` | `title`, `image_url`, `last_purchase`(입력 그대로, 화면에 "지난 구매" 로만 보임), `compare_url`(가격비교 주소, 있으면) |
| 판매처 | 바로 살 판매처 주소 목록, 선택 가격비교 주소 | 바로 사는 판매처마다 상품 화면을 다시 읽은 `{store, url, price_krw, options: [{name, values: [{label, extra_krw, sold_out}]}], options_unknown, shipping: {fee_krw, free_over_krw}, regional_extra}`. 가격비교 주소가 있으면 그 화면의 나머지 판매처 `{store, price_krw, url}` |
| 미리 고른 값 | 선택 `defaults: {options: [글], quantity}` | 그대로 |

- 판매처 단추의 금액은 모두 플러그인이 다시 읽은 값이다. 모델이 준 값은 `last_purchase` 와 미리 고른 값뿐이고 금액 계산에 쓰지 않는다.
- 카드 하나의 바로 사는 판매처는 8곳까지다. 화면 한 장에 단추가 넘치지 않게 하는 카드의 모양 한도이고, 비교 범위(스펙 DECISION1)는 모델이 글로 정한다.
- 옵션을 읽지 못한 판매처(`options_unknown`)는 단추 없이 가격과 링크만 보인다. 바로 살 수 없는 판매처와 같은 꼴이다.

**저장.** 새 테이블 `product_offer` 다. 카드는 승인 줄이 생기기 전에 생기고, 승인 줄 없이 끝나거나(취소, 30분) 승인 줄 하나를 낳아 수명이 승인 줄과 다르다([`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 "테이블을 추가하는 기준"). `connector_action` 에 두면 준비 결과의 원문 대조가 고르기 전에는 정해지지 않아 승인 틀을 바꿔야 한다.

| 칸 | 뜻 |
| --- | --- |
| `public_id`, `user_id`, `conversation_id`, `origin_execution_id`, `connector_id`, `binding_id` | 지금 승인 줄과 같은 뜻 |
| `snapshot` | 위 결과를 봉인한 JSON. 지난 구매가가 사용자의 구매 기록이라 실행 인자처럼 봉인한다 |
| `status` | `OPEN`, `CHOSEN`, `CANCELLED`, `EXPIRED`, `FOLDED`. 같은 대화에 새 카드가 생기면 대화 줄을 먼저 잠그고 수명 안의 `OPEN` 만 `FOLDED` 가 된다 |
| `expires_at` | 만든 때부터 30분(스펙 DECISION21) |
| `choice` | 고른 판매처 번호, 옵션 글, 수량, 계산한 예상 합계. `CHOSEN` 일 때만 |
| `action_id` | 고른 뒤 열린 승인 줄. 하나뿐이다 |

**예상 합계.** `(price_krw + 고른 옵션의 extra_krw 합) × 수량 + 기본 배송비` 이고, 배송비는 `free_over_krw` 가 있고 상품 금액이 그 이상이면 0 이다. 지금 `prepare_checkout` 의 식과 같다. `extra_krw` 가 `null` 이면 0 으로 보고 카드에 "옵션 추가 금액은 주문서에서 확인돼요" 를 보인다(표준옵션의 지금 규칙). 웹은 그리기만 하고, 서버가 고를 때 `snapshot` 으로 다시 계산한다. 웹과 서버가 같은 사례 표를 검사한다.

**옵션 칸 모양(스펙 DECISION20).** 옵션 묶음은 판매처들의 묶음 이름별로 합치고, 값은 이름별로 합친다. 판매처 단추는 그 판매처의 모든 묶음에 고른 값과 같은 이름의 값이 있고 품절이 아닐 때만 눌린다. 그 판매처에 없는 묶음은 그 판매처에서 보지 않는다. 수량은 하나이고 1에서 99다.

**API.** 카드 조회는 지금 대화 카드 목록처럼 대화의 답 아래에 묶는다. 쓰기는 둘이다.

| 요청 | 하는 일 |
| --- | --- |
| `POST /api/product-offers/{id}/choose` `{seller, options, quantity}` | 주인과 대화를 보고 대화 줄을 먼저 쓰기 잠근 뒤 카드 줄을 잠그고, 그때 다시 읽은 상태가 `OPEN` 이고 수명 안일 때만 고른다. 접힌 카드는 거절한다. PR3 은 그 판매처로 지금 준비 경로를 불러 지금 승인 카드(`PENDING`)를 연다. PR4 는 아래 "PR4 단추 한 번" 이다 |
| `POST /api/product-offers/{id}/cancel` | 대화 줄을 쓰기 잠근 뒤 다시 읽은 상태가 `OPEN` 이면 `CANCELLED`. turn 을 열지 않는다 |

**카드 그리기.** 웹의 새 카드 `product-offer-card` 는 지금 카드 틀(서비스 연결 설계 "PR5 카드 틀과 이름")에 넣고 서비스 이름을 모른다. 사진은 `referrerPolicy="no-referrer"` 로 그리고 읽지 못하면 자리를 비운다. 30분 뒤에는 서버 시각(`expires_at`)으로 단추를 끄고 "다시 찾아 달라고 말씀해 주세요" 를 보인다. 접힌 카드는 판매처 단추를 끄고 "새 카드에서 골라 주세요." 를 보인다. 카드가 떠도 옆 패널을 열지 않는다(스펙 DECISION10).

### PR4 단추 한 번

PR4 는 크기 때문에 둘로 나눈다(아래 "PR 나눔과 크기"). PR4a 는 판매처 단추부터 주문서 확인까지이고 결제는 지금 결제 넘기기 카드로 사람이 한다. PR4b 는 결제수단 카드와 결제 단추 누르기를 더한다. PR4a 만 배포된 동안에는 비서가 결제수단을 고르지 않고 사람이 주문서에서 고르고 결제하므로 스펙 DECISION22 를 어기지 않는다.

**PR4a 고르기부터 주문서 확인까지**

1. **고르기.** `choose` 가 한 트랜잭션에서 줄을 `CHOSEN` 으로 바꾸고 `choice` 를 적은 뒤, 서버가 만든 글 "○○, 옵션, 수량, 18,900원으로 주문 진행해 주세요" 를 사용자 메시지로 넣는다. 그 메시지의 turn 입력 앞에는 Control Plane 이 정한 안내 한 줄(카드 번호, 카드를 띄운 에이전트)을 둔다
   답변이 진행 중이면 서버가 선택을 거절하고 카드를 열어 둔다. 화면에서 답변이 끝나면 다시 눌러 달라고 안내한다(코디네이터 결정 2026-12-04).
2. **맡김.** 메인 비서가 그 에이전트에게 `agent_delegate` 를 `wait: false` 로 맡기고 짧게 답한다. `wait` 는 새 선택 인자이고 기본은 지금 동작(`delegate-wait-max` 까지 기다림)이다. 카드를 띄운 에이전트가 메인 비서 자신이면 자기 turn 에서 진행한다. 그때는 그 turn 동안 다른 말을 받지 못한다. 쇼핑 플러그인은 쇼핑 담당에게 붙이는 것이 지금 안내다
3. **시작.** 쇼핑 담당이 `approval_resume` 을 부른다. 그 대화에 `CHOSEN` 이고 승인 줄이 없는 카드가 있으면 Control Plane 이 `choice` 로 준비 경로(`prepare_checkout`)를 부르고, 요약의 예상 합계가 `choice` 의 합계 이하이면 그 줄을 승인한 것으로 만들고 바로 `start` 를 돌린다. 크면 승인 줄을 `FAILED`(`purchase_amount_changed`)로 끝내고 두 금액을 돌려준다. 스킬이 새 금액을 알리고 새 카드를 띄운다
4. **길 찾기.** PR1 과 같다. 쇼핑 담당이 허락 안에서 주문서까지 간다
5. **주문서 확인.** `approval_resume` 의 `sheet` 가 통과하면 지금(PR1)처럼 결제 넘기기 `PAYMENT` 를 연다. 사람이 주문서에서 결제수단을 고르고 결제한다. 넘기기가 닫히면 지금 맡긴 일 규칙대로 다음 turn 이 그 카드에 묶이고, 에이전트가 `check_shopping_order` 를 불러 대화 맨 아래 새 답으로 알린다. PR4a 만 배포된 동안 스킬의 짧은 답은 "진행할게요. 주문서를 채우면 결제는 직접 해 주시도록 넘겨드릴게요" 처럼 쓴다. 스펙 DECISION17 의 "결제수단을 여쭤볼게요" 는 PR4b 가 스킬 문구를 바꾼다

- 주문서 승인 카드는 생기지 않는다. 승인은 `choose` 의 사용자 행동이고, 승인 줄의 `approved_at` 은 고른 시각이다.
- 네이버 쇼핑 구매는 모두 상품 고르기 카드로 연다(스펙 DECISION9). 선언의 `prepare_checkout` 은 모델 도구 목록에서 빼고 Control Plane 만 부른다. 허용 범위는 이 PR4a 에서 도입하는 `control_plane_only` 정책으로 판정한다.

**PR4b 결제수단 카드**

1. **읽기.** `sheet` 단계가 상품, 옵션, 수량을 맞춘 뒤 같은 호출에서 주문서의 결제수단 절을 읽어 결과에 `payment` 를 더한다. 포인트를 쓰기 전 주문 금액이 승인 금액보다 크면 지금처럼 결제로 가지 않고 `purchase_amount_changed` 로 끝낸다(스펙 DECISION26)
2. **카드.** Control Plane 이 `payment` 를 검사해 승인 줄의 새 컬럼 `payment_plan` 에 봉인하고, 줄을 `WAITING` 그대로 두고 단계만 `payment` 로 바꾼다. 쇼핑 담당의 `approval_resume` 결과는 "결제수단 카드를 띄웠다. 사람이 고르면 이어 간다. turn 을 마친다" 다
3. **고르기.** 사람이 카드 단추를 누르면 고르기 API 가 행 잠금 아래 단계가 `payment` 이고 수명 안일 때만 한 번 받는다. "이 조합으로 결제" 는 고른 값을 `payment_plan.choice` 에 적고 `WAITING` 에서 `EXECUTING` 으로 바꾼 뒤 새 ticket 으로 단계 `pay` 를 돌린다. 비서를 거치지 않는다. 지금 이어 가기의 `begin` 이 보는 검사(연결과 선언의 `validateLocked`, 구매 차단 스위치 `gate.requireOpen`, 같은 의도의 실행 `conflicts`, 사람이 브라우저를 쥐었는지 `browsers.held`)를 같은 자리에서 모두 거친다. 관리자가 플러그인을 끄면 이 검사가 결제를 막는다
4. **넣기와 결제.** 플러그인의 `pay` 가 주문서 탭에서 상품, 옵션, 수량과 포인트를 쓰기 전 주문 금액을 다시 읽어 카드를 만들 때와 같은지 본다. 같으면 포인트 사용 금액을 넣고 결제수단을 고른 뒤 다시 읽어, 포인트 사용 금액과 고른 결제수단의 이름, 청구될 금액이 `choice` 와 같은지 본다. 같으면 아래 "결제 직전 확인" 을 받은 뒤에만 결제 단추를 한 번 누른다. 포인트로 전액을 내는 조합(`choice` 의 결제수단이 빔)이면 포인트를 넣고 다시 읽어 맞춘 뒤 결제 단추를 누르지 않고 `{status: "POINTS_READY", tab}` 으로 끝낸다(스펙 DECISION28). 결제 단추를 누른 뒤 주문 완료 화면이 바로 뜨면 `{status: "ORDER_DONE", tab}` 이다. 누른 뒤 결제 비밀번호나 결제 인증 화면이면 `{status: "PAYMENT_AUTH", tab}` 이고 Control Plane 은 새 넘기기 `PAYMENT_AUTH`(안내 글 "내 브라우저에서 결제 비밀번호를 넣어 주세요")를 연다. 결제 단추를 누른 뒤 결과를 모르면 지금처럼 `UNKNOWN` 과 탭 확인이다
5. **결과.** PR4a 의 5 와 같다. `payment_context` 는 결제 넘기기 줄 대신 `PAYMENT_AUTH` 넘기기 줄에서도 찾는다(`ConnectorPaymentContexts`, 두 넘기기 모두 `SUCCEEDED` 줄에 연다). 맥락에는 포인트를 쓰기 전 주문 금액과 청구될 금액을 함께 담고, 주문 확인은 결제 내역의 금액 후보가 둘 가운데 하나와 같으면 맞은 것으로 본다. 결제 내역이 어느 금액을 보이는지는 실제 결제 전이라 가설이다

`sheet` 결과의 `payment` 꼴은 아래와 같다. 꼴은 `{v: 1}` 이고 Java 와 TypeScript 가 같은 사례 표로 검사한다(지금 `checkout-snapshot-v1.json` 과 같은 방식).

| 칸 | 뜻 |
| --- | --- |
| `order_total_krw` | 포인트를 쓰기 전 주문 금액. 주문서의 "총 주문금액" 이다. 승인 금액과 비교하는 값이다 |
| `points` | `{usable_krw}`. 주문서에 보인 쓸 수 있는 포인트. 포인트 칸이 없으면 `null` |
| `methods` | `[{id, label, default}]`. 네이버페이에 등록한 간편결제 수단(카드, 계좌, 네이버페이 머니)만 담는다. `id` 는 플러그인이 다시 고를 때 쓰는 화면 안 식별자이고 화면 밖 뜻이 없다. `label` 은 주문서에 보인 이름이고, 카드 번호는 주문서의 가린 꼴(끝 네 자리 이하)보다 더 담지 않는다. `default` 는 주문서에 기본으로 골라진 수단 하나만 참이다. `ambiguous` 는 주문서에 같은 이름의 수단이 더 있으면 참이다 |
| `unreadable` | 읽지 못했으면 참이고 나머지 칸은 비어 있다 |

- **미리 고른 조합(스펙 DECISION23).** Control Plane 이 `payment_plan.defaults` 를 정한다. 포인트는 `min(usable_krw, order_total_krw)`, 결제수단은 `default` 인 수단이다. 포인트로 전액을 내면 결제수단은 비운다. 청구될 금액은 `order_total_krw − 포인트` 다. 웹은 그리기만 하고, 고를 때 서버가 같은 식으로 다시 계산한다.
- **대화로 다른 조합을 말할 때(스펙 DECISION24).** 쇼핑 담당은 카드를 띄운 뒤 turn 을 마쳤으므로 그 말은 메인 비서가 받는다. `approval_resume` 은 호출한 실행의 대화로 줄을 고르는 Control Plane 도구라, 메인 비서가 다시 맡기지 않고 직접 선택 인자 `payment: {points_krw, method}` 를 넣어 부른다. 스킬과 도구 설명이 이 쓰임을 적는다. 단계가 `payment` 일 때만 받는다. `method` 는 `methods` 의 `label` 하나와만 같아야 하고(`ambiguous` 인 수단은 거절한다), 포인트는 0 이상이며 `usable_krw` 와 주문 금액 이하여야 한다. 맞으면 `payment_plan.defaults` 만 바꾸고 플러그인을 부르지 않는다. 웹 카드는 바뀐 `defaults` 로 칸을 다시 채우고(사람이 먼저 바꾼 칸도 덮는다), 칸 옆에 "비서가 대화에 맞춰 바꿨어요" 표시를 둬 사람이 알아채게 한다. 이 표시를 위해 `payment_plan.defaults` 에 바꾼 쪽(`source: "agent"`)을 적는다. 다르면 거절하고 읽은 목록을 결과로 돌려준다. 결제는 사람이 카드에서 누를 때만 한다.
- **고르기 API.** `POST /api/v1/connector-actions/{actionId}/payment` `{choice, pointsKrw, methodId}` 이고 `choice` 는 `PAY`, `MANUAL`, `STOP` 이다. 주인과 단계, 수명을 본다. `PAY` 는 포인트가 0 이상이고 `usable_krw` 와 주문 금액 이하이며, 남은 금액이 있으면 `methodId` 가 `methods` 의 하나이고, 포인트로 전액을 내면 `methodId` 가 비어 있을 때만 받는다. 서버는 고른 수단의 `id` 와 `label` 을 함께 `choice` 에 적고 청구될 금액을 다시 계산한다. 결과 상태는 아래 "결제수단 단계의 끝" 표가 갖는다.
- **카드 그리기.** 웹의 새 카드 `payment-method-card` 는 지금 카드 틀에 넣고 서비스 이름을 모른다. 넘기기 카드와 같은 자리(맡긴 일이면 그 맡긴 일 카드의 "확인 필요", 아니면 대화의 카드 목록)에 뜬다(스펙 DECISION18, DECISION27). 수명은 승인 줄의 `expires_at` 이고, 지나면 단추를 끄고 "다시 찾아 달라고 말씀해 주세요" 를 보인다.
- **결제수단 식별.** `id` 는 주문서를 다시 그리면 다른 수단을 가리킬 수 있다. 플러그인은 `id` 로 고른 뒤 다시 읽은 고른 수단의 이름이 `choice.label` 과 같을 때만 믿고, 다르면 `PAYMENT_UNSET`(`mismatch`)이다. 주문서에 보인 이름(가린 카드 번호 포함)이 같은 수단이 둘 이상이면 이름으로도 실제 수단을 구분할 수 없다. 주문서 차례는 다시 그리면 바뀔 수 있어 쓰지 않는다. 그래서 플러그인은 그 수단들에 `ambiguous: true` 를 붙이고, Control Plane 은 그 수단을 카드에서 고를 수 없게 그리며(고르기 API 와 `approval_resume` 의 `payment` 도 거절) 기본 수단이 그중 하나면 결제수단 칸을 비운다. 사용자는 다른 수단을 고르거나 "직접 고를게요" 로 주문서에서 고른다.
- **읽지 못하거나 넣지 못할 때(스펙 DECISION25).** `payment.unreadable` 이거나 고를 수 있는 결제수단과 포인트가 모두 없거나, 포인트로 다 내지 못하는데 등록 결제수단이 없으면 카드 없이 지금 결제 넘기기 `PAYMENT` 를 열고 `handoff_note` 에 "결제수단을 읽지 못했어요. 주문서에서 직접 골라 결제해 주세요" 를 둔다. `pay` 가 결제 단추를 누르기 전에 멈추면(카드 뒤 상품이나 주문 금액이 바뀜, 칸을 찾지 못함, 넣은 뒤 다시 읽은 값이 다름) `{status: "PAYMENT_UNSET", reason, tab}` 이고, 같은 넘기기에 "결제수단을 주문서에 넣지 못했어요. 주문서에서 확인하고 결제해 주세요" 를 둔다. `reason` 은 정해 둔 낱말(`sheet_changed`, `not_found`, `mismatch`)이다. 주문 금액이 승인 금액보다 커졌으면 넘기지 않고 `purchase_amount_changed` 로 끝낸다. 포인트를 넣다 멈춰 주문서에 일부만 들어갔어도 사람이 결제 전에 주문서에서 본다.
- **주문서에서 누르는 곳.** 플러그인은 결제수단 절의 포인트 칸과 결제수단 고르기, 결제 단추만 누른다. 칸 위치는 아직 재지 않았다. 구현 PR 이 사용자의 실제 계정 확인 절차로 재서 `src/fields.ts` 에 두고, 그 전에는 찾지 못하면 위 `PAYMENT_UNSET` 으로 사람에게 간다. 이 칸들을 비서의 범용 조작이 아니라 플러그인에 두는 까닭은 아래 결정 DECISION16 이 갖는다.
- **금액 읽기.** 지금 규칙("총 주문금액" 과 결제수단 절 머리의 금액이 같을 때만 최종 금액)은 포인트를 쓰면 맞지 않는다. PR4b 부터 "총 주문금액" 은 포인트를 쓰기 전 주문 금액이고, 결제수단 절 머리의 금액은 청구될 금액이다. 둘의 차이가 읽은 포인트 사용 금액과 같을 때만 세 값을 믿는다. 계정 설정으로 포인트가 미리 들어간 주문서도 같은 식으로 읽는다. 스토어 적립금처럼 카드에 없는 적립금이 기본으로 들어간 주문서는 그 차이가 포인트 사용 금액과 달라 세 값을 믿지 못하므로, 결제수단 카드 없이 늘 사람에게 결제를 넘긴다. 결제가 비서 쪽으로 가는 길만 닫히는 안전한 쪽이라 PR4b 는 적립금 칸을 읽지 않는다. `sheet` 와 `pay` 결과의 `finalAmountKrw` 는 늘 포인트를 쓰기 전 주문 금액이고, Control Plane(`ConnectorCheckoutOutcome`)은 이 값을 승인 금액과 비교하며 `payment.order_total_krw` 와 같은지도 본다. 다르면 결과를 모르는 것으로 본다. 청구될 금액은 `chargeKrw` 로 따로 받는다.
- **결제 직전 확인.** 고른 조합은 ticket 의 서명 대상(`argsSha256`)에 들지 않고, `pay` 는 claim 을 다시 쓰지 않는다. 그래서 플러그인은 결제 단추를 누르기 직전에 Control Plane 의 claim 경로에 결제 확인(`phase: "pay"`, 이어 가기 칸의 조합 digest)을 한 번 보낸다. Control Plane 은 행 잠금 아래 줄이 `EXECUTING` 이고 단계가 `pay` 이며 digest 가 `payment_plan.choice` 와 같고 `payment_plan.pay_confirmed_at` 이 비었을 때만 그 칸을 적고 통과시킨다. 같은 요청을 다시 보내거나 다른 조합이면 거절하고 플러그인은 누르지 않는다. 승인 하나에 claim 한 번은 그대로이고, 결제 확인은 결제 단추 한 번을 지키는 별도 한 번이다.
- **이어 가기 칸.** `pay` 는 `resume: {step: "pay", tab, payment: {points_krw, method_id, method_label, charge_krw, order_total_krw}}` 로 간다. 카드를 만들 때 읽은 주문 금액을 함께 보내 플러그인이 다시 읽은 값과 맞춰 본다. 대시보드 plugin 의 이어 가기 검사(`connector_guard_validation.py`)와 플러그인의 `readResume` 이 단계 `pay` 와 이 칸을 받게 넓히고, 이어 가기 칸 길이 상한(512바이트)은 그대로 둔다. 결제수단 이름이 길어 넘으면 `method_label` 을 상한 안에서 자르지 않고 카드 없이 결제 넘기기로 간다.
- **결제수단 단계의 끝.** 아래 경우마다 줄은 대기에서 벗어난다. 대기(`WAITING`, 단계 `payment`)로 둔 채 넘기기를 열면 사람이 닫은 뒤 이어 가기가 단계 `payment` 를 플러그인에 보내고, 30분 정리가 비밀번호를 넣는 중인 줄을 끝내므로 그렇게 두지 않는다.

| 경우 | 줄 상태 | `result_text` | 넘기기 | 비서에게 |
| --- | --- | --- | --- | --- |
| 결제수단 카드를 띄움 | `WAITING`, 단계 `payment` | 비서 안내(지금 단계 `agent` 와 같은 칸) | 없음 | `approval_resume` 결과로 "카드를 띄웠다" |
| 읽지 못함, "직접 고를게요"(`MANUAL`), 넣지 못함(`PAYMENT_UNSET`) | `SUCCEEDED` | 지금 `PAYMENT_HANDOFF` 꼴(`finalAmountKrw` 는 포인트를 쓰기 전 주문 금액, `expectedTotalKrw`) | `PAYMENT`, `handoff_note` 에 경우별 안내 | 넘기기가 닫히면 지금 규칙대로 다음 turn |
| 결제 단추를 누르고 비밀번호 화면(`PAYMENT_AUTH`) | `SUCCEEDED` | `{status: "PAYMENT_AUTH_HANDOFF", message, finalAmountKrw, chargeKrw, expectedTotalKrw}` | `PAYMENT_AUTH` | 같음 |
| 포인트를 쓰기 전 주문 금액이 승인보다 큼 | `FAILED`(`purchase_amount_changed`) | 지금 오류 계약 꼴 | 없음 | 자동 turn 으로 결과를 전하고 스킬이 새 카드를 띄운다 |
| "그만두기"(`STOP`) | 지금 `end` 와 같은 끝(`endLocked`, 전달 표시 없이) | 지금과 같음 | 없음 | 자동 turn 으로 결과를 전하고 비서가 "그만뒀어요" 를 답한다 |
| 포인트로 전액(`POINTS_READY`) | `SUCCEEDED` | 지금 `PAYMENT_HANDOFF` 꼴 | `PAYMENT`, `handoff_note` 에 "포인트를 넣어 두었어요. 주문서에서 결제 단추를 눌러 주세요" | 넘기기가 닫히면 지금 규칙대로 다음 turn |
| 결제 단추를 누른 뒤 바로 주문 완료(`ORDER_DONE`, 계정의 비밀번호 생략 설정) | `SUCCEEDED` | `{status: "PAYMENT_DONE", message, finalAmountKrw, chargeKrw, expectedTotalKrw}` | 없음 | 자동 turn 으로 결과를 전하고 에이전트가 `check_shopping_order` 로 알린다. `payment_context` 는 이 줄에서도 찾는다 |
| 결제 단추를 누른 뒤 결과 모름 | `UNKNOWN` | 지금과 같음 | `TAB_CHECK` | 지금과 같음 |

- 단계가 `payment` 인 줄에 비서가 `approval_resume` 을 부르면, 지금의 "사람이 다 했어요 를 눌렀는가" 판단(`NOT_YET`)보다 먼저 갈라 "결제수단 카드를 기다린다" 를 돌려준다. `payment` 인자와 `end` 만 받고 플러그인을 부르지 않는다.
- 승인 줄이 끝나지 않은 동안(단계 `agent`, `payment`, `pay` 실행 중) 그 줄의 탭이 주문서 주소(`checkout_pages`)이면 그 탭의 범용 쓰기는 카드 없이 거절한다. 결제수단 카드를 기다리는 사이 비서가 주문서의 배송지와 쿠폰을 바꾸면 `pay` 의 확인이 잡지 못하기 때문이다. PR1 은 이 거절을 단계 `agent` 의 허락 판정 안에만 두었으므로 PR4b 가 단계 `payment` 와 실행 중까지 넓힌다. 줄이 끝난 뒤(결제 넘기기 뒤)는 [서비스 연결 설계](../chat-service-connection/design.md#pr7-플러그인-결제-화면) "PR7 플러그인 결제 화면" 의 규칙 그대로다.
- 결제 단추 식은 주문서 탭에서 `pay` 단계의 확인을 모두 통과한 뒤 한 곳에서만 한 번 부른다. 지금 `tests/checkout-guard.test.ts` 의 "결제 선택자는 소스에 없다" 는 "결제 식은 `pay` 의 확인 뒤 한 곳에서만 부른다" 로 바뀐다.
- 비서는 결제 비밀번호 칸에 글자를 넣지 않는다. 판정 식이 `secret` 입력란에 넣지 않는 지금 규칙 그대로다(스펙 DECISION22).

### PR5 진행 표시

- 맡긴 일 카드는 이미 시작 시각(`startedAt`)과 마지막 중간 안내 한 줄(`TaskCardProgress.text`)을 갖는다([휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 "맡긴 일 카드의 상태 모델"). 웹 카드에 "N분째" 를 더한다. 1분마다 다시 그리고 서버를 부르지 않는다.
- "지금 단계" 는 쇼핑 담당이 도구 사이에 남기는 중간 안내다(스펙 DECISION19). 스킬이 단계가 바뀔 때 "팝업 닫는 중", "결제 비밀번호 기다리는 중" 같은 한 줄을 쓰게 한다. 코드에 단계 목록을 두지 않는다.
- 작업 이름(예: "두유 주문")은 지금 카드에 없다. 카드는 맡은 에이전트 이름만 보인다. `agent_delegate` 에 선택 인자 `title`(30자까지)을 더하고, 맡긴 실행 줄의 새 컬럼 `task_title` 에 중간 안내처럼 봉인해 둔다. 실행 하나에 값 하나라 본체 컬럼이다. 카드는 `title` 이 있으면 그것을, 없으면 지금처럼 에이전트 이름을 보인다. 스킬이 짧은 작업 이름을 넣게 한다
- 대화 머리의 맡긴 일 한 줄은 지금 그대로 센다. 옆 패널을 저절로 열지 않는다.

## 실패와 일관성

- **한 카드 한 승인.** `choose` 는 줄 잠금 아래 `OPEN` 에서 `CHOSEN` 으로 한 번만 간다. 승인 줄은 `action_id` 가 빈 줄에서만 만들고 같은 잠금 아래 적는다. 같은 카드로 주문서를 두 번 채우지 않는다.
- **승인 줄의 전이.** `start` 는 지금처럼 `EXECUTING` 에서 돌고 `NAVIGATE` 결과로 `WAITING`(단계 `agent`)이 된다. `approval_resume` 은 `WAITING` 에서 `EXECUTING` 으로 행 잠금 아래 한 번 바뀐다. 비서를 기다리는 동안은 사람의 "다 했어요" 를 요구하지 않는다(지금 `NOT_YET` 은 단계 `product` 에만 둔다). 넘기기가 열려 있으면(`stuck` 뒤) 사람의 닫기나 입력창 답을 기다린다. PR4b 의 단계 `payment` 는 사람의 카드 고르기만 기다린다. 그동안 비서의 `approval_resume` 은 플러그인을 부르지 않고 "결제수단 카드를 기다린다" 를 돌려주며, `payment` 인자로 미리 고른 값을 바꾸거나 `end` 로 끝내는 것만 받는다. 고르기 API 와 비서의 `end` 가 겹치면 같은 행 잠금 아래 먼저 온 쪽 하나만 통한다.
- **claim 의 뜻.** claim 은 `start` 에서 한 번 쓴다. 그 뒤 비서가 "구매하기" 를 누르는 것은 그 claim 이 연 권한이다. 이어 가기(`sheet`)는 새 ticket 만 내고 claim 을 다시 쓰지 않는다. 지금 ADR 의 "이어 갈 수 있는 멈춤은 claim 전뿐" 이 바뀐다.
- **수명.** 비서를 기다리는 줄과 결제수단 카드를 기다리는 줄도 처음 멈춘 때부터 30분(`WAITING_LIFE`)이다. 결제수단 카드에 따로 30분을 주지 않는다. 판매처 단추부터 결제까지를 한 승인의 수명으로 묶어, 오래된 주문서로 결제하지 않는다. 넘으면 지금처럼 `RESUME_ENDED` 로 끝내고 허락도 함께 끝난다. 하루 합계가 없어 승인이 오래 남아도 다른 구매를 막지 않는다.
- **비서가 엉뚱한 탭을 쥘 때.** 허락은 그 줄의 탭 하나뿐이다. 다른 탭이나 다른 상품 화면의 조작은 지금처럼 카드를 띄운다.
- **카드 값이 낡을 때.** 승인 금액은 단추 금액이다. `start` 의 가격 재확인과 `sheet`, `pay` 의 포인트를 쓰기 전 주문 금액 비교가 1원이라도 큰 값을 막는다(스펙 DECISION12, DECISION15, DECISION26).
- **결제 단추는 한 번.** `pay` 는 고르기 API 가 `WAITING` 에서 `EXECUTING` 으로 바꾼 한 번에만 돈다. 같은 카드를 두 번 눌러도 두 번째는 행 잠금 아래 단계가 이미 `payment` 가 아니라 거절된다. 결제 단추를 누른 뒤의 실패는 다시 누르지 않고 `UNKNOWN` 이다.
- **배포 순서와 호환([rule-66](../../../code-rules/rule-66.md)).** PR1 의 나눈 흐름은 새 Control Plane 이 요청에 단계를 적었을 때만 돈다. 새 Control Plane 은 첫 호출에도 이어 가기 칸에 `resume: {step: "start"}` 를 넣고, 플러그인은 단계가 `start` 나 `sheet` 일 때만 나눈 흐름을 쓴다. 단계가 없는 옛 요청에는 지금의 한 번에 채우기(`fillOnPage`)를 그대로 돌려 `ORDER_SHEET_READY` 나 `UNKNOWN` 을 낸다. 그래서 어느 쪽이 먼저 배포돼도 지금 구매가 끊기지 않는다. 옛 채우기 코드는 PR1 이 배포된 다음 배포에서 지운다. PR1 은 대시보드 plugin, Control Plane, 네이버 쇼핑 묶음 차례로 올린다. 대시보드는 탭 없는 `resume: {step}` 과 새 선언 칸 `navigation` 을 먼저 받아야 하고, 옛 Control Plane 은 `navigation` 을 모르는 선언으로 거절해 네이버 쇼핑 준비와 승인이 닫히기 때문이다. 새 Control Plane 은 `navigation` 이 없는 옛 선언에는 단계를 보내지 않아 묶음보다 먼저 올라가도 지금처럼 돈다. "어느 쪽이 먼저 배포돼도" 는 단계 칸의 호환에만 맞다(2026-12-02 독립 verify 지적). PR3 은 마이그레이션(테이블 만들기) 뒤 코드이고, 대시보드 plugin 과 fos-ctx, Control Plane, 네이버 쇼핑 묶음 차례로 올린다. 옛 대시보드와 옛 Control Plane 은 `offer_tool` 을 모르는 선언으로 거절해 네이버 쇼핑 준비와 승인이 닫히고, 옛 fos-ctx 는 카드 도구도 3초만 기다려 카드 판정이 막히기 때문이다. PR4a 는 대시보드 plugin, Control Plane, 네이버 쇼핑 묶음 차례로 올린다. 대시보드가 `control_plane_only` 를 읽고 모델 목록에서 도구를 숨긴다. `wait` 인자는 Control Plane 에서 처리한다. PR4b 는 마이그레이션(`payment_plan` 컬럼과 `handoff_need` 설명) 뒤 대시보드 plugin, Control Plane, 네이버 쇼핑 묶음 차례로 올린다. 옛 Control Plane 은 `sheet` 결과의 칸 모양을 정확히 맞춰 보므로(`ConnectorCheckoutOutcome` 의 `sheetReady`) `payment` 값이 붙은 결과를 결과 모름으로 끝낸다. 그래서 묶음을 Control Plane 보다 먼저 올리지 않는다. 대시보드 plugin 은 단계 `pay` 의 이어 가기 칸을 먼저 받아야 한다. 새 Control Plane 은 결과에 `payment` 값이 없으면(옛 묶음) "읽지 못함" 안내 없이 PR4a 처럼 결제 넘기기를 열고, `pay` 는 `payment` 로 카드를 만든 줄에만 보내므로 옛 묶음은 `pay` 를 받지 않는다.
- **되돌리기.** PR4b 의 결제 누르기는 운영 끄기 값을 두지 않는다. 문제가 나면 관리자가 네이버 쇼핑 플러그인을 끄거나 PR 을 되돌린다.

## 검증 전략

| ID | 경계와 환경 | 무엇을 보는가 |
| --- | --- | --- |
| REQ7 | 플러그인 `checkout.test.ts`, `fill-diagnostic.test.ts`(가짜 네이버 화면), Control Plane `CheckoutApprovalTest`, `McpBrowserTabToolsTest`, `BrowserPageActsTest`(`allowHuman`, `secret` 입력란), 새 `PurchaseTabGrantsTest` | "구매하기" 를 첫 화면 아래에 두거나 팝업으로 가린 가짜 상품 화면에서, 허락 안의 조작이 카드 없이 돌아 주문서에 닿는다. 다른 상품 주소, 승인과 다른 고르기 칸 값과 수량 글자는 막힌다. 다른 옵션 칩을 눌러 간 주문서는 `SHEET_MISMATCH` 로 결제 넘기기가 없다. 주문서 주소에서는 어떤 조작도 막힌다. `stuck` 은 넘기기 카드에 그 글을 보이고 탭이 남는다. 사람이 푼 뒤 `approval_resume` 은 새 카드 없이 같은 줄로 간다. 수명이 지나면 허락이 끝나고 다음 조작은 카드를 띄운다 |
| REQ1, REQ10 | 스킬 문서 검사(`hermes/tests/test_connectors_contract.py` 의 스킬 검사), 품질 묶음 `purchase-flow` 문항 | 스킬과 도구 설명에 숫자 한도가 없다. "자주 산" 문항에서 지난 구매 찾기를 먼저 부른다 |
| REQ2 | 플러그인 `parse.test.ts`(가짜 가격비교 응답) | 판매처 칸, 바로 사는지, 읽지 못한 칸의 `null`, 사진 주소의 `https` 검사 |
| REQ3, REQ6 | `ProductOffersTest`(새로), `ProductOfferControllerTest`(새로), Java, Python, 웹이 함께 쓰는 예상 합계 사례 표, `web/test/browser/product-offer-card.spec.ts`(넓은 화면과 360px) | 카드 칸, 옵션을 바꾸면 단추 금액이 바뀜, 그 판매처에 없는 옵션이면 단추가 꺼짐, 사진 없는 카드, 취소 뒤 단추가 꺼지고 turn 이 없음, 서비스 이름을 아는 코드가 없음(다른 가짜 플러그인이 같은 카드로 보임) |
| REQ4, REQ8, REQ9 | `ProductOffersTest`, `CheckoutApprovalTest`, `ConnectorCheckoutOutcomeTest`, 플러그인 `checkout-guard.test.ts`, 가짜 Hermes 통합 테스트 | 고르기가 서버 계산 금액의 사용자 메시지를 남김, 같은 카드 두 번 고르기 거절, 30분 뒤 서버 거절과 새로 고침 뒤 꺼진 단추, 준비 금액이 크면 승인 없이 끝남, PR4a 는 주문서 확인 뒤 결제 넘기기, 포인트를 쓰기 전 주문 금액이 1원 크면 결제수단 카드와 결제 식이 없음, 결제 뒤 `PAYMENT_AUTH` 넘기기, 모델의 `prepare_checkout` 호출 거절 |
| REQ11 | 플러그인 `checkout.test.ts`(포인트와 결제수단 절이 있는 가짜 주문서), `checkout-guard.test.ts`, 새 `ConnectorPaymentPlanTest`, `CheckoutApprovalTest`, Java 와 TypeScript 가 함께 쓰는 `payment` 꼴과 청구 금액 사례 표, `web/test/browser/payment-method-card.spec.ts`(넓은 화면과 360px) | 미리 고른 조합(포인트 전부와 기본 수단), 포인트로 전액, 포인트 없음, 바꾸면 청구 금액이 바뀜, 목록 밖 수단과 잔액을 넘는 포인트 거절, `approval_resume` 의 `payment` 가 미리 고른 값만 바꾸고 플러그인을 부르지 않음, 넣은 뒤 다시 읽은 값이 다르면 결제 식을 부르지 않고 `PAYMENT_UNSET` 넘기기, 읽지 못하면 카드 없이 결제 넘기기, "직접 고를게요" 와 "그만두기", 두 번 누르기 거절, 30분 뒤 꺼진 단추, 비밀번호 칸에 넣지 않음 |
| REQ5 | `DelegationWaiterTest`(`wait: false`), `DelegatedTaskCardsTest`(`title`), `web/test/browser/task-card.spec.ts` | 기다리지 않는 맡김이 바로 실행 번호를 돌려줌, 카드의 작업 이름과 지난 시간, 중간 안내, 옆 패널이 열리지 않음 |

배포 뒤에는 사용자가 [네이버 쇼핑 기능 파일](../naver-shopping/README.md) 의 "실제 계정으로 확인하기" 에 PR 마다 더한 절차를 직접 돈다. PR1 은 좁은 화면 상품의 주문서까지 가기, PR4a 는 판매처 단추에서 결제 넘기기까지, PR4b 는 소액 상품으로 포인트와 카드를 섞은 결제수단 카드에서 결제 비밀번호 넘기기까지다. PR4b 의 확인 절차는 주문서 결제수단 절의 칸 위치를 결제 전에 읽기 전용으로 재는 단계를 먼저 두고, 포인트 전액 조합이 결제 단추를 누르지 않고 넘기는지도 본다. 대화 문항은 품질 묶음 `purchase-flow` 에 둔다.

## PR 나눔과 크기

차례는 스펙 "범위" 그대로다. PR1 과 PR2 는 서로 기다리지 않는다. PR3 은 PR2 뒤, PR4a 는 PR1 과 PR3 뒤, PR4b 와 PR5 는 PR4a 뒤이고 둘은 서로 기다리지 않는다.
PR1 은 주문서의 옵션 글, 수량 칸과 사람이 해야 할 칸(결제 동의 등)이 있는지를 실제 주문서에서 읽기 전용으로 재서 기능 파일에 남긴다. 옵션 글과 수량을 읽을 수 있고 사람이 해야 할 칸이 없으면 PR4b 가 결제 단추를 누른다. 옵션 글이나 수량을 읽을 수 없거나 사람이 해야 할 칸이 있으면 PR4b 는 결제 단추를 누르지 않고 지금처럼 결제를 사람에게 넘기는 범위로 줄고, 그 결과를 스펙 DECISION3 과 함께 사용자에게 다시 묻는다.
PR4a 와 PR4b 는 사이트 기본 목록을 없앤 작업과 상관없다. PR2 의 "지난 구매의 옵션" 스킬 문장만 그 작업이 배포된 뒤에 더한다.

| PR | 어림 | 넘칠 때 나누는 자리 |
| --- | --- | --- |
| PR1 | 900줄 | 플러그인의 채우기 나누기, Control Plane 의 허락과 이어 가기 |
| PR2 | 500줄 | |
| PR3 | 1400줄 | Control Plane 의 테이블과 API, 웹 카드. 2026-12-03 구현에서 운영 코드가 상한을 넘어 PR3a(대시보드, fos-ctx, Control Plane)와 PR3b(네이버 쇼핑 플러그인의 `prepare_offer`, 웹 카드)로 나눴다(코디네이터 결정). PR3a 는 플러그인이 카드 도구를 선언하지 않아 사용자에게 보이는 변화가 없다 |
| PR4 | 1700줄 | 2026-12-04 결제수단 카드를 더해 상한을 넘으므로 처음부터 PR4a(고르기, 맡김, 시작, 주문서 확인 뒤 결제 넘기기, `control_plane_only`, 800줄)와 PR4b(결제수단 읽기와 카드, 넣기, 결제 누르기, `PAYMENT_AUTH`, 900줄)로 나눈다. PR4b 가 넘치면 플러그인의 읽기와 넣기, Control Plane 과 웹 카드로 나눈다 |
| PR5 | 500줄 | |

## 다른 기능의 규칙 변경

각 구현 PR 이 함께 고친다([rule-53](../../../code-rules/rule-53.md)).

| PR | 고칠 문서 |
| --- | --- |
| PR1 | `data-schema.md` 의 `connector_action.handoff_note`, [네이버 쇼핑 기능 파일](../naver-shopping/README.md) 의 "주문서 준비와 채우기", [에이전트의 내 브라우저 조작](../../browser/agent-browser/README.md) 의 "도구"(구매 탭 허락), [함께 보기 설계](../../browser/browser-cowork/design.md) 의 "PR4 이어 가기" 에 비서 기다림 한 줄, 플러그인 선언 문서(`hermes/plugins/dashboard-profile-api/README.md`) 의 `execution_guard.navigation` |
| PR2 | 네이버 쇼핑 기능 파일의 "쇼핑 담당의 탐색", "상품 정보", [네이버 쇼핑 스펙](../naver-shopping/spec.md) DECISION34 행에 이 스펙 DECISION13 이 바꿨다는 개정 줄 |
| PR3 | [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `product_offer`, 플러그인 선언 문서의 `offer_tool`, [대화와 대기열](../../chat/chat/README.md) 의 카드 목록 |
| PR4a | [플러그인 도구 정책](../connector-policy/README.md) 의 `PURCHASE` 줄, 새 도구 정책 값 `control_plane_only`(모델 호출을 거절하고 Control Plane 만 부름)의 정의, 대시보드 plugin 선언 문서의 같은 값, [에이전트 스킬](../../agent/agent-skill/README.md) 의 `agent_delegate` |
| PR4b | 네이버 쇼핑 기능 파일 머리의 "결제 단추를 누르지 않는다", "금액" 과 "주문 확인", 플러그인 도구 정책의 `payment_context`, `data-schema.md` 의 `connector_action.payment_plan`, `resume_step` 의 `payment`, `handoff_need` 의 `PAYMENT_AUTH`, [네이버 쇼핑 스펙](../naver-shopping/spec.md) DECISION22 행에 이 스펙 DECISION26 이 바꿨다는 개정 줄 |
| PR5 | [휴대폰 기본 대화](../../chat/mobile-default-chat/README.md) 의 맡긴 일 카드, `data-schema.md` 의 `agent_execution.task_title`, 에이전트 스킬 문서의 `agent_delegate` |

[서비스 연결 설계](../chat-service-connection/design.md) 의 "PR7 네이버 쇼핑 결제 카드" 는 이 설계 PR 에서 "이 설계의 PR4 가 대신한다" 로 바꿨다. 그 PR7 은 범용 사람 몫 단추와 `checkout_pages` 를 쓰는 거절만 남는다.

## 결정 기록 연결

| 결정 | 종류 | ADR | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 판매처 단추 한 번이 구매 승인이고 플러그인이 금액을 확인한 뒤 결제 단추를 누른다. 주문서까지 가는 길은 비서가 구매 탭 허락 안에서 찾는다. 결제수단은 주문서를 채운 뒤 카드로 허락받고 플러그인이 넣으며, 금액은 포인트를 쓰기 전 값으로 비교한다(2026-12-04 개정) | architecture | [ADR-20261202 / purchase-one-approval](../../../adr/ADR-20261202-purchase-one-approval.md) 과 그 개정 줄. [ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md) 의 일부를 대체한다 | [네이버 쇼핑 기능 파일](../naver-shopping/README.md) |
| 플러그인 코드는 안전 경계만 | 확인만 | 필요 없음. [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 의 "옮길 순서" 를 따른다. PR4b 의 결제수단 넣기는 그 ADR 이 플러그인에 남긴 "주문서 채우기와 결제 직전 멈춤" 에 든다 | 같음 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 승인 뒤 비서가 길을 찾는 동안 카드를 띄우지 않는 방법 | 승인 줄이 비서를 기다리는 동안 그 줄의 탭에 한해 조작을 바로 돌리는 "구매 탭 허락". 저장하지 않고 판정마다 승인 줄을 읽는다 | 작성자 | 스펙 DECISION11 이 승인이 길 찾기를 덮게 했다. 승인 줄이 이미 탭과 수명을 가져 새 저장이 없다 |
| DECISION2 | 승인과 다른 옵션을 막는 자리 | 고르기 칸과 수량 글자는 조작 때 막고, 누르기로 고르는 옵션은 플러그인이 주문서의 상품, 옵션, 수량을 읽어 막는다 | 작성자 | 옵션 칩은 코드가 값을 알 수 없다. 웹 글에 속은 비서도 주문서에서 멈추게 하는 것이 안전 경계다. [플러그인 안전 경계](../../../adr/ADR-20261129-plugin-safety-boundary.md) 스펙 REQ7 의 "다른 옵션을 고르려 하면 막힌다" 를 이 자리에 맞게 고쳤다. 작성자 정정이고 결제로 가지 않는다는 안전은 같다 |
| DECISION3 | 주문서의 옵션과 수량을 읽지 못할 때 | PR1 과 PR4a 는 결제 넘기기에 확인 안내를 더하고, PR4b 는 결제수단 카드 없이 결제 단추를 누르지 않고 사람에게 결제를 넘긴다 | 작성자 | 주문서 칸은 아직 재지 않았다. 비서가 결제를 누르는 길만 닫히는 쪽으로 틀리게 한다 |
| DECISION4 | 채우기 단계 사이의 상태 | 지금 `WAITING` 과 `ActionWaiting.step` 에 새 값 `agent` | 작성자 | 사람 기다림과 같은 이어 가기 틀(행 잠금 전이, 새 ticket, 30분)을 쓴다. `ActionStatus` 에 새 값을 두면 컬럼 COMMENT 와 상태를 읽는 곳을 모두 고쳐야 한다. 단계 칸은 플러그인이 정하는 자유 문자열이라 마이그레이션이 없다 |
| DECISION5 | 상품 고르기 카드의 저장 | 새 테이블 `product_offer` | 작성자 | 카드는 승인 줄보다 먼저 생기고 승인 없이 끝날 수 있어 수명이 다르다. 승인 줄에 두면 준비 원문 대조가 고르기 전에는 정해지지 않는다 |
| DECISION6 | 단추 금액이 바뀌는 방식(스펙 REQ3) | 판매처마다 다시 읽은 가격, 옵션 추가 금액, 배송비를 카드에 두고 웹이 계산해 그린다. 고를 때 서버가 같은 식으로 다시 계산한다 | 작성자 | 옵션을 바꿀 때마다 상품 화면을 다시 읽지 않는다. 승인 금액은 서버가 정한다 |
| DECISION7 | 판매처마다 옵션이 다를 때의 칸(스펙 DECISION20) | 묶음 이름과 값 이름으로 합친 칸 하나. 고른 값이 없거나 품절인 판매처의 단추는 꺼진다 | 작성자 | 스펙 REQ3 의 "그 판매처에 없는 옵션이면 그 단추는 눌리지 않는다" 를 그대로 그린다 |
| DECISION8 | 옵션을 읽지 못한 판매처 | 단추 없이 가격과 링크만 | 작성자 | 옵션 없이 승인하면 주문서 확인이 맞춰 볼 값이 없다. 바로 살 수 없는 판매처와 같은 꼴로 둔다 |
| DECISION9 | 카드의 판매처 단추 수 | 8곳까지 | 작성자 | 화면 한 장의 모양 한도다. 비교는 글로 한다(스펙 DECISION1) |
| DECISION10 | 지난 구매의 옵션 | 플러그인 코드로 읽지 않는다. 스킬이 상품명으로 짐작하고, 사이트 기본 목록이 없어진 뒤에는 필요하면 결제 상세를 범용 읽기로 본다. 값은 미리 고른 값일 뿐이다 | 작성자 | 사용자가 카드에서 고른다(스펙 DECISION20). 결제 상세 화면의 칸을 코드로 맞추면 [플러그인 안전 경계](../../../adr/ADR-20261129-plugin-safety-boundary.md)와 어긋난다 |
| DECISION11 | 판매처 단추 뒤 바로 답을 끝내는 방법 | `agent_delegate` 에 선택 인자 `wait`. 기본은 지금 동작 | 작성자 | 스펙 DECISION17 은 늘 맡긴 일로 넘긴다. 맡긴 일 카드와 결과 전달을 그대로 쓴다. `@` 맡김 길은 비서 중심 대화가 없앴다 |
| DECISION12 | 판매처 단추 뒤 준비와 승인을 여는 때 | 쇼핑 담당의 첫 `approval_resume` 이 준비, 승인, 시작을 한 번에 한다 | 작성자 | 고르기 요청을 플러그인 호출로 묶지 않아 단추가 바로 반응한다. 시작 결과가 바로 그 담당의 도구 결과로 가 경합이 없다 |
| DECISION13 | 모델의 `prepare_checkout` 호출 | PR4a 부터 막고 상품 고르기 카드로 안내한다 | 작성자 | 스펙 DECISION9 는 모든 네이버 쇼핑 구매를 그 카드로 승인한다 |
| DECISION14 | 결제 비밀번호 넘기기의 종류 | 새 넘기기 `PAYMENT_AUTH`. `handoff_need` 컬럼의 COMMENT 를 고치는 마이그레이션이 든다(PR4b) | 작성자 | 지금 `PAYMENT` 는 "결제해 주세요" 이고 "결제했어요", "사지 않을래요" 두 단추다. 결제를 누른 뒤의 넘기기는 "다 했어요", "그만할래요" 라 글과 단추가 다르다 |
| DECISION15 | 맡긴 일 카드의 작업 이름(스펙 REQ5) | `agent_delegate` 의 선택 인자 `title` 을 맡긴 실행 줄의 컬럼에 봉인해 두고 카드가 보인다 | 작성자 | 지금 카드는 에이전트 이름만 보여 스펙의 "두유 주문" 을 그리지 못한다. 실행 하나에 값 하나라 새 테이블이 아니라 본체 컬럼이다. 모델이 쓴 글이라 중간 안내처럼 봉인한다 |
| DECISION16 | 주문서에 결제수단을 넣는 쪽 | 플러그인의 `pay` 단계가 결제수단 절의 포인트 칸과 결제수단 고르기만 정해 둔 식으로 누르고, 넣은 뒤 다시 읽어 맞춰 본다. 비서의 범용 조작에는 주문서 허락을 주지 않는다 | 작성자 | 주문서에서 범용 조작을 열면 배송지와 쿠폰, 선물하기까지 비서가 바꿀 수 있고 플러그인의 맞춰 보기가 그것을 잡지 못한다([ADR-20261202 / purchase-one-approval](../../../adr/ADR-20261202-purchase-one-approval.md) 의 "감당할 것"). [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 도 주문서 채우기와 결제 직전 멈춤을 플러그인에 남긴다. 칸 위치가 바뀌어 깨지면 사람에게 결제를 넘기는 쪽으로 멈춘다. 버린 안: 결제수단 절에만 범용 조작을 허락하는 것. 화면 요소의 위치로 결제수단 절을 구분하는 판정이 사이트 구조에 기대고, 넣은 값의 확인은 어차피 플러그인이 해야 한다 |
| DECISION17 | 결제수단 카드를 두는 곳 | 승인 줄의 새 컬럼 `payment_plan`(사용자 데이터 key 로 봉인한 JSON. 읽은 값, `defaults`, `choice`, `pay_confirmed_at`)과 기다림 단계 `payment` | 작성자 | 승인 줄 하나에 카드 하나라 본체 칸이다([`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 "테이블을 추가하는 기준"). 결제수단 이름과 포인트 잔액은 사용자의 결제 정보라 `handoff_note` 처럼 봉인하고 대화 정리가 함께 비운다. 사람 기다림의 행 잠금 전이, 새 ticket, 30분을 그대로 쓴다 |
| DECISION18 | 결제수단 카드의 고르기를 실행하는 쪽 | 카드 단추의 API 가 Control Plane 에서 바로 `pay` 를 돌린다. 비서는 거치지 않는다 | 작성자 | 사람이 고른 값이 모델을 거치면 웹 글에 속은 모델이 값을 바꿀 수 있다. 승인 카드가 승인 뒤 바로 실행하는 지금 방식과 같다. 비서는 대화로 들은 조합을 카드에 미리 골라 두는 것까지만 한다(스펙 DECISION24) |
| DECISION19 | 대화로 말한 조합을 카드에 반영하는 방법 | `approval_resume` 의 선택 인자 `payment` 가 미리 고른 값만 바꾼다. 카드를 새로 만들지 않고 같은 카드의 칸이 바뀐다 | 작성자 | 승인 줄 하나에 카드 하나를 지킨다. 새 카드를 만들면 앞 카드를 끄는 상태가 더 생긴다 |
| DECISION20 | PR4 나눔 | PR4a(판매처 단추부터 주문서 확인 뒤 결제 넘기기)와 PR4b(결제수단 카드부터 결제 비밀번호 넘기기) | 작성자 | 결제수단 카드를 더하면 운영 코드 상한을 넘는다. PR4a 만 배포돼도 사람이 주문서에서 결제수단을 고르고 결제하므로 스펙 DECISION22 를 어기지 않고, 돈이 나가는 결제 누르기를 PR4b 에서 따로 본다. 스펙 DECISION7 의 차례(PR4 는 PR5 앞)는 PR4a 가 지킨다 |
| DECISION21 | 결제 단추를 한 번만 누르게 하는 자리 | 결제 단추 직전에 플러그인이 Control Plane 에 결제 확인을 한 번 받는다. 행 잠금 아래 고른 조합의 digest 와 `pay_confirmed_at` 을 본다 | 작성자 | `pay` 는 claim 없이 도는 이어 가기라 플러그인 쪽에 한 번을 지키는 장치가 없고, 고른 조합은 ticket 서명에 들지 않는다. 전송을 다시 보내거나 조합이 바뀐 요청을 막는다. 버린 안: 조합 digest 를 ticket 에 넣기. 한 번 누르기는 여전히 지키지 못한다 |
| DECISION22 | 결제수단 단계가 끝난 줄의 상태 | 넘기기를 여는 경우는 모두 `SUCCEEDED` 줄에 연다. 대기로 남기지 않는다 | 작성자 | 지금 결제 넘기기와 같은 꼴이라 주문 확인의 `payment_context` 와 맡긴 일 카드가 그대로 읽는다. 대기로 두면 이어 가기와 30분 정리가 넘기기 중인 줄을 건드린다 |
| DECISION23 | 포인트 전액과 비밀번호 없이 끝나는 결제(스펙 DECISION28) | 포인트 전액은 `pay` 가 넣고 맞춘 뒤 누르지 않고 `POINTS_READY` 로 사람에게 넘긴다. 누른 뒤 바로 완료 화면이면 `ORDER_DONE` 으로 받아 넘기기 없이 주문 확인으로 잇는다 | 작성자 | 스펙 DECISION28 을 그대로 그린다. 완료 화면을 결과 모름으로 두면 결제가 끝난 주문에 탭 확인을 요구하게 된다 |
