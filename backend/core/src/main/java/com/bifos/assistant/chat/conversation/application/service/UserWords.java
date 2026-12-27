package com.bifos.assistant.chat.conversation.application.service;

import com.bifos.assistant.chat.conversation.application.dto.SaidWords;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 사용자가 대화에 직접 쓴 글을 읽는다. 비서가 쓴 제안을 눌러 보낸 글은 사용자의 말이 아니라 뺀다({@link ChatMessage#saidByUser()}). */
@Component
@RequiredArgsConstructor
public class UserWords {
    /** 읽는 글 수다. 나중 글이 뜻을 정하므로 최근 것부터 센다. */
    private static final int LIMIT = 10;
    private final ChatMessageRepository messages;


    /** 그 대화에 그 사용자가 {@code at} 부터 쓴 글이다. 보낸 순서다. */
    @Transactional(readOnly = true)
    public List<SaidWords> since(Long userId, Long conversationId, Instant at) {
        return messages.findByConversationIdAndRoleAndSenderUserIdAndCreatedAtGreaterThanEqualOrderByIdDesc(conversationId, MessageRole.USER, userId, at,
            PageRequest.of(0, LIMIT)).reversed().stream()
            .flatMap(message -> message.saidByUser().map(text -> new SaidWords(message.createdAt(), text)).stream()).toList();
    }


    /** 그 메시지와 그 뒤에 그 사용자가 쓴 글이다. 그 사용자의 그 대화의 메시지가 아니면 빈 목록이다. */
    @Transactional(readOnly = true)
    public List<SaidWords> from(Long userId, Long conversationId, Long messageId) {
        return messages.findById(messageId)
            .filter(message -> Objects.equals(message.senderUserId(), userId) && Objects.equals(message.conversationId(), conversationId))
            .map(message -> since(userId, conversationId, message.createdAt())).orElse(List.of());
    }
}
