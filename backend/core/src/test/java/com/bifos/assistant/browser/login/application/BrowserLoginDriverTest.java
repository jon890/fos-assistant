package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import java.util.Collections;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 운전기가 값을 새 로그인 탭에만, 로그인 호스트의 https 최상위에만 넣는지 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의
 * 「PR1 로그인 탭과 잠금」, 스펙 REQ7, REQ8).
 */
@DisplayName("로그인 운전기")
class BrowserLoginDriverTest {

    private static final Long OWNER = 7L;
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    /** 값을 받은 사이트다. */
    private static final String SITE = "naver.com";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-7Kq";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();
    /** 브라우저 서비스의 로그인 동작 대역이다. 같은 화면 표를 CDP 대역과 함께 본다. */
    private final FakeLoginLink service = new FakeLoginLink();
    /** 서비스가 탭을 옮긴 주소다. {@code 탭 주소} 꼴이다. */
    private final List<String> navigations = new ArrayList<>();
    private final AtomicInteger opened = new AtomicInteger();
    /** 서비스가 연 전용 로그인 창이다. */
    private final Set<String> dedicated = ConcurrentHashMap.newKeySet();
    /** 탭마다 지나온 주소다. 서비스가 작업 주소로 돌아갈 때 탐색 기록에 있는지 본다. */
    private final Map<String, List<String>> history = new ConcurrentHashMap<>();
    /** 열기 표지마다 연 창이다. */
    private final Map<String, String> openings = new ConcurrentHashMap<>();
    /** 참이면 창을 연 뒤 응답을 잃는다. */
    private volatile boolean loseOpen;
    private final BrowserLoginHold loginHold = BrowserHolds.login();
    private final Map<String, Page> pages = new ConcurrentHashMap<>();
    /** 제출하면 그 탭의 화면을 바꾸는 규칙이다. */
    private volatile UnaryOperator<Page> onSubmit = UnaryOperator.identity();
    private Function<String, Page> onNavigate = url -> copy(pages.get("STUCK"), url);
    /** 탭마다 넣은 글자다. */
    private final Map<String, List<String>> typed = new ConcurrentHashMap<>();
    private final AtomicInteger origins = new AtomicInteger(1000);
    private BrowserLoginDriver driver;
    private BrowserAgentTabs agentTabs;
    /** 글자를 넣을 때 그 탭이 에이전트가 쥔 탭(원격 화면 입력을 버림)이었는가. */
    private final List<Boolean> heldWhileTyping = new ArrayList<>();


    /** 탭 하나의 화면이다. 칸은 종류와 값이다. */
    private static final class Page {
        final String url;
        final double origin;
        final List<String> kinds;
        final List<String> values;
        final boolean invalid;
        int focused = -1;
        /** 판정 식이 칸에 초점을 주며 남긴 우리가 넣은 표시다. */
        boolean marked;


        Page(String url, double origin, List<String> kinds, boolean invalid) {
            this.url = url;
            this.origin = origin;
            this.kinds = List.copyOf(kinds);
            this.values = new ArrayList<>(kinds.stream().map(kind -> "").toList());
            this.invalid = invalid;
        }
    }


    private Page page(String url, String... kinds) {
        return new Page(url, origins.incrementAndGet(), List.of(kinds), false);
    }


