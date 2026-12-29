package com.bifos.assistant.connector.payment.application.service;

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
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.ClosedPayment.ClosedWork;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenPurchase;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenWork;
import com.bifos.assistant.followup.application.dto.ClosedPayment.PaymentState;
import com.bifos.assistant.followup.application.dto.ClosedPayment.Request;
import com.bifos.assistant.followup.application.dto.ClosedPayment.WorkPayment;
import com.bifos.assistant.followup.application.port.ClosedPaymentFacts;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 닫은 결제 할 일의 구매가 끝났는지와 그 사용자에게 남은 다른 구매를 읽는다. 읽기만 하고 잠그지 않는다.
 *
 * <p>남은 구매는 주문하라고 맡긴 하위 작업, 끝나지 않은 결제 묶음, 사람을 기다리는 구매 승인과 상품 카드에서 찾는다. 닫은 구매를 맡은 작업이 진행 중이라는 사실만으로는
 * 다른 구매가 남았다고 볼 수 없다. 같은 작업에서 함께 맡긴 상품은 원래 부탁과 다른 결제 기록을 비서에게 주어 판단하게 한다.
 *
 * <p>구매 범위 없이 맡긴 일은 구매가 더 들었는지 기록에 없다. 일의 글을 읽어 짐작하지 않고 모르는 일로 따로 낸다.
 */
@Component
@RequiredArgsConstructor
class ClosedPaymentReader implements ClosedPaymentFacts {
    /** 대화의 어느 부탁인지 알아볼 만큼만 준다. */
    private static final int REQUEST_MAX = 300;
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts subtaskTexts;
    private final AgentExecutionRepository executions;
    private final SubtaskOfferWaits offerWaits;
    private final PurchaseOrderTitles orderTitles;
    private final ChatMessageRepository messages;


    @Override
    @Transactional(readOnly = true)
    public Optional<ClosedPayment> of(Long userId, Long paymentActionId) {
        return actions.findById(paymentActionId)
            .filter(first -> Objects.equals(first.userId(), userId))
            .flatMap(first -> codec.open(first).map(flow -> closed(first, flow)));
    }


    private ClosedPayment closed(ConnectorAction first, PaymentFlow flow) {
        DelegatedSubtask own = flow.scope().subtaskId() == null ? null : subtasks.findById(flow.scope().subtaskId()).orElse(null);
        List<DelegatedSubtask> open = subtasks.findByUserIdAndWorkFinishedAtIsNull(first.userId()).stream()
            // 계획으로만 보인 줄은 사용자가 아직 맡기지 않았다
            .filter(task -> !task.status().terminal() && task.status() != SubtaskStatus.PLANNED)
            .filter(task -> own == null || !task.id().equals(own.id())).toList();
        List<OpenWork> openWorks = open.stream().filter(task -> task.purchaseScope() == null).map(task -> new OpenWork(titleOf(task))).toList();
        List<DelegatedSubtask> purchases = open.stream().filter(task -> PurchaseScope.orders(task.purchaseScope())).toList();
        List<OpenPurchase> others = new ArrayList<>(purchases.stream().map(task -> new OpenPurchase(titleOf(task))).toList());
        Set<Long> counted = purchases.stream().map(DelegatedSubtask::id).collect(Collectors.toSet());
        List<WorkPayment> workPayments = new ArrayList<>();
        boolean readAll = addPayments(others, workPayments, counted, first, own);
        addCards(others, counted, first);
        return new ClosedPayment(flow.productName().orElse(null), flow.siteName().orElse(null), own == null ? null : requestOf(own),
            own == null || own.status().terminal() ? null : new ClosedWork(named(subtaskTexts.name(own))), flow.phase().ended(), workPayments, others, openWorks,
            // 비서가 대화에서 직접 하던 결제는 함께 부탁한 다른 상품이 있었는지 기록이 없다
            readAll && own != null);
    }


    private Request requestOf(DelegatedSubtask task) {
        if (task.purchaseQuestionId() == null) {
            return null;
        }
        return messages.findById(task.purchaseQuestionId())
            .filter(message -> message.role() == MessageRole.USER && task.userId().equals(message.senderUserId())
                && Objects.equals(task.conversationId(), message.conversationId()))
            .map(message -> named(message.content())).map(text -> text.codePointCount(0, text.length()) <= REQUEST_MAX ? new Request(text, true)
                : new Request(text.substring(0, text.offsetByCodePoints(0, REQUEST_MAX)) + "…", false))
            .orElse(null);
    }


    /** 끝나지 않은 다른 결제와, 닫은 구매를 맡은 일의 끝난 결제를 더한다. 하나라도 상태를 읽지 못했으면 거짓이다. */
    private boolean addPayments(List<OpenPurchase> found, List<WorkPayment> workPayments, Set<Long> counted, ConnectorAction closed, DelegatedSubtask own) {
        boolean readAll = true;
        for (ConnectorAction first : actions.findPaymentRootsOfUser(closed.userId())) {
            if (first.id().equals(closed.id())) {
                continue;
            }
            PaymentFlow flow = codec.open(first).orElse(null);
            if (flow == null) {
                readAll = false;
            } else if (!flow.phase().ended()) {
                if (!counted.contains(flow.scope().subtaskId())) {
                    found.add(new OpenPurchase(flow.productName().orElse(null)));
                }
            } else if (own != null && own.id().equals(flow.scope().subtaskId()) && flow.phase() != PaymentPhase.NOT_SENT) {
                // 보내지 않은 결제는 아직 사지 않은 상품이라 넣지 않는다
                workPayments.add(new WorkPayment(flow.productName().orElse(null), stateOf(flow.phase())));
            }
        }
        return readAll;
    }


    private static PaymentState stateOf(PaymentPhase phase) {
        if (phase.confirmed()) {
            return PaymentState.CONFIRMED;
        }
        return phase.closedByUser() ? PaymentState.CLOSED : PaymentState.UNKNOWN;
    }


    /** 결제로 이어지지 않은 승인과 사람이 고를 카드를 더한다. */
    private void addCards(List<OpenPurchase> found, Set<Long> counted, ConnectorAction closed) {
        actions.findByUserIdAndStatusAndRiskIn(closed.userId(), ActionStatus.PENDING, List.of(ToolRisk.PURCHASE)).stream()
            .filter(action -> action.paymentRootId() == null && !counted.contains(subtaskOf(action.originExecutionId())))
            .forEach(action -> found.add(new OpenPurchase(orderTitles.title(closed.userId(), action.productOfferId()).orElse(null))));
        if (closed.conversationId() == null) {
            return;
        }
        for (ProductOffer offer : offerWaits.waitingOf(closed.userId(), closed.conversationId())) {
            if (offer.actionId() == null && !counted.contains(subtaskOf(offer.originExecutionId()))) {
                found.add(new OpenPurchase(orderTitles.title(closed.userId(), offer.id()).orElse(null)));
            }
        }
    }


    private Long subtaskOf(Long executionId) {
        return executions.findById(executionId).map(AgentExecution::subtaskId).orElse(null);
    }


    private String titleOf(DelegatedSubtask task) {
        String title = named(subtaskTexts.title(task));
        return title == null ? named(subtaskTexts.name(task)) : title;
    }


    private static String named(String text) {
        return text == null || text.isBlank() || SubtaskTexts.UNREADABLE.equals(text) ? null : text.strip();
    }
}
