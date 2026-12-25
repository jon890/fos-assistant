package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.port.BrowserPayments;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PurchaseSubmissionTurn;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지금 그 사용자의 구매가 제출 중인지를 승인 줄과 결제 묶음에서 읽는다. 따로 적는 표시는 없다. 제출이 끝나면 승인 줄은 {@code EXECUTING} 을, 묶음은
 * {@code RESUBMITTING} 을 벗어나므로 인증을 기다리거나 결과를 모르는 주문은 다른 구매를 막지 않는다.
 */
@Component
@RequiredArgsConstructor
public class PurchaseSubmissionTurns implements PurchaseSubmissionTurn, BrowserPayments {

    /** 확정 단추를 누르는 동안의 상한이다. 끝난 시각을 적지 못하고 서버가 끊겨도 이 시간이 지나면 다른 구매를 막지 않는다. */
    static final Duration CONFIRM_MAX = Duration.ofMinutes(2);

    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final PaymentFlowCodec codec;
    private final Clock clock;


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean free(Long userId, Long ownActionId) {
        // 승인 카드로 산 묶음의 다시 누르기는 주문서를 다시 준비하는 동안도 RESUBMITTING 이다. 누를 때 승인 줄이 EXECUTING 이 되므로 여기서는 보지 않는다
        return !submitting(userId, ownActionId, flow -> flow.phase() == PaymentPhase.RESUBMITTING && flow.kind() == PaymentKind.LAST_CHOICE);
    }


    @Override
    @Transactional
    public boolean paying(Long userId) {
        users.findByIdForUpdate(userId).orElseThrow();
        return submitting(userId, null, flow -> flow.phase() == PaymentPhase.RESUBMITTING)
            || actions.findOpenPaymentHandoffs(userId).stream().anyMatch(this::authenticating);
    }


    private boolean submitting(Long userId, Long ownActionId, Predicate<PaymentFlow> submits) {
        Instant pressedAfter = clock.instant().minus(CONFIRM_MAX);
        if (actions.findSubmittingPurchases(userId, pressedAfter).stream().anyMatch(id -> !id.equals(ownActionId))) {
            return true;
        }
        List<ConnectorAction> waiting = actions.findWaitingPaymentRootsByUser(userId);
        return waiting.stream().filter(first -> !Objects.equals(first.id(), ownActionId))
            .anyMatch(first -> codec.open(first).filter(submits).isPresent());
    }


    /** 제출한 결제의 인증을 사람이 마치기를 기다리는 넘기기인가. 아직 제출하지 않은 주문서 넘기기는 아니다. */
    private boolean authenticating(ConnectorAction handoff) {
        if (handoff.handoff().need() == HandoffNeed.PAYMENT_AUTH || PaymentHandoffService.VERIFY_NOTE.equals(bodies.handoffNote(handoff))) {
            return true;
        }
        return actions.findById(handoff.paymentRootId()).flatMap(codec::open)
            .filter(flow -> flow.kind() == PaymentKind.LAST_CHOICE && !flow.phase().ended()).isPresent();
    }
}
