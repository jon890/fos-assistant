# Phase 04. 버전 맞추기 진입점

**Execution profile**: deep

## 목표

켜진 브라우저를 쓰려는 모든 자리가 `UserBrowserRevival` 의 진입점을 지나게 하고, 열쇠를 받지 못했거나 동작이 모자란 브라우저를 껐다 켠다. 되살리기 상한에 세지 않는다.

**범위 외**: 종료 코드 76 처리(phase 05). 웹은 고치지 않는다.

## 컨텍스트

- 지금 `UserBrowserService.ensureRunning` 을 직접 부르는 자리는 `BrowserGateway.open`, `BrowserTabControl.open`, `ConnectorApprovalBrowser.require`, `UserBrowserService.openScreen`, `UserBrowserRevival` 이다. 비서 도구는 `BrowserToolAccess.start` 가 `UserBrowserRevival.ensureReachable` 을 부른다.
- 지금 끄기는 `UserBrowserRevival.stopIfStill` 이다. 사용자 잠금(`BrowserLoginHold.exclusive`) 안에서 줄을 다시 읽어 같은 컨테이너일 때만 끈다. 버전 때문에 끌 때도 같은 순서다.
- 브라우저 잠금 PR1 은 머지되지 않았다. 사람이 쥐었는지는 `UserBrowser.heldByHuman`, 넘기기 카드는 `BrowserWaitDemand` 에 더하는 메서드로 본다. 구현은 `connector/action/application/ConnectorBrowserWaitDemand.java` 이고 `ConnectorActionRepository.existsOpenHandoffSince` 가 이미 있다.
- 끄기(`halt`)는 사람 잠금을 푼다. 사람 잠금은 `BrowserHumanHold` 가 조건부 갱신으로 쓴다.

**요구사항**: REQ12

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "버전 맞추기", "실패와 일관성", 결정 DECISION6, DECISION7, DECISION13

## 의도 메모

- 닿지 못함과 서명 없는 거절은 맞지 않음으로 보지 않는다. 열쇠를 넘긴 컨테이너인지를 줄의 컬럼으로 먼저 본다.
- 미룰 까닭이 있으면 끄지 않고 지금 브라우저를 그대로 돌려준다. 1단계에서는 도구가 CDP 중계로 돌아 지금처럼 동작한다.
- 사람의 화면 열기는 그 목록이 비어 있는 동안 서비스를 부르지 않고 껐다 켜지 않는다. 목록이 있을 때의 길(로그인 중에만 미루고 사람 잠금을 유지)은 지금 만들어 테스트로 지킨다.
- 사람 잠금 유지는 켜기가 줄을 `RUNNING` 으로 두는 것과 같은 사용자 잠금 구간에서 다시 잡는다. 그사이 다른 호출이 켜기를 맡아도 같게 되도록, 유지할 사용자를 `BrowserHumanHold` 가 기억하고 켜기가 묻는다.

## 작업 항목

### 1. 진입점(`UserBrowserRevival`)

- `ReachableBrowser ensureUsable(Long userId, BrowserUse use)`: `ensureRunning` 뒤 `service.uses(use)` 가 거짓이면 그대로 돌려준다. 참이면 줄을 읽어 `keyHanded()` 가 거짓이면 맞지 않음, 참이면 `service.state(..., use, true)` 가 `MISMATCH` 일 때 맞지 않음이다.
- `ensureReachable(userId)` 는 `AUTOMATION` 으로 같은 판정을 한 뒤 살아 있음 확인(phase 03)을 이어서 한다. `ready` 는 한 번만 부른다.
- 맞지 않으면 미룰 까닭을 본다.
  - `AUTOMATION`: 사람이 쥐었거나, `BrowserLoginHold.held`, `BrowserWaitDemand.handoffOpen(userId, startedAt)`.
  - `HUMAN_SCREEN`: `BrowserLoginHold.held` 뿐이다.
- 미루지 않으면 사용자 잠금 안에서 줄과 미룰 까닭을 다시 본 뒤 `halt` 하고 `ensureRunning` 으로 다시 켠다. `BrowserStrain` 의 거절을 보지 않고 `revived` 로 적지 않는다. 결과는 `restarted` 참이다.
- `HUMAN_SCREEN` 으로 사람이 쥔 줄을 끌 때는 끄기 직후 같은 잠금 구간에서 `BrowserHumanHold.keepOnNextStart(userId)` 를 부른다. 다시 켜기가 실패하면 `forgetKept` 로 지운다.

### 2. 사람 잠금 유지(`BrowserHumanHold`, `UserBrowserService.awaitReady`)

