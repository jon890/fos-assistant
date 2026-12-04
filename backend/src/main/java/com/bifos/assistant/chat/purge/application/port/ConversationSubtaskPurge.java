package com.bifos.assistant.chat.purge.application.port;

/** 지운 대화의 하위 작업 줄을 지우는 경계다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」). */
public interface ConversationSubtaskPurge {

    /** 그 대화의 하위 작업 줄을 모두 지운다. 대화 줄을 잠근 부르는 쪽의 트랜잭션 안에서만 돈다. */
    void deleteSubtasks(Long conversationId);
}
