# 지난 대화 화면 없애기와 예전 대화 정리

상태: 설계까지

설정의 "지난 대화" 화면을 없애고, 모든 사용자의 기본 대화 밖 대화를 정리하며, 먼저 살펴보기의 결과를 점검 대화 대신 기본 대화의 알림 줄로 남기는 기능이다. 요구와 결정은 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다. 구현 전이라 지금 동작은 아직 적지 않는다.

covers: `web/src/app/settings/history/`, `web/src/components/shell/history-list.tsx`, `backend/src/main/java/com/bifos/assistant/chat/conversation/application/CheckConversations.java`
