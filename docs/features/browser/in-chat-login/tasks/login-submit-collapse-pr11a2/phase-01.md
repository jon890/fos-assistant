# Phase 01. 계약과 카드 단계, 사이트 거부 판단, 창 글 모으기

**Execution profile**: standard

## 목표

카드 상태에 `WORKING`, `REJECTED`, `RETURNED` 와 새 칸을 더하고, 판단의 `rejected` 단계와 창 글을 판단 재료로 만든다. 판단 자리 키에 누르기 차례를 넣어 누르기 앞뒤 판단을 섞지 않는다.

**범위 외**: 누르기 받기와 뒤 따라가기(phase 02), 저장과 다시 해 보기(phase 03).

## 컨텍스트

**요구사항**: REQ38

**근거 문서**: `docs/features/browser/in-chat-login/spec.md`, `docs/features/browser/in-chat-login/design.md` 의 "PR11 접힌 줄과 서버 단계", "PR11 사이트 거부의 판단"

## 의도 메모

- 판단 자리 키는 누르기 차례가 0 이면 지문 그대로 둔다. 기존 판단 테스트와 같은 키를 쓰려는 것이다.
- 사이트 문구는 가린 요약에서 꺼내고 대소문자를 무시해 쥔 값을 찾는다.

## 작업 항목

### 1. 계약과 카드 상태

`contracts/control-plane/chat.yaml` 의 `LoginCardState` 에 단계와 칸 `working`, `siteMessage`, `saved` 를 더하고 `login/retry` 설명에 받는 단계를 적는다. `LoginStep`, `LoginCardState` 를 맞춘다.

### 2. 판단 단계와 지시문

`JudgeStage.REJECTED`, `login-judge.txt` 에 `rejected` 와 `dialog` 글 설명. `LoginJudging` 이 `after_submit` 의 `rejected` 를 `REJECTED` 와 `siteMessage` 로, `first` 의 `rejected` 를 `UNKNOWN` 으로 본다. `SavedLoginFill` 의 단계 대응에 더한다.

### 3. 창 글과 판단 자리 키

`login-screen.js` 의 `digest` 가 대화 상자 글을 먼저 30개까지 모아 `dialog: true` 로 맨 앞에 둔다. `LoginScreenDigest.Text` 에 `dialog` 칸. 새 `JudgeKeys` 가 지문과 누르기 차례로 판단 자리 키를 만들고 `LoginJudging`, `LoginEndCheck`, `LoginApprovals`, `AccountPicks` 가 쓴다.

### 4. 테스트

`LoginJudgingRejectedTest`(새), `LoginScreenScriptTest`, `LoginJudgeTest`, `web/test/browser/login-screen-script.spec.ts`.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*LoginJudgingRejectedTest' --tests '*LoginScreenScriptTest' --tests '*LoginJudgeTest' --tests '*LoginJudgingTest' --tests '*LoginEndCheckTest'
pnpm --dir web test:browser login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/LoginStep.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/JudgeStage.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/JudgeKeys.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/core/src/main/resources/browser/login-judge.txt` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingRejectedTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeTest.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
| `web/test/node/handoff-login-route.test.ts` | 수정 |
