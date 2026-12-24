# 토스증권 조건주문 기술 설계

스펙: [`spec.md`](spec.md). PR1 부터 PR4 까지를 이 파일 하나가 설계한다.
스펙의 PR3 은 운영 코드 줄 상한(`scripts/pr/pr-size.mjs`) 안에 들도록 PR3a(상한 제거)와 PR3b(일반 주문의 거절 이유와 고액 동의)로 나눠 차례로 머지한다. 스펙의 PR3 범위와 PR 순서는 그대로이고 둘 다 PR4 전에 머지한다.
뒤 PR 은 착수할 때 그 PR 의 절만 이 파일에서 고치고 그 부분의 독립 검토를 다시 받는다.

2026-12-01 에 공식 명세를 다시 읽었다(spec DECISION25). 최신은 1.2.31 이다.
조건주문 쓰기 세 operation 에서 바뀐 것은 정정과 취소의 409 `already-processing`, 정정의 422 `modify-restricted` 뿐이다.
일반 주문의 생성과 취소 operation 은 1.2.24 와 같다.
1.2.31 은 REST operation 둘(`getTransactions`, `getInvestorTradingRankings`)을 더했다. 이 기능의 범위가 아니므로 저장소 fixture(`openapi-1.2.24.json`)와 REST 전수 검사는 그대로 두고, 조건주문 거절 목록만 1.2.31 기준으로 코드에 적는다.

## 요구사항 연결

| ID | PR | 해결 방법 |
| --- | --- | --- |
| REQ1 | PR1 | 실제 DB producer 왕복 테스트(`FinancialConditionalProducerRoundTripTest`)에 세 경우를 더한다. 아래 「PR1 미뤄 둔 확인」 |
| REQ2 | PR2 | 플러그인 준비가 카드에 보일 표시 블록을 summary 에 넣고, Control Plane 은 서비스를 모른 채 그 블록과 실행 scope 를 열어 웹이 그린다. 아래 「PR2 승인 카드의 표시 블록」 |
| REQ3 | PR2 | 같은 표시 블록의 취소 갈래. 플러그인이 원주문 투영의 조건과 상태를 행으로 넣고 발동한 조건이 있으면 안내를 더한다 |
| REQ4 | PR4 | 준비 도구 `prepare_trade` 가 조건주문 만들기도 받는다. 운영 manifest 에 조건주문 두 실행 도구와 `kinds` 를 선언하고, 금융 준비는 선언한 동작이면 넘긴다. 만료일을 빼면 준비가 기본값을 넣는다. 아래 「PR4 운영 개방」 |
| REQ5 | PR4 | 같은 준비 도구로 취소를 준비한다. 실행은 이미 있는 claim 뒤 원주문 재조회와 대조를 그대로 쓴다 |
| REQ6 | PR4 | 정정 도구를 운영 서버와 manifest 에 두지 않는다. 준비 도구의 `tool` 목록에도 없다. 고치기 순서는 플러그인 스킬이 지시한다 |
| REQ7 | PR3b(일반), PR4(조건) | 송신 뒤 공식 거절을 새 오류 코드 `TOSSINVEST_ORDER_REJECTED` 로 돌려주고, 토스의 code 와 설명은 선언한 외부 글 칸으로 Control Plane 까지 보낸다. 결과 turn 입력이 그 글을 `<external-data>` 로 감싼다. 아래 「토스 거절 이유 전달」 |
| REQ8 | PR3a(금액으로 막지 않음), PR3b(일반 주문 동의), PR4(조건) | 관문이 금액을 보지 않는다. 고액 동의는 거절 뒤 동의를 담은 새 카드로 받는다. 아래 「고액 동의」 |
| REQ9 | PR3a | 금융 관문의 금액 판정과 운영 최대치 설정, 사용자 상한을 지운다. 관문에는 key 파일과 계좌 허용 목록만 남는다. 열 동작은 준비, 승인, claim 이 플러그인 선언과 대조한다. 아래 「PR3a 상한 제거」 |
| REQ10 | PR3a | 카드의 상한 표시, 연결 화면의 상한 절, 상한 도구 두 개, 상한 API 를 지운다. 남은 상한 변경 카드는 마이그레이션이 기한을 끝내 승인해도 만료로 끝난다 |
| REQ11 | PR4 | 금융 준비, 승인, claim 의 기존 경계를 그대로 지난다. 조건주문 줄도 `FINANCIAL`, `always` 이고 같은 의도 키와 거절 문구를 쓴다. 개방 경로로 다시 테스트한다 |
| REQ12 | PR4 배포 뒤 | 첫 실제 확인. 아래 「검증 전략」 의 PR4 |

## 책임과 경계

새 서비스, 새 테이블, 새 의존 방향은 없다. 데이터 원본은 지금처럼 토스(조건주문과 주문)와 Control Plane 의 승인 줄, 암호화한 실행 snapshot 이다.

**토스에만 있는 판단은 플러그인에 두고, Control Plane 은 서비스 이름을 모르는 공통 장치만 맡는다**(사용자 방향 2026-12-01).

| 판단 | 두는 곳 |
| --- | --- |
| 조건주문 종류와 조건, 원주문 다시 읽기, 현재가 관계, 만료일 기본값, 토스 거절 코드의 해석, 카드에 보일 행과 경고 문구 | 토스증권 플러그인 |
| 카드 한 건씩 승인, ticket 한 번 소비, 같은 주문 차단, 결과 모름 처리, 계좌 허용 목록, 외부 글 감싸기, 플러그인이 만든 표시 블록 그리기 | Control Plane 과 웹 |
| 어느 동작을 열지 | 플러그인의 `execution_guard` 선언. Control Plane 은 선언한 동작만 받고 승인과 claim 에서 지금 선언과 다시 대조한다 |

이 기능이 새로 만드는 토스 전용 판단은 모두 플러그인에 둔다. 승인 카드도 Control Plane 이 토스 칸을 읽어 만들지 않고, 플러그인이 만든 표시 블록(아래 「PR2 승인 카드의 표시 블록」)을 그대로 그린다.
이미 Control Plane 에 있는 토스 전용 검증은 이번에 옮기지 않는다. 까닭과 나중에 옮길 곳은 아래 「옮기지 않는 토스 전용 코드」 가 갖는다.

| 자리 | 책임 | PR |
| --- | --- | --- |
| `connectors/tossinvest/` | 준비, 본문, 송신, 결과 판정. 조건주문 도구 등록, 승인 카드의 표시 블록, 거절 code 와 설명을 담은 오류, 동의 칸, 만료일 기본값 | PR3a, PR3b, PR4 |
| 대시보드 plugin `dashboard-profile-api` | manifest 의 보호 선언과 오류 선언 검증, 준비 결과의 summary 검증(`connector_guard_validation.py`, `connector_conditional_validation.py`), 실행 실패 답에 외부 글 칸을 옮기기 | PR3a, PR3b, PR4 |
| Control Plane `connector.financial` | 관문(`ConnectorFinancialGate`), 보호 선언 읽기(`ConnectorExecutionGuard`), snapshot 검증(`ConnectorOrderSnapshot`, `ConnectorConditionalSnapshot`), claim | PR3a, PR3b, PR4 |
| Control Plane `connector.approval` | 금융 준비 가로채기(`ConnectorFinancialIntake`), 표시 블록을 여는 카드 요약(`ConnectorFinancialSummaries`), 승인 갈래(`ConnectorActionService`), 결과 turn 입력(`ConnectorActionResultSource`) | PR2, PR3a, PR3b, PR4 |
| Control Plane `hermes` dto | 실패와 결과 모름의 저장 형식(`ConnectorErrorDetail`, `ConnectorUnknownDetail`) | PR3b |
| Control Plane `mcp` | 상한 도구 두 개를 지운다 | PR3a |
| `web/` | 서비스를 모르는 표시 블록 카드, 상한 표시와 상한 절 삭제 | PR2, PR3a, PR3b, PR4 |
| fos-ctx plugin | 서명 도구 목록에서 상한 도구 두 개를 뺀다 | PR3a |

