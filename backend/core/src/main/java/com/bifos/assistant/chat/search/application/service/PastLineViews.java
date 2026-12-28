package com.bifos.assistant.chat.search.application.service;

import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.search.application.dto.PastAttachment;
import com.bifos.assistant.chat.search.application.dto.PastLineText;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.domain.PastLine;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 찾기와 읽기가 함께 쓰는 것이다. 지금 질문의 자리를 정하고, 줄에 날짜와 첨부, 링크를 붙인다. */
@Component
@RequiredArgsConstructor
class PastLineViews {
    private final ChatMessageRepository messages;
    private final ConversationRepository conversations;
    private final AttachmentService attachments;
    private final ExecutionQuestions questions;
    private final ServiceTimeProperties serviceTime;


    /**
     * 지금 답하는 질문의 메시지 번호다. 이 번호부터 뒤는 찾지 않는다. 예약 작업의 turn 은 실행에 질문을 잇지 않으므로 그 실행이 시작할 때 그 대화의
     * 마지막 질문(예약한 지시)으로 정한다.
     */
    long currentQuestion(AgentExecution execution) {
        return questions.messageIdOf(execution.id())
            .or(() -> messages.findFirstByConversationIdAndRoleAndSteerStateIsNullAndCreatedAtLessThanEqualOrderByIdDesc(
                execution.conversationId(), MessageRole.USER, execution.startedAt()).map(ChatMessage::id))
            .orElse(Long.MAX_VALUE);
    }


    /** 줄마다 {@code text} 로 정한 글을 담는다. 순서는 받은 그대로다. */
    List<PastLineView> of(Collection<PastLine> lines, Function<PastLine, PastLineText> text) {
        Map<Long, List<Long>> byConversation = lines.stream().collect(Collectors.groupingBy(
            line -> line.message().conversationId(), Collectors.mapping(line -> line.message().id(), Collectors.toList())));
        Map<Long, Conversation> rooms = conversations.findAllById(byConversation.keySet()).stream()
            .collect(Collectors.toMap(Conversation::id, Function.identity()));
        Map<Long, List<ChatAttachment>> attached = new HashMap<>();
        byConversation.forEach((conversation, ids) -> attachments.ofMessages(conversation, ids)
            .forEach(attachment -> attached.computeIfAbsent(attachment.messageId(), id -> new ArrayList<>()).add(attachment)));
        return lines.stream().map(line -> {
            ChatMessage message = line.message();
            PastLineText shown = text.apply(line);
            return new PastLineView(message.id(), message.createdAt().atZone(serviceTime.zone()), line.fromUser(), shown.text(), shown.cut(),
                counted(attached.getOrDefault(message.id(), List.of())), link(rooms.get(message.conversationId()), message.id()));
        }).toList();
    }


    /** 화면에서 열리는 것은 기본 대화뿐이다. 다른 대화의 줄은 날짜만 준다. */
    private static String link(Conversation conversation, Long messageId) {
        return conversation == null || conversation.purpose() != ConversationPurpose.ROOM
            ? null
            : "/chat/" + conversation.publicId() + "?atMessage=" + messageId;
    }


    private static List<PastAttachment> counted(List<ChatAttachment> attachments) {
        List<PastAttachment> counted = new ArrayList<>();
        for (boolean photo : new boolean[] {true, false}) {
            for (boolean available : new boolean[] {true, false}) {
                long count = attachments.stream().filter(one -> one.isPhoto() == photo && one.isVisible() == available).count();
                if (count > 0) {
                    counted.add(new PastAttachment(photo ? "photo" : "document", count, available));
                }
            }
        }
        return counted;
    }
}
