package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Control Plane 이 다시 뜨면 카드 로그인의 진행 기록과 로그인 잠금이 사라져, 사람이 넣은 값이 남았을 수 있는 로그인 탭을 아무도 지키지 않는다. 기동 뒤
 * 열린 {@code LOGIN} 넘기기가 있는 사용자의 브라우저에서 우리가 칸에 넣은 표시가 남은 탭을 닫는다(docs/features/browser/in-chat-login/design.md 의
 * 「실패와 일관성」). CDP 를 부르므로 기동을 막지 않게 작업 스레드에서 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LeftLoginTabSweep {

    private final ConnectorHandoffRepository handoffs;
    private final BrowserLoginDriver driver;
    private final TaskScheduler scheduler;


    @EventListener(ApplicationReadyEvent.class)
    public void afterStart() {
        scheduler.schedule(this::sweep, scheduler.getClock().instant());
    }


    /** 열린 로그인 넘기기가 있는 사용자마다 남은 로그인 탭을 닫는다. 던지지 않는다. */
    void sweep() {
        try {
            for (Long userId : handoffs.findUsersWithOpen(HandoffNeed.LOGIN)) {
                int closed = driver.closeLeftLoginTabs(userId);
                if (closed > 0) {
                    log.info("closed left login tabs userId={} count={}", userId, closed);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("left login tab sweep failed kind={}", ex.getClass().getSimpleName());
        }
    }
}