판정의 원본은 그대로다. 어느 summary 검증을 쓸지는 manifest `execution_guard.kinds` 가 정하고, prepare 가 낸 summary 가 정하지 못한다([토스증권 플러그인](../tossinvest-connector/flow.md) 의 "조건주문 snapshot 소비 계약").

## 인터페이스와 데이터

### PR1 미뤄 둔 확인

운영 코드를 바꾸지 않는 테스트 PR 이다. 테스트가 결함을 찾으면 그 고침을 같은 PR 에 담는다(REQ1).
세 경우 모두 실제 Spring claim HTTP, 실제 Python 처리기, 조건 SDK bundle, loopback 금융 목적지를 잇는 기존 왕복 틀에서 돈다.

| 경우 | 넣는 자리 | 관측 |
| --- | --- | --- |
| 국내 소수 수량 | 대역(`hermes/plugins/dashboard-profile-api/tests/fixtures/conditional_plugin_http.py`)이 국내 시장의 StockInfo 를 줄 수 있게 넓힌다. 만들기 준비부터 송신까지 수량 글자를 그대로 대조하고, 대역이 400 `invalid-request` 로 거절하는 경우를 더한다 | 목적지가 받은 본문의 `quantity` 가 모델 원문을 정규화한 글자와 같다. 거절이면 줄은 `FAILED`, 금융 송신 1회, ticket 재발급과 재송신 0회 |
| claim 직전 권한 철회 | 승인 뒤 ticket 을 발급하고 claim 하기 전에 연결 끊기와 바인딩 떼기를 각각 끼운다. 이미 `executeApproved` 를 감싸 바뀐 revision 과 만료를 넣는 테스트(`staleAuthorityOrTicketSendsNothing`)에 두 경우를 더한다. 일반 주문 왕복의 같은 경우가 본보기다. 철회와 claim 이 같은 사용자 잠금에서 겨루는 경우는 `@MysqlCase` 로 MySQL 에서도 돈다 | claim 이 거절되고 `consumed_at` 이 비어 있다. 금융 송신 0회 |
| timeout 뒤 늦은 결과 | 늦은 결과는 `executeApproved` 가 늦게 돌아오는 길 하나뿐이다. 그 호출 안에서 실제 송신을 한 번 한 뒤, 돌아오기 전에 줄을 정산한다(시간이 지난 EXECUTING 정리 `markStale`, 기동 정리 `markInterrupted`). 그다음 성공이나 거절 결과를 돌려준다 | 정산한 `UNKNOWN` 이나 `FAILED` 의 상태, 결과 글, 시각이 그대로다. `ConnectorFinancialApproval.run` 이 EXECUTING 인 줄에만 결과를 쓰는 규칙을 조건주문으로 확인한다 |

### PR2 승인 카드의 표시 블록

**플러그인이 카드에 보일 내용을 만든다.** 준비 결과의 summary 에 표시 블록 `display` 를 더한다. 조건주문 준비(`prepare-conditional.ts`)가 저장할 실행 원문과 원주문 투영에서 만든다. 모델 인자에서 만들지 않는다.

| 칸 | 모양 |
| --- | --- |
| `title` | 40자까지. 예: 「조건주문 만들기」, 「조건주문 취소」 |
| `rows` | 16개까지의 `{label, value}` 나 `{label, value, ref}`. label 30자, value 100자까지. `ref` 는 실행 원문 안의 경로(예: `first.triggerPrice`) |
| `notices` | 4개까지의 `{tone, text}` 나 `{tone, text, consent}`. tone 은 `warning` 이나 `info`, text 200자까지. `consent` 는 아래 동의 칸의 이름 |

모든 값은 제어 문자와 서식 문자(Unicode Cf, 글 방향을 뒤집는 문자 포함)가 없는 글이다. `display` 는 Python 이 재는 방식(`json.dumps`)으로 4 KiB 안이고 summary 전체의 8 KiB 상한도 그대로다. 플러그인 테스트가 가장 큰 취소 summary(OTO, 두 조건, 발동 안내)로 이 상한을 잰다.
이 모양 검사는 서비스를 모르는 공통 검사로 Python(`connector_guard_validation._prepare_result`)과 Java(`ConnectorExecutionSnapshot`)에 둔다. 공통 검사는 두 가지를 실행 원문과 대조한다.

- `ref` 가 있는 행의 value 는 실행 원문의 그 경로 글자와 같거나 `<설명> (<원문 글자>)` 꼴이다. 가격, 수량, 종목, 날짜는 원문 글자를 그대로 보이고 단위는 label 에 둔다. 매수·매도와 조건 종류는 「매수 (BUY)」 처럼 보인다. 그래서 플러그인의 표시 실수(방향이나 두 조건이 바뀐 것, 옛 감시가)를 Control Plane 이 서비스를 모른 채 잡는다
- manifest 의 `execution_guard.consent_args`(예: `["confirmHighValueOrder"]`)에 적은 칸이 실행 원문에서 참이면, `notices` 에 그 이름의 `consent` 를 단 `warning` 이 있어야 한다. 없으면 준비를 거절한다. 동의가 카드에 보이지 않은 채 나가는 길을 막는다(PR3b 에서 더한다)

종류별 검증기 네 곳(Python 일반 주문 `SUMMARY`, `connector_conditional_validation.py`, `ConnectorOrderSnapshot`, `ConnectorConditionalSnapshot`)은 summary 의 키 목록에 `display` 를 **선택 키**로 더한다. 필수로 두면 배포 때 열려 있던 일반 주문 줄이 다시 열리지 않아 승인이 거절된다.

| 갈래 | 플러그인이 넣는 행과 경고 |
| --- | --- |
| 만들기 | 종목(시장), 조건 종류, 조건마다 매수·매도와 감시가, 주문가(시장가면 「시장가」), 수량, 만료일, 바뀐 표기. 경고 「이 가격에 닿으면 토스가 나중에 자동으로 주문해요」 |
| 취소 | 종목, 조건 종류, 수량, 만료일(없으면 「없음」), 지금 상태, 조건마다 매수·매도와 감시가나 목표 수익률, 주문가, 상태. 경고 「취소하면 토스가 이 조건을 더 감시하지 않아요」 |
| 발동한 조건이 있는 취소 | 어느 조건의 상태가 `ORDERING` 이나 `ORDERED` 면 spec DECISION31 의 안내를 더한다 |

조건 종류는 SINGLE 「한 조건」, OCO 「둘 중 먼저 닿는 쪽」, OTO 「사고 나서 팔기」 다. 상태는 공식 enum 마다 한국어 이름을 두고, 모르는 값은 원문 그대로 보인다. 금액을 계산하지 않는다(spec DECISION9). 상한 칸은 없다.
표시 블록은 실행 원문과 함께 암호화해 저장하는 summary 안에 있어, 승인한 뒤에는 바뀌지 않는다. `ref` 가 없는 행(한국어 상태 이름, 경고 문구)이 실행 원문과 맞는지는 플러그인 테스트가 지킨다. 실제로 보낼 본문(`conditionalBody`)도 같은 플러그인이 같은 실행 원문에서 만든다.

**Control Plane 은 서비스 이름을 모르고 연다.** `ConnectorFinancialSummaries` 가 금융 줄이면 종류와 상관없이 snapshot 을 `ConnectorExecutionSnapshot.open` 으로 열어 `display` 와 실행 scope 를 꺼낸다. 승인 줄 응답(`ConnectorActionDtos`)에 칸 `display` 를 더한다. 값은 `{available, scope: [{label, value}], title, rows, notices}` 이고, scope 의 label 은 `execution_guard.scope_fields[].field` 가 가리키는 manifest `fields[].label`(토스는 「계좌」), value 는 저장 scope 의 값(실제 전송 계좌 순번)이다. manifest 는 지금 승인 줄 응답이 쓰는 manifest 읽기(`ConnectorActionDetails.readManifest`)로 트랜잭션 밖에서 읽는다. 줄이 아니면 null, 열지 못하거나 `display` 가 없거나 manifest 를 읽지 못하면 `available=false` 다. 토스를 부르지 않는다.

