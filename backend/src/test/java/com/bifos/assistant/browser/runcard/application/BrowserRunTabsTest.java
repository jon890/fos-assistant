package com.bifos.assistant.browser.runcard.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실행이 다룬 마지막 탭을 언제 적고 지우는지 본다(chat-service-connection 설계의 「PR5 브라우저 카드」, 설계 DECISION3). */
class BrowserRunTabsTest {

    private final Set<Long> waiting = new HashSet<>();
    private final BrowserRunTabs runTabs = new BrowserRunTabs(waiting::contains, Clock.systemUTC());


    @Test
    @DisplayName("같은 루트는 마지막으로 다룬 탭 하나만 두고 빈 사이트는 null 로 둔다")
    void keepsLastTabPerRoot() {
        runTabs.record(10L, 1L, "T1", "a.example.com");
        runTabs.record(10L, 1L, "T2", " ");
        runTabs.record(null, 1L, "T3", "b.example.com");
        runTabs.record(11L, 1L, "", "b.example.com");

        assertThat(runTabs.find(10L)).hasValueSatisfying(tab -> {
            assertThat(tab.tabId()).isEqualTo("T2");
            assertThat(tab.site()).isNull();
        });
        assertThat(runTabs.find(11L)).isEmpty();
    }


    @Test
    @DisplayName("실행이 끝난 뒤 읽을 때 열린 사람 카드가 없으면 지우고, 지운 루트는 다시 적지 못한다")
    void removesEndedRunWithoutCards() {
        runTabs.record(10L, 1L, "T1", "a.example.com");

        runTabs.runEnded(10L);
        assertThat(runTabs.find(10L)).isEmpty();
        runTabs.record(10L, 1L, "T9", "a.example.com");

        assertThat(runTabs.find(10L)).isEmpty();
    }


    @Test
    @DisplayName("열린 사람 카드 때문에 남긴 끝난 루트는 승인한 플러그인 호출이 새 탭을 적을 수 있고, 여전히 끝난 항목이다")
    void updatesKeptEndedRun() {
        runTabs.record(10L, 1L, "T1", "a.example.com");
        waiting.add(10L);
        runTabs.runEnded(10L);

        runTabs.record(10L, 1L, "T2", null);
        assertThat(runTabs.find(10L)).hasValueSatisfying(tab -> assertThat(tab.tabId()).isEqualTo("T2"));

        waiting.remove(10L);
        assertThat(runTabs.find(10L)).isEmpty();
    }


    @Test
    @DisplayName("열린 사람 카드가 있으면 실행이 끝나도 남기고, 카드가 모두 닫힌 뒤 읽으면 지운다")
    void keepsEndedRunWhileCardsOpen() {
        runTabs.record(10L, 1L, "T1", "a.example.com");
        waiting.add(10L);

        runTabs.runEnded(10L);
        assertThat(runTabs.find(10L)).isPresent();

        waiting.remove(10L);
        assertThat(runTabs.find(10L)).isEmpty();
        waiting.add(10L);
        assertThat(runTabs.find(10L)).isEmpty();
    }


    @Test
    @DisplayName("카드를 읽지 못하면 열린 카드가 없는 것으로 보고 지운다")
    void removesWhenCardLookupFails() {
        BrowserRunTabs failing = new BrowserRunTabs(root -> {
            throw new IllegalStateException("db");
        }, Clock.systemUTC());
        failing.record(10L, 1L, "T1", "a.example.com");

        failing.runEnded(10L);

        assertThat(failing.find(10L)).isEmpty();
    }


    @Test
    @DisplayName("루트 수가 상한을 넘으면 가장 오래 적힌 것부터 버린다")
    void boundsEntries() {
        for (long root = 1; root <= BrowserRunTabs.MAX_ENTRIES + 1; root++) {
            runTabs.record(root, 1L, "T", null);
        }

        assertThat(runTabs.size()).isEqualTo(BrowserRunTabs.MAX_ENTRIES);
        assertThat(runTabs.find(1L)).isEmpty();
        assertThat(runTabs.find((long)BrowserRunTabs.MAX_ENTRIES + 1)).isPresent();
    }
}
