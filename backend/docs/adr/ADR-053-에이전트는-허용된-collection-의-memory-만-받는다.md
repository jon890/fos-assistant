## ADR-053: 에이전트는 허용된 collection 의 Memory 만 받는다

- **status**: `accepted` 세 번째 조건(민감 허용)은 [ADR-20261103 / memory-sensitivity-removal](../../../docs/adr/ADR-20261103-memory-sensitivity-removal.md) 이 대체한다.
- **개정(2026-12-04)**: `task-knowledge` collection(작업 지식)은 어느 에이전트의 조립에도 들지 않고 Control Plane 의 작업 지식 도구로만 읽힌다. 결정은 [ADR-20261204 / task-knowledge](../../../docs/adr/ADR-20261204-task-knowledge.md) 가 갖는다. 아직 구현하지 않았다.
- **개정(2026-12-03, 사용자 결정)**: `knowledge` collection 은 `agent_memory_collection` 의 줄과 상관없이 찾은 모든 에이전트가 받는다. 다른 collection 의 조건은 그대로다. 결정은 [ADR-20261203 / personal-knowledge](../../../docs/adr/ADR-20261203-personal-knowledge.md) 가 갖는다(아직 구현하지 않았다)
- **개정(2026-12-04, 사용자 결정)**: Control Plane 이 하루 한 번 여는 기억 정리 실행은 그 에이전트가 받는 collection 대신 주인의 개인 기억 collection 을 하나씩 본다(collection 마다 따로 연다). 실행마다 새 Hermes session 을 쓰고 끝나면 지워 다른 에이전트 전용 기억이 그 에이전트의 다음 실행에 남지 않게 한다. 결정은 [ADR-20261204 / memory-job-runs](../../../docs/adr/ADR-20261204-memory-job-runs.md) 가 갖는다(아직 구현하지 않았다)
- **개정(2026-12-14, 사용자 결정)**: 기본 비서는 `agent_memory_collection` 의 줄과 상관없이 그룹 영역 목록에서 신원을 뺀 영역을 늘 받고 관리자가 떼지 못한다. 신원과 다른 에이전트는 이 결정 그대로다. 결정은 [영역 아래 이슈 문서 스펙](../../../docs/features/memory/memory-topic-thread/spec.md) 의 DECISION2, DECISION16 이 갖는다(그 기능의 PR1 이 구현했다). 하루 기억 정리는 collection 마다가 아니라 사용자마다 한 실행이 기본 비서가 받는 영역 전부를 본다. 결정은 [ADR-20261214 / memory-organize-all-areas](../../../docs/adr/ADR-20261214-memory-organize-all-areas.md) 가 갖는다(아직 구현하지 않았다)
- **결정**: 에이전트의 실행이 받는 Memory 는 세 조건을 모두 지난 항목이다.
  1. 범위. `USER` 는 주인, `GROUP` 은 같은 그룹
  2. 그 에이전트가 받는 collection. `agent_memory_collection` 에 줄이 있는 collection 만이다
  3. 민감도. `SENSITIVE` 항목은 그 collection 의 줄에 `allow_sensitive` 가 참일 때만이다

  주입(항상 층 본문과 색인)과 `memory_read` 가 같은 조건을 쓴다. `memory_read` 는 origin 실행의 에이전트로 판정하고, 받지 않는 collection 의 항목과 허용받지 않은 민감 항목을 없는 항목과 **같은 응답**으로 답한다.
  허용은 에이전트 단위다. profile 단위가 아니다.
  **줄이 하나도 없는 에이전트는 아무것도 받지 않는다.** 에이전트를 찾지 못한 실행과 에이전트가 없는 실행도 같다.
- **호환 정책**: 이미 있는 Memory 는 모두 `core` 로 간다([ADR-052](ADR-052-memory-는-collection-종류-꺼내는-방식-민감도-버전-출처를-가진다.md)). 마이그레이션이 커넥터 에이전트가 아닌 모든 에이전트에 `core` 를 준다. 그래서 같은 사용자와 같은 에이전트가 받는 글이 이 결정 앞과 같다.
  새로 저장하는 에이전트는 저장할 때 `core` 를 민감 허용 없이 받는다. 그 밖의 collection 은 관리자가 에이전트마다 더한다.
