# Phase 03. 브리핑 트리의 맡기기, 도구 판정, 기억 판정

**Execution profile**: standard

## 목표

브리핑 트리에서만 판정 plugin 을 확인한 전문 에이전트에게 맡길 수 있게 하고, 브리핑 트리 전체의 안전 목록 밖 도구를 tool-guard 로 막으며, 브리핑 루트 실행을 기억 바로 저장 판정의 조건 5 에서 뺀다.

**범위 외**: 브리핑 발화와 결과(phase 2), 화면과 문서(phase 4).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「아침 브리핑」 의 「읽기 경계」, 「기억 판정」, `docs/adr/ADR-20261130-morning-briefing.md`

- 맡기기: `orchestration/application/AgentDelegationService.delegate` 가 `checkGuard.isCheckTree(origin)` 이면 `CHECK_TARGET` 으로 거절한다. 같은 메서드의 `withinCheckLimit` 가 살펴보기 트리의 맡기기 수를 `ProactiveCheckProperties.maxDelegations` 로 막는다. 기다리기는 `status(user, origin, id, wait)` 가 살펴보기 트리에서만 한다.
- 도구 판정: `orchestration/application/EventToolGuard.decide` 가 등록된 자식, 루트 session 에서 도는 실행, 점검 대화, 사건 살펴보기가 도는 profile 을 차례로 보고 `ProactiveCheckGuard.isEventTree` 로 막는다. 브리핑 루트는 기본 대화(`ROOM`)의 session 에서 돌아 「루트 session 에서 도는 실행」 으로 풀린다.
- 플러그인 도구와 Control Plane MCP 는 `ProactiveCheckGuard.checkOf(origin)` 의 `writesAllowed` 로 쓰기 허용 켜짐 경계를 받는다. 브리핑 줄은 `writes_allowed = true` 라 쓰기는 승인 카드, `DESTRUCTIVE`·`FINANCIAL` 은 거절이다(ADR-082). 바꾸지 않는다.
- 기억 판정: `mcp/application/McpMemoryRemember.directAllowed` 의 마지막 줄이 `TurnQuestions.hasRunWithoutQuestion` 이다. 그 질의는 `ExecutionQuestionRepository.countRunsWithoutQuestion` 이다. 조건 4(`ExecutionEventRepository.existsOutsideToolStartInConversation`)는 바꾸지 않는다.
- PR1a 가 같은 자리에 예약 turn 제외(port `UnaskedRootRuns`)를 넣는다. 먼저 머지된 쪽을 main 으로 합치고 두 제외를 함께 적용한다.

## 의도 메모

- 맡길 곳을 발화 때 고른 목록으로 묶지 않고 맡길 때 다시 확인한다. 새 칸 없이 그 profile 의 판정 plugin 을 바로 읽어 더 안전하다. 맡기기 한 번에 대시보드 조회 한 번이 든다.
- 맡기기 수 상한을 두지 않는다(설계 DECISION14). 사용자 동시 실행 한도와 루트당 동시 위임 한도는 그대로 걸린다.

## 작업 항목

### 1. `ProactiveCheckGuard`

- `isBriefingTree(execution)`, `isGuardedTree(execution)`(`EVENT` 또는 `BRIEFING`), `briefingRoots(Collection<Long> rootIds)`. `eventRunningOn(profile)` 은 `BRIEFING` 도 센다.
- `ProactiveCheckRepository` 에 계기 목록으로 보는 질의를 더한다.

### 2. `AgentDelegationService`

- `AgentDelegationService.java`(496줄)는 파일 길이 상한에 가깝다. 브리핑 판정은 `orchestration/application/BriefingDelegates.java`(새)에 두고 서비스에는 호출만 둔다. `McpToolService.java`(497줄)는 안내 글만 같은 줄에서 바꾼다.

- 살펴보기 트리 가운데 브리핑 트리는 `CHECK_TARGET` 으로 거절하지 않는다. 대신 맡을 에이전트가 기본 비서가 아니고 그 profile 에 판정 plugin 이 있어야 한다(`HermesConnectorClient.readToolGuard`). 아니면 `CHECK_TARGET`.
- `withinCheckLimit` 는 브리핑 트리에서 살펴보기가 `RUNNING` 인지만 본다.
- `McpToolService` 의 `CHECK_TARGET` 안내 글에 브리핑을 더한다.

### 3. `EventToolGuard`

- `judge` 가 `isGuardedTree` 로 막는다. 막는 글은 지금 `EVENT_MESSAGE` 와 같은 꼴로 브리핑용 글을 둔다.

### 4. 기억 판정

- `ExecutionQuestionRepository.findRunIdsWithoutQuestion(conversationId)`(새), `ExecutionQuestions`·`TurnQuestions.runsWithoutQuestion(conversationId)`(새).
- `McpMemoryRemember.directAllowed` 는 그 번호에서 `ProactiveCheckGuard.briefingRoots` 를 뺀 것이 남을 때만 거짓이다.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/orchestration/BriefingDelegationTest.java`(새): 브리핑 트리에서 판정 plugin 이 있는 전문 에이전트에게 맡김, 없으면 `CHECK_TARGET`, 다른 살펴보기 트리는 지금처럼 `CHECK_TARGET`, 브리핑 트리는 `max-delegations` 를 넘어 맡김.
- `EventToolGuard` 테스트에 브리핑 루트와 맡은 자식의 셸·브라우저 도구가 막히는 사례.
- `McpMemoryRemember` 테스트에 바깥 도구를 쓰지 않은 브리핑 뒤 사람의 「내 생일은 3월 2일이야, 기억해」 가 바로 저장, 맡긴 실행이 메일을 읽은 브리핑 뒤에는 제안.
- 브리핑 트리의 플러그인 쓰기가 승인 카드이고 `DESTRUCTIVE` 가 거절인 계약 사례를 `WakeWriteBoundaryContractTest` 옆에 둔다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.orchestration.*' --tests 'com.bifos.assistant.mcp.*Memory*' --tests '*WakeWriteBoundary*' --tests '*Briefing*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentDelegationService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionQuestionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/BriefingDelegates.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/BriefingDelegationTest.java` | 신규 |
