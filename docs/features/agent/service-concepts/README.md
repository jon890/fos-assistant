# 서비스 개념

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/connector/application/McpConnectorListTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpTaskTools.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/TaskAgentRequests.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpProposeTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpListTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpDoneTool.java`, `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpAgentRequests.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/memory/application/McpMemoryForgetTool.java`, `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java`, `backend/quality/src/main/resources/quality/bundles/service-concepts.json`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/ArtifactService.java`

사용자가 대화에서 서비스의 기능(예약 작업, 기억, 할 일, 외부 서비스 연결, 모델 단계, 에이전트 고르기, 파일 공간)을 평소 말로 부르면 에이전트가 알아듣고 직접 처리하거나 그 화면으로 안내하는 기능이다.
모든 실행의 공통 지시문에 개념 목록이 들고, 에이전트는 예약 작업과 할 일을 도구로 바로 다루며, 예약 작업 지우기도 승인 카드 없이 바로 한다. 연결한 서비스는 비서에 저절로 붙어 붙이는 도구가 없다.
개념을 알아듣고 도구, 카드, 화면 링크로 이어지는 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`service-concepts/spec.md`](spec.md), 구조는 설계 [`service-concepts/design.md`](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 개념 목록의 원본: `backend/core/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java`
- 예약 작업 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpTaskTools.java`
- 할 일과 기억 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpProposeTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpListTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpDoneTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/memory/application/McpMemoryForgetTool.java`
- 연결 안내: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/connector/application/McpConnectorListTool.java`
- 평가 묶음: `backend/quality/src/main/resources/quality/bundles/service-concepts.json`

## 정한 규칙

에이전트가 사용자의 서비스 데이터를 직접 바꿀 때의 규칙이다.

- **직접 처리한다**: 예약 작업을 만들고 고치고 멈추고 다시 켜는 일은 승인 카드 없이 바로 한다. 사용자가 화면에서 되돌릴 수 있기 때문이다(사용자 결정, 2026-11-20).
- **지우기도 바로 한다**: 예약 작업과 기억을 지울 때 승인 카드를 띄우지 않는다. 카드는 돈이 나가는 일에만 쓴다([돈이 나가는 일만 승인하는 규칙](../../connectors/connector-policy/README.md#돈이-나가는-일만-승인한다), 기억은 2026-12-06, 예약 작업은 2026-12-20).
- **시킨 할 일만 바로 만든다**: 사용자가 직접 시킨 할 일은 바로 챙기고, 에이전트가 스스로 판단한 할 일은 제안으로 남긴다. 직접 시켰는지는 모델의 인자와 실행이 시작된 까닭을 함께 본다(2026-11-20).
- **사람이 없는 실행**: 예약 작업 만들기와 고치기는 같은 규칙으로 연다. 바깥 글에 숨은 지시가 비용이 드는 작업을 만들 수 있다는 위험을 사용자가 알고 골랐고, 작업 수와 간격의 한도가 상한이다(사용자 결정, 2026-11-20).
- **사람이 없으면 지우지 않는다**: 예약 작업 지우기와 원고를 외부에 임시저장하는 일은 사람이 없는 실행과 그 실행이 맡긴 일에서 거절한다. 숨은 지시가 작업을 지우거나 원고를 밖에 저장하지 못하게 하려는 것이다. 사람이 대화에서 맡긴 일은 허용한다(2026-12-21).
- **새 쓰기 도구를 더할 때**: 되돌릴 수 있는지, 사람이 없는 실행에서 받을지를 먼저 정하고 도구 선언(`McpToolRule`)에 적는다.

사람이 없는 실행이 바깥 서비스에 쓰지 못하게 하는 경계는 [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)가 갖는다.
