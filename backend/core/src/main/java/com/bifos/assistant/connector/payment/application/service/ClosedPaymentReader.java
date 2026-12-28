package com.bifos.assistant.connector.payment.application.service;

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
import com.bifos.assistant.followup.application.port.ClosedPaymentFacts;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 닫은 결제 할 일의 구매가 끝났는지와 그 사용자에게 남은 다른 구매를 읽는다. 읽기만 하고 잠그지 않는다.
 *
 * <p>남은 구매는 주문하라고 맡긴 하위 작업, 끝나지 않은 결제 묶음, 사람을 기다리는 구매 승인과 상품 카드에서 찾는다. 닫은 구매를 맡았던 하위 작업은 마무리 답만 남아
 * 다른 구매로 세지 않는다. 그 작업에 다른 상품의 결제나 카드가 남았으면 그것은 센다.
 */
@Component
@RequiredArgsConstructor
class ClosedPaymentReader implements ClosedPaymentFacts {
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts subtaskTexts;
    private final AgentExecutionRepository executions;
    private final SubtaskOfferWaits offerWaits;
    private final PurchaseOrderTitles orderTitles;


    @Override
    @Transactional(readOnly = true)
    public Optional<ClosedPayment> of(Long userId, Long paymentActionId) {
        return actions.findById(paymentActionId)
            .filter(first -> Objects.equals(first.userId(), userId))
            .flatMap(first -> codec.open(first).map(flow -> closed(first, flow)));
    }


    private ClosedPayment closed(ConnectorAction first, PaymentFlow flow) {
        PaymentSheet sheet = flow.sheet() == null ? flow.orderSheet() : flow.sheet();
        return new ClosedPayment(sheet == null ? null : named(sheet.product()), sheet == null ? null : named(sheet.siteName()),
            workOf(flow), flow.phase().ended(), others(first, flow));
    }


    private String workOf(PaymentFlow flow) {
        return flow.scope().subtaskId() == null ? null
            : subtasks.findById(flow.scope().subtaskId()).filter(task -> !task.status().terminal()).map(task -> named(subtaskTexts.name(task))).orElse(null);
    }


    private List<OpenPurchase> others(ConnectorAction closed, PaymentFlow closedFlow) {
        List<OpenPurchase> found = new ArrayList<>();
        Set<Long> counted = new HashSet<>();
        subtasks.findByUserIdAndWorkFinishedAtIsNull(closed.userId()).stream()
            .filter(task -> PurchaseScope.orders(task.purchaseScope()) && !task.status().terminal())
            .filter(task -> !Objects.equals(task.id(), closedFlow.scope().subtaskId()))
            .forEach(task -> {
                counted.add(task.id());
                found.add(new OpenPurchase(titleOf(task)));
            });
        for (ConnectorAction first : actions.findPaymentRootsOfUser(closed.userId())) {
            if (first.id().equals(closed.id())) {
                continue;
            }
            codec.open(first).filter(flow -> !flow.phase().ended() && !counted.contains(flow.scope().subtaskId()))
                .ifPresent(flow -> found.add(new OpenPurchase(flow.sheet() == null ? null : named(flow.sheet().product()))));
        }
        actions.findByUserIdAndStatusAndRiskIn(closed.userId(), ActionStatus.PENDING, List.of(ToolRisk.PURCHASE)).stream()
            .filter(action -> action.paymentRootId() == null && !counted.contains(subtaskOf(action.originExecutionId())))
            .forEach(action -> found.add(new OpenPurchase(orderTitles.title(closed.userId(), action.productOfferId()).orElse(null))));
        if (closed.conversationId() != null) {
            for (ProductOffer offer : offerWaits.waitingOf(closed.userId(), closed.conversationId())) {
                if (offer.actionId() == null && !counted.contains(subtaskOf(offer.originExecutionId()))) {
                    found.add(new OpenPurchase(orderTitles.title(closed.userId(), offer.id()).orElse(null)));
                }
            }
        }
        return found;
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
