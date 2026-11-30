# 기본 대화 하나 PR1b1 인수 검증 계획

PR1b1 은 서버 판정만 담는다. 화면 쪽 인수 조건(대화 목록과 「새 대화」 가 없음, 보관함 화면, 탭 바)은 PR1b2 가 증명한다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 기본 비서가 있는 사용자와 없는 사용자 | 대화 번호 없이 `POST /api/v1/chat/messages`, `POST /api/v1/chat/conversations`(다른 에이전트 코드 포함), 스킬 맡기기를 보낸다. `ConversationPublicIdTest`, `ConversationEntryTest`, `SkillDelegationTest` | 모두 기본 대화의 번호를 돌려주고 대화 수가 늘지 않는다. 기본 비서가 없으면 `AGENT_NOT_FOUND` | Control Plane 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ1 | 한도에 닿은 사용자 | 대화 번호 없이 보내 `USER_BUSY` 를 받는다. `UserExecutionLimitChatTest` | 기본 대화가 지워지지 않고 메시지도 남지 않는다 | Control Plane 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 쇼핑 담당과의 지난 대화, 기본 비서와의 지난 대화, 점검 대화, 평가 전용 사용자의 보통 대화 | 보내기, 흐르는 보내기, 다시 생성, 결과 다시 전달, 대기 메시지를 보낸다. `ReadOnlyConversationTest` | 세 대화는 `VALIDATION_FAILED` 이고 아무것도 저장하지 않는다. 평가 사용자의 보통 대화는 보낸다. 대화 응답의 `writable` 은 기본 대화만 참 | Control Plane 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 지난 대화 | 이름 바꾸기를 서비스와 HTTP 로 보낸다. `ConversationManageTest`, `ConversationPublicIdTest`, `RoomConversationTest` | 모든 대화에서 `VALIDATION_FAILED`, 제목은 그대로 | Control Plane 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 대기 줄이 남은 지난 대화와 점검 대화 | 앞 turn 이 끝나 다음 차례를 정한다. `ReadOnlyConversationTest`, `ProactiveCheckLimitTest` | 대기 줄은 보내지 않고 멈춘다(`held`) | Control Plane 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ1, REQ2 | 브라우저 검사가 함께 쓰는 사용자 | `검사:전체` 라벨로 브라우저 shard 를 돌린다 | 검사마다 기본 대화가 비워져 앞 검사의 대화가 섞이지 않고 기존 화면 검사가 통과한다 | GitHub Actions 브라우저 검사 | worker | push: Draft PR 에 라벨을 붙였다 | PR 전 |
