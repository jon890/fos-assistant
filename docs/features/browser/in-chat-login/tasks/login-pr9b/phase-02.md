# Phase 02. 저장한 방식 차례로 바로 로그인한다

**Execution profile**: standard

## 목표

다시 로그인(`BrowserRelogin`)이 그 사이트 줄 하나만 쓰던 것을, 멈춘 탭의 판단이 찾은 방식(사이트 자체 아이디, 화면의 간편 로그인 제공자) 가운데 저장한 로그인이 있는 것을 차례로 3번까지 해 보게 넓힌다. 그 사이트의 저장 줄이 없어도 저장한 제공자가 화면에 있으면 묻지 않고 그 제공자로 로그인한다(스펙 DECISION78, DECISION79, DECISION88, 설계 DECISION46).

**범위 외**: 알림 줄 남기기(phase 03). 동의와 계정 고르기 화면에서 서버가 누르는 일과 그 카드 단계(PR9b3). 이 phase 에서 동의, 계정 고르기 화면은 "멈추고 지금 카드" 로 간다.

## 컨텍스트

**요구사항**: REQ26

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 저장한 방식으로 바로 로그인", "PR9 동의와 계정 고르기" 의 처음 쓰는 조합, "실패와 일관성" 의 바로 로그인의 경합

지금 흐름: `BrowserRelogin.attemptChecked` 가 사이트 줄(`SavedLogins.target`)이 없으면 바로 건너뛰고, 자리(`ReloginGate.seat`)를 잡은 뒤 `seated` 에서 상한과 경계를 보고 멈춘 탭을 판단(`SavedLoginFill.judgeNow`)한다. 줄에 간편 로그인 방식이 있으면 `ProviderRelogin.attempt`, 없으면 `drive` 로 저장값을 넣는다. `ProviderRelogin` 은 판단의 제공자 단추 가운데 기억한 방식과 같은 제공자 단추를 `ProviderSteps.press` 로 누르고, 계정 로그인 탭에 제공자 줄의 저장값을 넣는다(`ProviderSteps.account` 가 `SavedLoginFill.provider` 를 부르고 제공자 줄의 시도를 센다).

`browser/login/application` 바로 아래 클래스는 이미 30개(패키지 클래스 상한)다. 새 클래스는 `browser/login/domain`(차례를 정하는 순수 규칙)이나 `application/dto`(결과 모양)에 둔다.

## 의도 메모

- 방식 사이에는 지금 시도의 진행 기록을 `BrowserLogins.discard` 로 닫고(팝업과 칸 비우기 포함) 멈춘 탭 주소로 새 로그인 탭을 연다. 설계의 "로그인 탭을 처음 주소로 다시 연다" 와 같은 결과이고, 판단 자리(`JudgeSlot` 20번)와 간편 로그인 진행이 시도마다 새로 시작한다.
- 마지막 시도가 다음 방식으로 넘어갈 실패(틀림, 막힘, 단추 없음)로 끝났고 남은 방식이 없으면 지금처럼 그 시도의 결과로 끝낸다(틀림이면 진행 기록을 맡겨 카드가 이어받는다). 앞 시도들의 탭은 닫는다.
- 제공자 쪽 로그인 화면에 넣을 저장값이 없어(기억한 방식만 있고 제공자 세션이 끝남) 칸 화면에 머문 시도도 다음 방식으로 넘어간다. 승인 요청이 쌓이거나 다른 계정으로 겹쳐 로그인할 위험이 없는 화면이라 DECISION79 의 "다른 방식으로 다시 해 본다" 를 따른다.
- 동의 화면과 계정 고르기는 판단 단계 `consent`, `account` 로 오고 지금 `stepOf` 가 `UNKNOWN` 으로 바꿔 멈춘다. 서버는 그 화면의 단추를 누르지 않는다(처음 쓰는 조합이어도 사이트 화면의 제공자 단추만 누른다).

## 작업 항목

### 1. `browser/login/domain/ReloginOrder.java`(신규)

방식 후보와 차례를 정하는 순수 규칙이다. 입력은 사이트 줄의 요약(있는가, 스위치, 쓸 수 있는가, 자기 값이 있는가, 기억한 방식, 마지막 사용 시각), 판단이 찾은 제공자 단추 목록(`OfferedProvider` 의 글과 `site`), 제공자 등록 도메인마다의 줄 요약이다. 출력은 차례대로 둔 방식 목록(최대 3개)이다.

- 후보: 사이트 자기 아이디(사이트 줄이 쓸 수 있고 값이 있으며 판단이 아이디나 비밀번호 칸을 골랐을 때), 제공자(그 제공자 줄이 쓸 수 있고 값이 있거나, 사이트 줄의 기억한 방식이 같은 제공자일 때. 제공자 줄이 있는데 스위치가 꺼졌거나 `RECHECK` 이거나 1시간 상한에 닿았으면 넣지 않는다. 막는 사이트인 제공자는 넣지 않는다).
- 차례: 사이트 줄의 기억한 방식(`login_method`)이 먼저, 그다음은 각 줄의 `last_used_at` 이 늦은 차례, 사용 기록이 없는 후보는 뒤다. 같은 방식은 한 번이다.
- 사이트 줄이 있고 스위치가 꺼졌으면 빈 목록이다(카드로 간다).

