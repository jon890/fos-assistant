package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.domain.PublicSiteDisplay;
import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.PublicLoginSiteDisplay;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class SiteDisplayRefreshTest {
    @Test
    @DisplayName("네 카드가 공개 표시를 확인하는 동안 다섯 번째 카드는 확인을 기다리지 않고 계속 연다")
    void skipsFifthConcurrentRefresh() throws Exception {
        var refresh = new SiteDisplayRefresh(mock(PublicLoginSiteDisplay.class), mock(BrowserLoginSiteDisplayRepository.class),
            mock(TransactionTemplate.class), Clock.systemUTC(), new VirtualThreadBackgroundTasks());
        var release = new CountDownLatch(1);
        var extra = new AtomicBoolean();
        var waiting = IntStream.range(0, 4)
            .mapToObj(slot -> refresh.start("example.com", "id.example.com", () -> waitForRelease(release)))
            .toArray(CompletableFuture<?>[]::new);

        try {
            var skipped = refresh.start("example.com", "id.example.com", () -> {
                extra.set(true);
                return Optional.empty();
            });
            assertThat(skipped).isCompleted();
            assertThat(extra).isFalse();
        } finally {
            release.countDown();
            CompletableFuture.allOf(waiting).get(5, TimeUnit.SECONDS);
        }
    }


    @Test
    @DisplayName("공개 확인 제한을 지난 응답은 읽기가 끝나더라도 공용 표시에 저장하지 않는다")
    void dropsConfirmationAfterDeadline() throws Exception {
        var publicDisplay = mock(PublicLoginSiteDisplay.class);
        var repository = mock(BrowserLoginSiteDisplayRepository.class);
        var transactions = mock(TransactionTemplate.class);
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var worker = new CompletableFuture<Thread>();
        when(publicDisplay.confirm(any(), any(), any(), any())).thenAnswer(call -> {
            worker.complete(Thread.currentThread());
            arrived.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return new PublicSiteDisplay("늦게 도착한 이름", null);
        });
        var refresh = new SiteDisplayRefresh(publicDisplay, repository, transactions, Clock.systemUTC(), new VirtualThreadBackgroundTasks());
        var result = refresh.start("example.com", "id.example.com", () -> Optional.of(new SiteDisplayCandidate("이름", List.of())));

        try {
            assertThat(arrived.await(2, TimeUnit.SECONDS)).isTrue();
            result.get(8, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
        Thread completed = worker.get(5, TimeUnit.SECONDS);
        completed.join(TimeUnit.SECONDS.toMillis(5));
        assertThat(completed.isAlive()).isFalse();
        verifyNoInteractions(transactions, repository);
    }


    private static Optional<SiteDisplayCandidate> waitForRelease(CountDownLatch release) {
        try {
            release.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }
}
