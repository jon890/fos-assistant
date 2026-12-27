package com.bifos.assistant.connector.handoff.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.dto.ConversationDeleted;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionTemplate;

/** 지운 대화에서 브라우저를 기다리던 하위 작업 가운데 어느 것을 그만두는지 본다. 실제 DB 의 흐름은 {@code DeletedConversationReleaseTest} 가 본다. */
class StoppedWorkReleaseTest {

    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 40L;

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final SubtaskScheduler subtasks = mock(SubtaskScheduler.class);
    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final StoppedWorkRelease release = new StoppedWorkRelease(actions, mock(ConnectorHandoffs.class), mock(SubtaskExecutionRepository.class), subtasks,
        mock(ConnectorActionService.class), mock(ConnectorApprovalResume.class), mock(TransactionTemplate.class), background, Clock.systemUTC());


    @BeforeEach
    void setUp() {
        when(background.start(anyString(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        });
    }


    @Test
    @DisplayName("결제 인증 결과를 아직 확인하는 하위 작업은 대화를 지워도 그만두지 않고, 함께 기다리던 다른 하위 작업만 그만둔다")
    void keepsSubtaskWhosePaymentIsStillChecked() {
        DelegatedSubtask paying = waiting(5L);
        DelegatedSubtask plain = waiting(6L);
        when(subtasks.browserWaitsOf(CONVERSATION)).thenReturn(List.of(paying, plain));
        ConnectorAction auth = mock(ConnectorAction.class, Mockito.RETURNS_DEEP_STUBS);
        when(auth.status()).thenReturn(ActionStatus.WAITING);
        when(auth.handoff().need()).thenReturn(HandoffNeed.PAYMENT_AUTH);
        when(actions.findOwnedBySubtask(OWNER, 5L)).thenReturn(List.of(auth));

        release.onConversationDeleted(new ConversationDeleted(CONVERSATION));

        verify(subtasks, never()).stopSubtask(OWNER, 5L, false);
        verify(subtasks).stopSubtask(OWNER, 6L, false);
    }


    @Test
    @DisplayName("하위 작업 하나를 그만두지 못해도 나머지는 그만둔다")
    void oneFailureDoesNotKeepTheRest() {
        List<DelegatedSubtask> rows = List.of(waiting(5L), waiting(6L));
        when(subtasks.browserWaitsOf(CONVERSATION)).thenReturn(rows);
        when(subtasks.stopSubtask(anyLong(), anyLong(), anyBoolean())).thenThrow(new IllegalStateException("db")).thenReturn(null);

        release.onConversationDeleted(new ConversationDeleted(CONVERSATION));

        verify(subtasks).stopSubtask(OWNER, 6L, false);
    }


    @Test
    @DisplayName("카드가 남지 않은 지운 대화도 브라우저를 기다리는 하위 작업이 있으면 주기 점검이 찾아 그만둔다")
    void sweepFindsConversationsWithoutCards() {
        List<DelegatedSubtask> rows = List.of(waiting(5L));
        when(subtasks.deletedConversationsWaitingBrowser()).thenReturn(List.of(CONVERSATION));
        when(subtasks.browserWaitsOf(CONVERSATION)).thenReturn(rows);

        release.sweepDeleted();

        verify(subtasks).stopSubtask(OWNER, 5L, false);
    }


    private static DelegatedSubtask waiting(Long id) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(row.id()).thenReturn(id);
        when(row.userId()).thenReturn(OWNER);
        return row;
    }
}
