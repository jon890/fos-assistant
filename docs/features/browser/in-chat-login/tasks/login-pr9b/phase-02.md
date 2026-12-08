# Phase 02. 저장한 방식 차례로 바로 로그인한다

**Execution profile**: deep

## 목표

다시 로그인(`BrowserRelogin`)이 그 사이트 줄 하나만 쓰던 것을, 멈춘 탭의 판단이 찾은 방식(사이트 자체 아이디, 화면의 간편 로그인 제공자) 가운데 저장한 로그인이 있는 것을 차례로 3번까지 해 보게 넓힌다. 그 사이트의 저장 줄이 없어도 저장한 제공자가 화면에 있으면 묻지 않고 그 제공자로 로그인한다(스펙 DECISION78, DECISION79, DECISION88, 설계 DECISION46).

**범위 외**: 알림 줄 남기기(phase 03). 동의와 계정 고르기 화면에서 서버가 누르는 일과 그 카드 단계(PR9b3). 이 phase 에서 동의, 계정 고르기 화면은 "멈추고 지금 카드" 로 간다.

## 컨텍스트

**요구사항**: REQ26, REQ30

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 저장한 방식으로 바로 로그인", "PR9 동의와 계정 고르기" 의 처음 쓰는 조합, "실패와 일관성" 의 바로 로그인의 경합

지금 흐름: `BrowserRelogin.attemptChecked` 가 사이트 줄(`SavedLogins.target`)이 없으면 바로 건너뛰고, 자리(`ReloginGate.seat`)를 잡은 뒤 `seated` 에서 상한과 경계를 보고 멈춘 탭을 판단(`SavedLoginFill.judgeNow`)한다. 줄에 간편 로그인 방식이 있으면 `ProviderRelogin.attempt`, 없으면 `drive` 로 저장값을 넣는다. `ProviderRelogin` 은 판단의 제공자 단추(`LoginJudging.offered`) 가운데 기억한 방식과 같은 제공자 단추를 `ProviderSteps.press` 로 누르고, 계정 로그인 탭에 제공자 줄의 저장값을 넣는다(`ProviderSteps.account` 가 `SavedLoginFill.provider` 를 부르고 제공자 줄의 시도와 1시간 상한을 본다).

배치 제약:

- `browser/login/application` 바로 아래 클래스는 이미 30개(패키지 클래스 상한)다.
- rule-5 는 `domain` 이 `application/dto` 를 쓰지 못하게 막는다. 차례 규칙과 그 입력 요약은 모두 `domain` 에 두고, 단추는 `LoginMethod.Option` 으로 넘긴다.
- `SavedLogins.java` 는 지금 500줄(파일 길이 상한)이다.

## 의도 메모

- 방식 사이에는 지금 시도의 진행 기록을 `BrowserLogins.discard` 로 닫고(팝업과 칸 비우기 포함) 멈춘 탭 주소로 새 로그인 탭을 연다. 설계의 "로그인 탭을 처음 주소로 다시 연다" 와 같은 결과이고, 판단 자리(`JudgeSlot` 20번)와 간편 로그인 진행이 시도마다 새로 시작한다. 그래서 다시 로그인 한 번의 판단은 최대 60번이다.
- 다음 방식으로 넘어가는 실패는 스펙 REQ26 이 닫은 셋뿐이다. 사이트 쪽이나 제공자 쪽의 틀렸다는 화면(`WRONG`), 제공자가 로그인을 막았다는 화면(판단의 `blocked`), 그 방식의 단추를 찾지 못함. 저장값이 없어 제공자 로그인 칸 화면에 머문 시도는 넘어가지 않고 멈춰, 카드가 그 계정 로그인 탭을 이어받아 제공자 칸을 보인다(사람이 넣은 값은 제공자 줄에 저장된다).
- 제공자 쪽 판단이 막힘인지는 그 시도의 진행 기록이 마지막으로 판단한 결과(`LoginEntry.shown`)로 본다. 계정 탭에 값을 넣지 않은 시도는 그 판단이 멈춘 탭의 옛 판단이므로 쓰지 않는다. 값을 넣은 시도(`SavedLoginFill.provider` 가 판단을 부른 뒤)만 `shown` 을 본다. 그 구분은 `shown` 을 판단한 탭(`entry.shownTab`)이 계정 로그인 탭인지로 한다.
- 마지막 시도가 넘어가는 실패로 끝났고 남은 방식이 없으면 지금처럼 그 시도의 결과로 끝낸다(틀림이면 진행 기록을 맡겨 카드가 이어받고, 단추 없음이면 탭 없이 카드). 앞 시도들의 탭은 닫는다.
- 기억한 방식의 제공자는 그 제공자 줄의 스위치가 꺼졌을 때만 후보에서 뺀다(설계 그대로). 제공자 줄이 `RECHECK` 이거나 1시간 상한이면 단추는 누르되 값은 넣지 않는다(`SavedLoginFill.provider` 가 이미 막는다). 제공자 세션이 남아 있으면 값 없이 끝나고, 없으면 제공자 칸 화면에서 멈춰 카드로 간다. 기억한 방식이 없는 제공자 후보는 그 줄에 넣을 값이 있어야 한다(`enabled`, `READY`, 값 있음, 상한 안).
- 동의 화면과 계정 고르기는 판단 단계 `consent`, `account` 로 오고 지금 `stepOf` 가 `UNKNOWN` 으로 바꿔 멈춘다. 서버는 그 화면의 단추를 누르지 않는다(REQ30). 처음 쓰는 조합이어도 서버가 누르는 것은 사이트 화면의 제공자 단추뿐이고, 그 화면의 최상위 등록 도메인이 그 사이트일 때만이다.

