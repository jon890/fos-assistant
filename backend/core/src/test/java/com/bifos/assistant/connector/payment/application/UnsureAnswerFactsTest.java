package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.payment.application.support.PaymentLeftScreens;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import java.time.Clock;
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
import org.springframework.transaction.PlatformTransactionManager;

/** 이번 주문인지 모르겠다고 답한 사실이, 그 뒤에 정해진 결제 결과와 어긋나게 전해지지 않는지 본다. */
class UnsureAnswerFactsTest {
    private static final Long SUBTASK = 40L;
    private static final Instant CHECKED = Instant.parse("2026-12-27T03:00:00Z");
    private static final String SAME = "사용자가 이번 주문이라고 답했다";
    private static final String TOLD = "이번 주문이 이미 들어갔는지는 확인하지 못했다";

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final PaymentFlow flow = mock(PaymentFlow.class);
    private final LastChoiceOffers choices = mock(LastChoiceOffers.class);
    private final OrderDoubts doubts = mock(OrderDoubts.class);
    private PaymentContinuations continuations;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var first = mock(ConnectorAction.class);
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(first));
        when(first.id()).thenReturn(1L);
        when(codec.open(first)).thenReturn(Optional.of(flow));
        when(flow.orderSince()).thenReturn(CHECKED);
        when(flow.productName()).thenReturn(Optional.empty());
        when(flow.amountKrw()).thenReturn(Optional.empty());
        when(choices.doubtful(SUBTASK)).thenReturn(Optional.of(LastChoice.OrderCheck.of(UUID.randomUUID(), CHECKED, false, null)));
        when(doubts.told(SUBTASK)).thenReturn(Optional.of(TOLD));
        continuations = new PaymentContinuations(actions, codec, choices, doubts, mock(AppUserRepository.class), mock(HandoffLoginContinuation.class),
            mock(SubtaskScheduler.class), new ServiceTimeProperties("Asia/Seoul"), mock(BackgroundTasks.class), mock(SubtaskExecutionRepository.class),
            mock(ObjectProvider.class), mock(UserBrowserRepository.class), mock(CardBrowserKeys.class), mock(PlatformTransactionManager.class), Clock.systemUTC(),
            mock(ApplicationEventPublisher.class), new PaymentLeftScreens(), mock(OriginStops.class));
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


    @Test
    @DisplayName("닫힌 결제에서 이번 주문이라고 답하면 물었던 결제의 글만 바꾸고, 같은 일에서 결과를 모르는 다른 결제의 글은 그대로 둔다")
    void sameAnswerChangesOnlyAskedPayment() {
        var asked = unknownChoice(11L, "컵");
        var other = unknownChoice(12L, "접시");
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(asked, other));
        when(doubts.told(SUBTASK)).thenReturn(Optional.empty());
        when(doubts.toldSame(SUBTASK)).thenReturn(Optional.of(SAME));
        when(choices.doubtfulPayment(SUBTASK)).thenReturn(Optional.of(11L));

        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH).orElseThrow().lines()).satisfiesExactlyInAnyOrder(
            line -> assertThat(line).contains("「컵」", SAME).doesNotContain("확정하지 못했다고"),
            line -> assertThat(line).contains("「접시」", "이번 결제인지 확정하지 못했다고").doesNotContain(SAME));
    }


    @Test
    @DisplayName("재개한 결제는 물어본 묶음에만 답을 한 번 넣고 다른 결과와 섞지 않는다")
    void resumedAnswerIsScoped() {
        var asked = resumedChoice(11L, CHECKED.minusSeconds(10));
        var other = unknownChoice(12L, "접시");
        var completed = codec.open(other).orElseThrow();
        when(completed.phase()).thenReturn(PaymentPhase.DONE);
        when(completed.orderSince()).thenReturn(CHECKED);
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(asked, other));
        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH).orElseThrow().lines()).satisfiesExactly(
            line -> assertThat(line).contains("「접시」", "결제 완료로 닫았다").doesNotContain(SAME),
            line -> assertThat(line).contains("앞서 결제를 제출").containsOnlyOnce(SAME).doesNotContain("컵", "15,000", "15000", "결제 완료로 닫았다"));
        when(choices.doubtfulPayment(SUBTASK)).thenReturn(Optional.of(13L));
        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH).orElseThrow()).doesNotContain(SAME);
    }


    @Test
    @DisplayName("질문한 내역을 읽은 뒤 새 제출이 있으면 앞선 답으로 추가 결제 없음을 알리지 않는다")
    void laterSubmissionInvalidatesAnswer() {
        var asked = resumedChoice(11L, CHECKED.plusSeconds(1));
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(asked));
        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH)).isEmpty();
    }


    @Test
    @DisplayName("사용자가 닫은 결제의 결과를 이번 주문이라는 답으로 바꾸지 않는다")
    void closedResultWins() {
        var asked = resumedChoice(11L, CHECKED.minusSeconds(10));
        var paid = codec.open(asked).orElseThrow();
        when(paid.phase()).thenReturn(PaymentPhase.TODO_CLOSED);
        when(paid.stoppedAt()).thenReturn(CHECKED.plusSeconds(10));
        when(actions.findPaymentRootsOfSubtask(SUBTASK)).thenReturn(List.of(asked));
        assertThat(continuations.paymentFacts(SUBTASK, Instant.EPOCH).orElseThrow()).doesNotContain(SAME);
    }


    private ConnectorAction resumedChoice(Long id, Instant sentAt) {
        var asked = unknownChoice(id, "컵");
        var paid = codec.open(asked).orElseThrow();
        when(paid.phase()).thenReturn(PaymentPhase.REAPPROVING);
        when(paid.resumed()).thenReturn(true);
        when(paid.choice().current().sentAt()).thenReturn(sentAt);
        when(doubts.told(SUBTASK)).thenReturn(Optional.empty());
        when(doubts.toldSame(SUBTASK)).thenReturn(Optional.of(SAME));
        when(choices.doubtfulPayment(SUBTASK)).thenReturn(Optional.of(id));
        return asked;
    }


    private ConnectorAction unknownChoice(Long id, String product) {
        var first = mock(ConnectorAction.class);
        var paid = mock(PaymentFlow.class);
        var choice = mock(ChoicePayment.class);
        var attempt = mock(ChoicePayment.Attempt.class);
        when(first.id()).thenReturn(id);
        when(codec.open(first)).thenReturn(Optional.of(paid));
        when(paid.kind()).thenReturn(PaymentKind.LAST_CHOICE);
        when(paid.phase()).thenReturn(PaymentPhase.UNKNOWN);
        when(paid.choice()).thenReturn(choice);
        when(paid.submitCountFact()).thenReturn("");
        when(paid.productName()).thenReturn(Optional.of(product));
        when(paid.amountKrw()).thenReturn(Optional.of(15000L));
        when(choice.current()).thenReturn(attempt);
        when(attempt.sentAt()).thenReturn(CHECKED);
        return first;
    }


    private void closed(PaymentPhase phase, Instant at) {
        when(flow.phase()).thenReturn(phase);
        when(flow.confirmedAt()).thenReturn(at);
        when(flow.stoppedAt()).thenReturn(at);
    }
}
