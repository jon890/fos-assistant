package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 직접 쓴 메시지를 인용한 글로 찾고 번호로 다시 읽는다(docs/features/proactive/condition-watch/design.md 의 「만들기」, 「이어서 하기」). 단추나 서버가 대신
 * 넣은 글은 직접 쓴 글이 아니다({@link ChatMessage#typed()}).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TypedMessages {

    /** 인용한 글을 찾는 최근 사용자 메시지 수다. */
    static final int SCAN = 200;

    private final ChatMessageRepository messages;
    private final ConversationRepository conversations;


    /**
     * 인용한 글이 그대로 든 가장 최근 메시지의 번호를 보낸 순서로 준다. 한 메시지에서 여럿을 인용했으면 한 번만 든다.
     *
     * @param conversationId 찾을 대화. 요청자의 지우지 않은 대화가 아니면 찾지 못한 것이다
     * @return 하나라도 찾지 못하면 빈 목록
     */
    public List<Long> quoted(Long userId, Long conversationId, List<String> quotes) {
        if (conversationId == null || quotes.isEmpty() || own(userId, Set.of(conversationId)).isEmpty()) {
            return List.of();
        }
        List<ChatMessage> recent = messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.USER, PageRequest.of(0, SCAN)).stream()
            .filter(message -> userId.equals(message.senderUserId()))
            .toList();
        List<Long> found = quotes.stream()
            .map(quote -> recent.stream().filter(message -> message.typed().stream().anyMatch(text -> text.contains(quote)))
                .map(ChatMessage::id).findFirst().orElse(null))
            .toList();
        return found.stream().anyMatch(Objects::isNull) ? List.of() : found.stream().distinct().sorted().toList();
    }


    /**
     * 그 turn 에서 사용자가 직접 쓴 메시지의 번호를 보낸 순서로 준다. turn 을 연 질문, 함께 넘어온 말풍선, 답이 도는 중에 끼워 넣어 전달된 글이다.
     *
     * @param openingIds 그 turn 을 연 질문과 함께 넘어온 말풍선. 질문이 없으면 빈 목록
     * @param executionIds 그 turn 의 실행들
     */
    public List<Long> ofTurn(Long userId, Collection<Long> openingIds, Collection<Long> executionIds) {
        Set<Long> ids = new HashSet<>(openingIds);
        messages.findBySteerExecutionIdInAndSteerState(executionIds, SteerState.DELIVERED).forEach(message -> ids.add(message.id()));
        return List.copyOf(originals(userId, ids).keySet());
    }


    /**
     * 그 대화에서 사용자가 직접 쓴 최근 메시지의 번호를 보낸 순서로 준다. 비서가 대신 적은 예약 지시의 근거로 쓴다. 단추와 서버가 넣은 글, 비서의 답은 들지 않는다.
     *
     * @param since 이 시각 뒤에 보낸 것만 본다
     * @param limit 뒤에서부터 고르는 수
     */
    public List<Long> recent(Long userId, Long conversationId, Instant since, int limit) {
        if (conversationId == null || own(userId, Set.of(conversationId)).isEmpty()) {
            return List.of();
        }
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.USER, PageRequest.of(0, SCAN)).stream()
            .filter(message -> userId.equals(message.senderUserId()) && message.createdAt().isAfter(since) && !message.typed().isEmpty())
            .limit(limit).map(ChatMessage::id).sorted().toList();
    }


    /** 메시지 번호마다 사용자가 직접 쓴 글이다. 보낸 순서다. 요청자의 것이 아니거나 지워졌거나 읽을 수 없는 메시지는 맵에 없다. */
    public SortedMap<Long, String> originals(Long userId, Collection<Long> messageIds) {
        List<ChatMessage> found = messages.findAllById(messageIds).stream()
            .filter(message -> userId.equals(message.senderUserId()) && !message.typed().isEmpty())
            .toList();
        Set<Long> own = own(userId, found.stream().map(ChatMessage::conversationId).collect(Collectors.toSet()));
        SortedMap<Long, String> texts = new TreeMap<>();
        found.stream().filter(message -> own.contains(message.conversationId()))
            .forEach(message -> texts.put(message.id(), String.join(PendingMessages.SEPARATOR, message.typed())));
        return texts;
    }


    /**
     * 그 시각부터 사용자가 그 대화에 직접 쓴 글이 있는 메시지를 보낸 순서로 준다. 많으면 최근 {@value #SCAN} 개까지다. 대화의 주인인지는 부르는 쪽이 본다.
     */
    public List<ChatMessage> since(Long userId, Long conversationId, Instant since) {
        return messages.findByConversationIdAndRoleAndSenderUserIdAndCreatedAtGreaterThanEqualOrderByIdDesc(
            conversationId, MessageRole.USER, userId, since, PageRequest.of(0, SCAN)).reversed().stream()
            .filter(message -> !message.typed().isEmpty())
            .toList();
    }


    /** 번호들 가운데 요청자의 것이고 지우지 않은 대화다. */
    private Set<Long> own(Long userId, Set<Long> conversationIds) {
        return conversations.findAllById(conversationIds).stream()
            .filter(conversation -> userId.equals(conversation.userId()) && conversation.deletedAt() == null)
            .map(Conversation::id)
            .collect(Collectors.toSet());
    }
}
