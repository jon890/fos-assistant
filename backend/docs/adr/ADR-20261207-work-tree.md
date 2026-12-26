## ADR-20261207 / work-tree: 작업 트리는 저장하지 않고 새 최상위 패키지 worktree 가 읽을 때마다 지금 기록에서 조립한다

- **status**: `accepted`
- Date: 2026-12-07
- **decision-type**: `architecture`
- **areas**: `data`, `security`
- **현재 규칙의 원본**: [작업 트리 스펙](../../../docs/features/agent/work-tree/spec.md)(DECISION1, DECISION2, DECISION8, DECISION9), 구조는 같은 폴더 [`design.md`](../../../docs/features/agent/work-tree/design.md) 의 "작업이 되는 것과 열", "매 실행 구역(PR1)", "조회 도구(PR1)", 코드는 `worktree.application.WorkTreeService` 와 `WorkTreeItems`

### 결정

**사용자의 작업 보드(대기, 진행 중)는 새로 저장하지 않는다.** 이미 상태와 시각이 있는 기록을 요청마다 읽어 작업 목록을 만든다. 완료 열은 완료한 일([ADR-20261204 / finished-work](ADR-20261204-finished-work.md))을 범위 인자로 넓혀 그대로 쓴다.

| 원본 | 읽는 입구 |
| --- | --- |
| 맡긴 일 카드와 일 카드 | `connector.handoff.application.FinishedTaskCards`. 후보 대화에 기본 대화와 기다리는 줄의 대화를 더한다 |
| 기다리는 승인 줄과 넘기기 | `connector.approval.application.WaitingApprovals` |
| 열린 할 일 | `followup.application.service.FollowUpService.openAndProposedOf` 의 `OPEN` |
| 기본 대화의 답하지 않은 선택 카드 | `chat.reply.application.OpenAsks.since`(최근 24시간) |

모으고 열을 정하는 일은 새 최상위 패키지 `worktree` 가 한다. 층 순서에서 `finishedwork` 와 `attention` 사이다. 원본 모듈은 `worktree` 를 모른다. 승인을 묶는 열쇠는 완료한 일과 같은 `connector.action.domain.ApprovalGroupKey` 한 벌이라, 대기 승인이 완료되면 같은 갈래에 든다.

비서에게는 루트 turn 의 turn 전용 지시(지침 지문을 뜬 뒤)에 대기와 진행 중 작업 최대 10개를 바깥 글로 감싸 넣고, 끝난 일과 단계는 실행 트리의 루트만 부를 수 있는 읽기 도구(`work_tree_list`, `work_tree_read`)로 준다. 두 도구는 출처 판정의 내부 도구가 아니다. `chat.turn` 과 `mcp` 는 `connector` 보다 아래라 포트를 두고 `worktree` 가 구현한다.

### 맥락

사용자는 맡기거나 챙기는 일마다 지금 어느 단계이고 무엇을 기다리는지를 한 번에 보고, 비서도 대화 기록을 뒤지지 않고 진행을 답하길 바랐다(스펙 DECISION1). 맡긴 일 카드, 승인 줄, 할 일, 답에는 이미 상태와 시각이 있다. 원본을 두 곳에 두지 않는다(스펙 DECISION2). 테이블은 늘리지 않는다(사용자 결정 2026-11-01).

### 대안 기각

- **작업마다 사건 테이블이나 요약 칸에 저장한다**: 맡긴 일 카드의 상태 계산이 대화 응답과 저장본 두 벌이 되어 대화의 카드와 어긋날 수 있다. 원본을 두 곳에 두지 않는다는 스펙 결정과 테이블을 늘리지 않는 규칙에도 어긋난다. 읽기가 느리면 그때 수치로 다시 정한다(스펙 DECISION8)
- **`finishedwork` 에 넣는다**: `finishedwork` 는 끝난 일을 모으는 일 하나다. 열린 일과 비서 구역, 도구가 섞이면 패키지의 이름과 책임이 어긋난다
- **작업 목록을 공통 지침에 넣는다**: 작업이 바뀔 때마다 지침 지문(`instructions_hash`)이 바뀌어 지침 변경을 찾지 못한다
- **맡은 에이전트도 조회 도구를 부르게 한다**: 링크 읽기가 기본 대화의 답 본문과 결과물을 여는 새 읽기 경로라, 바깥 글을 읽는 맡은 에이전트가 사용자의 다른 기록을 읽는 길이 생긴다([ADR-20261008 / read-data-flow](../../../docs/adr/ADR-20261008-read-data-flow.md))

### 영향

- 대기와 진행 중을 한 번 읽을 때 카드 계산을 후보 대화마다 한 번 부른다. 대화 화면을 한 번 여는 비용과 같다. 조립 시간과 작업 수를 정보 수준 로그로 남기고 배포 뒤 운영 실측으로 본다
- 기다리는 줄은 사용자 색인으로 그 사용자의 판정 줄 전체를 읽는다. 새 색인을 두지 않는다
- 매 turn 구역에 감싼 목록의 글이 모델을 이끌 위험은 "카드에서 답을 기다리는 질문" 구역이 이미 지닌 것과 같아 받아들인다. 감싸기는 판정 경계가 아니다

### 확인

- `backend/app/src/test/java/com/bifos/assistant/worktree/WorkTreeServiceTest.java`
- `backend/core/src/test/java/com/bifos/assistant/worktree/WorkTreeControllerTest.java`
- `backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRulesTest.java`(층 순서 `TopLevelPackageOrder` 의 `worktree` 자리)
- `backend/core/src/test/java/com/bifos/assistant/worktree/application/WorkTreeSectionTest.java`, `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/OpenWorkInstructionsTest.java`(매 turn 구역의 글, 순서, 상한, 자리)
- `backend/app/src/test/java/com/bifos/assistant/worktree/WorkTreeToolReadsTest.java`, `backend/core/src/test/java/com/bifos/assistant/mcp/tool/worktree/application/McpWorkTreeToolsTest.java`(조회 도구의 요청자, 루트 실행, 링크)
- 품질 묶음 `backend/quality/src/main/resources/quality/bundles/work-tree.json`
