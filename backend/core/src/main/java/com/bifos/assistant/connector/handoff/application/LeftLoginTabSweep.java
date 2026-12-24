package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import java.util.stream.Collectors;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
 *
 * <p>다시 로그인하는 동안 미뤄 둔 알림도 메모리와 함께 사라진다. 그래서 기동 전에 적혀 아직 열린 {@code LOGIN} 넘기기 가운데 알림이 없는 것에 알림과
 * 변경 사건을 낸다. 기동 뒤에 적힌 넘기기는 이 프로세스가 다시 로그인을 맡고 있어 보지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LeftLoginTabSweep {

    private final ConnectorHandoffRepository handoffs;
    private final BrowserLoginDriver driver;
    private final TaskScheduler scheduler;
    private final ConnectorHandoffs announcer;
    private final CardBrowserKeys keys;


    @EventListener(ApplicationReadyEvent.class)
    public void afterStart() {
        Instant started = scheduler.getClock().instant();
        scheduler.schedule(() -> {
            sweep();
            announceMissed(started);
        }, started);
    }


    /** 열린 로그인 넘기기를 낸 일의 브라우저마다 남은 로그인 탭을 닫는다. 던지지 않는다. */
    void sweep() {
        try {
            // 간편인증 카드의 인증 탭도 넣은 표시로 찾아 닫는다. 진행 기록이 메모리에만 있어 다시 뜨면 지킬 기록이 없다
            Set<BrowserKey> browsers = handoffs.findOpenOfNeeds(List.of(HandoffNeed.LOGIN, HandoffNeed.SIMPLE_AUTH)).stream().map(keys::of)
                .collect(Collectors.toCollection(LinkedHashSet::new));
            for (BrowserKey browserKey : browsers) {
                Long userId = browserKey.userId();
                Set<String> paymentTabs = handoffs.findOpenTabs(userId, List.of(HandoffNeed.PAYMENT, HandoffNeed.PAYMENT_AUTH));
                int closed = driver.closeLeftLoginTabs(browserKey, paymentTabs);
                if (closed > 0) {
                    log.info("closed left login tabs userId={} count={}", userId, closed);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("left login tab sweep failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 기동 전에 적혀 알림 없이 남은 로그인 넘기기에 알림을 낸다. 던지지 않는다. */
    void announceMissed(Instant started) {
        List<ConnectorAction> open;
        try {
            open = handoffs.findOpenBefore(HandoffNeed.LOGIN, started);
        } catch (RuntimeException ex) {
            log.warn("missed login handoff sweep failed kind={}", ex.getClass().getSimpleName());
            return;
        }
        for (ConnectorAction action : open) {
            try {
                if (announcer.announceMissed(action)) {
                    log.info("announced missed login handoff actionId={}", action.publicId());
                }
            } catch (RuntimeException ex) {
                log.warn("missed login handoff announce failed actionId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
            }
        }
    }
}
