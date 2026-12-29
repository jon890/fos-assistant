package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.ConnectorActionResultSource;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.handoff.application.port.PaymentSubtaskInputs;
import com.bifos.assistant.connector.handoff.application.port.ResumedPayments;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.application.dto.OfferWaitState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskWaitRead;
import com.bifos.assistant.connector.offer.application.dto.PreparationHandoff;
import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 하위 작업의 넘기기와 승인 줄을 읽어 멈출지, 다시 실행할지, 무엇을 넘길지 정한다(docs/features/agent/multi-task-card/design.md 의 「멈춤과 조용한
 * 이어 가기」).
 *
 * <p>사람 손을 기다리는 것은 열린 넘기기, {@code PENDING} 승인, 주인이 확인하지 않은 {@code UNKNOWN} 승인, 하위 작업이 띄운 고르기 카드와 구매 승인
 * 카드({@link SubtaskOfferWaits})다. 넘기기가 닫힌 {@code WAITING} 승인은
 * 기준 실행 뒤에 닫혔으면 {@code approval_resume} 으로 이어 갈 글이 되고, 이미 넘긴 것이면(이어 가기가 되지 않았다) 수명이 끝낼 때까지 사람 손으로 본다.
 * 같은 실행 안에서 이어 간 넘기기({@code PLUGIN_SUCCEEDED}, {@code SUPERSEDED}, {@code RELOGGED})와 필요 없다고 보고한 연결({@code NOT_NEEDED})은 넘길 글이 아니다.
 *
 * <p>끝난 시각은 줄 종류마다 이 칸이다. 넘기기는 {@code handoff_closed_at}, 실행한 승인은 {@code executed_at}, 확인한 {@code UNKNOWN} 은
 * {@code acknowledged_at}, 거절과 만료는 {@code decided_at}, 이어 갈 수 있게 된 {@code WAITING} 은 비서 단계면 다시 멈출 때마다 바뀌는
 * {@code executed_at}, 그 밖은 {@code handoff_closed_at} 이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorSubtaskWaits implements SubtaskWaits {

    /** 로그인됐는지 확인하지 못한 채 사람이 이어서 하기를 고른 뒤 하위 작업에 주는 글이다. */
    static final String LOGIN_UNCONFIRMED = "로그인됐는지 확인하지 못했어요. 지금 화면을 먼저 확인하고 멈춘 단계부터 이어서 해 주세요. 로그인이 안 돼 있으면 로그인을 다시 요청해 주세요.";

    /** 사이트가 막은 로그인 카드를 사람이 마쳤다고 닫았지만 서버가 로그인을 확인하지 못한 뒤 하위 작업에 주는 글이다. */
    static final String LOGIN_BLOCKED = "앞서 사이트가 로그인을 막았고 로그인됐는지 확인하지 못했어요. 지금 화면을 먼저 확인해 주세요. 로그인돼 있으면 멈춘 단계부터 이어서 해 주세요. "
        + "로그인이 안 돼 있으면 같은 사이트에 다시 로그인하거나 로그인을 요청하지 말고, 멈춘 까닭을 결과로 알려 주세요.";

    static final String APPROVAL_RESUME = "멈춘 승인한 작업을 이어 간다. approval_resume 도구를 한 번 부른다.";
    static final String UNAVAILABLE = "사용자에게 넘긴 화면이 닫혔거나, 연결이 끊겼거나, 연결한 서비스를 쓸 준비를 마치지 못해 그 단계를 마치지 못했다. 그 단계는 다시 하지 말고 지금까지 한 것으로 마무리한다.";
    /** 함께 기다리던 로그인 카드가 그 카드의 대화를 지워 닫혔을 때의 글이다(docs/features/chat/mobile-default-chat/design.md 의 「대화를 지울 때」). */
    static final String SHARED_LOGIN_DROPPED = "기다리던 로그인 카드가 닫혔고 로그인은 끝나지 않았다. 로그인이 필요하면 다시 요청하고 멈춘 단계부터 이어 간다.";
    static final String REJECTED = "사용자가 그 동작을 거절했다. 같은 동작을 다시 시도하지 말고 지금까지 한 것으로 마무리한다.";
    static final String EXPIRED = "사용자가 답하지 않아 그 동작의 승인이 만료됐다. 같은 동작을 다시 시도하지 말고 지금까지 한 것으로 마무리한다.";
    static final String EXECUTED = "사용자가 승인한 동작이 끝났다.";
    /**
     * 실패하거나 결과를 모르는 승인 결과 뒤에 붙인다. 사람 확인 없이 같은 동작을 다시 시도하지 않게 하고(돈과 권한을 보수적으로 다루는 설계 DECISION6), 다른 방법이나
     * 다시 할지는 질문 카드로 묻게 한다(docs/features/agent/delegated-ask/spec.md 의 DECISION17). 다시 하면 그때도 새 승인 카드를 거친다.
     */
    static final String NO_RETRY = "같은 동작을 새 승인으로 바로 다시 시도하지 않는다. 결과를 모르면 먼저 결과를 확인한다. "
        + "다른 방법이나 다시 할지를 사람이 정해야 하면 ask_user 로 묻는다.";
    private static final String UNKNOWN_SPENDING = "구매나 결제 결과를 모른다.";
    /** 막힌 주문서 준비 넘기기를 「다시 하기」 로 닫았을 때의 글이다(docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」). */
    static final String RETRY = "사용자가 같은 판매처와 같은 값으로 주문서 준비를 처음부터 다시 해 달라고 했다. 열린 탭을 닫고 같은 카드 번호로 approval_resume 을 "
        + "다시 부른다.";
    /** 넘긴 화면 없이 기다리는 것이다. 승인 카드, 상품 고르기 카드, 사이트 고르기 카드가 든다. */
    private static final String CARD_CHOICE = "카드에서 승인하거나 고르기를 기다려요";

    private static final Set<ActionStatus> EXECUTED_STATUSES = Set.of(ActionStatus.SUCCEEDED, ActionStatus.FAILED, ActionStatus.UNKNOWN);

    private final ConnectorHandoffRepository actions;
    private final ConnectorActionResultSource results;
    private final ConnectorHandoffs handoffs;
    private final ConnectorActionService approvals;
    private final ConnectorApprovalResume waitingApprovals;
    private final TransactionTemplate transactions;
    private final AppUserRepository users;
    private final SubtaskOfferWaits offerWaits;
    private final Clock clock;
    /** 결제 묶음이 비서나 서버를 기다리는지 읽는다. 구현이 이 클래스보다 위 하위 기능이라 늦게 꺼낸다(결제 넘기기 설계 DECISION37). */
    private final ObjectProvider<PaymentSubtaskInputs> paymentInputs;
    private final ObjectProvider<ResumedPayments> resumedPayments;


    @Override
    @Transactional(readOnly = true)
    public SubtaskWaitState of(Long subtaskId, Instant since) {
        return read(subtaskId, since).state();
    }


    @Override
    @Transactional(readOnly = true)
    public SubtaskWaitState ofResumedPayment(Long subtaskId, Instant since, Long paymentRootId) {
        return read(subtaskId, since, paymentRootId).state();
    }


    @Override
    @Transactional(readOnly = true)
    public boolean waitedAt(Long subtaskId, Instant at) {
        return actions.findOfSubtask(subtaskId).stream().anyMatch(action -> openAt(action, at) || offerWaits.sheetDecidedAfter(action, at))
            || offerWaits.waitedAt(subtaskId, at);
    }


    /**
     * 그 시각에 열려 있던 넘기기나 끝나지 않은 승인이 그 뒤에 끝났는가. 넘긴 시각은 연결하기를 눌러 로그인 카드로 바뀌거나 같은 연결을 다시 부탁하면 새로 적히므로, 도구 호출이 바로 낸
     * 카드는 만든 시각으로 본다. 승인 줄에는 넘기기가 나중에 붙을 수 있어 넘긴 시각으로 본다.
     */
    private static boolean openAt(ConnectorAction action, Instant at) {
        var handoff = action.handoff();
        if (handoff != null && later(handoff.closedAt(), at)) {
            Instant shown = action.status() == null ? action.createdAt() : handoff.at();
            if (shown != null && !shown.isAfter(at)) {
                return true;
            }
        }
        return !action.createdAt().isAfter(at)
            && Stream.of(action.decidedAt(), action.executedAt(), action.acknowledgedAt()).anyMatch(ended -> later(ended, at));
    }


    private static boolean later(Instant ended, Instant at) {
        return ended != null && ended.isAfter(at);
    }


    @Override
    @Transactional(readOnly = true)
    public List<String> waitingOn(Long subtaskId) {
        SubtaskWaitRead read = read(subtaskId, clock.instant());
        List<String> waiting = new ArrayList<>(actions.findOfSubtask(subtaskId).stream()
            .filter(action -> read.openCards().contains(action.publicId()) && openHandoff(action))
            .map(handoffs::waitingText)
            .toList());
        if (waiting.isEmpty() && read.state().human()) {
            waiting.add(CARD_CHOICE);
        }
        return List.copyOf(waiting);
    }


    @Override
    @Transactional
    public String resumeInput(Long subtaskId, Instant since) {
        SubtaskWaitRead read = read(subtaskId, since);
        if (!read.delivered().isEmpty()) {
            results.markDelivered(read.delivered(), clock.instant());
        }
        return String.join("\n\n", Stream.of(read.state().inputs().stream(), endedPayment(subtaskId, since).stream())
            .flatMap(part -> part).toList());
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> noRetryReason(Long subtaskId, Instant since) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        Optional<String> reason = payments == null ? Optional.empty() : payments.noRetryReason(subtaskId, since);
        return reason.or(() -> actionNoRetryReason(subtaskId, since));
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> failureResultReason(Long subtaskId, Instant since) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        Optional<String> reason = payments == null ? Optional.empty() : payments.failureReason(subtaskId, since);
        return reason.or(() -> actionNoRetryReason(subtaskId, since));
    }


    @Override
    @Transactional(readOnly = true)
    public boolean handedPayment(Long subtaskId) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        return payments != null && payments.handedSheet(subtaskId);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> endedPayment(Long subtaskId, Instant since) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        return payments == null ? Optional.empty() : payments.endedPayment(subtaskId, since);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> paymentFacts(Long subtaskId, Instant since) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        return payments == null ? Optional.empty() : payments.paymentFacts(subtaskId, since);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<String> unconfirmedPayment(Long subtaskId, Instant since) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        Stream<String> tracked = payments == null ? Stream.empty() : payments.unconfirmedPayment(subtaskId, since).stream();
        // 결제 묶음에 든 승인은 묶음의 상태가 결과를 갖는다
        Stream<String> others = actions.findOfSubtask(subtaskId).stream()
            .filter(action -> action.paymentRootId() == null && action.status() == ActionStatus.UNKNOWN && spends(action) && after(action.executedAt(), since))
            .map(action -> UNKNOWN_SPENDING + " " + NO_RETRY).distinct();
        return Stream.concat(tracked, others).reduce((left, right) -> left + "\n" + right);
    }


    private static boolean spends(ConnectorAction action) {
        return action.risk() == ToolRisk.FINANCIAL || action.risk() == ToolRisk.PURCHASE;
    }


    private Optional<String> actionNoRetryReason(Long subtaskId, Instant since) {
        for (ConnectorAction action : actions.findOfSubtask(subtaskId)) {
            if (action.status() == ActionStatus.EXPIRED && after(action.decidedAt(), since)) {
                return Optional.of(EXPIRED);
            }
            if (action.status() == ActionStatus.REJECTED && after(action.decidedAt(), since)
                && !ConnectorActionService.TASK_STOPPED.equals(action.errorCode())) {
                return Optional.of(REJECTED);
            }
            if (spends(action)
                && action.status() != null && EXECUTED_STATUSES.contains(action.status()) && after(action.executedAt(), since)) {
                String outcome = switch (action.status()) {
                    case SUCCEEDED -> "구매나 결제를 실행했다.";
                    case FAILED -> "구매나 결제가 실패했다.";
                    default -> UNKNOWN_SPENDING;
                };
                return Optional.of(outcome + " " + NO_RETRY);
            }
        }
        return offerWaits.declined(subtaskId, since) ? Optional.of(REJECTED) : Optional.empty();
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockForStop(Long userId, Collection<Long> subtaskIds) {
        users.findByIdForUpdate(userId);
        // 공개 번호만 읽고 잠그는 조회가 줄을 처음 읽게 한다. 엔티티를 먼저 읽으면 잠근 뒤에도 그 옛 상태를 본다
        List<UUID> approvalIds = subtaskIds.stream()
            .flatMap(subtaskId -> actions.findApprovalIdsOfSubtask(userId, subtaskId).stream())
            .toList();
        return approvals.refusePendingOfTask(userId, approvalIds, true, clock.instant()) < 0;
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockUser(Long userId) {
        users.findByIdForUpdate(userId);
    }


    @Override
    @Transactional(readOnly = true)
    public SentPayment sentPayment(Collection<Long> subtaskIds) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        return payments == null ? SentPayment.NONE
            : subtaskIds.stream().map(payments::sentPayment).max(Comparator.naturalOrder()).orElse(SentPayment.NONE);
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean settleResumedPayment(Long userId, Long subtaskId, String errorCode) {
        ResumedPayments payments = resumedPayments.getIfAvailable();
        if (payments == null) {
            return false;
        }
        // 할 일로 돌리면 열린 화면을 마쳐도 이어 가지 않고, 그 화면을 기다리는 동안에는 "지금 하기" 도 보이지 않는다
        return read(subtaskId, clock.instant()).state().human() ? payments.resuming(subtaskId) : payments.returnToTodo(userId, subtaskId, errorCode);
    }


    @Override
    @Transactional
    public void dropUnneededConnections(Long userId, Long subtaskId) {
        openConnections(userId, subtaskId).forEach(handoffs::closeUnneededConnection);
    }


    @Override
    @Transactional
    public boolean dropUnneededConnectionsOf(Long userId, Long executionId) {
        List<ConnectorAction> closed = actions.findOpenConnectionsOf(userId, executionId).stream()
            .filter(handoffs::closeUnneededConnection)
            .toList();
        return !closed.isEmpty();
    }


    /** 승인 줄에 적힌 넘기기는 사용자가 허락한 동작을 기다리므로 빼고, 도구 호출이 바로 낸 연결 카드만 준다. */
    private Stream<ConnectorAction> openConnections(Long userId, Long subtaskId) {
        return actions.findOwnedBySubtask(userId, subtaskId).stream()
            .filter(action -> openHandoff(action) && action.status() == null && action.handoff().need() == HandoffNeed.CONNECTION);
    }


    @Override
    public void close(Long userId, Long subtaskId) {
        List<ConnectorAction> rows = actions.findOwnedBySubtask(userId, subtaskId);
        // 그만두기는 이어 가는 실행이 없어 남긴 탭을 놓을 쪽이 없다. 닫으면서 함께 놓는다(DelegatedTaskStop 과 같다)
        rows.stream().filter(ConnectorSubtaskWaits::openHandoff)
            .forEach(action -> transactions.executeWithoutResult(status -> handoffs.abandon(action, true, HandoffOutcome.STOPPED)));
        // 그만둔 일은 준비가 끝나도 이어 가지 않고 준비 실패도 알리지 않는다
        rows.stream().filter(ConnectorSubtaskWaits::awaitingReady).forEach(action -> handoffs.endWaiting(action, HandoffOutcome.STOPPED));
        List<UUID> pending = rows.stream().filter(action -> action.status() == ActionStatus.PENDING).map(ConnectorAction::publicId).toList();
        if (!pending.isEmpty()) {
            transactions.executeWithoutResult(status -> approvals.refusePendingOfTask(userId, pending, false, clock.instant()));
        }
        try {
            offerWaits.close(userId, subtaskId);
        } catch (RuntimeException ex) {
            // 끝내지 못한 카드는 30분 수명이 끝낸다. 그만둔 줄의 카드로 하는 구매 승인은 하위 작업 상태로 따로 거절한다(ProductOffers.decidePurchase)
            log.warn("그만둔 하위 작업의 상품 고르기 카드를 끝내지 못했다 subtaskId={}", subtaskId, ex);
        }
        rows.stream().filter(action -> action.status() == ActionStatus.WAITING).forEach(action -> {
            try {
                waitingApprovals.endWaiting(userId, action.publicId());
            } catch (RuntimeException ex) {
                // 끝내지 못한 기다림은 수명이 끝낸다. 그만둔 하위 작업이라 approval_resume 으로 이어 갈 실행도 없다
                log.warn("그만둔 하위 작업의 사람 기다림을 끝내지 못했다 actionId={}", action.publicId(), ex);
            }
        });
    }


    SubtaskWaitRead read(Long subtaskId, Instant since) {
        return read(subtaskId, since, null);
    }


    private SubtaskWaitRead read(Long subtaskId, Instant since, Long resumingPayment) {
        boolean human = false;
        boolean executing = false;
        List<String> inputs = new ArrayList<>();
        List<String> delivered = new ArrayList<>();
        List<UUID> openCards = new ArrayList<>();
        List<UUID> approvalsToShow = new ArrayList<>();
        // 결제 묶음이 비서나 서버를 기다리면 그 묶음의 넘기기는 사람 손이 아니다. 서버가 판단 중이면 실행 중으로, 비서 몫이면 이어 갈 글로 본다
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        Optional<PaymentSubtaskInputs.State> payment = payments == null ? Optional.empty() : payments.of(subtaskId, resumingPayment);
        Set<Long> paymentRoots = payment.map(PaymentSubtaskInputs.State::roots).orElse(Set.of());
        if (payment.isPresent() && payment.get().busy()) {
            executing = true;
        }
        boolean repeated = payment.filter(state -> state.input() != null && state.delivered()).isPresent();
        if (!repeated) {
            payment.map(PaymentSubtaskInputs.State::input).ifPresent(inputs::add);
        }
        for (ConnectorAction action : actions.findOfSubtask(subtaskId)) {
            if (action.paymentRootId() != null && paymentRoots.contains(action.paymentRootId())) {
                continue;
            }
            ActionStatus status = action.status();
            if (status == null && ControlPlaneActions.CONNECTOR_ID.equals(action.connectorId()) && "site_change".equals(action.toolName())) {
                if (!actions.inCurrentAttempt(subtaskId, action.originExecutionId())) {
                    continue;
                }
                // 선택을 접수한 뒤 새 로그인 카드가 저장될 때까지도 기존 작업을 끝내지 않는다.
                if (action.decidedAt() == null && action.expiresAt().isAfter(clock.instant())) {
                    human = true;
                    openCards.add(action.publicId());
                } else if ("PENDING".equals(action.loginDispatch()) || "CLAIMED".equals(action.loginDispatch())) {
                    executing = true;
                } else if (after(action.decidedAt() == null ? action.expiresAt() : action.decidedAt(), since)) {
                    inputs.add("DONE".equals(action.loginDispatch()) ? "사이트 변경 요청을 처리했다. 로그인 결과를 확인해 이어 간다."
                        : "사이트 변경 요청이 끝났고 로그인을 시작하지 않았다. 자동으로 다시 요청하지 않는다.");
                }
                continue;
            }
            boolean pending = status == ActionStatus.PENDING && (action.expiresAt() == null || action.expiresAt().isAfter(clock.instant()));
            if (pending || status == ActionStatus.WAITING || status == ActionStatus.EXECUTING
                || status == ActionStatus.UNKNOWN && action.acknowledgedAt() == null) {
                approvalsToShow.add(action.publicId());
            }
            // 수명이 끝나 실패한 승인의 넘기기는 열린 채 남아도 더 이어 갈 수 없다. 사람 손으로 보지 않고 실패 결과로 마무리하게 한다
            if (openHandoff(action) && status != ActionStatus.FAILED && status != ActionStatus.EXECUTING) {
                openCards.add(action.publicId());
                human = true;
                continue;
            }
            if (status == null && awaitingReady(action) && !action.publicId().equals(actions.waitingLogin(subtaskId))) {
                // 사람은 연결을 마쳤고 서버가 플러그인을 쓸 준비를 기다린다. 다른 실행의 카드에서 로그인만 함께 기다리던 줄은 로그인이 끝났으므로 이어 간다
                executing = true;
                continue;
            }
            if (status == null) {
                handoffInput(action, subtaskId, since).ifPresent(inputs::add);
                continue;
            }
            switch (status) {
                case PENDING -> human |= pending;
                case EXECUTING -> executing = true;
                case WAITING -> {
                    // 기준 실행 뒤에 이어 갈 수 있게 된 기다림만 넘긴다. 앞 실행이 이어 가지 못하고 같은 기다림이 남았으면(사람이 브라우저를 쥐고 있는 등)
                    // 다시 넘기면 실행마다 되풀이하므로, 수명이 끝내거나 사람이 다시 닫을 때까지 멈춘다.
                    if (action.handoff() != null && action.handoff().need() == HandoffNeed.PAYMENT_AUTH) {
                        // 인증 화면은 닫혔고 서버가 같은 주문 결과를 읽고 있다.
                        executing = true;
                    } else if (after(waitingReadyAt(action), since)) {
                        inputs.add(waitingInput(action));
                    } else {
                        human = true;
                    }
                }
                case UNKNOWN -> {
                    if (action.acknowledgedAt() == null) {
                        human = true;
                    } else if (after(action.acknowledgedAt(), since)) {
                        inputs.add(executedInput(action));
                        delivered.add(action.publicId().toString());
                    }
                }
                case SUCCEEDED, FAILED -> {
                    if (after(action.executedAt(), since)) {
                        inputs.add(executedInput(action));
                        delivered.add(action.publicId().toString());
                    }
                }
                case REJECTED -> {
                    if (!ConnectorActionService.TASK_STOPPED.equals(action.errorCode()) && after(action.decidedAt(), since)) {
                        inputs.add(REJECTED);
                    }
                }
                case EXPIRED -> {
                    if (after(action.decidedAt(), since)) {
                        inputs.add(EXPIRED);
                    }
                }
            }
            if (status != ActionStatus.WAITING) {
                // 승인 결과와 따로, 그 줄의 넘기기(결제 등)를 사람이 마쳤다는 것도 넘긴다. WAITING 은 닫힌 넘기기가 이어 갈 수 있다는 뜻이라 위에서 본다
                handoffInput(action, subtaskId, since).ifPresent(inputs::add);
            }
        }
        // 하위 작업이 띄운 상품 고르기 카드와 구매 승인 카드도 기다림이다(docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」)
        OfferWaitState offers = offerWaits.of(subtaskId, since);
        inputs.addAll(offers.inputs());
        boolean timedOut = offers.timedOut() && payment.filter(PaymentSubtaskInputs.State::resumed).isEmpty();
        var state = new SubtaskWaitState(human || offers.human(), executing, inputs, timedOut, offers.picked(), offers.purchaseChosenAt(), repeated ? payment.get().input() : null);
        return new SubtaskWaitRead(state, delivered, openCards, approvalsToShow);
    }


    private static boolean openHandoff(ConnectorAction action) {
        return action.handoff() != null && action.handoff().need() != null && action.handoff().closedAt() == null;
    }


    private static boolean awaitingReady(ConnectorAction action) {
        return action.handoff() != null && action.handoff().outcome() == HandoffOutcome.AWAITING_READY;
    }


    /** 다시 하기 글이다. 손자 실행이 띄운 카드면 다시 실행되는 하위 작업 에이전트는 그 카드를 준비할 수 없으므로 카드를 띄운 담당에게 맡기게 한다. */
    private static String retryInput(PreparationHandoff found) {
        String own = RETRY + " 카드 번호: " + found.offerId();
        return found.cardAgent() == null ? own
            : found.cardAgent() + " 에게 agent_delegate 로 맡긴다. task 에 카드 번호와 이 지시를 넣는다: " + own;
    }


    private Optional<String> confirmedPayment(ConnectorAction action) {
        PaymentSubtaskInputs payments = paymentInputs.getIfAvailable();
        return payments == null || action.paymentRootId() == null ? Optional.empty() : payments.confirmedInput(action.paymentRootId());
    }


    /** 판정 줄의 넘기기가 기준 실행 뒤에 사람이나 Control Plane 손으로 닫혔으면 넘길 글이다. */
    private Optional<String> handoffInput(ConnectorAction action, Long subtaskId, Instant since) {
        var handoff = action.handoff();
        if (handoff == null || handoff.need() == null || !after(handoff.closedAt(), since)) {
            return Optional.empty();
        }
        if (handoff.outcome() == HandoffOutcome.RETRY) {
            // 막힌 주문서 준비의 「다시 하기」 다. 준비를 다시 시작하면 카드가 넘기기를 잊으므로 카드 번호를 찾지 못하면 번호 없이 준다
            return Optional.of(offerWaits.offerOfHandoff(subtaskId, action.id()).map(ConnectorSubtaskWaits::retryInput).orElse(RETRY));
        }
        if (HandoffOutcome.finished(handoff.outcome()) && handoff.need() == HandoffNeed.LOGIN
            && LoginCardDispatch.BLOCKED.equals(action.loginDispatch())) {
            return Optional.of(LOGIN_BLOCKED);
        }
        if (handoff.outcome() == HandoffOutcome.DONE_UNCONFIRMED) {
            return Optional.of(LOGIN_UNCONFIRMED);
        }
        if (handoff.outcome() == HandoffOutcome.DONE) {
            // 결제를 이미 확인한 넘기기에 "단추를 눌렀어요" 만 주면 맡은 에이전트가 내역을 다시 의심해 새 결제인지 되묻는다
            return confirmedPayment(action).or(() -> Optional.of(handoff.need().doneText(action.handedOutsidePayment())));
        }
        if (handoff.outcome() == HandoffOutcome.AWAITING_READY) {
            return Optional.of(handoff.need().doneText(action.handedOutsidePayment()));
        }
        if (handoff.outcome() == HandoffOutcome.LOGIN_EXPIRED) {
            if (!reopened(action, subtaskId)) {
                return Optional.empty();
            }
            return Optional.of(offerWaits.choiceReleased(subtaskId, handoff.at()) ? LoginReopens.CHOOSE_AGAIN
                : LoginReopens.instruction(action));
        }
        if (handoff.outcome() == HandoffOutcome.STOPPED && actions.droppedWithOtherConversation(action.id(), subtaskId)) {
            return Optional.of(SHARED_LOGIN_DROPPED);
        }
        return handoff.outcome() == HandoffOutcome.UNAVAILABLE ? Optional.of(UNAVAILABLE) : Optional.empty();
    }


    /**
     * 이 줄이 만료된 그 카드의 "다시 열기" 로 다시 줄 섰는가. 카드가 닫힌 뒤 다시 줄 선 줄에서만 본다. 비서의 카드를 함께 기다리던 줄은 비서가 이어 가기 전에
     * 시작하거나, 비서가 이어 가지 못해 카드가 {@code REOPENABLE} 로 돌아간 뒤에 시작할 수 있다. 그 줄은 만료로 끝났다가 다시 열기로만 되살아나므로, 기다리던
     * 카드 번호가 남아 있으면 카드의 지금 값과 관계없이 다시 연 것이다.
     */
    private boolean reopened(ConnectorAction card, Long subtaskId) {
        String dispatch = card.loginDispatch();
        if (dispatch == null) {
            return false;
        }
        Instant resumedAt = actions.subtaskResumedAt(subtaskId);
        if (resumedAt == null || resumedAt.isBefore(card.handoff().closedAt())) {
            return false;
        }
        return switch (dispatch) {
            case LoginCardDispatch.REOPENING, LoginCardDispatch.REOPENED -> true;
            case LoginCardDispatch.REOPENABLE -> card.publicId().equals(actions.waitingLogin(subtaskId));
            default -> false;
        };
    }


    /**
     * 넘기기가 닫혀 이어 갈 수 있게 된 {@code WAITING} 승인의 그 시각이다. 비서를 기다리는 단계는 멈춘 시각, 그 밖은 넘기기를 닫은 시각이다. 이어 갈 수 없으면
     * null 이다.
     */
    private static Instant waitingReadyAt(ConnectorAction action) {
        if (agentStep(action)) {
            return action.executedAt();
        }
        return action.handoff() == null ? null : action.handoff().closedAt();
    }


    /** 실행한 승인의 결과를 자동 turn 과 같은 글로 준다. 실패와 모르는 결과에는 다시 시도하지 말라는 글을 붙인다. */
    private String executedInput(ConnectorAction action) {
        String rendered = rendered(action).orElse(EXECUTED);
        return action.status() == ActionStatus.SUCCEEDED ? rendered : rendered + "\n" + NO_RETRY;
    }


    /** 이어 갈 수 있게 된 사람 기다림의 글이다. 비서 단계는 자동 turn 이 주던 탭 안내를 함께 준다. */
    private String waitingInput(ConnectorAction action) {
        if (agentStep(action)) {
            return rendered(action).map(text -> text + "\n" + APPROVAL_RESUME).orElse(APPROVAL_RESUME);
        }
        return APPROVAL_RESUME;
    }


    private Optional<String> rendered(ConnectorAction action) {
        if (!EXECUTED_STATUSES.contains(action.status()) && action.status() != ActionStatus.WAITING) {
            return Optional.empty();
        }
        List<AutoTurnResult> found = results.resultsFor(action.conversationId(), action.userId(), List.of(action.publicId().toString()));
        return found.isEmpty() || found.getFirst().input() == null ? Optional.empty() : Optional.of(found.getFirst().input());
    }


    private static boolean agentStep(ConnectorAction action) {
        return action.waiting() != null && ActionWaiting.AGENT.equals(action.waiting().step());
    }


    /** 기준 실행이 시작한 뒤의 시각인가. 기준이 없으면 끝난 것은 모두 넘긴다. */
    private static boolean after(Instant at, Instant since) {
        return at != null && (since == null || !at.isBefore(since));
    }
}
