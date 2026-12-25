package com.bifos.assistant.connector.payment.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 결제 넘기기의 바꿀 수 있는 값이다(docs/features/connectors/payment-handoff/design.md 의 「바꿀 수 있는 값」).
 *
 * @param waitLimit 비서나 서버, 새 승인 카드를 기다리는 묶음을 결과 모름으로 닫기까지의 시간
 * @param resubmitWithin 넘긴 때부터 같은 승인으로 다시 누를 수 있는 시간. 지나면 새 승인 카드부터 한다
 * @param reminders 넘긴 화면을 열지 않을 때 다시 알리는 시점. 시계를 시작한 때부터 센다
 * @param deferAfter 주문서 넘기기를 열지 않을 때 결제 할 일로 내리기까지의 시간
 */
@Validated
@ConfigurationProperties(prefix = "assistant.payment-handoff")
public record PaymentHandoffProperties(Duration waitLimit, Duration resubmitWithin, @NotNull List<Duration> reminders, Duration deferAfter) {

    /** 0 이하이면 기동을 멈춘다. 묶음이 바로 결과 모름으로 닫히거나 다시 누르기가 늘 막히는데 기동은 성공해 알아채지 못한다. */
    public PaymentHandoffProperties {
        if (waitLimit == null || waitLimit.isZero() || waitLimit.isNegative()) {
            throw new IllegalStateException("assistant.payment-handoff.wait-limit must be longer than zero: " + waitLimit);
        }
        if (resubmitWithin == null || resubmitWithin.isZero() || resubmitWithin.isNegative()) {
            throw new IllegalStateException("assistant.payment-handoff.resubmit-within must be longer than zero: " + resubmitWithin);
        }
        if (deferAfter == null || deferAfter.isZero() || deferAfter.isNegative()) {
            throw new IllegalStateException("assistant.payment-handoff.defer-after must be longer than zero: " + deferAfter);
        }
        reminders = reminders == null ? null : checked(reminders, deferAfter);
    }


    private static List<Duration> checked(List<Duration> reminders, Duration deferAfter) {
        for (int i = 0; i < reminders.size(); i++) {
            Duration at = reminders.get(i);
            // 늘어나는 순서여야 몇 번째 알림까지 보냈는지를 수 하나로 센다. 내리기 뒤의 알림은 보내지 못하니 막는다
            if (at.isZero() || at.isNegative() || (i > 0 && at.compareTo(reminders.get(i - 1)) <= 0) || at.compareTo(deferAfter) >= 0) {
                throw new IllegalStateException("assistant.payment-handoff.reminders must increase and stay before defer-after: " + reminders);
            }
        }
        return List.copyOf(reminders);
    }
}
