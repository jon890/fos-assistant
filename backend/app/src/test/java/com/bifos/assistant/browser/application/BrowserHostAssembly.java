package com.bifos.assistant.browser.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.docker.infra.DockerBrowserHost;
import com.bifos.assistant.browser.docker.infra.DockerServiceRoutes;
import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.docker.infra.DockerProxyBrowserRuntime;
import com.bifos.assistant.browser.docker.infra.FileBrowserProfileStore;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.login.infra.BrowserSiteCookies;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.BrowserServiceFiles;
import com.bifos.assistant.browser.service.application.BrowserServiceGate;
import com.bifos.assistant.browser.service.application.BrowserServiceLogins;
import com.bifos.assistant.browser.service.application.BrowserServiceScreens;
import com.bifos.assistant.browser.service.application.BrowserServiceSecret;
import com.bifos.assistant.browser.service.application.BrowserServiceWindows;
import com.bifos.assistant.browser.service.infra.HttpBrowserServiceTransport;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브라우저를 켜고 끄고 쓰는 운영 클래스를 {@link BrowserHostServers} 에 붙여 조립한다. 브라우저 실행을 한 계약으로 모으는 PR 이 클래스를 합치거나 이름을
 * 바꾸면 여기만 고친다. 순서를 보는 테스트의 기대값은 고치지 않는다(docs/features/browser/browser-runtime/design.md 의 「PR 나눔」).
 *
 * <p>쉬는 자리는 시계를 그만큼 옮기는 함수로 바꿔 실제로 기다리지 않는다. 준비되지 않는 켜기를 보려면 {@code servers.when("c1 ready", ...)} 에서 시계를 {@link #START_TIMEOUT} 만큼 옮긴다.
 */
public final class BrowserHostAssembly {

    static final String IMAGE = "example/browser:test";
    static final Duration START_TIMEOUT = Duration.ofSeconds(30);
    static final Duration IDLE_TIMEOUT = Duration.ofMinutes(10);
    /** 쿠키를 지울 지어낸 사이트다. */
    static final String SITE = "example.com";

    public final TestClock clock = new TestClock();
    public final BrowserUsage usage = new BrowserUsage();
    public final BrowserLoginHold loginHold = BrowserHolds.login();
    public final BrowserAgentTabs agentTabs = new BrowserAgentTabs();
    /** 켜기 전에 지울 쿠키가 남았는가. */
    final AtomicBoolean pendingCookies = new AtomicBoolean();
    final DockerBrowserHost host;
    final BrowserWindowLink windows;
    final BrowserFileLink fileLink;
    /** 열쇠를 넘긴 뒤 컨테이너를 켜기 직전에 부른다. */
    Runnable beforeStart = () -> {
    };
    /** 참이면 열쇠 파일 지우기가 실패한다. */
    boolean keyRemovalFails;
    public final UserBrowserService browsers;
    final UserBrowserRevival revival;
    final UserBrowserSweeper sweeper;
    public final BrowserTabControl tabs;
    final BrowserPageActs acts;
    final BrowserLeftTabs leftTabs;
    final BrowserReceivedFiles files;
    public final BrowserScreenLink screenLink;
    public final BrowserLoginLink loginLink;
    private final BrowserSiteCookies siteCookies;
    private final BrowserScreenLifecycle lifecycle;


    /** @param commit 기대하는 이미지 commit. null 이면 태그와 commit 을 비교하지 않는다 */
    public BrowserHostAssembly(BrowserHostServers servers, Path profileRoot, UserBrowserRepository repository, String commit) {
        this(servers, profileRoot, repository, commit, mock(ServerSecrets.class));
    }


    /** @param secrets 앞 기동의 열쇠를 이어 쓸지 볼 때 넘긴다. 같은 것을 넘기면 다음 기동이다 */
    BrowserHostAssembly(BrowserHostServers servers, Path profileRoot, UserBrowserRepository repository, String commit, ServerSecrets secrets) {
        clock.set(Instant.parse("2026-12-01T00:00:00Z"));
        Consumer<Duration> skip = clock::advance;
        // 열쇠를 받지 못한 컨테이너를 켜면 준비를 끝없이 되묻는다. 순서가 깨진 테스트가 멈추지 않고 바로 실패하게 한다
        servers.when("? ready", () -> clock.advance(START_TIMEOUT));
        LiveProperties<BrowserProperties> settings = LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(true, servers.proxyUrl(), IMAGE,
            BrowserHostServers.NETWORK, servers.servicePort() - 2, profileRoot.toString(), "/example/browser-profiles", "/example/profile", 1024, 1.0, 256,
            256, 2, IDLE_TIMEOUT, START_TIMEOUT, Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, commit));
        var secret = new BrowserServiceSecret(secrets);
        var routes = new DockerServiceRoutes(secret);
        var runtime = new DockerProxyBrowserRuntime(settings, routes) {
            @Override
            public void start(BrowserRef browser) {
                beforeStart.run();
                super.start(browser);
            }
        };
        var profiles = new FileBrowserProfileStore(settings) {
            @Override
            public void deleteServiceKey(String profileKey) {
                if (keyRemovalFails) {
                    throw new IllegalStateException("example removal failure");
                }
                super.deleteServiceKey(profileKey);
            }
        };
        var client = new BrowserServiceClient(routes, new HttpBrowserServiceTransport(), settings, clock);
        ReflectionTestUtils.setField(client, "pause", skip);
        var link = new BrowserServiceGate(client, settings);
        host = new DockerBrowserHost(runtime, routes, profiles, secret, link, settings, clock);
        ReflectionTestUtils.setField(host, "pause", skip);
        windows = new BrowserServiceWindows(client);
        screenLink = new BrowserServiceScreens(client);
        loginLink = new BrowserServiceLogins(client);
        siteCookies = new BrowserSiteCookies(loginLink, host);
        BrowserStartupCookies startupCookies = new BrowserStartupCookies() {
            @Override
            public void clearPending(Long userId, BrowserScreenLink.Target target) {
                if (pendingCookies.getAndSet(false)) {
                    siteCookies.clear(target, SITE);
                }
            }


            @Override
            public boolean pending(Long userId) {
                return pendingCookies.get();
            }
        };
        var owners = TestBrowserOwners.nobody();
        var charge = TestBrowserOwners.noCharge();
        var background = mock(BackgroundTasks.class);
        var screens = new BrowserScreens(client, background, usage, agentTabs, owners, settings);
        browsers = UserBrowserServiceTestFactory.create(repository, host, settings, clock, screens, loginHold, startupCookies);
        browsers.sleeper = skip;
        revival = new UserBrowserRevival(browsers, repository, host, loginHold, charge, clock, (userId, since) -> false);
        revival.pause = skip;
        sweeper = new UserBrowserSweeper(browsers, screens, repository, host, usage, userId -> true, (userId, since) -> false, event -> {
        }, settings, clock, mock(PlatformTransactionManager.class), revival);
        tabs = new BrowserTabControl(repository, browsers, host, windows, agentTabs, mock(BrowserKeptTabs.class, CALLS_REAL_METHODS), owners, usage,
            loginHold, startupCookies, new BrowserCurrentScreen(screenLink), revival, screenLink, key -> Optional.of(77L));
        var workLogs = mock(WorkLogWriter.class);
        when(workLogs.record(any())).thenReturn(mock(WorkLog.class));
        var stops = mock(BrowserHumanStops.class);
        when(stops.watch(any(), any())).thenReturn(() -> {
        });
        var checkout = mock(BrowserCheckoutPages.class);
        when(checkout.blocked()).thenReturn(url -> false);
        fileLink = new BrowserServiceFiles(client);
        acts = new BrowserPageActs(tabs, windows, screenLink, fileLink, agentTabs, stops, owners, usage, browsers, workLogs, mock(WorkLogResults.class), background,
            checkout);
        leftTabs = new BrowserLeftTabs(repository, host, windows, tabs);
        files = new BrowserReceivedFiles(tabs, usage, fileLink);
        @SuppressWarnings("unchecked")
        ObjectProvider<BrowserScreens> remote = mock(ObjectProvider.class);
        lifecycle = new BrowserScreenLifecycle(repository, host, new BrowserCurrentScreen(screenLink), loginHold, charge, mock(ApplicationContext.class),
            remote, mock(TransactionTemplate.class), settings);
    }


    /** 켜진 브라우저의 사이트 쿠키를 지운다. */
    void clearSiteCookies(UserBrowser browser) {
        siteCookies.clearRunning(browser, SITE);
    }


    /** 차례가 끝난 뒤 창을 정리한다. 차례 기록을 거치지 않고 부르려고 패키지 밖에서 연다. */
    void trimWindows(Long userId) {
        ReflectionTestUtils.invokeMethod(lifecycle, "trim", new BrowserSeat(userId, 1), true);
    }


    /** 일하는 동안 딸린 창을 상한에 맞춘다. */
    void enforceWindowLimit(Long userId) {
        ReflectionTestUtils.invokeMethod(lifecycle, "enforceLimit", new BrowserSeat(userId, 1));
    }
}
