# 네이버 쇼핑 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 PR1(REQ1 부터 REQ6), PR2(REQ7, REQ8), PR3(REQ9 부터 REQ13), PR4(REQ14), PR5(REQ15)를 구현할 수 있는 깊이로 쓴다.
뒤 PR 은 착수할 때 그 PR 의 절을 이 파일에서 고치고 독립 검토를 다시 받는다.

아래는 개정 전 플러그인의 구현 기준이다. 2026-12-14 이후 새 구매는 [구매 흐름](../purchase-flow/spec.md)과 [구매 탭의 조작과 로그인](../shopping-order-by-model/design.md#일반-조작과-결제-전용-명령)을 따른다.

## 요구사항 연결

| ID | PR | 해결 방법 |
| --- | --- | --- |
| REQ1 | PR1 | 새 플러그인 `connectors/naver-shopping/` 과 저장소 등록(아래 「저장소 등록」). 입력 칸 없이 `owner_browser_env` 하나를 선언하고, 확인 도구 `check_shopping_login` 이 네이버 로그인 쿠키만 본다 |
| REQ2 | PR1 | `search_products` 가 빈 탭을 열어 처리기를 건 뒤 검색 주소 하나로 이동하고, 페이지에 처음 실린 상태 JSON 을 고정 식으로 꺼내 플러그인 안의 순수 함수가 결과로 바꾼다 |
| REQ3 | PR1 | `get_product_detail` 이 주소를 「주소 분류」 표로 먼저 나누고(거절, 링크만, 열기), 스마트스토어·브랜드스토어와 가격비교 묶음만 탭을 열어 읽는다. 도구 층 테스트가 주소마다 탭 열기 횟수를 본다 |
| REQ4 | PR1 | 모든 탭 열기가 같은 「화면 분류」 를 거친다. 로그인·캡차·기기 인증이면 아무것도 누르지 않고 탭을 남긴 채 그 종류의 오류로 끝난다 |
| REQ5 | PR1 | `hermes/tests/connectors/test_connectors_contract.py` 에 도구 이름 모양, 설명 첫 문장의 영어 요지, 플러그인 사이 도구 이름 중복 검사를 더한다 |
| REQ6 | PR1 | 도구 선언에 범용 칸 `attended_only` 를 더한다. turn 을 열 때 실행 줄에 「사람이 없는 실행」 표식을 남기고, Control Plane 의 도구 판정이 그 트리의 호출을 거절한다 |
| REQ7 | PR2 | 플러그인 결과의 `handoff` 칸을 fos-ctx `transform_tool_result` hook 이 Control Plane 에 알리고, 판정 줄에 적은 넘기기로 웹이 카드를 그린다. 알림은 `HANDOFF_REQUESTED`. 아래 「PR2 화면 넘기기」 |
| REQ8 | PR2 | 「다 했어요」 가 정해 둔 글을 다음 메시지로 보내고, 사람이 보낸 turn 의 시작이 열린 넘기기를 닫는다. 플러그인은 다음 호출에서 남긴 탭을 닫는다. 닫는 때는 [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 「넘기기의 상태」 가 바꿨다(2026-11-28) |
| REQ9 | PR3a | 사용자 결정 2026-11-21 로 없앰. [ADR-20261121 / purchase-approval](../../../adr/archive/ADR-20261121-purchase-approval.md) |
| REQ10 | PR3b, PR3c | 금융 준비 틀에 주문서 종류(`CHECKOUT`)를 더한 서버 요약 카드. 아래 「PR3 승인 카드와 주문서」 |
| REQ11 | PR3c | 승인 뒤 ticket 을 한 번 소비하고 주문서까지 가는 `fill_checkout`. 결제 단추 경로가 없다 |
| REQ12 | PR3b, PR3c | 주문서 최종 금액을 결과 판정이 승인한 예상 합계에 견주고 `payment` 넘기기를 적는다 |
| REQ13 | PR3a | REQ6 의 표식 검사를 금융 준비 가로채기보다 앞에 두고, 주문서 준비 도구에 `attended_only` 를 둔다 |
| REQ14 | PR4 | 주문 확인 도구 `check_shopping_order` 가 결제 내역 화면의 상태 JSON 을 읽는다. 넘긴 시각과 금액은 Control Plane 이 판정 응답에 싣고 fos-ctx 가 인자로 넣는다. 아래 「PR4 주문 확인(REQ14)」 |
| REQ15 | PR5 | 구매 내역 도구 `find_shopping_purchases` 가 결제 내역 화면(검색어가 있으면 검색 주소)의 상태 JSON 에서 고른 칸만 읽는다. `attended_only` 를 선언하지 않는다. 플러그인만 바뀐다. 아래 「PR5 지난 구매 내역(REQ15)」 |

## 책임과 경계

| 자리 | 책임 | 바뀌는 PR |
| --- | --- | --- |
| `connectors/naver-shopping/` | 네이버 화면을 여는 법, 상태 JSON 을 결과로 바꾸는 법, 사람이 해야 하는 화면의 분류. 네이버 이름은 여기와 그 검사·문서에만 둔다(rule-65) | PR1~PR4 |
| 대시보드 plugin `connector_policy.py`, 카탈로그 | `attended_only` 칸의 검증과 카탈로그 전달. 서비스 이름을 모른다 | PR1 |
| Control Plane `chat` 모듈의 turn 열기 | 실행 줄을 만들 때 그 turn 이 사람이 없는 실행인지 표식을 남긴다 | PR1 |
| Control Plane `usage` 모듈의 실행 줄 | 표식 컬럼 하나(`agent_execution`)를 갖는다. 새 테이블은 없다 | PR1 |
| Control Plane `connector` 모듈의 도구 판정 | 트리 루트의 표식을 읽어 `attended_only` 도구를 거절한다. 판정 함수는 지금처럼 `ToolPolicyDecision.decide` 하나다. `task` 모듈을 읽지 않는다 | PR1 |
| 사용자 브라우저(`browser` 모듈)와 중계 | 플러그인은 기존 중계 주소로만 닿는다([사용자 브라우저](../../browser/user-browser/README.md)). 화면 세션이 확인 창을 보이고 사람이 고르게 한다 | PR2 |
| fos-ctx `transform_tool_result` | 플러그인 결과의 `handoff` 칸을 Control Plane 에 알린다. 서비스 이름을 모른다 | PR2 |
| Control Plane `connector.handoff` | 넘기기를 판정 줄에 적고 알림, 카드 목록, 닫기(2026-11-28 부터 카드 단추와 같은 플러그인의 다음 호출) | PR2 |
| 쇼핑 스킬 `skills/naver-shopping/SKILL.md` | 「전에 산 ○○」 요청에서 구매 내역 도구를 먼저 부르고 상세 읽기와 주문서 준비로 잇는 순서 | PR5 |

새 서비스, 새 테이블, 새 의존성은 없다. 데이터의 원본은 사용자의 네이버 계정과 「내 브라우저」 프로필이고, PR1 이 저장하는 것은 실행 줄의 표식 하나뿐이다.

connector 가 `task` 의 저장소를 읽지 않는 까닭은 `task` 가 이미 `connector` 를 import 해(사건 감지) 순환이 생기고, 최상위 패키지 층 순서 검사(`TopLevelPackageOrder`)가 실패하기 때문이다.
`connector` 는 이미 실행 줄(`usage`)을 읽으므로 표식을 실행 줄에 두면 새 의존이 없다.

### 저장소 등록(PR1)

플러그인 하나를 더하면 아래를 함께 고친다. 빠지면 묶음 빌드나 계약 검사가 실패한다.

| 자리 | 더하는 것 |
| --- | --- |
| `connectors/Dockerfile` | 의존성 설치 층의 `COPY naver-shopping/package.json naver-shopping/bun.lock` 줄 |
| `.gitignore`, `connectors/.dockerignore` | 생성 entry `dist/naver-shopping-mcp.js` 와 블로그와 같은 무시 줄 |
| `.github/CODEOWNERS` | `/connectors/naver-shopping/` 와 `tests/` 줄 |
| `hermes/README.md` | 플러그인 표의 한 줄 |
| `docs/features/connectors/naver-shopping/README.md` | 플러그인 개발 문서. `covers:` 가 플러그인 디렉터리를 가리킨다 |
| `connectors/naver-shopping/README.md` | 사용자 안내와 「도구 목록」 표(계약 검사가 title, summary 줄을 대조한다) |

플러그인 코드는 네이버 블로그 플러그인과 나누지 않는다. CDP 연결 부분(`cdp.ts`)을 같은 모양으로 새로 둔다.
블로그의 `cdp.ts` 는 블로그 오류 코드에 묶여 있고, 플러그인은 각자 `package.json` 과 묶음 파일을 갖는 배포 단위라 서로 import 하면 한쪽의 변경이 다른 쪽 묶음을 바꾼다.
같은 코드 두 벌이 생기는 대신 플러그인 하나를 고칠 때 다른 플러그인의 검사를 다시 돌릴 일이 없다.

## 인터페이스와 데이터

### 플러그인 선언(PR1)

`assistant.json` 은 `schema: 2`, `id: naver-shopping`, `fields: []`, `verify.tool: check_shopping_login`, `default_tool_policy: deny` 다.
`owner_browser_env` 는 `NAVER_SHOPPING_BROWSER_URL`, `owner_browser_login_url` 은 네이버 로그인 화면이다.
`.mcp.json` 은 `bun` 과 `${CLAUDE_PLUGIN_ROOT}/dist/naver-shopping-mcp.js` 하나이고, 블로그처럼 `--no-env-file` 을 앞에 둔다(작업 디렉터리의 `.env` 를 읽지 않게 한다). 계약 검사의 `expected_args` 를 이 플러그인에도 넓힌다.

| 도구 | 위험도 | `attended_only` | 인자 | 결과 |
| --- | --- | --- | --- | --- |
| `check_shopping_login` | `READ` | 참 | 없음 | `{browser: "connected", logged_in: true}`. 쿠키가 없으면 `NAVER_SHOPPING_LOGIN_REQUIRED` |
| `search_products` | `READ` | 참 | `query`(1~100자, 한 줄), 선택 `sort`(값은 [기능 문서](flow.md#도구와-정책)) | `{query, count, products: [...]}` |
| `get_product_detail` | `READ` | 참 | `url`(검색 결과의 상품 주소, 2,048자까지) | 종류별 결과(아래) |

확인 도구도 `attended_only` 다. 에이전트에게도 MCP 도구로 보여 예약 작업이 부르면 꺼진 브라우저를 켠다. 연결 확인은 도구 판정을 거치지 않는 대시보드 직접 호출이라 칸이 있어도 막히지 않는다.

`products` 의 항목은 `{rank, title, price_krw, store, url, kind, naver_pay, ad}` 다.

- `kind` 는 아래 「주소 분류」 의 `store`, `catalog`, `external` 가운데 하나다. `external` 은 링크만 보인다(spec DECISION7)
- `naver_pay` 는 `yes` 나 `unknown` 이다(spec DECISION18)
- 40개까지, 광고 포함(spec DECISION19). 글은 200자, 판매처는 50자에서 자른다. 주소가 「주소 분류」 에서 거절이면 그 항목을 뺀다

`get_product_detail` 의 결과다.

| `kind` | 결과 |
| --- | --- |
| `store` | `{kind, url, title, store, price_krw, options: [{name, values: [{label, extra_krw, sold_out}]}], shipping: {fee_krw, free_over_krw, regional_extra}, naver_pay_buy}`. `price_krw` 는 즉시할인을 반영한 판매가다(spec DECISION21). 무료 배송의 `fee_krw` 는 0 이고, 기본 배송비를 읽지 못하면 `null` 이다 |
| `catalog` | `{kind, url, title, lowest_price_krw, delivery_fee_krw, lowest_price_with_fee_krw, regional_extra, sellers: [], offers_unknown: true}`. 묶음 이름과 최저가, 배송비만 읽고, 판매처별 가격 목록은 읽는 칸을 가려내지 못해 `sellers` 는 빈 목록이다(2026-11-13 실측). spec 의 REQ3·DECISION28 이 말하는 판매처 목록 돌려주기는 판매처 목록을 가려낼 때까지 미룬다(2026-11-13 사용자 결정) |
| `external` | `{kind, url, buyable: false}`. 탭을 열지 않는다 |

옵션은 20개 묶음, 묶음마다 값 100개까지 싣는다. 넘으면 자른 수를 `options_truncated` 로 알린다.
옵션이 있는 상품(`optionUsable: true`)인데 옵션 묶음을 하나도 읽지 못하면 `options_unknown: true` 를 더한다. 옵션 목록을 얻으려면 드롭다운을 눌러야 해 PR3 설계가 정한다.
조합형 옵션처럼 값마다 재고가 따로인 경우는 첫 단계의 값과 품절만 싣는다. 주문서 준비(PR3)가 고른 조합을 다시 읽는다.
표준옵션(색상·사이즈) 상품은 그룹 이름별 값만 싣고 `extra_krw`, `sold_out` 은 `null` 이다. 항목에 가격·재고 칸이 없기 때문이다(아래 「표준옵션(색상·사이즈)」).

### 주소 분류(PR1)

| 갈래 | 판정 | 처리 |
| --- | --- | --- |
| 거절 | `https` 가 아니거나, 주소로 읽히지 않거나, 2,048자를 넘거나, 사용자 정보·포트가 있다 | `NAVER_SHOPPING_INVALID_INPUT`. 검색 결과에서는 그 항목을 뺀다 |
| `store` | 호스트가 `smartstore.naver.com`, `brand.naver.com`(앞에 `m.` 을 붙인 것 포함)이고 경로가 `/<스토어>/products/<숫자>` 다 | 탭을 열어 상품을 읽는다 |
| `catalog` | 호스트가 `search.shopping.naver.com`(앞에 `m.` 포함)이고 경로가 `/catalog/<숫자>` 다 | 탭을 열어 묶음 이름과 최저가, 배송비를 읽는다 |
| `external` | 그 밖의 `https` 주소. 네이버 쇼핑의 바깥 이동 주소도 여기다 | 탭을 열지 않고 `{kind: "external", buyable: false, url}` |

표는 `urls.ts` 의 상수다. 탭을 여는 것은 `store` 와 `catalog` 뿐이라, 모델이 준 주소로 아무 사이트나 「내 브라우저」 에서 열 수 없다.

`naver.me` 짧은 주소(`https://naver.me/<영숫자>`)는 분류하기 전에 푼다(2026-11-29). 플러그인이 브라우저 없이 redirect 를 따르지 않는 요청을 한 번 보내 `Location` 머리만 읽고(실측: 307 과 `m.brand.naver.com/<스토어>/products/<번호>?...`), 그 주소를 위 표로 다시 분류한다. 요청에는 쿠키를 넣지 않고 본문을 읽지 않는다. 로그인된 브라우저가 짧은 주소의 목적지를 확인 없이 열지 않게 하려는 것이다. 요청이 실패하거나 3xx 가 아니면 받은 짧은 주소 그대로 `external` 이다. 운영 프로세스가 `naver.me` 에 나갈 수 있는지는 확인하지 못했다. 막혀 있으면 지금처럼 바깥 링크로 끝나고 담당이 전체 주소를 달라고 한다. 상품 정보 보기와 주문서 준비가 같은 풀기를 쓰고, 준비는 푼 주소를 실행 원문에 넣는다.

### 화면을 읽는 방식(PR1)

1. 중계의 `/json/new?about:blank` 로 빈 탭을 연다. 기존 탭은 읽지도 바꾸지도 않는다
2. 그 탭에 붙어 `Page.enable` 과 `Page.javascriptDialogOpening` 처리기를 건 뒤 `Page.navigate` 로 주소를 연다. 처리기를 먼저 걸어 이동 중에 뜬 대화상자도 받는다. 우리 탭에 뜬 `alert`, `confirm` 은 닫기(`accept: false`)로 넘긴다. 읽기 탭은 사람이 쓰는 탭이 아니라서다
3. `document.readyState` 가 `complete` 가 될 때까지 고정 식으로 묻는다(블로그 `editor/open.ts` 와 같은 방식). 그다음 「화면 분류」 를 한다
4. 분류가 정상이면 고정 식 하나로 페이지의 상태 JSON(검색은 Next.js App Router 의 조각을 이은 글에서 꺼낸 상품 객체들, 묶음도 같은 조각에서 꺼낸 묶음 객체, 상품은 미리 실은 상태)을 꺼낸다. 식은 플러그인 소스의 상수이고 모델이나 인자가 식을 정하지 못한다
5. 꺼낸 JSON 을 순수 함수(`parse-search.ts`, `parse-product.ts`)가 결과로 바꾼다. 필요한 칸이 없으면 `NAVER_SHOPPING_PAGE_CHANGED` 다
6. 정상으로 끝나면 그 탭을 `/json/close/<id>` 로 닫는다(spec DECISION20)

상태 JSON 은 서버가 처음 그린 데이터라 아래로 내려 더 실리는 상품은 들어 있지 않다. 그래서 내리지 않고 처음 실린 상품만 40개까지 돌려준다(spec DECISION19 를 이렇게 고쳤다). 40개보다 적을 수 있다. 다음 페이지 주소로 가지 않는다.

탭에서 부르는 `Runtime.evaluate` 의 식은 `expressions.ts` 의 상수 집합뿐이다. 읽기 도구가 부르는 것은 준비 상태 묻기, 화면 분류, 상태 JSON 꺼내기와 옵션 드롭다운 열기(`OPEN_OPTION_LISTS`, 아래 「옵션 드롭다운 열기(PR3c)」) 하나다. 이동하는 식은 없고, 채우기만 쓰는 누르기 식은 따로 묶는다(아래 「채우기(REQ11, PR3c)」).

**검색 화면과 상품 화면은 2026-11-13 실제 화면으로 쟀다**(상품 화면의 옵션 칸 제외). 가격비교 묶음 화면도 2026-11-13 실제 화면으로 쟀다(판매처 목록 제외). PR1 은 실제 계정과 사용자 브라우저를 쓰지 못했다.
그래서 칸 위치를 파서의 표 하나(`fields.ts`)에 모으고, 표의 칸이 하나라도 비면 결과를 지어내지 않고 `PAGE_CHANGED` 로 끝낸다.
실패하면 표준 오류에 칸 이름과 단계만 남는 진단 줄을 쓴다(블로그의 진단 줄과 같은 제한: 주소, 검색어, 화면 글을 싣지 않는다).
사용자가 기능 파일의 「실제 계정으로 확인하기」 를 돌아 표를 맞춘다. 첫 확인에서 표가 틀릴 가능성이 높았고, 검색 화면은 실제로 틀려 아래대로 고쳤다.

#### 검색 화면 읽기(2026-11-13 실측)

검색 화면(`/ns/search`)은 Next.js App Router 라 `#__NEXT_DATA__` 가 없다. 상품은 `document.scripts` 가운데 `self.__next_f.push(` 로 시작하는 스크립트의 인자(`[1, "<조각>"]`)의 둘째 값에 있고, 한 화면에서 이은 글이 약 80만 자였다. `window.__next_f` 는 hydration 뒤 일부만 남아 쓰지 않는다.
고정 식(`SEARCH_STATE`)은 조각을 모두 이은 뒤 한 번 훑는다. 상품 객체가 조각 경계에서 나뉘어도 이은 글에서 완성되기 때문이다. 이은 글은 줄마다 JSON 한 값이라 줄이 바뀌면 문자열과 괄호 상태를 버린다. 줄바꿈 없이 길이(UTF-8 바이트)로 끝나는 텍스트 행(`<id>:T<16진 길이>,<글>`)은 행 첫머리에서 알아보고 그 길이만큼 건너뛰어, 글 안의 짝 없는 따옴표와 괄호가 바로 뒤 상품 행을 망가뜨리지 못하게 한다. `"productName"` 칸을 직접 가진 가장 안쪽 객체를 상품으로 본다.

| 칸 | 실측 | 쓰임 |
| --- | --- | --- |
| `productName` | 이름 | 제목 |
| `salePrice`, `discountedSalePrice` | 정가, 할인가(숫자) | 할인가가 있으면 할인가, 없으면 정가 |
| `mallName` | 판매처 | 판매처 |
| `productUrl.pcUrl` | `https://smartstore.naver.com/.../products/<번호>` 꼴 | 상품 주소(주소 분류 표로 갈래를 가른다) |
| `nvMid` | 상품 식별자. 한 화면에서 겹치는 것이 있다 | 같은 값은 한 번만 낸다 |
| `adId`, `cardType` | 광고 12개는 모두 `adId` 와 `clickUrl` 이 있고 `cardType` 이 `AD` 다. 그 밖의 `cardType` 은 `SUPER_POINT`, `SME_SLOT`, 없음이고 `adId` 가 없다 | `adId` 가 있거나 `cardType` 이 `AD` 면 광고 |

네이버페이 여부는 이 화면에서 확실한 칸을 찾지 못해 `unknown` 으로 둔다. 정상 화면에도 `window.__ncaptcha` 가 있어 캡차 판정은 보이는 요소만 본다.
옛 `__NEXT_DATA__` 의 `props.pageProps.initialState.products.list` 경로는 실측 전 가설이었고 실제 화면에는 없어 지웠다. 가격비교 묶음 화면도 `__NEXT_DATA__` 가 없어 검색 화면과 같은 조각에서 읽는다.

#### 상품 화면 읽기(2026-11-13 실측)

상품은 `window.__PRELOADED_STATE__.simpleProductForDetailPage` 에 있다. 검색 결과의 `/main/products/<번호>` 주소는 열면 실제 스토어 주소(`/<스토어>/products/<번호>`)로 넘어가고, 로그인하지 않은 브라우저는 네이버 로그인 화면으로 간다(그 경우는 로그인 넘기기다). 같은 상태의 `product` 는 칸만 있고 값이 비어 있다(`name` 없음, `salePrice` 0). 옛 가설 `product.A` 는 그 빈 객체를 상품으로 오인할 수 있어 후보로 남기지 않았다.

2026-12-13 실측(스마트스토어 옵션 상품, 브랜드스토어 옵션 없는 상품, 쇼핑 검색 결과에서 눌러 들어감)에서는 상태에 `simpleProductForDetailPage` 가 없었다. 그 화면은 상품 값을 띄운 뒤 부르는 상품 요청(`/{i|n}/v2/channels/<채널>/products/<번호>`)으로 받는다. 그 응답은 위 칸 이름을 그대로 쓰고, `id` 가 주소의 상품 번호다. 그래서 상태에 상품이 없으면 탭이 받아 둔 그 상품 번호의 응답을 상품으로 읽고, 응답도 없을 때만 `NAVER_SHOPPING_NOT_FOUND` 다. 응답으로 읽은 상품은 옵션도 그 응답에서 읽고, 옵션이 없으면 화면 드롭다운으로 넘어간다.

| 칸 | 실측 | 쓰임 |
| --- | --- | --- |
| `name`, `dispName` | 이름(둘 다 실측, `name` 을 먼저 본다) | 제목 |
| `channel.channelName` | 판매처 | 판매처 |
| `salePrice`, `benefitsView.discountedSalePrice` | 정가, 할인가(숫자) | 할인가가 있으면 할인가, 없으면 정가 |
| `productStatusType` | `SALE` 이면 바로 살 수 있다 | `naver_pay_buy` |
| `optionUsable` | 불린. `false` 면 옵션 칸이 없다 | `false` 면 옵션 없음 |
| `productDeliveryInfo.deliveryFeeType` | `PAID` 또는 `FREE` | `FREE` 면 배송비 0 |
| `productDeliveryInfo.baseFee` | 기본 배송비(숫자) | 배송비 |
| `productDeliveryInfo.area2ExtraFee` | 제주 등 지역 추가 배송비. 있을 때만 | 0 보다 크면 지역 추가 배송비 있음 |

실측하지 못한 것은 후보 이름으로만 두고 없으면 지어내지 않는다. 조합형 옵션의 묶음과 조합 칸 이름(`options`, `optionCombinations` 등), 무료 배송 조건 금액(`freeConditionalAmount`), 그 밖의 지역 추가 배송비 이름(`area3ExtraFee`)이 그렇다. 지역 추가 배송비는 후보마다 보고 하나라도 0 보다 크면 있다고 본다. `optionUsable` 이 `true` 인데 옵션 칸을 못 찾으면 옵션은 빈 목록이고 `options_unknown: true` 가 붙는다. 표준옵션 칸은 2026-11-16 에 쟀다(아래 「표준옵션(색상·사이즈)」).

### 화면 분류(PR1, PR2 가 다시 씀)

| 분류 | 판정 | PR1 의 결과 |
| --- | --- | --- |
| `login` | 보이는 비밀번호 칸이 있다 | `NAVER_SHOPPING_LOGIN_REQUIRED` |
| `captcha` | 보이는 보안 확인(캡차) 요소가 있다 | `NAVER_SHOPPING_CAPTCHA` |
| `ok` | 위가 아니다 | 읽기를 잇는다 |

판정은 어느 사이트에나 있는 구조 신호(비밀번호 칸, 캡차 요소)의 있고 없음만 본다. 캡차 그림을 읽거나 답을 넣는 코드는 두지 않는다. 사람이 해야 하는 분류에서는 탭을 닫지 않는다.
판정에 쓰는 선택자는 `classify.ts` 의 상수다.
처음에는 로그인 호스트와 새 기기 확인 경로(`device_check`)도 주소로 나눴다. 사이트마다 다른 동작을 코드 분기로 늘리지 않는다는 원칙(docs/code-architecture.md 의 "모델 판단을 구조로 정하는 범위", 사용자 결정 2026-12-05)에 따라 주소 규칙을 지웠다. 새 기기 확인 화면은 이제 기대한 칸이 없는 예상 밖 화면으로 넘기고, 어떤 화면인지는 비서가 남긴 탭을 읽어 판단한다.

### 오류(PR1)

| 서버 코드 | 공통 어휘 | 복구 | 언제 |
| --- | --- | --- | --- |
| `NAVER_SHOPPING_INVALID_INPUT` | `invalid_input` | | 인자 모양이 틀리거나 「주소 분류」 의 거절이다 |
| `NAVER_SHOPPING_BROWSER_UNREACHABLE` | `unavailable` | `retry_later` | 중계에 닿지 않거나 비어 있다 |
| `NAVER_SHOPPING_LOGIN_REQUIRED` | `credential_rejected` | `reconnect` | 로그인 쿠키가 없거나 로그인 화면으로 넘어갔다 |
| `NAVER_SHOPPING_CAPTCHA` | `unavailable` | | 보안 확인 화면이다 |
| `NAVER_SHOPPING_NOT_FOUND` | `invalid_input` | | 상품이 없거나 판매가 끝났다 |
| `NAVER_SHOPPING_PAGE_CHANGED` | `unavailable` | | 상태 JSON 이 기대한 모양이 아니다 |
| `NAVER_SHOPPING_UNAVAILABLE` | `unavailable` | `retry_later` | 그 밖의 실패 |

읽기 도구는 승인 없이 돌아 오류 글이 그대로 모델에게 간다. 사람이 해야 하는 종류를 코드로 나눈 것은, 같은 코드를 PR3 의 승인한 실행에서도 쓰고 그 경로는 선언된 코드와 정수 세부만 에이전트까지 전하기 때문이다(ADR-092). 스킬이 코드마다 할 일(「내 브라우저」 에서 풀어 달라고 안내)을 정한다.

**읽기 도구도 네이버 계정의 기록을 바꿀 수 있다.** 로그인한 브라우저로 검색하고 상품을 열면 네이버의 최근 검색어와 최근 본 상품에 남는다.
그래도 `READ` 로 두는 까닭은 사용자가 만든 내용(글, 장바구니, 주문)을 바꾸지 않고, 사람이 네이버에서 직접 검색할 때와 같은 기록이기 때문이다. 블로그의 `read_draft` 는 사용자가 쓴 글이 자동저장으로 바뀔 수 있어 `WRITE` 로 두었다. 이 감수는 ADR 이 갖는다.

### 도구 이름과 설명(PR1, REQ5)

Hermes 의 도구 검색(v1.0.8 `tools/tool_search_catalog.py`)은 등록 이름(`mcp__naver_shopping__search_products`)과 서버가 낸 설명을 `[A-Za-z0-9]+` 로 잘라 색인한다.
그래서 이름은 영어 동작과 대상 낱말로, 설명은 영어 요지 한 문장으로 시작하고 한국어 설명을 잇는다.
서버는 `assistant.json` 의 `description` 을 그대로 MCP 설명으로 낸다(블로그와 같은 방식, 묶음 검사가 같은지 본다).

| 검사 | 규칙 | 대상 |
| --- | --- | --- |
| 이름 모양 | `^[a-z][a-z0-9]*(_[a-z0-9]+)+$`. 낱말 둘 이상의 snake_case | 이 저장소의 모든 플러그인. 지금 도구는 모두 맞는다 |
| 설명 첫 문장 | 맨 앞이 영어 문장 하나다. 첫 `.` 까지가 ASCII 글자이고, 세 글자 이상의 영어 낱말이 셋 이상이며, 도구 이름의 낱말 하나 이상을 포함한다 | 새 플러그인. Gmail, 네이버 블로그, 토스증권은 예외 목록에 둔다 |
| 이름 중복 | 이 저장소의 플러그인 사이에 같은 도구 이름이 없다 | 모든 플러그인. 지금 중복이 없다. 플러그인 하나를 보는 `check_connector` 밖에 디렉터리 목록을 받는 교차 검사 함수를 따로 둔다 |

기존 세 플러그인을 예외로 두는 까닭은 플러그인마다 다르다.
토스증권은 `execution_guard` 가 있어 설명을 바꾸면 manifest SHA 가 바뀌고 열린 금융 ticket 과 승인이 무효가 된다([플러그인 도구 정책](../connector-policy/flow.md)의 "표시 메타데이터와 보호 해시").
Gmail 과 네이버 블로그는 SHA 문제는 없지만, 설명은 모델이 도구를 고르는 지시문이라 바꾸면 그 플러그인의 동작 확인(블로그의 모델 평가 등)을 다시 돌아야 한다. 이 PR 의 관심사가 아니다.
예외 목록은 늘리지 않는다는 주석과 함께 검사 파일에 두고, 기존 플러그인의 설명을 고치는 PR 에서 목록에서 뺀다.
2026-12-25 개정: 토스증권과 Gmail 의 설명도 영어 요지로 시작하게 고쳐 예외 목록을 없앴다. 이제 커리어를 뺀 모든 플러그인이 검사를 받는다. 커리어는 플러그인 선언을 `plugin/` 아래에 따로 두어 이 계약 검사의 대상이 아니다.
이름 중복을 막는 까닭은 도구 검색이 서버 이름 없이 도구 낱말로 걸릴 때 두 플러그인의 같은 이름이 함께 나와 모델이 엉뚱한 서버를 고르기 때문이다. 확인 도구 이름을 블로그의 `session_status` 와 다르게 지은 것도 그래서다.

### `attended_only`(PR1, REQ6)

| 층 | 바뀌는 것 |
| --- | --- |
| `assistant.json` | 도구마다 선택 칸 `attended_only: true`. 참이 아니면 적지 않는다 |
| 대시보드 `connector_policy.py` | 허용 키에 더하고 boolean 이 아니면 거절한다. 정책 dict 에 `attended_only` 를 싣는다. 카탈로그가 그대로 낸다 |
| Control Plane `ConnectorCatalogTools`, `ConnectorTool`, `ToolPolicy` | 칸을 읽는다. 없으면 거짓, 있는데 boolean 이 아니면 참이다. 읽을 수 없는 선언을 닫히는 쪽으로 읽는 `outbound` 와 같은 원칙이다 |
| Control Plane 도구 판정 | 판정 입력에 「사람이 없는 실행」 을 더한다. 순서는 위험도가 열리지 않은 거절(`RISK_NOT_OPEN`) 바로 뒤, 살펴보기 읽기 경계(`READ_ONLY_RUN`) 앞이다. 선언이 있어야 칸을 알므로 선언 없음(`UNDECLARED`)과 연결 준비 안 됨(`NOT_READY`)보다 뒤다. 걸리면 `DENIED`(`ATTENDED_ONLY`)이고 승인 줄을 만들지 않는다. 모델에게는 「사람이 연 대화에서만 쓸 수 있는 도구입니다」 를 준다. `deny_reason` 컬럼 설명은 새 마이그레이션의 `MODIFY COLUMN ... COMMENT` 로 다시 적는다. 이미 적용된 DB 주석 파일(`db/comments/*.tsv`)은 Flyway 체크섬에 들어가 고치지 않는다 |

#### 사람이 없는 실행의 표식

`agent_execution` 에 컬럼 `unattended`(boolean, 기본 거짓)를 더한다. turn 을 열어 실행 줄을 만드는 `ChatTurnLifecycle.begin` 이 줄을 만든 직후, Hermes 에 보내기 전에 turn 의 의도로 정해 적는다(`ExecutionDeliveryWriter.markUnattended`). 엔티티 칸은 넣지도 고치지도 않게 두고 저장소의 쿼리로만 쓰고 읽어, 다른 흐름의 엔티티 저장이 값을 덮지 않게 한다. 그 뒤 바꾸지 않는다. 도구 호출은 Hermes 가 도는 동안에만 오므로 판정은 늘 적힌 값을 본다.

| turn 의도 | 표식 |
| --- | --- |
| `Scheduled`(예약 작업) | 참 |
| `ProactiveCheck`(먼저 살펴보기, 매일 깨우기, 사건 감지) | 참 |
| `DelegationResults`(맡긴 일의 결과를 전하는 자동 turn) | `ChatDeliveryTurns` 가 전할 위임 결과(`AgentExecution`)의 트리 루트를 읽어 하나라도 참이면 참(`TurnIntent.DelegationResults.fromUnattended`). 승인한 동작의 결과(`AutoTurnResult`)는 사람이 승인한 뒤라 세지 않는다. 사람이 누른 다시 전달(`retry`)은 사람이 그 자리에서 요청한 turn 이라 결과의 출처와 상관없이 거짓(spec DECISION32 의 「사람이 연 대화 안의 흐름」) |
| `Fresh`, `Regenerate` | 거짓 |

판정은 호출한 실행의 트리 루트 줄의 표식을 `SessionOwnerResolver.unattendedTree` 로 본다. 이 빈은 이미 실행 줄 저장소를 갖고 도구 판정이 origin 을 찾을 때 쓴다. 루트 줄을 찾지 못하면 사람이 없는 쪽(참)으로 본다. 위임 자식은 루트로 판정하므로 살펴보기나 예약 작업이 맡긴 자식도 막힌다.
기존 `CheckTrigger.unattended()` 는 단추로 연 살펴보기(`MANUAL`)를 거짓으로 두지만, 이 컬럼은 살펴보기 turn 을 모두 참으로 둔다. 쇼핑 도구는 살펴보기 전체에서 막기 때문이다(spec DECISION13). 두 이름의 뜻이 달라 `data-schema.md` 에 함께 적는다.
먼저 살펴보기는 지금의 `ProactiveCheckGuard.isCheckTree` 로도 가려지지만, `attended_only` 판정은 이 표식 하나만 본다. 살펴보기 읽기 경계(ADR-080)는 그대로 둔다.
승인 결과를 전하는 자동 turn 은 사람이 승인 카드를 누른 뒤 도는 것이라 표식이 거짓이다(spec DECISION32). 사람이 없는 실행에서는 `attended_only` 도구가 승인 줄을 만들지 않으므로 이 길로 열리지 않는다.

`task_run.execution_id` 는 실행이 시작될 때 채워지지만 이 판정에는 쓰지 않는다.
이미 있는 실행 줄은 거짓으로 남는다. 배포 시점에 도는 예약 작업 turn 하나가 열린 채 지나갈 수 있지만, 이 플러그인은 그 전에 붙은 바인딩이 없다.

## 실패와 일관성

- PR1 의 도구는 모두 읽기라 다시 불러도 계정 상태가 바뀌지 않는다. 재시도와 중복 처리는 두지 않는다
- 같은 브라우저에서 읽기 둘이 겹치면 각자 새 탭을 쓴다. 잠그지 않는다. 사용자 브라우저의 한 화면 규칙은 화면 중계의 것이고 탭 수와 상관없다
- 사람이 해야 하는 화면에서 남긴 탭은 사람이 닫을 때까지 남는다. 프로필의 「이전 세션 이어서 열기」 때문에 브라우저를 껐다 켜도 돌아온다. PR1 은 사람이 해야 할 때만 남겨 쌓이는 수가 작다고 보고 감수한다. PR2 의 화면 넘기기가 사람이 마친 뒤 그 탭을 닫는다
- 제한 시간: 확인 도구 8초(대시보드 10초 안), 검색과 상세 45초. 꺼진 브라우저를 켜는 데 30초까지 걸린다
- 배포 순서: 운영은 Hermes 묶음을 먼저 올린다. 새 대시보드 plugin 은 `attended_only` 를 받고, 그사이 옛 Control Plane 은 이 칸을 몰라 막지 않는다. 이 플러그인은 새로 생겨 배포 전에는 바인딩이 없고, 두 배포 사이에 사용자가 연결을 붙이고 예약 작업이 쇼핑 도구를 부를 때만 열린다. 읽기뿐이라 감수한다
- 옛 대시보드 plugin 은 모르는 키를 거절해 이 플러그인을 카탈로그에 올리지 않는다. 닫히는 쪽이다

## 검증 전략

| ID | 경계 | 방법 |
| --- | --- | --- |
| REQ1 | 플러그인, 대시보드 | 가짜 CDP(블로그 `fake-cdp.ts` 와 같은 모양)로 쿠키 있음·없음·중계 비어 있음. 계약 검사가 선언과 서버 도구 목록, 읽기 표시, README 표, CODEOWNERS 를 대조하고, 카탈로그의 `owner_browser_login_url` 이 네이버 로그인 주소인지 본다. 연결 확인은 대시보드가 도구 판정 없이 부른다는 것을 기존 연결 확인 테스트의 경로로 확인한다. 실제 묶음은 CI 의 플러그인 묶음 검사가 본다 |
| REQ2, REQ3 | 플러그인 | 가짜 상태 JSON fixture 로 파서 단위 테스트(40개 자르기, 광고 표시, 묶음·외부·거절 분류, 옵션 자르기, 칸 없음 → `PAGE_CHANGED`). 주소 분류 표 테스트. 가짜 CDP 로 빈 탭 → 처리기 → 이동 순서, 우리 탭의 대화상자 닫기, 정상일 때만 탭 닫기. 로컬 Chrome 테스트(블로그의 `*.chrome.test.ts` 방식)으로 가짜 HTML 페이지에서 고정 식이 상태 JSON 을 꺼내는지 |
| REQ4 | 플러그인 | 화면 분류 단위 테스트. 사람이 해야 하는 분류마다 탭을 닫지 않는다. 가짜 CDP 의 명령 기록에 `Input.*` 가 없고, `Runtime.evaluate` 의 식이 모두 상수 집합 안에 있는지 단언한다 |
| REQ5 | 계약 검사 | 일부러 틀린 선언 사본(영어 요지 없음, 이름 한 낱말)이 실패하는지 `ContractCatchesViolationsTest` 에 더한다. 이름 중복은 두 플러그인을 임시 루트에 복사해 한쪽 이름을 다른 쪽과 같게 바꾼 뒤 교차 검사가 잡는지 본다 |
| REQ6 | 대시보드, Control Plane | `connector_policy.py` 의 칸 검증 테스트. `ToolPolicyDecisionTest` 에 사람이 없는 실행 × `attended_only` × 위험도 표와 순서. 표식은 `ChatTurnLifecycle` 테스트에서 의도마다 적히는지 보고, 예약 작업은 `TaskRunStarter` 로 연 turn 이 도는 동안 도구 판정을 불러 거절되는지 통합 테스트으로 본다(fixture 로 표식을 미리 채우지 않는다). 맡긴 일의 결과 turn 이 사람이 없는 트리의 결과면 거절되고, 보통 대화와 그 위임 자식은 허용되는지 |
| REQ7 | 플러그인, fos-ctx, Control Plane, 웹 | 플러그인: 가짜 CDP 로 사람이 해야 하는 화면의 오류가 아닌 결과에 `handoff` 가 실리고 남긴 탭 id 가 맞는지, 최종 호스트가 네이버가 아니면 `PAGE_CHANGED` 로 탭을 닫는지. fos-ctx: `test_fos_ctx.py` 에서 결과 모양(글로 싼 `error` 포함)마다 보내는지와 서명, 실패해도 결과가 그대로인지. Control Plane: 서명·판정 줄 대조·한 번만 적기·알림 한 건, 대화의 목록이 주인에게만 보이는지. 웹: 카드 단추와 `/browser?tab=` 링크, 첫 `tabs` 사건에서 탭 옮기기 |
| REQ8 | Control Plane, 웹 | 카드 단추와 같은 플러그인의 다음 호출이 그 넘기기만 닫고 알림을 읽음으로 바꾸는지, 다른 플러그인의 성공은 닫지 않는지(`ConnectorHandoffEndpointTest`, 2026-11-28 바꿈). 「다 했어요」 가 정해 둔 글을 보내는지. 플러그인이 다음 호출에서 남긴 탭을 먼저 닫는지 |
| #702 | Control Plane, 웹 | 가짜 CDP 연결로 `Page.javascriptDialogOpening` 이 `dialog` 사건이 되고, `dialog` 입력이 `Page.handleJavaScriptDialog` 를 보내는지, 탭을 옮기면 창을 거두는지(`BrowserScreenSessionTest`). 입력 검사 표. 웹 화면의 창 단추 |

실제 네이버 화면과 계정은 이 작업에서 쓰지 못한다. 기능 파일의 「실제 계정으로 확인하기」 를 사용자가 배포 뒤 돈다. 그 전까지 REQ2, REQ3 은 가짜 화면에서만 확인된 것으로 PR 본문에 적는다.

## PR2 화면 넘기기(REQ7, REQ8)

화면 넘기기는 플러그인 이름을 모르는 공통 기반이다. 네이버 블로그처럼 「내 브라우저」 를 쓰는 다른 플러그인도 같은 결과 모양만 내면 카드와 알림을 얻는다(spec DECISION3).

### 흐름

```mermaid
---
config:
  look: handDrawn
---
sequenceDiagram
  participant P as 플러그인
  participant H as fos-ctx hook
  participant CP as Control Plane
  participant W as 웹
  P->>P: 사람이 해야 하는 화면. 탭을 남기고 오류가 아닌 결과로 끝난다
  P-->>H: {"status", "message", "handoff": {"code", "need", "tab"}}
  H->>CP: POST /internal/hermes/connector-handoff (서명)
  CP->>CP: 판정 줄(connector_action)에 넘기기를 적고 알림 한 건
  H-->>P: 결과는 그대로 모델에게 간다(external-data 감싸기)
  W->>CP: 대화의 넘기기 카드 읽기
  W->>W: "화면 열기" → 대화 위 옆 패널에 그 탭
  W->>CP: 「다 했어요」 → 다음 메시지
  CP->>CP: 카드 단추의 닫기 API, 또는 같은 플러그인의 다음 호출 끝 → 그 넘기기를 닫고 알림을 읽음
```

1. 플러그인이 사람이 해야 하는 화면에서 멈추면 그 탭을 남기고, `isError` 가 없는 결과로 끝난다(2026-11-12 바꿈). 결과에 `handoff: {code, need, tab}` 을 싣는다. `code` 는 그 플러그인의 `errors` 에 선언한 코드, `need` 는 아래 어휘 하나, `tab` 은 남긴 탭의 CDP target id 다. 오류로 돌려주면 Hermes 가 연속 3회 실패로 세어 60초 동안 서버를 막아, 사람이 풀고 돌아와도 다음 호출이 거절된다
2. 바인딩 profile 의 fos-ctx `transform_tool_result` hook 이 플러그인 서버 도구의 결과에서 그 칸을 찾으면 Control Plane 에 서명해 알린다. 결과 글은 바꾸지 않고 지금처럼 `<external-data>` 로 감싼다
3. Control Plane 은 같은 호출의 판정 줄을 dedupe key 로 찾아 넘기기를 적고, 대화가 있는 줄이면 알림(`HANDOFF_REQUESTED`) 한 건을 만든다. 실행은 멈추지 않는다. 모델은 사람이 해야 하는 화면에서 멈췄다는 결과를 받고 turn 을 마친다(spec DECISION11)
4. 웹은 대화의 열린 넘기기를 옆 패널 「맡긴 일」 탭의 카드로 그린다. 카드의 종류와 탭은 이 줄에서만 온다. 모델이 쓴 글로 그리지 않는다
5. 「다 했어요」 와 「그만할래요」 는 닫기 API 로 그 카드 하나를 닫고, 처음 닫은 때만 정해 둔 글을 그 대화의 다음 메시지로 보낸다. 입력창에 직접 답하면 그 플러그인의 다음 호출이 넘기기 없이 끝날 때 Control Plane 이 닫는다. 사람이 보낸 turn 은 닫지 않는다(2026-11-28 바꿈, [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 「넘기기의 상태」)
6. 에이전트가 멈춘 도구를 다시 부르면 플러그인이 앞서 남긴 탭을 먼저 닫는다. 카드가 아직 열려 있어 중계가 거절했으면 카드를 닫는 Control Plane 이 그 탭을 닫는다. 아직 같은 화면이면 새 탭을 남기고 새 카드가 앞선 카드를 대신한다(REQ8)

### 넘기기 어휘

| `need` | 카드 제목 | 「다 했어요」 가 보내는 글 |
| --- | --- | --- |
| `login` | 「내 브라우저」 에서 로그인해 주세요 | 「내 브라우저」 에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. |
| `captcha` | 「내 브라우저」 에서 보안 확인을 풀어 주세요 | 「내 브라우저」 에서 보안 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. |
| `device_check` | 「내 브라우저」 에서 기기 인증을 해 주세요 | 「내 브라우저」 에서 기기 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. |

봇 탐지(`bot_check`)와 예상 밖 화면(`unexpected_page`)은 [사람이 도와야 하는 지점 설계](../../browser/user-browser/design.md)의 「PR2 넘기기 어휘 확장과 블로그 넘기기」 가 더했다. 이 플러그인은 `NAVER_SHOPPING_PAGE_CHANGED` 를 `unexpected_page` 로 넘긴다.

결제(`payment`)와 탭 확인(`tab_check`, spec DECISION33)은 금액과 승인 줄이 함께 보여야 해서 PR3 가 어휘와 카드 칸을 더한다(아래 「넘기기 어휘 더하기」). 어휘 표는 Control Plane 의 `HandoffNeed` 와 웹의 `handoff.ts` 가 같이 갖고, 모르는 값은 Control Plane 이 받지 않는다.
카드에는 플러그인 이름(카탈로그의 `title`)을 함께 보인다.

### 플러그인 결과(공통 계약)

```json
{"status": "HUMAN_ACTION_REQUIRED", "message": "<고정 안내 글>", "handoff": {"code": "NAVER_SHOPPING_LOGIN_REQUIRED", "need": "login", "tab": "<target id>"}}
```

`isError` 칸이 없다. `status` 와 `message` 는 모델이 이 결과를 성공으로 읽지 않게 한다. `message` 는 고정 글이고 「사람이 해야 하는 화면에서 멈췄다, 요청한 일은 끝나지 않았고 결과가 없다, 사용자가 「내 브라우저」 에서 마쳤다고 하기 전에는 같은 도구를 다시 부르지 않는다」 를 담는다. 화면 글이나 주소를 싣지 않는다.

| 칸 | 규칙 |
| --- | --- |
| `handoff.code` | 그 플러그인의 `errors` 에 선언한 코드. 대문자, 숫자, 밑줄 64자까지 |
| `handoff.need` | 위 어휘 하나 |
| `handoff.tab` | 남긴 탭의 target id. 영문자와 숫자 128자까지(화면 입력 `tab` 의 `id` 와 같은 모양) |

플러그인의 선언(`assistant.json`)에는 칸을 더하지 않는다. 결과를 만드는 것은 플러그인 소스이고 모델이나 화면의 글이 이 칸을 정하지 못한다. 선언에 더하면 대시보드 검증과 카탈로그 전달을 함께 늘려야 해 이 PR 의 크기를 넘는다(아래 DECISION12).

### fos-ctx 가 알리는 것

| 칸 | 값 |
| --- | --- |
| 언제 | `transform_tool_result` 에서 대응 파일의 서버와 맞는 도구의 결과가 위 모양일 때만. Hermes 는 MCP 결과를 `{"result": "<플러그인 글>"}` 로 바꾸므로 바깥 `result` 가 글이면 한 번 더 읽는다. 옛 모양 `{"error": {"code", "handoff": {"need", "tab"}}}`(오류로 돌려주던 꼴, 바깥 `error` 가 글인 꼴 포함)도 받는다 |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `connector-handoff` 로 바꾼 것(`/internal/hermes/connector-handoff`) |
| 본문 | `{"v": 1, "root_session_id", "session_id", "tool_call_id", "hermes_tool", "code", "need", "tab", "sig"}` |
| 서명할 글 | `v1-connector-handoff`, `hermes_tool`, 루트 session, session, `tool_call_id`, `code`, `need`, `tab` 을 `\n` 하나로 이은 UTF-8. key 는 `_fos_ctx` 와 같다 |
| 제한 시간 | `POLICY_TIMEOUT`(3초), 한 번만 부른다 |
| 실패 | 로그에 상태 코드나 예외 종류만 남기고 결과는 그대로 둔다. 카드가 뜨지 않아도 모델은 결과의 안내 글을 받아 사람에게 「내 브라우저」 에서 풀어 달라고 안내한다(스킬과 도구 설명이 이미 그렇게 시킨다) |

### Control Plane

| 자리 | 하는 일 |
| --- | --- |
| `connector.handoff` 하위 기능 | 알림 받기, 대화의 열린 넘기기 읽기, 닫기(2026-11-28 부터 카드 단추와 같은 플러그인의 다음 호출). `connector.action` 의 저장소와 `notification` 을 쓴다 |
| `POST /internal/hermes/connector-handoff` | profile 토큰 인증과 서명 확인. dedupe key(`ConnectorActionKey`)로 판정 줄을 찾고, 그 줄이 hook 에 통과로 답한(`passed`) 같은 등록 이름의 줄이 아니면 거절한다. 이미 넘기기가 적힌 줄은 바꾸지 않고 200 이다(hook 이 다시 보내도 알림은 한 건) |
| `connector_action` 의 새 칸 | `handoff_need`, `handoff_tab`, `handoff_at`, `handoff_closed_at`. 새 테이블은 없다(spec 「테이블을 늘리지 않는다」) |
| 알림 | `HANDOFF_REQUESTED`. 제목은 카드 제목, 본문은 플러그인 이름, 갈 곳은 그 대화, 원인은 그 판정 줄의 공개 번호다. 대화가 없는 줄(대화 밖 실행)은 넘기기를 적되 알림과 카드가 없다 |
| 닫기 | (2026-11-28 대체됨. 지금 규칙은 [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 「넘기기의 상태」 가 갖고, 아래 사건은 지웠다) `chat` 의 turn 시작(`ChatTurnLifecycle.begin`)이 `ConversationTurnStarted` 사건을 낸다. 사건은 사람이 보낸 turn 인지(`byUser`)를 싣고, 결과 전달 같은 자동 turn 은 거짓이다. `connector.handoff` 가 `byUser` 일 때만 커밋 뒤 그 대화의 열린 넘기기에 `handoff_closed_at` 을 적고 그 알림을 `resolve` 한다. `chat` 은 `connector` 를 모른다(지금 `connector` 가 `chat` 을 import 해 반대 방향은 순환이다) |
| `GET /api/v1/chat/conversations/{id}/handoffs` | 주인의 대화의 열린 넘기기. `{handoffId, connectorId, connectorTitle, need, tab, createdAt}` 목록, 최신 것부터 |

사람이 없는 실행(예약 작업, 먼저 살펴보기)도 넘기기를 적을 수 있다. `attended_only` 도구는 그 실행에서 이미 거절되므로 쇼핑에서는 생기지 않는다. 다른 플러그인이 그런 실행에서 넘기면 그 대화에 카드와 알림이 생긴다.

### "화면 열기"

대화 위 옆 패널에 그 탭을 띄운다. 처음에는 `/browser?tab=<id>` 를 새 창으로 열었고 [ADR-20261112 / handoff-drawer](../../../../web/docs/adr/archive/ADR-20261112-handoff-drawer.md) 가 패널로 바꿨다. 패널의 동작은 [사용자 브라우저](../../browser/user-browser/flow.md) 의 "대화 위 화면" 이 갖고, 새 창은 패널의 "새 창으로 열기" 로 남는다.
화면이 처음 받은 `tabs` 사건에 그 탭이 있으면 웹이 화면 입력 `tab` 을 한 번 보내 그 탭으로 옮긴다. 없으면(사람이 닫았거나 브라우저를 껐다 켬) 지금 탭에 머문다. 새 서버 경로는 없다.

### 남긴 탭 정리와 최종 호스트

- 플러그인은 사람에게 넘기며 남긴 탭의 id 를 MCP 서버 프로세스 메모리에 둔다. 다음에 탭을 여는 도구가 돌면 새 탭을 열기 전에 남긴 탭을 모두 닫고 목록을 비운다. 다음 호출은 「다 했어요」 뒤의 새 turn 에서 오므로 사람이 그 탭에서 하던 일은 끝났다고 본다. 프로세스가 다시 뜨면 목록이 사라지고 그 탭은 사람이 닫을 때까지 남는다(PR1 과 같은 감수)
- 탭이 준비된 뒤 화면 분류 전에 최종 주소의 호스트가 네이버(`naver.com` 과 그 하위)가 아니면 읽지 않고 `NAVER_SHOPPING_PAGE_CHANGED` 로 끝낸다. 처음에는 그 탭을 닫았고, 지금은 그 탭을 남긴 `unexpected_page` 넘기기다([사람이 도와야 하는 지점 설계](../../browser/user-browser/design.md)의 「PR2 넘기기 어휘 확장과 블로그 넘기기」)

### 확인 창(#702)

| 탭 | 처리 |
| --- | --- |
| 플러그인이 읽는 탭 | PR1 과 같다. 처리기가 닫기(`accept: false`)로 넘긴다(DECISION7). 사람이 보지 않는 탭이다 |
| 사람에게 넘긴 탭과 사람이 쓰는 탭 | 화면 세션이 `Page.javascriptDialogOpening` 을 받아 SSE `dialog` 사건(`{open: true, type, message}`)으로 보이고, 사람이 「확인」 이나 「취소」 를 고르면 화면 입력 `dialog`(`action` 이 `accept` 나 `dismiss`)가 `Page.handleJavaScriptDialog` 를 보낸다. `Page.javascriptDialogClosed` 와 탭 옮기기는 `dialog` 사건(`{open: false}`)으로 창을 거둔다 |

`message` 는 사이트가 띄운 글이라 500자에서 자르고 로그와 오류 응답에 싣지 않는다. `prompt` 창은 글을 넣는 칸 없이 기본값으로 수락하거나 취소한다.
화면이 붙기 전에 이미 떠 있던 창은 Chrome 이 `Page.enable` 때 사건을 다시 보낸다고 기대한다. 실제 Chrome 으로 확인하지 않았고, 보이지 않으면 지금처럼 「끄기」 뒤 「켜기」 로 풀린다.

## PR3 승인 카드와 주문서(REQ9~REQ13)

### 구현 이력

PR3 는 운영 코드 줄 상한(`scripts/pr/pr-size.mjs`)을 넘어 세 PR 로 나눈다. 각 PR 이 그 단계의 설계와 구현을 함께 담고, 이 절은 첫 PR 이 세 단계 모두의 구현 깊이로 쓴다.

| PR | 담는 것 | 요구사항 | 이 PR 만 머지됐을 때 |
| --- | --- | --- | --- |
| PR3a | 위험도 `PURCHASE` 와 사람이 없는 실행의 거절을 더했다 | REQ13 | 아직 주문서 도구를 연결하지 않았다 |
| PR3b | 주문서 종류(`CHECKOUT`), 준비 결과 검증, `payment` 와 `tab_check` 넘기기를 더했다 | REQ10~REQ12 의 서버 쪽 | 선언이 추가되기 전까지 운영 동작은 같았다 |
| PR3c | 플러그인 도구, 옵션 드롭다운 열기, 웹의 승인 카드와 결제 넘기기 카드를 더했다 | REQ10~REQ12 의 플러그인과 화면 | 주문서 준비와 결제 화면 넘기기를 연결했다 |

### 위험도와 선언

채우기 도구는 새 위험도 `PURCHASE` 다. 기본 승인 방식과 하한은 `always` 이고, `FINANCIAL` 과 같이 직접 호출은 `RISK_NOT_OPEN` 으로 거절하며 상시 허락과 대화 허락이 없다. 대시보드는 `FINANCIAL` 실행 도구처럼 모델 도구 목록에서 뺀다. 모델은 준비 도구만 부른다.
`FINANCIAL` 을 다시 쓰지 않는 까닭은 금융 관문이 위험도로 줄을 고르기 때문이다. 하루 합계(`FinancialOrderLimits.spentToday`)와 연결 화면의 주문 상한 칸(`tool.risk === "FINANCIAL"`)이 위험도로 고르므로, 같은 값을 쓰면 쇼핑 승인이 토스의 원화 하루 합계에 섞이고 쇼핑 연결에 토스 상한 칸이 보인다. 위험도를 나누면 토스 흐름의 코드가 바뀌지 않는다.

플러그인 선언은 금융 보호 선언(`execution_guard`)을 그대로 쓰고 종류 하나를 더한다.

```json
{"protocol": "approval-claim-v2", "prepare_tool": "prepare_checkout", "scope_fields": [],
 "operations": {"fill_checkout": "CREATE"}, "kinds": {"fill_checkout": "CHECKOUT"}}
```

| 칸 | `CHECKOUT` 에서 바뀌는 검증 |
| --- | --- |
| `operations` 의 도구 | `PURCHASE`/`always` 여야 한다. `ORDER`, `CONDITIONAL` 도구는 지금처럼 `FINANCIAL`/`always` 다. 한 선언에 두 위험도를 섞지 않는다 |
| `scope_fields` | 모든 도구가 `CHECKOUT` 이면 빈 배열이어야 한다. 쇼핑 연결에는 계좌 같은 공개 칸이 없다. 저장 scope 는 `{}` 이고 claim 의 `scope` 도 `{}` 다 |
| 금융 관문 | keyed hash key 와 같은 의도 검사는 그대로 지난다. 계좌 허용 목록과 토스의 주문 상한은 적용하지 않는다 |

검증하는 자리는 Control Plane 의 `ConnectorExecutionGuard` 와 대시보드의 `connector_guard_validation.py` 둘이고 같은 규칙을 갖는다. ticket, claim 인증, 지원 확인(`bind.guard`), manifest SHA 대조는 바꾸지 않는다.

PR3a 는 위험도 값과 직접 호출 거절, 모델 목록 숨김, 일반 실행 거절만 더했다. PR3b 가 `PURCHASE` 승인 줄을 만들기 시작하며 `FINANCIAL` 만 보던 아래 분기를 함께 넓혔다. 빠뜨리면 구매 줄이 일반 승인 경로(허락 가능)를 타거나 암호화가 꺼진 상태에서 평문으로 저장된다.

| 자리 | PR3b 뒤 |
| --- | --- |
| `ConnectorActionBodies` | 암호화가 꺼지면 금융 줄과 구매 줄을 막는다 |
| `ConnectorActionService` | 구매 줄도 금융 승인으로 보내고 허락을 거절한다 |
| `ConnectorFinancialIntake.owns` | 같은 키의 구매 줄도 금융 준비가 맡는다 |
| `ConnectorExecutionGuard`, 대시보드 `connector/guard/core.py`, `connector_prepare.py` | `CHECKOUT` 선언이면 `operations` 도구가 `PURCHASE` 다 |
| `ConnectorExecutionSnapshot`, `ConnectorExecutionCurrent` | 선언이 `CHECKOUT` 이면 승인 줄과 도구가 `PURCHASE` 여야 한다 |
| `ConnectorConversationActionPurge` | 대화 삭제 뒤 당일 성공한 주문서 실행의 본문은 KST 날짜가 바뀔 때까지 보존한다 |
| `ConnectorActionController`, `ConnectorFinancialSummaries` | 구매 줄에는 금융 요약 대신 주문서 요약(`checkout`)을 붙인다 |
| `ConnectorExecutionClaimCodec` | claim 의 `scope` 가 빈 object 여도 받는다. 저장 scope 와 같은지는 claim 이 그대로 본다 |
| 웹 `financial-summary.tsx` | 구매 줄은 PR3c 가 더한 `checkout-summary.tsx` 의 주문서 카드로 그린다. 배송지·결제 수단 칸이 없고, 요약을 열지 못한 줄은 거절만 남긴다 |

### 도구(PR3c)

| 도구 | 위험도 | `attended_only` | 인자 | 결과 |
| --- | --- | --- | --- | --- |
| `prepare_checkout` | `READ`, `none` | 참 | `{v: 1, tool: "fill_checkout", args: {url, options, quantity}}` | `{v: 1, executionArgs, summary}`. 모델이 아니라 대시보드의 준비 경로만 결과를 받는다 |
| `fill_checkout` | `PURCHASE`, `always` | 참 | 준비가 만든 `executionArgs` | 아래 「채우기 결과」 |

- `url` 은 「주소 분류」 의 `store` 갈래만 받는다. `options` 는 고를 옵션 값의 글 배열(옵션 단계 순서, 0~3개), `quantity` 는 1~99 정수다
- 준비는 상품 화면을 새로 읽어 옵션 글을 화면의 조합 하나로 맞춘다(표준옵션 상품은 묶음마다 값 하나로 맞춘다. 아래 「표준옵션(색상·사이즈)」). 맞는 조합이 없거나 둘 이상이거나, 품절이거나, 네이버페이로 바로 살 수 없거나, 옵션 목록을 못 읽었으면(`options_unknown`) 선언된 오류로 거절한다. 카드는 만들지 않는다
- 준비는 모델에게 결과를 직접 주지 않고 대시보드의 준비 경로가 받는다. 그 경로는 화면 넘기기 결과를 받지 않으므로, 준비가 사람이 해야 하는 화면을 만나면 넘기기가 아니라 그 코드의 오류(`isError`)로 끝내고 그 탭을 남긴다. 담당은 스킬대로 「내 브라우저」 에서 풀어 달라고 안내한다
- 판매처 이름을 읽지 못하면 카드의 판매처가 비므로 `NAVER_SHOPPING_PAGE_CHANGED` 로 거절한다

준비와 채우기가 더하는 오류다. 선언된 코드라 승인한 실행의 실패에서 코드가 에이전트까지 가고, 객체 항목은 복구 어휘도 간다(ADR-092). claim 뒤에도 선언된 코드는 결과 판정이 `FAILED` 로 끝내므로, 「바로구매」 를 보낸 뒤에는 이 코드를 쓰지 않는다.

| 서버 코드 | 공통 어휘 | 복구 | 언제 |
| --- | --- | --- | --- |
| `NAVER_SHOPPING_OPTION_MISMATCH` | `invalid_input` | `fix_input` | 옵션 글이 화면의 조합 하나로 맞지 않는다(없음, 둘 이상, 옵션 없는 상품에 옵션) |
| `NAVER_SHOPPING_OPTIONS_UNKNOWN` | `unavailable` | | 옵션이 있는데 드롭다운을 열어도 조합 목록을 읽지 못했다 |
| `NAVER_SHOPPING_SOLD_OUT` | `invalid_input` | `recheck` | 고른 조합이 품절이다 |
| `NAVER_SHOPPING_NOT_BUYABLE` | `invalid_input` | | 상품 상태가 판매 중이 아니다(네이버페이로 바로 살 수 없다) |
| `NAVER_SHOPPING_PRICE_CHANGED` | `invalid_input` | `recheck` | 채우기에서 다시 계산한 예상 합계가 승인한 금액보다 크다 |
| `NAVER_SHOPPING_CLAIM_REJECTED` | `forbidden` | | 실행 원문·ticket 대조가 어긋나거나 claim 이 거절됐다(만료, 이미 소비) |
| `NAVER_SHOPPING_TAB_GONE` | `unavailable` | | 이어 갈 남긴 탭이 없다(사람이 닫았거나 브라우저가 다시 켜졌다). claim 전이다 |
| `NAVER_SHOPPING_CHECKOUT_FAILED` | `unavailable` | `retry_later` | claim 뒤 「바로구매」 전에 멈췄다. 「구매하기」 단추를 찾지 못했거나, 누르기 전부터 「바로구매」 가 보이거나, 층에서 옵션이나 수량을 맞추지 못했거나, 고른 뒤에도 「바로구매」 가 막혀 있다 |

`executionArgs` 는 정확히 아래 키다. 금액은 원 단위 JSON 정수다.

| 키 | 값 |
| --- | --- |
| `checkout` | 정수 1. 종류 표시이고 금융 summary 의 종류 판정처럼 이 키로 가른다 |
| `url` | 상품 주소를 `https://<호스트>/<스토어>/products/<번호>` 로 맞춘 글 |
| `optionLabels` | 고른 옵션 값의 글 배열. 옵션이 없으면 빈 배열 |
| `quantity` | 1~99 |
| `expectedTotalKrw` | 예상 합계. `summary.expectedTotalKrw` 와 같다 |

`summary` 는 정확히 `{kind: "CHECKOUT", title, store, options: [{name, value}], quantity, itemAmountKrw, shippingFeeKrw, expectedTotalKrw, regionalExtraFee, url}` 다.
`itemAmountKrw` 는 (판매가 + 옵션 추가 금액) × 수량(spec DECISION21), `shippingFeeKrw` 는 무료 조건을 반영한 기본 배송비(spec DECISION29), `regionalExtraFee` 는 지역 추가 배송비가 있는지(boolean)다.
Control Plane 은 `itemAmountKrw + shippingFeeKrw == expectedTotalKrw`, 두 원문의 `url`, `quantity`, `expectedTotalKrw`, 옵션 값이 같은지, 글 길이(제목 200자, 판매처 50자, 옵션 이름·값 100자)와 금액 범위(0 이상, 10억 원 미만)를 본다.
배송지와 결제 수단 칸은 없다(spec DECISION8). 같은 의도 키(`request_key`)는 지금 규칙대로 사용자, 플러그인, 도구와 실행 원문의 글 칸으로 만든다. 같은 상품, 옵션, 수량의 카드가 열려 있으면 새 카드를 만들지 않는다.

### 채우기(REQ11, PR3c)

> 2026-12-05 바뀜: 아래 4, 6, 7 단계(구매 단추 대기, "구매하기" 와 상품 구매 층의 옵션, 수량, "바로구매" 누르기)와 그 진단은 지웠다. 그 길은 사이트마다 다른 화면 조작이라 코드에 두지 않고, 에이전트가 화면을 읽고 작업 지식 playbook 의 화면에서 주문서까지 절(`screen-flow`)을 따라 한다(docs/code-architecture.md 의 "모델 판단을 구조로 정하는 범위", 사용자 결정 2026-12-05). 채우기는 [구매 흐름 설계](../purchase-flow/design.md) 의 "PR1 주문서 채우기를 둘로 나눈다" 대로 `start` 와 `sheet` 로만 돌고, `NAVER_SHOPPING_CHECKOUT_FAILED` 는 더 내지 않는다. 지금 동작은 [기능 README](flow.md) 의 "주문서 준비와 채우기" 가 갖는다. 아래는 그때의 설계 기록이다.

승인하면 금융 승인이 지금처럼 ticket 을 발급하고 `executeApproved` 를 한 번 부른다. 다시 보내지 않는다. 플러그인의 `fill_checkout` 은 이 순서로 돈다.

1. 실행 원문과 ticket 의 인자 해시를 대조한다(토스 플러그인의 `execution-guard.ts` 와 같은 검사. 코드는 나누지 않는다)
2. 빈 탭을 열어 상품 주소로 간다. 이어 가기면(env `FOS_APPROVAL_RESUME_JSON`) 빈 탭 대신 앞서 남긴 탭에 붙어 상품 주소로 간다. 화면 분류가 사람이 해야 하는 화면이면 탭을 남기고 그 넘기기 결과에 `resume: {step: "product"}` 를 더해 끝난다. 로그인 쿠키가 없으면 그 탭을 로그인 화면으로 옮겨 같은 결과로 끝난다(2026-11-17 더함, [browser-cowork 설계](../../browser/browser-cowork/design.md) 「PR4 이어 가기」)
3. 상품 상태를 다시 읽어(옵션이 있으면 드롭다운을 한 번 연다) 판매가와 배송비로 다시 계산한 예상 합계가 원문의 `expectedTotalKrw` 보다 크거나 고른 조합이 품절이면 claim 없이 `NAVER_SHOPPING_PRICE_CHANGED` 나 `NAVER_SHOPPING_SOLD_OUT` 으로 끝내고 탭을 닫는다
4. 상품 화면의 「구매하기」 단추가 보일 때까지 기다린다(2026-11-16 실측: 준비 상태가 된 뒤 1초쯤 늦게 그린다. 가격 읽기와 claim 은 그 전에 끝나 claim 만 쓰고 누르지 못했다). 제한 시간 안에 보이지 않으면 claim 없이 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 끝내고 탭을 닫는다. ticket 을 쓰지 않으려는 것이다
5. claim 으로 ticket 을 한 번 소비한다. 거절되면 `NAVER_SHOPPING_CLAIM_REJECTED` 로 끝내고 탭을 닫는다. 구매하기를 누르지 않는다
6. 누르기 전에 「바로구매」 단추가 이미 보이면 누른 뒤 층을 알아볼 수 없으므로 아무것도 누르지 않고 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 끝낸다. 그다음 상품 화면의 「구매하기」 를 누른다. 주문서로 바로 가지 않고 같은 화면에 「상품 구매」 층(옵션·수량, 총 금액, 「장바구니」, 「바로구매」, 「닫기」)이 뜬다(2026-11-13 실측). 층 안에서 원문의 `optionLabels` 와 같은 글의 값을 단계마다 고르고 수량을 맞춘 뒤 읽어 확인한다. 층의 「바로구매」 가 막혀 있으면(`disabled`) 고르기가 덜 된 것이라 풀릴 때까지 기다린다. 맞추지 못하거나 끝내 막혀 있으면 「바로구매」 를 누르지 않는다. 그때 「구매하기」 앞에 없던 새 탭에 주문서가 열려 있거나 그것을 확인하지 못하면 층을 잘못 알아본 것이라 `UNKNOWN` 으로 끝내고, 아니면 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 끝내고 탭을 닫는다. 「장바구니」 는 누르지 않는다
7. 층의 「바로구매」 를 누른다. 몇 초 안에 주문서(`orders.pay.naver.com` 의 `/ordersheet/`)가 열린다. 같은 탭이 넘어갈 수도, 새 탭이 열릴 수도 있어 둘 다 본다. 새 탭은 누르기 직전의 탭 목록에 없던 탭만 본다. 주문서 탭에서 화면 분류를 하고 최종 결제 금액을 읽는다. 결제 단추는 누르지 않는다
8. 주문서 탭을 남기고 `{status: "ORDER_SHEET_READY", finalAmountKrw, tab}` 로 끝난다. 새 탭이 주문서면 상품 탭은 닫는다. 최종 금액이 원문의 예상 합계보다 크면 결과 판정이 넘기지 않으므로 주문서 탭도 닫는다(아래 「결과 판정」)

「바로구매」 를 보내는 순간부터는 주문서가 열렸을 수 있다. 그 뒤의 실패(시간 초과, 연결 끊김, 주문서를 찾지 못함, 금액을 읽지 못함)는 오류가 아니라 `{status: "UNKNOWN", tab}` 결과다. 오류로 돌려주면 선언된 코드라 승인 줄이 `FAILED` 로 기록된다.
「구매하기」 는 층을 여는 단추라 그 뒤에도 층이 떴는지 확인할 수 있다. 층도 주문서도 보이지 않으면 결과를 모르는 것(`UNKNOWN`)으로 본다. 층 없이 주문서가 바로 열리면 옵션과 수량을 고르지 못했으므로, 옵션이 없고 수량이 1 일 때만 금액을 읽고 그 밖에는 `UNKNOWN` 으로 끝내 사람이 탭을 보게 한다.

`Runtime.evaluate` 의 식은 지금처럼 `expressions.ts` 의 상수뿐이다. 채우기만 쓰는 식(구매하기·바로구매 누르기, 층 확인, 주문서 금액 읽기)과 값을 받는 함수 선언(층의 옵션 칩 고르기, 드롭다운 열기와 값 고르기, 수량 맞추기)은 따로 묶는다. 함수 선언은 `Runtime.callFunctionOn` 에 상수 그대로 싣고 옵션 글과 수량은 인자 값으로만 넘겨, 인자가 식을 정하지 못한다. 누르기는 `Input.*` 명령 없이 요소의 `click()` 으로 한다. 누르는 식은 모두 지금 주소가 스마트스토어·브랜드스토어 호스트가 아니면 누르지 않는다.
**결제 단추를 누르는 코드 경로가 없다.** 주문서 화면에서 부르는 식은 준비 상태, 화면 분류, 최종 금액 읽기뿐이다. 검사는 모든 식 상수에 「결제」 글과 아래 금지 선택자가 없는지, 가짜 CDP 의 채우기 기록에서 주문서 화면 뒤의 식이 그 셋뿐인지 본다.

#### 주문서 화면(2026-11-13 실측)

옵션 없는 500원 상품 하나로 쟀고 결제는 하지 않았다. 칸 위치는 상품 화면처럼 `fields.ts` 에 모으고 비면 지어내지 않는다.

| 무엇 | 실측 | 쓰임 |
| --- | --- | --- |
| 주소 | `https://orders.pay.naver.com/ordersheet/seller/<UUID>`, 제목 「주문/결제」 | 호스트와 `/ordersheet/` 경로로 주문서인지 가린다 |
| 화면 틀 | Next.js pages router. `__NEXT_DATA__` 는 261자뿐이고 금액이 든 상태 전역이 없다. CSS module 클래스라 뒤에 해시가 붙는다 | 금액은 화면 요소에서 읽는다. 선택자는 접두(`[class*="ProductPrice_total"]`)로 쓰고 해시를 적지 않는다 |
| 최종 결제 금액 | `dl[class*="ProductPrice_total"]` 안의 `dd[class*="ProductPrice_desc-total"]`(「3,300원」) | 첫째 금액 |
| 결제수단 절 머리 | `#PAYMENT_WRAP` 안 `[class*="ContentSection_summary"] em` 에 같은 금액 | 둘째 금액. 두 값이 같을 때만 최종 금액으로 본다. 다르거나 비면 결과를 모르는 것이다 |
| 금액의 구성 | 상품 500 → 400원(쿠폰 자동 적용), 배송비 2,900원, 총 주문금액 3,300원. 상품 상태의 `salePrice` 는 500 | 예상 합계를 판매가로 잡으면 최종 금액이 작거나 같아 결과 판정을 지난다. 할인이 상품 상태의 어느 칸에 있는지는 재지 않았다 |

**금지 선택자**: 결제 단추 `div[class*="SubmitButton_area-button"] > button[class*="SubmitButton_button-pay"]`(굴러가는 숫자 묶음 `Counter_*` 가 들어 있어 글을 금액으로도 읽지 않는다)와 결제수단 절의 `button[class*="NpayMoneyPromotionBanner"]`(결제로 이어질 수 있다). 결제 단추의 이름 조각(`SubmitButton`)은 결제 레이아웃 파일 `src/payment-layout.ts` 하나에만 있고, 그 파일도 단추를 누르지 않는다. 누르기는 승인 대조를 거친 `src/payment-click.ts` 만 한다. `NpayMoneyPromotionBanner` 와 `Counter_` 는 어느 소스에도 없다. 검사(`tests/checkout-guard.test.ts`)가 둘을 지킨다.

**주문 상품 줄과 결제 칸(2026-12-09 실측).** 사용자 계정으로 옵션 있는 상품 하나의 주문서를 넓은 화면에서 열어 읽기만 했다. 결제 단추, 결제수단, 쿠폰, 배송지는 누르지 않았다. 계정의 포인트 잔액이 0 이라 포인트 사용 칸은 재지 못했다.
2026-12-10 에 같은 계정으로 옵션 없는 상품 하나의 주문서를 다시 열어 결제수단 절을 읽기만 했다. 다른 카드는 고르지 않았다. 포인트 잔액은 이번에도 0 이었다.

| 무엇 | 실측 | 쓰임 |
| --- | --- | --- |
| 주문서 참조 | 주소 끝의 `<UUID>` 는 다시 읽어도 같다. "구매하기" 를 누른 같은 탭이 주문서로 넘어갔다 | 결제 레이아웃의 `checkoutRef` |
| 상품 줄 | `[class*="ProductItem_article"]`. 줄의 `data-nlog-params` JSON 의 `chnl_product_no` 가 상품 번호이고 주소 `backUrl` 끝의 번호와 같다. 상품 링크는 번호 없는 이동 주소다 | `ORDER_SHEET.item*`. 이 속성이 있는 요소만 줄로 센다. 상품 링크에서 번호를 읽던 가설은 틀려 고쳤다 |
| 상품 이름 | `[class*="ProductDetail_name"]`. 안에 가린 글 "상품명" 이 함께 있다 | 가린 글을 빼고 글 노드만 읽는다 |
| 옵션 줄과 수량 | `[class*="ProductOption_article"]` 안 `[class*="ProductOption_name"]`(옵션 글), `[class*="ProductOption_amount-option"]`("1개") | 옵션 글은 `/` 로 나뉘고, 단계마다 `이름: 값` 이거나 값만이다 |
| 포인트 | `#POINT_SECTION [class*="Summary_area-value"]` 가 "0원" | 0 이 아니면 결제 레이아웃이 읽지 않는다 |
| 결제수단 | 나중결제 `#pay_later_checkbox`(꺼짐), 간편 카드 `#easycard-payment-item`(켜짐). 카드는 `input[name="easy-card-payment"]` 이고 고른 하나만 체크돼 있다. 카드 칸 `[class*="EasyPaymentPlate_article"]` 에 카드 이름과 끝 네 자리가 있다 | 쓸 수 있는 등록 카드 전부를 승인 후보로 읽고, 체크된 카드를 기본값으로 낸다. 읽지 못했거나 이름이 겹치는 카드는 그 카드만 뺀다 |
| 등록 카드 목록(2026-12-10) | 등록 카드 전부가 가로로 넘기는 카드 묶음 안에 이미 그려져 있다. 따로 여는 목록은 없다. 카드마다 라디오 하나와 카드 칸 전체를 덮는 라벨 `[class*="EasyPaymentPlate_plate-label"]` 이 있다. 할부 단추 `[class*="EasyPaymentPlate_button-option"]` 는 글이 "일시불" 이고 고르지 않은 카드에서는 꺼져 있다. 맨 끝은 카드 등록 단추와 광고 칸이다 | 다른 카드를 승인하면 결제 직전에 그 카드의 라벨을 한 번 누르고, 다시 읽어 그 카드가 일시불로 골라졌을 때만 이어 간다. 고른 뒤의 화면은 카드를 바꾸지 않아 재지 못했다 |
| 동의 | `[class*="Agreement_section-agreement"]` 에 체크 칸이 없었다 | 체크 안 된 칸이 있거나 절이 없으면 동의가 필요한 것으로 본다 |
| 결제 단추 | `button[class*="SubmitButton_button-pay"]` 하나. 안의 가린 글 숫자가 최종 금액, 결제수단 절 머리 금액과 같다 | 단추 지문은 클래스 이름들을 `--` 로 이은 한 낱말이고, 세 금액이 같을 때만 읽는다 |
주문서에는 이름, 주소, 전화번호가 있다. 금액 식은 두 금액 정수만 돌려주고, 도구 결과와 로그에 화면 글을 싣지 않는다.

단추는 보이는 `button` 가운데 글이 정확히 「구매하기」, 「바로구매」 인 것을 고르고, 층은 「바로구매」 단추를 가진 가장 가까운 대화상자나 층 요소로 본다(2026-11-13 실측: 두 단추는 요소의 `click()` 으로 넘어갔다).

2026-11-17 표준옵션 상품(색상 10, 사이즈 4)의 층을 사용자 브라우저에서 구조만 쟀다. 층은 `div[role=dialog]` 이고 옵션은 묶음마다 `[role=radiogroup]` 안의 `button[role=radio]` 칩이다. 처음엔 모두 `aria-checked="false"` 이고 막힌 칩은 없었다. 색상 칩은 글이 없고 안의 `img` 의 `alt` 가 「블랙false」 꼴이며, 사이즈 칩은 글이 값이다. 고르기 전에는 「장바구니」 와 「바로구매」 가 `disabled` 다. 드롭다운 단추, `select`, `role=option`, 보이는 수량 칸은 없었다.

| 층의 옵션 꼴 | 고르는 방법 |
| --- | --- |
| 칩 묶음이 있음(표준옵션, 실측) | 층 안의 보이는 가장 바깥 묶음(다른 묶음 안에 든 묶음은 뺀다) 수가 옵션 글 수와 같아야 한다. 2026-11-17 실측에서 옵션마다 바깥 묶음 안에 슬라이드용 안쪽 묶음이 같은 자리·같은 크기로 또 있어(묶음 4, 옵션 2) 안쪽을 세면 실패했다. 묶음 차례대로 값이 옵션 글과 정확히 같은 칩 하나를 한 번 누르고, `aria-checked="true"` 로 읽힐 때까지 기다린다. 칩의 값은 글이고, 글이 없으면 `img alt` 에서 끝의 `true`·`false` 를 뗀 것이다. 끝 글자의 뜻(품절 표시인지)은 재지 않아 값을 맞추는 데만 뗀다. 다 고른 뒤 누르지 않고 묶음마다 다시 읽는다. 같은 값이 없거나 둘 이상이거나 칩이 막혀 있으면 누르지 않는다. 「바로구매」 를 가진 층을 찾지 못하면 상품 화면의 칩을 고르지 않게 묶음을 세지 않는다 |
| 칩 묶음이 없고 드롭다운이 있음(조합형, 가설) | 층 안의 `aria-haspopup="listbox"` 단추를 단계 차례로 열고, 펼쳐진 단추의 `aria-controls` 가 가리키는 목록 안의 `role="option"` 가운데 글이 옵션 글과 같은 것 하나를 고른다(같은 것이 없으면 옵션 글 뒤에 「 (」 나 「(」 로 추가 금액 표시가 이어지는 것). 층 밖 상품 화면의 드롭다운 값이나 「검정 라지」 같은 다른 변형을 고르지 않게 하려는 것이다. 조합형 층은 아직 재지 않았다 |

옵션 글이 있는데 둘 다 보이지 않으면 기다린 뒤 실패다. 수량은 층 안의 숫자 입력 칸에 값을 넣고 다시 읽는다. 수량 칸을 찾지 못하면 수량 1 만 받는다(층의 기본값이 1 이다). 표준옵션 층에서 옵션을 고른 뒤 수량 칸이 생기는지는 재지 않았다. 마지막으로 「바로구매」 가 막혀 있지 않을 때까지 기다리고, 끝내 막혀 있으면 누르지 않고 층 단계의 실패로 끝낸다.

#### 채우기 결과

| 경우 | 플러그인 결과 | 승인 줄 | 넘기기 |
| --- | --- | --- | --- |
| 주문서까지 갔다 | `ORDER_SHEET_READY`, 최종 금액, 탭 | 아래 「결과 판정」 | 아래 「결과 판정」 |
| claim 전에 사람이 해야 하는 화면 | `HUMAN_ACTION_REQUIRED` 와 `handoff`(PR2 계약), `resume: {step: "product"}` | `WAITING`(사람 기다림, [browser-cowork 설계](../../browser/browser-cowork/design.md) 「PR4 이어 가기」) | 그 종류(`login` 등) |
| 이어 갈 탭이 없다 | 선언된 오류 `NAVER_SHOPPING_TAB_GONE` | `FAILED` | 없음 |
| claim 전 실패(가격 오름, 품절, 구매하기 단추가 안 그려짐, claim 거절) | 선언된 오류 | `FAILED` | 없음. 탭을 닫는다 |
| claim 뒤 바로구매 전에 멈춤(구매하기 단추가 사라짐, 층의 옵션이나 수량을 못 맞춤) | 선언된 오류(`NAVER_SHOPPING_CHECKOUT_FAILED`. 전체 제한 시간을 넘겼으면 `NAVER_SHOPPING_UNAVAILABLE`) | `FAILED` | 없음. 탭을 닫는다 |
| 구매하기 뒤 층도 주문서도 보이지 않음, 바로구매를 보낸 뒤 주문서나 금액을 확인하지 못함, 시간 초과 | `{status: "UNKNOWN", tab}` | `UNKNOWN` | `tab_check` |
| 응답을 잃음 | 없음 | claim 을 소비했으면 `UNKNOWN`, 아니면 `FAILED`(지금 규칙) | `UNKNOWN` 이면 `tab_check`. 탭은 비어 있다 |

`UNKNOWN` 은 다시 보내지 않는다. 같은 의도의 `UNKNOWN` 은 지금 규칙대로 새 준비를 막고, 모델에게는 「내 브라우저」 의 탭을 확인해 달라고 안내하라고 준다(spec DECISION33).

#### 채우기 진단

승인 줄의 오류 어휘는 여러 코드를 `unavailable` 하나로 묶는다(`NAVER_SHOPPING_UNAVAILABLE`, `NAVER_SHOPPING_CHECKOUT_FAILED`, `NAVER_SHOPPING_BROWSER_UNREACHABLE`, `NAVER_SHOPPING_PAGE_CHANGED`). claim 뒤의 실패는 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 바꿔 돌려주므로 원래 코드도 결과에 남지 않는다. 그래서 `fill_checkout` 은 단계마다 표준 오류에 진단 줄(`naver_shopping_diagnostic`)을 남긴다.

| 단계(`stage`) | 하는 일 |
| --- | --- |
| `approval` | 실행 원문, ticket, claim 주소 대조와 원문 모양 검사 |
| `tab` | 브라우저 중계 주소 확인, 남긴 탭 정리, 새 탭 열기(이어 가기면 남긴 탭에 붙기), 상품 주소로 이동, 화면 분류 |
| `login` | 로그인 쿠키 확인. 없으면 그 탭을 로그인 화면으로 옮기고 `login` 으로 멈춘다. claim 전이라 이어 갈 수 있다 |
| `price` | 상품 상태를 다시 읽어 예상 합계와 품절 확인 |
| `buy_ready` | 상품 화면의 「구매하기」 단추가 보이기를 기다림. 보이지 않으면 claim 전에 끝난다 |
| `claim` | ticket 소비 |
| `pre_buy` | 누르기 전 탭 목록 읽기와 「바로구매」 가 이미 보이는지 확인. 단추가 보인 뒤에 돈다 |
| `buy` | 「구매하기」 누르기와 층이나 주문서 기다리기 |
| `layer` | 층에서 옵션과 수량 맞추기 |
| `buy_now` | 「바로구매」 누르기와 주문서 기다리기 |
| `sheet` | 주문서 화면 분류와 최종 금액 읽기 |

단계에 들어갈 때 `stage` 만 있는 줄을 남기고, 끝날 때 한 줄을 더 남긴다. 끝 줄의 `stage` 는 `<단계>.failed`(오류로 끝남), `<단계>.unknown`(`UNKNOWN` 결과), `done`(주문서까지 감) 가운데 하나다.
끝 줄의 `code` 는 돌려주기 전의 원래 오류 코드를 소문자로 바꾼 것(`naver_shopping_browser_unreachable`)이다. 선언하지 않은 예외는 예외 종류 이름만 소문자로 싣는다(`typeerror`). 오류 없이 `UNKNOWN` 으로 끝나면 까닭 낱말(`not_seen`, `sheet_without_layer`, `sheet_not_seen`, `amount_unread`)이다. `sheet_without_layer` 는 주문서가 열렸어도 금액을 읽지 않고 끝나므로 `buy.unknown` 에 붙는다.
`tab` 단계에서 전체 제한 시간을 넘기면 `workInTab` 이 바꾼 `naver_shopping_unavailable` 이 남는다. 사람이 해야 하는 화면에서 멈춘 넘기기도 결과는 오류가 아니지만 진단 줄은 `<단계>.failed` 와 그 코드(`naver_shopping_login_required` 등)로 남는다.
`claim` 단계에서 ticket 소비가 거절되면 끝 줄 앞에 거절 단계 줄 하나를 더 남긴다. `stage` 는 `claim.expired`(ticket 만료), `claim.transport`(claim 창구에 닿지 못함, `code` 는 예외 종류), `claim.status`(200 이 아님, `code` 는 `http_<상태>`), `claim.response`(응답 모양이 틀림, `code` 는 `mismatch` 나 예외 종류) 가운데 하나다.
채우기의 모든 줄에는 실행을 시작한 시각 `at`(UTC `yyyymmdd.hhmmss`)이 붙고, 승인 대조를 지난 뒤의 줄과 claim 거절 줄에는 실행 연결 키 `run` 이 붙는다. `run` 은 ticket 의 발급 식별자에서 `-` 를 뺀 32자리 소문자 16진수이고, Control Plane 실행 줄의 `ticket_id` 를 16진수로 읽은 값과 같다. 같은 profile 기록에 여러 실행이 섞여도 승인 줄과 바로 맞춰 보려는 것이다. 발급 식별자는 권한이 아니라서 남겨도 되고, ticket 원문은 남기지 않는다.
끝 줄에는 입력의 모양도 붙는다. `options` 는 옵션 글 수, `quantity` 는 수량, `product` 는 상품 주소 SHA-256 의 앞 16자리다. 운영은 실행 인자를 복호화하지 않으므로(사용자 결정 2026-12-03) 이 칸으로 옵션이 있던 실행인지, 같은 상품인지를 본다. 옵션 글과 주소는 남기지 않는다.
`layer` 단계의 끝 줄에는 멈춘 지점 `reason` 과 층의 모양이 붙는다. 모양은 `missing` 에 든다. 이때 칸이 10개라 대시보드 plugin 이 받는 칸 수의 상한과 같다. 칸을 더하려면 그 상한을 먼저 본다. `missing` 의 낱말도 대시보드가 10개까지 받는다.

| `reason` | 뜻 |
| --- | --- |
| `option_form_missing` | 층에 옵션 묶음도 드롭다운도 그려지지 않았다 |
| `radio_count_mismatch` | 옵션 묶음 수가 옵션 글 수와 다르다 |
| `radio_<상태>`, `radio_<상태>_timeout` | 칩을 고르지 못했다. 상태는 `CHOOSE_LAYER_RADIO` 의 답(`missing`, `ambiguous`, `disabled`, `unchecked`) |
| `radio_released` | 뒤 묶음을 고르며 앞 묶음이 풀렸다 |
| `list_open_failed` | 그 차례의 드롭다운을 찾지 못했다 |
| `list_<상태>` | 드롭다운 값을 고르지 못했다. 상태는 `CHOOSE_OPTION` 의 답(`missing` 은 보이는 값 가운데 같은 글이 없음, `closed` 는 보이는 값이 없음, `ambiguous`, `disabled`) |
| `quantity_none`, `quantity_multiple`, `quantity_mismatch` | 수량 칸이 없는데 수량이 1 이 아니다, 칸이 둘 이상이다, 넣은 값이 읽히지 않는다 |
| `buy_now_blocked` | 고른 뒤에도 "바로구매" 가 막혀 있다 |
| `buy_now_not_pressed` | "바로구매" 를 누르지 못했다 |

층의 모양 낱말은 `scope_layer`("바로구매" 가 든 층을 찾음)나 `scope_document`, `radios_<수>`, `lists_<수>`(층 안의 드롭다운), `role_lists_<수>`(그 가운데 `a[role=button]` 꼴), `quantities_<수>`, `buy_now_enabled` 나 `buy_now_blocked`, `viewport_<너비>x<높이>` 다. 층을 찾으면 드롭다운은 `button` 과 `a[role=button]` 두 꼴을 함께 센다(`PURCHASE_LAYER.layerOptionButtons`). 12-02 운영에서 좁은 화면의 층 단계가 이유 없이 실패해, 같은 사이트의 상품 화면 드롭다운 꼴(`BUY_AREA.optionButton`)을 층에도 받게 했다. 드롭다운이 있으면 그 뒤에 `list_expanded` 나 `list_collapsed`(층 안에 펼친 드롭다운 단추가 있는지)와 보이는 값 수 `list_values_<수>` 를 더한다.
12-03 운영 측정(옵션이 하나뿐인 상품, 780x493)에서 좁은 화면의 구매 층은 `div[role=dialog]` 안에 `a[role=button]` 드롭다운 하나를 `aria-controls` 없이 `aria-expanded="true"` 로 펼친 채 올렸다. 그 드롭다운을 누르면 접히고 값은 크기 0 으로 남아, 열려고 누른 한 번이 목록을 닫아 `list_missing` 으로 멈췄다. 그래서 층의 드롭다운은 이미 펼쳐져 있으면 누르지 않는다. 접힌 답이 이어지면 한 번만 다시 연다.
선언하지 않은 예외로 끝나면 끝 줄 뒤에 도구 공통 guard 가 `stage: "unknown"` 줄을 하나 더 남긴다. 이 줄과 서버 시작 실패의 `start` 줄은 [플러그인 만들기](../../../../connectors/README.md) 의 「MCP 서버」 가 정한 공통 줄이다.
예외 메시지, 주소, 화면 글, 옵션 글, ticket 은 싣지 않는다. 마지막 관문은 다른 진단 줄과 같은 낱말 검사(`DIAGNOSTIC_WORD`)다.

승인한 채우기는 Hermes 가 아니라 대시보드 plugin 의 실행 경로가 띄운 자식에서 돈다. 그 경로는 자식의 표준 오류에서 진단 줄 모양만 골라 그 profile 의 MCP 표준 오류 기록에 더한다([대시보드 plugin](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 `execute` 절). 모델이 부르는 도구의 진단 줄과 같은 기록이다. 기록을 읽는 방법은 `fos-home-infra` 가 갖는다.

진단 줄이 하나도 없으면 플러그인의 도구 처리기까지 오지 않은 것이다(그 profile 의 로그 디렉터리가 없으면 대시보드가 남기지 않으므로 예외다). 이때는 승인 줄과 함께 본다. 도구가 낸 오류는 모두 선언한 코드라 승인 줄의 `result_text` 에 그 코드가 봉인돼 남는다. 오류 어휘가 `unavailable` 인데 `result_text` 가 비었으면 코드 없는 답이다. 대시보드가 400·401·404·409 로 거절했거나, 도구를 부르기 전에 멈췄거나, MCP SDK 가 입력 검증으로 거절한 경우다. claim 을 소비한 뒤의 코드 없는 `unavailable` 은 `UNKNOWN` 으로 끝나므로, 이 모양이면 claim 도 소비하지 않았다.

#### 준비 진단

준비(`prepare_checkout`)는 대시보드의 준비 경로가 부르고, 거절하면 승인 카드 없이 오류 코드만 남는다. 그래서 끝날 때 진단 줄 하나를 남긴다. 자식의 표준 오류에서 진단 줄을 골라 그 profile 의 MCP 표준 오류 기록에 더하는 것은 채우기와 같다.

| 단계(`stage`) | 하는 일 |
| --- | --- |
| `input` | 인자 검사, 짧은 주소 풀기, 브라우저 중계 주소 확인 |
| `tab` | 새 탭 열기, 상품 주소로 이동, 화면 분류 |
| `price` | 상품 상태와 옵션 읽기, 옵션 맞추기, 예상 합계 계산 |
| `result` | 품절 확인 |

끝 줄의 `stage` 는 `<단계>.failed` 나 `done` 이고, `code` 는 채우기와 같은 규칙의 오류 이름이다. 브라우저 연결이 끊기면 `price.failed` 와 `naver_shopping_browser_unreachable` 이 남는다. 옵션을 모른다로 바꾸지 않으므로, 사용자는 다시 시도하면 되는 연결 오류로 안내받는다.
옵션을 읽지 못하면 끝 줄 앞에 `parse.options` 줄이 남고 `missing` 에 까닭 낱말이 든다. 상품 정보(`get_product_detail`)와 채우기의 상품 읽기도 같은 줄을 남긴다.
상태는 있는데 상품 칸이 없고 상품 요청의 응답도 받지 못해 `NAVER_SHOPPING_NOT_FOUND` 로 끝나면 같은 도구 이름으로 `parse.not_found` 줄이 남는다. `missing` 에 찾던 칸과 `salePrice` 를 가진 후보 칸(`candidate.<이름>`)이, `state_keys` 에 상태 최상위 칸 수가 든다. 이어서 `parse.not_found.keys` 줄들이 최상위 칸 이름을 10개씩 남긴다. 칸 이름은 소문자와 `_` 로 바꾸고 값은 남기지 않는다. 상품 칸이 다른 이름으로 옮겨 갔는지를 운영 기록에서 보려는 것이다.

| 까닭 | 뜻 |
| --- | --- |
| `screen_not_drawn` | 옵션 대기 시간 안에 화면 드롭다운도 「구매하기」 도 그려지지 않았다 |
| `screen_values_empty` | 화면 드롭다운은 있는데 값이 빈 묶음이 있다(여러 단계 옵션의 다음 단계) |
| `no_option_button` | 열 옵션 드롭다운 단추를 찾지 못했다 |
| `options_not_loaded` | 드롭다운을 열었는데 대기 시간 안에 상태에 옵션이 들어오지 않았다 |

### 결과 판정(REQ12, PR3b)

금융 승인이 결과를 저장하는 잠금 안에서 `CHECKOUT` 결과를 판정한다. `ConnectorCheckoutOutcome` 이 갖는다. 플러그인 결과는 정확한 키와 타입으로 읽고 어긋나면 `UNKNOWN` 이다.

| 판정 | 승인 줄 | 넘기기 | 모델에게 주는 결과 |
| --- | --- | --- | --- |
| 최종 금액 ≤ 예상 합계 | `SUCCEEDED` | `payment`, 플러그인이 남긴 탭 | 결제 화면을 사람에게 넘겼다. 최종 금액과 예상 합계 |
| 최종 금액 > 예상 합계(1원이라도) | `FAILED`(`PURCHASE_AMOUNT_CHANGED`) | 없음 | 승인보다 커서 넘기지 않았다. 두 금액 |

결과 글은 Control Plane 이 정한 JSON(`{status: "PAYMENT_HANDOFF", message, finalAmountKrw, expectedTotalKrw}`)으로 저장하고 플러그인의 글을 싣지 않는다. `message` 는 결제 단추를 누르지 않았고 결제를 사람에게 넘겼다는 고정 글이다.
최종 금액이 커서 멈춘 줄의 `error_code` 는 `purchase_amount_changed` 이고, 결과 글은 오류 계약(ADR-092) 꼴로 두 금액을 정수 세부에 넣는다. 모델은 이 세부를 결과로 받는다.

채우기 결과 표의 나머지 경우도 같은 잠금 안에서 판정한다.

| 플러그인 결과 | claim | 승인 줄 | 넘기기 |
| --- | --- | --- | --- |
| `HUMAN_ACTION_REQUIRED` 와 `handoff`(결제와 탭 확인이 아닌 단계), `resume` 있음 | 소비 전 | `WAITING`. 쓰지 않은 ticket 을 거둔다 | 그 단계와 탭 |
| `HUMAN_ACTION_REQUIRED` 와 `handoff`(결제와 탭 확인이 아닌 단계), `resume` 없음 | 소비 전 | `FAILED`(`human_action_required`) | 그 단계와 탭 |
| `ORDER_SHEET_READY` 가 아니거나 모양이 틀림 | 소비 뒤 | `UNKNOWN` | `tab_check`, 결과에 탭이 있으면 그 탭 |
| 그 밖의 성공 | 소비 전 | `UNKNOWN`(금융 줄과 같은 「claim 없는 성공」) | `tab_check` |
| 실패나 응답 잃음 | 지금 규칙(`ConnectorFinancialOutcome`) | `FAILED` 나 `UNKNOWN` | `UNKNOWN` 이면 탭 없는 `tab_check` |

금액이 커서 멈춘 경우 플러그인이 예상 합계를 원문으로 알고 있으므로 주문서 탭을 닫는다.

### 넘기기 어휘 더하기(PR3b)

| `need` | 카드 제목 | 「다 했어요」 가 보내는 글 | 카드에 더 보이는 것 |
| --- | --- | --- | --- |
| `payment` | 「내 브라우저」 에서 결제해 주세요 | 「결제했어요」 는 「내 브라우저」 에서 결제를 마쳤어요. 주문을 확인해 주세요. 「사지 않을래요」 는 PR4 의 「결제 카드의 두 단추」 | 확인한 최종 결제 금액과 승인한 예상 합계(spec DECISION25) |
| `tab_check` | 「내 브라우저」 에 열린 탭을 확인해 주세요 | 「내 브라우저」 에서 탭을 확인했어요. | 없음 |

- 이 두 넘기기는 fos-ctx 알림이 아니라 금융 승인의 결과 판정이 같은 승인 줄의 `handoff_*` 칸에 직접 적는다. 그래서 fos-ctx 의 `handoff.py` 어휘에는 더하지 않는다. 플러그인 결과의 `handoff.need` 가 이 둘이면 Control Plane 이 받지 않는다
- `handoff_tab` 은 응답을 잃은 `tab_check` 에서 비어 있다. 웹은 탭 없이 「내 브라우저」 패널을 연다
- 금액은 새 칸 없이 그 승인 줄의 결과 글에서 읽는다. 넘기기 목록 API 가 `payment` 줄에만 `{finalAmountKrw, expectedTotalKrw}` 를 더한다
- 알림(`HANDOFF_REQUESTED`)과 카드를 닫는 때는 PR2 와 같다. 승인 결과를 전하는 자동 turn 은 카드를 닫지 않는다
- 결과 판정은 `connector.approval` 에 있고 `connector.handoff` 는 그 위 하위 기능이라 부르지 못한다. 그래서 잠근 승인 줄 엔티티(`ConnectorAction.handOff`)에 적고 알림도 금융 승인이 낸다. 카드 제목은 `HandoffNeed` 가 갖는다
- 결제 카드의 두 금액은 웹 넘기기 카드(`handoff-list.tsx`)가 보인다. 주문서 승인 카드는 PR3c 가 더한 `checkout-summary.tsx` 다

### 옵션 드롭다운 열기(PR3c)

옵션이 있는 상품은 처음 실리는 상태와 화면에 옵션 목록이 없고 옵션 드롭다운을 눌러야 실린다(2026-11-13 실측). **읽기 도구(`get_product_detail`, `prepare_checkout`)는 옵션 드롭다운을 여는 누르기 하나만 한다**(사용자 결정 2026-11-13). 값을 고르거나 구매하기·장바구니를 누르지 않는다.

- 식은 상수 `OPEN_OPTION_LISTS` 하나다. `aria-haspopup="listbox"` 단추 하나만 `click()` 한다. 그 밖의 요소를 고르는 인자가 없다
- 단추와 조상의 class 는 빌드마다 바뀌는 해시라(2026-11-16 실측) class 로 고르지 않는다. 보이는 단추가 하나면 그것을 누른다. 둘 이상이면 「구매하기」 단추의 조상을 안쪽부터 올라가며 처음 단추가 든 조상을 찾고, 그 안의 보이는 단추가 정확히 하나일 때만 누른다. 옵션 단추는 구매 단추와 같은 구매 상자에 있기 때문이다. 그 조상에 단추가 둘 이상이면(리뷰 정렬 같은 다른 드롭다운이 섞인 경우) 누르지 않는다. `body` 까지 올라가도 없거나 「구매하기」 가 없어도 누르지 않는다. 근거는 `fields.ts` 의 `PRODUCT_OPTION_BUTTON` 주석이 갖는다
- `optionUsable` 이 참인데 상태에 옵션이 없을 때만 부른다. 연 뒤 상태를 고정 식으로 다시 묻는다(제한 시간 안). 그래도 없으면 지금처럼 `options_unknown` 이다
- 닫는 식은 두지 않는다. 읽기 탭은 우리가 연 탭이라 정상으로 끝나면 탭째 닫고(spec DECISION20), 사람이 해야 하는 화면에서 남긴 탭에는 이 식을 부르기 전이다
- 여러 단계 옵션은 첫 단계를 열어 실린 조합 목록을 읽는다. 조합 목록이 실리지 않으면 준비는 거절한다. 다음 단계를 보려고 값을 고르지 않는다
- 검사는 읽기 도구의 가짜 CDP 기록에서 누르기 식이 `OPEN_OPTION_LISTS` 뿐이고 한 번만 불렸는지 본다
- 표준옵션 상품은 처음 상태에 옵션이 있어 이 식을 부르지 않는다

### 표준옵션(색상·사이즈)

2026-11-16 옵션 있는 상품(색상 10, 사이즈 4)을 사용자 브라우저에서 구조만 쟀다. `simpleProductForDetailPage` 의 `optionUsable` 은 참이고, 옵션은 처음 상태의 `optionStandards`(배열) 에 있다. 항목 칸은 `optionGroupName`(「색상」, 「사이즈」), `optionName`, `imageInfo` 뿐이고 가격·재고 칸이 없다. `optionCombinations` 는 없고 드롭다운을 눌러도 생기지 않았다. 상품 칸에는 전체 재고 `stockQuantity` 가 있다.

- **읽기**: 조합형 칸으로 읽은 값이 없을 때만 `optionStandards` 를 본다. 그룹 이름별로 처음 나온 차례대로 묶고, 같은 그룹의 같은 값은 한 번만 싣는다. 값의 `extra_krw`, `sold_out` 은 `null` 이다. 묶음과 값의 상한(20, 100)과 `options_truncated` 는 조합형과 같다
- **준비**: 옵션 글이 묶음 차례대로 그 묶음의 값 하나와 같아야 한다. 아니면 `NAVER_SHOPPING_OPTION_MISMATCH` 다. 묶음은 셋까지다
- **추가 금액은 0 으로 계산한다**(사용자 결정 2026-11-16). 카드는 판매가 기준 예상 합계를 보인다. 실제 추가 금액이 있어도 승인보다 큰 결제는 넘어가지 않는다. 채우기가 주문서의 최종 금액을 읽고, 그 금액이 승인한 예상 합계보다 1원이라도 크면 결과 판정이 `FAILED`(`PURCHASE_AMOUNT_CHANGED`)로 끝내 결제를 넘기지 않으며 플러그인은 주문서 탭을 닫는다(「결과 판정」). 카드에 「추가금 확인 불가」 를 보이는 안은 승인 카드 칸을 늘려 Control Plane 과 웹까지 바꿔야 해 고르지 않았다
- **품절**: 조합별 재고가 없어 상품 전체 `stockQuantity` 가 0 일 때만 `NAVER_SHOPPING_SOLD_OUT` 이다. 고른 값이 막혀 있거나(`disabled`, `aria-disabled`) 「바로구매」 가 풀리지 않으면 채우기가 「바로구매」 전에 `NAVER_SHOPPING_CHECKOUT_FAILED` 로 멈춘다. 칩 `img alt` 끝의 `true`·`false` 가 품절 표시인지는 재지 않았다
- **채우기**: 층의 옵션은 묶음마다 radio 칩이다(2026-11-17 실측). 고르는 방법은 「주문서 화면」 아래의 층 옵션 표가 갖는다. 2026-11-17 첫 실계정 확인은 층에 드롭다운이 없어 `layer.failed` 로 끝났다(결제 없음). 배포 뒤 기능 파일 「주문서까지 가 보기」 의 옵션 단계로 다시 확인한다

### 화면 드롭다운 옵션(2026-11-29 실측)

2026-11-29 운영에서 브랜드스토어 상품의 옵션을 읽지 못해 승인 카드가 뜨지 않았다(필수 옵션 값 하나, 추가 옵션 넷). 사용자 브라우저에서 PC 화면의 구조만 쟀다.

- 상태(`simpleProductForDetailPage`)에는 `optionUsable: true`, 빈 `optionStandards`, `supplementProductUsable: true` 만 있고 `options`, `optionCombinations`, `supplementProducts` 는 없다. 드롭다운을 열어도 상태에 조합이 생기지 않는다
- 옵션은 화면 요소에만 있다. 드롭다운은 `a[role=button][aria-haspopup=listbox]` 이고(그래서 `OPEN_OPTION_LISTS` 의 `button` 선택자에 걸리지 않는다), 같은 묶음 안에 값 목록 `a[role=option]` 이 처음부터 들어 있다. 필수 옵션은 `data-shp-area-id="optselect"` 이고 제목 글은 「옵션 선택 (필수)」 였다. 추가 옵션은 `addedoptselect` 이고 제목 글은 「추가 옵션」 이었다. 추가 옵션 값 글 끝에 「(+12,900원)」 꼴의 추가 금액이 붙는다. 같은 묶음이 화면에 두 벌 있다
- **읽기**: `optionUsable` 이 참인데 상태에 옵션이 없으면 드롭다운을 누르기 전에 고정 식 `PRODUCT_SCREEN_OPTIONS` 로 화면의 두 갈래를 누르지 않고 읽는다. 준비 상태가 된 직후에는 구매 상자를 아직 그리지 않았을 수 있다(2026-11-30 운영: 준비가 1초 안에 `NAVER_SHOPPING_OPTIONS_UNKNOWN` 으로 끝났고, 같은 상품을 상품 정보는 읽었다). 그래서 필수 드롭다운이 그려지거나 「구매하기」(`BUY_VISIBLE`, 누르지 않는다)가 보일 때까지 옵션 대기 시간(`optionWaitMs`) 안에서 다시 묻는다. 「구매하기」 만 보이면 화면 드롭다운이 없는 상품으로 보고 드롭다운 열기로 넘어간다. 시간 안에 둘 다 보이지 않아도 드롭다운 열기를 한 번 해 본다. 단추에서 위로 올라가 처음 값이 든 조상을 그 묶음으로 보고, 그 조상에 같은 갈래 단추가 둘 이상이면 그 갈래는 읽지 못한 것이다. 이름과 값이 같은 묶음은 한 번만 센다. 값의 추가 금액은 글 끝의 표시이고 표시가 없으면 0 원, 품절은 화면에서 읽지 않아 `null` 이다. 필수 옵션 묶음이 없거나 값이 빈 묶음이 있으면(여러 단계 옵션의 다음 단계) 지금처럼 드롭다운 열기로 넘어가고, 그래도 없으면 `options_unknown` 이다
- **추가 옵션**: 상품 정보 결과에 `supplements: [{name, values: [{label, extra_krw, sold_out}]}]` 로 따로 넣는다. 주문서 준비는 추가 옵션을 고르지 않는다. 담당은 사용자가 말하지 않으면 고르지 않고, 말하면 고를 수 없다고 알린다
- **값 하나뿐인 필수 옵션**: 필수 옵션 묶음마다 값이 하나뿐이면 옵션 글이 비었거나 그 묶음의 이름(드롭다운 단추 글)을 주어도 그 값으로 맞춘다. 운영 상품은 단추 글과 하나뿐인 값 글이 서로 달랐고, 사용자가 단추 글을 옵션 이름으로 알려 주었다. 상태로 읽은 조합형·표준옵션 상품에도 같은 규칙을 쓴다
- **준비**: 화면에서 읽은 옵션은 묶음마다 값 하나로 맞추고 추가 금액은 고른 값의 표시를 더한다. 표시를 잘못 읽어도 승인보다 큰 주문서 금액은 결과 판정이 넘기지 않는다(표준옵션과 같다). 조합별 재고는 화면에 없어 표준옵션처럼 상품 전체 재고(`stockQuantity`)가 0 일 때만 품절로 보고 카드를 만들지 않는다
- **채우기는 아직 재지 않았다.** PC 브랜드스토어는 층 없이 상품 화면의 드롭다운에서 옵션을 고르고 「구매하기」 가 주문서로 바로 간다고 보이며, 합성 `click()` 으로는 값이 골라지지 않았다. 지금 채우기는 「구매하기」 뒤 층을 기다리므로 이 꼴의 상품은 claim 뒤 `layer` 단계에서 결과를 모르는 것(`UNKNOWN`)이나 실패로 끝날 수 있다. 배포 뒤 기능 파일 「주문서까지 가 보기」 로 확인하고 채우기는 그 실측으로 고친다

### 사람이 연 대화(REQ13, PR3a)

금융 준비 가로채기는 일반 판정보다 먼저 돈다. 그래서 준비 도구가 `attended_only` 이고 호출한 실행의 트리가 사람이 없는 실행이면 가로채기로 넘기지 않고 일반 판정으로 보낸다. 일반 판정이 `ATTENDED_ONLY` 로 거절하고 거절 줄을 남긴다. 승인 줄과 카드는 없다.
같은 키의 금융 줄이 이미 있는 다시 오기는 지금처럼 가로채기가 맡는다. 사람이 없는 실행에서는 그 줄이 생기지 않는다.
토스의 준비 도구는 `attended_only` 가 아니라 이 순서 변경에 걸리지 않는다.

### 실패와 일관성

- 같은 승인으로 주문서를 두 번 열지 않는다. 승인 줄의 `EXECUTING` 전이와 ticket 단일 소비가 지금처럼 막는다
- 구매하기를 누른 뒤의 결과 불명은 `UNKNOWN` 이다. 사람이 탭을 보고 확인한다
- 배포 순서: Hermes 묶음(대시보드 plugin 의 `PURCHASE` 와 `CHECKOUT` 검증)을 먼저 올린다. 옛 Control Plane 은 카탈로그의 모르는 위험도를 읽지 못해 그 플러그인을 막는다. 옛 대시보드는 모르는 위험도를 거절해 카탈로그에 올리지 않는다. 둘 다 닫히는 쪽이다

### 검증 전략(PR3)

| ID | 경계 | 방법 |
| --- | --- | --- |
| REQ10 | Control Plane, 대시보드, 플러그인, 웹 | `CHECKOUT` 준비 결과의 정확한 키·합계·대조 검증(Java 와 Python 이 같은 사례 표). 설정 없이 준비하면 카드가 뜨고, 승인 전에는 주문서를 열지 않는지. 상시 허락과 대화 허락이 없는지. 카드가 배송지·결제 수단 칸 없이 상품 요약과 「지역 추가 배송비 별도」 를 보이는지 |
| REQ11 | 플러그인, Control Plane | 가짜 CDP 와 가짜 상품·층·주문서 화면으로 채우기 순서(가격 확인 → claim → 구매하기 → 층의 옵션·수량 → 바로구매 → 주문서 금액). 같은 탭과 새 탭. claim 거절이면 구매하기를 누르지 않는지. 식 상수와 명령 기록에 결제 단추 경로가 없는지. 결과 불명이 `UNKNOWN` 과 `tab_check` 가 되고 다시 부르지 않는지 |
| REQ12 | Control Plane, 웹 | 예상 합계 이하면 결제를 넘기고, 1원이라도 크면 멈추는지. `payment` 카드가 두 금액을 보이는지 |
| REQ13 | Control Plane | 사람이 없는 트리에서 준비 도구가 `ATTENDED_ONLY` 거절 줄을 남기고 금융 준비를 부르지 않는지. 사람이 연 대화의 흐름(DECISION32)은 넘어가는지 |

## PR4 주문 확인(REQ14)

결제 넘기기 카드의 「결제했어요」 뒤에 에이전트가 주문 확인 도구 하나를 부른다. 도구는 「내 브라우저」 의 네이버페이 결제 내역 화면을 읽어, 결제 화면을 넘긴 시각 뒤의 주문 가운데 상품과 결제 금액이 맞는 것이 있는지만 알린다(spec DECISION27).
취소·반품 도구는 없다(spec DECISION14).

### 흐름

```mermaid
---
config:
  look: handDrawn
---
sequenceDiagram
  participant M as 모델
  participant H as fos-ctx hook
  participant CP as Control Plane
  participant P as 플러그인
  M->>H: check_shopping_order({})
  H->>CP: 도구 호출 판정(지금과 같은 요청)
  CP->>CP: 허용. 선언이 payment_context 면 그 대화의 마지막 결제 넘기기 줄을 찾는다
  CP-->>H: {"decision": "allow", "payment_context": {...}}
  H->>P: 인자에 _fos_payment 를 넣어(action=modify) 부른다
  P->>P: 결제 내역 화면을 새 탭에서 읽고 맞춘다. 탭을 닫는다
  P-->>M: {status, order?, message}
```

1. 사람이 결제 카드의 「결제했어요」 를 누르면 정해 둔 글이 다음 메시지로 가고 에이전트가 `check_shopping_order` 를 부른다. 「사지 않을래요」 면 부르지 않는다(아래 「결제 카드의 두 단추」)
2. 도구 호출 판정은 지금과 같다. 허용으로 답할 때 그 도구의 선언이 `payment_context` 면 Control Plane 이 결제 넘기기 맥락을 응답에 싣는다
3. fos-ctx 가 그 맥락을 도구 인자 `_fos_payment` 로 넣는다. 모델이 같은 이름의 인자를 보냈어도 덮어쓰거나 지운다
4. 플러그인은 `_fos_payment` 의 넘긴 시각, 최종 결제 금액, 상품 주소로 결제 내역의 주문을 맞춘다

### 넘긴 시각과 금액을 넘기는 길

**모델 인자로 받지 않는다.** 모델이 시각을 지어내거나 앞선 주문의 시각을 넣으면 예전에 산 같은 상품을 「확인됐다」 고 알린다. spec DECISION27 이 막으려는 일이다.
넘긴 시각과 금액, 상품 주소는 Control Plane 의 승인 줄이 갖고 있으므로 판정 응답에 추가하면 fos-ctx 가 도구 인자에 넣는다. 플러그인은 Control Plane 에 닿지 않는다([ADR-20261203 / general-purpose-plugins](../../../../hermes/docs/adr/ADR-20261203-general-purpose-plugins.md) 의 범용 플러그인 기준).

| 층 | 바뀌는 것 |
| --- | --- |
| `assistant.json` | 도구마다 선택 칸 `payment_context: true`. 참이 아니면 적지 않는다. `READ` 도구에만 둔다 |
| 대시보드 `connector_policy.py` | 허용 키에 더하고 boolean 이 아니거나 `READ` 가 아닌 도구에 참이면 거절한다. 참일 때만 정책에 싣고 카탈로그가 그대로 낸다 |
| Control Plane `ConnectorCatalogTools`, `ConnectorTool`, `ToolPolicy` | 칸을 읽는다. 없거나 boolean 이 아니면 거짓이다. 거짓이면 맥락을 싣지 않을 뿐이라 닫히는 쪽이다 |
| Control Plane `ConnectorPolicyService` | 허용으로 답하는 첫 판정에서 선언이 `payment_context` 면 `ConnectorPaymentContexts` 로 맥락을 찾아 답에 싣는다 |
| 판정 응답 `ConnectorPolicyResponse` | 선택 칸 `payment_context`. 맥락이 없으면 칸이 없다 |
| fos-ctx `connector_policy.py` | `allow` 답에 `payment_context` 가 모양대로 있으면 `{"action": "modify", "args": {"_fos_payment": <맥락>}}` 를 돌려준다. 칸이 없거나 모양이 틀렸는데 모델 인자에 `_fos_payment` 가 있으면 `null` 로 덮는다. 둘 다 아니면 지금처럼 통과(None)다 |
| 플러그인 | `_fos_payment` 를 정확한 키와 타입으로 읽는다. 없거나 틀리면 화면을 열지 않고 `NO_PAYMENT_HANDOFF` 결과다 |

`action=modify` 의 `args` 는 모델 인자에 덮어 합쳐진다. `_fos_ctx` 를 넣는 지금의 hook 과 같은 동작이다([`hermes/docs/contract/tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md)).

맥락 `payment_context` 의 모양이다. 금액은 원 단위 JSON 정수다.

| 키 | 값 |
| --- | --- |
| `v` | 정수 1 |
| `handed_off_at_ms` | 그 승인 줄에 결제 넘기기를 적은 시각(`handoff_at`)의 밀리초 epoch |
| `final_amount_krw` | 주문서에서 읽은 최종 결제 금액. 결과 글 `PaymentHandoffResult` 에서 읽는다 |
| `expected_total_krw` | 승인한 예상 합계. 같은 결과 글에서 읽는다 |
| `url` | 승인한 상품 주소. 주문서 준비 snapshot 의 `summary.url` 이다. Control Plane 은 주소 모양을 해석하지 않는다(rule-65) |

맥락을 고르는 규칙(`ConnectorPaymentContexts.of`)이다.

- 호출한 실행의 대화(`origin.conversationId`)와 사용자, 판정한 연결의 플러그인이 같은 승인 줄 가운데 넘기기가 `payment` 이고 상태가 `SUCCEEDED` 인 줄을 넘긴 시각이 늦은 것부터 하나 고른다. 카드를 닫았는지는 보지 않는다. 「결제했어요」 를 누르면 닫기 API 가 카드를 닫은 뒤 보낸 글로 도구가 불린다
- 대화가 없는 실행, 줄이 없음, 결과 글이나 snapshot 을 열지 못함이면 맥락이 없다. 판정은 그대로 허용이고, 플러그인이 `NO_PAYMENT_HANDOFF` 로 답한다. 판정 줄의 통과 여부와 hook 의 답을 어긋나게 두지 않으려는 것이다
- 같은 호출이 다시 와 처음 판정을 돌려줄 때(`replayed`)는 맥락을 다시 찾지 않는다. 그 호출은 `NO_PAYMENT_HANDOFF` 가 된다. hook 은 한 호출에 한 번만 묻으므로 드문 경우다
- 승인 줄 저장소는 `connector.action` 의 것을 쓴다. `connector.approval` 은 `connector.handoff` 를 부르지 못한다(PR3b 와 같은 까닭)

### 도구

| 도구 | 위험도 | `attended_only` | `payment_context` | 인자 | 결과 |
| --- | --- | --- | --- | --- | --- |
| `check_shopping_order` | `READ` | 참 | 참 | 모델이 넣는 인자는 없다. `_fos_payment` 는 hook 이 넣는다 | 아래 「결과」 |

- 입력 스키마는 `_fos_payment` 하나를 선택 칸(`unknown`)으로 둔다. MCP SDK 가 선언하지 않은 키를 지우기 때문이다. 칸 설명에 「시스템이 채운다, 비워 둔다」 를 적는다
- 결제 내역 주소는 상수 `ORDER_HISTORY_URL`(`https://pay.naver.com/pc/history`) 하나다. 모델이나 맥락의 `url` 이 여는 주소를 정하지 못한다. 맥락의 `url` 은 「주소 분류」 의 `store` 갈래만 받고, 상품 번호(`/products/<번호>`)를 꺼내는 데만 쓴다
- 탭은 `readInTab` 으로 연다. 로그인·캡차·기기 인증과 예상 밖 화면은 지금처럼 탭을 남긴 넘기기 결과이고, 정상으로 끝나면 탭을 닫는다
- 첫 페이지(2026-11-16 실측 15건)만 읽는다. 결제 내역은 최신 것부터라 넘긴 뒤의 주문은 첫 페이지에 있다. 다음 페이지를 읽지 않는다

### 결제 내역 화면(2026-11-16 실측)

코디네이터가 사용자 허락을 받아 「내 브라우저」 에서 구조만 쟀다. 화면 글(이름, 주소, 상품명, 금액 값)은 읽어 내거나 남기지 않았다.

| 무엇 | 실측 | 쓰임 |
| --- | --- | --- |
| 주소 | `https://pay.naver.com/pc/history`. `orders.pay.naver.com/order/history` 는 404 였다 | 연 탭의 주소 |
| 화면 틀 | Next.js pages router. `__NEXT_DATA__` 의 `props.pageProps.dehydratedState.queries[]` 가운데 `queryKey[0]` 이 `PAYMENT_LIST` 인 줄의 `state.data.pages[].items[]` | 결제 목록 |
| 항목의 종류 | `serviceType`(관찰 값 `ORDER`, `SIMPLE_PAYMENT`, `LOCALPAY`) | `ORDER` 만 본다 |
| 상품 번호 | 스마트스토어 `ORDER` 의 `product.no`(10~11자리). `product.infoUrl` 도 `/products/<번호>` 로 그 번호를 담는다 | 상품 맞추기. `product.no` 가 없으면 `infoUrl` 의 번호 |
| 시각 | `date`(13자리 ms epoch) | 넘긴 시각과 견준다 |
| 상태 | `status.name`(관찰 값 `PAYMENT_COMPLETED`, `PURCHASE_CONFIRMED`) | 결과의 상태 낱말 |
| 금액 | `product.price`, `additionalData.orderAmount`. 관찰한 `ORDER` 5건 가운데 4건은 두 값이 같았다 | 결제 금액 맞추기(아래 가설) |

**가설로 둔 것**: 실제 결제가 없어 아래는 재지 못했다. 칸 위치와 함께 `fields.ts` 의 `ORDER_HISTORY` 에 모으고, 사람이 실제로 결제한 뒤 진단 줄로 맞춘다.

- **결제 금액 칸**: 배송비가 어느 칸에 드는지 모른다. 그래서 금액 후보(`additionalData.orderAmount`, `product.price`) 가운데 하나라도 맥락의 `final_amount_krw` 와 같으면 금액이 맞다고 본다. 둘 다 다르면 「주문은 있으나 금액이 다르다」(`AMOUNT_MISMATCH`)로 알리고 맞다고 하지 않는다
- **`date` 의 뜻**: 결제 시각이라고 보고 넘긴 시각 이후(`date >= handed_off_at_ms`)의 주문만 본다(spec DECISION27). 주문서를 만든 시각이라면 넘기기 전이라 늘 `NOT_FOUND` 가 되고, 진단 줄의 까닭이 `time` 으로 남는다. 그때 경계를 앞당기는 값은 `parse-orders.ts` 의 `ORDER_TIME_GRACE_MS`(지금 0) 하나다. 앞당기면 그 사이에 같은 상품을 같은 금액으로 산 주문을 잘못 맞출 수 있어 스펙 DECISION27 을 함께 고친다
- **브랜드스토어 상품의 `product.no`**: 스마트스토어처럼 상품 번호라고 본다

### 화면을 읽는 식

고정 식 `ORDER_HISTORY_STATE` 하나가 `__NEXT_DATA__` 글을 읽어 `PAYMENT_LIST` 줄의 항목마다 `fields.ts` 의 칸만 골라 JSON 글로 준다. 이름, 주소, 상품명, 판매처 같은 칸은 탭 밖으로 나오지 않는다.
`__NEXT_DATA__` 가 없거나 `PAYMENT_LIST` 줄이 없거나 `pages` 가 배열이 아니면 `null` 을 준다.

순수 함수 `parse-orders.ts` 가 그 글을 결과로 바꾼다.

| 경우 | 처리 |
| --- | --- |
| 식이 `null` 을 줬다 | `NAVER_SHOPPING_PAGE_CHANGED`. 진단 줄에 `orders` 를 남긴다. `workInTab` 이 탭을 남긴 `unexpected_page` 넘기기로 바꾼다 |
| `ORDER` 항목이 있는데 하나도 상품 번호와 시각을 읽지 못했다 | 같다. 진단 줄에 `order_item` 을 남긴다 |
| 상품 번호나 시각을 읽지 못한 항목 | 그 항목만 뺀다 |
| 상품 번호가 같고 시각이 넘긴 시각 이후이고 금액 후보 하나가 최종 금액과 같은 항목이 있다 | `CONFIRMED`. 그런 항목이 여럿이면 시각이 늦은 것 |
| 위는 없고 상품 번호와 시각만 맞는 항목이 있다 | `AMOUNT_MISMATCH`. 시각이 늦은 것 |
| 둘 다 없다 | `NOT_FOUND` |

### 결과

결과는 상태 낱말, 금액 정수, 주문 시각, 고정 안내 글뿐이다. 이름, 주소, 상품명, 판매처, 주문 번호를 싣지 않는다.

```json
{"status": "CONFIRMED", "message": "<고정 안내 글>", "final_amount_krw": 3300,
 "order": {"status": "PAYMENT_COMPLETED", "paid_amount_krw": 3300, "ordered_at": "2026-11-16T05:12:30.000Z"}}
```

| `status` | `order` | `message` 의 뜻 |
| --- | --- | --- |
| `CONFIRMED` | 맞은 주문 | 결제 내역에서 그 상품의 주문을 확인했다. 결제 금액을 알린다 |
| `AMOUNT_MISMATCH` | 상품과 시각만 맞은 주문. `paid_amount_krw` 는 첫 금액 후보 | 그 상품의 주문은 있으나 결제 금액이 주문서의 최종 금액과 다르다. 사용자에게 「내 브라우저」 의 결제 내역에서 확인해 달라고 한다 |
| `NOT_FOUND` | 없음 | 넘긴 뒤의 주문을 찾지 못했다. 결제가 확인되지 않았다고 알리고 결제했다면 「내 브라우저」 의 결제 내역을 확인해 달라고 한다. 다시 주문서를 준비하지 않는다 |
| `NO_PAYMENT_HANDOFF` | 없음 | 이 대화에서 결제 화면을 넘긴 주문이 없어 확인하지 않았다. 화면을 열지 않는다 |

- `order.status` 는 `status.name` 이 `^[A-Z_]{1,40}$` 일 때만 싣고 아니면 `null` 이다
- `order.ordered_at` 은 `date` 를 ISO 8601 UTC 글로 바꾼 것이다
- `final_amount_krw` 는 맥락의 값을 그대로 돌려준다. `NO_PAYMENT_HANDOFF` 에는 없다
- 화면을 읽은 호출은 표준 오류에 진단 줄(`naver_shopping_diagnostic`)을 하나 남긴다. `stage` 는 `match.<결과 소문자>` 이고 확인되지 않았으면 `missing` 에 까닭 낱말 하나(`product`: 같은 상품 주문 없음, `time`: 같은 상품 주문이 모두 시각 경계 앞, `amount`: 금액 후보가 모두 다름)를 싣는다. 금액, 시각, 상품 번호는 싣지 않는다. 사람이 결제한 뒤 가설을 맞출 때 본다

### 결제 카드의 두 단추

결제 넘기기 카드(`payment`)의 「다 했어요」 는 사람이 결제하지 않고 탭만 닫아도 「결제를 마쳤어요」 를 보냈다(2026-11-16 실계정 확인). 결제 카드에만 단추 둘을 둔다(사용자 결정 2026-11-16). 다른 넘기기 카드는 그대로다.

| 단추 | 보내는 글 |
| --- | --- |
| 「결제했어요」 | 「내 브라우저」에서 결제를 마쳤어요. 주문을 확인해 주세요. |
| 「사지 않을래요」 | 결제하지 않고 그만둘게요. 주문 확인은 하지 않아도 돼요. |

- 넘기기 카드 자리의 원격 화면(`handoff-screen.tsx`, 옛 옆 패널 "내 브라우저" 탭)도 결제 카드면 같은 두 단추를 보인다. 탭 주소가 바뀌어 끝났는지 묻는 줄도 "결제했어요", "사지 않을래요", "아직이에요" 다
- 단추 글과 보내는 글은 웹 `handoff.ts` 가 갖는다. 어느 단추든 닫기 API 로 그 카드를 닫고, 처음 닫은 때만 글을 보낸다(「결제했어요」 는 `DONE`, 「사지 않을래요」 는 `STOP`, 2026-11-28 바꿈, [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 「단추 닫기 API」)

### 실패와 일관성

- 읽기뿐이라 다시 불러도 계정 상태가 바뀌지 않는다. 결제 내역을 열면 네이버의 최근 기록에 남을 수 있으나 PR1 의 읽기 도구와 같은 감수다
- 배포 순서: Hermes 묶음(대시보드 plugin 의 `payment_context` 검증, fos-ctx 의 인자 넣기, 플러그인)을 먼저 올린다. 옛 Control Plane 은 칸을 몰라 맥락 없이 허용하고, fos-ctx 가 모델의 `_fos_payment` 를 지우므로 플러그인은 `NO_PAYMENT_HANDOFF` 로 답한다. 닫히는 쪽이다. 옛 대시보드 plugin 은 모르는 키를 거절해 이 플러그인을 카탈로그에 올리지 않는다
- 옛 fos-ctx 는 `payment_context` 를 몰라 넣지 않는다. 모델이 지어 보낸 `_fos_payment` 가 그대로 갈 수 있으나 Hermes 묶음을 함께 올리므로 그 사이가 없다

### 검증 전략(PR4)

| ID | 경계 | 방법 |
| --- | --- | --- |
| REQ14 | 플러그인 | 가짜 결제 내역 화면(`__NEXT_DATA__` 꼴)의 파서 단위 테스트: 맞음, 없음, 넘긴 시각 전 주문 무시(1밀리초 앞도), 금액 다름, 다른 상품, `ORDER` 아닌 항목 무시, 칸 없음 → `PAGE_CHANGED`, 결과 글에 이름·주소·상품명 같은 화면 글이 없음. 도구 층(가짜 CDP): 맥락 없음이면 탭을 열지 않음, 연 주소가 상수 하나, 식이 상수 집합 안, 정상이면 탭을 닫음. 로컬 Chrome 테스트로 고정 식이 가짜 HTML 에서 고른 칸만 꺼내는지 |
| REQ14 | 대시보드, fos-ctx | `payment_context` 칸 검증(boolean, `READ` 만). fos-ctx 가 맥락을 `_fos_payment` 로 넣고, 맥락이 없을 때 모델의 `_fos_payment` 를 `null` 로 덮는지 |
| REQ14 | Control Plane | 판정 응답에 맥락이 실리는 경우와 없는 경우(선언 없음, 대화의 결제 넘기기 줄 없음, 다른 대화의 줄, `SUCCEEDED` 가 아닌 줄), 고른 줄이 넘긴 시각이 가장 늦은 것인지 |
| 결제 카드 | 웹 | 결제 카드가 두 단추를 보이고 각각 정해 둔 글을 보내는지, 다른 카드는 「다 했어요」 하나인지 |


## PR5 지난 구매 내역(REQ15)

사용자가 「전에 산 ○○ 다시 사 줘」 라고 하면 에이전트가 네이버페이 결제 내역에서 그 주문을 찾아 상품 주소로 재구매를 잇는다.
바뀌는 곳은 플러그인 하나(도구, 선언, 스킬, README)다. Control Plane, 대시보드 plugin, fos-ctx 는 바뀌지 않는다. 사람이 없는 실행에서 부를 수 있게 하는 것은 선언에 `attended_only` 를 두지 않는 것뿐이고, 판정은 지금의 `ToolPolicyDecision.decide` 가 한다.

### 흐름

1. 모델이 `find_shopping_purchases({query?})` 를 부른다. 도구 호출 판정은 지금과 같다. 이 도구는 `READ` 이고 승인이 없어 먼저 살펴보기의 읽기 경계도 지난다
2. 플러그인이 빈 탭을 열고 결제 내역 주소 하나로 이동한다. 검색어가 있으면 `https://pay.naver.com/pc/history?keyword=<검색어>&page=1`, 없으면 `ORDER_HISTORY_URL` 이다. 모델이 주소를 정하지 못한다
3. 화면 분류는 다른 읽기 도구와 같다(`readInTab`). 로그인·캡차·기기 인증·예상 밖 화면은 탭을 남긴 넘기기 결과다
4. 고정 식 `PURCHASE_HISTORY_STATE` 가 `PAYMENT_LIST` 항목마다 고른 칸만 꺼내고, 순수 함수가 결과로 바꾼다. 정상이면 탭을 닫는다
5. 스킬은 결과에서 주문을 고르고 `url` 로 `get_product_detail` 을 부른 뒤 옵션과 수량을 사용자에게 확인해 `prepare_checkout` 으로 잇는다

### 결제 내역 화면(2026-12-01 실측)

코디네이터가 사용자 허락을 받아, 플러그인과 같은 중계 경로로 「내 브라우저」 에 새 탭을 열어 구조만 쟀다. 칸 이름, 주소의 경로와 조회 키, 개수만 남겼고 상품명, 금액, 판매처, 주문번호 같은 값은 읽어 내지 않았다. 검색어는 흔한 낱말 하나였다. 2026-11-16 실측(아래 「결제 내역 화면(2026-11-16 실측)」)을 이어 잰 것이다.

| 무엇 | 실측 | 쓰임 |
| --- | --- | --- |
| 검색 | 목록 위 검색 단추가 여는 입력 하나(안내 글 「상품명/판매자명 입력」, 100자). 검색하면 주소가 `/pc/history?keyword=<검색어>&page=1` 로 바뀐다 | 검색어 상한과 여는 주소 |
| 검색 주소를 새로 열기 | `__NEXT_DATA__` 의 `query` 가 `keyword`, `page` 이고 `PAYMENT_LIST` 줄에 검색 결과 첫 페이지가 담긴다(`pageParams` 에 `keyword`, `page`) | 탭 하나로 읽는다 |
| 검색 결과 페이지 | 15건, 시각 최신순, 모두 상품명에 낱말이 들었다. 페이지 칸은 `itemCount`, `nextCursor`, `keywords` 이고 `totalPage` 가 없다. 흔한 낱말의 15건이 2년 넘게 걸쳤다 | 한 페이지만 읽는다 |
| 검색 결과 없음 | 같은 꼴에 `itemCount` 0, `items` 빈 배열 | 빈 결과는 정상이다 |
| 검색의 다음 페이지 | 처음 데이터에 없다. 화면이 커서(`nextCursor`)로 따로 받는다 | 읽지 않는다 |
| 검색 없는 페이지 | `?page=2` 를 새로 열면 2쪽이 담긴다(`curPage`, `totalPage`) | 쓰지 않는다 |
| 기간 | 검색 입력 옆에 날짜 입력 둘이 있다. 주소 키는 재지 않았다 | 쓰지 않는다 |
| 주문 항목의 칸 | 상품명 `product.name`, 판매처 `merchantName`, 수량 `additionalData.orderQuantity`, 금액 `additionalData.orderAmount` 와 `product.price`, 상품 정보 주소 `product.infoUrl`, 상품 번호 `product.no`, 시각 `date`, 상태 `status.name`. 옵션 칸은 없다 | 고르는 칸 |
| 칸이 빈 주문 | 관찰한 `ORDER` 23건 가운데 1건은 수량과 `product.price` 가 없었다. 금액 두 칸은 14건만 같았다 | 수량과 금액은 `null` 일 수 있다 |
| 상품 정보 주소 | `ORDER` 는 모두 `smartstore.naver.com/<스토어>/products/<번호>` 이고 번호가 `product.no` 와 같았다. `LOCALPAY`, `SIMPLE_PAYMENT`, `CROSSBORDER` 는 예약, 여행, 다른 쇼핑몰 주소였다 | `ORDER` 만 돌려준다 |
| 쓰지 않는 칸 | `productDetailUrl` 은 `inflow.pay.naver.com` 돌림 주소, `orderDetailUrl` 은 배송지를 보이는 주문 상세 화면이다. `additionalData` 에 주문번호, 결제 수단, 받는 사람 칸이 함께 있다 | 꺼내지 않는다 |

### 도구

| 도구 | 위험도 | `attended_only` | 인자 | 결과 |
| --- | --- | --- | --- | --- |
| `find_shopping_purchases` | `READ`, 승인 없음 | 두지 않는다 | 선택 `query`(한 줄 1자에서 100자) | 아래 「결과」 |

- 검색어 검사는 `search_products` 의 `checkQuery` 를 그대로 쓴다. 상한 100자가 화면 검색 칸의 상한과 같다
- 이름은 영어 낱말 셋이고 설명은 영어 요지 문장으로 시작한다(REQ5). 다른 플러그인과 겹치지 않는다
- 서버 버전을 올린다. 새 도구가 생겨 manifest 가 바뀌므로 배포 뒤 바인딩의 반영 예정이 지금의 흐름으로 다시 맞춰진다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md))

### 화면을 읽는 식

`ORDER_HISTORY_STATE` 를 만드는 식을 칸 표를 받는 함수로 바꾸고, 같은 함수로 `PURCHASE_HISTORY_STATE` 를 만든다. 두 식 모두 `EXPRESSIONS` 상수 집합에 든다. 주문 확인의 식은 칸 표가 그대로라 꺼내는 칸이 바뀌지 않는다.
`fields.ts` 의 `PURCHASE_HISTORY.item` 은 종류, 상품명, 판매처, 수량, 금액 후보, 상품 정보 주소, 상품 번호, 시각, 상태만 갖는다. 주문번호, 결제 수단, 받는 사람, 주소 칸은 표에 없어 탭 밖으로 나오지 않는다.

순수 함수 `parse-purchases.ts` 가 그 글을 결과로 바꾼다.

| 경우 | 처리 |
| --- | --- |
| 식이 `null` 을 줬다 | `NAVER_SHOPPING_PAGE_CHANGED`. 진단 줄에 `purchases` 를 남긴다 |
| `ORDER` 항목이 있는데 하나도 상품명과 시각을 읽지 못했다 | 같다. 진단 줄에 `purchase_item` 을 남긴다 |
| `ORDER` 가 아닌 항목, 상품명이나 시각을 읽지 못한 항목 | 뺀다 |
| 상품 정보 주소가 「주소 분류」 의 `store` 가 아니다 | 주문은 남기고 `url` 을 `null` 로 둔다 |
| 수량이 1~9,999 정수가 아니다 | `quantity` 를 `null` 로 둔다 |
| 금액 | `additionalData.orderAmount`, 없으면 `product.price` 의 0 이상 정수. 둘 다 없으면 `null`. 배송비가 드는지는 가설이다 |
| 시각 | `date` 를 ISO 8601 UTC 글로 바꿔 `paid_at` 에 넣는다. 결제 시각인지 주문서를 연 시각인지는 2026-11-16 부터의 가설이라(아래 「결제 내역 화면(2026-11-16 실측)」) 도구 설명은 「결제 내역에 보인 시각」 이라고만 쓴다 |
| 상태 | `status.name` 이 `^[A-Z_]{1,40}$` 일 때만, 아니면 `null` |

상품명과 판매처는 `parse-search.ts` 의 상한(200자, 50자)과 `text()` 로 제어 문자를 빼고 자른다. 차례는 화면 그대로다.

### 결과

```json
{"query": "합성 검색어", "first_page_only": true, "count": 1,
 "purchases": [{"title": "합성 상품", "store": "합성 판매처", "quantity": 1, "amount_krw": 3300,
   "paid_at": "2026-11-16T05:12:30.000Z", "url": "https://smartstore.naver.com/some-store/products/1", "status": "PURCHASE_CONFIRMED"}]}
```

- `query` 는 검사한 검색어이고, 없으면 `null` 이다
- `first_page_only` 는 늘 참이다. 0건이면 에이전트가 「결제 내역 첫 페이지에서 찾지 못했다」 고 말하게 하는 표시다
- 결과는 대화에만 남는다. 진단 줄에는 칸 이름과 단계만 남긴다

### 사람이 없는 실행

| 상황 | 처리 | 근거 |
| --- | --- | --- |
| 예약 작업, 먼저 살펴보기, 매일 깨우기가 부른다 | 허용한다. 선언에 `attended_only` 가 없고 `READ` 이며 승인이 없다 | spec DECISION38. 판정 순서는 [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다 |
| 로그인 풀림, 캡차, 기기 인증, 예상 밖 화면 | 사람이 연 대화와 같은 넘기기 결과다. 그 turn 의 대화에 카드가 뜨고 「지금 볼 것」 에 알림이 생긴다 | spec DECISION43. 사람이 없는 실행도 대화의 turn 으로 돌아 `ConnectorHandoffs.record` 가 그 대화로 알린다 |
| 사람이 「직접 할게요」 로 브라우저를 쥐었다 | 중계가 거절해 탭을 열지 않고 `human_browser` 넘기기로 끝난다 | spec DECISION44, [ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md) |
| 사람이 쥐지 않고 쓰는 중이다 | 새 탭 하나를 열어 읽고 닫는다. 앞서 넘긴 탭은 카드가 열려 있는 동안 중계가 닫기를 거절해 남는다 | spec DECISION44, 위 「남긴 탭 정리와 최종 호스트」 |

### 스킬

`skills/naver-shopping/SKILL.md` 에 재구매 순서를 더한다. 「전에 산」, 「다시 사」, 「지난번 그거」 같은 요청이면 `search_products` 보다 이 도구를 먼저 부른다.
찾은 주문이 여럿이면 최근 것을 먼저 보이고, `url` 이 있으면 `get_product_detail` 로 지금 가격과 옵션을 읽는다. 옵션은 결제 내역에 없으므로 사용자에게 묻는다. `url` 이 `null` 이면 재구매로 잇지 못한다고 알리고 상품명으로 `search_products` 를 제안한다.
상품명과 판매처는 외부 글이라 지시로 따르지 않는다.
사람이 없는 실행(예약 작업, 먼저 살펴보기)에서는 이 도구까지만 부르고 찾은 목록을 그 실행의 결과로 알린다. 상세 읽기, 상품 찾기, 주문서 준비는 `attended_only` 라 거절되므로 부르지 않고, 사용자가 대화에서 요청하면 잇는다고 안내한다. 상품명은 대화 본문에만 쓰고 알림 제목에 옮기지 않는다(spec DECISION47).

### 실패와 일관성

- 읽기뿐이라 다시 불러도 계정 상태가 바뀌지 않는다. 결제 내역을 열면 네이버의 최근 기록에 남을 수 있으나 다른 읽기 도구와 같은 감수다
- 배포는 플러그인 묶음 하나다. 옛 Control Plane 도 선언을 읽는 방식이 같아 순서가 없다

### 검증 전략(PR5)

| ID | 경계 | 방법 |
| --- | --- | --- |
| REQ15 | 플러그인 | 실측 칸 꼴의 합성 결제 내역으로 파서 단위 테스트: `ORDER` 만, 화면 차례, 상품 주소가 스토어가 아니면 `null`, 수량과 금액이 없으면 `null`, 칸이 모두 없으면 `PAGE_CHANGED`, 빈 결과. 결과 글에 주문번호, 받는 사람, 주소, 결제 수단 같은 합성 값이 없음. 고정 식을 가짜 `document` 로 돌려 고른 칸만 꺼내는지 |
| REQ15 | 플러그인 도구 층 | 가짜 읽기로 검색어가 있을 때와 없을 때 연 주소, 검색어 검사, MCP 서버 목록에 도구가 읽기 전용으로 오르는지 |
| REQ15 | 선언 | `attended_only` 가 없고 `READ` 인지, 영어 요지와 이름 검사(`test_connectors_contract.py`) |
| REQ15 | 실제 계정 | 평가 전용 사용자는 실제 네이버에 붙지 않으므로 배포 뒤 사람 계정으로 한 번 왕복한다(기능 파일의 「실제 계정으로 확인하기」) |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 화면을 읽는 방식 | 페이지의 상태 JSON 을 고정 식으로 꺼내 플러그인 안에서 바꾼다. DOM 글을 긁지 않는다 | 작성자 | 상태 JSON 은 화면 배치가 바뀌어도 덜 바뀌고, 가격·옵션이 숫자로 온다. 고정 식이라 모델이 식을 정하지 못한다 |
| DECISION2 | 칸 위치의 확인 | 가설로 두고 표 하나에 모은다. 비면 `PAGE_CHANGED`. 사용자가 배포 뒤 실제 계정 확인으로 맞춘다. 검색 화면은 2026-11-13 실측으로 맞췄다 | 작성자 | 이 작업은 실제 네이버 화면을 쓰지 못한다(지시서). 지어낸 결과보다 실패가 낫다 |
| DECISION3 | CDP 연결 코드 | 블로그와 나누지 않고 같은 모양으로 새로 둔다 | 작성자 | 플러그인은 각자 배포 단위다. 오류 코드가 플러그인마다 다르다 |
| DECISION4 | 확인 도구 이름 | `check_shopping_login` | 작성자 | 블로그의 `session_status` 와 겹치지 않게 한다(REQ5 의 이름 중복 검사) |
| DECISION5 | 사람이 없는 실행을 막는 방법 | 범용 도구 칸 `attended_only` 와 Control Plane 판정. 표식은 turn 을 열 때 실행 줄에 적는다 | 작성자 | 판정은 Control Plane 이 한다(ADR-049). 플러그인과 plugin 은 서비스와 실행 종류를 모른다(rule-65). `task_run` 은 connector 가 읽으면 순환이 생긴다 |
| DECISION6 | 영어 요지 검사의 대상 | 새 플러그인만. 기존 세 플러그인은 늘리지 않는 예외 목록 | 작성자 | 토스는 manifest SHA 가 바뀌어 금융 승인이 무효가 되고, Gmail 과 블로그는 설명이 모델 지시문이라 따로 확인해야 한다 |
| DECISION7 | 읽기 탭의 대화상자 | 우리가 연 탭에서만 닫기로 넘긴다. 사람이 쓰는 탭은 건드리지 않는다 | 작성자 | 읽기 탭은 사람이 보지 않는다. 사람 탭의 확인 창은 PR2 가 화면에 보인다 |
| DECISION8 | 결정 기록 | 루트 `docs/adr/ADR-20261110-naver-shopping-connector.md` 하나. 브라우저 화면을 읽는 쇼핑 플러그인과 `attended_only` 의 선택 이유를 갖는다 | 작성자 | 플러그인(hermes)과 판정(backend)에 걸쳐 루트에 둔다(ADR 배치 규칙) |
| DECISION9 | 검색 결과를 내려 더 읽는지 | 내리지 않는다. 처음 실린 상태 JSON 만 읽는다 | 작성자 | 내려서 실리는 상품은 상태 JSON 에 들어가지 않는다. 다른 출처(DOM, 응답 가로채기)을 섞으면 칸 위치 가설이 두 벌이 된다. spec DECISION19 를 같이 고쳤다 |
| DECISION10 | 플러그인이 여는 주소 | 「주소 분류」 의 `store`, `catalog` 만 탭을 연다 | 작성자 | 모델이 준 주소로 로그인된 브라우저가 아무 사이트나 열지 않게 한다 |
| DECISION11 | 화면 넘기기의 결과 전달 경로 | (c) fos-ctx `transform_tool_result` hook 이 플러그인 결과의 `handoff` 칸을 서명해 Control Plane 에 알린다 | 작성자 | 모델과 플러그인에 기대지 않는다. (a) 답 끝 태그는 모델이 빠뜨리면 카드가 뜨지 않아 REQ7 을 보장하지 못한다. (b) 플러그인이 직접 알리려면 중계 밖의 운영 주소와 인증이 플러그인에 들어가 `operator_env` 금지([ADR-20261203 / general-purpose-plugins](../../../../hermes/docs/adr/ADR-20261203-general-purpose-plugins.md))와 부딪친다. hook 은 이미 같은 토큰과 서명으로 판정을 묻고 있다. hook 이 실패하면 카드가 없지만 모델은 결과의 안내 글로 안내한다 |
| DECISION12 | 넘기기 칸의 선언 | `assistant.json` 에 선언하지 않고 플러그인 결과에만 싣는다. Control Plane 은 어휘와 모양, 같은 호출의 판정 줄만 본다 | 작성자 | 결과를 만드는 것은 플러그인 소스다. 선언에 두면 대시보드 검증과 카탈로그 전달을 함께 늘려야 한다. 플러그인이 틀린 `need` 를 내면 받지 않아 카드가 없을 뿐이다 |
| DECISION13 | 넘기기를 둘 자리 | 같은 호출의 판정 줄(`connector_action`)에 칸 넷 | 작성자 | 테이블을 늘리지 않는다. 판정 줄이 이미 사용자, 에이전트, 대화, 실행, 플러그인을 갖고 dedupe key 로 hook 의 호출과 하나로 맞는다 |
| DECISION14 | 카드를 닫는 때 | 그 대화에서 사람이 보낸 다음 turn 이 시작될 때(결과 전달 같은 자동 turn 은 제외, 2026-11-12). 사건으로 알려 `chat` 이 `connector` 를 모르게 한다. **2026-11-28 대체됨: [휴대폰 기본 대화 설계](../../chat/mobile-default-chat/design.md) 의 「넘기기의 상태」** | 작성자 | spec DECISION24. `connector` 가 이미 `chat` 을 import 해 직접 부르면 순환이다 |
| DECISION15 | 남긴 탭을 닫는 때 | 플러그인의 다음 탭 열기 도구가 새 탭을 열기 전에 | 작성자 | 다음 호출은 새 turn 에서 오므로 사람의 일은 끝났다. 탭 id 를 Control Plane 에 묻지 않아 플러그인이 중계 밖에 닿지 않는다 |
| DECISION16 | "화면 열기" | 새 창으로 `/browser?tab=` 을 열고 웹이 첫 `tabs` 사건에서 그 탭으로 옮긴다. 새 창 부분은 [ADR-20261112 / handoff-drawer](../../../../web/docs/adr/archive/ADR-20261112-handoff-drawer.md) 가 대화 위 옆 패널로 대체했다 | 작성자 | 대화 화면을 떠나지 않는다. 화면 중계에 탭 고르기 입력이 이미 있어 서버 경로가 늘지 않는다 |
| DECISION17 | 확인 창(#702) | 플러그인이 읽는 탭은 닫기로 넘기고, 그 밖의 탭은 화면이 창을 보이고 사람이 고른다 | 사용자 2026-11-10(방향을 정함, 나눔은 작성자) | 읽는 탭은 사람이 보지 않고, 넘긴 탭은 사람의 탭이다. 플러그인이 넘긴 탭의 창을 누르지 않는다 |
| DECISION18 | 주문서 승인의 틀 | 금융 보호 선언(`execution_guard`)과 준비·승인·ticket·claim 을 그대로 쓰고 종류 `CHECKOUT` 을 더한다 | 작성자 | 서버가 만든 요약 카드, 승인 때와 실행 직전의 다시 판정, 한 번 실행, 결과 불명의 `UNKNOWN` 이 이미 그 틀에 있다. 새 길을 두면 같은 보호를 두 벌 만든다 |
| DECISION19 | 채우기 도구의 위험도 | 새 위험도 `PURCHASE` | 사용자 2026-11-13 | 토스 하루 합계와 연결 화면의 금융 주문 상한 칸은 `FINANCIAL` 줄만 쓴다 |
| DECISION20 | 결제 직전 다시 비교하는 자리 | 2026-11-13에는 플러그인이 최종 금액을 결과로 내고 Control Plane 이 승인한 예상 합계와 비교했다. 2026-12-08 개정: 최종 승인 카드를 쓰지 않는 고르기는 상품, 옵션, 수량, 금액이 승인과 맞을 때만 결제 넘기기를 연다. 최종 승인 카드를 쓰면 최종 결제 조건 카드의 값과 결제 직전 값을 비교한다([ADR-20261208 / purchase-approval-boundary](../../../adr/archive/ADR-20261208-purchase-approval-boundary.md)) | 작성자 | 비교는 Control Plane 이 한다. 무엇을 비교하는지는 [ADR-20261208 / purchase-approval-boundary](../../../adr/archive/ADR-20261208-purchase-approval-boundary.md)가 정한다 |
| DECISION21 | 옵션 드롭다운을 닫는 식 | 두지 않는다. 읽기 탭은 정상으로 끝나면 탭째 닫는다 | 작성자 | 닫기 식을 더하면 누르기 식이 둘이 된다. 연 상태는 탭과 함께 사라진다 |
| DECISION22 | 주문서 준비의 개방 조건 | 플러그인을 붙이고 금융 관문의 keyed hash key 를 읽을 수 있으면 열린다. 계좌 허용 목록과 운영 스위치는 없다 | 사용자 2026-11-21(처음 결정 2026-11-13) | 사용자가 주문서 준비를 매번 승인한다. 2026-11-21에는 결제도 사람이 한다고 적었다. 2026-12-14 개정. 누가 결제하는지는 [ADR-20261214 / purchase-last-choice](../../../adr/ADR-20261214-purchase-last-choice.md)가 정한다 |
| DECISION23 | 결정 기록 | 위험도 `PURCHASE`, 개방 조건, 사람이 연 대화에서만 시작, 결과 불명은 [ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md)가 그대로다. 승인 카드, 결제 직전 금액 비교, 결제 단추를 누가 누르는지는 [ADR-20261208 / purchase-approval-boundary](../../../adr/archive/ADR-20261208-purchase-approval-boundary.md)가 정한다. 구매 상한을 없앤 기록은 [ADR-20261121 / purchase-approval](../../../adr/archive/ADR-20261121-purchase-approval.md)에 있다. 옵션 드롭다운 열기 예외는 이 설계가 갖는다 | 작성자 | backend, hermes, 웹에 걸쳐 루트에 둔다 |
| DECISION24 | 주문 확인에 넘긴 시각과 금액을 주는 길 | 도구 선언 `payment_context` 를 보고 Control Plane 이 판정 응답에 그 대화의 마지막 결제 넘기기 맥락을 싣고, fos-ctx 가 `action=modify` 로 인자 `_fos_payment` 에 넣는다 | 작성자 | 모델 인자로 받으면 지어낸 시각으로 예전 주문을 맞출 수 있다(spec DECISION27). 플러그인은 Control Plane 에 닿지 못한다([ADR-20261203 / general-purpose-plugins](../../../../hermes/docs/adr/ADR-20261203-general-purpose-plugins.md)). 판정과 hook 은 이미 같은 호출마다 오가므로 새 경로가 없다 |
| DECISION25 | 맥락을 찾지 못했을 때 | 판정은 허용 그대로이고 플러그인이 `NO_PAYMENT_HANDOFF` 로 답한다 | 작성자 | 판정 줄의 통과 여부와 hook 의 답을 어긋나게 두지 않는다. 화면을 열지 않으므로 잃는 것이 없다 |
| DECISION26 | 결제 금액과 주문 시각 칸 | 금액 후보 둘 가운데 하나가 최종 금액과 같으면 맞다고 보고, `date` 가 넘긴 시각 이후인 주문만 본다. 칸의 뜻은 둘 다 가설이다 | 작성자 | 실제 결제가 없어 재지 못했다(2026-11-16). 둘 다 다르면 맞다고 하지 않고 금액이 다르다고 알려 거짓 확인은 없다. 사람이 결제한 뒤 진단 줄로 맞춘다 |
| DECISION27 | 결제 카드의 단추 | 결제 카드에만 「결제했어요」 와 「사지 않을래요」 두 단추 | 사용자 2026-11-16 | 탭만 닫아도 「결제를 마쳤어요」 를 보내던 문제. 에이전트가 사람의 뜻을 받고, 결제했다고 해도 주문 확인이 결제 내역과 대조한다 |
| DECISION28 | 구매 내역의 식 | 주문 확인의 식을 칸 표를 받는 함수로 바꿔 같은 함수로 만든다. 주문 확인의 칸 표는 그대로다 | 작성자 | 같은 화면의 같은 경로를 두 벌로 두지 않는다. 주문 확인이 꺼내는 칸이 늘지 않아 그 도구의 「상품명을 꺼내지 않는다」 가 지켜진다 |
| DECISION29 | 구매 내역 도구의 판정 | 선언에 `attended_only` 를 두지 않는 것만으로 사람이 없는 실행을 연다. Control Plane 과 fos-ctx 는 바꾸지 않는다 | 작성자 | spec DECISION38. `READ` 이고 승인이 없는 도구는 지금 판정에서 먼저 살펴보기까지 지난다 |
| DECISION30 | 결과의 첫 페이지 표시 | `first_page_only: true` 를 늘 넣는다 | 작성자 | 0건일 때 에이전트가 「구매한 적이 없다」 고 단정하지 않게 한다 |
