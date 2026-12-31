package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.SavedAnswer;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 안에서 실행이나 메시지 번호로 답 본문과 답 메시지, 질문을 읽는다. 완료한 일이 결과 한 줄과 결과물 파일, 부탁한 말을 고를 때 쓴다. 부르는 쪽이 대화 주인을
 * 확인했다.
 */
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


    /** 그 대화들에서 실행마다 남긴 가장 늦은 답 본문이다. 답이 없거나 풀지 못한 실행은 맵에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, String> readableOfExecutions(Collection<Long> conversationIds, Collection<Long> executionIds) {
        Map<Long, String> found = new HashMap<>();
        if (!conversationIds.isEmpty() && !executionIds.isEmpty()) {
            messages.findByConversationIdInAndExecutionIdInAndRoleOrderByIdAsc(conversationIds, executionIds, MessageRole.ASSISTANT)
                .forEach(message -> found.put(message.executionId(), message.content()));
            found.values().removeIf(ChatMessage.UNREADABLE_CONTENT::equals);
        }
        return found;
    }


    /** 그 대화들의 메시지 번호마다 사용자가 직접 쓴 글이다. 단추나 서버가 넣은 글과 풀지 못한 글은 빠진다. */
    @Transactional(readOnly = true)
    public Map<Long, List<String>> typedByUser(Collection<Long> conversationIds, Collection<Long> messageIds) {
        Map<Long, List<String>> found = new HashMap<>();
        if (!conversationIds.isEmpty() && !messageIds.isEmpty()) {
            messages.findByConversationIdInAndIdIn(conversationIds, messageIds).forEach(message -> found.put(message.id(), message.typed()));
        }
        return found;
    }


    /** 사용자와 대화 번호까지 확인할 수 있는, 직접 쓴 질문의 조각이다. */
    public record TypedQuestion(Long conversationId, List<String> words) {
    }


    /** 이어 가기를 거슬러 찾은 질문을 원래 대화와 대조할 때 쓴다. 직접 쓴 글이 없는 번호는 맵에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, TypedQuestion> typedQuestions(Long userId, Collection<Long> conversationIds, Collection<Long> messageIds) {
        Map<Long, TypedQuestion> found = new HashMap<>();
        if (!conversationIds.isEmpty() && !messageIds.isEmpty()) {
            messages.findByConversationIdInAndIdIn(conversationIds, messageIds).stream()
                .filter(message -> message.role() == MessageRole.USER && Objects.equals(userId, message.senderUserId()))
                .forEach(message -> {
                    List<String> words = message.typed();
                    if (!words.isEmpty()) {
                        found.put(message.id(), new TypedQuestion(message.conversationId(), words));
                    }
                });
        }
        return found;
    }


    /**
     * 그 대화의 최근 비서 답 {@code limit} 개 가운데 그 글을 그대로 담은 답의 실행 번호다. 실행이 없는 답은 null 로 든다. 약관 안내를 이 대화에서 이미
     * 보였는지 볼 때 쓴다(docs/features/browser/login-keep/design.md 「약관 안내」).
     */
    @Transactional(readOnly = true)
    public List<Long> recentAnswerExecutionsContaining(Long conversationId, String text, int limit) {
        List<Long> found = new ArrayList<>();
        messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.ASSISTANT, PageRequest.of(0, limit)).stream()
            .filter(message -> message.content() != null && message.content().contains(text))
            .forEach(message -> found.add(message.executionId()));
        return found;
    }


    /** 그 대화의 비서 답 하나다. 그 대화에 없는 번호이거나 비서 답이 아니면 비어 있다. 답 사진을 보일 때 쓴다. */
    @Transactional(readOnly = true)
    public Optional<SavedAnswer> answer(Long conversationId, Long messageId) {
        return messages.findByConversationIdAndIdIn(conversationId, List.of(messageId)).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .findFirst()
            .map(message -> new SavedAnswer(message.content(), message.createdAt()));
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


    /** 실행마다 그 실행이 남긴 가장 늦은 답의 메시지 번호다. 답이 없는 실행은 맵에 없다. */
    @Transactional(readOnly = true)
    public Map<Long, Long> answerIdsOfExecutions(Long conversationId, Collection<Long> executionIds) {
        List<Long> present = executionIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, Long> found = new HashMap<>();
        if (!present.isEmpty()) {
            messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(conversationId, present, MessageRole.ASSISTANT)
                .forEach(message -> found.put(message.executionId(), message.id()));
        }
        return found;
    }


    /**
     * 메시지 번호마다 그 뒤 같은 대화의 첫 답 메시지 번호다. 결과 도착 알림 줄에는 파일이 묶이지 않고 결과를 전하는 다음 답에 묶이기 때문이다
     * (docs/features/agent/work-tree/design.md 의 「결과물 파일」). 뒤에 답이 없으면 맵에 없다. 번호마다 한 번 읽는다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> firstAnswerIdsAfter(Long conversationId, Collection<Long> messageIds) {
        Map<Long, Long> found = new HashMap<>();
        messageIds.stream().filter(Objects::nonNull).distinct().forEach(id -> messages
            .findFirstByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(conversationId, id, MessageRole.ASSISTANT)
            .ifPresent(answer -> found.put(id, answer.id())));
        return found;
    }
}