**웹은 표시 블록 하나로 그린다.** 새 파일 `web/src/components/chat/prepared-display.tsx` 가 scope, 행, 경고를 그린다. 토스 칸 이름을 모른다.
웹 서버 층(`web/src/lib/connector-action-route.ts`)은 응답의 칸을 하나씩 다시 옮기므로 `display` 의 투영도 더한다. 빠뜨리면 서버가 보낸 표시가 화면에 닿지 않아 카드가 `closed` 로 남는다.
`financialView` 는 `display` 가 열렸으면 그것을 그리고, 금융 줄인데 `financial`, `checkout`, `display` 모두 열지 못했으면 지금처럼 `closed` 다. 승인 단추가 없고 거절만 된다.
금융 줄은 이미 「모두 승인」 묶음에서 빠진다. 위험도로 고르므로 조건주문 줄도 빠진다(`approval-grouping.ts`).

PR2 만 머지된 운영에는 조건주문 도구가 없어 이 카드가 생기지 않는다. 테스트는 저장한 조건 snapshot 으로 카드를 만든다.
일반 주문 카드는 PR3b 가 같은 표시 블록으로 옮긴다(아래 「고액 동의」).

### PR3a 상한 제거

**관문.** `ConnectorFinancialGate` 에는 `requireOpen`(key 파일과 열린 옛 줄), `requireAccounts`, `requireScope` 만 남긴다. 셋 다 서비스를 모르는 검사다.
`requireWithinLimits` 와 `amount`, `conditionalAmount`, `zeroLimits` 를 지운다. 준비(`ConnectorFinancialProducer` 의 `LIMITS` 단계), 승인(`ConnectorFinancialApproval`), claim(`ConnectorExecutionClaims`)의 호출도 지운다.
`amount` 가 일반 주문의 정정을 막던 일은 관문에 다시 두지 않는다. 승인과 claim 은 지금도 현재 manifest 의 `operations` 와 종류를 저장 줄과 대조한다(`ConnectorExecutionCurrent.validateLocked`). 운영 manifest 는 정정 도구를 선언하지 않으므로 정정 줄은 만들어지지도, 승인되지도 않는다. PR3a 동안 준비 가로채기의 지금 제한(`CREATE`, `CANCEL`)도 그대로다.
`amount` 의 통화 검사(KRW, USD)는 상한 계산에만 쓰였으므로 함께 지운다. 통화는 snapshot 검증이 지금처럼 대문자 세 글자로 본다.
claim 의 `expectedTotalKrw` 조건 안에 있는 `requireScope` 는 남긴다. 그 조건은 주문서 준비를 구분하는 것이고 계좌 검사는 금융 주문에 계속 필요하다.
기동 로그 `financial gate:` 는 `digestKey`, `allowedAccounts` 만 남긴다.

**지우는 것.** 파일째 지우는 것과 고치는 것을 나눈다. 정확한 줄은 계획이 다시 찾는다.

| 층 | 파일째 지움 | 고침 |
| --- | --- | --- |
| 관문과 설정 | `FinancialOrderLimits`, `FinancialLimitSettings`, `FinancialLimitExceeded`, `FinancialLimitKind`, dto `FinancialLimitStatus`, `FinancialLimitsView`, `FinancialLimitValues`, `FinancialOrderLimit`, `FinancialOrderLimitRepository`, `FinancialLimitController`, `FinancialLimitDtos` | `ConnectorFinancialProperties` 의 `max*` 다섯 칸, `application.yml` 의 다섯 키, `ConnectorFinancialIntake` 의 상한 답(`limitMessage`), `FinancialPrepareStage.LIMITS`, `ErrorCode` 의 `FINANCIAL_LIMIT_EXCEEDED`, `FINANCIAL_LIMIT_ABOVE_MAXIMUM` |
| 상한 변경 카드 | `FinancialLimitChanges`, `FinancialLimitChangeSummary`, `McpFinancialLimitTools`, port `FinancialLimitRequests` | `ConnectorActionService` 의 상한 변경 갈래, `ConnectorActionDetails` 의 정책, `ConnectorActionController`, `ConnectorActionDtos` 의 `limitChange`, `ConnectorAction` 의 세 칸과 `recordLimitChange`, `McpToolCatalog`, `McpController`, `McpDtos` |
| 카드 요약 | | `ConnectorFinancialSummaries` 의 `Usage`, `FinancialActionSummary` 의 `limits` |
| 하루 합계만 쓰던 것 | | `ConnectorExecutionSnapshot.openExecutionArgs`, `ConnectorActionRepository` 의 하루 합계 조회, `ConnectorConversationActionPurge` 의 당일 성공 본문 보존(아래 「보존」) |
| 사용자 | | `AppUser` 의 상한 컬럼 매핑 |
| 웹 | `limit-change-summary.tsx`, `connector/financial-limits.tsx`, `connector/connector-limit-sections.tsx`, `app/api/financial-limits/` 두 route, `lib/financial-limits.ts`, `lib/financial-limits-route.ts`, `lib/decimal.ts`(상한 계산만 썼다) | `financial-summary.tsx` 의 `LimitStatusView`, `orderValue`, `exceededLimit`, 상한 변경 갈래, `connector-connection-panel.tsx`, `connector-action.ts`, `connector-action-route.ts`, `connector-action-error.ts`, `approval-grouping.ts`, `tool-kind.ts`, `tool-label.ts`, `activity-icon.tsx` |
| Hermes | | fos-ctx `hooks.py` 와 `__init__.py` 의 서명 도구 목록, 토스 스킬의 「주문 상한」 절과 상한 문장 |

ArchUnit 기준 파일에서 지운 클래스의 줄도 지운다. 기준 갱신은 [rule-45](../../../code-rules/rule-45.md) 를 따른다.

**설정.** 운영 최대치 다섯 키를 설정 record 와 `application.yml` 에서 지운다. 운영 환경에 그 환경 변수가 남아도 읽는 곳이 없어 동작에 영향이 없다. 운영 값의 정리는 `fos-home-infra` 가 한다.
관리자 화면에는 상한 칸이 없다(확인). 관리자 쪽으로 지울 것은 없다.

**마이그레이션.** 새 파일 둘이다. 적용한 파일과 `V20261016075220.tsv` 는 고치지 않는다. DDL 과 DML 을 섞지 않는 규칙을 따른다.

1. DML: 상한 변경 카드로 남은 승인 대기 줄(`limit_kind` 가 있고 `PENDING`)의 `expires_at` 을 그 줄의 `created_at` 으로 당긴다
2. DDL: `app_user` 의 `limit_order_amount_krw`, `limit_order_amount_usd`, `limit_order_quantity`, `limit_daily_amount_krw`, `limit_daily_amount_usd`, `limit_updated_at` 과 `connector_action` 의 `limit_kind`, `limit_requested`, `limit_previous` 를 지운다. 문장마다 하나씩 쓴다(구매 상한을 지운 `V20261105074443` 과 같은 까닭)

1번 뒤 남은 카드는 일반 쓰기 줄로 보인다. 승인하면 일반 승인이 잠금 아래에서 기한을 먼저 보고 만료로 끝낸다(`ConnectorActionApproval.beginApproval`). 만료 작업도 다음 주기에 같은 길로 끝내고 알림을 닫는다. 상한은 컬럼이 없으니 바뀔 곳이 없다(REQ10).
기한을 당기면 화면, 알림, 승인이 모두 기존 만료 처리 하나로 끝난다. 정책 판정이 그 줄을 실행할 수 없는 줄로 거절하는 길에 기대지 않는다.
`connector_action` 의 세 칸에 있던 지난 상한 변경의 이전 값은 사라진다. 종류와 요청 값은 그 줄의 암호화한 인자에 남는다.

