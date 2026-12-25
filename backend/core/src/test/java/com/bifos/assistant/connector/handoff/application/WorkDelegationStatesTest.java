package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import com.bifos.assistant.chat.turn.application.port.DelegationSubtaskStates;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskWaitRead;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class WorkDelegationStatesTest {
    @Mock
    private WorkViews works;
    @Mock
    private ConnectorSubtaskWaits waits;
    @Mock
    private DelegatedAsks asks;
    @Mock
    private SubtaskOfferWaits offerWaits;
    @Mock
    private BrowserTurns turns;
    @InjectMocks
    private WorkTaskCards cards;


    @Test
    @DisplayName("멈춘 하위 작업에 열린 질문이 있으면 확인 필요이고 승인 처리만 남으면 진행 중이다")
    void distinguishesHumanWaitFromApprovalProcessing() {
        WorkSubtaskView line = line(5L, SubtaskStatus.PAUSED);
        when(works.of(1L, 2L)).thenReturn(List.of(line));
        var ask = new DelegatedAskView(20L, 5L, 3L, List.of(), AskState.OPEN, null, null, Instant.EPOCH);
        when(asks.views(Set.of(20L), List.of(line))).thenReturn(List.of(ask), List.of());
        AgentExecution run = mock(AgentExecution.class);
        when(run.id()).thenReturn(20L);
        when(run.startedAt()).thenReturn(Instant.EPOCH);
        when(waits.read(5L, Instant.EPOCH))
            .thenReturn(new SubtaskWaitRead(new SubtaskWaitState(false, true, List.of()), List.of(), List.of(), List.of()));

        assertThat(cards.delegationStates(1L, 2L, Set.of(5L), List.of(run), List.of()))
            .isEqualTo(Map.of(5L, new DelegationSubtaskStates.State(DelegationLineStatus.WAITING, 20L)));
        assertThat(cards.delegationStates(1L, 2L, Set.of(5L), List.of(run), List.of()))
            .isEqualTo(Map.of(5L, new DelegationSubtaskStates.State(DelegationLineStatus.RUNNING, 20L)));
    }


    @Test
    @DisplayName("브라우저 차례를 기다리면 브라우저 대기이고 대기나 로그인이 만료되면 시간 지남이다")
    void distinguishesBrowserWaitFromTimeouts() {
        when(works.of(1L, 2L)).thenReturn(List.of(line(5L, SubtaskStatus.BROWSER_WAIT), line(6L, SubtaskStatus.LOGIN_EXPIRED)));
        when(turns.gaveUp(new BrowserKey(1L, BrowserTurnKeys.subtask(5L)))).thenReturn(false, true);

        assertThat(cards.delegationStates(1L, 2L, Set.of(5L, 6L), List.of(), List.of()))
            .containsEntry(5L, new DelegationSubtaskStates.State(DelegationLineStatus.BROWSER_WAIT, 20L))
            .containsEntry(6L, new DelegationSubtaskStates.State(DelegationLineStatus.TIMED_OUT, 20L));
        assertThat(cards.delegationStates(1L, 2L, Set.of(5L), List.of(), List.of()))
            .containsEntry(5L, new DelegationSubtaskStates.State(DelegationLineStatus.TIMED_OUT, 20L));
    }


    private static WorkSubtaskView line(Long id, SubtaskStatus status) {
        return new WorkSubtaskView(id, 4L, 0, "상품 조사", 3L, status, List.of(), status, 10L, null, 20L, Instant.EPOCH, null, null,
            null, null, Instant.EPOCH, null, null, null, false);
    }
}
