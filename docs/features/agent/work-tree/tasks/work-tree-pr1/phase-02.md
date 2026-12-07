# Phase 02. 완료한 일의 범위 넓히기와 끝난 승인

**Execution profile**: standard

## 목표

완료한 일 API 가 `before` 로 7일씩 거슬러 읽고 `to`, `earlier` 를 내며, 사람이 그만둔 승인과 만료 승인은 그만둠, 확인한 실행하지 못한 승인은 실패로 담는다. 보드의 완료 열과 대기 열이 같은 승인을 두 곳에 보이지 않게 경계를 맞춘다.

**범위 외**: 결과물 파일 `files[]`, 작업 트리 조립(다음 PR).

## 컨텍스트

**요구사항**: REQ7, REQ10

**근거 문서**: `docs/features/agent/work-tree/design.md` 의 "완료 열 넓히기(PR1)", "대기와 완료의 경계", "끝난 승인 줄의 자리", "책임과 경계" 의 `finishedwork`, `connector.approval`, `followup`, `worklog`, `usage.execution` 줄

- 서비스는 `finishedwork/application/FinishedWorkService.java`, 줄 규칙은 `FinishedItems.java` 다.
- 원본 입구는 `ClosedFollowUps`, `FinishedApprovals`, `WorkLogReads.settledWrites`, `FinishedTaskCards` 다.

## 의도 메모

- 승인 질의는 사용자 색인으로 읽고 끝난 시각 조건을 칸마다 `OR` 로 쓴다. `GREATEST` 는 MySQL 에서 칸 하나가 비면 null 이다. `RepositoryQueryMysqlTest` 에 더한다.
- 승인 묶음 열쇠는 묶음에서 가장 작은 `id` 줄의 공개 번호다. 실행한 줄, 그만둔 줄, 실행하지 못한 줄은 섞지 않는다.

## 작업 항목

### 1. 계약 `contracts/control-plane/chat.yaml` 과 변경 조각

`before` 인자, `to`, `earlier` 칸. 조각 `contracts/changes/work-tree-pr1.minor.md`.

### 2. 원본 입구가 범위 끝을 받는다

`ClosedFollowUps`, `WorkLogReads.settledWrites`, `FinishedTaskCards`(후보 대화와 확인하지 않은 실행하지 못한 승인 표시), `FinishedApprovals`(끝난 시각, 그만둠, 실패). 가장 이른 할 일 생성과 실행 시작 조회.

### 3. `FinishedWorkService`, `FinishedItems`, `FinishedWorkController`

범위 계산, `earlier`, 승인 상태와 묶음, 확인 전 카드 빼기. 오늘 뒤 `before` 는 400(`VALIDATION_FAILED`).

### 4. 웹 `web/src/lib/finished-work.ts`, `web/src/components/todo/finished-row.tsx`

확인한 결과 모름 줄의 안내를 빼고 응답 타입에 `to`, `earlier` 를 더한다.

### 5. 문서

`docs/features/chat/todo-screen/spec.md` 의 DECISION11 개정 줄, `backend/docs/adr/ADR-20261204-finished-work.md` 개정 줄.

### 6. 테스트

`FinishedWorkServiceTest`, `FinishedWorkControllerTest`, `FinishedApprovalsTest`, `RepositoryQueryMysqlTest`, 웹 node 테스트.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*FinishedWorkServiceTest' --tests '*FinishedApprovalsTest' --tests '*WorkLogPlacementTest'
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*FinishedWorkControllerTest' --tests '*FinishedItemsTest'
cd web && pnpm test:node
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/work-tree-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/finishedwork/application/FinishedWorkService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/finishedwork/application/FinishedItems.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/finishedwork/presentation/FinishedWorkController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/FinishedTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/followup/application/ClosedFollowUps.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/worklog/application/WorkLogReads.java` | 수정 |
| `web/src/lib/finished-work.ts` | 수정 |
| `web/src/components/todo/finished-row.tsx` | 수정 |
| `docs/features/chat/todo-screen/spec.md` | 수정 |
| `backend/docs/adr/ADR-20261204-finished-work.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java` | 수정 |
