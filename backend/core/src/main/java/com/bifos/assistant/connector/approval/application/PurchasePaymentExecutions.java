package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.approval.application.port.PurchaseSubmissionTurn;
import com.bifos.assistant.connector.approval.domain.AnotherPurchaseSubmitting;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.secret.application.LastPurchaseCard;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionCurrent;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionTicket;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialConflicts;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialGate;
import com.bifos.assistant.connector.financial.application.FinalPurchaseGate;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 승인 API 에서만 결제 실행을 만들고, 커밋 뒤 기존 claim 경로로 한 번 실행한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurchasePaymentExecutions {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 한 번도 열지 않은 인증 넘기기를 할 일로 내린 승인 줄의 글이다. 카드사 앱 인증처럼 화면 밖에서 끝났을 수 있어 결과를 단정하지 않는다(스펙 DECISION29). */
    static final String DEFERRED_TEXT = "결제 결과를 확인하지 않고 할 일로 옮겼어요.";
    private static final String SUMMARY = "{\"kind\":\"PAYMENT\",\"operation\":\"CREATE\"}";
    /** 결제 넘기기의 알림 본문이다. 플러그인 이름 대신 할 일을 말한다. 결제 경로라 보고 있는 대화여도 알린다. */
    private static final HandoffNotice NOTICE = HandoffNotice.of(
        NoticeBody.sentence("구매를 이어 가려면 열린 화면을 확인해 주세요.", "구매를 이어 가려면 열린 화면을 확인해 줘."));
    private final ConnectorActionRepository actions;
    private final LastPurchaseCard lastCards;
    private final ConnectorActionExecutionRepository contents;
    private final ConnectorActionBodies bodies;
    private final ConnectorFinancialGate financial;
    private final FinalPurchaseGate gate;
    private final ConnectorFinancialConflicts conflicts;
    private final FinancialDigest digest;
    private final TextCipher cipher;
    private final AppUserRepository users;
    private final ConnectorExecutionCurrent current;
    private final ConnectorExecutionTicket tickets;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorClient hermes;
    private final ConnectorActionSignals signals;
    private final NotificationService notifications;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final ConnectorApprovalBrowser browsers;
    private final PurchaseOrderScreens screens;
    private final HandoffOpenings openings;
    /** 결제 묶음 전이다. {@code connector.payment} 가 이 클래스를 쓰므로 늦게 꺼낸다(설계 DECISION37). */
    private final ObjectProvider<PaymentFlowHooks> paymentFlows;
    private final CardBrowserKeys browserKeys;
    private final PurchaseSubmissionTurn submissions;


    /**
     * 사용자와 카드 행을 잠근 승인 트랜잭션에서만 부른다.
     *
     * @throws AnotherPurchaseSubmitting 같은 사용자의 다른 구매가 제출 중이면. 승인은 적히지 않는다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction approved(ConnectorBinding binding, AgentExecution origin, String tool, Long productOfferId, Instant expiresAt,
        PurchasePaymentEvidence approved) {
        financial.requireOpen();
        if (!submissions.free(origin.userId(), null)) {
            throw new AnotherPurchaseSubmitting();
        }
        String raw = JSON.writeValueAsString(approved);
        Instant now = clock.instant();
        var action = action(binding, origin, tool, productOfferId, expiresAt, digest.of("args_json", "{}"), now);
        gate.requireAvailable(action);
        bodies.sealArgs(action, "{}");
        var row = ConnectorExecutionSnapshot.capture(action, binding, "CREATE", "[]", raw, SUMMARY, "{}", cipher, now, digest);
        if (row.contentKeyId() == null || action.argsKeyId() == null) {
            throw new IllegalStateException("purchase approval encryption unavailable");
        }
        conflicts.requireAvailable(row.requestKey(), null);
        conflicts.requireUnsubmitted(row.requestKey(), null);
        contents.save(row);
        action.beginExecution(now);
        signals.publishAfterCommit(List.of(action));
        return action;
    }


    /** 직접 결제나 중단은 사용자에게 보일 결과만 남긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction ended(ConnectorBinding binding, AgentExecution origin, String tool, Long productOfferId, Instant expiresAt, String manualTab) {
        Instant now = clock.instant();
        var action = action(binding, origin, tool, productOfferId, expiresAt, Sha256.hex("{}"), now);
        action.beginExecution(now);
        if (manualTab == null) {
            bodies.fail(action, "purchase_stopped", "주문을 그만뒀어요.", now);
        } else {
            bodies.fail(action, "purchase_manual", "열린 주문서에서 직접 결제해 주세요.", now);
            action.handOff(ActionHandoff.open(HandoffNeed.PAYMENT, manualTab, now));
        }
        signals.publishAfterCommit(List.of(action));
        return action;
    }


    /** 다른 일이 주문서를 쓴 뒤의 승인은 실행 권한 없이 실패 결과만 남긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction screenPassed(ConnectorBinding binding, AgentExecution origin, String tool, Long offerId, Instant expiresAt) {
        Instant now = clock.instant();
        var action = action(binding, origin, tool, offerId, expiresAt, Sha256.hex("{}"), now);
        action.beginExecution(now);
        bodies.fail(action, "screen_passed", "그사이 다른 작업이 브라우저 화면을 썼어요. 주문서를 다시 준비해 주세요.", now);
        signals.publishAfterCommit(List.of(action));
        return action;
    }


    /**
     * 준비가 막히면 실행 권한 없이 사람이 이어 할 화면만 기록한다.
     *
     * @param loginSite 로그인에서 멈췄을 때 그 판매처의 사이트. 로그인이 아니거나 모르면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction preparationHandoff(ConnectorBinding binding, AgentExecution origin, String tool, HandoffNeed need,
        String tab, String explanation, String loginSite) {
        Instant now = clock.instant();
        var action = ConnectorAction.decided(binding.connection(), binding.agent().id(), origin, HermesToolName.of(binding.mcpServer(), tool),
            tool, new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE), true,
            Sha256.hex(UUID.randomUUID().toString()), Sha256.hex("{}"), now);
        action.rememberLoginSite(loginSite);
        openings.open(action, ActionHandoff.open(need, tab, now), NOTICE);
        bodies.noteHandoff(action, explanation);
        return action;
    }


    private ConnectorAction action(ConnectorBinding binding, AgentExecution origin, String tool, Long productOfferId, Instant expiresAt,
        String hash, Instant now) {
        var action = ConnectorAction.decided(binding.connection(), binding.agent().id(), origin,
            HermesToolName.of(binding.mcpServer(), tool), tool, new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null,
                ToolRisk.PURCHASE, ToolApproval.ALWAYS),
            false, Sha256.hex(UUID.randomUUID().toString()), hash, now);
        action.awaitPurchaseApproval(productOfferId, expiresAt);
        return actions.saveAndFlush(action);
    }


    /** 실행 요청의 응답을 잃어도 재전송하지 않는다. claim 소비 기록이 있으면 결제가 제출됐을 수 있다. */
    public boolean execute(Long userId, UUID actionId, PurchasePaymentEvidence approved) {
        CallResult result = send(actionId, approved);
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow(ConnectorActionDetails::notFound);
            var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
            if (action.status() == ActionStatus.EXECUTING) {
                var row = contents.findByActionIdForUpdate(action.id()).orElseThrow(ConnectorActionDetails::notFound);
                Instant now = clock.instant();
                PurchasePaymentOutcome.settle(action, row, approved, result, bodies, now);
                if (action.status() == ActionStatus.SUCCEEDED) {
                    remember(action, row, approved);
                }
                if (row.resubmitEvidence() != null && action.status() == ActionStatus.WAITING) {
                    // 다시 누르기가 다시 본인 확인을 요구받았다. 새 30분을 준다(docs/features/connectors/payment-handoff/design.md 의 「두 번째 인증 넘기기의 수명」)
                    action.awaitHumanAgain(Duration.ofMinutes(30), now);
                }
                if (authHanded(action)) {
                    // 인증 넘기기는 결제 묶음으로 다룬다(docs/features/connectors/payment-handoff/design.md 의 「결제 묶음과 승인값의 보관」)
                    paymentFlows.getObject().authHanded(action, row.consumedAt(), now);
                }
                // 새 승인 카드로 한 결제가 끝났으면 붙은 묶음을 그 결과로 닫는다
                paymentSettled(action);
                if (action.handoff() != null) {
                    openings.announce(action, NOTICE);
                } else {
                    signals.publishAfterCommit(List.of(action));
                }
                return ConnectorCheckoutOutcome.AMOUNT_CHANGED.equals(action.errorCode());
            }
            return false;
        }));
    }


    /** 인증 카드를 닫은 뒤에는 같은 주문의 결과만 읽는다. */
    public void confirm(Long userId, UUID actionId) {
        var held = browsers.assignedHold(userId, actionId);
        if (held.isEmpty()) {
            // 원래 자리를 모르면 다른 화면을 읽지 않고 결과를 확인하지 못했다고 남긴다
            confirm(userId, actionId, false);
            return;
        }
        // 사람이 쥐었으면 바로 읽고, 그 밖에는 그 자리의 차례를 기다린다
        if (held.orElseThrow()) {
            confirm(userId, actionId, true);
            return;
        }
        browsers.inTurn(userId, actionId, () -> {
            confirm(userId, actionId, true);
            return true;
        }, () -> confirm(userId, actionId, false));
    }


    /** 인증 뒤 확인에 쓰는 값이다. 결제 권한을 쓴 시각(없으면 승인한 시각)보다 앞선 주문은 이 결제의 주문이 아니다. */
    private record Paid(PurchasePaymentEvidence evidence, Long originExecutionId, Long productOfferId, Instant consumedAt) {
    }


    private void confirm(Long userId, UUID actionId, boolean read) {
        var tx = new TransactionTemplate(transactionManager);
        var paid = tx.execute(status -> {
            var action = actions.findByPublicId(actionId).filter(row -> authentication(row, userId)).orElse(null);
            return action == null ? null : contents.findById(action.id())
                .flatMap(row -> ConnectorExecutionSnapshot.open(action, row, cipher, digest).payment()
                    .map(evidence -> new Paid(evidence, action.originExecutionId(), action.productOfferId(),
                        row.consumedAt() != null ? row.consumedAt() : action.decidedAt())))
                .orElse(null);
        });
        if (paid == null) {
            return;
        }
        var evidence = paid.evidence();
        // 먼저 돌려받은 탭 화면을 판단 한 번으로 본다. 완료로 읽히지 않을 때만 결제 내역을 한 번 읽는다(설계 「인증 뒤 주문 확인」)
        boolean onScreen = read && screens.completed(browserKeys.of(userId, paid.originExecutionId(), actionId), paid.originExecutionId(), paid.productOfferId(), evidence);
        var receipt = read && !onScreen ? readReceipt(actionId, evidence, paid.consumedAt()) : null;
        tx.executeWithoutResult(status -> {
            users.findByIdForUpdate(userId).orElseThrow(ConnectorActionDetails::notFound);
            var action = actions.findByPublicIdForUpdate(actionId).filter(row -> authentication(row, userId)).orElse(null);
            if (action == null) {
                return;
            }
            var now = clock.instant();
            action.resume(now);
            if (onScreen || receipt != null && receipt.ok() && PurchasePaymentOutcome.confirmed(receipt.result(), evidence)) {
                PurchasePaymentOutcome.recordConfirmed(action, bodies, now);
                contents.findByActionIdForUpdate(action.id()).ifPresent(row -> remember(action, row, evidence));
            } else {
                bodies.unknown(action, "주문이 들어갔는지 확인하지 못했어요. 결제 내역을 확인해 주세요.", now);
                action.handOff(ActionHandoff.open(HandoffNeed.TAB_CHECK, evidence.tab(), now));
            }
            actions.reopenDelivery(action.id());
            signals.publishAfterCommit(List.of(action));
        });
    }


    /** 승인 줄이 끝났다. 새 승인 카드의 결제 묶음에 든 줄이면 그 묶음을 결과로 닫는다. 사용자와 승인 줄을 잠근 트랜잭션에서 부른다. */
    void paymentSettled(ConnectorAction action) {
        if (action.paymentRootId() != null && action.status() != ActionStatus.WAITING && action.status() != ActionStatus.EXECUTING) {
            paymentFlows.getObject().reapprovalEnded(action.paymentRootId(), PaymentFlowHooks.EndReason.SETTLED);
        }
    }


    /** 실행 줄 정리가 끊긴 승인 줄을 끝냈다. 그 줄로 다시 누르던 결제 묶음을 결과 모름으로 닫는다. 사용자와 승인 줄을 잠근 트랜잭션에서 부른다. */
    void resubmitInterrupted(ConnectorAction action) {
        if (action.paymentRootId() != null && action.status() != ActionStatus.WAITING && action.status() != ActionStatus.EXECUTING) {
            paymentFlows.getObject().resubmitInterrupted(action.paymentRootId(), action.id());
        }
    }


    /**
     * 수명 일정이 인증 기다림을 끝내려 한다. 결제 묶음이 한 번도 열지 않은 넘기기를 할 일로 내리면 승인 줄을 결과를 단정하지 않는 글로 끝내고 인증 넘기기를
     * {@code DEFERRED} 로 닫는다. 탭 확인 넘기기는 열지 않고 결과 모름 카드도 띄우지 않게 확인 표시를 적는다(docs/features/connectors/payment-handoff/design.md
     * 의 DECISION33). 사용자와 승인 줄을 잠근 트랜잭션에서 부른다.
     *
     * @return 할 일로 내렸으면 참. 거짓이면 부르는 쪽이 지금처럼 결과 모름으로 끝낸다
     */
    boolean deferAuthentication(ConnectorAction action, Instant now) {
        if (action.paymentRootId() == null || !paymentFlows.getObject().authenticationEnding(action.paymentRootId(), action.id())) {
            return false;
        }
        action.resume(now);
        bodies.unknown(action, DEFERRED_TEXT, now);
        var auth = action.handoff();
        if (auth != null && auth.closedAt() == null) {
            auth.close(now, HandoffOutcome.DEFERRED);
        }
        action.acknowledgeUnknown(now);
        actions.saveAndFlush(action);
        return true;
    }


    /** 할 일로 내린 인증 넘기기의 알림을 읽음으로 바꾼다. 일괄 갱신이 영속성 문맥을 비우므로 승인 줄을 모두 바꾼 뒤 마지막에 부른다. */
    void resolveDeferred(ConnectorAction action) {
        notifications.resolve(action.userId(), NotificationKind.HANDOFF_REQUESTED, action.publicId());
    }


    /** 인증 기다림이 묶음 밖에서 끝났다. 그 승인 줄을 지금 시도로 둔 결제 묶음을 결과 모름으로 닫는다. */
    void authenticationEnded(ConnectorAction action) {
        if (action.paymentRootId() != null) {
            paymentFlows.getObject().authenticationEnded(action.paymentRootId(), action.id());
        }
    }


    private static boolean authHanded(ConnectorAction action) {
        return action.status() == ActionStatus.WAITING && action.waiting() != null && PurchasePaymentOutcome.AUTH.equals(action.waiting().step())
            && action.handoff() != null && action.handoff().need() == HandoffNeed.PAYMENT_AUTH && action.handoff().closedAt() == null;
    }


    /**
     * 결제 묶음이 인증 중인 승인 줄을 닫는다(docs/features/connectors/payment-handoff/design.md 의 「승인 줄 닫기」). 승인 줄이 인증을 기다릴 때만
     * 다시 실행으로 되돌린 뒤 완료나 결과 모름으로 끝낸다. 열린 인증 넘기기는 완료면 {@code DONE}, 결과 모름이면 {@code UNAVAILABLE} 로 닫고 결과 모름은
     * 탭 확인 넘기기를 연다. 이미 끝난 승인 줄은 건드리지 않는다.
     *
     * @param confirmed 결제 완료를 확인했는가
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleAuthentication(ConnectorAction action, boolean confirmed, Instant now) {
        if (action.status() != ActionStatus.WAITING) {
            return;
        }
        action.resume(now);
        var auth = action.handoff();
        boolean openAuth = auth != null && auth.closedAt() == null;
        if (confirmed) {
            if (auth != null) {
                auth.close(now, HandoffOutcome.DONE);
            }
            PurchasePaymentOutcome.recordConfirmed(action, bodies, now);
            contents.findByActionIdForUpdate(action.id()).ifPresent(row -> ConnectorExecutionSnapshot.open(action, row, cipher, digest).payment()
                .ifPresent(evidence -> remember(action, row, evidence)));
        } else {
            bodies.unknown(action, "결제 결과를 확인하지 못했어요. 주문 내역을 확인해 주세요.", now);
            if (auth != null) {
                auth.close(now, HandoffOutcome.UNAVAILABLE);
                action.handOff(ActionHandoff.open(HandoffNeed.TAB_CHECK, auth.tab(), now));
            }
        }
        actions.reopenDelivery(action.id());
        // 알림 정리는 일괄 갱신이라 영속성 문맥을 비울 수 있다. 줄을 모두 바꾸고 저장한 뒤에 부른다
        if (openAuth) {
            notifications.resolve(action.userId(), NotificationKind.HANDOFF_REQUESTED, action.publicId());
        }
        signals.publishAfterCommit(List.of(action));
    }


    private static boolean authentication(ConnectorAction action, Long userId) {
        return userId.equals(action.userId()) && action.status() == ActionStatus.WAITING && action.waiting() != null
            && PurchasePaymentOutcome.AUTH.equals(action.waiting().step()) && action.handoff() != null
            && action.handoff().closedAt() != null
            && (action.handoff().outcome() == HandoffOutcome.DONE || action.handoff().outcome() == HandoffOutcome.STOPPED);
    }


    private CallResult readReceipt(UUID actionId, PurchasePaymentEvidence evidence, Instant since) {
        try {
            var context = current.readContext(actionId);
            var manifest = connectorManifests.find(context.connectorId()).orElseThrow();
            String prepare = manifest.executionGuard().path("purchase_prepare_tool").stringValue();
            var args = JSON.createObjectNode().put("v", 1).put("stage", "CONFIRM").put("tab", evidence.tab()).put("document", evidence.document()).put("checkoutRef", evidence.checkoutRef())
                .put("product", evidence.product()).put("chargeKrw", evidence.chargeKrw()).put("sinceMs", since.toEpochMilli());
            return hermes.prepareOffer(context.profile(), context.connectorId(), HermesToolName.of(context.mcpServer(), prepare), args.toString());
        } catch (RuntimeException ex) {
            log.warn("결제 결과 조회 실패 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            return null;
        }
    }


    private void remember(ConnectorAction action, ConnectorActionExecution row, PurchasePaymentEvidence approved) {
        lastCards.remember(action.userId(), row.connectionId(), row.connectionUpdatedAt(), action.decidedAt(), approved.cardRef());
    }


    boolean interrupted(ConnectorAction action, ConnectorActionExecution row, Instant now) {
        if (row == null || action.risk() != ToolRisk.PURCHASE) {
            return false;
        }
        Optional<PurchasePaymentEvidence> payment;
        try {
            payment = ConnectorExecutionSnapshot.open(action, row, cipher, digest).payment();
        } catch (RuntimeException ex) {
            return false;
        }
        payment.ifPresent(evidence -> PurchasePaymentOutcome.settle(action, row, evidence, null, bodies, now));
        return payment.isPresent();
    }


    private CallResult send(UUID actionId, PurchasePaymentEvidence approved) {
        try {
            var context = current.readContext(actionId);
            String ticket = tickets.issue(actionId);
            String raw = JSON.writeValueAsString(approved);
            return hermes.executeApproved(context.profile(), context.connectorId(), context.hermesTool(),
                new ConnectorApprovedExecution(ticket, raw, Sha256.hex(raw), null));
        } catch (RuntimeException ex) {
            log.warn("결제 실행 응답을 확인하지 못했다 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            return null;
        }
    }
}
