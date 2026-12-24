package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.EventObservation;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 제출 시각의 저장 실패가 보내지 않은 실행을 보낸 것으로 남기지 않는지 본다. */
class ExecutionRecorderSubmissionTest {

    private static final Instant NOW = Instant.parse("2026-12-24T00:00:00Z");

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionRecorder recorder = new ExecutionRecorder(Clock.fixed(NOW, ZoneOffset.UTC), executions, null, null, null, null, null, null, null);


    @Test
    @DisplayName("제출 시각을 저장하지 못하면 실행의 제출 시각과 관측 상태를 되돌리고, 다시 저장하면 남는다")
    void failedSaveRestoresSubmission() {
        AgentExecution execution = AgentExecution.builder().build();
        RuntimeException lost = new DataAccessResourceFailureException("제출 시각을 저장할 수 없다");
        when(executions.save(execution)).thenThrow(lost).thenReturn(execution);

        assertThatThrownBy(() -> recorder.markSubmitted(execution)).isSameAs(lost);
        assertThat(execution.submittedAt()).isNull();
        assertThat(execution.eventObservation()).isEqualTo(EventObservation.UNKNOWN);

        recorder.markSubmitted(execution);
        assertThat(execution.submittedAt()).isEqualTo(NOW);
    }
}
