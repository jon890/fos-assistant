# Phase 01. 저장 테이블, 암호화 저장, 사용 기록, 목록 API

**Execution profile**: standard

## 목표

사이트마다 로그인 정보를 주인의 데이터 key 로 감싸 `browser_saved_login` 에 두고, 저장·지우기·스위치와 90일 사용 기록을 Control Plane 에서 완성한다.

**범위 외**: 저장을 부르는 운전기와 원격 화면 제출 감지(PR1 의 남은 PR), 꺼내기 전 확인과 다시 로그인, 알림 `SAVED_LOGIN_BLOCKED`(PR3), 화면(phase 02), 문서(phase 03).

## 컨텍스트

**요구사항**: REQ3, REQ6, REQ10, REQ11, REQ13, REQ14, REQ15

**근거 문서**: `docs/features/in-chat-login/spec.md`, `docs/features/in-chat-login/design.md` 의 「PR2 저장 표」, 「PR2 저장」, 「PR2 사용 기록」, 「PR2 목록 API」

- 패키지는 `com.bifos.assistant.browser.login` 아래 `application`, `domain`, `infra`, `presentation`, `config` 다. `memory.maintenance` 처럼 `SubFeatureOrder` 에 넣지 않는 하위 패키지라 `browser` 루트의 역할 패키지를 옮기지 않는다.
- 암호화는 `crypto.domain.BinaryCipher`(UTF-8 바이트를 `TextCipher` 와 같은 모양으로 감싼다)로 하고 AAD 는 `browser_saved_login:<id>:column:<칸>:user:<userId>` 다. 값을 `String` 으로 만들지 않으려는 것이다.
- 막는 사이트는 `browser.domain.BlockedSites` 와 `browser.application.BrowserSiteBlocks` 를 따른다.
- 엔티티 모양은 `browser.domain.UserBrowser` 를 따르되 설계 표에 없는 `created_at` 은 두지 않는다. 갱신은 새 트랜잭션에서 새로 읽은 엔티티와 `@Version` 조건으로 하고, 충돌이나 유일 키 위반이면 새 트랜잭션에서 한 번 더 한다.
- 마이그레이션 버전은 예약한 `V20261201034137__browser_saved_login.sql` 이다.

## 의도 메모

- 설정 값은 설계가 정한 이름 `assistant.browser.saved-login-enabled` 를 지키려고 같은 접두사의 별도 record(`SavedLoginProperties`)로 받는다. `BrowserProperties` 에 칸을 더하면 테스트 18곳의 생성자를 고쳐야 한다.
- 기록 갱신은 엔티티의 `@Version` 낙관적 잠금으로 조건을 걸고 충돌하면 새 트랜잭션에서 다시 읽어 한다(rule-68). 데이터 key 예외는 트랜잭션을 되돌려 빈 줄이 남지 않는다.
- 새 비밀번호 화면을 거친 흐름은 부르는 쪽(운전기)이 save 를 부르지 않는다. save 는 아이디가 비면 `SKIPPED` 다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201034137__browser_saved_login.sql`

설계 「PR2 저장 표」 의 칸, `(user_id, site)` 유일 키, `app_user` 외래 키 `ON DELETE CASCADE`, 한국어 COMMENT, `utf8mb4_0900_ai_ci`.

### 2. 도메인

- `browser/login/domain/entity/BrowserSavedLogin.java`: 엔티티. 빈 줄 만들기, 값 쓰기(`login_host`, 암호문, key 번호, `READY`, `saved_at`), 값 비우기, 스위치, 기록 바꾸기.
- `browser/login/domain/type/SavedLoginStatus.java`(`READY`, `RECHECK`), `SavedLoginEvent.java`(종류), `SavedLoginReason.java`(까닭 코드).
- `browser/login/domain/SavedLoginHistory.java`: `{days, attempts}` JSON 읽기와 쓰기, 날·종류·까닭으로 묶어 더하기, 90일 자르기, 1시간 지난 `attempts` 빼기.
- `browser/login/domain/LoginSites.java`: 이름표 상수 표와 `name(site)`, 호스트가 사이트 아래인지.
- `browser/domain/BlockedSites.java`: 「계정 로그인 화면」 묶음과 `loginBlocked(url, extra)`. `browser/application/BrowserSiteBlocks.java`: `loginForUser(userId)`.

### 3. 저장소와 서비스

- `browser/login/infra/BrowserSavedLoginRepository.java`
- `browser/login/config/SavedLoginProperties.java`, `application.yml` 의 기본 켜짐 값
- `browser/login/application/SavedLogins.java`: `save`, `record`, `list`, `setEnabled`, `delete`, `available`, 주기 정리(`assistant.browser.sweep-interval`)
- `browser/login/application/dto/` 의 값 타입(`LoginCredentials` 는 `toString` 이 값을 내지 않는다, `SaveOutcome`, 목록 응답)
- `browser/login/presentation/SavedLoginController.java`, `SavedLoginSwitchRequest.java`: `GET /api/v1/browser/saved-logins`, `PATCH`·`DELETE /api/v1/browser/saved-logins/{site}`

### 4. Chrome 저장 비밀번호 파일

`browser/infra/FileBrowserProfileStore.java` 의 `ensure` 가 `Default/` 의 `Login Data`, `Login Data For Account` 와 그 `-journal` 을 링크를 따라가지 않고 지운다.

### 5. 삭제 분류

`backend/src/test/resources/purge/tables.tsv` 와 `fixture.sql` 에 `browser_saved_login` 을 「사용자를 지울 때 함께 지움」 으로 더한다.

### 6. 테스트

- `SavedLoginHistoryTest`: 묶기, 90일 자르기, 막음이 몰려도 사용 기록이 남음, 값 없는 JSON.
- `SavedLoginsTest`(H2): 저장 뒤 모든 테이블 문자열 칸에 합성 비밀번호와 아이디가 없음, 다른 줄 AAD 로 안 풀림, KEK 없거나 설정 꺼짐이면 줄 없음, 막는 사이트·관리자 목록은 저장 안 함, 계정 로그인 화면은 저장, 스위치 꺼짐이면 저장 안 함, 같은 사이트는 바꾸기와 `READY`, 아이디 없으면 `SKIPPED`, 지운 뒤 기록과 스위치 남음, 브라우저 줄을 지워도 남음.
- `SavedLoginControllerTest`: 목록 칸, 남의 줄이 안 보이고 남의 사이트 PATCH·DELETE 는 404, 꺼진 기능에서도 목록·지우기·스위치, 비밀번호가 응답에 없음.
- `BlockedSitesTest`, `FileBrowserProfileStoreTest` 에 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*SavedLogin*' --tests '*BlockedSitesTest' --tests '*FileBrowserProfileStoreTest' --tests '*PurgeClassificationTest' --tests '*ArchitectureRulesTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201034137__browser_saved_login.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/entity/BrowserSavedLogin.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/SavedLoginStatus.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/SavedLoginEvent.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/SavedLoginReason.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/SavedLoginHistory.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/infra/BrowserSavedLoginRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/config/SavedLoginProperties.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCredentials.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/SaveOutcome.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/SavedLoginList.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/presentation/SavedLoginController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/presentation/SavedLoginSwitchRequest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/domain/BlockedSites.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserSiteBlocks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/infra/FileBrowserProfileStore.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginHistoryTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginControllerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/domain/BlockedSitesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/infra/FileBrowserProfileStoreTest.java` | 수정 |
