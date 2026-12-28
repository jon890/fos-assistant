package com.bifos.assistant.connector.payment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PurchaseOrderTitles;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentSheet;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenPurchase;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 닫은 결제 할 일의 구매가 끝났는지와, 맡긴 일이 아닌 곳에 남은 다른 구매를 찾는지 본다. */
class ClosedPaymentReaderTest {
    private static final long USER = 1L;
    private static final long CONVERSATION = 7L;
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final SubtaskOfferWaits offers = mock(SubtaskOfferWaits.class);
    private final PurchaseOrderTitles titles = mock(PurchaseOrderTitles.class);
    private final ClosedPaymentReader reader = new ClosedPaymentReader(actions, codec, mock(DelegatedSubtaskRepository.class), mock(SubtaskTexts.class),
        mock(AgentExecutionRepository.class), offers, titles, mock(ChatMessageRepository.class));
    private ConnectorAction closed;


    @BeforeEach
    void closeTodo() {
        closed = bundle(11L, handed("물티슈").todoClosed(NOW));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed));
    }


    @Test
    @DisplayName("닫은 구매만 있으면 끝났다고 하고 남은 구매는 비운다")
    void nothingLeft() {
        assertThat(reader.of(USER, 11L)).contains(new ClosedPayment("물티슈", "샘물장터", null, null, true, List.of()));
    }


    @Test
    @DisplayName("사람이 결제 화면을 쥐고 있어 묶음이 끝나지 않았으면 끝나지 않았다고 한다")
    void stillOpen() {
        bundle(11L, handed("물티슈"));

        assertThat(reader.of(USER, 11L)).map(ClosedPayment::ended).contains(false);
    }


    @Test
    @DisplayName("끝나지 않은 다른 결제와 승인을 기다리는 구매, 고르기를 기다리는 상품 카드는 남은 구매로 주고 이미 끝난 결제는 넣지 않는다")
    void otherPurchases() {
        ConnectorAction open = bundle(12L, handed("세제"));
        ConnectorAction ended = bundle(13L, handed("치약").todoClosed(NOW));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, open, ended));
        ConnectorAction approval = mock(ConnectorAction.class);
        when(approval.productOfferId()).thenReturn(21L);
        when(approval.paymentRootId()).thenReturn(null);
        when(actions.findByUserIdAndStatusAndRiskIn(USER, ActionStatus.PENDING, List.of(ToolRisk.PURCHASE))).thenReturn(List.of(approval));
        when(titles.title(USER, 21L)).thenReturn(Optional.of("휴지"));
        ProductOffer card = mock(ProductOffer.class);
        when(card.id()).thenReturn(22L);
        when(card.actionId()).thenReturn(null);
        when(offers.waitingOf(USER, CONVERSATION)).thenReturn(List.of(card));

        assertThat(reader.of(USER, 11L).orElseThrow().others()).containsExactly(new OpenPurchase("세제"), new OpenPurchase("휴지"), new OpenPurchase(null));
    }


    @Test
    @DisplayName("남의 결제 묶음이거나 상태를 읽지 못하면 아무 사실도 주지 않는다")
    void unreadable() {
        assertThat(reader.of(2L, 11L)).isEmpty();
        when(codec.open(closed)).thenReturn(Optional.empty());
        assertThat(reader.of(USER, 11L)).isEmpty();
    }


    private ConnectorAction bundle(long id, PaymentFlow flow) {
        ConnectorAction first = mock(ConnectorAction.class);
        when(first.id()).thenReturn(id);
        when(first.userId()).thenReturn(USER);
        when(first.conversationId()).thenReturn(CONVERSATION);
        when(actions.findById(id)).thenReturn(Optional.of(first));
        when(codec.open(first)).thenReturn(Optional.of(flow));
        return first;
    }


    private static PaymentFlow handed(String product) {
        return PaymentFlow.orderSheet(new PaymentFlow.Scope(null, CONVERSATION), NOW, new PaymentSheet("샘물장터", product, List.of(), 1, 1000L));
    }
}
