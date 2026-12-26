## ADR-20261208 / task-suggestions: 맡길 일 탭의 비서 제안은 살펴보기 계기 하나의 읽기 실행이 만들어 그 줄의 봉인 칸에 두고, 숨김과 시작은 근거 해시의 판단 피드백 사건으로 둔다

- **status**: `accepted`
- **개정(2026-12-23, 사용자 결정)**: 비서 제안도 바깥 서비스를 보기만 하고 하려던 일은 카드에 담는다. 아래 2026-12-20 개정의 "승인 없는 쓰기를 한다" 를 대체한다([ADR-20261203 / unattended-tools](../../../docs/adr/ADR-20261203-unattended-tools.md)).
- **개정(2026-12-20, 사용자 결정)**: 비서 제안도 필요한 웹, 셸, 파일, 브라우저 읽기, 위임과 그림 도구를 쓰고 승인 없는 쓰기를 한다. 승인 필요한 쓰기, 결제와 송금 확정, 되묻기, 권한과 비밀값 보호, 실행 상한은 유지한다.
- Date: 2026-12-08
- **decision-type**: `architecture`
- **areas**: `data`, `security`
- **현재 규칙의 원본**: [맡길 일 목록 스펙](../../../docs/features/agent/task-catalog/spec.md)(DECISION9, DECISION14, DECISION16, DECISION23, DECISION26), 구조는 같은 폴더 [`design.md`](../../../docs/features/agent/task-catalog/design.md) 의 "제안의 하루와 상태(PR3)", "제안 실행(PR3)", "제안 결과 받기(PR3)", "숨기기와 시작 기록(PR3)", 칸은 [`data-schema.md`](../data-schema.md) 의 `proactive_check` 와 `decision_feedback_event`, 코드는 `proactive.check.suggest.application.TaskSuggestResults` 와 `taskcatalog.application.SuggestionCards`

### 결정

**제안은 새 살펴보기 계기 `TASK_SUGGEST` 의 읽기 실행이 하루 한 번 만든다.** 새 점검 자리에서 `writes_allowed` 거짓으로 돌고, 답, 보고, 무소식 줄, 실패 알림 줄을 남기지 않는다. 시작할 때 고른 맡길 곳(판정 plugin 이 있고 안정 단계 플러그인 연결이 붙은 전문 에이전트)에만 맡기고 맡기기 수 상한을 받는다. Hermes 내장 도구는 모두 막히고 Control Plane MCP 는 기억과 작업 지식 읽기, 맡길 곳 목록, 작업 트리 읽기와 맡기기만 받는다. 이 트리에서는 넘기기 줄을 적지 않고 승인 줄은 읽기 경계가 막는다.

**비서는 마지막 답의 `<task-suggestions>` 블록 하나로 카드를 넘긴다.** Control Plane 이 카드마다 글 길이, 단계 수, 범주, 근거 꼴과 금액, 긴 숫자열, 메일 주소, 전화번호 꼴을 검사하고, 그때의 숨김과 시작 제어를 통과한 앞 5장만 남긴다.

**카드 목록은 그 살펴보기 줄의 새 칸 `proactive_check.result_text` 에 사용자 데이터 key 로 봉인해 둔다.** 옆 칸 `result_key_id` 가 key 번호다. 엔티티 저장이 덮지 않게 비어 있을 때만 전용 조건부 갱신으로 적고, 결과를 적는 끝 처리보다 먼저 적는다. 하루와 상태도 그 줄로 정한다. 그날 줄은 서비스 시간대 04:00 뒤에 시작한 마지막 줄이다.

**숨김과 시작은 판단 피드백 사건(`decision_feedback_event`)의 제어 사건이다.** 주체는 `TASK_CATALOG_BASIS` 이고 열쇠는 정규화한 근거 글을 사용자 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 의 앞 32자다. 사건 줄에는 근거 글이 없다. 시작도 제어 사건이라 보관 정리 뒤에도 같은 근거를 다시 제안하지 않는다.

### 맥락

스펙은 제안을 대화와 할 일 보드에 남기지 않고 실행 기록에만 두게 했고(REQ9), 하루 최대 5장(DECISION9), 숨기거나 시작한 근거를 다시 내지 않기(DECISION26)를 정했다. 제안 글은 기억과 메일에서 나와 사용자 key 로 봉인해야 한다. 테이블은 늘리지 않는다(사용자 결정 2026-11-01).

### 대안 기각

- **새 테이블에 제안을 둔다**: 제안 목록은 살펴보기 한 번에 하나라 본체와 1:1 이고 수명이 같다. 테이블을 늘리지 않는다는 결정과 [`data-schema.md`](../data-schema.md) 의 "테이블을 추가하는 기준" 에 어긋난다
- **보고 칸 `report_json` 에 둔다**: 이 결정 때는 평문 칸이라 기억과 메일에서 나온 글을 둘 수 없었다. 2026-12-25 부터 이 칸도 봉인하지만, 살펴보기 보고와 제안 카드는 쓰임이 달라 칸을 나눈 채 둔다
- **실행 줄의 `output_text` 에 둔다**: 다 쓴 점검 자리는 지운 것으로 표시돼 대화 정리가 그 대화 실행의 `output_text` 를 몇 분 안에 비운다. 정리에 예외를 두면 대화 정리의 뜻이 흐려진다
- **새 MCP 도구로 받는다**: Hermes 도구 목록, 허용 목록, 계약 테스트를 함께 바꿔야 한다. 살펴보기 결과가 이미 답 블록을 Control Plane 이 해석하는 길이다
- **근거 글이나 평문 SHA-256 을 사건 열쇠로 둔다**: 마감 날짜처럼 짐작하기 쉬운 근거를 사전 대입으로 되살릴 수 있다. 사건 표는 본문을 담지 않는 표다

### 영향

- 설정 `assistant.task-catalog.suggestions.enabled` 를 켜기 전에는 04:00 작업과 탭을 열 때 만들기가 돌지 않는다. 화면(PR4)이 배포될 때 켠다
- 운영 조회 계정의 칸 권한에서 `proactive_check.result_text` 를 빼는 일은 운영 저장소가 한다
- 실패한 날은 탭을 열 때마다 한 번 다시 연다. 하루 실행 수의 상한은 두지 않는다(스펙 DECISION16)
- 근거가 실제로 있는지는 서버가 보지 않는다. 근거는 숨김과 시작을 맞추는 열쇠로만 쓴다

### 확인

- `backend/app/src/test/java/com/bifos/assistant/proactive/TaskSuggestRunTest.java`
- `backend/core/src/test/java/com/bifos/assistant/proactive/check/domain/SuggestionBlockTest.java`
- `backend/app/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceTest.java`(비서 제안 트리의 맡길 곳과 상한)
- `backend/app/src/test/java/com/bifos/assistant/mcp/ToolGuardEndpointTest.java`, `McpKnowledgeToolTest.java`(도구 경계)