## 작업 항목

### 1. `browser/login/domain/ReloginOrder.java`(신규)

방식 후보와 차례를 정하는 순수 규칙과 그 입력 record 를 둔다. 입력:

- 사이트 줄 요약: 있는가, 스위치, 자기 값으로 쓸 수 있는가(`READY`, 값 있음, 상한 안), 기억한 방식(`LoginMethod`, 없으면 null), 마지막 사용 시각
- 판단이 찾은 제공자 단추 목록(`LoginMethod.Option`, `site` 가 제공자 등록 도메인)과 판단이 아이디나 비밀번호 칸을 골랐는가
- 제공자 등록 도메인마다의 줄 요약: 있는가, 스위치, 값으로 쓸 수 있는가, 마지막 사용 시각
- 막는 사이트인지 보는 술어

출력은 차례대로 둔 방식 목록(최대 3개). 방식은 사이트 자기 아이디 하나이거나 제공자 단추 하나다.

- 사이트 줄이 있고 스위치가 꺼졌으면 빈 목록이다.
- 사이트 자기 아이디: 사이트 줄의 자기 값을 쓸 수 있고 판단이 아이디나 비밀번호 칸을 골랐을 때.
- 제공자: 막는 사이트가 아니고, 제공자 줄이 있으면 스위치가 켜져 있으며, (기억한 방식과 같은 제공자이거나 제공자 줄의 값을 쓸 수 있을 때). 같은 제공자 판정은 `LoginMethod.sameProvider` 를 쓴다.
- 차례: 사이트 줄의 기억한 방식이 먼저, 그다음 줄의 마지막 사용 시각이 늦은 차례, 사용 기록이 없으면 뒤(그사이는 판단의 단추 차례).

### 2. 후보 요약 읽기

`SavedLogins` 에 사이트 하나와 제공자 등록 도메인 목록의 값 없는 요약을 읽는 메서드를 더한다. 값을 풀지 않는다. 쓸 수 있는가는 지금 `ready` 와 1시간 상한(`BrowserRelogin.MAX_ATTEMPTS`)이다.
줄 수는 `list` 의 목록 항목 만들기(행 하나를 `SavedLoginList.Item` 으로 바꾸는 부분)와 정적 도우미 `history` 를 `SavedLoginList` 의 정적 팩터리로 옮겨 500줄 안에 둔다. 테스트는 `backend/app/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` 에 더한다.

### 3. `BrowserRelogin` 의 차례 돌기

