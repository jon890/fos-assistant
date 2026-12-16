package com.bifos.assistant.connector.payment.application;

import static com.bifos.assistant.connector.connection.application.ConnectorManifests.RETIRING;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorConversationGrantRepository;
import com.bifos.assistant.connector.action.infra.ConnectorToolGrantRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.offer.application.CheckoutDrafts;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.application.port.RetiringOrderChecker;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 이전 구매의 권한을 닫고 결과만 남긴다. profile과 연결 행은 운영에서 확인하고 해제할 때까지 유지한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PurchaseRetirement {
    private static final int MAX_DEFERRED_ATTEMPTS = 6;
    private static final String ASK = "이전 쇼핑 요청을 실행하지 않고 닫았어요. 새 대화에서 기본 비서에게 다시 부탁해 주세요.";
    private static final String UNKNOWN = "이전 주문의 결제 결과를 확인하지 못했어요. 다시 주문하지 말고 쇼핑몰의 주문 내역과 결제 내역을 확인해 주세요.";
    private static final String PAID = "이전 주문의 결제 완료를 주문 내역에서 확인했어요.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final AppUserRepository users;
    private final AgentRepository agents;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorBindingLookup lookup;
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final ConnectorActionBodies bodies;
    private final ConnectorWorkLogs logs;
    private final ConnectorToolGrantRepository grants;
    private final ConnectorConversationGrantRepository conversationGrants;
    private final ProductOfferRepository offers;
    private final CheckoutDrafts drafts;
    private final DelegatedSubtaskRepository tasks;
    private final SubtaskExecutionRepository executions;
    private final PaymentFlows flows;
    private final RetiringOrderChecker checks;
    private final ConversationRepository conversations;
    private final ConversationNotices notices;
    private final NotificationService notifications;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Map<Long, Integer> deferredOwners = new ConcurrentHashMap<>();
    private final AtomicBoolean sweepRunning = new AtomicBoolean();


    /** 일반 승인 중단 처리와 하위 작업 재개보다 먼저 돈다. 주문 내역을 읽는 동안에는 잠금을 잡지 않는다. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(4)
    public void sweep() {
        if (!sweepRunning.compareAndSet(false, true)) {
            return;
        }
        try {
            Set<Long> owners = new HashSet<>(actions.findGrantOwners(RETIRING));
            connections.findByConnectorId(RETIRING).forEach(row -> owners.add(row.userId()));
            var unfinished = actions.findUnfinishedForRetirement(RETIRING);
            unfinished.forEach(row -> owners.add(row.userId()));
            var cards = offers.findByConnectorIdAndStatusInAndActionIdIsNull(RETIRING,
                List.of(OfferStatus.OPEN, OfferStatus.EXPIRED, OfferStatus.CHOSEN));
            cards.forEach(row -> owners.add(row.userId()));
            var attachments = actions.findByConnectorIdAndToolNameAndStatus(ControlPlaneActions.CONNECTOR_ID,
                ControlPlaneActions.CONNECTOR_ATTACH, ActionStatus.PENDING).stream().filter(PurchaseRetirement::attaches).toList();
            attachments.forEach(row -> owners.add(row.userId()));
            for (Long owner : owners) {
                try {
                    if (retire(owner, unfinished, attachments, cards)) {
                        deferredOwners.remove(owner);
                    } else {
                        deferredOwners.merge(owner, 1, Integer::sum);
                    }
                } catch (RuntimeException ex) {
                    log.warn("이전 쇼핑 요청을 정리하지 못했다 userId={} kind={}", owner, ex.getClass().getSimpleName());
                }
            }
        } finally {
            sweepRunning.set(false);
        }
    }


    /** 사람 차지가 끝난 뒤 브라우저 조회를 다시 시도한다. */
    @Scheduled(fixedDelayString = "${assistant.purchase-retirement.retry-delay:5m}",
        initialDelayString = "${assistant.purchase-retirement.retry-delay:5m}")
    public void retryDeferred() {
        if (!deferredOwners.isEmpty()) {
            sweep();
        }
    }


    private boolean retire(Long owner, List<ConnectorAction> unfinished, List<ConnectorAction> attachments, List<ProductOffer> cards) {
        var rows = unfinished.stream().filter(row -> owner.equals(row.userId())).toList();
        Set<Long> paid = new HashSet<>();
        for (var row : rows) {
            if (needsCheck(row)) {
                var result = checks.check(row);
                if (result == RetiringOrderChecker.Result.DEFERRED) {
                    int attempt = deferredOwners.getOrDefault(owner, 0) + 1;
                    if (attempt < MAX_DEFERRED_ATTEMPTS) {
                        log.info("사람 차지가 끝날 때까지 이전 주문 종료를 미룬다 userId={} attempt={}", owner, attempt);
                        return false;
                    }
                    log.warn("브라우저 차례를 얻지 못해 이전 주문 결과를 모름으로 닫는다 userId={} attempts={}", owner, attempt);
                }
                if (result == RetiringOrderChecker.Result.CONFIRMED) {
                    paid.add(row.id());
                }
            }
        }
        transactions.executeWithoutResult(status -> {
            users.findByIdForUpdate(owner).orElseThrow();
            Instant now = clock.instant();
            Map<Long, String> messages = new HashMap<>();
            Set<Long> affected = new HashSet<>();
            for (var row : rows) {
                actions.findByIdForUpdate(row.id()).filter(a -> owner.equals(a.userId()) && RETIRING.equals(a.connectorId()))
                    .ifPresent(a -> finish(a, paid.contains(a.id()) && sameAttempt(row, a), now, messages, affected));
            }
            attachments.stream().filter(row -> owner.equals(row.userId())).forEach(row -> actions.findByIdForUpdate(row.id())
                .filter(a -> owner.equals(a.userId()) && a.status() == ActionStatus.PENDING && attaches(a)).ifPresent(a -> {
                    a.refuse(ConnectorAction.TASK_STOPPED, now);
                    a.markDelivered(now);
                    notifications.resolve(owner, NotificationKind.APPROVAL_REQUESTED, a.publicId());
                    messages.putIfAbsent(a.conversationId(), ASK);
                }));
            for (var row : cards) {
                if (!owner.equals(row.userId())) {
                    continue;
                }
                conversations.findByIdForMessageWrite(row.conversationId());
                offers.findByPublicIdAndUserIdForUpdate(row.publicId(), owner)
                    .filter(card -> RETIRING.equals(card.connectorId()) && card.actionId() == null).ifPresent(card -> {
                        drafts.endForStop(card, false);
                        if (card.closeForStop()) {
                            messages.putIfAbsent(card.conversationId(), ASK);
                            affected.add(executions.findSubtaskId(card.originExecutionId()));
                        }
                    });
            }
            disable(owner, affected, messages, now);
            grants.revokeAllOfConnector(owner, RETIRING, now);
            conversationGrants.revokeAllOfConnector(owner, RETIRING, now);
            messages.forEach((conversation, text) -> {
                if (conversation != null) {
                    notices.save(conversation, text);
                }
            });
        });
        return true;
    }


    private static boolean attaches(ConnectorAction action) {
        return ControlPlaneActions.CONNECTOR_ATTACH.equals(action.toolName()) && ControlPlaneActions.owns(action)
            && action.executableArgs().map(raw -> RETIRING.equals(JSON.readTree(raw).path("connector_id").asString(""))).orElse(false);
    }


    private static boolean sameAttempt(ConnectorAction before, ConnectorAction after) {
        return before.status() == after.status() && Objects.equals(before.decidedAt(), after.decidedAt())
            && Objects.equals(before.executedAt(), after.executedAt())
            && Objects.equals(before.paymentFlow(), after.paymentFlow());
    }


    private static boolean needsCheck(ConnectorAction row) {
        var handoff = row.handoff();
        return row.status() == ActionStatus.EXECUTING || row.status() == ActionStatus.UNKNOWN
            || row.status() == ActionStatus.WAITING && (row.waiting() != null && "payment_auth".equals(row.waiting().step())
                || row.handoff() != null && row.handoff().need() == HandoffNeed.PAYMENT_AUTH)
            || row.paymentWaitSince() != null || row.paymentClockFrom() != null
            || handoff != null && handoff.closedAt() == null && (handoff.need() == HandoffNeed.PAYMENT
                || handoff.need() == HandoffNeed.PAYMENT_AUTH || handoff.need() == HandoffNeed.TAB_CHECK);
    }


    private void finish(ConnectorAction row, boolean paid, Instant now, Map<Long, String> messages, Set<Long> affected) {
        var content = contents.findByActionIdForUpdate(row.id()).orElse(null);
        if (content != null && content.ticketId() != null && content.consumedAt() == null) {
            content.releaseTicket();
        }
        boolean checking = needsCheck(row) && !(row.status() == ActionStatus.EXECUTING && content != null && content.consumedAt() == null);
        var handoff = row.handoff();
        boolean open = handoff != null && handoff.need() != null && handoff.closedAt() == null;
        if (!checking && !open && row.status() != ActionStatus.WAITING && row.status() != ActionStatus.PENDING && row.status() != ActionStatus.EXECUTING) {
            return;
        }
        boolean pending = row.status() == ActionStatus.PENDING;
        boolean alreadyUnknown = row.status() == ActionStatus.UNKNOWN;
        if (pending) {
            row.refuse(ConnectorAction.TASK_STOPPED, now);
        } else if (alreadyUnknown && paid) {
            bodies.confirmUnknownPaid(row, now);
        } else if (row.status() == ActionStatus.EXECUTING || row.status() == ActionStatus.WAITING) {
            if (!checking) {
                bodies.fail(row, "resume_ended", null, now);
            } else {
                if (row.status() == ActionStatus.WAITING) {
                    row.resume(now);
                }
                if (paid) {
                    bodies.succeed(row, "{\"status\":\"PURCHASE_CONFIRMED\"}", now);
                } else {
                    bodies.unknown(row, UNKNOWN, now);
                }
            }
        }
        if (open) {
            handoff.close(now, paid ? HandoffOutcome.DONE : HandoffOutcome.UNAVAILABLE);
        }
        if (row.paymentRootId() != null && row.id().equals(row.paymentRootId())) {
            flows.lock(row.id()).filter(root -> !root.flow().phase().ended())
                .ifPresent(root -> flows.seal(row, root.flow().withPhase(paid ? PaymentPhase.DONE : PaymentPhase.UNKNOWN), now));
            row.stopPaymentTimers();
        }
        if (row.resultDeliveredAt() == null && row.status() != null) {
            row.markDelivered(now);
        }
        if (checking) {
            if (alreadyUnknown && !paid) {
                messages.merge(row.conversationId(), UNKNOWN, (previous, next) -> UNKNOWN);
            } else {
                messages.merge(row.conversationId(), paid ? PAID : UNKNOWN, (previous, next) -> previous.equals(UNKNOWN) ? UNKNOWN : next);
            }
        } else {
            messages.putIfAbsent(row.conversationId(), ASK);
        }
        affected.add(executions.findSubtaskId(row.originExecutionId()));
        logs.settleApproved(row);
        // 알림 일괄 갱신은 영속성 컨텍스트를 비우므로 승인과 넘기기 변경을 모두 마친 뒤에 한다.
        if (pending) {
            notifications.resolve(row.userId(), NotificationKind.APPROVAL_REQUESTED, row.publicId());
        }
        if (open) {
            notifications.resolve(row.userId(), NotificationKind.HANDOFF_REQUESTED, row.publicId());
        }
    }


    private void disable(Long owner, Set<Long> affected, Map<Long, String> messages, Instant now) {
        Set<Long> specialists = new HashSet<>();
        connections.findByUserIdAndConnectorId(owner, RETIRING).ifPresent(connection -> {
            for (var binding : bindings.findByConnectionId(connection.id())) {
                Long id = binding.agent().id();
                var agent = agents.findByIdForUpdate(id).orElseThrow();
                if (lookup.dedicatedTo(owner, id, RETIRING)) {
                    agent.changeAccess(false, agent.visibility(), owner);
                    specialists.add(id);
                }
                if (binding.desiredEnabled() || binding.installAttemptId() != null || binding.restartRequired()
                    || binding.applyDueAt() != null || binding.cyclePhase() != null || binding.applyFailedAt() != null) {
                    binding.retire(now);
                }
            }
            if (connection.status() == ConnectionStatus.READY) {
                connection.pending(now);
            }
        });
        for (var task : tasks.findByUserIdAndWorkFinishedAtIsNull(owner)) {
            if (!specialists.contains(task.agentId()) && !affected.contains(task.id())) {
                continue;
            }
            int changed = task.status() == SubtaskStatus.PLANNED ? tasks.foldPlan(task.workId(), now) : tasks.stopOpen(task.id(), false, now);
            if (changed > 0) {
                messages.putIfAbsent(task.conversationId(), ASK);
            }
        }
    }
}
