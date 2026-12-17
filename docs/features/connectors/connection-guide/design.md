# 연결마다 할 수 있는 일과 안전 장치 설명 기술 설계

네이버 블로그 플러그인은 제거했다. 여러 사이트 안내의 예시에 나오는 네이버 블로그는 당시 구성이다.

스펙은 [spec.md](spec.md)(사용자 확인 2026-12-14)다. 이 문서는 작업 지식에서 요약 절과 약관 절을 읽는 자리, 저장한 로그인 목록 응답에 설명과 안전 줄을 주는 계약, 연결 종류마다 보일 공통 줄의 문장과 근거, 기본 작업 지식 네 곳의 요약 원고를 준비하는 방법, 로컬 실제 검증 칸을 갖는다.
코드 근거는 이 설계를 쓸 때의 main(`01da8bb097`)이다. 계획 단계는 그때의 최신 main 으로 클래스와 호출 자리를 다시 맞춘다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 플러그인 연결 상세의 컴포넌트와 응답을 고치지 않는다. 설명은 저장한 로그인 목록 응답에만 더한다. 웹 PR 의 브라우저 테스트가 토스증권 연결 상세의 지금 글과 배지를 그대로 확인한다 |
| REQ2 | 저장한 로그인 목록의 줄마다 `guide.abilities` 를 준다. 로그인 줄은 아래 "사이트와 작업 지식의 대응" 으로 찾은 공용 작업 지식마다 `summary` 절을 이름과 함께 주고, 찾은 것이 없거나 모두 `summary` 절이 없으면 공통 글 하나를 준다. 간편인증 줄은 작업 지식을 찾지 않고 그 종류의 공통 글을 준다. 간편 로그인 계정 줄은 DECISION4 를 따라 맞는 작업 지식의 요약과 계정 글을 함께 준다 |
| REQ3 | `guide.safety` 는 서버가 줄의 종류와 저장값 유무로 고른 고정 줄이다. 줄마다 아래 "공통 줄" 표의 근거를 코드와 대조했다. 단위 테스트가 종류마다 합성 줄을 만들어 줄 목록이 표와 같은지 본다 |
| REQ5 | 목록을 줄 때마다 `ServicePlaybooks` 로 DB 의 공용 파일을 읽고 캐시를 두지 않는다. 지금 화면(`connector-catalog.tsx`)은 목록을 처음 열 때 한 번만 받으므로, PR2 는 줄을 펼칠 때마다 목록을 다시 받아 그 줄의 `guide` 를 바꾼다. 그래서 관리자가 고친 뒤 같은 화면에서 다시 펼쳐도 고친 글이 보인다 |
| REQ6 | 작업 지식 읽기를 줄 하나가 아니라 목록 전체에서 한 번 하고, 예외가 나면 경고 로그를 남기고 모든 로그인 줄을 공통 글로 채운다. 목록, 스위치, 끊기의 응답은 그대로 200 이다 |
| REQ7 | 원고는 저장소 밖에 준비하고 코디네이터가 승인받아 관리자 기능으로 넣는다(아래 "요약 원고 준비"). 넣은 뒤에는 REQ2 의 길로 사이트 요약이 보인다 |
| REQ8 | 찾은 공용 작업 지식에 `terms` 절이 있으면 그 첫 줄을 `guide.notices` 에 준다. 지금 대화의 약관 안내(`ServicePlaybooks.termsForHost`, `SiteNotices`)는 고치지 않는다 |
| REQ10 | 대화의 연결 카드 응답과 화면은 고치지 않는다. 개인 요령은 `ServicePlaybooks` 가 읽는 공용 파일(`publicFiles`)에 없으므로 읽히지 않는다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `browser.loginguide` | 목록 응답에 `guide` 를 붙인다. 줄의 종류를 정하고 공통 글과 안전 줄을 고른다. 작업 지식과 구매 전환 값은 포트로만 묻는다 |
| `browser.login` | 목록과 응답 레코드(`SavedLoginList` 의 `Guide`), 안전 줄 종류(`SavedLoginSafety`)를 갖는다 |
| `memory.taskknowledge` | 작업 지식 포트의 구현. 등록 도메인 목록을 받아 그 도메인의 공용 작업 지식마다 이름, `summary` 절 본문, `terms` 절 첫 줄을 돌려준다 |
| `connector.offer` | 구매 전환 값 포트의 구현(`PurchaseIntakeMode`) |
| `web` | 저장한 로그인 펼침에 세 절을 그린다. 문장을 만들지 않고 받은 글을 그린다 |

`memory.taskknowledge` 는 이미 `browser.login.domain.LoginSites` 를 쓴다. 그래서 `browser` 가 `memory.taskknowledge` 를 직접 부르면 서로 기대는 꼴이 된다. [로그인 유지 설계](../../browser/login-keep/design.md)처럼 `browser` 쪽에 포트를 두고 바깥 모듈이 구현한다.
서비스와 포트는 `browser.login.application` 이 아니라 하위 패키지 `browser.loginguide.application` 과 그 `port` 에 둔다. `browser.login.application` 바로 아래 클래스가 이미 상한(30개, `PackageLayoutRules.APPLICATION_SIZE_LIMIT`)이기 때문이다(2026-12-15 구현).

