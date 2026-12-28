package com.bifos.assistant.chat.reply.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 단추가 대신 넣은 글의 실행 번호로 쓰기를 여는지 본다. 카드 글과 저장된 다시 시도는 {@code NextStepHabitTurnTest} 가 본다. */
class SentOriginsTest {

    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final long DAD = 3L;
    private static final long MOM = 4L;
    private static final long ROOM = 1L;
    private static final long ELSEWHERE = 2L;
    private static final long EXECUTION = 7L;

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final CurrentUser dad = mock(CurrentUser.class);
    private final SentOrigins origins = new SentOrigins(new UnattendedOrigins(executions), mock(ReplyInput.class));


    @BeforeEach
    void setUp() {
        when(dad.id()).thenReturn(DAD);
        when(executions.findById(any())).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("단추 글에 다른 사람의 실행 번호가 있으면 그 실행이 쓸 수 있어도 바깥 서비스를 보기만 한다")
    void buttonWithOthersExecutionIsViewOnly() {
        stored(MOM, false);

        assertThat(viewOnly(EXECUTION)).isTrue();
    }


    @Test
    @DisplayName("단추 글에 저장되지 않은 실행 번호가 있으면 바깥 서비스를 보기만 한다")
    void buttonWithUnknownExecutionIsViewOnly() {
        assertThat(viewOnly(EXECUTION)).isTrue();
    }


    @Test
    @DisplayName("단추 글의 실행이 본인 것이면 다른 대화에 있어도 그 실행의 값을 따르고, 번호가 없으면 새 일로 보아 쓸 수 있다")
    void buttonFollowsOwnExecution() {
        stored(DAD, false);
        assertThat(viewOnly(EXECUTION)).as("쓸 수 있는 본인 실행").isFalse();

        stored(DAD, true);
        assertThat(viewOnly(EXECUTION)).as("보기만 하는 본인 실행").isTrue();

        assertThat(viewOnly(null)).as("번호 없는 단추 글").isFalse();
    }


    private boolean viewOnly(Long originExecutionId) {
        SentParts.Part retry = new SentParts.Part(0L, 7, NOW, null, null, null, null, true, originExecutionId, null);
        return origins.viewOnly(dad, ROOM, new SentParts(List.of(retry)));
    }


    private void stored(long userId, boolean viewOnly) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(userId);
        when(execution.conversationId()).thenReturn(ELSEWHERE);
        when(execution.viewOnly()).thenReturn(viewOnly);
        when(executions.findById(EXECUTION)).thenReturn(Optional.of(execution));
    }
}
