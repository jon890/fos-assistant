# Phase 01. 기억 제안과 결과를 받은 답

**Execution profile**: standard

## 목표

기억 도구에서 저장을 제안으로 낮추고, 결과를 받은 답 아래 기억 카드를 보인다.

**범위 외**: 블로그 플러그인, 기존 기억 이전.

## 컨텍스트

**요구사항**: REQ4, REQ9, REQ10

**근거 문서**: `docs/features/connectors/naver-blog-connector/spec.md`, `docs/features/connectors/naver-blog-connector/design.md`

## 작업 항목

### 1. 도구 정의와 인자 검사에 propose_only 를 더하고 바로 저장 판정을 건너뛴다.
### 2. 받은 실행을 조건부 UPDATE 로 기록한다. 채팅 답 존재는 chat_message 의 대화 번호, 실행 번호와 ASSISTANT 역할로 판정한다. 일반 turn 은 답을 저장할 때까지 대화 잠금을 유지하고, 복구는 같은 트랜잭션에서 실행과 답을 기록한다.
### 3. 전달 시도와 도구 수신 경로를 따라 카드가 붙을 답을 고르고 웹에서 새 칸을 사용한다. 메모리, 에이전트 팀, 스키마 문서를 맞춘다.

### 4. `McpMemoryRememberToolTest.java` 통합 테스트 수정

`McpMemoryRememberToolTest.java` 와 `DelegationLinesTest.java`, `McpDelegateWaitTest.java` 로 제안 우선과 수신 판정을 확인한다. `memory-captures-for-answer.test.ts` 와 `memory-capture.spec.ts` 로 카드 자리와 조작을 확인한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*McpMemoryRememberToolTest' --tests '*DelegationLinesTest' --tests '*McpDelegateWaitTest'
cd web && pnpm test:node
cd web && pnpm test:browser memory-capture.spec.ts
node scripts/checks/check-mysql-migration.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/AgentExecution.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionDeliveryWriter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/ResultDeliveryRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryCaptureController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationLinesTest.java` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/lib/memory-capture-api.ts` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/agent/agent-team/README.md` | 수정 |
| `backend/src/main/resources/db/migration/V20261201223402__execution_result_receiver.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionResultReceiptSql.java` | 신규 |
| `web/test/browser/memory-capture.spec.ts` | 수정 |
| `web/src/components/chat/memory-captures-for-answer.ts` | 신규 |
| `web/test/unit/memory-captures-for-answer.test.ts` | 신규 |
| `docs/adr/ADR-20261201-memory-propose-only.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpDelegateWaitTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/dto/DelegationTurn.java` | 신규 |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 부모 없는 스킬 맡김 | 기억을 제안하고 결과 답을 연다 | 카드가 결과 답 아래 나타난다 | 격리 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 기다림, 다시 전달, 나중 조회와 손자 위임 | 결과를 받은 답을 읽고 카드를 조작한다 | 결과를 받은 답에만 붙고 실패한 결과는 다음 수신까지 숨긴다 | API 및 브라우저 테스트 | 코디네이터 | push | PR 뒤 |
| REQ10 | 바로 저장 가능한 스킬 맡김과 기존 기억 | 제안만 호출, 같은 제안 재호출, 기존 기억 수정 제안, 잘못된 인자 호출 | 제안을 유지하고 기존 본문이 그대로이며 잘못된 인자는 거절한다 | 격리 통합 테스트 | worker | 없음 | PR 전 |
