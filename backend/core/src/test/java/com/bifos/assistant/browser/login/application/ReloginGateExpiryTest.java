package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 카드 조작과 수명 정리가 같은 사용자의 브라우저를 동시에 다루지 않는지 본다. */
class ReloginGateExpiryTest {

    @Test
    @DisplayName("원격 화면에서 입력을 보내는 중에는 정리를 미루고 정리 중에는 새 입력을 거절한다")
    void remoteInputExcludesExpiry() {
        var gate = new ReloginGate();
        assertThat(gate.reserveInput(browser(1L))).isTrue();
        assertThat(gate.enterExpiry(browser(1L))).isFalse();
        gate.leaveCard(browser(1L));
        assertThat(gate.enterExpiry(browser(1L))).isTrue();
        assertThat(gate.reserveInput(browser(1L))).isFalse();
        assertThat(gate.reserveInput(browser(2L))).isTrue();
    }


    @Test
    @DisplayName("수명 정리가 자리를 잡으면 새 로그인 카드 조작은 정리가 끝날 때까지 기다린다")
    void blocksCardWhileExpiryRuns() {
        ReloginGate gate = new ReloginGate();

        assertThat(gate.enterExpiry(browser(7L))).isTrue();
        assertThat(gate.enterCard(browser(7L))).isFalse();

        gate.leaveExpiry(browser(7L));

        assertThat(gate.enterCard(browser(7L))).isTrue();
    }


    @Test
    @DisplayName("진행 중인 로그인 카드 조작이 있으면 수명 정리는 다음 점검으로 미룬다")
    void keepsRunningCardInput() {
        ReloginGate gate = new ReloginGate();
        assertThat(gate.enterCard(browser(7L))).isTrue();

        assertThat(gate.enterExpiry(browser(7L))).isFalse();
    }
}
