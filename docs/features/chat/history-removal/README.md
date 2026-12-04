# 지난 대화 화면 없애기와 예전 대화 정리

상태: 일부 구현

설정의 "지난 대화" 화면을 없애고, 모든 사용자의 기본 대화 밖 대화를 정리하며, 먼저 살펴보기의 결과를 점검 대화 대신 기본 대화의 알림 줄로 남기는 기능이다. 요구와 결정은 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다.

covers: `web/src/app/settings/history/`, `web/src/components/shell/history-list.tsx`, `backend/src/main/java/com/bifos/assistant/chat/conversation/application/CheckConversations.java`, `backend/src/main/java/com/bifos/assistant/chat/purge/application/CheckRunSpots.java`

## 지금 동작

PR1 이 들어갔다. 단추, 매일 깨우기, 사건 감지 살펴보기는 살펴보기마다 새 점검 자리(`CHECK_RUN`)에서 돌고, 끝나면 기본 대화에 결과 메시지 하나를 남긴다. 요약 알림 줄은 [살펴보기 결과 메시지](../../proactive/check-result-message/README.md) 가 바꿨다. 정리기가 도는 실행과 열린 승인, 넘기기가 없어진 자리를 지운 것으로 적는다. 입력과 중복 판정, 매일 깨우기 건너뛰기, 제안 상한은 대화 번호 대신 사용자와 에이전트로 읽고, 살펴보기 제안은 기본 대화에 둔다. 에이전트 화면의 "지금 살펴보기" 는 화면을 옮기지 않고 안내를 보이며, 살펴보기가 도는 동안 상태를 다시 읽고 끝나면 끝났다는 안내로 바꾼다. 점검 자리는 지난 대화 목록에 보이지 않는다. 자세한 규칙은 [먼저 살펴보기 README](../../proactive/proactive/README.md) 의 "점검 자리" 와 "대화에 남는 것" 이 갖는다.

지난 대화 화면과 목록 API, 옛 대화 정리 마이그레이션은 PR2 가 한다.
