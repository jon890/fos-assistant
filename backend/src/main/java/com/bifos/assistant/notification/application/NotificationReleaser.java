package com.bifos.assistant.notification.application;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 조용한 시간에 미룬 알림을 보낼 시각이 되면 낸다(open-agent-tools 설계 「조용한 시간에 미룬 알림」).
 *
 * <p>주기는 {@code assistant.notification.release-cron} 이고 검사에서는 {@code -} 로 끈다. 서버가 꺼져 있던 동안 시각이 지난 줄도 다음 주기에 낸다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationReleaser {

    /** 한 번에 내는 줄 수의 상한이다. 남은 줄은 다음 주기에 낸다. */
    static final int BATCH = 100;

    private final NotificationService notifications;
    private final Clock clock;


    @Scheduled(cron = "${assistant.notification.release-cron}")
    public void runScheduled() {
        int released = notifications.releaseDue(clock.instant(), BATCH);
        if (released > 0) {
            log.info("deferred notifications released count={}", released);
        }
    }
}
