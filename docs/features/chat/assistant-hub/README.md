# 비서 중심 대화

상태: 구현됨

사용자는 늘 기본 비서와만 대화하고, 전문 에이전트는 비서가 불러 맡기는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖는다.

covers: `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/DelegationWaiter.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/delegation/application/ChildRunEvents.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/delegation/application/ChildRunRecording.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationActivityNotifier.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationActivityEvents.java`, `web/src/components/chat/activity/activity-delegation.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationEntry.java`, `backend/core/src/main/java/com/bifos/assistant/orchestration/work/application/SkillDelegations.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/SkillDelegationQuestions.java`, `web/src/components/chat/use-skill-delegation.ts`

입구, 맡기고 기다리기, 스킬 맡기기, 연결 붙이기의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 맡긴 일 기다리기: `DelegationWaiter`
- 기본 대화와 기본 비서: `PrimaryAgents`, `RoomConversations`
- 비서에서 만든 전문 에이전트: `SpecialistAgentCreator`

## 배포 뒤 확인

Hermes 와 주고받는 것을 바꿨으므로 배포한 뒤 평가 계정으로 한 번씩 왕복한다. 항목과 통과 기준은 [스펙](spec.md) 의 「배포 뒤 왕복 확인」 이 갖고, 실행 방법과 운영 값은 `fos-home-infra` 가 갖는다.
