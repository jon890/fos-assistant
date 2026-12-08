# Phase 01. 비서 탭의 첫 판단과 경계 포트

**Execution profile**: standard

## 목표

비서가 쓰는 탭 하나가 로그인 화면인지 모델 판단으로 정하는 입구를 만든다. 알림 도구(phase 03)와 도구 거절(phase 02)이 이 입구 하나를 쓴다.

**범위 외**: 도구에 붙이는 일(phase 02, 03), 옛 신호 지우기(phase 03), 저장값을 넣는 범위와 바로 로그인(PR9b).

## 컨텍스트

**요구사항**: REQ25, REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서의 로그인 알림", "PR9 비서 도구 거절", "PR8 판단 호출", 설계 DECISION43, DECISION44

- 판단 호출은 이미 있다. `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java` 의 `judge(LoginJudgeAsk, LoginScreenDigest)` 가 확인을 지난 `LoginJudgment` 나 빈 값을 준다. 화면 요약은 `LoginElements.digest(userId, tab)` 이고 사람이 쥐었으면 `BROWSER_HUMAN_HELD` 를 던진다.
- `LoginJudgeAsk` 는 `originExecutionId` 가 없으면 판단하지 않는다. MCP 도구 호출 안에서 부르므로 `child` 는 참이다. 쥔 값(`held`)은 없다. 질문은 `JudgeQuestion.FIRST` 다.
- 같은 화면의 단위는 (사용자, 탭, `LoginScreenDigest.fingerprint()`) 다. 지문이 주소와 `timeOrigin` 을 이미 담는다.
- `browser/login/application` 은 클래스 30개로 패키지 상한(30)에 닿아 있다. 새 클래스를 더하지 않는다. 판단 입구는 같은 일을 하는 기존 `LoginPages` 에 더한다. 결과 타입은 `application/dto`(하위 패키지)에 둔다.
- 넘기기 줄은 `connector` 가 갖고 `mcp` 가 그보다 아래라 `mcp/application/port/BrowserLoginRequests.java` 를 `connector/action/application/BrowserLoginRequester.java` 가 구현한다. 새 조회도 이 포트로 낸다.

## 의도 메모

- 판단 실패는 기억하지 않는다. 거절 글이 "잠시 뒤 다시 하라" 이므로 다음 호출이 다시 판단해야 한다. 실패도 호출 수에는 센다.
- 판단이 돌고 있는 같은 화면을 두 번 부르지 않는다. 같은 키의 진행 중 판단을 기다린다.
- 기억과 호출 수는 JVM 메모리에 둔다(설계 "PR9 비서 도구 거절"). 기억은 10분, 호출 수는 루트 실행마다 30번이다. 오래된 항목은 부를 때 지운다.
- OAuth 승인 주소 판정은 사이트 규칙이 아니라 OAuth 표준 인자(`response_type` 과 `client_id` 가 함께 있음)라 도메인 규칙으로 둔다.

## 검토 반영

- 요소가 많은 화면(요소 200개)은 글을 다 덜어도 판단 입력 상한(16KB)을 넘어 판단이 늘 실패한다. 그러면 보통 사이트의 조작이 모두 거절된다. `LoginJudge` 에 비서 탭 판단용 `judgeScreen` 을 두고, 글을 덜어도 넘으면 요소를 글자 칸과 비밀번호 칸, 단추, 링크, 그 밖, 그림 차례로 남기며 덜어 맞춘다. 카드 판단(`judge`)은 그대로 둔다. 요소 200개 화면 테스트를 더한다.
- `https` 가 아닌 화면은 판단하지 않는다. `screen` 에 `httpsOnly` 인자를 두고, 참이면 판단 전에 `ScreenVerdict.NOT_HTTPS` 를 돌려준다. 알림 도구만 참으로 부른다.
- 진행 중 판단 기다리기 테스트를 하나 더한다.

## 작업 항목

### 1. `LoginPages` 에 비서 탭 판단을 더한다

`backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java`

