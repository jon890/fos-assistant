# ADR-032: MCP 토큰은 어느 profile 인지만 증명하고 사용자는 도구를 부른 실행에서 정한다

- **status**: `accepted`

**토큰으로 사용자를 정하지 않는다. 서명한 session 으로 도구를 부른 실행을 찾고, 그 실행을 시작한 사용자를 요청자로 쓴다.**

## 왜

그룹에 공개한 에이전트는 여러 사용자가 profile 하나를 함께 쓴다. MCP 연결도, 연결에 든 토큰도 profile 마다 하나다.

토큰이 사용자를 정하던 때에는 profile 에 사용자 A 의 토큰이 들어 있으면, 사용자 B 의 대화에서 부른 기억 읽기가 A 의 권한으로 돌았다. 누가 어느 실행을 시작했는지는 Control Plane 이 이미 기록하므로 그것을 쓴다.

## 정한 것

- **토큰이 증명하는 것**: 어느 profile 이 부르는지뿐이다. profile 에 묶이지 않은 토큰은 401 이다.
- **요청자**: 서명한 `_fos_ctx` 로 찾은 실행의 사용자다. 서명은 [ADR-031](ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md) 이 정한다.
- **실행을 고르는 조건**: 토큰의 profile, 서명한 루트 session, 지금 도는 상태가 모두 맞는 실행이 정확히 하나여야 한다. 없거나 둘 이상이면 고르지 않고 거절한다.
- **하위 에이전트**: 등록한 줄로 따로 찾는다([ADR-037](ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)).
- **거절의 모양**: 까닭이 무엇이든 밖에는 같은 오류(`MCP_CALL_CONTEXT_INVALID`)를 낸다. 다른 사용자가 지금 쓰는 중인지 알아낼 수 없게 한다. 까닭은 서버 로그에만 남긴다.
- **같은 일을 두 번 맡기지 않는 키(`delegation_key`)**: profile, 루트 session, 부른 session, 호출 번호를 함께 해시한다.
- **부른 session 을 넣는 까닭**: 호출 번호만으로는 하위 에이전트끼리 겹칠 수 있다.

## 고르지 않은 방법

- **토큰에 사용자와 profile 을 함께 적는다**: 권한 판정에 쓰지 않을 칸이 남아 나중에 다시 읽힐 수 있다.
- **그룹 에이전트는 주인의 권한으로 돈다**: 쓰는 사람과 권한이 어긋난다.
- **profile 이름으로 사용자를 찾는다**: 같은 profile 을 여러 사용자가 쓴다.
- **요청 본문에 사용자를 넣는다**: 모델이 준 값은 믿지 않는다.
- **가장 최근에 도는 실행을 쓴다**: 동시에 도는 다른 사용자의 권한으로 돌 수 있다.
- **`delegation_key` 를 부모 실행 번호로 만든다**: 재시도 사이에 부모가 바뀌면 같은 일을 두 번 맡긴다.

## 감수하는 점

- Control Plane 이 시작하지 않은 실행(Hermes 의 예약, 다른 채팅 앱)은 누가 요청했는지 알 수 없어 거절된다. 의도한 동작이다.
- plugin 이 빠진 profile 에서는 기억 읽기와 결과물 쓰기도 거절된다.

---

- 날짜: 2026-09-29
- 대신한 결정: 토큰의 사용자를 요청자로 쓰던 부분이다([ADR-003](ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md), [ADR-028](ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md)).
- 관련 코드
  - 요청자 찾기: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCallerResolver.java`
  - 키 계산: `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/DelegationKey.java`
- 관련 문서: [MCP 와 토큰](../../../docs/features/platform/mcp/flow.md)