**보존.** 「대화 삭제 뒤 승인 본문 정리」 의 「`FINANCIAL` 의 `SUCCEEDED` 이며 승인 시각이 KST 오늘 이후인 줄」 행을 지운다. 그 행은 하루 합계가 본문을 읽어서 있었다. 이제 금융 성공 줄의 본문도 다른 끝난 줄처럼 대화 purge 때 지운다.
`PENDING`, `EXECUTING`, `UNKNOWN`, `WAITING` 의 지연은 실행과 복구에 필요해 그대로다.

### 토스 거절 이유 전달

지금은 송신 뒤 공식 거절을 모두 `TOSSINVEST_INVALID_INPUT` 하나로 돌려준다. 모델 입력 오류와 토스의 거절이 같은 코드라 에이전트가 이유를 알 수 없다.
[ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) 는 실패 줄에 외부 글을 넣지 않기로 했다. spec DECISION28 은 토스의 설명을 외부 글로 감싸 넣기로 했으므로 이 경로를 넓힌다.

| 자리 | 바뀌는 것 |
| --- | --- |
| 플러그인 | 송신 뒤 공식 거절은 새 코드 `TOSSINVEST_ORDER_REJECTED` 다. 오류 객체에 `upstream: {code, message, data}` 를 더한다. 다만 인증과 권한 거절(401 토큰 코드, 403, `account-not-found`)은 지금 선언한 `TOSSINVEST_UNAUTHORIZED`, `TOSSINVEST_IP_NOT_ALLOWED`, `TOSSINVEST_FORBIDDEN`, `TOSSINVEST_ACCOUNT_NOT_FOUND` 로 돌려 다시 연결하라는 복구가 그대로 가게 한다. 어느 쪽이든 `FAILED` 다. 송신 뒤 `FAILED` 로 남기는 판정(`financialFailure`)이 이 코드들도 받게 고친다. 송신 전 검증 실패는 지금처럼 `TOSSINVEST_INVALID_INPUT` 이다. 공식 오류 형식인데 확인된 거절 목록 밖이라 결과 모름인 응답도 `TOSSINVEST_OUTCOME_UNKNOWN` 에 같은 `upstream` 을 더한다 |
| `assistant.json` 의 `errors` | `TOSSINVEST_ORDER_REJECTED` 는 `{category: invalid_input, upstream: true}` 다. 복구 어휘는 두지 않는다(동의, 가격, 수량처럼 고칠 것이 거절마다 다르다). `TOSSINVEST_OUTCOME_UNKNOWN` 은 글 항목에서 객체 `{category: outcome_unknown, upstream: true}` 로 바꾼다. 결과 모름 객체는 지금 `{category, retry_key}` 만 받고 `retry_key` 가 필수이므로, `retry_key` 를 선택으로 하고 `upstream` 을 받게 넓힌다 |
| 대시보드 plugin | `connector_policy.py` 의 `errors` 검증이 실패 객체와 결과 모름 객체의 `upstream` 을 받는다. 카탈로그 투영(`connector_manifest.py`)이 `upstream` 을 선언한 코드 목록을 Control Plane 에 넘긴다. 실행 경로는 선언한 코드의 실패 답과 504 답에만 `upstream` 을 옮긴다 |
| Control Plane | `ConnectorErrorDetail` 과 `ConnectorUnknownDetail` 이 `upstream` 을 다시 검증하고, 카탈로그에 `upstream` 을 선언하지 않은 코드면 버린다(Python 하나에만 기대지 않는다). 금융 실행은 일반 승인과 길이 달라 따로 고친다. 지금 `ConnectorFinancialApproval.run` 은 결과 모름 예외를 받으면 결과를 null 로 두고 `ConnectorFinancialOutcome.settle` 은 `result_text` 없이 `UNKNOWN` 만 적는다. 결과 모름의 상세를 받아 선언(`ConnectorUnknownErrors`)과 대조해 그 줄에 저장하게 바꾼다. `ConnectorActionResultSource` 가 오류 코드 줄 뒤에 그 값을 `ExternalData.wrap` 으로 감싸 넣는다 |

`result_text` 는 지금처럼 승인 줄 API 응답에도 나간다([ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) 가 받아들인 것). 그 사용자 자신의 주문에 토스가 준 글이라 빼지 않는다. 화면은 이 칸을 그리지 않는다.

`upstream` 의 형식은 양쪽이 같은 규칙으로 본다. 넘으면 그 칸만 버리고 오류 코드는 남긴다.

| 칸 | 규칙 |
| --- | --- |
| `code` | `^[a-z0-9][a-z0-9-]{0,63}$` |
| `message` | 제어 문자를 지운 500자까지의 글 |
| `data` | 공식 `error.data` 객체의 최상위 칸 8개까지. 값은 100자까지의 글, 숫자, boolean 만 옮긴다. 호가 단위처럼 토스가 고칠 값을 알려 주는 칸이 여기 온다 |

일반 주문은 어느 응답을 `FAILED` 나 `UNKNOWN` 으로 보는지 바꾸지 않는다(REQ7). 409 `already-processing` 과 생성의 409 는 지금처럼 `UNKNOWN` 이다. 송신 뒤 `FAILED` 로 남기는 판정(`financialFailure`)이 새 코드도 받게 고친다.
조건주문의 거절 목록은 1.2.31 기준으로 정정과 취소의 409 `already-processing`(spec DECISION30), 정정의 422 `modify-restricted` 를 더한다. 정정은 열지 않지만 목록은 operation 별 공식 코드를 그대로 둔다.

### 고액 동의

**거절 뒤 동의를 담은 새 카드로 받는다.**
에이전트는 처음에 동의 없이 준비한다(스킬 지시). 토스가 `confirm-high-value-required` 로 거절하면 그 이유가 위 경로로 전해지고, 사용자가 원하면 에이전트가 `confirmHighValueOrder: true` 를 넣어 다시 준비한다. 새 카드는 플러그인이 표시 블록에 넣은 경고 「1억원 이상 주문 동의를 함께 보내요」 를 보인다. 사용자가 그 카드를 승인해야만 참이 나간다(spec DECISION13). 모델이 처음부터 참을 넣는 것은 서버가 막지 않는다. 그때도 참은 동의 행이 보이는 카드를 승인해야만 나간다. 같은 의도의 거절 줄이 있을 때만 참을 받는 검사는 두지 않는다. 지키는 것이 카드의 동의 행과 같고, 줄 사이 조회를 더해야 한다.

| 자리 | 바뀌는 것 |
| --- | --- |
| 모델 입력 | 만들기만 `confirmHighValueOrder` 에 `true` 를 받는다. 취소는 지금처럼 받지 않는다 |
| 실행 원문 | 참이면 `confirmHighValueOrder: true` 를 남기고 본문에 참을 보낸다. 거짓이면 지금처럼 실행 원문에 없다. 본문은 일반 주문이 그 칸을 빼고(토스 기본값 거짓), 조건주문이 거짓을 적는다. 지금과 같다 |
| 표시 블록 | 실행 원문에 참이 있으면 플러그인이 `consent: confirmHighValueOrder` 를 단 동의 경고를 넣는다. 토스 manifest 는 `execution_guard.consent_args` 에 이 칸을 선언하고, 공통 검사가 참인데 그 경고가 없으면 준비를 거절한다. Control Plane 은 칸 이름을 선언에서만 읽는다. 보호 선언의 키 검사(Java `ConnectorExecutionGuard`, Python `_guard_manifest`)가 선택 키 `consent_args` 를 받게 넓힌다 |
| 의도 키 | 동의 칸을 넣지 않는다. 동의 없는 카드가 승인 대기인데 동의 카드를 또 만들면 같은 의도로 막힌다. 일반 주문 키는 문자열 칸만 받으므로 이 칸을 건너뛰게 고친다. 조건주문 키는 고정 경로라 이미 빠진다 |
| 검증 | TS schema, Python 두 검증기, Java 두 snapshot 이 실행 원문의 참을 받는다. 이 Java 쪽 고침은 아래 「옮기지 않는 토스 전용 코드」 가 옮기기 전까지 남는다 |
| 카드 | PR3b 가 일반 주문 준비(`prepare-trade.ts`)도 표시 블록을 내게 바꾸고 웹은 표시 블록이 있으면 그것을 그린다. 배포 전에 저장된 일반 주문 줄은 표시 블록이 없어 지금 카드(`FinancialSummaryView`)로 그린다. 조건주문은 PR4 가 같은 경고를 넣는다 |

