package com.bifos.assistant.connector.payment.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 결제 묶음 상태를 묶음 첫 줄의 칸에 봉인하고 연다. AAD 는 줄 번호, 칸 이름, 주인을 담는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentFlowCodec {

    private final TextCipher cipher;


    /** 상태를 봉인해 첫 줄에 적는다. 기다리는 상태면 기다림 시각을 함께 적고, 아니면 비운다. */
    public void seal(ConnectorAction first, PaymentFlow flow, Instant waitSince) {
        String plain = flow.write();
        var sealed = cipher.seal(first.userId(), aad(first), plain);
        if (sealed.isPresent()) {
            first.sealPaymentFlow(sealed.get().content(), sealed.get().keyId(), waitSince);
        } else {
            if (flow.choice() != null) {
                throw new IllegalStateException("payment sealing unavailable");
            }
            first.sealPaymentFlow(plain, null, waitSince);
        }
    }


    /** 상태를 연다. 칸이 비었거나(대화 정리) 풀지 못하면 빈 값이고, 끝난 묶음으로 본다. */
    public Optional<PaymentFlow> open(ConnectorAction first) {
        String stored = first.paymentFlow();
        if (stored == null) {
            return Optional.empty();
        }
        try {
            Optional<String> plain = first.paymentFlowKeyId() == null ? Optional.of(stored)
                : cipher.open(first.paymentFlowKeyId(), first.userId(), aad(first), stored);
            return plain.map(PaymentFlow::read);
        } catch (RuntimeException ex) {
            log.warn("결제 묶음 상태를 열지 못함: action={}, error={}", first.id(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    static String aad(ConnectorAction first) {
        return "connector_action:" + first.id() + ":column:payment_flow:user:" + first.userId();
    }
}
