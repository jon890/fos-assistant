package com.bifos.assistant.browser.login;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.BrowserKey;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserServiceTestFactory;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.UserBrowser;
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
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 실제 DB 를 사용하고, 서비스가 삭제를 확인한 사용자와 도메인만 대기에서 빠지는지 본다. */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class SavedLoginCookieClearTest {

    private static final String SITE = "wanted.jobs";

    @Autowired
    UserBrowserRepository browsers;
    @Autowired
    BrowserSavedLoginRepository rows;
    @Autowired
    AppUserRepository users;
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

    private final List<Target> cleared = new ArrayList<>();
    private final List<List<String>> domains = new ArrayList<>();
    private boolean fail;
    private BrowserRuntime runtime;
    private BrowserProfileStore profiles;
    private Long owner;
    private Long other;
    private SavedLogins saved;
    private UserBrowserService browserService;


    @BeforeEach
    void prepare() {
        owner = user();
        other = user();
        runtime = runtime();
        profiles = mock(BrowserProfileStore.class);
        BrowserLoginLink service = mock(BrowserLoginLink.class);
        doAnswer(call -> {
            Target target = call.getArgument(0);
            assertThat(target.cdp().getHost()).isEqualTo("owner.example");
            if (fail) {
                throw new IllegalStateException("cookie clear failed");
            }
            cleared.add(target);
            domains.add(call.getArgument(1));
            return null;
        }).when(service).clearCookies(any(), any());
        StaticListableBeanFactory services = new StaticListableBeanFactory();
        saved = new SavedLogins(new SavedLoginProperties(true, false), cipher, rows, clock, new TransactionTemplate(transactions),
            workLogs, browsers, loginHold, new BrowserSiteCookies(service, runtime), services.getBeanProvider(UserBrowserService.class), new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
        browserService = UserBrowserServiceTestFactory.create(browsers, runtime, profiles, endpoint -> true,
            properties, clock, mock(BrowserScreens.class), loginHold);
        services.addBean("userBrowserService", browserService);
        UserBrowserServiceTestFactory.seat(browsers, owner);
        UserBrowserServiceTestFactory.seat(browsers, other);
        saved.save(owner, SITE, "id." + SITE, new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        saved.rememberProvider(other, SITE, "id." + SITE, LoginMethod.provider("간편 로그인", "간편 로그인", List.of()).confirmedByUser());
    }


    @AfterEach
    void removeBrowsers() {
        browsers.deleteAll(browsers.findByUserIdOrderBySeatNoAsc(owner));
        browsers.deleteAll(browsers.findByUserIdOrderBySeatNoAsc(other));
    }


    @Test
    @DisplayName("켜진 브라우저에서는 그 사용자와 서비스 도메인에 한해 쿠키를 지우고 남의 브라우저는 건드리지 않는다")
    void clearsOnlyMatchingCookiesInOwnersRunningBrowser() {
        start(owner);
        start(other);
        try (BrowserUsageHandle ignored = agentTabs.hold(seat(owner).id(), "ACTIVE")) {
            saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        }

        assertThat(cleared).extracting(Target::containerId).containsExactly(seat(owner).containerId());
        assertThat(domains).containsExactly(List.of(SITE, "wanted.co.kr"));
        assertThat(row(other).hasMethod()).isTrue();
        assertDeleted();
    }


    @Test
    @DisplayName("일마다 브라우저가 따로 켜져 있으면 모든 브라우저에서 그 사이트의 쿠키를 지운다")
    void clearsEveryRunningBrowser() {
        start(owner);
        BrowserKey second = browser(owner, "turn:2");
        UserBrowserServiceTestFactory.seat(browsers, second, 2);
        start(second);

        saved.delete(owner, SavedLoginKind.LOGIN, SITE);

        assertThat(cleared).extracting(Target::containerId)
            .containsExactlyInAnyOrder(seat(owner).containerId(), browsers.find(second).orElseThrow().containerId());
        assertDeleted();
    }


    @Test
    @DisplayName("꺼진 브라우저는 쿠키를 지울 수 없으므로 자리를 비워 프로필째 지운다")
    void vacatesStoppedBrowser() {
        String profile = seat(owner).profileKey();

        saved.delete(owner, SavedLoginKind.LOGIN, SITE);

        assertThat(cleared).isEmpty();
        assertThat(browsers.find(browser(owner))).as("그 일의 자리").isEmpty();
        verify(profiles).delete(profile);
        assertThat(browsers.find(browser(other))).as("남의 자리").isPresent();
        assertDeleted();
    }


    @Test
    @DisplayName("그 사이트에 로그인하는 중인 브라우저가 있으면 끊기를 거절하고 저장한 값을 그대로 두며, 다른 사이트에 로그인하는 중이면 끊는다")
    void rejectsWhileSameSiteLoginIsRunning() {
        start(owner);
        try (BrowserUsageHandle ignored = loginHold.hold(browser(owner), seat(owner).id(), site -> LoginSites.cookieDomain(site, "id.wanted.jobs"))) {
            assertBusy();
        }
        try (BrowserUsageHandle ignored = loginHold.hold(browser(owner), seat(owner).id(), "example.com"::equals)) {
            saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        }
        assertDeleted();
    }


    @Test
    @DisplayName("쿠키를 지우지 못하면 그 브라우저의 자리를 비워 프로필째 지우고 끊기를 마친다")
    void vacatesBrowserWhenClearingFails() {
        start(owner);
        fail = true;

        saved.delete(owner, SavedLoginKind.LOGIN, SITE);

        assertThat(browsers.find(browser(owner))).isEmpty();
        assertDeleted();
    }


    @Test
    @DisplayName("쿠키도 지우지 못하고 자리도 비우지 못하면 실패로 답하고 대기 표시를 남겨 다시 끊을 수 있다")
    void keepsPendingWhenBrowserCannotBeVacated() {
        start(owner);
        fail = true;
        doThrow(new IllegalStateException("profile delete failed")).when(profiles).delete(any());

        assertThatThrownBy(() -> saved.delete(owner, SavedLoginKind.LOGIN, SITE)).isInstanceOfSatisfying(ApiException.class,
            error -> {
                assertThat(error.code()).isEqualTo(ErrorCode.INTERNAL_ERROR);
                assertThat(error.getMessage()).isEqualTo("쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.");
            });
        assertThat(row(owner).cookieClearPending()).isTrue();
        assertThat(saved.list(owner).deleted()).singleElement().satisfies(deleted -> {
            assertThat(deleted.site()).isEqualTo(SITE);
            assertThat(deleted.cookieClearPending()).isTrue();
        });

        reset(profiles);
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);

        assertThat(browsers.find(browser(owner))).isEmpty();
        assertDeleted();
    }


    private void assertDeleted() {
        assertThat(row(owner).hasValues()).isFalse();
        assertThat(row(owner).hasMethod()).isFalse();
        assertThat(row(owner).cookieClearPending()).isFalse();
    }


    private void start(Long userId) {
        start(browser(userId));
    }


    private void start(BrowserKey browserKey) {
        UserBrowserServiceTestFactory.revival(browserService, browsers, runtime).ensureUsable(browserKey, BrowserUse.AUTOMATION);
    }


    private void assertBusy() {
        String before = row(owner).history();
        assertThatThrownBy(() -> saved.delete(owner, SavedLoginKind.LOGIN, SITE)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThat(row(owner).hasValues()).isTrue();
        assertThat(row(owner).hasMethod()).isTrue();
        assertThat(row(owner).history()).isEqualTo(before);
        assertThat(row(owner).cookieClearPending()).isFalse();
        assertThat(cleared).isEmpty();
    }


    private BrowserRuntime runtime() {
        FakeBrowserRuntime delegate = new FakeBrowserRuntime();
        BrowserRuntime runtime = mock(BrowserRuntime.class, delegatesTo(delegate));
        doAnswer(call -> {
            String id = call.getArgument(0);
            return delegate.cdpAddress(id).map(ignored -> URI.create(
                browsers.findByUserIdOrderBySeatNoAsc(owner).stream()
                    .anyMatch(seat -> seat.profileKey().equals(delegate.containers().get(id).profileKey()))
                        ? "http://owner.example" : "http://other.example"));
        }).when(runtime).cdpAddress(anyString());
        return runtime;
    }


    private Long user() {
        String email = "cookie-clear-" + UUID.randomUUID() + "@example.com";
        return users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id();
    }


    private BrowserSavedLogin row(Long userId) {
        return rows.findByUserIdAndSite(userId, SITE).orElseThrow();
    }


    private UserBrowser seat(Long userId) {
        return browsers.find(browser(userId)).orElseThrow();
    }
}