**사이트별 코드는 없다.** 사이트 글은 작업 지식의 `summary` 와 `terms` 절이 갖고, 사이트와 작업 지식은 작업 지식 앞머리의 `domains` 로만 맞춘다. 코드가 갖는 문장은 연결 종류마다의 공통 글과 안전 줄뿐이고, 사이트 이름 조건이나 도메인 목록은 두지 않는다([`docs/code-architecture.md`](../../../code-architecture.md) 의 "모델 판단을 구조로 정하는 범위").

## 인터페이스와 데이터

### 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  A[사람이 연결 화면에서 저장한 로그인을 펼침]:::human --> B[web: 목록 GET]:::web
  B -->|"GET /api/v1/browser/saved-logins"| C[Control Plane: 줄 목록]:::cp
  C --> D{줄의 종류}:::rule
  D -->|"kind = SIMPLE_AUTH"| E[간편인증 공통 글과 안전 줄]:::cp
  D -->|"kind = LOGIN"| F[작업 지식 포트: 등록 도메인 목록]:::cp
  F -->|"읽기 실패"| G[공통 글, 알아 둘 점 없음]:::cp
  F -->|"[{이름, summary?, terms?}]"| H{요약 절이 있는 작업 지식이 있는가}:::rule
  H -->|"있음"| I[작업 지식마다 이름과 요약]:::cp
  H -->|"없음"| G2[사이트 공통 글]:::cp
  I --> J{다른 줄이 이 사이트를 간편 로그인 제공자로 쓰는가}:::rule
  G2 --> J
  G --> J
  J -->|"예"| K[계정 글과 줄 더하기. 요약이 없으면 사이트 공통 글을 뺀다]:::cp
  J -->|"아니오"| L[로그인 안전 줄]:::cp
  K --> L
  E --> M["응답 줄마다 guide {abilities, notices, safety}"]:::cp
  L --> M
  M --> N[web: 세 절 그리기]:::web
  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

이 흐름에 LLM 판단 칸은 없다. 설명은 서버 규칙과 관리자가 쓴 작업 지식만으로 정해진다. 요약 원고를 쓰는 일은 실행 중 판단이 아니라 PR 작업자가 저장소 밖에서 하는 일이다.

### 작업 지식의 요약 절

- 절 key 는 `summary`, 제목은 `할 수 있는 일` 이고 `PLAYBOOK.md` 의 첫 절로 둔다. `PlaybookFormat` 에 `TERMS` 와 나란히 `SUMMARY` 상수를 둔다. 형식 검사(`PlaybookFormat.parse`)는 지금 그대로 이 절을 받는다. 지금 공용 파일과 배포한 초기 파일에 `{#summary}` 절은 없다
- 본문은 사용자에게 보이는 해요체 Markdown 이다. 한두 문장이나 짧은 목록 하나로 쓴다
- 비서가 읽는 작업 지식에서는 `summary` 절을 뺀다. `McpTaskKnowledgeRead` 는 `PlaybookRoutes.select` 나 `PlaybookRoutes.ordinary` 를 거쳐 절을 고른다. 브라우저 절이 있는 사이트의 `ordinary` 와 `select(..., true)` 는 이미 `browser-` 절(과 `terms`)만 남겨 `summary` 가 빠진다. 고칠 곳은 브라우저 절이 없는 사이트를 그대로 돌려주는 `ordinary` 와 `select(..., false)` 둘이다. 비서에게 가는 글이 바뀌지 않게 하려는 것이다. 계획 단계에서 다른 읽기 길(평가, 구매 기록 판정)이 같은 절 목록을 쓰는지 확인한다

### 사이트와 작업 지식의 대응

저장한 로그인 줄의 `site` 는 등록 도메인이다(`browser_saved_login.site`). 공용 작업 지식 가운데 브라우저 공통(`browser`)이 아니고, 앞머리 `domains` 의 어느 호스트든 `LoginSites.site(host)` 가 그 줄의 `site` 와 같은 것을 모두 고른다. 차례는 사이트 key 차례다.

- `coupang.com` 줄은 `domains: [coupang.com]` 인 `coupang` 하나다
- `naver.com` 줄은 `naver-shopping`(`shopping.naver.com` 등)과 `naver-blog`(`blog.naver.com`) 둘이다. 그래서 스펙 REQ2 대로 작업 지식마다 이름과 요약을 보인다
- 지금 대화의 약관 안내가 쓰는 `PlaybookFormat.siteKey` 는 호스트 하나에 가장 긴 도메인 하나를 고른다. 연결 화면은 호스트가 아니라 등록 도메인 하나에 여러 작업 지식이 붙으므로 이 함수를 쓰지 않는다

