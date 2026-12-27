package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserHealth;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.Opening;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.BrowserServiceFiles;
import com.bifos.assistant.browser.service.application.BrowserServiceGate;
import com.bifos.assistant.browser.service.application.BrowserServiceScreens;
import com.bifos.assistant.browser.service.application.BrowserServiceSecret;
import com.bifos.assistant.browser.service.application.BrowserServiceWindows;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.infra.HttpBrowserServiceTransport;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.shared.config.LiveProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Docker 를 쓰지 않는 {@link ProcessBrowserHost} 가 같은 계약을 지키는지 실제 Chromium 과 실제 브라우저 서비스로 본다.
 *
 * <p>환경 변수 {@code TEST_CHROMIUM} 의 실행 파일과 {@code browser/} 의 설치된 패키지, {@code node} 가 있어야 돈다. {@code TEST_CHROMIUM} 이 없으면
 * 건너뛰되, {@code REQUIRE_TEST_CHROMIUM} 이 있으면 실패한다. 이 테스트를 맡은 CI 작업이 그 변수를 준다.
 *
 * <p>1, 15, 16, 18번은 다시 정의한다. 계약 테스트는 켠 직후의 빈 화면을 읽어 성공이 오기를 바라지만, 실제 서비스는 주소가 없는 화면을
 * {@code blocked_site} 로 거절한다. 그래서 읽기 전에 합성 화면으로 보내는 것만 다르고 보는 것은 같다.
 */
class ProcessBrowserHostContractTest extends BrowserHostContractTest {

    private static final String SITE = "http://shop.example.org/";
    private static final String SIGNED_IN = "로그인한 화면";
    private static final String SIGNED_OUT = "로그인 전 화면";
    private static final String COOKIE = "example-login=yes";
    private static final BrowserScreenLink.Rules RULES = new BrowserScreenLink.Rules(List.of(), Set.of(), Set.of());

    @TempDir
    Path root;

    private HttpServer site;
    private BrowserProcesses processes;
    private Deployment now;
    /** 다시 뜰 때마다 열쇠의 바탕이 바뀌는 설치다. 앞의 브라우저를 다루지 못한다고 답해야 한다. */
    private ServerSecrets secrets = mock(ServerSecrets.class);
    private final Map<String, String> pages = new ConcurrentHashMap<>();


    @AfterEach
    void stop() {
        try {
            if (processes != null) {
                processes.close();
            }
        } finally {
            if (site != null) {
                site.stop(0);
            }
        }
    }


