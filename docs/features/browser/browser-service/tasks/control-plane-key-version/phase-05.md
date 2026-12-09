# Phase 05. 거듭 죽어 끝난 컨테이너와 기록 파일 점검, 문서

**Execution profile**: deep

## 목표

서비스가 거듭 죽어 종료 코드 76 으로 끝난 컨테이너의 줄을 `FAILED`, 까닭 `service_failed` 로 두고 되살리기 한 번으로 센다. 점검이 한 시간에 한 번 7일이 지난 서비스 기록 파일을 지운다. 지금 동작을 적는 문서를 구현에 맞춘다.

**범위 외**: 관리자 화면. `FAILED` 의 까닭은 지금도 코드 그대로 보인다.

## 컨텍스트

- 지금 상태 맞추기(`UserBrowserSweeper.reconcileRow`)는 `RUNNING` 인데 살아 있는 컨테이너가 없으면 컨테이너를 먼저 지우고 줄을 `STOPPED` 로 되돌린다. 지우기 전에 종료 코드를 읽게 순서를 바꾼다.
- `BrowserRuntime.exitCode(containerId)` 는 끝난 컨테이너의 종료 코드를 준다. 컨테이너는 Control Plane 이 지울 때까지 남는다.
- 되살리기 상한은 `BrowserStrain` 이다. `revivalRefusal` 은 상한과 앞 되살리기와의 1분 간격을 함께 본다.
- 점검은 기능이 꺼져 있으면 아무것도 하지 않는다. 기록 정리는 꺼져 있어도 돈다.

**요구사항**: REQ10, REQ11

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "서비스가 죽었을 때의 Control Plane", "동작 기록", 결정 DECISION14

## 의도 메모

- 줄을 `FAILED` 로 바꾸는 저장에 성공한 쪽만 되살리기 한 번으로 적는다. 저장을 먼저 하고 컨테이너를 지운다. 지우지 못한 컨테이너는 상태 맞추기가 주인 없는 컨테이너로 지운다.
- 처리는 `UserBrowserRevival.serviceFailed` 한 곳에 두고 상태 맞추기가 그것을 부른다. `BrowserStrain` 을 따로 빈으로 빼지 않아도 두 곳이 같은 객체에 적는다.
- 비서 도구가 `service_failed` 인 줄을 다시 켤 때는 상한만 보고 1분 간격은 보지 않는다. 다시 켜는 것은 따로 세지 않는다. 사람이 켜는 길은 상한을 보지 않는다.

## 작업 항목

### 1. `service_failed` 전이

- `UserBrowserService.SERVICE_FAILED = "service_failed"`, `SERVICE_FAILED_EXIT = 76`.
- `UserBrowserService.failService(UserBrowser)`: 열린 화면을 닫고 활동 기록을 비운 뒤 `markServiceFailed` 를 읽은 버전으로 저장한다. 저장하지 못하면 거짓이다. 저장했으면 사람 잠금을 풀고 컨테이너를 지운다.
- `UserBrowserRevival.serviceFailed(UserBrowser)`: 결과는 셋이다. 종료 코드가 76 이 아니면 `NOT_SERVICE`, 76 이고 `failService` 가 저장했으면 `BrowserStrain.revived` 로 적고 `HANDLED`, 76 인데 저장이 다른 갱신과 겹쳤으면 `CONFLICT` 다.
- `UserBrowserRevival.ensureReachable`: 줄이 `RUNNING` 인데 살아 있음 확인이 실패했으면 사람 잠금과 로그인 잠금을 보기 전에 `serviceFailed` 를 먼저 본다. `HANDLED` 면 아래 상한을 본 뒤 다시 켜고 `restarted` 가 참이다. `CONFLICT` 면 줄을 다시 읽어 아래 순서를 따른다.
- `ensureRunning` 은 `FAILED` 줄을 바로 다시 켠다. 그래서 `ensureReachable` 과 `ensureUsable(AUTOMATION)` 은 `ensureRunning` 을 부르기 전에 줄을 읽어, `FAILED` 이고 까닭이 `service_failed` 이면 상한을 먼저 본다. 상태 맞추기가 먼저 `FAILED` 로 둔 줄을 이렇게 다시 켠 호출도 `restarted` 가 참이다. 앞 브라우저의 탭이 사라졌기 때문이다.
- `BrowserStrain.limitRefusal(userId, now)`: 멈춘 동안, 되살리기 수, 신호 합만 본다. `ensureReachable` 이 까닭이 `service_failed` 인 `FAILED` 줄을 켜기 전에 보고, 걸리면 `BrowserStrainedException` 이다.
- `UserBrowserSweeper.reconcileRow`: `RUNNING` 인데 살아 있지 않으면 컨테이너를 지우기 전에 `revival.serviceFailed(browser)` 를 부르고, `NOT_SERVICE` 일 때만 지금처럼 지우고 `STOPPED` 로 되돌린다. `CONFLICT` 면 컨테이너를 지우지 않고 다음 점검으로 넘긴다. 지우면 종료 코드를 다시 읽지 못해 `service_failed` 와 되살리기 한 번이 빠진다.

### 2. 기록 파일 점검

