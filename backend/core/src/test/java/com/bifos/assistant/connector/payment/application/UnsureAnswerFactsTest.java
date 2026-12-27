package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/** 이번 주문인지 모르겠다고 답한 사실이, 그 뒤에 정해진 결제 결과와 어긋나게 전해지지 않는지 본다. */
class UnsureAnswerFactsTest {
    private static final Long SUBTASK = 40L;
    private static final Instant CHECKED = Instant.parse("2026-12-27T03:00:00Z");
    private static final String TOLD = "이번 주문이 이미 들어갔는지는 확인하지 못했다";

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final PaymentFlow flow = mock(PaymentFlow.class);
    private PaymentContinuations continuations;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var first = mock(ConnectorAction.class);
        var choices = mock(LastChoiceOffers.class);
        var doubts = mock(OrderDoubts.class);
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(first));
        when(codec.open(first)).thenReturn(Optional.of(flow));
        when(flow.orderSince()).thenReturn(CHECKED);
        when(flow.productName()).thenReturn(Optional.empty());
        when(flow.amountKrw()).thenReturn(Optional.empty());
        when(choices.doubtful(SUBTASK)).thenReturn(Optional.of(LastChoice.OrderCheck.of(UUID.randomUUID(), CHECKED, false, null)));
        when(doubts.told(SUBTASK)).thenReturn(Optional.of(TOLD));
        continuations = new PaymentContinuations(actions, codec, choices, doubts, mock(AppUserRepository.class), mock(HandoffLoginContinuation.class),
            mock(SubtaskScheduler.class), new ServiceTimeProperties("Asia/Seoul"), mock(BackgroundTasks.class), mock(SubtaskExecutionRepository.class),
            mock(ObjectProvider.class), mock(ApplicationEventPublisher.class));
    }


    @ParameterizedTest
    @EnumSource(value = PaymentPhase.class, names = {"DONE", "PAYMENT_CONFIRMED", "TODO_DONE", "STOPPED"})
    @DisplayName("모르겠다고 답한 뒤에 결제를 확인했거나 사용자가 닫았으면, 결과에 확인하지 못했다는 옛 사실을 넣지 않는다")
    void laterResultReplacesUnsureAnswer(PaymentPhase phase) {
        closed(phase, CHECKED.plusSeconds(60));

        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH)).hasValueSatisfying(fact -> assertThat(fact).doesNotContain(TOLD));
    }


    @Test
    @DisplayName("모르겠다고 답하기 전에 끝난 다른 결제가 있으면, 그 결제의 결과와 확인하지 못했다는 사실을 함께 넣는다")
    void earlierPaymentKeepsUnsureAnswer() {
        closed(PaymentPhase.DONE, CHECKED.minusSeconds(60));

        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH)).hasValueSatisfying(fact -> assertThat(fact).contains("결제 완료", TOLD));
    }


    private void closed(PaymentPhase phase, Instant at) {
        when(flow.phase()).thenReturn(phase);
        when(flow.confirmedAt()).thenReturn(at);
        when(flow.stoppedAt()).thenReturn(at);
    }
}
