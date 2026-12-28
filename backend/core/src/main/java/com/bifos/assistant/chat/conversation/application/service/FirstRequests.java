package com.bifos.assistant.chat.conversation.application.service;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 카드를 마친 뒤 이어 간 실행에서 앞 실행을 거슬러, 그 일을 처음 부탁한 실행과 글을 찾는다. 저장한 기록만 읽는다. */
@Component
@RequiredArgsConstructor
public class FirstRequests {

    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;


    /** 그 실행이 바로 이어 가는 앞 실행이다. 카드 글이 연 실행이면 그 글에 적힌 실행들이고, 질문 없이 열었으면 저장해 둔 앞 실행이다. 이어 간 실행이 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public Set<Long> idsOf(AgentExecution run) {
        return run.questionMessageId() == null ? questions.continuedFrom(run.id()).map(Set::of).orElse(Set.of())
            : messages.findById(run.questionMessageId()).map(ChatMessage::continuedExecutionIds).orElse(Set.of());
    }


    /**
     * 그 실행이 하던 일을 부탁한 글을 보낸 시각이다. 카드를 마친 뒤 이어 간 실행이면 처음 부탁까지 거슬러 올라간다. 처음을 하나로 정하지 못하거나 그 글이 다른 대화에 있으면 그
     * 실행을 연 글을 본다. 사용자가 카드에서 그만둔 일은 앞에서 한 말도 거둔 것이라 거슬러 가지 않는다. 글로 연 실행이 아니면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Optional<Instant> askedAt(Long executionId, Long userId, Long conversationId) {
        return firstRun(executionId, userId, false).flatMap(run -> asking(run.id(), userId, conversationId))
            .or(() -> asking(executionId, userId, conversationId)).map(ChatMessage::createdAt);
    }


    /** 그 사용자가 그 대화에 보낸 글의 시각이다. 다른 사람이나 다른 대화의 글이면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Instant> sentAt(Long messageId, Long userId, Long conversationId) {
        return messages.findById(messageId).filter(message -> sentIn(message, userId, conversationId)).map(ChatMessage::createdAt);
    }


    private Optional<ChatMessage> asking(Long executionId, Long userId, Long conversationId) {
        return questions.messageIdOf(executionId).flatMap(messages::findById)
            .filter(message -> sentIn(message, userId, conversationId));
    }


    private static boolean sentIn(ChatMessage message, Long userId, Long conversationId) {
        return Objects.equals(message.senderUserId(), userId) && Objects.equals(message.conversationId(), conversationId);
    }


    /**
     * 이어 가기를 거슬러 올라간 처음 실행이다. 같은 사용자의 실행만 따라간다. 앞 실행이 여럿이라 하나로 정하지 못하면 비어 있다.
     *
     * @param pastStops 사용자가 카드에서 그만둔 일도 거슬러 가는가. 거짓이면 그만둔 곳에서 비어 있다
     */
    @Transactional(readOnly = true)
    public Optional<AgentExecution> firstRun(Long executionId, Long userId, boolean pastStops) {
        Set<Long> seen = new HashSet<>();
        Long next = executionId;
        while (next != null) {
            AgentExecution run = executions.findById(next).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
            if (run != null && !run.id().equals(run.treeRootId())) {
                run = executions.findById(run.treeRootId()).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
            }
            if (run == null || !seen.add(run.id()) || !pastStops && questions.stopped(run.id())) {
                return Optional.empty();
            }
            Set<Long> before = idsOf(run);
            if (before.isEmpty()) {
                return Optional.of(run);
            }
            next = before.size() == 1 ? before.iterator().next() : null;
        }
        return Optional.empty();
    }
}
