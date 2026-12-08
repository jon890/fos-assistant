# Phase 01. 판단 자리(JudgeSlot)를 domain 으로 옮기기

**Execution profile**: standard

## 목표

`browser/login/application` 바로 아래 클래스가 상한(30개, `PackageLayoutRules.APPLICATION_SIZE_LIMIT`)에 닿아 있어, 다음 phase 의 새 빈 `AccountPicks` 자리를 만든다. 도메인 타입만 쓰는 판단 자리 `JudgeSlot` 을 `browser/login/domain` 으로 옮긴다. 동작은 바꾸지 않는다.

**범위 외**: 동작 변경 전부.

## 컨텍스트

**요구사항**: REQ26, REQ30(이 phase 는 자리만 만든다)

**근거 문서**: `docs/code-rules/rule-70.md`(application 직하에는 빈만, 정책이나 값 함수는 domain), `backend/docs/code-architecture.md` 의 패키지 배치 규칙.

- `JudgeSlot`(`backend/core/src/main/java/com/bifos/assistant/browser/login/application/JudgeSlot.java`)은 `LoginJudgment`, `LoginScreenDigest` 와 `java.*` 만 쓰는 package-private 클래스다. 같은 패키지 15개 파일이 `JudgeSlot`, `JudgeSlot.Result`, `JudgeSlot.Start`, `JudgeSlot.MAX_CALLS` 를 쓴다.

## 의도 메모

- 이동만 하는 커밋이다(저장소 AGENTS.md "머지는 PR 로 한다" 의 리팩터링 커밋 나누기). 클래스와 쓰는 멤버를 public 으로 올리고 import 만 더한다.
- `LoginJudgeNoSiteRulesTest` 의 `FILES` 가 `application/JudgeSlot.java` 경로를 직접 읽으므로 domain 경로로 바꾼다.
- `JudgeSlotTest` 도 `backend/core/src/test/java/com/bifos/assistant/browser/login/` 로 옮긴다.

## 작업 항목

### 1. 이동

`JudgeSlot` 을 `browser/login/domain/JudgeSlot.java` 로 옮기고 클래스, `Result`, `Start`, 상수와 쓰는 메서드를 public 으로 둔다. 쓰는 파일에 import 를 더한다.

### 2. 테스트

`JudgeSlotTest` 를 같은 domain 테스트 패키지로 옮긴다. 기존 테스트가 그대로 통과한다.

**테스트 예외**: 동작이 같아 새 테스트가 없다. 기존 판단 자리 테스트와 로그인 테스트 전체를 돌린다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/JudgeSlot.java` | 신규 (application 에서 옮김) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/JudgeSlot.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/JudgeSlotTest.java` | 신규 (application 에서 옮김) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/JudgeSlotTest.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginEndCheckTest.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeNoSiteRulesTest.java` | 수정 (검사할 파일 경로를 domain 으로) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderReloginTest.java` | 수정 (import) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 (import) |
