package com.bifos.assistant.browser.application;

import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 잠금의 수를 센다(docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 탭과 잠금」). */
@DisplayName("로그인 잠금")
class BrowserLoginHoldTest {

    private static final Long OWNER = 7L;
    private static final Long BROWSER = 11L;


    @Test
    @DisplayName("잠금이 없으면 바로, 기다리는 사이 놓이면 그때 참이고, 상한까지 쥐고 있으면 거짓이다")
    void awaitsRelease() throws Exception {
        BrowserLoginHold hold = BrowserHolds.login();
        assertThat(hold.awaitReleased(BrowserKeys.browser(OWNER), Duration.ZERO)).isTrue();

        BrowserUsageHandle held = hold.hold(BrowserKeys.browser(OWNER), BROWSER);
        assertThat(hold.awaitReleased(BrowserKeys.browser(OWNER), Duration.ofMillis(150))).as("상한까지 쥐고 있다").isFalse();

        Thread release = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            held.close();
        });
        assertThat(hold.awaitReleased(BrowserKeys.browser(OWNER), Duration.ofSeconds(5))).isTrue();
        release.join();
    }


    @Test
    @DisplayName("겹쳐 잡은 잠금은 모두 놓아야 풀리고, 같은 핸들을 두 번 닫아도 한 번만 센다")
    void countsOverlappingHolds() {
        BrowserLoginHold hold = BrowserHolds.login();
        BrowserUsageHandle first = hold.hold(BrowserKeys.browser(OWNER), BROWSER);
        BrowserUsageHandle second = hold.hold(BrowserKeys.browser(OWNER), BROWSER);

        first.close();
        first.close();
        assertThat(hold.held(BrowserKeys.browser(OWNER))).isTrue();

        second.close();
        assertThat(hold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @Test
    @DisplayName("마지막 잠금을 놓는 것과 새로 잡는 것이 엇갈려도 새 잠금이 남는다")
    void newHoldSurvivesConcurrentRelease() throws Exception {
        BrowserLoginHold hold = BrowserHolds.login();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 2_000; i++) {
                BrowserUsageHandle old = hold.hold(BrowserKeys.browser(OWNER), BROWSER);
                CyclicBarrier start = new CyclicBarrier(2);
                Future<?> release = pool.submit(() -> {
                    start.await();
                    old.close();
                    return null;
                });
                Future<BrowserUsageHandle> acquire = pool.submit(() -> {
                    start.await();
                    return hold.hold(BrowserKeys.browser(OWNER), BROWSER);
                });
                release.get(5, TimeUnit.SECONDS);
                BrowserUsageHandle fresh = acquire.get(5, TimeUnit.SECONDS);

                assertThat(hold.held(BrowserKeys.browser(OWNER))).as("반복 %d", i).isTrue();
                fresh.close();
                assertThat(hold.held(BrowserKeys.browser(OWNER))).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("한 사람의 브라우저가 하나인 동안은 한 일이 로그인을 넣으면 같은 사람의 다른 일도 기다리고, 다른 사람의 일은 기다리지 않는다")
    void worksOfOneUserShareTheHold() {
        BrowserLoginHold hold = BrowserHolds.login();

        BrowserUsageHandle held = hold.hold(BrowserKeys.browser(OWNER, "turn:1"), BROWSER);
        BrowserUsageHandle guard = hold.guard(BrowserKeys.browser(OWNER, "turn:1"), "LOGIN");

        assertThat(hold.held(BrowserKeys.browser(OWNER, "subtask:2"))).isTrue();
        assertThat(hold.guarded(BrowserKeys.browser(OWNER, "subtask:2"))).containsExactly("LOGIN");
        assertThat(hold.held(BrowserKeys.browser(OWNER + 1, "turn:1"))).isFalse();

        guard.close();
        held.close();
        assertThat(hold.held(BrowserKeys.browser(OWNER, "subtask:2"))).isFalse();
        assertThat(hold.guarded(BrowserKeys.browser(OWNER, "subtask:2"))).isEmpty();
    }


    @Test
    @DisplayName("한 브라우저에서 로그인하는 동안 같은 자리를 쓰는 일은 기다리고, 같은 사람의 다른 브라우저의 일은 기다리지 않는다")
    void loginBlocksOnlyItsOwnSeat() {
        BrowserKey loginWork = new BrowserKey(OWNER, "turn:1");
        BrowserKey sameSeat = new BrowserKey(OWNER, "turn:2");
        BrowserKey otherSeat = new BrowserKey(OWNER, "turn:3");
        BrowserLoginHold hold = BrowserHolds.login(key -> new BrowserSeat(key.userId(), key.equals(otherSeat) ? 2 : 1));
        try (BrowserUsageHandle login = hold.hold(loginWork, 11L, "shop"::equals); BrowserUsageHandle tab = hold.guard(loginWork, "T1")) {
            assertThat(hold.held(sameSeat)).isTrue();
            assertThat(hold.guarded(sameSeat)).containsExactly("T1");
            assertThat(hold.held(otherSeat)).isFalse();
            assertThat(hold.guarded(otherSeat)).isEmpty();
            assertThat(hold.awaitReleased(otherSeat, Duration.ZERO)).isTrue();
            assertThat(hold.held(7L, "shop")).as("저장한 로그인을 지울 때는 모든 브라우저를 본다").isTrue();
        }
        assertThat(hold.held(sameSeat)).isFalse();
    }


    @Test
    @DisplayName("작업이 배정받은 자리가 없으면 첫 자리의 로그인 탭을 잠그지 않는다")
    void refusesLoginWithoutAnAssignedSeat() {
        BrowserKey missing = new BrowserKey(OWNER, "turn:missing");
        BrowserSeatMap seats = mock(BrowserSeatMap.class);
        when(seats.assignedSeat(missing)).thenReturn(Optional.empty());
        BrowserLoginHold holds = BrowserHolds.login(seats);

        assertThatThrownBy(() -> holds.hold(missing, BROWSER))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_NOT_FOUND));
        verify(seats, never()).seat(missing);
    }
}
