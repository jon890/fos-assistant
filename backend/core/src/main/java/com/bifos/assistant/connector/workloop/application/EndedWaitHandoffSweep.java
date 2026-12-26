package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문서 채우기의 기다림이 이어 가지 않고 끝나({@code FAILED}, {@code resume_ended}) 열린 채 남은 넘기기를 기동 뒤 한 번 {@code UNAVAILABLE} 로 닫는다.
 * 지금은 기다림을 끝낼 때 같이 닫으므로 그 전에 끝난 줄만 남는다. 닫지 않으면 끝난 줄의 카드가 대화에 계속 열려 보인다. {@code LOGIN} 넘기기는 로그인 이어 가기와
 * {@code LeftLoginTabSweep} 이 끝낸 결과를 다시 전하며 닫으므로 빼고, 그래서 두 점검이 고르는 줄은 겹치지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EndedWaitHandoffSweep {
    /** {@code ConnectorCheckoutOutcome.RESUME_ENDED} 와 같은 값이다. 기다림을 끝낸 승인 줄의 {@code errorCode} 다. */
    static final String RESUME_ENDED = "resume_ended";

    private final ConnectorHandoffRepository handoffs;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    @EventListener(ApplicationReadyEvent.class)
    public void afterStart() {
        try {
            int closed = close();
            if (closed > 0) {
                log.info("closed handoffs left open on ended waits count={}", closed);
            }
        } catch (RuntimeException ex) {
            log.warn("ended wait handoff sweep failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** @return 닫은 줄 수 */
    public int close() {
        Integer closed = new TransactionTemplate(transactionManager).execute(status -> handoffs.closeLeftOfEnded(ActionStatus.FAILED,
            RESUME_ENDED, HandoffNeed.LOGIN, HandoffOutcome.UNAVAILABLE, clock.instant()));
        return closed == null ? 0 : closed;
    }
}
