# Phase 03. 에이전트 화면의 살펴보기 절이 점검 대화를 가리키지 않고, 문서를 지금 동작에 맞춘다

**Execution profile**: standard

## 목표

"지금 살펴보기" 를 누르면 화면에 머물러 안내를 보이고 상태를 다시 읽는다. 응답에서 점검 대화 식별자를 지운다. 먼저 살펴보기 README 와 이 기능 README 가 지금 동작을 적는다.

**범위 외**: 지난 대화 화면과 목록 provider 제거(PR2).

## 컨텍스트

**요구사항**: REQ6, REQ7

**근거 문서**: `docs/features/chat/history-removal/design.md` 의 "에이전트 화면의 살펴보기 절(PR1)", "함께 고치는 문서"

- 웹 절은 `web/src/components/agent/agent-proactive-check-section.tsx`, 타입은 `web/src/lib/proactive-check.ts`, 화면 라우트는 `web/src/app/api/agents/[code]/proactive-check/runs/route.ts` 다.

## 의도 메모

- 시작 응답은 `{ "started": true }` 로 둔다. 빈 객체 record 는 Jackson 이 빈 bean 으로 실패할 수 있고, 본문 없는 202 는 웹 라우트의 JSON 읽기를 바꿔야 해서다.
- 다시 읽는 때: 시작 직후 한 번 읽고, 마지막 살펴보기가 `RUNNING` 인 동안 5초마다 다시 읽는다. 화면을 떠나면 멈춘다.
- 백엔드와 웹이 한 PR 이라 PR1a 로 떼지 않는다. 웹은 시작 응답의 칸을 읽지 않으므로 순서가 바뀌어도 동작한다.

## 작업 항목

### 1. 백엔드 응답

- `ProactiveCheckDtos.StatusResponse` 와 `CheckStatusView` 의 `conversationId` 를 지운다.
- `StartedResponse` 를 `record StartedResponse(boolean started)` 로 바꾼다.
- `ProactiveCheckService.start`, `startScheduled`, `startEvent`, `startBriefing` 의 반환을 `void` 로 바꾸고 부르는 쪽(`ProactiveCheckController`, `TaskRunStarter`, `EventWatchPoller`, `BriefingTargets`)과 테스트를 맞춘다.
- 컨트롤러 테스트가 상태 응답에 `conversationId` 가 없고 시작 응답이 `started` 인지 본다.

### 2. 웹 살펴보기 절

- "점검 대화 열기" 링크, `router.push`, `useConversations().refresh` 를 지운다.
- 시작이 성공하면 `Notice` 로 "살펴보는 중이에요. 끝나면 기본 대화에 남겨요" 를 보이고 `reload()` 한다. `lastCheck.status === "RUNNING"` 인 동안 5초 간격 `setTimeout` 으로 다시 읽는다.
- `ProactiveCheckStatus` 타입에서 `conversationId` 를 지운다.
- 컴포넌트 테스트: 시작 뒤 주소가 바뀌지 않고 안내가 보이며 링크가 없다.

### 3. 문서

- `docs/features/proactive/proactive/README.md`: "요구" 의 점검 대화 줄, "흐름", "진입점", "매일 깨우기" 의 열지 않은 보고, "점검 대화", "Control Plane 지시", "대화에 남는 것", "끝날 때", "검사" 의 이미 알린 것, "제안 저장" 을 새 자리와 열쇠로 고친다.
- `docs/features/chat/history-removal/README.md`: 상태 줄을 "PR1 구현" 으로, 지금 동작 한 단락을 적는다.
- `backend/src/test/resources/purge/tables.tsv` 의 `decision_feedback_event`, `proactive_check` 근거를 설계 "지운 자리의 판단 피드백" 대로 고친다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ProactiveCheck*' --tests '*TaskRunStarter*' --tests '*EventWatchPoller*' --tests '*BriefingTargets*' --tests '*PurgeTables*'
cd web && pnpm typecheck && pnpm lint && pnpm test:node
cd web && pnpm test:browser agent-proactive-check
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/presentation/ProactiveCheckDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/presentation/ProactiveCheckController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/CheckStatusView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java` | 수정 |
| `web/src/components/agent/agent-proactive-check-section.tsx` | 수정 |
| `web/src/lib/proactive-check.ts` | 수정 |
| `web/src/app/api/agents/[code]/proactive-check/runs/route.ts` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/chat/history-removal/README.md` | 수정 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
