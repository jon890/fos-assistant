package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class BrowserLoginHoldSeatTest {

    private static final BrowserKey LOGIN = new BrowserKey(7L, "turn:1");
    private static final BrowserKey SAME_SEAT = new BrowserKey(7L, "turn:2");
    private static final BrowserKey OTHER_SEAT = new BrowserKey(7L, "turn:3");
    private BrowserLoginHold hold;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        BrowserTurns turns = mock(BrowserTurns.class);
        when(turns.seat(LOGIN)).thenReturn(new BrowserSeat(7L, 1));
        when(turns.seat(SAME_SEAT)).thenReturn(new BrowserSeat(7L, 1));
        when(turns.seat(OTHER_SEAT)).thenReturn(new BrowserSeat(7L, 2));
        ObjectProvider<BrowserTurns> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(turns);
        hold = new BrowserLoginHold(provider);
    }


    @Test
    @DisplayName("한 브라우저에서 로그인하는 동안 같은 자리를 쓰는 일은 기다리고, 같은 사람의 다른 브라우저의 일은 기다리지 않는다")
    void loginBlocksOnlyItsOwnSeat() {
        try (BrowserUsageHandle login = hold.hold(LOGIN, 11L, "shop"::equals); BrowserUsageHandle tab = hold.guard(LOGIN, "T1")) {
            assertThat(hold.held(SAME_SEAT)).isTrue();
            assertThat(hold.guarded(SAME_SEAT)).containsExactly("T1");
            assertThat(hold.held(OTHER_SEAT)).isFalse();
            assertThat(hold.guarded(OTHER_SEAT)).isEmpty();
            assertThat(hold.awaitReleased(OTHER_SEAT, Duration.ZERO)).isTrue();
            assertThat(hold.held(7L, "shop")).as("저장한 로그인을 지울 때는 모든 브라우저를 본다").isTrue();
        }
        assertThat(hold.held(SAME_SEAT)).isFalse();
    }
}
