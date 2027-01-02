package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PurchaseSubmissionTurn;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.application.port.HandedSheets;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 브라우저 호출 전후를 별도 트랜잭션으로 나눈다. 전송 결과가 끊겨도 앞선 시도는 소비된 상태로 남는다. */
@Service
@RequiredArgsConstructor
public class ChoiceSubmissions implements PurchaseSubmissions, HandedSheets {
    private final LastChoiceOffers offers;
    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final OrderChecks checks;
    private final OrderDoubts doubts;
    private final HandoffOpenings openings;
    private final ConnectorActionBodies bodies;
    private final Clock clock;
    private final AppUserRepository users;
    private final PurchaseSubmissionTurn submitting;
    /**
     * 결제를 보낸 뒤 결과를 확인하는 상태다. 이때만 늦게 뜬 인증을 그 결제의 인증으로 본다. 새 승인 카드를 기다리거나({@code REAPPROVING}) 다시 보내거나 다시 여는
     * 동안의 인증은 예전 시도의 화면이라 넘기지 않는다. 넘기면 새 승인 카드가 묶음 없는 승인이 되어 두 번째 결제가 추적 없이 나갈 수 있다.
     */
    static final Set<PaymentPhase> AFTER_SENT = EnumSet.of(PaymentPhase.CHECKING, PaymentPhase.WRAPPING, PaymentPhase.LOOKUP);
    private static final String DOUBT_CLOSED = "새 카드를 만들지 않았다. 답을 기다리는 시간이 지나 이 구매를 이미 닫았다. 앞 결제가 됐는지는 확인하지 못했다. 결제하거나 화면을 넘기지 않는다. "
        + "사용자에게 앞 결제의 결과를 모른다고 알리고, 주문 내역을 먼저 직접 확인한 뒤 계속 사려면 새로 부탁해 달라고 하고 끝낸다.";
    private static final String CHECK_ORDERS_FIRST = "할 일에서 이어 간 결제의 주문 내역을 아직 확인하지 않았다. 받은 지시대로 내역을 읽고 payment_orders_report 로 먼저 보고한다. "
        + "보고한 답이 새 카드를 열라고 할 때만 다시 연다. 새로 주문하거나 결제하지 않는다.";


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Claim> claim(AgentExecution caller, Bound bound, Order order) {
        var scope = scope(caller);
        users.findByIdForUpdate(caller.userId()).orElseThrow();
        if (!submitting.free(caller.userId(), null)) {
            throw new AnotherSubmitting();
        }
        // 카드를 받을 때와 같은 기준을 누르기 직전에도 본다
        requireSettledSheet(caller, bound.offerId());
        var offer = offers.submitting(caller, bound, order, (choice, createdAt) -> checks.require(caller, choice, createdAt, order));
        if (offer.isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        var attempt = attempt(order, now);
        var previous = offers.previousPayment(caller);
        if (previous.isPresent()) {
            var rootId = previous.get();
            if (offer.get().actionId() == null) {
                offer.get().attach(rootId);
            }
            flows.sendAgain(caller.userId(), scope, rootId, attempt, now);
            return Optional.of(new Claim(rootId, attempt.id()));
        }
        String key = "last-choice:" + bound.offerId() + ":" + bound.revision();
        var first = actions.saveAndFlush(action(caller, key, bound.tab(), now));
        first.joinPayment(null);
        offer.get().attach(first.id());
        flows.seal(first, PaymentFlow.submitting(scope, attempt), now);
        return Optional.of(new Claim(first.id(), attempt.id()));
    }


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requireReady(AgentExecution caller) {
        offers.approved(caller).ifPresent(approved -> {
            checks.require(caller, approved.choice(), approved.row().createdAt(), null);
            // 제출 표시 없이 누르는 단추가 결제 단추인지 서버는 모른다. 제출과 같은 기준을 본다
            requireSettledSheet(caller, approved.row().publicId());
        });
    }


    private void requireSettledSheet(AgentExecution caller, UUID offerId) {
        // 카드를 받은 뒤에 닫은 결제는 그 카드가 알리지 못했다
        boolean told = flows.closedPayments(caller).stream().findFirst().map(PaymentFlow::stoppedAt)
            .filter(closedAt -> offers.toldClosedPayment(caller.userId(), offerId, closedAt)).isPresent();
        refusal(caller, told).ifPresent(reason -> {
            throw new SheetHanded(reason);
        });
    }


    @Override
    public Optional<String> refusal(AgentExecution caller, boolean differentOrder) {
        if (flows.checkingResumed(caller)) {
            return Optional.of(CHECK_ORDERS_FIRST);
        }
        return flows.unsettledSheet(caller).or(() -> differentOrder ? Optional.empty() : PaymentHandoffService.closedChoice(flows.closedPayments(caller)));
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> withdrawHanded(AgentExecution caller) {
        return checks.withdrawHanded(caller);
    }


    @Override
    public String checkOrders(AgentExecution caller, Order order) {
        return checks.request(caller, order);
    }


    static PaymentFlow.Scope scope(AgentExecution caller) {
        return new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId());
    }


    static ChoicePayment.Attempt attempt(Order order, Instant at) {
        return new ChoicePayment.Attempt(UUID.randomUUID(), order.offerId(), order.revision(), at, order.product(), order.store(), order.options(),
            order.quantity(), order.pointsKrw(), order.card(), order.destination(), order.orderTotalKrw(), order.chargeKrw(), false, null, order.totalUnread(), null);
    }


    @Override
    public Optional<String> unknownPayment(Long userId, Long conversationId, Long subtaskId) {
        return checks.unknownPayment(userId, new PaymentFlow.Scope(subtaskId, conversationId));
    }


    @Override
    public Optional<String> closedNote(AgentExecution caller) {
        return PaymentHandoffService.closedNote(flows.paymentsToTell(caller));
    }


    @Override
    public boolean paid(Long paymentRootId) {
        return flows.peek(paymentRootId).filter(root -> root.flow().phase().confirmed()).isPresent();
    }


    static ConnectorAction action(AgentExecution caller, String key, String tab, Instant now) {
        var policy = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE);
        String tool = ControlPlaneActions.BROWSER_PAGE_ACT;
        return ConnectorAction.decided(caller.userId(), ControlPlaneActions.CONNECTOR_ID, caller.agentId(), caller,
            ControlPlaneActions.hermesTool(tool), tool, policy, true, Sha256.hex(key), Sha256.hex(tab), now);
    }


