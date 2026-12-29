# 되풀이한 부탁의 예약 제안

상태: 구현됨

covers: `docs/features/proactive/repeat-schedule/spec.md`, `docs/features/proactive/repeat-schedule/design.md`, `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/RepeatAskFacts.java`, `backend/quality/src/main/resources/quality/bundles/repeat-schedule.json`

사용자가 같은 부탁을 3번 되풀이하면 비서가 "매주 월요일 아침에 해 둘까요?" 처럼 예약을 제안하는 기능이다. 제안은 하루 한 번 만드는 비서의 제안 가운데 한 장으로 할 일 화면의 "추천" 탭에 나오고, 사용자가 "시작하기" 를 눌러야 예약 작업이 생긴다. "숨기기" 를 누르면 30일 동안 같은 제안을 쉰다.

처음 볼 곳은 이렇다.

- 지난 부탁, 반복 예약 작업, 쉬는 예약 제안 모으기: `backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/RepeatAskFacts.java`
- 모델에 주는 예약 카드 지시의 글: [`task-suggestions` 지시문](../../../../backend/core/src/main/resources/db/instructions/README.md)의 `repeat`. 붙이는 조건은 `backend/core/src/main/java/com/bifos/assistant/proactive/check/suggest/application/TaskSuggestInstructions.java`
- 부탁 번호 검사: `backend/core/src/main/java/com/bifos/assistant/proactive/check/suggest/application/TaskSuggestReceiver.java`, 저장: 같은 폴더의 `TaskSuggestResults.java`
- 모델 판단을 보는 품질 묶음: `backend/quality/src/main/resources/quality/bundles/repeat-schedule.json`. 고르기 문항은 실제 지시 글을 그대로 담아, 지시를 고치면 문항도 고친다

요구와 결정은 [스펙](spec.md)이, 앞 흐름과 지금 흐름의 그림, 구조와 실패 처리는 [기술 설계](design.md)가 갖는다.

이웃 기능은 아래 문서에서 본다.

- [맡길 일 목록](../../agent/task-catalog/README.md): 하루 한 번 만드는 비서의 제안과 할 일 화면의 "추천" 탭. 이 기능이 쓰는 구조다
- [예약 작업](../schedule/README.md): 예약한 일을 만들고 때가 되면 돌리는 기능
- [이어서 하던 행동 제안](../next-step-habit/README.md): 일이 끝난 뒤 이어서 하던 행동을 대화에서 권하는 기능
