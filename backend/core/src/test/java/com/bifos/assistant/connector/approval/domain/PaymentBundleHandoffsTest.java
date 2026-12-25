package com.bifos.assistant.connector.approval.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 결제 묶음이 맡는 넘기기를 종류, 묶음, 승인 줄로 가리는지 본다. */
class PaymentBundleHandoffsTest {

    private static final Set<HandoffNeed> STEPS = EnumSet.of(HandoffNeed.PAYMENT, HandoffNeed.PAYMENT_AUTH, HandoffNeed.HUMAN_STEP);


    @ParameterizedTest(name = "{0}")
    @EnumSource(HandoffNeed.class)
    @DisplayName("묶음에 든 결제, 결제 인증, 마지막 단추 넘기기만 묶음이 닫는다")
    void bundleClosesOnlyPaymentSteps(HandoffNeed need) {
        ConnectorAction bundled = action(need, 1L, null);

        assertThat(PaymentBundleHandoffs.paymentStep(bundled)).isEqualTo(STEPS.contains(need));
        assertThat(PaymentBundleHandoffs.closedByBundle(bundled)).isEqualTo(STEPS.contains(need));
        assertThat(PaymentBundleHandoffs.closedByBundle(action(need, null, null))).as("묶음에 들지 않은 줄").isFalse();
    }


    @Test
    @DisplayName("승인 줄에서 직접 마치라고 넘긴 결제는 묶음에 들어도 묶음이 닫지 않고, 승인 줄의 결제 인증은 묶음이 닫는다")
    void approvalRowPaymentIsClosedOutsideTheBundle() {
        assertThat(PaymentBundleHandoffs.closedByBundle(action(HandoffNeed.PAYMENT, 1L, 2L))).isFalse();
        assertThat(PaymentBundleHandoffs.paymentStep(action(HandoffNeed.PAYMENT, 1L, 2L))).isTrue();
        assertThat(PaymentBundleHandoffs.closedByBundle(action(HandoffNeed.PAYMENT_AUTH, 1L, 2L))).isTrue();
    }


    @Test
    @DisplayName("넘기기가 없는 줄은 결제 단계가 아니다")
    void rowWithoutHandoffIsNotAStep() {
        assertThat(PaymentBundleHandoffs.paymentStep(mock(ConnectorAction.class))).isFalse();
    }


    private static ConnectorAction action(HandoffNeed need, Long rootId, Long offerId) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, "TAB1", Instant.EPOCH));
        when(action.paymentRootId()).thenReturn(rootId);
        when(action.productOfferId()).thenReturn(offerId);
        return action;
    }
}
