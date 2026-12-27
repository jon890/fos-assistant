package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.memory.application.port.LaterUserMessages;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 대화의 기억 지우기가 되돌리기 시간을 정할 때와, 구매 단추를 막은 화면을 사용자가 넘기라고 했는지 볼 때 묻는 사용자 메시지 시각이다. 계약은 {@link LaterUserMessages} 가 갖는다. */
@Component
@RequiredArgsConstructor
class ConversationLaterUserMessages implements LaterUserMessages {
    private final ChatMessageRepository messages;


    @Override
    public boolean sentAfter(Long userId, Long conversationId, Instant at) {
        return messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(conversationId, MessageRole.USER, userId, at);
    }
}
