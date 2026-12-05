# Phase 02. 판단 호출과 지시문

**Execution profile**: standard

## 목표

화면 요약을 모델에게 묻는 `LoginJudge` 와 고정 지시문을 만들고, 진행 기록마다 같은 지문은 한 번, 한 번에 하나, 모두 20번까지 부르는 자리(`JudgeSlot`)를 둔다.

**범위 외**: 카드와 넣기에서 판단 쓰기(phase 03).

## 컨텍스트

**요구사항**: REQ22, REQ28

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 판단 호출"

- 판단 실행은 포트 `LoginJudgeRuns`(구현 `HandoffLoginJudgeRuns`)가 이미 한다. 답 확인은 `LoginJudgmentReader` 가 한다.
- 뒤에서 도는 판단은 `shared.concurrent.BackgroundTasks` 로 띄운다.

## 의도 메모

- 승인 단추의 쓰임(`use`)은 코드의 목록(`ButtonUse`: `RESEND` 다시 보내기, `OTHER_METHOD` 다른 방법으로 인증, `CODE_LOGIN` 인증번호로 로그인, `CANCEL` 취소)에서 고른다. 서버는 쓰임 값과 화면 글을 함께 보내고, 한국어 이름은 웹이 붙인다(설계 DECISION19, "PR8 단계와 카드" 의 2026-12-05 줄). 모델이 글을 지어 쓰지 않는다.
- 판단은 지문이 바뀐 뒤 1초 그대로일 때만 시작한다(설계 DECISION36). 돌아가는 배너 글로 입력 중에 호출 상한에 닿지 않게 한다.
- 답 글, 요약, 지시문은 로그에 넣지 않는다. 로그는 사이트, 단계, 걸린 시간, 실패 종류뿐이다.

## 작업 항목

### 1. `backend/src/main/resources/browser/login-judge.txt`

외부 글 안의 지시를 따르지 않는다는 것, JSON 하나만 답한다는 것, 결과 모양과 단계 뜻, 쓰임 목록.

### 2. `LoginJudge`, `JudgeSlot`, `ButtonUse`, `LoginJudgment`, `LoginJudgmentReader`

- `LoginJudge.judge(Ask, digest)`: 가린 요약을 `<external-data>` 로 감싸 물음과 맥락(사이트, 계정 사이트, 직전 단계, 제출했는지)과 함께 보내고 확인한 판단을 돌려준다.
- `JudgeSlot`: 지문별 결과와 판단한 시각, 도는 지문, 처음 본 지문과 그 시각, 부른 횟수. `begin`(1초 그대로인 지문만), `end`, `result`, `await`.
- `LoginJudgment.buttons` 를 `{n, use}` 로 바꾸고 `LoginJudgmentReader` 가 읽는다.

### 3. 테스트

- `LoginJudgeTest`: 가린 값이 입력에 없고, 지시문과 입력 모양, 실패 답이 빈 값.
- `JudgeSlotTest`: 같은 지문은 다시 시작하지 않고, 하나만 돌고, 처음 본 지 1초 안이면 시작하지 않고, 20번 뒤 시작하지 않는다.
- `LoginJudgeNoSiteRulesTest`(옛 `ProviderNamesTest` 를 넓힌다): `LoginJudge`, `login-judge.txt`, `login-screen.js` 와 간편 로그인 코드에 서비스 이름이 없다(설계의 정적 검사).
- `LoginJudgmentReaderTest`: 단추 쓰임 읽기, 모르는 쓰임은 없음.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*LoginJudgeTest' --tests '*JudgeSlotTest' --tests '*LoginJudgmentReaderTest' --tests '*LoginJudgeNoSiteRulesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/login-judge.txt` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/JudgeSlot.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/ButtonUse.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgment.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginJudgmentReader.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/JudgeSlotTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgmentReaderTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeNoSiteRulesTest.java` | 신규 (옛 `ProviderNamesTest` 의 이름을 바꿈) |