    private Optional<PaymentRoot> claimed(AgentExecution caller, Claim claim) {
        return flows.lockWithUser(claim.rootId()).filter(root -> root.first().userId().equals(caller.userId())
            && root.flow().phase() == PaymentPhase.RESUBMITTING && root.flow().choice() != null
            && root.flow().scope().equals(new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId()))
            && root.flow().choice().current().id().equals(claim.attempt()));
    }


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notSent(AgentExecution caller, Claim claim) {
        claimed(caller, claim).ifPresent(locked -> {
            var now = clock.instant();
            var flow = locked.flow();
            offers.prepareAgain(caller.userId(), flow.choice().current().offerId(), claim.rootId(), now, flow.retried());
            flows.seal(locked.first(), flow.notSent(), now);
        });
    }


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Long> onlyOpened(AgentExecution caller, Claim claim, String tab) {
        return claimed(caller, claim).map(locked -> {
            var now = clock.instant();
            var flow = locked.flow();
            long revision = offers.prepareOpened(caller.userId(), flow.choice().current().offerId(), claim.rootId(), now, flow.retried(), tab);
            flows.seal(locked.first(), flow.notSent(), now);
            return revision;
        });
    }


    @Override
    @Transactional(readOnly = true)
    public boolean awaitingResult(AgentExecution caller) {
        return sentPhase(caller).filter(AFTER_SENT::contains).isPresent();
    }


    @Override
    @Transactional(readOnly = true)
    public boolean reapproving(AgentExecution caller) {
        return sentPhase(caller).filter(phase -> phase == PaymentPhase.REAPPROVING).isPresent();
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> maybeOrdered(AgentExecution caller) {
        return closedDoubt(caller).or(() -> doubts.next(caller.subtaskId()));
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<DoubtfulOrders> doubtfulOrders(AgentExecution caller) {
        return offers.doubtful(caller.subtaskId()).map(check -> new DoubtfulOrders(check.lookupId(), check.asked().stream().map(LastChoice.AskedOrder::shown).toList()));
    }


    @Override
    public Optional<String> doubtRefusal(AgentExecution caller) {
        return closedDoubt(caller).or(() -> doubts.refusal(caller.subtaskId()));
    }


    /** 답을 기다리는 사이 앞 결제가 결과 모름으로 닫혔으면 새로 승인해도 제출하지 못한다. 결제되지 않을 카드를 열지 않고 새로 부탁하게 한다. */
    private Optional<String> closedDoubt(AgentExecution caller) {
        // 이번 주문이라고 답했으면 이미 주문됐다고 알리는 글을 준다. 새로 부탁하라고 하면 두 번 산다
        return offers.doubtful(caller.subtaskId()).isEmpty() || doubts.toldSame(caller.subtaskId()).isPresent() ? Optional.empty()
            : offers.previousPayment(caller).flatMap(flows::peek).filter(root -> root.flow().phase() == PaymentPhase.UNKNOWN).map(root -> DOUBT_CLOSED);
    }


    private Optional<PaymentPhase> sentPhase(AgentExecution caller) {
        var scope = new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId());
        return offers.previousPayment(caller).flatMap(flows::peek)
            .filter(root -> root.first().userId().equals(caller.userId()) && root.flow().scope().equals(scope))
            .map(root -> root.flow().phase());
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> handedSheetEnded(AgentExecution caller) {
        return flows.handedSheetEnded(caller);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> reopeningSheet(AgentExecution caller) {
        return flows.reopeningSheet(caller) ? Optional.of(PaymentHandoffService.SHEET_REOPENING) : Optional.empty();
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> confirmedSheets(AgentExecution caller) {
        return flows.confirmedSheets(caller);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> boughtPayments(AgentExecution caller) {
        // 같은 하위 작업에서 확인한 결제는 같은 주문을 다시 넘기지 말라는 안내({@link #confirmedSheets})가 이미 알린다
        return PaymentHandoffService.boughtNames(flows.boughtPayments(caller).stream()
            .filter(flow -> caller.subtaskId() == null || !caller.subtaskId().equals(flow.scope().subtaskId())).toList());
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> closedPayments(AgentExecution caller) {
        return PaymentHandoffService.closedNotice(flows.closedPayments(caller));
    }


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean handVerification(AgentExecution caller, String tab) {
        var scope = new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId());
        var locked = offers.previousPayment(caller).flatMap(flows::lockWithUser)
            .filter(root -> root.first().userId().equals(caller.userId()) && root.flow().scope().equals(scope) && AFTER_SENT.contains(root.flow().phase()))
            .orElse(null);
        if (locked == null) {
            return false;
        }
        Instant now = clock.instant();
        // 결제 단추를 누른 직후의 인증 넘기기와 같은 줄을 만든다. 인증을 마치면 같은 묶음의 결과 확인으로 이어 간다
        var row = action(caller, "last-choice-verify:" + locked.first().id() + ":" + now, tab, now);
        row.joinPayment(locked.first().id());
        openings.open(row, ActionHandoff.open(HandoffNeed.PAYMENT, tab, now), HandoffNotice.of(ControlPlaneActions.TITLE).paymentSent());
        bodies.noteHandoff(row, PaymentHandoffService.VERIFY_NOTE);
        flows.seal(locked.first(), locked.flow().handed(null), now);
        locked.first().restartPaymentClock(now);
        return true;
    }


    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void sent(AgentExecution caller, Claim claim, String verificationTab) {
        var locked = claimed(caller, claim).orElse(null);
        if (locked == null) {
            return;
        }
        Instant now = clock.instant();
        if (verificationTab == null) {
            PaymentFlows.afterCommit(flows.startLookup(locked, PaymentEntry.FINISH, now));
            return;
        }
        var row = action(caller, "last-choice-verify:" + claim.attempt(), verificationTab, now);
        row.joinPayment(claim.rootId());
        openings.open(row, ActionHandoff.open(HandoffNeed.PAYMENT, verificationTab, now), HandoffNotice.of(ControlPlaneActions.TITLE).paymentSent());
        if (locked.flow().retried()) {
            bodies.noteHandoff(row, PaymentHandoffService.REOPENED_NOTE);
        }
        flows.seal(locked.first(), locked.flow().handed(null), now);
        locked.first().restartPaymentClock(now);
    }
}
