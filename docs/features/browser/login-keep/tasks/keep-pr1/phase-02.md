# Phase 02. 유지 누르기와 카드, 다시 로그인의 로그인 화면

**Execution profile**: standard

## 목표

서버가 경계를 지난 유지 선택만 누르고, 누른 뒤 뜬 확인 창을 서버 길 규칙대로 다루며, 카드와 저장한 로그인의 값 넣기(`LoginFill`)가 넣기 전에 켜고 제출 직전에 다시 읽어 켠 사이트를 진행 기록에 남긴다.

**범위 외**: 승인 화면과 유지 질문(phase 03), 원격 화면(phase 04), 켠 사실을 실행 사건으로 적기(phase 05).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ7

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "켜고 누르는 경계", "유지 누르기의 확인 창"(서버 길), "길마다 켜는 자리" 의 `LoginFill` 줄과 설계 DECISION14, DECISION15

- `application` 패키지에 새 클래스를 두지 않는다(상한 30). 누르기 흐름은 이미 모든 길이 주입받는 `BrowserLoginDriver` 에 둔다. `BrowserLoginDriver` 는 `LoginJudging` 을 모르므로 순환이 생기지 않는다.
- 지금 `BrowserLoginDriver.onTab` 연결은 사건을 받지 않는다. 확인 창은 같은 탭에 따로 붙은 연결(`CdpConnector.connect` 와 `Page.enable`, `LoginSubmitWatch.dialogs` 꼴)에서 받는다.
- 카드 흐름의 창 받기(`LoginSubmitWatch.dialog`)는 `WORKING` 동안 `alert` 을 닫고 글을 적는다. 유지 누르는 중에는 그 받기가 창을 적지도 닫지도 않아야 한다.
- 실제 연결(`backend/core/src/main/java/com/bifos/assistant/browser/infra/WebSocketCdpConnector.java`)은 명령마다 10초 응답 제한이 있다.

## 의도 메모

- 누르기 응답은 응답, 창 열림 사건, 2초 중 먼저 오는 쪽에서 기다림을 끝낸다. 서버 길은 공유 연결이라 시간 제한으로 끝나도 연결을 닫지 않는다(설계 "누르기 응답 기다림").
- 유지 누르기나 제출 직전 다시 읽기의 예외는 켜지 않은 것으로 보고 값 넣기와 제출을 그대로 한다. 넣은 칸을 비우지 않는다(설계 DECISION15).
- 창의 글은 읽지도 적지도 않는다.
- 켠 사이트에는 서버가 직접 눌러 켠 것만 더한다. 이미 켜져 있던 선택은 누르지 않고 켠 사이트에도 더하지 않는다(스펙 REQ3, DECISION11 의 "실제로 켰을 때만", 설계 "답 끝 안내 줄" 의 예약 작업 문단). `driver.keep` 은 이미 켜짐, 눌러 켬, 켜지 못함을 나눠 돌려준다.
- `keeping` 은 누르기를 마친 뒤 바로 내리지 않는다. 카드 흐름 창 받기의 사건 스레드가 늦게 받은 창을 사이트 거부 글로 적지 않게, 유지 누르기의 창 받기가 연 창이 닫힘 사건(`Page.javascriptDialogClosed`)을 받을 때까지(창이 없었으면 바로) 둔다.

## 작업 항목

### 1. `LoginEntry`

`backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` 에 켠 사이트 집합(`keptSites`, 등록 도메인 순서 유지)과 유지 누르는 중 표시(`volatile boolean keeping`) 를 더한다. `wipe()` 는 켠 사이트를 지우지 않는다(값이 아니고 끝날 때 쓴다).

### 2. `BrowserLoginDriver.keep`

`backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` 에 package-private `keep(...)` 을 둔다. 입력은 연결, 진행 기록, 판단 결과(`JudgeSlot.Result`), 지금 요약, 흐름 조건이 맞는지, 대화 상자 글을 볼지(`keep_ask`)다. 결과는 켰는가(이미 켜짐 포함)다.

