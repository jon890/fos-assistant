# Phase 01. 판단 결과의 유지 칸과 화면 스크립트의 켜짐 읽기

**Execution profile**: standard

## 목표

판단이 유지 선택(`keep`)과 유지 질문 단계(`keep_ask`)를 고르고, 화면 스크립트가 숨은 체크 상자와 스위치를 모델에 보이며 한 요소의 켜짐과 동의 낱말 확인 재료를 읽게 한다. 다음 phase 의 누르기가 이 재료만 쓴다.

**범위 외**: 실제로 누르기, 확인 창 받기, 길마다의 호출(phase 02 부터).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ7

**근거 문서**: `docs/features/browser/login-keep/spec.md`, `docs/features/browser/login-keep/design.md` 의 "판단 결과", "화면 요약", "켜고 누르는 경계" 의 동의 낱말 확인

- 판단 결과 확인은 `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgmentReader.java` 가 한다. 지금은 번호의 요소 모양이 틀리면 판단 전체를 버린다(`Rejected`). `keep` 은 설계대로 모양이 틀리면 그 칸만 null 로 둔다.
- 화면 스크립트는 `backend/core/src/main/resources/browser/login-screen.js` 이고 Java 쪽 해석은 `LoginScreenScript`(같은 패키지 `browser/login/application`)다. 명령은 `op` 로 고른다(`locate`, `focus`, `box`, `choose` 의 서명 확인 꼴을 따른다).
- `application` 패키지 바로 아래 클래스는 이미 상한 30개다(`backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRules.java` 의 `APPLICATION_SIZE_LIMIT`). 이 phase 는 `application` 에 새 클래스를 두지 않는다. 동의 낱말 확인은 순수 판정이라 `domain` 에 둔다.

## 의도 메모

- 켜짐은 화면 요약에 넣지 않는다(설계 DECISION4). 새 `keep` 명령으로 한 요소만 읽는다.
- 동의 낱말 목록은 누르기를 막는 쪽으로만 쓴다. 사이트 이름을 넣지 않는다.
- 모델 지시문에 사이트 이름과 낱말 목록을 적지 않는다.

## 작업 항목

### 1. `JudgeStage` 와 `LoginJudgment`

- `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/JudgeStage.java` 에 `KEEP_ASK`(로그인을 마친 뒤 유지 여부만 묻는 화면) 를 더한다.
- `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgment.java` 에 `Integer keep` 값을 더하고 Javadoc 에 단계마다의 뜻을 적는다. `notLogin()` 과 생성자 호출(`LoginJudgmentReader`, `AccountPicksTest`)을 맞춘다.

### 2. `LoginJudgmentReader` 의 `keep` 확인

- `credentials`, `wrong`, `rejected`, `code`, `approval` 이면 `keep` 번호의 요소가 체크 상자(`input[type=checkbox]`, `role=checkbox`, `role=switch`)일 때만 받는다. `keep_ask` 면 단추 모양(`Element.button()`, 링크는 받지 않는다)일 때만 받는다. 그 밖의 단계나 모양이 틀리면 `keep` 만 null 이고 판단은 그대로 받는다.
- `LoginScreenDigest.Element` 에 `checkbox()`(위 세 꼴) 를 더한다.

### 3. 판단 지시문 `backend/core/src/main/resources/browser/login-judge.txt`

설계 "판단 결과" 의 세 줄(아이디 저장과 동의는 keep 이 아니다, 그 선택이나 유지 질문 대화 상자에 동의, 약관, 마케팅, 혜택 알림이 함께 있으면 null, 정보 제공 동의는 consent) 과 `keep` 값, `keep_ask` 단계를 더한다. 답 예시 JSON 에도 `"keep": null` 을 둔다.

### 4. 화면 스크립트 `login-screen.js`

- 보이지 않는 `input[type=checkbox]` 라도 보이는 `label`(연결된 `for` 나 감싼 `label`)이 있으면 요소로 넣는다. 맨 위 요소 확인과 좌표는 그 `label` 로 한다.
- `ELEMENTS` 에 `[role=switch]` 를 더한다. 번호가 문서 차례라 기존 요소 번호가 밀리는지 테스트로 본다.
- `kind()` 에서 `role=checkbox`, `role=switch` 를 0 으로 둔다(입력 칸은 이미 0).
- 새 명령 `keep`: `locate` 와 같은 서명 확인 뒤 켜져 있으면 `{checked: true}` 만, 꺼져 있으면 누를 좌표 `{checked: false, x, y}` 를 돌려준다. 답의 `consent` 값에 동의 낱말 확인 재료(그 요소의 `aria-label`, `aria-labelledby` 글, 안 글, 연결 `label`, 감싼 `label` 의 글, 그리고 `dialog: true` 일 때만 가장 가까운 대화 상자 안의 보이는 글 전체)를 돌려준다. 명령에 `dialog` 값을 받아 `keep_ask` 만 대화 상자 글을 읽는다.
- 새 명령 `markKeep`: 서명이 맞는 그 요소에 `data-fos-keep` 속성을 남긴다(phase 04 원격 화면이 쓴다).

