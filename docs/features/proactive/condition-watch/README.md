# 조건 지켜보기

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskCheckRuns.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/WatchResume.java`, `backend/core/src/main/java/com/bifos/assistant/task/domain/DailyRuns.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/watch/application/WatchResults.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/domain/WatchResultBlock.java`, `web/src/components/task/watch-list.tsx`, `web/src/components/chat/watch-actions.tsx`

"표가 나오면 알려 줘" 처럼 조건을 기다리는 부탁을 비서가 정해진 간격으로 확인하고, 조건이 맞으면 알리고 이어서 할 단추를 보이는 기능이다. 사용자가 멈추라고 할 때까지 계속 본다.
흐름 그림은 [흐름](flow.md), 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

시각과 하루 한도는 [예약 작업](../schedule/README.md) 을 함께 쓴다.

[부탁한 메일](../mail-watch/README.md)은 새 메일에 따라 확인하는 종류로 설계했다. 목록, 멈추기, 이어서 하기를 함께 쓰고, 하루 발화 한도는 메일 확인에 적용하지 않는다.