- `BrowserHumanHold.keepOnNextStart(Long userId)`, `restoreKept(Long userId)`, `forgetKept(Long userId)`. `restoreKept` 는 기억한 사용자면 조건부 갱신으로 사람 잠금을 잡고 기억을 지운다.
- `awaitReady` 가 `markRunning` 을 저장한 같은 사용자 잠금 구간에서 `holds.restoreKept` 를 부른다.

### 3. 부르는 자리

- `BrowserGateway.open`, `BrowserTabControl.open`, `ConnectorApprovalBrowser.require` 가 `ensureUsable(userId, AUTOMATION).endpoint()` 를 쓴다.
- `UserBrowserController.screen` 이 `ensureUsable(userId, HUMAN_SCREEN)` 으로 주소를 받고 `UserBrowserService.openScreen(userId, endpoint, url, sink)` 을 부른다. `openScreen` 은 `ensureRunning` 을 부르지 않는다.
- `BrowserWaitDemand.handoffOpen(long userId, Instant since)` 를 거짓을 돌려주는 default 메서드로 더하고 `ConnectorBrowserWaitDemand` 가 구현한다. 이 포트를 람다로 넘기는 테스트(`UserBrowserSweeperTest`, `BrowserScreensTest`)가 그대로 컴파일되게 하려는 것이다.
- `BrowserTabControl.open` 의 먼저 살펴보기(`start` 거짓)는 지금처럼 브라우저를 켜지 않고 진입점을 부르지 않는다.

### 4. 구조 규칙

`ArchitectureRules` 에 `UserBrowserService` 와 `UserBrowserRevival` 밖에서 `UserBrowserService.ensureRunning` 을 부르는 운영 클래스가 없다는 규칙을 더하고 `ArchitectureRulesTest` 가 돌린다.

### 5. 테스트

`UserBrowserVersionMatchTest`(새 파일, `UserBrowserRevivalTest` 의 준비를 따른다)가 아래를 본다.

- `service_container_id` 가 비어 있거나 다르면 서비스를 부르지 않고 껐다 켜며 `restarted` 가 참이다.
- 서명이 확인된 응답의 동작이 모자라면(`MISMATCH`) 껐다 켠다. `UNREACHABLE` 이면 끄지 않는다.
- 사람이 쥐었거나 로그인 중이거나 넘기기 카드가 열려 있으면 끄지 않는다.
- 사람의 화면 열기는 목록이 비어 있으면 껐다 켜지 않는다. 대역이 목록이 있다고 답하면 사람이 쥐었거나 카드가 열려 있어도 끄고 로그인 중에만 미룬다. 껐다 켠 뒤 `heldByHuman` 이 참이다.
- 연달아 세 번 껐다 켜도 `BrowserStrainedException` 이 나지 않고, 되살리기 상한에 걸려 있어도 한다.
- 새로 켠 브라우저가 맞지 않으면 `BROWSER_START_FAILED` 이고 줄의 까닭이 `service_unready` 이며 다시 끄지 않는다.
- 호출 둘이 겹쳐도 새 컨테이너는 하나다.
- 사람이 쥔 채 화면 열기로 껐다 켠 뒤 비서 도구의 시작(`BrowserToolAccess.start` 가 보는 사람 잠금 판정)이 거절된다.
- 껐다 켜는 도중(런타임 대역이 켜기를 붙잡은 동안)에 들어온 비서 도구 호출은 `RUNNING` 이 될 때까지 기다린 뒤 줄을 읽었을 때 `heldByHuman` 이 참이다. 줄이 `RUNNING` 인데 사람이 쥐지 않은 순간이 없다.
- `BrowserTabControlTest`: 먼저 살펴보기는 진입점을 부르지 않는다(진입점 대역의 호출 수 0).

기존 테스트를 맞춘다: `BrowserGatewayTest`, `BrowserTabControlTest`, `ConnectorApprovalBrowserTest`, `UserBrowserScreenControllerTest`, `BrowserScreensTest`, `McpBrowserPageReadTest`.

## 검증

```bash
(cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserGatewayTest' --tests '*BrowserTabControlTest' --tests '*ConnectorApprovalBrowserTest' --tests '*McpBrowserPageReadTest')
(cd backend && orch slot heavy -- ./gradlew :app:test --tests '*UserBrowserVersionMatchTest' --tests '*UserBrowserRevivalTest' --tests '*UserBrowserScreenControllerTest' --tests '*BrowserScreensTest' --tests '*BrowserHumanHoldTest' --tests '*ArchitectureRulesTest')
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserRevival.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHumanHold.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/port/BrowserWaitDemand.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorBrowserWaitDemand.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRulesTest.java` | 수정 |
| `backend/**/src/test/**/*.java` | 신규/수정 |
| `backend/**/src/testFixtures/**/*.java` | 신규/수정 |
