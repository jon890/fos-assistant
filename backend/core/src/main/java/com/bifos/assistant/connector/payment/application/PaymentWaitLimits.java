package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks.EndReason;
import com.bifos.assistant.connector.payment.config.PaymentHandoffProperties;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비서나 새 승인 카드를 기다리는 결제 묶음이 보고를 받지 못해도 남지 않게 닫는 일정이다(설계 「실패와 일관성」 의 시간 제한).
 *
 * <p>기다림 시각({@code payment_wait_since})이 {@code wait-limit} 보다 앞선 첫 줄만 골라 묶음 상태를 풀고 {@code phase} 를 조건으로 닫는다(rule-68).
 * 서버가 쥔 {@code CHECKING} 과 {@code RESUBMITTING} 은 건너뛴다. 그 둘은 기동 정리와 실행 줄 정리가 맡는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentWaitLimits {
    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final PaymentHandoffProperties properties;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /** 1분마다 돈다. 검사에서는 {@code -} 로 끄고 {@link #closeOverdue(Instant)} 를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.policy.expire-cron}")
    public void runScheduled() {
        closeOverdue(clock.instant());
    }


    /** {@code now} 기준으로 시간 제한이 지난 묶음을 닫는다. 한 묶음이 실패해도 나머지는 닫는다. */
    public void closeOverdue(Instant now) {
        Instant before = now.minus(properties.waitLimit());
        for (Long rootId : actions.findPaymentRootsWaitingBefore(before)) {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> closeOne(rootId, before, now));
            } catch (RuntimeException ex) {
                log.warn("시간 제한이 지난 결제 묶음을 닫지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            }
        }
    }


    private void closeOne(Long rootId, Instant before, Instant now) {
        PaymentRoot locked = flows.lockWithUser(rootId).orElse(null);
        if (locked == null) {
            return;
        }
        // 고른 뒤 잠그기 전에 다른 기다림으로 바뀌었으면 그 시각부터 다시 센다
        Instant since = locked.first().paymentWaitSince();
        if (since == null || !since.isBefore(before)) {
            return;
        }
        PaymentFlow flow = locked.flow();
        switch (flow.phase()) {
            case LOOKUP, WRAPPING, REOPENING -> close(locked, now);
            case REAPPROVING -> {
                if (flow.reapprovalCard()) {
                    // 카드가 붙은 묶음의 기다림 시각은 카드 만료 시각이다. 승인 줄 상태로 끝을 정한다(설계 DECISION30)
                    flows.reapprovalEnded(rootId, EndReason.FINAL);
                } else {
                    close(locked, now);
                }
            }
            default -> {
                // CHECKING 과 RESUBMITTING 은 서버가 쥔 확인이다
            }
        }
    }


    private void close(PaymentRoot locked, Instant now) {
        PaymentFlow flow = locked.flow();
        if (flow.resumed() && flow.phase() != PaymentPhase.WRAPPING) {
            // "지금 하기" 로 다시 시작한 묶음이다. 결과 모름 대신 할 일로 돌려 둔다(설계 「실패와 일관성」)
            flows.redefer(locked, now);
            log.info("시간 제한이 지나 다시 시작한 결제 묶음을 할 일로 돌려 둠 rootId={} phase={}", locked.first().id(), flow.phase());
            return;
        }
        flows.close(locked, false, now);
        log.info("시간 제한이 지나 결제 묶음을 결과 모름으로 닫음 rootId={} phase={}", locked.first().id(), locked.flow().phase());
    }
}
