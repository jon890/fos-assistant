package com.bifos.assistant.connector.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 결제 넘기기의 바꿀 수 있는 값이다(docs/features/connectors/payment-handoff/design.md 의 「바꿀 수 있는 값」).
 *
 * @param waitLimit 비서나 서버, 새 승인 카드를 기다리는 묶음을 결과 모름으로 닫기까지의 시간
 * @param resubmitWithin 넘긴 때부터 같은 승인으로 다시 누를 수 있는 시간. 지나면 새 승인 카드부터 한다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.payment-handoff")
public record PaymentHandoffProperties(@DefaultValue("10m") Duration waitLimit, @DefaultValue("30m") Duration resubmitWithin) {

    /** 0 이하이면 기동을 멈춘다. 묶음이 바로 결과 모름으로 닫히거나 다시 누르기가 늘 막히는데 기동은 성공해 알아채지 못한다. */
    public PaymentHandoffProperties {
        if (waitLimit == null || waitLimit.isZero() || waitLimit.isNegative()) {
            throw new IllegalStateException("assistant.payment-handoff.wait-limit must be longer than zero: " + waitLimit);
        }
        if (resubmitWithin == null || resubmitWithin.isZero() || resubmitWithin.isNegative()) {
            throw new IllegalStateException("assistant.payment-handoff.resubmit-within must be longer than zero: " + resubmitWithin);
        }
    }
}
