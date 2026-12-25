# 실행 추적

상태: 일부 구현

covers: `hermes/plugins/fos-ctx/run_trace.py`, `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/RunTraceIntake.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/RunTraceController.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/dto/RunTraceBatch.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ToolTrace*`, `backend/core/src/main/java/com/bifos/assistant/hermes/infra/ToolElapsed.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LiveRunEvents.java`, `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/BlockedToolLines.java`

실행 하나가 모델을 부른 차례와 시간, 토큰, 도구마다의 시간과 실패 원인을 실행 기록에 남겨 "왜 느렸는지" 를 보이는 기능이다.
지금은 도구의 걸린 시간과 실패한 도구의 오류 요약을 남기고, Control Plane 이 막은 도구 호출도 작업 과정에 줄로 넣는다. 실행 트리 화면 표시와 모델 호출 기록은 아직 구현하지 않았다.
막힌 도구 호출이 작업 과정 줄이 되는 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`run-trace/spec.md`](spec.md), 모듈 경계와 데이터 흐름은 설계 [`run-trace/design.md`](design.md) 가 갖는다.
지금의 실행 기록과 실행 트리는 [`execution.md`](../execution/README.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 도구 기록을 보내는 plugin: `hermes/plugins/fos-ctx/run_trace.py`, 받는 곳은 `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/RunTraceIntake.java`
- 막힌 호출의 줄: `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/BlockedToolLines.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LiveRunEvents.java`
