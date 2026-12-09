package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.AppUser;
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
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.dto.TabCloseResult;
import com.bifos.assistant.browser.application.dto.TabRef;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.domain.BrowserUse;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    /** 사진을 찍어도 되는 화면의 판정 칸이다. 비밀 칸에 값이 없고 안을 볼 수 없는 끼워진 화면도 없다. */
    private static final String SAFE_SHOT = "\"elements_truncated\":false,\"secret_filled\":false,\"frames\":[],\"frames_truncated\":false";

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
    private final BrowserSiteBlocks siteBlocks = new BrowserSiteBlocks(groupSettings, users);
    private BrowserAgentTabs agentTabs;
    private BrowserTabControl control;


    @BeforeEach
    void setUp() {
        groupBlocks(null);
        running(OWNER, 11L, "c-owner", OWNER_CDP);
        running(OTHER, 12L, "c-other", OTHER_CDP);
        ownerCdp.pages.add(new CdpTarget("A1", "내 메일", "https://mail.example.com/inbox"));
        ownerCdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        ownerCdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        ownerCdp.pages.add(new CdpTarget("A2", "뉴스", "https://news.example.com/"));
        otherCdp.pages.add(new CdpTarget("B1", "남의 은행", "https://bank.example.com/"));
        when(revival.ensureUsable(OWNER, BrowserUse.AUTOMATION)).thenReturn(new ReachableBrowser(new BrowserEndpoint(11L, OWNER_CDP), false));
        agentTabs = new BrowserAgentTabs(ownerCdp, Clock.systemUTC());
        control = new BrowserTabControl(repository, browsers, runtime, routed(), ownerCdp, agentTabs,
            (userId, tab, since) -> kept.contains(tab), holds, new BrowserUsage(), siteBlocks, loginHold, startupCookies, new BrowserCurrentScreen(routed(), ownerCdp), revival);
    }


    @Test
    @DisplayName("합성 사용자 둘은 각자 자기 브라우저의 탭만 보고, 남의 탭 번호로 닫으면 남의 브라우저를 부르지 않고 건너뛴다")
    void twoUsersReachOnlyTheirOwnTabs() {
        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2");
        assertThat(control.list(OTHER).tabs()).extracting(CdpTarget::id).containsExactly("B1");
        called.clear();

        TabCloseResult result = control.close(OWNER, List.of(new TabRef("B1", BrowserTabControl.urlHash("https://bank.example.com/"))));

        assertThat(result).isEqualTo(new TabCloseResult(0, 1));
        assertThat(called).containsOnly(OWNER_CDP);
        assertThat(otherCdp.pages).extracting(CdpTarget::id).containsExactly("B1");
        assertThat(otherCdp.closed).isEmpty();
    }


    @Test
    @DisplayName("에이전트가 쥔 탭과 넘기기 카드가 지키는 탭은 목록에 없고 닫지 않는다")
    void hidesAndKeepsHeldAndKeptTabs() {
        agentTabs.created(11L, "A1");
        kept.add("A2");
        ownerCdp.pages.add(new CdpTarget("A3", "블로그", "https://blog.example.com/"));

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A3");
        TabCloseResult result = control.close(OWNER, List.of(
            new TabRef("A1", BrowserTabControl.urlHash("https://mail.example.com/inbox")),
            new TabRef("A2", BrowserTabControl.urlHash("https://news.example.com/")),
            new TabRef("A3", BrowserTabControl.urlHash("https://blog.example.com/"))));

        assertThat(result).isEqualTo(new TabCloseResult(1, 2));
        assertThat(ownerCdp.closed).containsExactly("A3");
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
        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A2", "P1", "P2");

        BrowserUsageHandle hold = loginHold.hold(OWNER, 11L);
        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A2");
        assertThat(control.read(OWNER, "P1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);

        ownerCdp.failOpeners = true;
        assertThat(control.list(OWNER).tabs()).isEmpty();

        hold.close();
        guard.close();
        ownerCdp.failOpeners = false;
        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2", "P1", "P2");
    }


    @Test
    @DisplayName("로그인 카드가 지키는 로그인 탭은 지키는 동안 목록과 읽기에 없고 닫지 않으며, 놓으면 다시 보인다")
    void hidesGuardedLoginTab() {
        BrowserUsageHandle guard = loginHold.guard(OWNER, "A1");

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A2");
        assertThat(control.read(OWNER, "A1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.close(OWNER, List.of(new TabRef("A1", BrowserTabControl.urlHash("https://mail.example.com/inbox")))))
            .isEqualTo(new TabCloseResult(0, 1));

        guard.close();

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2");
    }


    @Test
    @DisplayName("카드를 띄운 뒤 다른 페이지로 간 탭은 닫지 않는다")
    void skipsTabThatMovedAway() {
        TabCloseResult result = control.close(OWNER, List.of(
            new TabRef("A1", BrowserTabControl.urlHash("https://mail.example.com/old")),
            new TabRef("A2", BrowserTabControl.urlHash("https://news.example.com/"))));

        assertThat(result).isEqualTo(new TabCloseResult(1, 1));
        assertThat(ownerCdp.closed).containsExactly("A2");
    }


    @Test
    @DisplayName("꺼진 브라우저는 켜지 않고 빈 목록이며 닫기는 모두 건너뛴다")
    void doesNotStartStoppedBrowser() {
        UserBrowser stopped = UserBrowser.create(OWNER, "p", NOW);
        ReflectionTestUtils.setField(stopped, "id", 11L);
        when(repository.findByUserId(OWNER)).thenReturn(Optional.of(stopped));

        assertThat(control.list(OWNER).running()).isFalse();
        assertThat(control.list(OWNER).tabs()).isEmpty();
        assertThat(control.close(OWNER, List.of(new TabRef("A1", "x")))).isEqualTo(new TabCloseResult(0, 1));
        verify(revival, never()).ensureUsable(anyLong(), any());
        assertThat(called).isEmpty();
    }


    @Test
    @DisplayName("현재 화면 이동은 로그인과 사람 차지를 먼저 확인하고 서비스 준비 실패 시 주소를 열지 않는다")
    void navigationRespectsLocksAndServiceReadiness() {
        try (var ignored = loginHold.hold(OWNER, 11L)) {
            assertThatThrownBy(() -> control.navigate(OWNER, "https://example.com/", true))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        }
        when(holds.human(OWNER)).thenReturn(true, false);
        assertThatThrownBy(() -> control.navigate(OWNER, "https://example.com/", true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        verify(revival, never()).ensureUsable(anyLong(), any());
        when(revival.ensureUsable(OWNER, BrowserUse.AUTOMATION)).thenThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "서비스 준비 실패"));
        assertThatThrownBy(() -> control.navigate(OWNER, "https://example.com/", true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(ownerCdp.attached).isEmpty();
    }


    @Test
    @DisplayName("열기는 켜도 될 때만 꺼진 브라우저를 켜고 새 탭을 연다. 켜지 않으면 열지 않고 빈 값이다")
    void opensTabAfterStarting() {
        when(repository.findByUserId(OWNER)).thenReturn(Optional.empty());
        assertThat(control.open(OWNER, "https://example.com/reserve", false)).isEmpty();
        verify(revival, never()).ensureUsable(anyLong(), any());

        String id = control.open(OWNER, "https://example.com/reserve", true).orElseThrow();

        verify(revival).ensureUsable(OWNER, BrowserUse.AUTOMATION);
        assertThat(ownerCdp.pages).extracting(CdpTarget::id).contains(id);
        assertThat(called).containsOnly(OWNER_CDP);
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
            assertThatThrownBy(() -> control.open(OWNER, url, true)).as(url).isInstanceOf(IllegalArgumentException.class);
        }
        verify(revival, never()).ensureUsable(anyLong(), any());
        BrowserTabControl.requireWebAddress("http://8.8.8.8/");
        BrowserTabControl.requireWebAddress("https://www.example.com./path");
        BrowserTabControl.requireWebAddress("https://example.com/?filter=a|b&q={x}");
        BrowserTabControl.requireWebAddress("https://user@www.example.com:8443/a");
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 쥐고 있으면 열지도 닫지도 않는다")
    void refusesWhileHumanHolds() {
        when(holds.human(OWNER)).thenReturn(true);

        assertThatThrownBy(() -> control.open(OWNER, "https://example.com/", true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThatThrownBy(() -> control.close(OWNER, List.of(new TabRef("A2", BrowserTabControl.urlHash("https://news.example.com/")))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(ownerCdp.closed).isEmpty();
    }


    @Test
    @DisplayName("쿠키 삭제가 남아 있으면 켜진 브라우저의 탭을 도구에 넘기지 않는다")
    void hidesTabsWhileCookieClearIsPending() {
        when(startupCookies.pending(OWNER)).thenReturn(true);

        assertThat(control.running(OWNER)).isEmpty();
        assertThat(control.list(OWNER).running()).isFalse();
    }


    @Test
    @DisplayName("지킬 탭을 판정하지 못하면 그 탭을 목록에서 빼고 닫지 않는다")
    void keepsTabWhenKeptCheckFails() {
        control = new BrowserTabControl(repository, browsers, runtime, routed(), ownerCdp, agentTabs,
            (userId, tab, since) -> {
                throw new IllegalStateException("down");
            }, holds, new BrowserUsage(), siteBlocks, loginHold, startupCookies, new BrowserCurrentScreen(routed(), ownerCdp), revival);

        assertThat(control.list(OWNER).tabs()).isEmpty();
    }


    @Test
    @DisplayName("읽기는 요청자의 탭에 붙어 보이는 글과 요소를 돌려주고 연결을 닫으며 사이트 이름만 담는다")
    void readsOwnTabTextAndElements() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);

        PageRead read = control.read(OWNER, "A1");

        assertThat(read.status()).isEqualTo(PageReadStatus.OK);
        assertThat(read.site()).isEqualTo("mail.example.com");
        assertThat(read.title()).isEqualTo("받은 편지함");
        assertThat(read.text()).isEqualTo("새 메일 3통");
        assertThat(read.elements()).extracting(row -> row.get("ref")).containsExactly("e1", "e2");
        assertThat(read.elements().get(1)).containsEntry("human_only", true).containsEntry("reason", "secret");
        assertThat(ownerCdp.attached).containsExactly("A1");
        assertThat(ownerCdp.methods()).containsExactly("Inspector.enable", "Page.getFrameTree", "Page.createIsolatedWorld", "Runtime.evaluate");
        assertThat(ownerCdp.sent("Page.createIsolatedWorld").get(0).params()).containsEntry("frameId", "F1");
        assertThat(ownerCdp.sent("Runtime.evaluate").get(0).params()).containsEntry("returnByValue", true).containsEntry("contextId", 7L);
        assertThat(ownerCdp.closedByUs("A1")).isTrue();
        assertThat(called).containsOnly(OWNER_CDP);
    }


    @Test
    @DisplayName("남의 탭 번호, 쥔 탭, 지킬 탭은 붙지 않고 목록에 없는 탭으로 답한다")
    void readRefusesTabsOutsideTheList() {
        agentTabs.created(11L, "A1");
        kept.add("A2");

        assertThat(control.read(OWNER, "B1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.read(OWNER, "A1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.read(OWNER, "A2").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(ownerCdp.attached).isEmpty();
        assertThat(otherCdp.attached).isEmpty();
    }


    @Test
    @DisplayName("막는 사이트의 탭은 목록에서 빠지고 닫지도 읽지도 않으며, 공개 웹 주소가 아닌 탭도 읽지 않는다")
    void blockedSitesAreHiddenAndNotRead() {
        groupBlocks("{\"version\":1,\"sites\":[\"kbstar.com\",\"accounts.google.com\"]}");
        ownerCdp.pages.add(new CdpTarget("A3", "은행", "https://obank.kbstar.com/transfer"));
        ownerCdp.pages.add(new CdpTarget("A4", "설정", "chrome://settings/passwords"));

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2", "A4");
        assertThat(control.read(OWNER, "A3").status()).isEqualTo(PageReadStatus.BLOCKED_SITE);
        assertThat(control.read(OWNER, "A4").status()).isEqualTo(PageReadStatus.BLOCKED_SITE);
        assertThat(control.close(OWNER, List.of(new TabRef("A3", BrowserTabControl.urlHash("https://obank.kbstar.com/transfer")))))
            .isEqualTo(new TabCloseResult(0, 1));
        assertThatThrownBy(() -> control.open(OWNER, "https://accounts.google.com/signin", true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(ownerCdp.attached).isEmpty();
        verify(revival, never()).ensureUsable(anyLong(), any());
    }


    @Test
    @DisplayName("읽는 사이 탭이 다른 페이지로 가면 읽은 것을 버린다")
    void readDiscardsWhenPageMoved() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        ownerCdp.onSend = () -> {
            ownerCdp.pages.removeIf(page -> page.id().equals("A1"));
            ownerCdp.pages.add(new CdpTarget("A1", "은행", "https://obank.kbstar.com/"));
        };

        PageRead read = control.read(OWNER, "A1");

        assertThat(read.status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
        assertThat(read.text()).isEmpty();
        assertThat(read.elements()).isEmpty();
    }


    @Test
    @DisplayName("주소에 접속하지 못해 Chrome 오류 화면이 뜬 탭을 읽으면 화면이 바뀌었다가 아니라 접속하지 못했다(page_unreachable)로 알린다")
    void readReportsUnreachableOnChromeErrorPage() {
        // 탭 목록에는 연 주소가 그대로 남고, 문서 주소만 Chrome 오류 화면이다(DNS 실패, 연결 거부, 인증서 오류)
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("https://mail.example.com/inbox", "chrome-error://chromewebdata/"));

        PageRead read = control.read(OWNER, "A1");

        assertThat(read.status()).isEqualTo(PageReadStatus.PAGE_UNREACHABLE);
        assertThat(read.text()).isEmpty();
        assertThat(read.elements()).isEmpty();
    }


    @Test
    @DisplayName("Chrome 오류 화면이 뜬 탭은 사진도 찍지 않고 접속하지 못했다(page_unreachable)로 알린다")
    void screenshotReportsUnreachableOnChromeErrorPage() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("https://mail.example.com/inbox", "chrome-error://chromewebdata/"));

        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.PAGE_UNREACHABLE);
    }


    @Test
    @DisplayName("식이 돈 페이지의 주소가 막는 사이트면 탭 목록의 주소가 그대로여도 읽은 것을 버린다")
    void readDiscardsWhenScriptRanOnBlockedSite() {
        groupBlocks("{\"version\":1,\"sites\":[\"kbstar.com\"]}");
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("https://mail.example.com/inbox", "https://obank.kbstar.com/"));

        PageRead read = control.read(OWNER, "A1");

        assertThat(read.status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
        assertThat(read.text()).isEmpty();
    }


    @Test
    @DisplayName("쿼리에 URI 가 읽지 못하는 글자가 든 공개 페이지도 읽는다")
    void readsPublicPageWithUnusualQuery() {
        ownerCdp.pages.add(new CdpTarget("A6", "검색", "https://shop.example.com/?filter=a|b"));
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("https://mail.example.com/inbox", "https://shop.example.com/?filter=a|b"));

        assertThat(control.read(OWNER, "A6").status()).isEqualTo(PageReadStatus.OK);
    }


    @Test
    @DisplayName("URI 로 읽지 못하는 막는 사이트 주소의 탭도 목록에서 빠진다")
    void hidesBlockedTabWithUnparsableAddress() {
        groupBlocks("{\"version\":1,\"sites\":[\"kbstar.com\",\"kbcard.com\"]}");
        ownerCdp.pages.add(new CdpTarget("A3", "은행", "https://www.kbstar.com/a?q=x|y"));
        ownerCdp.pages.add(new CdpTarget("A5", "카드", "https://my_card.kbcard.com/{x}"));

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1", "A2");
    }


    @Test
    @DisplayName("꺼진 브라우저는 켜지 않고 읽지 않으며, 사람이 쥐고 있으면 읽지 않는다")
    void readDoesNotStartOrReadWhileHeld() {
        when(holds.human(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> control.read(OWNER, "A1"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));

        when(holds.human(OWNER)).thenReturn(false);
        UserBrowser stopped = UserBrowser.create(OWNER, "p", NOW);
        ReflectionTestUtils.setField(stopped, "id", 11L);
        when(repository.findByUserId(OWNER)).thenReturn(Optional.of(stopped));
        assertThat(control.read(OWNER, "A1").status()).isEqualTo(PageReadStatus.BROWSER_STOPPED);
        verify(revival, never()).ensureUsable(anyLong(), any());
        assertThat(ownerCdp.attached).isEmpty();
    }


    @Test
    @DisplayName("관리자가 그룹에 더한 사이트는 기본 목록처럼 목록, 읽기, 닫기, 열기, 사진에서 모두 빠진다")
    void groupBlockedSitesAreHiddenEverywhere() {
        groupBlocks("{\"version\":1,\"sites\":[\"news.example.com\"]}");

        assertThat(control.list(OWNER).tabs()).extracting(CdpTarget::id).containsExactly("A1");
        assertThat(control.read(OWNER, "A2").status()).isEqualTo(PageReadStatus.BLOCKED_SITE);
        assertThat(control.screenshot(OWNER, "A2").status()).isEqualTo(PageReadStatus.BLOCKED_SITE);
        assertThat(control.close(OWNER, List.of(new TabRef("A2", BrowserTabControl.urlHash("https://news.example.com/")))))
            .isEqualTo(new TabCloseResult(0, 1));
        assertThatThrownBy(() -> control.open(OWNER, "https://m.news.example.com/today", true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ownerCdp.attached).isEmpty();
        // 다른 그룹의 사용자에게는 막지 않는다
        assertThat(control.list(OTHER).tabs()).extracting(CdpTarget::id).containsExactly("B1");
    }


    @Test
    @DisplayName("관리자가 더한 목록을 읽지 못하거나 사용자를 찾지 못하면 모든 사이트를 막는다")
    void unreadableGroupBlocksBlockEverything() {
        groupBlocks("{\"version\":2,\"sites\":[]}");

        assertThat(control.list(OWNER).tabs()).isEmpty();
        assertThat(control.read(OWNER, "A1").status()).isEqualTo(PageReadStatus.BLOCKED_SITE);
        when(users.findById(OTHER)).thenReturn(Optional.empty());
        assertThat(control.list(OTHER).tabs()).isEmpty();
    }


    @Test
    @DisplayName("찍는 사이에 다른 문서로 옮겨 갔으면 사진을 버리고, 읽기의 사이트는 식이 돈 문서의 주소에서 얻는다")
    void dropsShotWhenDocumentChangedAndReadsSiteFromDocument() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", SAFE_SHOT));
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"/9j/AAA=\"}");
        ownerCdp.responses.put("location.href", "{\"result\":{\"value\":\"https://other.example.com/\"}}");

        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.PAGE_CHANGED);

        ownerCdp.responses.put("location.href", "{}");
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
    }


    @Test
    @DisplayName("사진은 읽기와 같은 판정을 거쳐 보이는 영역을 JPEG 로 찍고 연결을 닫으며 사이트 이름만 담는다")
    void screenshotsOwnTab() {
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", SAFE_SHOT));
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"/9j/AAA=\"}");

        PageRead shot = control.screenshot(OWNER, "A1");

        assertThat(shot.status()).isEqualTo(PageReadStatus.OK);
        assertThat(shot.image()).isEqualTo("/9j/AAA=");
        assertThat(shot.site()).isEqualTo("mail.example.com");
        assertThat(shot.text()).isEmpty();
        assertThat(shot.elements()).isEmpty();
        assertThat(ownerCdp.sent("Page.captureScreenshot").get(0).params()).containsEntry("format", "jpeg");
        assertThat(ownerCdp.closedByUs("A1")).isTrue();
        agentTabs.created(11L, "A1");
        kept.add("A2");
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.screenshot(OWNER, "A2").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
        assertThat(control.screenshot(OWNER, "B1").status()).isEqualTo(PageReadStatus.UNKNOWN_TAB);
    }


    @Test
    @DisplayName("비밀 칸에 값이 있거나 판정이 없으면 찍지 않고, 찍는 사이 다른 페이지로 가면 사진을 버린다")
    void screenshotRefusesSecretsAndDiscardsMovedPage() {
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"/9j/AAA=\"}");
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", "\"elements_truncated\":false,\"secret_filled\":true,\"frames\":[],\"frames_truncated\":false"));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED);
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        assertThat(ownerCdp.sent("Page.captureScreenshot")).isEmpty();

        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", SAFE_SHOT));
        ownerCdp.onSend = () -> {
            ownerCdp.pages.removeIf(page -> page.id().equals("A1"));
            ownerCdp.pages.add(new CdpTarget("A1", "다른 곳", "https://mail.example.com/other"));
        };
        PageRead shot = control.screenshot(OWNER, "A1");
        assertThat(shot.status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
        assertThat(shot.image()).isEmpty();
    }


    @Test
    @DisplayName("막는 사이트나 공개 웹 주소가 아닌 화면이 끼워져 있으면 찍지 않고, 공개 사이트가 끼워진 화면은 찍는다")
    void screenshotRefusesBlockedFrames() {
        groupBlocks("{\"version\":1,\"sites\":[\"accounts.google.com\"]}");
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"/9j/AAA=\"}");
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames\":[]", "\"frames\":[\"https://maps.example.com/embed\",\"https://accounts.google.com/o/oauth2\"]")));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames\":[]", "\"frames\":[\"data:text/html,x\"]")));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames_truncated\":false", "\"frames_truncated\":true")));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        assertThat(ownerCdp.sent("Page.captureScreenshot")).isEmpty();

        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames\":[]", "\"frames\":[\"https://maps.example.com/embed\"]")));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.OK);
    }


    @Test
    @DisplayName("끼운 뒤 막는 사이트로 옮겨 간 화면은 CDP 의 frame 주소로 잡아 찍지 않는다")
    void screenshotRefusesFrameThatMovedToBlockedSite() {
        groupBlocks("{\"version\":1,\"sites\":[\"tosspayments.com\"]}");
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"/9j/AAA=\"}");
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames\":[]", "\"frames\":[\"https://mail.example.com/pay\"]")));
        ownerCdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"},\"childFrames\":[{\"frame\":"
            + "{\"id\":\"F2\",\"url\":\"about:blank\"},\"childFrames\":[{\"frame\":{\"id\":\"F3\",\"url\":\"https://pay.tosspayments.com/card\"}}]}]}}");
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);
        assertThat(ownerCdp.sent("Page.captureScreenshot")).isEmpty();

        ownerCdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"},\"childFrames\":[{\"frame\":"
            + "{\"id\":\"F2\",\"url\":\"https://maps.example.com/embed\"}}]}}");
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.OK);
    }


    @Test
    @DisplayName("관리자가 더한 사이트가 끼워진 화면도 찍지 않고, 상한보다 큰 사진은 버린다")
    void screenshotRefusesGroupBlockedFrameAndLargeImage() {
        groupBlocks("{\"version\":1,\"sites\":[\"widget.example\"]}");
        ownerCdp.responses.put("Page.captureScreenshot", "{\"data\":\"" + "A".repeat(BrowserTabControl.MAX_SCREENSHOT_BASE64 + 1) + "\"}");
        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false",
            SAFE_SHOT.replace("\"frames\":[]", "\"frames\":[\"https://pay.widget.example/card\"]")));
        assertThat(control.screenshot(OWNER, "A1").status()).isEqualTo(PageReadStatus.SECRET_VISIBLE);

        ownerCdp.responses.put("Runtime.evaluate", EVALUATED.replace("\"elements_truncated\":false", SAFE_SHOT));
        PageRead large = control.screenshot(OWNER, "A1");
        assertThat(large.status()).isEqualTo(PageReadStatus.TOO_LARGE);
        assertThat(large.image()).isEmpty();
    }


    /** 사용자 OWNER 는 그룹 1, OTHER 는 그룹 2 이고 그룹 1 에 그 막는 사이트 설정이 있다. {@code null} 이면 설정 줄이 없다. */
    private void groupBlocks(String json) {
        AppUser owner = mock(AppUser.class);
        when(owner.groupId()).thenReturn(1L);
        AppUser other = mock(AppUser.class);
        when(other.groupId()).thenReturn(2L);
        when(users.findById(OWNER)).thenReturn(Optional.of(owner));
        when(users.findById(OTHER)).thenReturn(Optional.of(other));
        when(groupSettings.read(1L, GroupSetting.BROWSER_BLOCKED_SITES)).thenReturn(Optional.ofNullable(json));
        when(groupSettings.read(2L, GroupSetting.BROWSER_BLOCKED_SITES)).thenReturn(Optional.empty());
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
    private CdpTargets routed() {
        Map<URI, FakeCdp> byAddress = Map.of(OWNER_CDP, ownerCdp, OTHER_CDP, otherCdp);
        return new CdpTargets() {
            @Override
            public List<CdpTarget> list(URI cdp) {
                called.add(cdp);
                return byAddress.get(cdp).list(cdp);
            }


            @Override
            public CdpTarget create(URI cdp, String url) {
                called.add(cdp);
                return byAddress.get(cdp).create(cdp, url);
            }


            @Override
            public void activate(URI cdp, String id) {
                called.add(cdp);
                byAddress.get(cdp).activate(cdp, id);
            }


            @Override
            public void close(URI cdp, String id) {
                called.add(cdp);
                byAddress.get(cdp).close(cdp, id);
            }
        };
    }
}
