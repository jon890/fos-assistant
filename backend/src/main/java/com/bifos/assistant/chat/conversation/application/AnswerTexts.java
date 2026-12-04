package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 한 대화 안에서 실행이나 메시지 번호로 답 본문을 읽는다. 완료한 일이 맡긴 일의 결과 한 줄을 만들 때 쓴다. 부르는 쪽이 대화 주인을 확인했다. */
@Service
@RequiredArgsConstructor
public class AnswerTexts {
    private final ChatMessageRepository messages;


    /** 실행마다 그 실행이 남긴 가장 늦은 답 본문이다. 답이 없는 실행은 맵에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, String> ofExecutions(Long conversationId, Collection<Long> executionIds) {
        List<Long> present = executionIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, String> found = new HashMap<>();
        if (present.isEmpty()) {
            return found;
        }
        messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(conversationId, present, MessageRole.ASSISTANT)
            .forEach(message -> found.put(message.executionId(), message.content()));
        return found;
    }


    /** 메시지 번호마다 본문이다. 그 대화에 없는 번호는 맵에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, String> ofMessages(Long conversationId, Collection<Long> messageIds) {
        List<Long> present = messageIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, String> found = new HashMap<>();
        if (!present.isEmpty()) {
            messages.findByConversationIdAndIdIn(conversationId, present).forEach(message -> found.put(message.id(), message.content()));
        }
        return found;
    }
}