1. 경계 1부터 3: 값을 넣는 탭(`entry.working()`), 최상위 `https`, 최상위 등록 도메인이 `entry.workingSite()` 이고 로그인을 막는 사이트가 아님, 판단 문서와 같은 문서이거나 서명이 하나만 맞는 요소로 옮김(`LoginFill.find` 와 같은 규칙. `find` 를 package-private static 으로 열어 함께 쓴다), 요소 모양.
2. `LoginScreenScript.keep` 으로 켜짐과 동의 재료를 읽는다. 켜져 있으면 누르지 않고 참. 동의 낱말(`ConsentWords.mentions`)이면 거짓.
3. 창 받기 연결을 붙이고 `entry.keeping = true` 를 둔 뒤 좌표를 누른다(`Input.dispatchMouseEvent` 둘). 응답, `Page.javascriptDialogOpening`, 2초 중 먼저 오는 쪽까지 기다린다. 창이 뜨면 `alert` 은 `accept: true`, `confirm` 과 `prompt` 는 `accept: false` 로 닫는다.
4. 같은 명령으로 다시 읽어 켜짐을 정한다. 마치면 `keeping = false` 와 창 받기 연결을 닫는다(`finally`).
5. 한 문서에서 한 번만 해 본다. 진행 기록에 해 본 문서의 `timeOrigin` 과 요소 번호를 둔다.

### 3. `LoginSubmitWatch.dialog`

`entry.keeping` 이면 그 사건을 적지도 닫지도 않고 돌아간다. 표시가 없을 때는 지금 그대로다.

### 4. `LoginFill.fill`

- 요소를 고르고 경계(`allowed`)를 지난 뒤, 값 넣기 `try` 앞에서 판단의 `keep` 이 있고 단계가 `CREDENTIALS`, `WRONG`, `REJECTED`, `CODE` 면 `driver.keep(...)` 을 자기 `try/catch` 로 부른다.
- 값을 다 넣은 뒤 제출 직전에 켜짐을 다시 읽는다(따로 `try/catch`). 그때 켜져 있으면 `entry.keptSites` 에 그 화면의 등록 도메인(간편 로그인 계정 탭이면 제공자 사이트)을 더한다. 꺼졌거나 예외면 더하지 않고 제출한다.
- `LoginFill` 의 생성자 의존이 바뀌지 않으면 `LoginFillTest` 의 조립만 맞춘다.

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java`: 꺼진 유지 체크를 누르고 제출, 이미 켜진 체크는 누르지 않음, 동의 낱말 체크는 누르지 않음, 다른 등록 도메인 문서면 누르지 않음, 유지 누르기 예외와 제출 직전 읽기 예외에도 값을 넣고 제출하며 칸을 비우지 않고 켠 사이트가 비어 있음, 제출 단추 없는 화면에서 유지를 켠 뒤에도 Enter 가 마지막 칸에 감, 제출 직전 꺼져 있으면 켠 사이트에 없음.
- `LoginFillTest` 더: 인증번호 단계(`CODE`)의 기기 기억을 켬, 간편 로그인 계정 탭에서 켠 사이트가 제공자 등록 도메인, 같은 문서에서 두 번째 넣기는 다시 누르지 않음, 이미 켜진 체크는 켠 사이트에 없음.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginDialogsTest.java`: `keeping` 동안 카드 흐름의 창 받기가 창을 적지도 닫지도 않음.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java`: 누른 뒤 `confirm` 사건이 오면 `accept: false` 로 닫고 다시 읽음, 마우스 응답을 돌려주지 않는 가짜 연결에서 2초 제한으로 끝나 켜지 않은 것으로 보고 연결을 닫지 않음, `alert` 을 닫은 뒤 켜져 있으면 켠 것으로 봄. 시계 대신 짧은 제한 값을 주입할 수 있게 해 테스트가 2초를 기다리지 않게 한다(rule-60).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginSubmitWatch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginDialogsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
