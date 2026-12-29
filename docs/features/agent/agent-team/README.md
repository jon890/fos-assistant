# 에이전트 팀

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/agent/domain/AgentIntroduction.java`, `backend/core/src/main/java/com/bifos/assistant/agent/domain/type/AgentColor.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentCapabilitiesReader.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorNameLookup.java`, `web/packages/shared/src/components/agent/agent-badge.tsx`, `web/packages/shared/src/components/agent/agent-introduction-section.tsx`, `web/packages/shared/src/lib/agent-badge.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationLineNotifier.java`, `web/src/components/chat/delegation-lines.tsx`, `web/src/lib/delegation.ts`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`, `web/src/components/connector/connector-connected-notice.tsx`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/MentionLines.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/MentionInputs.java`, `web/src/lib/mention.ts`, `backend/core/src/main/java/com/bifos/assistant/agent/application/PrimaryAgents.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomConversations.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/RoomController.java`, `web/src/app/(home)/page.tsx`, `web/src/lib/room.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java`, `backend/core/src/main/resources/db/instructions/changes/delegation-targets/`

사용자가 에이전트를 이름표와 소개로 구분해 보고, 기본 비서와 전문 에이전트가 나눠 일하는 기능이다.
사용자마다 기본 비서와 늘 이어지는 대화방이 하나 있고, 연결한 서비스는 기본 비서에 붙어 비서가 직접 쓴다. 셸이 필요한 독립 기능(예: 커리어)만 그 연결을 맡는 전문 에이전트를 만들고, 비서가 그 일을 맡긴다.
대화방, 맡기기, 맡긴 줄과 결과 답, 전문 에이전트 만들기의 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖는다.

## 정한 규칙

- **소개는 사람이 쓴다**: 에이전트마다 한 줄 소개, 아이콘, 색을 주인과 `ADMIN` 이 고친다. 이름만으로는 비서도 사용자도 「쇼핑 담당」 과 「기차 담당」 이 무엇을 하는지 가리지 못한다(2026-11-10 사용자 결정).
- **소개는 짧게 둔다**: 다른 사용자가 쓴 글이 `agent_list` 로 모델에게 들어가고, 길수록 낡기 쉽다. 상한은 `AgentIntroduction` 이 갖는다(2026-11-10).
- **모델이 소개를 만들지 않는다**: 실행 비용이 들고 문장이 매번 바뀐다(2026-11-10 사용자 결정).
- **할 수 있는 일은 저장하지 않는다**: 붙은 플러그인과 올린 스킬의 이름을 읽을 때 모은다. 저장하면 연결을 붙이고 뗄 때마다 함께 고쳐야 하고, 빠뜨리면 낡는다(2026-11-10).
- **소개가 비었을 때**: 할 수 있는 일을 대신 보인다(2026-11-10).
- **소개를 두는 곳**: Hermes 가 읽지 않는 화면 값이라 `SOUL.md` 가 아니라 `agent` 테이블에 둔다(2026-11-10).

**비서가 Hermes 안에서 맡긴 하위 작업**

끝을 알고 답을 여는 구조는 [ADR-20261117 / native-delegation-wake](../../../adr/ADR-20261117-native-delegation-wake.md) 가 갖는다.

- **1시간 동안 끝 소식이 없으면 알림 줄만 남긴다**: Hermes 가 다시 뜨면 하위 작업이 사라져 소식이 오지 않는다. 사라진 작업에 모델 비용을 쓰지 않는다(사용자 결정 2026-11-17).
- **사용자가 중지한 답의 하위 작업은 자동 답을 열지 않는다**: 중지는 멈추라는 뜻이다. 알림 줄만 남기고, 결과는 사용자가 다음 메시지를 보낼 때 함께 넣는다(사용자 결정 2026-11-17).

## 처음 볼 곳

- 소개와 할 수 있는 일 읽기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentCapabilitiesReader.java`
- 대화방과 날이 바뀐 첫 메시지: `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java`, `backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomConversations.java`
- 맡길 수 있는 에이전트 구역: `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java`
- 맡긴 줄: `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java`, 화면은 `web/src/components/chat/delegation-lines.tsx`
- 전문 에이전트 만들기: `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`
- 이름표: `web/packages/shared/src/components/agent/agent-badge.tsx`
