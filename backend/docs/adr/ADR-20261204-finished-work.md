## ADR-20261204 / finished-work: 완료한 일은 저장하지 않고 네 기록을 읽어 새 최상위 패키지 finishedwork 가 모은다

- **status**: `accepted`
- Date: 2026-12-04
- **decision-type**: `architecture`
- **areas**: `data`
- **개정**: 2026-12-07, [작업 트리 설계](../../../docs/features/agent/work-tree/design.md) 의 "완료 열 넓히기(PR1)". 범위를 오늘을 포함한 7일에 더해 `before` 로 7일씩 거슬러 읽고(`to`, `earlier` 칸), 사람이 그만두거나 만료된 승인과 사람이 확인한 실행하지 못한 승인도 담는다. 확인을 기다리는 승인(확인하지 않은 결과 모름, 넘기기가 열린 줄)은 작업 보드의 대기 열 몫이라 담지 않는다. 저장하지 않는다는 결정은 그대로다
- **개정**: 2026-12-26, [할 일 화면 스펙](../../../docs/features/chat/todo-screen/spec.md) DECISION25. "비서가 한 일" 줄은 그 쓰기를 한 답의 첫 문장과 부탁한 말도 읽는다. 저장하지 않고 요청마다 주인의 지우지 않은 대화에서만 푼다
- **현재 규칙의 원본**: [할 일 화면 스펙](../../../docs/features/chat/todo-screen/spec.md)(REQ3, REQ4, DECISION14), 구조는 같은 폴더 [`design.md`](../../../docs/features/chat/todo-screen/design.md) 의 "완료한 일 응답(PR1)" 과 "줄이 되는 것과 되지 않는 것(PR1)", 코드는 `finishedwork.application.FinishedWorkService` 와 `FinishedItems`

### 결정

**"할 일" 화면의 완료한 일(최근 7일)은 새로 저장하지 않는다.** 이미 상태와 끝난 시각이 있는 네 기록을 요청마다 읽어 한 목록으로 만든다.

| 원본 | 읽는 입구 |
| --- | --- |
| 닫은 할 일 | `followup.application.service.ClosedFollowUps` |
| 맡긴 일 카드와 일 카드 | `connector.handoff.application.FinishedTaskCards`. 대화의 카드 응답과 같은 계산(`DelegatedTaskCards`)을 대화마다 부른다 |
| 끝난 승인 줄 | `connector.approval.application.FinishedApprovals` |
| 결과가 찬 쓰기 작업 기록 | `worklog.application.WorkLogReads` |

모으고 줄로 바꾸는 일은 새 최상위 패키지 `finishedwork` 가 한다. 층 순서에서 `task` 와 `attention` 사이다. 원본 모듈은 `finishedwork` 를 모른다.

### 맥락

사용자는 맡기거나 챙기거나 승인하거나 시킨 일을 한 주 단위로 돌아보길 바랐다(스펙 DECISION5, DECISION18). 네 기록에는 이미 상태와 끝난 시각이 있다.
테이블은 늘리지 않는다(사용자 결정 2026-11-01).

### 대안 기각

- **끝난 일을 사건 테이블에 쌓는다**: 맡긴 일 카드의 상태 계산이 대화 응답과 사건 테이블 두 벌이 되어 대화의 카드와 어긋날 수 있다. 테이블을 늘리지 않는 규칙에도 어긋난다
- **`attention` 에 둔다**: 층 위치는 맞지만 `attention` 은 지금 화면의 판정이라는 다른 일을 갖고 그 화면은 지웠다. 지표가 읽는 판정 층에 화면 전용 조회가 붙는다
- **`followup` 에 둔다**: `followup` 은 `connector` 아래라 맡긴 일과 승인을 읽지 못한다

### 영향

- 질의 수는 최근 대화 수에 비례한다(카드 계산을 대화마다 부른다). 지난 대화 정리 뒤에는 기본 대화 하나다
- 끝난 시각 칸에 색인이 없는 원본은 만든 시각 색인으로 7일 더 넓혀 읽는다. 그보다 오래 걸린 일은 빠지고, 배포 뒤 운영 실측으로 빠지는 줄이 없는지 확인한다

### 확인

- `backend/app/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java`, `FinishedWorkControllerTest.java`
- `backend/app/src/test/java/com/bifos/assistant/connector/handoff/FinishedTaskCardsTest.java`
- `backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRulesTest.java`(층 순서 `TopLevelPackageOrder` 의 `finishedwork` 자리)
