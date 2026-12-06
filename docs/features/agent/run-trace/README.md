# 실행 추적

상태: 일부 구현

실행 하나가 모델을 부른 차례와 시간, 토큰, 도구마다의 시간과 실패 원인을 실행 기록에 남겨 「왜 느렸는지」 를 보이는 기능이다.

covers: `hermes/plugins/fos-ctx/run_trace.py`, `backend/core/src/main/java/com/bifos/assistant/orchestration/application/RunTraceIntake.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/RunTraceController.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/dto/RunTraceBatch.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ToolTrace*`, `backend/core/src/main/java/com/bifos/assistant/hermes/infra/ToolElapsed.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LiveRunEvents.java`, `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/BlockedToolLines.java`

요구와 결정은 스펙 [`run-trace/spec.md`](spec.md), 모듈 경계와 데이터 흐름은 설계 [`run-trace/design.md`](design.md) 가 갖는다.
지금은 도구의 걸린 시간과 실패한 도구의 오류 요약을 남긴다. 실행 트리 화면 표시와 모델 호출 기록은 아직 구현하지 않았다.
지금의 실행 기록과 실행 트리는 [`execution.md`](../execution/README.md) 가 갖는다.

## 막힌 도구 호출

Hermes 는 plugin 이 막은 도구 호출에 시작과 완료 사건을 내지 않는다([붙은 플러그인 서버의 도구 사건](../../../../hermes/docs/contract/runs-api.md#붙은-플러그인-서버의-도구-사건) 표). 그래서 Control Plane 의 도구 호출 판정이 막은 호출은 작업 과정에 줄이 없었고, 비서만 준비하지 못했다고 답했다.

이제 Control Plane 이 그 실행의 작업 과정에 줄을 직접 넣는다.

- 판정이 막음으로 답하면(`BlockedToolLines`) 그 호출의 실행을 찾아, 사건 스트림을 읽고 있는 곳(`LiveRunEvents`)에 시작과 실패한 끝 두 사건을 넘긴다. 대화 turn(`ChatRunEvents`)과 맡긴 실행(`ChildRunEvents`)이 스트림을 여는 동안 받는 곳을 맡겨 둔다.
- 받는 곳은 런타임 사건과 같은 곳이라 사건 번호와 저장, 화면 중계가 그대로다. 사건 번호를 실행마다 메모리에서 세는 쪽이 저장하므로 번호가 겹치지 않는다.
- 끝 줄은 실패로 적고 오류 종류를 `policy_blocked` 로, 까닭 요약을 오류 요약으로 바로 적는다. 도구 기록 장부는 거치지 않는다. Hermes 는 막힌 호출에도 `post_tool_call`(`status` 가 `blocked`)을 불러 fos-ctx 가 도구 기록을 보내지만, 그 기록은 막힌 줄의 오류 두 칸을 덮지 않고 비어 있는 걸린 시간만 채운다. 대화 스트림은 그 끝 사건의 `code` 를 `blocked` 로, 실행 트리 응답은 `blocked` 를 참으로 보내고 화면은 "하지 못했어요" 로 그린다.
- 승인 카드를 띄운 답과 같은 주문의 카드가 이미 떠 있다는 답은 줄을 넣지 않는다. 카드가 보이기 때문이다.
- 관리자용 오류 요약은 모델에게 밝히는 것과 같은 범위다. 연결 상태 거절과 준비 도구가 선언한 거절 코드만 적고, 보안 검사는 "Control Plane 이 막았다" 로만 적는다.
- 실행을 제출한 뒤 스트림을 열기 전에 막힌 호출은 2분 동안 맡아 두었다가 스트림을 열 때 넘긴다. 그 안에 스트림을 열지 않는 실행(이미 끝났거나 다른 인스턴스가 읽는 실행)과 실행을 찾지 못한 호출에는 넣지 않는다.
- 같은 호출의 판정이 다시 와도 줄은 한 번이다. 호출 번호를 다시 쓰는 런타임에서는 호출한 session, 도구, 인자 해시가 다르면 다른 호출로 본다.
- fos-ctx 가 혼자 막는 호출(위험한 명령, 쓰기 막기)은 Control Plane 을 거치지 않아 지금도 줄이 없다.

