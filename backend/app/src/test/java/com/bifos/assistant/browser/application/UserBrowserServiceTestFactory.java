package com.bifos.assistant.browser.application;

import org.springframework.context.ApplicationEventPublisher;
import java.time.Instant;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import static org.mockito.Mockito.mock;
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
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, new BrowserLoginHold());
    }


    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserRuntime runtime,
        BrowserProfileStore profiles,
        Predicate<URI> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserLoginHold loginHold) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, loginHold, (id, address) -> {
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
        BrowserLoginHold loginHold,
        BiConsumer<Long, URI> trim) {
        return create(
            browsers, runtime, profiles, FakeBrowserService.chromium(chromium).onTrim(trim), properties, clock, screens, loginHold);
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
        BrowserLoginHold loginHold) {
        return create(browsers, runtime, profiles, service, properties, clock, screens, loginHold,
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
        BrowserImageVersions images) {
        return new UserBrowserService(
            browsers, runtime, profiles, service, properties, clock, screens, new BrowserActivityTracker(browsers, clock), loginHold,
            mock(ApplicationEventPublisher.class), images);
    }


    /** 기대 commit 이 없어 태그와 commit 을 비교하지 않는 버전 확인이다. */
    public static BrowserImageVersions noVersionCheck(BrowserRuntime runtime, BrowserServiceLink service) {
        return new BrowserImageVersions(LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, null)), runtime, service);
    }


    /** 켜진 브라우저를 쓰려는 자리의 진입점을 만든다. 서비스 동작을 쓰지 않는 쪽으로 두어 버전을 맞추지 않는다. */
    public static UserBrowserRevival revival(
        UserBrowserService service, UserBrowserRepository browsers, BrowserRuntime runtime) {
        return new UserBrowserRevival(
            service, browsers, runtime, FakeBrowserService.ready(), new BrowserLoginHold(), TestBrowserOwners.noCharge(), Clock.systemUTC(), (userId, since) -> false,
            noVersionCheck(runtime, FakeBrowserService.ready()));
    }


    /** 그 사용자의 {@link BrowserKeys#browser(Long)} 일에 자리를 배정하고 그 번호를 돌려준다. */
    public static Long seat(UserBrowserRepository browsers, Long userId) {
        return seat(browsers, BrowserKeys.browser(userId), 1);
    }


    public static Long seat(UserBrowserRepository browsers, BrowserKey browserKey, int seatNo) {
        UserBrowser seat = UserBrowser.seat(browserKey.userId(), seatNo, UserBrowserService.newProfileKey(), Instant.EPOCH);
        seat.assign(browserKey.work(), UserBrowserService.newProfileKey(), Instant.EPOCH);
        return browsers.saveAndFlush(seat).id();
    }
}
