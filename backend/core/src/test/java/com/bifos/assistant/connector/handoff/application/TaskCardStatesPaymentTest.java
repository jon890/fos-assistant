package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks.CardOutcome;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 맡긴 일 카드 상태가 결제 묶음의 끝을 어떤 순서로 따르는지 고정한다(docs/features/connectors/payment-handoff/design.md 의 DECISION47). */
class TaskCardStatesPaymentTest {

    private final PaymentFlowHooks hooks = mock(PaymentFlowHooks.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<PaymentFlowHooks> provider = mock(ObjectProvider.class);


    @Test
    @DisplayName("할 일로 내린 결제가 하나라도 있으면 진행 중이든 끝 상태든 카드는 나중에 하기다")
    void deferredWinsOverRunningAndEnded() {
        outcomes(Map.of(1L, CardOutcome.DEFERRED, 2L, CardOutcome.SUCCEEDED));

        assertThat(TaskCardStates.withPayment(TaskCardState.RUNNING, rows(1L, 2L), provider)).isEqualTo(TaskCardState.DEFERRED);
        assertThat(TaskCardStates.withPayment(TaskCardState.FAILED, rows(1L, 2L), provider)).isEqualTo(TaskCardState.DEFERRED);
    }


    @Test
    @DisplayName("사람이 할 일이 남은 카드와 계획 카드는 결제 묶음을 읽지 않고 그대로 둔다")
    void needsActionAndPlanStay() {
        outcomes(Map.of(1L, CardOutcome.DEFERRED));

        assertThat(TaskCardStates.withPayment(TaskCardState.NEEDS_ACTION, rows(1L), provider)).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(TaskCardStates.withPayment(TaskCardState.PLAN, rows(1L), provider)).isEqualTo(TaskCardState.PLAN);
        verify(hooks, never()).cardOutcomes(any());
    }


    @Test
    @DisplayName("끝난 카드는 그만둠, 결과 모름, 완료 순으로 결제 묶음의 끝을 따르고, 진행 중 카드는 끝난 묶음을 따르지 않는다")
    void endedCardFollowsStoppedThenFailedThenSucceeded() {
        outcomes(Map.of(1L, CardOutcome.STOPPED, 2L, CardOutcome.FAILED, 3L, CardOutcome.SUCCEEDED));
        assertThat(TaskCardStates.withPayment(TaskCardState.SUCCEEDED, rows(1L, 2L, 3L), provider)).isEqualTo(TaskCardState.STOPPED);

        outcomes(Map.of(2L, CardOutcome.FAILED, 3L, CardOutcome.SUCCEEDED));
        assertThat(TaskCardStates.withPayment(TaskCardState.SUCCEEDED, rows(2L, 3L), provider)).isEqualTo(TaskCardState.FAILED);

        outcomes(Map.of(3L, CardOutcome.SUCCEEDED));
        assertThat(TaskCardStates.withPayment(TaskCardState.FAILED, rows(3L), provider)).as("할 일을 끝냄으로 닫은 결제는 끝남이다")
            .isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(TaskCardStates.withPayment(TaskCardState.RUNNING, rows(3L), provider)).isEqualTo(TaskCardState.RUNNING);
    }


    @Test
    @DisplayName("사람이 그만둔 카드라도 결제 결과를 모르면 결과 모름으로 보여 주문 내역을 다시 확인하게 한다")
    void stoppedCardWithUnknownPaymentShowsFailed() {
        outcomes(Map.of(2L, CardOutcome.FAILED));
        assertThat(TaskCardStates.withPayment(TaskCardState.STOPPED, rows(2L), provider)).isEqualTo(TaskCardState.FAILED);

        outcomes(Map.of(3L, CardOutcome.SUCCEEDED));
        assertThat(TaskCardStates.withPayment(TaskCardState.STOPPED, rows(3L), provider)).as("그만둔 카드는 완료로 바꾸지 않는다")
            .isEqualTo(TaskCardState.STOPPED);
    }


    private void outcomes(Map<Long, CardOutcome> found) {
        when(provider.getIfAvailable()).thenReturn(hooks);
        when(hooks.cardOutcomes(any())).thenReturn(new HashMap<>(found));
    }


    private static List<TaskActionRow> rows(Long... rootIds) {
        return Arrays.stream(rootIds).map(rootId -> new TaskActionRow(UUID.randomUUID(), 1L, "shop", ActionStatus.UNKNOWN, null, null, null,
            null, null, null, null, null, null, rootId)).toList();
    }
}
