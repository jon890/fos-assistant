# 사이트마다 어디까지 해냈는지 기록하고 미리 알리기 설계

[스펙](spec.md)의 요구를 사용자 줄의 JSON 칸 하나와 지금 있는 도구 결과로 채운다. 새 테이블, 새 API, 새 화면은 없다. 서버는 이미 아는 사건으로 단계를 남기고 사실만 주며, 문장은 비서가 쓴다.

코드 근거는 2026-12-24 의 main(`4efe2a68f0`)이다. Java 경로는 `backend/core/src/main/java/com/bifos/assistant/` 아래다.

## 지금 흐름과 바꿀 흐름

### 지금 흐름

어느 사이트가 어디까지 됐는지 남기는 곳이 없다. `TASK_SITE_VISIT` 은 사이트를 열었다는 것만 알려 주고, 카드와 결제 묶음은 암호화돼 있어 사이트별로 모을 수 없다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask{"사이트를 말하며 사 달라고 한다"}:::human
  scope{"구매를 맡은 일인가"}:::llm
  work["하위 작업을 만들고 바로 시작한다"]:::cp
  told["맡겼다고 답한다"]:::hermes
  find["후보를 찾아 카드로 올린다"]:::hermes
  pick{"후보와 옵션을 고른다"}:::human
  read["주문서를 미리 열어 조건을 읽는다"]:::hermes
  press{"결제하기를 누르는가"}:::human
  submit["비서가 결제 단추를 누른다"]:::hermes
  history{"내역에서 그 결제를 찾았는가"}:::llm
  done["결제 완료를 알린다"]:::cp
  unknown["결과 모름을 알린다"]:::cp
  stop["결제하지 않는다"]:::web
  ask --> scope -- "{구매 범위}" --> work
  work --> told
  work --> find --> pick --> read --> press
  press -- 예 --> submit --> history
  press -- 아니오 --> stop
  history -- "{찾음}" --> done
  history -- "{없음, 애매함}" --> unknown
  classDef web fill:#dbeafe,stroke:#1d4ed8,color:#111
  classDef cp fill:#dcfce7,stroke:#15803d,color:#111
  classDef hermes fill:#fef3c7,stroke:#b45309,color:#111
  classDef llm fill:#ffedd5,stroke:#c2410c,color:#111
  classDef human fill:#f5f5f4,stroke:#44403c,color:#111
```

### 바꿀 흐름

점선 칸이 새로 만드는 것이다. 구매의 순서와 사람이 누르는 단추는 그대로다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask{"사 달라고 한다"}:::human
  scope{"구매를 맡은 일인가, 사용자가 말한 사이트는 어디인가"}:::llm
  first{"결제까지 맡겼고, 결제가 확인되지 않았고, 이 대화에서 아직 알리지 않은 사이트인가"}:::rule
  tell["맡겼다는 답에 한 문장으로 알린다"]:::future
  find["후보를 찾아 카드로 올린다"]:::hermes
  second{"결제까지 맡겼고, 후보의 사이트가 결제가 확인되지 않았고 아직 알리지 않은 곳인가"}:::rule
  tell2["카드 옆의 보고에 한 문장으로 알린다"]:::future
  pick{"후보와 옵션을 고른다"}:::human
  r1["기록: 상품 선택"]:::future
  read{"조건을 어디서 읽었는가"}:::llm
  r2["기록: 주문서. 결제할 수 있는 카드면 결제 카드"]:::future
  press{"결제하기를 누르는가"}:::human
  submit["비서가 결제 단추를 누른다"]:::hermes
  history{"내역에서 그 결제를 찾았는가"}:::llm
  r3["기록: 실제 결제. 다음부터 안내하지 않는다"]:::future
  unknown["결과 모름을 알린다. 기록은 그대로다"]:::cp
  stop["결제하지 않는다. 기록은 남는다"]:::web
  ask --> scope -- "{구매 범위, 말한 사이트}" --> first
  first -- "예: {사이트, 가장 멀리 간 단계}" --> tell --> find
  first -- 아니오 --> find
  find --> second
  second -- "예: {사이트, 가장 멀리 간 단계}" --> tell2 --> pick
  second -- 아니오 --> pick
  pick --> r1 --> read
  read -- "{조건, 주문서를 열었음}" --> r2 --> press
  read -- "{조건, 상품 화면에서만 읽음}" --> press
  press -- 예 --> submit --> history
  press -- 아니오 --> stop
  history -- "{찾음}" --> r3
  history -- "{없음, 애매함}" --> unknown
  classDef web fill:#dbeafe,stroke:#1d4ed8,color:#111
  classDef cp fill:#dcfce7,stroke:#15803d,color:#111
  classDef hermes fill:#fef3c7,stroke:#b45309,color:#111
  classDef rule fill:#e0e7ff,stroke:#4338ca,color:#111
  classDef llm fill:#ffedd5,stroke:#c2410c,color:#111
  classDef human fill:#f5f5f4,stroke:#44403c,color:#111
  classDef future fill:#ffffff,stroke:#6b7280,color:#111,stroke-dasharray:4 4
```

