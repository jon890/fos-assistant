package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사람이 카드로 넘겨받는 순간 열린 중계와 도는 조작을 멈추는 등록부를 본다. */
class BrowserHumanStopsTest {

    private final BrowserHumanStops stops = new BrowserHumanStops();


    @Test
    @DisplayName("멈추면 그 브라우저에 등록한 것만 부르고, 핸들을 닫은 등록과 다른 브라우저의 등록은 부르지 않는다")
    void stopsOnlyThatBrowsersOpenWatches() {
        AtomicInteger open = new AtomicInteger();
        AtomicInteger gone = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();
        stops.watch(1L, open::incrementAndGet);
        BrowserUsageHandle closed = stops.watch(1L, gone::incrementAndGet);
        stops.watch(2L, other::incrementAndGet);
        closed.close();

        stops.stopAll(1L);

        assertThat(open).hasValue(1);
        assertThat(gone).hasValue(0);
        assertThat(other).hasValue(0);
    }


    @Test
    @DisplayName("하나를 멈추다 실패해도 나머지를 마저 멈춘다")
    void oneFailureDoesNotKeepOthersRunning() {
        AtomicInteger stopped = new AtomicInteger();
        stops.watch(1L, () -> {
            stopped.incrementAndGet();
            throw new IllegalStateException("gone");
        });
        stops.watch(1L, () -> {
            stopped.incrementAndGet();
            throw new IllegalStateException("gone");
        });

        stops.stopAll(1L);

        assertThat(stopped).hasValue(2);
    }
}
