# 에이전트 팀

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/agent/domain/AgentIntroduction.java`, `backend/core/src/main/java/com/bifos/assistant/agent/domain/type/AgentColor.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentCapabilitiesReader.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorNameLookup.java`, `web/packages/shared/src/components/agent/agent-badge.tsx`, `web/packages/shared/src/components/agent/agent-introduction-section.tsx`, `web/packages/shared/src/lib/agent-badge.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationLineNotifier.java`, `web/src/components/chat/delegation-lines.tsx`, `web/src/lib/delegation.ts`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`, `web/src/lib/specialist-agent.ts`, `web/src/components/agent/specialist-agent-form.tsx`, `web/src/components/agent/specialist-agent-offer.tsx`, `web/src/components/agent/specialist-agent-dialog.tsx`, `web/src/components/connector/connector-connected-notice.tsx`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/MentionLines.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/MentionInputs.java`, `web/src/lib/mention.ts`, `backend/core/src/main/java/com/bifos/assistant/agent/application/PrimaryAgents.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomConversations.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/RoomController.java`, `web/src/app/(home)/page.tsx`, `web/src/lib/room.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java`

사용자가 에이전트를 이름표와 소개로 구분해 보고, 기본 비서와 전문 에이전트가 나눠 일하는 기능이다.
사용자마다 기본 비서와 늘 이어지는 대화방이 하나 있고, 서비스를 연결하면 그 연결만 맡는 전문 에이전트를 만들어 비서가 그 일을 맡긴다.
대화방, 맡기기, 맡긴 줄과 결과 답, 전문 에이전트 만들기의 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖는다.

처음 볼 곳은 이렇다.

- 소개와 할 수 있는 일 읽기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentCapabilitiesReader.java`
- 대화방과 날이 바뀐 첫 메시지: `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomConversations.java`
- 맡길 수 있는 에이전트 구역: `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java`
- 맡긴 줄: `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java`, 화면은 `web/src/components/chat/delegation-lines.tsx`
- 전문 에이전트 만들기: `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`
- 이름표: `web/packages/shared/src/components/agent/agent-badge.tsx`
