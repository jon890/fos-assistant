package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks.EndReason;
import com.bifos.assistant.connector.payment.config.PaymentHandoffProperties;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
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
 * 서버가 쥔 {@code CHECKING} 과 {@code RESUBMITTING} 은 건너뛴다. 그 둘은 기동 정리와 실행 줄 정리가 맡는다. 할 일로 내린 {@code DEFERRED} 는 할 일 닫힘을 놓쳤는지
 * 본다({@link PaymentTodos#settleMissedClose}). 사람이 카드에서 다시 고르거나, 오른 금액을 확인하거나, 다시 결제하기 전에 비서가 올린
 * 질문에 답하는 동안은 카드의 기한까지 닫지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentWaitLimits {
    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final PaymentTodos todos;
    private final PaymentContinuations continuations;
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
        continuations.resumeHeld();
        Instant before = now.minus(properties.waitLimit());
        for (Long rootId : actions.findPaymentRootsWaitingBefore(before)) {
            try {
                if (Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> closeOne(rootId, before, now)))) {
                    todos.wake(rootId);
                }
            } catch (RuntimeException ex) {
                log.warn("시간 제한이 지난 결제 묶음을 닫지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            }
        }
    }


    /** @return 할 일 닫힘을 놓친 묶음을 끝냈으면 참. 커밋 뒤 하위 작업을 깨운다 */
    private boolean closeOne(Long rootId, Instant before, Instant now) {
        PaymentRoot locked = flows.lockWithUser(rootId).orElse(null);
        if (locked == null) {
            return false;
        }
        // 고른 뒤 잠그기 전에 다른 기다림으로 바뀌었으면 그 시각부터 다시 센다
        Instant since = locked.first().paymentWaitSince();
        if (since == null || !since.isBefore(before)) {
            return false;
        }
        PaymentFlow flow = locked.flow();
        switch (flow.phase()) {
            case LOOKUP -> {
                // 다른 결제 화면이 열려 있던 동안은 비서가 내역을 읽지 못한다. 그 화면이 끝난 때부터 다시 세되, 화면을 열지 않은 결제를 할 일로 내리는 시간까지만 미룬다
                if (continuations.lookupHeldSince(locked.first(), flow.lookup().startedAt(), before, properties.deferAfter())) {
                    return false;
                }
                close(locked, now);
            }
            case WRAPPING -> close(locked, now);
            case REOPENING -> {
                // 사람이 오른 금액을 확인하거나 비서의 질문에 답하는 동안은 카드 기한까지 기다리고, 답한 뒤에는 그때부터 다시 센다
                // 다시 열지 않고 끝난 하위 작업에는 한 번 더 시키므로 그 실행도 기다린다. 로그인 같은 다른 카드를 사람이 쥔 동안도 상한까지 기다린다
                if (continuations.reopeningAgain(locked.first(), flow, before) || continuations.reopeningHeldSince(locked.first(), flow, before, properties.deferAfter())
                    || awaitsPerson(locked, before, now)) {
                    return false;
                }
                close(locked, now);
            }
            case RESUBMITTING -> {
                if (flow.choice() != null) {
                    PaymentFlows.afterCommit(flows.startLookup(locked, PaymentEntry.FINISH, now));
                }
            }
            case REAPPROVING -> {
                if (flows.awaitingChoice(locked, now) || awaitsPerson(locked, before, now)) {
                    return false;
                }
                if (flow.reapprovalCard()) {
                    // 카드가 붙은 묶음의 기다림 시각은 카드 만료 시각이다. 승인 줄 상태로 끝을 정한다(설계 DECISION30)
                    flows.reapprovalEnded(rootId, EndReason.FINAL);
                } else {
                    close(locked, now);
                }
            }
            case DEFERRED -> {
                // 할 일로 내린 묶음이다. 할 일 닫힘 사건을 놓쳤으면 끝내고, 할 일이 열려 있으면 다음 점검까지 미룬다
                return todos.settleMissedClose(locked, now);
            }
            default -> {
                // CHECKING 과 RESUBMITTING 은 서버가 쥔 확인이다
            }
        }
        return false;
    }


    /** 사람이 오른 금액을 확인하거나 비서의 질문에 답하는 동안은 카드 기한까지 기다리고, 답한 뒤에는 그때부터 다시 센다. */
    private boolean awaitsPerson(PaymentRoot locked, Instant before, Instant now) {
        return flows.awaitingPerson(locked, now) || flows.resumedAt(locked, now).filter(at -> !at.isBefore(before)).isPresent();
    }


    private void close(PaymentRoot locked, Instant now) {
        PaymentFlow flow = locked.flow();
        if (flow.resumed() && flow.phase() != PaymentPhase.WRAPPING) {
            // "지금 하기" 로 다시 시작한 묶음이다. 결과 모름 대신 할 일로 돌려 둔다(설계 「실패와 일관성」)
            todos.returnInterrupted(locked, PaymentTodos.OVERDUE, now);
            log.info("시간 제한이 지나 다시 시작한 결제 묶음을 할 일로 돌려 둠 rootId={} phase={}", locked.first().id(), flow.phase());
            return;
        }
        flows.close(locked, false, now);
        log.info("시간 제한이 지나 결제 묶음을 결과 모름으로 닫음 rootId={} phase={}", locked.first().id(), locked.flow().phase());
    }
}
