package com.bifos.assistant.browser.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.testsupport.FakeCdpTargets;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 켠 직후 「이전 세션 이어서 열기」 가 되살린 탭을 닫고 빈 탭 하나만 남기는지 본다. */
class RestoredTabCleanupTest {

    private static final URI CDP = URI.create("http://cdp.test:9222");

    private final FakeCdpTargets targets = new FakeCdpTargets();
    private final List<Integer> rounds = new ArrayList<>();
    private RestoredTabCleanup cleanup;


    @BeforeEach
    void setUp() {
        cleanup = new RestoredTabCleanup(targets);
        cleanup.pause = gap -> rounds.add(targets.pages.size());
    }


    @Test
    @DisplayName("복원된 탭 여럿과 빈 탭이 있으면 빈 탭 하나만 남기고 나머지를 닫는다")
    void closesRestoredTabsKeepingBlank() {
        targets.pages.add(new CdpTarget("R1", "", "https://shop.example/a"));
        targets.pages.add(new CdpTarget("B1", "", "about:blank"));
        targets.pages.add(new CdpTarget("R2", "", "https://news.example/b"));

        cleanup.trim(1L, CDP);

        assertThat(targets.pages).extracting(CdpTarget::id).containsExactly("B1");
        assertThat(targets.closed).containsExactlyInAnyOrder("R1", "R2");
        assertThat(targets.created).isEmpty();
    }


    @Test
    @DisplayName("빈 탭이 없으면 빈 탭을 하나 열고 복원된 탭을 모두 닫아 탭이 없는 브라우저가 되지 않는다")
    void opensBlankWhenMissing() {
        targets.pages.add(new CdpTarget("R1", "", "https://shop.example/a"));

        cleanup.trim(1L, CDP);

        assertThat(targets.created).containsExactly("about:blank");
        assertThat(targets.pages).extracting(CdpTarget::url).containsExactly("about:blank");
    }


    @Test
    @DisplayName("CDP 가 답한 뒤에 늦게 복원된 탭도 다음 확인에서 닫는다")
    void closesLateRestoredTabs() {
        targets.pages.add(new CdpTarget("B1", "", "about:blank"));
        cleanup.pause = gap -> {
            if (rounds.isEmpty()) {
                targets.pages.add(new CdpTarget("R9", "", "https://late.example/"));
            }
            rounds.add(targets.pages.size());
        };

        cleanup.trim(1L, CDP);

        assertThat(rounds).hasSize(RestoredTabCleanup.ROUNDS - 1);
        assertThat(targets.closed).containsExactly("R9");
        assertThat(targets.pages).extracting(CdpTarget::id).containsExactly("B1");
    }


    @Test
    @DisplayName("탭을 닫다 실패해도 던지지 않아 브라우저 켜기를 막지 않는다")
    void failureDoesNotBreakStart() {
        CdpTargets failing = mock(CdpTargets.class);
        when(failing.list(CDP)).thenThrow(new IllegalStateException("cdp list failed"));
        RestoredTabCleanup broken = new RestoredTabCleanup(failing);

        assertThatCode(() -> broken.trim(1L, CDP)).doesNotThrowAnyException();
    }
}