### 5. `LoginScreenScript` 의 Java 쪽

- `keep(origin, element, dialog)` 와 `markKeep(origin, element)` 식, 그 답을 읽는 `Kept(boolean ok, boolean checked, double x, double y, String consent)` 와 `kept(JsonNode, boolean top)` 를 더한다. `consent` 글은 낱말 확인에만 쓰고 `toString()` 에 내지 않는다.
- 끼워진 화면 요소의 좌표는 지금 `locate(connection, doc, element)` 처럼 `toTop` 으로 바꾼다. 다른 등록 도메인의 끼워진 화면은 요약에 없으므로 따로 막을 것은 없고, 그 사실을 주석에 적는다.
- `rank`(끼워진 화면 요소 차례)에서 체크 상자와 스위치도 0 으로 둔다.

### 6. `LoginJudge.rank` 와 `endAnswer`

`backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java` 의 `rank` 에서 `element.checkbox()` 를 0 으로 둔다. `endAnswer` 는 `KEEP_ASK` 도 끝 답으로 본다(덜어 낸 요약에서 받은 유지 질문 판단을 버리지 않는다. 누를 때는 다시 읽어 서명을 확인한다).

### 7. 동의 낱말

- `backend/core/src/main/resources/browser/consent-words.txt`: 한 줄에 낱말 하나. 한국어와 영어의 동의, 약관, 개인정보, 제공, 마케팅, 광고, 혜택, 이벤트, 수신, 소식, 뉴스레터와 그 영어(agree, consent, terms, privacy, marketing, newsletter, promotion, offers 등).
- `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/ConsentWords.java`: 목록을 읽고 `boolean mentions(String text)` 로 대소문자와 공백을 무시해 낱말이 들었는지 본다.

### 8. 테스트

- `backend/core/src/test/java/com/bifos/assistant/browser/login/domain/LoginJudgmentReaderTest.java`: 단계마다 `keep` 모양을 받는지, 모양이 틀리면 `keep` 만 null 이고 판단은 남는지, `keep_ask` 단계를 읽는지.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/domain/ConsentWordsTest.java`(신규): "로그인 상태 유지" 는 통과, "자동 로그인(마케팅 정보 수신에 동의합니다)", "Keep me signed in and send me offers" 는 걸림.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java`: `keep` 과 `markKeep` 명령 모양(`LoginScriptCommand` 로 읽는다), `kept` 답 해석, 동의 글이 `toString()` 에 나오지 않음.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeTest.java`: 링크가 많은 요약을 덜어 낼 때 체크 상자가 남는지.
- `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java`: 생성자 인자만 맞춘다.
- 실제 Chrome 합성 화면은 새 spec `web/test/browser/login-keep-script.spec.ts` 에 둔다(숨은 체크 상자와 `label`, 이미 켜진 체크, 스위치, 아이디 저장과 마케팅 체크가 함께 있는 화면, 모달 대화 상자 안 로그인 화면의 동의 재료 범위, 유지 질문 대화 상자의 글 전체). 이 phase 의 스크립트 동작을 실제로 증명하는 것은 이 spec 뿐이라 필수다. 코디네이터가 2026-12-13 `web/test/browser/**` 를 허용했다. 서버를 부르지 않으므로 `web/test/browser/playwright.pure.config.ts` 의 `PURE_SPECS` 에 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
cd .. && orch slot heavy -- pnpm --dir web test:browser:pure login-keep-script.spec.ts login-screen-script.spec.ts
```

로그인 패키지 전체를 돌리는 것은 `[role=switch]` 를 요소에 더해 번호가 밀릴 수 있는 테스트(`LoginFramesTest` 등)까지 보려는 것이다. `LoginJudgeNoSiteRulesTest` 는 지시문과 스크립트에 사이트 규칙이 없는지 본다. 새 지시문 줄이 걸리면 사이트 이름을 뺀다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/JudgeStage.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgment.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgmentReader.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/ConsentWords.java` | 신규 |
| `backend/core/src/main/resources/browser/consent-words.txt` | 신규 |
| `backend/core/src/main/resources/browser/login-judge.txt` | 수정 |
| `backend/core/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/domain/LoginJudgmentReaderTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/domain/ConsentWordsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 (코디네이터 확인 뒤) |
| `web/test/browser/login-keep-script.spec.ts` | 신규 |
| `web/test/browser/playwright.pure.config.ts` | 수정 |
