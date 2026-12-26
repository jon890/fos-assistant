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
