# 지난 대화 화면 없애기와 예전 대화 정리

상태: 구현됨

설정의 "지난 대화" 화면을 없애고, 평가 전용 사용자를 제외한 옛 대화를 정리하며, 먼저 살펴보기의 결과를 점검 대화 대신 기본 대화의 알림 줄로 남기는 기능이다. 요구와 결정은 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다.

covers: `web/src/app/settings/history/`, `web/src/components/chat-panel.tsx`, `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/CheckConversations.java`, `backend/core/src/main/java/com/bifos/assistant/chat/purge/application/CheckRunSpots.java`

## 지금 동작

단추, 매일 깨우기, 사건 감지 살펴보기는 살펴보기마다 새 점검 자리(`CHECK_RUN`)에서 돌고, 끝나면 기본 대화에 결과 메시지 하나를 남긴다. 요약 알림 줄은 [살펴보기 결과 메시지](../../proactive/check-result-message/README.md) 가 바꿨다. 정리기가 도는 실행과 열린 승인, 넘기기가 없어진 자리를 지운 것으로 적는다. 입력과 중복 판정, 매일 깨우기 건너뛰기, 제안 상한은 대화 번호 대신 사용자와 에이전트로 읽고, 살펴보기 제안은 기본 대화에 둔다. 에이전트 화면의 "지금 살펴보기" 는 화면을 옮기지 않고 안내를 보이며, 살펴보기가 도는 동안 상태를 다시 읽고 끝나면 끝났다는 안내로 바꾼다. 자세한 규칙은 [먼저 살펴보기 README](../../proactive/proactive/README.md) 의 "점검 자리" 와 "대화에 남는 것" 이 갖는다. 살펴보기에서 승인이 필요하거나 제어를 넘겼다면 기본 대화 맨 아래에서 처리한다.

설정의 지난 대화와 사용자 대화 목록 API를 없앴다. 예전 설정 주소는 설정으로 가고, 기본 대화 밖의 주소를 열면 기본 대화로 간다. 지운 대화의 식별자는 예약 작업 실행, 내 파일, 스킬 사용 목록에서 빠진다.

마이그레이션이 평가 전용 사용자를 빼고 옛 대화에 지운 시각을 적는다. 기본 대화와 새 점검 자리는 보존한다. 옛 대화의 피드백, 받아들이지 않은 제안, 보고 본문을 함께 정리한다. 메시지와 첨부, 실행 본문은 기존 대화 정리 작업이 지운다.
