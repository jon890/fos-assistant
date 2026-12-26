package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 카드 조작과 수명 정리가 같은 사용자의 브라우저를 동시에 다루지 않는지 본다. */
class LoginCardGateExpiryTest {

    @Test
    @DisplayName("원격 화면에서 입력을 보내는 중에는 정리를 미루고 정리 중에는 새 입력을 거절한다")
    void remoteInputExcludesExpiry() {
        var gate = new LoginCardGate();
        assertThat(gate.reserveInput(1L)).isTrue();
        assertThat(gate.enterExpiry(1L)).isFalse();
        gate.leaveCard(1L);
        assertThat(gate.enterExpiry(1L)).isTrue();
        assertThat(gate.reserveInput(1L)).isFalse();
        assertThat(gate.reserveInput(2L)).isTrue();
    }


    @Test
    @DisplayName("수명 정리가 자리를 잡으면 새 로그인 카드 조작은 정리가 끝날 때까지 기다린다")
    void blocksCardWhileExpiryRuns() {
        LoginCardGate gate = new LoginCardGate();

        assertThat(gate.enterExpiry(7L)).isTrue();
        assertThat(gate.enterCard(7L)).isFalse();

        gate.leaveExpiry(7L);

        assertThat(gate.enterCard(7L)).isTrue();
    }


    @Test
    @DisplayName("진행 중인 로그인 카드 조작이 있으면 수명 정리는 다음 점검으로 미룬다")
    void keepsRunningCardInput() {
        LoginCardGate gate = new LoginCardGate();
        assertThat(gate.enterCard(7L)).isTrue();

        assertThat(gate.enterExpiry(7L)).isFalse();
    }
}