### 2. `SavedLogins` 에 후보 요약 읽기

`SavedLogins` 에 사이트 줄과 제공자 줄들의 값 없는 요약을 읽는 메서드를 더한다. 값을 풀지 않는다. 쓸 수 있는가의 판정은 지금 `ready` 와 시도 상한(`BrowserRelogin.MAX_ATTEMPTS`)을 쓴다. `SavedLogins.java` 는 지금 500줄(파일 길이 상한)이다. 요약 모양은 `application/dto` 의 record 로 두고, 더한 줄만큼 `SavedLogins` 의 정적 도우미(기록 목록 만들기 `history`, 주소 만들기 `url`)를 그 쓰임에 맞는 dto 나 `domain` 으로 옮겨 500줄 안에 둔다. 테스트 `backend/app/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` 에 요약 읽기 사례를 더한다.

### 3. `BrowserRelogin` 의 차례 돌기

- `attemptChecked`: 사이트 줄이 없어도 `SavedLogins.anyReady` 가 참이면 이어 간다. 사이트 줄이 있고 스위치가 꺼졌으면 건너뛴다.
- `seated`: 사이트 시도 상한은 사이트 줄이 있으면 그 줄의 최근 시도, 없으면 메모리의 (사용자, 사이트) 표(1시간)로 본다. 같은 실행의 두 번째 시도 막기(`origins`)는 그대로 둔다. 멈춘 탭 판단 뒤 `ReloginOrder` 로 후보를 정하고, 없으면 건너뛴다.
- 시도마다 사이트 쪽 시도를 센다(줄이 있으면 `markAttempt`, 없으면 메모리 표). 사이트 자기 아이디는 지금 `drive` 로, 제공자는 `ProviderRelogin` 으로 한다.
- 시도 결과 분류: 끝이면 성공, 사이트 쪽 `WRONG` 이나 제공자 쪽 판단의 `blocked` 또는 `wrong`, 단추를 못 찾음, 제공자 칸 화면에 넣을 값이 없음이면 다음 방식, 그 밖(인증번호, 승인, 보안문자, 동의, 계정 고르기, 끝 확인 실패 `SETTLED`, 알 수 없음)은 멈추고 그 시도의 진행 기록을 카드에 맡긴다. 마지막 판단은 진행 기록의 `shown` 에 있다.
- 사이트 줄이 없거나 기억한 방식이 다른 제공자로 끝나면 `SavedLogins.rememberProvider` 로 사이트 줄에 방식을 남긴다(지금 PR7 길).
- `Relogin` 에 시도 목록(`dto/ReloginTry`: 방식 종류, 제공자 등록 도메인이나 사이트, 결과)을 더한다. 값과 주소는 담지 않는다. `withoutTab` 과 `skipped`, `blocked` 도 맞춘다.

### 4. `ProviderRelogin` 을 방식 하나의 시도로

`attempt` 가 사이트 줄의 기억한 방식 대신 고른 제공자 후보(`LoginMethod.Option`)를 받게 바꾼다. 누르기 전에 새 로그인 탭의 최상위 등록 도메인이 그 사이트인지 본다(처음 쓰는 조합에서 사이트 화면의 제공자 단추만 누르는 경계). 시도 기록은 사이트 줄이 있을 때만 사이트 줄에 남긴다. `BrowserRelogin.java` 가 500줄을 넘지 않게 결과 분류를 `ProviderRelogin` 쪽에 둘 수 있다.

### 5. 이 phase 를 검증하는 테스트

- `ReloginOrderTest`(신규, `backend/core/src/test/java/com/bifos/assistant/browser/login/`): 기억한 방식이 먼저, 그다음 최근 사용 차례. 넷째 후보는 빠진다. 제공자 줄의 스위치 꺼짐, `RECHECK`, 상한, 막는 사이트는 빠진다. 사이트 줄 스위치가 꺼지면 빈 목록. 값 없이 기억한 방식만 있는 제공자는 들어간다.
- `BrowserReloginTest`: 사이트 줄 없이 저장한 Google 만 있을 때 Google 단추로 로그인하고 사이트 줄에 방식이 남는다. 첫 방식이 `wrong` 이면 둘째로 넘어가고, `code`, `approval`, `consent`, `account`, `SETTLED` 이면 멈춰 카드가 그 탭을 이어받는다. 3번 뒤에는 시도하지 않는다. 사이트 줄이 없는 사이트도 1시간 3번을 넘지 않는다. 시도 목록이 결과에 담긴다.
- `ProviderReloginTest`(신규 또는 `BrowserReloginTest` 안의 절): 로그인 탭의 최상위 등록 도메인이 그 사이트가 아니면 제공자 단추를 누르지 않는다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/ReloginOrder.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/ReloginTry.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/Relogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/ReloginOrderTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderReloginTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 (`Relogin` 생성자가 바뀌면) |
