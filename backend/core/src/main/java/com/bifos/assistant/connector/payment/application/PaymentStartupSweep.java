package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 다시 뜬 뒤 배포나 비정상 종료로 끊긴 결제 확인을 정리한다(설계 「실패와 일관성」 의 기동 정리 표, DECISION13). 결제 단추를 다시 누르지 않는다.
 *
 * <p>열기에서 시작한 판단은 넘긴 상태로 돌리고, 마침 단추 뒤의 확인과 정리, 내역 읽기, 다시 열기와 다시 누르기는 결과 모름으로 닫는다. 새 승인 카드나 오른 금액
 * 확인을 기다리는 묶음은 시간 제한 일정에 맡긴다. 할 일로 내린 묶음은 할 일 닫힘을 놓쳤는지 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentStartupSweep {
    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final PaymentTodos todos;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /** 애플리케이션이 준비되면 한 번 돈다. 한 묶음이 실패해도 나머지는 정리한다. */
    @EventListener(ApplicationReadyEvent.class)
    public void sweep() {
        Instant now = clock.instant();
        for (Long rootId : actions.findWaitingPaymentRoots()) {
            try {
                if (Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> sweepOne(rootId, now)))) {
                    todos.wake(rootId);
                }
            } catch (RuntimeException ex) {
                log.warn("기동 때 남은 결제 묶음을 정리하지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            }
        }
    }


    /** @return 할 일 닫힘을 놓친 묶음을 끝냈으면 참. 커밋 뒤 하위 작업을 깨운다 */
    private boolean sweepOne(Long rootId, Instant now) {
        PaymentRoot locked = flows.lockWithUser(rootId).orElse(null);
        if (locked == null) {
            return false;
        }
        PaymentFlow flow = locked.flow();
        switch (flow.phase()) {
            case CHECKING -> {
                if (flow.checkFrom() == PaymentEntry.OPEN) {
                    // 사람이 결제 단추나 마침 단추를 누르기 전이고 카드도 열려 있다. 다시 열면 판단한다
                    flows.seal(locked.first(), flow.withPhase(PaymentPhase.HANDED), now);
                    log.info("기동 정리가 열기 판단을 넘긴 상태로 돌림 rootId={}", rootId);
                } else {
                    close(locked, now);
                }
            }
            case LOOKUP, REOPENING -> {
                if (flows.awaitingPerson(locked, now)) {
                    // 사람이 오른 금액을 확인하거나 비서의 질문에 답하는 중이라 끊긴 실행이 없다. 시간 제한 일정이 카드 기한 뒤에 닫는다
                    return false;
                }
                if (flow.resumed()) {
                    redefer(locked, now);
                } else {
                    close(locked, now);
                }
            }
            case WRAPPING, RESUBMITTING -> {
                if (flow.phase() == PaymentPhase.RESUBMITTING && flow.choice() != null) {
                    PaymentFlows.afterCommit(flows.startLookup(locked, PaymentEntry.FINISH, now));
                } else {
                    close(locked, now);
                }
            }
            case DEFERRED -> {
                // 커밋과 할 일 닫힘 처리 사이에 서버가 내려갔으면 할 일은 닫혔는데 묶음이 남는다
                return todos.settleMissedClose(locked, now);
            }
            default -> {
                // REAPPROVING 은 시간 제한 일정과 실행 줄 정리가 닫는다
            }
        }
        return false;
    }


    /** "지금 하기" 로 다시 시작했다가 끊긴 묶음은 결과 모름 대신 할 일로 돌려 둔다(설계 「실패와 일관성」). */
    private void redefer(PaymentRoot locked, Instant now) {
        todos.returnInterrupted(locked, PaymentTodos.RESTARTED, now);
        log.info("기동 정리가 다시 시작한 결제 묶음을 할 일로 돌려 둠 rootId={} phase={}", locked.first().id(), locked.flow().phase());
    }


    private void close(PaymentRoot locked, Instant now) {
        flows.close(locked, false, now);
        log.info("기동 정리가 끊긴 결제 확인을 결과 모름으로 닫음 rootId={} phase={}", locked.first().id(), locked.flow().phase());
    }
}