로그인은 어느 칸에서든 필요할 때 끼어든다. 맡은 구매 안에서 마치면 로그인 단계를 남기고 멈춘 칸으로 돌아온다. 사이트가 막으면 그 자리에서 끝나고 그때까지의 단계만 남는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | [단계를 남기는 자리](#단계를-남기는-자리)의 사건에서 `PurchaseReach` 를 부른다. 주문서를 열었는지는 비서가 조건 보고에 적는다 |
| REQ2 | 사용자 줄의 `purchase_reach` 칸에 등록 도메인마다 단계와 시각만 둔다. 칸을 읽지 못하면 기록을 건너뛴다 |
| REQ3 | 맡기기 도구와 후보 도구의 결과에 `purchase_reach` 항목을 넣는다. 비서가 답이나 보고에 한 문장으로 쓴다 |
| REQ4 | 사실을 줄 때 실행 출처 줄 `PURCHASE_REACH_NOTICE` 를 남기고, 같은 대화에 그 사이트의 줄이 있으면 주지 않는다. 실제 결제에 이른 사이트에도 주지 않는다 |
| REQ5 | 요청자의 `group_id` 로 같은 그룹의 칸을 읽어 서버가 가장 멀리 간 단계 하나로 줄인 뒤 준다 |
| REQ6 | 기록이 없으면 단계 없이 사이트만 주고, 지시문이 말할 수 있는 것과 없는 것을 정한다 |
| REQ7 | [스펙의 사이트 확인](spec.md#사이트-확인)을 PR 1부터 3까지 배포한 뒤 그 비서의 대화에서 돈다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `user` | `purchase_reach` 칸과 단계의 순서를 소유한다. 단계 올리기와 그룹에서 가장 멀리 간 단계 읽기 두 가지만 연다(`PurchaseReach`) |
| `connector.offer` | 상품 선택, 주문서, 결제 카드를 남긴다. 후보 카드에서 사이트를 정한다(`LastChoiceOffers`) |
| `connector.payment` | 결제 묶음이 내역 확인으로 닫힐 때 `LastChoiceOffers` 에 알린다(`PaymentFlows.close`) |
| `connector.handoff`, `connector.action` | 구매 하위 작업의 로그인이 끝나면 남긴다 |
| `mcp` | 안내할 사실을 골라 도구 결과에 넣는다(`McpPlanTools`, `McpWorkTools`, 후보 도구) |
| 비서 | 사용자가 말한 사이트를 알아듣고, 주문서를 열었는지 보고하고, 안내 문장을 쓴다 |

서버에 사이트 목록이나 사이트별 분기를 두지 않는다. 사이트는 [`LoginSites`](../../../../backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java)의 등록 도메인으로 정한다. 같은 등록 도메인을 쓰는 여러 판매처는 한 사이트로 본다.

## 인터페이스와 데이터

### 저장

`app_user` 에 `purchase_reach` TEXT NULL 칸 하나를 더한다. 비면 기록이 없다.

```json
{ "example.com": { "stage": "ORDER_SHEET", "at": "2027-01-02T03:04:05Z" } }
```

- `stage` 는 `LOGIN`, `ITEM`, `ORDER_SHEET`, `PAY_CARD`, `PAID` 이고 적은 순서가 곧 앞뒤다. 지금보다 뒤 단계일 때만 단계와 시각을 함께 바꾼다.
- 쓰는 법은 [`SiteNotices`](../../../../backend/core/src/main/java/com/bifos/assistant/user/application/SiteNotices.java)와 같다. 부르는 쪽 트랜잭션에서 사용자 줄을 잠그고 다시 읽은 뒤 고친다. `AppUser` 의 넣기와 고치기에서는 뺀다.
- 사용자마다 사이트 몇십 개뿐이고 사용자와 수명이 같아 [테이블을 늘리지 않는다](../../../../backend/docs/data-schema.md#테이블을-추가하는-기준). 사용자 정리가 줄과 함께 지운다.
- `site_notices` 에 섞지 않는다. 그 칸은 운영 조회 계정이 읽을 수 있지만, 이 칸은 그 사이트에서 결제했다는 사실을 담는다. 암호화하지 않는 대신 운영 조회 계정에서 뺀다. 그룹의 단계를 읽을 때마다 다른 사용자의 키를 여는 구조를 만들지 않으려는 것이다. `backend/docs/data-schema.md` 의 "본문 칸과 운영 조회" 표에 같은 PR 에서 적고, 권한은 운영 저장소가 바꾼다.

### 단계를 남기는 자리

| 단계 | 사건 | 사이트 |
| --- | --- | --- |
| 로그인 | 구매 하위 작업의 로그인 넘기기가 `DONE` 으로 닫히거나 저장한 로그인으로 다시 로그인이 끝난다 | 로그인 카드의 사이트. 간편 로그인이면 제공자가 아니라 원래 사이트다 |
| 상품 선택 | `LastChoiceOffers.preview` 가 사람의 선택을 저장한다 | 고른 후보의 `url` |
| 주문서 | `LastChoiceOffers.conditions` 가 `orderSheet` 가 참인 보고를 저장한다. 값이 모자라 `ready` 가 거짓이어도 남긴다 | 고른 후보의 `url` |
| 결제 카드 | 위 보고에서 `orderSheet` 가 참이고, 구매 범위가 `BUY` 이고, 저장한 카드가 `LastChoice.selectable` 이다 | 고른 후보의 `url` |
| 실제 결제 | 마지막 선택으로 낸 결제 묶음(`LAST_CHOICE`)이 `DONE` 이나 `PAYMENT_CONFIRMED` 로 닫힌다. 이 종류는 내역에서 찾았을 때만 그렇게 닫힌다 | 마지막 시도의 후보 `url` |

- 구매 하위 작업은 `purchase_scope` 가 `PREPARE` 나 `BUY` 인 것이다. 로그인을 여기로 좁히는 까닭은 구매와 무관한 사이트의 로그인이 그룹의 안내에 드러나지 않게 하려는 것이다.
- 조건 보고 도구에 참과 거짓을 받는 `orderSheet` 칸을 더한다. 상품 화면만 읽어도 조건 보고가 끝날 수 있어 서버가 사건만으로 구별하지 못한다. 화면을 읽은 비서가 판단하고, 서버는 주소나 제목으로 다시 판단하지 않는다.
- 결제를 냈지만 확인하지 못한 결과 모름, 할 일로 내린 결제, 사람이 할 일을 끝냄으로 바꾼 것은 실제 결제가 아니다.
- [비서가 이어서 하는 로그인](../../browser/assistant-login/design.md)이 로그인 경로를 바꾼다. 나중에 머지하는 쪽이 로그인을 남기는 호출을 새 끝 지점으로 옮긴다.

### 안내할 사실

`agent_delegate_steps` 의 단계에 선택 칸 `purchase_sites`(최대 5개)를 더한다. 사용자가 사이트를 말했을 때만 비서가 그 도메인을 적는다. 도메인으로 읽을 수 없는 값은 버리고 맡기기는 그대로 한다.

| 주는 곳 | 보는 사이트 | 문장이 보이는 곳 |
| --- | --- | --- |
| 맡기기 도구의 결과 | `BUY` 단계의 `purchase_sites` | 맡겼다는 비서의 답 |
| `purchase_candidates` 의 결과 | 구매 범위가 `BUY` 인 하위 작업이 올린 후보의 사이트 | 하위 작업의 `agent_report`. 작업 카드에서 고를 카드와 함께 보인다 |

둘 다 같은 모양이다.

```json
{ "purchase_reach": { "sites": [{ "site": "example.com", "reached": "주문서" }], "instruction": "..." } }
```

- 기록이 없는 사이트에는 `reached` 가 없다. 사람, 시각, 기록한 사람 수는 어느 경우에도 넣지 않는다.
- 지시문은 자원 파일 하나(`backend/core/src/main/resources/mcp/purchase-reach.json`)에 둔다. 한 문장으로 알리고 계속 진행한다, 묻거나 멈추지 않는다, 사이트가 여럿이면 한 문장으로 합친다, "처음" 이라거나 누가 했다고 말하지 않는다는 내용이다.
- 이미 알린 사이트는 `execution_context_source` 의 `PURCHASE_REACH_NOTICE` 줄로 안다. `source_ref` 에는 등록 도메인만 적는다. 메인 실행과 하위 작업 실행이 같은 대화에 속하므로, 맡길 때 알렸으면 후보를 올릴 때 다시 주지 않는다.
- 문장이 비서의 말이라 `BrowserSiteTerms` 처럼 답에서 같은 글을 찾는 방법은 쓰지 못한다.
- 평가 전용 사용자는 자기 기록만 읽고, 다른 사용자가 읽을 때는 평가 전용 사용자의 기록을 뺀다. 합성 화면의 구매가 실제 안내에 섞이지 않게 한다.

## 실패와 일관성

| 상황 | 동작 |
| --- | --- |
| 칸의 JSON 을 읽지 못한다 | 경고 로그만 남기고 쓰지 않는다. 안내에서는 그 사용자의 기록이 없는 것으로 본다. 구매와 결제 묶음은 그대로 저장된다 |
| 후보 주소에서 등록 도메인을 정하지 못한다 | 기록도 안내도 하지 않는다 |
| 같은 사건이 다시 오거나 앞 단계가 늦게 온다 | 단계가 올라가지 않으므로 바뀌는 것이 없다 |
| 두 구매가 동시에 단계를 올린다 | 사용자 줄 잠금으로 차례대로 쓴다. 구매와 결제 경로는 이미 이 줄을 먼저 잠그므로 잠금 순서가 늘지 않는다 |
| 안내할 사실을 정하지 못한다 | 빼고 맡기기와 후보 카드를 그대로 진행한다 |
| 사실을 줬는데 비서가 말하지 않는다 | 그 대화에서는 다시 주지 않는다. 서버가 답을 검사해 문장을 붙이지 않고, 반복 검증에서 빠지면 지시문을 고친다 |
| 사용자를 지운다 | 그 사용자의 기록이 함께 사라져 그룹의 단계가 내려갈 수 있다. 다시 확인될 때까지 안내가 나온다 |

옛 구매를 옮기는 마이그레이션, 예전 방식의 결제 묶음(`AUTH`, `ORDER_SHEET`)을 기록하는 길, 켜고 끄는 설정은 두지 않는다(스펙 DECISION8).

## 하위 작업이 계획을 다시 세우는 문제

구매 하위 작업이 사이트를 열지 않고 `agent_delegate_steps` 를 다시 부른 일이 두 번 기록됐다([이슈 2084](https://github.com/jon890/fos-assistant/issues/2084)). `WorkDelegations` 가 `NOT_ALLOWED` 로 거절하지만, 거절 글은 "agent_delegate 로 하나씩 맡긴다" 고 안내해 맡은 일을 직접 하라는 말이 없다.

하위 작업이 읽는 브라우저 도구 글(`browser-tools.json`)에도 새 구매는 `agent_delegate_steps` 로 맡기라는 안내가 있다. 이것이 원인이라는 것은 추정이다. PR 3은 먼저 실패를 재현해 어느 글을 따랐는지 확인한다. 그다음 하위 작업에는 "이 일은 이미 맡겨졌다. 직접 사이트를 열어 이어 간다" 는 뜻만 가게 고친다.

## 검증 전략

| 요구 | 자동 테스트 | 로컬 실제 검증(LLM 판단 칸은 3번 이상, 모두 통과) |
| --- | --- | --- |
| REQ1, REQ2 | 사건마다 남는 단계, 내려가지 않음, 상품 화면만 읽은 보고, 결과 모름, 구매 밖 로그인, 깨진 칸에서도 저장되는 결제 | 주문서를 연 경우와 상품 화면만 읽은 경우에 비서가 `orderSheet` 를 맞게 보고하는지 |
| REQ3, REQ6 | 맡기기와 후보 결과에 든 항목, 조회와 비교, 주문서까지만 맡긴 구매에는 없음 | 사이트를 말한 구매와 말하지 않은 구매에서 "결제하기" 전에 한 문장이 보이고 일이 멈추지 않는지. 기록이 없는 사이트를 "처음" 이라고 하지 않는지 |
| REQ4 | 같은 대화의 두 번째, 메인과 하위 작업 사이의 중복, 새 대화, 실제 결제 뒤 | 같은 대화에서 다시 맡겨도 되풀이하지 않는지 |
| REQ5 | 같은 그룹의 가장 먼 단계, 다른 그룹, 평가 전용 사용자, 결과에 사람과 시각이 없음 | 비서가 다른 사람이 했다고 말하지 않는지 |
| REQ7 | 해당 없음 | 스펙의 순서대로 사이트마다 한 번. 반복 횟수를 채우려고 실제 사이트를 다시 열지 않는다 |

- 실제 결제 단계는 결제를 내지 않고는 실제 사이트에서 확인할 수 없다. 격리한 합성 화면의 모의 결제로 확인하고 그 까닭을 PR 본문에 적는다.
- 칸을 더하는 마이그레이션과 그룹을 읽는 쿼리는 실제 MySQL 검사로도 돌린다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 저장 자리 | `app_user.purchase_reach` JSON 칸 | 작성자 | 실행 사건은 대화를 정리하면 내용이 비고, 새 테이블은 필요한 값에 비해 크다 |
| DECISION2 | 상품 선택의 기준 | 후보 카드를 올린 때가 아니라 사람이 고른 때 | 작성자 | 카드에는 여러 사이트가 섞인다. 고른 뒤에야 어느 사이트의 상품인지 하나로 정해진다 |
| DECISION3 | 결제 카드의 기준 | 주문서에서 읽은 조건으로 결제할 수 있는 카드가 뜬 때 | 작성자 | 결제 직전에 멈추는 확인으로 채울 수 있다. 결제 제출을 기준으로 하면 실제로 사야만 채워진다 |
| DECISION4 | 로그인을 남기는 범위 | 구매 하위 작업의 로그인만 | 작성자 | 그룹이 함께 쓰는 기록에 구매와 무관한 사이트가 드러나지 않게 한다 |
| DECISION5 | 사이트를 말하지 않은 구매의 안내 | 후보 카드와 함께 알린다 | 작성자 | 맡길 때는 사이트를 알 수 없다. 결제하기 전이므로 미리 알리는 뜻을 지킨다 |
| DECISION6 | 안내의 전달 | 있는 도구 결과와 하위 작업 보고를 쓴다 | 작성자 | 서버가 대화에 글을 넣는 새 길이 필요 없다. 문장은 비서가 상황에 맞게 쓴다 |

ADR 은 쓰지 않는다. 칸 하나와 도구의 선택 칸이라 되돌리기 쉽다.

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 구매 단계 기록 | REQ1, REQ2 | - |
| 2 | 결제가 확인되지 않은 사이트의 안내 | REQ3, REQ4, REQ5, REQ6 | 1 |
| 3 | 하위 작업이 계획을 다시 세우는 문제 고치기 | REQ7 | - |

- 모두 backend PR 이다. PR 2와 3은 모델 지시문을 바꾸므로 `검사:전체` 라벨을 붙인다.
- 세 사이트의 작업 지식 고치기와 다섯 사이트의 확인은 PR 이 아니다. 작업 지식은 29CM 확인 전에 끝낸다. 애플 확인은 PR 3 뒤에 한다.
