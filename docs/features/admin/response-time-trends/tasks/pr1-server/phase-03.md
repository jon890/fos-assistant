# Phase 03. 종류, 맡긴 결과 전달, 사용자별 순번

**Execution profile**: standard

## 목표

측정한 루트 실행이 끝나면 종류를 정해 두고, 맡긴 결과가 남았으면 결과 쪽 줄의 상태로 전해진 시각을 다시 계산해 기다렸다가, 사용자 행 잠금 안에서 끝난 시각과 종류별 순번을 한 번 붙인다.

**범위 외**: 묶음 조회와 왕복 집계(phase 4).

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ5

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "종류, 결과 전달과 묶음", `docs/features/admin/response-time-trends/spec.md` DECISION10, 20, 21, 22, 26, 33, 34 와 전해지지 않는 결과의 결정(코디네이터 답을 받아 스펙에 더한다)

### 종류(`ResponseKinds`)

루트가 끝날 때 한 번 정해 `response_kind` 에 적고 바꾸지 않는다.

- 맡기기: 그 루트를 부모로 둔 맡긴 실행(`delegation_key` 있음, `login_judge` 아님, 대화 있음), 그 루트를 origin 으로 둔 하위 작업(`delegated_subtask.origin_execution_id`), 그 루트를 origin 으로 등록한 Hermes 하위 에이전트(`hermes_session_binding.origin_execution_id`) 가운데 하나라도 있다.
- 브라우저: 그 실행의 도구 사건(`TOOL_STARTED`, `TOOL_COMPLETED`) 가운데 막히지 않은(`error_type` 이 `policy_blocked` 가 아닌) 페이지 도구가 있다. 이름은 `tool_name` 과 `called_tool_name` 을 마지막 `__` 뒤 끝 이름으로 비교한다. 페이지 도구는 Control Plane 의 `browser_tab_open`, `browser_page_read`, `browser_page_act`, `browser_page_click`, `browser_page_screenshot` 와 Hermes 내장 `browser` toolset 의 페이지 도구(`hermes/docs/contract/settings-api.md` 의 목록, `browser_` 로 시작하고 탭 목록이 아닌 것)다. 원격 플러그인의 페이지 동작은 실행 사건에 실제 도구 이름이 없어 도구로 센다(코디네이터 확인).
- 도구: 그 밖의 도구 사건. 짧은 대화: 도구 사건 없음.

### 전해진 시각(`DeliveredResults`)

루트 실행 줄에 결과 키를 미리 적지 않는다. 확정할 때마다 결과 쪽 줄에서 다시 계산한다. 그래서 `response_time_delivery_json` 칸은 두지 않는다(phase 1 마이그레이션에서 뺀다).

| 결과 | 찾는 곳 | 전해진 시각 | 닫혔지만 전해지지 않음 |
| --- | --- | --- | --- |
| 맡긴 실행 `E` | `parent_execution_id = 루트`, `delegation_key` 있음, 판단 아님, `subtask_id` 없음 | 루트가 도구로 받음, 또는 루트가 끝나기 전에 전달 표시가 적힘(제출 전 실패를 도구 응답으로 돌려준 경우 등): 루트의 답 저장 시각. 다른 실행이 도구로 받음: `result_delivered_at`. 전달 묶음 항목 `DELEGATION` 이고 마지막 시도 `SUCCEEDED`: `last_attempt_finished_at` | `CANCELLED`, 또는 루트가 끝난 뒤 `result_delivered_at` 이 적혔는데 위가 아님 |
| 하위 에이전트 `N` | `origin_execution_id = 루트`, `wake_eligible` | 전달 묶음 항목 `NATIVE_DELEGATION` 이 `SUCCEEDED` | `result_delivered_at` 이나 `stopped_at` 이 있는데 위가 아님 |
| 일 `W` | `delegated_subtask.origin_execution_id = 루트` 의 `work_id` | `receiveInAnswer` 로 받은 실행이 루트면(맡길 때 기다려 받음) 루트의 답 저장 시각, 다른 실행이면 하위 작업 실행의 `result_delivered_at`. 전달 묶음 항목 `WORK` 가 `SUCCEEDED` 면 `last_attempt_finished_at` | 일을 그만둠, 결과 없이 닫힘 |

- 전달 묶음 항목은 `result_delivery.items_json` 안에 있다(`{"version":1,"items":[{"source":..,"resultKey":..}]}`). 그 대화의 묶음 줄을 읽어 Java 에서 파싱하고 `(source, resultKey)` 로 정확히 맞춘다. 키가 앞부분만 겹치는 경우(1 과 12)를 테스트로 고정한다.
- 전달 시도가 도는 중(`RUNNING`)이면 아직 기다린다. 실패나 중지 시도는 다시 전달할 수 있어 기다린다.
- 루트가 끝난 뒤 24시간(`NativeDelegationResultSource.HORIZON` 과 같은 값)이 지나도 전해지지 않은 결과는 닫힌 것으로 본다. 끝 소식이 오지 않는 결과도 이 기한으로 닫힌다.
- 닫혔지만 전해지지 않은 결과가 있을 때의 처리는 사용자 결정을 따른다(답을 받기 전까지 이 칸의 동작은 구현하지 않고 기다린다).

### 확정(`ResponseTimeLedger.settle(rootId)`)

