package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserWorkPages;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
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
import com.bifos.assistant.browser.domain.CdpTarget;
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
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Nested;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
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
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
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
    private final BrowserLoginHold loginHold = new BrowserLoginHold();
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
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        return tabs;
    }


    /** 비서가 탭마다 일하던 주소의 기억이다. 로그인 탭을 열 때 작업 주소로 옮겨 둔다. */
    private final BrowserWorkPages workPages = new BrowserWorkPages();


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = runningTabs();
        agentTabs = new BrowserAgentTabs(cdp, Clock.systemUTC());
        driver = driver(tabs, loginHold, workPages);
        service.handler = this::serve;
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofSeconds(2));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        stuck(LOGIN, "username", "password");
        cdp.onSend = this::answer;
    }


    private BrowserLoginDriver driver(BrowserTabControl tabs, BrowserLoginHold hold, BrowserWorkPages work) {
        BrowserScreenLink screens = mock(BrowserScreenLink.class);
        when(screens.tabs(any(), any())).thenAnswer(call -> new BrowserScreenLink.Done<>(new BrowserScreenLink.Tabs(null,
            cdp.pages.stream().map(page -> new BrowserScreenLink.Tab(page.id(), page.url())).toList())));
        LoginReads reads = new LoginReads(tabs, new BrowserUsage(), hold, service, screens);
        return new BrowserLoginDriver(tabs, cdp, cdp, hold, new BrowserUsage(), agentTabs, work, reads, service);
    }


    /**
     * 브라우저 서비스가 받는 로그인 동작을 화면 표로 흉내 낸다. 서비스처럼 http 와 공개 웹이 아닌 화면은 읽지 않고, 전용 창인지와 용도가 다르면 거절하며, 다시
     * 열기와 닫기는 전용 창에만, 작업 주소로 돌아가기는 탐색 기록에 있는 같은 사이트 주소로만 한다. 탭 목록의 답은 서비스와 같은 모양이다.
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
                cdp.pages.add(new CdpTarget(created, "", "about:blank"));
                dedicated.add(created);
                openings.put(String.valueOf(request.get("opening")), created);
                yield loseOpen ? refuse() : Map.of("tabId", created);
            }
            case REOPEN -> {
                if (!dedicated.contains(tab)) {
                    yield refuse();
                }
                String url = String.valueOf(request.get("url"));
                navigate(tab, url);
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
                    if (!history.getOrDefault(tab, List.of()).contains(original)) {
                        yield refuse();
                    }
                    navigate(tab, original);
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
        workPages.visit(OWNER, "STUCK", url);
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
        return FakeLoginLink.read("F-" + tab, page.url, value, Map.of("top", true, "url", page.url, "timeOrigin", page.origin, "texts", List.of(),
            "elements", List.of()));
    }


    private void stuck(String url, String... kinds) {
        cdp.pages.add(new CdpTarget("STUCK", "", url));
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
            Duration.ofSeconds(15));
        // 로그인 카드가 10분을 넘겨 사람 차지를 만들지 않는 일이다. 줄은 그 일을 빼지만 로그인 탭은 지킨다
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        BrowserTurns turns = new BrowserTurns(charge, (userId, key, human) -> HolderState.PARKED, mock(ApplicationEventPublisher.class),
            LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, Mockito.mock(BrowserScreenLifecycle.class));
        assertThat(turns.request(OWNER, "turn:1", null, false).granted()).isTrue();
        LoginTab loginTab = open();
        assertThat(loginTab.workUrl()).isEqualTo(workUrl);
        Judged waiting = driver.fill(OWNER, loginTab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));
        SavedLogins saved = mock(SavedLogins.class);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved);
        // 판단은 처음에 휴대폰 승인을 기다린다고 보고, 승인 뒤에는 끝이라고 본다
        LoginJudging judging = mock(LoginJudging.class);
        when(judging.statusOn(any(), any())).thenAnswer(call -> Optional.of(approved.get() ? JudgeStatus.DONE : JudgeStatus.HUMAN));
        BrowserLogins logins = new BrowserLogins(driver, judging, mock(LoginFill.class), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class),
            cards, BrowserLoginsTest.passthroughSteps(), clock);
        UUID key = UUID.randomUUID();
        logins.adopt(key, OWNER, new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            waiting.progress(), loginTab));
        turns.refresh(OWNER);
        clock.advance(hold.plusSeconds(1));
        turns.refresh(OWNER);
        logins.expire();

        assertThat(turns.known(OWNER, "turn:1")).isFalse();
        CardLoginFinish finish = new CardLoginFinish(logins, judging, new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC()));
        assertThatThrownBy(() -> finish.confirmApproval(OWNER, key, "STUCK", null))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(logins.entry(OWNER, key).orElseThrow().tab).isSameAs(loginTab);
        assertThat(cdp.closed).isEmpty();
        assertThat(loginHold.guarded(OWNER)).containsExactly(loginTab.tab());

        approved.set(true);
        pages.put(loginTab.tab(), page(workUrl));
        finish.confirmApproval(OWNER, key, "STUCK", null);
        logins.end(key, true);
        turns.handOver(OWNER, "turn:1", "turn:2");

        assertThat(driver.inspect(OWNER, "STUCK")).get().satisfies(form -> {
            assertThat(form.url()).isEqualTo(workUrl);
            assertThat(form.count("username") + form.count("password") + form.count("code")).isZero();
        });
        assertThat(cdp.closed).containsExactly(loginTab.tab());
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(turns.request(OWNER, "turn:2", null, false).granted()).as("자리를 잃은 일을 이어 가는 turn 은 빈 줄에서 바로 받는다").isTrue();
    }


    @Test
    @DisplayName("작업 주소를 모르면 탐색 기록에서 짐작하지 않고 로그인 탭을 연 주소를 다시 연다")
    void reopensStartWithoutWorkUrl() {
        cdp.responses.put("Page.getNavigationHistory", JSON.writeValueAsString(Map.of("currentIndex", 0,
            "entries", List.of(Map.of("url", LOGIN, "userTypedURL", "https://www.naver.com/orders")))));
        LoginTab loginTab = open();

        assertThat(loginTab.workUrl()).isNull();
        assertThat(driver.resumeWork(OWNER, loginTab)).isTrue();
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

        assertThat(driver.resumeWork(OWNER, loginTab)).isTrue();
        assertThat(navigations).filteredOn(each -> each.startsWith("STUCK ")).containsExactly("STUCK " + workUrl);
    }


    @Test
    @DisplayName("기억한 작업 주소가 로그인과 다른 등록 도메인이면 서비스가 돌아가지 않아 작업 복귀는 실패이고 멈춘 탭은 그대로다")
    void otherSiteWorkUrlIsNotResumed() {
        worked("https://shopping.example.com/item/1");
        LoginTab loginTab = open();

        assertThat(driver.resumeWork(OWNER, loginTab)).isFalse();
        assertThat(navigations).noneMatch(each -> each.startsWith("STUCK "));
    }


    @Test
    @DisplayName("창을 연 응답을 잃으면 같은 열기 표지로 그 창을 찾아 닫고, 로그인 잠금을 풀고 열기 실패로 끝낸다")
    void lostOpenAnswerClosesOpenedTab() {
        loseOpen = true;

        assertThat(driver.open(OWNER, "STUCK")).isEmpty();

        assertThat(service.requests(Action.TABS)).singleElement().satisfies(lookup -> assertThat(lookup).containsKey("opening"));
        assertThat(cdp.closed).containsExactly("LOGIN1");
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(loginHold.guarded(OWNER)).isEmpty();
    }


    @Test
    @DisplayName("비서가 일하던 주소가 멈춘 탭의 로그인 주소와 같으면 작업 주소로 삼지 않는다")
    void loginUrlIsNotWorkUrl() {
        workPages.visit(OWNER, "STUCK", LOGIN);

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
        return driver.open(OWNER, "STUCK").orElseThrow();
    }


    @Test
    @DisplayName("로그인 잠금을 잡고 새 로그인 탭에 넣어 제출하며, 로그인 호스트 밖으로 가면 판단을 부를 LEFT 이고 멈춘 탭에는 넣지 않는다")
    void fillsNewLoginTabOnly() {
        AtomicInteger relayCloses = new AtomicInteger();
        loginHold.watch(11L, relayCloses::incrementAndGet);
        onSubmit = page -> page("https://shopping.naver.com/");

        LoginTab tab = open();

        assertThat(relayCloses).hasValue(1);
        assertThat(loginHold.held(OWNER)).isTrue();
        assertThat(loginHold.guarded(OWNER)).containsExactly(tab.tab());
        assertThat(tab.loginHost()).isEqualTo("nid.naver.com");
        assertThat(service.requests(Action.OPEN)).singleElement().satisfies(open -> assertThat(open).containsEntry("tabId", "STUCK").containsKey("opening"));
        assertThat(navigations).containsExactly(tab.tab() + " " + LOGIN);

        Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

        assertThat(judged.step()).isEqualTo(LoginStep.LEFT);
        assertThat(judged.submitted()).isTrue();
        assertThat(heldWhileTyping).containsOnly(true);
        assertThat(agentTabs.held(11L, tab.tab())).as("넣은 뒤에는 원격 화면 입력을 다시 받는다").isFalse();
        assertThat(typed).containsOnlyKeys(tab.tab());
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET);
        assertThat(cdp.sent).filteredOn(sent -> sent.targetId().equals("STUCK")).noneMatch(sent -> sent.method().startsWith("Input."));

        assertThat(driver.close(OWNER, tab.tab(), Set.of())).isTrue();
        tab.release().close();
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(cdp.closed).containsExactly(tab.tab());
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

        Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

        assertThat(judged.step()).isEqualTo(LoginStep.WRONG);
        assertThat(pages.get(tab.tab()).values).containsOnly("");
    }


    @Test
    @DisplayName("제출 뒤 같은 문서에서 로그인 칸이 모두 사라지면(카카오 계정의 추가 인증) 판정 식은 끝을 정하지 않고 UNKNOWN 으로 판단에 넘긴다")
    void settledOnSameDocumentWithoutFields() {
        onSubmit = page -> new Page(page.url, page.origin, List.of(), false);
        LoginTab tab = open();

        Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

        assertThat(judged.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(judged.submitted()).isTrue();
    }


    @Test
    @DisplayName("제출해도 같은 문서에 값이 그대로 남아 상한을 넘기면 UNKNOWN 이고 넣은 칸을 비운다")
    void timeoutClearsFields() {
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(200));
        LoginTab tab = open();

        Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

        assertThat(judged.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(judged.form()).isNotNull();
        assertThat(pages.get(tab.tab()).values).containsOnly("");
    }


    @Test
    @DisplayName("로그인 탭에 닫지 않은 확인 창(confirm)이 떠 있으면 화면 안정 기다림이 상한까지 기다리지 않고 바로 끝나며, 창이 닫히면 다시 화면을 읽는다")
    void openDialogEndsAwaitEarly() {
        driver.dialog("STUCK", true);
        long started = System.nanoTime();

        Optional<LoginForm> blocked = driver.settle(OWNER, "STUCK");

        assertThat(blocked).as("창이 떠 있으면 읽은 화면이 없다").isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        driver.dialog("STUCK", false);
        assertThat(driver.settle(OWNER, "STUCK")).isPresent();
    }


    @Test
    @DisplayName("다시 뜬 뒤 점검은 우리가 칸에 넣은 표시가 남은 로그인 탭만 닫고, 잠금이 지키는 탭과 멈춘 탭은 두며 꺼진 브라우저는 건너뛴다")
    void sweepClosesOnlyMarkedTabs() {
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(200));
        LoginTab tab = open();
        driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

        assertThat(driver.closeLeftLoginTabs(OWNER, Set.of())).isZero();

        // 다시 뜬 Control Plane 은 잠금을 모른다
        BrowserLoginDriver restarted = driver(runningTabs(), new BrowserLoginHold(), new BrowserWorkPages());
        assertThat(restarted.closeLeftLoginTabs(OWNER, Set.of())).isEqualTo(1);
        assertThat(cdp.pages).extracting(CdpTarget::id).containsExactly("STUCK");
        assertThat(restarted.closeLeftLoginTabs(99L, Set.of())).isZero();
    }


    @Test
    @DisplayName("값을 넣기 전에 다시 뜬 Control Plane 도 지키지 않는 탭마다 닫기를 보내 남은 전용 로그인 창만 닫고, 서비스가 거절한 보통 탭은 둔다")
    void sweepClosesUnfilledLoginTab() {
        open();

        BrowserLoginDriver restarted = driver(runningTabs(), new BrowserLoginHold(), new BrowserWorkPages());

        assertThat(restarted.closeLeftLoginTabs(OWNER, Set.of())).isEqualTo(1);
        assertThat(cdp.pages).extracting(CdpTarget::id).containsExactly("STUCK");
        assertThat(cdp.closed).containsExactly("LOGIN1");
    }


    @Test
    @DisplayName("기동 점검이 탭 목록을 모으는 중 새 로그인 잠금이 잡히면 기존 전용 창도 닫지 않는다")
    void sweepSkipsWhenLoginStartsDuringListing() {
        open();
        BrowserLoginHold restartedHold = new BrowserLoginHold();
        BrowserLoginDriver restarted = driver(runningTabs(), restartedHold, new BrowserWorkPages());
        List<BrowserUsageHandle> handles = new ArrayList<>();
        service.handler = (action, request) -> {
            if (action == Action.MARKED) {
                handles.add(restartedHold.hold(OWNER, 11L));
            }
            return serve(action, request);
        };

        try {
            assertThat(restarted.closeLeftLoginTabs(OWNER, Set.of())).isZero();
            assertThat(service.requests(Action.CLOSE)).isEmpty();
        } finally {
            handles.forEach(BrowserUsageHandle::close);
        }
    }


    @Test
    @DisplayName("열린 결제 카드의 팝업과 그 팝업을 연 전용 창은 기동 점검이 닫지 않는다")
    void sweepKeepsPaymentPopupAndParent() {
        LoginTab tab = open();
        BrowserLoginDriver restarted = driver(runningTabs(), new BrowserLoginHold(), new BrowserWorkPages());
        service.handler = (action, request) -> action == Action.TABS && tab.tab().equals(request.get("tabId"))
            ? Map.of("tabs", List.of(Map.of("id", tab.tab()), Map.of("id", "PAYMENT"))) : serve(action, request);

        assertThat(restarted.closeLeftLoginTabs(OWNER, Set.of("PAYMENT"))).isZero();
        assertThat(service.requests(Action.CLOSE)).noneMatch(request -> tab.tab().equals(request.get("tabId")));
    }


    @Test
    @DisplayName("다른 정리가 먼저 닫은 로그인 탭을 다시 닫으면 닫힌 것으로 보고 닫기 실패 경고를 남기지 않는다")
    void closingGoneTabIsQuiet() {
        LoginTab tab = open();
        assertThat(driver.close(OWNER, tab.tab(), Set.of())).isTrue();
        Logger logger = (Logger)LoggerFactory.getLogger(BrowserLoginDriver.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThat(driver.close(OWNER, tab.tab(), Set.of())).isTrue();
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
    @DisplayName("제출 감지는 같은 이름의 격리 공간에만 바인딩을 열고 새 문서마다 식을 걸며, 로그인 호스트의 https 에서 보낸 값만 넘기고 멈추면 연결을 닫는다")
    void watchesSubmitInIsolatedWorld() {
        LoginTab tab = open();
        List<String> got = new ArrayList<>();

        Runnable stop = new LoginSubmitWatch(runningTabs(), cdp).watch(OWNER, tab, values -> {
            got.add(new String(values.get("username").orElseThrow(), StandardCharsets.UTF_8) + "/"
                + new String(values.get("password").orElseThrow(), StandardCharsets.UTF_8));
            values.wipe();
        });
        cdp.event(tab.tab(), "Runtime.bindingCalled", "{\"name\":\"other\",\"payload\":\"{}\"}");
        cdp.event(tab.tab(), "Runtime.bindingCalled", "{\"name\":\"fosLoginSubmit\",\"payload\":\"" + LOGIN + "\\nnot json\"}");
        // 외부 로그인으로 옮겨 간 다른 호스트와 http 에서 제출한 값은 이 사이트의 값이 아니다
        cdp.event(tab.tab(), "Runtime.bindingCalled", submit("https://accounts.kakao.com/login", "other-user", "other-pass"));
        cdp.event(tab.tab(), "Runtime.bindingCalled", submit("http://nid.naver.com/nidlogin.login", "plain-user", "plain-pass"));
        cdp.event(tab.tab(), "Runtime.bindingCalled", submit(LOGIN, USER, SECRET));
        stop.run();

        assertThat(cdp.sent("Runtime.addBinding")).singleElement().satisfies(sent -> assertThat(sent.params())
            .containsEntry("name", "fosLoginSubmit").containsEntry("executionContextName", "fos-login-watch"));
        assertThat(cdp.sent("Page.addScriptToEvaluateOnNewDocument")).singleElement().satisfies(sent -> {
            assertThat(sent.params()).containsEntry("worldName", "fos-login-watch");
            assertThat(String.valueOf(sent.params().get("source"))).contains("\"op\":\"watch\"");
        });
        assertThat(got).containsExactly(USER + "/" + SECRET);
        assertThat(cdp.closedByUs(tab.tab())).isTrue();
    }


    @Test
    @DisplayName("제출 감지는 서버가 켜 둔 유지 선택의 켜짐 줄을 값과 따로 읽어 넘기고, 그 줄이 없으면 켜짐을 비워 둔다")
    void watchReadsKeepLineApartFromValues() {
        LoginTab tab = open();
        List<String> got = new ArrayList<>();

        Runnable stop = new LoginSubmitWatch(runningTabs(), cdp).watch(OWNER, tab, values -> {
            got.add(new String(values.get("username").orElseThrow(), StandardCharsets.UTF_8) + "/" + values.keep().map(String::valueOf).orElse("none"));
            values.wipe();
        });
        cdp.event(tab.tab(), "Runtime.bindingCalled", submitKeep(LOGIN, "keep:1\n", "on-user"));
        cdp.event(tab.tab(), "Runtime.bindingCalled", submitKeep(LOGIN, "keep:0\n", "off-user"));
        cdp.event(tab.tab(), "Runtime.bindingCalled", submit(LOGIN, USER, SECRET));
        stop.run();

        assertThat(got).containsExactly("on-user/true", "off-user/false", USER + "/none");
    }


    private static String submitKeep(String url, String keepLine, String username) {
        String payload = url + "\n" + keepLine + JSON.writeValueAsString(Map.of("username", username, "password", SECRET));
        return JSON.writeValueAsString(Map.of("name", "fosLoginSubmit", "payload", payload));
    }


    @Test
    @DisplayName("2단계 인증 칸이 뜨면 CODE 이고 인증번호를 넣어 제출하면 로그인 호스트를 벗어난 화면을 판단에 넘긴다")
    void codeStep() {
        onSubmit = page -> page("https://nid.naver.com/2fa", "code");
        LoginTab tab = open();

        Judged first = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));
        assertThat(first.step()).isEqualTo(LoginStep.CODE);
        assertThat(first.form().cardFields(LoginStep.CODE)).containsExactly("code");

        onSubmit = page -> page("https://www.naver.com/");
        Judged second = driver.fill(OWNER, tab, first.progress(), values("code", "123456"));

        assertThat(second.step()).isEqualTo(LoginStep.LEFT);
        assertThat(typed.get(tab.tab())).containsExactly(USER, SECRET, "123456");
    }


    @Test
    @DisplayName("같은 호스트에 새 문서가 열리고 로그인 칸이 없으면 판정 식은 끝을 정하지 않고 UNKNOWN 이다")
    void settledOnSameHost() {
        onSubmit = page -> page("https://nid.naver.com/approve");
        LoginTab tab = open();

        assertThat(driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET)).step()).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("http 나 브라우저 안 주소의 멈춘 탭이면 로그인 탭을 열지 않고 잠그지도 않는다")
    void refusesToOpenUnsafeTabs() {
        for (String url : List.of("http://nid.naver.com/login", "https://localhost/login")) {
            cdp.pages.clear();
            stuck(url, "username", "password");

            assertThat(driver.open(OWNER, "STUCK")).as(url).isEmpty();
            assertThat(loginHold.held(OWNER)).isFalse();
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
        Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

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

            Judged judged = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));

            assertThat(typed).as(each.getKey()).isEmpty();
            assertThat(judged.submitted()).as(each.getKey()).isFalse();
            assertThat(judged.step()).as(each.getKey()).isNotEqualTo(LoginStep.DONE);
        }
        pages.put(tab.tab(), page(LOGIN, "username", "password"));
        driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("password", SECRET));
        assertThat(typed).as("받은 칸이 화면 칸과 다름").isEmpty();

        pages.put(tab.tab(), page("https://m.naver.com/login", "username", "password"));
        Judged sameSite = driver.fill(OWNER, tab, LoginForm.Progress.FRESH, values("username", USER, "password", SECRET));
        assertThat(typed.get(tab.tab())).as("같은 등록 도메인의 다른 호스트").containsExactly(USER, SECRET);
        assertThat(sameSite.submitted()).isTrue();
        assertThat(sameSite.progress().loginHost()).isEqualTo("m.naver.com");
    }


    /** 서버 길의 유지 누르기가 누른 뒤 뜬 확인 창을 다루는 방법이다(login-keep 설계 「유지 누르기의 확인 창」, DECISION14). */
    @Nested
    @DisplayName("유지 누르기의 확인 창")
    class KeepPressing {

        private final FakeCdp keepCdp = new FakeCdp();
        /** 마우스 호출의 응답이다. 창이 떠 있는 동안 Chrome 이 돌려주지 않는 것을 흉내 낸다. */
        private final CompletableFuture<JsonNode> mouse = new CompletableFuture<>();
        private final AtomicBoolean on = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private BrowserLoginDriver keepDriver;
        private LoginEntry entry;
        private LoginScreenDigest digest;
        /** 놓은 뒤 뜨는 창의 종류다. null 이면 창이 뜨지 않는다. */
        private String dialogType;
        /** 창을 닫으면 유지가 켜지는가. alert 뒤 누르기가 그대로 반영되는 사이트를 흉내 낸다. */
        private boolean keptAfterClose;


        @BeforeEach
        void setUpKeep() {
            BrowserTabControl tabs = mock(BrowserTabControl.class);
            UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-13T00:00:00Z"));
            ReflectionTestUtils.setField(browser, "id", 11L);
            when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
            BrowserLoginHold hold = new BrowserLoginHold();
            FakeLoginLink keepService = new FakeLoginLink();
            keepDriver = new BrowserLoginDriver(tabs, keepCdp, keepCdp, hold, new BrowserUsage(),
                new BrowserAgentTabs(keepCdp, Clock.systemUTC()), new BrowserWorkPages(),
                new LoginReads(tabs, new BrowserUsage(), hold, keepService, mock(BrowserScreenLink.class)), keepService);
            keepDriver.keepWait(Duration.ofMillis(100));
            keepCdp.pages.add(new CdpTarget("LOGIN1", "", "https://accounts.example.com/login"));
            // 창 받기 연결이 창을 닫으면 마우스 응답이 풀리고 닫힘 사건이 온다
            keepCdp.onSend = () -> {
                FakeCdp.Sent last = keepCdp.sent.getLast();
                if (last.method().equals("Page.handleJavaScriptDialog")) {
                    on.set(keptAfterClose && Boolean.TRUE.equals(last.params().get("accept")));
                    mouse.complete(JSON.createObjectNode());
                    keepCdp.event("LOGIN1", "Page.javascriptDialogClosed", "{\"result\":false}");
                }
            };
            entry = new LoginEntry(OWNER, Instant.now());
            entry.site = "example.com";
            entry.tab = new LoginTab("LOGIN1", "accounts.example.com", null);
            digest = new LoginScreenDigest("https://accounts.example.com/login", "", 1001, List.of(),
                List.of(new LoginScreenDigest.Element(2, "input", "checkbox", "", "로그인 상태 유지")), List.of());
        }


        /** 값을 넣는 탭의 연결이다. 유지 읽기에는 켜짐으로 답하고, 놓기에는 창을 띄우며 응답을 붙잡는다. */
        private CdpConnection tab() {
            return new CdpConnection() {

                @Override
                public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
                    return switch (method) {
                        case "Page.getFrameTree" -> done("{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
                        case "Page.createIsolatedWorld" -> done("{\"executionContextId\":7}");
                        case "Runtime.evaluate" -> done("{\"result\":{\"value\":{\"top\":true,\"ok\":true,\"checked\":" + on.get()
                            + ",\"x\":5,\"y\":6,\"consent\":\"로그인 상태 유지\"}}}");
                        case "Input.dispatchMouseEvent" -> {
                            if ("mouseReleased".equals(params.get("type")) && dialogType != null) {
                                keepCdp.event("LOGIN1", "Page.javascriptDialogOpening", "{\"type\":\"" + dialogType + "\",\"message\":\"m\"}");
                            }
                            yield "mouseReleased".equals(params.get("type")) ? mouse : done("{}");
                        }
                        default -> done("{}");
                    };
                }


                @Override
                public void close() {
                    closed.set(true);
                }
            };
        }


        private CompletableFuture<JsonNode> done(String json) {
            return CompletableFuture.completedFuture(JSON.readTree(json));
        }


        private KeepPress press() {
            JudgeSlot.Result judged = new JudgeSlot.Result(
                LoginJudgmentReader.read("{\"login\": true, \"stage\": \"credentials\", \"keep\": 2}", digest).orElseThrow(), digest, Instant.now());
            return keepDriver.keep(tab(), entry, judged, digest, false);
        }


        private List<Object> handled() {
            return keepCdp.sent("Page.handleJavaScriptDialog").stream().map(sent -> sent.params().get("accept")).toList();
        }


        @Test
        @DisplayName("누른 뒤 confirm 이 뜨면 취소로 닫고 켜짐을 다시 읽어, 켜지지 않았으면 켜지 않은 것으로 보고 누르는 중 표시를 내린다")
        void confirmIsCanceledAndReread() {
            dialogType = "confirm";

            assertThat(press()).isEqualTo(KeepPress.NONE);

            assertThat(handled()).containsExactly(false);
            assertThat(entry.keeping).isFalse();
            assertThat(keepCdp.connected("LOGIN1")).as("창 받기 연결은 마치면 닫는다").isFalse();
        }


        @Test
        @DisplayName("누른 뒤 alert 이 뜨면 확인으로 닫고, 다시 읽어 켜져 있으면 서버가 켠 것으로 본다")
        void alertIsAcceptedAndKept() {
            dialogType = "alert";
            keptAfterClose = true;

            assertThat(press()).isEqualTo(KeepPress.PRESSED);

            assertThat(handled()).containsExactly(true);
            assertThat(entry.keeping).isFalse();
        }


        /** 유지 질문 화면의 유지 단추를 누른다. */
        private KeepPress pressAsk() {
            LoginScreenDigest ask = new LoginScreenDigest("https://accounts.example.com/login", "", 1001, List.of(),
                List.of(new LoginScreenDigest.Element(2, "button", "", "", "로그인 상태 유지")), List.of());
            JudgeSlot.Result judged = new JudgeSlot.Result(
                LoginJudgmentReader.read("{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2}", ask).orElseThrow(), ask, Instant.now());
            return keepDriver.keep(tab(), entry, judged, ask, true);
        }


        @Test
        @DisplayName("유지 질문 단추가 띄운 confirm 을 취소했으면 사이트가 유지를 받지 않은 것이라 켜지 않은 것으로 센다")
        void askConfirmCanceledIsNotKept() {
            dialogType = "confirm";

            assertThat(pressAsk()).isEqualTo(KeepPress.NONE);

            assertThat(handled()).containsExactly(false);
            assertThat(entry.keeping).isFalse();
        }


        @Test
        @DisplayName("유지 질문 단추가 띄운 alert 을 확인으로 닫았으면 켠 것으로 센다")
        void askAlertAcceptedIsKept() {
            dialogType = "alert";

            assertThat(pressAsk()).isEqualTo(KeepPress.PRESSED);

            assertThat(handled()).containsExactly(true);
        }


        @Test
        @DisplayName("창 열림 사건도 마우스 응답도 오지 않으면 제한 시간에 끝나 켜지 않은 것으로 보고, 공유 연결인 탭 연결은 닫지 않는다")
        void silentPressTimesOut() {
            assertThat(press()).isEqualTo(KeepPress.NONE);

            assertThat(closed.get()).isFalse();
            assertThat(handled()).isEmpty();
            assertThat(entry.keeping).isFalse();
        }
    }
}