- 새 의존: `LoginElements`, `LoginJudge`, `Clock`.
- 새 메서드 `public LoginScreenCheck screen(Long userId, Long originExecutionId, Long rootExecutionId, String tab)`.
  1. `elements.digest(userId, tab)` 로 요약을 읽는다. 비었으면 `ScreenVerdict.UNREADABLE`. `BROWSER_HUMAN_HELD` 는 던진다(부르는 쪽이 사람 쥠 글로 바꾼다). 그 밖의 예외는 `UNREADABLE`.
  2. 키 `userId + "\n" + tab + "\n" + digest.fingerprint()` 의 기억이 10분 안이면 그 결과다.
  3. 루트 실행의 호출 수가 30 이상이면 `LIMIT`.
  4. 호출 수를 하나 올리고 `judge.judge(new LoginJudgeAsk(userId, originExecutionId, true, JudgeQuestion.FIRST, site, null, null, false, null, List.of()), digest)` 를 부른다. `site` 는 `LoginSites.site(digest.host()).orElse(digest.host())`.
  5. 판단이 있으면 `login()` 에 따라 `LOGIN` 이나 `NOT_LOGIN` 을 기억하고 돌려준다. 없으면 `FAILED` 이고 기억하지 않는다.
- 결과에는 판정, 주소(`digest.url()`), `https` 여부(`digest.https()`), 사이트를 담는다.
- 상수: `JUDGED_FOR = Duration.ofMinutes(10)`, `MAX_JUDGES_PER_RUN = 30`.
- 원래 `asksLogin`, `asks`, `accountLogin` 은 phase 03 이 지운다. 이 phase 에서는 건드리지 않는다.

### 2. 결과 타입

- `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginScreenCheck.java`: `record LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site)`.
- `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/ScreenVerdict.java`: `LOGIN`, `NOT_LOGIN`, `FAILED`, `LIMIT`, `UNREADABLE`. 각 값에 한국어 Javadoc.

### 3. OAuth 승인 주소 판정

`backend/core/src/main/java/com/bifos/assistant/browser/login/domain/OAuthRequests.java`: `public static boolean authorize(String url)`. 주소를 `URI` 로 읽어 질의 인자 이름에 `response_type` 과 `client_id` 가 함께 있으면 참이다. 이름은 대소문자를 그대로 비교하고 퍼센트 인코딩을 푼다. 읽지 못하는 주소는 거짓이다(열기 쪽이 이미 공개 웹 주소를 따로 본다).

### 4. 넘기기 포트에 두 조회를 더한다

`backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserLoginRequests.java`

- `Optional<String> existing(CurrentUser user, Long originExecutionId, String tabId)`: 같은 실행과 탭의 로그인 넘기기 줄이 있으면 `REQUESTED`(열림)나 `CLOSED` 다. `requestLogin` 의 `dedupe_key` 와 같은 키로 찾는다.
- `boolean waiting(Long userId, String tabId)`: 그 사용자의 열린 `browser_login` 넘기기 가운데 멈춘 탭(`handoff().tab()`)이 그 탭인 것이 있는가.

`BrowserLoginRequester` 가 구현한다. 키 계산은 `requestLogin` 과 한 메서드로 모은다. 열린 넘기기는 `actions.findOpenHandoffsOfTool(userId, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)` 를 쓴다. 둘 다 예외를 내지 않고, 읽지 못하면 `existing` 은 빈 값, `waiting` 은 거짓이다.

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginPagesTest.java` 에 `screen` 사례를 더한다(`JudgeDoubles` 가 있으면 따른다). 로그인 판단은 `LOGIN`, 아님은 `NOT_LOGIN`, 같은 지문은 두 번 부르지 않음, 10분 뒤 다시 부름, 실패는 기억하지 않고 다음에 다시 부름, 30번 뒤 `LIMIT`, 다른 루트 실행은 따로 셈.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/OAuthRequestsTest.java`: 두 인자가 함께면 참, 하나만이면 거짓, 인코딩된 이름, 깨진 주소.
- `backend/core/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` 에 `existing` 과 `waiting` 사례를 더한다.

테스트 이름은 `@DisplayName` 으로 한국어 시나리오를 붙인다(rule-16).

## 검증

```bash
cd backend && java -version 2>&1 | head -1
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*LoginPagesTest' --tests '*OAuthRequestsTest' --tests '*BrowserLoginRequesterTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java` | 수정 (판단 입구, 기억, 호출 수) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginScreenCheck.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/ScreenVerdict.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/OAuthRequests.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserLoginRequests.java` | 수정 (두 조회) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 (두 조회 구현) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginPagesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/OAuthRequestsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
