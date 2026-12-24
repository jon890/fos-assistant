package com.bifos.assistant.chat.conversation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

/** 사람 차례가 된 카드를 옮겨 그릴 메시지(docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산")를 본다. */
class CardPlaceMessagesTest {

    private static final Long CONVERSATION = 1L;
    private static final Instant AT = Instant.parse("2026-12-14T00:10:00Z");

    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final CardPlaceMessages places = new CardPlaceMessages(messages, executions, new ExecutionAgentQuery(executions));


    @Test
    @DisplayName("그 시각까지 저장된 마지막 메시지 뒤에 답이 없으면 그 메시지 아래로 옮긴다")
    void lastSavedMessageWhenNoLaterAnswer() {
        savedUntil(message(10L, null));
        laterAnswers();

        assertThat(places.lastAt(CONVERSATION, AT)).contains(10L);
    }


    @Test
    @DisplayName("그 시각에 돌던 turn 의 답은 늦게 저장돼도 실행 시작이 앞이라 그 답 아래로 옮긴다")
    void answerWhoseRunStartedBeforeCounts() {
        savedUntil(message(10L, null));
        laterAnswers(message(11L, 100L), message(13L, 101L));
        runs(execution(100L, AT.minusSeconds(30)), execution(101L, AT.plusSeconds(60)));

        assertThat(places.lastAt(CONVERSATION, AT)).contains(11L);
    }


    @Test
    @DisplayName("그 시각 뒤에 시작한 turn 의 답만 있으면 저장된 마지막 메시지 아래로 옮긴다")
    void laterRunsDoNotCount() {
        savedUntil(message(10L, null));
        laterAnswers(message(12L, 101L));
        runs(execution(101L, AT.plusSeconds(5)));

        assertThat(places.lastAt(CONVERSATION, AT)).contains(10L);
    }


    @Test
    @DisplayName("그 시각 전의 메시지가 하나도 없으면 자리를 정하지 않는다")
    void emptyWithoutEarlierMessages() {
        when(messages.findFirstByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(CONVERSATION, AT)).thenReturn(Optional.empty());
        laterAnswers();

        assertThat(places.lastAt(CONVERSATION, AT)).isEmpty();
    }


    @Test
    @DisplayName("하위 실행이 띄운 카드는 루트 실행의 답에 놓고, 실행 줄이 없는 카드는 목록마다 정한 대로 비우거나 띄운 실행을 가리킨다")
    void answersOfCards() {
        AgentExecution root = tree(100L, 100L);
        AgentExecution child = tree(101L, 100L);
        when(executions.findAllById(List.of(101L, 100L, 999L))).thenReturn(List.of(root, child));
        List<Optional<Long>> cards = List.of(Optional.of(101L), Optional.of(100L), Optional.of(101L), Optional.of(999L), Optional.empty());

        assertThat(places.answersOf(cards, card -> card.orElse(null))).isEqualTo(Map.of(101L, 100L, 100L, 100L));
        assertThat(places.answersOrOriginsOf(cards, card -> card.orElse(null)))
            .isEqualTo(Map.of(101L, 100L, 100L, 100L, 999L, 999L));
    }


    private static AgentExecution tree(Long id, Long root) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.treeRootId()).thenReturn(root);
        return execution;
    }


    private void savedUntil(ChatMessage message) {
        when(messages.findFirstByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(CONVERSATION, AT)).thenReturn(Optional.of(message));
    }


    private void laterAnswers(ChatMessage... answers) {
        when(messages.findByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(eq(CONVERSATION), anyLong(), eq(MessageRole.ASSISTANT),
            any(Pageable.class))).thenReturn(List.of(answers));
    }


    private void runs(AgentExecution... found) {
        when(executions.findAllById(any())).thenReturn(List.of(found));
    }


    private static ChatMessage message(Long id, Long executionId) {
        ChatMessage message = mock(ChatMessage.class);
        when(message.id()).thenReturn(id);
        when(message.executionId()).thenReturn(executionId);
        return message;
    }


    private static AgentExecution execution(Long id, Instant startedAt) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.startedAt()).thenReturn(startedAt);
        return execution;
    }
}
