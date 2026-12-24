# 조건 지켜보기

상태: 스펙만

covers: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskCheckRuns.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/WatchResume.java`, `backend/core/src/main/java/com/bifos/assistant/task/domain/DailyRuns.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/WatchResults.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/domain/WatchResultBlock.java`, `web/src/components/task/watch-list.tsx`, `web/src/components/chat/watch-actions.tsx`

"표가 나오면 알려 줘" 처럼 조건을 기다리는 부탁을 비서가 정해진 간격으로 확인하고, 조건이 맞으면 알리고 이어서 할 단추를 보이는 기능이다. 사용자가 멈추라고 할 때까지 계속 본다.
흐름 그림은 [흐름](flow.md), 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

네 단계(확인, 만들기, 이어서 하기, 화면)의 코드는 들어왔고 실제 모델로 하는 로컬 검증이 남았다. 검증을 마치면 맨 위 상태를 「구현됨」 으로 바꾸고 `node scripts/docs/area-index.ts` 로 영역 목록을 다시 만든다.

시각과 하루 한도는 [예약 작업](../schedule/README.md) 을 함께 쓴다.
