package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.time.Instant;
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
        Predicate<BrowserRef> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, BrowserHolds.login(), (userId, endpoint) -> {
        });
    }


    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<BrowserRef> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, loginHold, startupCookies, (id, address) -> {
        });
    }


    /** 켠 직후의 탭 정리를 볼 때 그 대역을 넘긴다. {@code chromium} 이 거짓이면 서비스는 살아 있고 Chromium 이 답하지 않는 것이다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<BrowserRef> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies,
        BiConsumer<Long, BrowserRef> trim) {
        return create(
            browsers, runtime, profiles, FakeBrowserService.chromium(chromium).onTrim(trim), properties, clock, screens, loginHold,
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
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return create(browsers, runtime, profiles, service, properties, clock, screens, loginHold, startupCookies,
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
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies,
        BrowserImageVersions images) {
        return new UserBrowserService(
            browsers, runtime, profiles, service, properties, clock, screens, new BrowserActivityTracker(browsers, clock), event -> {
            }, loginHold, startupCookies,
            images, seats(browsers, properties),
            browserKey -> new BrowserSeat(browserKey.userId(), 1));
    }


    /** 자리가 하나인 배정기다. 트랜잭션 없이 만들므로 자리를 받은 일은 적지 않는다. */
    private static BrowserSeats seats(UserBrowserRepository browsers, LiveProperties<BrowserProperties> properties) {
        return new BrowserSeats(browsers, LiveProperties.fixed(BrowserSeatProperties.class, new BrowserSeatProperties(1)), properties, null) {
            @Override
            public void received(BrowserSeat seat, String work, Instant at) {
                // 이 도우미를 쓰는 검사는 재기동을 보지 않는다
            }
        };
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
        UserBrowserService service, UserBrowserRepository browsers, BrowserRuntime runtime) {
        return new UserBrowserRevival(
            service, browsers, runtime, FakeBrowserService.ready(), BrowserHolds.login(), TestBrowserOwners.noCharge(), Clock.systemUTC(), (userId, since) -> false,
            noVersionCheck(runtime, FakeBrowserService.ready()));
    }
}