- `AppUserRepository.findByIdForUpdate` 로 사용자 행을 잠근다. 측정한 `CHAT` 루트가 끝났고 순번이 없을 때만 한다.
- 실패와 중지는 그 turn 의 끝난 시각, 성공은 답 저장 시각과 모든 결과의 전해진 시각 가운데 늦은 것이 끝난 시각이다. 끝난 시각이 그 사용자와 종류의 마지막 순번 끝난 시각보다 앞서면 그 값으로 올린다(순번 순서와 날짜가 어긋나지 않게).
- 순번은 사용자와 종류 안의 최대값 + 1, 모델 단계가 있으면 단계 안에서도 따로 붙인다. 두 순번 색인은 유일 색인이다.
- 부르는 곳: 측정한 turn 이 끝날 때(`ChatTurnRunner.runTurn` 의 finally 가 부르는 `TurnResponseTimes.end`), 그리고 phase 4 의 작업이 결과를 기다리는 실행과 끝났는데 순번이 없는 실행(기동 정리 등)을 몇 초마다, 마지막으로 본 번호 뒤부터 돌아가며 다시 본다. 결과 전달 경로에는 훅을 두지 않는다.

## 의도 메모

- 결과 쪽 상태를 다시 계산하면 위임을 만드는 곳과 전달하는 곳을 고치지 않아도 되고, 전달 없이 닫히는 길이 늘어도 표만 고치면 된다. 루트가 끝난 뒤 생긴 하위 작업 실행도 일(W) 단위로 세므로 빠지지 않는다.
- 손자 위임은 루트가 바로 맡긴 것이 아니라 세지 않는다.

## 작업 항목

### 1. `usage/responsetime/domain/ResponseKind`, `ResultState`

### 2. `usage/responsetime/application/ResponseKinds`, `DeliveredResults`

쿼리는 `usage/responsetime/infra/ResponseTimeQueries`(native). `orchestration`, `chat` 패키지의 저장소는 부르지 않는다(층 순서상 `usage` 가 아래다). 표 이름으로 읽는다.

### 3. `usage/responsetime/application/ResponseTimeLedger`

### 4. turn 이 끝날 때 확정(`TurnResponseTimes.end`)

### 5. 테스트

- `ResponseTimeLedgerTest`(app, 통합): 루트가 맡길 때 기다려 받은 일(`receiveInAnswer`)은 답 저장 시각에 끝난다. 전달 묶음 키 1 과 12 를 헷갈리지 않는다. 결과 두 건이 따로 전해지면 두 번째 때 순번이 붙고 끝난 시각이 두 번째 전달 시각이다. 루트가 끝나기 전에 이미 전해진 결과(다른 실행이 도구로 받음)도 시각이 맞다. 전달 시도가 도는 중이면 기다린다. 부모가 실패하면 기다리지 않는다. 판단 자식은 맡기기가 아니다. 루트가 끝난 뒤 실행이 생긴 하위 작업도 기다린다. 늦게 끝난 실행은 앞 순번을 바꾸지 않는다. 같은 사용자의 확정 둘은 한쪽이 잠금을 쥔 동안 다른 쪽이 기다린다(래치로 확인). 단계 순번은 단계 안에서만 이어진다. 평가 측정(`EVAL`)은 순번을 받지 않는다.
- `ResponseKindsTest`(app, 통합): 브라우저와 다른 도구는 브라우저, 웹 검색만은 도구, 맡기기와 브라우저는 맡긴 큰 작업, 중계 도구로 부른 브라우저 도구는 브라우저, `mcp__<서버>__browser_page_read` 꼴도 브라우저, 막힌 브라우저 호출과 탭 목록만 본 것은 브라우저가 아니다. 대화를 지운 뒤에도 같다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*ResponseTimeLedgerTest' --tests '*ResponseKindsTest' :app:archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/ResponseKind.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/ResultState.java` | 신규 (결과 상태와 확정 규칙) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseKinds.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/DeliveredResults.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeLedger.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeQueries.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/SettleRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ToolUseRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResultRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/DeliveryRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/SqlInstants.java` | 신규 (H2 와 MySQL 의 시각 값을 Instant 로) |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/TurnResponseTimes.java` | 수정 (끝날 때 확정) |
| `backend/core/src/main/resources/db/migration/V20261206142757__agent_execution_response_time.sql` | 수정 (미확정 색인을 조회 모양에 맞춤) |
| `backend/docs/data-schema.md` | 수정 (미확정 색인) |
| `backend/core/src/test/java/com/bifos/assistant/usage/responsetime/application/DeliveredResultsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeRows.java` | 신규 (테스트 줄 도우미) |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeLedgerTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseKindsTest.java` | 신규 |
| `docs/features/admin/response-time-trends/design.md` | 수정 (결과 쪽 상태로 다시 계산, 원격 플러그인 브라우저) |
| `docs/features/admin/response-time-trends/spec.md` | 수정 (REQ2, REQ4, DECISION20) |
| `docs/features/admin/response-time-trends/tasks/pr1-server/phase-01.md` | 수정 (색인) |
| `docs/features/admin/response-time-trends/tasks/pr1-server/phase-04.md` | 수정 (색인) |
| `docs/features/admin/response-time-trends/tasks/pr1-server/index.json` | 수정 (current_phase) |