    private static BrowserTabControl runningTabs() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-02T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(browser(OWNER))).thenReturn(Optional.of(new RunningBrowser(browser)));
        return tabs;
    }


    /** 비서가 탭마다 일하던 주소의 기억이다. 로그인 탭을 열 때 작업 주소로 옮겨 둔다. */
    private final BrowserWorkPages workPages = new BrowserWorkPages();
    /** 브라우저 이미지가 서버보다 늦게 배포된 때다. */
    private boolean historyOnly;
    /** 전용 창의 다시 열기 요청을 거절하는 code 다. null 이면 거절하지 않는다. */
    private String reopenRefusal;
    /** 거절한 다시 열기도 새 문서를 연다. */
    private boolean refusedReopenMoves;
    /** 다음 복귀 요청은 탭을 옮긴 뒤에 거절한다. */
    private boolean refuseAfterMove;


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = runningTabs();
        agentTabs = new BrowserAgentTabs();
        driver = driver(tabs, loginHold, workPages);
        service.handler = this::serve;
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofSeconds(2));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        stuck(LOGIN, "username", "password");
        cdp.onSend = this::answer;
    }


    private LoginReads reads(BrowserTabControl tabs, BrowserLoginHold hold) {
        BrowserScreenLink screens = mock(BrowserScreenLink.class);
        when(screens.tabs(any())).thenAnswer(call -> new BrowserScreenLink.Done<>(new BrowserScreenLink.Tabs(null,
            cdp.pages.stream().map(page -> new BrowserScreenLink.Tab(page.id(), page.url())).toList())));
        return new LoginReads(tabs, new BrowserUsage(), hold, service, screens);
    }


    private BrowserLoginDriver driver(BrowserTabControl tabs, BrowserLoginHold hold, BrowserWorkPages work) {
        return new BrowserLoginDriver(tabs, hold, new BrowserUsage(), agentTabs, work, reads(tabs, hold), service, mock(SiteDisplayRefresh.class));
    }


    /**
     * 브라우저 서비스가 받는 로그인 동작을 화면 표로 흉내 낸다. 서비스처럼 http 와 공개 웹이 아닌 화면은 읽지 않고, 전용 창인지와 용도가 다르면 거절하며, 다시
     * 열기와 닫기는 전용 창에만, 작업 주소로 돌아가기는 같은 사이트 주소로만 한다. {@code historyOnly} 면 탐색 기록에 있는 주소로만 돌아가던 앞 이미지다. 탭 목록의 답은 서비스와 같은 모양이다.
     */
    private Object serve(Action action, Map<String, Object> request) {
        String tab = String.valueOf(request.get("tabId"));
        return switch (action) {
            case READ -> dedicated.contains(tab) == "login".equals(request.get("purpose")) ? served(tab) : refuse();
            case OPEN -> {
                Page stuck = pages.get(tab);
                if (stuck == null || dedicated.contains(tab) || !stuck.url.equals(request.get("url"))) {
                    yield refuse();
                }
                String created = "LOGIN" + opened.incrementAndGet();
                cdp.pages.add(new BrowserWindow(created, "", "about:blank"));
                dedicated.add(created);
                openings.put(String.valueOf(request.get("opening")), created);
                yield loseOpen ? refuse() : Map.of("tabId", created);
            }
            case REOPEN -> {
                if (!dedicated.contains(tab)) {
                    yield refuse();
                }
                String url = String.valueOf(request.get("url"));
                if (reopenRefusal == null || refusedReopenMoves) {
                    navigate(tab, url);
                }
                if (reopenRefusal != null) {
                    throw new BrowserLoginLink.Refused(reopenRefusal);
                }
                yield served(tab);
            }
            case RESUME -> {
                Page now = pages.get(tab);
                String original = String.valueOf(request.get("originalUrl"));
                String site = String.valueOf(request.get("site"));
                if (dedicated.contains(tab) || !LoginSites.belongs(WebHosts.host(original), site)) {
                    yield refuse();
                }
                if (now != null && now.url.equals(request.get("url"))) {
                    if (historyOnly && !history.getOrDefault(tab, List.of()).contains(original)) {
                        yield refuse();
                    }
                    navigate(tab, original);
                }
                if (refuseAfterMove) {
                    refuseAfterMove = false;
                    yield refuse();
                }
                yield served(tab);
            }
            case CLOSE -> {
                if (cdp.pages.stream().anyMatch(page -> page.id().equals(tab)) && !dedicated.contains(tab)) {
                    yield refuse();
                }
                pages.remove(tab);
                dedicated.remove(tab);
                if (cdp.pages.removeIf(page -> page.id().equals(tab))) {
                    cdp.closed.add(tab);
                }
                yield Map.of("closed", true);
            }
            case FILL -> {
                Page page = pages.get(tab);
                if (!dedicated.contains(tab) || page == null) {
                    yield refuse();
                }
                Map<?, ?> values = (Map<?, ?>)request.get("values");
                List<?> fields = (List<?>)request.get("fields");
                if (fields.size() != values.size() || page.kinds.stream().filter("password"::equals).count() > 1) {
                    yield refuse();
                }
                heldWhileTyping.add(agentTabs.held(11L, tab));
                page.marked = true;
                for (Object field : fields) {
                    Map<?, ?> pick = (Map<?, ?>)field;
                    String text = new String((char[])values.get(pick.get("kind")));
                    typed.computeIfAbsent(tab, ignored -> new ArrayList<>()).add(text);
                    page.values.set(((Number)pick.get("n")).intValue(), text);
                }
                pages.put(tab, onSubmit.apply(page));
                yield Map.of("submitted", true);
            }
            case CLEAR -> {
                Page page = pages.get(tab);
                if (page != null) {
                    Collections.fill(page.values, "");
                }
                yield Map.of("cleared", true);
            }
            case MARKED -> Map.of("marked", pages.entrySet().stream()
                .filter(each -> each.getValue().marked && each.getValue().url.startsWith("https://")).map(Map.Entry::getKey).toList());
            case TABS -> {
                if (request.containsKey("opening")) {
                    yield Collections.singletonMap("tabId", openings.get(String.valueOf(request.get("opening"))));
                }
                yield Map.of("tabId", tab, "tabs", cdp.pages.stream().filter(page -> page.id().equals(tab))
                    .map(page -> Collections.<String, Object>unmodifiableMap(new HashMap<>(Map.of("id", page.id(), "url", page.url())))).toList());
            }
            default -> refuse();
        };
    }


    private static Object refuse() {
        throw new BrowserLoginLink.Refused("page_changed");
    }


    private void navigate(String tab, String url) {
        navigations.add(tab + " " + url);
        history.computeIfAbsent(tab, ignored -> new ArrayList<>()).add(url);
        pages.put(tab, onNavigate.apply(url));
    }


    /** 비서가 그 주소에서 일했다. 작업 주소의 기억과 멈춘 탭의 탐색 기록에 함께 남는다. */
    private void worked(String url) {
        workPages.visit(browser(OWNER), "STUCK", url);
        history.computeIfAbsent("STUCK", ignored -> new ArrayList<>()).add(url);
    }


    private Map<String, Object> served(String tab) {
        Page page = pages.get(tab);
        if (page == null || !BrowserLoginDriver.https(page.url) || BrowserTabControl.nonPublicAddress(page.url)) {
            return null;
        }
        Map<String, Object> form = JSON.readValue(evaluate(page, "})(null)"), HashMap.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> value = (Map<String, Object>)((Map<String, Object>)form.get("result")).get("value");
        List<Map<String, Object>> elements = new ArrayList<>();
        for (int i = 0; i < page.kinds.size(); i++) {
            String kind = page.kinds.get(i);
            elements.add(Map.of("n", i, "tag", "input", "type", "password".equals(kind) ? kind : "text",
                "basic", kind, "signature", String.format("%064x", i + 1), "identity", String.format("00000000-0000-4000-8000-%012d", i)));
        }
        return FakeLoginLink.read("F-" + tab, page.url, value, Map.of("top", true, "url", page.url, "timeOrigin", page.origin, "texts", List.of(),
            "elements", elements));
    }


    private void stuck(String url, String... kinds) {
        cdp.pages.add(new BrowserWindow("STUCK", "", url));
        history.computeIfAbsent("STUCK", ignored -> new ArrayList<>()).add(url);
        pages.put("STUCK", page(url, kinds));
    }


    /** 보낸 명령마다 화면을 바꾸고 판정 식의 답을 정한다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        Page now = pages.get(last.targetId());
        switch (last.method()) {
            case "Page.navigate" -> pages.put(last.targetId(), onNavigate.apply(String.valueOf(last.params().get("url"))));
            case "Input.insertText" -> {
                heldWhileTyping.add(agentTabs.held(11L, last.targetId()));
                typed.computeIfAbsent(last.targetId(), id -> new ArrayList<>()).add(String.valueOf(last.params().get("text")));
                now.values.set(now.focused, String.valueOf(last.params().get("text")));
            }
            case "Input.dispatchMouseEvent" -> {
                if ("mouseReleased".equals(last.params().get("type"))) {
                    pages.put(last.targetId(), onSubmit.apply(now));
                }
            }
            case "Runtime.evaluate" -> cdp.responses.put("Runtime.evaluate", evaluate(now, String.valueOf(last.params().get("expression"))));
            default -> {
            }
        }
    }


    @Test
    @DisplayName("차례가 지난 뒤에도 사람 할 일을 마치기 전에는 로그인 탭을 지키고, 판단이 끝을 보면 기억한 작업 주소에서 이어 간다")
    void resumesWorkAfterTurnHoldLapses() {
        String workUrl = "https://pay.naver.com/orders";
        AtomicBoolean approved = new AtomicBoolean();
        onSubmit = page -> page(LOGIN);
        onNavigate = url -> approved.get() && workUrl.equals(url) ? page(workUrl) : page(LOGIN, "username", "password");
        // 비서가 주문 화면에서 일하다 로그인 화면으로 넘어갔다
        worked(workUrl);
        TestClock clock = new TestClock();
        clock.set(Instant.parse("2026-12-06T00:00:00Z"));
        Duration hold = Duration.ofMinutes(5);
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofSeconds(20), hold, Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10),
            Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        // 로그인 카드가 10분을 넘겨 사람 차지를 만들지 않는 일이다. 줄은 그 일을 빼지만 로그인 탭은 지킨다
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        BrowserTurns turns = new BrowserTurns(charge, (userId, key, human) -> HolderState.PARKED, mock(ApplicationEventPublisher.class),
            LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, Mockito.mock(BrowserScreenLifecycle.class), mock(BrowserSeats.class));
        assertThat(turns.request(OWNER, "turn:1", null, false).granted()).isTrue();
        LoginTab loginTab = open();
        assertThat(loginTab.workUrl()).isEqualTo(workUrl);
        Judged waiting = driver.fill(browser(OWNER), loginTab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);
        SavedLogins saved = mock(SavedLogins.class);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved);
        // 판단은 처음에 휴대폰 승인을 기다린다고 보고, 승인 뒤에는 끝이라고 본다
        LoginJudging judging = mock(LoginJudging.class);
        when(judging.statusOn(any(), any())).thenAnswer(call -> Optional.of(approved.get() ? JudgeStatus.DONE : JudgeStatus.HUMAN));
        BrowserLogins logins = new BrowserLogins(driver, judging, mock(LoginFill.class), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class),
            cards, BrowserLoginsTest.passthroughSteps(), clock);
        UUID key = UUID.randomUUID();
        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            waiting.progress(), loginTab));
        turns.refresh(OWNER);
        clock.advance(hold.plusSeconds(1));
        turns.refresh(OWNER);
        logins.expire();

        assertThat(turns.known(OWNER, "turn:1")).isFalse();
        CardLoginFinish finish = new CardLoginFinish(logins, judging);
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, "STUCK", null, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().tab).isSameAs(loginTab);
        assertThat(cdp.closed).isEmpty();
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).containsExactly(loginTab.tab());

        approved.set(true);
        pages.put(loginTab.tab(), page(workUrl));
        finish.confirmApproval(browser(OWNER), key, "STUCK", null, () -> false);
        logins.end(key, true);
        turns.handOver(OWNER, "turn:1", "turn:2");

        assertThat(driver.inspect(browser(OWNER), "STUCK")).get().satisfies(form -> {
            assertThat(form.url()).isEqualTo(workUrl);
            assertThat(form.count("username") + form.count("password") + form.count("code")).isZero();
        });
        assertThat(cdp.closed).containsExactly(loginTab.tab());
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(turns.request(OWNER, "turn:2", null, false).granted()).as("자리를 잃은 일을 이어 가는 turn 은 빈 줄에서 바로 받는다").isTrue();
    }


    @Test
    @DisplayName("브라우저 관리 proxy 에 닿지 못하는 동안 마침 단추를 누르면 로그인을 확인하지 못했다고 하지 않고 브라우저를 잠시 쓸 수 없다고 알린다")
    void finishDuringProxyRestartReportsUnavailableBrowser() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        when(tabs.running(browser(OWNER))).thenThrow(new ApiException(ErrorCode.BROWSER_UNAVAILABLE, "restarting"));
        BrowserLoginDriver unreachable = driver(tabs, loginHold, workPages);
        TestClock clock = new TestClock();
        LoginCards cards = BrowserLoginsTest.cards(unreachable, mock(SavedLogins.class));
        LoginJudging judging = new JudgeDoubles().judging(new LoginScreens(unreachable, reads(tabs, loginHold), service, loginHold), cards, clock);
        BrowserLogins logins = new BrowserLogins(unreachable, judging, mock(LoginFill.class), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class),
            cards, BrowserLoginsTest.passthroughSteps(), clock);

        assertThatThrownBy(() -> new CardLoginFinish(logins, judging).confirmApproval(browser(OWNER), UUID.randomUUID(), "STUCK", 41L, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_UNAVAILABLE));
    }


    @Test
    @DisplayName("다시 연 로그인 화면이 응답하지 않아 이전 양식이 남으면 다시 연 것으로 보지 않고, 사이트가 살아난 뒤에는 다시 연다")
    void unansweredReopenIsNotOpened() {
        LoginTab loginTab = open();
        reopenRefusal = "timeout";

        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.NO_RESPONSE);
        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.NO_RESPONSE);

        reopenRefusal = null;
        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.OPENED);
    }


    @Test
    @DisplayName("다시 열기 요청이 실패했어도 새 문서가 열렸으면 다시 연 것으로 본다")
    void failedReopenWithNewDocumentIsOpened() {
        LoginTab loginTab = open();
        reopenRefusal = "timeout";
        refusedReopenMoves = true;

        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.OPENED);
    }


    @Test
    @DisplayName("주소에 # 이 있어도 이동이 실패하고 문서가 그대로면 다시 연 것으로 보지 않는다")
    void failedInPlaceReopenIsNotOpened() {
        LoginTab opened = open();
        LoginTab loginTab = new LoginTab(opened.tab(), opened.loginHost(), opened.release(), LOGIN + "#/login");
        reopenRefusal = "page_changed";

        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.NO_RESPONSE);
    }


    @Test
    @DisplayName("로그인 탭이 사라졌거나 브라우저가 꺼져 다시 열지 못한 것은 사이트가 응답하지 않는 것과 나눈다")
    void reopenWithoutTabOrBrowserFails() {
        LoginTab loginTab = open();
        reopenRefusal = "timeout";
        cdp.pages.removeIf(page -> page.id().equals(loginTab.tab()));
        pages.remove(loginTab.tab());
        assertThat(driver.reopen(browser(OWNER), loginTab)).isEqualTo(TabReopen.FAILED);

        // 켜진 브라우저가 없는 사용자다
        assertThat(driver.reopen(browser(OWNER + 1), loginTab)).isEqualTo(TabReopen.FAILED);
    }


    @Test
    @DisplayName("작업 주소를 모르면 탐색 기록에서 짐작하지 않고 로그인 탭을 연 주소를 다시 연다")
    void reopensStartWithoutWorkUrl() {
        cdp.responses.put("Page.getNavigationHistory", JSON.writeValueAsString(Map.of("currentIndex", 0,
            "entries", List.of(Map.of("url", LOGIN, "userTypedURL", "https://www.naver.com/orders")))));
        LoginTab loginTab = open();

        assertThat(loginTab.workUrl()).isNull();
        assertThat(driver.resumeWork(browser(OWNER), loginTab)).isTrue();
        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + LOGIN);
    }


    @ParameterizedTest
    @CsvSource({"https://www.naver.com/orders", "https://orders.example.com/orders", LOGIN})
    @DisplayName("로그인이 끝나면 기억한 같은 사이트의 작업 주소로 돌아가고, 돌아간 화면이 어디든 다시 판정해 끝을 뒤집지 않는다")
    void returnsToRememberedWorkUrl(String destination) {
        String workUrl = "https://shopping.naver.com/item/1";
        worked(workUrl);
        onNavigate = url -> workUrl.equals(url) ? page(destination) : page(LOGIN, "username", "password");
        LoginTab loginTab = open();

        assertThat(driver.resumeWork(browser(OWNER), loginTab)).isTrue();
        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + workUrl);
    }


    @Test
    @DisplayName("기억한 작업 주소가 로그인과 다른 등록 도메인이면 서비스가 돌아가지 않아 작업 복귀는 실패이고, 멈춘 탭은 지금 주소만 새로 고친다")
    void otherSiteWorkUrlIsNotResumed() {
        worked("https://shopping.example.com/item/1");
        LoginTab loginTab = open();

        assertThat(driver.resumeWork(browser(OWNER), loginTab)).isFalse();
        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + LOGIN);
        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", LOGIN)).isTrue();
    }


    @Test
    @DisplayName("사이트가 기록을 바꿔치기하며 로그인 화면으로 옮겨 작업 주소가 탐색 기록에 없어도 비서가 연 작업 주소로 돌아간다")
    void returnsToWorkUrlMissingFromHistory() {
        String workUrl = "https://shopping.naver.com/orders";
        workPages.visit(browser(OWNER), "STUCK", workUrl);
        onNavigate = url -> workUrl.equals(url) ? page(workUrl) : page(LOGIN, "username", "password");

        assertThat(driver.resumeWork(browser(OWNER), open())).isTrue();

        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + workUrl);
        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", LOGIN)).isFalse();
    }


    @Test
    @DisplayName("새로 고침이 로그인 화면을 다른 주소로 옮기면 도착한 주소에 돌아가지 못했다고 적는다")
    void remembersWhereRefreshLanded() {
        String firstStep = "https://nid.naver.com/nidlogin.login?step=1";
        worked("https://shopping.example.com/item/1");
        LoginTab loginTab = open();
        onNavigate = url -> page(firstStep, "username", "password");

        assertThat(driver.resumeWork(browser(OWNER), loginTab)).isFalse();

        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", firstStep)).isTrue();
        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", LOGIN)).isFalse();
    }


    @Test
    @DisplayName("작업 주소로 옮긴 뒤에 거절됐어도 탭이 작업 주소에 있으면 돌아간 것으로 보고 로그인 알림을 남기지 않는다")
    void movedThenRefusedCountsAsReturned() {
        String workUrl = "https://shopping.naver.com/orders";
        worked(workUrl);
        LoginTab loginTab = open();
        onNavigate = url -> workUrl.equals(url) ? page(workUrl) : page(LOGIN, "username", "password");
        refuseAfterMove = true;

        assertThat(driver.resumeWork(browser(OWNER), loginTab)).isTrue();

        assertThat(refuseAfterMove).isFalse();
        assertThat(pages.get("STUCK").url).isEqualTo(workUrl);
        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", workUrl)).isFalse();
    }


    @Test
    @DisplayName("앞 브라우저 이미지가 기록에 없는 작업 주소를 거절하면 로그인 화면을 새로 고치고 돌아가지 못했다고 적는다")
    void refreshesLoginPageWhenOlderServiceRefuses() {
        historyOnly = true;
        workPages.visit(browser(OWNER), "STUCK", "https://shopping.naver.com/orders");

        assertThat(driver.resumeWork(browser(OWNER), open())).isFalse();

        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + LOGIN);
        assertThat(workPages.leftOnLogin(browser(OWNER), "STUCK", LOGIN)).isTrue();
    }


    @Test
    @DisplayName("창을 연 응답을 잃으면 같은 열기 표지로 그 창을 찾아 닫고, 로그인 잠금을 풀고 열기 실패로 끝낸다")
    void lostOpenAnswerClosesOpenedTab() {
        loseOpen = true;

        assertThat(driver.open(browser(OWNER), "STUCK")).isEmpty();

        assertThat(service.requests(Action.TABS)).singleElement().satisfies(lookup -> assertThat(lookup).containsKey("opening"));
        assertThat(cdp.closed).containsExactly("LOGIN1");
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
    }


    @Test
    @DisplayName("비서가 일하던 주소가 멈춘 탭의 로그인 주소와 같으면 작업 주소로 삼지 않는다")
    void loginUrlIsNotWorkUrl() {
        workPages.visit(browser(OWNER), "STUCK", LOGIN);

        assertThat(open().workUrl()).isNull();
    }


    private Page copy(Page from, String url) {
        Page page = new Page(url, origins.incrementAndGet(), from.kinds, from.invalid);
        return page;
    }


    private String evaluate(Page page, String source) {
        String expression = source.strip();
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("url", page == null ? "about:blank" : page.url);
        state.put("top", true);
        state.put("timeOrigin", page == null ? 1.0 : page.origin);
        state.put("newPassword", false);
        state.put("marked", page != null && page.marked);
        List<Map<String, Object>> fields = new ArrayList<>();
        for (int i = 0; page != null && i < page.kinds.size(); i++) {
            fields.add(Map.of("n", i, "kind", page.kinds.get(i), "empty", page.values.get(i).isEmpty(), "invalid", page.invalid));
        }
        state.put("fields", fields);
        String command = expression.substring(expression.lastIndexOf("})(") + 3, expression.length() - 1);
        if (!"null".equals(command)) {
            Map<?, ?> parsed = JSON.readValue(command, HashMap.class);
            state.put("ok", true);
            switch (String.valueOf(parsed.get("op"))) {
                case "focus" -> {
                    page.focused = (Integer)parsed.get("n");
                    page.marked = true;
                }
                case "mark" -> page.marked = true;
                case "submit" -> {
                    state.put("enter", false);
                    state.put("x", 10);
                    state.put("y", 20);
                }
                case "clear" -> {
                    List<?> kinds = (List<?>)parsed.get("kinds");
                    for (int i = 0; i < page.kinds.size(); i++) {
                        if (kinds.contains(page.kinds.get(i))) {
                            page.values.set(i, "");
                        }
                    }
                }
                default -> state.put("ok", false);
            }
        }
        return JSON.writeValueAsString(Map.of("result", Map.of("value", state)));
    }


    private static LoginValues values(String... pairs) {
        Map<String, byte[]> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new LoginValues(map);
    }


    private LoginTab open() {
        return driver.open(browser(OWNER), "STUCK").orElseThrow();
    }


    @Test
    @DisplayName("로그인 잠금을 잡고 새 로그인 탭에 넣어 제출하며, 로그인 호스트 밖으로 가면 판단을 부를 LEFT 이고 멈춘 탭에는 넣지 않는다")
    void fillsNewLoginTabOnly() {
        AtomicInteger relayCloses = new AtomicInteger();
        loginHold.watch(11L, relayCloses::incrementAndGet);
        onSubmit = page -> page("https://shopping.naver.com/");

        LoginTab tab = open();

        assertThat(relayCloses).hasValue(1);
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isTrue();
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).containsExactly(tab.tab());
        assertThat(tab.loginHost()).isEqualTo("nid.naver.com");
        assertThat(service.requests(Action.OPEN)).singleElement().satisfies(open -> assertThat(open).containsEntry("tabId", "STUCK").containsKey("opening"));
        assertThat(navigations).containsExactly(tab.tab() + " " + LOGIN);

        Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

        assertThat(judged.step()).isEqualTo(LoginStep.LEFT);
        assertThat(judged.submitted()).isTrue();
        assertThat(heldWhileTyping).containsOnly(true);
        assertThat(agentTabs.held(11L, tab.tab())).as("넣은 뒤에는 원격 화면 입력을 다시 받는다").isFalse();
        assertThat(typed).containsOnlyKeys(tab.tab());
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET);
        assertThat(cdp.sent).filteredOn(sent -> sent.targetId().equals("STUCK")).noneMatch(sent -> sent.method().startsWith("Input."));

        assertThat(driver.close(browser(OWNER), tab.tab(), Set.of())).isTrue();
        tab.release().close();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(cdp.closed).containsExactly(tab.tab());
    }


    @Test
    @DisplayName("판단 없이 실제 칸으로 넣을 때는 카드에서 미리 받는 비밀번호를 아이디 화면에 보내지 않는다")
    void usernameFirstUsesOnlyActualFields() {
        onNavigate = url -> page(LOGIN, "username");
        onSubmit = page -> page("https://nid.naver.com/password", "password");
        LoginTab tab = open();

        Judged refused = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);
        assertThat(refused.submitted()).isFalse();
        assertThat(typed).isEmpty();
        Judged username = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER), SITE);
        assertThat(username.submitted()).isTrue();
        assertThat(typed.get(tab.tab())).containsExactly(USER);

        onSubmit = page -> page("https://nid.naver.com/code", "code");
        Judged password = driver.fill(browser(OWNER), tab, username.progress(), values("password", SECRET), SITE);
        assertThat(password.step()).isEqualTo(LoginStep.CODE);
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET);
    }


    @Test
    @DisplayName("같은 문서에 aria-invalid 가 뜨면 WRONG 이고 넣은 칸을 비운다")
    void wrongOnSameDocumentClearsFields() {
        onSubmit = page -> {
            Page wrong = new Page(page.url, page.origin, page.kinds, true);
            wrong.values.set(0, USER);
            wrong.values.set(1, SECRET);
            return wrong;
        };
        LoginTab tab = open();

        Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

        assertThat(judged.step()).isEqualTo(LoginStep.WRONG);
        assertThat(pages.get(tab.tab()).values).containsOnly("");
    }


    @Test
    @DisplayName("제출 뒤 같은 문서에서 로그인 칸이 모두 사라지면(카카오 계정의 추가 인증) 판정 식은 끝을 정하지 않고 UNKNOWN 으로 판단에 넘긴다")
    void settledOnSameDocumentWithoutFields() {
        onSubmit = page -> new Page(page.url, page.origin, List.of(), false);
        LoginTab tab = open();

        Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

        assertThat(judged.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(judged.submitted()).isTrue();
    }


    @Test
    @DisplayName("제출해도 같은 문서에 값이 그대로 남아 상한을 넘기면 UNKNOWN 이고 넣은 칸을 비운다")
    void timeoutClearsFields() {
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(200));
        LoginTab tab = open();

        Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

        assertThat(judged.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(judged.form()).isNotNull();
        assertThat(pages.get(tab.tab()).values).containsOnly("");
    }


    @Test
    @DisplayName("같은 문서에 값이 남았어도 사이트가 안내 창으로 답했으면 상한까지 기다리지 않고, 답한 흔적이 없으면 상한까지 기다린다")
    void answeredSiteEndsAwaitBeforeLimit() {
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofSeconds(3));
        LoginTab tab = open();
        pages.get(tab.tab()).values.set(0, USER);
        pages.get(tab.tab()).values.set(1, SECRET);
        LoginForm form = driver.inspect(browser(OWNER), tab.tab()).orElseThrow();
        LoginForm.Progress progress = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), form.timeOrigin(), Set.of("username", "password"), false);

        // 상한이 넉넉해 답한 흔적을 보지 않으면 뚜렷하게 늦는다
        assertThat(awaited(tab, form, progress, () -> true)).isLessThan(Duration.ofSeconds(2));
        assertThat(awaited(tab, form, progress, () -> false)).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
    }


    private Duration awaited(LoginTab tab, LoginForm form, LoginForm.Progress progress, BooleanSupplier answered) {
        long started = System.nanoTime();
        assertThat(driver.onService(browser(OWNER), target -> driver.awaitOn(browser(OWNER), target, tab.tab(), progress, form.timeOrigin(), answered)))
            .hasValueSatisfying(judged -> assertThat(judged.step()).isEqualTo(LoginStep.UNKNOWN));
        return Duration.ofNanos(System.nanoTime() - started);
    }


    @Test
    @DisplayName("로그인 탭에 닫지 않은 확인 창(confirm)이 떠 있으면 화면 안정 기다림이 상한까지 기다리지 않고 바로 끝나며, 창이 닫히면 다시 화면을 읽는다")
    void openDialogEndsAwaitEarly() {
        driver.dialog("STUCK", true);
        long started = System.nanoTime();

        Optional<LoginForm> blocked = driver.settle(browser(OWNER), "STUCK");

        assertThat(blocked).as("창이 떠 있으면 읽은 화면이 없다").isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        driver.dialog("STUCK", false);
        assertThat(driver.settle(browser(OWNER), "STUCK")).isPresent();
    }


    @Test
    @DisplayName("다시 뜬 뒤 점검은 우리가 칸에 넣은 표시가 남은 로그인 탭만 닫고, 잠금이 지키는 탭과 멈춘 탭은 두며 꺼진 브라우저는 건너뛴다")
    void sweepClosesOnlyMarkedTabs() {
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(200));
        LoginTab tab = open();
        driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

        assertThat(driver.closeLeftLoginTabs(browser(OWNER), Set.of())).isZero();

        // 다시 뜬 Control Plane 은 잠금을 모른다
        BrowserLoginDriver restarted = driver(runningTabs(), BrowserHolds.login(), new BrowserWorkPages());
        assertThat(restarted.closeLeftLoginTabs(browser(OWNER), Set.of())).isEqualTo(1);
        assertThat(cdp.pages).extracting(BrowserWindow::id).containsExactly("STUCK");
        assertThat(restarted.closeLeftLoginTabs(browser(99L), Set.of())).isZero();
    }


    @Test
    @DisplayName("다시 뜬 뒤 점검은 간편인증의 본인 정보가 든 작업 창을 작업 창으로 닫고, 열린 결제 카드의 탭과 보통 탭은 둔다")
    void sweepClosesSimpleAuthWindow() {
        List.of("AUTH", "PAYMENT").forEach(id -> cdp.pages.add(new BrowserWindow(id, "", LOGIN)));
        service.handler = (action, request) -> {
            boolean auth = "auth".equals(request.get("purpose"));
            if (action == Action.MARKED) {
                return Map.of("marked", List.of(), "auth", List.of("AUTH", "PAYMENT"));
            }
            return action == Action.CLOSE && auth ? Map.of("closed", true) : serve(action, request);
        };
        BrowserLoginDriver restarted = driver(runningTabs(), BrowserHolds.login(), new BrowserWorkPages());

        assertThat(restarted.closeLeftLoginTabs(browser(OWNER), Set.of("PAYMENT"))).isEqualTo(1);

        assertThat(service.requests(Action.CLOSE)).extracting(request -> request.get("tabId") + ":" + request.get("purpose"))
            .containsExactly("AUTH:auth", "STUCK:login");
    }


    @Test
    @DisplayName("값을 넣기 전에 다시 뜬 Control Plane 도 지키지 않는 탭마다 닫기를 보내 남은 전용 로그인 창만 닫고, 서비스가 거절한 보통 탭은 둔다")
    void sweepClosesUnfilledLoginTab() {
        open();

        BrowserLoginDriver restarted = driver(runningTabs(), BrowserHolds.login(), new BrowserWorkPages());

        assertThat(restarted.closeLeftLoginTabs(browser(OWNER), Set.of())).isEqualTo(1);
        assertThat(cdp.pages).extracting(BrowserWindow::id).containsExactly("STUCK");
        assertThat(cdp.closed).containsExactly("LOGIN1");
    }


    @Test
    @DisplayName("기동 점검이 탭 목록을 모으는 중 새 로그인 잠금이 잡히면 기존 전용 창도 닫지 않는다")
    void sweepSkipsWhenLoginStartsDuringListing() {
        open();
        BrowserLoginHold restartedHold = BrowserHolds.login();
        BrowserLoginDriver restarted = driver(runningTabs(), restartedHold, new BrowserWorkPages());
        List<BrowserUsageHandle> handles = new ArrayList<>();
        service.handler = (action, request) -> {
            if (action == Action.MARKED) {
                handles.add(restartedHold.hold(BrowserKeys.browser(OWNER), 11L));
            }
            return serve(action, request);
        };

        try {
            assertThat(restarted.closeLeftLoginTabs(browser(OWNER), Set.of())).isZero();
            assertThat(service.requests(Action.CLOSE)).isEmpty();
        } finally {
            handles.forEach(BrowserUsageHandle::close);
        }
    }


    @Test
    @DisplayName("열린 결제 카드의 팝업과 그 팝업을 연 전용 창은 기동 점검이 닫지 않는다")
    void sweepKeepsPaymentPopupAndParent() {
        LoginTab tab = open();
        BrowserLoginDriver restarted = driver(runningTabs(), BrowserHolds.login(), new BrowserWorkPages());
        service.handler = (action, request) -> action == Action.TABS && tab.tab().equals(request.get("tabId"))
            ? Map.of("tabs", List.of(Map.of("id", tab.tab()), Map.of("id", "PAYMENT"))) : serve(action, request);

        assertThat(restarted.closeLeftLoginTabs(browser(OWNER), Set.of("PAYMENT"))).isZero();
        assertThat(service.requests(Action.CLOSE)).noneMatch(request -> tab.tab().equals(request.get("tabId")));
    }


    @Test
    @DisplayName("다른 정리가 먼저 닫은 로그인 탭을 다시 닫으면 닫힌 것으로 보고 닫기 실패 경고를 남기지 않는다")
    void closingGoneTabIsQuiet() {
        LoginTab tab = open();
        assertThat(driver.close(browser(OWNER), tab.tab(), Set.of())).isTrue();
        Logger logger = (Logger)LoggerFactory.getLogger(BrowserLoginDriver.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThat(driver.close(browser(OWNER), tab.tab(), Set.of())).isTrue();
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).noneMatch(event -> event.getLevel() == Level.WARN);
    }


    /** 감지 식이 보내는 바인딩 사건이다. 첫 줄은 제출한 문서의 주소다. */
    private static String submit(String url, String username, String password) {
        String payload = url + "\n" + JSON.writeValueAsString(Map.of("username", username, "password", password));
        return JSON.writeValueAsString(Map.of("name", "fosLoginSubmit", "payload", payload));
    }


    @Test
    @DisplayName("제출 감지는 로그인 호스트의 사건만 받고 유지 상태를 값과 함께 넘긴다")
    void watchesSubmitOnLoginHost() {
        List<Boolean> kept = new ArrayList<>();
        Map<String, String> input = Map.of("username", USER, "password", SECRET);
        LoginSubmitWatch.submitted(JSON.valueToTree(Map.of("type", "submitted", "host", "redirect.example.com",
            "keep", true, "values", input)), "nid.naver.com", values -> kept.add(values.keep().orElse(null)));
        assertThat(kept).isEmpty();
        LoginSubmitWatch.submitted(JSON.valueToTree(Map.of("type", "submitted", "host", "nid.naver.com",
            "keep", true, "values", input)), "nid.naver.com", values -> kept.add(values.keep().orElse(null)));
        assertThat(kept).containsExactly(true);
    }


    @Test
    @DisplayName("2단계 인증 칸이 뜨면 CODE 이고 인증번호를 넣어 제출하면 로그인 호스트를 벗어난 화면을 판단에 넘긴다")
    void codeStep() {
        onSubmit = page -> page("https://nid.naver.com/2fa", "code");
        LoginTab tab = open();

        Judged first = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);
        assertThat(first.step()).isEqualTo(LoginStep.CODE);
        assertThat(first.form().cardFields(LoginStep.CODE)).containsExactly("code");

        onSubmit = page -> page("https://www.naver.com/");
        Judged second = driver.fill(browser(OWNER), tab, first.progress(), values("code", "123456"), SITE);

        assertThat(second.step()).isEqualTo(LoginStep.LEFT);
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET, "123456");
    }


    @Test
    @DisplayName("같은 호스트에 새 문서가 열리고 로그인 칸이 없으면 판정 식은 끝을 정하지 않고 UNKNOWN 이다")
    void settledOnSameHost() {
        onSubmit = page -> page("https://nid.naver.com/approve");
        LoginTab tab = open();

        assertThat(driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE).step()).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("http 나 브라우저 안 주소의 멈춘 탭이면 로그인 탭을 열지 않고 잠그지도 않는다")
    void refusesToOpenUnsafeTabs() {
        for (String url : List.of("http://nid.naver.com/login", "https://localhost/login")) {
            cdp.pages.clear();
            stuck(url, "username", "password");

            assertThat(driver.open(browser(OWNER), "STUCK")).as(url).isEmpty();
            assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        }
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("합성 은행의 로그인 화면도 로그인 탭을 열고 카드로 받은 값을 넣어 제출한다")
    void fillsSyntheticBankLogin() {
        cdp.pages.clear();
        stuck("https://login.bank.example/signin", "username", "password");
        onSubmit = page -> page("https://www.bank.example/");

        LoginTab tab = open();
        Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), "bank.example");

        assertThat(tab.loginHost()).isEqualTo("login.bank.example");
        assertThat(judged.step()).isEqualTo(LoginStep.LEFT);
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET);
    }


    @Test
    @DisplayName("넣기 직전에 다른 등록 도메인으로 갔거나, https 가 아니거나, 비밀번호 칸이 둘이거나, 받은 칸이 다르면 넣지 않고, 같은 등록 도메인의 다른 호스트에는 넣는다")
    void refusesToFillChangedPages() {
        LoginTab tab = open();
        Map<String, Page> cases = new LinkedHashMap<>();
        cases.put("다른 사이트", page("https://evil.example.com/login", "username", "password"));
        cases.put("http", page("http://nid.naver.com/login", "username", "password"));
        cases.put("비밀번호 칸 둘", page(LOGIN, "password", "password"));
        cases.put("끼워진 화면 안의 칸(최상위에 칸 없음)", page(LOGIN));

        for (Map.Entry<String, Page> each : cases.entrySet()) {
            pages.put(tab.tab(), each.getValue());

            Judged judged = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);

            assertThat(typed).as(each.getKey()).isEmpty();
            assertThat(judged.submitted()).as(each.getKey()).isFalse();
            assertThat(judged.step()).as(each.getKey()).isNotEqualTo(LoginStep.DONE);
        }
        pages.put(tab.tab(), page(LOGIN, "username", "password"));
        driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("password", SECRET), SITE);
        assertThat(typed).as("받은 칸이 화면 칸과 다름").isEmpty();

        pages.put(tab.tab(), page("https://m.naver.com/login", "username", "password"));
        Judged sameSite = driver.fill(browser(OWNER), tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET), SITE);
        assertThat(typed.get(tab.tab())).as("같은 등록 도메인의 다른 호스트").containsExactly(USER, SECRET);
        assertThat(sameSite.submitted()).isTrue();
        assertThat(sameSite.progress().loginHost()).isEqualTo("m.naver.com");
    }

    /** 서버 길의 유지 누르기가 누른 뒤 뜬 확인 창을 다루는 방법이다(login-keep 설계 「유지 누르기의 확인 창」, DECISION14). */
}
