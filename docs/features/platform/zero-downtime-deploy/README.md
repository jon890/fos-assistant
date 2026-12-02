# 무중단 배포

상태: 스펙만

배포가 비서가 하던 일을 끊지 않고 배포 순간 보낸 메시지도 잃지 않게 하는 기능이다. 합의한 요구와 결정은 [스펙](spec.md)이 갖고, 이 파일은 지금 동작하는 것만 적는다. 아직 구현하지 않았다.

covers: `backend/src/main/java/com/bifos/assistant/chat/recovery/application/RestartReconciler.java`, `backend/src/main/java/com/bifos/assistant/chat/conversation/application/PendingMessageStore.java`, `backend/src/main/java/com/bifos/assistant/task/application/TaskDispatcher.java`
