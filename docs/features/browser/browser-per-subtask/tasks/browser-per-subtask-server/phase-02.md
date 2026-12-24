# Phase 02. 일마다 자리를 배정하고 돌려주기

**Execution profile**: deep

## 목표

일이 처음 브라우저를 청할 때 빈 자리를 배정하고, 일이 끝나면 그 자리만 비운다. 한 사람이 동시에 네 개까지 쓰고 다섯째는 5분까지 기다린다.

**범위 외**: 로그인 횟수 규칙은 phase 03, 화면을 여는 권한은 phase 04 다.

## 컨텍스트

지금 `BrowserTurns` 는 사용자마다 한 명만 쥐는 줄이고 `UserBrowserService` 는 사용자마다 한 컨테이너를 켠다. 하위 작업은 `SubtaskStatus.BROWSER_WAIT` 로 멈추고 `SubtaskScheduler` 가 다시 시작한다. 평가 사용자 전체의 한 대 제한은 `BrowserShares` 가 갖는다.

**요구사항**: REQ1, REQ3, REQ4, REQ7, REQ10, REQ11

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- 맡아 둔 자리, 사람이 가져가기, 다른 일에 화면 넘기기는 자리가 일마다 있으면 필요 없어 지운다.
- 대기 줄은 새 표에 두지 않는다. 하위 작업은 상태 칸에서 복원하고 나머지는 재기동 때 끝난다.
- 저장한 로그인, 가계부, 대화 기록은 건드리지 않는다.

## 작업 항목

### 1. 마이그레이션

`user_browser` 에 `seat_no`, `work_key`, `assigned_at`, `human_active_at` 를 더하고 유일 키를 `(user_id, seat_no)`, `(user_id, work_key)` 로 둔다. 기존 줄은 0번이다. `human_held_at`, `screen_passed_at`, `agent_control_at` 을 지운다. `agent_execution.browser_work_key`, 두 원본 줄의 로그인 진행 JSON 칸을 더한다.

### 2. 배정과 대기

`BrowserTurns` 가 전역 줄 하나에서 사용자 4개, 가족 상한, 평가 몫을 같은 잠금으로 보고 배정한다. 같은 키의 겹친 요청은 한 자리를 받는다. 사용자 한도에 걸린 요청은 건너뛰고 가장 오래 기다린 배정 가능한 요청을 고른다. 5분이 지나면 포기한다.

### 3. 켜기와 회수

배정마다 새 프로필 식별자를 만든다. 일이 끝나거나 취소되면 화면을 닫고 컨테이너를 멈춘 뒤 동작 기록을 보관 영역으로 옮기고 프로필을 지운 다음 키를 비운다. 정리하지 못한 자리는 다시 배정하지 않고 상한에 센다.

### 4. 유휴와 재기동

기한 없는 카드는 열린 화면이 없고 마지막 사람 활동부터 30분이 지나면 회수한다. 기동할 때 자리, 실행, 카드, 컨테이너를 대조하고 0번 자리의 컨테이너를 멈춘다.

### 5. 테스트

`BrowserTurnsTest` 에서 같은 키의 동시 요청, 다섯째 대기와 승격, 가족 상한, 평가 몫, 5분 경계를 본다. `UserBrowserServiceTest` 에서 회수 뒤 새 프로필과 정리 실패를 본다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.browser.*' --tests 'com.bifos.assistant.orchestration.*'
node scripts/checks/check-migration-versions.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261224031834__browser_seats.sql` | 신규 |
| `backend/core/src/main/resources/application.yml` | 수정 (가족 상한 4, 대기 5분) |
| `backend/core/src/main/java/com/bifos/assistant/browser/**/*.java` | 신규/수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/**/*.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/**/*.java` | 신규/수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