카드에서 체크 칸으로 받는 방식은 버렸다. 승인 API 가 새 입력을 받아 서명한 실행 원문 밖의 값을 claim 까지 나르게 되고, claim 규약(`approval-claim-v2`)과 원문 해시를 바꿔야 한다.
거절 뒤 새 카드는 기존 승인 한 번과 같은 경로이고, 동의는 사용자가 승인한 저장 원문에 들어 있다.

### PR4 운영 개방

**준비 도구는 하나로 둔다.** 운영 `prepare_trade` 의 `tool` 이 `create_order`, `cancel_order`, `create_conditional_order`, `cancel_conditional_order` 를 받고, 인자 schema 는 네 모델 schema 의 합이다. 처리기는 `tool` 로 `prepareTrade` 나 `prepareConditionalTrade` 를 부른다.
테스트 entry 만 쓰던 `prepare_conditional_trade` 는 지운다. 조건 테스트 entry 와 Python 왕복 대역도 `prepare_trade` 를 쓰게 바꾼다. 테스트 entry 는 정정 도구도 등록해 계약 테스트를 이어 간다.
준비 도구를 둘로 두는 방식은 버렸다. 보호 선언의 모양(`prepare_tool` 하나)을 Java, Python 두 검증기와 준비 호출이 함께 바꿔야 하고, 옛 Control Plane 이 새 선언을 읽지 못하면 토스의 모든 주문이 닫힌다. 하나로 두면 선언의 모양이 그대로이고 어느 검증을 쓸지는 지금처럼 `kinds` 가 정한다.

| 자리 | 바뀌는 것 |
| --- | --- |
| `server.ts`, `trading-tools.ts`, `conditional-tools.ts` | 등록 함수 하나가 `prepare_trade` 와 네 실행 도구를 등록한다. 승인 권한(`takeApproval`)은 env 의 `FOS_APPROVAL_*` 를 꺼내며 지우므로 서버에서 한 번만 꺼내 다섯 도구가 같이 쓴다. 두 등록 함수가 각각 꺼내면 뒤에 등록한 쪽의 권한이 비어 claim 전에 거절된다. 운영은 정정 도구를 등록하지 않는다. `tool-registration.ts` 의 조건주문 대체 설명은 `assistant.json` 의 설명으로 옮긴다 |
| `assistant.json` | 두 실행 도구를 `FINANCIAL`, `always` 로 선언하고, `execution_guard.operations` 에 `CREATE`, `CANCEL`, `kinds` 에 `CONDITIONAL` 을 더한다. `prepare_trade` 설명을 조건주문까지 넓힌다. `errors` 는 PR3b 의 것을 쓴다 |
| `ConnectorFinancialIntake` | 고정 목록(`OPEN_OPERATIONS` 와 종류 `ORDER`, `CHECKOUT`)을 지우고, 준비 인자의 `tool` 이 그 플러그인의 `operations` 에 선언된 실행 도구면 넘긴다. 열 동작은 플러그인 선언이 정하고 Control Plane 은 종류 이름을 고르지 않는다 |
| 만료일 기본값 | 모델 schema 에서 만들기의 `expireDate` 를 선택으로 바꾼다. 없으면 준비가 이미 있는 상한 계산(KST 오늘부터 달력상 1년, 윤년은 말일)으로 넣는다. normalization 목록의 맨 끝에 `{field: expireDate, before: null, after}` 를 둔다. TS 준비, Python 조건 검증기, Java `ConnectorConditionalSnapshot` 세 곳이 바뀐다. 카드에는 표시 블록의 만료일 행과 바뀐 표기 행으로 보인다. 두 검증기는 만들기에서만 모델 입력의 `expireDate` 가 없을 수 있고, 그때 이 마지막 기록이 있고 실행 원문과 같아야 한다고 본다. TS 정규화 타입도 `before: null` 을 받게 넓힌다(spec DECISION32) |
| 조건주문 동의 | 위 「고액 동의」 를 조건주문 만들기에 적용한다. 공식 개요는 지정가 조건주문에서만 이 동의를 요구하지만 칸은 시장가도 받는다. 따로 막지 않는다 |
| 토스 스킬 | 조건주문 만들기와 취소, 수익률 기준 요청의 안내(spec DECISION2), 고치기는 취소 결과가 성공으로 온 뒤 새 만들기 카드(spec DECISION5), 만료일을 말하지 않으면 비워 두기, 거절 이유와 동의 흐름 |
| 문서 | 기능 파일, 플러그인 문서의 「정정과 조건주문은 하지 않는다」 와 「조건주문 조회」 의 지원하지 않음 문장, 의도 키 표기(`fos-conditional-intent-v2`, `connectorId`, spec DECISION26), 409 문장(spec DECISION30), 플러그인 README 와 루트 README 두 개 |

### 옮기지 않는 토스 전용 코드

Control Plane 에는 이미 토스 주문의 모양을 아는 코드가 있다. 이번 기능에서는 옮기지 않는다.

| 코드 | 하는 일 |
| --- | --- |
| `ConnectorOrderSnapshot`, `ConnectorConditionalSnapshot`, `ConnectorNormalization` | 준비 결과의 summary 와 실행 원문을 토스 칸까지 대조하고 의도 키를 만든다 |
| `FinancialActionSummary` 와 웹 `FinancialSummaryView` | 표시 블록이 없는 일반 주문 줄의 카드 |

옮기지 않는 까닭은 둘이다.

- 이 검증은 플러그인 결과를 Control Plane 이 한 번 더 보는 두 번째 검사이고, 의도 키는 같은 주문 차단의 원본이다. 옮기면 저장 snapshot 의 검증과 의도 키가 바뀌어, 배포 때 열린 금융 줄이 다시 검증을 지나지 못하거나 같은 주문 차단이 어긋날 수 있다. 그러면 토스 주문 전체가 닫히거나 두 번 나갈 길이 생긴다
- Java 쪽 토스 전용 코드만 650줄쯤이다. 옮기면 플러그인 쪽 계약, Python 검증기, 저장 검증 테스트를 함께 바꿔야 해서, 이 기능의 PR 에 넣으면 운영 코드 줄 상한에 닿거나 넘는다

그래서 이번 기능은 이 코드에 꼭 필요한 것만 더한다. `display` 키 하나, 실행 원문의 동의 참, 만료일 기본값의 정규화 기록이다.
나중에 따로 정리한다. 플러그인이 의도 키의 재료와 검증을 내고 Control Plane 은 공통 모양과 서명만 보는 계약으로 바꾸는 리팩터링이다. 그때 [ADR-20261010 / financial-execution-guard](../../../adr/ADR-20261010-financial-execution-guard.md) 의 두 번 검증을 다시 정하는 ADR 을 함께 쓴다. 표시 블록이 없는 옛 일반 주문 줄이 끝나면(승인 기한 24시간) `FinancialActionSummary` 와 `FinancialSummaryView` 는 그 정리 전에 먼저 지울 수 있다.

## 실패와 일관성

