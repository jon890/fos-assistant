package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카드에서 고른 간편 로그인 단추를 누르고 계정 로그인 탭을 따라가는지 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와
 * 새 탭, 팝업」, 스펙 REQ20, DECISION58). 가짜 CDP 는 {@code Target.targetCreated}, {@code Target.targetDestroyed}, {@code Network.requestWillBeSent}
 * 를 낸다. 실제 Chromium 이 이 사건을 그렇게 내는지는 {@code web/test/browser/provider-targets.spec.ts} 가 본다.
 */
@DisplayName("간편 로그인 고르기와 따라가기")
class ProviderLoginsTest {

    private static final Long OWNER = 7L;
    private static final UUID KEY = UUID.fromString("0190f5b4-0000-7000-8000-0000000000aa");
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String SITE_LOGIN = "https://www.shop.example.com/login";
    private static final String SITE_HOME = "https://www.shop.example.com/";
    private static final String ACCOUNT_LOGIN = "https://accounts.momo-id.net/login";
    private static final String LOGIN_TAB = "NEW1";
    private static final String POPUP = "POP1";
    private static final String LABEL = "모모로 로그인";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Mo3";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();
    private final BrowserLoginHold loginHold = new BrowserLoginHold();
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    /** 원격 화면의 제출 감지가 받은 값을 넘길 곳이다. */
    private volatile Consumer<LoginValues> captured;
    private final Map<String, Page> pages = new ConcurrentHashMap<>();
    /** 브라우저 서비스의 로그인 동작 대역이다. */
    private final FakeLoginLink service = new FakeLoginLink();
    private final AtomicInteger origins = new AtomicInteger(1000);
    private final List<String> typed = new ArrayList<>();
    private final List<String> savedSites = new ArrayList<>();
    /** 간편 로그인 단추를 누르면 도는 화면 변화다. */
    private volatile Runnable onProviderPress = () -> {
    };
    /** 로그인 칸 양식을 제출하면 도는 화면 변화다. */
    private volatile Runnable onFormSubmit = () -> {
    };
    private volatile String lastOp = "";
    /** 마지막으로 화면 요약을 읽은 화면이다. 판단 대역이 이 화면으로 답한다. */
    private volatile Page judged;
    private final AtomicInteger providerClicks = new AtomicInteger();
    /** 판단 자리의 시계다. 처음 본 화면은 1초 그대로여야 판단하므로 검사가 옮긴다. */
    private final TestClock judgeClock = new TestClock();
    /** 판단 실행이 받은 입력이다. */
    private final List<String> judgeInputs = new ArrayList<>();
    /** 계정 사이트 승인 화면의 안내 글이다. */
    private String approvalText = "앱에서 승인해 주세요";
    private ProviderSteps steps;
    private ProviderLogins providers;
    private BrowserLogins logins;
    private LoginApprovals approvals;
    private BrowserRelogin relogin;
    /** 바로 로그인이 읽는 저장 줄 요약이다. 없는 사이트는 줄이 없는 것이다. */
    private final Map<String, ReloginOrder.Row> rows = new HashMap<>();


    /** 탭 하나의 화면이다. 칸 종류와 간편 로그인 단추 글이다. */
    private static final class Page {
        final String url;
        final double origin;
        final List<String> kinds;
        final List<String> providers;
        int focused = -1;


        Page(String url, double origin, List<String> kinds, List<String> providers) {
            this.url = url;
            this.origin = origin;
            this.kinds = List.copyOf(kinds);
            this.providers = List.copyOf(providers);
        }
    }


