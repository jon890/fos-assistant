# rule-21

요청 밖 가상 스레드는 BackgroundTasks로 시작하고, 가상 스레드 실행기를 직접 만들지 않는다.

검사: [VIRTUAL_THREADS_ONLY_THROUGH_BACKGROUND_TASKS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [NO_UNMANAGED_VIRTUAL_THREAD_EXECUTORS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

요청 밖 작업의 종료를 테스트와 애플리케이션 수명 관리가 기다릴 수 있게 한다. 직접 만든 실행기는 그 추적을 우회하므로 예외를 두지 않는다.
HTTP 연결에 묶인 ChatEventStreams와 NotificationEventStreams만 직접 가상 스레드를 시작할 수 있다.
