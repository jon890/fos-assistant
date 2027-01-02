package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.PurchasePaymentExecutions;
import com.bifos.assistant.connector.offer.application.PurchaseSubmissionRetries;
import com.bifos.assistant.connector.approval.application.port.PurchaseSubmissionTurn;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialConflicts;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.connector.offer.application.CheckoutRepreparation;
import com.bifos.assistant.connector.payment.application.port.PaymentSubmission;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Duration;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 묶음이 같은 승인으로 결제 단추를 한 번 더 누르는 지금 구현이다(docs/features/connectors/payment-handoff/design.md 의 「다시 누르기와 다시 열기(REQ2, REQ3)」).
 *
 * <p>주문서를 다시 준비해 새 증거를 읽고, 사용자, 묶음 첫 줄, 승인 줄, 실행 줄 순서로 잠근 뒤 승인값과 모두 같을 때만 봉인한다. 누르기와 결과 처리는 지금 결제 실행
 * ({@link PurchasePaymentExecutions#execute})이 한다. 두 번째 시도의 결과는 완료, 다시 본인 확인, 결과 모름 셋뿐이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentSubmissions implements PaymentSubmission {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 다른 구매의 제출이 끝나기를 기다리는 상한이다. */
    static final Duration TURN_WAIT = Duration.ofMinutes(2);
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final CheckoutRepreparation repreparation;
    private final PurchasePaymentExecutions payments;
    private final ConnectorFinancialConflicts conflicts;
    private final FinancialDigest digest;
    private final TextCipher cipher;
    private final PaymentFlows flows;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final PurchaseSubmissionTurn submitting;
    private final PurchaseSubmissionRetries retries;
    private final PaymentJudgeExecutor executor;


    /** 다시 준비에 쓰는 처음 승인값이다. */
    private record Approved(Long userId, UUID publicId, Long productOfferId, PurchasePaymentEvidence evidence) {
    }


    @Override
    public void submit(Long rootId, Long approvalActionId) {
        submit(rootId, approvalActionId, clock.instant().plus(TURN_WAIT));
    }


    private void submit(Long rootId, Long approvalActionId, Instant until) {
        var tx = new TransactionTemplate(transactionManager);
        Approved approved = tx.execute(status -> actions.findById(approvalActionId)
            .filter(action -> Objects.equals(action.paymentRootId(), rootId) && action.productOfferId() != null)
            .flatMap(action -> contents.findById(action.id())
                .flatMap(row -> open(action, row))
                .map(evidence -> new Approved(action.userId(), action.publicId(), action.productOfferId(), evidence)))
            .orElse(null));
        if (approved == null) {
            giveUp(rootId, approvalActionId, "승인값을 열지 못함");
            return;
        }
        if (!resubmitting(rootId, approvalActionId)) {
            // 기다리는 동안 사람이 그만두거나 정리가 묶음을 닫았다
            return;
        }
        if (!retries.free(approved.userId(), approvalActionId)) {
            submitLater(rootId, approvalActionId, approved.userId(), until);
            return;
        }
        Optional<PurchasePaymentEvidence> fresh;
        try {
            fresh = repreparation.reprepare(approved.userId(), approved.productOfferId(), approved.evidence());
        } catch (RuntimeException ex) {
            log.warn("다시 누르기 준비 실패 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            fresh = Optional.empty();
        }
        if (fresh.isEmpty()) {
            giveUp(rootId, approvalActionId, "주문서를 다시 준비하지 못함");
            return;
        }
        PurchasePaymentEvidence next = fresh.get();
        Optional<Boolean> sealed = whenOnlySubmission(approved.userId(), approvalActionId,
            () -> seal(rootId, approvalActionId, approved.userId(), next));
        if (sealed.isEmpty()) {
            submitLater(rootId, approvalActionId, approved.userId(), until);
            return;
        }
        if (!sealed.get()) {
            return;
        }
        payments.execute(approved.userId(), approved.publicId(), next);
        settle(rootId, approvalActionId, approved.userId());
    }


    private void submitLater(Long rootId, Long approvalActionId, Long userId, Instant until) {
        retries.later(userId, approvalActionId, until, () -> {
            if (!executor.submit(() -> submit(rootId, approvalActionId, until))) {
                submitLater(rootId, approvalActionId, userId, until);
            }
        },
            () -> giveUp(rootId, approvalActionId, "다른 구매의 제출이 끝나지 않음"));
    }


    private boolean resubmitting(Long rootId, Long approvalActionId) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> flows.peek(rootId)
            .filter(found -> found.flow().phase() == PaymentPhase.RESUBMITTING && Objects.equals(found.flow().attemptActionId(), approvalActionId))
            .isPresent()));
    }


    /**
     * 잠그고 조건을 본 뒤 새 증거를 봉인한다. 어긋나면 누르지 않고 묶음을 결과 모름으로 닫는다. 묶음을 다시 누르기로 바꾼 뒤 봉인 전에 사람이 「인증하지 않을래요」 나
     * 「다 했어요」 로 지금 시도의 카드를 닫았으면 결제 단추를 다시 누르지 않는다. 사람의 거절을 어기거나 두 번 결제할 수 있기 때문이다.
     */
    private boolean seal(Long rootId, Long approvalActionId, Long userId, PurchasePaymentEvidence next) {
        users.findByIdForUpdate(userId).orElseThrow();
        var locked = flows.lock(rootId).orElse(null);
        if (locked == null || locked.flow().phase() != PaymentPhase.RESUBMITTING
            || !Objects.equals(locked.flow().attemptActionId(), approvalActionId)) {
            return false;
        }
        Instant now = clock.instant();
        ConnectorAction approval = actions.findByIdForUpdate(approvalActionId).orElse(null);
        var row = approval == null ? null : contents.findByActionIdForUpdate(approval.id()).orElse(null);
        Optional<PurchasePaymentEvidence> evidence = approval == null || row == null ? Optional.empty() : open(approval, row);
        boolean ready = evidence.isPresent() && approval.status() == ActionStatus.WAITING && approval.waiting() != null
            && "payment_auth".equals(approval.waiting().step()) && approval.expiresAt() != null && now.isBefore(approval.expiresAt())
            && !PaymentFlows.answered(approval)
            && row.consumedAt() != null && row.resubmitClaimedAt() == null && row.resubmitEvidence() == null
            && sameApproval(evidence.get(), next) && unsubmitted(approval, row, next);
        if (!ready) {
            log.info("다시 누르기를 하지 않음 rootId={} approvalId={}", rootId, approvalActionId);
            flows.close(locked, false, now);
            return false;
        }
        row.sealResubmit(ConnectorExecutionSnapshot.sealResubmit(approval, row, next, cipher));
        if (approval.handoff() != null) {
            approval.handoff().close(now, HandoffOutcome.SUPERSEDED);
        }
        approval.resume(now);
        return true;
    }


    /** 새 주문서의 의도 키로 다른 승인 줄이 이미 제출하지 않았는지 본다. */
    private boolean unsubmitted(ConnectorAction approval, ConnectorActionExecution row, PurchasePaymentEvidence next) {
        try {
            var snapshot = ConnectorExecutionSnapshot.open(approval, row, cipher, digest)
                .withPayment(JSON.writeValueAsString(next));
            conflicts.requireUnsubmitted(snapshot.storedRequestKey(digest, approval.userId(), approval.connectorId(), approval.toolName()),
                approval.id());
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }


    /** 두 번째 시도가 끝난 뒤 묶음을 닫는다. 다시 본인 확인을 요구받았으면 결제 실행이 이미 묶음을 넘김 상태로 돌렸다. */
    private void settle(Long rootId, Long approvalActionId, Long userId) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            var locked = flows.lock(rootId).orElse(null);
            if (locked == null || locked.flow().phase() != PaymentPhase.RESUBMITTING
                || !Objects.equals(locked.flow().attemptActionId(), approvalActionId)) {
                return;
            }
            ActionStatus result = actions.findByIdForUpdate(approvalActionId).map(ConnectorAction::status).orElse(null);
            if (result == ActionStatus.EXECUTING || result == ActionStatus.WAITING) {
                // 결과를 받지 못해 아직 실행 중이다. 실행 줄 정리가 끝내면 시간 제한이 묶음을 닫는다
                return;
            }
            flows.close(locked, result == ActionStatus.SUCCEEDED, clock.instant());
        });
    }


    /** 같은 사용자의 다른 구매가 제출 중이 아닐 때만 제출 권한을 얻는다. 기다리지 않는다. 제출 중이면 {@code claim} 을 부르지 않고 빈 값이다. */
    private Optional<Boolean> whenOnlySubmission(Long userId, Long approvalActionId, BooleanSupplier claim) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow();
            return submitting.free(userId, approvalActionId) ? Optional.of(claim.getAsBoolean()) : Optional.empty();
        });
    }


    /** 다시 누르지 못했다. 묶음을 결과 모름으로 닫는다. */
    private void giveUp(Long rootId, Long approvalActionId, String why) {
        log.info("다시 누르기를 하지 않음 rootId={} approvalId={} why={}", rootId, approvalActionId, why);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> flows.lockWithUser(rootId)
            .filter(locked -> locked.flow().phase() == PaymentPhase.RESUBMITTING
                && Objects.equals(locked.flow().attemptActionId(), approvalActionId))
            .ifPresent(locked -> flows.close(locked, false, clock.instant())));
    }


    private Optional<PurchasePaymentEvidence> open(ConnectorAction action, ConnectorActionExecution row) {
        try {
            return ConnectorExecutionSnapshot.open(action, row, cipher, digest).payment();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    /** 승인값과 새 증거의 상품, 옵션, 수량, 통화, 주문 금액, 포인트, 청구액, 카드가 모두 같다. 탭과 문서, 주문서 번호는 새 준비라 다르다. */
    static boolean sameApproval(PurchasePaymentEvidence approved, PurchasePaymentEvidence next) {
        return approved.product().equals(next.product()) && approved.options().equals(next.options()) && approved.quantity() == next.quantity()
            && approved.currency().equals(next.currency()) && approved.orderTotalKrw() == next.orderTotalKrw()
            && approved.pointsKrw() == next.pointsKrw() && approved.chargeKrw() == next.chargeKrw()
            && Objects.equals(approved.cardRef(), next.cardRef());
    }
}