- `attemptChecked`: 사이트 줄이 없어도 `SavedLogins.anyReady` 가 참이면 이어 간다.
- `seated`: 같은 실행의 두 번째 시도 막기(`origins`)는 그대로다. 멈춘 탭 판단 뒤 `ReloginOrder` 로 후보를 정하고, 없으면 건너뛴다.
- 사이트 쪽 시도 상한은 **방식마다 시도하기 직전에** 본다. 사이트 줄이 있으면 그 줄의 최근 시도(`SavedLogins.target` 을 다시 읽음), 없으면 메모리의 (사용자, 사이트) 표(1시간, 부를 때 오래된 항목 지움)다. 3번에 닿으면 남은 방식을 하지 않고 `RATE_LIMITED` 를 기록한다. 시도마다 사이트 쪽에 센다(줄이 있으면 `markAttempt`, 없으면 메모리 표).
- 사이트 자기 아이디는 지금 `drive` 로, 제공자는 `ProviderRelogin` 으로 한다.
- 방식 사이에 사람이 브라우저를 가져가 `driver.open` 등이 `ApiException(BROWSER_HUMAN_HELD)` 를 던지면 남은 방식을 하지 않고, 그때까지의 시도 목록을 담은 `SKIPPED` 결과를 돌려준다(던지지 않는다). 방식마다 시작 전에 `humans.held` 도 본다.
- 결과 분류는 의도 메모대로다. 끝이면 `SavedLogins.rememberProvider` 로 사이트 줄에 방식을 남긴다(제공자로 끝났을 때. 지금 PR7 길).
- `Relogin` 에 시도 목록(`dto/ReloginTry`: 방식이 사이트 자기 아이디인지, 제공자 등록 도메인, 결과가 끝인지 넘어감인지 멈춤인지)을 더한다. 값, 주소, 단추 글은 담지 않는다. 지금 7인자 생성자는 빈 시도 목록으로 남겨 기존 호출과 테스트를 그대로 둔다. `withoutTab`, `skipped`, `blocked` 도 시도 목록을 그대로 넘긴다.

### 4. `ProviderRelogin` 을 방식 하나의 시도로

- `attempt` 가 사이트 줄의 기억한 방식 대신 고른 제공자 단추(`LoginMethod.Option`)와 "옛 방식에 제공자 등록 도메인을 채울지" 를 받게 바꾼다.
- 로그인 탭을 연 뒤의 다시 확인(`ProviderRelogin.java` 의 `savedLogins.target(...).method()` 비교)은 "사이트 줄이 있으면 스위치가 켜져 있다" 로 바꾼다. 줄이 없던 사이트는 그사이 줄이 생겨 꺼졌는지만 본다.
- 누르기 전에 새 로그인 탭의 최상위 등록 도메인이 그 사이트인지 본다(REQ30, 처음 쓰는 조합의 경계). 아니면 누르지 않고 막는다.
- 시도 기록은 사이트 줄이 있을 때만 사이트 줄에 남긴다. 결과 분류에 필요한 값(단추 없음, 넘어감, 멈춤)을 돌려준다. `BrowserRelogin.java` 가 500줄을 넘지 않게 분류는 `ProviderRelogin` 쪽에 둔다.

### 5. 이 phase 를 검증하는 테스트

- `ReloginOrderTest`(신규, `backend/core/src/test/java/com/bifos/assistant/browser/login/`): 기억한 방식이 먼저, 그다음 최근 사용 차례. 넷째 후보는 빠진다. 사이트 줄 스위치가 꺼지면 빈 목록. 제공자 줄의 스위치 꺼짐과 막는 사이트는 빠진다. 기억한 방식이 아닌 제공자는 줄 값이 `RECHECK` 이거나 상한이면 빠지고, 기억한 방식의 제공자는 `RECHECK` 여도 남는다.
- `BrowserReloginTest`:
  - 사이트 줄 없이 저장한 Google 만 있을 때 Google 단추로 로그인하고 사이트 줄에 방식이 남는다(rememberProvider).
  - 첫 방식이 `wrong` 이나 막힘, 단추 없음이면 둘째로 넘어가고, 앞 시도의 진행 기록은 닫는다.
  - `code`, `approval`(SETTLED), 동의, 계정 고르기(UNKNOWN), 제공자 칸 화면에서 값을 넣지 못함이면 멈춰 카드가 그 탭을 이어받고 다음 방식은 하지 않는다.
  - 최근 시도가 2번인 사이트 줄에서는 방식이 셋이어도 한 번만 시도한다. 줄 없는 사이트도 1시간 3번을 넘지 않는다.
  - 방식 사이에 사람이 쥐면 남은 방식을 하지 않고 시도 목록이 남은 결과를 돌려준다.
  - 기억한 방식만 있는 지금 사이트 줄의 다시 로그인이 그대로 된다(호환).
  - 시도 목록에 값과 주소가 없다.
- `ProviderReloginTest`(신규): 로그인 탭의 최상위 등록 도메인이 그 사이트가 아니면 제공자 단추를 누르지 않는다. 사이트 줄 스위치가 그사이 꺼지면 누르지 않는다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*' --tests 'com.bifos.assistant.connector.*'
cd backend && ./gradlew :app:test --tests 'com.bifos.assistant.browser.login.SavedLoginsTest' --tests 'com.bifos.assistant.architecture.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/ReloginOrder.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/ReloginTry.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/Relogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/SavedLoginList.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 수정 (사이트 열쇠 `key` 를 SavedLogins 에서 옮김) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 (줄 요약 읽기에 맞춤) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/ReloginOrderTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderReloginTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
