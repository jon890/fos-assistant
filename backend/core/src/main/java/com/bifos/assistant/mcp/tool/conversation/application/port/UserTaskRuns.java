package com.bifos.assistant.mcp.tool.conversation.application.port;

/**
 * 어느 루트 실행이 사용자가 등록한 예약 작업의 turn 인지 묻는 port 다(docs/features/chat/conversation-search/design.md 의 「권한 경계」).
 *
 * <p>예약 발화의 실행은 {@code task_run} 이 갖고 {@code task} 는 {@code mcp} 보다 위층이라, {@code task} 가 이 port 를 구현한다.
 */
public interface UserTaskRuns {

    /** 그 루트 실행이 사용자가 등록한 예약 작업의 turn 인가. 살펴보기, 아침 브리핑, 플러그인이 만든 작업은 거짓이다. */
    boolean startedByUserTask(Long rootExecutionId);
}
