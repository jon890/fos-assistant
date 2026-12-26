## ADR-20261128 / agent-browser: 비서는 Control Plane 이 직접 주는 도구로만 요청한 사람의 브라우저를 쓴다

**비서가 브라우저를 다루는 길은 Control Plane MCP 의 내장 도구 하나다. Hermes 의 browser 도구도, 플러그인도 그 길로 쓰지 않는다.**

## 왜

플러그인이 없는 사이트에서도 로그인한 화면을 읽고 양식을 채우는 일을 비서에게 맡기려 했다.

플러그인으로 주면 브라우저에 닿는 표식이 플러그인 프로세스에 남는다. 그 프로세스들은 같은 OS 계정에서 돌아, 한 곳이 뚫리면 다른 사용자의 로그인한 사이트까지 닿을 수 있다.

## 정한 것

- **브라우저 고르기**: 도구는 부른 실행의 요청자 것만 쓴다. 모델이나 도구 인자가 다른 사용자의 브라우저를 고르지 못한다.
- **판정하는 곳**: 스위치와 차례, 주소 검사, 사람만 누를 단추를 Control Plane 이 부르기 전에 판정한다. Hermes 쪽 프로세스는 브라우저 주소나 열쇠를 갖지 않는다.
- **기록**: 도구 줄과 실행 기록에는 서버가 확인한 사이트 이름만 남긴다. 인자와 결과 원문은 사건 스트림에서 버린다.
- **화면의 글**: 사이트의 글은 지시가 아니라 데이터로 다룬다. 비밀값 칸에 넣기와 결제 양식 제출은 모델 판단에 기대지 않고 서버가 막는다.

무엇을 묻지 않고 하는지, 어떤 누르기를 쓰기로 보는지, 막는 사이트 목록을 두지 않는 까닭은 [에이전트의 내 브라우저 조작](../../../docs/features/browser/agent-browser/README.md#정한-규칙) 이 갖는다.

## 고르지 않은 방법

- **Hermes 에 설치하는 플러그인으로 낸다**: 범용 브라우저 권한이 같은 OS 계정의 프로세스에 표식으로 남는다.
- **Hermes 내장 browser 도구를 사용자 브라우저에 붙인다**: 실행마다 사용자를 고를 자리가 없고 Control Plane 이 호출을 판정하지 못한다.

## 감수하는 점

- 로그인한 화면의 내용이 모델 입력에 들어간다. 사용자가 켜 둔 동안 그 사용자의 브라우저만 읽는 것으로 범위를 줄인다.
- 읽은 내용이 웹 검색 같은 다른 도구로 나가는 것은 Control Plane 이 막지 못한다.
- 다른 출처에서 끼운 화면의 입력값은 가림 검사가 보지 못할 수 있다.

---

- **Date**: 2026-11-28
- **status**: `accepted`
- **정한 사람**: 사용자([스펙](../../../docs/features/browser/agent-browser/spec.md) 의 결정 표)
- **관련 코드**: [`McpBrowserTabCalls`](../../../backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java), [`BrowserToolSites`](../../../backend/core/src/main/java/com/bifos/assistant/runtime/application/BrowserToolSites.java)
- **관련 문서**: [설계](../../../docs/features/browser/agent-browser/design.md), [흐름](../../../docs/features/browser/agent-browser/flow.md), [돈이 나가는 일만 승인하는 규칙](../../../docs/features/connectors/connector-policy/README.md#돈이-나가는-일만-승인한다)
