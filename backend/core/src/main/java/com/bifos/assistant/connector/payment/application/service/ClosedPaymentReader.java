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
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.ClosedPayment.ClosedWork;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenPurchase;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenWork;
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
 * <p>남은 구매는 주문하라고 맡긴 하위 작업, 끝나지 않은 결제 묶음, 사람을 기다리는 구매 승인과 상품 카드에서 찾는다. 닫은 구매를 맡았던 하위 작업은 마무리 답만 남아
 * 다른 구매로 세지 않는다. 그 작업에 다른 상품의 결제나 카드가 남았으면 그것은 센다.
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
            .filter(task -> !task.status().terminal() && task.status() != SubtaskStatus.PLANNED).toList();
        List<OpenWork> openWorks = open.stream().filter(task -> task.purchaseScope() == null).map(task -> new OpenWork(titleOf(task))).toList();
        List<DelegatedSubtask> purchases = open.stream()
            .filter(task -> PurchaseScope.orders(task.purchaseScope()) && (own == null || !task.id().equals(own.id()))).toList();
        List<OpenPurchase> others = new ArrayList<>(purchases.stream().map(task -> new OpenPurchase(titleOf(task))).toList());
        Set<Long> counted = purchases.stream().map(DelegatedSubtask::id).collect(Collectors.toSet());
        boolean readAll = addPayments(others, counted, first);
        addCards(others, counted, first);
        return new ClosedPayment(flow.productName().orElse(null), flow.siteName().orElse(null),
            own == null ? null : requestOf(own), own == null ? null : workOf(own), flow.phase().ended(), others, openWorks,
            // 비서가 대화에서 직접 하던 결제와 구매 범위 없이 맡긴 일은 함께 부탁한 다른 상품이 있었는지 기록이 없다
            readAll && own != null && PurchaseScope.orders(own.purchaseScope()));
    }


    private String requestOf(DelegatedSubtask task) {
        if (task.purchaseQuestionId() == null) {
            return null;
        }
        return messages.findById(task.purchaseQuestionId())
            .filter(message -> message.role() == MessageRole.USER && task.userId().equals(message.senderUserId())
                && Objects.equals(task.conversationId(), message.conversationId()))
            .map(message -> named(message.content())).map(text -> text.codePointCount(0, text.length()) <= REQUEST_MAX ? text
                : text.substring(0, text.offsetByCodePoints(0, REQUEST_MAX)) + "…")
            .orElse(null);
    }


    private ClosedWork workOf(DelegatedSubtask task) {
        String name = task.status().terminal() ? null : named(subtaskTexts.name(task));
        return name == null ? null : new ClosedWork(name, PurchaseScope.orders(task.purchaseScope()));
    }


    /** 끝나지 않은 다른 결제를 더한다. 하나라도 상태를 읽지 못했으면 거짓이다. */
    private boolean addPayments(List<OpenPurchase> found, Set<Long> counted, ConnectorAction closed) {
        boolean readAll = true;
        for (ConnectorAction first : actions.findPaymentRootsOfUser(closed.userId())) {
            if (first.id().equals(closed.id())) {
                continue;
            }
            PaymentFlow flow = codec.open(first).orElse(null);
            if (flow == null) {
                readAll = false;
            } else if (!flow.phase().ended() && !counted.contains(flow.scope().subtaskId())) {
                found.add(new OpenPurchase(flow.productName().orElse(null)));
            }
        }
        return readAll;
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
