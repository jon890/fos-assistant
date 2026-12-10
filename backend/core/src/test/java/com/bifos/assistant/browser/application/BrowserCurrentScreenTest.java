package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class BrowserCurrentScreenTest {

    private static final URI CDP = URI.create("http://browser.test");
    private static final CdpTarget BASE = page("base");
    private static final CdpTarget POPUP = page("popup");
    private static final CdpTarget CHILD = page("child");
    private final CdpTargets targets = mock(CdpTargets.class);
    private final CdpConnector connector = mock(CdpConnector.class);
    private final BrowserCurrentScreen screens = new BrowserCurrentScreen(targets, connector);


    @Test
    @DisplayName("도구가 붙기 전에 팝업이 닫히면 남은 바탕 창을 다시 고른다")
    void selectsAgainWhenPopupDisappears() {
        when(targets.list(CDP)).thenReturn(List.of(POPUP, BASE), List.of(BASE));
        assertThat(screens.forTool(1L, CDP)).contains(BASE);
    }


    @Test
    @DisplayName("바탕 화면만 있으면 딸린 창이 아니고, 팝업이 뜨면 딸린 창이며, 닫히면 다시 바탕 화면이다")
    void tellsAttachedWindow() {
        when(targets.list(CDP)).thenReturn(List.of(BASE), List.of(POPUP, BASE), List.of(BASE));
        assertThat(screens.snapshot(1L, CDP).attached()).isFalse();
        var popup = screens.snapshot(1L, CDP);
        assertThat(popup.current()).isEqualTo(POPUP);
        assertThat(popup.attached()).isTrue();
        assertThat(screens.snapshot(1L, CDP).attached()).isFalse();
    }


    @Test
    @DisplayName("죽은 팝업은 닫고 바탕 창이 죽으면 빈 창을 만든 뒤 닫는다")
    void recoversOnlyCrashedPage() {
        when(targets.list(CDP)).thenReturn(List.of(BASE), List.of(POPUP, BASE), List.of(BASE));
        screens.current(1L, CDP);
        screens.current(1L, CDP);
        screens.crashed(1L, CDP, POPUP.id());
        Mockito.verify(targets).close(CDP, POPUP.id());
        when(targets.create(CDP, "about:blank")).thenReturn(CHILD);
        screens.crashed(1L, CDP, BASE.id());
        var order = Mockito.inOrder(targets);
        order.verify(targets).create(CDP, "about:blank");
        order.verify(targets).close(CDP, BASE.id());
    }


    @Test
    @DisplayName("팝업을 한꺼번에 발견해도 자식 창을 먼저 보여 주고 닫히면 앞 창으로 돌아온다")
    void followsNestedPopup() {
        when(targets.list(CDP)).thenReturn(List.of(BASE), List.of(POPUP, CHILD, BASE), List.of(CHILD, BASE, POPUP), List.of(POPUP, BASE));
        when(connector.openers(CDP)).thenReturn(Map.of("popup", "base", "child", "popup"));

        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
        assertThat(screens.current(1L, CDP)).isEqualTo(CHILD);
        assertThat(screens.current(1L, CDP)).isEqualTo(CHILD);
        assertThat(screens.current(1L, CDP)).isEqualTo(POPUP);
    }


    @Test
    @DisplayName("문서 읽기용 임시 창만 남으면 빈 화면을 열고 임시 창은 지금 화면에서 제외한다")
    void hidesTemporaryPage() {
        when(targets.create(CDP, "about:blank")).thenReturn(POPUP, BASE);
        assertThat(screens.openTemporary(1L, CDP)).isEqualTo(POPUP.id());
        when(targets.list(CDP)).thenReturn(List.of(POPUP), List.of(POPUP, BASE));
        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
    }


    @Test
    @DisplayName("중계가 놓은 플러그인 창은 남아 있어도 앞 화면으로 돌아가고 승인 카드가 지키는 동안은 다시 보인다")
    void excludesReleasedPluginWindows() {
        var active = new AtomicBoolean(true);
        when(targets.list(CDP)).thenReturn(List.of(BASE), List.of(BASE), List.of(POPUP, BASE));
        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
        screens.pluginWindow(1L, POPUP.id(), active::get);
        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
        assertThat(screens.current(1L, CDP)).isEqualTo(POPUP);
        active.set(false);
        assertThat(screens.current(1L, CDP)).isEqualTo(BASE);
        active.set(true);
        assertThat(screens.current(1L, CDP)).isEqualTo(POPUP);
    }


    @Test
    @DisplayName("중계가 만든 플러그인 창은 지금 화면이어도 딸린 창이 아니고, 그 창이 연 팝업은 딸린 창이다")
    void pluginWindowIsNotAttached() {
        when(connector.openers(CDP)).thenReturn(Map.of("child", "popup"));
        when(targets.list(CDP)).thenReturn(List.of(BASE), List.of(POPUP, BASE), List.of(CHILD, POPUP, BASE));
        screens.current(1L, CDP);
        screens.pluginWindow(1L, POPUP.id(), () -> true);

        var plugin = screens.snapshot(1L, CDP);
        assertThat(plugin.current()).isEqualTo(POPUP);
        assertThat(plugin.attached()).isFalse();
        var opened = screens.snapshot(1L, CDP);
        assertThat(opened.current()).isEqualTo(CHILD);
        assertThat(opened.attached()).isTrue();
    }


    @Test
    @DisplayName("플러그인 창이 연 팝업과 그 자식은 부모 창이 닫힌 뒤에도 연결이나 카드가 지킬 때만 보인다")
    void popupInheritsPluginLifetime() {
        var active = new AtomicBoolean(true);
        var nested = page("nested");
        when(connector.openers(CDP)).thenReturn(Map.of("child", "popup", "nested", "child"));
        when(targets.list(CDP)).thenReturn(List.of(POPUP, BASE), List.of(CHILD, POPUP, BASE), List.of(nested, CHILD, BASE));
        screens.current(1L, CDP);
        screens.pluginWindow(1L, POPUP.id(), active::get);
        assertThat(screens.current(1L, CDP)).isEqualTo(CHILD);
        assertThat(screens.current(1L, CDP)).isEqualTo(nested);

        active.set(false);
        assertThat(screens.snapshot(1L, CDP).current()).isEqualTo(BASE);
        active.set(true);
        assertThat(screens.current(1L, CDP)).isEqualTo(nested);
        active.set(false);
        screens.trim(1L, CDP, 2, Set.of(), true);
        Mockito.verify(targets).close(CDP, CHILD.id());
        Mockito.verify(targets).close(CDP, nested.id());
        Mockito.verify(targets, Mockito.never()).close(CDP, BASE.id());
    }


    @Test
    @DisplayName("상한을 넘으면 지키는 로그인 창을 건너뛰고 오래된 딸린 창을 닫으며 일이 끝나면 지금 화면만 남긴다")
    void preservesCurrentDuringCleanup() {
        CdpTarget latest = page("latest");
        when(targets.list(CDP)).thenReturn(List.of(latest, CHILD, POPUP, BASE));
        screens.trim(1L, CDP, 2, Set.of("popup"), false);
        Mockito.verify(targets).close(CDP, CHILD.id());
        Mockito.verify(targets, Mockito.never()).close(CDP, POPUP.id());
        when(targets.list(CDP)).thenReturn(List.of(latest, POPUP, BASE));
        screens.trim(1L, CDP, 2, Set.of(), true);
        Mockito.verify(targets).close(CDP, BASE.id());
        Mockito.verify(targets).close(CDP, POPUP.id());
        Mockito.verify(targets, Mockito.never()).close(CDP, latest.id());
    }


    private static CdpTarget page(String id) {
        return new CdpTarget(id, id, "https://example.org/" + id);
    }
}