- **맥락**: [ADR-012](ADR-012-memory-는-사람이-승인한-것만-남는다.md) 는 「에이전트별로 Memory 를 나눈다」 를 기각했다. 까닭은 에이전트가 둘뿐이고, 나누면 화면과 주입 규칙이 함께 복잡해지며, 주입한 양이 문제가 되는지를 먼저 측정한다는 것이었다.
  그 조건이 셋 다 바뀌었다.
  - 에이전트가 늘었다. 사용자가 직접 만들고([에이전트의 정한 규칙](../../../docs/features/agent/agent-skill/README.md#정한-규칙)) 위임받아 도는 에이전트도 있다([ADR-20261204 / agent-delegate-tools](../../../docs/adr/ADR-20261204-agent-delegate-tools.md))
  - 나누는 까닭이 양이 아니라 **내용**이 됐다. 건강, 재무, 신원 기록을 Memory 로 모으면 그것을 볼 일이 없는 에이전트도 요청자의 것이라는 이유만으로 받는다. 색인의 제목 한 줄도 개인 정보다
  - 그룹에 공개한 에이전트는 다른 사용자가 만든 것일 수 있다. 그 에이전트의 지침을 요청자가 쓰지 않았다
- **대체된 부분**: [ADR-012](ADR-012-memory-는-사람이-승인한-것만-남는다.md) 의 「대안 기각」 가운데 「에이전트별로 Memory 를 나눈다」 를 이 결정이 뒤집는다. ADR-012 의 나머지(사람이 승인한 것만 남는다, 범위는 `USER` 와 `GROUP`)는 그대로다.
- **대안 기각**:
  - profile 단위로 허용한다: 한 profile 을 여러 에이전트가 가리킬 수 있고 실행 줄이 에이전트를 적는다. 사람이 고르는 것도 에이전트다.
  - 줄이 없으면 `core` 를 받는 것으로 본다: 관리자가 `core` 를 뺄 수 없게 된다. 표가 말하는 것과 실제 판정이 달라진다. 그 대신 에이전트를 저장할 때 줄을 넣는다.
  - 에이전트를 만드는 경로마다 줄을 넣는다: 경로가 셋이다(첫 로그인, 사용자가 만들기, 관리자 등록). 하나를 빠뜨리면 그 경로로 만든 에이전트가 조용히 Memory 를 받지 못한다. 저장소의 저장이 내는 사건 하나로 넣는다.
  - 항목마다 접근 목록을 둔다: 항목을 적을 때마다 누가 볼지 정해야 한다. 영역 단위로 충분하다.
  - 민감 허용을 에이전트에 불 값 하나로 둔다: 신원을 허용받은 에이전트가 건강의 민감 항목까지 받는다. collection 마다 둔다.
  - 받지 않는 collection 의 `memory_read` 를 「권한 없음」 으로 답한다: 그 번호의 항목이 있다는 사실이 새어 나간다. 남의 항목과 같은 응답으로 숨긴다.
- **결과**:
  - 얻는 것: 영역이 다른 지식을 한 표에 모아도 에이전트가 받는 범위가 영역으로 한정된다. 다른 사람이 만든 그룹 에이전트가 요청자의 건강이나 신원 기록에 닿지 않는다.
    새 collection 은 누구에게도 열리지 않은 채 시작한다.
  - 감당할 것: 관리자가 에이전트마다 collection 을 정해야 한다. 정하지 않으면 그 에이전트는 `core` 밖의 것을 모른다.
    위임받은 에이전트는 자기 허용으로 판정한다. 부르는 쪽이 받는 것을 자식이 물려받지 않으므로, 필요한 맥락은 부르는 쪽이 `task` 에 담는다. 그 글은 판정을 지나지 않는다.
    Memory 목록 화면의 「자리가 없어 빠질 항목」 표시는 에이전트를 모르는 채 판정한다. collection 을 거르지 않은 조립을 기준으로 삼으므로, collection 을 적게 받는 에이전트에서는 실리는 항목에도 표시가 붙을 수 있다.
- **다음**: 관리자가 에이전트 화면에서 collection 과 민감 허용을 고치는 경로와, Memory 목록의 빠짐 표시를 에이전트마다 보이지 않기로 한 것은 [ADR-20261008 / agent-memory-grants-admin](../../../docs/adr/ADR-20261008-agent-memory-grants-admin.md) 이 정했다.
