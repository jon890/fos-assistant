package com.bifos.assistant.browser.login;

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
import com.bifos.assistant.browser.application.BrowserHumanHold;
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
import java.util.ArrayList;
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

    private final List<Target> cleared = new ArrayList<>();
    private final List<List<String>> domains = new ArrayList<>();
    private boolean fail;
    private int failedAfter = -1;
    private boolean starting;
    private Long owner;
    private Long other;
    private SavedLogins saved;
    private UserBrowserService browserService;


    @BeforeEach
    void prepare() {
        owner = user();
        other = user();
        BrowserRuntime runtime = runtime();
        BrowserLoginLink service = mock(BrowserLoginLink.class);
        doAnswer(call -> {
            Target target = call.getArgument(0);
            assertThat(target.cdp().getHost()).isEqualTo("owner.example");
            if (starting) {
                assertThat(browser(owner).status()).isEqualTo(UserBrowserStatus.STARTING);
            }
            if (fail || cleared.size() == failedAfter) {
                throw new IllegalStateException("cookie clear failed");
            }
            cleared.add(target);
            domains.add(call.getArgument(1));
            return null;
        }).when(service).clearCookies(any(), any());
        StaticListableBeanFactory services = new StaticListableBeanFactory();
        saved = new SavedLogins(new SavedLoginProperties(true, false), cipher, rows, clock, new TransactionTemplate(transactions),
            workLogs, browsers, loginHold, new BrowserSiteCookies(service, runtime), services.getBeanProvider(UserBrowserService.class), new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
        browserService = UserBrowserServiceTestFactory.create(browsers, runtime, mock(BrowserProfileStore.class), endpoint -> true,
            properties, clock, mock(BrowserScreens.class), humans, loginHold, saved);
        services.addBean("userBrowserService", browserService);
        browserService.create(owner);
        browserService.create(other);
        saved.save(owner, SITE, "id." + SITE, new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        saved.rememberProvider(other, SITE, "id." + SITE, LoginMethod.provider("간편 로그인", "간편 로그인", List.of()).confirmedByUser());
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

        assertThat(cleared).extracting(Target::containerId).containsExactly(browser(owner).containerId());
        assertThat(domains).containsExactly(List.of(SITE, "wanted.co.kr"));
        assertThat(row(other).hasMethod()).isTrue();
        assertThat(row(owner).hasValues()).isFalse();
        assertThat(row(owner).hasMethod()).isFalse();
        assertThat(row(owner).cookieClearPending()).isFalse();
    }


    @Test
    @DisplayName("꺼진 브라우저는 대기 기록을 남기고 다음에 사용 가능한 상태가 되기 전에 쿠키를 지운다")
    void clearsPendingBeforePublishingBrowser() {
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        assertThat(cleared).isEmpty();
        assertThat(row(owner).cookieClearPending()).isTrue();

        starting = true;
        browserService.start(owner);

        assertThat(cleared).extracting(Target::containerId).containsExactly(browser(owner).containerId());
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
        fail = true;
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

        fail = false;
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

        starting = true;
        browserService.ensureRunning(owner);

        assertThat(browser(owner).containerId()).isNotEqualTo(oldContainer);
        assertThat(cleared).extracting(Target::containerId).containsExactly(browser(owner).containerId());
        assertThat(row(owner).cookieClearPending()).isFalse();
    }


    @Test
    @DisplayName("기동 중 일부 사이트만 지우면 확인받은 줄만 대기에서 빼고 다음 기동에 남은 줄을 지운다")
    void retriesOnlyUnconfirmedSites() {
        String second = "example.com";
        saved.save(owner, second, "id." + second, new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        saved.delete(owner, SavedLoginKind.LOGIN, SITE);
        saved.delete(owner, SavedLoginKind.LOGIN, second);
        failedAfter = 1;
        assertThatThrownBy(() -> browserService.start(owner)).isInstanceOf(ApiException.class);
        assertThat(rows.findByUserIdAndCookieClearPendingTrue(owner)).singleElement()
            .satisfies(pending -> assertThat(domains.getFirst()).doesNotContain(pending.site()));
        assertThat(browser(owner).status()).isNotEqualTo(UserBrowserStatus.RUNNING);

        failedAfter = -1;
        browserService.start(owner);
        assertThat(domains).containsExactlyInAnyOrder(List.of(SITE, "wanted.co.kr"), List.of(second));
        assertThat(saved.pending(owner)).isFalse();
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
                delegate.containers().get(id).profileKey().equals(UserBrowserService.profileKey(owner))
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


    private UserBrowser browser(Long userId) {
        return browsers.findByUserId(userId).orElseThrow();
    }
}
