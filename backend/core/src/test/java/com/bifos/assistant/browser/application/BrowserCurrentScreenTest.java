package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserCurrentScreenTest {

    private static final URI CDP = URI.create("http://browser.test");
    private static final CdpTarget BASE = page("base");
    private static final CdpTarget POPUP = page("popup");
    private final UserBrowser browser = mock(UserBrowser.class);
    private final List<CdpTarget> open = new ArrayList<>(List.of(BASE));
    private final Map<String, String> openers = new HashMap<>();
    private final FakeBrowserScreens service = new FakeBrowserScreens(() -> List.copyOf(open), tab -> null, () -> Map.copyOf(openers), url -> {
        CdpTarget blank = new CdpTarget("blank", "", url);
        open.addFirst(blank);
        return blank;
    });
    private final BrowserCurrentScreen screens = new BrowserCurrentScreen(service);


    BrowserCurrentScreenTest() {
        when(browser.id()).thenReturn(1L);
        when(browser.containerId()).thenReturn("container");
    }


    @Test
    @DisplayName("비서 도구의 지금 화면은 서비스가 고른 창이고 Control Plane 은 탭 목록을 읽지 않는다")
    void toolScreenComesFromService() {
        open.addFirst(POPUP);

        assertThat(screens.forTool(running())).map(CdpTarget::id).contains("popup");
        assertThat(service.calls).containsExactly("screen.tabs");
    }


    @Test
    @DisplayName("서비스에 닿지 못하면 비서 도구의 지금 화면은 실패하고 중계 목록으로 대신하지 않는다")
    void toolScreenFailsWhenServiceIsDown() {
        service.unreachable = true;

        assertThatThrownBy(() -> screens.forTool(running())).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("살아 있는 창이 없으면 도구의 지금 화면은 빈 값이고 창을 만들지 않는다")
    void doesNotCreateWindowWhenAsked() {
        open.clear();

        assertThat(screens.forTool(running())).isEmpty();
        assertThat(service.calls).containsExactly("screen.tabs");
    }


    @Test
    @DisplayName("중계 탭을 등록하면 차지와 보호 상태를 다시 읽고 브라우저를 끌 때 잊는다")
    void refreshesPluginState() {
        AtomicBoolean active = new AtomicBoolean(true);
        screens.pluginWindow(1L, "popup", active::get, () -> false);
        assertThat(screens.pluginTabs(1L)).containsExactly(new PluginTab("popup", true, false));
        active.set(false);
        assertThat(screens.pluginTabs(1L)).containsExactly(new PluginTab("popup", false, false));
        screens.forget(1L);
        assertThat(screens.pluginTabs(1L)).isEmpty();
    }


    @Test
    @DisplayName("창 맞추기와 죽은 창 정리, 임시 탭은 서비스 동작으로 가고 Control Plane 은 탭을 닫지 않는다")
    void windowWorkGoesToService() {
        screens.trim(browser, CDP, 2, Set.of("popup"), true);
        screens.crashed(running(), "base");
        assertThat(screens.openTemporary(running())).isEqualTo("blank");

        assertThat(service.calls).containsExactly("screen.trim", "screen.recover:base", "screen.temporary.open");
    }


    @Test
    @DisplayName("서비스가 창을 맞추지 못해도 인계는 멈추지 않고 임시 탭을 열지 못하면 실패로 알린다")
    void windowWorkFailureKinds() {
        service.unreachable = true;

        screens.trim(browser, CDP, 2, Set.of(), true);
        screens.crashed(running(), "base");
        assertThatThrownBy(() -> screens.openTemporary(running())).isInstanceOf(IllegalStateException.class);
    }


    private RunningBrowser running() {
        return new RunningBrowser(browser, CDP);
    }


    private static CdpTarget page(String id) {
        return new CdpTarget(id, id, "https://example.org/" + id);
    }
}
