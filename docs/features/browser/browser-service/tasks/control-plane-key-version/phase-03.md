# Phase 03. 켜기와 살아 있음 확인을 서비스로 옮긴다

**Execution profile**: deep

## 목표

켜기가 열쇠 파일을 넘기고, 서명과 동작 목록이 확인된 `ready` 를 기다린 뒤 `startup.trim` 을 부르고 줄을 `RUNNING` 으로 둔다. 되살리기의 살아 있음 확인도 서명이 확인된 `ready` 의 `chromium` 을 본다. 옛 CDP 확인과 탭 정리 코드를 지운다.

**범위 외**: 버전이 맞지 않는 브라우저의 껐다 켜기(phase 04), 종료 코드 76 처리와 기록 점검(phase 05).

## 컨텍스트

- 루트(`browser.application`)는 새 도메인 포트 `browser.domain.BrowserServiceLink` 만 부르고 `browser.service.application.BrowserServiceGate` 가 구현한다. 하위 기능이 루트의 application 을 거꾸로 부르지 않는다.
- `UserBrowserService.java` 는 497줄이고 파일 길이 상한은 500줄이다(`scripts/checks/check-file-length.mjs`). 이 phase 가 끝났을 때 490줄 아래로 둔다. phase 04 와 05 가 더할 자리다. 줄일 자리는 지우는 두 의존과 import, 여러 줄로 쓴 로그 호출, 코드와 같은 말을 되풀이하는 주석이다. phase 마다 커밋 전에 `node scripts/checks/check-file-length.mjs` 를 돌린다.
- `BrowserEndpoint` 에는 컨테이너 번호가 없다. `state()` 에 넘길 컨테이너 번호는 `UserBrowserRevival` 이 줄을 읽어 얻는다. 줄과 주소가 서로 다른 컨테이너의 것이면 서명이 맞지 않아 `UNREACHABLE` 로 끝나고 끄지 않는다.
- 지금 켜기는 `UserBrowserService.launch` 와 `awaitReady` 다. `CdpProbe.ready` 로 기다리고 `BrowserStartupTabs.trim` 을 부른다. 되살리기는 `UserBrowserRevival.ensureReachable` 이 `CdpProbe.ready` 로 본다.
- 테스트는 `backend/app/src/test/java/com/bifos/assistant/browser/application/UserBrowserServiceTestFactory.java` 로 서비스를 만든다. 통합 테스트의 대역은 `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/IntegrationTestDoubles.java` 의 `readyCdpProbe`, `keepStartupTabs` 다.

**요구사항**: REQ9, REQ12

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "열쇠", "버전 맞추기" 의 "새로 켠 브라우저가 맞지 않으면", "켜기와 살아 있음 확인", "실패와 일관성"

## 의도 메모

- 서비스에 닿지 못하는 것만으로는 되살리지 않는다. 서명이 확인된 `ready` 가 `chromium` 거짓이라고 답할 때만 지금처럼 0.5초 뒤 한 번 더 보고 되살린다(설계 DECISION9).
- 켜기 시간 안에 맞는 응답이 없으면 까닭은 `service_unready` 다. 서명과 동작 목록은 맞는데 `chromium` 만 거짓인 채 시간이 지나면 지금의 `start_timeout` 이다. 다시 끄고 켜지 않는다(설계 DECISION8).
- 대기 쿠키 지우기(`BrowserStartupCookies`)는 6단계까지 지금처럼 CDP 중계로 한다.

## 작업 항목

### 1. 도메인 포트 `BrowserServiceLink` 와 구현

- `browser.domain.BrowserUse` enum: `AUTOMATION`, `HUMAN_SCREEN`.
- `browser.domain.ServiceState` enum: `READY`, `CHROMIUM_DOWN`, `MISMATCH`, `UNREACHABLE`.
- `browser.domain.BrowserServiceLink`:
  - `void handKey(String profileKey, String containerId)`: 컨테이너 열쇠를 만들어 프로필 폴더에 쓴다.
  - `void dropKey(String profileKey)`: 남은 열쇠 파일을 지운다.
  - `boolean uses(BrowserUse use)`: 그 쓰려는 쪽이 서비스 동작을 하나라도 쓰는가.
  - `ServiceState state(String containerId, URI cdp, BrowserUse use, boolean awaitRestart)`: `ready` 를 부른다. 서명이 확인된 응답의 `operations` 에 쓰려는 쪽의 동작이 모두 있으면 `chromium` 에 따라 `READY` 나 `CHROMIUM_DOWN`, 모자라면 `MISMATCH`, 그 밖은 `UNREACHABLE` 이다.
  - `void trim(Long browserId, String containerId, URI cdp)`: `startup.trim` 을 부른다. 실패는 종류만 경고 로그에 남긴다.
  - `boolean keysPersist()`: 서버 비밀값이 다시 떠도 남는가.
- `browser.service.application.BrowserServiceGate` 가 구현한다. 쓰려는 쪽마다의 동작 목록 상수를 갖는다. `AUTOMATION` 은 `READY`, `STARTUP_TRIM` 이고 `HUMAN_SCREEN` 은 비어 있다.

### 2. 켜기(`UserBrowserService`)

