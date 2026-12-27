## ADR-20261207 / work-tree: 작업 보드는 따로 저장하지 않고, 읽을 때마다 지금 기록을 모아 만든다

**대기와 진행 중인 작업은 새 테이블에 두지 않고, 이미 상태를 가진 기록에서 요청마다 모은다. 모으는 일은 새 최상위 패키지 `worktree` 가 맡는다.**

### 왜

사용자는 맡긴 일마다 지금 어느 단계이고 무엇을 기다리는지 한 번에 보기를 원했다. 비서도 대화 기록을 뒤지지 않고 진행을 답해야 했다.

맡긴 일 카드, 승인, 할 일, 선택 카드에는 이미 상태와 시각이 있었다.
이것을 작업 테이블에 또 적으면 대화의 카드는 끝났는데 작업 보드에는 진행 중으로 남는 일이 생길 수 있다.

### 정한 것

- **원본**: 맡긴 일 카드, 기다리는 승인과 넘기기, 열린 할 일, 기본 대화의 답하지 않은 선택 카드를 읽는다. 완료한 일은 [ADR-20261204 / finished-work](ADR-20261204-finished-work.md) 의 목록을 그대로 쓴다.
- **의존 방향**: `worktree` 가 원본 모듈을 부르고, 원본 모듈은 `worktree` 를 모른다. 아래층이 부를 때는 아래층의 포트를 `worktree` 가 구현한다.
- **승인 묶기**: 완료한 일과 같은 열쇠로 묶는다. 기다리던 승인이 끝나도 같은 작업으로 이어진다.
- **비서에게 알리기**: 열린 작업은 그 답에만 쓰는 지시에 바깥 글로 감싸 넣는다. 끝난 일과 자세한 단계는 읽기 도구로 준다.
- **읽기 도구의 권한**: 사용자의 말을 직접 받은 맨 위 실행만 부른다. 일을 맡은 에이전트는 부르지 못한다.

무엇이 작업이고 어느 열에 두는지는 [작업 트리 스펙](../../../docs/features/agent/work-tree/spec.md)이 갖는다.

### 고르지 않은 방법

- **작업마다 테이블이나 요약 칸에 저장한다**: 같은 상태를 두 곳에서 계산해 대화의 카드와 어긋날 수 있다.
- **`finishedwork` 패키지에 넣는다**: 끝난 일을 모으는 곳에 열린 일과 비서의 도구가 섞인다.
- **작업 목록을 공통 지침에 넣는다**: 작업이 바뀔 때마다 지침의 지문이 바뀌어, 지침이 정말 바뀐 때를 찾지 못한다.
- **맡은 에이전트에게도 읽기 도구를 준다**: 바깥 글을 읽는 에이전트가 사용자의 [다른 기록을 읽는 길](../../../docs/adr/ADR-20261008-read-data-flow.md)이 생긴다.

### 감수하는 점

- 읽을 때마다 후보 대화의 카드를 다시 계산한다. 대화가 많으면 느려질 수 있다.
- 원본 하나를 읽지 못하면 작업 보드 전체가 실패한다.
- 작업 제목에 섞인 바깥 글이 모델을 이끌 수 있다. 감싸기는 지시가 아니라고 알릴 뿐 막지는 못한다.

---

- **status**: `accepted`
- **날짜**: 2026-12-07
- **정한 사람**: 사용자와 작성자([작업 트리 스펙](../../../docs/features/agent/work-tree/spec.md)의 결정 표)
- **관련 코드**: [`WorkTreeService`](../../core/src/main/java/com/bifos/assistant/worktree/application/WorkTreeService.java), [`WorkTreeSection`](../../core/src/main/java/com/bifos/assistant/worktree/application/WorkTreeSection.java), [`WorkTreeCalls`](../../core/src/main/java/com/bifos/assistant/mcp/tool/worktree/application/support/WorkTreeCalls.java)
- **관련 문서**: [작업 트리 설계](../../../docs/features/agent/work-tree/design.md)