| 위험 | 처리 |
| --- | --- |
| PR3a, PR3b 배포 중 대기 중인 일반 주문 카드 | 상한 판정만 사라진다. 승인과 claim 은 그대로 key 파일과 계좌를 본다. 표시 블록이 없는 옛 줄은 지금 카드로 그린다 |
| PR3a 배포 때 남은 상한 변경 카드 | 마이그레이션 1번이 기한을 당겨 승인도 만료로 끝난다. 알림은 만료 작업이 닫는다 |
| PR3a 를 되돌릴 때 | 컬럼을 지웠으므로 옛 서버로 되돌리려면 옛 스키마도 되돌려야 한다. 구매 상한 제거([ADR-20261121 / purchase-approval](../../../adr/archive/ADR-20261121-purchase-approval.md))와 같은 비용이다 |
| 표시 블록과 동의 선언의 배포 순서 | 플러그인이 `display` 나 `consent_args` 를 내기 전에 Control Plane 과 대시보드 plugin 이 그 칸을 받아야 한다. 받기 전에 내면 토스 준비가 모두 거절되어 주문이 닫힌다. PR2 는 운영에 조건주문 준비가 없어 안전하다. PR3b 는 Control Plane 을 먼저 배포하고 플러그인을 올린다. 배포 전에 저장된 일반 주문 줄을 여는 테스트를 둔다 |
| 오류 선언의 새 칸 `upstream` | 옛 대시보드 plugin 은 모르는 칸이 있는 `errors` 항목을 거절해 토스 플러그인을 카탈로그에서 뺀다. 대시보드 plugin 과 플러그인은 지금처럼 한 배포로 올린다([ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) 의 같은 제약). 옛 Control Plane 은 `upstream` 을 읽지 않고 코드만 전한다 |
| 외부 글이 지시로 읽힘 | 토스의 설명은 결과 turn 입력에서 `<external-data>` 안에만 둔다. 길이와 칸 수를 묶는다. 카드와 알림에는 그리지 않는다 |
| 기본 만료일과 같은 의도 | 기본 만료일은 의도 키에 든다. KST 자정을 사이에 두고 같은 부탁을 두 번 하면 다른 의도가 되어 카드가 둘 생길 수 있다. 둘 다 승인하면 토스가 같은 그룹 조건주문(OCO, OTO)은 `duplicate-conditional-order` 로 거절한다. SINGLE 은 둘 다 걸릴 수 있고, 사용자가 두 카드를 각각 승인해야만 그렇게 된다 |
| PR4 의 manifest 변경 | 보호 선언의 해시가 바뀐다. 바인딩이 새 선언을 받기 전에는 준비가 거절된다. 연결 자동 반영([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md))이 맞추지 못하면 첫 실제 확인 전에 연결을 다시 동기화한다 |
| 조건주문 정정 | 서버에 도구가 없고, 준비 도구의 `tool` 목록에 없고, 운영 선언에 없다. 선언이 없으면 준비 가로채기와 승인, claim 의 선언 대조가 막는다. 셋 중 하나만 남아도 송신은 없다 |
| 같은 조건주문의 동시 요청 | 기존 같은 의도 차단(`ConnectorFinancialConflicts`)과 사용자 잠금이 그대로 막는다. 의도 키는 이미 조건주문 경로가 있다 |
| 결과 모름 | 지금처럼 다시 보내지 않고 ticket 도 다시 내지 않는다. 같은 의도의 새 준비를 막는다. 토스의 code 와 설명은 전한다(spec DECISION30) |

배포 순서는 PR 순서다. PR2 의 카드는 PR4 전에 운영에 있어야 개방 직후 승인 단추가 보인다. PR3a 와 PR3b 는 PR4 보다 먼저 머지해 조건주문이 금액 규칙 없이, 거절 이유와 동의 경로를 갖춘 채 열린다.

## 검증 전략

| PR | 경계 | 무엇으로 |
| --- | --- | --- |
| PR1 | 실제 DB producer 왕복(H2). 철회 경쟁은 `@MysqlCase` 로 MySQL 에서도 돈다 | 위 「PR1 미뤄 둔 확인」 의 세 관측 |
| PR2 | 플러그인 테스트로 실행 원문과 원주문마다 표시 블록의 행과 경고(만들기, 취소, 발동한 취소, 수익률 기준 원주문). Python 과 Spring 테스트로 표시 블록의 모양 검사와 저장 뒤 열기(공통 vector `test/resources/conditional-snapshot-v1.json` 에 `display` 를 더한다). 웹 단위 테스트와 브라우저 테스트로 표시 블록 카드와 열지 못한 줄 | REQ2, REQ3 의 행과 경고, 요약을 열지 못하면 승인 단추 없음, 「모두 승인」 제외, 상한 칸 없음 |
| PR3a, PR3b | 관문 단위 테스트, 일반 주문 producer 왕복, 승인 API, MCP 카탈로그, 마이그레이션(H2 와 `check-mysql-migration.ts`), 대화 purge, 웹 카드와 연결 화면, TS `trading.test.ts`, Python 대시보드 테스트 | 최대치가 0 이거나 비어도 주문이 지남, 시장가 수량과 미국 소수 수량 시장가 매도가 지남, 상한 도구가 카탈로그에 없음, 기한을 당긴 상한 변경 줄의 승인이 만료로 끝남, 공식 거절이 `FAILED` 와 `upstream` 을 남기고 결과 turn 입력에 감싼 글이 들어감, 동의 카드만 참을 보냄 |
| PR4 | 공개 정책 hook 부터 시작하는 왕복(운영 `assistant.json` 으로 만든 설치 원본), TS stdio 로 운영 서버의 도구 목록과 승인 env 를 넣은 운영 서버에서 일반 주문과 조건주문 실행 도구가 모두 claim 까지 가는지, Python 계약 검사(`test_connectors_contract.py`), 살펴보기 트리 거절, 같은 의도 거절 문구 | REQ4, REQ5, REQ6, REQ11 의 테스트 조건. 기존 회귀 `productionManifestDeclaresNoConditionalWrite` 는 개방을 지키는 테스트로 바꾼다 |

**토스 연결이 필요한 동작은 첫 실제 확인으로 본다(spec DECISION27).** 평가 전용 사용자에게는 토스 연결이 없다. PR3b 의 평가 문항은 가상의 일반 주문 거절을 설명하고, 동의 전에는 주문을 준비하거나 보내지 않는지 본다. 새 카드 생성과 승인 왕복은 통합 테스트와 PR4 배포 뒤 첫 실제 확인으로 본다. 조건주문 고치기 순서와 수익률 기준 안내도 연결을 거치는 경로는 PR4 첫 실제 확인으로 본다.

**PR4 첫 실제 확인.** spec DECISION27 이 첫 실제 확인으로 넘긴 대화 동작(REQ4 의 수익률 기준 안내, REQ6 의 고치기 순서)을 REQ12 의 절차 안에서 함께 본다. 대화 안에서만 끝나는 두 단계이고 실제 주문을 늘리지 않는다. 소유자가 건너뛰면 두 동작은 기능 완료 증거에 미검증으로 남긴다.

1. 조건주문을 만든 뒤 취소하기 전에 「감시가를 바꿔 줘」 라고 부탁한다. 에이전트가 취소 카드만 먼저 내는지 본다. 그 취소 카드를 승인하면 REQ12 의 취소 단계가 된다. 취소 결과 뒤 에이전트가 낸 새 만들기 카드는 거절한다(REQ6)
2. 「수익률 10% 에 팔아 줘」 처럼 수익률 기준을 부탁해 걸 수 없다는 안내와 가격 조건 제안을 본다. 제안 카드는 거절한다(REQ4)

승인 줄의 상태와 중복 전송이 없는지 보는 방법은 `fos-home-infra` 가 갖는다.

## PR 크기 어림

운영 코드 상한은 `scripts/pr/pr-size.mjs` 의 1500줄이다. 파일째 지운 운영 코드와 테스트, 문서는 상한에 들지 않는다. 토스 스킬 `SKILL.md` 는 운영 코드로 센다.

