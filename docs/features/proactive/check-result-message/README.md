# 살펴보기 결과 메시지

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomResults.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultLines.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckSpotAnswerResults.java`, `web/src/components/chat/result-message.tsx`, `web/src/lib/room.ts`

먼저 살펴보기 결과를 기본 대화에 출처 아이콘과 다음 할 일이 보이는 메시지로 남기는 기능이다. 범위와 인수 조건은 [스펙](spec.md)이, 저장 모양과 모듈 책임은 [설계](design.md)가 갖는다.

## 지금 동작

- 기본 대화의 `SYSTEM` 줄 가운데 머리가 `[결과 메시지] ` 인 줄을 결과 메시지로 읽는다. Control Plane 은 `RoomLines` 와 `RoomResults` 가, 화면은 `web/src/lib/room.ts` 가 같은 머리와 같은 규칙으로 읽는다.
- 결과 메시지는 옮긴 줄과 같은 규칙을 받는다. 다시 생성과 질문 묶음에서 빠지고, 답장으로 집으면 JSON 대신 "이름의 결과" 로 시작하는 읽을 수 있는 글이 바깥 글로 감싸여 들어간다.
- 화면은 결과 메시지를 저장된 에이전트 이름표를 단 답 줄로 그린다. 줄마다 출처 아이콘과 평문, 원문과 연결 화면과 승인 자리 링크, 답장하기와 자세히 보기 단추, 그 결과의 할 일 제안 카드를 둔다. 플러그인 아이콘은 `GET /api/v1/connectors/icons`(카탈로그 캐시만 읽는다)로 받는다.
- 단추, 매일 깨우기, 사건 감지 살펴보기가 끝나면 회색 요약 줄 대신 결과 메시지를 남긴다. 확인 줄은 그 실행 트리의 도구 사건(성공한 플러그인, 웹 읽기)과 사건 묶음으로, 실패 줄은 실패만 한 플러그인 호출과 블록의 확인하지 못한 출처 글로 만든다. 제안 수와 기다리는 승인 수는 끝날 때 센다.
- 사람이 없는 살펴보기의 결과에는 셸 호출 횟수와 실행 기록 링크를 함께 둘 수 있다. 결과 메시지가 없을 때 알리는 방식은 [셸 사용 알림](../proactive/README.md#셸-사용-알림)이 갖는다.
- 새 발견, 질문, 확인하지 못한 출처, 제안, 승인 다섯 칸이 모두 비면 남기지 않는다. 남기는 때와 줄 규칙은 [설계](design.md) 의 "결과 메시지를 남기는 때(PR1)" 와 "줄을 만드는 규칙" 이 갖는다.
- 승인 뒤 점검 자리에서 이어진 살펴보기 답도 결과 메시지로 남고 옮긴 줄은 없다. `DelegationWakeService` 가 점검 자리의 답을 port `CheckSpotAnswers` 로 넘기면 `CheckSpotAnswerResults` 가 만든다. 결과 블록이 있으면 처음 살펴보기와 같이 판정하고(이미 알린 것은 최근 보고, 신선도 기준은 그 살펴보기의 시작 시각) 블록 제안을 같은 길로 저장한 뒤 같은 줄 규칙의 `CHECK` 로 만든다. 다섯 칸이 모두 비면 남기지 않는다. 블록이 없으면 블록 앞 답 글을 자세히 보기에 둔 `CHECK_ANSWER` 이고, 화면은 그 글의 첫 선택 카드나 결과 카드 앞까지를 세 줄 높이로 보인다. 만들다 실패하면 로그만 남긴다.

살펴보기가 기본 대화에 남기는 것 전체는 [먼저 살펴보기](../proactive/README.md) 의 "대화에 남는 것" 절이 갖는다.
