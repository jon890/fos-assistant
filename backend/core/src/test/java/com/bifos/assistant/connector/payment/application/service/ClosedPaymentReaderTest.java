package com.bifos.assistant.connector.payment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.followup.application.dto.ClosedPayment.PaymentState;
import com.bifos.assistant.followup.application.dto.ClosedPayment.Request;
import com.bifos.assistant.followup.application.dto.ClosedPayment.WorkPayment;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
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
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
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
    private static final long OWN = 31L;
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final DelegatedSubtaskRepository subtasks = mock(DelegatedSubtaskRepository.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final SubtaskOfferWaits offers = mock(SubtaskOfferWaits.class);
    private final PurchaseOrderTitles titles = mock(PurchaseOrderTitles.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ClosedPaymentReader reader = new ClosedPaymentReader(actions, codec, subtasks, mock(SubtaskTexts.class),
        executions, offers, titles, messages);
    private ConnectorAction closed;


    @BeforeEach
    void closeTodo() {
        closed = bundle(11L, handed("물티슈").todoClosed(NOW));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed));
        own(PurchaseScope.BUY, SubtaskStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("닫은 구매만 있고 맡은 일도 끝났으면 다른 구매와 그 일을 비운다")
    void nothingLeft() {
        assertThat(reader.of(USER, 11L)).contains(new ClosedPayment("물티슈", "샘물장터", null, null, true, List.of(), List.of(), List.of(), true));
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
    @DisplayName("다른 결제 하나를 열지 못했으면 읽은 구매는 주고 남은 구매가 없다고 하지 않는다")
    void unreadPaymentIsNotNothingLeft() {
        ConnectorAction unread = bundle(12L, handed("세제"));
        when(codec.open(unread)).thenReturn(Optional.empty());
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, unread));

        assertThat(reader.of(USER, 11L).orElseThrow().others()).isEmpty();
        assertThat(reader.of(USER, 11L).orElseThrow().nothingElseActive()).isFalse();

        ConnectorAction open = bundle(13L, handed("휴지"));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, unread, open));
        assertThat(reader.of(USER, 11L).orElseThrow().others()).containsExactly(new OpenPurchase("휴지"));
        assertThat(reader.of(USER, 11L).orElseThrow().readAll()).isFalse();
    }


    @ParameterizedTest(name = "구매 범위={0}")
    @NullSource
    @EnumSource(value = PurchaseScope.class, names = {"PREPARE", "BUY"})
    @DisplayName("닫은 결제를 맡은 일이 끝나지 않았으면 구매 범위와 상관없이 그 일을 준다")
    void openWorkIsGiven(PurchaseScope scope) {
        own(scope, SubtaskStatus.RUNNING);

        assertThat(reader.of(USER, 11L).orElseThrow().work()).isNotNull();
    }


    @Test
    @DisplayName("같은 일의 끝난 다른 결제는 확인됨, 결과 모름, 닫힘으로 나눠 주고, 다른 일의 결제와 보내지 않은 결제는 넣지 않는다")
    void paymentsOfSameWork() {
        ConnectorAction confirmed = bundle(12L, handed("세제").withPhase(PaymentPhase.PAYMENT_CONFIRMED));
        ConnectorAction unknown = bundle(13L, handed("휴지").withPhase(PaymentPhase.UNKNOWN));
        ConnectorAction dropped = bundle(14L, handed("치약").todoClosed(NOW));
        ConnectorAction unsent = bundle(15L, handed("비누").withPhase(PaymentPhase.NOT_SENT));
        ConnectorAction elsewhere = bundle(16L, PaymentFlow.orderSheet(new PaymentFlow.Scope(99L, CONVERSATION), NOW,
            new PaymentSheet("샘물장터", "컵", List.of(), 1, 1000L)).withPhase(PaymentPhase.DONE));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, confirmed, unknown, dropped, unsent, elsewhere));

        assertThat(reader.of(USER, 11L).orElseThrow().workPayments()).containsExactly(new WorkPayment("세제", PaymentState.CONFIRMED),
            new WorkPayment("휴지", PaymentState.UNKNOWN), new WorkPayment("치약", PaymentState.CLOSED));
    }


    @Test
    @DisplayName("두 구매를 잇달아 닫으면 먼저 닫은 결제의 작업이 아직 진행 중이어도 그 구매가 남았다고 하지 않는다")
    void anotherClosedPaymentStillReporting() {
        otherPurchase();
        ConnectorAction previous = bundle(12L, handed(32L, "세제").todoClosed(NOW));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, previous));

        ClosedPayment result = reader.of(USER, 11L).orElseThrow();

        assertThat(result.others()).isEmpty();
        assertThat(result.workPayments()).isEmpty();
        assertThat(result.openWorks()).hasSize(1);
        assertThat(result.nothingElseActive()).isFalse();
    }


    @Test
    @DisplayName("한 부탁을 여러 작업으로 나눴으면 이미 끝난 다른 줄의 결제도 주고 다른 부탁의 결제는 빼 둔다")
    void finishedLineOfSameQuestion() {
        DelegatedSubtask task = own(PurchaseScope.BUY, SubtaskStatus.RUNNING);
        when(task.purchaseQuestionId()).thenReturn(41L);
        when(subtasks.findIdsForPurchaseQuestion(USER, CONVERSATION, 41L)).thenReturn(List.of(OWN, 32L));
        ConnectorAction paid = bundle(12L, handed(32L, "세제").withPhase(PaymentPhase.PAYMENT_CONFIRMED));
        ConnectorAction unrelated = bundle(13L, handed(33L, "수건").withPhase(PaymentPhase.DONE));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, paid, unrelated));

        ClosedPayment result = reader.of(USER, 11L).orElseThrow();

        assertThat(result.workPayments()).containsExactly(new WorkPayment("세제", PaymentState.CONFIRMED));
        assertThat(result.others()).isEmpty();
    }


    @Test
    @DisplayName("다른 작업의 결제가 하나 끝나도 아직 열려 있는 결제와 승인 카드는 상품 이름으로 남긴다")
    void unfinishedPaymentAndApprovalRemain() {
        otherPurchase();
        ConnectorAction paid = bundle(12L, handed(32L, "세제").withPhase(PaymentPhase.PAYMENT_CONFIRMED));
        ConnectorAction open = bundle(13L, handed(32L, "비누"));
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, open, paid));
        ConnectorAction approval = mock(ConnectorAction.class);
        when(approval.productOfferId()).thenReturn(21L);
        when(approval.originExecutionId()).thenReturn(51L);
        when(approval.paymentRootId()).thenReturn(null);
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.subtaskId()).thenReturn(32L);
        when(executions.findById(51L)).thenReturn(Optional.of(execution));
        when(actions.findByUserIdAndStatusAndRiskIn(USER, ActionStatus.PENDING, List.of(ToolRisk.PURCHASE))).thenReturn(List.of(approval));
        when(titles.title(USER, 21L)).thenReturn(Optional.of("수건"));

        assertThat(reader.of(USER, 11L).orElseThrow().others()).containsExactly(new OpenPurchase("비누"), new OpenPurchase("수건"));
    }


    @Test
    @DisplayName("다른 구매의 결제 기록을 읽지 못하면 작업이 진행 중이어도 그 구매가 남았다고 하지 않는다")
    void unreadPaymentDoesNotProvePurchaseRemains() {
        otherPurchase();
        ConnectorAction unread = bundle(12L, handed(32L, "세제"));
        when(codec.open(unread)).thenReturn(Optional.empty());
        when(actions.findPaymentRootsOfUser(USER)).thenReturn(List.of(closed, unread));

        ClosedPayment result = reader.of(USER, 11L).orElseThrow();

        assertThat(result.others()).isEmpty();
        assertThat(result.openWorks()).hasSize(1);
        assertThat(result.readAll()).isFalse();
    }


    @Test
    @DisplayName("부탁한 글이 길어 앞부분만 주면 잘렸다고 표시하고, 다 주면 전체라고 표시한다")
    void marksCutRequest() {
        DelegatedSubtask task = own(PurchaseScope.BUY, SubtaskStatus.RUNNING);
        when(task.purchaseQuestionId()).thenReturn(41L);
        ChatMessage message = mock(ChatMessage.class);
        when(message.role()).thenReturn(MessageRole.USER);
        when(message.senderUserId()).thenReturn(USER);
        when(message.conversationId()).thenReturn(CONVERSATION);
        when(messages.findById(41L)).thenReturn(Optional.of(message));

        when(message.content()).thenReturn("가".repeat(300));
        assertThat(reader.of(USER, 11L).orElseThrow().request()).isEqualTo(new Request("가".repeat(300), true));
        when(message.content()).thenReturn("가".repeat(301));
        assertThat(reader.of(USER, 11L).orElseThrow().request()).isEqualTo(new Request("가".repeat(300) + "…", false));
        assertThat(reader.of(USER, 11L).orElseThrow().requestTells()).isFalse();
    }


    @Test
    @DisplayName("비서가 대화에서 직접 하던 결제를 닫았으면 함께 부탁한 것을 모르므로 남은 구매가 없다고 하지 않는다")
    void directPaymentIsNotNothingLeft() {
        when(codec.open(closed)).thenReturn(Optional.of(PaymentFlow.orderSheet(new PaymentFlow.Scope(null, CONVERSATION), NOW, null).todoClosed(NOW)));

        assertThat(reader.of(USER, 11L).orElseThrow().nothingElseActive()).isFalse();
    }


    @Test
    @DisplayName("남의 결제 묶음이거나 상태를 읽지 못하면 아무 사실도 주지 않는다")
    void unreadable() {
        assertThat(reader.of(2L, 11L)).isEmpty();
        when(codec.open(closed)).thenReturn(Optional.empty());
        assertThat(reader.of(USER, 11L)).isEmpty();
    }


    private DelegatedSubtask own(PurchaseScope scope, SubtaskStatus status) {
        DelegatedSubtask task = mock(DelegatedSubtask.class);
        when(task.id()).thenReturn(OWN);
        when(task.userId()).thenReturn(USER);
        when(task.conversationId()).thenReturn(CONVERSATION);
        when(task.status()).thenReturn(status);
        when(task.purchaseScope()).thenReturn(scope);
        when(subtasks.findById(OWN)).thenReturn(Optional.of(task));
        return task;
    }


    private void otherPurchase() {
        DelegatedSubtask task = mock(DelegatedSubtask.class);
        when(task.id()).thenReturn(32L);
        when(task.status()).thenReturn(SubtaskStatus.RUNNING);
        when(task.purchaseScope()).thenReturn(PurchaseScope.BUY);
        when(subtasks.findByUserIdAndWorkFinishedAtIsNull(USER)).thenReturn(List.of(task));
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
        return handed(OWN, product);
    }


    private static PaymentFlow handed(long taskId, String product) {
        return PaymentFlow.orderSheet(new PaymentFlow.Scope(taskId, CONVERSATION), NOW, new PaymentSheet("샘물장터", product, List.of(), 1, 1000L));
    }
}
