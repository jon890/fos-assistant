# 일마다 브라우저

상태: 일부 구현

covers: `docs/features/browser/browser-per-subtask/spec.md`, `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserSeats.java`, `backend/core/src/main/java/com/bifos/assistant/browser/lock/`

비서가 하위 작업마다 필요한 브라우저를 받아, 한 작업이 로그인이나 사람 입력을 기다리는 동안 다른 작업도 진행할 수 있다. 사용자마다 동시에 최대 4개를 쓰며 서버 전체 상한도 지킨다. 사람은 비서가 화면 입력을 부탁한 카드에서 그 작업의 화면을 연다.

지금 동작은 [흐름](flow.md)이 그림과 함께 설명한다. 요구와 결정은 [스펙](spec.md)에서 본다. 배정과 회수 방식, 메모리 측정 결과는 [기술 설계](design.md)에 있다.

남은 일은 설계의 PR 나눔 3번인 대기 안내와 끝난 화면 표시를 다듬는 것이다.
