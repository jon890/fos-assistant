# Phase 02. 저장한 로그인 꺼내기 기록

**Execution profile**: standard

## 목표

저장한 로그인을 복호화하기 직전에 접근 사건을 별도 트랜잭션으로 먼저 커밋하고, 커밋하지 못하면 값을 풀지 않는다. 결과(성공, 실패)는 같은 사건에 붙인다.

**범위 외**: 공통 작업 기록으로 옮기기(뒤 PR, `deferred`), 사용자에게 개별 접근을 보이는 화면.

## 컨텍스트

**요구사항**: REQ15, REQ12

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 "PR2 저장한 로그인 꺼내기 기록", `docs/adr/ADR-20261201-saved-login.md`

- 복호화 경로는 둘이다. `browser/login/application/SavedLogins.java` 의 `open(userId, site)`(재로그인, `BrowserRelogin.fillAll` 이 단계마다 부른다)과 `username(row)`(목록의 아이디).
- 기록 칸은 `browser_saved_login.history`(JSON)이고 모양은 `browser/login/domain/SavedLoginHistory.java` 가 갖는다. 새 테이블과 컬럼은 만들지 않는다.
- `SavedLogins` 는 `TransactionTemplate` 으로 짧은 트랜잭션을 쓰고 버전 충돌이면 한 번 더 한다(`retrying`).

## 의도 메모

- 개별 접근은 `history.accesses` 배열에 둔다. 항목 `{id, at, purpose, fields, execution, result, result_at}`. `id` 는 UUID, `purpose` 는 `relogin` 이나 `owner_view`, `fields` 는 `username`, `password` 가운데 푼 칸, `execution` 은 재로그인이면 실행 번호(없으면 null). 사용자와 사이트, 항목 번호는 그 줄이 갖는다. 값, 암호문은 넣지 않는다.
- `accesses` 는 90일 정리(`pruned`)에서 빼지 않고, 값이 없는 줄을 지우는 `sweep` 도 `accesses` 가 있으면 줄을 남긴다. 공통 기록으로 옮기기 전까지 개별 접근을 지우지 않는다는 설계 문장이다.
- 기록 트랜잭션은 `PROPAGATION_REQUIRES_NEW` 템플릿으로 연다. 부르는 쪽 트랜잭션이 되돌아가도 사건은 남는다.
- 재로그인은 그 단계의 칸만 푼다. `fillAll` 이 `fields`(`cardFields(step)`)를 넘기고, `open` 은 넘긴 칸만 복호화한다. 아이디만 받는 단계면 비밀번호를 풀지 않는다.
- 결과 기록이 실패하면 경고만 남긴다. 접근 사건은 이미 커밋됐다.
- 목록을 열 때마다 줄마다 `owner_view` 사건이 하나씩 쌓인다. 설계가 모든 복호화 시도를 남기라고 정했고 칸은 `MEDIUMTEXT` 라 공통 작업 기록으로 옮길 때까지 크기는 버틴다. 옮길 때 이 임시 기록을 걷는다(`deferred`). PR 본문 결정에 적는다.

## 작업 항목

### 1. `SavedLoginHistory`

`Access` 레코드와 `accesses()`, `access(Access)`, `settle(id, result, at)`, `isEmpty()` 가 `accesses` 도 보게, `pruned` 가 `accesses` 를 그대로 두게, 저장 JSON 에 `accesses` 칸. 모르는 칸의 항목은 버린다.

### 2. `SavedLogins`

- `open(Long userId, String site, Long executionId, Set<String> fields)`: 줄과 값, 스위치, 상태를 확인한 뒤 `begin(row, purpose, fields, executionId)` 로 사건을 커밋한다. 실패하면 빈 값. 그다음 넘긴 칸만 푼다. 끝나면 `settle` 로 `ok` 나 `failed`.
- 넘기지 않은 칸은 `LoginCredentials` 에 빈 바이트로 둔다.
- `username(row)` 도 `owner_view` 사건을 먼저 남기고, 남기지 못하면 빈 아이디다.
- `sweep` 의 줄 지우기 조건에 `accesses` 가 비었는지를 더한다(`isEmpty` 가 본다).

### 3. `BrowserRelogin`

`attempt` 의 `originExecutionId` 를 `seated`, `drive` 를 거쳐 `fillAll` 까지 넘기고, `open(userId, site, executionId, Set.copyOf(fields))` 로 부른다.

### 4. 문서

- `docs/adr/ADR-20261201-saved-login.md` 에 2026-12-03 개정 줄: 꺼내기 직전 별도 트랜잭션 기록, 기록 실패면 풀지 않음, 임시로 `history.accesses` 에 두고 공통 작업 기록이 배포되면 옮김.
- `backend/docs/data-schema.md` 의 `browser_saved_login.history` 설명에 `accesses` 모양과 정리 예외.

### 5. 테스트

- `SavedLoginHistoryTest`: `accesses` 왕복, 90일 정리에서 남음, 결과 붙이기.
- `SavedLoginsTest`: 열기 전에 사건이 커밋됨(기록 저장을 실패시키면 `open` 이 빈 값이고 복호화를 부르지 않음), 아이디 단계에서 비밀번호를 풀지 않음, 목록의 아이디도 사건을 남김, 사건에 값과 암호문이 없음, `sweep` 이 `accesses` 있는 줄을 남김.
- `BrowserReloginTest`: 두 단계 로그인에서 단계마다 사건 하나씩.
- `SavedLoginsTest`: 부르는 쪽 트랜잭션이 되돌아가도 사건이 남는다. 기록 저장 실패는 저장소 대역으로 만든다. 로그를 잡아 합성 값이 없는지 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*SavedLoginHistoryTest' --tests '*SavedLoginsTest' --tests '*BrowserReloginTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/SavedLoginHistory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginAccessLog.java` | 신규 (별도 트랜잭션 기록) |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginControllerTest.java` | 수정 (생성자) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginHistoryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `docs/adr/ADR-20261201-saved-login.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
