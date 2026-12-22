package com.bifos.assistant.chat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.util.ReflectionTestUtils;

/** 다시 생성 기능이 있던 때의 답 버전 이력을 만드는 검사 전용 도우미다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HistoricalChatMessages {

    public static ChatMessage regeneratedAnswer(
        Long conversationId, String content, Long executionId, Long replacesMessageId, Instant now) {
        ChatMessage message = ChatMessage.fromAssistant(conversationId, content, executionId, now);
        ReflectionTestUtils.setField(message, "replacesMessageId", replacesMessageId);
        return message;
    }
}