    @Override
    protected Deployment boot() {
        if (processes == null) {
            processes = new BrowserProcesses(root, chromium(), openSite());
        }
        var secret = new BrowserServiceSecret(secrets);
        var settings = LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(true, "http://unused.example.com", "unused", "unused", 1,
            root.toString(), "/unused", "/unused", 1024, 1.0, 256, 256, 2, Duration.ofMinutes(10), LIMIT, Duration.ofMinutes(30),
            Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null));
        var routes = new ProcessBrowserHost.Routes(secret);
        var client = new BrowserServiceClient(routes, new HttpBrowserServiceTransport(), settings, Clock.systemUTC());
        var host = new ProcessBrowserHost(processes, routes, secret, new BrowserServiceGate(client, settings));
        now = new Deployment(host, new BrowserServiceScreens(client), new BrowserServiceWindows(client), new BrowserServiceFiles(client));
        return now;
    }


    private static String chromium() {
        String chromium = System.getenv("TEST_CHROMIUM");
        boolean given = chromium != null && !chromium.isBlank();
        if (System.getenv("REQUIRE_TEST_CHROMIUM") != null) {
            assertThat(given).as("이 작업은 실제 Chromium 으로 돌아야 한다. TEST_CHROMIUM 이 없다").isTrue();
        }
        assumeTrue(given, "TEST_CHROMIUM 이 없어 건너뛴다");
        return chromium;
    }


    /** 이 테스트가 만든 화면만 내주는 사이트다. 실제 사이트에는 가지 않는다. */
    private int openSite() {
        try {
            site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        site.createContext("/", this::answer);
        site.start();
        return site.getAddress().getPort();
    }


    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        List<String> cookies = exchange.getRequestHeaders().getOrDefault("Cookie", List.of());
        String text = pages.getOrDefault(path, cookies.contains(COOKIE) ? SIGNED_IN : SIGNED_OUT);
        if (path.equals("/sign-in")) {
            exchange.getResponseHeaders().add("Set-Cookie", COOKIE + "; Max-Age=86400; Path=/");
        }
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        byte[] body = ("<!doctype html><title>example</title><p>" + text + "</p>").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        try (exchange) {
            exchange.getResponseBody().write(body);
        }
    }


    @Override
    @Test
    @DisplayName("1. 켜면 화면 포트가 서비스에 닿고 창은 빈 화면 하나이며, 화면을 열면 읽을 수 있다")
    void opensBlankReadableBrowser() {
        BrowserRef browser = open();

        assertThat(now.windows().windows(new Target(browser))).extracting(BrowserWindow::url).containsExactly("about:blank");
        assertThat(now.host().health(browser, BrowserUse.AUTOMATION, false)).isEqualTo(BrowserHealth.USABLE);
        assertThat(read(browser)).as("빈 화면은 서비스가 받아서 거절한다")
            .isInstanceOfSatisfying(BrowserScreenLink.Refused.class, refused -> assertThat(refused.code()).isEqualTo("blocked_site"));

        show(browser, "첫 화면");
        assertThat(text(browser)).contains("첫 화면");
    }


    @Override
    @Test
    @DisplayName("15. 돌고 있지만 부를 길이 없으면 UNROUTABLE 이고, 길이 다시 생기면 화면을 읽을 수 있다")
    void reportsMissingRoute() {
        BrowserRef browser = open();
        show(browser, "길이 있을 때의 화면");
        hideRoute(browser);

        assertThat(now.host().locate(browser)).isFalse();
        assertThat(now.host().health(browser, BrowserUse.AUTOMATION, false)).isEqualTo(BrowserHealth.UNROUTABLE);

        restoreRoute(browser);
        assertThat(now.host().locate(browser)).isTrue();
        assertThat(text(browser)).contains("길이 있을 때의 화면");
    }


    @Override
    @Test
    @DisplayName("16. 길을 한 번 찾으면 화면 동작을 여러 번 해도 곳에 묻지 않고, 그사이 곳이 답하지 않아도 끝난다")
    void screensUseFoundRoute() {
        BrowserRef browser = open();
        assertThat(now.host().locate(browser)).isTrue();
        int before = hostCalls();

        show(browser, "첫 화면");
        assertThat(text(browser)).contains("첫 화면");
        assertThat(text(browser)).contains("첫 화면");
        assertThat(hostCalls()).isEqualTo(before);

        disconnectHost();
        assertThat(text(browser)).contains("첫 화면");
    }


    @Override
    @Test
    @DisplayName("18. 같은 프로필로 새 브라우저를 켜는 사이 앞의 번호를 버려도 새 브라우저의 켜기가 끝난다")
    void discardLeavesNewKey() {
        BrowserRef first = open();
        duringNextOpen(() -> now.host().discard(first));

        BrowserRef second = open();

        show(second, "새 화면");
        assertThat(text(second)).contains("새 화면");
    }


    @Test
    @DisplayName("다시 뜬 뒤 앞의 브라우저를 다룬다고 답하면 열린 화면을 실제로 읽고, 못 다룬다고 답하면 닿지 못한다")
    void readsEarlierScreenOnlyWithStoredSecret() {
        BrowserRef unknown = open();
        show(unknown, "앞 화면");

        boot();

        assertThat(now.host().controlsEarlierBrowsers()).isFalse();
        assertThat(now.host().locate(unknown)).isTrue();
        assertThat(read(unknown)).isInstanceOf(BrowserScreenLink.Unreachable.class);

        String stored = Base64.getEncoder().encodeToString(new byte[ServiceKeys.KEY_BYTES]);
        when(secrets.available()).thenReturn(true);
        when(secrets.read(BrowserServiceSecret.SECRET_NAME)).thenReturn(Optional.of(stored));
        boot();
        BrowserRef known = open();
        show(known, "이어질 화면");

        boot();

        assertThat(now.host().controlsEarlierBrowsers()).isTrue();
        assertThat(now.host().locate(known)).isTrue();
        assertThat(text(known)).contains("이어질 화면");
    }


    @Test
    @DisplayName("답하지 않는 서비스와 죽은 Chromium 이 있어도 정리하면 띄운 프로세스가 하나도 남지 않는다")
    void leavesNoProcess() throws Exception {
        now.host().open(PROFILE, LIMIT);
        now.host().open(OTHER_PROFILE, LIMIT);
        List<ProcessHandle> started = processes.alive();
        assertThat(started).as("Chromium 과 서비스가 둘씩 넘게 돈다").hasSizeGreaterThan(4);
        processes.freezeService(browser(PROFILE));
        processes.killChromium(browser(OTHER_PROFILE));
        processes.disconnect();

        processes.close();

        assertThat(started).noneMatch(ProcessHandle::isAlive);
    }


    private BrowserRef browser(String profileKey) {
        return now.host().list().stream().filter(hosted -> hosted.profileKey().equals(profileKey)).findFirst().orElseThrow().browser();
    }


    private BrowserRef open() {
        Opening opening = now.host().open(PROFILE, LIMIT);
        assertThat(opening).isInstanceOf(Opening.Opened.class);
        return ((Opening.Opened)opening).browser();
    }


    private BrowserScreenLink.Reply<BrowserScreenLink.Screen> read(BrowserRef browser) {
        return now.screens().read(new Target(browser), RULES);
    }


    private String text(BrowserRef browser) {
        BrowserScreenLink.Reply<BrowserScreenLink.Screen> reply = read(browser);
        assertThat(reply).isInstanceOf(BrowserScreenLink.Done.class);
        return ((BrowserScreenLink.Done<BrowserScreenLink.Screen>)reply).value().page().path("text").asString("");
    }


    @Override
    protected void breakNextOpen() {
        processes.failNext();
    }


    @Override
    protected void duringNextOpen(Runnable work) {
        processes.beforeStart(work);
    }


    @Override
    protected void show(BrowserRef browser, String marker) {
        String path = "/page-" + pages.size();
        pages.put(path, marker);
        go(browser, path);
    }


    @Override
    protected void signIn(BrowserRef browser) {
        go(browser, "/sign-in");
    }


    @Override
    protected boolean signedIn(BrowserRef browser) {
        go(browser, "/account");
        String text = text(browser);
        assertThat(text).containsAnyOf(SIGNED_IN, SIGNED_OUT);
        return text.contains(SIGNED_IN);
    }


    private void go(BrowserRef browser, String path) {
        assertThat(now.screens().navigate(new Target(browser), SITE + path.substring(1), List.of(), Set.of()))
            .isInstanceOf(BrowserScreenLink.Done.class);
    }


    @Override
    protected boolean keepsLogins() {
        return true;
    }


    @Override
    protected void killChromium(BrowserRef browser) {
        processes.killChromium(browser);
    }


    @Override
    protected void breakService(BrowserRef browser) {
        try {
            processes.breakService(browser);
        } catch (InterruptedException ex) {
            throw interrupted(ex);
        }
    }


    @Override
    protected void silenceService(BrowserRef browser) {
        try {
            processes.freezeService(browser);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        } catch (InterruptedException ex) {
            throw interrupted(ex);
        }
    }


    private static IllegalStateException interrupted(InterruptedException cause) {
        Thread.currentThread().interrupt();
        return new IllegalStateException("interrupted", cause);
    }


    @Override
    protected void disconnectHost() {
        processes.disconnect();
    }


    @Override
    protected void hideRoute(BrowserRef browser) {
        processes.hide(browser, true);
    }


    @Override
    protected void restoreRoute(BrowserRef browser) {
        processes.hide(browser, false);
    }


    @Override
    protected int hostCalls() {
        return processes.calls();
    }


    @Override
    protected void forgetFiles(BrowserRef browser) {
        processes.forget(browser, "file.latest");
        // 바꿔 띄운 서비스가 답할 때까지 기다린다
        assertThat(now.host().health(browser, BrowserUse.AUTOMATION, true))
            .isEqualTo(BrowserHealth.USABLE);
    }


    /** 열쇠를 서비스의 pipe 로 넘겨 남길 파일이 없다. */
    @Override
    protected void leaveKey(String profileKey) {
    }


    @Override
    protected boolean keyLeft(String profileKey) {
        return false;
    }


    @Override
    protected List<String> secrets(BrowserRef browser) {
        return processes.secrets(browser);
    }
}
