package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.application.port.UnfinishedPayments;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import java.time.Instant;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 결제 묶음의 상태로 끝나지 않은 결제를 찾는다. 잠그지 않는다. 상태를 풀지 못한 묶음은 다른 곳과 같이 끝난 것으로 본다. */
@Component
@RequiredArgsConstructor
public class UnfinishedPaymentsReader implements UnfinishedPayments {
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;


    @Override
    @Transactional(readOnly = true)
    public boolean unfinishedSince(long userId, Instant since, Predicate<ConnectorAction> own) {
        return actions.findPaymentRootsOfUser(userId).stream()
            .filter(own)
            .anyMatch(first -> codec.open(first)
                .filter(flow -> !flow.phase().ended() || flow.phase() == PaymentPhase.UNKNOWN)
                .filter(flow -> sentSince(flow, since) || actions.existsPaymentHandoffSince(first.id(), since)).isPresent());
    }


    /** 다시 제출해도 줄이 새로 생기지 않으므로 제출 시각은 봉인한 기록에서 본다. */
    private static boolean sentSince(PaymentFlow flow, Instant since) {
        return flow.choice() != null && !flow.choice().current().sentAt().isBefore(since);
    }
}
