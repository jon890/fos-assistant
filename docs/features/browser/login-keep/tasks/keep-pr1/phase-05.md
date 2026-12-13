# Phase 05. 켠 사실의 실행 사건과 사용자 줄의 안내 기록

**Execution profile**: standard

## 목표

로그인이 끝날 때 켠 사이트를 origin 실행의 `LOGIN_KEPT` 사건으로 적고, 사용자마다 사이트를 한 번만 적는 `app_user.site_notices` 와 그 전용 갱신을 만든다.

**범위 외**: 답 끝에 줄을 붙이기(phase 06), 약관 `terms` 값(PR2).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "켠 사실의 기록", "사이트마다 한 번의 기록", 설계 DECISION6, DECISION7, `backend/docs/data-schema.md` 의 "테이블을 추가하는 기준" 과 "마이그레이션 작성 규칙"

- 포트는 `browser.login.application.port` 에 둔다(`LoginJudgeRuns`, `LoginWorkLogContexts` 와 같은 자리).
- `usage/execution/application` 은 이미 클래스 30개다. 포트 구현은 그 패키지에 새 클래스를 두지 않는다. 같은 음수 순번 쓰기를 하는 `ModelTraceWriter` 가 포트를 구현한다. infra 에는 `@Transactional` 을 둘 수 없다(`ArchitectureRules.TRANSACTIONAL_ONLY_IN_APPLICATION`).
- `execution_event` 는 `(execution_id, sequence)` 가 유일하다(`V10__execution_event.sql`). 실행 중인 origin 실행에 양수 순번을 쓰면 다음 실시간 사건 저장이 걸린다. 그래서 `LOGIN_KEPT` 는 모델 왕복 줄처럼 0 아래로 내려가는 음수 순번을 쓰고, 실행 줄을 잠근 트랜잭션에서 지금 가장 작은 순번 아래를 받는다(`backend/docs/data-schema.md` 의 모델 왕복 줄 절). 작업 과정과 실행 트리 읽기(`findByExecutionIdInOrderByExecutionIdAscSequenceAsc`)와 마지막 트리 사건 번호(`lastTreeEventId`)가 이 종류도 빼고 읽게 한다. 설계 문서에 이 순번 규칙이 없어 같은 커밋에서 설계 "켠 사실의 기록" 에 한 줄 더한다.
- 새 마이그레이션 번호는 `orch queue reserve --kind migration` 이 낸 `RESERVED` 경로를 쓴다(공통 지시서의 번호 예약).
- `AppUser` 의 JSON 칸 매핑과 전용 쿼리 꼴은 `push_devices` 와 `backend/core/src/main/java/com/bifos/assistant/notification/infra/PushDeviceRepository.java` 를 따른다.

## 의도 메모

- 카드 흐름의 origin 은 `LoginEntry.judgeOrigin`, 다시 로그인은 `LoginEntry.originExecutionId` 다. 포트는 둘 중 null 이 아닌 값을 받는다. 둘 다 null 이면 적지 않는다.
- 끝나지 않고 그만둔 로그인은 적지 않는다. Control Plane 이 다시 뜨면 진행 기록이 사라져 안내가 빠질 뿐이다.
- `detail` 은 `{"site":"<등록 도메인>"}` 이고 사용자 값을 넣지 않는다.
- 같은 로그인을 두 자리가 보고하지 않게 한다. 카드에서 저장한 로그인을 고르면 `fillAll` 을 거친 뒤 `BrowserLogins.finish` 도 지나므로, 보고한 뒤 `keptSites` 를 비운다.

## 작업 항목

### 1. 포트와 끝 자리

- `backend/core/src/main/java/com/bifos/assistant/browser/login/application/port/LoginKeepRecords.java`(신규): `void kept(Long userId, Long originExecutionId, List<String> sites)`.
- 부르는 자리: `BrowserLogins.finish`(카드와 원격 화면), `SavedLoginFill.fillAll` 이 `DONE` 으로 끝날 때(다시 로그인, 바로 로그인), 간편 로그인의 다시 로그인 끝(`ProviderRelogin` 의 `ReloginOutcome.DONE`). 실패는 잡아 로그(사이트 수만)를 남기고 로그인 흐름을 막지 않는다.

