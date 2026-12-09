# Phase 02. 컬럼과 프로필 폴더의 열쇠 파일, 기록 파일

**Execution profile**: deep

## 목표

열쇠를 넘긴 컨테이너를 적는 컬럼 `user_browser.service_container_id` 와 그 전이, 프로필 폴더에 열쇠 파일을 쓰고 지우는 일, 7일이 지난 서비스 기록 파일을 지우는 일을 만든다.

**범위 외**: 이 값들을 켜기와 점검에 연결하는 일(phase 03, phase 05).

## 컨텍스트

- 마이그레이션 번호는 예약했다. 파일은 `backend/core/src/main/resources/db/migration/V20261206142804__user_browser_service_container.sql` 이다. 비어 있을 수 있는 컬럼 하나를 더한다. 본보기는 `V20261105074412__user_browser_human_hold.sql` 이다. 이미 적용된 마이그레이션은 고치지 않는다.
- 엔티티는 `browser/domain/UserBrowser.java` 다. `container_id` 와 같은 전이에서 같은 낙관적 잠금으로 쓴다(rule-68).
- 프로필 폴더 구현은 `browser/infra/FileBrowserProfileStore.java` 다. `Default/Preferences` 를 쓸 때의 링크 검사와 권한 주기를 그대로 따른다.
- 이미지가 읽는 자리는 프로필 폴더의 `.fos-service/key` 이고(`browser-image/entrypoint.ts` 의 `SERVICE_DIR`, `SERVICE_KEY_FILE`), 기록은 `.fos-service/log/actions-<UTC 날짜>-<순번>.jsonl` 이다(`browser-image/service/action-log.ts` 의 `FILE_NAME`, `expired`, `KEEP_DAYS`).

**요구사항**: REQ9, REQ11

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "열쇠", "동작 기록", "실패와 일관성"

## 의도 메모

- 열쇠는 줄에 보관하지 않는다. 컬럼에는 컨테이너 번호만 적는다.
- 기록 파일은 고친 시각이 아니라 이름의 날짜로 판정한다. 이미지 서비스의 `expired` 와 같은 경계다(오늘 UTC 날짜에서 7일을 뺀 날보다 앞).
- 확인한 뒤 폴더가 링크로 바뀔 수 있어, 경로를 다시 풀지 않고 링크를 따라가지 않게 연 폴더(`SecureDirectoryStream`)를 기준으로 지운다. 그 스트림을 쓸 수 없는 파일 시스템에서는 지우지 않는다.

## 작업 항목

### 1. 마이그레이션과 엔티티

- `ALTER TABLE user_browser ADD COLUMN service_container_id VARCHAR(80) NULL COMMENT ...`.
- `UserBrowser.serviceContainerId`. `markRunning` 이 `containerId` 와 같은 값을 적고, `beginStart`, `markStopped`, `resetStopped`, `clearLeftoverContainer` 가 `containerId` 와 함께 비운다.
- `keyHanded()`: `containerId` 가 있고 `serviceContainerId` 와 같으면 참이다.
- `markServiceFailed(String code, Instant now)`: `RUNNING` 에서 `FAILED` 로 가며 `containerId` 와 `serviceContainerId` 를 비운다.
- `UserBrowserRepository.clearServiceContainers()`: 조건 없이 모든 줄의 `serviceContainerId` 를 비우는 갱신이다.

### 2. `BrowserProfileStore` 의 열쇠 파일과 기록 파일

- `writeServiceKey(String profileKey, String keyLine)`: `.fos-service` 가 링크이면 `IllegalStateException` 이다. 없으면 주인만 쓰는 폴더로 만든다. 남은 `key` 는 링크를 따라가지 않고 지운 뒤 `CREATE_NEW` 와 `NOFOLLOW_LINKS`, 주인만 읽고 쓰는 권한으로 새로 쓴다.
- `deleteServiceKey(String profileKey)`: 남은 열쇠 파일을 링크를 따라가지 않고 지운다. 없으면 아무것도 하지 않는다. 실패는 던지지 않고 종류만 로그에 남긴다.
- `pruneServiceLogs(String profileKey, LocalDate todayUtc)`: `.fos-service/log` 에서 이름의 날짜가 7일보다 오래된 `actions-*.jsonl` 을 지우고 지운 수를 돌려준다. `.fos-service` 나 `log` 가 링크이거나 없으면 0 이다. 이미 없는 파일은 성공으로 본다.

### 3. 문서

`backend/docs/data-schema.md` 의 `user_browser` 에 `service_container_id` 를 더한다.

### 4. 테스트

- `UserBrowserTest`: `markRunning` 이 두 값을 같게 적고, 끄기와 맞추기가 함께 비우며, `markServiceFailed` 는 `RUNNING` 에서만 된다.
- `FileBrowserProfileStoreTest`: 열쇠 파일의 내용과 권한, 남은 파일 덮어쓰기, `.fos-service` 가 링크이면 거절하고 링크가 가리키는 곳에 쓰지 않는 것, 지우기. 기록 파일은 8일 지난 날짜만 지우고 7일째와 이름이 맞지 않는 파일은 남기며, `log` 나 `.fos-service` 가 링크이면 가리키는 곳의 파일을 지우지 않는다.
- `BrowserProfileStore` 의 새 메서드는 기본 구현 없이 둔다. 이 인터페이스를 익명 클래스로 구현한 app 테스트는 testFixtures 의 빈 구현 `NoopBrowserProfileStore` 를 물려받게 바꾼다.
- 확인한 뒤 폴더가 링크로 바뀌는 경합 자체는 테스트로 재현하지 않는다. 연 폴더를 기준으로 지우는 구조가 막고, 테스트는 처음부터 링크인 경우를 본다.
- 저장소 테스트(`UserBrowserServiceTest` 가 쓰는 H2 컨텍스트)에서 `clearServiceContainers` 가 모든 줄을 비우는지 본다.
- `test/repo/migration-checksums.json` 이 새 마이그레이션의 체크섬을 요구하면 그 파일에 더한다.

## 검증

```bash
(cd backend && orch slot heavy -- ./gradlew :core:test --tests '*UserBrowserTest' --tests '*FileBrowserProfileStoreTest' --tests '*JpaAuditingMigrationTest')
(cd backend && orch slot heavy -- ./gradlew :app:test --tests '*UserBrowserServiceTest')
node --test test/repo/migration-immutable.test.ts test/repo/migration-collation.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142804__user_browser_service_container.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/UserBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserProfileStore.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/FileBrowserProfileStore.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/UserBrowserRepository.java` | 수정 |
| `backend/**/src/test/**/*.java` | 신규/수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/NoopBrowserProfileStore.java` | 신규 (익명 클래스 대역들이 물려받는 빈 구현) |
| `backend/docs/data-schema.md` | 수정 |
| `test/repo/migration-checksums.json` | 수정 (검사가 요구할 때) |