- `launch`: `runtime.create` 뒤 `service.handKey(profileKey, containerId)`, 그 뒤 `runtime.start`.
- `awaitReady`: `service.state(containerId, 주소, AUTOMATION, false)` 가 `READY` 일 때 `service.trim`, `service.dropKey`, 대기 쿠키 지우기, `markRunning` 순서로 한다. 시간이 지나면 마지막 상태가 `MISMATCH` 나 `UNREACHABLE` 일 때 `service_unready` 다. 마지막 상태가 `CHROMIUM_DOWN` 이거나 주소가 한 번도 없어 서비스를 부르지 못했으면 지금의 `start_timeout` 이다. 주소가 없고 컨테이너가 끝났으면 지금처럼 바로 `start_exited` 다.
- 켜기 실패의 정리와 `halt` 가 남은 열쇠 파일을 지운다.
- 상수 `SERVICE_UNREADY = "service_unready"` 를 더한다.
- `CdpProbe`, `BrowserStartupTabs` 의존을 지운다.

### 3. 되살리기의 살아 있음 확인(`UserBrowserRevival.ensureReachable`)

- `CdpProbe.ready` 대신 `service.state(..., AUTOMATION, true)` 를 본다. `READY` 면 그대로, `CHROMIUM_DOWN` 이면 지금처럼 0.5초 뒤 다시 보고 그때도 `CHROMIUM_DOWN` 이거나 주소가 없으면 되살린다. `UNREACHABLE` 은 끄지 않고 지금 브라우저를 그대로 돌려준다.

### 4. KEK 가 없는 설치

`UserBrowserSweeper.onReady` 가 `service.keysPersist()` 가 거짓이면 점검보다 먼저 `clearServiceContainers()` 를 부른다. 기능이 꺼져 있어도 부른다.

### 5. 옛 코드 삭제

`CdpProbe`, `HttpCdpProbe`, `HttpCdpProbeTest`, `BrowserStartupTabs`, `RestoredTabCleanup`, `RestoredTabCleanupTest` 를 지운다. `git grep` 으로 남은 참조가 없는지 본다.

### 6. 테스트

- 테스트 대역 `FakeBrowserService`(testFixtures): `BrowserServiceLink` 구현이다. 주소마다 상태를 정하는 함수를 받고, 넘긴 열쇠와 지운 열쇠, `trim` 호출을 적는다. `UserBrowserServiceTestFactory` 와 `IntegrationTestDoubles` 가 쓴다.
- `UserBrowserServiceTest`: 열쇠를 켜기 전에 넘긴다. 켜진 줄의 `service_container_id` 가 `container_id` 와 같다. 열쇠 쓰기가 실패하면 켜기가 `FAILED` 다. `MISMATCH` 나 `UNREACHABLE` 로 시간이 지나면 `service_unready`, `CHROMIUM_DOWN` 으로 지나면 `start_timeout` 이고 컨테이너를 지운다. 켜기 실패와 끄기가 열쇠 파일을 지운다.
- `UserBrowserRevivalTest`: `UNREACHABLE` 이면 끄지 않는다. `CHROMIUM_DOWN` 이 두 번이면 되살린다. 기존 사례는 `CdpProbe` 거짓을 `CHROMIUM_DOWN` 으로 옮긴다.
- `UserBrowserSweeperTest`: KEK 가 없으면 뜰 때 모든 줄의 `service_container_id` 를 비우고, 있으면 그대로 둔다.
- `BrowserServiceGateTest`(core): `ready` 응답의 동작이 모자라면 `MISMATCH`, 서명 없는 `no_key` 는 `UNREACHABLE`, `chromium` 거짓은 `CHROMIUM_DOWN`. `handKey` 가 쓴 줄이 `ServiceKeys.keyLine` 과 같다.

## 검증

```bash
(cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserServiceGateTest' --tests '*BrowserGatewayTest' --tests '*BrowserTabControlTest' --tests '*ConnectorApprovalBrowserTest' --tests '*McpBrowserPageReadTest')
node scripts/checks/check-file-length.mjs
(cd backend && orch slot heavy -- ./gradlew :app:test --tests '*UserBrowserServiceTest' --tests '*UserBrowserRevivalTest' --tests '*UserBrowserSweeperTest' --tests '*UserBrowserSweeperHoldTest' --tests '*BrowserScreensTest' --tests '*BrowserHumanHoldTest' --tests '*SavedLoginCookieClearTest' --tests '*UserBrowserControllerTest' --tests '*UserBrowserScreenControllerTest' --tests '*ArchitectureRulesTest')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserServiceLink.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserUse.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/ServiceState.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceGate.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserRevival.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/CdpProbe.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/HttpCdpProbe.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/port/BrowserStartupTabs.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/RestoredTabCleanup.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/browser/infra/HttpCdpProbeTest.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/browser/infra/RestoredTabCleanupTest.java` | 삭제 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/FakeBrowserService.java` | 신규 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/IntegrationTestDoubles.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceSignature.java` | 수정 (SHA-256 을 공용 도우미로. 구조 규칙) |
| `backend/**/src/test/**/*.java` | 신규/수정 |
