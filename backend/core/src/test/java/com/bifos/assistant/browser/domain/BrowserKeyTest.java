package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserKeyTest {

    @Test
    @DisplayName("같은 사용자라도 맡은 일이 다르면 다른 브라우저다")
    void differsByWork() {
        assertThat(new BrowserKey(7L, "subtask:1")).isEqualTo(new BrowserKey(7L, "subtask:1")).isNotEqualTo(new BrowserKey(7L, "subtask:2"));
    }


    @Test
    @DisplayName("사용자나 맡은 일을 모르면 열쇠를 만들지 못한다")
    void needsUserAndWork() {
        assertThatIllegalArgumentException().isThrownBy(() -> new BrowserKey(null, "turn:1"));
        assertThatIllegalArgumentException().isThrownBy(() -> new BrowserKey(7L, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new BrowserKey(7L, " "));
    }
}
