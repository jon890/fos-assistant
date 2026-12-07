# 계획 카드 PR1 인수 검증 계획

이 PR 은 계획 보이기 설정이 꺼진 채 머지된다. 서버 동작은 설정을 켠 테스트 속성(`@OverrideProperties`)과 가짜 Hermes 로 확인한다. 화면 인수 조건은 PR2, 시작 인수 조건(REQ5, REQ6, REQ7, REQ12, REQ14)은 PR1-2 가 확인한다.
이 PR 이 맡은 요구사항 가운데 시작에 닿는 부분은 PR1-2 가 확인한다. REQ3 의 시작 뒤 큰 작업 카드 줄, REQ8 의 고르던 조건 값(`planChoices`), REQ13 의 `agent_plan_start` 거절, REQ17 의 시작 뒤 장바구니 담기와 결제 승인(스펙 DECISION14)이 그것이다.
절차의 테스트는 `backend/app/src/test/java/com/bifos/assistant/` 아래 경로이고, `cd backend && orch slot heavy -- ./gradlew :app:test --tests '<클래스>'` 로 돌린다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 사람 turn 의 루트 실행, 설정 켬 | `mcp/McpPlanToolsTest`, `orchestration/WorkPlanDraftsTest`, `connector/handoff/PlanTaskCardsTest` 의 계획 만들기 사례 | 줄이 모두 `PLANNED` 이고 `WAITING` 줄과 실행 줄이 없다. 차례 정하기와 훑기 뒤에도 그대로다. 4자리 셈(`countRunningSlots`)이 0 이고 브라우저 차례 줄이 없다. 카드 `state` 가 `PLAN`, `plan.state` 가 `PLANNED` | 백엔드 통합 테스트(H2, 가짜 Hermes) | worker | 없음 | PR 전 |
| REQ3 | 단계 셋과 질문 둘인 계획 | `connector/handoff/PlanTaskCardsTest` 의 단계 사례 | `plan.steps` 의 이름과 순서가 단계와 같고 질문은 `plan.questions` 에만 있다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 질문 4개, 칩 7개, 41자 칩 | `orchestration/WorkPlanDraftsTest`, `mcp/McpPlanToolsTest` 의 거절 사례, `core` 의 `orchestration/domain/WorkPlanTest` | 거절 결과이고 줄 수가 그대로다 | 백엔드 단위와 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 열린 계획 | `orchestration/WorkPlanDraftsTest` 와 `mcp/McpPlanToolsTest` 의 고치기 사례: 같은 `work_id` 와 `preview` 로 단계 수와 맡는 에이전트를 바꿔 다시 부르고 카드 응답을 읽는다. 다른 대화의 `work_id` 로도 부른다 | 일 번호가 같고 줄이 바뀌며 `planned_at` 이 새로 적힌다. 카드는 같은 일 번호 하나이고 단계가 바뀌었다. 같은 요청을 다시 보내도 한 번만 고친다. 다른 대화의 번호는 `NOT_FOUND` 다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 고정 시계 | `orchestration/WorkPlanDraftsTest`, `connector/handoff/PlanTaskCardsTest` 의 기한 사례: 23시간 뒤 고치기, 그 뒤 24시간 넘겨 고치기와 훑기, 카드 응답. 같은 대화의 다른 turn 이 정상과 중지로 닫힌다 | 23시간째 고친 계획은 열려 있고, 기한 뒤 고치기는 `PLAN_CLOSED`, 훑기 전 카드는 `EXPIRED`, 훑기 뒤 줄은 `UNSTARTED` 이고 열린 일 목록에서 빠진다. 다른 turn 이 닫혀도 계획은 그대로다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 예약 작업 turn, 먼저 살펴보기, 위임의 자식, 하위 작업 안의 실행 | `orchestration/WorkPlanDraftsTest` 의 실행 종류 사례 | 모두 거절되고 계획 줄이 생기지 않는다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | 열린 계획과 시작한 일 | `orchestration/WorkPlanDraftsTest`, `mcp/McpPlanToolsTest`, `connector/handoff/PlanTaskCardsTest` 의 지키는 검사 사례: 계획에 `preview` 없는 `work_id` 더하기, `replaces`, 줄 그만두기, `agent_stop` 의 `work_id`, 만든 답 멈추기, 시작한 일의 `agent_stop` 의 `work_id` | 더하기와 `replaces` 는 `PLAN_NOT_STARTED` 이고 줄이 `WAITING` 이 되지 않는다. 그만두기는 계획 전체를 `UNSTARTED` 로 접는다. 시작한 일은 일 전체를 그만두고 결과 답이 열리지 않는다. 완료한 일 목록과 그만둔 일 읽기에 계획 카드가 없다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | 설정 끔(기본) | `mcp/McpWorkToolsTest` 의 설정 끔 사례와 `core` 의 `mcp/application/McpToolCatalogTest` | `preview` 는 인자 오류이고 도구 정의가 지금과 같다 | 백엔드 통합과 단위 테스트 | worker | 없음 | PR 전 |
| REQ16 | 계획을 만든 답을 다시 만든 대화, 쓸 수 없는 대화 | `orchestration/WorkPlanDraftsTest` 의 열린 계획 사례 | 고치기가 `PLAN_CLOSED` 이고 줄이 바뀌지 않는다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ17 | `agent_code` 를 비운 단계 하나 | `orchestration/WorkPlanDraftsTest`, `mcp/McpPlanToolsTest` 의 비서 자신 사례와 `McpToolCatalogTest` 의 스키마 사례 | 줄의 에이전트가 계획을 만든 turn 의 에이전트이고, 설정을 켠 도구 정의에서 단계의 `agent_code` 가 필수가 아니다 | 백엔드 단위와 통합 테스트 | worker | 없음 | PR 전 |