### 2. 실행 사건

- `ExecutionEventType` 에 `LOGIN_KEPT` 를 더하고 `backend/app/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` 의 저장 이름 목록에 더한다.
- `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelTraceWriter.java`: 포트를 구현해 실행 줄을 잠그고 사이트마다 음수 순번으로 한 줄씩 적는다. 실행 줄이 없으면 적지 않는다.
- 작업 과정 읽기 쿼리와 `lastTreeEventId` 가 `LOGIN_KEPT` 를 빼게 한다(`ExecutionEventRepository`).

### 3. `app_user.site_notices`

- 예약한 경로에 `ALTER TABLE app_user ADD COLUMN site_notices TEXT NULL` 마이그레이션(DDL 만).
- `backend/core/src/main/java/com/bifos/assistant/user/domain/AppUser.java`: `push_devices` 처럼 `insertable = false, updatable = false`, getter 없음.
- `backend/core/src/main/java/com/bifos/assistant/user/infra/SiteNoticeRepository.java`(신규): `SELECT site_notices ... FOR UPDATE` 와 `UPDATE app_user SET site_notices = :json WHERE id = :userId`.
- `backend/core/src/main/java/com/bifos/assistant/user/application/SiteNotices.java`(신규): `List<String> addKeep(Long userId, Collection<String> sites)` 가 줄을 잠그고 `keep` 목록에 없는 사이트만 더해 더한 사이트를 돌려준다. 부르는 쪽 트랜잭션 안에서 돈다(`MANDATORY`). JSON 은 `{"keep":[...],"terms":[...]}` 이고 PR1 은 `terms` 를 읽기만 하고 그대로 둔다. 사용자 정리가 줄과 함께 지우므로 따로 지울 것은 없다.
- `backend/docs/data-schema.md`: `app_user.site_notices` 칸 설명, JSON 칸 예외 목록, 운영 조회 계정 가림 표(사이트 목록이라 가리지 않는지 정하고 까닭을 적는다), `execution_event` 의 `LOGIN_KEPT` 와 음수 순번.

### 4. 테스트

- `backend/app/src/test/java/com/bifos/assistant/user/SiteNoticesTest.java`(신규, 스프링 통합): 처음 더한 사이트만 돌려줌, 같은 사이트를 두 번 더하면 두 번째는 빈 목록, 두 트랜잭션이 동시에 같은 사이트를 더하면 한쪽만 받음, `terms` 값이 보존됨.
- `backend/app/src/test/java/com/bifos/assistant/usage/LoginKeptEventTest.java`(신규, 스프링 통합): 실행 중 사건이 양수 순번으로 이미 있어도 음수 순번으로 적히고, 그 뒤 양수 순번 사건 저장이 걸리지 않음, 작업 과정 읽기에 나오지 않음.
- `BrowserLoginsTest`, `SavedLoginFillTest`: 끝난 로그인에서만 포트를 부르고, 그만둔 로그인에서는 부르지 않음, origin 이 없으면 부르지 않음, 카드에서 저장한 로그인을 골라 `fillAll` 과 `finish` 를 모두 지나도 한 번만 부름.
- `BrowserLogins` 와 `SavedLoginFill` 의 생성자에 포트를 더하면 직접 조립하는 테스트의 조립을 맞춘다.
- `StoredEnumNamesTest`.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.user.SiteNoticesTest' --tests 'com.bifos.assistant.usage.LoginKeptEventTest' --tests 'com.bifos.assistant.architecture.StoredEnumNamesTest' --tests 'com.bifos.assistant.architecture.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/port/LoginKeepRecords.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/type/ExecutionEventType.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelTraceWriter.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/ExecutionEvent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/KeepPress.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionEventRepository.java` | 수정 |
| `backend/core/src/main/resources/db/migration/*__app_user_site_notices.sql` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/user/domain/AppUser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/user/infra/SiteNoticeRepository.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/user/application/SiteNotices.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/browser/login-keep/design.md` | 수정 (LOGIN_KEPT 순번 한 줄) |
| `backend/app/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/user/SiteNoticesTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usage/LoginKeptEventTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsRejectedTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsUnjudgedTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginCardFollowTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginCardRepeatTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
