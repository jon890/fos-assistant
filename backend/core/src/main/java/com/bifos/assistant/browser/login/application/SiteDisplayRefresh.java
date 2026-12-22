package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.PublicLoginSiteDisplay;
import com.bifos.assistant.browser.login.infra.PublicLoginSiteDisplay.Candidate;
import com.bifos.assistant.browser.login.infra.PublicLoginSiteDisplay.Display;
import com.bifos.assistant.shared.net.SocketCancellation;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 카드가 바깥 자료를 오래 기다리지 않게 별도 실행에서 확인하고 공용 표시를 갱신한다. */
@Service
@RequiredArgsConstructor
public class SiteDisplayRefresh {

    private static final int MAX_ACTIVE = 4;
    private static final long MAX_SECONDS = 3;
    public static final long CARD_WAIT_MILLIS = 750;

    private final PublicLoginSiteDisplay publicDisplay;
    private final BrowserLoginSiteDisplayRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Semaphore slots = new Semaphore(MAX_ACTIVE);
    private final ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor();


    /** 후보를 읽거나 저장하는 동안 로그인 락과 다른 트랜잭션은 쥐고 있지 않는다. */
    public CompletableFuture<Optional<Display>> start(String site, String host, Supplier<Optional<Candidate>> candidates) {
        if (!slots.tryAcquire()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        Instant readAt = clock.instant();
        var cancellation = new SocketCancellation();
        var timedOut = new AtomicBoolean();
        var worker = new AtomicReference<Thread>();
        var result = new CompletableFuture<Optional<Display>>();
        try {
            tasks.execute(() -> {
                worker.set(Thread.currentThread());
                try {
                    result.complete(refresh(site, host, candidates, readAt, cancellation, timedOut));
                } catch (RuntimeException unavailable) {
                    result.completeExceptionally(unavailable);
                } finally {
                    worker.set(null);
                }
            });
            return result.orTimeout(MAX_SECONDS, TimeUnit.SECONDS)
                .exceptionally(error -> {
                    timedOut.set(true);
                    cancellation.close();
                    Thread running = worker.get();
                    if (running != null && running != Thread.currentThread()) {
                        running.interrupt();
                    }
                    return Optional.empty();
                });
        } catch (RejectedExecutionException stopped) {
            slots.release();
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }


    private Optional<Display> refresh(String site, String host, Supplier<Optional<Candidate>> source, Instant readAt,
        SocketCancellation cancellation, AtomicBoolean timedOut) {
        try {
            if (timedOut.get()) {
                return Optional.empty();
            }
            Optional<Display> display = source.get()
                .filter(ignored -> !timedOut.get())
                .map(candidate -> publicDisplay.confirm(site, host, candidate, cancellation))
                .filter(value -> value.name() != null || value.png() != null);
            if (timedOut.get()) {
                return Optional.empty();
            }
            display.ifPresent(value -> store(site, readAt, value));
            return display;
        } finally {
            cancellation.close();
            slots.release();
        }
    }


    private void store(String site, Instant readAt, Display display) {
        transactions.executeWithoutResult(status -> {
            if (display.name() != null) {
                repository.rememberName(site, display.name(), readAt);
            }
            if (display.png() != null) {
                repository.rememberIcon(site, display.png(), readAt);
            }
        });
    }


    @PreDestroy
    void stop() {
        tasks.shutdownNow();
    }
}
