package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserSeat;
import java.time.Instant;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.docker.infra.DockerBrowserHost;
import com.bifos.assistant.browser.docker.infra.DockerProxyBrowserRuntime;
import com.bifos.assistant.browser.docker.infra.DockerServiceRoutes;
import com.bifos.assistant.browser.docker.infra.FileBrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.FakeBrowserService;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 다른 패키지의 facade 검사도 운영 기록기와 같은 저장소와 시계를 쓰게 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserBrowserServiceTestFactory {

    public static UserBrowserService create(
        UserBrowserRepository browsers,
        DockerProxyBrowserRuntime runtime,
        FileBrowserProfileStore profiles,
        Predicate<BrowserRef> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens) {
        return create(browsers, runtime, profiles, chromium, properties, clock, screens, BrowserHolds.login(), (userId, endpoint) -> {
        });
    }


    /** {@code chromium} 이 거짓이면 서비스는 살아 있고 Chromium 이 답하지 않는 것이다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        DockerProxyBrowserRuntime runtime,
        FileBrowserProfileStore profiles,
        Predicate<BrowserRef> chromium,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return create(browsers, host(runtime, profiles, FakeBrowserService.chromium(chromium), properties, clock), properties, clock, screens, loginHold,
            startupCookies);
    }


    /** 브라우저를 갖고 있는 곳을 되살리기와 함께 쓸 때 그 인스턴스를 넘긴다. */
    public static UserBrowserService create(
        UserBrowserRepository browsers,
        BrowserHost host,
        LiveProperties<BrowserProperties> properties,
        Clock clock,
        BrowserScreens screens,
        BrowserLoginHold loginHold,
        BrowserStartupCookies startupCookies) {
        return new UserBrowserService(browsers, host, properties, clock, screens, new BrowserActivityTracker(browsers, clock), event -> {
        }, loginHold, startupCookies, seats(browsers, properties), browserKey -> new BrowserSeat(browserKey.userId(), 1));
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


    /** 대역 컨테이너와 대역 서비스 위에 운영 {@link DockerBrowserHost} 를 얹는다. 지운 열쇠의 프로필 키는 {@code service} 에 적는다. */
    public static DockerBrowserHost host(
        DockerProxyBrowserRuntime runtime,
        FileBrowserProfileStore profiles,
        FakeBrowserService service,
        LiveProperties<BrowserProperties> properties,
        Clock clock) {
        return new DockerBrowserHost(runtime, new DockerServiceRoutes(service), new NoopBrowserProfileStore() {
            @Override
            public void ensure(String profileKey) {
                profiles.ensure(profileKey);
            }


            @Override
            public void delete(String profileKey) {
                profiles.delete(profileKey);
            }


            @Override
            public void deleteServiceKey(String profileKey) {
                service.dropped().add(profileKey);
            }
        }, service, service, properties, clock);
    }


    /** 기대 commit 이 없어 태그와 commit 을 비교하지 않는 곳이다. 켜지 않고 상태와 목록만 볼 때 쓴다. */
    public static DockerBrowserHost host(DockerProxyBrowserRuntime runtime, FakeBrowserService service) {
        return host(runtime, new NoopBrowserProfileStore(), service, LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null)), Clock.systemUTC());
    }


    /** 켜진 브라우저를 쓰려는 자리의 진입점을 만든다. 서비스가 늘 준비됐다고 답해 버전을 맞추지 않는다. */
    public static UserBrowserRevival revival(
        UserBrowserService service, UserBrowserRepository browsers, DockerProxyBrowserRuntime runtime) {
        return new UserBrowserRevival(
            service, browsers, host(runtime, FakeBrowserService.ready()), BrowserHolds.login(), TestBrowserOwners.noCharge(), Clock.systemUTC(),
            (userId, since) -> false);
    }
}
