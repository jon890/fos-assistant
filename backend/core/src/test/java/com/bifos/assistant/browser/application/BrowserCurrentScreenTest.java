package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private final UserBrowserRepository repository = mock(UserBrowserRepository.class);
    private final UserBrowser browser = mock(UserBrowser.class);
    private final List<CdpTarget> open = new ArrayList<>(List.of(BASE));
    private final Map<String, String> openers = new HashMap<>();
    private final FakeBrowserScreens service = new FakeBrowserScreens(() -> List.copyOf(open), tab -> null, () -> Map.copyOf(openers), url -> {
        CdpTarget blank = new CdpTarget("blank", "", url);
        open.addFirst(blank);
        return blank;
    });
    private final BrowserCurrentScreen screens = new BrowserCurrentScreen(targets, connector, service, repository);


    BrowserCurrentScreenTest() {
        when(browser.id()).thenReturn(1L);
        when(browser.containerId()).thenReturn("container");
        when(repository.findById(1L)).thenReturn(Optional.of(browser));
        when(targets.list(CDP)).thenAnswer(call -> List.copyOf(open));
        when(connector.openers(CDP)).thenAnswer(call -> Map.copyOf(openers));
    }


    @Test
    @DisplayName("비서 도구의 지금 화면은 서비스가 고른 창이고 Control Plane 은 탭 목록을 읽지 않는다")
    void toolScreenComesFromService() {
        open.addFirst(POPUP);

        assertThat(screens.forTool(running())).map(CdpTarget::id).contains("popup");
        assertThat(service.calls).containsExactly("screen.tabs");
        Mockito.verifyNoInteractions(targets);
    }


    @Test
    @DisplayName("서비스에 닿지 못하면 비서 도구의 지금 화면은 실패하고 중계 목록으로 대신하지 않는다")
    void toolScreenFailsWhenServiceIsDown() {
        service.unreachable = true;

        assertThatThrownBy(() -> screens.forTool(running())).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(targets);
    }


    @Test
    @DisplayName("살아 있는 창이 없으면 도구의 지금 화면은 빈 값이고 주소로 갈 때만 서비스가 빈 화면을 만든다")
    void ensuresBlankOnlyForNavigation() {
        open.clear();

        assertThat(screens.forTool(running())).isEmpty();
        assertThat(screens.ensure(running()).id()).isEqualTo("blank");
        assertThat(service.calls).containsExactly("screen.tabs", "screen.ensure");
    }


    @Test
    @DisplayName("원격 화면의 서비스 조회가 실패하면 다음에는 컨테이너 번호를 다시 읽고, 답하는 동안은 다시 읽지 않는다")
    void screenRereadsContainerAfterServiceFailure() {
        screens.snapshot(1L, CDP);
        screens.snapshot(1L, CDP);
        Mockito.verify(repository, Mockito.times(1)).findById(1L);

        service.unreachable = true;
        screens.snapshot(1L, CDP);
        service.unreachable = false;
        screens.snapshot(1L, CDP);

        Mockito.verify(repository, Mockito.times(2)).findById(1L);
    }


    @Test
    @DisplayName("원격 화면은 서비스가 답하면 그 지금 화면을 쓰고 화면용 조회로 묻는다")
    void screenUsesServiceChoice() {
        open.addFirst(POPUP);
        service.current = "base";

        var snapshot = screens.snapshot(1L, CDP);

        assertThat(snapshot.current()).isEqualTo(BASE);
        assertThat(snapshot.attached()).isFalse();
        assertThat(service.calls).containsExactly("screen.tabs:screen");
    }


    @Test
    @DisplayName("원격 화면은 서비스가 답하지 못하면 중계의 탭 목록으로 고른 지금 화면을 그대로 쓴다")
    void screenFallsBackToRelay() {
        service.unreachable = true;
        screens.snapshot(1L, CDP);
        open.addFirst(POPUP);

        var snapshot = screens.snapshot(1L, CDP);

        assertThat(snapshot.current()).isEqualTo(POPUP);
        assertThat(snapshot.attached()).isTrue();
        assertThat(snapshot.pages()).containsExactly(POPUP, BASE);
    }


    @Test
    @DisplayName("서비스가 답하다가 답하지 못하는 동안 새로 생긴 임시 탭은 원격 화면의 지금 화면과 창 목록에 넣지 않는다")
    void screenKeepsServedWindowsWhileServiceIsBusy() {
        screens.snapshot(1L, CDP);
        service.unreachable = true;
        open.addFirst(new CdpTarget("temporary", "", "https://shop.example.com/item"));

        var snapshot = screens.snapshot(1L, CDP);

        assertThat(snapshot.current()).isEqualTo(BASE);
        assertThat(snapshot.pages()).containsExactly(BASE);
    }


    @Test
    @DisplayName("서비스가 답하지 못하는 동안 마지막에 고른 창이 닫히면 서비스가 알던 창 가운데에서 지금 화면을 고른다")
    void screenPicksAmongServedWindowsWhenChosenIsClosed() {
        open.addFirst(POPUP);
        screens.snapshot(1L, CDP);
        service.unreachable = true;
        open.remove(POPUP);
        open.addFirst(new CdpTarget("temporary", "", "https://shop.example.com/item"));

        var snapshot = screens.snapshot(1L, CDP);

        assertThat(snapshot.current()).isEqualTo(BASE);
        assertThat(snapshot.pages()).containsExactly(BASE);
    }


    @Test
    @DisplayName("원격 화면은 컨테이너 번호를 한 번만 읽고 브라우저가 꺼지면 다시 읽는다")
    void readsContainerOnce() {
        screens.snapshot(1L, CDP);
        screens.snapshot(1L, CDP);
        Mockito.verify(repository, Mockito.times(1)).findById(1L);

        screens.forget(1L);
        screens.snapshot(1L, CDP);
        Mockito.verify(repository, Mockito.times(2)).findById(1L);
    }


    @Test
    @DisplayName("바탕 화면만 있으면 딸린 창이 아니고, 팝업이 뜨면 딸린 창이며, 닫히면 다시 바탕 화면이다")
    void tellsAttachedWindow() {
        assertThat(screens.snapshot(1L, CDP).attached()).isFalse();
        open.addFirst(POPUP);
        var popup = screens.snapshot(1L, CDP);
        assertThat(popup.current()).isEqualTo(POPUP);
        assertThat(popup.attached()).isTrue();
        open.remove(POPUP);
        assertThat(screens.snapshot(1L, CDP).attached()).isFalse();
    }


    @Test
    @DisplayName("중계가 놓은 플러그인 창은 남아 있어도 앞 화면으로 돌아가고 승인 카드가 지키는 동안은 다시 보인다")
    void excludesReleasedPluginWindows() {
        var active = new AtomicBoolean(true);
        var guarded = new AtomicBoolean(false);
        screens.snapshot(1L, CDP);
        screens.pluginWindow(1L, POPUP.id(), active::get, guarded::get);
        open.addFirst(POPUP);
        assertThat(screens.snapshot(1L, CDP).current()).isEqualTo(POPUP);
        assertThat(screens.snapshot(1L, CDP).attached()).isFalse();

        active.set(false);
        assertThat(screens.snapshot(1L, CDP).current()).isEqualTo(BASE);
        assertThat(screens.forTool(running())).map(CdpTarget::id).contains("base");
        guarded.set(true);
        assertThat(screens.snapshot(1L, CDP).current()).isEqualTo(POPUP);
        assertThat(screens.pluginTabs(1L)).containsExactly(new PluginTab("popup", false, true));
    }


    @Test
    @DisplayName("플러그인 창이 연 팝업은 딸린 창이고 연결이나 카드가 지킬 때만 보인다")
    void popupInheritsPluginLifetime() {
        var active = new AtomicBoolean(true);
        openers.put("child", "popup");
        screens.snapshot(1L, CDP);
        screens.pluginWindow(1L, POPUP.id(), active::get, () -> false);
        open.addFirst(POPUP);
        screens.snapshot(1L, CDP);
        open.addFirst(CHILD);

        var opened = screens.snapshot(1L, CDP);
        assertThat(opened.current()).isEqualTo(CHILD);
        assertThat(opened.attached()).isTrue();
        active.set(false);
        assertThat(screens.snapshot(1L, CDP).current()).isEqualTo(BASE);
    }


    @Test
    @DisplayName("창 맞추기와 죽은 창 정리, 임시 탭은 서비스 동작으로 가고 Control Plane 은 탭을 닫지 않는다")
    void windowWorkGoesToService() {
        screens.trim(browser, CDP, 2, Set.of("popup"), true, false);
        screens.crashed(running(), "base");
        assertThat(screens.openTemporary(running())).isEqualTo("blank");

        assertThat(service.calls).containsExactly("screen.trim", "screen.recover:base", "screen.temporary.open");
        Mockito.verifyNoInteractions(targets);
    }


    @Test
    @DisplayName("서비스가 창을 맞추지 못해도 인계는 멈추지 않고 임시 탭을 열지 못하면 실패로 알린다")
    void windowWorkFailureKinds() {
        service.unreachable = true;

        screens.trim(browser, CDP, 2, Set.of(), true, false);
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
