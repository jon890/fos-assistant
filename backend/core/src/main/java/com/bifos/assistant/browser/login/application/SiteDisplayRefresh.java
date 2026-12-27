package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.PublicSiteDisplay;
import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
import com.bifos.assistant.browser.login.infra.PublicLoginSiteDisplay;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 카드가 바깥 자료를 오래 기다리지 않게 별도 실행에서 확인하고 공용 표시를 갱신한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SiteDisplayRefresh {

    private static final int MAX_ACTIVE = 4;
    private static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(3);
    /** 같은 호스트를 다시 확인하기까지의 간격이다. 카드를 열어 두면 웹이 몇 초마다 상태를 읽으므로 그때마다 바깥을 읽지 않는다. */
    static final Duration REREAD = Duration.ofMinutes(10);
    public static final long CARD_WAIT_MILLIS = 750;

    private final PublicLoginSiteDisplay publicDisplay;
    private final BrowserLoginSiteDisplayRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final BackgroundTasks tasks;
    private final Semaphore slots = new Semaphore(MAX_ACTIVE);
    private final Map<String, Instant> startedAt = new ConcurrentHashMap<>();


    /**
     * 후보를 읽거나 저장하는 동안 로그인 락과 다른 트랜잭션은 쥐고 있지 않는다. 같은 호스트를 {@link #REREAD} 안에 시작했으면 결과와 상관없이 다시 읽지 않고
     * 끝난 값을 준다. 동시 작업 상한 때문에 건너뛴 것은 시작으로 치지 않는다.
     */
    public CompletableFuture<Void> start(String site, String host, Supplier<Optional<SiteDisplayCandidate>> candidates) {
        if (!slots.tryAcquire()) {
            return CompletableFuture.completedFuture(null);
        }
        Instant readAt = clock.instant();
        if (!claim(host, readAt)) {
            slots.release();
            return CompletableFuture.completedFuture(null);
        }
        long deadline = System.nanoTime() + MAX_NANOS;
        var cancellation = new SocketCancellation();
        var result = new CompletableFuture<Void>();
        try {
            Thread worker = tasks.start("login-site-display", () -> {
                try {
                    refresh(site, host, candidates, readAt, cancellation, deadline);
                    result.complete(null);
                } catch (RuntimeException unavailable) {
                    result.completeExceptionally(unavailable);
                }
            });
            return result.orTimeout(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                .exceptionally(error -> {
                    cancellation.close();
                    if (worker != Thread.currentThread()) {
                        worker.interrupt();
                    }
                    log.info("login site display unconfirmed host={} reason={}", host, error instanceof TimeoutException ? "timeout" : "refresh");
                    return null;
                });
        } catch (RuntimeException stopped) {
            startedAt.remove(host, readAt);
            slots.release();
            return CompletableFuture.completedFuture(null);
        }
    }


    private boolean claim(String host, Instant now) {
        startedAt.values().removeIf(at -> !at.plus(REREAD).isAfter(now));
        return startedAt.putIfAbsent(host, now) == null;
    }


    private void refresh(String site, String host, Supplier<Optional<SiteDisplayCandidate>> source, Instant readAt,
        SocketCancellation cancellation, long deadline) {
        try {
            if (expired(deadline)) {
                return;
            }
            Optional<SiteDisplayCandidate> candidate = source.get();
            if (candidate.isEmpty()) {
                log.debug("login site display unconfirmed host={} reason=candidate_missing", host);
                return;
            }
            Optional<PublicSiteDisplay> display = candidate
                .filter(ignored -> !expired(deadline))
                .map(found -> publicDisplay.confirm(site, host, found, cancellation))
                .filter(value -> value.name() != null || value.png() != null);
            if (!expired(deadline)) {
                display.ifPresent(value -> store(site, host, readAt, value, deadline));
            }
        } finally {
            cancellation.close();
            slots.release();
        }
    }


    private void store(String site, String host, Instant readAt, PublicSiteDisplay display, long deadline) {
        transactions.executeWithoutResult(status -> {
            if (expired(deadline)) {
                return;
            }
            if (display.name() != null) {
                repository.rememberName(site, host, display.name(), readAt);
            }
            if (display.png() != null) {
                repository.rememberIcon(site, host, display.png(), readAt);
            }
            if (expired(deadline)) {
                status.setRollbackOnly();
            }
        });
    }


    private static boolean expired(long deadline) {
        return System.nanoTime() - deadline >= 0;
    }
}
