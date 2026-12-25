package com.bifos.assistant.browser.domain;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용자마다 자원 부족 신호를 세어 되살리기를 멈추는 규칙을 본다. */
class BrowserStrainTest {

    private static final Long USER = 7L;
    private static final Long OTHER = 8L;

    private Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final BrowserStrain strain = new BrowserStrain();


    private void advance(Duration duration) {
        now = now.plus(duration);
    }


    @Test
    @DisplayName("신호가 없는 사용자는 되살릴 수 있다")
    void allowsFirstRevival() {
        assertThat(strain.revivalRefusal(browser(USER), now)).isEmpty();
    }


    @Test
    @DisplayName("되살린 지 1분이 안 됐으면 다시 되살리지 않고, 1분이 지나면 되살린다")
    void keepsGapBetweenRevivals() {
        strain.revived(browser(USER), now);
        advance(Duration.ofSeconds(30));
        assertThat(strain.revivalRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.REVIVAL_GAP);

        advance(Duration.ofSeconds(31));
        assertThat(strain.revivalRefusal(browser(USER), now)).isEmpty();
    }


    @Test
    @DisplayName("10분 안에 두 번 되살렸으면 멈추고, 멈춘 동안은 10분 창이 지나기 전까지 계속 거절한다")
    void pausesAfterRevivalLimit() {
        strain.revived(browser(USER), now);
        advance(Duration.ofMinutes(2));
        strain.revived(browser(USER), now);
        advance(Duration.ofMinutes(2));

        assertThat(strain.revivalRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.REVIVAL_LIMIT);
        advance(Duration.ofMinutes(9));
        assertThat(strain.revivalRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.PAUSED);
        advance(Duration.ofMinutes(2));
        assertThat(strain.revivalRefusal(browser(USER), now)).isEmpty();
    }


    @Test
    @DisplayName("탭 종료와 연결 끊김이 쌓여 신호 합이 상한이면 한 번도 되살리지 않았어도 멈춘다")
    void pausesAfterSignalLimit() {
        strain.crashed(browser(USER), now);
        strain.dropped(browser(USER), now);
        strain.dropped(browser(USER), now);
        assertThat(strain.revivalRefusal(browser(USER), now)).isEmpty();

        strain.crashed(browser(USER), now);
        assertThat(strain.revivalRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.SIGNAL_LIMIT);
    }


    @Test
    @DisplayName("탭 종료가 5분 안에 두 번 나면 연달아 난 것으로 보고, 간격이 길면 아니다")
    void detectsCrashStreak() {
        assertThat(strain.crashed(browser(USER), now)).isFalse();
        advance(Duration.ofMinutes(6));
        assertThat(strain.crashed(browser(USER), now)).isFalse();
        advance(Duration.ofMinutes(1));
        assertThat(strain.crashed(browser(USER), now)).isTrue();
    }


    @Test
    @DisplayName("한 사용자의 신호는 다른 사용자의 되살리기를 막지 않는다")
    void separatesUsers() {
        strain.revived(browser(USER), now);
        strain.revived(browser(USER), now);

        assertThat(strain.revivalRefusal(browser(USER), now)).isPresent();
        assertThat(strain.revivalRefusal(browser(OTHER), now)).isEmpty();
    }


    @Test
    @DisplayName("서비스가 죽어 끝난 브라우저를 다시 켤 때의 판정은 앞 되살리기와의 1분 간격을 보지 않는다")
    void limitRefusalIgnoresGap() {
        strain.revived(browser(USER), now);
        advance(Duration.ofSeconds(1));

        assertThat(strain.revivalRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.REVIVAL_GAP);
        assertThat(strain.limitRefusal(browser(USER), now)).isEmpty();
        assertThat(strain.limitRefusal(browser(OTHER), now)).as("신호가 없는 사용자").isEmpty();
    }


    @Test
    @DisplayName("서비스가 죽어 끝난 브라우저를 다시 켤 때의 판정도 10분 안 두 번의 상한과 멈춘 동안은 본다")
    void limitRefusalKeepsLimitAndPause() {
        strain.revived(browser(USER), now);
        advance(Duration.ofSeconds(1));
        strain.revived(browser(USER), now);

        assertThat(strain.limitRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.REVIVAL_LIMIT);
        advance(Duration.ofMinutes(9));
        assertThat(strain.limitRefusal(browser(USER), now)).contains(BrowserStrain.Refusal.PAUSED);
        advance(Duration.ofMinutes(2));
        assertThat(strain.limitRefusal(browser(USER), now)).isEmpty();
    }
}
