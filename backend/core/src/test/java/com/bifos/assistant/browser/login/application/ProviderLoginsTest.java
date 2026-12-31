package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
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
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.util.concurrent.atomic.AtomicReference;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

/**
 * 카드에서 고른 간편 로그인 단추를 누르고 계정 로그인 탭을 따라가는지 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와
 * 새 탭, 팝업」, 스펙 REQ20, DECISION58). 가짜 CDP 는 {@code Target.targetCreated}, {@code Target.targetDestroyed}, {@code Network.requestWillBeSent}
 * 를 낸다. 실제 Chromium 이 이 사건을 그렇게 내는지는 {@code web/test/browser/provider-targets.spec.ts} 가 본다.
 */
@DisplayName("간편 로그인 고르기와 따라가기")
class ProviderLoginsTest {

    private static final Long OWNER = 7L;
    private static final UUID KEY = UUID.fromString("0190f5b4-0000-7000-8000-0000000000aa");
    private static final String SITE_LOGIN = "https://www.shop.example.com/login";
    private static final String SITE_HOME = "https://www.shop.example.com/";
    /** 계정 단계 뒤 돌아온 원래 사이트의 로그인 전 중간 화면(계정 연결)이다. 판단 대역이 사람 할 일로 답한다. */
    private static final String SITE_LINK = "https://www.shop.example.com/social/link";
    /** 판단 대역이 답하지 못하는 원래 사이트 화면이다. */
    private static final String SITE_BROKEN = "https://www.shop.example.com/broken";
    private static final String PROVIDER_RETURN = "\"question\":\"provider_return\"";
    /** 판단 대역이 아직 넘어가는 중이라고 답하는 원래 사이트 화면이다. */
    private static final String SITE_LOADING = "https://www.shop.example.com/loading";
    /** 판단 대역이 스스로 누를 이어 가기 단추로 답하는 원래 사이트 화면이다. */
    private static final String SITE_NEXT = "https://www.shop.example.com/next";
    /** 판단 대역이 스스로 누를 이어 가기 단추로 답하는 계정 사이트 화면이다. */
    private static final String ACCOUNT_PICK = "https://accounts.momo-id.net/pick";
    /** 전에 고른 계정을 서버가 스스로 누르는 계정 고르기 화면이다. */
    private static final String ACCOUNT_CHOICE = "https://accounts.momo-id.net/choose";
    private static final String ACCOUNT_LOGIN = "https://accounts.momo-id.net/login";
    /** 판단 대역이 인증번호 요청 단추를 스스로 누를 단추로 답하는 계정 사이트 화면이다. */
    private static final String ACCOUNT_CODE = "https://accounts.momo-id.net/code";
    /** 판단 대역이 사이트 거부로 답하는 계정 사이트 화면이다. */
    /** 원래 사이트가 낸 값을 받지 않은 화면이다. */
    private static final String SITE_REJECTED = "https://www.shop.example.com/rejected";
    private static final String ACCOUNT_REJECTED = "https://accounts.momo-id.net/rejected";
    /** 누른 서비스도 원래 사이트도 아닌 주소다. 판단 대역이 주소 확인을 부탁하는 사람 할 일로 답한다. */
    private static final String WRONG_CHECK = "https://login.wrong-id.org/check";
    /** 같은 주소에서 판단 대역이 값 칸이라고 잘못 답하는 화면이다. */
    private static final String WRONG_LOGIN = "https://login.wrong-id.org/login";
    /** 누른 서비스가 아닌 도메인이 아이디나 비밀번호가 틀렸다고 보이는 화면이다. */
    private static final String WRONG_REFUSED = "https://login.wrong-id.org/refused";
    /** 누른 서비스가 아닌 도메인의 동의나 계정 고르기 화면이다. 답은 검사가 {@link #answers} 에 정한다. */
    private static final String WRONG_PICK = "https://login.wrong-id.org/pick";
    /** 누른 서비스가 아닌 도메인의 인증번호 화면이다. */
    private static final String WRONG_CODE = "https://login.wrong-id.org/code";
    /** 새로 연 로그인 탭이 옮겨 가는 다른 등록 도메인의 로그인 화면이다. */
    private static final String MOVED_LOGIN = "https://sso.other-login.com/login";
    /** 로그인 탭이 옮겨 간 다른 사이트의 칸 없는 사람 할 일 화면이다. */
    private static final String MOVED_CHECK = "https://sso.other-login.com/check";
    private static final String LOGIN_TAB = "NEW1";
    /** 접힌 간편 로그인 단추를 여는 탭의 번호다. */
    private static final int TAB_N = 50;
    private static final String POPUP = "POP1";
    private static final String LABEL = "모모로 로그인";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Mo3";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();
    private final BrowserLoginHold loginHold = BrowserHolds.login();
    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserOwnership humans = mock(BrowserOwnership.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    /** 원격 화면의 제출 감지가 받은 값을 넘길 곳이다. */
    private volatile Consumer<LoginValues> captured;
    private final Map<String, Page> pages = new ConcurrentHashMap<>();
    /** 브라우저 서비스의 로그인 동작 대역이다. */
    private final FakeLoginLink service = spy(new FakeLoginLink());
    private Consumer<JsonNode> providerEvents = ignored -> {
    };
    private final AtomicInteger origins = new AtomicInteger(1000);
    private final List<String> typed = new ArrayList<>();
    private final Map<String, String> savedPasswords = new HashMap<>();
    private final List<String> savedSites = new ArrayList<>();
    private final List<String> savedUsernames = new ArrayList<>();
    /** 참이면 브라우저 서비스가 단추 누르기를 거절한다. 닫힌 탭 안의 단추처럼 화면에 보이지 않을 때다. */
    private volatile boolean refusePress;
    /** 로그인 탭을 처음 주소로 다시 열지 못하게 한다. */
    private volatile boolean reopenFails;
    /** 참이면 브라우저 서비스가 새 로그인 탭을 열지 못한다. */
    private volatile boolean openFails;
    /** 누르기를 거절한 뒤 로그인 탭이 바뀌는 화면이다. 없으면 그대로다. */
    private volatile Page afterRefuse;
    /** 단추 누르기 요청을 받은 때 도는 일이다. 누르기를 처리하는 동안 다른 요청을 겹칠 때 쓴다. */
    private volatile Runnable onPressRequest = () -> {
    };
    /** 새 로그인 탭이 옮겨 가는 주소다. 없으면 연 주소 그대로다. */
    private volatile String movedLogin;
    /** 간편 로그인 단추를 누르면 도는 화면 변화다. */
    private volatile Runnable onProviderPress = () -> {
    };
    /** 로그인 칸 양식을 제출하면 도는 화면 변화다. */
    private volatile Runnable onFormSubmit = () -> {
    };
    /** 마지막으로 화면 요약을 읽은 화면이다. 판단 대역이 이 화면으로 답한다. */
    private volatile Page judged;
    private final AtomicInteger providerClicks = new AtomicInteger();
    /** 브라우저 서비스가 로그인 창의 탭을 하나도 돌려주지 않는다. */
    private volatile boolean noTabs;
    /** 판단 자리의 시계다. 처음 본 화면은 1초 그대로여야 판단하므로 검사가 옮긴다. */
    private final TestClock judgeClock = new TestClock();
    /** 원래 사이트 밖 화면의 판단을 이 횟수만큼 실패시킨다. */
    private final AtomicInteger failedJudges = new AtomicInteger();
    /** 그 주소의 화면에 판단 대역이 할 답이다. 주소 뒤에 {@code #return} 을 붙이면 돌아온 화면의 물음에만 쓴다. 없으면 {@link #judgeAnswer} 의 답이다. */
    private final Map<String, String> answers = new ConcurrentHashMap<>();
    /** 판단 실행이 받은 입력이다. */
    private final List<String> judgeInputs = new ArrayList<>();
    private Consumer<Page> onJudge = ignored -> {
    };
    /** 계정 사이트 승인 화면의 안내 글이다. */
    private String approvalText = "앱에서 승인해 주세요";
    /** 비밀번호만 묻는 화면이 보이는 계정 글이다. null 이면 계정을 보이지 않는다. */
    private String accountText;
    /** 화면 읽기가 주는 결제 화면 표시다. null 이면 읽기를 거절한다. */
    private Boolean paymentScreen = false;
    /** 화면 읽기가 답하는 탭이다. null 이면 가장 새 탭이다. */
    private String readTab;
    private LoginCards cards;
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
        /** 간편 로그인 단추가 접혀 있으면 그것을 여는 탭의 글이다. 접히지 않았으면 null 이다. */
        String tab;
        /** 판단 대역이 간편 로그인 단추를 스스로 누를 단추로도 잘못 고르는 화면인가. */
        boolean providerAsAuto;
        /** 판단 대역이 어느 서비스의 화면인지 모르겠다고 답하는 화면인가. */
        boolean unknownService;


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
        when(saved.savesFor(any(), any())).thenAnswer(call -> saved.available());
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-03T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(browser(OWNER))).thenReturn(Optional.of(new RunningBrowser(browser)));
        service.handler = this::serve;
        BrowserScreenLink screens = mock(BrowserScreenLink.class);
        when(screens.tabs(any())).thenAnswer(call -> new BrowserScreenLink.Done<>(new BrowserScreenLink.Tabs(null,
            cdp.pages.stream().map(page -> new BrowserScreenLink.Tab(page.id(), page.url())).toList())));
        when(screens.read(any(), any())).thenAnswer(call -> paymentScreen == null ? new BrowserScreenLink.Refused<>("tab_in_use", "", "", "")
            : new BrowserScreenLink.Done<>(new BrowserScreenLink.Screen(readTab != null ? readTab : cdp.pages.getLast().id(), List.of(), SITE_LOGIN, SITE_LOGIN,
                SITE_LOGIN, JSON.valueToTree(Map.of("payment_screen", paymentScreen)), null)));
        LoginReads reads = new LoginReads(tabs, new BrowserUsage(), loginHold, service, screens);
        SiteDisplayRefresh displays = mock(SiteDisplayRefresh.class);
        when(displays.start(any(), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, loginHold, new BrowserUsage(),
            new BrowserAgentTabs(), new BrowserWorkPages(), reads, service, displays);
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofSeconds(1));
        LoginScreens elements = new LoginScreens(driver, reads, service, loginHold);
        SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        cards = new LoginCards(driver, JudgeDoubles.lateSaves(saved), Clock.systemUTC(), mock(LoginCardBlocks.class));
        judgeClock.set(Instant.parse("2026-12-05T00:00:00Z"));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            judgeInputs.add(run.input());
            onJudge.accept(judged);
            if (judged != null && !judged.url.contains("shop.example.com") && failedJudges.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                return Optional.empty();
            }
            if (judged != null && run.input().contains(PROVIDER_RETURN) && answers.containsKey(judged.url + "#return")) {
                return Optional.of(answers.get(judged.url + "#return"));
            }
            if (judged != null && answers.containsKey(judged.url)) {
                return Optional.of(answers.get(judged.url));
            }
            return Optional.ofNullable(judged != null && judged.tab != null ? foldedAnswer(judged, run.input()) : judgeAnswer(judged));
        }), cards, JudgeDoubles.NOW, new AccountPicks(JudgeDoubles.userMacs(), saved, elements), mock(BrowserLoginDriver.class), judgeClock);
        LoginFill loginFill = new LoginFill(driver, judging, reads, service);
        SavedLoginFill fill = new SavedLoginFill(JudgeDoubles.lateSaves(saved), driver, workLogs, elements, judging, loginFill, mock(LoginKeepRecords.class));
        steps = new ProviderSteps(tabs, loginHold, new BrowserUsage(), driver, elements, fill, service, judging, humans);
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofMillis(80), Duration.ofMillis(1500));
        logins = new BrowserLogins(driver, judging, loginFill, watcher, mock(LoginKeepRecords.class), cards, steps, Clock.systemUTC());
        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenAnswer(call -> {
            captured = call.getArgument(2);
            return (Runnable)() -> {
            };
        });
        providers = new ProviderLogins(logins, driver, judging, steps, cards, saved, Clock.systemUTC());
        relogin = new BrowserRelogin(saved, driver, loginHold, humans, new ReloginGate(), logins, fill,
            new ProviderRelogin(driver, steps, logins, fill, saved,
                new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class))),
            Clock.systemUTC());
        approvals = new LoginApprovals(logins, elements, judging, driver, fill, steps, cards, JudgeDoubles.accountPicks(), Clock.systemUTC());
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
            LoginCredentials credentials = call.getArgument(3);
            savedUsernames.add(call.getArgument(1) + ":" + new String(credentials.username(), StandardCharsets.UTF_8));
            savedPasswords.put(call.getArgument(1), new String(credentials.password(), StandardCharsets.UTF_8));
            credentials.wipe();
            return SaveOutcome.SAVED;
        });
        cdp.pages.add(new BrowserWindow("STUCK", "", SITE_LOGIN));
        pages.put("STUCK", page(SITE_LOGIN, List.of("username", "password"), List.of(LABEL, "Continue with Zeta")));
        doAnswer(call -> {
            providerEvents = call.getArgument(4);
            return (Runnable)() -> providerEvents = ignored -> {
            };
        }).when(service).watch(any(), anyString(), eq("provider"), any(), any(), any());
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
        if (page.tab != null) {
            rows.add(Map.of("n", TAB_N, "tag", "button", "type", "button", "label", page.tab));
        }
        return rows.stream().map(row -> {
            Map<String, Object> picked = new HashMap<>(row);
            int n = (Integer)row.get("n");
            picked.put("identity", String.format("00000000-0000-4000-8000-%012d", n));
            picked.put("signature", String.format("%064x", n + 1));
            if (page.tab != null && n >= page.kinds.size() && n < page.kinds.size() + page.providers.size()) {
                picked.put("pressable", false);
            }
            if (n < page.kinds.size()) {
                picked.put("basic", page.kinds.get(n));
            }
            return picked;
        }).toList();
    }


    /**
     * 판단 대역의 답이다. 빈 화면과 답하지 못하는 화면은 판단 실패, 계정 연결 화면은 사람 할 일, 칸이나 단추가 있으면 로그인 칸, 계정 사이트의 칸 없는 화면은
     * 승인, 나머지는 끝이다.
     */
    private static String judgeAnswer(Page page) {
        String answer = siteAnswer(page);
        if (answer == null) {
            return null;
        }
        // 화면이 어느 서비스의 것인지는 판단이 답한다. 계정 사이트의 화면은 제공자, 그 밖은 원래 사이트다
        String service = page.unknownService ? "null" : page.url.contains("momo-id.net") || page.url.contains("wrong-id.org") ? "\"provider\"" : "\"site\"";
        return answer.substring(0, answer.length() - 1) + ", \"service\": " + service + "}";
    }


    /** 간편 로그인이 접힌 화면의 답이다. 지시문대로 접힌 단추는 고르지 않고, 전에 쓴 방식을 알 때만 여는 탭을 스스로 누를 단추로 고른다. */
    private static String foldedAnswer(Page page, String input) {
        return "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": "
            + (page.kinds.size() + page.providers.size()) + ", \"providers\": [], \"buttons\": [{\"n\": " + TAB_N
            + ", \"use\": \"continue\"}], \"auto\": " + (input.contains("\"rememberedProvider\"") ? TAB_N : "null") + ", \"service\": \"site\"}";
    }


    private static String siteAnswer(Page page) {
        if (page == null || page.url.startsWith("about:") || page.url.equals(SITE_BROKEN)) {
            return null;
        }
        if (page.url.equals(SITE_LOADING)) {
            return "{\"login\": false, \"moving\": true}";
        }
        if (page.url.equals(ACCOUNT_PICK) || page.url.equals(SITE_NEXT)) {
            return "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 0, \"use\": \"continue\"}], \"auto\": 0}";
        }
        if (page.url.equals(MOVED_CHECK)) {
            return "{\"login\": true, \"stage\": \"human\", \"method\": \"사람 확인\", \"message\": \"사람인지 확인해 주세요\"}";
        }
        if (page.url.equals(WRONG_CHECK)) {
            return "{\"login\": true, \"stage\": \"human\", \"method\": \"주소 확인\", \"message\": \"login.wrong-id.org 가 맞는지 확인해 주세요\"}";
        }
        if (page.url.equals(SITE_LINK)) {
            return "{\"login\": true, \"stage\": \"human\", \"method\": \"계정 연결\", \"message\": \"사이트 계정 연결을 화면에서 마쳐 주세요\"}";
        }
        if (page.url.equals(WRONG_REFUSED)) {
            return "{\"login\": true, \"stage\": \"wrong\", \"username\": 0, \"passwordField\": 1, \"submit\": 2}";
        }
        if (page.url.equals(ACCOUNT_CODE) || page.url.equals(WRONG_CODE)) {
            return "{\"login\": true, \"stage\": \"code\", \"code\": 0, \"codeRequests\": [1], \"buttons\": [{\"n\": 1, \"use\": \"continue\"}], \"auto\": 1}";
        }
        if (page.url.equals(ACCOUNT_REJECTED) || page.url.equals(SITE_REJECTED)) {
            return "{\"login\": true, \"stage\": \"rejected\"}";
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
        if (page.providerAsAuto) {
            int first = page.kinds.size();
            return "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": " + (first + page.providers.size())
                + ", \"providers\": [" + String.join(", ", found) + "], \"buttons\": [{\"n\": " + first + ", \"use\": \"continue\"}], \"auto\": " + first + "}";
        }
        int username = page.kinds.indexOf("username");
        int password = page.kinds.indexOf("password");
        return "{\"login\": true, \"stage\": \"credentials\", \"username\": " + (username < 0 ? "null" : username) + ", \"passwordField\": "
            + (password < 0 ? "null" : password) + ", \"submit\": " + (page.kinds.isEmpty() ? "null" : page.kinds.size() + page.providers.size())
            + ", \"signedOutAccount\": " + (username < 0 && password >= 0 ? "0" : "null") + ", \"providers\": [" + String.join(", ", found) + "]}";
    }


    /** 판단을 부를 실행으로 카드를 읽는다. 처음 본 화면은 1초 그대로여야 판단하므로 1초 뒤에 한 번 더 읽는다. */
    private LoginCardState card() {
        logins.view(browser(OWNER), KEY, "STUCK", 41L);
        judgeClock.advance(Duration.ofSeconds(1));
        return logins.view(browser(OWNER), KEY, "STUCK", 41L);
    }


    /** 카드를 읽어 판단 결과를 보인 뒤 그 글의 간편 로그인 단추를 고른다. */
    private LoginCardState choose(String label) {
        return CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), label)));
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
            case OPEN -> openFails ? null : Map.of("tabId", cdp.create("about:blank").id());
            case REOPEN -> {
                if (reopenFails) {
                    // 실제 드라이버는 요청이 실패해도 그 탭의 화면을 본다. 주소를 열지 못해 빈 화면에 멈춘 탭이다
                    pages.put(tab, page("about:blank", List.of(), List.of()));
                    replaceTarget(tab, "about:blank");
                    throw new BrowserLoginLink.Refused("page_changed");
                }
                Page now = pages.get(tab);
                Page from = now == null || now.url.startsWith("about:") ? pages.get("STUCK") : now;
                String url = movedLogin != null ? movedLogin : String.valueOf(request.get("url"));
                Page opened = new Page(url, origins.incrementAndGet(), from.kinds, from.providers);
                opened.tab = from.tab;
                opened.providerAsAuto = from.providerAsAuto;
                pages.put(tab, opened);
                replaceTarget(tab, url);
                yield served(tab, true);
            }
            case PRESS -> {
                providerClicks.incrementAndGet();
                onPressRequest.run();
                if (refusePress) {
                    if (afterRefuse != null) {
                        pages.put(tab, afterRefuse);
                    }
                    throw new BrowserLoginLink.Refused("page_changed");
                }
                onProviderPress.run();
                yield Map.of("pressed", true);
            }
            case FILL -> {
                Map<?, ?> values = (Map<?, ?>)request.get("values");
                if (values.containsKey("code") && !Boolean.TRUE.equals(request.get("submitted"))) {
                    // 실제 서비스도 이 흐름에서 낸 적이 없다고 받으면 인증번호를 넣지 않는다
                    throw new BrowserLoginLink.Refused("not_allowed");
                }
                for (Object item : (List<?>)request.get("fields")) {
                    Map<?, ?> field = (Map<?, ?>)item;
                    typed.add(tab + ":" + new String((char[])values.get(field.get("kind"))));
                }
                onFormSubmit.run();
                yield Map.of("submitted", true);
            }
            case CLEAR -> Map.of("cleared", true);
            case CLOSE -> {
                if (!cdp.unclosable.contains(tab)) {
                    removeTab(tab);
                }
                if (!cdp.failOpeners) {
                    List.copyOf(cdp.openers.keySet()).stream().filter(id -> tab.equals(cdp.openers.get(id)))
                        .filter(id -> !cdp.unclosable.contains(id)).forEach(this::removeTab);
                }
                yield Map.of("closed", !cdp.failOpeners && !cdp.unclosable.contains(tab)
                    && cdp.pages.stream().noneMatch(page -> tab.equals(cdp.openers.get(page.id()))));
            }
            case RESUME -> served(tab, request.containsKey("site"));
            case TABS -> {
                if (cdp.failOpeners) {
                    throw new IllegalStateException("tab list failed");
                }
                yield Map.of("tabs", noTabs ? List.of() : cdp.pages.stream().filter(page -> page.id().equals(tab) || tab.equals(cdp.openers.get(page.id())))
                    .map(page -> {
                        Map<String, Object> info = new HashMap<>(Map.of("id", page.id(), "url", page.url()));
                        info.put("parent", cdp.openers.get(page.id()));
                        return info;
                    }).toList());
            }
            case MARKED -> Map.of("marked", List.of());
            default -> null;
        };
    }


    private void removeTab(String id) {
        if (cdp.pages.removeIf(page -> page.id().equals(id))) {
            cdp.closed.add(id);
        }
        pages.remove(id);
    }


    /** 판정만, 또는 판정과 화면 요약을 함께 읽는다. */
    private Map<String, Object> served(String tab, boolean screen) {
        Page page = pages.get(tab);
        if (page == null || !page.url.startsWith("https://")) {
            return null;
        }
        List<Map<String, Object>> fields = new ArrayList<>();
        for (int i = 0; i < page.kinds.size(); i++) {
            fields.add(Map.of("n", i, "kind", page.kinds.get(i), "empty", true, "invalid", false));
        }
        Map<String, Object> ids = Map.of("top", true, "timeOrigin", page.origin, "url", page.url);
        Map<String, Object> form = new HashMap<>(ids);
        form.put("fields", fields);
        Map<String, Object> digest = new HashMap<>(ids);
        digest.put("elements", screen ? elements(page) : List.of());
        String text = approval(page) ? approvalText : page.kinds.equals(List.of("password")) ? accountText : null;
        digest.put("texts", screen && text != null ? List.of(Map.of("n", 0, "text", text, "within", -1)) : List.of());
        if (screen) {
            judged = page;
        }
        return FakeLoginLink.read("F-" + tab, page.url, form, digest);
    }


    private void replaceTarget(String id, String url) {
        cdp.pages.replaceAll(target -> target.id().equals(id) ? new BrowserWindow(id, "", url) : target);
    }


    /** 로그인 탭이 팝업을 연다. 탭 목록과 브라우저 수준 사건에 함께 나온다. */
    private void openPopup(String id, Page page) {
        pages.put(id, page);
        cdp.pages.add(new BrowserWindow(id, "", page.url));
        cdp.openers.put(id, LOGIN_TAB);
        providerEvents.accept(JSON.valueToTree(Map.of("type", "popup", "id", id, "parent", LOGIN_TAB, "url", page.url)));
    }


    /** 팝업이 스스로 닫힌다. */
    private void closePopup(String id) {
        cdp.pages.removeIf(target -> target.id().equals(id));
        pages.remove(id);
        providerEvents.accept(JSON.valueToTree(Map.of("type", "destroyed", "id", id)));
    }


    /** 로그인 탭이 사이트의 로그인 뒤 화면(새 문서, 로그인 칸 없음)으로 바뀐다. */
    private void loginTabReturns() {
        loginTabReturnsTo(SITE_HOME);
    }


    /** 로그인 탭이 사이트의 그 주소(새 문서, 로그인 칸 없음)로 바뀐다. */
    private void loginTabReturnsTo(String url) {
        pages.put(LOGIN_TAB, page(url, List.of(), List.of()));
        replaceTarget(LOGIN_TAB, url);
    }


    /** 계정 사이트를 거쳐 곧바로 사이트의 그 주소로 돌아오는 누르기다. */
    private void returnsThroughAccountTo(String url) {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturnsTo(url);
        };
    }


    private void documentRequest(String tab, String frame, String url) {
        if (LOGIN_TAB.equals(tab) && "F1".equals(frame)) {
            providerEvents.accept(JSON.valueToTree(Map.of("type", "document_request", "host", URI.create(url).getHost())));
        }
    }


    private LoginValues onLoginPage(LoginValues typed) {
        return JudgeDoubles.onLoginPage(logins.entry(browser(OWNER), KEY).orElseThrow(), typed, judgeClock.instant());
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
    @DisplayName("브라우저 서비스가 제공자 창 감지를 받지 못하면 간편 로그인 단추를 누르지 않는다")
    void doesNotPressWithoutProviderWatch() {
        doAnswer(call -> {
            throw new IllegalStateException("subscription failed");
        }).when(service).watch(any(), anyString(), eq("provider"), any(), any(), any());

        choose(LABEL);

        assertThat(service.requests(Action.PRESS)).isEmpty();
    }


    @Test
    @DisplayName("멈춘 탭의 카드는 판단이 고른 간편 로그인 단추를 그 등록 도메인 이름으로 보이고 화면이 로고를 찾을 도메인을 함께 주며, 자기 아이디 저장값이 있으면 보이지 않는다")
    void freshCardOffersProviders() {
        LoginCardState state = card();

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.providers()).extracting(LoginCardState.Choice::name).containsExactly("momo-id.net", "zeta-id.net");
        assertThat(state.providers()).extracting(LoginCardState.Choice::site).containsExactly("momo-id.net", "zeta-id.net");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.site()));
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").providers()).isEmpty();
    }


    @Test
    @DisplayName("자체 로그인 저장값이 있어도 입력칸이 없는 화면에서는 선택 가능한 간편 로그인 단추를 숨기지 않는다")
    void siteMethodWithoutFieldsKeepsChoices() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.site()));
        pages.put("STUCK", page(SITE_LOGIN, List.of(), List.of(LABEL)));

        assertThat(card().providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL);
    }


    @Test
    @DisplayName("간편 로그인 단추만 있는 공개 로그인 화면에서도 선택지를 보인다")
    void providerOnlyScreen() {
        pages.put("STUCK", page(SITE_LOGIN, List.of(), List.of(LABEL)));
        LoginCardState state = card();
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL);

        assertThat(logins.view(browser(OWNER), KEY, "STUCK").providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL);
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
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).contains(LOGIN_TAB, POPUP);
        assertThat(loginHold.held(OWNER, "example.com")).isTrue();
        assertThat(loginHold.held(OWNER, "momo-id.net")).isTrue();
        assertThat(loginHold.held(OWNER, "other.example")).isFalse();
        // 넣기 전에 캐시와 서비스 워커를 끄고 팝업을 다시 연다
        assertThat(service.requests(Action.REOPEN)).extracting(request -> request.get("tabId")).contains(POPUP);

        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    /** 단추를 누른 직후의 판단을 한 번 실패시키고 그 화면의 팝업을 연 뒤, 다시 판단이 끝난 카드를 읽는다. */
    private LoginCardState rejudged(Page popup) {
        failedJudges.set(1);
        onProviderPress = () -> openPopup(POPUP, popup);
        choose(LABEL);
        card();
        LoginCardState state = card();
        assertThat(failedJudges).as("첫 판단이 실패했다").hasValue(0);
        return state;
    }


    @Test
    @DisplayName("단추를 누른 직후의 판단이 실패해도 다시 판단이 휴대폰 승인 화면이라고 답하면, 진행 중인 승인이 끊기지 않게 새로 열지 않고 그 탭을 계정 로그인 탭으로 둔다")
    void rejudgedProviderScreenBecomesAccountTab() {
        LoginCardState state = rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.provider()).isEqualTo(new LoginCardState.Provider("momo-id.net", "momo-id.net", "momo-id.net"));
        assertThat(state.tab()).isEqualTo(POPUP);
        assertThat(loginHold.held(OWNER, "momo-id.net")).isTrue();
        assertThat(service.requests(Action.REOPEN)).extracting(request -> request.get("tabId")).doesNotContain(POPUP);
    }


    @Test
    @DisplayName("사람이 원격 화면에서 다 했어요 를 누른 뒤의 화면이 휴대폰 승인이나 인증번호면, 다음 카드 읽기가 그 화면을 새로 열어 끊지 않는다")
    void screenLeftByPersonIsNotReopenedDuringApprovalOrCode() {
        failedJudges.set(100);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        failedJudges.set(0);
        pages.put(POPUP, page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        replaceTarget(POPUP, "https://accounts.momo-id.net/approve");
        int reopened = service.requests(Action.REOPEN).size();
        logins.done(browser(OWNER), KEY);

        card();
        LoginCardState approval = card();
        assertThat(approval.provider().site()).isEqualTo("momo-id.net");
        assertThat(service.requests(Action.REOPEN)).as("승인 화면을 새로 열지 않는다").hasSize(reopened);

        pages.put(POPUP, page(ACCOUNT_CODE, List.of("code"), List.of()));
        replaceTarget(POPUP, ACCOUNT_CODE);
        card();
        assertThat(card().step()).isEqualTo(LoginStep.CODE);
        assertThat(service.requests(Action.REOPEN)).as("인증번호 화면을 새로 열지 않는다").hasSize(reopened);
    }


    /** 첫 판단이 실패한 뒤 사람이 원격 화면을 열고, 쥔 동안의 카드 읽기가 제공자의 값 칸을 판단하게 한다. */
    private void personOpensProviderFields() {
        failedJudges.set(100);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        failedJudges.set(0);
        // 앞의 실패 횟수와 무관하게 새 화면으로 다시 판단하게 한다
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password", "code"), List.of()));
        card();
        card();
    }


    @Test
    @DisplayName("원격 화면을 쥔 동안 값 칸을 판단했고 다 했어요 를 누른 뒤 승인 화면으로 바뀌어도, 그 승인 화면을 새로 열어 끊지 않는다")
    void approvalReachedRightAfterHandingBackIsNotReopened() {
        personOpensProviderFields();
        logins.done(browser(OWNER), KEY);
        pages.put(POPUP, page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        replaceTarget(POPUP, "https://accounts.momo-id.net/approve");

        card();
        LoginCardState approval = card();

        assertThat(approval.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(approval.provider().site()).isEqualTo("momo-id.net");
        assertThat(service.requests(Action.REOPEN)).as("사람이 진행한 화면을 새로 열지 않는다").extracting(request -> request.get("tabId")).doesNotContain(POPUP);
    }


    @Test
    @DisplayName("사람이 원격 화면을 쓴 제공자 탭에 값 칸이 남아 있으면, 새로 열지 않으므로 카드가 값을 받지 않고 화면 열기만 보인다")
    void fieldsLeftByPersonAreFinishedOnScreen() {
        personOpensProviderFields();
        logins.done(browser(OWNER), KEY);
        card();
        LoginCardState state = card();

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.provider().site()).isEqualTo("momo-id.net");
        assertNoButtons(state);

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(typed).as("새로 열지 않은 화면에는 값을 넣지 않는다").isEmpty();
        assertThat(service.requests(Action.REOPEN)).extracting(request -> request.get("tabId")).doesNotContain(POPUP);
    }


    @Test
    @DisplayName("카드로 제공자 값을 낸 뒤 같은 탭이 다른 도메인의 거부 화면으로 가도, 낸 기록이 남아 거부 카드를 보인다")
    void rejectionOnOtherDomainAfterSubmitIsShown() {
        String refused = "https://login.wrong-id.org/rejected";
        answers.put(refused, "{\"login\": true, \"stage\": \"rejected\", \"service\": \"provider\"}");
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        popupMovesOnSubmit(page(refused, List.of(), List.of()));

        LoginCardState state = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(state.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(judgeInputs.getLast()).as("다시 한 판단에도 값을 냈다고 알린다").contains("\"submitted\":true");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("간편 로그인 단추를 누른 뒤 사람이 다른 원격 화면에서 입력한 제공자 창은 카드 읽기가 새로 열지 않고, 누르기 전의 입력뿐이면 새로 연다")
    void windowTypedOnOtherScreenIsNotReopened(boolean typedAfter) {
        Instant before = Instant.parse("2026-12-25T00:00:00Z");
        when(humans.lastHumanInput(any())).thenReturn(Optional.of(before));
        failedJudges.set(100);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        failedJudges.set(0);
        if (typedAfter) {
            when(humans.lastHumanInput(any())).thenReturn(Optional.of(before.plusSeconds(5)));
        }
        // 앞의 실패 횟수와 무관하게 새 화면으로 다시 판단하게 한다
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password", "code"), List.of()));
        card();
        LoginCardState state = card();

        assertThat(service.requests(Action.REOPEN).stream().anyMatch(request -> POPUP.equals(request.get("tabId")))).isEqualTo(!typedAfter);
        assertThat(state.fields().contains("password")).isEqualTo(!typedAfter);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("글 없이 돌아온 값의 결과를 모르는 동안 사람이 다른 카드의 화면에 입력하면 로그인이 끝나도 그 값을 저장하지 않고, 입력하지 않았으면 저장한다")
    void returnedValuesAreRefusedWhenPersonTypes(boolean typed) {
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-25T00:00:00Z"));
        entry.site = "example.com";
        entry.tab = new LoginTab(LOGIN_TAB, "www.shop.example.com", () -> {
        }, SITE_LOGIN);
        entry.submitted(JudgeDoubles.sent("example.com", "www.shop.example.com", USER, SECRET, Instant.parse("2026-12-25T00:00:00Z")));
        entry.returnedInPlace();
        entry.screenInput = () -> typed ? Optional.of(Instant.parse("2026-12-25T00:00:05Z")) : Optional.empty();

        steps.settle(entry, new Judged(LoginStep.UNKNOWN, null, LoginForm.Progress.FRESH));

        assertThat(entry.finishedWith()).hasSize(typed ? 0 : 1);
    }


    @Test
    @DisplayName("새로 열지 않고 둔 승인 화면이 값 칸으로 바뀌면, 값을 받기 전에 그 화면을 새로 연다")
    void fieldsAfterApprovalAreReopenedBeforeValues() {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, ACCOUNT_LOGIN);

        assertThat(card().fields()).as("새로 열기 전에는 칸을 보이지 않는다").isEmpty();
        LoginCardState state = card();

        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(service.requests(Action.REOPEN)).extracting(request -> request.get("tabId")).contains(POPUP);
    }


    @Test
    @DisplayName("확인된 제공자 주소에 있던 탭이 같은 탭 그대로 다른 도메인으로 옮겨 가면, 카드가 옮겨 간 도메인을 보이고 주소 확인을 다시 띄운다")
    void sameTabLeavingConfirmedAddressAsksToConfirm() {
        LoginCardState before = rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        assertThat(before.provider().confirmSite()).isNull();

        pages.put(POPUP, page(WRONG_CHECK, List.of(), List.of()));
        replaceTarget(POPUP, WRONG_CHECK);
        card();
        LoginCardState state = card();

        assertThat(state.tab()).isEqualTo(POPUP);
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(state.provider().confirmSite()).isTrue();
        assertThat(loginHold.held(OWNER, "wrong-id.org")).isTrue();
        assertThat(loginHold.held(OWNER, "momo-id.net")).as("앞 도메인의 쿠키 지킴은 놓는다").isFalse();
    }


    /** 동의 화면이나 계정 고르기 화면의 답이다. 단추 0번을 허용이나 계정 항목으로 고르고, 스스로 누를 단추로도 고른다. */
    private static String pickAnswer(String stage, String service) {
        String picked = stage.equals("consent") ? "\"consent\": {\"items\": [], \"allow\": 0}" : "\"accounts\": [0]";
        return "{\"login\": true, \"stage\": \"" + stage + "\", " + picked + ", \"buttons\": [{\"n\": 0, \"use\": \"continue\"}], \"auto\": 0"
            + (service.equals("none") ? "}" : ", \"service\": \"" + service + "\"}");
    }


    /** 옮겨 간 화면의 단추를 올리지 않고 실제 도메인과 주소 확인, 화면 열기만 보이는 카드다. */
    private static void assertOnlyAddress(LoginCardState state) {
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(state.provider().confirmSite()).isTrue();
        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertNoButtons(state);
    }


    private static void assertNoButtons(LoginCardState state) {
        assertThat(state.consent()).as("동의 단추를 올리지 않는다").isNull();
        assertThat(state.accounts()).as("계정 항목을 올리지 않는다").isNullOrEmpty();
        assertThat(state.choices()).isNullOrEmpty();
        assertThat(state.fields()).isEmpty();
    }


    @ParameterizedTest(name = "{0} 화면을 판단이 {1} 로 답함")
    @CsvSource({"consent,none", "consent,site", "consent,provider", "account,none", "account,site", "account,provider"})
    @DisplayName("확인된 제공자에 있던 탭이 다른 도메인의 동의나 계정 고르기 화면으로 옮겨 가면, 판단이 어느 서비스라고 답해도 그 단추 대신 실제 도메인과 주소 확인을 보인다")
    void movedConsentShowsRealAddressWhateverServiceIsJudged(String stage, String service) {
        LoginCardState before = rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        assertThat(before.provider().confirmSite()).as("옮겨 가기 전에는 확인된 제공자다").isNull();
        long presses = providerPresses();
        judgeInputs.clear();
        answers.put(WRONG_PICK, pickAnswer(stage, service));

        pages.put(POPUP, page(WRONG_PICK, List.of(), List.of("동의하고 계속하기")));
        replaceTarget(POPUP, WRONG_PICK);
        for (int i = 0; i < 3; i++) {
            assertNoButtons(card());
        }

        assertOnlyAddress(card());
        assertThat(judgeInputs).as("옮겨 간 화면의 판단에 누른 단추를 알린다").isNotEmpty()
            .allSatisfy(input -> assertThat(input).contains("\"pressedProvider\""));
        assertThat(judgeInputs.getLast()).as("옮겨 간 사이트를 정한 뒤 앞 답을 다시 쓰지 않고 새 맥락으로 판단한다").contains("\"providerSite\":\"wrong-id.org\"");
        assertThat(providerPresses()).as("서버가 그 화면의 단추를 누르지 않는다").isEqualTo(presses);
        assertThat(loginHold.held(OWNER, "wrong-id.org")).isTrue();
    }


    @ParameterizedTest(name = "판단이 {0} 로 답함")
    @ValueSource(strings = {"none", "site", "provider"})
    @DisplayName("제공자에 값을 낸 직후 다른 도메인의 동의 화면으로 옮겨 가도, 원래 사이트로 돌아온 것으로 보지 않고 실제 도메인과 주소 확인을 보인다")
    void consentElsewhereAfterSubmitIsNotTheSite(String service) {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        long presses = providerPresses();
        answers.put(WRONG_PICK, pickAnswer("consent", service));
        popupMovesOnSubmit(page(WRONG_PICK, List.of(), List.of("동의하고 계속하기")));

        LoginCardState moved = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertNoButtons(moved);
        assertOnlyAddress(card());
        assertThat(providerPresses()).isEqualTo(presses);
        assertThat(judgeInputs).as("돌아온 화면의 물음으로 판단하지 않는다").noneMatch(input -> input.contains(PROVIDER_RETURN));
        assertThat(savedSites).as("로그인이 끝나지 않았으면 저장하지 않는다").isEmpty();
    }


    @Test
    @DisplayName("다른 도메인으로 옮겨 간 화면의 값 칸을 판단이 원래 사이트의 것이라고 답하면, 카드가 칸을 보이지 않고 보내온 값도 넣지 않는다")
    void valuesAreNotSentToMovedScreenJudgedAsSite() {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        answers.put(WRONG_LOGIN, "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 2, \"service\": \"site\"}");
        pages.put(POPUP, page(WRONG_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, WRONG_LOGIN);
        card();
        assertOnlyAddress(card());

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("옮겨 간 화면의 판단이 실패해도 카드는 앞 제공자가 아니라 지금 열린 도메인과 주소 확인을 보인다")
    void failedJudgmentAfterMoveShowsOpenedAddress() {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        failedJudges.set(100);
        pages.put(POPUP, page(WRONG_CHECK, List.of(), List.of()));
        replaceTarget(POPUP, WRONG_CHECK);
        for (int i = 0; i < 4; i++) {
            card();
        }

        assertOnlyAddress(card());
    }


    @Test
    @DisplayName("확인된 제공자의 동의 화면은 지금처럼 주소 확인 없이 동의 단추를 보인다")
    void consentOnConfirmedProviderIsUnchanged() {
        String consent = "https://accounts.momo-id.net/consent";
        answers.put(consent, pickAnswer("consent", "provider"));

        LoginCardState state = rejudged(page(consent, List.of(), List.of("동의하고 계속하기")));

        assertThat(state.step()).isEqualTo(LoginStep.CONSENT);
        assertThat(state.consent().allow()).isNotNull();
        assertThat(state.provider().confirmSite()).isNull();
    }


    @Test
    @DisplayName("이름표에 없는 다른 도메인이라도 로그인을 마친 원래 사이트 화면이라고 판단하면, 주소 확인을 묻지 않고 로그인을 마친다")
    void finishedSiteOnUnlistedDomainStillEnds() {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        closePopup(POPUP);
        loginTabReturnsTo("https://www.shop-main.org/");
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("중간 도메인을 거친 탭이 같은 탭 그대로 고른 서비스의 주소로 가면, 카드가 그 주소를 보이고 주소 확인을 지운다")
    void sameTabReachingRightAddressForgetsConfirm() {
        LoginCardState before = rejudged(page(WRONG_CHECK, List.of(), List.of()));
        assertThat(before.provider().confirmSite()).isTrue();

        pages.put(POPUP, page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        replaceTarget(POPUP, "https://accounts.momo-id.net/approve");
        card();
        LoginCardState state = card();

        assertThat(state.provider().site()).isEqualTo("momo-id.net");
        assertThat(state.provider().confirmSite()).isNull();
    }


    @Test
    @DisplayName("값을 낸 제공자 팝업이 같은 탭 그대로 다른 도메인의 값 칸으로 옮겨 가면, 받은 값을 받은 사이트 줄에만 저장한다")
    void valuesStayWithTheirSiteWhenSameTabMovesAfterSubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(WRONG_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, WRONG_LOGIN);
        };
        LoginCardState moved = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(moved.provider().site()).isEqualTo("wrong-id.org");
        assertThat(moved.provider().confirmSite()).isTrue();
        assertOnlyAddress(moved);
        assertThat(moved.hint()).as("그 도메인에는 낸 값이 없어 받아들이지 않았다고 하지 않는다").isNull();

        closePopup(POPUP);
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    /** 새로 연 탭의 번호다. */
    private List<Object> reopened() {
        return service.requests(Action.REOPEN).stream().map(request -> request.get("tabId")).toList();
    }


    /** 판단이 어느 서비스라고 답하거나 답하지 않은({@code none}) 답이다. */
    private static String withService(String answer, String service) {
        return "{" + answer + (service.equals("none") ? "}" : ", \"service\": \"" + service + "\"}");
    }


    @ParameterizedTest(name = "팝업을 판단이 {0} 로 답함")
    @ValueSource(strings = {"none", "site", "provider"})
    @DisplayName("원래 사이트로 돌아온 뒤 다른 도메인의 본인인증 팝업이 뜨면, 진행 중인 인증이 끊기지 않게 그 팝업을 새로 열지 않고 실제 도메인을 보인다")
    void verificationPopupAfterReturnIsNotReopened(String service) {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, SITE_LOGIN);
        };
        choose(LABEL);
        assertThat(card().fields()).as("원래 사이트로 돌아와 그 사이트의 값을 묻는다").containsExactly("username", "password");
        answers.put(WRONG_CHECK, withService("\"login\": true, \"stage\": \"human\", \"method\": \"본인인증\", \"message\": \"본인인증을 마쳐 주세요\"", service));

        onFormSubmit = () -> openPopup(POPUP, page(WRONG_CHECK, List.of(), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        LoginCardState state = card();

        assertThat(reopened()).as("본인인증 팝업을 새로 열지 않는다").doesNotContain(POPUP);
        assertThat(state.tab()).isEqualTo(POPUP);
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertNoButtons(state);
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 로그인 탭이 이름표에 없는 도메인의 사람 할 일 화면으로 돌아와도, 그 탭을 새로 열지 않는다")
    void returnToUnlistedDomainIsNotReopened() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturnsTo(MOVED_CHECK);
        };
        int before = reopened().size();

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        LoginCardState state = card();

        assertThat(reopened()).as("돌아온 화면을 새로 열지 않는다").hasSize(before);
        assertThat(state.tab()).isEqualTo(LOGIN_TAB);
        assertThat(state.fields()).isEmpty();
    }


    @Test
    @DisplayName("이름표에 없는 도메인으로 돌아온 화면을 돌아온 화면의 물음에서 할 일이 남았다고 답하면, 계정 화면으로 되돌리거나 끝내지 않고 남은 할 일을 보인다")
    void returnedUnlistedScreenFollowsReturnAnswer() {
        String main = "https://www.shop-main.org/link";
        answers.put(main, "{\"login\": true, \"stage\": \"done\", \"service\": \"site\"}");
        answers.put(main + "#return",
            "{\"login\": true, \"stage\": \"human\", \"method\": \"계정 연결\", \"message\": \"계정 연결을 마쳐 주세요\", \"service\": \"site\"}");
        returnsThroughAccountTo(main);

        choose(LABEL);
        card();
        int before = reopened().size();
        LoginCardState state = card();

        assertThat(judgeInputs.getLast()).as("돌아온 화면으로 묻는다").contains(PROVIDER_RETURN);
        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.siteMessage()).contains("계정 연결을 마쳐 주세요");
        assertThat(reopened()).hasSize(before);
    }


    @ParameterizedTest(name = "값 칸을 판단이 {0} 로 답함")
    @ValueSource(strings = {"none", "site"})
    @DisplayName("새로 열지 않은 제공자 화면의 값 칸을 판단이 제공자의 것이라고 답하지 않으면, 카드가 칸을 보이지 않고 보내온 값도 넣지 않는다")
    void fieldsOnKeptProviderScreenTakeNoValues(String service) {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        answers.put(ACCOUNT_LOGIN, withService("\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 2", service));
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, ACCOUNT_LOGIN);
        card();
        LoginCardState state = card();

        assertNoButtons(state);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.provider().site()).isEqualTo("momo-id.net");

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
        assertThat(reopened()).doesNotContain(POPUP);
    }


    @ParameterizedTest(name = "돌아간 화면의 판단: {0}")
    @ValueSource(strings = {"none", "provider", "fail"})
    @DisplayName("새로 열지 않은 계정 탭이 원래 사이트의 로그인 화면으로 돌아간 순간 제공자 값을 내면, 판단이 있든 없든 원래 사이트에 넣거나 저장하지 않는다")
    void providerValuesNeverGoToSiteOnKeptTab(String judgment) {
        rejudged(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        if (judgment.equals("fail")) {
            answers.put(SITE_LOGIN, "{}");
            logins.entry(browser(OWNER), KEY).orElseThrow().shown = null;
        } else {
            answers.put(SITE_LOGIN,
                withService("\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 2", judgment));
        }
        pages.put(POPUP, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, SITE_LOGIN);

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);
        LoginCardState state = card();
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(state.fields()).as("칸을 보이지 않는다").isEmpty();
        assertThat(typed).as("원래 사이트에 제공자 값을 넣지 않는다").isEmpty();
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("이미 로그인된 제공자를 거쳐 원래 사이트의 로그인 화면으로 돌아온 뒤 판단이 제공자 화면이라고 잘못 답해도, 서버 오류 없이 원래 사이트의 칸을 보이고 그 사이트에 저장한다")
    void returnedSiteFieldsJudgedAsProviderStayOnSite() {
        String fields = "\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 2";
        answers.put(SITE_LOGIN + "#return", withService(fields, "provider"));
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, SITE_LOGIN);
        };
        int before = reopened().size();

        LoginCardState state = choose(LABEL);

        assertThat(judgeInputs.getLast()).contains(PROVIDER_RETURN);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.provider()).as("원래 사이트의 화면이라 제공자 줄이 없다").isNull();
        assertThat(reopened()).as("돌아온 화면을 새로 열지 않는다").hasSizeLessThanOrEqualTo(before + 1).doesNotContain(POPUP);

        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("example.com@www.shop.example.com");
    }


    @ParameterizedTest(name = "옮겨 간 화면을 판단이 {0} 로 답함")
    @ValueSource(strings = {"none", "site", "provider"})
    @DisplayName("원래 사이트 화면을 먼저 보인 간편 로그인 팝업이 누른 서비스가 아닌 도메인의 로그인 칸으로 옮겨 가면, 새로 열지도 값을 받지도 않고 실제 도메인을 보인다")
    void sameSitePopupMovingElsewhereTakesNoValues(String service) {
        onProviderPress = () -> openPopup(POPUP, page("https://login.shop.example.com/form", List.of("username", "password"), List.of()));
        choose(LABEL);
        judgeInputs.clear();
        answers.put(WRONG_LOGIN, withService("\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"passwordField\": 1, \"submit\": 2", service));
        pages.put(POPUP, page(WRONG_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, WRONG_LOGIN);

        card();
        LoginCardState state = card();
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertOnlyAddress(state);
        assertThat(judgeInputs).as("누른 단추를 판단에 알린다").isNotEmpty().allSatisfy(input -> assertThat(input).contains("\"pressedProvider\""));
        assertThat(reopened()).doesNotContain(POPUP);
        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("이름표에 없는 도메인으로 돌아온 화면의 동의를 판단이 제공자의 것이라고 답해도, 단추 대신 화면 열기를 보인다")
    void returnedUnlistedConsentIsNotOffered() {
        String main = "https://www.shop-main.org/link";
        answers.put(main, "{\"login\": true, \"stage\": \"done\", \"service\": \"site\"}");
        answers.put(main + "#return", pickAnswer("consent", "provider"));
        returnsThroughAccountTo(main);
        choose(LABEL);
        card();

        LoginCardState state = card();

        assertNoButtons(state);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    /** 다른 도메인에 있던 제공자 팝업에 카드로 값을 내도 넣지 않고, 그 팝업이 스스로 제공자 로그인 화면으로 돌아와 새로 열린다. */
    private LoginCardState popupReturnsToProvider(List<String> kinds) {
        int before = typed.size();
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", "bridge-user"), 41L);
        assertThat(typed).as("확인되지 않은 도메인에는 값을 넣지 않는다").hasSize(before);
        pages.put(POPUP, page(ACCOUNT_LOGIN, kinds, List.of()));
        replaceTarget(POPUP, ACCOUNT_LOGIN);
        card();
        LoginCardState back = card();
        assertThat(back.fields()).containsExactlyElementsOf(kinds);
        return back;
    }


    /** 제공자 팝업에 값을 내면 같은 탭이 그 화면으로 옮겨 간다. */
    private void popupMovesOnSubmit(Page next) {
        onFormSubmit = () -> {
            pages.put(POPUP, next);
            replaceTarget(POPUP, next.url);
        };
    }


    @Test
    @DisplayName("제공자의 저장값을 넣은 뒤 같은 탭이 다른 도메인의 틀림 화면으로 가면, 결과를 값을 넣은 제공자 줄에만 적고 그 값을 틀렸다고 하지 않는다")
    void savedValueResultStaysWithFilledSite() {
        savedAccountValues();
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        popupMovesOnSubmit(page(WRONG_REFUSED, List.of("username", "password"), List.of()));

        choose(LABEL);

        assertThat(typed).as("저장값을 제공자에 넣었다").containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        verify(saved).record(OWNER, "momo-id.net", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(anyLong(), eq("wrong-id.org"), any(), any());
        verify(saved, never()).recordValuesUsed(anyLong(), eq("wrong-id.org"));
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 같은 탭이 값을 낸 적 없는 도메인의 인증번호 화면으로 가면, 서버가 인증번호 요청을 스스로 누르지 않는다")
    void codeIsNotRequestedOnSiteWithoutSubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        popupMovesOnSubmit(page(WRONG_CODE, List.of("code"), List.of("인증번호 받기")));
        onProviderPress = () -> {
        };
        long before = providerPresses();

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        LoginCardState state = card();

        assertThat(state.step()).isEqualTo(LoginStep.CODE);
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(providerPresses() - before).isZero();
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 같은 탭이 다른 도메인의 인증번호 화면으로 가면, 카드로 받은 인증번호를 그 화면에 내고 로그인을 마친다")
    void codeIsSubmittedOnSiteReachedAfterSubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        popupMovesOnSubmit(page(WRONG_CODE, List.of("code"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        assertThat(card().step()).isEqualTo(LoginStep.CODE);
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };

        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("code", "123456"), 41L));

        assertThat(typed).as("받은 인증번호를 옮겨 간 화면에 넣었다").contains(POPUP + ":123456");
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedPasswords).containsOnly(Map.entry("momo-id.net", SECRET));
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 새 팝업으로 뜬 다른 도메인의 인증번호 화면에도 카드로 받은 인증번호를 낸다")
    void codeIsSubmittedOnNewPopupAfterSubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> openPopup("POP2", page(WRONG_CODE, List.of("code"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        assertThat(card().step()).isEqualTo(LoginStep.CODE);
        onFormSubmit = () -> {
        };

        logins.submit(browser(OWNER), KEY, "STUCK", values("code", "123456"), 41L);

        assertThat(typed).contains("POP2:123456");
    }


    @Test
    @DisplayName("이 흐름에서 아무 값도 내지 않았으면, 제공자의 인증번호 화면에 카드로 받은 인증번호를 넣지 않는다")
    void codeIsRefusedWithoutAnySubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_CODE, List.of("code"), List.of()));
        choose(LABEL);
        card();

        logins.submit(browser(OWNER), KEY, "STUCK", values("code", "123456"), 41L);

        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 다른 도메인을 거쳐 돌아와 다른 아이디만 내고 휴대폰 승인으로 마치면, 앞 계정의 비밀번호와 한 쌍으로 저장하지 않는다")
    void otherUsernameNeverPairsWithFormerPassword() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        popupMovesOnSubmit(page(WRONG_LOGIN, List.of("username"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        popupReturnsToProvider(List.of("username"));
        popupMovesOnSubmit(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        LoginCardState approval = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "other-user"), 41L));
        assertThat(approval.step()).isEqualTo(LoginStep.HUMAN);

        closePopup(POPUP);
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).contains(POPUP + ":other-user");
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("같은 제공자 화면에서 다른 아이디만 다시 내고 휴대폰 승인으로 마쳐도, 앞 계정의 비밀번호와 한 쌍으로 저장하지 않는다")
    void otherUsernameOnSameScreenNeverPairsWithFormerPassword() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        popupMovesOnSubmit(page("https://accounts.momo-id.net/approve", List.of(), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", "other-user"), 41L));

        closePopup(POPUP);
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).contains(POPUP + ":other-user");
        assertThat(savedSites).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("비밀번호가 틀려 아이디 칸으로 돌아온 화면에 같은 아이디만 다시 내고 비밀번호 없이 끝나면, 간편 로그인 계정이든 원래 사이트든 틀린 비밀번호를 저장하지 않고 전에 저장한 값을 덮지 않는다")
    void wrongPasswordIsNotKeptBySameUsername(boolean account) {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        String site = account ? "momo-id.net" : "example.com";
        stored.savedElsewhere(OWNER, site, account ? "accounts.momo-id.net" : "www.shop.example.com", USER, "right-secret");
        String tab = account ? POPUP : LOGIN_TAB;
        if (account) {
            onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
            choose(LABEL);
        } else {
            card();
        }
        onFormSubmit = () -> pages.put(tab, page(account ? ACCOUNT_LOGIN : SITE_LOGIN, List.of("username"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(card().fields()).containsExactly("username");
        String waiting = account ? "https://accounts.momo-id.net/approve" : SITE_LINK;
        onFormSubmit = () -> {
            pages.put(tab, page(waiting, List.of(), List.of()));
            replaceTarget(tab, waiting);
        };
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER), 41L)).step())
            .isEqualTo(LoginStep.HUMAN);

        if (account) {
            closePopup(POPUP);
        }
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(stored.password(site)).isEqualTo("right-secret");
        assertThat(stored.row(site).status()).isEqualTo(SavedLoginStatus.READY);
        verify(saved, never()).save(eq(OWNER), any(), any(), any(), any());
        verify(saved, never()).saveUnfinished(eq(OWNER), any(), any(), any(), any());
    }


    @Test
    @DisplayName("제공자의 저장값을 넣은 뒤 다른 도메인을 거쳐 로그인이 끝나면, 저장값이 확인됐다는 기록을 값을 넣은 제공자 줄에 한 번만 남긴다")
    void savedValuesAreConfirmedOnceOnFilledSite() {
        savedAccountValues();
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        popupMovesOnSubmit(page(WRONG_CHECK, List.of(), List.of()));
        choose(LABEL);
        assertThat(typed).as("저장값을 제공자에 넣었다").containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);

        closePopup(POPUP);
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        verify(saved, times(1)).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved, never()).recordValuesUsed(anyLong(), eq("wrong-id.org"));
        assertThat(savedSites).isEmpty();
    }


    /** 제공자 줄에 꺼낼 수 있는 저장값을 둔다. */
    private void savedAccountValues() {
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenAnswer(call -> Optional.of(new SavedLoginTarget("login." + call.getArgument(1), 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
    }


    @Test
    @DisplayName("제공자에 값을 낸 뒤 다른 도메인을 거쳐 제공자로 돌아와 새 값을 내면, 새 값만 제공자 줄에 한 번 저장한다")
    void newerValuesReplaceOlderOnesOfSameSite() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        popupMovesOnSubmit(page(WRONG_LOGIN, List.of("username"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", "old-secret"), 41L));
        LoginCardState back = popupReturnsToProvider(List.of("username", "password"));
        assertThat(back.provider().site()).isEqualTo("momo-id.net");
        // 새 값을 내면 원래 사이트의 로그인 화면으로 돌아오고, 거기에도 값을 내야 끝난다
        popupMovesOnSubmit(page(SITE_LOGIN, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };

        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "site-user", "password", "site-secret"), 41L));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
        assertThat(savedPasswords).containsOnly(Map.entry("momo-id.net", SECRET), Map.entry("example.com", "site-secret"));
    }


    @Test
    @DisplayName("첫 판단이 실패한 뒤 다시 판단이 누른 서비스와 다른 주소라고 답하면 카드가 실제 도메인을 보이고 값을 받지 않는다")
    void rejudgedWrongAddressShowsOpenedSite() {
        LoginCardState state = rejudged(page(WRONG_CHECK, List.of("username", "password"), List.of()));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.fields()).isEmpty();
        assertThat(state.siteMessage()).contains("login.wrong-id.org");
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(state.provider().confirmSite()).isTrue();
    }


    @Test
    @DisplayName("첫 판단이 실패한 뒤 다시 판단이 값 칸이라고 답하면 원래 사이트가 아니라 제공자의 값으로 묻고, 받은 값을 제공자 사이트에만 저장한다")
    void rejudgedFieldsAskForProviderValues() {
        LoginCardState state = rejudged(page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.provider().site()).isEqualTo("momo-id.net");
        assertThat(state.provider().confirmSite()).isNull();

        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("첫 판단이 실패한 뒤 다른 주소의 화면을 값 칸이라고 답해도 원래 사이트나 누른 서비스의 저장값을 넣지 않고 실제 도메인을 보인다")
    void rejudgedFieldsOnWrongAddressNeverUseSavedValues() {
        rows.put("example.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        rows.put("momo-id.net", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        // 저장값을 실제로 꺼낼 수 있게 둔다. 다시 판단하는 길이 저장값을 넣으면 아래가 실패한다
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenAnswer(call -> Optional.of(new SavedLoginTarget("login." + call.getArgument(1), 0, null)));
        when(saved.open(eq(OWNER), anyString(), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));

        LoginCardState state = rejudged(page(WRONG_LOGIN, List.of("username", "password"), List.of()));

        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(state.provider().confirmSite()).isTrue();
        assertThat(typed).as("저장값을 넣지 않았다").isEmpty();
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("사람이 원격 화면을 쥔 동안에는 제공자 화면을 새로 열지 않고, 카드는 값 칸 없이 실제 도메인과 큰 화면 열기만 보인다")
    void heldScreenIsNotReopenedAndAsksNoValues() {
        failedJudges.set(100);
        onProviderPress = () -> openPopup(POPUP, page(WRONG_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        failedJudges.set(0);
        // 앞의 실패 횟수와 무관하게 새 화면으로 다시 판단하게 한다
        pages.put(POPUP, page(WRONG_LOGIN, List.of("username", "password", "code"), List.of()));
        int reopened = service.requests(Action.REOPEN).size();

        card();
        LoginCardState state = card();

        assertThat(service.requests(Action.REOPEN)).as("사람이 넣던 값을 지우지 않는다").hasSize(reopened);
        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.fields()).isEmpty();
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");
        assertThat(state.provider().confirmSite()).isTrue();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("아이디부터 받는 사이트와 제공자는 로그인 카드 한 장에서 두 값을 받고 순서대로 넣은 뒤 인증번호만 따로 묻는다")
    void oneCardForUsernameThenPassword(boolean provider) {
        accountText = USER;
        String tab = provider ? POPUP : LOGIN_TAB;
        String url = provider ? ACCOUNT_LOGIN : SITE_LOGIN;
        LoginCardState initial;
        if (provider) {
            onProviderPress = () -> openPopup(POPUP, page(url, List.of("username"), List.of()));
            initial = choose(LABEL);
        } else {
            pages.put("STUCK", page(url, List.of("username"), List.of(LABEL)));
            initial = card();
        }
        assertThat(initial.fields()).containsExactly("username", "password");
        String codeUrl = url + "/code";
        answers.put(codeUrl, "{\"login\": true, \"stage\": \"code\", \"code\": 0, \"service\": \"" + (provider ? "provider" : "site") + "\"}");
        onFormSubmit = () -> {
            if (typed.size() == 1) {
                pages.put(tab, page(url, List.of("password"), List.of()));
            } else {
                pages.put(tab, page(codeUrl, List.of("code"), List.of()));
                replaceTarget(tab, codeUrl);
            }
        };

        LoginCardState code = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(typed).containsExactly(tab + ":" + USER, tab + ":" + SECRET);
        assertThat(code.step()).isEqualTo(LoginStep.CODE);
        assertThat(code.fields()).containsExactly("code");
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @Test
    @DisplayName("아이디를 낸 뒤 다른 제공자 사이트로 옮겨 가면 앞서 받은 비밀번호를 넣지 않는다")
    void stagedPasswordNeverFollowsDifferentProviderSite() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        onFormSubmit = () -> {
            pages.put(POPUP, page(WRONG_LOGIN, List.of("password"), List.of()));
            replaceTarget(POPUP, WRONG_LOGIN);
        };

        CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();

        assertThat(typed).containsExactly(POPUP + ":" + USER);
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().holds("momo-id.net", "password")).isFalse();
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @ParameterizedTest
    @ValueSource(strings = {"같은 계정", "다른 계정", "계정 없음"})
    @DisplayName("비밀번호 화면을 로그인하려는 계정으로 판단하지 못하면 쥔 비밀번호를 버리고 새로 묻는다")
    void stagedPasswordRequiresSignedOutAccount(String account) {
        String next = ACCOUNT_LOGIN + "/password-account-unconfirmed";
        answers.put(next, "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 0, \"submit\": 1, \"service\": \"provider\"}");
        accountText = switch (account) {
            case "같은 계정" -> USER;
            case "다른 계정" -> "other-user";
            default -> null;
        };
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        popupMovesOnSubmit(page(next, List.of("password"), List.of()));

        LoginCardState state = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("password");
        assertThat(card().fields()).containsExactly("password");
        assertThat(typed).containsExactly(POPUP + ":" + USER);
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().holds("momo-id.net", "password")).isFalse();
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("판단이 고른 로그인 계정의 글이 판단 뒤 바뀌면 자동 제출하지 않는다")
    void stagedPasswordNeverFollowsTextChangeAfterJudgment() {
        String next = ACCOUNT_LOGIN + "/password";
        answers.put(next, "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 0, \"submit\": 1, \"service\": \"provider\", \"signedOutAccount\": 0}");
        accountText = "account-123";
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        popupMovesOnSubmit(page(next, List.of("password"), List.of()));
        onJudge = screen -> {
            if (screen.url.equals(next)) {
                // 숫자를 지운 판단 지문은 같지만 실제 보이는 계정은 달라졌다
                accountText = "account-456";
            }
        };

        CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "account-123", "password", SECRET), 41L));

        assertThat(typed).containsExactly(POPUP + ":account-123");
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().holds("momo-id.net", "password")).isFalse();
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("아이디를 낸 직후 로그인됐으면 미리 받은 비밀번호를 제출하거나 저장하지 않는다")
    void stagedPasswordNeverStoredOnImmediateDone() {
        pages.put("STUCK", page(SITE_LOGIN, List.of("username"), List.of(LABEL)));
        assertThat(card().fields()).containsExactly("username", "password");
        String done = SITE_LOGIN + "/done";
        answers.put(done, "{\"login\": true, \"stage\": \"done\", \"service\": \"site\"}");
        onFormSubmit = () -> {
            pages.put(LOGIN_TAB, page(done, List.of(), List.of()));
            replaceTarget(LOGIN_TAB, done);
        };

        LoginCardState state = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER);
        assertThat(savedSites).isEmpty();
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @Test
    @DisplayName("아이디만 제출해 인증번호로 진행할 때 선택 비밀번호를 요구하거나 저장하지 않는다")
    void optionalPasswordAllowsPasswordless() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        LoginCardState first = choose(LABEL);
        assertThat(first.step()).isEqualTo(LoginStep.USERNAME);
        assertThat(first.fields()).containsExactly("username", "password");
        String next = ACCOUNT_LOGIN + "/code";
        answers.put(next, "{\"login\": true, \"stage\": \"code\", \"code\": 0, \"service\": \"provider\"}");
        popupMovesOnSubmit(page(next, List.of("code"), List.of()));

        LoginCardState state = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER), 41L));

        assertThat(state.fields()).containsExactly("code");
        assertThat(typed).containsExactly(POPUP + ":" + USER);
        assertThat(savedSites).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"다른 계정", "다른 호스트", "비밀번호 없는 인증", "결제 화면"})
    @DisplayName("비밀번호를 미리 받은 차례라도 같은 계정과 호스트의 정상 로그인 화면이 아니면 넣지 않고 지운다")
    void stagedPasswordRefusesOtherScope(String kind) {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        accountText = kind.equals("다른 계정") ? "other-user" : USER;
        String next = kind.equals("다른 호스트") ? "https://new.momo-id.net/password" : ACCOUNT_LOGIN + "/next";
        boolean code = kind.equals("비밀번호 없는 인증");
        if (code) {
            answers.put(next, "{\"login\": true, \"stage\": \"code\", \"code\": 0, \"service\": \"provider\"}");
        }
        paymentScreen = kind.equals("결제 화면");
        popupMovesOnSubmit(page(next, List.of(code ? "code" : "password"), List.of()));

        CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(typed).containsExactly(POPUP + ":" + USER);
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().holds("momo-id.net", "password")).isFalse();
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("아이디 다음에 로그인 비밀번호가 아닌 2차 비밀번호 화면이면 쥔 로그인 비밀번호를 넣지 않는다")
    void stagedPasswordNeverFillsSecondPasswordScreen() {
        String pin = ACCOUNT_LOGIN + "/pin";
        answers.put(pin, "{\"login\": true, \"stage\": \"human\", \"secondPasswordScreen\": true, \"service\": \"provider\"}");
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        onFormSubmit = () -> {
            pages.put(POPUP, page(pin, List.of("password"), List.of()));
            replaceTarget(POPUP, pin);
        };

        LoginCardState state = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(typed).containsExactly(POPUP + ":" + USER);
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().holds("momo-id.net", "password")).isFalse();
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @Test
    @DisplayName("제공자 아이디와 비밀번호를 다른 화면에서 받으면 복귀 뒤에도 둘 다 제공자 사이트에 저장한다")
    void providerCredentialsAcrossScreensAreSavedTogether() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
        LoginCardState password = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER)));
        assertThat(password.fields()).containsExactly("password");

        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("password", SECRET)));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("제공자 팝업이 원래 사이트의 로그인 화면으로 이동하면 돌아온 호스트에 사이트 자격 증명을 저장한다")
    void providerPopupReturningToSiteKeepsSiteHost() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(POPUP);
        Consumer<LoginValues> providerCapture = captured;
        onFormSubmit = () -> {
            pages.put(POPUP, page(SITE_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, SITE_LOGIN);
        };
        LoginCardState returned = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        assertThat(returned.tab()).isEqualTo(POPUP);
        assertThat(returned.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(POPUP);
        verify(watcher, times(2)).watch(eq(browser(OWNER)), any(), any());
        captured.accept(onLoginPage(values("username", "site-user", "password", "site-secret")));
        providerCapture.accept(onLoginPage(values("username", "late-provider-user", "password", "late-provider-secret")));

        pages.put(POPUP, page(SITE_HOME, List.of(), List.of()));
        replaceTarget(POPUP, SITE_HOME);
        LoginCardState done = logins.done(browser(OWNER), KEY);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
        assertThat(savedUsernames).containsExactly("momo-id.net:fos-test-user", "example.com:site-user");
    }


    @Test
    @DisplayName("계정 팝업이 닫혀도 원래 사이트에 간편 로그인 단추만 남으면 완료하지 않고 원래 사이트 카드로 이어 간다")
    void accountReturnWithoutSiteLogin() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of(), List.of(LABEL)));
        };
        LoginCardState pending = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(pending.step()).isNotEqualTo(LoginStep.DONE);
        assertThat(pending.tab()).isEqualTo(LOGIN_TAB);
        assertThat(pending.provider()).isNull();
        assertThat(judgeInputs).anyMatch(input -> input.contains("\"providerReturned\":true"));
        assertThat(pending.screen()).isEqualTo(LoginCardState.SECONDARY);
        assertThat(savedSites).isEmpty();
        verify(saved, never()).rememberProvider(eq(OWNER), eq("example.com"), anyString(), any());
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).contains(LOGIN_TAB);
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class));
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
    }


    @Test
    @DisplayName("원래 사이트에 입력할 칸이 남으면 그 사이트의 칸으로 이어 가고 계정과 사이트의 저장값을 섞지 않는다")
    void accountReturnNeedsSiteCredentials() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        };
        LoginCardState pending = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(pending.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(pending.tab()).isEqualTo(LOGIN_TAB);
        assertThat(pending.provider()).isNull();
        assertThat(pending.fields()).containsExactly("username", "password");
        assertThat(savedSites).isEmpty();
        verify(saved, never()).rememberProvider(eq(OWNER), eq("example.com"), anyString(), any());

        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "site-user", "password", "site-secret")));
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET, LOGIN_TAB + ":site-user", LOGIN_TAB + ":site-secret");
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("간편 로그인을 고른 뒤 원래 사이트의 아이디와 비밀번호로 마치면, 그 사이트 줄에는 확인된 값과 사이트 자체 아이디 방식이 남고 간편 로그인 방식을 기록하지 않는다")
    void siteCredentialsAfterProviderRecordSiteMethod() {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        };
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        onFormSubmit = this::loginTabReturns;
        Instant before = Instant.now();

        assertThat(CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "site-user", "password", "site-secret"))).step()).isEqualTo(LoginStep.DONE);

        assertThat(stored.password("example.com")).isEqualTo("site-secret");
        assertThat(stored.row("example.com").status()).isEqualTo(SavedLoginStatus.READY);
        assertThat(stored.row("example.com").savedAt()).isAfterOrEqualTo(before);
        assertThat(stored.method("example.com")).isEqualTo(LoginMethod.Kind.SITE);
        assertThat(stored.password("momo-id.net")).isEqualTo(SECRET);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("거부된 사이트 값을 쥔 채 간편 로그인으로 끝나면, 사람이 골랐든 웹이 기억한 방식을 저절로 눌렀든 값은 확인 안 됨으로 남고 방식은 간편 로그인이다")
    void unfinishedValuesKeepProviderMethod(boolean pressedByWeb) {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        LoginMethod.Option momo = new LoginMethod.Option("모모", LABEL, "momo-id.net");
        stored.real.rememberProvider(OWNER, "example.com", "www.shop.example.com",
            LoginMethod.provider(momo.label(), momo.name(), momo.site(), List.of(momo)).confirmedByUser());
        popupReturnedToSite();
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        if (pressedByWeb) {
            ProviderStage chosen = entry.provider;
            entry.provider = new ProviderStage(momo, chosen.options, chosen.pressOrigin, false);
            entry.provider.account = chosen.account;
            entry.provider.accountSite = chosen.accountSite;
            entry.provider.returned = chosen.returned;
            entry.provider.current = chosen.current;
        }
        entry.keepUnfinished(JudgeDoubles.sent("example.com", "www.shop.example.com", USER, SECRET, Instant.now()));

        closePopup(POPUP);
        loginTabReturns();
        assertThat(card().step()).isEqualTo(LoginStep.DONE);

        assertThat(stored.password("example.com")).isEqualTo(SECRET);
        assertThat(stored.row("example.com").status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
        assertThat(stored.method("example.com")).isEqualTo(LoginMethod.Kind.PROVIDER);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("원래 사이트에 낸 값이 거부된 뒤 「다시 해 보기」 로 연 화면에 칸이 없어 간편 로그인을 고르고 계정 화면이 휴대폰 승인이든 새로 연 값 칸이든 계정 값을 치지 않고 끝나면, 앞서 낸 값은 확인된 값이 되지 않고 방식은 간편 로그인으로 남는다")
    void earlierSiteValuesDoNotFinishProviderLogin(boolean fields) {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        onFormSubmit = () -> {
            pages.put(LOGIN_TAB, page(SITE_REJECTED, List.of(), List.of(LABEL)));
            replaceTarget(LOGIN_TAB, SITE_REJECTED);
        };
        card();
        LoginCardState sent = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(sent.step()).isEqualTo(LoginStep.REJECTED);
        CardFollows.unfold(logins, OWNER, KEY, approvals.retry(browser(OWNER), KEY, "STUCK"));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, fields ? List.of("username", "password") : List.of(), List.of()));
        assertThat(choose(LABEL).step()).isEqualTo(fields ? LoginStep.CREDENTIALS : LoginStep.HUMAN);

        closePopup(POPUP);
        loginTabReturns();
        assertThat(card().step()).isEqualTo(LoginStep.DONE);

        verify(saved, never()).save(any(), any(), any(), any(), eq(SavedLoginStatus.READY));
        assertThat(stored.method("example.com")).isEqualTo(LoginMethod.Kind.PROVIDER);
        assertThat(stored.password("example.com")).isEqualTo(SECRET);
        assertThat(stored.row("example.com").status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("사이트에서 비밀번호만 남으면 제공자 아이디를 원래 사이트 값에 섞지 않는다")
    void sitePasswordOnlyDoesNotReuseProviderUsername() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("password"), List.of()));
        };
        LoginCardState pending = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        assertThat(pending.fields()).containsExactly("password");

        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("password", "site-secret")));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
        verify(saved, never()).save(eq(OWNER), eq("example.com"), anyString(), any(), any());
    }


    @Test
    @DisplayName("제공자에서 돌아온 뒤 원래 사이트 자격 증명을 원격 화면에서 제출하면 두 사이트에 각자 저장한다")
    void remoteSiteCredentialsAfterProviderReturn() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        };
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(LOGIN_TAB);

        captured.accept(onLoginPage(values("username", "site-user", "password", "site-secret")));
        loginTabReturns();

        LoginCardState done = logins.done(browser(OWNER), KEY);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("원격 화면에서 사이트 값을 낸 뒤 '로그인을 마쳤어요' 를 눌러도 원래 사이트에 저장한다")
    void cardFinishKeepsRemoteSiteCredentials() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        };
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        logins.screen(browser(OWNER), KEY, "STUCK");
        captured.accept(onLoginPage(values("username", "site-user", "password", "site-secret")));
        loginTabReturns();
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class));

        finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false);

        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("원격 화면의 사이트 값이 사이트의 다른 호스트로 옮겨 간 뒤 거둬져도 원래 사이트에 저장한다")
    void remoteSiteCredentialsSurviveHostMove() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
        };
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        logins.screen(browser(OWNER), KEY, "STUCK");
        captured.accept(onLoginPage(values("username", "site-user", "password", "site-secret")));

        // 사이트가 같은 서비스의 다른 호스트로 옮겨 가면 카드 읽기가 감지를 다시 걸며 받아 둔 값을 거둔다
        String otp = "https://otp.shop.example.com/verify";
        pages.put(LOGIN_TAB, page(otp, List.of("code"), List.of()));
        replaceTarget(LOGIN_TAB, otp);
        logins.view(browser(OWNER), KEY, "STUCK", 1L);
        loginTabReturns();
        LoginCardState done = logins.done(browser(OWNER), KEY);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("제공자 저장값만 있으면 카드에 사이트 칸과 제공자 선택지를 보이고, 사용자가 고른 뒤 저장값을 써서 사이트의 방식으로 기억한다")
    void savedAccountValuesFillOnlyTheirHost() {
        when(saved.available()).thenReturn(true);
        rows.put("momo-id.net", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> {
            closePopup(POPUP);
            loginTabReturns();
        };

        Relogin automatic = relogin.attemptAtLoginUrl(browser(OWNER), "STUCK", 41L);
        assertThat(automatic.outcome()).isEqualTo(ReloginOutcome.PROVIDER_CHOICE);
        assertThat(automatic.tries()).isEmpty();
        assertThat(providerPresses()).isZero();
        LoginCardState offered = card();
        assertThat(offered.fields()).containsExactly("username", "password");
        assertThat(offered.providers()).extracting(LoginCardState.Choice::label).contains(LABEL);

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        verify(saved).markAttempt(OWNER, "momo-id.net");
        verify(saved).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), eq("www.shop.example.com"),
            argThat(method -> method.userSelected() && "momo-id.net".equals(method.providerSite())));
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
    @DisplayName("최상위 요청이 제공자 주소로 갔다가 문서를 열지 않고 사이트로 돌아와도 값을 넣지 않고 끝난다")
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
    @DisplayName("끼워진 화면의 다른 도메인 문서 요청이 있고 빈 팝업이 1초 넘게 살다 닫히면, 빈 팝업은 넘어가는 중으로 기다린 뒤 판단할 탭을 다시 골라 사이트 화면의 판단으로 끝낸다")
    void framedRequestAndSlowPopupAreNotAccountSteps() throws InterruptedException {
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofMillis(2500), Duration.ofMillis(2500));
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

        // 판정 식은 끝을 정하지 않는다. 빈 팝업이 닫힌 뒤 로그인 탭의 사이트 화면을 판단이 로그인을 마쳤다고 본다
        assertThat(state.step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("카드로 낸 제공자 로그인이 바로 원래 사이트로 돌아와도 이 흐름에서 제출했다는 기록이 남는다")
    void immediateReturnKeepsSubmission() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of(), List.of(LABEL)));
        };

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        Map<?, ?> entries = (Map<?, ?>)ReflectionTestUtils.getField(logins, "entries");
        assertThat(((LoginEntry)entries.get(KEY)).submittedInFlow()).isTrue();
    }


    @Test
    @DisplayName("이미 판단한 카드에 비서의 로그인 요청 맥락이 붙으면 같은 화면도 그 맥락으로 다시 판단한다")
    void requestedContextJudgesSameScreenAgain() {
        card();
        int before = judgeInputs.size();

        logins.loginRequested(KEY, browser(OWNER));
        card();

        assertThat(judgeInputs).hasSizeGreaterThan(before);
        assertThat(judgeInputs.getLast()).contains("\"loginRequested\":true");
    }


    @Test
    @DisplayName("거부된 뒤 「다시 해 보기」 로 다시 낸 값이 인증번호 화면에 이르면 인증번호 요청 단추는 한 번만 눌린다")
    void requestsCodeOnceAfterRetry() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_REJECTED);
        };
        LoginCardState rejected = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(rejected.step()).isEqualTo(LoginStep.REJECTED);
        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, approvals.retry(browser(OWNER), KEY, "STUCK"));
        card();
        onFormSubmit = () -> {
            pages.put("POP2", page(ACCOUNT_CODE, List.of("code"), List.of("인증번호 받기")));
            replaceTarget("POP2", ACCOUNT_CODE);
        };
        // 인증번호 요청을 누르면 화면이 같은 모양의 새 문서로 다시 열린다
        onProviderPress = () -> pages.put("POP2", page(ACCOUNT_CODE, List.of("code"), List.of("인증번호 받기")));
        int before = providerClicks.get();

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();
        card();

        assertThat(providerClicks.get() - before).isEqualTo(1);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("계정 사이트가 거부한 값은 「다시 해 보기」 가 옛 저장값 대신 새 계정 창에 다시 넣고, 끝나면 확인된 값으로, 답을 받기 전에 닫히면 확인 안 됨으로 계정 사이트 줄에 한 번 저장한다")
    void retryRefillsRejectedAccountValues(boolean finishes) {
        when(saved.savesFor(eq(OWNER), anyString())).thenReturn(true);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_REJECTED);
        };
        assertThat(CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L)).step()).isEqualTo(LoginStep.REJECTED);
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = finishes ? () -> {
            closePopup("POP2");
            loginTabReturns();
        } : () -> {
            pages.put("POP2", page(ACCOUNT_CODE, List.of("code"), List.of()));
            replaceTarget("POP2", ACCOUNT_CODE);
        };

        LoginCardState card = CardFollows.unfold(logins, OWNER, KEY, approvals.retry(browser(OWNER), KEY, "STUCK"));

        assertThat(typed).contains("POP2:" + USER, "POP2:" + SECRET);
        verify(saved, never()).open(anyLong(), anyString(), any());
        assertThat(card.step() == LoginStep.DONE).isEqualTo(finishes);
        logins.end(KEY, false);
        assertThat(savedPasswords).containsOnly(Map.entry("momo-id.net", SECRET));
        verify(saved).save(eq(OWNER), eq("momo-id.net"), eq("accounts.momo-id.net"), any(),
            eq(finishes ? SavedLoginStatus.READY : SavedLoginStatus.UNVERIFIED));
        assertThat(savedSites).hasSize(1);
    }


    @Test
    @DisplayName("계정 팝업을 닫은 뒤 원래 사이트가 응답하지 않으면 카드가 닫힌 팝업이 아니라 로그인 탭을 보고, 사이트가 살아난 뒤 다시 누르면 간편 로그인 단추부터 다시 해 쥔 값을 넣는다")
    void unansweredProviderRetryReturnsToLoginTab() {
        when(saved.savesFor(eq(OWNER), anyString())).thenReturn(true);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_REJECTED);
        };
        assertThat(CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L)).step()).isEqualTo(LoginStep.REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        reopenFails = true;

        LoginCardState card = approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(cdp.closed).contains(POPUP);
        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);
        assertThat(card.tab()).isEqualTo(LOGIN_TAB);
        assertThat(entry.working().tab()).isEqualTo(LOGIN_TAB);
        assertThat(entry.judgedTab().tab()).isEqualTo(LOGIN_TAB);
        assertThat(entry.workingSite()).isEqualTo("example.com");

        reopenFails = false;
        entry.retriedAt = null;
        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> {
            pages.put("POP2", page(ACCOUNT_CODE, List.of("code"), List.of()));
            replaceTarget("POP2", ACCOUNT_CODE);
        };
        CardFollows.unfold(logins, OWNER, KEY, approvals.retry(browser(OWNER), KEY, "STUCK"));

        assertThat(typed).contains("POP2:" + USER, "POP2:" + SECRET);
        assertThat(card().hint()).isNull();
    }


    @Test
    @DisplayName("응답이 없던 간편 로그인 카드를 사이트가 살아난 뒤 다시 눌렀는데 같은 글의 단추가 없으면, 응답 없음 안내를 지우고 다음 읽기에도 선택지를 보인다")
    void unansweredHintClearsWhenButtonIsGone() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_REJECTED);
        };
        CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        reopenFails = true;
        assertThat(approvals.retry(browser(OWNER), KEY, "STUCK").hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);

        reopenFails = false;
        logins.entry(browser(OWNER), KEY).orElseThrow().retriedAt = null;
        pages.put("STUCK", page(SITE_LOGIN, List.of("username", "password"), List.of("Continue with Zeta")));
        approvals.retry(browser(OWNER), KEY, "STUCK");

        LoginCardState read = card();
        assertThat(read.hint()).isNull();
        assertThat(read.step()).isNotEqualTo(LoginStep.REJECTED);
        assertThat(read.providers()).extracting(LoginCardState.Choice::label).contains("Continue with Zeta");
    }


    @Test
    @DisplayName("팝업 없이 로그인 탭에서 이어진 계정 화면은 원래 사이트가 응답하지 않아도 그대로 남아 있어 계정 단계를 지우지 않는다")
    void unansweredSameTabKeepsAccountStep() {
        onProviderPress = () -> {
            pages.put(LOGIN_TAB, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, ACCOUNT_LOGIN);
        };
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(LOGIN_TAB, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, ACCOUNT_REJECTED);
        };
        assertThat(CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L)).step()).isEqualTo(LoginStep.REJECTED);
        reopenFails = true;

        LoginCardState card = approvals.retry(browser(OWNER), KEY, "STUCK");

        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        assertThat(card.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);
        assertThat(entry.working().tab()).isEqualTo(LOGIN_TAB);
        assertThat(entry.workingSite()).isEqualTo("momo-id.net");
    }


    @Test
    @DisplayName("응답이 없던 간편 로그인 카드를 다시 눌렀는데 그사이 열린 팝업을 닫지 못하면, 앞 요청의 응답 없음 안내를 되풀이하지 않고 팝업을 계속 지킨다")
    void unansweredHintDoesNotRepeatWhenPopupStaysOpen() {
        onProviderPress = () -> {
            pages.put(LOGIN_TAB, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, ACCOUNT_LOGIN);
        };
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(LOGIN_TAB, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, ACCOUNT_REJECTED);
        };
        CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        reopenFails = true;
        assertThat(approvals.retry(browser(OWNER), KEY, "STUCK").hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);

        openPopup(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
        cdp.unclosable.add(POPUP);
        logins.entry(browser(OWNER), KEY).orElseThrow().retriedAt = null;
        LoginCardState card = approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(card.hint()).isNotEqualTo(LoginCardMarks.NO_RESPONSE);
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).contains(POPUP);
    }


    /** 계정 팝업의 다음 제출부터 인증번호 화면이 되고, 요청을 누르면 화면이 같은 모양의 새 문서로 다시 열린다. 그 뒤로 눌린 횟수를 센다. */
    private long requestsAfterNextSubmit(LoginValues next) {
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_CODE, List.of("code"), List.of("인증번호 받기")));
            replaceTarget(POPUP, ACCOUNT_CODE);
        };
        onProviderPress = () -> pages.put(POPUP, page(ACCOUNT_CODE, List.of("code"), List.of("인증번호 받기")));
        long before = providerPresses();
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", next, 41L));
        card();
        card();
        return providerPresses() - before;
    }


    @Test
    @DisplayName("같은 계정 창에서 아이디를 내고 비밀번호를 낸 뒤 인증번호 화면이면 인증번호 요청 단추는 한 번만 눌린다")
    void requestsCodeOnceAfterUsernameThenPassword() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_LOGIN);
        };
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER), 41L));
        card();

        assertThat(requestsAfterNextSubmit(values("password", SECRET))).isEqualTo(1);
    }


    @Test
    @DisplayName("간편 로그인 계정에 아이디를 낸 직후의 판단이 2차 비밀번호 화면이라고 하면, 원격 화면에서 낸 PIN 을 저장 후보로 받지 않는다")
    void secondPasswordJudgedWhileFollowingIsRemembered() {
        String pin = ACCOUNT_LOGIN + "/pin";
        answers.put(pin, "{\"login\": true, \"stage\": \"human\", \"secondPasswordScreen\": true, \"service\": \"provider\"}");
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(pin, List.of("password"), List.of()));
            replaceTarget(POPUP, pin);
        };
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER), 41L);
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();

        entry.capture(values("password", "482913"), judgeClock.instant(), entry.workingSite(), entry.working().loginHost());

        assertThat(entry.captured.get()).isNull();
        assertThat(entry.onlySecondPassword).as("PIN 이 저장 후보 검사까지 왔다").isTrue();
    }


    @Test
    @DisplayName("값이 틀려 다시 낸 뒤 인증번호 화면이면 인증번호 요청 단추는 한 번만 눌린다")
    void requestsCodeOnceAfterResubmit() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        card();

        assertThat(requestsAfterNextSubmit(values("username", USER, "password", SECRET))).isEqualTo(1);
    }


    @Test
    @DisplayName("계정 팝업에 처음 값을 낸 뒤 따라가며 하는 판단에는 값을 냈다고 알린다")
    void judgmentAfterAccountSubmitSaysSubmitted() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(ACCOUNT_REJECTED, List.of("username", "password"), List.of()));
            replaceTarget(POPUP, ACCOUNT_REJECTED);
        };
        int before = judgeInputs.size();

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(judgeInputs.subList(before, judgeInputs.size())).isNotEmpty()
            .allMatch(input -> input.contains("\"submitted\":true"));
    }


    @Test
    @DisplayName("값을 낸 뒤 새 계정 창이 열리면 그 창을 연 뒤의 판단에는 값을 내지 않았다고 알린다")
    void newAccountWindowIsJudgedAsNotSubmitted() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(judgeInputs.getLast()).contains("\"submitted\":false");
    }


    @Test
    @DisplayName("값을 낸 뒤 사이트 주소의 새 창이 일반 로그인 창이 되면 그 뒤의 판단에는 값을 내지 않았다고 알린다")
    void newSiteWindowIsJudgedAsNotSubmitted() {
        onProviderPress = () -> {
            pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, SITE_LOGIN);
        };
        choose(LABEL);
        onFormSubmit = () -> openPopup(POPUP, page(SITE_NEXT, List.of(), List.of("계속")));
        onProviderPress = () -> {
            pages.put(POPUP, page(SITE_LINK, List.of(), List.of()));
            replaceTarget(POPUP, SITE_LINK);
        };

        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));

        assertThat(judgeInputs.getLast()).contains("\"submitted\":false");
    }


    /** 계정 팝업에 값을 넣자 그 팝업이 원래 사이트의 계정 연결 화면으로 돌아온 진행이다. */
    private void popupReturnedToSite() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            pages.put(POPUP, page(SITE_LINK, List.of(), List.of()));
            replaceTarget(POPUP, SITE_LINK);
        };
        LoginCardState returned = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(returned.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(returned.tab()).as("돌아온 팝업의 화면이다").isEqualTo(POPUP);
        assertThat(judgeInputs.getLast()).contains(PROVIDER_RETURN);
    }


    @Test
    @DisplayName("돌아온 팝업이 닫힐 때 계정 사이트의 다른 팝업이 떠 있으면, 원래 사이트로 돌아온 화면으로 단정하지 않고 그 팝업을 계정 단계의 물음으로 판단한다")
    void returnedPopupClosesWhileAnotherPopupIsOpen() {
        popupReturnedToSite();
        openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        closePopup(POPUP);
        LoginCardState found = card();
        assertThat(found.tab()).isEqualTo("POP2");
        assertThat(found.step()).as("그 팝업을 계정 로그인 탭으로 두기 전이라 칸을 보이지 않는다").isEqualTo(LoginStep.JUDGING);
        assertThat(found.fields()).isEmpty();

        LoginCardState state = card();
        assertThat(state.tab()).isEqualTo("POP2");
        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(judgeInputs.getLast()).as("돌아온 화면의 물음이 아니다").doesNotContain(PROVIDER_RETURN);

        typed.clear();
        onFormSubmit = () -> {
            closePopup("POP2");
            loginTabReturns();
        };
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);
        assertThat(typed).as("닫힌 팝업이 아니라 떠 있는 팝업에 넣는다").containsExactly("POP2:" + USER, "POP2:" + SECRET);
    }


    @Test
    @DisplayName("돌아온 제공자 팝업이 닫히고 다른 도메인의 팝업이 남아도, 앞 제공자의 값은 앞 제공자 줄에만 저장하고 새 도메인 줄에는 저장하지 않는다")
    void valuesOfFirstProviderNeverMoveToOtherPopupSite() {
        popupReturnedToSite();
        openPopup("POP2", page(WRONG_LOGIN, List.of("username", "password"), List.of()));
        closePopup(POPUP);
        card();
        LoginCardState state = card();
        assertThat(state.tab()).isEqualTo("POP2");
        assertThat(state.provider().site()).isEqualTo("wrong-id.org");

        closePopup("POP2");
        loginTabReturns();
        card();

        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
        assertThat(savedUsernames).containsExactly("momo-id.net:" + USER);
    }


    @Test
    @DisplayName("로그인 창의 탭 목록을 읽지 못하면 돌아온 팝업이 닫혔는지 모르므로 보던 탭을 그대로 둔다")
    void unreadableTabsKeepReturnedPopup() {
        popupReturnedToSite();
        noTabs = true;

        assertThat(card().tab()).isEqualTo(POPUP);
    }


    @Test
    @DisplayName("팝업이 원래 사이트로 돌아와 남은 단계를 보인 뒤 스스로 닫히면, 살아 있는 로그인 탭으로 옮겨 카드와 화면 열기를 보이고 그 탭의 판단으로 끝낸다")
    void returnedPopupClosesByItself() {
        popupReturnedToSite();

        closePopup(POPUP);
        loginTabReturnsTo(SITE_LINK);
        LoginCardState remaining = card();
        assertThat(remaining.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(remaining.tab()).as("닫힌 팝업 대신 로그인 탭의 화면을 연다").isEqualTo(LOGIN_TAB);
        assertThat(judgeInputs.getLast()).as("계정 단계를 마치고 돌아온 화면으로 묻는다").contains(PROVIDER_RETURN);

        loginTabReturns();
        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), anyString(), any());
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


    /** 새 로그인 탭의 판단이 끝나기 전의 누르지 못한 카드다. 안내와 큰 "화면 열기" 만 있고 칸과 선택지가 없다. */
    private static void assertOnlyNotice(LoginCardState state, String name) {
        assertThat(state.unpressed()).isEqualTo(name);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).isEmpty();
        assertThat(state.method()).isNull();
    }


    @Test
    @DisplayName("사람이 고른 간편 로그인 단추를 누르지 못하면 지금 로그인 탭을 읽는 동안 그 방식의 이름과 큰 「화면 열기」 만 보이고, 다 읽으면 안내와 함께 칸과 선택지를 다시 보인다")
    void refusedPressTellsWhichMethod() {
        refusePress = true;

        LoginCardState refused = choose(LABEL);

        assertThat(service.requests(Action.PRESS)).hasSize(1);
        assertThat(refused.step()).isEqualTo(LoginStep.JUDGING);
        assertOnlyNotice(refused, "momo-id.net");
        assertThat(refused.notice()).as("모르는 notice 를 거절하는 앞 버전의 웹도 카드를 그린다").isNull();
        LoginCardState later = card();
        assertThat(later.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(later.unpressed()).isEqualTo("momo-id.net");
        assertThat(later.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(later.fields()).containsExactly("username", "password");
        assertThat(later.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
    }


    @Test
    @DisplayName("단추를 누르지 못한 뒤 새 로그인 탭이 넘어가는 중이면 앞 카드의 칸과 선택지를 보이지 않고, 앞 선택지의 번호를 눌러도 누르지 못했다고 하지 않으며, 다 읽은 뒤 고른 다른 선택지는 실제로 누른다")
    void refusedPressShowsChoicesOnlyFromLoginTab() throws Exception {
        String zeta = idOf(card(), "Continue with Zeta");
        refusePress = true;
        afterRefuse = page(SITE_LOADING, List.of(), List.of());

        assertOnlyNotice(choose(LABEL), "momo-id.net");
        assertOnlyNotice(logins.view(browser(OWNER), KEY, "STUCK", 41L), "momo-id.net");
        assertOnlyNotice(card(), "momo-id.net");
        assertOnlyNotice(viewWhileLocked(LoginStep.UNKNOWN), "momo-id.net");

        LoginCardState early = providers.method(browser(OWNER), KEY, "STUCK", zeta);
        assertThat(service.requests(Action.PRESS)).as("지금 판단에 없는 선택지는 누르지 않는다").hasSize(1);
        assertThat(early.unpressed()).as("누르지 않았으면 누르지 못했다고 하지 않는다").isNull();

        refusePress = false;
        pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of(LABEL, "Continue with Zeta")));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState moved = choose("Continue with Zeta");

        assertThat(service.requests(Action.PRESS)).as("둘째 선택은 실제 누르기로 이어진다").hasSize(2);
        assertThat(moved.provider()).isNotNull();
        assertThat(moved.unpressed()).isNull();
    }


    @Test
    @DisplayName("단추를 누르지 못한 뒤 새 로그인 탭의 판단이 끝까지 실패하면 칸 없이 안내와 큰 「화면 열기」 가 남아 사람이 이어 갈 수 있다")
    void refusedPressKeepsScreenButtonWhenJudgingFails() {
        refusePress = true;
        afterRefuse = page(SITE_BROKEN, List.of("username"), List.of());
        choose(LABEL);

        LoginCardState last = null;
        for (int i = 0; i < 6; i++) {
            last = card();
            assertOnlyNotice(last, "momo-id.net");
        }

        assertThat(last.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(LOGIN_TAB);
    }


    @Test
    @DisplayName("새 로그인 탭이 다른 도메인으로 옮겨 간 뒤 단추를 누르지 못하면 앞 사이트의 칸을 보이지 않고, 다 읽은 뒤에는 옮겨 간 사이트의 칸을 보인다")
    void refusedPressOnMovedSiteHidesFormerFields() {
        refusePress = true;
        movedLogin = "https://sso.other-login.com/login";
        assertThat(card().site()).isEqualTo("example.com");

        LoginCardState refused = choose(LABEL);

        assertThat(refused.site()).isEqualTo("other-login.com");
        assertOnlyNotice(refused, "momo-id.net");
        LoginCardState later = card();
        assertThat(later.site()).isEqualTo("other-login.com");
        assertThat(later.fields()).containsExactly("username", "password");
    }


    @Test
    @DisplayName("고른 간편 로그인을 누를 로그인 탭을 열지 못해도 그 방식의 안내와 큰 「화면 열기」 가 보이고, 카드를 다시 읽어도 남으며, 다시 골라 탭이 열리면 실제로 누르고 안내가 사라진다")
    void unopenedTabTellsWhichMethod() throws Exception {
        String chosen = idOf(card(), LABEL);
        openFails = true;

        LoginCardState refused = providers.method(browser(OWNER), KEY, "STUCK", chosen);

        assertThat(service.requests(Action.PRESS)).isEmpty();
        assertThat(refused.step()).isEqualTo(LoginStep.UNKNOWN);
        assertOnlyNotice(refused, "momo-id.net");
        assertThat(viewWhileLocked(LoginStep.UNKNOWN).unpressed()).as("다른 요청이 처리 중인 사이의 읽기").isEqualTo("momo-id.net");
        for (int i = 0; i < 2; i++) {
            LoginCardState later = card();
            assertThat(later.unpressed()).isEqualTo("momo-id.net");
            assertThat(later.screen()).isEqualTo(LoginCardState.PRIMARY);
        }

        openFails = false;
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState moved = choose(LABEL);

        assertThat(service.requests(Action.PRESS)).hasSize(1);
        assertThat(moved.provider()).isNotNull();
        assertThat(moved.unpressed()).isNull();
    }


    @Test
    @DisplayName("로그인 탭을 열지 못해 안내가 남은 카드에서 아이디와 비밀번호를 내면, 탭을 또 열지 못해도 누르지 못했다는 안내가 다시 나오지 않는다")
    void submitForgetsNoticeEvenWhenTabStaysUnopened() {
        String chosen = idOf(card(), LABEL);
        openFails = true;
        assertThat(providers.method(browser(OWNER), KEY, "STUCK", chosen).unpressed()).isEqualTo("momo-id.net");
        assertThat(card().unpressed()).isEqualTo("momo-id.net");

        LoginCardState submitted = logins.submit(browser(OWNER), KEY, "STUCK", values("username", "fos-test-user", "password", "fos-test-secret"));

        assertThat(submitted.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(submitted.unpressed()).isNull();
        assertThat(card().unpressed()).as("카드를 다시 읽어도").isNull();
    }


    @Test
    @DisplayName("기억한 방식을 웹이 저절로 골랐는데 로그인 탭을 열지 못하면 누르지 못했다는 안내가 없다")
    void unopenedTabForRememberedMethodHasNoNotice() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));
        String remembered = card().method().id();
        openFails = true;

        assertThat(providers.method(browser(OWNER), KEY, "STUCK", remembered).unpressed()).isNull();
        assertThat(card().unpressed()).isNull();
    }


    @Test
    @DisplayName("화면을 다시 판단해 번호가 바뀐 직후 앞 번호로 누르면 누르지 않고, 누르지 못했다는 안내도 없다")
    void formerChoiceIdHasNoNotice() {
        refusePress = true;
        choose(LABEL);
        assertThat(card().unpressed()).isEqualTo("momo-id.net");

        LoginCardState state = providers.method(browser(OWNER), KEY, "STUCK", "deadbeef");

        assertThat(service.requests(Action.PRESS)).hasSize(1);
        assertThat(state.unpressed()).isNull();
    }


    @Test
    @DisplayName("안내가 붙은 카드에서 원격 화면을 연 직후 다른 요청이 처리 중이어도 카드 읽기가 앞 안내를 돌려주지 않는다")
    void openedScreenForgetsNoticeWhileLocked() throws Exception {
        refusePress = true;
        choose(LABEL);
        assertThat(card().unpressed()).isEqualTo("momo-id.net");

        logins.screen(browser(OWNER), KEY, "STUCK");

        assertThat(viewWhileLocked(LoginStep.CREDENTIALS).unpressed()).isNull();
    }


    /** 다른 요청이 진행 기록의 잠금을 쥐고 단계를 {@code step} 으로 둔 사이의 카드 읽기다. */
    private LoginCardState viewWhileLocked(LoginStep step) throws Exception {
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        entry.lock.lock();
        try {
            entry.step = step;
            return CompletableFuture.supplyAsync(() -> logins.view(browser(OWNER), KEY, "STUCK", 41L)).get(5, TimeUnit.SECONDS);
        } finally {
            entry.lock.unlock();
        }
    }


    @Test
    @DisplayName("누르지 못했다는 안내는 다른 방식을 눌러 넘어가거나, 값을 내거나, 화면을 열면 사라진다")
    void refusedPressNoticeClears() {
        refusePress = true;
        assertThat(choose(LABEL).unpressed()).isEqualTo("momo-id.net");
        assertThat(choose("Continue with Zeta").unpressed()).as("다른 방식도 누르지 못하면 그 이름으로 바뀐다").isEqualTo("zeta-id.net");

        logins.screen(browser(OWNER), KEY, "STUCK");
        assertThat(card().unpressed()).as("화면을 연 뒤").isNull();

        assertThat(choose(LABEL).unpressed()).isEqualTo("momo-id.net");
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", "fos-test-user", "password", "fos-test-secret"));
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().unpressed).as("값을 낸 뒤").isNull();
    }


    @Test
    @DisplayName("누르지 못한 뒤 다른 방식을 눌러 계정 로그인으로 넘어가면 안내가 사라진다")
    void otherMethodClearsRefusedNotice() {
        refusePress = true;
        assertThat(choose("Continue with Zeta").unpressed()).isEqualTo("zeta-id.net");

        refusePress = false;
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState moved = choose(LABEL);

        assertThat(moved.provider()).isNotNull();
        assertThat(moved.unpressed()).isNull();
    }


    @Test
    @DisplayName("기억한 방식을 웹이 저절로 골랐다가 누르지 못하면 안내 없이 선택지만 다시 보이고, 그 뒤 사람이 고른 단추를 누르지 못하면 안내한다")
    void rememberedMethodRefusedHasNoNotice() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));
        refusePress = true;
        LoginCardState remembered = card();

        LoginCardState refused = providers.method(browser(OWNER), KEY, "STUCK", remembered.method().id());

        assertThat(service.requests(Action.PRESS)).hasSize(1);
        assertThat(refused.unpressed()).isNull();
        assertThat(card().unpressed()).isNull();
        assertThat(choose(LABEL).unpressed()).isEqualTo("momo-id.net");
    }


    @Test
    @DisplayName("끊긴 로그인을 서버가 기억한 방식으로 다시 하다 단추를 누르지 못하면 넘겨받은 카드에 누르지 못했다는 안내가 없다")
    void reloginRefusedHasNoNotice() {
        remembered(LABEL);
        refusePress = true;

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 44L);

        assertThat(result.done()).isFalse();
        assertThat(service.requests(Action.PRESS)).isNotEmpty();
        logins.adopt(KEY, browser(OWNER), result);
        assertThat(card().unpressed()).isNull();
    }


    @Test
    @DisplayName("비서가 기억한 방식으로 다시 로그인하려는데 그 사이 사람이 카드의 화면을 열었으면 간편 로그인 단추를 누르지 않는다")
    void openedScreenStopsProviderPress() {
        remembered(LABEL);
        // 방식을 정하고 시도를 센 뒤, 단추를 누르기 전에 사람이 화면을 열었다
        doAnswer(call -> {
            when(humans.screenOpens(any())).thenReturn(1L);
            return null;
        }).when(saved).markAttempt(eq(OWNER), anyString());

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        verify(saved).markAttempt(eq(OWNER), anyString());
        assertThat(result.done()).isFalse();
        assertThat(service.requests(Action.PRESS)).isEmpty();
    }


    @Test
    @DisplayName("사람이 화면을 열어 다시 로그인을 멈춘 사이트도, 다음 일이 저장한 간편 로그인으로 다시 해 본다")
    void triesAgainAfterOpenedScreen() {
        remembered(LABEL);
        var history = new AtomicReference<>(SavedLoginHistory.empty().add(SavedLoginEvent.USED, null, Instant.parse("2026-12-01T00:00:00Z")));
        doAnswer(call -> history.updateAndGet(before -> before.add(call.getArgument(2), call.getArgument(3), Instant.parse("2026-12-02T00:00:00Z"))))
            .when(saved).record(eq(OWNER), anyString(), any(), any());
        doAnswer(call -> {
            when(humans.screenOpens(any())).thenReturn(1L);
            return null;
        }).when(saved).markAttempt(eq(OWNER), anyString());
        relogin.attempt(browser(OWNER), "STUCK", 45L);
        assertThat(service.requests(Action.PRESS)).as("화면을 연 동안").isEmpty();
        assertThat(history.get().days()).as("앞의 성공 기록만 남는다").singleElement().extracting(SavedLoginHistory.Day::kind).isEqualTo(SavedLoginEvent.USED);

        relogin.attemptRequested(browser(OWNER), "STUCK", 46L);

        assertThat(service.requests(Action.PRESS)).as("다음 일의 다시 로그인").isNotEmpty();
    }


    @Test
    @DisplayName("이미 단추를 누른 진행 기록에 다시 와도 누르지 않고, 같은 글의 단추가 없으면 누르지 않고 선택지를 돌려준다")
    void pressesOnceAndOnlyExistingLabel() {
        LoginCardState missing = choose("없는로 로그인");
        assertThat(missing.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
        assertThat(service.requests(Action.PRESS)).isEmpty();

        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", idOf(missing, LABEL)));
        long pressed = providerPresses();
        LoginCardState again = CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", idOf(missing, LABEL)));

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
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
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
        LoginCardState waiting = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        assertThat(waiting.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").approval()).isNotNull();

        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState again = approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.tab()).isEqualTo("POP2");
        assertThat(again.provider()).isNotNull();
        assertThat(providerPresses()).isEqualTo(2);
        assertThat(cdp.closed).contains(POPUP);
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).containsExactlyInAnyOrder(LOGIN_TAB, "POP2");
        // 처음 고른 간편 로그인의 꺼내기만 시도로 세고, 다시 요청으로 다시 누른 것은 세지 않는다
        verify(saved, times(1)).markAttempt(OWNER, "momo-id.net");
    }


    @Test
    @DisplayName("로그인 입구를 눌러 들어온 카드에서 간편 로그인을 다시 요청하면, 다시 연 첫 화면의 입구를 눌러 로그인 화면까지 들어간 뒤 같은 글의 단추를 다시 누른다")
    void retryEntersAgainBeforePressingProvider() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET))).step())
            .isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").approval()).isNotNull();
        logins.entry(browser(OWNER), KEY).orElseThrow().entered = true;
        // 처음 주소는 로그인 단추만 있는 첫 화면이다
        Page home = page(SITE_LOGIN, List.of(), List.of());
        home.tab = "로그인";
        pages.put(LOGIN_TAB, home);
        answers.put(SITE_LOGIN, "{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": " + TAB_N + ", \"use\": \"continue\"}], \"service\": \"site\", \"auto\": " + TAB_N + "}");
        onProviderPress = () -> {
            pages.put(LOGIN_TAB, page(SITE_LOGIN + "/member", List.of("username", "password"), List.of(LABEL)));
            onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        };

        LoginCardState again = approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.tab()).isEqualTo("POP2");
        assertThat(again.provider()).isNotNull();
    }


    @ParameterizedTest
    @ValueSource(strings = {"REOPEN", "MISSING", "PRESS"})
    @DisplayName("승인 대기에서 다시 요청했는데 로그인 탭을 다시 열지 못하거나, 같은 글의 단추가 없거나, 단추 누르기가 실패해도 카드로 낸 계정 값은 카드가 닫힌 뒤 확인 안 됨으로 저장한다")
    void failedProviderRetryKeepsAccountValues(String failure) {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L)).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").approval()).isNotNull();
        long presses = providerPresses();
        switch (failure) {
            case "REOPEN" -> reopenFails = true;
            case "MISSING" -> pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of("Continue with Zeta")));
            default -> refusePress = true;
        }

        approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(providerPresses() - presses).isEqualTo(failure.equals("PRESS") ? 1 : 0);
        assertThat(stored.row("momo-id.net")).as("도중에는 저장하지 않는다").isNull();
        logins.end(KEY, false);
        assertThat(stored.password("momo-id.net")).isEqualTo(SECRET);
        assertThat(stored.row("momo-id.net").status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("승인 대기에서 다시 요청해 서버가 다시 넣은 계정 값이 통과하면, 확인된 값으로 저장하고 확인 안 됨으로 저장하려던 사본은 버린다")
    void passedProviderRetryDropsUnverifiedCopy() {
        StoredLogins stored = StoredLogins.behind(saved, Clock.systemUTC());
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").approval()).isNotNull();
        onProviderPress = () -> openPopup("POP2", page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        List<Integer> copies = new ArrayList<>();
        onFormSubmit = () -> {
            copies.add(entry.unfinished().size());
            closePopup("POP2");
            loginTabReturns();
        };

        CardFollows.unfold(logins, OWNER, KEY, approvals.retry(browser(OWNER), KEY, "STUCK"));

        assertThat(copies).as("다시 넣어 낼 때까지는 사본을 쥔다").containsExactly(1);
        assertThat(typed).contains("POP2:" + USER, "POP2:" + SECRET);
        assertThat(card().step()).isEqualTo(LoginStep.DONE);
        assertThat(entry.unfinished()).isEmpty();
        assertThat(stored.password("momo-id.net")).isEqualTo(SECRET);
        assertThat(stored.row("momo-id.net").status()).isEqualTo(SavedLoginStatus.READY);
    }


    @Test
    @DisplayName("계정 탭이 같은 계정 사이트의 다른 인증 호스트로 옮겨 가도 카드 읽기는 끝으로 보지 않고 팝업을 닫지 않는다")
    void accountSubdomainIsNotDone() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        pages.put(POPUP, page("https://auth.momo-id.net/approve", List.of(), List.of()));
        replaceTarget(POPUP, "https://auth.momo-id.net/approve");

        LoginCardState state = logins.view(browser(OWNER), KEY, "STUCK");

        assertThat(state.step()).isNotEqualTo(LoginStep.DONE);
        assertThat(cdp.closed).doesNotContain(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).contains(POPUP);
    }


    @Test
    @DisplayName("승인 카드의 완료 단추는 간편 로그인 팝업이 닫히고 사이트로 돌아온 뒤에만 끝낸다")
    void approvalButtonWaitsForProviderReturn() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET))).step()).isEqualTo(LoginStep.HUMAN);
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class));

        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(finish.loggedIn(browser(OWNER), KEY)).isFalse();
        assertThat(cdp.closed).doesNotContain(POPUP, LOGIN_TAB);
        assertThat(savedSites).isEmpty();

        closePopup(POPUP);
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isTrue();

        loginTabReturns();
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(400), Duration.ofMillis(80), Duration.ofMillis(1500));
        finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false);

        assertThat(finish.loggedIn(browser(OWNER), KEY)).isTrue();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("원격 화면으로 계정에 로그인하고 팝업이 스스로 닫히면 「로그인을 마쳤어요」 가 사이트로 돌아온 화면으로 끝을 보고 받은 값을 계정 사이트에 저장한다")
    void doneAfterPopupClosed() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(POPUP);
        captured.accept(onLoginPage(values("username", USER, "password", SECRET)));
        closePopup(POPUP);
        loginTabReturns();
        // 맥이 바쁘면 40ms 여유로는 끝 화면을 두 번 보지 못해 끝을 놓친다(doneWaitsForProviderEnd 와 같은 까닭). 이 검사도 여유를 넓힌다
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(400), Duration.ofMillis(80), Duration.ofMillis(1500));

        LoginCardState state = logins.done(browser(OWNER), KEY);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("계정 팝업이 아직 승인을 기다리면 「다 했어요」 는 판단이 끝이 아니라 그 단계의 카드로 돌아가 받은 값과 팝업을 그대로 두며, 끝나면 넣은 값으로 로그인한 방식이라 지난 계정 기억을 남기지 않는다")
    void doneWaitsForProviderEnd() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        captured.accept(onLoginPage(values("username", USER, "password", SECRET)));
        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));

        assertThat(logins.done(browser(OWNER), KEY).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(cdp.closed).doesNotContain(POPUP);
        assertThat(savedSites).isEmpty();

        closePopup(POPUP);
        loginTabReturns();
        assertThat(logins.done(browser(OWNER), KEY).step()).isEqualTo(LoginStep.DONE);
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
        cdp.pages.add(new BrowserWindow("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.pages.add(new BrowserWindow("OTHER1", "", ACCOUNT_LOGIN));
        cdp.openers.put("OTHER1", "STUCK");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains("LATE1", LOGIN_TAB).doesNotContain("OTHER1");
    }


    @Test
    @DisplayName("같은 사이트 팝업으로 원격 화면 로그인을 마치면 「다 했어요」 는 일반 로그인처럼 끝내고 받은 값을 그 사이트에 저장한다")
    void sameSitePopupDoneLikeNormalLogin() {
        onProviderPress = () -> openPopup(POPUP, page("https://login.shop.example.com/form", List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        captured.accept(onLoginPage(values("username", USER, "password", SECRET)));
        pages.put(POPUP, page("https://login.shop.example.com/welcome", List.of(), List.of()));

        assertThat(logins.done(browser(OWNER), KEY).step()).isEqualTo(LoginStep.DONE);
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
        cdp.pages.add(new BrowserWindow("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.unclosable.add("LATE1");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(LOGIN_TAB).doesNotContain("LATE1");
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).contains("LATE1");
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isTrue();

        cdp.unclosable.clear();
        logins.expire();

        assertThat(cdp.closed).contains("LATE1");
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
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

        LoginCardState submitted = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));
        // 넣은 뒤 빈 화면의 판단은 실패라 끝인지 모르므로 원격 화면을 권하는 UNKNOWN 으로 펼친다
        assertThat(submitted.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(submitted.approval()).isNull();
        assertThat(cdp.closed).doesNotContain(POPUP);

        pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        replaceTarget(POPUP, ACCOUNT_LOGIN);
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").step()).isEqualTo(LoginStep.JUDGING);
        judgeClock.advance(Duration.ofSeconds(1));
        LoginCardState waiting = logins.view(browser(OWNER), KEY, "STUCK");

        assertThat(waiting.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(waiting.approval()).isNotNull();
    }


    @Test
    @DisplayName("닫을 때 늦은 팝업을 찾는 연 탭 읽기가 실패하면 잠금을 쥔 채 다음 점검에서 다시 찾아 닫는다")
    void latePopupLookupFailureKeepsHold() {
        onProviderPress = () -> {
        };
        choose(LABEL);
        cdp.pages.add(new BrowserWindow("LATE1", "", ACCOUNT_LOGIN));
        cdp.openers.put("LATE1", LOGIN_TAB);
        cdp.failOpeners = true;

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(LOGIN_TAB).doesNotContain("LATE1");
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isTrue();

        cdp.failOpeners = false;
        logins.expire();

        assertThat(cdp.closed).contains("LATE1");
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인이 원래 사이트로 돌아와 판단이 그 화면을 로그인됐다고 보면 끝나고, 사이트 줄에 고른 단추와 화면에 있던 단추들을 방식으로 기록한다")
    void finishedProviderLoginRemembersMethod() {
        returnsThroughAccountTo(SITE_HOME);

        assertThat(choose(LABEL).step()).isEqualTo(LoginStep.DONE);

        assertThat(judgeInputs).as("돌아온 원래 사이트 화면을 판단 모델에 돌아온 화면의 물음으로 넘긴다").anyMatch(input -> input.contains(PROVIDER_RETURN));

        verify(saved).rememberProvider(OWNER, "example.com", "www.shop.example.com",
            LoginMethod.provider(LABEL, "momo-id.net", "momo-id.net", List.of(new LoginMethod.Option("momo-id.net", LABEL, "momo-id.net"),
                new LoginMethod.Option("zeta-id.net", "Continue with Zeta", "zeta-id.net"))).confirmedByUser());
    }


    @Test
    @DisplayName("계정 팝업이 닫힌 뒤 기존 계정 칸은 원래 탭에 넣고 두 사이트의 비밀번호를 각각 저장한다")
    void existingAccountAfterProvider() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            String existing = SITE_HOME + "existing";
            pages.put(LOGIN_TAB, page(existing, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, existing);
        };
        LoginCardState card = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.tab()).isEqualTo(LOGIN_TAB);
        assertThat(card.provider()).isNull();
        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", "local", "password", "local-pass"), 41L));
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedPasswords).containsEntry("momo-id.net", SECRET).containsEntry("example.com", "local-pass");
        assertThat(typed).contains(POPUP + ":" + SECRET, LOGIN_TAB + ":local-pass").doesNotContain(POPUP + ":local-pass");
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net", "example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("제삼자 화면을 원래 사이트로 오판해도 판단 없는 대체 입력은 비밀번호를 보내지 않는다")
    void refusesUnrelatedReturnWithoutJudgment() {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", ACCOUNT_LOGIN);
            String unrelated = "https://outside.example.org/login";
            pages.put(LOGIN_TAB, page(unrelated, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, unrelated);
        };
        choose(LABEL);
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        assertThat(entry.provider.backOnSite()).as("원래 사이트로 돌아온 것으로 보지 않는다").isFalse();
        LoginCardState shown = card();
        assertThat(shown.provider().site()).isEqualTo("example.org");
        assertThat(shown.provider().confirmSite()).isTrue();
        assertThat(shown.fields()).isEmpty();
        entry.shown = null;
        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);
        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
        assertThat(entry.current).isNull();
    }


    @Test
    @DisplayName("한 창에서 아이디만 낸 뒤 다른 창에 남은 카드의 기억한 방식으로 같은 사이트의 다른 호스트 창이 열려 로그인을 마치면, 다시 받은 값은 앞서 아이디를 낸 호스트가 아니라 마친 창의 호스트로 저장한다")
    void reenteredValuesUseFinishedHost() {
        when(saved.available()).thenReturn(true);
        pages.put("STUCK", page(SITE_LOGIN, List.of("username"), List.of(LABEL)));
        onFormSubmit = () -> pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("password"), List.of(LABEL)));
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "momo-id.net", "momo-id.net", List.of())));
        String remembered = card().method().id();
        CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", "other-user"), 41L));
        String popupLogin = "https://login.shop.example.com/member";
        onProviderPress = () -> openPopup(POPUP, page(popupLogin, List.of("username", "password"), List.of()));
        CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", remembered));
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(POPUP);
        pages.put(POPUP, page("https://login.shop.example.com/home", List.of(), List.of()));
        replaceTarget(POPUP, "https://login.shop.example.com/home");
        assertThat(logins.done(browser(OWNER), KEY).notice()).isEqualTo("reenter");
        assertThat(savedSites).isEmpty();

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(savedSites).containsExactly("example.com@login.shop.example.com");
        assertThat(savedUsernames).containsExactly("example.com:" + USER);
    }


    @Test
    @DisplayName("카드 응답은 서비스 주소를 유지하고 색을 찾을 이름표 주소를 따로 준다")
    void serviceMarkSite() {
        LoginCardState card = new LoginCardState("wanted.co.kr", "원티드", LoginStep.CREDENTIALS, List.of("password"), null, LOGIN_TAB);
        JsonNode response = JSON.valueToTree(card.withoutTab());
        assertThat(response.path("site").asString()).isEqualTo("wanted.co.kr");
        assertThat(response.path("markSite").asString()).isEqualTo("wanted.jobs");
    }


    @Test
    @DisplayName("기존 계정 창에 비밀번호만 있으면 제공자 아이디를 가져오지 않고 원래 탭에만 넣는다")
    void existingPasswordOnly() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> {
            closePopup(POPUP);
            String existing = SITE_HOME + "existing";
            pages.put(LOGIN_TAB, page(existing, List.of("password"), List.of()));
            replaceTarget(LOGIN_TAB, existing);
        };
        LoginCardState card = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L));
        assertThat(card.fields()).containsExactly("password");
        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY,
            logins.submit(browser(OWNER), KEY, "STUCK", values("password", "local-pass"), 41L));
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).contains(LOGIN_TAB + ":local-pass").doesNotContain(LOGIN_TAB + ":" + USER);
        assertThat(savedPasswords).containsOnlyKeys("momo-id.net").containsEntry("momo-id.net", SECRET);
    }


    @Test
    @DisplayName("기존 계정의 비밀번호만 거부돼도 먼저 제출한 제공자 후보는 원래 만료 시각까지 남는다")
    void rejectionKeepsProviderCandidate() {
        popupReturnedToSite();
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        Instant received = entry.provider.row("momo-id.net").login.at();
        entry.submitted(JudgeDoubles.sent(entry.workingSite(), entry.working().loginHost(), null, "wrong", received.plusSeconds(60)));
        cards.keepRejected(entry);
        assertThat(entry.current).isNull();
        assertThat(entry.provider.row("momo-id.net").login.at()).isEqualTo(received);
        assertThat(savedSites).isEmpty();
        cards.save(entry);
        assertThat(savedPasswords).containsOnlyKeys("momo-id.net").containsEntry("momo-id.net", SECRET);
    }


    @Test
    @DisplayName("화면을 연 채 제공자 팝업에서 원래 탭으로 돌아오면 카드를 다시 읽기 전에 제출 감지를 옮긴다")
    void watchMovesOnReturn() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        verify(watcher).watch(eq(browser(OWNER)), argThat(tab -> POPUP.equals(tab.tab())), any());
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        LoginScreenDigest screen = new LoginScreenDigest(SITE_LINK, "계정 연결", entry.provider.pressOrigin + 1, List.of(), List.of(), List.of());
        JudgeSlot.Result result = new JudgeSlot.Result(LoginJudgmentReader.read("{\"login\":true,\"stage\":\"human\",\"service\":\"site\"}", screen)
            .orElseThrow(), screen, judgeClock.instant(), screen);
        assertThat(ProviderSteps.seen(entry, LOGIN_TAB, result)).isTrue();
        verify(watcher).watch(eq(browser(OWNER)), argThat(tab -> LOGIN_TAB.equals(tab.tab()) && "www.shop.example.com".equals(tab.loginHost())), any());
        captured.accept(onLoginPage(values("username", USER, "password", SECRET)));
        assertThat(entry.captured.get().site()).isEqualTo("example.com");
        entry.wipe();
    }


    @Test
    @DisplayName("돌아온 사이트에서 화면으로 직접 제출한 값은 원래 사이트에 저장한다")
    void screenAfterProvider() {
        returnsThroughAccountTo(SITE_LINK);
        choose(LABEL);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(LOGIN_TAB);
        captured.accept(onLoginPage(values("username", USER, "password", SECRET)));
        loginTabReturns();
        assertThat(logins.done(browser(OWNER), KEY).step()).isEqualTo(LoginStep.DONE);
        assertThat(savedSites).containsExactly("example.com@www.shop.example.com");
    }


    @Test
    @DisplayName("계정 단계 뒤 원래 사이트가 로그인 전 중간 화면(계정 연결)이면 끝내지 않고 판단의 남은 단계를 그 사이트 탭의 카드로 보이며 방식을 기억하지 않는다")
    void providerReturnBeforeSiteLoginKeepsCard() {
        returnsThroughAccountTo(SITE_LINK);

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).as("칸이 없는 중간 화면이 3초 그대로여도 판단이 사람 할 일로 보면 끝이 아니다").isEqualTo(LoginStep.HUMAN);
        assertThat(state.siteMessage()).isEqualTo("사이트 계정 연결을 화면에서 마쳐 주세요");
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        assertThat(LoginCards.lastKnown(entry).siteMessage()).as("펼친 직후 읽기가 겹쳐도 물음이 남는다").isEqualTo(state.siteMessage());
        assertThat(state.tab()).as("화면 열기는 돌아온 원래 사이트 탭을 연다").isEqualTo(LOGIN_TAB);
        assertThat(state.provider()).as("원래 사이트의 남은 단계라 계정 사이트 머리줄(Google 계정으로 로그인)을 달지 않는다").isNull();
        assertThat(judgeInputs).anyMatch(input -> input.contains(PROVIDER_RETURN));
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
        assertThat(cdp.closed).doesNotContain(LOGIN_TAB);
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isTrue();

        // 카드를 다시 읽어도 같은 사이트 탭의 판단으로 남은 단계를 보인다
        assertThat(logins.view(browser(OWNER), KEY, "STUCK", 41L).step()).isEqualTo(LoginStep.HUMAN);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
    }


    @Test
    @DisplayName("원래 사이트의 남은 단계를 사람이 원격 화면에서 마치고 「다 했어요」 를 누르면 그 사이트 화면의 판단으로 끝내고 그때 방식을 기억한다")
    void providerReturnFinishedOnScreenRemembersMethod() {
        returnsThroughAccountTo(SITE_LINK);
        assertThat(choose(LABEL).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.screen(browser(OWNER), KEY, "STUCK").tab()).isEqualTo(LOGIN_TAB);

        loginTabReturnsTo(SITE_LINK);
        assertThat(logins.done(browser(OWNER), KEY).step()).as("아직 남은 단계면 끝내지 않고 남은 단계 카드로 돌아간다").isEqualTo(LoginStep.HUMAN);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());

        loginTabReturns();
        LoginCardState state = logins.done(browser(OWNER), KEY);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), eq("www.shop.example.com"), any());
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    @Test
    @DisplayName("팝업 없이 같은 로그인 탭이 계정 사이트로 옮겨 가면 지금 열린 계정 사이트 화면을 그대로 두고 그 칸에 값을 넣어, 돌아온 사이트의 끝과 함께 계정 사이트 줄에 저장한다")
    void sameTabAccountLoginKeepsAccountPage() {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", ACCOUNT_LOGIN);
            pages.put(LOGIN_TAB, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
            replaceTarget(LOGIN_TAB, ACCOUNT_LOGIN);
        };

        LoginCardState account = choose(LABEL);

        assertThat(pages.get(LOGIN_TAB).url).as("원래 사이트의 로그인 주소를 다시 열지 않는다").isEqualTo(ACCOUNT_LOGIN);
        assertThat(account.provider()).isEqualTo(new LoginCardState.Provider("momo-id.net", "momo-id.net", "momo-id.net"));
        assertThat(account.fields()).containsExactly("username", "password");

        onFormSubmit = this::loginTabReturns;
        LoginCardState done = CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET)));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(typed).contains(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
        assertThat(savedSites).containsExactly("momo-id.net@accounts.momo-id.net");
    }


    @Test
    @DisplayName("판단이 화면이 넘어가는 중이라고 답하면 끝이나 카드로 정하지 않고 다시 판단해, 넘어간 원래 사이트 화면의 판단으로 끝낸다")
    void movingScreenIsJudgedAgain() {
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturnsTo(SITE_LOADING);
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                loginTabReturns();
            });
        };
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofMillis(1500), Duration.ofMillis(1500));

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), anyString(), any());
    }


    @Test
    @DisplayName("돌아온 원래 사이트 화면에서 판단이 이어 가기 단추를 스스로 누를 단추로 고르면 서버가 그 단추만 누르고 다시 판단해 끝까지 간다")
    void autoButtonIsPressedOnce() {
        onProviderPress = () -> {
            if (providerClicks.get() == 1) {
                documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
                pages.put(LOGIN_TAB, page(SITE_NEXT, List.of(), List.of("계속")));
                replaceTarget(LOGIN_TAB, SITE_NEXT);
                return;
            }
            loginTabReturns();
        };

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(providerPresses()).as("간편 로그인 단추와 스스로 누를 이어 가기 단추를 한 번씩 누른다").isEqualTo(2);
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), anyString(), any());
    }


    @Test
    @DisplayName("계정 사이트 화면의 이어 가기 단추는 판단이 스스로 누를 단추로 골라도 누르지 않고 카드에 그 단추를 보여 사람이 고르게 한다")
    void providerContinueIsShownOnCard() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_PICK, List.of(), List.of("계속")));

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.choices()).singleElement().satisfies(choice -> assertThat(choice.label()).isEqualTo("계속"));
        assertThat(providerPresses()).as("간편 로그인 단추만 누른다").isEqualTo(1);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
    }


    @Test
    @DisplayName("계정 단계 뒤 돌아온 원래 사이트 화면을 판단하지 못하면 끝내지 않고 큰 「화면 열기」 카드로 보이며 방식을 기억하지 않는다")
    void providerReturnJudgeFailureOpensScreen() {
        returnsThroughAccountTo(SITE_BROKEN);

        LoginCardState state = choose(LABEL);

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.tab()).isEqualTo(LOGIN_TAB);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
        assertThat(cdp.closed).doesNotContain(LOGIN_TAB);
    }


    @Test
    @DisplayName("기억한 방식의 다시 로그인이 원래 사이트로 돌아와도 로그인 전 화면이면 사용으로 남기지 않고 방식도 갱신하지 않은 채 카드에 넘긴다")
    void reloginProviderReturnBeforeSiteLoginGoesToCard() {
        remembered(LABEL);
        returnsThroughAccountTo(SITE_LINK);

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isFalse();
        assertThat(result.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(result.tab()).as("카드가 이어받을 로그인 탭을 남긴다").isNotNull();
        assertThat(judgeInputs).anyMatch(input -> input.contains(PROVIDER_RETURN));
        verify(saved, never()).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        verify(saved, never()).rememberProvider(any(), any(), any(), any());
        assertThat(cdp.closed).doesNotContain(LOGIN_TAB);
    }


    @Test
    @DisplayName("기억한 방식의 단추 글이 바뀌어도 판단이 같은 제공자 등록 도메인이라 한 단추를 지금 화면의 글로 누른다")
    void rememberedMethodFollowsSiteWhenLabelChanges() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider("모모로 계속", "모모", "momo-id.net", List.of()).confirmedByUser()));
        onProviderPress = () -> {
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };
        LoginCardState remembered = card();

        LoginCardState pressed = CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", remembered.method().id()));

        assertThat(pressed.step()).isEqualTo(LoginStep.DONE);
        assertThat(service.requests(Action.PRESS)).isNotEmpty();
        verify(saved).rememberProvider(eq(OWNER), eq("example.com"), eq("www.shop.example.com"),
            argThat(method -> !method.userSelected() && "momo-id.net".equals(method.providerSite()) && LABEL.equals(method.label())));
    }


    @Test
    @DisplayName("방식을 기억한 사이트의 카드는 선택지 없이 그 방식을 돌려주고, 사이트 아이디 방식이면 둘 다 없다")
    void rememberedMethodCard() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));

        LoginCardState state = card();

        assertThat(state.method()).extracting(LoginCardState.Choice::name, LoginCardState.Choice::label).containsExactly("모모", LABEL);
        assertThat(state.method().site()).as("이름표에 없는 이름의 옛 기록은 도메인을 정하지 못한다").isNull();
        assertThat(state.providers()).isEmpty();
        assertThat(state.fields()).containsExactly("username", "password");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "카카오", List.of()).confirmedByUser()));
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").method().site()).as("도메인 없이 저장된 옛 기록도 이름표의 이름으로 도메인을 찾는다")
            .isEqualTo("kakao.com");

        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.site()));
        LoginCardState site = logins.view(browser(OWNER), KEY, "STUCK");
        assertThat(site.method()).isNull();
        assertThat(site.providers()).isEmpty();
    }


    @Test
    @DisplayName("기억한 글의 단추가 화면에 없으면 누르지 않고 선택지를 다시 보이고, 뒤이은 카드 읽기도 기억한 방식 대신 선택지를 보인다")
    void rememberedButtonMissingShowsOptionsAgain() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider("없는로 로그인", "없는", List.of()).confirmedByUser()));
        LoginCardState remembered = card();
        assertThat(remembered.method()).isNotNull();

        LoginCardState missing = CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", remembered.method().id()));

        assertThat(service.requests(Action.PRESS)).isEmpty();
        assertThat(missing.method()).isNull();
        assertThat(missing.providers()).extracting(LoginCardState.Choice::label).containsExactly(LABEL, "Continue with Zeta");
        // 로그인 탭은 새 화면이라 1초 그대로인 뒤에 판단한다
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").step()).isEqualTo(LoginStep.JUDGING);
        judgeClock.advance(Duration.ofSeconds(1));
        LoginCardState later = logins.view(browser(OWNER), KEY, "STUCK");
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

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isTrue();
        assertThat(result.tab()).isNull();
        assertThat(providerPresses()).isEqualTo(1);
        verify(saved).markAttempt(OWNER, "example.com");
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        assertThat(cdp.closed).contains(LOGIN_TAB);
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @Test
    @DisplayName("멈춘 화면에 기억한 글의 단추가 없고 저장한 다른 방식도 없으면 누르지 않고 시도로 세지 않으며 method_missing 을 남긴 뒤 카드로 간다")
    void reloginWithoutSameButtonDoesNotPress() {
        remembered("없는로 로그인");

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 42L);

        assertThat(result.done()).isFalse();
        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(result.tab()).isNull();
        assertThat(service.requests(Action.PRESS)).isEmpty();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @Test
    @DisplayName("기억한 방식으로 누른 뒤 계정 로그인 칸에서 멈추면 카드가 로그인 탭과 계정 팝업을 함께 이어받고, 닫으면 둘 다 닫는다")
    void reloginHandsAccountPopupToCard() {
        remembered(LABEL);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 43L);

        assertThat(result.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        assertThat(result.tab().tab()).isEqualTo(LOGIN_TAB);
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        logins.adopt(KEY, browser(OWNER), result);
        // 다시 로그인의 고리가 이미 판단한 계정 화면이라 카드가 그 판단을 바로 보인다
        LoginCardState card = logins.view(browser(OWNER), KEY, "STUCK");
        assertThat(card.provider()).isEqualTo(new LoginCardState.Provider("momo-id.net", "momo-id.net", "momo-id.net"));
        assertThat(card.tab()).isEqualTo(POPUP);
        assertThat(card.fields()).containsExactly("username", "password");

        logins.end(KEY, false);

        assertThat(cdp.closed).contains(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @Test
    @DisplayName("카드가 이어받지 않는 다시 로그인 결과를 버리면 계정 팝업도 함께 닫는다")
    void discardedReloginClosesAccountPopup() {
        remembered(LABEL);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        relogin.discard(browser(OWNER), relogin.attempt(browser(OWNER), "STUCK", 44L));

        assertThat(cdp.closed).contains(POPUP, LOGIN_TAB);
        assertThat(loginHold.guarded(BrowserKeys.browser(OWNER))).isEmpty();
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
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

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(result.done()).isTrue();
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        verify(saved).markAttempt(OWNER, "example.com");
        verify(saved).markAttempt(OWNER, "momo-id.net");
        verify(saved).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        verify(saved, never()).open(eq(OWNER), eq("example.com"), anySet());
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @ParameterizedTest(name = "{0} 로그인, {1}, 저장한 계정 {2}: {3}")
    @DisplayName("다시 로그인은 아이디 칸이 있으면 저장한 값을 모두 넣고, 비밀번호만 물으면 화면의 계정이 저장한 아이디와 같을 때만 비밀번호를 넣고, 아니면 카드로 묻는다")
    @CsvSource({
        "사이트, 아이디와 비밀번호, 같음, 모두", "사이트, 아이디와 비밀번호, 다름, 모두", "사이트, 아이디와 비밀번호, 없음, 카드",
        "사이트, 비밀번호만, 같음, 비밀번호", "사이트, 비밀번호만, 다름, 카드", "사이트, 비밀번호만, 보이지 않음, 카드", "사이트, 비밀번호만, 없음, 카드",
        "제공자, 아이디와 비밀번호, 같음, 모두", "제공자, 아이디와 비밀번호, 다름, 모두", "제공자, 아이디와 비밀번호, 없음, 카드",
        "제공자, 비밀번호만, 같음, 비밀번호", "제공자, 비밀번호만, 다름, 카드", "제공자, 비밀번호만, 보이지 않음, 카드", "제공자, 비밀번호만, 없음, 카드",
        "제공자, 계정 고르기 뒤 비밀번호, 같음, 비밀번호", "제공자, 계정 고르기 뒤 비밀번호, 다름, 카드",
        "제공자, 계정 고르기 뒤 비밀번호, 보이지 않음, 카드", "제공자, 계정 고르기 뒤 비밀번호, 없음, 카드",
        "사이트, 아이디 다음 비밀번호, 같음, 모두", "제공자, 아이디 다음 비밀번호, 같음, 모두",
        "제공자에 직접, 아이디 다음 비밀번호, 같음, 모두", "제공자에 직접, 비밀번호만, 같음, 카드"})
    void fillsPasswordOnlyForSavedAccount(String way, String screen, String account, String expected) {
        boolean provider = way.equals("제공자");
        String row = provider ? "momo-id.net" : "example.com";
        accountText = switch (account) {
            case "다름" -> "other@example.net";
            case "보이지 않음" -> null;
            default -> USER;
        };
        if (!account.equals("없음")) {
            savedValues(row);
        }
        List<String> kinds = switch (screen) {
            case "아이디와 비밀번호" -> List.of("username", "password");
            case "아이디 다음 비밀번호" -> List.of("username");
            default -> List.of("password");
        };
        // 다른 사이트가 간편 로그인으로 쓰는 서비스에 그 서비스의 주소로 직접 들어갔다
        when(saved.usedAsProvider(OWNER, "example.com")).thenReturn(way.equals("제공자에 직접"));
        String tab = provider ? POPUP : LOGIN_TAB;
        if (provider) {
            remembered(LABEL);
            Page asks = page(ACCOUNT_LOGIN, kinds, List.of());
            onProviderPress = () -> openPopup(POPUP, asks);
            if (screen.startsWith("계정 고르기")) {
                opensAccountChoice();
            }
        } else {
            when(saved.available()).thenReturn(true);
            rows.put("example.com", new ReloginOrder.Row(true, !account.equals("없음"), LoginMethod.site(), 0));
            pages.put("STUCK", page(SITE_LOGIN, kinds, List.of()));
        }
        onFormSubmit = () -> {
            if (typed.size() == 1 && screen.equals("아이디 다음 비밀번호")) {
                // 아이디를 낸 뒤 같은 창이 그 아이디를 보이며 비밀번호만 묻는다
                pages.put(tab, page(provider ? ACCOUNT_LOGIN : SITE_LOGIN, List.of("password"), List.of()));
                return;
            }
            if (provider) {
                closePopup(POPUP);
            }
            loginTabReturns();
        };

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(typed).isEqualTo(switch (expected) {
            case "모두" -> List.of(tab + ":" + USER, tab + ":" + SECRET);
            case "비밀번호" -> List.of(tab + ":" + SECRET);
            default -> List.of();
        });
        assertThat(result.done()).isEqualTo(!expected.equals("카드"));
        if (expected.equals("카드")) {
            verify(saved, never()).open(OWNER, row, Set.of("password"));
        }
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @ParameterizedTest(name = "{0} 로그인, {1}")
    @DisplayName("비밀번호만 묻는 로그인 탭이 결제 화면이거나, 읽지 못했거나, 다른 탭이 읽혔으면 계정이 같아도 저장한 비밀번호를 넣지 않는다")
    @CsvSource({"사이트, 결제 화면", "사이트, 읽지 못함", "사이트, 다른 탭", "제공자, 결제 화면", "제공자, 읽지 못함", "제공자, 다른 탭"})
    void paymentScreenIsNotFilled(String way, String read) {
        boolean provider = way.equals("제공자");
        paymentScreen = read.equals("읽지 못함") ? null : read.equals("결제 화면");
        readTab = read.equals("다른 탭") ? "STUCK" : null;
        accountText = USER;
        savedValues(provider ? "momo-id.net" : "example.com");
        if (provider) {
            remembered(LABEL);
            onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
        } else {
            when(saved.available()).thenReturn(true);
            rows.put("example.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
            pages.put("STUCK", page(SITE_LOGIN, List.of("password"), List.of()));
        }

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(result.done()).isFalse();
        assertThat(typed).isEmpty();
        verify(saved, never()).open(any(), anyString(), anySet());
    }


    @ParameterizedTest(name = "{0}, 계정 {1}, 제출 뒤 {2}: {3}")
    @DisplayName("사람이 카드에서 제공자의 계정을 고른 뒤에도 비밀번호만 묻고 그 계정이 저장한 아이디와 같으면 저장한 비밀번호를 한 번만 넣고, 다르거나 보이지 않거나 아이디부터 묻거나 결제 화면이면 카드로 묻는다")
    @CsvSource({"비밀번호만, 같음, 로그인됨, 넣음", "비밀번호만, 같음, 틀림, 한 번만", "비밀번호만, 다름, 로그인됨, 카드", "비밀번호만, 보이지 않음, 로그인됨, 카드",
        "아이디와 비밀번호, 같음, 로그인됨, 카드", "비밀번호만인 결제 화면, 같음, 로그인됨, 카드"})
    void personPicksAccountOnCard(String screen, String account, String after, String expected) {
        savedValues("momo-id.net");
        when(saved.available()).thenReturn(true);
        accountText = account.equals("같음") ? USER : account.equals("다름") ? "other@example.net" : null;
        paymentScreen = screen.contains("결제");
        answers.put(ACCOUNT_CHOICE, "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", \"accounts\": [0]}");
        List<String> kinds = screen.startsWith("아이디") ? List.of("username", "password") : List.of("password");
        onProviderPress = () -> {
            openPopup(POPUP, page(ACCOUNT_CHOICE, List.of(), List.of("모모 계정")));
            onProviderPress = () -> {
                pages.put(POPUP, page(ACCOUNT_LOGIN, kinds, List.of()));
                replaceTarget(POPUP, ACCOUNT_LOGIN);
            };
        };
        onFormSubmit = () -> {
            if (after.equals("틀림")) {
                answers.put(ACCOUNT_LOGIN, "{\"login\": true, \"stage\": \"wrong\", \"passwordField\": 0, \"submit\": 1, \"service\": \"provider\"}");
                pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
                return;
            }
            closePopup(POPUP);
            loginTabReturns();
        };
        LoginCardState choice = choose(LABEL);
        assertThat(choice.accounts()).as("계정은 사람이 고른다").hasSize(1);
        assertThat(typed).isEmpty();

        LoginCardState card = CardFollows.unfold(logins, OWNER, KEY, approvals.action(browser(OWNER), KEY, "STUCK", choice.accounts().getFirst().id()));

        assertThat(typed).isEqualTo(expected.equals("카드") ? List.of() : List.of(POPUP + ":" + SECRET));
        if (expected.equals("넣음")) {
            assertThat(card.step()).isEqualTo(LoginStep.DONE);
        } else {
            assertThat(card.step()).isNotEqualTo(LoginStep.DONE);
        }
        verify(saved, times(expected.equals("카드") ? 0 : 1)).open(OWNER, "momo-id.net", Set.of("password"));
        assertThat(judgeInputs).noneMatch(input -> input.contains(SECRET));
    }


    @Test
    @DisplayName("사람이 계정을 고른 뒤 비밀번호만 묻던 화면이 넣기 직전에 아이디부터 묻는 화면으로 바뀌면 저장한 값을 넣지 않고 카드로 묻는다")
    void screenAskingUsernameBeforeFillIsNotFilled() {
        savedValues("momo-id.net");
        when(saved.available()).thenReturn(true);
        accountText = USER;
        answers.put(ACCOUNT_CHOICE, "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", \"accounts\": [0]}");
        onProviderPress = () -> {
            openPopup(POPUP, page(ACCOUNT_CHOICE, List.of(), List.of("모모 계정")));
            onProviderPress = () -> {
                pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
                replaceTarget(POPUP, ACCOUNT_LOGIN);
            };
        };
        // 시도를 세는 것은 고리가 넣기로 정한 뒤, 넣는 함수가 화면을 다시 읽기 전이다
        doAnswer(call -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()))).when(saved).markAttempt(OWNER, "momo-id.net");
        LoginCardState choice = choose(LABEL);

        LoginCardState card = CardFollows.unfold(logins, OWNER, KEY, approvals.action(browser(OWNER), KEY, "STUCK", choice.accounts().getFirst().id()));

        verify(saved).markAttempt(OWNER, "momo-id.net");
        assertThat(card.step()).as("넣지 않은 화면을 카드로 묻는다").isEqualTo(LoginStep.CREDENTIALS);
        assertThat(typed).isEmpty();
        verify(saved, never()).open(any(), anyString(), anySet());
    }


    @Test
    @DisplayName("계정 고르기 뒤 제공자에 넣은 비밀번호가 틀렸으면 다시 넣지 않고, 추가 인증이 나오면 사람에게 넘긴다")
    void providerPasswordIsFilledOnce() {
        for (String after : List.of("틀림", "추가 인증")) {
            typed.clear();
            remembered(LABEL);
            savedValues("momo-id.net");
            accountText = USER;
            answers.remove(ACCOUNT_LOGIN);
            opensAccountChoice();
            onFormSubmit = () -> {
                if (after.equals("틀림")) {
                    answers.put(ACCOUNT_LOGIN, "{\"login\": true, \"stage\": \"wrong\", \"passwordField\": 0, \"submit\": 1, \"service\": \"provider\"}");
                }
                pages.put(POPUP, page(ACCOUNT_LOGIN, after.equals("틀림") ? List.of("password") : List.of(), List.of()));
            };

            Relogin result = relogin.attempt(browser(OWNER), "STUCK", after.equals("틀림") ? 45L : 46L);

            assertThat(typed).as(after).containsExactly(POPUP + ":" + SECRET);
            assertThat(providerPresses()).as("간편 로그인 단추와 계정을 한 번씩 누른다").isEqualTo(after.equals("틀림") ? 2 : 4);
            assertThat(result.done()).as(after).isFalse();
            relogin.discard(browser(OWNER), result);
        }
    }


    @Test
    @DisplayName("계정 고르기 뒤 비밀번호를 묻는 화면이 제공자의 도메인이 아니면 계정이 같아도 저장한 비밀번호를 넣지 않는다")
    void providerPasswordStaysOnProviderDomain() {
        remembered(LABEL);
        savedValues("momo-id.net");
        accountText = USER;
        onProviderPress = () -> openPopup(POPUP, page(WRONG_LOGIN, List.of("password"), List.of()));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(result.done()).isFalse();
        assertThat(typed).isEmpty();
        verify(saved, never()).open(any(), anyString(), anySet());
    }


    private static final String STARTED = "provider login tracking started";
    private static final String DEADLINE = "provider login tracking deadline reached";
    private static final String LAST_CHECK = "provider login tracking last check started";
    private static final String LAST_DONE = "provider login tracking last check completed";
    private static final String LATE_DONE = "provider login tracking late answer completed";


    private static <T> T assertTracking(Supplier<T> attempt, String... expected) {
        Logger logger = (Logger)LoggerFactory.getLogger(ProviderSteps.class);
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            T result = attempt.get();
            assertThat(logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(message -> message.startsWith("provider login tracking")))
                .as("추적 한 번의 고정 기록이 빠지거나 중복되지 않는다").containsExactly(expected);
            return result;
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
    }


    /** 저장값을 제출한 직후 전체 기다림을 넘기고, 마지막에 볼 화면을 준비한다. */
    private Relogin reloginPastDeadline(String lastUrl) {
        AtomicLong elapsed = new AtomicLong();
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofSeconds(15), Duration.ofSeconds(15), () -> System.nanoTime() + elapsed.get());
        remembered(LABEL);
        when(saved.target(OWNER, "momo-id.net")).thenReturn(Optional.of(new SavedLoginTarget("accounts.momo-id.net", 0, null)));
        when(saved.open(eq(OWNER), eq("momo-id.net"), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        onFormSubmit = () -> {
            if (lastUrl.equals(ACCOUNT_LOGIN)) {
                pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
            } else {
                closePopup(POPUP);
                loginTabReturnsTo(lastUrl);
            }
            elapsed.addAndGet(Duration.ofSeconds(61).toNanos());
        };

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
        assertThat(judgeInputs.getLast()).contains(lastUrl).contains("\"submitted\":true");
        return result;
    }


    @Test
    @DisplayName("다른 사이트에 로그인하는 제공자에 직접 들어간 화면이 비밀번호만 물으면, 판단이 로그인 화면이라고 답하고 계정이 같아도 저장한 값을 풀지 않고 카드로 묻는다")
    void directProviderScreenIsNotFilled() {
        when(saved.available()).thenReturn(true);
        when(saved.usedAsProvider(OWNER, "example.com")).thenReturn(true);
        savedValues("example.com");
        accountText = USER;
        rows.put("example.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        pages.put("STUCK", page(SITE_LOGIN, List.of("password"), List.of()));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 45L);

        assertThat(result.done()).isFalse();
        assertThat(typed).isEmpty();
        verify(saved, never()).open(any(), anyString(), anySet());
    }


    /** 그 줄에 아이디 {@link #USER} 와 비밀번호 {@link #SECRET} 을 저장해 둔다. */
    private void savedValues(String site) {
        when(saved.target(OWNER, site)).thenReturn(Optional.of(new SavedLoginTarget("accounts." + site, 0, null)));
        when(saved.open(eq(OWNER), eq(site), anySet())).thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8),
            SECRET.getBytes(StandardCharsets.UTF_8))));
    }


    /** 간편 로그인 단추가 전에 고른 계정이 있는 계정 고르기 창을 열고, 서버가 그 계정을 누르면 같은 창이 비밀번호만 묻게 한다. */
    private void opensAccountChoice() {
        List<String> chosen = JudgeDoubles.accountPicks().macs(OWNER, List.of("모모 계정")).orElseThrow();
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).withAccount(chosen)));
        answers.put(ACCOUNT_CHOICE, "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", \"accounts\": [0], "
            + "\"buttons\": [{\"n\": 0, \"use\": \"continue\"}], \"auto\": 0}");
        onProviderPress = () -> {
            openPopup(POPUP, page(ACCOUNT_CHOICE, List.of(), List.of("모모 계정")));
            onProviderPress = () -> {
                pages.put(POPUP, page(ACCOUNT_LOGIN, List.of("password"), List.of()));
                replaceTarget(POPUP, ACCOUNT_LOGIN);
            };
        };
    }


    @Test
    @DisplayName("저장한 비밀번호를 제출한 뒤 시간 상한에 닿아도 마지막 화면에서 로그인 완료를 확인하면 카드 없이 이어 간다")
    void reloginCompletesAtDeadline() {
        Relogin result = assertTracking(() -> reloginPastDeadline(SITE_HOME), STARTED, DEADLINE, LAST_CHECK, LAST_DONE);

        assertThat(result.done()).isTrue();
        assertThat(result.tab()).isNull();
        assertThat(judgeInputs.getLast()).contains(PROVIDER_RETURN);
        verify(saved).recordValuesUsed(OWNER, "momo-id.net");
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.USED, null);
        assertThat(loginHold.held(BrowserKeys.browser(OWNER))).isFalse();
    }


    @Test
    @DisplayName("시간 상한 뒤에도 마지막 화면에 비밀번호 칸이 남으면 비밀번호를 다시 넣지 않고 카드에 이어 준다")
    void reloginDoesNotFillAgainAtDeadline() {
        Relogin result = assertTracking(() -> reloginPastDeadline(ACCOUNT_LOGIN), STARTED, DEADLINE, LAST_CHECK);

        assertThat(result.done()).isFalse();
        assertThat(result.tab().tab()).isEqualTo(LOGIN_TAB);
        verify(saved, never()).recordValuesUsed(OWNER, "momo-id.net");
    }


    @Test
    @DisplayName("시간 상한 뒤 마지막 화면을 판단하지 못하면 카드에 이어 준다")
    void reloginOpensCardWhenDeadlineJudgmentFails() {
        Relogin result = assertTracking(() -> reloginPastDeadline(SITE_BROKEN), STARTED, DEADLINE, LAST_CHECK);

        assertThat(result.done()).isFalse();
        assertThat(result.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(result.tab().tab()).isEqualTo(LOGIN_TAB);
        verify(saved, never()).recordValuesUsed(OWNER, "momo-id.net");
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("상한 전에 시작한 판단이 늦게 도착하면 확인한 단계로 이어 가고 복귀 직후와 화면 전환 중에는 한 번 더 본다")
    @CsvSource(delimiter = '|', textBlock = """
        처음 복귀한 사이트에서 완료를 확인한다     | example.com  | done         | DONE     | 2
        복귀 물음에서 사람 확인이 필요하면 넘긴다  | example.com  | return-human | HUMAN    | 2
        이미 복귀한 화면의 완료는 바로 이어 간다   | example.com  | returned     | DONE     | 1
        화면 전환 중이라는 답은 한 번 더 확인한다 | example.com  | moving       | DONE     | 2
        제공자에서 틀렸다는 답은 그대로 이어 준다 | momo-id.net  | wrong        | WRONG    | 1
        제공자에서 거부했다는 답은 그대로 쓴다    | momo-id.net  | rejected     | REJECTED | 1
        인증번호 단계는 요청 단추를 누르지 않는다 | momo-id.net  | code         | CODE     | 1
        별도 비밀번호는 사람이 화면에서 넣는다    | momo-id.net  | second       | HUMAN    | 1
        제공자만 완료한 답으로는 끝내지 않는다    | momo-id.net  | done         | UNKNOWN  | 1
        다른 주소의 완료 답은 끝으로 받지 않는다  | wrong-id.org | done         | UNKNOWN  | 1
        늦게 끝난 판단이 실패하면 카드로 이어 준다 | example.com  | failure      | UNKNOWN  | 1
        """)
    void usesLateTrackingAnswer(String scenario, String site, String stage, LoginStep expected, int calls) {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        assertTracking(() -> choose(LABEL), STARTED);
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        String lastUrl = "https://" + site + "/last";
        List<String> kinds = switch (stage) {
            case "wrong" -> List.of("username", "password");
            case "code" -> List.of("code");
            case "second" -> List.of("password");
            default -> List.of();
        };
        if (site.equals("example.com")) {
            closePopup(POPUP);
            loginTabReturnsTo(lastUrl);
        } else {
            pages.put(POPUP, page(lastUrl, kinds, List.of()));
            replaceTarget(POPUP, lastUrl);
        }
        String serviceName = site.equals("momo-id.net") ? "provider" : "site";
        String done = "{\"login\":false,\"service\":\"" + serviceName + "\",\"done\":true}";
        answers.put(lastUrl, switch (stage) {
            case "code" -> "{\"login\":true,\"stage\":\"code\",\"service\":\"provider\",\"code\":0,\"codeRequests\":[1],"
                + "\"buttons\":[{\"n\":1,\"use\":\"continue\"}],\"auto\":1}";
            case "done", "return-human", "returned" -> done;
            case "moving" -> "{\"login\":false,\"moving\":true,\"service\":\"site\"}";
            case "second" -> "{\"login\":true,\"stage\":\"human\",\"service\":\"provider\",\"secondPasswordScreen\":true}";
            case "failure" -> "{}";
            default -> "{\"login\":true,\"service\":\"" + serviceName + "\",\"stage\":\"" + stage + "\"}";
        });
        if (stage.equals("return-human")) {
            answers.put(lastUrl + "#return", "{\"login\":true,\"service\":\"site\",\"stage\":\"human\"}");
        }
        if (stage.equals("returned")) {
            LoginScreenDigest screen = new LoginScreenDigest(lastUrl, "복귀한 화면", pages.get(LOGIN_TAB).origin, List.of(), List.of(), List.of());
            LoginJudgment judgment = LoginJudgmentReader.read(done, screen).orElseThrow();
            assertThat(ProviderSteps.seen(entry, LOGIN_TAB, new JudgeSlot.Result(judgment, screen, judgeClock.instant()))).isTrue();
        }
        AtomicLong elapsed = new AtomicLong();
        AtomicInteger answersSeen = new AtomicInteger();
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofSeconds(15), Duration.ofSeconds(15), () -> System.nanoTime() + elapsed.get());
        onJudge = screen -> {
            if (screen != null && screen.url.equals(lastUrl)) {
                elapsed.addAndGet(Duration.ofSeconds(61).toNanos());
                if (stage.equals("moving") && answersSeen.incrementAndGet() == 2) {
                    answers.put(lastUrl, done);
                }
            }
        };
        int presses = service.requests(Action.PRESS).size();

        String[] events = switch (stage) {
            case "returned" -> new String[] {STARTED, DEADLINE, LATE_DONE};
            case "moving" -> new String[] {STARTED, DEADLINE, LAST_CHECK, LAST_DONE};
            case "return-human" -> new String[] {STARTED, DEADLINE, LAST_CHECK};
            case "done" -> expected == LoginStep.DONE ? new String[] {STARTED, DEADLINE, LAST_CHECK, LAST_DONE} : new String[] {STARTED, DEADLINE};
            default -> new String[] {STARTED, DEADLINE};
        };
        Judged result = assertTracking(() -> steps.afterFill(entry, new Judged(LoginStep.UNKNOWN, null, entry.progress)), events);

        assertThat(result.step()).as(scenario).isEqualTo(expected);
        assertThat(judgeInputs.stream().filter(input -> input.contains(lastUrl))).hasSize(calls);
        if (calls == 2 || stage.equals("returned")) {
            assertThat(judgeInputs.getLast()).contains(PROVIDER_RETURN);
        }
        assertThat(service.requests(Action.PRESS)).hasSize(presses);
        assertThat(typed).isEmpty();
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("시간 상한 뒤 더 진행할 수 없으면 판단을 부르지 않는다")
    @CsvSource(delimiter = '|', textBlock = """
        사람이 화면을 열었다 | taken
        사용자가 로그인을 그만뒀다 | ended
        팝업의 화면을 읽을 수 없다 | unreadable
        """)
    void skipsDeadlineJudgmentWithoutAvailableScreen(String scenario, String state) {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        switch (state) {
            case "taken" -> entry.taken = () -> true;
            case "ended" -> entry.ended = true;
            case "unreadable" -> pages.remove(POPUP);
            default -> throw new IllegalArgumentException(state);
        }
        steps.timing(Duration.ofMillis(5), Duration.ofMillis(40), Duration.ofSeconds(15), Duration.ZERO);
        int calls = judgeInputs.size();

        String[] events = state.equals("unreadable") ? new String[] {STARTED, DEADLINE, LAST_CHECK} : new String[] {STARTED, DEADLINE};
        Judged result = assertTracking(() -> steps.afterFill(entry, new Judged(LoginStep.UNKNOWN, null, entry.progress)), events);

        assertThat(result.step()).as(scenario).isEqualTo(LoginStep.UNKNOWN);
        assertThat(judgeInputs).hasSize(calls);
    }


    @Test
    @DisplayName("기억한 방식의 다시 로그인도 사이트 줄의 시도 상한(1시간 3번)에 이르면 누르지 않고 상한 기록만 남긴다")
    void reloginByMethodRespectsRateLimit() {
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser(), 3));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 46L);

        assertThat(result.done()).isFalse();
        assertThat(result.tab()).isNull();
        assertThat(providerPresses()).isZero();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
    }


    @Test
    @DisplayName("기억한 방식으로 다시 요청했는데 다시 연 화면에 같은 글의 단추가 없으면 기억한 방식 대신 선택지를 보인다")
    void retryWithoutSameButtonShowsOptions() {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));
        when(saved.available()).thenReturn(true);
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        onFormSubmit = () -> pages.put(POPUP, page(ACCOUNT_LOGIN, List.of(), List.of()));
        assertThat(CardFollows.unfold(logins, OWNER, KEY, logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET))).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").approval()).isNotNull();
        // 다시 연 로그인 화면에는 그 단추가 사라지고 다른 단추만 남는다
        pages.put(LOGIN_TAB, page(SITE_LOGIN, List.of("username", "password"), List.of("Continue with Zeta")));

        LoginCardState again = approvals.retry(browser(OWNER), KEY, "STUCK");

        assertThat(again.method()).isNull();
        assertThat(again.providers()).extracting(LoginCardState.Choice::label).containsExactly("Continue with Zeta");
    }


    /** 처음 카드가 {@code example.com} 을 보인 뒤 간편 로그인을 누르지 못하고, 새로 연 로그인 탭이 다른 사이트로 옮겨 가게 한다. */
    private String movesWhilePressing() {
        refusePress = true;
        movedLogin = MOVED_LOGIN;
        LoginCardState shown = card();
        assertThat(shown.site()).isEqualTo("example.com");
        return idOf(shown, LABEL);
    }


    /** {@code site} 를 보이던 카드에서 아이디와 비밀번호를 낸다. */
    private LoginCardState submitShownOn(String site) {
        return logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET).shownOn(site), 41L);
    }


    /** 값을 넣지도 저장하지도 않고 새 사이트의 카드를 돌려줬는지 본다. */
    private void assertRefused(LoginCardState state, LoginValues sent) {
        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
        assertThat(state.site()).isEqualTo("other-login.com");
        assertThat(state.step()).isNotEqualTo(LoginStep.WORKING);
        assertThat(state.refusedReason()).as("값을 넣지 않은 까닭").isEqualTo("site_changed");
        assertThat(state.refusedSite()).isEqualTo("other-login.com");
        assertThat(sent.get("password")).get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));
    }


    @Test
    @DisplayName("옮겨 간 새 사이트의 화면을 읽는 중에 앞 사이트 카드의 값을 내면 넣지 않고 지우며 새 사이트의 카드를 돌려준다")
    void lateSubmitWhileReadingMovedSiteIsRefused() {
        providers.method(browser(OWNER), KEY, "STUCK", movesWhilePressing());
        LoginValues sent = values("username", USER, "password", SECRET).shownOn("example.com");

        LoginCardState state = logins.submit(browser(OWNER), KEY, "STUCK", sent, 41L);

        assertRefused(state, sent);
    }


    @Test
    @DisplayName("새 사이트의 화면을 다 읽은 뒤 앞 사이트 카드의 값을 내면 넣지 않고, 새 사이트의 카드에서 다시 내면 넣는다")
    void lateSubmitAfterMovedSiteIsJudgedIsRefused() {
        providers.method(browser(OWNER), KEY, "STUCK", movesWhilePressing());
        assertThat(card().site()).isEqualTo("other-login.com");
        LoginValues sent = values("username", USER, "password", SECRET).shownOn("example.com");

        LoginCardState state = logins.submit(browser(OWNER), KEY, "STUCK", sent, 41L);

        assertRefused(state, sent);
        assertThat(state.fields()).containsExactly("username", "password");
        submitShownOn("other-login.com");
        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
    }


    @Test
    @DisplayName("간편 로그인 누르기를 처리하는 동안 앞 사이트 카드의 값을 겹쳐 내면 누르기가 끝난 뒤의 사이트로 비교해 넣지 않는다")
    void submitOverlappingPressIsRefused() throws Exception {
        String id = movesWhilePressing();
        CountDownLatch pressing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        onPressRequest = () -> {
            pressing.countDown();
            try {
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
        };
        LoginValues sent = values("username", USER, "password", SECRET).shownOn("example.com");

        CompletableFuture<LoginCardState> press = CompletableFuture.supplyAsync(() -> providers.method(browser(OWNER), KEY, "STUCK", id));
        assertThat(pressing.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<LoginCardState> submit = CompletableFuture.supplyAsync(() -> logins.submit(browser(OWNER), KEY, "STUCK", sent, 41L));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!logins.entry(browser(OWNER), KEY).orElseThrow().lock.hasQueuedThreads() && System.nanoTime() < until) {
            Thread.sleep(5);
        }
        release.countDown();
        press.get(5, TimeUnit.SECONDS);

        assertRefused(submit.get(10, TimeUnit.SECONDS), sent);
    }


    @Test
    @DisplayName("첫 카드에서 바로 낸 값도 새로 연 로그인 탭이 다른 사이트로 옮겨 갔으면 넣지 않는다")
    void firstSubmitIsRefusedWhenLoginTabMovesToOtherSite() {
        movedLogin = MOVED_LOGIN;
        assertThat(card().site()).isEqualTo("example.com");
        LoginValues sent = values("username", USER, "password", SECRET).shownOn("example.com");

        LoginCardState state = logins.submit(browser(OWNER), KEY, "STUCK", sent, 41L);

        assertRefused(state, sent);
    }


    /** 다른 사이트로 옮겨 간 뒤 앞 사이트 카드의 값을 내 거절된 카드를 만든다. */
    private void refusedOnOtherSite() {
        providers.method(browser(OWNER), KEY, "STUCK", movesWhilePressing());
        assertThat(card().refusedReason()).as("값을 내기 전에는 까닭이 없다").isNull();
        assertThat(submitShownOn("example.com").refusedReason()).isEqualTo("site_changed");
    }


    @Test
    @DisplayName("다른 사이트라 값을 넣지 않은 까닭은 카드를 다시 읽어도, 다른 요청이 처리 중이어도 남고, 새 사이트의 카드에서 다시 내면 사라진다")
    void refusedReasonStaysUntilNextSubmit() throws Exception {
        refusedOnOtherSite();

        for (int i = 0; i < 2; i++) {
            LoginCardState later = card();
            assertThat(later.refusedReason()).isEqualTo("site_changed");
            assertThat(later.fields()).containsExactly("username", "password");
        }
        LoginCardState locked = viewWhileLocked(LoginStep.UNKNOWN);
        assertThat(locked.refusedReason()).isEqualTo("site_changed");
        assertThat(locked.site()).isEqualTo("other-login.com");

        LoginCardState again = submitShownOn("other-login.com");

        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
        assertThat(again.refusedReason()).isNull();
        assertThat(card().refusedReason()).as("카드를 다시 읽어도").isNull();
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().refusedReason).as("접힌 카드가 펼쳐질 때 알릴 까닭").isNull();
    }


    /** 열려 있는 로그인 탭이 스스로 그 주소의 로그인 화면으로 옮겨 간다. */
    private void loginTabMovesTo(String url) {
        pages.put(LOGIN_TAB, page(url, List.of("username", "password"), List.of()));
        replaceTarget(LOGIN_TAB, url);
    }


    /** 계정 로그인 탭이 옮겨 갔다. 값을 넣지 않은 까닭을 알리고, 넣을 칸 없이 실제 도메인과 주소 확인, 큰 "화면 열기" 를 보인 카드인지 본다. */
    private static void assertMovedProvider(LoginCardState state) {
        assertThat(state.refusedReason()).isEqualTo("site_changed");
        assertThat(state.refusedSite()).isEqualTo("other-login.com");
        assertThat(state.provider().site()).isEqualTo("other-login.com");
        assertThat(state.provider().confirmSite()).isTrue();
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).isEmpty();
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    /** 값을 넣지 않은 까닭과 옮겨 간 사이트만 알리고, 넣을 칸 없이 "화면 열기" 를 크게 보인 카드인지 본다. */
    private static void assertMovedAway(LoginCardState state) {
        assertThat(state.refusedReason()).isEqualTo("site_changed");
        assertThat(state.refusedSite()).isEqualTo("other-login.com");
        assertThat(state.site()).isEqualTo("other-login.com");
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).isEmpty();
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("열어 둔 로그인 탭이 스스로 다른 사이트로 옮겨 간 뒤 낸 값은 넣지 않고 까닭과 그 사이트만 알리며, 그 사이트 이름으로 다시 내도 넣지 않고, 원래 사이트로 돌아오면 다시 받는다")
    void submitAfterLoginTabMovedAwayIsExplained() throws Exception {
        refusePress = true;
        providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), LABEL));
        LoginCardState shown = card();
        assertThat(shown.site()).isEqualTo("example.com");
        assertThat(shown.fields()).containsExactly("username", "password");
        loginTabMovesTo(MOVED_LOGIN);

        assertMovedAway(submitShownOn("example.com"));

        assertMovedAway(card());
        assertMovedAway(viewWhileLocked(LoginStep.CREDENTIALS));
        assertMovedAway(submitShownOn("other-login.com"));
        assertThat(typed).as("옮겨 간 사이트에는 어떤 제출도 넣지 않는다").isEmpty();
        assertThat(savedSites).isEmpty();

        loginTabMovesTo(SITE_LOGIN);
        LoginCardState back = card();
        assertThat(back.site()).isEqualTo("example.com");
        assertThat(back.fields()).containsExactly("username", "password");
        assertThat(back.refusedReason()).as("돌아온 카드에도 까닭이 남는다").isEqualTo("site_changed");
        assertThat(back.refusedSite()).as("지금 사이트가 아니라 옮겨 갔던 사이트다").isEqualTo("other-login.com");
        submitShownOn("example.com");
        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
    }


    @Test
    @DisplayName("열어 둔 로그인 탭이 다른 사이트의 로그인 화면으로 옮겨 가 낸 값을 넣지 않은 카드는 「로그인을 마쳤어요」 를 눌러도 닫지 않는다")
    void doneIsRefusedOnMovedAwayTab() throws Exception {
        refusePress = true;
        providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), LABEL));
        card();
        loginTabMovesTo(MOVED_LOGIN);
        assertMovedAway(submitShownOn("example.com"));
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class));

        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), KEY, null, null, () -> false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));

        assertThat(finish.loggedIn(browser(OWNER), KEY)).isFalse();
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("값을 낸 뒤 옮겨 간 탭에 확인 창이 떠 화면을 읽지 못하면, 까닭은 남기고 원래 사이트의 칸은 보이지 않는다")
    void dialogOnMovedAwayTabKeepsReasonWithoutFields() {
        refusePress = true;
        choose(LABEL);
        card();
        loginTabMovesTo(MOVED_LOGIN);
        assertMovedAway(submitShownOn("example.com"));
        logins.entry(browser(OWNER), KEY).orElseThrow().dialogOpen = true;

        LoginCardState unread = card();

        assertThat(unread.site()).isEqualTo("example.com");
        assertThat(unread.fields()).isEmpty();
        assertThat(unread.method()).isNull();
        assertThat(unread.refusedReason()).isEqualTo("site_changed");
        assertThat(unread.refusedSite()).isEqualTo("other-login.com");
    }


    @Test
    @DisplayName("값을 넣지 않은 새 사이트에 기억한 간편 로그인과 저장한 로그인이 있어도, 카드를 읽는 것만으로 서버가 단추를 누르거나 저장한 값을 넣지 않는다")
    void refusedCardNeverLogsInByItself() {
        when(saved.available()).thenReturn(true);
        when(saved.method(OWNER, "other-login.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));
        providers.method(browser(OWNER), KEY, "STUCK", movesWhilePressing());
        // 앞서 누르지 못한 단추 때문에 기억한 방식을 숨기던 표시를 지워, 새 사이트의 방식이 카드에 오게 한다
        logins.entry(browser(OWNER), KEY).orElseThrow().methodMissing = false;
        card();
        int pressed = service.requests(Action.PRESS).size();
        submitShownOn("example.com");

        LoginCardState refused = card();

        assertThat(refused.site()).isEqualTo("other-login.com");
        assertThat(refused.refusedReason()).isEqualTo("site_changed");
        assertThat(refused.refusedSite()).isEqualTo("other-login.com");
        assertThat(refused.method()).as("사람이 누를 기억한 방식").isNotNull();
        assertThat(service.requests(Action.PRESS)).hasSize(pressed);
        assertThat(typed).isEmpty();
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).open(anyLong(), anyString(), anySet(), anyBoolean());
    }


    @Test
    @DisplayName("열어 둔 로그인 탭이 다른 사이트의 칸 없는 사람 할 일 화면으로 옮겨 간 뒤 낸 값은 넣지 않고, 카드를 확인했다는 줄로 접지 않고 까닭을 돌려준다")
    void submitAfterLoginTabMovedToHumanStepIsNotFolded() throws Exception {
        refusePress = true;
        providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), LABEL));
        assertThat(card().site()).isEqualTo("example.com");
        pages.put(LOGIN_TAB, page(MOVED_CHECK, List.of(), List.of()));
        replaceTarget(LOGIN_TAB, MOVED_CHECK);

        assertMovedAway(submitShownOn("example.com"));

        LoginEntry entry = logins.entry(browser(OWNER), KEY).orElseThrow();
        assertThat(entry.pressedKind).as("뒤 따라가기가 다시 펼칠 접힌 카드가 없다").isNull();
        assertThat(entry.folded).isNull();
        assertMovedAway(card());
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("탭이 다른 사이트로 옮겨 가 넣지 않은 까닭을 지운 뒤에도, 탭이 그 사이트에 있는 동안은 넣을 칸을 다시 보이지 않고 원래 사이트로 돌아오면 보인다")
    void movedAwayTabKeepsFieldsHiddenAfterReasonIsCleared() throws Exception {
        refusePress = true;
        providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), LABEL));
        card();
        loginTabMovesTo(MOVED_LOGIN);
        assertMovedAway(submitShownOn("example.com"));

        logins.entry(browser(OWNER), KEY).orElseThrow().refusedReason = null;

        LoginCardState cleared = card();
        assertThat(cleared.refusedReason()).isNull();
        assertThat(cleared.site()).isEqualTo("other-login.com");
        assertThat(cleared.fields()).isEmpty();
        assertThat(cleared.screen()).isEqualTo(LoginCardState.PRIMARY);

        loginTabMovesTo(SITE_LOGIN);
        LoginCardState back = card();
        assertThat(back.site()).isEqualTo("example.com");
        assertThat(back.fields()).containsExactly("username", "password");
    }


    @Test
    @DisplayName("다른 사이트라 넣지 않은 뒤 화면을 열고 탭이 아직 그 사이트일 때 다 했어요를 누르면, 그 사이트의 칸을 원래 사이트 이름으로 보이지 않는다")
    void doneOnMovedAwayTabKeepsFieldsHidden() throws Exception {
        refusePress = true;
        providers.method(browser(OWNER), KEY, "STUCK", idOf(card(), LABEL));
        card();
        loginTabMovesTo(MOVED_LOGIN);
        assertMovedAway(submitShownOn("example.com"));
        logins.screen(browser(OWNER), KEY, "STUCK");

        LoginCardState done = logins.done(browser(OWNER), KEY);

        assertThat(done.refusedReason()).isNull();
        assertThat(done.site()).isEqualTo("other-login.com");
        assertThat(done.fields()).isEmpty();
        assertThat(done.screen()).isEqualTo(LoginCardState.PRIMARY);

        loginTabMovesTo(SITE_LOGIN);
        LoginCardState back = logins.done(browser(OWNER), KEY);
        assertThat(back.site()).isEqualTo("example.com");
        assertThat(back.fields()).containsExactly("username", "password");
    }


    /** 까닭은 지웠지만 탭이 아직 다른 사이트에 있어, 칸 없이 그 사이트와 "화면 열기" 만 크게 보인 카드인지 본다. */
    private static void assertFieldsHidden(LoginCardState state) {
        assertThat(state.refusedReason()).isNull();
        assertThat(state.site()).isEqualTo("other-login.com");
        assertThat(state.fields()).isEmpty();
        assertThat(state.providers()).isEmpty();
        assertThat(state.method()).isNull();
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("다른 사이트로 옮겨 간 뒤 앞 카드에 남은 기억한 간편 로그인을 누르면, 그 사이트의 칸을 원래 사이트 이름으로 보이지 않는다")
    void rememberedMethodOnMovedAwayTabKeepsFieldsHidden() throws Exception {
        when(saved.method(OWNER, "example.com")).thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", List.of()).confirmedByUser()));
        refusePress = true;
        String remembered = card().method().id();
        providers.method(browser(OWNER), KEY, "STUCK", remembered);
        assertThat(card().fields()).containsExactly("username", "password");
        loginTabMovesTo(MOVED_LOGIN);
        assertMovedAway(submitShownOn("example.com"));

        assertFieldsHidden(providers.method(browser(OWNER), KEY, "STUCK", remembered));

        assertFieldsHidden(card());
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인의 계정 화면이 다른 사이트로 옮겨 간 뒤 앞 카드의 간편 로그인을 다시 누르면, 그 사이트의 칸을 계정 사이트 이름으로 보이지 않고 값을 넣지 않은 까닭도 계속 보인다")
    void methodAgainOnMovedAwayAccountTabKeepsFieldsHidden() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        String id = idOf(card(), LABEL);
        assertThat(choose(LABEL).fields()).containsExactly("username", "password");
        pages.put(POPUP, page(MOVED_LOGIN, List.of("username", "password"), List.of()));
        replaceTarget(POPUP, MOVED_LOGIN);
        assertMovedProvider(submitShownOn("momo-id.net"));

        LoginCardState again = providers.method(browser(OWNER), KEY, "STUCK", id);

        assertMovedProvider(again);
        assertThat(again.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(again.refusedReason()).as("새로 누른 단추가 없어 까닭이 남는다").isEqualTo("site_changed");
        assertThat(card().refusedReason()).as("카드를 다시 읽어도").isEqualTo("site_changed");
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("저장할 값을 다시 넣어 달라는 카드가 떠 있을 때 다른 창에 남은 앞 카드의 간편 로그인을 누르면, 다시 넣는 칸이 그대로 남고 다시 낸 값을 저장한다")
    void methodWhileReenteringKeepsReenterCard() {
        when(saved.available()).thenReturn(true);
        onProviderPress = () -> openPopup(POPUP, page("https://login.shop.example.com/form", List.of("username", "password"), List.of()));
        String id = idOf(card(), LABEL);
        choose(LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        pages.put(POPUP, page("https://login.shop.example.com/home", List.of(), List.of()));
        replaceTarget(POPUP, "https://login.shop.example.com/home");
        LoginCardState asked = logins.done(browser(OWNER), KEY);
        assertThat(asked.notice()).isEqualTo("reenter");

        assertThat(providers.method(browser(OWNER), KEY, "STUCK", id)).isEqualTo(asked);

        submitShownOn("example.com");
        assertThat(typed).isEmpty();
        assertThat(savedSites).containsExactly("example.com@login.shop.example.com");
        assertThat(savedUsernames).containsExactly("example.com:" + USER);
    }


    @Test
    @DisplayName("간편 로그인을 누르지 않고 원격 화면으로 마쳐 값을 다시 받는 동안, 앞 카드의 간편 로그인을 눌러도 단추를 누르지 않고 다시 낸 값을 저장한다")
    void methodWhileReenteringWithoutProviderKeepsReenterCard() {
        when(saved.available()).thenReturn(true);
        String id = idOf(card(), LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        loginTabReturns();
        LoginCardState asked = logins.done(browser(OWNER), KEY);
        assertThat(asked.notice()).isEqualTo("reenter");
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().provider).isNull();

        assertThat(providers.method(browser(OWNER), KEY, "STUCK", id)).isEqualTo(asked);

        assertThat(service.requests(Action.PRESS)).isEmpty();
        submitShownOn("example.com");
        assertThat(savedSites).containsExactly("example.com@www.shop.example.com");
        assertThat(savedUsernames).containsExactly("example.com:" + USER);
    }


    @Test
    @DisplayName("저장할 값을 다시 받는 동안 값을 넣지 않은 까닭이 보일 때 앞 카드의 간편 로그인을 누르면, 까닭을 지우고 다음 카드 읽기에도 다시 보이지 않는다")
    void methodWhileReenteringForgetsRefusedReason() {
        when(saved.available()).thenReturn(true);
        String id = idOf(card(), LABEL);
        logins.screen(browser(OWNER), KEY, "STUCK");
        loginTabReturns();
        LoginCardState asked = logins.done(browser(OWNER), KEY);
        assertThat(asked.notice()).isEqualTo("reenter");
        assertThat(submitShownOn("other-login.com").refusedReason()).isEqualTo("site_changed");
        assertThat(logins.view(browser(OWNER), KEY, "STUCK").refusedReason()).isEqualTo("site_changed");

        assertThat(providers.method(browser(OWNER), KEY, "STUCK", id)).isEqualTo(asked);

        assertThat(logins.view(browser(OWNER), KEY, "STUCK")).as("다음 카드 읽기").isEqualTo(asked);
        assertThat(savedSites).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인이 연 다른 사이트의 창을 판단이 원래 사이트라고 답해도, 그 창을 다시 판단하기 전에 낸 원래 사이트의 값을 넣지 않는다")
    void siteValuesNeverFillOtherSitePopup() {
        onProviderPress = () -> openPopup(POPUP, page(MOVED_LOGIN, List.of("username", "password"), List.of()));
        choose(LABEL);
        Page shown = pages.get(POPUP);
        pages.put(POPUP, page("about:blank", List.of(), List.of()));
        submitShownOn("example.com");
        assertThat(typed).isEmpty();
        pages.put(POPUP, shown);

        LoginCardState state = submitShownOn("example.com");

        assertThat(state.provider().site()).isEqualTo("other-login.com");
        assertThat(state.provider().confirmSite()).isTrue();
        assertThat(typed).isEmpty();
        assertThat(savedSites).isEmpty();
        assertThat(state.refusedReason()).isEqualTo("site_changed");
        assertThat(state.fields()).isEmpty();
    }


    @Test
    @DisplayName("간편 로그인이 연 창이 같은 사이트의 다른 호스트이면, 그 창을 다시 판단하기 전에 낸 값도 넣는다")
    void siteValuesFillSameSitePopupBeforeJudged() {
        submitToUnjudgedPopup("https://login.shop.example.com/form", "example.com");

        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
    }


    @Test
    @DisplayName("간편 로그인이 연 계정 창이면, 그 창을 다시 판단하기 전에 낸 계정 사이트의 값도 넣는다")
    void accountValuesFillAccountPopupBeforeJudged() {
        submitToUnjudgedPopup(ACCOUNT_LOGIN, "momo-id.net");

        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
    }


    /** 간편 로그인이 연 창이 새로 열리는 중이라 읽지 못할 때 값을 내고, 창이 다시 보이면 카드를 읽기 전에 한 번 더 낸다. */
    private LoginCardState submitToUnjudgedPopup(String popup, String site) {
        onProviderPress = () -> openPopup(POPUP, page(popup, List.of("username", "password"), List.of()));
        choose(LABEL);
        Page shown = pages.get(POPUP);
        pages.put(POPUP, page("about:blank", List.of(), List.of()));
        submitShownOn(site);
        assertThat(typed).isEmpty();
        assertThat(logins.entry(browser(OWNER), KEY).orElseThrow().shown).as("다시 열린 창의 판단이 아직 없다").isNull();

        pages.put(POPUP, shown);
        return submitShownOn(site);
    }


    @Test
    @DisplayName("로그인 탭이 다른 사이트로 옮겨 간 카드는 공개 이름과 그림을 찾을 호스트가 없고, 원래 사이트의 호스트를 그 사이트의 것으로 주지 않는다")
    void movedAwayCardHasNoDisplayHost() {
        refusePress = true;
        choose(LABEL);
        assertThat(card().site()).isEqualTo("example.com");
        loginTabMovesTo(MOVED_LOGIN);
        LoginCardState moved = submitShownOn("example.com");

        assertMovedAway(moved);
        assertThat(moved.publicSiteName()).isNull();
        assertThat(moved.faviconDataUri()).isNull();
        assertThat(logins.displayHost(OWNER, KEY, moved.site(), false)).isNull();
        assertThat(logins.displayHost(OWNER, KEY, "example.com", false)).isEqualTo("www.shop.example.com");
    }


    @Test
    @DisplayName("다시 낸 값도 앞 사이트를 보이던 카드의 것이면 또 넣지 않고 까닭을 다시 알린다")
    void refusedReasonIsShownAgain() {
        refusedOnOtherSite();

        assertThat(submitShownOn("example.com").refusedReason()).isEqualTo("site_changed");

        assertThat(card().refusedReason()).isEqualTo("site_changed");
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("다른 사이트라 값을 넣지 않은 까닭은 원격 화면을 열면 사라진다")
    void openedScreenForgetsRefusedReason() throws Exception {
        refusedOnOtherSite();

        logins.screen(browser(OWNER), KEY, "STUCK");

        assertThat(viewWhileLocked(LoginStep.CREDENTIALS).refusedReason()).isNull();
        assertThat(card().refusedReason()).isNull();
    }


    @Test
    @DisplayName("다른 사이트라 값을 넣지 않은 까닭은 간편 로그인을 고르면 사라진다")
    void pressedProviderForgetsRefusedReason() {
        refusedOnOtherSite();
        refusePress = false;
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));

        assertThat(choose(LABEL).refusedReason()).isNull();
        assertThat(card().refusedReason()).isNull();
    }


    @Test
    @DisplayName("로그인 탭이 같은 사이트의 하위 도메인으로 옮겨 가면 카드에서 낸 값을 그대로 넣는다")
    void submitIsAcceptedOnSubdomainOfShownSite() {
        movedLogin = "https://id.shop.example.com/signin";
        card();

        submitShownOn("example.com");

        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
    }


    @Test
    @DisplayName("카드의 사이트를 알리지 않는 앞 버전 웹의 제출은 지금처럼 넣는다")
    void submitWithoutShownSiteIsAccepted() {
        card();

        logins.submit(browser(OWNER), KEY, "STUCK", values("username", USER, "password", SECRET), 41L);

        assertThat(typed).containsExactly(LOGIN_TAB + ":" + USER, LOGIN_TAB + ":" + SECRET);
    }


    @Test
    @DisplayName("간편 로그인의 계정 화면에는 계정 사이트를 보이던 카드의 값만 넣고, 원래 사이트를 보이던 카드의 값은 넣지 않는다")
    void accountScreenTakesOnlyValuesShownOnAccountSite() {
        onProviderPress = () -> openPopup(POPUP, page(ACCOUNT_LOGIN, List.of("username", "password"), List.of()));
        LoginCardState account = choose(LABEL);
        assertThat(account.provider().site()).isEqualTo("momo-id.net");

        LoginCardState refused = submitShownOn("example.com");

        assertThat(typed).isEmpty();
        assertThat(refused.provider().site()).isEqualTo("momo-id.net");
        submitShownOn("momo-id.net");
        assertThat(typed).containsExactly(POPUP + ":" + USER, POPUP + ":" + SECRET);
    }


    /** 간편 로그인 단추가 "소셜 로그인" 탭 안에 접힌 로그인 화면이다. 첫 누르기가 탭을 열고 다음 누르기가 계정 사이트를 거쳐 돌아온다. */
    private void foldedProviders() {
        Page folded = page(SITE_LOGIN, List.of("username", "password"), List.of(LABEL, "Continue with Zeta"));
        folded.tab = "소셜 로그인";
        pages.put("STUCK", folded);
        onProviderPress = () -> {
            Page now = pages.get(LOGIN_TAB);
            if (now.tab != null) {
                pages.put(LOGIN_TAB, new Page(now.url, now.origin, now.kinds, now.providers));
                return;
            }
            documentRequest(LOGIN_TAB, "F1", "https://accounts.momo-id.net/authorize?state=x");
            loginTabReturns();
        };
    }


    @Test
    @DisplayName("기억한 간편 로그인 단추가 접혀 있으면 다시 로그인이 새 로그인 탭에서 여는 탭을 먼저 누르고 다시 판단해 그 단추로 로그인한다")
    void reloginOpensFoldedRememberedProvider() {
        foldedProviders();
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(LABEL, "모모", "momo-id.net", List.of()).confirmedByUser(), 0));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(judgeInputs.getFirst()).as("제공자 등록 도메인을 아는 방식도 판단에 알린다").contains("\"rememberedProvider\":\"" + LABEL + "\"");
        assertThat(result.done()).isTrue();
        assertThat(providerPresses()).as("여는 탭과 간편 로그인 단추를 한 번씩 누른다").isEqualTo(2);
        verify(saved).markAttempt(OWNER, "example.com");
        verify(saved, never()).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    @Test
    @DisplayName("여는 탭을 눌러도 기억한 간편 로그인 단추가 나오지 않으면 다른 단추를 누르지 않고 method_missing 을 남긴다")
    void reloginStopsWhenOpenedTabHasOtherProviders() {
        foldedProviders();
        when(saved.available()).thenReturn(true);
        rows.put("example.com",
            new ReloginOrder.Row(true, false, LoginMethod.provider("없는로 로그인", "없는", "missing-id.net", List.of()).confirmedByUser(), 0));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isFalse();
        assertThat(providerPresses()).as("여는 탭만 누른다").isEqualTo(1);
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        assertThat(cdp.closed).contains(LOGIN_TAB);
    }


    @Test
    @DisplayName("여는 탭을 누른 뒤의 화면을 판단이 원래 사이트로 보지 않으면 기억한 간편 로그인 단추가 보여도 누르지 않는다")
    void reloginStopsWhenOpenedScreenIsNotSite() {
        foldedProviders();
        onProviderPress = () -> {
            Page now = pages.get(LOGIN_TAB);
            Page opened = new Page(now.url, now.origin, now.kinds, now.providers);
            opened.unknownService = true;
            pages.put(LOGIN_TAB, opened);
        };
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(LABEL, "모모", "momo-id.net", List.of()).confirmedByUser(), 0));

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isFalse();
        assertThat(providerPresses()).as("여는 탭만 누른다").isEqualTo(1);
    }


    /** 화면에 없는 제공자를 기억해 둔다. */
    private void rememberedElsewhere() {
        when(saved.available()).thenReturn(true);
        rows.put("example.com",
            new ReloginOrder.Row(true, false, LoginMethod.provider("없는로 로그인", "없는", "missing-id.net", List.of()).confirmedByUser(), 0));
    }


    @Test
    @DisplayName("기억한 방식이 화면에 없는데 판단이 다른 제공자의 단추를 스스로 누를 단추로도 고르면, 다시 로그인이 로그인 탭을 열지 않고 그 단추도 누르지 않는다")
    void reloginNeverPressesOtherProviderAsAuto() {
        rememberedElsewhere();
        Page wrong = page(SITE_LOGIN, List.of("username", "password"), List.of(LABEL));
        wrong.providerAsAuto = true;
        pages.put("STUCK", wrong);

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isFalse();
        assertThat(providerPresses()).as("사람 없이 다른 제공자의 단추를 누르지 않는다").isZero();
        assertThat(service.requests(Action.OPEN)).isEmpty();
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
    }


    @Test
    @DisplayName("여는 탭을 누른 뒤 판단이 다른 제공자의 단추를 스스로 누를 단추로도 고르면, 여는 탭만 누르고 그 단추는 누르지 않는다")
    void unfoldNeverPressesOtherProviderAsAuto() {
        foldedProviders();
        rememberedElsewhere();
        onProviderPress = () -> {
            Page now = pages.get(LOGIN_TAB);
            Page opened = new Page(now.url, now.origin, now.kinds, List.of(LABEL));
            opened.providerAsAuto = true;
            pages.put(LOGIN_TAB, opened);
        };

        Relogin result = relogin.attempt(browser(OWNER), "STUCK", 41L);

        assertThat(result.done()).isFalse();
        assertThat(providerPresses()).as("여는 탭만 누른다").isEqualTo(1);
        verify(saved).record(OWNER, "example.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
    }


    @Test
    @DisplayName("카드에서 기억한 간편 로그인을 눌렀는데 그 단추가 접혀 있으면 여는 탭을 먼저 누르고 그 단추로 로그인한다")
    void cardOpensFoldedRememberedProvider() {
        foldedProviders();
        when(saved.method(OWNER, "example.com"))
            .thenReturn(Optional.of(LoginMethod.provider(LABEL, "모모", "momo-id.net", List.of()).confirmedByUser()));
        LoginCardState remembered = card();

        LoginCardState pressed = CardFollows.unfold(logins, OWNER, KEY, providers.method(browser(OWNER), KEY, "STUCK", remembered.method().id()));

        assertThat(pressed.step()).isEqualTo(LoginStep.DONE);
        assertThat(providerPresses()).as("여는 탭과 간편 로그인 단추를 한 번씩 누른다").isEqualTo(2);
    }


    /** 사이트 줄에 그 글의 간편 로그인 방식만 기억해 둔다. */
    private void remembered(String label) {
        when(saved.available()).thenReturn(true);
        rows.put("example.com", new ReloginOrder.Row(true, false, LoginMethod.provider(label, label.split("로 ")[0], List.of()).confirmedByUser(), 0));
    }
}
