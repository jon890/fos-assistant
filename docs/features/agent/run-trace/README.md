# 실행 추적

상태: 일부 구현

covers: `hermes/plugins/fos-ctx/run_trace.py`, `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/RunTraceIntake.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/RunTraceController.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/dto/RunTraceBatch.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ToolTrace*`, `backend/core/src/main/java/com/bifos/assistant/hermes/infra/client/ToolElapsed.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LiveRunEvents.java`, `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/BlockedToolLines.java`, `backend/core/src/main/java/com/bifos/assistant/usage/tree/application/dto/ModelCallView.java`, `web/packages/shared/src/lib/model-calls.ts`, `web/packages/shared/src/components/execution/model-calls.tsx`

실행 하나가 모델을 부른 차례와 시간, 토큰, 도구마다의 시간과 실패 원인을 실행 기록에 남겨 "왜 느렸는지" 를 보이는 기능이다.
지금은 도구의 걸린 시간과 실패한 도구의 오류 요약, 성공한 모델 호출의 시간과 토큰을 남기고, Control Plane 이 막은 도구 호출도 작업 과정에 줄로 넣는다. 관리자 실행 상세는 모델 호출을 도구 줄 사이에 시각 순서로 끼우고 노드마다 요약과 빠진 기록을 보인다.
아직 없는 것은 실패한 모델 호출과 보조 호출의 기록, 실행 트리의 도구 실패 표시, hook 에만 오는 도구 줄이다. 자세한 목록은 설계의 [남은 일](design.md#남은-일) 이 갖는다.
막힌 도구 호출이 작업 과정 줄이 되는 흐름과 모델 호출이 관리자 화면에 보이기까지의 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`run-trace/spec.md`](spec.md), 모듈 경계와 데이터 흐름은 설계 [`run-trace/design.md`](design.md) 가 갖는다.
지금의 실행 기록과 실행 트리는 [`execution.md`](../execution/README.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 도구 기록을 보내는 plugin: `hermes/plugins/fos-ctx/run_trace.py`, 받는 곳은 `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/RunTraceIntake.java`
- 모델 호출: 보내는 곳은 `hermes/plugins/fos-ctx/model_calls.py`, 저장은 `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelTraceWriter.java`, 관리자 트리에 싣는 곳은 `backend/core/src/main/java/com/bifos/assistant/usage/tree/application/ExecutionTreeService.java`, 줄 끼우기와 요약은 `web/packages/shared/src/lib/model-calls.ts`
- 막힌 호출의 줄: `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/BlockedToolLines.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LiveRunEvents.java`
