# 무중단 배포

상태: 설계까지

배포가 비서가 하던 일을 끊지 않게 하고 배포를 5분 안에 끝내는 기능이다. 합의한 요구와 결정은 [스펙](spec.md)이, 구조와 경계는 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다. 아직 구현하지 않았다.

covers: `backend/src/main/java/com/bifos/assistant/chat/recovery/application/RestartReconciler.java`, `backend/src/main/java/com/bifos/assistant/chat/conversation/application/PendingMessageStore.java`, `backend/src/main/java/com/bifos/assistant/task/application/TaskDispatcher.java`
