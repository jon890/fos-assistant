package com.bifos.assistant.browser.application;

import static org.mockito.Mockito.mock;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 다른 패키지의 facade 검사도 운영 기록기와 같은 저장소와 시계를 쓰게 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserBrowserServiceTestFactory {

    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<URI> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, mock(BrowserHumanHold.class));
    }


    /** 끄기가 사람 잠금을 비우는 것을 볼 때 실제 잠금을 넘긴다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<URI> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserHumanHold holds) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, holds, new BrowserLoginHold(), (userId, endpoint) -> {
        });
    }


    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<URI> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserHumanHold holds,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, holds, loginHold, startupCookies, (id, address) -> {
        });
    }


    /** 켠 직후의 탭 정리를 볼 때 그 대역을 넘긴다. {@code chromium} 이 거짓이면 서비스는 살아 있고 Chromium 이 답하지 않는 것이다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<URI> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserHumanHold holds,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies,
        BiConsumer<Long, URI> trim) {
        return create(
            browsers, runtime, profiles, FakeBrowserService.chromium(chromium).onTrim(trim), properties, clock, screens, holds, loginHold,
            startupCookies);
    }


    /** 서비스의 답과 넘긴 열쇠를 볼 때 그 대역을 넘긴다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        BrowserServiceLink service,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserHumanHold holds,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return create(browsers, runtime, profiles, service, properties, clock, screens, holds, loginHold, startupCookies,
            new BrowserImageVersions(properties, runtime, service));
    }


    /** 버전 확인을 되살리기와 함께 쓸 때 그 인스턴스를 넘긴다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        BrowserServiceLink service,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserHumanHold holds,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies,
        BrowserImageVersions images) {
        return new UserBrowserService(
            browsers, runtime, profiles, service, properties, clock, screens, new BrowserActivityTracker(browsers, clock), holds, loginHold, startupCookies,
            images);
    }


    /** 기대 commit 이 없어 태그와 commit 을 비교하지 않는 버전 확인이다. */
    public static BrowserImageVersions noVersionCheck(BrowserRuntime runtime, BrowserServiceLink service) {
        return new BrowserImageVersions(LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null)), runtime, service);
    }


    /** 켜진 브라우저를 쓰려는 자리의 진입점을 만든다. 서비스 동작을 쓰지 않는 쪽으로 두어 버전을 맞추지 않는다. */
    public static UserBrowserRevival revival(
        UserBrowserService service, UserBrowserRepository browsers, BrowserRuntime runtime, BrowserHumanHold holds) {
        return new UserBrowserRevival(
            service, browsers, runtime, FakeBrowserService.ready(), new BrowserLoginHold(), TestBrowserOwners.noCharge(), Clock.systemUTC(), holds, (userId, since) -> false,
            noVersionCheck(runtime, FakeBrowserService.ready()));
    }
}
