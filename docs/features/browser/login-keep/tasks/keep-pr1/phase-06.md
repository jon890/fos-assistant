# Phase 06. 답 끝 유지 안내와 기능 문서 마무리

**Execution profile**: standard

## 목표

답을 저장할 때 이 답이 결과를 전하는 실행들의 `LOGIN_KEPT` 사이트 가운데 사용자에게 처음인 사이트만 "<사이트> 로그인 상태 유지를 켜 두었어요" 한 줄로 답 끝에 붙이고 같은 트랜잭션에서 `site_notices.keep` 에 적는다.

**범위 외**: 약관 안내 줄(PR2).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "답 끝 안내 줄" 과 그 범위 표, 설계 DECISION8, DECISION9, DECISION17

- 답 저장은 `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` 의 `finish` 와 `finishCheck` 다. `finish` 는 예약 작업의 알림 요약 줄(`NoticeSummary.split`)을 떼어 낸 뒤 `transactions.execute` 안에서 답을 저장한다. 그 트랜잭션 안에서 줄을 정해 붙인다.
- `chat/turn/application` 은 클래스 29개라 `AnswerSiteNotices` 하나를 둘 수 있다.
- 범위의 실행: 새 질문, 다시 생성, 그만둔 뒤 마무리, 예약 작업, 먼저 살펴보기는 이번 실행 하나. `TurnIntent.LoginContinuation` 은 이번 실행과 `originExecutionId`. `TurnIntent.DelegationResults` 는 이번 실행과 이 turn 이 결과를 전하는 하위 작업들의 실행이다. 하위 작업들의 실행은 이미 있는 `OpenWorkInstructions.deliveredExecutions` 가 그 turn 이 전하는 결과 항목에서 읽으므로 그것을 쓰고 `chat.delivery` 는 고치지 않는다.
- 하위 작업이 낸 카드에서 `LoginContinuation.originExecutionId` 와 `LoginEntry.judgeOrigin` 이 같은 실행인지 테스트로 고정한다. 다르면 `LoginContinuation` 범위에 `judgeOrigin` 의 실행을 넣는다(설계 "켠 사실의 기록").
- 사이트 이름은 `LoginSites.name`(`backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java`)이고 이름표에 `coupang.com` 의 "쿠팡" 을 더한다. 보이는 이름 표이고 동작 분기가 아니다.

## 의도 메모

- 예약 작업 답이 "알릴 것 없음"(`[SILENT]`)이면 붙이지 않고 적지 않는다. `TaskRunStarter.NOTHING_TO_REPORT` 는 package-private 이고 `task` 가 `chat` 위 층이라 `chat.turn` 에서 참조하지 못한다. `AnswerSiteNotices` 에 같은 값의 상수를 두고, 두 값이 같은지 `app` 테스트로 고정한다.
- 먼저 살펴보기가 답을 남기지 않거나(`checked.omit()`) 알림 줄(`checked.notice()`)로 끝나면 붙이지 않고 적지 않는다.
- 중지한 turn(`cancel`)은 부르지 않는다.
- 붙인 줄은 Hermes session 기록에 없다. 웹은 `done` 사건 뒤 저장한 답을 다시 읽으므로 web 변경은 없다.

## 작업 항목

### 1. `AnswerSiteNotices`

`backend/core/src/main/java/com/bifos/assistant/chat/turn/application/AnswerSiteNotices.java`(신규): `List<String> lines(Long userId, List<Long> executionIds)` 가 그 실행들의 `LOGIN_KEPT` 사이트를 모으고 `SiteNotices.addKeep` 이 새로 더한 사이트만 줄로 만든다. 여러 사이트면 사이트마다 한 줄이다. 실행 사건을 읽는 쿼리는 `usage.execution` 의 공개 조회(새 메서드)로 둔다.

### 2. `ChatTurnLifecycle`

