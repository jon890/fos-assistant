package com.bifos.assistant.browser.application.service;

import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.BrowserRoomWait;
import com.bifos.assistant.browser.application.dto.BrowserStopped;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 켜진 브라우저가 많거나 메모리가 모자라 켜지 못한 일을 줄에서 기다리게 하고, 자리가 나면 서버가 대신 켠다(docs/features/browser/browser-per-subtask/design.md 의
 * 「배정과 대기」). 일에게 다시 켜 보라고 하면 그때마다 모델을 부르게 된다.
 *
 * <p>다른 브라우저가 꺼졌을 때 켜 보고, 꺼진 것이 없으면 {@link #RETRY} 마다 한 번만 켜 본다. 한 번에 가장 오래 기다린 일 하나만 켜 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserRoomWaits {

    static final Duration RETRY = Duration.ofSeconds(30);

    private final BrowserTurns turns;
    private final BrowserTurnHolders holders;
    private final UserBrowserRevival browsers;
    private final BackgroundTasks tasks;
    private final Clock clock;
    private final AtomicBoolean trying = new AtomicBoolean();
    /** 브라우저가 꺼진 횟수다. 켜 보는 사이 늘었으면 거절당했어도 바로 한 번 더 켜 본다 */
    private final AtomicLong stops = new AtomicLong();
    /** 꺼진 브라우저가 없어도 다시 켜 볼 시각이다. 기다리는 일이 없으면 {@code null} 이다 */
    private volatile Instant nextTry;


    /** 켤 자리가 없다는 답을 받은 일을 줄로 돌려보낸다. 그 일이 차례를 쥐고 있지 않았으면 비어 있다. */
    public Optional<BrowserTurnAnswer> join(BrowserKey browserKey) {
        Optional<BrowserTurnAnswer> answer = turns.awaitRoom(browserKey);
        if (answer.isPresent() && nextTry == null) {
            nextTry = clock.instant().plus(RETRY);
        }
        return answer;
    }


    @EventListener
    public void onStopped(BrowserStopped event) {
        stops.incrementAndGet();
        if (turns.oldestRoomWait().isPresent()) {
            tryLater();
        }
    }


    @Scheduled(fixedDelayString = "${assistant.browser-seats.room-check-delay:5s}", initialDelayString = "${assistant.browser-seats.room-check-delay:5s}")
    public void retryDue() {
        Instant due = nextTry;
        if (due == null) {
            // 켜 보기가 끝나는 사이에 줄로 돌아온 일은 시각이 지워졌을 수 있다. 여기서 다시 정한다
            nextTry = turns.oldestRoomWait().map(waiting -> clock.instant().plus(RETRY)).orElse(null);
        } else if (!clock.instant().isBefore(due)) {
            tryLater();
        }
    }


    /** 켜기는 준비를 기다리느라 오래 걸려 부른 쪽을 막지 않는다. */
    private void tryLater() {
        if (trying.compareAndSet(false, true)) {
            try {
                tasks.start("browser-room-wait", this::tryWaiting);
            } catch (RuntimeException | Error ex) {
                trying.set(false);
                throw ex;
            }
        }
    }


    private void tryWaiting() {
        try {
            long seen = stops.get();
            Optional<BrowserRoomWait> oldest = oldestAlive();
            while (oldest.isPresent()) {
                if (!start(oldest.get().browserKey())) {
                    if (stops.get() == seen) {
                        nextTry = clock.instant().plus(RETRY);
                        return;
                    }
                    seen = stops.get();
                }
                oldest = oldestAlive();
            }
            nextTry = null;
        } finally {
            trying.set(false);
        }
    }


    /** 켤 자리를 가장 오래 기다린 일이다. 그사이 멈춘 일의 브라우저를 켜지 않도록, 그 사람의 줄에서 끝난 일을 먼저 뺀다. */
    private Optional<BrowserRoomWait> oldestAlive() {
        Optional<BrowserRoomWait> found = turns.oldestRoomWait();
        while (found.isPresent()) {
            turns.refresh(found.get().browserKey().userId());
            Optional<BrowserRoomWait> again = turns.oldestRoomWait();
            if (again.equals(found)) {
                return again;
            }
            found = again;
        }
        return found;
    }


    /** @return 아직도 켤 자리가 없으면 거짓 */
    private boolean start(BrowserKey browserKey) {
        try {
            // 대화를 지운 하위 작업은 켜지 않고 차례만 준다. 다시 시작하는 쪽이 지운 대화를 보고 실행 없이 끝내며 줄에서 빠진다
            if (!holders.endsWithoutBrowser(browserKey.userId(), browserKey.work())) {
                browsers.ensureReachable(browserKey);
            }
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                return false;
            }
            log.warn("waiting browser start failed userId={} code={}", browserKey.userId(), ex.code());
        } catch (RuntimeException ex) {
            log.warn("waiting browser start failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        }
        turns.roomFound(browserKey);
        return true;
    }
}
