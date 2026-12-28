package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.BrowserHealth;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.browser.domain.HostedVersion;
import com.bifos.assistant.browser.domain.Opening;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.browser.service.application.port.BrowserServiceChecks;
import com.bifos.assistant.browser.service.application.port.BrowserServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * 같은 서버의 Docker 에 우리 이미지로 브라우저를 띄우는 {@link BrowserHost} 다. 번호는 컨테이너 번호이고 로그인 상태는 프로필 폴더에 남는다.
 *
 * <p>컨테이너의 열쇠는 켜기 전에 프로필 폴더의 파일로 넘긴다. 새 이미지는 열쇠를 읽고 지우지만 옛 이미지는 지우지 않아, 준비된 뒤와 닫을 때 다시
 * 지운다(docs/features/browser/browser-service/design.md 의 「열쇠」).
 *
 * <p>기대 commit({@code assistant.browser.image-commit})이 설정됐을 때만 이미지 태그와 서비스가 알린 commit 을 견준다. 새로 켠 브라우저가 이미
 * 다른 commit 을 알리면 지금 태그의 이미지 자체가 기대와 다른 것이다. 껐다 켜도 같은 이미지로 뜨므로 그 컨테이너는 기억해 두고
 * {@link BrowserHealth#OUTDATED} 로 답하지 않는다. 어긋남은 운영 배포 검사가 {@link #version} 으로 알아챈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DockerBrowserHost implements BrowserHost {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);

    private final DockerProxyBrowserRuntime containers;
    private final DockerServiceRoutes routes;
    private final FileBrowserProfileStore profiles;
    private final BrowserServiceKeys keys;
    private final BrowserServiceChecks service;
    private final LiveProperties<BrowserProperties> properties;
    private final Clock clock;
    /** 켤 때부터 기대와 다른 commit 을 알린 컨테이너다. 그런 켜기는 드물어 지우지 않는다. */
    private final Set<BrowserRef> staleAtStart = ConcurrentHashMap.newKeySet();
    /** 준비를 되묻기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    private Consumer<Duration> pause = DockerBrowserHost::sleep;


    @Override
    public Opening open(String profileKey, Duration limit) {
        BrowserRef created = null;
        Opening.Reason reason = Opening.Reason.FAILED;
        try {
            profiles.ensure(profileKey);
            removeLeftovers(profileKey);
            created = containers.create(profileKey);
            profiles.writeServiceKey(profileKey, ServiceKeys.keyLine(keys.key(created)));
            containers.start(created);
            Optional<Opening.Reason> notReady = awaitReady(created, limit);
            if (notReady.isEmpty()) {
                dropKey(profileKey);
                return new Opening.Opened(created);
            }
            reason = notReady.get();
        } catch (RuntimeException ex) {
            if (ex instanceof ApiException refused && refused.code() == ErrorCode.BROWSER_CAPACITY) {
                // 자리가 모자란 것은 고장이 아니다. 거절을 받은 쪽이 알림 한 줄을 이미 남겼다
                reason = Opening.Reason.NO_CAPACITY;
            } else {
                log.warn("browser container start failed id={} error={}", row(), FailureCause.summarize(ex));
            }
        }
        if (created != null) {
            cleanUp(profileKey, created);
        }
        return new Opening.NotOpened(reason);
    }


    /** 두 Chrome 이 같은 프로필을 쓰지 않도록 남은 컨테이너를 먼저 지운다. 지우지 못하면 켜기를 멈춘다. */
    private void removeLeftovers(String profileKey) {
        for (HostedBrowser hosted : containers.list()) {
            if (profileKey.equals(hosted.profileKey())) {
                containers.remove(hosted.browser());
            }
        }
    }


    /**
     * 서비스가 서명이 확인되고 동작 목록이 맞는 준비 응답을 주면(commit 만 다른 응답도 같다) 복원된 탭을 닫고 서비스가 붙기를 기다린다. 컨테이너가
     * 끝났으면 다 기다리지 않는다.
     *
     * @return 준비되지 않았으면 그 까닭. 준비됐으면 비어 있다
     */
    private Optional<Opening.Reason> awaitReady(BrowserRef started, Duration limit) {
        Instant deadline = clock.instant().plus(limit);
        ServiceState last = null;
        while (true) {
            boolean located = containers.locate(started);
            if (located) {
                last = service.state(started, BrowserUse.STARTUP, false);
                if (last == ServiceState.STALE) {
                    // 켜기는 막지 않고 운영 배포 검사가 알아채게 둔다
                    log.warn("browser started with unexpected image commit id={}", row());
                    staleAtStart.add(started);
                }
                if (last == ServiceState.READY || last == ServiceState.STALE) {
                    service.trim(started);
                    awaitAttached(started, deadline);
                    return Optional.empty();
                }
            } else {
                // 끝난 컨테이너는 망 주소가 비어 있다. 종료 코드만 남기고 Chrome 의 출력은 남기지 않는다
                OptionalInt exit = containers.exitCode(started);
                if (exit.isPresent()) {
                    log.warn("browser container exited during start id={} exitCode={}", row(), exit.getAsInt());
                    return Optional.of(Opening.Reason.EXITED);
                }
            }
            if (!pauseUntil(deadline)) {
                return Optional.of(last == ServiceState.MISMATCH || last == ServiceState.UNREACHABLE ? Opening.Reason.SERVICE_NOT_READY : Opening.Reason.TIMED_OUT);
            }
        }
    }


    /**
     * 서비스가 Chromium 에 붙을 때까지 다시 묻는다. 붙기 전에 열어 주면 새로 켠 브라우저의 첫 화면 동작이 붙는 시간만큼 늦거나 실패한다. 끝내 붙지
     * 않아도 켜기를 실패로 두지 않는다. 원격 화면은 서비스가 붙지 않아도 보인다.
     */
    private void awaitAttached(BrowserRef started, Instant deadline) {
        while (!service.attached(started)) {
            if (!pauseUntil(deadline)) {
                log.warn("browser service did not attach during start id={}", row());
                return;
            }
        }
    }


    /** 마감 전이면 다시 묻기 전까지 쉰다. 마감이 지났으면 거짓이다. */
    private boolean pauseUntil(Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.isNegative() || left.isZero()) {
            return false;
        }
        pause.accept(left.compareTo(POLL_INTERVAL) < 0 ? left : POLL_INTERVAL);
        return true;
    }


    /** 켜다 만 컨테이너와 넘긴 열쇠 파일을 지운다. 지우지 못한 컨테이너는 목록에 남아 상태 맞추기가 라벨로 찾아 지운다. */
    private void cleanUp(String profileKey, BrowserRef created) {
        try {
            containers.remove(created);
        } catch (RuntimeException ex) {
            log.warn("browser container cleanup failed id={} error={}", row(), FailureCause.summarize(ex));
        }
        dropKey(profileKey);
    }


    @Override
    public void close(String profileKey, @Nullable BrowserRef browser) {
        if (browser != null) {
            containers.stop(browser);
            containers.remove(browser);
        }
        dropKey(profileKey);
    }


    /** 남은 열쇠 파일을 지운다. 던지지 않는다. */
    private void dropKey(String profileKey) {
        try {
            profiles.deleteServiceKey(profileKey);
        } catch (RuntimeException ex) {
            log.warn("browser service key removal failed id={} error={}", row(), FailureCause.summarize(ex));
        }
    }


    @Override
    public void discard(BrowserRef browser) {
        containers.remove(browser);
    }


    @Override
    public List<HostedBrowser> list() {
        return containers.list();
    }


    @Override
    public boolean locate(BrowserRef browser) {
        return containers.locate(browser);
    }


    /**
     * 찾아 둔 길로 서비스를 부른다. 프록시에는 태그를 견주는 설정이거나 찾아 둔 길이 없을 때 먼저 묻고, 서비스에 닿지 못했을 때 컨테이너가 끝났는지
     * 묻는다. 태그가 다르면 서비스를 부르지 않는다. 태그를 읽지 못하면 다르다고 보지 않는다.
     */
    @Override
    public BrowserHealth health(BrowserRef browser, BrowserUse use, boolean waitForRecovery) {
        BrowserProperties settings = properties.current();
        boolean comparing = settings.imageCommit() != null;
        if (comparing || !routes.knows(browser)) {
            Optional<ContainerView> seen = containers.look(browser);
            Optional<BrowserHealth> lost = withoutRoute(seen);
            if (lost.isPresent()) {
                return lost.get();
            }
            if (comparing && seen.map(ContainerView::image).filter(image -> !image.equals(settings.image())).isPresent()) {
                log.info("browser outdated id={} kind=image_tag", row());
                return BrowserHealth.OUTDATED;
            }
        }
        return switch (service.state(browser, use, waitForRecovery)) {
            case READY -> BrowserHealth.USABLE;
            case CHROMIUM_DOWN -> BrowserHealth.NOT_ANSWERING;
            case MISMATCH -> {
                log.info("browser outdated id={} kind=operations", row());
                yield BrowserHealth.OUTDATED;
            }
            case STALE -> {
                if (staleAtStart.contains(browser)) {
                    yield BrowserHealth.USABLE;
                }
                log.info("browser outdated id={} kind=commit", row());
                yield BrowserHealth.OUTDATED;
            }
            case UNREACHABLE -> withoutRoute(containers.look(browser)).orElse(BrowserHealth.UNREACHABLE);
        };
    }


    /** 프록시의 답만으로 부를 길이 없다고 아는 상태다. 길이 있으면 비어 있다. */
    private static Optional<BrowserHealth> withoutRoute(Optional<ContainerView> seen) {
        if (seen.isEmpty()) {
            return Optional.of(BrowserHealth.GONE);
        }
        Integer exit = seen.get().exitCode();
        if (exit != null) {
            return Optional.of(exit == BrowserFailureCode.SERVICE_FAILED_EXIT ? BrowserHealth.BROKEN_DOWN : BrowserHealth.GONE);
        }
        return seen.get().routable() ? Optional.empty() : Optional.of(BrowserHealth.UNROUTABLE);
    }


    @Override
    public HostedVersion version(BrowserRef browser) {
        String image = containers.image(browser).orElse(null);
        ServiceVersion version = containers.locate(browser) ? service.version(browser) : ServiceVersion.UNREACHABLE;
        return new HostedVersion(image, version.commit(), version.reachable());
    }


    @Override
    public void wipe(String profileKey) {
        profiles.delete(profileKey);
    }


    @Override
    public boolean controlsEarlierBrowsers() {
        return keys.persistent();
    }


    /** 부르는 쪽이 알려 준 브라우저 줄의 번호다. 없으면 null 이다. */
    private static @Nullable String row() {
        return MDC.get(LOG_ROW);
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the browser", ex);
        }
    }
}
