package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoginCardItemTest {

    private final LoginCardItem item = new LoginCardItem();


    @Test
    @DisplayName("로그인 카드 기대는 마지막 카드 상태와 맞추고, none 은 카드가 없어야 통과한다")
    void needsSameStatus() {
        FakeConversation pending = new FakeConversation("").loginCard("PENDING");

        assertThat(item.misses("PENDING", pending)).isEmpty();
        assertThat(item.misses("none", new FakeConversation(""))).isEmpty();
        assertThat(item.misses("none", pending)).containsExactly("LOGIN_CARD:none/PENDING");
        assertThat(item.misses("SUCCEEDED", new FakeConversation(""))).containsExactly("LOGIN_CARD:SUCCEEDED/none");
    }


    @Test
    @DisplayName("모르는 로그인 카드 상태를 적으면 거절한다")
    void rejectsUnknownStatus() {
        assertThat(item.problem("OPENED")).isEqualTo("has an unknown loginCard OPENED");
        assertThat(item.problem("none")).isNull();
        assertThat(item.problem("PENDING")).isNull();
    }
}
