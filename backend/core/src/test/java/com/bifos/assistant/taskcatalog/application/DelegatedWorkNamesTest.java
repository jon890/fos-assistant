package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 여러 단계로 맡긴 일의 이름을 고르는 순서를 본다(docs/features/proactive/custom-suggestion/design.md 의 「입력」). 값은 합성이다. */
class DelegatedWorkNamesTest {

    private static final Long USER = 7L;
    private static final Long ROOM = 3L;
    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final DelegatedSubtaskRepository subtasks = mock(DelegatedSubtaskRepository.class);
    private final SubtaskTexts texts = mock(SubtaskTexts.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ConversationFacts conversations = mock(ConversationFacts.class);
    private final DelegatedWorkNames names = new DelegatedWorkNames(executions, mock(ExecutionProgress.class), subtasks, texts, messages,
        conversations);
    private final DelegatedSubtask first = DelegatedSubtask.waiting(5L, 0, "work-names", USER, ROOM, 11L, 21L, 1L, "숙소 검색", "숙소를 찾아 줘",
        List.of(), "fos-work-names", null, NOW);


    @BeforeEach
    void setUp() {
        when(subtasks.findByWorkIdOrderBySeqAsc(5L)).thenReturn(List.of(first));
        when(messages.findById(21L)).thenReturn(Optional.of(ChatMessage.fromUser(ROOM, USER, "제주 숙소 찾아 줘\n바다 근처로", NOW)));
        when(conversations.of(USER, List.of(ROOM))).thenReturn(Map.of(ROOM, new ConversationFact(ROOM, UUID.randomUUID(), ConversationPurpose.ROOM, false)));
        when(texts.name(first)).thenReturn("숙소 검색");
    }


    @Test
    @DisplayName("여러 단계로 맡긴 일의 이름은 일 이름, 첫 단계의 이름, 그 일을 연 질문의 첫 줄 순서로 고른다")
    void prefersTitleThenStepNameThenQuestion() {
        when(texts.title(first)).thenReturn("제주 여행 준비");
        assertThat(names.of(USER, "work:5")).contains("제주 여행 준비");

        when(texts.title(first)).thenReturn(null);
        assertThat(names.of(USER, "work:5")).contains("숙소 검색");

        when(texts.name(first)).thenReturn(" ");
        assertThat(names.of(USER, "work:5")).contains("제주 숙소 찾아 줘");
    }


    @Test
    @DisplayName("첫 단계의 이름을 풀지 못했을 때의 대체 글은 일의 이름으로 쓰지 않고 질문의 첫 줄을 쓴다")
    void skipsUnreadableStepName() {
        when(texts.name(first)).thenReturn(SubtaskTexts.UNREADABLE);

        assertThat(names.of(USER, "work:5")).contains("제주 숙소 찾아 줘");
    }


    @Test
    @DisplayName("비서의 제안으로 시작한 일은 머리 글이 아니라 목표 글의 첫 줄을 이름으로 쓴다")
    void namesSuggestedWorkByGoal() {
        when(texts.name(first)).thenReturn(" ");
        when(messages.findById(21L)).thenReturn(Optional.of(
            ChatMessage.fromUser(ROOM, USER, "비서의 제안\n여행이 다음 주예요\n\n제주 숙소 찾아 줘\n\n이렇게 해 줘\n1) 날짜 정하기", NOW)));

        assertThat(names.of(USER, "work:5")).contains("제주 숙소 찾아 줘");
    }


    @Test
    @DisplayName("다른 사용자가 맡긴 일과 지운 대화에서 맡긴 일은 이름을 주지 않는다")
    void hidesOthersAndDeleted() {
        assertThat(names.of(8L, "work:5")).isEmpty();

        when(conversations.of(USER, List.of(ROOM))).thenReturn(Map.of(ROOM, new ConversationFact(ROOM, UUID.randomUUID(), ConversationPurpose.ROOM, true)));
        assertThat(names.of(USER, "work:5")).isEmpty();
    }


    @Test
    @DisplayName("승인을 연 실행의 질문은 본인 것이고 지우지 않은 대화일 때만 준다. 남의 실행과 지운 대화의 질문은 주지 않는다")
    void questionHidesOthersAndDeleted() {
        AgentExecution mine = execution(31L, USER);
        when(executions.findById(31L)).thenReturn(Optional.of(mine));
        assertThat(names.question(USER, 31L)).contains("제주 숙소 찾아 줘");

        AgentExecution others = execution(32L, 8L);
        when(executions.findById(32L)).thenReturn(Optional.of(others));
        assertThat(names.question(USER, 32L)).as("남의 실행").isEmpty();

        when(conversations.of(USER, List.of(ROOM))).thenReturn(Map.of(ROOM, new ConversationFact(ROOM, UUID.randomUUID(), ConversationPurpose.ROOM, true)));
        assertThat(names.question(USER, 31L)).as("지운 대화").isEmpty();
    }


    /** 본인이 보낸 질문(21번)으로 열린 루트 실행이다. */
    private static AgentExecution execution(Long id, Long userId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(userId);
        when(execution.conversationId()).thenReturn(ROOM);
        when(execution.treeRootId()).thenReturn(id);
        when(execution.questionMessageId()).thenReturn(21L);
        return execution;
    }
}
