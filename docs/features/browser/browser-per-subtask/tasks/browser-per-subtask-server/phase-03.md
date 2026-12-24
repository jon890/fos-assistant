# Phase 03. 작업마다 자동 로그인 세기

**Execution profile**: deep

## 목표

같은 일에서 자동 로그인은 처음 한 번, 풀리면 한 번만 더 하고 그다음은 카드로 넘긴다. 다른 일의 로그인 횟수에 막히지 않는다.

**범위 외**: 비밀번호 저장과 암호화 규칙은 바꾸지 않는다.

## 컨텍스트

`BrowserRelogin` 이 사이트마다 1시간 3번으로 세고 `ReloginGate` 가 사용자와 사이트로 합친다. 규칙은 `docs/features/browser/in-chat-login/spec.md` 의 DECISION43, DECISION88 이 갖는다.

**요구사항**: REQ5, REQ9

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- 시간당 횟수는 지운다. 일이 여럿이면 앞 일의 성공이 뒤 일을 막기 때문이다.
- 진행 상태에는 등록 도메인, 단계, 시도 식별자만 두고 로그인 값은 넣지 않는다.

## 작업 항목

### 1. 일의 로그인 진행

하위 작업 줄이나 루트 실행 줄의 JSON 칸에 사이트별 단계를 조건부로 적는다. 재시도로 만든 하위 작업은 원래 줄의 상태를 이어받는다.

### 2. 겹침 범위

`ReloginGate` 와 `BrowserLoginHold` 가 브라우저별로 막는다. 같은 사이트라도 다른 일은 함께 로그인한다.

### 3. 저장 값의 경합

입력 직전에 저장 줄의 버전을 확인하고, 틀린 비밀번호는 다시 넣지 않는다. 저장 값을 지우면 켜진 모든 자리의 그 사이트 쿠키를 지우고, 못 지운 자리는 끈다.

### 4. 테스트

`BrowserReloginTest` 에서 두 번째 풀림은 카드로 가는지, 재기동 뒤에도 같은지, 두 일의 동시 로그인을 본다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/**/*.java` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/*.java` | 신규/수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/**/*.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
