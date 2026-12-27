package com.bifos.assistant.orchestration.work.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 맡긴 답의 기다림이 마무리한 일의 결과 답을 붙잡는 셈을 고정한다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」). */
class WorkFinisherHoldTest {
    private static final Long WORK_ID = 7L;

    private final DelegatedSubtaskRepository subtasks = mock(DelegatedSubtaskRepository.class);
    private final WorkFinisher finisher = new WorkFinisher(subtasks, mock(WorkResultSource.class), mock(NextTurnDispatcher.class),
        mock(BackgroundTasks.class), Clock.systemUTC());


    @Test
    @DisplayName("같은 일을 두 곳이 기다리면 먼저 놓은 쪽은 결과 답을 판정하지 않고, 둘 다 놓아야 판정한다")
    void releasesOnlyAfterEveryHolder() {
        when(subtasks.findByWorkIdOrderBySeqAsc(WORK_ID)).thenReturn(List.of());
        finisher.hold(WORK_ID);
        finisher.hold(WORK_ID);

        finisher.release(WORK_ID, false);
        verify(subtasks, never()).findByWorkIdOrderBySeqAsc(WORK_ID);

        finisher.release(WORK_ID, false);
        verify(subtasks).findByWorkIdOrderBySeqAsc(WORK_ID);
    }
}
