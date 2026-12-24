package com.bifos.assistant.orchestration.plan.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView;
import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView.State;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlanRoomCardsTest {

    @ParameterizedTest(name = "{0} 계획이면 {1}")
    @CsvSource({"PLANNED, true", "STARTING, true", "STARTED, false", "EXPIRED, false", "UNSTARTED, false"})
    @DisplayName("시작을 기다리거나 로그인을 확인하는 계획 카드만 열린 카드로 본다")
    void onlyWaitingPlansAreOpen(State state, boolean open) {
        WorkPlans plans = mock(WorkPlans.class);
        when(plans.views(1L, 2L)).thenReturn(List.of(new WorkPlanView(3L,
            new WorkPlanView.Plan(state, Instant.EPOCH, Instant.EPOCH, List.of(), List.of(), List.of()), null)));

        assertThat(new PlanRoomCards(plans).anyOpen(1L, 2L)).isEqualTo(open);
    }
}