`UserBrowserSweeper.pruneServiceLogs()`: 한 시간에 한 번 모든 줄의 프로필 키로 포트 `BrowserServiceLink.pruneLogs(key, 오늘 UTC 날짜)` 를 부르고 구현이 `profiles.pruneServiceLogs` 로 넘긴다. 점검의 생성자 인자를 늘리지 않으려는 것이다. 기능이 꺼져 있어도 돈다. 한 프로필의 실패는 종류만 로그에 남기고 다음으로 넘어간다.

### 3. 문서

- `docs/features/browser/user-browser/flow.md`: 켜기, "응답하지 않는 브라우저 되살리기", "켠 직후 복원된 탭 정리", "되살리기 상한", 상태 전이, 설정 표에 준비 확인과 탭 정리가 서비스 동작인 것, 버전 맞추기, 새 까닭 `service_unready`, `service_failed`, 설정 `service-restart-wait` 를 적는다.
- `docs/code-architecture.md` 의 "비밀값을 두는 곳": 서버 비밀값 `browser_service` 와 컨테이너 열쇠.
- `docs/features/platform/secret-store/design.md` 의 `name` 목록: `browser_service`.
- `docs/features/browser/browser-single-screen/design.md` 의 REQ10: 켠 직후 빈 화면만 남기는 일이 서비스의 `startup.trim` 인 것.
- `docs/features/browser/browser-service/README.md`, `flow.md`: 1단계 Control Plane 쪽의 지금 동작. README 의 `상태:` 줄이 바뀌면 `node scripts/docs/move-features.ts` 를 돌린다.
- `docs/features/browser/browser-service/design.md`: 구현하며 달라진 자리(`BrowserStrain` 을 빈으로 빼지 않은 것)를 맞춘다. 근거도 적는다. `UserBrowserRevival` 이 빈 하나라 상태 맞추기와 되살리기가 모두 `serviceFailed` 를 지나 같은 객체에 적고, 저장에 성공한 쪽만 센다.
- `docs/features/browser/browser-lock/design.md`, `docs/features/browser/browser-single-screen/design.md` 의 검증 표: 지운 클래스 `RestoredTabCleanup` 을 가리키는 자리를 서비스의 `startup.trim` 으로 고친다.
- 운영 포트, 경로, 컨테이너 이름은 적지 않는다.

### 4. 테스트

- `UserBrowserRevivalTest`: 종료 코드 76 이면 줄이 `FAILED`, `service_failed` 가 되고 사람이 쥔 줄도 같다. 같은 호출이 다시 켜고 `restarted` 가 참이다. 76 으로 두 번 끝난 뒤의 호출은 `BrowserStrainedException` 이고 `UserBrowserService.start` 는 통한다. 종료 코드가 76 이 아니면 지금 되살리기 그대로다.
- `UserBrowserSweeperTest`: 종료 코드 76 인 컨테이너의 줄이 `FAILED`, `service_failed` 가 되고 종료 코드를 컨테이너를 지우기 전에 읽는다(런타임 대역이 호출 순서를 적는다). 상태 맞추기와 되살리기가 같은 컨테이너를 차례로 봐도 되살리기로 한 번만 세어진다. 8일 뒤 시계의 점검이 꺼진 브라우저의 기록 파일을 지우고 기능이 꺼져 있어도 지운다.
- `BrowserStrainTest`: `limitRefusal` 은 1분 간격을 보지 않고 상한은 본다.
- `FileBrowserProfileStoreTest`: 프로필을 지우면 기록 파일과 열쇠 파일이 든 폴더가 함께 사라진다. "내 브라우저" 지우기가 그 지우기를 부르는 것은 지금 `UserBrowserServiceTest` 가 본다. 사용자 정리(`UserBrowserPurge`)는 같은 `remove` 를 부르므로 따로 더하지 않는다.
- `BrowserServiceGateTest`: 기록 정리가 프로필 저장소를 부른다. 점검은 포트 `BrowserServiceLink.pruneLogs` 로 부른다.
- `UserBrowserSweeperTest`: `serviceFailed` 가 저장 충돌이면 컨테이너를 지우지 않는다.
- `UserBrowserRevivalTest`: 상태 맞추기가 먼저 `service_failed` 로 둔 줄을 다시 켠 호출의 `restarted` 가 참이고, 상한에 걸려 있으면 켜지 않고 `BrowserStrainedException` 이다.

## 검증

```bash
(cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserStrainTest' --tests '*UserBrowserTest')
(cd backend && orch slot heavy -- ./gradlew :app:test --tests '*UserBrowserRevivalTest' --tests '*UserBrowserVersionMatchTest' --tests '*UserBrowserSweeperTest' --tests '*UserBrowserSweeperHoldTest' --tests '*UserBrowserServiceTest')
node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts test/repo/doc-code-references.test.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserRevival.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserStrain.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/ServiceFailure.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserServiceLink.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/UserBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceGate.java` | 수정 |
| `backend/**/src/test/**/*.java` | 신규/수정 |
| `backend/**/src/testFixtures/**/*.java` | 신규/수정 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `docs/features/platform/secret-store/design.md` | 수정 |
| `docs/features/browser/browser-single-screen/design.md` | 수정 |
| `docs/features/browser/browser-lock/design.md` | 수정 |
| `docs/features/browser/browser-service/README.md` | 수정 |
| `docs/features/browser/browser-service/flow.md` | 수정 |
| `docs/features/browser/browser-service/design.md` | 수정 |
