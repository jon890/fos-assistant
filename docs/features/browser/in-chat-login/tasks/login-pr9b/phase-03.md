# Phase 03. 바로 로그인의 시도와 끝을 대화의 알림 줄로 남긴다

**Execution profile**: standard

## 목표

다시 로그인 결과의 시도 목록으로 대화에 "Google 로 로그인하지 못해 카카오로 다시 해 볼게요", "Google 계정으로 LinkedIn 에 로그인했어요" 같은 알림 줄을 남긴다(스펙 REQ26, DECISION79).

**범위 외**: 시도 차례 자체(phase 02).

## 컨텍스트

**요구사항**: REQ26

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 저장한 방식으로 바로 로그인"(알림 줄은 `connector` 가 `ConversationNotices` 자리에 남기고 `browser.login` 은 시도 목록만 돌려준다)

지금 성공 알림 줄 "저장한 로그인으로 ○○에 다시 로그인했어요." 는 세 곳이 각자 만든다.

| 파일 | 자리 |
| --- | --- |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | `relogged` 의 `notice` |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/CheckoutRelogins.java` | `settle` 의 `post` |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | `notice(origin, ...)` |

`connector/handoff/application` 바로 아래 클래스는 30개라 새 클래스는 `connector/action/application`(24개)에 둔다. 세 호출 자리의 생성자 주입에 이 빈을 더하므로, 그 클래스를 직접 만드는 테스트도 고친다. `connector.handoff` 는 이미 `connector.action.application.SavedLoginAlerts` 를 쓴다.

## 의도 메모

- 알림 줄은 다시 로그인이 끝난 뒤 시도 차례대로 한 번에 남긴다. 시도마다 따로 남기려면 `browser.login` 이 위 층으로 부르는 포트가 하나 더 생긴다. 결과를 받은 뒤 남겨도 대화에서 보이는 차례와 글은 같다.
- 끝나지 않고 카드로 간 결과도 넘어간 시도의 줄은 남긴다. 사람이 카드를 보기 전에 무엇을 해 봤는지 알게 하려는 것이다.
- 사이트 자기 아이디로 끝난 줄은 지금 글("저장한 로그인으로 ○○에 다시 로그인했어요.")을 그대로 쓴다. 제공자로 끝난 줄만 "○○ 계정으로 △△에 로그인했어요." 다. 이름은 `LoginSites.name` 이다.

## 작업 항목

### 1. `connector/action/application/ReloginNotices.java`(신규)

`@Component` 빈으로 둔다(rule-70: application 바로 아래 public 클래스는 빈이어야 한다). `Relogin` 하나에서 알림 줄 목록을 만드는 메서드 하나. 넘어간 시도마다 "<앞 방식 이름>(으)로 로그인하지 못해 <다음 방식 이름>(으)로 다시 해 볼게요.", 끝이면 위 성공 줄이다. 사이트 자기 아이디의 이름은 "<사이트 이름> 아이디" 다. 조사 "로/으로" 는 받침으로 고른다(한글이 아니면 "로").

### 2. 세 호출 자리

`HandoffRelogins.relogged` 와 실패 쪽 `settle`, `CheckoutRelogins.settle`, `BrowserLoginRequester` 의 다시 로그인 결과 처리에서 `ReloginNotices` 의 줄을 차례로 남긴다. 남기지 못해도 지금처럼 결과를 바꾸지 않는다.

### 3. 이 phase 를 검증하는 테스트

- `ReloginNoticesTest`(신규, `backend/core/src/test/java/com/bifos/assistant/connector/action/application/`): 사이트 자기 아이디로 끝, 제공자로 끝, 넘어간 뒤 끝, 넘어간 뒤 카드로 간 결과의 줄과 조사.
- `HandoffReloginsTest`, `CheckoutReloginsTest`, `BrowserLoginRequesterTest`: 제공자로 끝난 결과면 그 줄이, 넘어간 시도가 있으면 그 줄이 먼저 남는다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests 'com.bifos.assistant.architecture.*'
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.connector.action.application.ReloginNoticesTest' --tests 'com.bifos.assistant.connector.handoff.application.HandoffReloginsTest' --tests 'com.bifos.assistant.connector.handoff.application.CheckoutReloginsTest' --tests 'com.bifos.assistant.connector.action.application.BrowserLoginRequesterTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ReloginNotices.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/CheckoutRelogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/ReloginNoticesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffReloginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/CheckoutReloginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