    private Page page(String url, List<String> kinds, List<String> providerLabels) {
        return new Page(url, origins.incrementAndGet(), kinds, providerLabels);
    }


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-03T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        BrowserOwnership humans = mock(BrowserOwnership.class);
        service.handler = this::serve;
        BrowserScreenLink screens = mock(BrowserScreenLink.class);
        when(screens.tabs(any(), any())).thenAnswer(call -> new BrowserScreenLink.Done<>(new BrowserScreenLink.Tabs(null,
            cdp.pages.stream().map(page -> new BrowserScreenLink.Tab(page.id(), page.url())).toList())));
        LoginReads reads = new LoginReads(tabs, new BrowserUsage(), loginHold, service, screens);
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, cdp, cdp, loginHold, new BrowserUsage(),
            new BrowserAgentTabs(cdp, Clock.systemUTC()), new BrowserWorkPages(), reads, service);
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofSeconds(1));
        LoginElements elements = new LoginElements(driver, reads, loginHold);
        SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        LoginCards cards = new LoginCards(driver, saved, new LoginWaits(driver, Clock.systemUTC()));
        judgeClock.set(Instant.parse("2026-12-05T00:00:00Z"));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            judgeInputs.add(run.input());
            return Optional.ofNullable(judgeAnswer(judged));
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), judgeClock);
        LoginFill loginFill = new LoginFill(driver, judging);
        SavedLoginFill fill = new SavedLoginFill(saved, driver, workLogs, elements, judging, loginFill, mock(LoginKeepRecords.class));
        steps = new ProviderSteps(tabs, cdp, cdp, loginHold, new BrowserUsage(), driver, elements, fill, JudgeDoubles.accountPicks());
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofMillis(80), Duration.ofMillis(1500));
        logins = new BrowserLogins(driver, judging, loginFill, watcher, mock(LoginKeepRecords.class), cards, steps, Clock.systemUTC());
        when(watcher.watch(eq(OWNER), any(), any())).thenAnswer(call -> {
            captured = call.getArgument(2);
            return (Runnable)() -> {
            };
        });
        providers = new ProviderLogins(logins, driver, steps, cards, saved, Clock.systemUTC());
        relogin = new BrowserRelogin(saved, driver, humans, loginHold, new ReloginGate(), logins, fill,
            new ProviderRelogin(driver, steps, logins, fill, saved), Clock.systemUTC());
        approvals = new LoginApprovals(logins, elements, judging, driver, fill, steps, cards, JudgeDoubles.accountPicks(), relogin, Clock.systemUTC());
        when(saved.anyReady(OWNER)).thenReturn(true);
        when(saved.rows(eq(OWNER), any())).thenAnswer(call -> {
            Map<String, ReloginOrder.Row> asked = new HashMap<>();
            ((Collection<?>)call.getArgument(1)).forEach(site -> Optional.ofNullable(rows.get(String.valueOf(site)))
                .ifPresent(row -> asked.put(String.valueOf(site), row)));
            return asked;
        });
        when(saved.exists(eq(OWNER), anyString())).thenAnswer(call -> rows.containsKey(call.<String>getArgument(1)));
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            savedSites.add(call.getArgument(1) + "@" + call.getArgument(2));
            ((LoginCredentials)call.getArgument(3)).wipe();
            return SaveOutcome.SAVED;
        });
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.pages.add(new CdpTarget("STUCK", "", SITE_LOGIN));
        pages.put("STUCK", page(SITE_LOGIN, List.of("username", "password"), List.of(LABEL, "Continue with Zeta")));
        cdp.onSend = this::answer;
    }


    /** 보낸 명령마다 화면을 바꾸고 판정 식의 답을 정한다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        Page now = pages.get(last.targetId());
        switch (last.method()) {
            case "Page.navigate" -> {
                Page from = now == null || now.url.startsWith("about:") ? pages.get("STUCK") : now;
                pages.put(last.targetId(), new Page(String.valueOf(last.params().get("url")), origins.incrementAndGet(), from.kinds, from.providers));
                replaceTarget(last.targetId(), String.valueOf(last.params().get("url")));
            }
            case "Input.insertText" -> typed.add(last.targetId() + ":" + last.params().get("text"));
            case "Input.dispatchMouseEvent" -> {
                if ("mouseReleased".equals(last.params().get("type"))) {
                    (lastOp.equals("provider") ? onProviderPress : onFormSubmit).run();
                }
            }
            case "Runtime.evaluate" -> cdp.responses.put("Runtime.evaluate", evaluate(now, String.valueOf(last.params().get("expression"))));
            default -> {
            }
        }
    }


    private String evaluate(Page page, String source) {
        String expression = source.strip();
        String command = expression.substring(expression.lastIndexOf("})(") + 3, expression.length() - 1);
        Map<?, ?> parsed = "null".equals(command) ? Map.of() : JSON.readValue(command, HashMap.class);
        String op = String.valueOf(parsed.get("op"));
        lastOp = op;
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("top", true);
        state.put("timeOrigin", page == null ? 1.0 : page.origin);
        if (op.equals("digest")) {
            judged = page;
            state.put("url", page == null ? "about:blank" : page.url);
            state.put("texts", page != null && approval(page) ? List.of(Map.of("n", 0, "text", approvalText, "within", -1)) : List.of());
            state.put("elements", page == null ? List.of() : elements(page));
            return JSON.writeValueAsString(Map.of("result", Map.of("value", state)));
        }
        if (op.equals("locate")) {
            int n = ((Number)parsed.get("n")).intValue();
            boolean ok = page != null && ((Number)parsed.get("origin")).doubleValue() == page.origin && n < elements(page).size();
            boolean provider = ok && n >= page.kinds.size() && n < page.kinds.size() + page.providers.size();
            lastOp = provider ? "provider" : "submit";
            if (provider) {
                providerClicks.incrementAndGet();
            }
            state.put("ok", ok);
            state.put("x", 10);
            state.put("y", 20);
            return JSON.writeValueAsString(Map.of("result", Map.of("value", state)));
        }
        state.put("url", page == null ? "about:blank" : page.url);
        state.put("newPassword", false);
        List<Map<String, Object>> fields = new ArrayList<>();
        for (int i = 0; page != null && i < page.kinds.size(); i++) {
            fields.add(Map.of("n", i, "kind", page.kinds.get(i), "empty", true, "invalid", false));
        }
        state.put("fields", fields);
        state.put("ok", true);
        switch (op) {
            case "focus" -> page.focused = (Integer)parsed.get("n");
            case "submit" -> {
                state.put("enter", false);
                state.put("x", 10);
                state.put("y", 20);
            }
            default -> {
            }
        }
        return JSON.writeValueAsString(Map.of("result", Map.of("value", state)));
    }


    /** 계정 사이트의 칸 없는 화면은 앱 승인 화면이다. */
    private static boolean approval(Page page) {
        return page.kinds.isEmpty() && page.providers.isEmpty() && page.url.contains("momo-id.net");
    }


    /** 화면 요약의 요소다. 칸, 간편 로그인 단추, 칸이 있으면 로그인 단추 차례다. */
    private static List<Map<String, Object>> elements(Page page) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < page.kinds.size(); i++) {
            String kind = page.kinds.get(i);
            String type = kind.equals("password") ? "password" : kind.equals("code") ? "number" : "text";
            rows.add(Map.of("n", i, "tag", "input", "type", type, "label", kind, "form", 0));
        }
        for (int j = 0; j < page.providers.size(); j++) {
            rows.add(Map.of("n", page.kinds.size() + j, "tag", "button", "type", "button", "label", page.providers.get(j)));
        }
        if (!page.kinds.isEmpty()) {
            rows.add(Map.of("n", page.kinds.size() + page.providers.size(), "tag", "button", "type", "submit", "label", "로그인", "form", 0));
        }
        return rows;
    }


    /** 판단 대역의 답이다. 빈 화면은 판단 실패, 칸이나 단추가 있으면 로그인 칸, 계정 사이트의 칸 없는 화면은 승인, 나머지는 끝이다. */
    private static String judgeAnswer(Page page) {
        if (page == null || page.url.startsWith("about:")) {
            return null;
        }
        if (approval(page)) {
            return "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"remainingSeconds\": 100, \"buttons\": []}";
        }
        if (page.kinds.isEmpty() && page.providers.isEmpty()) {
            return "{\"login\": true, \"stage\": \"done\"}";
        }
        List<String> found = new ArrayList<>();
        for (int j = 0; j < page.providers.size(); j++) {
            String label = page.providers.get(j);
            String site = label.equals(LABEL) ? "momo-id.net" : label.equals("Continue with Zeta") ? "zeta-id.net" : "other-id.net";
            found.add("{\"n\": " + (page.kinds.size() + j) + ", \"site\": \"" + site + "\"}");
        }
        int username = page.kinds.indexOf("username");
        int password = page.kinds.indexOf("password");
        return "{\"login\": true, \"stage\": \"credentials\", \"username\": " + (username < 0 ? "null" : username) + ", \"password\": "
            + (password < 0 ? "null" : password) + ", \"submit\": " + (page.kinds.isEmpty() ? "null" : page.kinds.size() + page.providers.size())
            + ", \"providers\": [" + String.join(", ", found) + "]}";
    }


    /** 판단을 부를 실행으로 카드를 읽는다. 처음 본 화면은 1초 그대로여야 판단하므로 1초 뒤에 한 번 더 읽는다. */
    private LoginCardState card() {
        logins.view(OWNER, KEY, "STUCK", 41L);
        judgeClock.advance(Duration.ofSeconds(1));
        return logins.view(OWNER, KEY, "STUCK", 41L);
    }


    /** 카드를 읽어 판단 결과를 보인 뒤 그 글의 간편 로그인 단추를 고른다. */
    private LoginCardState choose(String label) {
        return CardFollows.unfold(logins, OWNER, KEY, providers.method(OWNER, KEY, "STUCK", idOf(card(), label)));
    }


    /** 카드가 보인 선택지나 기억한 방식 가운데 그 글의 번호다. 없으면 어느 선택지도 아닌 번호다. */
    private static String idOf(LoginCardState state, String label) {
        return Stream.concat(state.providers().stream(), Stream.ofNullable(state.method())).filter(choice -> choice.label().equals(label))
            .map(LoginCardState.Choice::id).findFirst().orElse("deadbeef");
    }


    /** 브라우저 서비스가 받는 로그인 동작을 화면 표로 흉내 낸다. 창을 열고 닫는 것은 CDP 대역의 탭 표를 함께 바꾼다. */
    private Object serve(Action action, Map<String, Object> request) {
        String tab = String.valueOf(request.get("tabId"));
        return switch (action) {
            case READ -> served(tab, request.containsKey("site"));
            case OPEN -> Map.of("tabId", cdp.create(CDP, "about:blank").id());
            case REOPEN -> {
                Page now = pages.get(tab);
                Page from = now == null || now.url.startsWith("about:") ? pages.get("STUCK") : now;
                String url = String.valueOf(request.get("url"));
                pages.put(tab, new Page(url, origins.incrementAndGet(), from.kinds, from.providers));
                replaceTarget(tab, url);
                yield served(tab, true);
            }
            case CLOSE -> {
                if (cdp.unclosable.contains(tab)) {
                    yield Map.of("closed", false);
                }
                if (cdp.pages.removeIf(page -> page.id().equals(tab))) {
                    cdp.closed.add(tab);
                }
                pages.remove(tab);
                yield Map.of("closed", true);
            }
            case TABS -> Map.of("tabs", cdp.pages.stream().filter(page -> page.id().equals(tab)).map(page -> Map.of("id", page.id())).toList());
            case MARKED -> Map.of("marked", List.of());
            default -> null;
        };
    }


    /** 판정만, 또는 판정과 화면 요약을 함께 읽는다. 판단 대역이 볼 화면과 누르기 차례를 흔들지 않게 마지막 식 이름은 그대로 둔다. */
    private Map<String, Object> served(String tab, boolean screen) {
        Page page = pages.get(tab);
        if (page == null || !page.url.startsWith("https://")) {
            return null;
        }
        String op = lastOp;
        try {
            Map<String, Object> form = value(evaluate(page, "})(null)"));
            Map<String, Object> digest = screen ? value(evaluate(page, "})({\"op\":\"digest\"})")) : Map.of("elements", List.of());
            return FakeLoginLink.read("F-" + tab, page.url, form, digest);
        } finally {
            lastOp = op;
        }
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object> value(String evaluated) {
        return (Map<String, Object>)((Map<String, Object>)JSON.readValue(evaluated, HashMap.class).get("result")).get("value");
    }


    private void replaceTarget(String id, String url) {
        cdp.pages.replaceAll(target -> target.id().equals(id) ? new CdpTarget(id, "", url) : target);
    }


    /** 로그인 탭이 팝업을 연다. 탭 목록과 브라우저 수준 사건에 함께 나온다. */
    private void openPopup(String id, Page page) {
        pages.put(id, page);
        cdp.pages.add(new CdpTarget(id, "", page.url));
        cdp.openers.put(id, LOGIN_TAB);
        cdp.event(FakeCdp.BROWSER, "Target.targetCreated", "{\"targetInfo\":{\"targetId\":\"" + id + "\",\"type\":\"page\",\"openerId\":\"" + LOGIN_TAB + "\"}}");
    }


    /** 팝업이 스스로 닫힌다. */
    private void closePopup(String id) {
        cdp.pages.removeIf(target -> target.id().equals(id));
        pages.remove(id);
        cdp.event(FakeCdp.BROWSER, "Target.targetDestroyed", "{\"targetId\":\"" + id + "\"}");
        if (cdp.connected(id)) {
            cdp.drop(id);
        }
    }


    /** 로그인 탭이 사이트의 로그인 뒤 화면(새 문서, 로그인 칸 없음)으로 바뀐다. */
    private void loginTabReturns() {
        pages.put(LOGIN_TAB, page(SITE_HOME, List.of(), List.of()));
        replaceTarget(LOGIN_TAB, SITE_HOME);
    }


    private void documentRequest(String tab, String frame, String url) {
        cdp.event(tab, "Network.requestWillBeSent", "{\"type\":\"Document\",\"frameId\":\"" + frame + "\",\"request\":{\"url\":\"" + url + "\"}}");
    }


    private static LoginValues values(String... pairs) {
        Map<String, byte[]> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new LoginValues(map);
    }


    private long providerPresses() {
        return providerClicks.get();
    }


    @Test
    @DisplayName("멈춘 탭의 카드는 판단이 고른 간편 로그인 단추를 그 등록 도메인 이름으로 보이고 화면이 로고를 찾을 도메인을 함께 주며, 자기 아이디 저장값이 있으면 보이지 않는다")
    void freshCardOffersProviders() {
        LoginCardState state = card();

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.providers()).extracting(LoginCardState.Choice::name).containsExactly("momo-id.net", "zeta-id.net");
        assertThat(state.providers()).extracting(LoginCardState.Choice::site).containsExactly("momo-id.net", "zeta-id.net");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.site()));
        assertThat(logins.view(OWNER, KEY, "STUCK").providers()).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인 단추만 있는 공개 로그인 화면에서도 선택지를 보인다")
    void providerOnlyScreen() {
        pages.put("STUCK", page(SITE_LOGIN, List.of(), List.of(LABEL)));
        LoginCardState state = card();
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL);

        assertThat(logins.view(OWNER, KEY, "STUCK").providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL);
    }


    @Test
    @DisplayName("고른 단추가 연 다른 등록 도메인의 팝업을 계정 로그인 탭으로 따라가고, 카드 값을 그 팝업에 넣어 계정 사이트 줄에 저장한다")
    void popupBecomesAccountTab() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.provider()).isEqualTo(new LoginCardState.Provider("momo-id.net", "momo-id.net", "momo-id.net"));
        assertThat(state.tab()).isEqualTo(POPUP);
        assertThat(loginHold.guarded(OWNER)).contains(LOGIN_TAB, POPUP);
        assertThat(loginHold.held(OWNER, "example.com")).isTrue();
        assertThat(loginHold.held(OWNER, "momo-id.net")).isTrue();
        assertThat(loginHold.held(OWNER, "other.example")).isFalse();
        // 넣기 전에 캐시와 서비스 워커를 끄고 팝업을 다시 연다
        assertThat(service.requests(Action.REOPEN)).extracting(request -> request.get("tabId")).contains(POPUP);

        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY, logins.submit(OWNER, KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    @Test
    @DisplayName("계정 사이트 저장값은 그 줄의 로그인 호스트일 때만 넣고 계정 줄에 시도와 사용을 남긴다. 막음 기록은 남기지 않는다")
    void savedAccountValuesFillOnlyTheirHost() {
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        verify(saved).markAttempt(OWNER, "momo-id.net");
        verify(saved).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved, never()).record(anyLong(), anyString(), eq(SavedLoginEvent.BLOCKED), any());
        verify(saved, never()).record(eq(OWNER), eq("example.com"), any(), any());
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("계정 로그인 호스트가 저장할 때의 호스트와 달라도 그 계정 사이트(등록 도메인) 아래면 계정 사이트 줄의 값을 꺼내고 시도로 센다")
    void otherHostInAccountSiteIsFilled() {
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("login.momo-id.net", 0, null)));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        choose(LABEL);

        verify(saved).markAttempt(OWNER, "momo-id.net");
        verify(saved).open(eq(OWNER), eq("momo-id.net"), anySet());
        verify(saved, never()).record(anyLong(), anyString(), eq(SavedLoginEvent.BLOCKED), any());
    }


    @Test
    @DisplayName("계정 사이트 줄의 시도가 상한이면 넣지 않고 그 줄에 상한 기록만 남긴다")
    void accountRowRateLimit() {
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 3, null)));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(typed).isEmpty();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "momo-id.net", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
    }


    @Test
    @DisplayName("같은 탭이 다른 등록 도메인을 거쳐 곧바로 사이트로 돌아오면 값을 넣지 않고 끝난다")
    void sameTabThroughAccountDomain() {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).isEmpty();
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    @Test
    @DisplayName("1초 안에 닫힌 팝업은 계정 단계로 보고 사이트로 돌아온 화면이 그대로면 끝난다")
    void quicklyClosedPopupEnds() {
        onProviderPress = () -> {
            openPopup(POPUP, page("about:blank", List.of(), List.of()));
            closePopup(POPUP);
            loginTabReturns();
        };

        assertThat(choose(LABEL).step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("끼워진 화면의 다른 도메인 문서 요청과 1초 넘게 살다 닫힌 팝업은 계정 단계로 적지 않는다")
    void framedRequestAndSlowPopupAreNotAccountSteps() throws InterruptedException {
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofMillis(80), Duration.ofMillis(2500));
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F2", "https://ads.other-domain.net/frame");
            openPopup(POPUP, page("about:blank", List.of(), List.of()));
            loginTabReturns();
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(1200);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                closePopup(POPUP);
            });
        };

        LoginCardState state = choose(LABEL);

        // 판정 식은 끝을 정하지 않고, 판단은 사이트로 돌아온 화면을 끝으로 본다. 승인 패널 없는 기다림이다
        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.approval()).isNull();
    }


    @Test
    @DisplayName("계정 단계 없이 사이트 도메인에 남은 팝업은 간편 로그인이 아니라 그 팝업의 단계를 보인다")
    void sameSitePopupIsNotProvider() {
        onProviderPress = () -> openPopup(POPUP, page("https://login.shop.example.com/form", List.of("username", "password"), List.of()));

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.provider()).isNull();
        assertThat(state.tab()).isEqualTo(POPUP);
    }


    @Test
    @DisplayName("이미 단추를 누른 진행 기록에 다시 와도 누르지 않고, 같은 글의 단추가 없으면 누르지 않고 선택지를 돌려준다")
    void pressesOnceAndOnlyExistingLabel() {
        LoginCardState missing = choose("없는로 로그인");
        assertThat(missing.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();

        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, providers.method(OWNER, KEY, "STUCK", idOf(missing, LABEL)));
        long pressed = providerPresses();
        LoginCardState again = CardFollows.unfold(logins, OWNER, KEY, providers.method(OWNER, KEY, "STUCK", idOf(missing, LABEL)));

        assertThat(providerPresses()).isEqualTo(pressed);
        assertThat(again.provider()).isNotNull();
    }


    @Test
    @DisplayName("카드가 닫히면 간편 로그인 팝업도 칸을 비운 뒤 닫고 지킴을 놓는다")
    void closingCardClosesPopup() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("계정 사이트 저장값을 넣은 뒤 화면이 넣은 아이디를 그려도 판단하지 않아 저장 아이디가 판단 입력에 가지 않는다")
    void savedValuesAreNotJudged() {
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
        approvalText = USER + " 로 요청을 보냈어요";
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));

        choose(LABEL);
        LoginCardState waiting = card();

        assertThat(waiting.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(judgeInputs).isNotEmpty().noneMatch(input -> input.contains(USER) || input.contains(SECRET));
    }


    @Test
    @DisplayName("계정 로그인 탭의 앱 승인 카드에서 다시 요청하면 팝업을 닫고 로그인 화면을 다시 열어 같은 글의 단추를 다시 누르며 시도로 세지 않는다")
    void retryPressesSameProviderAgain() {
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("login.momo-id.net", 0, null)));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        LoginCardState waiting = CardFollows.unfold(logins, OWNER, KEY, logins.submit(OWNER, KEY, "STUCK", values("username", USER, "password", SECRET)));
        assertThat(waiting.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(OWNER, KEY, "STUCK").approval()).isNotNull();

        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState again = approvals.retry(OWNER, KEY, "STUCK");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.tab()).isEqualTo("POP2");
        assertThat(again.provider()).isNotNull();
        assertThat(providerPresses()).isEqualTo(2);
        assertThat(cdp.closed).contains(POPUP);
        assertThat(loginHold.guarded(OWNER)).containsExactlyInAnyOrder(LOGIN_TAB, "POP2");
        // 처음 고른 간편 로그인의 꺼내기만 시도로 세고, 다시 요청으로 다시 누른 것은 세지 않는다
        verify(saved, times(1)).markAttempt(OWNER, "momo-id.net");
    }


    @Test
    @DisplayName("계정 탭이 같은 계정 사이트의 다른 인증 호스트로 옮겨 가도 카드 읽기는 끝으로 보지 않고 팝업을 닫지 않는다")
    void accountSubdomainIsNotDone() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        pages.put(POPUP, page("https://auth.momo-id.net/approve", List.of(), List.of()));
        replaceTarget(POPUP, "https://auth.momo-id.net/approve");

        LoginCardState state = logins.view(OWNER, KEY, "STUCK");

        assertThat(state.step()).isNotEqualTo(LoginStep.DONE);
        assertThat(cdp.closed).doesNotContain(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(OWNER)).contains(POPUP);
    }


    @Test
    @DisplayName("승인 카드의 완료 단추는 간편 로그인 팝업이 닫히고 사이트로 돌아온 뒤에만 끝낸다")
    void approvalButtonWaitsForProviderReturn() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(OWNER, KEY, "STUCK", values("username", USER, "password", SECRET))).step()).isEqualTo(LoginStep.HUMAN);
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class), new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC()));

        assertThatThrownBy(() -> finish.confirmApproval(OWNER, KEY, null, null))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(finish.loggedIn(OWNER, KEY)).isFalse();
        assertThat(cdp.closed).doesNotContain(POPUP, LOGIN_TAB);
        assertThat(savedSites).isEmpty();

        closePopup(POPUP);
        assertThatThrownBy(() -> finish.confirmApproval(OWNER, KEY, null, null))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(loginHold.held(OWNER)).isTrue();

        loginTabReturns();
        finish.confirmApproval(OWNER, KEY, null, null);

        assertThat(finish.loggedIn(OWNER, KEY)).isTrue();
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("원격 화면으로 계정에 로그인하고 팝업이 스스로 닫히면 「로그인을 마쳤어요」 가 사이트로 돌아온 화면으로 끝을 보고 받은 값을 계정 사이트에 저장한다")
    void doneAfterPopupClosed() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        assertThat(logins.screen(OWNER, KEY, "STUCK").tab()).isEqualTo(POPUP);
        captured.accept(values("username", USER, "password", SECRET));
        closePopup(POPUP);
        loginTabReturns();
        // 맥이 바쁘면 40ms 여유로는 끝 화면을 두 번 보지 못해 끝을 놓친다(doneWaitsForProviderEnd 와 같은 까닭). 이 검사도 여유를 넓힌다
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(400), Duration.ofMillis(80), Duration.ofMillis(1500));

        LoginCardState state = logins.done(OWNER, KEY);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("계정 팝업이 아직 승인을 기다리면 「다 했어요」 는 끝내지 않고 받은 값과 팝업을 그대로 두며, 끝나면 넣은 값으로 로그인한 방식이라 지난 계정 기억을 남기지 않는다")
    void doneWaitsForProviderEnd() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(OWNER, KEY, "STUCK");
        captured.accept(values("username", USER, "password", SECRET));
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));

        assertThatThrownBy(() -> logins.done(OWNER, KEY))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThat(cdp.closed).doesNotContain(POPUP);
        assertThat(savedSites).isEmpty();

        closePopup(POPUP);
        loginTabReturns();
        // 「다 했어요」 의 끝 보기는 끝 화면이 그대로여야 하는 시간(80ms)에 후보가 그대로여야 하는 시간만큼만 여유를 더해 기다린다. 맥이 바쁘면 40ms 여유로는
        // 끝 화면을 두 번 보지 못해 끝을 놓치므로, 이 검사만 여유를 넓힌다
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(400), Duration.ofMillis(80), Duration.ofMillis(1500));
        assertThat(logins.done(OWNER, KEY).step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
        // 계정 고르기 없이 아이디와 비밀번호를 넣어 로그인했으니 같은 제공자의 지난 계정 기억을 남기지 않는다
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), anyString(), argThat(LoginMethod::replacesAccount));
    }


    @Test
    @DisplayName("따라가기가 끝난 뒤 늦게 열린 팝업도 카드가 닫히면 함께 닫는다")
    void latePopupIsClosed() {
        onProviderPress = () -> {
        };
        // 눌러도 화면이 그대로라 판단은 다시 로그인 칸을 본다
        assertThat(choose(LABEL).step()).isEqualTo(LoginStep.CREDENTIALS);
        cdp.pages.add(new CdpTarget("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.pages.add(new CdpTarget("OTHER1", "", ACCOUNT_LOGIN));
        cdp.openers.put("OTHER1", "STUCK");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains("LATE1", LOGIN_TAB).doesNotContain("OTHER1");
    }


    @Test
    @DisplayName("같은 사이트 팝업으로 원격 화면 로그인을 마치면 「다 했어요」 는 일반 로그인처럼 끝내고 받은 값을 그 사이트에 저장한다")
    void sameSitePopupDoneLikeNormalLogin() {
        onProviderPress = () -> openPopup(POPUP, page("https://login.shop.example.com/form", List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(OWNER, KEY, "STUCK");
        captured.accept(values("username", USER, "password", SECRET));
        pages.put(POPUP, page("https://login.shop.example.com/welcome", List.of(), List.of()));

        assertThat(logins.done(OWNER, KEY).step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("example.com@login.shop.example.com");
        // 같은 사이트 팝업은 간편 로그인이 아니라 방식을 기록하지 않는다
        verify(saved, never()).rememberProvider(anyLong(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("늦게 열린 팝업을 닫지 못하면 지킴과 로그인 잠금을 쥔 채 다음 점검에서 다시 닫는다")
    void latePopupKeepsHoldUntilClosed() {
        onProviderPress = () -> {
        };
        choose(LABEL);
        cdp.pages.add(new CdpTarget("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.unclosable.add("LATE1");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(LOGIN_TAB).doesNotContain("LATE1");
        assertThat(loginHold.guarded(OWNER)).contains("LATE1");
        assertThat(loginHold.held(OWNER)).isTrue();

        cdp.unclosable.clear();
        logins.expire();

        assertThat(cdp.closed).contains("LATE1");
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("계정 팝업의 화면 전환이 늦어 제출 뒤 판정이 알 수 없음이어도 제출한 진행을 남겨 뒤이은 승인 화면을 승인 카드로 보인다")
    void slowAccountScreenKeepsSubmittedProgress() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        // 제출 뒤 계정 화면이 새 문서로 바뀌는 중에 머문다
        onFormSubmit = () -> {
            pages.put(POPUP, page("about:blank", List.of(), List.of()));
            replaceTarget(POPUP, "about:blank");
        };

        LoginCardState submitted = CardFollows.unfold(logins, OWNER, KEY, logins.submit(OWNER, KEY, "STUCK", values("username", USER, "password", SECRET)));
        // 넣은 뒤 빈 화면의 판단은 실패라 끝인지 모르므로 원격 화면을 권하는 UNKNOWN 으로 펼친다
        assertThat(submitted.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(submitted.approval()).isNull();
        assertThat(cdp.closed).doesNotContain(POPUP);

        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        replaceTarget(POPUP, ACCOUNT_LOGIN);
        assertThat(logins.view(OWNER, KEY, "STUCK").step()).isEqualTo(LoginStep.JUDGING);
        judgeClock.advance(Duration.ofSeconds(1));
        LoginCardState waiting = logins.view(OWNER, KEY, "STUCK");

        assertThat(waiting.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(waiting.approval()).isNotNull();
    }


    @Test
    @DisplayName("닫을 때 늦은 팝업을 찾는 연 탭 읽기가 실패하면 잠금을 쥔 채 다음 점검에서 다시 찾아 닫는다")
    void latePopupLookupFailureKeepsHold() {
        onProviderPress = () -> {
        };
        choose(LABEL);
        cdp.pages.add(new CdpTarget("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.failOpeners = true;

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(LOGIN_TAB).doesNotContain("LATE1");
        assertThat(loginHold.held(OWNER)).isTrue();

        cdp.failOpeners = false;
        logins.expire();

        assertThat(cdp.closed).contains("LATE1");
        assertThat(loginHold.held(OWNER)).isFalse();
        assertThat(loginHold.guarded(OWNER)).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인이 끝나면 사이트 줄에 고른 단추와 화면에 있던 단추들을 방식으로 기록한다")
    void finishedProviderLoginRemembersMethod() {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };

        assertThat(choose(LABEL).step()).isEqualTo(LoginStep.DONE);

        verify(saved).rememberProvider(OWNER, "example.com", "www.shop.example.com",
            LoginMethod.provider(LABEL, "momo-id.net", "momo-id.net", List.of(new LoginMethod.Option("momo-id.net", LABEL, "momo-id.net"),
                new LoginMethod.Option("zeta-id.net", "Continue with Zeta", "zeta-id.net"))));
    }


    @Test
    @DisplayName("기억한 방식의 단추 글이 바뀌어도 판단이 같은 제공자 등록 도메인이라 한 단추를 지금 화면의 글로 누른다")
    void rememberedMethodFollowsSiteWhenLabelChanges() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider("모모로 계속", "모모", "momo-id.net", List.of())));
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };
        LoginCardState remembered = card();

        LoginCardState pressed = CardFollows.unfold(logins, OWNER, KEY, providers.method(OWNER, KEY, "STUCK", remembered.method().id()));

        assertThat(pressed.step()).isEqualTo(LoginStep.DONE);
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isNotEmpty();
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), eq("www.shop.example.com"),
            argThat(method -> "momo-id.net".equals(method.providerSite()) && LABEL.equals(method.label())));
    }


    @Test
    @DisplayName("방식을 기억한 사이트의 카드는 선택지 없이 그 방식을 돌려주고, 사이트 아이디 방식이면 둘 다 없다")
    void rememberedMethodCard() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of())));

        LoginCardState state = card();

        assertThat(state.method()).extracting(LoginCardState.Choice::name, LoginCardState.Choice::label).containsExactly("모모", LABEL);
        assertThat(state.method().site()).as("이름표에 없는 이름의 옛 기록은 도메인을 정하지 못한다").isNull();
        assertThat(state.providers()).isEmpty();
        assertThat(state.fields()).containsExactly("username", "password");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "카카오", List.of())));
        assertThat(logins.view(OWNER, KEY, "STUCK").method().site()).as("도메인 없이 저장된 옛 기록도 이름표의 이름으로 도메인을 찾는다")
            .isEqualTo("kakao.com");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.site()));
        LoginCardState site = logins.view(OWNER, KEY, "STUCK");
        assertThat(site.method()).isNull();
        assertThat(site.providers()).isEmpty();
    }


    @Test
    @DisplayName("기억한 글의 단추가 화면에 없으면 누르지 않고 선택지를 다시 보이고, 뒤이은 카드 읽기도 기억한 방식 대신 선택지를 보인다")
    void rememberedButtonMissingShowsOptionsAgain() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider("없는로 로그인", "없는", List.of())));
        LoginCardState remembered = card();
        assertThat(remembered.method()).isNotNull();

        LoginCardState missing = CardFollows.unfold(logins, OWNER, KEY, providers.method(OWNER, KEY, "STUCK", remembered.method().id()));

        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
        assertThat(missing.method()).isNull();
        assertThat(missing.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
        // 로그인 탭은 새 화면이라 1초 그대로인 뒤에 판단한다
        assertThat(logins.view(OWNER, KEY, "STUCK").step()).isEqualTo(LoginStep.JUDGING);
        judgeClock.advance(Duration.ofSeconds(1));
        LoginCardState later = logins.view(OWNER, KEY, "STUCK");
        assertThat(later.method()).isNull();
        assertThat(later.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
    }


    @Test
    @DisplayName("끊긴 로그인은 기억한 방식과 같은 글의 단추를 눌러 계정 쪽 세션으로 돌아오면 사이트 줄에 사용을 남기고 탭을 닫는다")
    void reloginPressesRememberedButton() {
        remembered(LABEL);
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };

        Relogin result = relogin.attempt(OWNER, "STUCK", 41L);

        assertThat(result.done()).isTrue();
        assertThat(result.tab()).isNull();
        assertThat(providerPresses()).isEqualTo(1);
        verify(saved).markAttempt(OWNER, "example.com");
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        assertThat(cdp.closed).contains(LOGIN_TAB);
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("멈춘 화면에 기억한 글의 단추가 없고 저장한 다른 방식도 없으면 누르지 않고 시도로 세지 않으며 method_missing 을 남긴 뒤 카드로 간다")
    void reloginWithoutSameButtonDoesNotPress() {
        remembered("없는로 로그인");

        Relogin result = relogin.attempt(OWNER, "STUCK", 42L);

        assertThat(result.done()).isFalse();
        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(result.tab()).isNull();
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("기억한 방식으로 누른 뒤 계정 로그인 칸에서 멈추면 카드가 로그인 탭과 계정 팝업을 함께 이어받고, 닫으면 둘 다 닫는다")
    void reloginHandsAccountPopupToCard() {
        remembered(LABEL);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        Relogin result = relogin.attempt(OWNER, "STUCK", 43L);

        assertThat(result.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        assertThat(result.tab().tab()).isEqualTo(LOGIN_TAB);
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        logins.adopt(KEY, OWNER, result);
        // 저장값을 넣은 흐름도 넣은 아이디를 가려 판단을 이어 간다. 새 화면은 1초 그대로인 뒤 판단한다
        assertThat(logins.view(OWNER, KEY, "STUCK").step()).isEqualTo(LoginStep.JUDGING);
        judgeClock.advance(Duration.ofSeconds(1));
        LoginCardState card = logins.view(OWNER, KEY, "STUCK");
        assertThat(card.provider()).isEqualTo(new LoginCardState.Provider("momo-id.net", "momo-id.net", "momo-id.net"));
        assertThat(card.tab()).isEqualTo(POPUP);
        assertThat(card.fields()).containsExactly("username", "password");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("카드가 이어받지 않는 다시 로그인 결과를 버리면 계정 팝업도 함께 닫는다")
    void discardedReloginClosesAccountPopup() {
        remembered(LABEL);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        relogin.discard(OWNER, relogin.attempt(OWNER, "STUCK", 44L));

        assertThat(cdp.closed).contains(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(OWNER)).isEmpty();
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("기억한 방식으로 누른 계정 로그인 칸에 카카오 줄 저장값을 넣어 끝나면 시도는 두 줄에 세고 결과는 계정 줄과 사이트 줄 사용으로 남는다")
    void reloginFillsAccountValues() {
        remembered(LABEL);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };

        Relogin result = relogin.attempt(OWNER, "STUCK", 45L);

        assertThat(result.done()).isTrue();
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        verify(saved).markAttempt(OWNER, "example.com");
        verify(saved).markAttempt(OWNER, "momo-id.net");
        verify(saved).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        verify(saved, never()).open(eq(OWNER), eq("example.com"), anySet());
        assertThat(loginHold.held(OWNER)).isFalse();
    }


    @Test
    @DisplayName("기억한 방식의 다시 로그인도 사이트 줄의 시도 상한(1시간 3번)에 이르면 누르지 않고 상한 기록만 남긴다")
    void reloginByMethodRespectsRateLimit() {
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(LABEL, "모모", List.of()), null, 3));

        Relogin result = relogin.attempt(OWNER, "STUCK", 46L);

        assertThat(result.done()).isFalse();
        assertThat(result.tab()).isNull();
        assertThat(providerPresses()).isZero();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
    }


    @Test
    @DisplayName("기억한 방식으로 다시 요청했는데 다시 연 화면에 같은 글의 단추가 없으면 기억한 방식 대신 선택지를 보인다")
    void retryWithoutSameButtonShowsOptions() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of())));
        when(saved.available()).thenReturn(true);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(OWNER, KEY, "STUCK", values("username", USER, "password", SECRET))).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(OWNER, KEY, "STUCK").approval()).isNotNull();
        // 다시 연 로그인 화면에는 그 단추가 사라지고 다른 단추만 남는다
        pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of("Continue with Zeta")));

        LoginCardState again = approvals.retry(OWNER, KEY, "STUCK");

        assertThat(again.method()).isNull();
        assertThat(again.providers()).extracting(LoginCardState.Choice::label).containsExactly("Continue with Zeta");
    }


    /** 사이트 줄에 그 글의 간편 로그인 방식만 기억해 둔다. */
    private void remembered(String label) {
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(label, label.split("로 ")[0], List.of()), null, 0));
    }
}
