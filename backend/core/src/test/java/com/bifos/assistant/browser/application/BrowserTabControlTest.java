package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.GroupSettingStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.HashMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 에이전트의 탭 목록·읽기·열기·닫기가 요청자의 브라우저에만 닿는지 본다(docs/features/browser/agent-browser/design.md 의 「PR1 도구」, 「PR2 페이지
 * 읽기」).
 */
class BrowserTabControlTest {

    private static final Instant NOW = Instant.parse("2026-11-28T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Long OWNER = 7L;
    private static final Long OTHER = 8L;
    private static final URI OWNER_CDP = URI.create("http://192.0.2.10:9222");
    private static final URI OTHER_CDP = URI.create("http://192.0.2.20:9222");

    private static final String EVALUATED = """
        {"result":{"type":"object","value":{"url":"https://mail.example.com/inbox","title":"받은 편지함","text":"새 메일 3통","text_truncated":false,
        "elements":[{"ref":"e1","kind":"link","label":"메일 쓰기"},
        {"ref":"e2","kind":"input","label":"비밀번호","input_type":"password","human_only":true,"reason":"secret"}],
        "elements_truncated":false}}}
        """;

    /** 사진을 찍어도 되는 화면이라고 가짜 서비스에 알리는 칸이다. */
    private static final String SAFE_SHOT = "\"elements_truncated\":false,\"safe\":true";

    private final FakeCdp ownerCdp = new FakeCdp();
    private final FakeCdp otherCdp = new FakeCdp();
    private final List<URI> called = new ArrayList<>();
    private final Set<String> kept = new HashSet<>();
    private final UserBrowserRepository repository = mock(UserBrowserRepository.class);
    private final UserBrowserService browsers = mock(UserBrowserService.class);
    private final UserBrowserRevival revival = mock(UserBrowserRevival.class);
    private final BrowserRuntime runtime = mock(BrowserRuntime.class);
    private final BrowserOwnership holds = mock(BrowserOwnership.class);
    private final BrowserLoginHold loginHold = new BrowserLoginHold();
    private final BrowserStartupCookies startupCookies = mock(BrowserStartupCookies.class);
    private final GroupSettingStore groupSettings = mock(GroupSettingStore.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final FakeBrowserScreens screens = FakeBrowserScreens.over(ownerCdp);
    /** 그 범위에 구매를 이어 가도록 넘긴 탭이다. */
    private final Map<String, BrowserTabScope> purchase = new HashMap<>();
    /** 자리를 넘겨받은 일은 지키는 탭에서 이 시각 뒤에 연 문서만 읽는다. */
    private OptionalDouble readableAfter = OptionalDouble.empty();
    private RuntimeException keptFailure;
    private BrowserAgentTabs agentTabs;
    private BrowserTabControl control;


    @BeforeEach
    void setUp() {
        running(OWNER, 11L, "c-owner", OWNER_CDP);
        running(OTHER, 12L, "c-other", OTHER_CDP);
        ownerCdp.pages.add(new CdpTarget("A1", "내 메일", "https://mail.example.com/inbox"));
        ownerCdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        ownerCdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        ownerCdp.pages.add(new CdpTarget("A2", "뉴스", "https://news.example.com/"));
        otherCdp.pages.add(new CdpTarget("B1", "남의 은행", "https://bank.example.com/"));
        when(revival.ensureUsable(OWNER, BrowserUse.AUTOMATION)).thenReturn(new ReachableBrowser(new BrowserEndpoint(11L, OWNER_CDP, "container"), false));
        agentTabs = new BrowserAgentTabs();
        control = new BrowserTabControl(repository, browsers, runtime, routed(), agentTabs,
            keptTabs(), holds, new BrowserUsage(), loginHold, startupCookies, new BrowserCurrentScreen(screens), revival,
            screens);
    }


    @Test
    @DisplayName("합성 사용자 둘은 각자 자기 브라우저의 탭만 본다")
    void twoUsersReachOnlyTheirOwnTabs() {
        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2");
        assertThat(control.list(browser(OTHER)).tabs()).extracting(CdpTarget::id).containsExactly("B1");
        assertThat(called).containsExactly(OWNER_CDP, OTHER_CDP);
    }


    @Test
    @DisplayName("에이전트가 쥔 탭과 넘기기 카드가 지키는 탭은 목록에 없다")
    void hidesAndKeepsHeldAndKeptTabs() {
        agentTabs.hold(11L, "A1");
        kept.add("A2");
        ownerCdp.pages.add(new CdpTarget("A3", "블로그", "https://blog.example.com/"));

        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A3");
    }


    @Test
    @DisplayName("로그인 잠금이 있는 동안 지키는 로그인 탭이 연 탭(간편 로그인 팝업)은 지킬 탭에 넣기 전에도 목록에 없다")
    void hidesTabsOpenedByGuardedLoginTab() {
        ownerCdp.pages.add(new CdpTarget("P1", "", "https://accounts.momo-id.net/login"));
        ownerCdp.pages.add(new CdpTarget("P2", "", "https://accounts.momo-id.net/consent"));
        ownerCdp.openers.put("P1", "A1");
        ownerCdp.openers.put("P2", "P1");
        BrowserUsageHandle guard = loginHold.guard(OWNER, "A1");

        // 잠금 없이 지키기만 하면 연 탭은 그대로 보인다
        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A2", "P1", "P2");

        BrowserUsageHandle hold = loginHold.hold(OWNER, 11L);
        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A2");
        screens.current = "P1";
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);

        ownerCdp.failOpeners = true;
        assertThatThrownBy(() -> control.list(browser(OWNER))).isInstanceOf(IllegalStateException.class);
        assertThat(ownerCdp.closed).isEmpty();

        hold.close();
        guard.close();
        ownerCdp.failOpeners = false;
        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2", "P1", "P2");
    }


    @Test
    @DisplayName("로그인 카드가 지키는 로그인 탭은 지키는 동안 목록과 읽기에 없으며, 놓으면 다시 보인다")
    void hidesGuardedLoginTab() {
        BrowserUsageHandle guard = loginHold.guard(OWNER, "A1");

        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A2");
        screens.current = "A1";
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);

        guard.close();

        assertThat(control.list(browser(OWNER)).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2");
    }


    @Test
    @DisplayName("꺼진 브라우저는 켜지 않고 빈 목록을 돌려준다")
    void doesNotStartStoppedBrowser() {
        UserBrowser stopped = UserBrowser.create(OWNER, "p", NOW);
        ReflectionTestUtils.setField(stopped, "id", 11L);
        when(repository.findByUserId(OWNER)).thenReturn(Optional.of(stopped));

        assertThat(control.list(browser(OWNER)).running()).isFalse();
        assertThat(control.list(browser(OWNER)).tabs()).isEmpty();
        verify(revival, never()).ensureUsable(anyLong(), any());
        assertThat(called).isEmpty();
    }


    @Test
    @DisplayName("로그인 카드의 자리를 넘겨받은 일은 그 뒤에 연 로그인 화면과 로그인된 다음 화면을 모두 읽고, 뒤로 간 화면은 읽지 못한다")
    void readsDocumentsOpenedAfterTakingOver() {
        BrowserTabScope scope = new BrowserTabScope(5L, null);
        kept.add("A1");
        screens.current = "A1";
        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("200", false));
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("자리를 넘겨받지 않았다").isEqualTo(PageReadStatus.UNKNOWN_TAB);

        readableAfter = OptionalDouble.of(100);
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("새로 연 로그인 화면").isEqualTo(PageReadStatus.OK);
        assertThat(control.read(browser(OWNER, "turn:99"), scope, List.of()).read().status()).as("같은 대화의 다른 일").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("300", false));
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("이미 로그인돼 넘어간 다음 화면").isEqualTo(PageReadStatus.OK);

        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("50", false));
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("앞 카드보다 먼저 열린 문서").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("400", true));
        ScreenRead back = control.read(browser(OWNER), scope, List.of());
        assertThat(back.read().status()).as("뒤로 가기로 다시 만든 문서").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(back.read().text()).as("사람이 적어 둔 값이 나가지 않는다").isNullOrEmpty();
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("문서를 알 수 없는 읽기").isEqualTo(PageReadStatus.UNKNOWN_TAB);

        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("300", false).replace("\"elements_truncated\":false", SAFE_SHOT));
        screens.image = "QUJD";
        ScreenRead shot = control.screenshot(browser(OWNER), scope, List.of());
        assertThat(shot.read().status()).as("사진에는 문서를 알 값이 없다").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(shot.read().image()).isNullOrEmpty();
    }


    @Test
    @DisplayName("새 서버와 옛 브라우저 이미지가 함께 도는 동안에는 되살린 문서인지 알 수 없으므로, 나중에 열린 문서라도 읽지 못한다")
    void guardsReplyOfOldImage() {
        kept.add("A1");
        readableAfter = OptionalDouble.of(100);
        screens.current = "A1";
        String known = evaluatedAt("200", false);
        ownerCdp.responses.put("Runtime.evaluate", known.replace("\"restored\":false,", ""));
        BrowserTabScope scope = new BrowserTabScope(5L, null);

        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        ownerCdp.responses.put("Runtime.evaluate", known);
        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).as("새 이미지의 같은 화면").isEqualTo(PageReadStatus.OK);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"https://example.com/login#pc", "https://example.com#login", "https://EXAMPLE.com/login#pc", "https://example.com:443/login#pc",
        "https://example.com/로그인#pc", "https://example.com/login"})
    @DisplayName("주소로 갔어도 문서가 그대로면 사람이 적어 둔 값이 남아 있으므로 주소의 모양과 상관없이 읽지 못한다")
    void guardsUnchangedDocument(String url) {
        kept.add("A1");
        readableAfter = OptionalDouble.of(100);
        screens.current = "A1";
        screens.documentIsTab = true;
        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("100", false).replace("https://mail.example.com/inbox", url));

        assertThat(control.read(browser(OWNER), new BrowserTabScope(5L, null), List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
    }


    @Test
    @DisplayName("읽는 사이 새 카드가 떠 탭을 다시 지키면 읽은 결과를 버린다")
    void discardsWhenPermissionEndsDuringRead() {
        kept.add("A1");
        readableAfter = OptionalDouble.of(100);
        screens.current = "A1";
        ownerCdp.responses.put("Runtime.evaluate", evaluatedAt("200", false));
        screens.onRead = () -> readableAfter = OptionalDouble.empty();

        assertThat(control.read(browser(OWNER), new BrowserTabScope(5L, null), List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
    }


    @Test
    @DisplayName("그 탭이 연 창과 그 창이 다시 연 창을 모두 찾는다")
    void findsWindowsOpenedFromTab() {
        ownerCdp.pages.add(new CdpTarget("P1", "", "https://accounts.momo-id.net/login"));
        ownerCdp.pages.add(new CdpTarget("P2", "", "https://accounts.momo-id.net/consent"));
        ownerCdp.openers.put("P1", "A1");
        ownerCdp.openers.put("P2", "P1");

        assertThat(control.openedFrom(browser(OWNER), "A1")).containsExactlyInAnyOrder("P1", "P2");
        assertThat(control.openedFrom(browser(OWNER), "A2")).isEmpty();
    }


    @Test
    @DisplayName("자리를 넘겨받은 일이 있어도 탭 닫기에는 그 탭을 그대로 지킨다")
    void keepsOpenedTabFromClosing() {
        kept.add("A1");
        readableAfter = OptionalDouble.of(100);

        assertThat(control.blocked(browser(OWNER), control.running(browser(OWNER)).orElseThrow(), List.copyOf(ownerCdp.pages))).containsExactly("A1");
    }


    @Test
    @DisplayName("현재 화면 이동은 로그인과 사람 차지를 먼저 확인하고 서비스 준비 실패 시 주소를 열지 않는다")
    void navigationRespectsLocksAndServiceReadiness() {
        try (var ignored = loginHold.hold(OWNER, 11L)) {
            assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        }
        when(holds.human(OWNER)).thenReturn(true, false);
        assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        verify(revival, never()).ensureUsable(anyLong(), any());
        when(revival.ensureUsable(OWNER, BrowserUse.AUTOMATION)).thenThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "서비스 준비 실패"));
        assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(ownerCdp.attached).isEmpty();
    }


    @Test
    @DisplayName("웹 주소가 아니거나 내부 주소면 열지 않는다")
    void rejectsNonPublicAddresses() {
        for (String url : List.of("file:///etc/passwd", "javascript:alert(1)", "http://localhost:8080/", "http://intranet/",
            "http://127.0.0.1/", "http://10.0.0.5/", "http://192.168.1.1/", "http://169.254.169.254/latest", "http://[::1]/",
            "http://[fd00::1]/", "http://printer.local/", "http://localhost./", "http://metadata.google.internal./",
            "http://0x7f.0.0.1/", "http://0177.0.0.1/", "http://2130706433/", "http://127.1/", "http://169.254.169%2e254/",
            "http://%6c%6f%63%61%6c%68%6f%73%74/", "http://example.com@127.0.0.1/", "http://[::1]:8080/", "http:///path",
            "https://exa mple.com/", "")) {
            assertThatThrownBy(() -> BrowserTabControl.requireWebAddress(url)).as(url).isInstanceOf(IllegalArgumentException.class);
        }
        verify(revival, never()).ensureUsable(anyLong(), any());
        BrowserTabControl.requireWebAddress("http://8.8.8.8/");
        BrowserTabControl.requireWebAddress("https://www.example.com./path");
        BrowserTabControl.requireWebAddress("https://example.com/?filter=a|b&q={x}");
        BrowserTabControl.requireWebAddress("https://user@www.example.com:8443/a");
    }


    @Test
    @DisplayName("쿠키 삭제가 남아 있으면 켜진 브라우저의 탭을 도구에 넘기지 않는다")
    void hidesTabsWhileCookieClearIsPending() {
        when(startupCookies.pending(OWNER)).thenReturn(true);

        assertThat(control.running(browser(OWNER))).isEmpty();
        assertThat(control.list(browser(OWNER)).running()).isFalse();
    }


    @Test
    @DisplayName("지킬 탭을 판정하지 못하면 그 탭을 목록에서 뺀다")
    void keepsTabWhenKeptCheckFails() {
        keptFailure = new IllegalStateException("down");

        assertThat(control.list(browser(OWNER)).tabs()).isEmpty();
    }


    @Test
    @DisplayName("읽기는 서비스에 읽기 한 번만 보내고 지금 화면의 글과 요소, 사이트 이름, 고른 탭 번호를 돌려준다")
    void readsCurrentScreenWithOneServiceCall() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        screens.current = "A1";

        ScreenRead read = control.read(browser(OWNER), null, List.of());

        assertThat(read.tabId()).isEqualTo("A1");
        assertThat(read.read().status()).isEqualTo(PageReadStatus.OK);
        assertThat(read.read().site()).isEqualTo("mail.example.com");
        assertThat(read.read().title()).isEqualTo("받은 편지함");
        assertThat(read.read().text()).isEqualTo("새 메일 3통");
        assertThat(read.read().elements()).hasSize(2);
        assertThat(screens.calls).as("탭 목록을 따로 묻지 않는다").containsExactly("screen.read");
        assertThat(ownerCdp.attached).as("Control Plane 이 CDP 로 붙지 않는다").isEmpty();
        verify(browsers).touch(OWNER);
    }


    @Test
    @DisplayName("사진은 서비스에 사진 한 번만 보내고 JPEG 와 사이트 이름만 담는다")
    void screenshotsCurrentScreenWithOneServiceCall() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", SAFE_SHOT));
        screens.current = "A1";
        screens.image = "QUJD";

        ScreenRead shot = control.screenshot(browser(OWNER), null, List.of());

        assertThat(shot.read().status()).isEqualTo(PageReadStatus.OK);
        assertThat(shot.read().image()).isEqualTo("QUJD");
        assertThat(shot.read().site()).isEqualTo("mail.example.com");
        assertThat(shot.read().text()).isEmpty();
        assertThat(screens.calls).containsExactly("screen.screenshot");
    }


    @Test
    @DisplayName("사람이 쥐었거나 브라우저가 꺼져 있거나 지킬 창을 읽지 못하면 서비스에 아무것도 보내지 않는다")
    void refusesBeforeCallingService() {
        when(holds.human(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        when(holds.human(OWNER)).thenReturn(false);

        keptFailure = new IllegalStateException("down");
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("다른 작업이 쓰는 중일 수 있다고 답한다").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.screenshot(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        keptFailure = null;

        when(repository.findByUserId(OWNER)).thenReturn(Optional.empty());
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.BROWSER_STOPPED);

        assertThat(screens.calls).isEmpty();
    }


    @Test
    @DisplayName("지킬 창과 로그인이 지키는 창, 조작이 쥔 창과 로그인 창의 번호를 읽기 요청에 붙이고, 지금 화면이 그 창이나 그 자손이면 읽지 않는다")
    void refusesWindowsInUse() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        ownerCdp.pages.add(new CdpTarget("P1", "", "https://shop.example.com/popup"));
        ownerCdp.openers.put("P1", "A1");
        kept.add("A2");
        agentTabs.hold(11L, "A1");

        screens.current = "A2";
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("지킬 창").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        screens.current = "P1";
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("조작이 쥔 창이 연 창").isEqualTo(PageReadStatus.UNKNOWN_TAB);

        BrowserScreenLink.Rules sent = screens.rules.getLast();
        assertThat(sent.excludedTabIds()).containsExactlyInAnyOrder("A2", "A1");
        assertThat(sent.busyRootTabIds()).containsExactly("A1");
    }


    @Test
    @DisplayName("구매를 이어 가도록 넘긴 탭은 그 범위의 읽기에서 지킬 창으로 보내지 않는다")
    void purchaseScopeReadsItsTab() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        BrowserTabScope scope = new BrowserTabScope(5L, null);
        purchase.put("A1", scope);
        screens.current = "A1";

        assertThat(control.read(browser(OWNER), scope, List.of()).read().status()).isEqualTo(PageReadStatus.OK);
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
    }


    @Test
    @DisplayName("읽는 사이 사람이 가져가면 서비스가 읽은 결과를 버리고 사람이 쥔 것으로 끝낸다")
    void discardsWhenHumanTakesOverDuringRead() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        screens.current = "A1";
        screens.onRead = () -> when(holds.human(OWNER)).thenReturn(true);

        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(screens.calls).containsExactly("screen.read");
        verify(browsers, never()).touch(OWNER);
    }


    @Test
    @DisplayName("읽는 사이 지금 화면이 지킬 창이 되거나 조작이 시작되면 돌아온 탭 번호와 연 창을 다시 보고 결과를 버린다")
    void discardsWhenWindowBecomesBusyDuringRead() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        screens.current = "A1";
        screens.onRead = () -> kept.add("A1");
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("읽는 사이 지킬 창이 됐다").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        kept.clear();

        ownerCdp.pages.add(new CdpTarget("P1", "", "https://mail.example.com/inbox"));
        ownerCdp.openers.put("P1", "A1");
        screens.current = "P1";
        screens.onRead = () -> agentTabs.hold(11L, "A1");
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("읽는 사이 연 창에서 조작이 시작됐다").isEqualTo(PageReadStatus.UNKNOWN_TAB);
    }


    @Test
    @DisplayName("서비스가 성공으로 답해도 돌아온 주소가 공개 웹 주소가 아니면 내용을 버린다")
    void discardsContentOfNonPublicAddress() {
        JsonNode page = JSON.readTree(EVALUATED).path("result").path("value");
        screens.answer = new BrowserScreenLink.Done<>(new BrowserScreenLink.Screen(
            "A1", List.of(), "http://192.168.0.1/", "http://192.168.0.1/", "http://192.168.0.1/", page, null));
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).isEqualTo(PageReadStatus.PAGE_CHANGED);

        screens.answer = new BrowserScreenLink.Done<>(new BrowserScreenLink.Screen(
            "A1", List.of(), "https://mail.example.com/inbox", "https://mail.example.com/inbox", "http://localhost/", null, "QUJD"));
        assertThat(control.screenshot(browser(OWNER), null, List.of()).read().status()).as("사진도 버린다").isEqualTo(PageReadStatus.PAGE_CHANGED);

        screens.answer = new BrowserScreenLink.Done<>(new BrowserScreenLink.Screen(
            "A1", List.of(), "https://mail.example.com/inbox", "http://10.0.0.1/", "https://mail.example.com/inbox", page, null));
        assertThat(control.read(browser(OWNER), null, List.of()).read().status()).as("읽기 식이 돈 문서의 주소도 본다").isEqualTo(PageReadStatus.PAGE_CHANGED);
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트 목록을 서비스에 붙이고, 서비스가 맡는 사이트로 거절하면 그 플러그인 번호를 돌려주며 내용은 없다")
    void returnsOwnerWhenServiceRefusesOwnedSite() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        screens.current = "A1";
        List<OwnedSite> owned = List.of(new OwnedSite("example.com", "mail-plugin"));

        ScreenRead read = control.read(browser(OWNER), null, owned);

        assertThat(read.connectorId()).isEqualTo("mail-plugin");
        assertThat(read.read().status()).isNotEqualTo(PageReadStatus.OK);
        assertThat(screens.rules.getLast().ownedSites()).isEqualTo(owned);
    }


    @Test
    @DisplayName("내부 주소이면서 플러그인이 맡는 사이트에도 걸리는 화면은 내부 주소 거절로 끝나고 플러그인 번호를 돌려주지 않는다")
    void internalAddressWinsOverOwnedSite() {
        ownerCdp.pages.add(new CdpTarget("A9", "", "http://router.internal/"));
        screens.current = "A9";

        ScreenRead read = control.read(browser(OWNER), null, List.of(new OwnedSite("router.internal", "router-plugin")));

        assertThat(read.read().status()).isEqualTo(PageReadStatus.NON_PUBLIC_ADDRESS);
        assertThat(read.connectorId()).isNull();
    }


    @ParameterizedTest(name = "{0} 는 {1}")
    @CsvSource({
        "blocked_site, NON_PUBLIC_ADDRESS",
        "tab_in_use, UNKNOWN_TAB",
        "page_changed, PAGE_CHANGED",
        "page_unreachable, PAGE_UNREACHABLE",
        "page_waiting, PAGE_WAITING",
        "secret_visible, SECRET_VISIBLE",
        "too_large, TOO_LARGE"})
    @DisplayName("서비스의 원인 code 마다 옮기기 전과 같은 읽기 결과로 옮긴다")
    void mapsServiceCodesToReadStatus(String code, PageReadStatus status) {
        screens.answer = new BrowserScreenLink.Refused<>(code, "", "", "");

        assertThat(control.screenshot(browser(OWNER), null, List.of()).read().status()).isEqualTo(status);
    }


    @Test
    @DisplayName("렌더러가 죽은 탭은 그 탭 번호를 담은 실패로 알리고, 복구는 서비스의 복구 동작에 맡긴다")
    void crashedTabIsReportedAndRecoveredByService() {
        screens.answer = new BrowserScreenLink.Refused<>("tab_crashed", "", "", "A1");

        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of()))
            .isInstanceOfSatisfying(CrashedTabException.class, ex -> {
                assertThat(ex.tabId()).isEqualTo("A1");
                assertThat(CdpFailure.crashed(ex)).isTrue();
            });

        control.crashed(browser(OWNER), "A1");
        assertThat(screens.calls).contains("screen.recover:A1");
        assertThat(ownerCdp.closed).as("Control Plane 이 직접 닫지 않는다").isEmpty();
    }


    @Test
    @DisplayName("닿지 못했거나 서비스가 Chromium 에 닿지 못했다고 답하면 실패로 끝나고, Chromium 연결이 끊긴 것만 끊김 신호의 종류를 담는다")
    void unreachableAndChromiumFailuresThrow() {
        screens.answer = new BrowserScreenLink.Unreachable<>();
        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of())).isInstanceOf(IllegalStateException.class)
            .satisfies(ex -> assertThat(CdpFailure.kindOf(ex)).isEmpty());

        for (String code : List.of("chromium_unreachable", "timeout", "internal", "stale_request", "unknown_operation")) {
            screens.answer = new BrowserScreenLink.Refused<>(code, "", "", "");
            assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of())).as(code).isInstanceOf(IllegalStateException.class)
                .satisfies(ex -> assertThat(CdpFailure.kindOf(ex)).isEmpty());
        }

        screens.answer = new BrowserScreenLink.Refused<>("chromium_unreachable", "closed", "", "");
        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of()))
            .satisfies(ex -> assertThat(CdpFailure.kindOf(ex)).contains(CdpFailure.Kind.CLOSED));
        screens.answer = new BrowserScreenLink.Refused<>("chromium_unreachable", "connect", "", "");
        assertThatThrownBy(() -> control.read(browser(OWNER), null, List.of()))
            .satisfies(ex -> assertThat(CdpFailure.kindOf(ex)).contains(CdpFailure.Kind.CONNECT));
    }


    @Test
    @DisplayName("빈 화면 보내기는 지금 화면 하나에만 빈 주소를 보내고 서비스의 주소로 가기를 부르지 않는다. 사람이 쥐고 있으면 보내지 않는다")
    void blankScreenGoesOnlyToCurrentScreen() {
        screens.current = "A2";

        control.blankScreen(browser(OWNER));

        assertThat(ownerCdp.blanked).containsExactly("A2");
        assertThat(screens.navigated).isEmpty();
        assertThat(otherCdp.blanked).isEmpty();

        when(holds.human(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> control.blankScreen(browser(OWNER)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(ownerCdp.blanked).hasSize(1);
    }


    @Test
    @DisplayName("살아 있는 창이 없거나 브라우저가 꺼져 있으면 빈 화면 보내기는 아무것도 보내지 않고 브라우저를 켜지 않는다")
    void blankScreenDoesNothingWithoutScreen() {
        ownerCdp.pages.clear();
        screens.current = null;

        control.blankScreen(browser(OWNER));

        assertThat(ownerCdp.blanked).isEmpty();
        assertThat(screens.navigated).isEmpty();
        verify(revival, never()).ensureUsable(any(), any());
    }


    @Test
    @DisplayName("누르기가 쓸 지금 화면은 서비스의 목록 동작으로 얻고, 주소로 가기는 살아 있는 창이 없으면 서비스가 만든 빈 화면에 연다")
    void currentScreenComesFromService() {
        screens.current = "A2";
        assertThat(control.current(browser(OWNER))).map(CdpTarget::id).contains("A2");
        assertThat(screens.calls).containsExactly("screen.tabs");

        ownerCdp.pages.clear();
        screens.current = null;
        assertThat(control.navigate(browser(OWNER), "https://example.com/", true)).map(CdpTarget::url).contains("https://example.com/");
        assertThat(screens.calls).contains("screen.navigate").doesNotContain("screen.ensure");
        assertThat(screens.navigated).containsExactly("https://example.com/");

        screens.unreachable = true;
        assertThatThrownBy(() -> control.current(browser(OWNER))).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("비서의 읽기와 열기는 알림창을 닫고 글을 받지만, 서버의 확인과 연결 흐름의 열기는 닫지 않고, 떠 있는 확인 창은 그 상태로 알린다")
    void closesAlertsOnlyForTheAssistant() {
        control.read(browser(OWNER), null, List.of());
        control.readLeavingAlerts(browser(OWNER), null, List.of());
        assertThat(screens.rules).extracting(BrowserScreenLink.Rules::closesAlerts).containsExactly(true, false);

        PageDialogs closed = new PageDialogs(null, List.of(new PageDialog("alert", "점검 안내")));
        screens.navigateAnswer = new BrowserScreenLink.Done<>(new BrowserScreenLink.Navigated("A1", "about:blank", "https://example.com/", closed));
        assertThat(control.open(browser(OWNER), null, "https://example.com/", true, List.of())).map(PageOpened::dialogs).contains(closed);
        assertThat(screens.navigateExcluded).isNotNull();
        control.navigate(browser(OWNER), "https://example.com/", true);
        assertThat(screens.navigateExcluded).as("연결 흐름은 글을 전하지 않아 닫지 않는다").isNull();

        PageDialogs open = new PageDialogs(new PageDialog("confirm", "나갈까요?"), List.of());
        screens.answer = new BrowserScreenLink.Refused<>("dialog_open", "", "", "A1", open);
        ScreenRead read = control.read(browser(OWNER), null, List.of());
        assertThat(read.read().status()).isEqualTo(PageReadStatus.DIALOG_OPEN);
        assertThat(read.tabId()).isEqualTo("A1");
        assertThat(read.dialogs()).isEqualTo(open);

        screens.answer = new BrowserScreenLink.Refused<>("timeout", "timeout", "", "A1", closed);
        ScreenRead late = control.read(browser(OWNER), null, List.of());
        assertThat(late.read().status()).as("알림창을 닫은 뒤 마감에 걸려도 글을 잃지 않는다").isEqualTo(PageReadStatus.PAGE_CHANGED);
        assertThat(late.dialogs()).isEqualTo(closed);

        kept.add("A1");
        ScreenRead kept = control.read(browser(OWNER), null, List.of());
        assertThat(kept.read().status()).as("읽는 사이 지킬 창이 됐으면 글을 버린다").isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(kept.dialogs()).isEqualTo(PageDialogs.NONE);
    }


    @Test
    @DisplayName("주소로 가기는 서비스에 한 번만 보낸다. 닿지 못해도 다시 보내지 않고, 렌더러가 죽었다는 거절은 죽은 탭 오류이며, 내부 주소는 보내지 않는다")
    void navigateIsSentOnce() {
        screens.unreachable = true;
        assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true)).isInstanceOf(IllegalStateException.class);
        assertThat(screens.count("screen.navigate")).isEqualTo(1);

        screens.unreachable = false;
        screens.navigateAnswer = new BrowserScreenLink.Refused<>("tab_crashed", "", "", "A1");
        assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true))
            .isInstanceOfSatisfying(CrashedTabException.class, ex -> assertThat(ex.tabId()).isEqualTo("A1"));
        screens.navigateAnswer = new BrowserScreenLink.Refused<>("owned_site", "", "", "");
        assertThatThrownBy(() -> control.navigate(browser(OWNER), "https://example.com/", true)).isInstanceOf(IllegalStateException.class)
            .isNotInstanceOf(CrashedTabException.class);
        assertThat(screens.count("screen.navigate")).isEqualTo(3);

        assertThatThrownBy(() -> control.navigate(browser(OWNER), "http://192.168.0.1/admin", true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(screens.count("screen.navigate")).isEqualTo(3);
    }


    /** 그 시각에 열린 문서를 읽은 답이다. {@code restored} 는 뒤로 가기로 다시 만든 문서인가다. */
    private static String evaluatedAt(String document, boolean restored) {
        return EVALUATED.replace("\"title\":", "\"document\":\"" + document + "\",\"restored\":" + restored + ",\"title\":");
    }


    /** 넘기기 카드가 지키는 탭이다. 구매를 이어 가도록 넘긴 탭은 그 범위에서만 구매 탭이다. */
    private BrowserKeptTabs keptTabs() {
        return new BrowserKeptTabs() {
            @Override
            public boolean kept(long userId, String tab, Instant since) {
                if (keptFailure != null) {
                    throw keptFailure;
                }
                return kept.contains(tab) || purchase.containsKey(tab);
            }


            @Override
            public BrowserTabProtection protection(long userId, String tab, Instant since, BrowserTabScope scope) {
                if (purchase.containsKey(tab) && purchase.get(tab).equals(scope)) {
                    return BrowserTabProtection.PURCHASE;
                }
                return kept(userId, tab, since) ? BrowserTabProtection.KEPT : BrowserTabProtection.FREE;
            }


            @Override
            public OptionalDouble readableAfter(BrowserKey browserKey, String tab, Instant since) {
                return browserKey.equals(browser(OWNER)) && kept.contains(tab) ? readableAfter : OptionalDouble.empty();
            }


            @Override
            public Set<String> keptTabs(long userId, Instant since, BrowserTabScope scope) {
                if (keptFailure != null) {
                    throw keptFailure;
                }
                Set<String> tabs = new HashSet<>(kept);
                purchase.forEach((tab, owner) -> {
                    if (!owner.equals(scope)) {
                        tabs.add(tab);
                    }
                });
                return tabs;
            }
        };
    }


    private void running(Long userId, Long browserId, String containerId, URI cdp) {
        UserBrowser browser = UserBrowser.create(userId, "p" + userId, NOW);
        browser.beginStart(NOW);
        browser.markRunning(containerId, NOW);
        ReflectionTestUtils.setField(browser, "id", browserId);
        when(repository.findByUserId(userId)).thenReturn(Optional.of(browser));
        when(runtime.cdpAddress(containerId)).thenReturn(Optional.of(cdp));
    }


    /** 주소마다 그 사용자의 가짜 Chrome 으로 보낸다. 부른 주소를 적는다. */
    private BrowserWindowLink routed() {
        Map<URI, FakeCdp> byAddress = Map.of(OWNER_CDP, ownerCdp, OTHER_CDP, otherCdp);
        return new BrowserWindowLink() {
            @Override
            public List<CdpTarget> windows(BrowserScreenLink.Target target) {
                called.add(target.cdp());
                return byAddress.get(target.cdp()).windows(target);
            }


            @Override
            public boolean close(BrowserScreenLink.Target target, String id, String hash) {
                called.add(target.cdp());
                return byAddress.get(target.cdp()).close(target, id, hash);
            }


            @Override
            public void blank(BrowserScreenLink.Target target) {
                FakeCdp cdp = byAddress.get(target.cdp());
                if (!cdp.pages.isEmpty()) {
                    cdp.blanked.add(screens.current);
                }
            }


            @Override
            public byte[] frame(BrowserScreenLink.Target target, String id) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
