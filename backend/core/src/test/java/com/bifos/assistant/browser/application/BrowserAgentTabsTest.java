package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 에이전트가 쥔 탭의 판정을 본다. 규칙은 {@code docs/features/browser/browser-cowork/design.md} 의 「PR2 에이전트가 쥔 탭」 이다. */
class BrowserAgentTabsTest {
    private final BrowserAgentTabs tabs = new BrowserAgentTabs();


    @Test
    @DisplayName("같은 창을 쥔 마지막 조작이 끝날 때까지 창과 자손을 보호한다")
    void holdsUntilLastRelease() {
        var first = tabs.hold(1L, "A");
        var last = tabs.hold(1L, "A");
        first.close();
        first.close();
        assertThat(tabs.held(1L, "A")).isTrue();
        assertThat(tabs.heldForScreen(1L, "B", java.util.List.of("A"))).isTrue();
        assertThat(tabs.heldForScreen(1L, "B", null)).isTrue();
        assertThat(tabs.heldForScreen(1L, "B", java.util.List.of())).isFalse();
        last.close();
        assertThat(tabs.direct(1L)).isEmpty();
    }


    @Test
    @DisplayName("사람이 가져가기 전 조작이 늦게 끝나도 새 조작의 보호를 풀지 않는다")
    void ignoresOldRelease() {
        var old = tabs.hold(1L, "A");
        tabs.forget(1L);
        try (var current = tabs.hold(1L, "A")) {
            old.close();
            assertThat(tabs.held(1L, "A")).isTrue();
            assertThat(tabs.held(2L, "A")).isFalse();
        }
    }
}