### 포트

```java
// browser.loginguide.application.port
public interface SiteGuides {
    /** 등록 도메인마다 그 도메인의 공용 작업 지식 안내다. 없는 도메인은 빈 목록이다. 읽지 못하면 예외를 던진다. */
    Map<String, List<SiteGuide>> forSites(Set<String> sites);
}

// browser.loginguide.domain. name 은 작업 지식 제목, summary 와 notice 는 없으면 null 이다.
public record SiteGuide(String name, String summary, String notice) {}
```

구현은 `memory.taskknowledge.application` 에 두고 `ServicePlaybooks.all()` 을 한 번 불러 위 대응으로 나눈다. 구현은 `ServicePlaybooks.allTerms` 처럼 `Propagation.NOT_SUPPORTED` 로 둔다. 부른 쪽이 트랜잭션 안에 있어도 읽기 예외가 그 트랜잭션을 rollback-only 로 만들어 500 이 되지 않게 하려는 것이다.
`guide` 는 `SavedLoginController.listOf` 가 `SavedLogins.list` 와 `SavedIdentities.listed` 로 로그인 줄과 간편인증 줄을 합친 뒤에 붙인다. 붙이는 서비스는 `browser.loginguide.application.SavedLoginGuides` 다. 간편 로그인 계정 역할은 합친 목록의 로그인 방식으로 정하고, 저장값 유무는 그 사용자의 `browser_saved_login` 줄로 본다. `notice` 는 지금 `ServicePlaybooks.terms` 와 같이 `terms` 절의 비어 있지 않은 첫 줄이다. 그 부분은 함께 쓰는 함수로 빼서 두 길이 같은 글을 쓴다.
`summary` 는 절 본문 그대로다. 1000자를 넘으면 넘는 첫 줄부터 자르고 경고 로그를 남긴다. 첫 줄부터 1000자를 넘어 남는 글이 없으면 요약이 없는 것으로 본다. 관리자 저장을 거절하지 않는 것은 지금 저장 규칙을 바꾸지 않으려는 것이다.

### 계약

[`contracts/control-plane/browser.yaml`](../../../../contracts/control-plane/browser.yaml) 의 저장한 로그인 줄(`common.yaml#/components/schemas/Item`)에 필수 칸 `guide` 를 더한다. 경로와 요청은 바뀌지 않는다. `GET` 과 `PATCH`, `DELETE /api/v1/browser/saved-logins/{site}` 가 모두 같은 목록을 돌려주므로 셋 다 이 칸을 준다. `deleted` 줄에는 더하지 않는다. 지운 줄은 기록을 보이는 자리라 설명이 필요 없다.
계약을 먼저 고치고 `contracts/changes/<이름>.minor.md` 조각을 더한다([`contracts/README.md`](../../../../contracts/README.md) 의 "API 를 바꾸는 순서").

```yaml
SavedLoginGuide:
  type: object
  required: [abilities, notices, safety]
  properties:
    abilities:
      type: array
      items: { $ref: '#/components/schemas/SavedLoginAbility' }
    notices:
      type: array
      description: 작업 지식 terms 절의 첫 줄. 없으면 빈 목록이다.
      items: { type: string }
    safety:
      type: array
      items: { $ref: '#/components/schemas/SavedLoginSafetyLine' }
SavedLoginAbility:
  type: object
  required: [name, text]
  properties:
    name:
      type: string
      nullable: true
      description: 작업 지식 이름. 공통 글이면 null 이다.
    text:
      type: string
      description: name 이 있으면 관리자가 쓴 Markdown, 없으면 서버의 공통 글이다.
SavedLoginSafetyLine:
  type: object
  required: [id, text]
  properties:
    id: { $ref: '#/components/schemas/SavedLoginSafetyId' }
    text: { type: string }
```

새 스키마 넷(`SavedLoginGuide`, `SavedLoginAbility`, `SavedLoginSafetyLine`, `SavedLoginSafetyId`)은 그것을 쓰는 `Item` 과 같은 `common.yaml` 에 둔다. `SavedLoginSafetyId` 는 아래 표의 id 를 값으로 갖는 독립 enum 스키마다. 화면은 `text` 만 그리고 `id` 는 테스트와 순서 유지에 쓴다.
웹은 `name` 이 있는 `text` 를 기존 Markdown 부품으로 그린다([rule-57](../../../code-rules/rule-57.md)). 공통 글과 안전 줄, `notices` 는 글자 그대로 그린다.

### 공통 글