- `finish`: 답 글을 정한 뒤 저장 트랜잭션 안에서 범위 실행을 정하고 `lines` 를 불러 답 끝에 빈 줄 하나를 두고 더한다. `[SILENT]` 답이면 부르지 않는다. 돌려주는 `ChatTurn` 의 답 글도 붙인 글로 둔다.
- `finishCheck`: 지금은 트랜잭션 없이 답을 저장한다. `SiteNotices.addKeep` 이 `MANDATORY` 이므로 답 줄로 끝날 때 답 저장과 `lines` 호출을 `transactions.execute` 하나로 묶는다.

### 3. `LoginSites`

`NAMES` 에 `coupang.com` → "쿠팡" 을 더한다.

### 4. 기능 문서

- `docs/features/browser/login-keep/flow.md`(신규): 설계 "문서 영향" 표가 요구한 구현 흐름(유지 누르기, 유지 질문, 답 끝 안내)을 Mermaid 그림으로 둔다. 기능 문서 자리 규칙(ADR-20261206 / flow-docs)을 따른다.
- `docs/features/browser/login-keep/README.md`: `상태:` 줄을 구현 진행에 맞추고(PR2 가 남아 "구현 중"), 처음 볼 코드(`BrowserLoginDriver.keep`, `AnswerSiteNotices`, `SiteNotices`)와 구현한 흐름을 적는다. 상태를 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록(`docs/features/browser/README.md`)을 다시 만든다.
- 구현을 마치면 이 계획 폴더(`docs/features/browser/login-keep/tasks/keep-pr1/`)를 지운다.

### 5. 테스트

`backend/app/src/test/java/com/bifos/assistant/chat/LoginKeepNoticeTurnTest.java`(신규, 스프링 통합, 가짜 Hermes):

- 이번 실행에 `LOGIN_KEPT` 가 있는 대화 답 끝에 줄이 붙고 `site_notices.keep` 에 적힘.
- 같은 사이트가 다른 대화와 예약 작업 답에 다시 붙지 않음.
- 하위 작업에서 켠 유지가 "맡겼어요" 답이 아니라 결과를 전하는 답에 붙음.
- 로그인 이어 가기 답에 origin 실행의 사이트가 붙음.
- 알릴 것 없는 예약 작업 답에는 붙지 않고 적히지 않음.
- 먼저 살펴보기가 알림 줄로 끝나면 붙지 않고 적히지 않음.
- 먼저 살펴보기가 답 줄로 끝나면 줄이 붙고 적힘(`finishCheck` 의 트랜잭션).
- `AnswerSiteNotices` 의 알릴 것 없음 상수가 `TaskRunStarter.NOTHING_TO_REPORT` 와 같음.
- 간편 로그인 제공자(kakao.com)로 켠 유지는 "카카오 로그인 상태 유지를 켜 두었어요".

`backend/core/src/test/java/com/bifos/assistant/browser/login/domain/LoginSitesTest.java`(신규 또는 기존 테스트): 쿠팡 이름.

## 검증

실제 Chrome 합성 화면 테스트는 phase 01, 04 에서 돌렸고 여기서 두 폭(데스크톱, 모바일)으로 한 번 더 돈다. PR 본문에는 판단 지시문을 바꿔 `검사:전체` 라벨이 필요하다는 것과, 사람 계정 왕복이 필요한 까닭(사람이 직접 연결하는 사이트 로그인이라 묶음 문항이 그 길을 타지 않음)을 적는다.

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.chat.LoginKeepNoticeTurnTest' --tests 'com.bifos.assistant.architecture.*'
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.domain.LoginSitesTest'
orch slot heavy -- pnpm --dir web test:browser login-keep-script.spec.ts login-keep-dialog.spec.ts login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/AnswerSiteNotices.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionEventRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelTraceWriter.java` | 수정 (범위 실행의 `LOGIN_KEPT` 사이트 읽기) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/LoginKeepNoticeTurnTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/domain/LoginSitesTest.java` | 신규 |
| `docs/features/browser/login-keep/README.md` | 수정 |
| `docs/features/browser/login-keep/flow.md` | 신규 |
| `docs/features/browser/README.md` | 수정 |
| `docs/features/browser/login-keep/design.md` | 수정 (하위 작업 안 로그인 안내의 한계 개정 줄, 이슈 #1811) |
