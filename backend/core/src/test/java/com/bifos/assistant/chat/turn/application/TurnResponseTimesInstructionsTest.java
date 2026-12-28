package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.TaskStepsGuide;
import com.bifos.assistant.chat.turn.domain.AskFormat;
import com.bifos.assistant.context.application.InstructionHeadings;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeLedger;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRecorder;
import com.bifos.assistant.usage.responsetime.domain.PrepTimer;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeMode;
import com.bifos.assistant.usage.responsetime.domain.ResponseTiming;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.CannotCreateTransactionException;

/** 제출할 때 보낸 지침의 크기를 적고, 적지 못해도 제출을 막지 않는 것을 고정한다. */
class TurnResponseTimesInstructionsTest {

    private static final Instant SENT = Instant.parse("2026-12-08T00:00:00Z");

    private final ResponseTimeRecorder recorder = mock(ResponseTimeRecorder.class);
    private final TurnResponseTimes times = new TurnResponseTimes(recorder, mock(ResponseTimeLedger.class),
        mock(ChatMessageRepository.class), new InstructionHeadings(), Clock.systemUTC());
    private ResponseTiming timing;


    @Test
    @DisplayName("보낸 지침을 문맥 절과 대화 turn 이 덧붙인 절로 나눠 적는다")
    void recordsSectionsOfSentText() {
        InstructionSet set = InstructionTestSupport.sets().current();
        submit(ResponseTimeMode.ANY_USER, String.join("\n\n", TaskStepsGuide.appendTo(AskFormat.appendTo("# 기억\n\n글", set), set),
            InstructionCatalog.WORK_BOARD.heading() + "\n\n없다", "오늘은 월요일이다."));

        ArgumentCaptor<SentInstructions> sent = ArgumentCaptor.forClass(SentInstructions.class);
        verify(recorder).instructions(eq(7L), sent.capture());
        assertThat(sent.getValue().sections()).extracting(SentInstructions.Section::key)
            .containsExactly("MEMORY", "ASK_FORMAT", "TASK_STEPS", "OPEN_WORK");
    }


    @Test
    @DisplayName("지침의 크기를 적다 실패해도 준비 시간은 남고 제출은 이어 간다")
    void failureDoesNotStopSubmission() {
        doThrow(new IllegalStateException("저장 실패")).when(recorder).instructions(any(), any());

        assertThatCode(() -> submit(ResponseTimeMode.ANY_USER, "지침")).doesNotThrowAnyException();

        verify(recorder).prep(eq(7L), any());
    }


    @Test
    @DisplayName("측정의 트랜잭션을 열거나 커밋하지 못해도 turn 을 막지 않고 원래 오류를 가리지 않는다")
    void failedMeasurementDoesNotStopTurn() {
        RuntimeException lost = new CannotCreateTransactionException("DB 연결을 얻을 수 없다");
        doThrow(lost).when(recorder).open(any(), any());
        doThrow(lost).when(recorder).prep(any(), any());
        doThrow(lost).when(recorder).firstDisplay(any(), any());
        doThrow(lost).when(recorder).firstAnswer(any(), any());
        doThrow(lost).when(recorder).firstDisplayOfParent(any(), any());

        assertThatCode(() -> {
            PendingTurn pending = submit(ResponseTimeMode.ANY_USER, "지침");
            times.streamed(pending);
            times.end(timing);
            times.cardShown(8L);
        }).doesNotThrowAnyException();

        verify(recorder).firstAnswer(eq(7L), any());
        verify(recorder).firstDisplayOfParent(eq(8L), any());
    }


    @Test
    @DisplayName("응답 시간을 재지 않는 turn 은 지침의 크기도 적지 않는다")
    void untimedTurnRecordsNothing() {
        submit(ResponseTimeMode.NONE, "지침");

        verifyNoInteractions(recorder);
    }


    private PendingTurn submit(ResponseTimeMode mode, String instructions) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(7L);
        when(execution.submittedAt()).thenReturn(SENT.plusSeconds(1));
        RunCommand command = mock(RunCommand.class);
        when(command.instructions()).thenReturn(instructions);
        try (PrepTimer timer = PrepTimer.begin()) {
            timing = new ResponseTiming(mode, SENT, null, timer);
            times.open(timing, 7L);
            PendingTurn pending = new PendingTurn(null, null, null, command, execution, null, null, null, null);
            times.submitted(pending);
            return pending;
        }
    }
}
