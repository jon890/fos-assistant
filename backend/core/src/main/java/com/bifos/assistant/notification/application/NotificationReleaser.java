package com.bifos.assistant.notification.application;

import com.bifos.assistant.notification.application.dto.QuietHoursChanged;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 조용한 시간에 미룬 알림을 그 사용자의 조용한 시간이 끝나면 낸다(알림 설계 「조용한 시간」). 사용자가 조용한 시간을 바꾸면 주기를 기다리지 않고 다시 본다.
 *
 * <p>주기는 {@code assistant.notification.release-cron} 이고 검사에서는 {@code -} 로 끈다. 서버가 꺼져 있던 동안 끝난 줄도 다음 주기에 낸다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationReleaser {

    /** 사용자 한 명에게 한 번에 내는 줄 수의 상한이다. 남은 줄은 다음 주기에 낸다. */
    static final int BATCH = 100;

    private final NotificationService notifications;
    private final Clock clock;
    private final BackgroundTasks background;


    @Scheduled(cron = "${assistant.notification.release-cron}")
    public void runScheduled() {
        int released = notifications.releaseDue(clock.instant(), BATCH);
        if (released > 0) {
            log.info("deferred notifications released count={}", released);
        }
    }


    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQuietHoursChanged(QuietHoursChanged event) {
        background.start("quiet-hours-release-" + event.userId(),
            () -> notifications.releaseDue(event.userId(), clock.instant(), BATCH));
    }
}