| 줄 | 글 | 근거 |
| --- | --- | --- |
| 로그인 줄, 요약을 찾지 못함 | 내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요 | 스펙 REQ2, DECISION8 |
| 간편인증 줄, 꺼내 쓸 수 있음(`SavedIdentities.ready` 와 같은 `enabled() && status() == READY && hasValues()`) | 대화에서 부탁하면 이 사이트의 간편인증 화면에 저장한 본인 정보를 넣고 인증 요청까지 해요 | [서비스 연결 설계](../chat-service-connection/design.md#pr8-본인-정보-저장)의 "같은 사이트의 다음 간편인증, 사람이 연 대화" 줄. 사람이 없는 실행은 꺼내지 않고 할 일로 남는다 |
| 간편인증 줄, 스위치 꺼짐 | 저장한 본인 정보를 쓰는 일이 꺼져 있어요. 켜면 대화에서 부탁할 때 이 사이트의 간편인증 화면에 넣고 인증 요청까지 해요 | 같은 절의 "간편인증을 마침" 줄(스위치가 꺼진 사이트는 쓰지도 저장하지도 않는다) |
| 간편인증 줄, 스위치는 켜졌지만 상태가 `READY` 가 아님 | 지금은 저장한 본인 정보를 넣지 않아요 | `SavedIdentities.ready` 가 `READY` 가 아닌 줄의 값을 꺼내지 않는다. 언제 다시 쓰는지는 상태마다 달라 약속하지 않는다 |
| 간편 로그인 계정 역할 | 다른 사이트에 {사이트 이름}(으)로 로그인할 때도 이 계정을 써요. 이름은 목록의 `siteName`(`LoginSites.name`, 이름표가 없으면 등록 도메인)이고, 조사는 이름의 끝 글자에 받침이 있고 그 받침이 ㄹ이 아니면 "으로", 그 밖에는 "로" 다. 이름의 끝 글자가 한글이 아니면(이름표가 영문인 사이트나 등록 도메인 그대로인 이름) 늘 "로" 다. 예: "다른 사이트에 네이버로 로그인할 때도 이 계정을 써요" | [ADR-20261201 / saved-login](../../../adr/ADR-20261201-saved-login.md) 의 2026-12-03, 2026-12-04 개정(저장한 제공자로 묻지 않고 로그인) |

### 공통 줄

스펙의 "연결 종류마다 보일 공통 줄" 표를 줄마다 지금 코드와 대조한 결과다. 문장은 해요체이고([rule-58](../../../code-rules/rule-58.md)), 암호화하지 않는 로그인 상태를 암호화한다고 쓰지 않는다. 다른 보관 방식의 말("내 키로 암호화")을 쓰지 않는다.

| id | 보이는 줄 | 글 | 근거 |
| --- | --- | --- | --- |
| `CREDENTIALS_SEALED` | 로그인 줄 가운데 아이디와 비밀번호가 저장된 줄 | 아이디와 비밀번호는 암호화해 보관하고, 비서에게는 그 값을 보여 주지도 건네지도 않아요 | [ADR-20261201 / saved-login](../../../adr/ADR-20261201-saved-login.md) 의 결정 표("감싸기", "넣는 곳": 모델, Hermes, 플러그인에 값을 건네지 않는다). `SavedLogins` 와 `SavedLoginFill` 이 칸에 넣는다. 스펙이 말한 "플러그인" 은 플러그인을 없앤 뒤에도 맞도록 "비서" 로 묶었다. 저장한 비밀번호를 넣는 주체를 브라우저 컨테이너 안 서비스로 옮기는 개정([ADR-20261209 / browser-service](../../../adr/ADR-20261209-browser-service.md))이 구현돼도 비서가 값을 받지 않는 사실은 같아 이 글은 맞다 |
| `PAYMENT` | 모든 로그인 줄 | 지금: 구매는 비서가 주문서까지 준비하고 그 탭을 넘겨 직접 결제해요. 결제, 송금, 충전, 증권 주문 단추는 비서가 누르지 않고 탭을 넘겨 직접 눌러요 | 구매 흐름 설계의 [구현 크기와 배포 순서](../purchase-flow/design.md#구현-크기와-배포-순서)(전환 전에는 주문서에서 `ORDER_SHEET` 로 넘긴다, `AgentExecution.LAST_CHOICE_INTAKE` 가 거짓), [브라우저 조작 흐름](../../browser/agent-browser/flow.md#사람-몫-자동-멈춤)의 "사람 몫 자동 멈춤"(누르는 순간 돈이 나가는 단추는 모델이 판단해 넘기기 카드로 넘긴다. 서버는 단추 이름으로 판정하지 않고 결제 화면과 결제 주소로 막는다), [ADR-20261203 / money-only-approval](../../../adr/ADR-20261203-money-only-approval.md). 그 밖의 쓰기는 카드 없이 실행하므로 "승인을 받아요" 라고 쓰지 않는다. DECISION5 |
| `PAYMENT`(전환 뒤) | 모든 로그인 줄 | 마지막 선택에서 구매를 맡긴 주문만 비서가 결제 단추까지 눌러요. 결제 비밀번호, 보안 키패드, 결제 앱 승인은 탭을 넘겨 직접 해요 | [ADR-20261214 / purchase-last-choice](../../../adr/ADR-20261214-purchase-last-choice.md). 아래 "결제 줄을 바꾸는 때" 를 따른다 |
| `COOKIES_IN_PROFILE` | 모든 로그인 줄 | 로그인 상태는 나만 쓰는 브라우저에 남아요 | [사용자별 실행 경계](../../../code-architecture.md#사용자별-실행-경계)의 `내 브라우저` 중계 줄(사용자마다 브라우저 컨테이너와 프로필 디렉터리가 따로다) |
| `PROVIDER_PERSON_STEPS` | 간편 로그인 계정 역할의 로그인 줄 | 간편 로그인 중 휴대폰 승인, 인증번호, 보안문자, 정보 제공 동의가 나오면 직접 해요 | [ADR-20261201 / saved-login](../../../adr/ADR-20261201-saved-login.md) 의 2026-12-04 개정(그런 화면이 나오면 다른 방식으로 넘어가지 않고 사람에게 넘긴다) |
| `IDENTITY_SEALED` | 간편인증 줄 | 본인 정보는 암호화해 보관하고, 주민등록번호 뒷자리와 생년월일은 다시 보여 주지 않아요 | 서비스 연결 설계 "PR8 본인 정보 저장" 의 보호 수준 표("암호화", "응답과 화면") |
| `IDENTITY_THIS_SITE` | 간편인증 줄 | 저장한 본인 정보는 이 사이트의 간편인증에만 써요 | 같은 표의 "넣는 곳" 과 아래 표의 "다른 사이트" 줄 |
| `AUTH_APP_BY_PERSON` | 간편인증 줄 | 인증 앱에서 승인하는 일은 직접 해요 | 같은 절의 "카드는 승인 기다림 단계로 뜬다". 서버는 인증 요청까지만 누른다 |

- 차례는 표의 차례다. 아이디와 비밀번호 없이 간편 로그인 방식만 저장한 로그인 줄에는 `CREDENTIALS_SEALED` 를 보이지 않는다. 그 줄에는 사실이 아니기 때문이다
- 줄의 저장값 유무는 서버가 `BrowserSavedLogin.hasValues` 로 본다. 목록의 `username` 은 기록을 보이는 조건에 따라 비어 있을 수 있어 쓰지 않는다
- 간편 로그인 계정 역할인 줄의 "할 수 있는 일" 은 맞는 작업 지식의 요약 뒤에 계정 글을 더한 것이다. 맞는 요약이 없으면 사이트 공통 글을 빼고 계정 글만 둔다(DECISION4)
- 간편 로그인 계정 역할은 같은 사용자의 다른 로그인 줄 가운데 스위치가 켜져 있고 사용자가 고른 것으로 확인된 로그인 방식이 `PROVIDER` 이고 방식의 `site`(제공자 등록 도메인)가 이 줄의 `site` 인 것이 하나라도 있고, 이 줄이 다시 로그인에 쓰일 수 있을 때다. 쓰일 수 있다는 것은 저장값을 꺼내는 `SavedLogins.open` 의 조건과 같은 `hasValues() && enabled() && status().usable()` 이다. 방식만 고르는 `SavedLogins.target` 의 조건은 값 없는 줄도 통과시켜 쓰지 않는다. 값 없이 방식만 저장한 제공자 줄이나 스위치를 끈 줄에 계정 글과 `PROVIDER_PERSON_STEPS` 를 보이면 거짓 약속이 되기 때문이다. 단위 테스트의 합성 줄에 값 없는 제공자 줄과 꺼진 제공자 줄을 넣는다. 사이트 목록이 아니라 사용자 데이터로 정한다. 제공자를 모르는 옛 기록(`site` 가 없는 방식)은 세지 않는다. 다른 사이트에 사용자가 고른 것으로 확인된 제공자 방식이 없으면 로그인 카드에서 제공자를 고른 뒤에 그 제공자 줄을 쓸 수 있다([ADR-20261201 / saved-login](../../../adr/ADR-20261201-saved-login.md) 의 2026-12-17 개정). 그 줄은 처음 쓰이기 전까지 계정 글과 `PROVIDER_PERSON_STEPS` 가 빠진다. 사실과 다른 약속이 아니라 덜 알리는 쪽이라 받아들인다. 미리 알리려면 모든 로그인 줄을 계정 역할로 봐야 해서 계정이 아닌 사이트에도 맞지 않는 글이 붙는다
- 사람이 연 대화에서만 구매하고 예약 작업에서는 하지 않는다는 사실, "끊기" 가 지우는 범위처럼 스펙 표에 없는 사실은 줄로 만들지 않는다(스펙 REQ3)

### 결제 줄을 바꾸는 때

`PAYMENT` 의 글은 일반 대화의 구매가 [신규 접수 전환](../purchase-flow/design.md#구현-크기와-배포-순서)을 마쳤는지로 고른다. 새 상수를 두지 않고 전환 여부를 이미 가진 `AgentExecution.LAST_CHOICE_INTAKE` 를 읽어 고른다. 상수가 둘이면 전환 PR 이 하나만 뒤집어 화면이 거짓 글을 보일 수 있다. `browser` 는 층 순서에서 `usage` 보다 아래라 직접 읽지 못한다. 그래서 포트 `PurchaseHandoffMode` 로 읽고 `connector.offer.application.PurchaseIntakeMode` 가 구현한다(`usage.execution.application` 도 클래스 상한이다). 그러면 아래 줄 더하기 없이 전환 PR 이 그 값을 뒤집을 때 글이 함께 바뀐다.

- 두 글을 모두 코드에 두고 그 값으로 고른다. 어느 PR 이 먼저 머지돼도 글이 지금 동작과 같다
- 전환 PR 이 그 값 대신 다른 신호로 전환하게 바뀌면, 그 PR 이 이 선택도 함께 옮긴다. 이 기능의 backend PR 이 구매 흐름 설계의 신규 접수 전환 절에 그 한 줄을 더한다

### 화면

줄을 펼칠 때마다 목록 `GET` 을 다시 불러 그 줄의 `guide` 를 새로 그린다(REQ5). 다시 받기가 실패하면 앞서 받은 글을 그대로 둔다. 다른 줄의 펼침, 스위치, 끊기 상태는 바꾸지 않는다.
저장한 로그인 펼침의 지금 칸(로그인 방식, 아이디, 저장한 때, 스위치, 최근 기록) 위에 "할 수 있는 일", "알아 둘 점", "안전하게 지키는 방법" 의 차례로 둔다. "알아 둘 점" 은 `notices` 가 비면 절째 그리지 않는다. 대화의 연결 카드(`chat` 의 서비스 연결 카드)와 플러그인 연결 상세는 고치지 않는다.

## 요약 원고 준비

스펙 DECISION13 의 네 곳(쿠팡 `coupang`, 올리브영 `oliveyoung`, 네이버 쇼핑 `naver-shopping`, 네이버 블로그 `naver-blog`)의 원고를 backend PR 작업자가 아래 순서로 준비한다. 공용 작업 지식은 관리자 기능으로만 고치고 새 시드 마이그레이션을 만들지 않는다([작업 지식 README](../../memory/task-knowledge/README.md#공용-playbook-추가와-수정)).

1. 작업자가 `orch worker ask` 로 네 사이트의 지금 `PLAYBOOK.md` 원문과 버전을 코디네이터에게 청한다. 코디네이터가 `save-playbook.ts --show` 로 읽어 돌려준다. 운영 원문은 저장소의 초기 파일과 다를 수 있어 초기 파일을 원본으로 쓰지 않는다
2. 작업자는 그 원문의 일 절 제목과 본문에 있는 일만 골라 `## 할 수 있는 일 {#summary}` 절을 첫 절로 더한 **파일 전체**를 세션 임시 폴더에 쓴다. 원문에 없는 일을 약속하지 않는다. 결제는 위 `PAYMENT` 줄과 겹치므로 요약에 쓰지 않는다. 계정 값과 개인 정보를 넣지 않는다
3. 작업자는 원고를 `orch paths root` 아래 `from-workers/pending/<워크트리 이름>/` 에 두고 경로를 코디네이터에게 알린다. 원고는 저장소에 커밋하지 않는다
4. 코디네이터가 [실측 원문 등록 절차](../../memory/task-knowledge/README.md#공용-playbook-추가와-수정)대로 해시를 구하고 보드에서 사용자 승인을 받은 뒤 `--apply` 로 넣는다. 원고를 넣는 일은 backend PR 의 배포 뒤에 해도 되고 앞에 해도 된다. 앞에 넣으면 비서 쪽은 `summary` 절을 빼는 코드가 아직 없어 그 절을 읽는다. 그래서 backend PR 배포 뒤에 넣는다

네이버 블로그 플러그인에 붙은 옛 요령은 저장한 로그인 화면에서 빼고 관리자 기록에 남긴다. 범용 브라우저 요령은 공용 작업 지식을 등록하면 그 요약이 화면에 보인다.

## 실패와 일관성

- 읽기만 하는 기능이라 트랜잭션과 경쟁 처리가 없다. 작업 지식 읽기는 `ServicePlaybooks` 의 읽기 트랜잭션 하나다
- 작업 지식 읽기의 예외(`PlaybookFormat.parse` 의 형식 오류, DB 오류)는 `browser.login` 쪽 서비스가 받아 경고 로그를 남기고 공통 글과 빈 `notices` 로 채운다(REQ6, 스펙 DECISION7). 안전 줄은 작업 지식을 읽지 않으므로 그대로 보인다. `PATCH`, `DELETE` 는 바꾸기를 끝낸 뒤 목록을 만들므로 설명 실패가 바꾸기를 되돌리지 않는다
- 배포 순서는 backend PR 다음 web PR 이다. `guide` 는 새 칸이라 지금 웹이 무시한다. web PR 은 backend 배포 뒤에 머지한다
- 원고를 넣는 일은 backend 배포 뒤다(위 "요약 원고 준비" 의 4)

## 검증 전략

| 대상 | 경계 | 환경 |
| --- | --- | --- |
| REQ2, REQ3 의 줄 고르기 | 줄 종류, 저장값 유무, 제공자 역할마다 합성 줄로 `abilities` 와 `safety` 를 표와 대조한다. `naver.com` 처럼 작업 지식이 여럿인 등록 도메인과 요약 절이 없는 사이트를 넣는다 | backend 단위 테스트 |
| 사이트와 작업 지식의 대응 | 합성 공용 파일로 등록 도메인 대응, `summary` 와 `terms` 추출, 개인 요령 제외(REQ10), 1000자 자르기를 본다 | backend 통합 테스트(H2) |
| REQ5, REQ6 | 관리자 API 로 고친 뒤 목록에 고친 글이 나오는지, 포트가 예외를 던지면 200 과 공통 글이 나오고 스위치와 끊기가 되는지 본다 | backend 통합 테스트 |
| 비서에게 가는 글 | `task_knowledge_read` 결과에 `summary` 절이 없는지 본다 | backend 테스트 |
| 계약 | `guide` 칸과 enum 이 계약과 같은지 본다 | 계약 lint 와 기존 계약 테스트 |
| REQ1, REQ2, REQ8, REQ10 의 화면 | 세 절의 차례와 빈 절 숨김, Markdown 렌더, 토스증권 연결 상세와 대화 연결 카드가 그대로인지 본다 | web 브라우저 테스트(데스크톱, 모바일) |

### 로컬 실제 검증

[로컬 실제 검증 스택](../../../../infra/local/README.md)에 실제 Control Plane 과 실제 Chromium(`browser-image`)을 띄우고, 실제 사이트에 사용자 본인 계정으로 로그인해 저장한 로그인을 만든다. 가짜 사이트를 쓰지 않는다. 로그인 값과 2차 인증은 사람이 하는 단계라 그때 멈추고 코디네이터에게 알린다. 요약 원고는 로컬 DB 에 관리자 API 로 넣는다(운영에 넣는 것은 위 절차다).
이 흐름에는 LLM 판단 칸과 사람에게 넘기는 칸이 없어 반복은 칸마다 한 번이다. 로그인을 저장하는 길은 이미 있는 기능이라 이 기능의 칸이 아니다.

| 칸 | 실제로 하는 것 | 보는 것 |
| --- | --- | --- |
| 요약 있음, 약관 있음 | 쿠팡 저장한 로그인을 펼친다. 로컬 DB 의 쿠팡 공용 작업 지식에 `terms` 절이 있는지 먼저 본다(배포한 초기 파일에 있다) | 쿠팡 요약, 약관 한 줄, 로그인 안전 줄 세 개 |
| 작업 지식 여럿 | 네이버 저장한 로그인을 펼친다 | 네이버 쇼핑과 네이버 블로그의 이름과 요약. 네이버로 간편 로그인한 다른 사이트가 있으면 간편 로그인 계정 글과 `PROVIDER_PERSON_STEPS` 도 |
| 요약 없음 | 작업 지식이 없는 실제 사이트 하나의 저장한 로그인을 펼친다 | 공통 글, 알아 둘 점 없음 |
| 방식만 저장 | 간편 로그인으로 들어간 사이트의 줄을 펼친다 | `CREDENTIALS_SEALED` 가 없다 |
| 간편인증 | 간편인증 줄을 펼친다 | 간편인증 공통 글과 줄 세 개 |
| 고친 뒤 다시 펼치기 | 연결 화면을 연 채로 다른 탭의 관리자 화면에서 올리브영 요약을 고친 뒤, 새로 고치지 않고 그 줄을 접었다 다시 펼친다 | 고친 글 |
| 읽기 실패 | 로컬 DB 의 공용 파일 하나를 형식에 맞지 않게 직접 고친 뒤 펼치고, 스위치를 끄고 켜고, 버려도 되는 줄 하나를 끊는다 | 공통 글, 스위치와 끊기가 그대로 된다 |
| 개인 요령 제외 | 요약이 없는 사이트에 그 사용자의 개인 요령으로만 `summary` 절을 남긴 뒤 펼친다 | 개인 요령의 글이 아니라 공통 글 |
| 바뀌지 않는 화면 | 토스증권 연결 상세와 대화의 서비스 연결 카드를 연다 | 지금 화면 그대로 |

간편인증 줄과 간편 로그인 계정 칸은 사용자 본인 계정의 간편인증과 간편 로그인을 실제로 한 번 해야 생긴다. 사용자가 할 수 없으면 그 칸은 PR 본문에 까닭을 적고 배포 뒤 사람 계정으로 확인한다.

## 다른 기능의 규칙 변경

| 기능 | 고칠 것 | 언제 |
| --- | --- | --- |
| [구매 흐름](../purchase-flow/design.md) | 신규 접수 전환 절에 "전환 신호를 `AgentExecution.LAST_CHOICE_INTAKE` 밖으로 옮기면 연결 설명의 `PAYMENT` 선택도 함께 옮긴다" 를 한 줄 더한다 | backend PR |
| [작업 지식](../../memory/task-knowledge/design.md) | 사이트 파일 구조에 `summary` 절(연결 화면에 보이는 요약, 비서는 읽지 않음)을 `terms` 처럼 적는다 | backend PR |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 설명을 주는 자리 | 새 경로를 만들지 않고 저장한 로그인 목록 응답의 줄마다 `guide` 를 더한다 | 작성자 | 화면은 이미 이 목록으로 펼침을 그린다. 펼칠 때마다 따로 부르면 요청이 줄 수만큼 는다 |
| DECISION2 | 요약 절의 자리 | `PLAYBOOK.md` 첫 절 `## 할 수 있는 일 {#summary}`. 비서가 읽는 작업 지식에서는 뺀다 | 작성자 | `terms` 처럼 정해진 절 key 를 쓰면 형식과 관리자 편집이 그대로 된다. 비서에게 가는 글을 바꾸지 않아 대화 동작이 바뀌지 않는다 |
| DECISION3 | 사이트와 작업 지식의 대응 | 앞머리 `domains` 의 등록 도메인이 줄의 `site` 와 같은 공용 작업 지식 모두 | 작성자 | 사이트별 코드 없이 한 등록 도메인에 여러 작업 지식이 붙는 경우(네이버)를 다룬다 |
| DECISION4 | 간편 로그인 계정 줄 | 다른 로그인 줄이 이 사이트를 간편 로그인 제공자로 쓰면 간편 로그인 계정 역할이다. 그 줄에 맞는 작업 지식이 있으면 사이트 요약과 계정 글을 함께, 없으면 계정 글만 보인다. 간편 로그인을 쓴 뒤에도 요약을 빼지 않는다 | 사용자 2026-12-15 | 네이버처럼 한 줄이 사이트이면서 제공자이면 두 사실이 모두 참이다. 스펙 DECISION12 와 REQ2 를 같은 PR 에서 고쳤다 |
| DECISION5 | 결제 단추 줄 | 구매 흐름의 신규 접수 전환 전에는 지금 코드가 강제하는 주문서 넘기기와 "결제, 주문 단추는 비서가 누르지 않고 넘긴다" 를 쓰고, 전환 뒤에는 마지막 선택 글을 쓴다. 둘은 `AgentExecution.LAST_CHOICE_INTAKE` 로 고른다 | 작성자 | 스펙 DECISION15 의 "그 흐름이 아직 구현 전이면 그때 코드가 강제하는 동작으로 쓴다". 2026-12-15 main 에서 마지막 선택 서버는 머지됐지만 신규 접수는 아직 주문서 넘기기다 |
| DECISION6 | 읽기 실패 | 목록 전체에서 한 번 읽고 실패하면 모든 줄을 공통 글로 채운다 | 작성자 | 스펙 DECISION7. 줄마다 따로 읽으면 같은 실패를 줄 수만큼 되풀이한다 |
| DECISION7 | 요약 글의 상한 | 1000자를 넘으면 줄 경계에서 자르고 경고 로그를 남긴다. 저장은 거절하지 않는다 | 작성자 | 관리자 저장 규칙을 바꾸지 않고 화면이 넘치는 것만 막는다 |
| DECISION8 | 원고를 넣는 때 | backend PR 배포 뒤 | 작성자 | 앞에 넣으면 비서가 `summary` 절을 읽는 기간이 생긴다 |

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 목록 응답의 설명과 안전 줄 | REQ2, REQ3, REQ5, REQ6, REQ7, REQ8, REQ10 | - |
| 2 | 저장한 로그인 펼침의 세 절 | REQ1, REQ2, REQ3, REQ5, REQ8, REQ10 | 1 |

PR1 은 계약, 포트와 구현, 줄 고르기, 비서 읽기에서 `summary` 빼기, 작업 지식 설계의 절 설명, 요약 원고 준비(저장소 밖)를 맡는다. PR2 는 화면, 펼칠 때 목록 다시 받기, 브라우저 테스트를 맡는다. 로컬 실제 검증은 화면이 있어야 돌 수 있어 PR2 가 위 표 전체를 돌리고, PR1 은 목록 응답을 실제 Control Plane 에서 받아 앞 다섯 칸의 `guide` 를 확인한다. 두 PR 모두 사용자 본인 계정이 없어 돌지 못한 칸(작업 지식 여럿, 간편 로그인 계정, 간편인증)은 PR 본문의 "로컬 실제 검증" 절에 까닭을 적고 배포 뒤 사람 계정으로 확인한다.
