package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.BrowserHostAssembly;
import com.bifos.assistant.browser.application.BrowserHostServers;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

/** 저장한 로그인을 넣는 동안 Docker 프록시에 컨테이너를 묻는 횟수와 자리를 고정한다. 저장한 값을 고르는 일은 {@code SavedLoginFillTest} 가 본다. */
@BackendIntegrationTest
@Timeout(20)
class LoginFillRequestCountTest {

    private static final long USER = 101L;
    private static final BrowserKey KEY = browser(USER);
    private static final String TAB = "LOGIN1";
    private static final String LOGIN = "https://accounts.example.com/login";
    private static final String HOME = "https://www.example.com/home";

    @Autowired
    UserBrowserRepository repository;

    @TempDir
    Path root;

    private final AtomicBoolean submitted = new AtomicBoolean();
    private BrowserHostServers servers;
    private BrowserHostAssembly host;


    @BeforeEach
    void setUp() {
        servers = new BrowserHostServers(root, UserBrowserService.profileKey(USER));
        host = new BrowserHostAssembly(servers, root, repository, null);
        servers.answer("login.read", ignored -> submitted.get() ? screen(HOME, 2000, "", "") : screen(LOGIN, 1000, """
            {"n":0,"kind":"username","empty":true},{"n":1,"kind":"password","empty":true}""", """
            {"n":0,"tag":"input","type":"text","label":"아이디","form":0,"signature":"s0","identity":"i0"},
            {"n":1,"tag":"input","type":"password","label":"비밀번호","form":0,"signature":"s1","identity":"i1"},
            {"n":2,"tag":"button","type":"submit","label":"로그인","form":0,"signature":"s2","identity":"i2"}"""));
        servers.answer("login.fill", ignored -> {
            submitted.set(true);
            return "{\"submitted\":true}";
        });
        host.browsers.create(USER);
        host.browsers.start(USER);
    }


    @AfterEach
    void tearDown() {
        servers.close();
    }


    @Test
    @DisplayName("저장한 로그인 넣기는 탭을 쥘 때와 넣기 전에 한 번씩 묻고, 제출 결과를 기다리는 동안에는 묻지 않는다")
    void asksTwiceBeforeFilling() {
        LoginReads reads = new LoginReads(host.tabs, host.usage, host.loginHold, host.loginLink, host.screenLink);
        BrowserLoginDriver driver = new BrowserLoginDriver(host.tabs, host.loginHold, host.usage, host.agentTabs, new BrowserWorkPages(), reads,
            host.loginLink, mock(SiteDisplayRefresh.class));
        driver.timing(Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofSeconds(5));
        LoginFill fill = new LoginFill(driver, mock(LoginJudging.class), reads, host.loginLink);
        LoginValues values = new LoginValues(Map.of("username", bytes("synthetic-username"), "password", bytes("synthetic-password")));
        try (BrowserUsageHandle ignored = host.loginHold.guard(BrowserKeys.browser(USER), TAB)) {
            LoginEntry entry = entry(reads);
            servers.forget();

            assertThat(fill.fill(entry, values).orElseThrow().submitted()).isTrue();
        }

        List<String> events = servers.events();
        assertThat(events).startsWith("inspect c1", "inspect c1", "c1 login.read", "c1 login.read", "c1 login.fill");
        // 화면이 이어지는지 보는 횟수는 시간에 달려 있어 고정하지 않는다
        assertThat(events.subList(5, events.size())).isNotEmpty().containsOnly("c1 login.read");
    }


    /** 카드가 지금 화면을 보고 아이디, 비밀번호 칸과 제출 단추를 고른 진행 기록이다. */
    private LoginEntry entry(LoginReads reads) {
        LoginScreenDigest digest = reads.with(KEY, target -> reads.read(target, TAB, "login", List.of(), BrowserScreenLink.LOGIN)).orElseThrow().digest();
        LoginEntry entry = new LoginEntry(KEY, host.clock.instant());
        entry.site = "example.com";
        entry.tab = new LoginTab(TAB, "accounts.example.com", null);
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read(
            "{\"login\":true,\"stage\":\"credentials\",\"username\":0,\"passwordField\":1,\"submit\":2}", digest).orElseThrow(), digest, host.clock.instant());
        return entry;
    }


    private static String screen(String url, int origin, String fields, String elements) {
        return """
            {"documents":[{"id":"TOP","url":"%1$s"}],"frames":[{"frameId":"TOP",
            "form":{"top":true,"url":"%1$s","timeOrigin":%2$d,"newPassword":false,"fields":[%3$s]},
            "screen":{"top":true,"url":"%1$s","timeOrigin":%2$d,"texts":[],"elements":[%4$s]}}]}""".formatted(url, origin, fields, elements);
    }


    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