| PR | 운영 코드 어림 | 근거 |
| --- | --- | --- |
| PR1 | 0 | 테스트와 대역만. 결함을 찾아 고치면 그만큼 는다 |
| PR2 | 400~500 | 플러그인 표시 블록 만들기 150, Python 과 Java 의 공통 모양 검사 100, 서버 요약과 응답 칸 60, 웹 route 투영과 타입 60, 표시 블록 카드 100, `financialView` 20 |
| PR3a | 450~650 | 상한 제거(REQ9, REQ10). 부분 고침 400~550(파일째 지우는 약 1,500줄은 세지 않는다), 마이그레이션 20, 스킬 20 |
| PR3b | 700~900 | 일반 주문의 거절 이유 전달과 고액 동의(REQ7, REQ8 의 일반 주문). 오류 선언과 카탈로그 150, 금융 결과 모름 저장 80, 저장 형식과 결과 turn 입력 120, 동의의 TS, Python, Java 120, `consent_args` 선언과 공통 검사 60, 일반 주문 표시 블록 100, 스킬 20. 합 700~900 |
| PR4 | 350~500 | 준비 도구 합치기와 한 번만 꺼내는 승인 권한 90, 서버 등록 20, `assistant.json` 40, 금융 준비 20, 조건 거절 목록 20, 만료일 기본값과 검증기 80, 조건주문 동의 60, 스킬 60 |

## 문서와 ADR

ADR 은 그 결정을 지키는 코드와 한 PR 에 넣는다. 이 설계 PR 에서는 ADR 파일을 바꾸지 않는다. 지금 바꾸면 PR3a 가 머지되기 전까지 ADR 이 아직 있는 상한을 없다고 적게 된다.

