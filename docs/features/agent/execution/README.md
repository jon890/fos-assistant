# 실행 기록과 한도

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/orchestration/`, `backend/core/src/main/java/com/bifos/assistant/usage/`, `web/src/components/execution/`, `web/src/components/usage/`, `web/src/app/executions/`, `web/src/lib/usage-api.ts`

에이전트 실행의 사건과 실행 트리를 기록해 다시 보이고, 한 사용자가 동시에 맡길 수 있는 실행의 수를 한도로 막는 기능이다.
답 위의 작업 과정 블록, 실행 상세 화면, 실패한 실행의 기록, 도구 내용 가리기, 사용자 실행 한도가 여기 든다.
대화 turn 하나가 자리를 얻고 사건을 기록하며 중계한 뒤 트리로 다시 보이는 흐름과 그 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 이 기능은 스펙과 설계 문서가 없다.

처음 볼 곳은 이렇다.

- 사용자 실행 한도: `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/UserExecutionLimiter.java`
- Hermes 사건을 읽고 도구 내용을 가리는 곳: `backend/core/src/main/java/com/bifos/assistant/hermes/infra/client/HermesRunEventStream.java`, `backend/core/src/main/java/com/bifos/assistant/hermes/infra/HermesAgentRuntime.java`
- 실행 트리: `backend/core/src/main/java/com/bifos/assistant/usage/tree/application/ExecutionTreeService.java`
- 화면: 작업 과정 블록과 실행 상세는 `web/src/components/execution/`, 실행 상세 경로는 `web/src/app/executions/`
- 도구마다의 걸린 시간과 실패 원인은 [실행 추적](../run-trace/README.md) 이 이어 받는다.
