# Phase 02. 넘기기 응답의 guide 와 siteName, 화면 사건의 site

**Execution profile**: standard

## 목표

넘기기 응답에 `guide`, `siteName` 을, 화면 사건 `tabs` 의 항목마다 `site` 를 더한다.

**범위 외**: 웹이 그리는 것(4번). 화면 하나 PR2(#1635)의 `screen` 사건(아직 머지 전이라 `tabs` 에만 둔다, 설계 207행).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/handoff-screen/design.md` 의 "서버의 비서 글(3번)" 4, 5와 "plan 이 볼 항목"

- 응답: `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffView.java`, `ConnectorHandoffs.open`, `ConnectorHandoffController.open`
- 사이트 이름: `HandoffSiteNames.of`
- 탭 주소: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserLeftTabs.java` 의 `url`
- 화면 사건: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenTabs.java`
- 등록 도메인: `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` 의 `site`

## 의도 메모

- 사이트 이름의 우선순위(플러그인 대상, 사이트 연결 인자, 탭 주소)는 새 정적 도우미 `connector.action.domain.HandoffSites.of(action)`(handoff.application 은 클래스 상한 30에 닿아 있다) 한 곳이 정하고 `HandoffSiteNames.of` 와 `HandoffViewSites` 가 함께 부른다. 주소에서 등록 도메인을 읽는 것은 `LoginSites.urlSite(url)` 로 옮긴다.
- `HandoffViewSites` 는 `ConnectorHandoffs` 를 주입받지 않고, 트랜잭션 밖에서 한 응답에 탭 목록을 한 번만 읽는다(`BrowserLeftTabs.urls`).

## 작업 항목

### 1. 계약 `contracts/control-plane/chat.yaml` 의 `HandoffView.guide`, `siteName`, `browser.yaml` 의 `BrowserScreenTabs` 항목 `site`, `contracts/changes/handoff-screen-pr3.minor.md`

### 2. `HandoffView` 에 `guide`, `siteName`. `ConnectorHandoffs.open` 이 `guide` 와 사이트 연결 인자의 이름을 채운다

### 3. `HandoffSites`(새, 정적), `HandoffSiteNames.of` 가 그것을 쓴다

### 4. `HandoffViewSites`(새)와 `BrowserLeftTabs.urls`. 컨트롤러가 트랜잭션 뒤 부른다. CDP 실패나 꺼진 브라우저는 null

### 5. `BrowserScreenTabs.views` 가 `site` 를 더한다

### 6. 테스트

`HandoffViewSitesTest`(채움, CDP 실패, 꺼진 브라우저, 한 번 읽기), `ConnectorHandoffEndpointTest`(응답의 `guide` 와 `siteName`), `BrowserScreenTabsTest`(`site`, IP 주소면 null).

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*HandoffViewSitesTest' --tests '*BrowserScreenTabsTest' --tests '*HandoffButtons*'
cd backend && ./gradlew :app:test --tests '*ConnectorHandoffEndpointTest' --tests '*ContractPathsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/browser.yaml` | 수정 |
| `contracts/changes/handoff-screen-pr3.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/HandoffSites.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffSiteNames.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffViewSites.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserLeftTabs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenTabs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffViewSitesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenTabsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