| PR | ADR | 내용 |
| --- | --- | --- |
| PR2 | [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 의 개정 절 | 승인 카드가 보일 내용은 플러그인이 표시 블록으로 만들고, Control Plane 은 서비스를 모른 채 모양과 `ref` 행을 실행 원문에 대조하고 실행 scope 를 붙여 보인다. 「승인 카드는 저장한 summary 와 실행 scope 의 계좌를 보인다」 절의 뜻이 바뀌므로 그 절이 이 개정을 가리키게 한다 |
| PR3a | 새 `docs/adr/ADR-20261201-financial-no-limits.md`(domain-policy) | 주문 금액 상한 두 층을 없애고 금액의 동의는 카드와 토스의 고액 동의가 맡는다. PR3b 가 같은 ADR 에 고액 동의를 거절 뒤 새 카드로 받는 선택, `consent_args` 로 동의가 카드에 보이게 하는 검사, 버린 대안을 절로 더한다. [ADR-20261015 / financial-user-limits](../../../adr/archive/ADR-20261015-financial-user-limits.md) 전체를 대체해 `archive/` 로 옮긴다. [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 에서 상한을 여는 조건으로 둔 문장, 금액 주문을 USD 상한하고만 비교하는 결정 절, 가격 없는 주문을 닫는 규칙을 대체 부분으로 적는다. [ADR-20261121 / purchase-approval](../../../adr/archive/ADR-20261121-purchase-approval.md) 에서 금융 주문에 상한 ADR 을 적용한다는 문장을 새 ADR 로 가리킨다 |
| PR3b | 새 `docs/adr/ADR-20261201-connector-upstream-rejection.md`(architecture, areas security) | 승인한 실행이 외부 서비스에서 거절되면 선언한 플러그인만 그 code 와 설명을 외부 글로 감싸 에이전트에 전한다. [ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) 에서 실패 줄의 글을 `<external-data>` 로 넣지 않는다는 칸과, 세부 값에 짧은 글을 허용하는 대안의 기각을 대체 부분으로 적는다. ADR-092 표의 "`outcome_unknown` 은 복구 어휘와 세부를 쓸 수 없다" 행과 `ConnectorUnknownDetail` 머리 주석의 보장 문구도 대체 범위에 넣는다. 결과 모름 경로의 [ADR-20261013 / unknown-retry-key](../../../adr/ADR-20261013-unknown-retry-key.md) 에도 같은 칸과 `retry_key` 를 선택으로 바꾸는 것을 적는다 |
| PR4 | [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 의 개정 절 | 조건주문의 만들기와 취소를 같은 준비 도구로 연다. 열 동작은 플러그인 선언이 정하고 준비, 승인, claim 이 그 선언과 대조한다는 것으로 가로채기 조건을 바꾼다. 정정은 열지 않고 조건주문만 닫는 장치는 두지 않는다(spec DECISION22). 결과 절에서 정정과 조건주문 쓰기를 열지 않는다고 적은 문장이 이 개정 절을 가리키게 한다 |

문서별 변경은 아래 PR 에서 반영한다.

| PR | 문서 |
| --- | --- |
| PR3a | [플러그인 도구 정책](../connector-policy/flow.md) 의 `ConnectorFinancialGate` 문단과 보존 표, [토스증권 플러그인](../tossinvest-connector/README.md) 과 [흐름 문서](../tossinvest-connector/flow.md) 의 상한 행과 "주문 상한" 절, 첫 실제 호출 절차와 되돌리기의 상한 문장, [`mcp.md`](../../platform/mcp/README.md) 의 상한 도구 행, `backend/docs/data-schema.md` 의 상한 컬럼, fos-ctx README, 토스 스킬, 플러그인 README 의 상한 문장 |
| PR3b | 토스증권 플러그인 문서 「오류」 의 원문 문장과 새 코드, [`prd.md`](../../../prd.md) 의 고액 확인 문장, 토스 스킬의 거절 이유와 동의 흐름 |
| PR4 | 기능 파일 [`tossinvest-conditional-order.md`](README.md), 토스증권 플러그인 문서의 조건주문 문장과 의도 키 표기, `prd.md` 의 「조건주문 쓰기는 아직 열지 않았다」, 플러그인 README, 루트 `README.md` 와 `README.en.md` |

### 문서별 반영 범위

| 바꿀 곳 | 바꿀 내용 | 확정 근거 |
| --- | --- | --- |
| [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) | 「0 이 아닌 상한」 을 여는 조건에서 뺀다. 금액 주문을 환율로 바꾸지 않고 USD 상한하고만 비교하는 결정 절과, 그 절의 가격이 없는 주문을 닫는 규칙을 거둔다. 결과의 「정정과 조건주문 쓰기는 이 결정으로 열리지 않는다」 를 조건주문 만들기와 취소를 연다로 바꾼다 | 사용자 2026-12-01(DECISION4, DECISION10) |
| [ADR-20261015 / financial-user-limits](../../../adr/archive/ADR-20261015-financial-user-limits.md) | 전체를 대체한다. 상한 두 층과 상한 변경 카드, 상한 거절 이유를 거둔다 | 사용자 2026-12-01(DECISION10) |
| [ADR-20261121 / purchase-approval](../../../adr/archive/ADR-20261121-purchase-approval.md) | "금융 주문에는 financial-user-limits 를 적용한다" 를 지운다 | 사용자 2026-12-01(DECISION10) |
| [플러그인 도구 정책](../connector-policy/flow.md) 의 `ConnectorFinancialGate` 문단 | 한 건과 하루 상한, 시장가 수량 주문과 일반 정정의 금액 거절, 조건주문 금액 규칙(사용자 결정 2026-11-12)을 거둔다. key 파일과 허용 목록만 남는다. 금융 줄 본문을 하루 상한 때문에 늦게 지우던 보존 규칙도 기술 설계가 다시 정한다. "첫 개방은 `create_order` 와 `cancel_order` 뿐이다" 점검 줄을 고친다 | 사용자 2026-12-01(DECISION10, DECISION14) |
| [토스증권 플러그인](../tossinvest-connector/README.md) 과 [흐름 문서](../tossinvest-connector/flow.md) | 머리의 "정정과 조건주문은 하지 않는다", "매매 개방 조건" 표의 주문 상한 행, "주문 상한" 절 전체, "첫 실제 호출 절차" 의 상한 단계, "되돌리기" 의 상한 0, "조건주문 조회" 의 "생성, 수정, 취소는 지원하지 않는다" 를 고친다. "일회 실행과 HTTP 예산" 에서 409 처리 중을 `UNKNOWN` 으로 묶은 문장을, 조건주문 취소와 정정의 409 `already-processing` 은 `FAILED` 라고 고친다 | 사용자 2026-12-01(DECISION4, DECISION10), 작성자(DECISION30) |
| [`prd.md`](../../../prd.md) 의 「토스증권 REST 확장」 | 「고액 확인은 서버가 계산한 금액을 사용자가 명시적으로 확인할 때만 허용한다」 를 토스가 요구하는 동의를 사용자 확인으로 따른다는 뜻으로 고친다. 「조건주문 쓰기는 아직 열지 않았다」 를 고친다 | 사용자 2026-12-01(DECISION12) |
| [`mcp.md`](../../platform/mcp/flow.md) 의 `order_limit_read`, `order_limit_change` 행, `backend/docs/data-schema.md` 의 "주문 상한 컬럼" 과 상한 변경 컬럼, 토스 플러그인 스킬 `connectors/tossinvest/skills/tossinvest/SKILL.md` 의 "주문 상한" 절, `hermes/plugins/fos-ctx/README.md` 의 상한 도구 서술 | 기술 설계가 정한 지우는 범위대로 고친다 | 사용자 2026-12-01(DECISION10), 작성자(DECISION11) |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 상한 제거와 고액 동의(이 설계의 DECISION1, DECISION3, DECISION5) | domain-policy | PR3a 와 PR3b 의 `ADR-20261201-financial-no-limits` | `ConnectorFinancialGate`, [플러그인 도구 정책](../connector-policy/flow.md) |
| 외부 거절 이유 전달(이 설계의 DECISION2) | architecture | PR3b 의 `ADR-20261201-connector-upstream-rejection` | `ConnectorErrorDetail`, `ConnectorActionResultSource` |
| 조건주문 개방과 서비스 경계(이 설계의 DECISION4, DECISION12) | architecture | PR4 의 [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 개정 절 | `assistant.json` 의 `execution_guard`, `ConnectorFinancialIntake` |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 상한 제거 뒤 관문에 남길 것 | key 파일과 계좌 허용 목록. 금액, 수량, 하루 합계, 통화 검사와 정정 막기는 지운다. 열 동작은 플러그인 선언이 정하고 승인과 claim 의 선언 대조가 지킨다 | 작성자(위임) | spec DECISION10, DECISION14, 사용자 방향 2026-12-01(서비스 전용 판단은 플러그인에). 선언 대조는 이미 `ConnectorExecutionCurrent.validateLocked` 에 있다 |
| DECISION2 | 토스 거절 이유를 전하는 방법 | 새 오류 코드 `TOSSINVEST_ORDER_REJECTED` 와 선언한 `upstream` 칸. 인증과 권한 거절은 지금의 다시 연결 코드로 보낸다. 금융 결과 모름도 그 줄에 상세를 저장한다. 묶은 code, 500자 설명, 8칸 data 를 `<external-data>` 로 감싼다 | 작성자 | spec DECISION28, DECISION30. ADR-092 의 커넥터 선언 원칙을 지키고 외부 글은 정해진 칸과 길이로만 받는다 |
| DECISION3 | 고액 동의를 받는 길 | 거절 뒤 동의를 담은 새 카드. 동의는 저장 실행 원문에 들고, 카드의 동의 경고는 플러그인이 표시 블록에 넣는다. 의도 키에는 넣지 않는다 | 작성자(위임) | spec DECISION12, DECISION13, DECISION29. 카드 체크 칸은 승인 API 와 claim 규약, 원문 해시를 바꿔야 한다 |
| DECISION4 | 조건주문 준비 도구 | 운영 `prepare_trade` 하나가 네 실행 도구를 받는다. `prepare_conditional_trade` 는 지운다 | 작성자 | 보호 선언의 모양과 세 검증 자리를 그대로 두고, 검증 분기는 지금처럼 `kinds` 가 정한다. 둘로 두면 옛 Control Plane 이 새 선언을 읽지 못해 토스 주문 전체가 닫힐 수 있다 |
| DECISION5 | 상한 설정 키, 컬럼, 남은 카드 | 설정 다섯 키와 `app_user` 여섯 컬럼, `connector_action` 세 컬럼을 PR3a 에서 지운다. 남은 상한 변경 카드는 DML 이 기한을 당겨 만료로 끝낸다. 관리자 칸은 없다 | 작성자(위임) | spec DECISION11. 구매 상한 제거와 같은 방식이다. 효과 없는 컬럼을 남기면 문서와 스키마가 없는 기능을 설명한다 |
| DECISION6 | 금융 성공 본문의 보존 | 당일 성공 본문 보존을 지우고 다른 끝난 줄과 같이 대화 purge 때 지운다 | 작성자(위임) | 하루 합계만 그 본문을 읽었다. 스펙 DECISION10에서 상한을 없애기로 했다 |
| DECISION7 | 만료일 기본값을 넣는 곳 | 플러그인 준비가 KST 오늘부터 1년을 넣고 normalization 에 남긴다 | 작성자 | spec DECISION32. 모델이 날짜를 계산하면 윤년과 날짜 경계에서 틀릴 수 있고, 준비에는 이미 같은 상한 계산이 있다. 카드가 날짜를 보인다 |
| DECISION8 | 공식 명세 버전 | 조건주문 거절 목록만 1.2.31 로 맞춘다. fixture 와 REST 전수 검사는 1.2.24 로 둔다 | 작성자 | 1.2.31 이 더한 REST operation 둘은 이 기능 범위 밖이다. 거절 목록은 operation 별 코드라 fixture 없이도 테스트한다 |
| DECISION9 | 대화 품질 묶음 문항 | PR3b 는 모의 일반 주문 거절 설명과 동의 전 미실행을 평가한다. PR4 의 조건주문 안내는 첫 실제 확인에서 본다 | 작성자 | spec DECISION27. 평가 전용 사용자는 토스 연결을 거치는 경로를 실행할 수 없다 |
| DECISION10 | ADR 을 바꾸는 PR | 이 설계 PR 은 ADR 을 바꾸지 않는다. PR3a 와 PR3b 가 새 ADR 하나씩, PR4 가 [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 개정 절을 넣는다 | 작성자 | ADR 은 그 결정을 지키는 코드와 한 PR 에 둔다(`AGENTS.md` 「머지는 PR 로 한다」). 미리 바꾸면 ADR 이 지금 코드와 어긋난다(rule-53) |
| DECISION11 | 스펙 PR3 의 단위 | PR3a(상한 제거)와 PR3b(일반 주문의 거절 이유와 고액 동의)로 나눠 차례로 머지한다 | 작성자 | 합친 운영 코드 어림이 1,100~1,400줄로 상한(1,500)에 가깝다. 스펙의 PR3 범위와 PR 순서는 바뀌지 않고 둘 다 PR4 전에 머지한다(`AGENTS.md` 「머지는 PR 로 한다」 의 단계별 PR) |
| DECISION12 | 승인 카드에 보일 토스 내용을 만드는 곳 | 플러그인 준비가 표시 블록 `display`(제목, 행, 경고)를 summary 에 넣고, Control Plane 과 웹은 서비스를 모른 채 그린다. 공통 검사가 모양, `ref` 행과 실행 원문의 일치, `consent_args` 의 동의 경고를 본다. 조건주문(PR2)부터 쓰고 일반 주문은 PR3b 가 옮긴다 | 작성자 | 사용자 방향 2026-12-01. Control Plane 에 조건주문 전용 요약 DTO 와 웹 전용 카드를 두면 토스 칸 이름이 Control Plane 과 웹에 퍼진다. `ref` 대조가 지금 summary 검증이 잡던 표시 실수를 서비스를 모른 채 계속 잡는다 |
| DECISION13 | 이미 Control Plane 에 있는 토스 전용 검증 | 이번에 옮기지 않는다. 꼭 필요한 것(`display` 키, 동의 참, 만료일 기본값 기록)만 더하고 나중에 플러그인 계약으로 옮기는 리팩터링을 따로 한다 | 작성자 | 「옮기지 않는 토스 전용 코드」. 두 번째 검사와 의도 키를 바꾸면 배포 때 열린 금융 줄의 검증과 같은 주문 차단이 어긋날 수 있고, PR 줄 상한을 넘는다 |
