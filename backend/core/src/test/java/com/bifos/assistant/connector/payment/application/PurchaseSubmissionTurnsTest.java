package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 일마다 브라우저가 따로 있어도 결제 제출은 사용자마다 한 번에 하나만 하는지 본다. 동시에 부른 두 제출은 사용자 줄 잠금이 차례로 세운다. */
class PurchaseSubmissionTurnsTest {

    private static final Long USER = 7L;
    private static final Long OWN = 11L;
    private static final Long OTHER = 12L;
    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ConnectorActionBodies bodies = mock(ConnectorActionBodies.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final TestClock clock = new TestClock();
    private final PurchaseSubmissionTurns turns = new PurchaseSubmissionTurns(users, actions, bodies, codec, clock);


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        when(users.findByIdForUpdate(USER)).thenReturn(Optional.of(mock(AppUser.class)));
    }


    @Test
    @DisplayName("다른 구매가 결제 단추를 누르는 중이면 이 구매는 제출하지 못하고, 자기 승인 줄은 막지 않는다")
    void otherExecutingPurchaseBlocks() {
        when(actions.findSubmittingPurchases(eq(USER), any())).thenReturn(List.of(OTHER));
        assertThat(turns.free(USER, OWN)).isFalse();

        when(actions.findSubmittingPurchases(eq(USER), any())).thenReturn(List.of(OWN));
        assertThat(turns.free(USER, OWN)).isTrue();
    }


    @Test
    @DisplayName("인증 뒤 확정 단추를 누른 구매는 2분 동안만 다른 구매를 막아, 누른 뒤 서버가 끊겨도 영영 막히지 않는다")
    void confirmPressBlocksForTwoMinutes() {
        when(actions.findSubmittingPurchases(USER, NOW.minus(PurchaseSubmissionTurns.CONFIRM_MAX))).thenReturn(List.of(OTHER));
        assertThat(turns.free(USER, OWN)).isFalse();

        clock.set(NOW.plusSeconds(1));
        assertThat(turns.free(USER, OWN)).isTrue();
    }


    @Test
    @DisplayName("다른 일이 마지막 선택으로 결제를 보내는 중이면 막고, 자기 결제 묶음은 막지 않는다")
    void otherChoiceSubmissionBlocks() {
        root(OTHER, PaymentKind.LAST_CHOICE, PaymentPhase.RESUBMITTING);
        assertThat(turns.free(USER, OWN)).isFalse();

        root(OWN, PaymentKind.LAST_CHOICE, PaymentPhase.RESUBMITTING);
        assertThat(turns.free(USER, OWN)).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = PaymentPhase.class, names = "RESUBMITTING", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("응답을 잃어 내역을 확인하는 중이거나 인증을 기다리는 구매는 이미 제출이 끝났으므로 다른 구매를 막지 않는다")
    void submittedPurchaseDoesNotBlock(PaymentPhase phase) {
        root(OTHER, PaymentKind.LAST_CHOICE, phase);

        assertThat(turns.free(USER, OWN)).isTrue();
    }


    @Test
    @DisplayName("결제를 보내는 중이거나 사람이 결제 인증을 하는 중이면 모든 사이트 로그아웃을 미루게 결제 중이라고 답한다")
    void payingWhileSubmittingOrAuthenticating() {
        assertThat(turns.paying(USER)).isFalse();

        root(OTHER, PaymentKind.AUTH, PaymentPhase.RESUBMITTING);
        assertThat(turns.paying(USER)).isTrue();

        when(actions.findWaitingPaymentRootsByUser(USER)).thenReturn(List.of());
        ConnectorAction auth = handoff(HandoffNeed.PAYMENT_AUTH);
        when(actions.findOpenPaymentHandoffs(USER)).thenReturn(List.of(auth));
        assertThat(turns.paying(USER)).isTrue();
    }


    @Test
    @DisplayName("아직 제출하지 않은 주문서를 넘긴 카드만 열려 있으면 결제 중이 아니다")
    void unsentOrderSheetIsNotPaying() {
        ConnectorAction sheet = handoff(HandoffNeed.PAYMENT);
        ConnectorAction first = root(OTHER, PaymentKind.AUTH, PaymentPhase.HANDED);
        when(sheet.paymentRootId()).thenReturn(OTHER);
        when(actions.findById(OTHER)).thenReturn(Optional.of(first));
        when(actions.findOpenPaymentHandoffs(USER)).thenReturn(List.of(sheet));

        assertThat(turns.paying(USER)).isFalse();
    }


    private ConnectorAction root(Long id, PaymentKind kind, PaymentPhase phase) {
        ConnectorAction first = mock(ConnectorAction.class);
        PaymentFlow flow = mock(PaymentFlow.class);
        when(first.id()).thenReturn(id);
        when(flow.kind()).thenReturn(kind);
        when(flow.phase()).thenReturn(phase);
        when(codec.open(first)).thenReturn(Optional.of(flow));
        when(actions.findWaitingPaymentRootsByUser(USER)).thenReturn(List.of(first));
        return first;
    }


    private static ConnectorAction handoff(HandoffNeed need) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(ActionHandoff.open(need, "TAB1", NOW));
        return action;
    }
}
