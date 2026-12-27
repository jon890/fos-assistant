package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;

/** 자리를 가진 평가 대화 하나다. */
public record EvaluationConversation(Long id, ConversationPurpose purpose, EvaluationSession session) {

    /** 늘 이어지는 기본 대화방인가. 지우지 않고 비우기만 한다. */
    public boolean room() {
        return purpose == ConversationPurpose.ROOM;
    }
}
