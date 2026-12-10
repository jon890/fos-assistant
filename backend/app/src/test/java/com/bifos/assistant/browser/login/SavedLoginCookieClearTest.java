package com.bifos.assistant.browser.login;

import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserServiceTestFactory;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.login.infra.BrowserSiteCookies;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 실제 DB 를 사용하고, 사용자별 브라우저 주소마다 다른 CDP 대역을 붙인다. */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class SavedLoginCookieClearTest {

    private static final String SITE = "wanted.jobs";
    private static final String READ_COOKIES = "Storage.getCookies";
    private static final String DELETE_COOKIE = "Network.deleteCookies";
    private static final String COOKIES = """
        {"cookies":[
          {"name":"sid","domain":".wanted.jobs","path":"/","value":"synthetic"},
          {"name":"sid","domain":"id.wanted.jobs","path":"/login"},
          {"name":"sid","domain":"www.wanted.co.kr","path":"/","partitionKey":{"topLevelSite":"https://wanted.co.kr","hasCrossSiteAncestor":false}},
          {"name":"sid","domain":"unwanted.jobs","path":"/"},
          {"name":"sid","domain":".example.com","path":"/"}
        ]}
        """;
    private static final String COOKIES_WITH_OPAQUE = """
        {"cookies":[
          {"name":"sid","domain":".wanted.jobs","path":"/","value":"synthetic"},
          {"name":"opaque","domain":".wanted.jobs","path":"/","partitionKeyOpaque":true,"value":"synthetic"},
          {"name":"sid","domain":"id.wanted.jobs","path":"/login"},
          {"name":"sid","domain":"unwanted.jobs","path":"/"}
        ]}
        """;

    @Autowired
    UserBrowserRepository browsers;
    @Autowired
    BrowserSavedLoginRepository rows;
    @Autowired
    AppUserRepository users;
    @Autowired
    BrowserHumanHold humans;
    @Autowired
    BrowserAgentTabs agentTabs;
    @Autowired
    BrowserLoginHold loginHold;
    @Autowired
    SavedLoginWorkLogs workLogs;
    @Autowired
    BinaryCipher cipher;
    @Autowired
    Clock clock;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    LiveProperties<BrowserProperties> properties;

    private final FakeCdp ownerCdp = new FakeCdp();
    private final FakeCdp otherCdp = new FakeCdp();
    private Long owner;
    private Long other;
    private SavedLogins saved;
    private UserBrowserService browserService;


    @BeforeEach
    void prepare() {
        owner = user();
        other = user();
        ownerCdp.responses.put(READ_COOKIES, COOKIES);
        ownerCdp.responses.put("Target.createTarget", "{\"targetId\":\"TEMP\"}");
        otherCdp.responses.put(READ_COOKIES, COOKIES);
        BrowserRuntime runtime = runtime();
        CdpConnector connector = mock(CdpConnector.class);
        doAnswer(call -> cdp(call.getArgument(0)).connectBrowser(call.getArgument(0), call.getArgument(1), call.getArgument(2)))
            .when(connector).connectBrowser(any(), any(), any());
        doAnswer(call -> cdp(call.getArgument(0)).connect(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)))
            .when(connector).connect(any(), anyString(), any(), any());
        StaticListableBeanFactory services = new StaticListableBeanFactory();
        saved = new SavedLogins(new SavedLoginProperties(true, false), cipher, rows, clock, new TransactionTemplate(transactions),
            workLogs, browsers, loginHold, new BrowserSiteCookies(connector, runtime), services.getBeanProvider(UserBrowserService.class));
        browserService = UserBrowserServiceTestFactory.create(browsers, runtime, mock(BrowserProfileStore.class), endpoint -> true,
            properties, clock, mock(BrowserScreens.class), humans, loginHold, saved);
        services.addBean("userBrowserService", browserService);
        browserService.create(owner);
        browserService.create(other);
        saved.save(owner, SITE, "id." + SITE, new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        saved.rememberProvider(other, SITE, "id." + SITE, LoginMethod.provider("간편 로그인", "간편 로그인", List.of()));
    }


    @AfterEach
    void removeBrowsers() {
        browserService.delete(owner);
        browserService.delete(other);
    }


    @Test
    @DisplayName("켜진 브라우저에서는 그 사용자와 서비스 도메인에 한해 쿠키를 지운다")
    void clearsOnlyMatchingCookiesInOwnersRunningBrowser() {
        browserService.start(owner);
        browserService.start(other);
        try (BrowserUsageHandle ignored = agentTabs.hold(browser(owner).id(), "ACTIVE")) {
            saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        }

        assertThat(ownerCdp.sent(DELETE_COOKIE)).extracting(command -> command.params().get("domain"))
            .containsExactly(".wanted.jobs", "id.wanted.jobs", "www.wanted.co.kr");
        assertThat(ownerCdp.sent(DELETE_COOKIE).getFirst().params())
            .containsExactlyInAnyOrderEntriesOf(Map.of("name", "sid", "domain", ".wanted.jobs", "path", "/"));
        assertThat(ownerCdp.sent(DELETE_COOKIE).getLast().params().get("partitionKey")).hasToString(
            "{\"topLevelSite\":\"https://wanted.co.kr\",\"hasCrossSiteAncestor\":false}");
        assertThat(ownerCdp.sent("Target.closeTarget")).singleElement()
            .satisfies(command -> assertThat(command.params()).containsEntry("targetId", "TEMP"));
        assertThat(otherCdp.sent).isEmpty();
        assertThat(row(other).hasMethod()).isTrue();
        assertThat(row(owner).hasValues()).isFalse();
        assertThat(row(owner).hasMethod()).isFalse();
        assertThat(row(owner).cookieClearPending()).isFalse();
    }


    @Test
    @DisplayName("꺼진 브라우저는 대기 기록을 남기고 다음에 사용 가능한 상태가 되기 전에 쿠키를 지운다")
    void clearsPendingBeforePublishingBrowser() {
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        assertThat(ownerCdp.sent).isEmpty();
        assertThat(row(owner).cookieClearPending()).isTrue();

        ownerCdp.onSend = () -> assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.STARTING);
        browserService.start(owner);

        assertThat(ownerCdp.sent(DELETE_COOKIE)).isNotEmpty();
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("사람이나 같은 사이트 로그인 카드가 브라우저를 쓰면 끊기를 거절하고 저장한 값을 그대로 둔다")
    void rejectsBeforeDeletingWhenHumanOrLoginCardIsActive() {
        browserService.start(owner);
        humans.takeOver(owner, null);
        assertBusy();
        humans.giveBack(owner);
        try (BrowserUsageHandle ignored = loginHold.hold(owner, browser(owner).id(), site -> LoginSites.cookieDomain(site, "id.wanted.jobs"))) {
            assertBusy();
        }
        try (BrowserUsageHandle ignored = loginHold.hold(owner, browser(owner).id(), "example.com"::equals)) {
            saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        }
        assertThat(row(owner).hasMethod()).isFalse();
    }


    @Test
    @DisplayName("쿠키 삭제가 실패하면 브라우저를 끄고 대기 표시를 남기며 다음 기동에서 다시 지운다")
    void keepsPendingOnFailureAndRetriesOnStartup() {
        browserService.start(owner);
        ownerCdp.failMethod = DELETE_COOKIE;
        AtomicBoolean relayClosed = new AtomicBoolean();
        try (BrowserUsageHandle ignored = loginHold.watch(browser(owner).id(), () -> relayClosed.set(true))) {
            assertThatThrownBy(() -> saved.delete(owner, SavedLoginKind.LOGIN, SITE)).isInstanceOfSatisfying(ApiException.class,
                error -> {
                    assertThat(error.code()).isEqualTo(ErrorCode.INTERNAL_ERROR);
                    assertThat(error.getMessage()).isEqualTo("쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.");
                });
            assertThat(relayClosed).isTrue();
        }
        assertThat(row(owner).cookieClearPending()).isTrue();
        assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(saved.list(owner).deleted()).singleElement().satisfies(deleted -> {
            assertThat(deleted.site()).isEqualTo(SITE);
            assertThat(deleted.cookieClearPending()).isTrue();
        });
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        assertThat(row(owner).cookieClearPending()).isTrue();
        assertThatThrownBy(() -> browserService.ensureRunning(owner)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(browser(owner).status()).isNotEqualTo(UserBrowserStatus.RUNNING);
        assertThat(row(owner).cookieClearPending()).isTrue();

        ownerCdp.failMethod = null;
        browserService.start(owner);
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("켜진 브라우저에 쿠키 삭제 대기가 남아 있으면 중계에 넘기기 전에 다시 켜서 지운다")
    void clearsPendingBeforeReusingAnAlreadyRunningBrowser() {
        browserService.start(owner);
        String oldContainer = browser(owner).containerId();
        BrowserSavedLogin pending = row(owner);
        pending.clearValues();
        pending.clearMethod();
        pending.changeCookieClearPending(true);
        rows.saveAndFlush(pending);

        ownerCdp.onSend = () -> assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.STARTING);
        browserService.ensureRunning(owner);

        assertThat(browser(owner).containerId()).isNotEqualTo(oldContainer);
        assertThat(ownerCdp.sent(DELETE_COOKIE)).isNotEmpty();
        assertThat(row(owner).cookieClearPending()).isFalse();
    }


    @Test
    @DisplayName("파티션 키를 알 수 없는 쿠키는 건너뛰고 나머지 쿠키를 지운 뒤 브라우저를 켠다")
    void skipsOpaquePartitionCookiesWithoutBlockingStartup() {
        ownerCdp.responses.put(READ_COOKIES, COOKIES_WITH_OPAQUE);
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        browserService.start(owner);

        assertThat(ownerCdp.sent(DELETE_COOKIE)).extracting(command -> command.params().get("name")).doesNotContain("opaque");
        assertThat(ownerCdp.sent(DELETE_COOKIE)).extracting(command -> command.params().get("domain"))
            .containsExactly(".wanted.jobs", "id.wanted.jobs");
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.RUNNING);

        saved.save(owner, SITE, "id." + SITE, new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        ownerCdp.sent.clear();
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        assertThat(ownerCdp.sent(DELETE_COOKIE)).extracting(command -> command.params().get("name")).doesNotContain("opaque");
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    private void assertBusy() {
        String before = row(owner).history();
        assertThatThrownBy(() -> saved.delete(owner, SavedLoginKind.LOGIN, SITE)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThat(row(owner).hasValues()).isTrue();
        assertThat(row(owner).hasMethod()).isTrue();
        assertThat(row(owner).history()).isEqualTo(before);
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(ownerCdp.sent).isEmpty();
    }


    private BrowserRuntime runtime() {
        FakeBrowserRuntime delegate = new FakeBrowserRuntime();
        BrowserRuntime runtime = mock(BrowserRuntime.class, delegatesTo(delegate));
        doAnswer(call -> {
            String id = call.getArgument(0);
            return delegate.cdpAddress(id).map(ignored -> URI.create(
                delegate.containers().get(id).profileKey().equals(UserBrowserService.profileKey(owner))
                    ? "http://owner.example" : "http://other.example"));
        }).when(runtime).cdpAddress(anyString());
        return runtime;
    }


    private FakeCdp cdp(URI endpoint) {
        return "owner.example".equals(endpoint.getHost()) ? ownerCdp : otherCdp;
    }


    private Long user() {
        String email = "cookie-clear-" + UUID.randomUUID() + "@example.com";
        return users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id();
    }


    private BrowserSavedLogin row(Long userId) {
        return rows.findByUserIdAndSite(userId, SITE).orElseThrow();
    }


    private UserBrowser browser(Long userId) {
        return browsers.findByUserId(userId).orElseThrow();
    }
}
